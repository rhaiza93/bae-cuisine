package app.toque.core.recipes

import app.toque.core.cook.CookPlan
import app.toque.core.cook.CookStep
import app.toque.core.cook.Norm
import app.toque.core.cook.StepDoses
import app.toque.core.json.Json
import app.toque.core.json.list
import app.toque.core.json.obj
import app.toque.core.json.str

/**
 * Traduction des recettes (titre, notes, groupes, ingrédients, étapes) en anglais ou en allemand :
 * - priorité à une traduction mise en cache par recette (issue de l'API Lidl ou d'une traduction en ligne),
 * - puis dictionnaire embarqué (couvrant 100 % des recettes Bae et les formulations courantes),
 * - enfin traducteur culinaire hors ligne par règles et lexique pour les recettes importées/Lidl.
 *
 * Les réglages machine, pesées (grammes), catégories internes et analyses d'arrêts [StepAnalysis] restent
 * basés sur la recette canonique pour ne jamais altérer la sécurité ni la logique de cuisson.
 */
object RecipeTranslator {
    data class ItemTranslation(val unit: String = "", val name: String = "", val note: String = "")
    data class StepTranslation(val text: String = "", val weighLabel: String = "")
    data class RecipeTranslation(
        val title: String = "",
        val notes: String = "",
        val groups: List<String> = emptyList(),
        val items: List<ItemTranslation> = emptyList(),
        val steps: List<StepTranslation> = emptyList(),
    )

    fun decodePhrases(json: String): Map<String, String> {
        val raw = Json.parse(json) as? Map<*, *> ?: return emptyMap()
        val out = HashMap<String, String>(raw.size * 2)
        for ((k, v) in raw) {
            val ks = k?.toString()?.trim() ?: continue
            val vs = v?.toString()?.trim() ?: continue
            if (ks.isNotEmpty() && vs.isNotEmpty()) out[ks] = vs
        }
        return out
    }

    fun hash(r: Recipe): String {
        val sb = StringBuilder(512)
        sb.append(r.title).append('|').append(r.notes).append('|')
        for (g in r.ingredients) {
            sb.append(g.title).append(':')
            for (it in g.items) sb.append(it.unit).append('/').append(it.name).append('/').append(it.note).append(';')
        }
        sb.append('|')
        for (s in r.steps) sb.append(s.text).append('#').append(s.weigh?.label ?: "").append(';')
        var h = -0x340d631bL
        for (i in 0 until sb.length) {
            h = h xor sb[i].code.toLong()
            h *= 0x100000001b3L
        }
        return java.lang.Long.toHexString(h)
    }

    fun encode(t: RecipeTranslation): String = Json.write(
        linkedMapOf<String, Any?>(
            "title" to t.title,
            "notes" to t.notes,
            "groups" to t.groups,
            "items" to t.items.map { linkedMapOf("u" to it.unit, "n" to it.name, "o" to it.note) },
            "steps" to t.steps.map { linkedMapOf("t" to it.text, "w" to it.weighLabel) },
        ),
    )

    fun decode(json: String): RecipeTranslation? = try {
        val m = Json.parse(json).obj()
        RecipeTranslation(
            title = m.str("title").orEmpty(),
            notes = m.str("notes").orEmpty(),
            groups = m["groups"].list().map { it?.toString().orEmpty() },
            items = m["items"].list().map { any ->
                val o = any.obj()
                ItemTranslation(o.str("u").orEmpty(), o.str("n").orEmpty(), o.str("o").orEmpty())
            },
            steps = m["steps"].list().map { any ->
                val o = any.obj()
                StepTranslation(o.str("t").orEmpty(), o.str("w").orEmpty())
            },
        )
    } catch (_: Throwable) {
        null
    }

