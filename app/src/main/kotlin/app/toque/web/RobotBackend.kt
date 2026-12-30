package app.toque.web

import app.toque.Logbook
import app.toque.ToqueApp
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.recipes.OnlineTranslator
import app.toque.recipes.RecipeRepo
import app.toque.core.machine.Snapshot
import app.toque.core.recipes.Novelties
import app.toque.core.json.Json
import app.toque.core.machine.RootShell
import java.io.File
import java.io.FileNotFoundException

/** Branchement du serveur sur l'appli : ressources web/, recettes (RecipeRepo), instantanés machine, journal. */
class RobotBackend(private val app: ToqueApp, private val cook: WebCook) : WebBackend {
    @Volatile var snapshot: Snapshot = app.machine.snapshot
    private val version: String = try { app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "?" } catch (_: Throwable) { "?" }
    /** Départs demandés par un téléphone pendant la veille : à confirmer sur le robot. */
    val phoneStart = PhoneStart(RobotScreen(app), android.os.SystemClock::elapsedRealtime,
        where = { cook.engine.view()?.let { "${it["startedAt"]} ${it["step"]} ${it["phase"]}" } ?: "" },
        run = { path, body ->
            app.log.write("commande", "confirmé sur le robot : " + cook.service.describe(path, body))
            cook.service.command(path, body)
        })

    /** Ce qui attend une confirmation, en clair. */
    fun describeStart(p: PhoneStart.Pending): String = when (p.path) {
        "/api/cook" -> (p.body["id"] as? String)?.let { app.recipes.get(it)?.title } ?: tr("Recette introuvable")
        "/api/manual" -> (p.body["label"] as? String)?.take(60)?.ifEmpty { null } ?: tr("Réglage manuel")
        "/api/warm" -> tr("Maintien au chaud à 60 °C")
        else -> cook.engine.view()?.get("title")?.toString() ?: ""
    }

    private val listLock = Any()
    private var listKey: Any? = null
    private var list: WebBackend.CachedJson? = null

    override val journal: Journal = LogbookJournal(app.log)

    override fun info(): Map<String, Any?> = linkedMapOf(
        "name" to "Toque", "robot" to "Monsieur Cuisine Connect", "version" to version, "recipes" to app.recipes.count,
        "lang" to I18n.code, "translateRecipes" to app.prefs.translateRecipes,
    )

    /** ~2000 résumés sérialisés et compressés une fois ; refaits quand le catalogue ou un favori change (nouvel index). */
    override fun recipeList(): WebBackend.CachedJson? {
        val repo = app.recipes
        if (!repo.loaded) return null
        synchronized(listLock) {
            val index = repo.index
            if (index === listKey) list?.let { return it }
            val json = repo.summariesJson(index).toByteArray(Charsets.UTF_8)
            val c = WebBackend.CachedJson(Response.gzip(json))
            listKey = index
            list = c
            return c
        }
    }

    /**
     * Nouveautés Lidl encore au catalogue (date de première vue sur ce robot), les plus récentes d'abord. Non filtrées
     * par le profil (route publique) : le téléphone applique son régime ; il en montre au plus « max ».
     */
    override fun news(): Map<String, Any?> {
        val repo = app.recipes
        val st = repo.news.state
        val list = repo.news.pick(repo.index.entries, Novelties.MAX_KEPT)
        return linkedMapOf("news" to list.map { linkedMapOf("id" to it.id, "seen" to st.seen[it.id]) },
            "days" to Novelties.TTL_MS / 86_400_000L, "max" to Novelties.MAX_SHOWN)
    }

    override fun recipeDetail(id: String): Map<String, Any?>? {
        if (id.isEmpty() || id.length > 200) return null
        val canon = app.recipes.getCanonical(id) ?: return null
        val r = app.recipes.get(id) ?: canon
        return RecipeJson.detail(r, r.favorite, canon).let { d ->
            val n = app.recipes.nutrition(id)
            if (n == null || n.size < 4) d else LinkedHashMap(d).apply { put("nutrition", linkedMapOf("kcal" to n[0], "glucides" to n[1], "lipides" to n[2], "proteines" to n[3])) }
        }
    }

    override fun image(id: String, large: Boolean): WebBackend.Image? {
        if (id.isEmpty() || id.length > 200) return null
        val r = app.recipes.get(id) ?: return null
        if (r.image.isBlank()) return null
        val name = RecipeRepo.photoName(r.image)
        if (name.isNotEmpty() && !name.contains("..")) {
            val order = if (large) listOf("large-", "", "small-") else listOf("small-", "", "large-")
            for (prefix in order) {
                val f = File(app.recipes.imagesDir, prefix + name)
                if (f.isFile && f.length() in 1..8_000_000) {
                    val bytes = f.readBytes()
                    return WebBackend.Image(bytes, imageType(bytes))
                }
            }
        }
        if (r.image.startsWith("https://") || r.image.startsWith("http://")) return WebBackend.Image(redirect = r.image)
        return null
    }

