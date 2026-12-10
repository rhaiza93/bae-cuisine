package app.toque.web

import app.toque.core.i18n.tr
import app.toque.core.json.Json
import app.toque.core.json.list
import app.toque.core.json.obj
import java.io.File
import java.security.SecureRandom

/**
 * Données partagées par les téléphones, gardées sur le robot (fichier JSON dans filesDir) :
 * notes et historique par recette, réglages, semaine (+ courses). Les favoris et les recettes créées
 * vivent dans RecipeRepo. [rev] change à chaque modification partagée : les téléphones se mettent à jour.
 * Pur JVM (testable) ; écriture atomique (fichier temporaire puis renommage).
 */
class UserStore(private val file: File?, private val asyncWrites: Boolean = false) {
    // écriture disque sur un fil à part (le tick de cuisson tourne sur le fil principal) ; la dernière version gagne
    private val writer = if (asyncWrites) java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "toque-donnees").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } } else null
    @Volatile private var pending: String? = null
    private val lock = Any()
    private val notes = LinkedHashMap<String, MutableMap<String, Any?>>()
    private var settings: MutableMap<String, Any?> = defaults()
    private var week: Map<String, Any?>? = null
    // déclarés avant init (lus au chargement du fichier)
    private val history = ArrayList<MutableMap<String, Any?>>()
    private val reminders = ArrayList<MutableMap<String, Any?>>()
    private val sentTimes = ArrayList<Long>()
    @Volatile var rev = 1L
        private set

    init {
        try {
            if (file != null && file.isFile) {
                val m = Json.parse(file.readText(Charsets.UTF_8)).obj()
                for ((id, n) in m["notes"].obj()) {
                    val o = n.obj()
                    notes[id] = linkedMapOf("rating" to ((o["rating"] as? Number)?.toInt() ?: 0), "note" to (o["note"] as? String ?: ""),
                        "made" to o["made"].list().filterIsInstance<String>().toMutableList())
                }
                val s = m["settings"].obj()
                if (s.isNotEmpty()) settings = LinkedHashMap(defaults()).apply { putAll(s) }
                week = m["week"] as? Map<String, Any?>
                rev = (m["rev"] as? Number)?.toLong() ?: 1L
                for (h in m["history"].list().takeLast(MAX_HISTORY)) (h as? Map<*, *>)?.let { history += LinkedHashMap(it.obj()) }
                for (e in history) if (e["end"] == null) { e["end"] = e["start"]; e["outcome"] = "interrompue" }
                for (r in m["reminders"].list().take(MAX_REMINDERS)) (r as? Map<*, *>)?.let { reminders += LinkedHashMap(it.obj()) }
            }
        } catch (_: Throwable) {
            // fichier illisible : on repart des valeurs par défaut (l'ancien reste sur le disque jusqu'à la prochaine écriture)
        }
    }

    private fun defaults(): MutableMap<String, Any?> = linkedMapOf(
        "ntfy" to linkedMapOf("on" to false, "topic" to newTopic()),
        "nutrition" to linkedMapOf("kcal" to 2000, "dinnerShare" to 35, "protein" to 0),
        "kid" to false,
    )

    private fun save() {
        val f = file ?: return
        val text = Json.write(linkedMapOf("notes" to notes, "settings" to settings, "week" to week, "rev" to rev, "history" to history, "reminders" to reminders))
        val w = writer
        if (w != null) {
            // plusieurs sauvegardes rapprochées : une seule écriture, avec la version la plus récente
            // save() est toujours appelé sous le verrou : la reprise de « pending » se fait sous ce même verrou
            if (pending == null) { pending = text; w.execute { val t = synchronized(lock) { pending.also { pending = null } }; if (t != null) writeFile(f, t) } }
            else pending = text
            return
        }
        writeFile(f, text)
    }

    private fun writeFile(f: File, text: String) {
        try {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (_: Throwable) {
        }
    }

    /** Modification partagée : nouvelle révision + sauvegarde. */
    fun bump() = synchronized(lock) { rev++; save() }

    // ------------------------------------------------------------------ historique du robot
    // une ligne par cuisson (recette ou mode manuel) : début, fin, température maximale, terminée ou arrêtée
    private var histKey: String? = null
    private var histOpen: MutableMap<String, Any?>? = null

    /** Appelé à chaque tour du moteur avec la vue de la cuisson (null si aucune) et la température du bol. */
    fun trackHistory(v: Map<String, Any?>?, tempC: Int, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val key = v?.let { "${it["recipeId"]}@${it["startedAt"]}" }
        if (key != histKey) {
            histOpen?.let { closeHistory(it, "arrêtée", nowMs) }
            histOpen = null
            histKey = key
            if (v != null) {
                val e = linkedMapOf<String, Any?>("id" to str(v["recipeId"]).take(120), "title" to str(v["title"]).take(120),
                    "start" to iso(nowMs), "end" to null, "maxC" to tempC, "steps" to ((v["steps"] as? Number)?.toInt() ?: 1), "outcome" to "")
                history += e
                while (history.size > MAX_HISTORY) history.removeAt(0)
                histOpen = e
                save()
            }
        }
        val e = histOpen ?: return@synchronized
        if (tempC > ((e["maxC"] as? Number)?.toInt() ?: 0)) e["maxC"] = tempC
        val ph = v?.get("phase")
        if (ph == "done" || ph == "stopped") { closeHistory(e, if (ph == "done") "terminée" else "arrêtée", nowMs); histOpen = null }
    }

    private fun closeHistory(e: MutableMap<String, Any?>, outcome: String, nowMs: Long) {
        e["end"] = iso(nowMs); e["outcome"] = outcome
        save()
    }

    fun historyJson(): Map<String, Any?> = synchronized(lock) { linkedMapOf("history" to history.reversed().map { LinkedHashMap(it) }) }

    // ------------------------------------------------------------------ rappels « Prêt pour XX:XX »
    // gardés par le robot : l'alerte part sur le téléphone (ntfy) même écran verrouillé, appli fermée
    /** Prochain rappel pas encore envoyé (heure en ms, titre) : affiché sur l'écran d'accueil du robot. */
    fun nextReminder(nowMs: Long = System.currentTimeMillis()): Triple<Long, String, String>? = synchronized(lock) {
        reminders.filter { it["sent"] != true && ((it["at"] as? Number)?.toLong() ?: 0L) >= nowMs - 60_000 }
            .minByOrNull { (it["at"] as? Number)?.toLong() ?: Long.MAX_VALUE }
            ?.let { Triple((it["at"] as? Number)?.toLong() ?: 0L, str(it["title"]), str(it["recipeId"])) }
    }

    /** Plat prévu ce jour-là dans la semaine partagée (lundi = 0), ou null. */
    fun mealOfDay(day: Int): String? = synchronized(lock) { (week?.get("ids") as? List<*>)?.getOrNull(day) as? String }

    fun remindersJson(): Map<String, Any?> = synchronized(lock) { linkedMapOf("reminders" to reminders.map { LinkedHashMap(it) }) }

    /** Ajoute des rappels (dans les 24 h qui viennent, 20 au plus) ; renvoie un message d'erreur ou null. */
    fun addReminders(list: List<Map<String, Any?>>, nowMs: Long = System.currentTimeMillis()): String? = synchronized(lock) {
        val add = ArrayList<MutableMap<String, Any?>>()
        for (x in list.take(10)) {
            val at = num(x["at"])
            if (at.isNaN() || at < nowMs + 30_000 || at > nowMs + 24 * 3_600_000L) return@synchronized tr("Heure de rappel invalide (entre 30 s et 24 h à partir de maintenant).")
            val id = ByteArray(6).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }
            add += linkedMapOf("id" to id, "at" to at.toLong(), "title" to str(x["title"]).take(80).ifEmpty { "Bae Cuisine" },
                "recipeId" to str(x["recipeId"]).take(200),
                "text" to str(x["text"]).take(200), "group" to str(x["group"]).take(60), "sent" to false)
        }
        if (reminders.size + add.size > MAX_REMINDERS) return@synchronized tr("Trop de rappels programmés (20 au plus).")
        reminders += add
        reminders.sortBy { (it["at"] as? Number)?.toLong() ?: 0L }
        rev++; save()
        null
    }

    fun deleteReminders(id: String, group: String) = synchronized(lock) {
        // seuls les rappels pas encore envoyés s'effacent : les envoyés comptent dans le plafond pendant 6 h
        reminders.removeAll { it["sent"] != true && (if (group.isNotEmpty()) it["group"] == group else it["id"] == id) }
        rev++; save()
    }

    /** Rappels arrivés à l'heure (marqués envoyés) ; les vieux rappels envoyés sont oubliés après 6 h. */
    fun dueReminders(nowMs: Long = System.currentTimeMillis()): List<Pair<String, String>> = synchronized(lock) {
        val due = ArrayList<Pair<String, String>>()
        for (r in reminders) if (r["sent"] != true && ((r["at"] as? Number)?.toLong() ?: 0L) <= nowMs) {
            r["sent"] = true
            // plafond de sortie : 30 alertes de rappel par heure au plus (pas de flot de notifications)
            sentTimes.removeAll { nowMs - it > 3_600_000L }
            if (sentTimes.size < 30) { sentTimes += nowMs; due += str(r["title"]) to str(r["text"]) }
        }
        val before = reminders.size
        reminders.removeAll { it["sent"] == true && nowMs - ((it["at"] as? Number)?.toLong() ?: 0L) > 6 * 3_600_000L }
        if (due.isNotEmpty() || reminders.size != before) { rev++; save() }
        due
    }

    // UTC avec 'Z' : le motif « X » (fuseau ISO) n'existe qu'à partir d'Android 7 (le robot est en Android 6)
    private fun iso(ms: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.ROOT)
        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(ms))

    fun notesJson(): Map<String, Any?> = synchronized(lock) { linkedMapOf("notes" to LinkedHashMap(notes.mapValues { LinkedHashMap(it.value) })) }

    @Suppress("UNCHECKED_CAST")
    fun note(id: String, b: Map<String, Any?>): Map<String, Any?> = synchronized(lock) {
        val n = notes.getOrPut(id) { linkedMapOf("rating" to 0, "note" to "", "made" to ArrayList<String>()) }
        if (b.containsKey("rating")) n["rating"] = (num(b["rating"]).let { if (it.isNaN()) 0.0 else it }).let { Math.round(it).toInt().coerceIn(0, 5) }
        if (b.containsKey("note")) n["note"] = str(b["note"]).take(2000)
        if (truthy(b["made"])) addMade(n)
        save()
        LinkedHashMap(n)
    }

    /** Recette menée jusqu'au bout : notée « faite ». */
    fun made(id: String) = synchronized(lock) {
        addMade(notes.getOrPut(id) { linkedMapOf("rating" to 0, "note" to "", "made" to ArrayList<String>()) })
        save()
    }

    @Suppress("UNCHECKED_CAST")
    private fun addMade(n: MutableMap<String, Any?>) {
        val list = (n["made"] as? MutableList<String>) ?: ArrayList<String>().also { n["made"] = it }
        list += isoNow()
        while (list.size > 200) list.removeAt(0)
    }

    /** Le canal ntfy n'est montré qu'aux téléphones appairés. */
    fun settingsJson(authed: Boolean): Map<String, Any?> = synchronized(lock) {
        val s = LinkedHashMap(settings)
        if (!authed) {
            s["ntfy"] = linkedMapOf("on" to ntfyOn(), "topic" to "")
            // régime, allergies, frigo et profils nutrition (prénom, âge, taille, poids) : réservés aux téléphones appairés
            s.remove("diet"); s.remove("exclude"); s.remove("fridge"); s.remove("nutrition")
        }
        linkedMapOf("settings" to s, "rev" to rev)
    }

    fun diet(): List<String> = synchronized(lock) { settings["diet"].list().filterIsInstance<String>() }
    fun exclude(): List<String> = synchronized(lock) { settings["exclude"].list().filterIsInstance<String>() }
    fun fridge(): List<String> = synchronized(lock) { settings["fridge"].list().filterIsInstance<String>() }
    fun kid(): Boolean = synchronized(lock) { settings["kid"] == true }
    fun ntfyOn(): Boolean = synchronized(lock) { settings["ntfy"].obj()["on"] == true }
    fun ntfyTopic(): String = synchronized(lock) { settings["ntfy"].obj()["topic"] as? String ?: "" }

    /** Mêmes bornes que POST /api/settings du simulateur. */
    fun saveSettings(b: Map<String, Any?>): Map<String, Any?> = synchronized(lock) {
        b["ntfy"]?.obj()?.let { n ->
            val cur = LinkedHashMap(settings["ntfy"].obj())
            cur["on"] = truthy(n["on"])
            if (truthy(n["newTopic"])) cur["topic"] = newTopic()
            settings["ntfy"] = cur
        }
        b["nutrition"]?.obj()?.let { n ->
            settings["nutrition"] = linkedMapOf(
                "kcal" to clampRound(n["kcal"], 1000, 5000, 2000),
                "dinnerShare" to clampRound(n["dinnerShare"], 15, 60, 35),
                "protein" to clampRound(n["protein"], 0, 300, 0),
                "persons" to n["persons"].list().take(2).filterIsInstance<Map<*, *>>().map { it.obj() }.map { x ->
                    linkedMapOf(
                        "name" to str(x["name"]).take(20),
                        "sex" to (x["sex"] as? String)?.takeIf { it == "h" || it == "f" }.orEmpty(),
                        "age" to positive(x["age"], 10, 100), "height" to positive(x["height"], 100, 230), "weight" to positive(x["weight"], 25, 250),
                        "sport" to clampRound(x["sport"], 0, 30, 0),
                        "goal" to ((x["goal"] as? String)?.takeIf { it in setOf("perdre", "garder", "prendre") } ?: "garder"),
                    )
                },
            )
        }
        if (b.containsKey("kid") && b["kid"] != null) settings["kid"] = truthy(b["kid"])
        // régime et aliments exclus : les mêmes sur le robot et les téléphones de la maison
        if (b.containsKey("diet")) settings["diet"] = arr(b["diet"]).map { str(it) }.filter { it.matches(Regex("[a-z]{2,20}")) }.distinct().take(20)
        if (b.containsKey("fridge")) settings["fridge"] = arr(b["fridge"]).map { str(it).trim().take(40) }.filter { it.isNotEmpty() }.distinct().take(250)
        if (b.containsKey("exclude")) settings["exclude"] = arr(b["exclude"]).map { str(it).trim().lowercase().take(40) }.filter { it.isNotEmpty() }.distinct().take(40)
        rev++
        save()
        linkedMapOf("settings" to LinkedHashMap(settings))
    }

    fun weekJson(): Map<String, Any?> = synchronized(lock) { linkedMapOf("week" to week, "rev" to rev) }

    /** Mêmes bornes que POST /api/week du simulateur ; [exists] : la recette est connue du robot. */
    fun saveWeek(w0: Any?, exists: (String) -> Boolean): Long = synchronized(lock) {
        val w = w0.obj()
        fun ids(k: String) = arr(w[k]).filterIsInstance<String>().filter(exists).take(7)
        val course = w["course"].obj()
        week = linkedMapOf(
            "n" to clampRound(w["n"], 1, 7, 5), "people" to clampRound(w["people"], 1, 20, 2), "maxMin" to clampRound(w["maxMin"], 0, 240, 0),
            "ids" to ids("ids"), "locked" to ids("locked"),
            "checked" to arr(w["checked"]).map { str(it) }.take(300),
            "extra" to arr(w["extra"]).map { str(it).take(80) }.take(60),
            "healthy" to truthy(w["healthy"]),
            "themes" to arr(w["themes"]).filter { it is String && it in THEMES }.take(10),
            "course" to linkedMapOf("entree" to truthy(course["entree"]), "dessert" to truthy(course["dessert"])),
            "starters" to ids("starters"), "desserts" to ids("desserts"),
        )
        rev++
        save()
        rev
    }

    companion object {
        const val MAX_HISTORY = 300
        const val MAX_REMINDERS = 20
        private val THEMES = setOf("france", "medit", "asie", "orient", "ameriques", "reconfort", "famille", "vege", "poisson", "leger")
        private val rnd = SecureRandom()

        fun newTopic(): String {
            val b = ByteArray(9)
            rnd.nextBytes(b)
            return "bae-" + b.joinToString("") { "%02x".format(it) }
        }

        private fun arr(v: Any?): List<Any?> = v as? List<Any?> ?: emptyList()

        /** Number(v) de JavaScript (cas utiles) : NaN si illisible. */
        fun num(v: Any?): Double = when (v) {
            is Number -> v.toDouble()
            is Boolean -> if (v) 1.0 else 0.0
            is String -> if (v.isBlank()) 0.0 else v.trim().toDoubleOrNull() ?: Double.NaN
            null -> 0.0
            else -> Double.NaN
        }

        /** Math.max(lo, Math.min(hi, Math.round(+v) || def)). */
        fun clampRound(v: Any?, lo: Int, hi: Int, def: Int): Int {
            val d = num(v)
            val r = if (d.isNaN()) 0L else Math.round(d)
            return (if (r == 0L) def.toLong() else r).coerceIn(lo.toLong(), hi.toLong()).toInt()
        }

        private fun positive(v: Any?, lo: Int, hi: Int): Int {
            val d = num(v)
            return if (d > 0) Math.round(d).coerceIn(lo.toLong(), hi.toLong()).toInt() else 0
        }

        fun truthy(v: Any?): Boolean = when (v) {
            null, false -> false
            is Number -> v.toDouble() != 0.0 && !v.toDouble().isNaN()
            is String -> v.isNotEmpty()
            else -> true
        }

        fun str(v: Any?): String = when (v) {
            null -> ""
            is String -> v
            is Double -> app.toque.core.cook.BowlLoad.jsNumber(v)
            else -> v.toString()
        }

        private fun isoNow(): String {
            val f = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.ROOT)
            f.timeZone = java.util.TimeZone.getTimeZone("UTC")
            return f.format(java.util.Date())
        }
    }
}
