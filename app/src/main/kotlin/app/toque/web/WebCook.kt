package app.toque.web

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.toque.core.machine.Snapshot
import app.toque.core.machine.JobState
import app.toque.Logbook
import app.toque.Sessions
import app.toque.ToqueApp
import app.toque.core.cook.CookDriver
import app.toque.core.cook.CookEngine
import app.toque.core.i18n.tr
import app.toque.core.json.Json
import app.toque.core.machine.Accessory
import app.toque.core.machine.JobSpec
import app.toque.core.machine.Verdict
import app.toque.core.recipes.Recipe
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Cuisson pilotée par le téléphone, côté Android : le moteur [CookEngine] envoie ses programmes à
 * MachineClient → MachineService → MachineController, qui applique Safety.kt (rien ne touche au port série ici).
 * Un minuteur sur le fil principal fait avancer le moteur toutes les 200 ms et pousse l'état aux téléphones.
 */
class WebCook(private val app: ToqueApp, publish: (String) -> Unit) {
    /** Diffusion de l'état aux téléphones ; null quand le serveur est coupé (la cuisson continue sans lui). */
    @Volatile var publish: ((String) -> Unit)? = publish
    private val main = Handler(Looper.getMainLooper())

    /** Commandes machine : toujours sur le fil principal (MachineClient n'est pas partagé entre fils). */
    private val driver = object : CookDriver {
        override fun start(spec: JobSpec, done: (Verdict) -> Unit) {
            main.post { app.machine.start(spec) { v -> done(v) } }
        }
        override fun stop() { main.post { app.machine.stop() } }
        override fun turboDown(accessory: Accessory, confirmedHot: Boolean, done: (Verdict) -> Unit) {
            main.post { app.machine.turboDown(accessory, confirmedHot) { v -> done(v) } }
        }
        override fun turboUp() { main.post { app.machine.turboUp() } }
        override fun journal(level: Char, tag: String, msg: String) {
            app.log.add(when (level) { 'E' -> Logbook.Level.ERROR; 'A' -> Logbook.Level.WARN; else -> Logbook.Level.INFO }, tag, msg)
        }
    }

    val engine = CookEngine(driver, requireBowl = app.prefs.requireBowl, codec = { app.codec }, reviews = app.reviews, requireReview = app.prefs.requireReview)

    private val recipes = object : RecipeStore {
        override fun get(id: String): Recipe? = if (id.isEmpty() || id.length > 200) null else app.recipes.get(id)
        override fun getCanonical(id: String): Recipe? = if (id.isEmpty() || id.length > 200) null else app.recipes.getCanonical(id)
        override fun setFavorite(id: String, on: Boolean) = app.recipes.setFavorite(id, on)
        override fun saveUser(r: Recipe) = app.recipes.saveUser(r)
        override fun deleteUser(id: String) = app.recipes.deleteUser(id)
        override fun userIds(): List<String> = app.recipes.userIds()
        override fun favoriteIds(): List<String> = app.recipes.favoriteIds()
    }

    val service = WebService(engine, recipes, UserStore(File(app.filesDir, "web-donnees.json"), asyncWrites = true),
        snapshot = { app.machine.snapshot }, tare = { main.post { app.machine.tare() } }, ntfy = ::ntfy)

    @Volatile private var running = false
    private var profileRev = -1L
    private var lastAlert = ""
    private var lastRecorded = ""
    private var lastReminderCheck = 0L

    private val ticker = object : Runnable {
        override fun run() {
            if (!running) return
            try { tick() } catch (e: Throwable) { app.log.error("web", "cuisson : $e") }
            main.postDelayed(this, 200)
        }
    }

    fun start() {
        if (running) return
        running = true
        main.post(ticker)
    }

    /**
     * Serveur coupé : la cuisson en cours CONTINUE (décision du 23/11) — seuls les téléphones ne la voient plus.
     * La boucle s'arrête d'elle-même une fois la cuisson finie ; un Stop reste possible sur l'écran du robot.
     */
    fun detach() {
        publish = null
        if (engine.view() != null) app.log.write("web", "serveur coupé : la cuisson en cours continue")
    }

    fun attach(publish: (String) -> Unit) {
        this.publish = publish
        start()
    }

    fun state(): Map<String, Any?> = StateJson.state(app.machine.snapshot, engine.view(), service.store.rev, app.prefs.requireReview)

    private var savedAt = 0L
    private var savedId = ""

    /** Où en est la cuisson, gardé toutes les 5 s : une coupure de courant ne fait plus perdre la recette. */
    private fun remember(now: Long) {
        val p = engine.where()
        if (p != null) {
            if (p.id == savedId && now - savedAt < 5_000) return
            savedAt = now
            savedId = p.id
            app.sessions.put(Sessions.Session(p.id, p.title, true, p.step, p.steps, p.remainingMs, System.currentTimeMillis(), p.scale))
        } else if (savedId.isNotEmpty() && (engine.phase == CookEngine.DONE || engine.phase == CookEngine.STOPPED)) {
            app.sessions.remove(savedId)
            savedId = ""
        }
    }