    override fun asset(rel: String): ByteArray? = try {
        app.assets.open("web/$rel").use { it.readBytes() }
    } catch (_: FileNotFoundException) {
        null
    } catch (_: java.io.IOException) {
        null
    }

    override fun state(): Map<String, Any?> = StateJson.state(snapshot, cook.engine.view(), cook.service.store.rev, app.prefs.requireReview)

    override fun command(path: String, body: Map<String, Any?>): WebBackend.Outcome? {
        val refused = try { phoneStart.gate(path, body) } catch (e: Throwable) {
            app.log.error("web", "écran du robot : $e")
            if (PhoneStart.starts(path, body)) WebBackend.Outcome(409, mapOf("error" to tr("L'écran du robot ne s'allume pas : départ refusé par sécurité. Va voir le robot."))) else null
        }
        if (refused != null) return refused
        if (path == "/api/sleep") return sleep()
        if (path == "/api/translate") return translateCommand(body)
        if (path in FROM_PHONE) app.led.phone()
        return cook.service.command(path, body)
    }

    private fun translateCommand(body: Map<String, Any?>): WebBackend.Outcome {
        if (body.containsKey("enabled")) {
            app.prefs.translateRecipes = body["enabled"] == true
            app.recipes.reloadDisplay()
            synchronized(listLock) { listKey = null; list = null }
            cook.service.store.bump()
            return WebBackend.Outcome(200, linkedMapOf("ok" to true, "translateRecipes" to app.prefs.translateRecipes))
        }
        val id = body["id"] as? String ?: return WebBackend.Outcome(400, mapOf("error" to tr("Recette introuvable")))
        val lang = (body["lang"] as? String)?.take(10)?.ifBlank { I18n.code } ?: I18n.code
        val ok = OnlineTranslator.translateNow(app.recipes, app.log, id, lang, force = body["force"] == true)
        if (ok) {
            synchronized(listLock) { listKey = null; list = null }
            cook.service.store.bump()
        }
        val d = recipeDetail(id) ?: return WebBackend.Outcome(404, mapOf("error" to tr("Recette introuvable")))
        return WebBackend.Outcome(200, linkedMapOf("ok" to true, "upgraded" to ok, "recipe" to d))
    }

    /** Commandes qui se voient sur l'anneau lumineux : on sait qu'un téléphone agit. */
    private val FROM_PHONE = setOf("/api/cook", "/api/control", "/api/manual", "/api/warm")
    override fun describe(path: String, body: Map<String, Any?>): String =
        if (path == "/api/sleep") "mise en veille de l'écran du robot" else cook.service.describe(path, body)

    /** Écran du robot éteint depuis un téléphone, comme le bouton Veille : refusé pendant une cuisson ou une recette. */
    private fun sleep(): WebBackend.Outcome {
        val phase = try { WebControl.phase() } catch (_: Throwable) { "" }
        if (app.machine.snapshot.busy || (phase.isNotEmpty() && phase != "done"))
            return WebBackend.Outcome(409, mapOf("error" to "Cuisson en cours : pas de mise en veille."))
        val power = app.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
        // la touche marche allume un écran éteint : seulement s'il est allumé
        if (!power.isInteractive) return WebBackend.Outcome(200, mapOf("ok" to true, "already" to true))
        return if (RootShell.run("input keyevent 26").ok) WebBackend.Outcome(200, mapOf("ok" to true))
        else WebBackend.Outcome(500, mapOf("error" to "Mise en veille impossible (accès root refusé)."))
    }
    override fun settings(authed: Boolean): Map<String, Any?> = cook.service.store.settingsJson(authed)
    override fun week(): Map<String, Any?> = cook.service.store.weekJson()
    override fun notes(): Map<String, Any?> = cook.service.store.notesJson()
    override fun history(): Map<String, Any?> = cook.service.store.historyJson()
    override fun reminders(): Map<String, Any?> = cook.service.store.remindersJson()
    override fun export(): Map<String, Any?> = cook.service.export()

    private fun imageType(b: ByteArray): String = when {
        b.size > 12 && b[0] == 'R'.code.toByte() && b[8] == 'W'.code.toByte() && b[9] == 'E'.code.toByte() -> "image/webp"
        b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "image/jpeg"
        b.size > 3 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> "image/png"
        else -> "application/octet-stream"
    }
}

/** [Journal] branché sur [Logbook]. */
class LogbookJournal(private val log: Logbook) : Journal {
    private fun level(c: Char) = when (c) { 'E' -> Logbook.Level.ERROR; 'A' -> Logbook.Level.WARN; else -> Logbook.Level.INFO }

    override fun entries(min: Char, query: String, max: Int): List<Journal.Line> =
        log.entries(level(min), query, max).map { Journal.Line(it.time, it.level.letter, it.tag, it.message) }

    override fun counts(): Map<Char, Int> = log.counts().mapKeys { it.key.letter }
    override fun sizeBytes(): Long = log.size()
    override var days: Int
        get() = log.retentionDays
        set(v) { log.retentionDays = v }
    override fun fullText(): String = log.fullText()
    override fun clear() = log.clear()
    override fun add(level: Char, tag: String, msg: String) = log.add(level(level), tag, msg)
}