    private val FR_MARKERS = Regex(
        "\\b(dans le bol|gobelet|faire revenir|ajouter|mettre|verser|melanger|mélanger|petrir|pétrir|laisser|reserver|réserver|couper|" +
            "eplucher|éplucher|gousses?|oignons?|pommes? de terre|huile d['’]|beurre|farine|sucre|poivre|pincee|pincée|" +
            "pendant|avec|sans|c\\. ?[àa] ?[sc]|cuill[eè]res?)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val EN_MARKERS = Regex(
        "\\b(in the bowl|into the bowl|measuring cup|tbsp|tsp|tablespoon|teaspoon|garlic cloves?|add the|put the|pour the|simmer|knead|blend|chop|onions?|butter|flour|sugar)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val DE_MARKERS = Regex(
        "\\b(in den (mix)?topf|messbecher|zugeben|hinzufügen|hinzufugen|verrühren|verruhren|andünsten|andunsten|pürieren|purieren|zerkleinern|kneten|köcheln|kocheln|zwiebeln?|knoblauch|butter|mehl|zucker|prise)\\b|[äöüß]",
        RegexOption.IGNORE_CASE,
    )

    /** Vrai si la recette semble rédigée en français (évite de retraduire une fiche Lidl déjà téléchargée en EN/DE). */
    fun looksFrench(r: Recipe): Boolean {
        val sample = buildString(1024) {
            append(r.title).append(' ')
            r.allIngredients.take(12).forEach { append(it.unit).append(' ').append(it.name).append(' ').append(it.note).append(' ') }
            r.steps.take(6).forEach { append(it.text).append(' ') }
        }
        return looksFrenchText(sample)
    }

    fun looksFrenchText(sample: String): Boolean {
        if (sample.isBlank()) return false
        val fr = FR_MARKERS.findAll(sample).count() +
            (if (sample.any { it in "éèêàçœÉÈÊÀÇŒ" }) 2 else 0)
        val nonFr = EN_MARKERS.findAll(sample).count() + DE_MARKERS.findAll(sample).count() * 2
        return fr >= 2 && fr >= nonFr
    }

    fun translate(
        r: Recipe,
        lang: String,
        phrases: Map<String, String> = emptyMap(),
        cached: RecipeTranslation? = null,
    ): Recipe {
        val code = lang.substringBefore('-').lowercase()
        if (code == "fr" || (code != "en" && code != "de")) return r
        if (cached != null) return applyCached(r, code, phrases, cached)
        if (!looksFrench(r)) return r

        val title = translateTitle(r.title, code, phrases)
        val notes = if (r.notes.isBlank()) "" else translateNoteBlock(r.notes, code, phrases)
        val groups = r.ingredients.map { g ->
            val gt = if (g.title.isBlank()) "" else translatePhraseOrRule(g.title, code, phrases, ::translateTitle)
            val items = g.items.map { it ->
                Ingredient(
                    qty = it.qty,
                    unit = translateUnit(it.unit, code, phrases),
                    name = translateIngredient(it.name, code, phrases),
                    note = translateNote(it.note, code, phrases),
                )
            }
            IngredientGroup(gt, items)
        }
        val steps = r.steps.map { s ->
            val st = if (s.text.isBlank()) "" else translateStep(s.text, code, phrases)
            val sw = s.weigh?.let { w -> w.copy(label = translateWeighLabel(w.label, code, phrases)) }
            s.copy(text = st, weigh = sw)
        }
        return r.copy(title = title, notes = notes, ingredients = groups, steps = steps)
    }

    private fun applyCached(r: Recipe, code: String, phrases: Map<String, String>, c: RecipeTranslation): Recipe {
        var idx = 0
        val groups = r.ingredients.mapIndexed { gi, g ->
            val gt = c.groups.getOrNull(gi)?.takeIf { it.isNotBlank() }
                ?: if (g.title.isBlank()) "" else translatePhraseOrRule(g.title, code, phrases, ::translateTitle)
            val items = g.items.map { it ->
                val trItem = c.items.getOrNull(idx++)
                Ingredient(
                    qty = it.qty,
                    unit = trItem?.unit?.takeIf { s -> s.isNotBlank() || it.unit.isBlank() } ?: translateUnit(it.unit, code, phrases),
                    name = trItem?.name?.takeIf { s -> s.isNotBlank() } ?: translateIngredient(it.name, code, phrases),
                    note = trItem?.note?.takeIf { s -> s.isNotBlank() || it.note.isBlank() } ?: translateNote(it.note, code, phrases),
                )
            }
            IngredientGroup(gt, items)
        }
        val steps = r.steps.mapIndexed { si, s ->
            val trStep = c.steps.getOrNull(si)
            val text = trStep?.text?.takeIf { it.isNotBlank() } ?: if (s.text.isBlank()) "" else translateStep(s.text, code, phrases)
            val w = s.weigh?.let { origW ->
                val lbl = trStep?.weighLabel?.takeIf { it.isNotBlank() } ?: translateWeighLabel(origW.label, code, phrases)
                origW.copy(label = lbl)
            }
            s.copy(text = text, weigh = w)
        }
        val title = c.title.ifBlank { translateTitle(r.title, code, phrases) }
        val notes = if (r.notes.isBlank()) "" else c.notes.ifBlank { translateNoteBlock(r.notes, code, phrases) }
        return r.copy(title = title, notes = notes, ingredients = groups, steps = steps)
    }

