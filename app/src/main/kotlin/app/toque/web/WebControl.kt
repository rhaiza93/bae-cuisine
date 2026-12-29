package app.toque.web

import android.os.Handler
import android.os.SystemClock
import app.toque.core.update.UploadSlot
import app.toque.update.RobotUpdateHost
import android.os.Looper
import app.toque.Sessions
import app.toque.ToqueApp
import app.toque.core.i18n.tr
import app.toque.core.json.Json
import app.toque.core.machine.RootShell
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.Executors

/**
 * Marche/arrêt du serveur de l'appli téléphone (Réglages › Appli téléphone), dans le processus de l'interface.
 * Les appels publics se font sur le fil principal ; l'ouverture du port se fait à part.
 */
object WebControl {
    enum class State { OFF, STARTING, ON, FAILED }

    @Volatile var state = State.OFF
        private set
    @Volatile var port = 0
        private set
    private var pairing: Pairing? = null
    /** Code d'appairage à afficher sur le robot (vide si l'appairage est fermé ou le serveur arrêté). */
    val code: String get() = pairing?.code ?: ""
    /** Fin de la fenêtre d'appairage (0 si fermée). */
    val pairingUntil: Long get() = pairing?.openUntilMs ?: 0L

    /** Ouvre l'appairage d'un téléphone quelques minutes (depuis l'écran du robot uniquement). */
    fun openPairing() { pairing?.open() }
    fun closePairing() { pairing?.close() }
    /** Téléphones appairés (gardés après un redémarrage). */
    fun devices(): List<Pairing.Device> = pairing?.devices() ?: emptyList()
    fun revoke(id: String) { pairing?.revoke(id) }
    /** Codes faux reçus depuis la dernière ouverture de l'appairage (cf. `Pairing.suspectAttempts`). */
    val suspectAttempts: Int get() = pairing?.suspectAttempts ?: 0

