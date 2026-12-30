package app.toque.recipes

import app.toque.DataAlerts
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import app.toque.Prefs
import app.toque.core.cook.CookPlan
import app.toque.core.cook.StepAnalysis
import app.toque.core.cook.StepDoses
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.json.Json
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.RecipeCleaner
import app.toque.core.recipes.RecipeCodec
import app.toque.core.recipes.RecipeSource
import app.toque.core.recipes.RecipeTranslator
import app.toque.core.recipes.SearchIndex
import app.toque.core.recipes.TextNorm
import app.toque.web.RecipeClass
import app.toque.web.RecipeJson
import java.io.File
import java.util.concurrent.Executors

/**
 * Recettes Lidl copiées localement (SQLite), recettes Bae embarquées dans l'APK (assets/recettes/) et recettes
 * créées sur le téléphone (fichier JSON), + index de recherche en mémoire. Au chargement, tout passe par
 * [RecipeCleaner] (erreurs d'import corrigées, recettes hors limites du Connect écartées, doublons retirés).
 * L'appli fonctionne entièrement hors ligne ; seule la synchro passe par le réseau.
 */
class RecipeRepo(private val context: Context, private val prefs: Prefs = Prefs(context)) {
    private val helper = object : SQLiteOpenHelper(context, "recettes.db", null, 6) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE recipes (id TEXT PRIMARY KEY, title TEXT NOT NULL, json TEXT NOT NULL, updated INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE favorites (id TEXT PRIMARY KEY)")
            translationsTable(db)
            prepared(db)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) prepared(db) else if (oldVersion < 3) {
                // classement du téléphone, repris des résumés déjà calculés (rien à préparer à nouveau)
                for (col in listOf("theme TEXT NOT NULL DEFAULT ''", "cuisine TEXT NOT NULL DEFAULT ''", "plat TEXT NOT NULL DEFAULT ''", "stops INTEGER NOT NULL DEFAULT 0"))
                    db.execSQL("ALTER TABLE prepared ADD COLUMN $col")
                val rows = ArrayList<Pair<String, Map<*, *>>>()
                db.rawQuery("SELECT id, summary FROM prepared", null).use { c ->
                    while (c.moveToNext()) (Json.parse(c.getString(1)) as? Map<*, *>)?.let { rows += c.getString(0) to it }
                }
                for ((id, m) in rows) db.execSQL("UPDATE prepared SET theme = ?, cuisine = ?, plat = ?, stops = ? WHERE id = ?",
                    arrayOf<Any>(m["theme"]?.toString() ?: "", m["cuisine"]?.toString() ?: "", m["plat"]?.toString() ?: "", (m["stops"] as? Number)?.toInt() ?: 0, id))
            }
            // remplies à la prochaine préparation (PREPARE_VERSION a changé)
            if (oldVersion in 2..3) for (col in listOf("kw TEXT NOT NULL DEFAULT ''", "diets INTEGER NOT NULL DEFAULT 0", "difficulty INTEGER NOT NULL DEFAULT 1", "kcal INTEGER NOT NULL DEFAULT 0"))
                db.execSQL("ALTER TABLE prepared ADD COLUMN $col")
            if (oldVersion in 2..4) db.execSQL("ALTER TABLE prepared ADD COLUMN ings TEXT NOT NULL DEFAULT ''")
            if (oldVersion < 6) translationsTable(db)
        }

        private fun translationsTable(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS translations (id TEXT NOT NULL, lang TEXT NOT NULL, hash TEXT NOT NULL, json TEXT NOT NULL, source TEXT NOT NULL, PRIMARY KEY (id, lang))")
        }

        /** Catalogue nettoyé, prêt à chercher et à envoyer : calculé une fois, relu en quelques secondes au démarrage. */
        private fun prepared(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS prepared (ord INTEGER PRIMARY KEY, id TEXT NOT NULL UNIQUE, json TEXT NOT NULL, summary TEXT NOT NULL, " +
                "title TEXT NOT NULL, category TEXT NOT NULL, tags TEXT NOT NULL, source TEXT NOT NULL, minutes INTEGER NOT NULL, image TEXT NOT NULL, " +
                "machine INTEGER NOT NULL, norm TEXT NOT NULL, rating REAL NOT NULL, ratings INTEGER NOT NULL, terms TEXT NOT NULL, " +
                "theme TEXT NOT NULL DEFAULT '', cuisine TEXT NOT NULL DEFAULT '', plat TEXT NOT NULL DEFAULT '', stops INTEGER NOT NULL DEFAULT 0, " +
                "kw TEXT NOT NULL DEFAULT '', diets INTEGER NOT NULL DEFAULT 0, difficulty INTEGER NOT NULL DEFAULT 1, kcal INTEGER NOT NULL DEFAULT 0, ings TEXT NOT NULL DEFAULT '')")
            db.execSQL("CREATE TABLE IF NOT EXISTS meta (name TEXT PRIMARY KEY, value TEXT NOT NULL)")
        }
    }
    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "toque-recettes").apply { priority = Thread.NORM_PRIORITY - 1 } }
    private val main = Handler(Looper.getMainLooper())
    private val listeners = ArrayList<() -> Unit>()

    @Volatile var index: SearchIndex = SearchIndex(emptyList())
        private set
    @Volatile var loaded = false
        private set
    private val favorites = HashSet<String>()
    /** Recettes créées sur le téléphone, gardées en mémoire. */
    @Volatile private var memory: Map<String, Recipe> = emptyMap()
    /** Identifiants proposés (après nettoyage et dédoublonnage) ; null avant le premier chargement. */
    @Volatile private var visible: Set<String>? = null
    private val userFile: File get() = File(context.filesDir, "recettes-creees.json")
    private val userLock = Any()
    private var userRecipes: List<Recipe>? = null

    /** Régimes et saisons (mêmes règles que le téléphone). */
    val regimes: Regimes by lazy { Regimes(context.assets.open("robot/regimes.json").use { it.readBytes().toString(Charsets.UTF_8) }) }

    private val nutritionTable: Map<String, IntArray> by lazy {
        try {
            (Json.parse(context.assets.open("robot/nutrition.json").use { it.readBytes().toString(Charsets.UTF_8) }) as Map<*, *>).entries
                .associate { (k, v) -> k.toString() to (v as List<*>).map { (it as Number).toInt() }.toIntArray() }
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    /** Par portion : calories, glucides, lipides, protéines (données Lidl) ; null si inconnu. */
    fun nutrition(id: String): IntArray? = nutritionTable[id]

    // ------------------------------------------------------------------ profil : régime, allergies, mode enfant

    @Volatile private var profileRule: ((SearchIndex.Entry) -> Boolean)? = null

    /** À rappeler quand le profil change (écran du robot ou téléphone). */
    fun applyProfile(dietIds: List<String>, excluded: List<String>, kid: Boolean) {
        val bits = regimes.bits(dietIds)
        val words = excluded.mapNotNull { regimes.excluded(it) }
        val kidRe = Regex("piment|harissa|\\bvin\\b|rhum|alcool|cayenne")
        profileRule = if (bits == 0 && words.isEmpty() && !kid) null else { e ->
            // recette pas encore analysée (catalogue en préparation) : cachée, par prudence
            (bits == 0 || (e.kw.isNotEmpty() && e.diets and bits == bits)) &&
                (words.isEmpty() || (e.kw.isNotEmpty() && words.none { it.containsMatchIn(" " + e.kw + " ") })) &&
                (!kid || (e.difficulty <= 1 && !kidRe.containsMatchIn(e.kw)))
        }
        shownFor = null
        notifyChanged()
    }

    fun allowed(e: SearchIndex.Entry): Boolean = profileRule?.invoke(e) ?: true

    @Volatile private var shownFor: SearchIndex? = null
    private var shownList: List<SearchIndex.Entry> = emptyList()

    /** Recettes montrées à l'écran : le catalogue moins ce que le profil écarte. */
    fun shown(): List<SearchIndex.Entry> = synchronized(shownLock) {
        val i = index
        if (i !== shownFor) {
            val rule = profileRule
            shownList = if (rule == null) i.entries else i.entries.filter(rule)
            shownFor = i
        }
        shownList
    }

    private val shownLock = Any()

    /** Nouveautés Lidl (date de première vue, écrite par la synchro) : à part du catalogue préparé, rien n'est repréparé. */
    val news: NewRecipes by lazy { NewRecipes(File(context.filesDir, "nouveautes.json")) }

    /** Nouveautés que le profil laisse voir (régime, allergies, enfant), les plus récentes d'abord. */
    fun newsShown(max: Int = app.toque.core.recipes.Novelties.MAX_SHOWN): List<SearchIndex.Entry> = news.pick(shown(), max)

    val imagesDir: File get() = File(context.filesDir, "images").apply { mkdirs() }

    fun onChange(l: () -> Unit): () -> Unit {
        listeners += l
        return { listeners -= l }
    }

    private fun notifyChanged() = main.post { for (l in ArrayList(listeners)) l() }

    fun load() = exec.execute {
        // l'ancien catalogue préparé s'affiche tout de suite ; s'il a changé, il est refait derrière
        publish()
        if (signature() != storedSignature()) {
            prepare()
            publish()
        }
    }

    /** Recettes Bae embarquées : perso puis monde (ordre de préférence en cas de doublon). */
    private val bae: List<Recipe> by lazy {
        val out = ArrayList<Recipe>()
        for (name in listOf("toque-recettes-perso.json", "toque-recettes-monde.json")) {
            try {
                val text = context.assets.open("recettes/$name").use { it.readBytes().toString(Charsets.UTF_8) }
                out += RecipeCodec.decodeFile(text, RecipeSource.IMPORTED).first
            } catch (_: Exception) {
            }
        }
        out
    }

    private fun users(): List<Recipe> = synchronized(userLock) {
        userRecipes ?: loadUsers().also { userRecipes = it }
    }

    /** Fichier abîmé : mis de côté et version précédente relue ; recettes illisibles : copie gardée avant réécriture. */
    private fun loadUsers(): List<Recipe> {
        val safe = app.toque.core.io.SafeFile
        return when (val r = safe.read(userFile) { RecipeCodec.decodeFile(String(it, Charsets.UTF_8), RecipeSource.USER) }) {
            is app.toque.core.io.SafeFile.Loaded.Ok -> {
                val (list, bad) = r.value
                if (r.fromBackup) {
                    log("recettes créées : fichier abîmé mis de côté, version précédente relue")
                    DataAlerts.add(tr("Le fichier de tes recettes créées était abîmé : il a été mis de côté et la version précédente a été relue. Les dernières modifications peuvent manquer."))
                }
                if (bad > 0) {
                    safe.keepCopy(if (r.fromBackup) safe.backupOf(userFile) else userFile)
                    log("recettes créées : $bad illisibles, copie gardée")
                    DataAlerts.add(tr("%d recettes créées étaient illisibles : elles n'apparaissent pas, une copie du fichier a été gardée sur le robot.", bad))
                }
                list
            }
            is app.toque.core.io.SafeFile.Loaded.Broken -> {
                log("recettes créées illisibles, fichier mis de côté : ${r.cause}")
                // la liste vide n'est plus silencieuse : le propriétaire saura qu'une copie existe
                DataAlerts.add(tr("Tes recettes créées sont illisibles : le fichier a été mis de côté sur le robot (copie .bad), rien n'a été effacé. Ne crée pas de nouvelle recette avant de l'avoir fait récupérer."))
                emptyList()
            }
            app.toque.core.io.SafeFile.Loaded.Missing -> emptyList()
        }
    }

    private fun log(m: String) = (context.applicationContext as? app.toque.ToqueApp)?.log?.write("recettes", m)

    /** Change quand le catalogue, les recettes embarquées ou les règles de nettoyage changent. */
    private fun signature(): String {
        val db = helper.readableDatabase
        val rows = db.rawQuery("SELECT count(*), coalesce(max(updated), 0), coalesce(sum(length(json)), 0) FROM recipes", null).use { c ->
            c.moveToFirst(); "${c.getLong(0)}.${c.getLong(1)}.${c.getLong(2)}"
        }
        val embedded = listOf("toque-recettes-perso.json", "toque-recettes-monde.json").joinToString(".") {
            try { context.assets.open("recettes/$it").use { i -> i.available() }.toString() } catch (_: Exception) { "0" }
        }
        return "$PREPARE_VERSION|$rows|$embedded"
    }

    private fun storedSignature(): String? =
        helper.readableDatabase.rawQuery("SELECT value FROM meta WHERE name = 'signature'", null).use { c -> if (c.moveToFirst()) c.getString(0) else null }

    /** Nettoie tout le catalogue et l'enregistre prêt à l'emploi (long : environ une minute, une seule fois). */
    private fun prepare() {
        val t0 = System.currentTimeMillis()
        val sign = signature()
        val lidl = ArrayList<Recipe>()
        helper.readableDatabase.rawQuery("SELECT json FROM recipes", null).use { c ->
            while (c.moveToNext()) {
                lidl += try {
                    RecipeCodec.decode(c.getString(0), RecipeSource.IMPORTED)
                } catch (_: Exception) {
                    null
                } ?: continue
            }
        }
        // nettoyage + filtre + doublons (Bae d'abord, puis Lidl)
        val ready = try {
            RecipeCleaner.prepareAll(bae + lidl)
        } catch (e: Throwable) {
            // jamais d'appli bloquée par le nettoyage : catalogue brut (les limites restent vérifiées par Safety.kt)
            (context.applicationContext as? app.toque.ToqueApp)?.log?.error("recettes", "nettoyage impossible : $e")
            (bae + lidl).distinctBy { it.id }
        }
        lidl.clear()
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("prepared", null, null)
            for ((i, r) in ready.withIndex()) {
                val d = SearchIndex.docOf(r)
                val v = ContentValues()
                v.put("ord", i)
                v.put("id", r.id)
                v.put("json", RecipeCodec.encode(r.copy(favorite = false)))
                val sum = RecipeJson.summary(r, false)
                v.put("summary", Json.write(sum))
                v.put("theme", sum["theme"]?.toString() ?: "")
                v.put("cuisine", sum["cuisine"]?.toString() ?: "")
                v.put("plat", sum["plat"]?.toString() ?: "")
                v.put("stops", (sum["stops"] as? Number)?.toInt() ?: 0)
                val kw = regimes.keywords(r.allIngredients.map { it.name }, r.title)
                v.put("kw", kw)
                v.put("ings", r.allIngredients.joinToString("|") { it.name.substringBefore(',').substringBefore('(').replace('|', ' ').trim() })
                v.put("diets", regimes.mask(kw, r.tags))
                v.put("difficulty", r.difficulty)
                val kcal = nutrition(r.id)?.getOrNull(0) ?: 0
                v.put("kcal", if (Regimes.batchKcal(kcal, r.servings, sum["plat"]?.toString() ?: "")) 0 else kcal)
                v.put("title", r.title)
                v.put("category", r.category)
                v.put("tags", r.tags.joinToString(TAG_SEP))
                v.put("source", r.source.name)
                v.put("minutes", r.totalMinutes)
                v.put("image", r.image)
                v.put("machine", r.machineSteps)
                v.put("norm", d.entry.normTitle)
                v.put("rating", r.rating)
                v.put("ratings", r.ratingCount)
                v.put("terms", d.terms)
                db.insertWithOnConflict("prepared", null, v, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.execSQL("INSERT OR REPLACE INTO meta (name, value) VALUES ('signature', ?)", arrayOf(sign))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        log("${ready.size} recettes préparées en ${System.currentTimeMillis() - t0} ms")
    }

    private val phraseLock = Any()
    private var phraseLang = ""
    private var phraseMap: Map<String, String> = emptyMap()

    fun translateEnabled(): Boolean = prefs.translateRecipes && (I18n.code == "en" || I18n.code == "de")

    fun phrasesFor(lang: String = I18n.code): Map<String, String> = synchronized(phraseLock) {
        val code = lang.substringBefore('-').lowercase()
        if (code != "en" && code != "de") return emptyMap()
        if (phraseLang == code) return phraseMap
        phraseLang = code
        phraseMap = try {
            val txt = context.assets.open("recettes/phrases-$code.json").use { it.readBytes().toString(Charsets.UTF_8) }
            RecipeTranslator.decodePhrases(txt)
        } catch (_: Throwable) {
            emptyMap()
        }
        phraseMap
    }

    fun cachedTranslation(id: String, lang: String, hash: String): RecipeTranslator.RecipeTranslation? {
        val code = lang.substringBefore('-').lowercase()
        if (code != "en" && code != "de") return null
        return helper.readableDatabase.rawQuery(
            "SELECT hash, json FROM translations WHERE id = ? AND lang = ?",
            arrayOf(id, code),
        ).use { c ->
            if (!c.moveToFirst()) return@use null
            if (c.getString(0) != hash) return@use null
            RecipeTranslator.decode(c.getString(1))
        }
    }

    fun hasCachedTranslation(id: String, lang: String = I18n.code): Boolean {
        val r = getCanonical(id) ?: return false
        return cachedTranslation(id, lang, RecipeTranslator.hash(r)) != null
    }

    fun saveTranslation(id: String, lang: String, hash: String, t: RecipeTranslator.RecipeTranslation, source: String) {
        val code = lang.substringBefore('-').lowercase()
        if (code != "en" && code != "de") return
        val json = RecipeTranslator.encode(t)
        exec.submit {
            val db = helper.writableDatabase
            val v = ContentValues()
            v.put("id", id)
            v.put("lang", code)
            v.put("hash", hash)
            v.put("json", json)
            v.put("source", source)
            db.insertWithOnConflict("translations", null, v, SQLiteDatabase.CONFLICT_REPLACE)
            publish()
        }.get()
    }

    fun needsOnlineTranslation(id: String, lang: String = I18n.code): Boolean {
        val code = lang.substringBefore('-').lowercase()
        if (!prefs.translateRecipes || (code != "en" && code != "de")) return false
        if (id.startsWith("perso-") || id.startsWith("monde-")) return false
        val r = getCanonical(id) ?: return false
        if (!RecipeTranslator.looksFrench(r)) return false
        return cachedTranslation(id, code, RecipeTranslator.hash(r)) == null
    }

    /** Recharge l'affichage et l'index (après changement de langue ou de réglage de traduction), sans tout recalculer. */
    fun reloadDisplay() {
        exec.execute { publish() }
    }

    private fun translateDisplay(r: Recipe, lang: String = I18n.code): Recipe {
        val phrases = phrasesFor(lang)
        val cached = cachedTranslation(r.id, lang, RecipeTranslator.hash(r))
        return RecipeTranslator.translate(r, lang, phrases, cached)
    }

    private fun loadCachedSummaries(db: SQLiteDatabase, lang: String): Map<String, Pair<String, List<String>>> {
        if (lang != "en" && lang != "de") return emptyMap()
        val out = HashMap<String, Pair<String, List<String>>>()
        db.rawQuery("SELECT id, json FROM translations WHERE lang = ?", arrayOf(lang)).use { c ->
            while (c.moveToNext()) {
                val t = RecipeTranslator.decode(c.getString(1)) ?: continue
                if (t.title.isNotBlank() || t.items.isNotEmpty()) {
                    out[c.getString(0)] = t.title to t.items.map { it.name }
                }
            }
        }
        return out
    }

    fun cachedIngredientNames(lang: String = I18n.code): Map<String, List<String>> =
        loadCachedSummaries(helper.readableDatabase, lang).mapValues { it.value.second }

    private fun enrichTerms(baseTerms: String, origTitle: String, dispTitle: String, translatedIngs: List<String>): String {
        val titleExtra = if (dispTitle != origTitle) TextNorm.tokens(dispTitle).joinToString(" ") else ""
        val ingExtra = if (translatedIngs.isNotEmpty()) translatedIngs.flatMap { TextNorm.tokens(it) }.distinct().joinToString(" ") else ""
        if (titleExtra.isEmpty() && ingExtra.isEmpty()) return baseTerms
        val parts = baseTerms.split('|').toMutableList()
        while (parts.size < 4) parts.add("")
        if (titleExtra.isNotEmpty()) parts[0] = (parts[0] + " " + titleExtra).trim()
        if (ingExtra.isNotEmpty()) parts[2] = (parts[2] + " " + ingExtra).trim()
        return parts.joinToString("|")
    }

    /** Charge le catalogue préparé et les recettes créées. */
    private fun publish() {
        val t0 = System.currentTimeMillis()
        val db = helper.readableDatabase
        val translate = translateEnabled()
        val lang = I18n.code
        val phrases = if (translate) phrasesFor(lang) else emptyMap()
        val cachedMap = if (translate) loadCachedSummaries(db, lang) else emptyMap()
        val favs = HashSet<String>()
        db.rawQuery("SELECT id FROM favorites", null).use { c -> while (c.moveToNext()) favs += c.getString(0) }
        val docs = ArrayList<SearchIndex.Doc>(2100)
        db.rawQuery("SELECT id, title, category, tags, source, minutes, image, machine, norm, rating, ratings, terms, theme, cuisine, plat, stops, kw, diets, difficulty, kcal, ings FROM prepared ORDER BY ord", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val rawTitle = c.getString(1)
                val source = try { RecipeSource.valueOf(c.getString(4)) } catch (_: Exception) { RecipeSource.IMPORTED }
                val kw = c.getString(16)
                val cached = cachedMap[id]
                val dispTitle = if (!translate) rawTitle else cached?.first?.takeIf { it.isNotBlank() }
                    ?: if (RecipeTranslator.looksFrenchText("$rawTitle $kw")) RecipeTranslator.translateTitle(rawTitle, lang, phrases) else rawTitle
                val transIngs = if (!translate) emptyList() else cached?.second?.filter { it.isNotBlank() }
                    ?: if (RecipeTranslator.looksFrenchText("$rawTitle $kw")) c.getString(20).split('|').filter { it.isNotBlank() }.map { RecipeTranslator.translateIngredient(it, lang, phrases) } else emptyList()
                val terms = if (!translate) c.getString(11) else enrichTerms(c.getString(11), rawTitle, dispTitle, transIngs)
                docs += SearchIndex.Doc(SearchIndex.Entry(id, dispTitle, c.getString(2), c.getString(3).split(TAG_SEP).filter { it.isNotEmpty() },
                    id in favs, source, c.getInt(5), c.getString(6), c.getInt(7), TextNorm.normalize(dispTitle), c.getDouble(9), c.getInt(10),
                    c.getString(12), c.getString(13), c.getString(14), c.getInt(15),
                    kw, c.getInt(17), c.getInt(18), c.getInt(19)), terms)
            }
        }
        // jamais préparé (premier lancement) : on attend la préparation plutôt que d'afficher un catalogue vide
        if (docs.isEmpty() && storedSignature() == null) return
        val ids = docs.mapTo(HashSet()) { it.entry.id }
        val created = users().filter { ids.add(it.id) }
        for (r in created) {
            val disp = if (translate) translateDisplay(r, lang) else r
            val d = SearchIndex.docOf(disp.copy(favorite = r.id in favs))
            val k = RecipeClass.classify(r)
            val kw = regimes.keywords(r.allIngredients.map { it.name }, r.title)
            val e = d.entry
            val terms = if (!translate || disp === r) d.terms else enrichTerms(d.terms, r.title, disp.title, r.allIngredients.map { it.name })
            docs += SearchIndex.Doc(SearchIndex.Entry(e.id, e.title, e.category, e.tags, e.favorite, e.source, e.totalMinutes, e.image, e.machineSteps, e.normTitle,
                e.rating, e.ratingCount, k.theme, k.cuisine, k.plat, RecipeJson.analyze(r).stops, kw, regimes.mask(kw, r.tags), r.difficulty), terms)
        }
        memory = created.associateBy { it.id }
        visible = ids
        synchronized(favorites) {
            favorites.clear()
            favorites += favs
        }
        index = SearchIndex(SearchIndex.Docs(docs))
        loaded = true
        log("${docs.size} recettes chargées en ${System.currentTimeMillis() - t0} ms")
        notifyChanged()
    }

    private fun rebuild() {
        if (signature() != storedSignature()) prepare()
        publish()
    }

    /** Liste JSON des résumés (téléphones), sans relire chaque recette. */
    fun summariesJson(index: SearchIndex): String {
        val fav = HashSet<String>()
        for (en in index.entries) if (en.favorite) fav += en.id
        val translate = translateEnabled()
        val lang = I18n.code
        val phrases = if (translate) phrasesFor(lang) else emptyMap()
        val cachedMap = if (translate) loadCachedSummaries(helper.readableDatabase, lang) else emptyMap()
        val sb = StringBuilder(1_000_000).append("{\"recipes\":[")
        var first = true
        fun addRaw(id: String, summary: String) {
            if (!first) sb.append(',')
            first = false
            if (id in fav) sb.append(summary, 0, summary.length - 1).append(",\"favorite\":true}") else sb.append(summary)
        }
        fun addTranslated(id: String, summary: String, rawTitle: String, rawIngs: String, kw: String) {
            val cached = cachedMap[id]
            val isFr = RecipeTranslator.looksFrenchText("$rawTitle $kw")
            if (cached == null && !isFr) { addRaw(id, summary); return }
            val m = (Json.parse(summary) as? Map<*, *>)?.let { LinkedHashMap<Any?, Any?>(it) } ?: run { addRaw(id, summary); return }
            val dispTitle = cached?.first?.takeIf { it.isNotBlank() } ?: RecipeTranslator.translateTitle(rawTitle, lang, phrases)
            val ingList = rawIngs.split('|').filter { it.isNotBlank() }
            val cachedIngs = cached?.second
            val dispIngs = ingList.take(30).mapIndexed { idx, s ->
                cachedIngs?.getOrNull(idx)?.takeIf { it.isNotBlank() } ?: RecipeTranslator.translateIngredient(s, lang, phrases)
            }
            val origShort = ingList.take(30)
            m["title"] = dispTitle
            m["ing"] = dispIngs
            if (dispIngs != origShort) m["ingOrig"] = origShort
            if (kw.isNotBlank()) m["keywords"] = kw
            if (id in fav) m["favorite"] = true
            if (!first) sb.append(',')
            first = false
            sb.append(Json.write(m))
        }
        helper.readableDatabase.rawQuery("SELECT id, summary, title, ings, kw FROM prepared ORDER BY ord", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val summary = c.getString(1)
                if (!translate) addRaw(id, summary) else addTranslated(id, summary, c.getString(2), c.getString(3), c.getString(4))
            }
        }
        for (r in memory.values) {
            if (!translate) {
                addRaw(r.id, Json.write(RecipeJson.summary(r, false)))
            } else {
                val disp = translateDisplay(r, lang)
                val sum = RecipeJson.summary(disp, r.id in fav)
                if (disp !== r) {
                    sum["keywords"] = regimes.keywords(r.allIngredients.map { it.name }, r.title)
                    val origShort = r.allIngredients.map { it.name }.take(30)
                    if (sum["ing"] != origShort) sum["ingOrig"] = origShort
                }
                if (!first) sb.append(',')
                first = false
                sb.append(Json.write(sum))
            }
        }
        return sb.append("]}").toString()
    }

    val count: Int get() = index.entries.size

    /** Recette canonique (langue d'origine, pour l'analyse de sécurité, les courses, le régime et l'édition). */
    fun getCanonical(id: String): Recipe? {
        memory[id]?.let { return it.copy(favorite = isFavorite(id)) }
        val v = visible
        if (v != null && id !in v) return null   // écartée au nettoyage (hors limites, doublon…)
        helper.readableDatabase.rawQuery("SELECT json FROM prepared WHERE id = ?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) return null
            val r = try {
                RecipeCodec.decode(c.getString(0), RecipeSource.IMPORTED)
            } catch (_: Exception) {
                null
            } ?: return null
            return r.copy(favorite = isFavorite(id))
        }
    }

    /** Lecture d'une recette pour l'affichage (traduite si l'option est active). */
    fun get(id: String): Recipe? {
        val raw = getCanonical(id) ?: return null
        return if (translateEnabled()) translateDisplay(raw) else raw
    }

    fun plan(id: String): CookPlan? {
        val raw = getCanonical(id) ?: return null
        val base = StepAnalysis.plan(raw)
        if (!translateEnabled()) return base
        val disp = translateDisplay(raw)
        return if (disp === raw) base else RecipeTranslator.translatePlan(base, disp)
    }

    fun plan(displayRecipe: Recipe): CookPlan {
        val raw = getCanonical(displayRecipe.id) ?: return StepAnalysis.plan(displayRecipe)
        val base = StepAnalysis.plan(raw)
        return if (displayRecipe === raw || !translateEnabled()) base else RecipeTranslator.translatePlan(base, displayRecipe)
    }

    fun doses(id: String, stepIndex: Int, scale: Double = 1.0): List<StepDoses.Dose> {
        val raw = getCanonical(id) ?: return emptyList()
        val base = StepDoses.of(raw, stepIndex, scale)
        if (!translateEnabled() || base.isEmpty()) return base
        val disp = translateDisplay(raw)
        return if (disp === raw) base else RecipeTranslator.translateDoses(raw, disp, base)
    }

    /** Recette créée sur le téléphone (déjà validée) : enregistrée dans un fichier, puis l'index est refait. */
    fun userIds(): List<String> = users().map { it.id }

    fun saveUser(r: Recipe) = editUsers { list -> list.filter { it.id != r.id } + r }

    fun deleteUser(id: String) = editUsers { list -> list.filter { it.id != id } }

    private fun editUsers(change: (List<Recipe>) -> List<Recipe>) {
        exec.submit {
            synchronized(userLock) {
                val next = change(users())
                userRecipes = next
                app.toque.core.io.SafeFile.writeText(userFile, RecipeCodec.encodeFile(next))
            }
            rebuild()
        }.get()
    }

    fun isFavorite(id: String): Boolean = synchronized(favorites) { id in favorites }

    fun setFavorite(id: String, favorite: Boolean) {
        favoritesRev++
        synchronized(favorites) { if (favorite) favorites += id else favorites -= id }
        exec.execute {
            val db = helper.writableDatabase
            if (favorite) db.execSQL("INSERT OR IGNORE INTO favorites (id) VALUES (?)", arrayOf(id))
            else db.execSQL("DELETE FROM favorites WHERE id = ?", arrayOf(id))
            index = index.withFavorites(synchronized(favorites) { HashSet(favorites) })
            notifyChanged()
        }
    }

    /** Ajoute ou met à jour des recettes (favoris conservés). [rebuild] : recharger l'index tout de suite. */
    fun upsertAll(recipes: List<Recipe>, rebuild: Boolean = true) {
        exec.submit {
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                val now = System.currentTimeMillis()
                for (r in recipes) {
                    val json = RecipeCodec.encode(r.copy(favorite = false))
                    // inchangée : rien à écrire, donc pas de catalogue à préparer à nouveau (2 min de calcul)
                    val same = db.rawQuery("SELECT 1 FROM recipes WHERE id = ? AND json = ?", arrayOf(r.id, json)).use { it.moveToFirst() }
                    if (same) continue
                    val v = ContentValues()
                    v.put("id", r.id)
                    v.put("title", r.title)
                    v.put("json", json)
                    v.put("updated", now)
                    db.insertWithOnConflict("recipes", null, v, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            if (rebuild) rebuild()
        }.get()
    }

    /** Identifiants de toutes les recettes enregistrées. */
    fun ids(): Set<String> = exec.submit<Set<String>> {
        val out = HashSet<String>()
        helper.readableDatabase.rawQuery("SELECT id FROM recipes", null).use { c -> while (c.moveToNext()) out += c.getString(0) }
        out
    }.get()

    /** Supprime les recettes absentes de [keep] (catalogue miroir de la source). */
    fun removeAllExcept(keep: Set<String>, rebuild: Boolean = true) {
        exec.submit {
            val db = helper.writableDatabase
            val gone = ArrayList<String>()
            db.rawQuery("SELECT id FROM recipes", null).use { c -> while (c.moveToNext()) c.getString(0).let { if (it !in keep) gone += it } }
            db.beginTransaction()
            try {
                for (id in gone) db.delete("recipes", "id = ?", arrayOf(id))
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            if (rebuild) rebuild()
        }.get()
    }

    /** Recharge l'index de recherche (après des mises à jour sans [rebuild]). */
    fun refresh() {
        exec.submit { rebuild() }.get()
    }

    /** Noms d'ingrédients de chaque recette (Mon frigo). Hors du fil principal. */
    fun ingredientNames(): Map<String, List<String>> {
        val m = HashMap<String, List<String>>(2048)
        helper.readableDatabase.rawQuery("SELECT id, ings FROM prepared", null).use { c ->
            while (c.moveToNext()) m[c.getString(0)] = c.getString(1).split('|')
        }
        for (r in memory.values) if (r.id !in m) m[r.id] = r.allIngredients.map { it.name.substringBefore(',').substringBefore('(').trim() }
        return m
    }

    /** Change à chaque favori ajouté ou retiré. */
    @Volatile var favoritesRev = 0
        private set

    private val filesSeen = java.util.concurrent.ConcurrentHashMap<String, File>()

    fun imageFile(name: String): File? = if (name.isBlank()) null else filesSeen["i$name"] ?: findImage(name)?.also { filesSeen["i$name"] = it }

    private fun findImage(name: String): File? {
        val clean = photoName(name)
        for (candidate in listOf("large-$clean", clean, "small-$clean")) {
            val f = File(imagesDir, candidate)
            if (f.exists() && f.length() > 0) return f
        }
        return null
    }

    /** Petite photo d'abord (listes), sinon la grande. */
    fun thumbFile(name: String): File? = if (name.isBlank()) null else filesSeen["t$name"] ?: findThumb(name)?.also { filesSeen["t$name"] = it }

    private fun findThumb(name: String): File? {
        val f = File(imagesDir, "small-" + photoName(name))
        return if (f.exists() && f.length() > 0) f else imageFile(name)
    }

    fun runInBackground(block: () -> Unit) = exec.execute(block)

    /** Photos en ligne des recettes Bae embarquées : téléchargées une fois sur le robot, puis servies sans internet. */
    fun baePhotoUrls(): List<String> = bae.mapNotNull { r -> r.image.takeIf { it.startsWith("https://") || it.startsWith("http://") } }.distinct()

    companion object {
        /** Nom du fichier local d'une photo : dernier segment de l'adresse, sans « ?… » (paramètres de Wikimedia). */
        /** À augmenter quand RecipeCleaner, le résumé ou l'index changent : le catalogue est alors préparé à nouveau. */
        private const val PREPARE_VERSION = 4
        private const val TAG_SEP = "\u0001"

        fun photoName(url: String): String = url.substringAfterLast('/').substringBefore('?')
    }
}