    /** Plan de cuisson : garde les arrêts/sécurité du plan canonique, remplace titre, textes d'étapes et labels de pesée. */
    fun translatePlan(canonicalPlan: CookPlan, translated: Recipe): CookPlan {
        val steps = canonicalPlan.steps.mapIndexed { i, cs ->
            val ts = translated.steps.getOrNull(i) ?: return@mapIndexed cs
            CookStep(
                text = ts.text.ifBlank { cs.text },
                machine = cs.machine,
                weigh = ts.weigh ?: cs.weigh,
                stop = cs.stop,
                hot = cs.hot,
                timerMinutes = cs.timerMinutes,
                origText = cs.text,
                origWeighLabel = cs.weigh?.label ?: "",
            )
        }
        return CookPlan(canonicalPlan.id, translated.title, steps, canonicalPlan.hotBlend, canonicalPlan.stops, origTitle = canonicalPlan.title)
    }

    /** Doses d'étape : appariement fait sur la recette canonique, noms et unités remplacés par la recette traduite. */
    fun translateDoses(canonical: Recipe, translated: Recipe, doses: List<StepDoses.Dose>): List<StepDoses.Dose> {
        if (doses.isEmpty() || canonical === translated) return doses
        val origAll = canonical.allIngredients
        val dispAll = translated.allIngredients
        if (origAll.size != dispAll.size) return doses
        return doses.map { d ->
            val idx = origAll.indexOfFirst { it === d.ingredient || it == d.ingredient }
            if (idx !in dispAll.indices) return@map d
            val ti = dispAll[idx]
            val q = if (d.ingredient.unit.isNotBlank() && ti.unit.isNotBlank() && d.qty.endsWith(d.ingredient.unit.trim())) {
                d.qty.dropLast(d.ingredient.unit.trim().length) + ti.unit.trim()
            } else d.qty
            val n = ti.name.substringBefore(',').substringBefore('(').trim().ifBlank { d.name }
            StepDoses.Dose(ti, q, n, d.total)
        }
    }

    fun lookupPhrase(text: String, phrases: Map<String, String>): String? {
        val t = text.trim()
        if (t.isEmpty() || phrases.isEmpty()) return null
        phrases[t]?.let { return it }
        val noDot = t.removeSuffix(".")
        if (noDot != t) phrases[noDot]?.let { return if (it.endsWith('.')) it else "$it." }
        return null
    }

    private inline fun translatePhraseOrRule(
        text: String,
        lang: String,
        phrases: Map<String, String>,
        fallback: (String, String, Map<String, String>) -> String,
    ): String = lookupPhrase(text, phrases) ?: fallback(text, lang, phrases)

    fun translateTitle(raw: String, lang: String, phrases: Map<String, String>): String {
        val t = raw.trim()
        if (t.isEmpty() || lang == "fr") return t
        lookupPhrase(t, phrases)?.let { return it }
        return applyLexicon(t, lang, titleCase = true)
    }

    fun translateWeighLabel(raw: String, lang: String, phrases: Map<String, String>): String {
        val t = raw.trim()
        if (t.isEmpty() || lang == "fr") return t
        lookupPhrase(t, phrases)?.let { return it }
        return translateIngredient(t, lang, phrases).replaceFirstChar { it.uppercaseChar() }
    }

    fun translateUnit(raw: String, lang: String, phrases: Map<String, String>): String {
        val t = raw.trim()
        if (t.isEmpty() || lang == "fr") return t
        lookupPhrase(t, phrases)?.let { return it }
        val key = Norm.of(t).replace(".", "").replace("  ", " ").trim()
        val pair = UNITS[key] ?: UNITS[key.removeSuffix("s")]
        if (pair != null) return if (lang == "de") pair.second else pair.first
        return t
    }

