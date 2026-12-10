package app.toque.recipes

import app.toque.Http
import app.toque.Logbook
import app.toque.core.i18n.I18n
import app.toque.core.json.Json
import app.toque.core.json.obj
import app.toque.core.json.str
import app.toque.core.recipes.McOnline
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.RecipeTranslator
import java.net.URLEncoder
import java.util.Collections
import java.util.concurrent.Executors

/**
 * Traduction en ligne à la demande pour les recettes non intégrées (Lidl `web-*`, appli d'origine `mc-*`,
 * recettes créées/importées `user-*`) encore en français :
 * 1. pour une recette Lidl (`web-*`), demande d'abord la fiche officielle dans la langue cible à monsieur-cuisine.com ;
 * 2. sinon (ou si le serveur Lidl ne propose pas cette langue), traduit les champs manquants via l'API publique MyMemory ;
 * 3. enregistre le résultat en base SQLite (`translations`) pour que tous les prochains affichages soient instantanés et hors ligne.
 */
object OnlineTranslator {
    private val inFlight: MutableSet<String> = Collections.synchronizedSet(HashSet())
    private val exec = Executors.newSingleThreadExecutor { r ->
        Thread(r, "toque-translate").apply { priority = Thread.NORM_PRIORITY - 1; isDaemon = true }
    }

    fun upgradeAsync(repo: RecipeRepo, log: Logbook, id: String, targetLang: String = I18n.code, onDone: (Boolean) -> Unit = {}) {
        val lang = targetLang.substringBefore('-').lowercase()
        if (lang != "en" && lang != "de") { onDone(false); return }
        val key = "$lang:$id"
        if (!inFlight.add(key)) return
        exec.execute {
            val ok = try {
                translateNow(repo, log, id, lang, force = false)
            } catch (_: Throwable) {
                false
            } finally {
                inFlight.remove(key)
            }
            onDone(ok)
        }
    }

    fun translateNow(repo: RecipeRepo, log: Logbook, id: String, targetLang: String = I18n.code, force: Boolean = false): Boolean {
        val lang = targetLang.substringBefore('-').lowercase()
        if (lang != "en" && lang != "de") return false
        val canon = repo.getCanonical(id) ?: return false
        val hash = RecipeTranslator.hash(canon)
        if (!force && repo.cachedTranslation(id, lang, hash) != null) return true
        if (!RecipeTranslator.looksFrench(canon)) return false

        // 1. Fiche officielle Lidl dans la langue demandée
        val apiId = McOnline.apiIdOf(id)
        if (apiId != null) {
            try {
                val res = Http.get(McOnline.recipeUrl(apiId), McOnline.headers(McOnline.languageFor(lang)), timeoutMs = 12_000)
                val official = McOnline.parseRecipe(res.body)
                if (official != null && !RecipeTranslator.looksFrench(official)) {
                    val tr = RecipeTranslationFromOfficial(canon, official, lang, repo.phrasesFor(lang))
                    repo.saveTranslation(id, lang, hash, tr, "api")
                    return true
                }
            } catch (e: Throwable) {
                log.write("traduction", "Lidl $id ($lang) : ${e.message}")
            }
        }

        // 2. Traduction en ligne des chaînes absentes du dictionnaire embarqué
        return try {
            val phrases = repo.phrasesFor(lang)
            val missing = collectMissing(canon, phrases)
            val dict = if (missing.isEmpty()) emptyMap() else fetchTranslations(missing, lang)
            if (missing.isNotEmpty() && dict.isEmpty()) return false
            val combined = HashMap<String, String>(phrases.size + dict.size).apply {
                putAll(phrases)
                putAll(dict)
            }
            val tr = buildTranslation(canon, lang, combined)
            repo.saveTranslation(id, lang, hash, tr, "web")
            true
        } catch (e: Throwable) {
            log.write("traduction", "web $id ($lang) : ${e.message}")
            false
        }
    }

    private fun RecipeTranslationFromOfficial(
        canon: Recipe,
        official: Recipe,
        lang: String,
        phrases: Map<String, String>,
    ): RecipeTranslator.RecipeTranslation {
        val canonAll = canon.allIngredients
        val offAll = official.allIngredients
        val items = if (canonAll.size == offAll.size) {
            offAll.map { Item(it.unit, it.name, it.note) }
        } else {
            canonAll.map {
                Item(
                    RecipeTranslator.translateUnit(it.unit, lang, phrases),
                    RecipeTranslator.translateIngredient(it.name, lang, phrases),
                    RecipeTranslator.translateNote(it.note, lang, phrases),
                )
            }
        }
        val steps = if (canon.steps.size == official.steps.size) {
            official.steps.mapIndexed { i, s ->
                val wl = s.weigh?.label?.takeIf { it.isNotBlank() }
                    ?: canon.steps[i].weigh?.label?.let { RecipeTranslator.translateWeighLabel(it, lang, phrases) }
                    ?: ""
                RecipeTranslator.StepTranslation(s.text, wl)
            }
        } else {
            canon.steps.map { s ->
                RecipeTranslator.StepTranslation(
                    RecipeTranslator.translateStep(s.text, lang, phrases),
                    s.weigh?.label?.let { RecipeTranslator.translateWeighLabel(it, lang, phrases) } ?: "",
                )
            }
        }
        val groups = if (canon.ingredients.size == official.ingredients.size) {
            official.ingredients.map { it.title }
        } else {
            canon.ingredients.map { RecipeTranslator.translateTitle(it.title, lang, phrases) }
        }
        return RecipeTranslator.RecipeTranslation(
            title = official.title.ifBlank { RecipeTranslator.translateTitle(canon.title, lang, phrases) },
            notes = official.notes,
            groups = groups,
            items = items,
            steps = steps,
        )
    }