    /** Prévenu (fil principal) à chaque changement d'état ou de code. */
    var onChange: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())

    // ------------------------------------------------------------------ mise à jour envoyée depuis le PC

    /**
     * Envoi d'un APK par l'interface web (un seul à la fois), gardé tant que le processus vit.
     * **Horloge monotone** : l'heure murale du robot peut sauter quand elle est réglée depuis Internet.
     */
    private val uploads = UploadSlot(clock = SystemClock::elapsedRealtime)
        .apply { onChanged = { main.post { updateChanged() } } }

    /** Prévenu sur le fil principal quand un envoi arrive, expire, est refusé ou s'installe. */
    @Volatile var onUpdate: (() -> Unit)? = null

    /** Envoi vérifié qui attend un appui sur le robot, ou `null`. */
    fun pendingUpdate(): UploadSlot.Pending? = uploads.waiting()

    /** « Installer » touché sur l'écran du robot : le fichier à installer, ou `null` s'il n'attend plus. */
    fun confirmUpdate(id: String): UploadSlot.Pending? = uploads.confirm(id)

    /** « Refuser » touché sur l'écran du robot. */
    fun refuseUpdate(id: String) { uploads.refuse(id) }

    /** L'installation a échoué : le PC en voit la raison. */
    fun updateFailed(id: String, why: String) { uploads.installFailed(id, why) }

    private val expireUpdate = Runnable { uploads.sweep() }

    private fun updateChanged() {
        // Expiration — attente, ou réception bloquée — même si personne ne regarde : la fenêtre se ferme
        // et le fichier est effacé. Le délai vient de la place elle-même, sur la même horloge monotone.
        main.removeCallbacks(expireUpdate)
        uploads.msUntilDue()?.let { main.postDelayed(expireUpdate, it + 500) }
        try { onUpdate?.invoke() } catch (_: Throwable) {}
    }
    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "toque-web-ctl").apply { isDaemon = true } }
    @Volatile private var server: WebServer? = null
    private var mdns: Mdns? = null
    private val mdnsLock = Any()
    // écran éteint, Android endort le processeur et le Wi-Fi : le téléphone ne joignait plus le robot. Tant que le
    // serveur tourne, processeur et Wi-Fi restent éveillés (robot sur secteur ; l'écran, lui, s'éteint quand même)
    private var cpuLock: android.os.PowerManager.WakeLock? = null
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null

    private fun stayAwake(app: ToqueApp, on: Boolean) {
        try {
            if (on) {
                if (cpuLock == null) cpuLock = (app.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager)
                    .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "bae:serveur").apply { setReferenceCounted(false); acquire() }
                if (wifiLock == null) wifiLock = (app.applicationContext.getSystemService(android.content.Context.WIFI_SERVICE) as android.net.wifi.WifiManager)
                    .createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "bae:serveur").apply { setReferenceCounted(false); acquire() }
            } else {
                try { cpuLock?.release() } catch (_: Throwable) {}
                try { wifiLock?.release() } catch (_: Throwable) {}
                cpuLock = null; wifiLock = null
            }
        } catch (e: Throwable) { error(app, "veille", e) }
    }
    /** Le robot répond à « bae.local » (mDNS). */
    @Volatile var named = false
    /** Le port 80 est redirigé vers le serveur (root) : l'adresse s'écrit sans « :8080 ». */
    @Volatile var port80 = false
    private var unsubscribe: (() -> Unit)? = null
    private var cook: WebCook? = null
    /** Données partagées avec les téléphones (semaine, rappels) ; null tant que le serveur n'a jamais démarré. */
    val store: UserStore? get() = cook?.service?.store
    fun syncProfile() { cook?.syncProfile() }

    /** Rappel « Prêt pour » arrivé à l'heure : montré et sonné sur l'écran du robot. */
    @Volatile var onReminder: ((String, String) -> Unit)? = null

    /** Un départ demandé par un téléphone attend une confirmation sur le robot (appelé d'un fil quelconque). */
    @Volatile var onPhoneStart: (() -> Unit)? = null
    @Volatile private var backend: RobotBackend? = null
    val phoneStart: PhoneStart? get() = backend?.phoneStart
    fun describeStart(p: PhoneStart.Pending): String = backend?.describeStart(p) ?: ""

    /** Cuisson pilotée en cours (même vue que le téléphone), null s'il n'y en a pas. */
    fun run(): Map<String, Any?>? = cook?.engine?.view()

    /** Commande de cuisson (pause, resume, added, wait, timer, stop, clear) ; message de refus ou null. */
    fun control(action: String, minutes: Double? = null): String? = cook?.engine?.let { it.control(action, minutes) } ?: if (cook == null) tr("Moteur de recettes arrêté (Réglages › Appli téléphone).") else null

    /**
     * Lance une recette sur l'écran du robot ; message de refus ou null. [reviewed] : empreintes des réglages importés
     * à vérifier montrés et confirmés (RecipeSheets.reviewSettings) ; s'il en reste d'autres non vérifiés, refus
     * [app.toque.core.cook.CookEngine.REVIEW_REFUSAL]. Ceux confirmés sont retenus pour cette recette.
     */
    fun cook(id: String, hotBlendOk: Boolean, at: Int = 0, remainingMs: Long = 0, scale: Double = 1.0, reviewed: List<String>? = null): String? {
        val s = cook?.service ?: return tr("Moteur de recettes arrêté (Réglages › Appli téléphone).")
        val o = s.command("/api/cook", mapOf("id" to id, "hotBlendOk" to hotBlendOk, "at" to at, "remainingMs" to remainingMs, "scale" to scale,
            "reviewOk" to (reviewed != null), "reviewed" to (reviewed ?: emptyList<String>())), fromScreen = true) ?: return tr("Commande inconnue")
        return if (o.status == 200) null else (o.body as? Map<*, *>)?.get("error")?.toString() ?: tr("Refusé")
    }

    /** Met la cuisson pilotée de côté (gardée dans Sessions) ; titre de la recette, ou null s'il n'y en a pas. */
    fun park(app: ToqueApp): String? {
        val p = cook?.engine?.park() ?: return null
        app.sessions.put(Sessions.Session(p.id, p.title, true, p.step, p.steps, p.remainingMs, System.currentTimeMillis(), p.scale))
        return p.title
    }

    /** Recette pilotée en cours (pas finie), null sinon. */
    fun activeId(): String? = cook?.engine?.where()?.id

    /** Enregistre une recette créée sur l'écran du robot : (identifiant, null) ou (null, refus). */
    fun saveRecipe(r: Map<String, Any?>): Pair<String?, String?> {
        val s = cook?.service ?: return null to tr("Active l'appli téléphone dans les Réglages.")
        val o = s.command("/api/recipes", mapOf("recipe" to r)) ?: return null to tr("Commande inconnue")
        val b = o.body as? Map<*, *>
        return if (o.status == 200) b?.get("id")?.toString() to null else null to (b?.get("error")?.toString() ?: tr("Refusé"))
    }

    /** Phase de la cuisson pilotée (add, hand, cooking, paused, done…), vide s'il n'y en a pas. */
    fun phase(): String = cook?.engine?.view()?.get("phase") as? String ?: ""
    private val lastErrors = HashMap<String, Long>()

    /** Applique les réglages : arrête le serveur, puis le relance s'il est activé. */
    fun apply(app: ToqueApp) {
        stop(app)
        if (!app.prefs.webServer) return
        val wanted = app.prefs.webPort
        try {
            val hub = EventHub(onError = { e -> error(app, "flux", e) })
            val pub: (String) -> Unit = { json -> try { hub.publish(json) } catch (e: Throwable) { error(app, "état", e) } }
            // une cuisson lancée avant la coupure du serveur continue : on la retrouve au redémarrage
            val wc = cook ?: WebCook(app, pub)
            cook = wc
            val backend = RobotBackend(app, wc)
            this.backend = backend
            val limiter = RateLimiter()
            val pairing = Pairing(limiter, file = java.io.File(app.filesDir, "telephones.json"))
            // Dossier d'envoi vidé au démarrage de l'appli (ToqueApp), serveur actif ou non.
            val host = RobotUpdateHost(app)
            val srv = WebServer(
                ApiRouter(backend, pairing, limiter, hub, updates = ApkUploadRoute(uploads, host)), hub,
            ) { where, e -> error(app, where, e) }
            pairing.onChanged = { main.post { notifyChange() } }
            this.pairing = pairing
            server = srv
            port = wanted
            state = State.STARTING
            app.machine.connect()
            unsubscribe = app.machine.onSnapshot { s ->
                try {
                    backend.snapshot = s
                    hub.publish(Json.write(backend.state()))
                } catch (e: Throwable) {
                    error(app, "état", e)
                }
            }
            wc.attach(pub)
            exec.execute {
                val ok = try {
                    srv.start(wanted)
                    app.log.write("web", "serveur de l'appli téléphone démarré sur le port $wanted")
                    try { backend.recipeList() } catch (e: Throwable) { error(app, "recettes", e) }   // liste prête au premier téléphone
                    named = try {
                        // rangé sous verrou, et seulement si ce serveur-ci est toujours le bon : un stop() pendant le
                        // démarrage ne laisse pas de Mdns orphelin (socket et verrou multicast ouverts)
                        val m = Mdns(app, ip = { addresses().firstOrNull() }) { e -> error(app, "mdns", e) }.also { it.start() }
                        val kept = synchronized(mdnsLock) { if (server === srv) { mdns = m; true } else false }
                        if (!kept) { m.stop(); throw IllegalStateException("serveur arrêté pendant le démarrage") }
                        app.log.write("web", "nom sur le Wi-Fi : ${Mdns.NAME}")
                        true
                    } catch (e: Throwable) { error(app, "mdns", e); false }
                    port80 = redirect80(app, wanted)
                    main.post { if (server === srv) stayAwake(app, true) }
                    true
                } catch (e: Throwable) {
                    app.log.error("web", "port $wanted indisponible : $e")
                    false
                }
                main.post { if (server === srv) { state = if (ok) State.ON else State.FAILED; notifyChange() } }
            }
        } catch (e: Throwable) {
            error(app, "démarrage", e)
            state = State.FAILED
        }
        notifyChange()
    }

    fun stop(app: ToqueApp) {
        unsubscribe?.invoke()
        unsubscribe = null
        backend = null
        cook?.detach()   // la cuisson en cours n'est PAS arrêtée (le même objet est repris au redémarrage)
        named = false
        stayAwake(app, false)
        // serveur oublié et Mdns repris sous le même verrou que son rangement au démarrage
        val (m, old) = synchronized(mdnsLock) { (mdns to server).also { mdns = null; server = null } }
        try { m?.stop() } catch (_: Throwable) {}
        val srv = old ?: return
        state = State.OFF
        pairing?.close()
        pairing = null
        val redirected = port80 && port != 80
        port80 = false
        exec.execute {
            try { srv.stop() } catch (e: Throwable) { error(app, "arrêt", e) }
            // la redirection du port 80 part avec le serveur : rien ne reste ouvert vers un port vide
            if (redirected) try { RootShell.run("iptables -t nat -F BAE 2>/dev/null; echo ok", 10_000) } catch (e: Throwable) { error(app, "port80", e) }
            app.log.write("web", "serveur de l'appli téléphone arrêté")
        }
        notifyChange()
    }

    /**
     * Port 80 → port du serveur (règle iptables, root) : le téléphone tape http://bae.local sans « :8080 ».
     * Chaîne à part « BAE » : vidée puis réécrite à chaque démarrage, l'ancienne adresse avec le port marche toujours.
     */
    private fun redirect80(app: ToqueApp, port: Int): Boolean = try {
        if (port == 80) true else {
            val r = RootShell.run(
                "iptables -t nat -N BAE 2>/dev/null; iptables -t nat -F BAE && " +
                    "(iptables -t nat -C PREROUTING -j BAE 2>/dev/null || iptables -t nat -I PREROUTING -j BAE) && " +
                    "iptables -t nat -A BAE -p tcp --dport 80 -j REDIRECT --to-ports $port && echo ok", 10_000)
            val ok = r.out.contains("ok")
            app.log.write("web", if (ok) "port 80 redirigé vers $port" else "port 80 non redirigé : ${r.err.trim().take(200)}")
            ok
        }
    } catch (e: Throwable) { error(app, "port80", e); false }

    /** Liens à ouvrir sur le téléphone, du plus simple au plus sûr. */
    fun links(): List<String> {
        val ips = addresses()
        if (ips.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        if (named) out += "http://" + Mdns.NAME + (if (port80) "" else ":$port")
        out += ips.map { "http://" + it + (if (port80) "" else ":$port") }
        return out
    }

    /** Adresses IPv4 du robot sur le réseau (Wi-Fi). */
    fun addresses(): List<String> = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .map { it.hostAddress ?: "" }.filter { it.isNotEmpty() }
    } catch (_: Throwable) {
        emptyList()
    }

    private fun notifyChange() {
        try { onChange?.invoke() } catch (_: Throwable) {}
    }

    /** Erreur notée dans le journal (une fois par minute pour la même cause), jamais propagée. */
    private fun error(app: ToqueApp, where: String, e: Throwable) {
        try {
            val key = where + e.javaClass.name
            val now = System.currentTimeMillis()
            synchronized(lastErrors) {
                if (now - (lastErrors[key] ?: 0L) < 60_000) return
                if (lastErrors.size > 100) lastErrors.clear()
                lastErrors[key] = now
            }
            val trace = e.stackTrace.take(4).joinToString("\n") { "  at $it" }
            app.log.error("web", "$where : $e\n$trace")
        } catch (_: Throwable) {
        }
    }
}