    fun translateIngredient(raw: String, lang: String, phrases: Map<String, String>): String {
        val t = raw.trim()
        if (t.isEmpty() || lang == "fr") return t
        lookupPhrase(t, phrases)?.let { return it }
        lookupPhrase(t.lowercase(), phrases)?.let { return if (t[0].isUpperCase()) it.replaceFirstChar { c -> c.uppercaseChar() } else it }
        // « nom, note » ou « nom (note) »
        if (',' in t) {
            val left = t.substringBefore(',').trim()
            val right = t.substringAfter(',').trim()
            return translateIngredient(left, lang, phrases) + ", " + translateNote(right, lang, phrases)
        }
        return applyLexicon(t, lang, titleCase = false)
    }

    fun translateNote(raw: String, lang: String, phrases: Map<String, String>): String {
        val t = raw.trim()
        if (t.isEmpty() || lang == "fr") return t
        lookupPhrase(t, phrases)?.let { return it }
        return applyLexicon(t, lang, titleCase = false)
    }

    private fun translateNoteBlock(raw: String, lang: String, phrases: Map<String, String>): String {
        val t = raw.trim()
        lookupPhrase(t, phrases)?.let { return it }
        return t.split("\n\n").joinToString("\n\n") { para ->
            lookupPhrase(para.trim(), phrases) ?: translateStep(para.trim(), lang, phrases)
        }
    }

    fun translateStep(raw: String, lang: String, phrases: Map<String, String>): String {
        val t = raw.trim()
        if (t.isEmpty() || lang == "fr") return t
        lookupPhrase(t, phrases)?.let { return it }
        // Traduire phrase par phrase si séparées par ". "
        val sentences = t.split(Regex("(?<=\\.)\\s+"))
        if (sentences.size > 1) {
            return sentences.joinToString(" ") { s ->
                lookupPhrase(s.trim(), phrases) ?: translateStepClause(s.trim(), lang, phrases)
            }
        }
        return translateStepClause(t, lang, phrases)
    }

    private fun translateStepClause(s: String, lang: String, phrases: Map<String, String>): String {
        lookupPhrase(s, phrases)?.let { return it }
        var out = s
        // Modèles fréquents d'instructions robot
        val rules = if (lang == "de") DE_STEP_PAIRS else EN_STEP_PATTERNS
        for ((re, rep) in rules) {
            out = re.replace(out) { m ->
                var r = rep
                for (i in 1..m.groupValues.lastIndex) {
                    val g = m.groupValues[i]
                    val trG = lookupPhrase(g.trim(), phrases) ?: applyLexicon(g.trim(), lang, titleCase = false)
                    r = r.replace("$$i", trG)
                }
                r
            }
        }
        out = applyLexicon(out, lang, titleCase = false)
        return out.replace(Regex("\\s+"), " ").trim()
    }