    private var localStart = 0L
    private var localTitle = ""

    /** Réglage lancé sur l'écran du robot (manuel, pétrir, vapeur…) : il compte aussi dans l'historique. */
    private fun local(s: Snapshot): Map<String, Any?>? {
        val on = s.running || s.state == JobState.PAUSED
        if (!on && localStart == 0L) return null
        if (localStart == 0L) {
            localStart = System.currentTimeMillis()
            localTitle = s.jobLabel.ifEmpty { tr("Réglage manuel") }
        }
        val v = linkedMapOf<String, Any?>("recipeId" to "robot", "startedAt" to localStart, "title" to localTitle, "steps" to 1,
            "phase" to if (on) "cooking" else if (s.state == JobState.FINISHED) "done" else "stopped")
        if (!on) localStart = 0L
        return v
    }

    private var profile = ""

    /** Régime, allergies et mode enfant (changés sur un téléphone ou sur le robot) : appliqués aux listes du robot. */
    fun syncProfile() {
        val s = service.store
        val p = s.diet().toString() + s.exclude() + s.kid()
        if (p == profile) return
        profile = p
        val d = s.diet()
        val x = s.exclude()
        val k = s.kid()
        app.recipes.runInBackground { app.recipes.applyProfile(d, x, k) }
    }

    private fun tick() {
        engine.requireBowl = app.prefs.requireBowl
        engine.requireReview = app.prefs.requireReview
        if (engine.lid.lidWeight == null && app.prefs.lidWeight > 0) engine.lid.lidWeight = app.prefs.lidWeight
        engine.tick(SystemClock.elapsedRealtime(), app.machine.snapshot)
        val v = engine.view()
        service.store.trackHistory(v ?: local(app.machine.snapshot), app.machine.snapshot.actualTempC)
        // rappels « Prêt pour » : vérifiés une fois par seconde, envoyés sur le téléphone (ntfy)
        val now = SystemClock.elapsedRealtime()
        remember(now)
        if (now - lastReminderCheck >= 1000) {
            lastReminderCheck = now
            if (service.store.rev != profileRev) {
                profileRev = service.store.rev
                syncProfile()
            }
            for ((title, text) in service.store.dueReminders()) {
                ntfy(title, text, 4)
                app.log.write("rappel", title)
                WebControl.onReminder?.invoke(title, text)
            }
        }
        if (v != null) {
            val phase = v["phase"]
            // historique : une recette menée jusqu'au bout est notée « faite » (pas le mode manuel)
            val key = "${v["recipeId"]}@${v["startedAt"]}"
            if (phase == "done" && v["recipeId"] != "manuel" && key != lastRecorded) {
                lastRecorded = key
                (v["recipeId"] as? String)?.let { service.store.made(it) }
            }
            // alerte téléphone verrouillé : une seule fois par arrêt
            if (phase == "add" || phase == "hand" || phase == "done") {
                val k = key + phase + v["step"]
                if (k != lastAlert) {
                    lastAlert = k
                    val done = phase == "done"
                    ntfy(if (done) tr("C'est prêt : %s", v["title"].toString()) else tr("À toi : %s", v["title"].toString()), if (done) tr("Le robot a terminé.") else v["text"].toString(), if (done) 4 else 5)
                }
            }
        }
        val out = publish
        if (out != null) out(Json.write(state()))
        else if (v == null) { running = false; main.removeCallbacks(ticker) }   // serveur coupé et plus rien en cours : on s'arrête
    }

    /** Alerte ntfy (désactivée par défaut) : message court, sans donnée personnelle, vers le canal secret choisi. */
    private fun ntfy(title: String, message: String, prio: Int) {
        val store = service.store
        val topic = store.ntfyTopic()
        if (!store.ntfyOn() || !Regex("^[\\w-]{8,64}$").matches(topic)) return
        // un seul fil pour toutes les alertes, 8 en attente au plus : un ntfy.sh injoignable n'accumule pas de fils
        try { alerts.execute {
            try {
                val c = URL("https://ntfy.sh/$topic").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.connectTimeout = 8_000
                c.readTimeout = 8_000
                c.doOutput = true
                val ascii = java.text.Normalizer.normalize(title, java.text.Normalizer.Form.NFD).replace(Regex("[\\u0300-\\u036f]"), "")
                    .replace(Regex("[^\\x20-\\x7E]"), "").take(120)
                c.setRequestProperty("Title", ascii)
                c.setRequestProperty("Priority", prio.toString())
                c.setRequestProperty("Tags", "cook")
                c.outputStream.use { it.write(message.toByteArray(Charsets.UTF_8)) }
                val code = c.responseCode
                c.disconnect()
                app.log.write("alerte", if (code == 200) "envoyée" else "refusée par ntfy ($code)")
            } catch (e: Throwable) {
                app.log.write("alerte", "non envoyée : ${e.message}")
            }
        } } catch (_: RejectedExecutionException) { app.log.write("alerte", "non envoyée : trop d'alertes en attente") }
    }

    private val alerts = ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, ArrayBlockingQueue(8)) { r ->
        Thread(r, "bae-alertes").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }
}