    private fun Item(u: String, n: String, o: String) = RecipeTranslator.ItemTranslation(u, n, o)

    private fun collectMissing(r: Recipe, phrases: Map<String, String>): List<String> {
        val seen = LinkedHashSet<String>()
        fun add(s: String) {
            val t = s.trim()
            if (t.isEmpty() || RecipeTranslator.lookupPhrase(t, phrases) != null) return
            if (t.all { !it.isLetter() }) return
            seen += t
        }
        add(r.title)
        if (r.notes.isNotBlank()) {
            for (p in r.notes.split("\n\n")) add(p)
        }
        for (g in r.ingredients) {
            add(g.title)
            for (it in g.items) {
                add(it.name)
                add(it.note)
            }
        }
        for (s in r.steps) {
            add(s.text)
            s.weigh?.label?.let { add(it) }
        }
        return seen.toList()
    }

    private fun buildTranslation(r: Recipe, lang: String, phrases: Map<String, String>): RecipeTranslator.RecipeTranslation {
        val title = RecipeTranslator.translateTitle(r.title, lang, phrases)
        val notes = if (r.notes.isBlank()) "" else r.notes.split("\n\n").joinToString("\n\n") { para ->
            val t = para.trim()
            RecipeTranslator.lookupPhrase(t, phrases) ?: RecipeTranslator.translateStep(t, lang, phrases)
        }
        val groups = r.ingredients.map { g ->
            if (g.title.isBlank()) "" else RecipeTranslator.lookupPhrase(g.title.trim(), phrases) ?: RecipeTranslator.translateTitle(g.title, lang, phrases)
        }
        val items = r.allIngredients.map { it ->
            RecipeTranslator.ItemTranslation(
                RecipeTranslator.translateUnit(it.unit, lang, phrases),
                RecipeTranslator.translateIngredient(it.name, lang, phrases),
                RecipeTranslator.translateNote(it.note, lang, phrases),
            )
        }
        val steps = r.steps.map { s ->
            RecipeTranslator.StepTranslation(
                if (s.text.isBlank()) "" else RecipeTranslator.translateStep(s.text, lang, phrases),
                s.weigh?.label?.let { RecipeTranslator.translateWeighLabel(it, lang, phrases) } ?: "",
            )
        }
        return RecipeTranslator.RecipeTranslation(title, notes, groups, items, steps)
    }

    private fun fetchTranslations(texts: List<String>, lang: String): Map<String, String> {
        val out = HashMap<String, String>(texts.size)
        var i = 0
        while (i < texts.size) {
            val batch = ArrayList<String>()
            var encodedLen = 0
            while (i < texts.size && batch.size < 4) {
                val item = texts[i].replace('\n', ' ').trim()
                val enc = URLEncoder.encode(item, "UTF-8").length
                if (batch.isNotEmpty() && encodedLen + enc + 3 > 420) break
                batch += item
                encodedLen += enc + 3
                i++
                if (enc > 320) break
            }
            if (batch.size == 1) {
                translateOne(batch[0], lang)?.let { out[batch[0]] = it }
            } else {
                val joined = batch.joinToString("\n")
                val res = translateOne(joined, lang)
                val lines = res?.split('\n')?.map { it.trim() }
                if (lines != null && lines.size == batch.size && lines.none { it.isEmpty() }) {
                    for (k in batch.indices) out[batch[k]] = lines[k]
                } else {
                    for (item in batch) translateOne(item, lang)?.let { out[item] = it }
                }
            }
        }
        return out
    }

    private fun translateOne(text: String, lang: String): String? {
        if (text.isBlank()) return text
        val q = URLEncoder.encode(text, "UTF-8")
        val url = "https://api.mymemory.translated.net/get?q=$q&langpair=fr|$lang"
        val res = try {
            Http.get(url, timeoutMs = 10_000)
        } catch (_: Throwable) {
            return null
        }
        return try {
            val m = Json.parse(res.body).obj()
            val status = (m["responseStatus"] as? Number)?.toInt() ?: 200
            if (status != 200) return null
            m["responseData"].obj().str("translatedText")?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        }
    }
}