    private fun applyLexicon(text: String, lang: String, titleCase: Boolean): String {
        var out = text
        val de = lang == "de"
        for ((re, en, german) in PHRASE_RULES) {
            out = re.replace(out, if (de) german else en)
        }
        for ((re, en, german) in ING_RULES) {
            out = re.replace(out, if (de) german else en)
        }
        if (de) {
            out = out.replace(Regex("\\bde l['’]|\\bdes\\b|\\bdu\\b|\\bde\\b|\\bd['’]", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\bla\\b|\\ble\\b|\\bles\\b|\\bl['’]", RegexOption.IGNORE_CASE), "")
        } else {
            out = out.replace(Regex("\\bde l['’]|\\bdes\\b|\\bdu\\b|\\bde\\b|\\bd['’]", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("\\bla\\b|\\ble\\b|\\bles\\b|\\bl['’]", RegexOption.IGNORE_CASE), "the ")
        }
        out = out.replace(Regex("\\s+,"), ",").replace(Regex("\\s+\\."), ".").replace(Regex("\\s{2,}"), " ").trim()
        if (titleCase && out.isNotEmpty()) out = out.replaceFirstChar { it.uppercaseChar() }
        return out
    }

    private val UNITS: Map<String, Pair<String, String>> = linkedMapOf(
        "c a soupe" to ("tbsp" to "EL"),
        "c a s" to ("tbsp" to "EL"),
        "cas" to ("tbsp" to "EL"),
        "cs" to ("tbsp" to "EL"),
        "cuillere a soupe" to ("tbsp" to "EL"),
        "cuilleres a soupe" to ("tbsp" to "EL"),
        "c a cafe" to ("tsp" to "TL"),
        "c a c" to ("tsp" to "TL"),
        "cac" to ("tsp" to "TL"),
        "cc" to ("tsp" to "TL"),
        "cuillere a cafe" to ("tsp" to "TL"),
        "cuilleres a cafe" to ("tsp" to "TL"),
        "gousse" to ("clove" to "Zehe"),
        "gousses" to ("cloves" to "Zehen"),
        "pincee" to ("pinch" to "Prise"),
        "pincees" to ("pinches" to "Prisen"),
        "brin" to ("sprig" to "Zweig"),
        "brins" to ("sprigs" to "Zweige"),
        "branche" to ("stalk" to "Stange"),
        "branches" to ("stalks" to "Stangen"),
        "botte" to ("bunch" to "Bund"),
        "bottes" to ("bunches" to "Bund"),
        "bouquet" to ("bunch" to "Bund"),
        "bouquets" to ("bunches" to "Bund"),
        "tranche" to ("slice" to "Scheibe"),
        "tranches" to ("slices" to "Scheiben"),
        "feuille" to ("leaf" to "Blatt"),
        "feuilles" to ("leaves" to "Blätter"),
        "sachet" to ("packet" to "Päckchen"),
        "sachets" to ("packets" to "Päckchen"),
        "boite" to ("can" to "Dose"),
        "boites" to ("cans" to "Dosen"),
        "pot" to ("pot" to "Becher"),
        "pots" to ("pots" to "Becher"),
        "morceau" to ("piece" to "Stück"),
        "morceaux" to ("pieces" to "Stücke"),
        "poignee" to ("handful" to "Handvoll"),
        "poignees" to ("handfuls" to "Handvoll"),
        "baton" to ("stick" to "Stange"),
        "batons" to ("sticks" to "Stangen"),
        "tige" to ("stalk" to "Stange"),
        "tiges" to ("stalks" to "Stangen"),
        "verre" to ("glass" to "Glas"),
        "verres" to ("glasses" to "Gläser"),
        "cube" to ("cube" to "Würfel"),
        "cubes" to ("cubes" to "Würfel"),
    )

    private val EN_STEP_PATTERNS: List<Pair<Regex, String>> = listOf(
        Regex("^Mettre (.+?) dans le bol(?: mixeur)?,?\\s*hacher\\.?$", RegexOption.IGNORE_CASE) to "Put $1 in the bowl and chop.",
        Regex("^Mettre (.+?) dans le bol(?: mixeur)?,?\\s*mixer\\.?$", RegexOption.IGNORE_CASE) to "Put $1 in the bowl and blend.",
        Regex("^Mettre (.+?) dans le bol(?: mixeur)?,?\\s*m[ée]langer\\.?$", RegexOption.IGNORE_CASE) to "Put $1 in the bowl and mix.",
        Regex("^Mettre (.+?) dans le bol(?: mixeur)?\\.?$", RegexOption.IGNORE_CASE) to "Put $1 in the bowl.",
        Regex("^Ajouter (.+?),?\\s*faire revenir\\.?$", RegexOption.IGNORE_CASE) to "Add $1 and sauté.",
        Regex("^Ajouter (.+?),?\\s*m[ée]langer\\.?$", RegexOption.IGNORE_CASE) to "Add $1 and mix.",
        Regex("^Ajouter (.+?)\\.?$", RegexOption.IGNORE_CASE) to "Add $1.",
        Regex("^Verser (.+?) dans le bol(?: mixeur)?\\.?$", RegexOption.IGNORE_CASE) to "Pour $1 into the bowl.",
        Regex("^Verser (.+?)\\.?$", RegexOption.IGNORE_CASE) to "Pour $1.",
    )

    private val DE_STEP_PAIRS: List<Pair<Regex, String>> = listOf(
        Regex("^Mettre (.+?) dans le bol(?: mixeur)?,?\\s*hacher\\.?$", RegexOption.IGNORE_CASE) to "$1 in den Mixtopf geben und zerkleinern.",
        Regex("^Mettre (.+?) dans le bol(?: mixeur)?,?\\s*mixer\\.?$", RegexOption.IGNORE_CASE) to "$1 in den Mixtopf geben und pürieren.",
        Regex("^Mettre (.+?) dans le bol(?: mixeur)?,?\\s*m[ée]langer\\.?$", RegexOption.IGNORE_CASE) to "$1 in den Mixtopf geben und verrühren.",
        Regex("^Mettre (.+?) dans le bol(?: mixeur)?\\.?$", RegexOption.IGNORE_CASE) to "$1 in den Mixtopf geben.",
        Regex("^Ajouter (.+?),?\\s*faire revenir\\.?$", RegexOption.IGNORE_CASE) to "$1 zugeben und andünsten.",
        Regex("^Ajouter (.+?),?\\s*m[ée]langer\\.?$", RegexOption.IGNORE_CASE) to "$1 zugeben und verrühren.",
        Regex("^Ajouter (.+?)\\.?$", RegexOption.IGNORE_CASE) to "$1 zugeben.",
        Regex("^Verser (.+?) dans le bol(?: mixeur)?\\.?$", RegexOption.IGNORE_CASE) to "$1 in den Mixtopf gießen.",
        Regex("^Verser (.+?)\\.?$", RegexOption.IGNORE_CASE) to "$1 gießen.",
    )

    private data class Rule(val re: Regex, val en: String, val de: String)
    private fun r(p: String, en: String, de: String) = Rule(Regex(p, RegexOption.IGNORE_CASE), en, de)

    private val PHRASE_RULES = listOf(
        r("\\bdans le bol(?: mixeur)?\\b", "into the bowl", "in den Mixtopf"),
        r("\\bgobelet(?: doseur)? en place\\b", "measuring cap in place", "mit Messbecher"),
        r("\\bgobelet(?: doseur)? retir[ée]\\b|\\bsans gobelet(?: doseur)?\\b", "measuring cap removed", "ohne Messbecher"),
        r("\\bsens inverse\\b|\\blame [àa] l['’]envers\\b", "reverse", "Linkslauf"),
        r("\\bvitesse\\b", "speed", "Stufe"),
        r("\\bpendant\\b", "for", "für"),
        r("\\bminutes?\\b", "min", "Min."),
        r("\\bsecondes?\\b", "s", "Sek."),
        r("\\bfaire revenir\\b", "sauté", "andünsten"),
        r("\\bfaire dorer\\b", "brown", "anbraten"),
        r("\\bfaire fondre\\b", "melt", "schmelzen"),
        r("\\bfaire chauffer\\b", "heat", "erhitzen"),
        r("\\bfaire cuire [àa] la vapeur\\b|\\bcuire [àa] la vapeur\\b", "steam", "dampfgaren"),
        r("\\bfaire cuire\\b", "cook", "garen"),
        r("\\bfaire mijoter\\b|\\bmijoter\\b", "simmer", "köcheln lassen"),
        r("\\blaisser reposer\\b", "let rest", "ruhen lassen"),
        r("\\blaisser refroidir\\b", "let cool", "abkühlen lassen"),
        r("\\blaisser ti[ée]dir\\b", "let cool slightly", "etwas abkühlen lassen"),
        r("\\bracler les parois\\b", "scrape down the sides", "vom Rand nach unten schieben"),
        r("\\brincer le bol\\b", "rinse the bowl", "Mixtopf ausspülen"),
        r("\\btransvaser\\b", "transfer", "umfüllen"),
        r("\\br[ée]server\\b", "set aside", "beiseitestellen"),
        r("\\bservir chaud\\b", "serve hot", "heiß servieren"),
        r("\\bservir ti[èe]de\\b", "serve warm", "lauwarm servieren"),
        r("\\bservir frais\\b|\\bservir froid\\b", "serve cold", "kalt servieren"),
        r("\\bservir aussit[ôo]t\\b|\\bservir imm[ée]diatement\\b", "serve immediately", "sofort servieren"),
        r("\\bservir avec\\b", "serve with", "servieren mit"),
        r("\\bservir\\b", "serve", "servieren"),
        r("\\bmixer\\b", "blend", "pürieren"),
        r("\\bhacher\\b", "chop", "zerkleinern"),
        r("\\bm[ée]langer\\b", "mix", "verrühren"),
        r("\\bp[ée]trir\\b", "knead", "kneten"),
        r("\\br[âa]per\\b", "grate", "reiben"),
        r("\\b[ée]mincer\\b", "slice", "in Scheiben schneiden"),
        r("\\b[ée]plucher\\b|\\bpeler\\b", "peel", "schälen"),
        r("\\bcouper en morceaux\\b", "cut into pieces", "in Stücke schneiden"),
        r("\\bcouper en d[ée]s\\b", "dice", "würfeln"),
        r("\\ben petits d[ée]s\\b", "finely diced", "fein gewürfelt"),
        r("\\ben d[ée]s\\b", "diced", "gewürfelt"),
        r("\\ben morceaux\\b", "chopped", "in Stücken"),
        r("\\ben rondelles\\b", "sliced into rounds", "in Scheiben"),
        r("\\ben lamelles\\b|\\ben lani[èe]res\\b", "sliced into strips", "in Streifen"),
        r("\\br[âa]p[ée]e?s?\\b", "grated", "gerieben"),
        r("\\bhach[ée]e?s?\\b", "chopped", "gehackt"),
        r("\\b[ée]minc[ée]e?s?\\b", "sliced", "in Scheiben"),
        r("\\b[ée]goutt[ée]e?s?\\b", "drained", "abgetropft"),
        r("\\bfondu[es]?\\b", "melted", "geschmolzen"),
        r("\\bsurgel[ée]e?s?\\b", "frozen", "tiefgekühlt"),
        r("\\bfacultatif\\b", "optional", "optional"),
        r("\\bfrais\\b|\\bfra[îi]che\\b", "fresh", "frisch"),
        r("\\bpour servir\\b", "to serve", "zum Servieren"),
        r("\\bselon votre go[ûu]t\\b|\\b[àa] votre go[ûu]t\\b", "to taste", "nach Geschmack"),
        r("\\bavec\\b", "with", "mit"),
        r("\\bsans\\b", "without", "ohne"),
        r("\\bpuis\\b", "then", "dann"),
        r("\\bet\\b", "and", "und"),
        r("\\bou\\b", "or", "oder"),
    )

    private val ING_RULES = listOf(
        r("\\bpommes? de terre\\b", "potatoes", "Kartoffeln"),
        r("\\bpatates? douces?\\b", "sweet potatoes", "Süßkartoffeln"),
        r("\\bhuile d['’]olive\\b", "olive oil", "Olivenöl"),
        r("\\bhuile de tournesol\\b", "sunflower oil", "Sonnenblumenöl"),
        r("\\bhuile de s[ée]same\\b", "sesame oil", "Sesamöl"),
        r("\\blait de coco\\b", "coconut milk", "Kokosmilch"),
        r("\\bcr[èe]me liquide\\b|\\bcr[èe]me fra[îi]che\\b", "cream", "Sahne"),
        r("\\bconcentr[ée] de tomate\\b", "tomato paste", "Tomatenmark"),
        r("\\bblancs? de poulet\\b", "chicken breast", "Hähnchenbrust"),
        r("\\bpoivrons? rouges?\\b", "red bell pepper", "rote Paprika"),
        r("\\bpoivrons? verts?\\b", "green bell pepper", "grüne Paprika"),
        r("\\bharicots? verts?\\b", "green beans", "grüne Bohnen"),
        r("\\bharicots? rouges?\\b", "kidney beans", "Kidneybohnen"),
        r("\\bpois chiches\\b", "chickpeas", "Kichererbsen"),
        r("\\bpetits pois\\b", "green peas", "Erbsen"),
        r("\\blentilles? corail\\b", "red lentils", "rote Linsen"),
        r("\\bsauce soja\\b", "soy sauce", "Sojasauce"),
        r("\\bjus de citron vert\\b", "lime juice", "Limettensaft"),
        r("\\bjus de citron\\b", "lemon juice", "Zitronensaft"),
        r("\\bcitron vert\\b", "lime", "Limette"),
        r("\\bcitrons?\\b", "lemon", "Zitrone"),
        r("\\bgousses? d['’]ail\\b", "garlic cloves", "Knoblauchzehen"),
        r("\\b[ée]chalotes?\\b", "shallots", "Schalotten"),
        r("\\boignons?\\b", "onion", "Zwiebel"),
        r("\\bail\\b", "garlic", "Knoblauch"),
        r("\\bgingembre\\b", "ginger", "Ingwer"),
        r("\\bcarottes?\\b", "carrots", "Karotten"),
        r("\\bcourgettes?\\b", "zucchini", "Zucchini"),
        r("\\baubergines?\\b", "eggplant", "Aubergine"),
        r("\\btomates?\\b", "tomatoes", "Tomaten"),
        r("\\bchampignons?\\b", "mushrooms", "Pilze"),
        r("\\b[ée]pinards?\\b", "spinach", "Spinat"),
        r("\\bbrocoli\\b", "broccoli", "Brokkoli"),
        r("\\bpoireaux?\\b", "leek", "Lauch"),
        r("\\bpoivrons?\\b", "bell pepper", "Paprika"),
        r("\\bpoulet\\b", "chicken", "Hähnchen"),
        r("\\bb[œo]uf hach[ée]\\b", "ground beef", "Rinderhackfleisch"),
        r("\\bb[œo]uf\\b", "beef", "Rindfleisch"),
        r("\\bporc\\b", "pork", "Schweinefleisch"),
        r("\\bagneau\\b", "lamb", "Lamm"),
        r("\\bsaumon\\b", "salmon", "Lachs"),
        r("\\bcrevettes?\\b", "shrimp", "Garnelen"),
        r("\\bpoisson\\b", "fish", "Fisch"),
        r("\\bjambon\\b", "ham", "Schinken"),
        r("\\blardons?\\b", "bacon bits", "Speckwürfel"),
        r("\\bbeurre\\b", "butter", "Butter"),
        r("\\bfarine\\b", "flour", "Mehl"),
        r("\\bf[ée]cule de ma[ïi]s\\b|\\bma[ïi]zena\\b", "cornstarch", "Speisestärke"),
        r("\\bsucre\\b", "sugar", "Zucker"),
        r("\\bmiel\\b", "honey", "Honig"),
        r("\\blait\\b", "milk", "Milch"),
        r("\\bcr[èe]me\\b", "cream", "Sahne"),
        r("\\byaourt\\b", "yogurt", "Joghurt"),
        r("\\bfromage\\b", "cheese", "Käse"),
        r("\\bparmesan\\b", "parmesan", "Parmesan"),
        r("\\bœufs?\\b|\\boeufs?\\b", "eggs", "Eier"),
        r("\\beau\\b", "water", "Wasser"),
        r("\\bhuile\\b", "oil", "Öl"),
        r("\\bvinaigre\\b", "vinegar", "Essig"),
        r("\\bbouillon\\b", "broth", "Brühe"),
        r("\\briz\\b", "rice", "Reis"),
        r("\\bp[âa]tes\\b", "pasta", "Nudeln"),
        r("\\bp[âa]te\\b", "dough", "Teig"),
        r("\\bpain\\b", "bread", "Brot"),
        r("\\bpersil\\b", "parsley", "Petersilie"),
        r("\\bcoriandre\\b", "coriander", "Koriander"),
        r("\\bbasilic\\b", "basil", "Basilikum"),
        r("\\bmenthe\\b", "mint", "Minze"),
        r("\\bcumin\\b", "cumin", "Kreuzkümmel"),
        r("\\bcannelle\\b", "cinnamon", "Zimt"),
        r("\\bpaprika\\b", "paprika", "Paprikapulver"),
        r("\\bcurry\\b", "curry", "Curry"),
        r("\\bcurcuma\\b", "turmeric", "Kurkuma"),
        r("\\bpiment\\b", "chili", "Chili"),
        r("\\bsel\\b", "salt", "Salz"),
        r("\\bpoivre\\b", "pepper", "Pfeffer"),
        r("\\bchocolat\\b", "chocolate", "Schokolade"),
        r("\\bvanille\\b", "vanilla", "Vanille"),
        r("\\bnoisettes?\\b", "hazelnuts", "Haselnüsse"),
        r("\\bamandes?\\b", "almonds", "Mandeln"),
        r("\\bnoix\\b", "walnuts", "Walnüsse"),
    )
}
