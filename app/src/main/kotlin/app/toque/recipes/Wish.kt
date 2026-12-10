package app.toque.recipes

import app.toque.core.cook.Norm
import app.toque.core.i18n.tr
import app.toque.core.json.Json
import app.toque.core.json.list
import app.toque.core.json.obj
import app.toque.core.recipes.SearchIndex

/** « J'ai envie de… » compris en langage courant : portage de guide.js (tables dans assets/robot/envie.json). */
class Wish(json: String) {
    class Ing(val word: String, val alts: List<String>, val typo: String?)

    class Parsed(
        val ings: List<Ing>, val excl: List<String>, val moods: List<Int>, val cuisines: List<String>, val plats: List<String>,
        val maxMin: Int, val people: Int, val understood: List<String>,
    )

    class Found(val entry: SearchIndex.Entry, val missing: List<String>, val score: Double) {
        val full get() = missing.isEmpty()
    }

    class Result(val parsed: Parsed, val typos: List<String>, val list: List<Found>)

    private val multi: List<String>
    private val syn: Map<String, List<String>>
    private val cuisines: Map<String, List<String>>
    private val plats: Map<String, List<String>>
    private val excl: Map<String, List<String>>
    private val stop: Set<String>
    private val moods: List<Pair<Regex, String>>
    private var vocab: Map<String, Int> = emptyMap()
    private var vocabOf: List<SearchIndex.Entry>? = null

    init {
        val m = Json.parse(json).obj()
        fun strings(v: Any?) = v.list().map { it.toString() }
        fun table(k: String) = m[k].obj().mapValues { strings(it.value) }
        multi = strings(m["multi"])
        syn = table("syn")
        cuisines = table("cuisines")
        plats = table("plats")
        excl = table("excl")
        stop = strings(m["stop"]).toSet()
        moods = m["moods"].list().map { e -> val x = e.list(); Regex(x[0].toString()) to x[1].toString() }
        require(moods.size == 14) { "envies : liste changée, reporter le test dans mood()" }
    }

    /** Même ordre que MOODS de guide.js. */
    private fun mood(i: Int, e: SearchIndex.Entry): Boolean {
        val tags = e.tags.map { Norm.of(it) }
        return when (i) {
            0 -> if (e.kcal > 0) e.kcal <= 550 else !HEAVY.containsMatchIn(e.kw) && e.plat != "Gâteaux"
            1 -> e.totalMinutes in 1..15
            2 -> e.totalMinutes in 1..30
            3 -> SPICY.containsMatchIn(e.kw)
            4 -> "vegetarien" in tags || "vegan" in tags || !MEAT.containsMatchIn(e.kw)
            5 -> "vegan" in tags
            6 -> !COLD.containsMatchIn(e.kw) && COMFORT.containsMatchIn(e.kw + " " + Norm.of(e.plat))
            7 -> FRESH.containsMatchIn(e.kw)
            8 -> e.difficulty <= 2 && !ADULT.containsMatchIn(e.kw)
            9 -> e.difficulty <= 1
            10 -> e.stops <= 2
            11 -> e.theme == "Sucré"
            12 -> e.theme == "Salé"
            else -> "sans gluten" in tags || !GLUTEN.containsMatchIn(e.kw)
        }
    }

    private fun buildVocab(list: List<SearchIndex.Entry>) {
        if (vocabOf === list) return
        val m = HashMap<String, Int>()
        for (e in list) for (w in e.kw.split(WORDS).toSet()) if (w.length > 3) m[w] = (m[w] ?: 0) + 1
        vocab = m
        vocabOf = list
    }

    private fun fix(w: String): String {
        if (vocab.isEmpty() || w in vocab || w.length < 5) return w
        val max = if (w.length >= 8) 2 else 1
        var best = w
        var bestD = max + 1
        var bestN = 0
        for ((v, n) in vocab) {
            val d = lev(w, v, max)
            if (d < bestD || (d == bestD && n > bestN)) { best = v; bestD = d; bestN = n }
        }
        return if (bestD <= max) best else w
    }

    fun parse(text: String): Parsed {
        var t = " " + Norm.of(text).replace(APOS, " ").replace(NOT_WORD, " ").replace(SPACES, " ") + " "
        val understood = ArrayList<String>()
        val mood = ArrayList<Int>()
        val no = ArrayList<String>()
        val cui = ArrayList<String>()
        val pla = ArrayList<String>()
        var maxMin = 0
        var people = 0
        t = TIME.replace(t) { r -> maxMin = r.groupValues[1].toIntOrNull()?.let { it * if (r.groupValues[2].startsWith("h")) 60 else 1 } ?: 0; " " }
        t = PEOPLE.replace(t) { r -> people = r.groupValues[1].toIntOrNull() ?: 0; " " }
        t = WITHOUT.replace(t) { r ->
            val what = r.groupValues[1].trim()
            when {
                what.startsWith("gluten") -> r.value
                what.startsWith("viande") -> " vege "
                else -> {
                    for (w in what.split(OR)) if (w.isNotEmpty() && w !in stop) no += w
                    " "
                }
            }
        }
        for ((i, m) in moods.withIndex()) {
            if (!m.first.containsMatchIn(t)) continue
            mood += i
            understood += tr(m.second)
            t = m.first.replaceFirst(t, " ")
            if (m.second.startsWith("très rapide")) t = QUICK.replaceFirst(t, " ")
        }
        val ings = ArrayList<Ing>()
        for (mw in multi) {
            val k = " $mw "
            if (k !in t) continue
            val w = PLURAL.replace(mw, "")
            ings += Ing(w, syn[w] ?: syn[w.removeSuffix("s")] ?: listOf(w), null)
            t = t.replace(k, " ")
        }
        for (w in t.split(" ")) {
            if (w.length <= 1 || w in stop || w.all { it.isDigit() }) continue
            val s = singular(w)
            val c = cuisines[w] ?: cuisines[s]
            if (c != null) { cui += c; understood += tr("cuisine %s", w); continue }
            val p = plats[w] ?: plats[s]
            if (p != null) { pla += p; understood += w; continue }
            val known = syn[w]
            if (known != null) { ings += Ing(w, known, null); continue }
            val f = fix(s)
            ings += Ing(f, syn[f] ?: syn[s] ?: listOf(f), if (f != s) w else null)
        }
        if (maxMin > 0) understood += "≤ " + if (maxMin >= 60 && maxMin % 60 == 0) tr("%d h", maxMin / 60) else tr("%d min", maxMin)
        if (people > 0) understood += tr("pour %d", people)
        for (e in no) understood += tr("sans %s", e)
        return Parsed(ings, no, mood, cui, pla, maxMin, people, understood)
    }

    fun search(list: List<SearchIndex.Entry>, text: String): Result {
        buildVocab(list)
        val q = parse(text)
        val wantsBase = q.plats.any { BASE.containsMatchIn(it) } || ASK_BASE.containsMatchIn(Norm.of(text))
        val out = ArrayList<Found>()
        for (e in list) {
            if (!wantsBase && BASE.containsMatchIn(e.plat)) continue
            if (!wantsBase && q.ings.isEmpty() && e.kw.removeSuffix(Norm.of(e.title)).split(" ").count { it.length > 2 } <= 3) continue
            if (q.cuisines.isNotEmpty() && e.cuisine !in q.cuisines) continue
            if (q.plats.isNotEmpty() && e.plat !in q.plats) continue
            if (q.maxMin > 0 && e.totalMinutes !in 1..q.maxMin) continue
            if (!q.moods.all { mood(it, e) }) continue
            if (q.excl.any { x -> (excl[x] ?: listOf(singular(x))).any { it in e.kw } }) continue
            val title = Norm.of(e.title)
            val missing = ArrayList<String>()
            var score = 0.0
            for (g in q.ings) {
                val inTitle = g.alts.any { it in title }
                val inKw = inTitle || g.alts.any { it in e.kw }
                if (!inKw) missing += g.word
                score += if (inTitle) 4 else if (inKw) 2 else 0
            }
            if (q.ings.isNotEmpty() && missing.size == q.ings.size) continue
            if (missing.isEmpty() && q.ings.isNotEmpty()) score += 12
            if (q.plats.isEmpty() && (e.plat == "Plats" || (q.moods.isNotEmpty() && e.plat == "Soupes"))) score += 1.5
            score += (if (e.image.isNotBlank()) 1.0 else 0.0) + (if (e.stops <= 2) 1.5 else 0.0) + (if (e.favorite) 3.0 else 0.0)
            out += Found(e, missing, score)
        }
        out.sortWith(compareByDescending<Found> { it.score }.thenBy { if (it.entry.totalMinutes > 0) it.entry.totalMinutes else 999 })
        return Result(q, q.ings.filter { it.typo != null }.map { it.typo + " → " + it.word }, out)
    }

    companion object {
        private val APOS = Regex("[’']")
        private val NOT_WORD = Regex("[^a-z0-9 \\-]+")
        private val SPACES = Regex("\\s+")
        private val WORDS = Regex("[^a-z0-9]+")
        private val TIME = Regex(" (?:en |moins de |max(?:imum)? |pas plus de )?(\\d+) ?(min|minutes|mn|h|heures?) ")
        private val PEOPLE = Regex(" pour (\\d+)(?: personnes?| gens)? ")
        private val WITHOUT = Regex(" sans ([a-z\\- ]+?)(?= et | ni | avec | mais |$)")
        private val OR = Regex(" (?:ni|ou) | ")
        private val QUICK = Regex("\\b(rapide)\\b")
        private val PLURAL = Regex("s\\b")
        private val BASE = Regex("Sauces|Bases|Boissons")
        private val ASK_BASE = Regex("sauce|boisson|smoothie|jus|cocktail|the |cafe")
        private val HEAVY = Regex("creme|fromage|lardon|chocolat|beurre|frit")
        private val SPICY = Regex("piment|curry|harissa|chili|gochujang|chipotle|epice|tandoori|masala|cayenne|jalapeno|sriracha")
        private val MEAT = Regex("poulet|boeuf|porc|agneau|veau|dinde|jambon|lardon|saumon|thon|poisson|crevette|chorizo|saucisse|canard")
        private val COLD = Regex("gaspacho|gazpacho|salmorejo|froid|glace|sorbet|smoothie|salade")
        private val COMFORT = Regex("gratin|soupe|veloute|ragout|mijote|puree|tajine|curry|risotto|chili|potee|blanquette|bourguignon|lasagne|hachis")
        private val FRESH = Regex("salade|gaspacho|gazpacho|sorbet|glace|smoothie|tartare|carpaccio|taboule|salmorejo|tzatziki")
        private val ADULT = Regex("piment|harissa|alcool|vin|rhum")
        private val GLUTEN = Regex("farine|pates|pain|semoule|boulgour|chapelure|biscuit|ble|orge|seigle")
        private val AUX = Regex("(eaux|aux)$")
        private val END = Regex("[sx]$")

        fun singular(w: String) = if (w.length > 3) w.replace(AUX, "al").replace(END, "") else w

        /** Distance d'édition, inversion de deux lettres voisines comprise ; max + 1 si plus loin. */
        fun lev(a: String, b: String, max: Int): Int {
            if (Math.abs(a.length - b.length) > max) return max + 1
            var pp: IntArray? = null
            var prev = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val cur = IntArray(b.length + 1)
                cur[0] = i
                var best = i
                for (j in 1..b.length) {
                    var v = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                    val p = pp
                    if (p != null && i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = minOf(v, p[j - 2] + 1)
                    cur[j] = v
                    best = minOf(best, v)
                }
                if (best > max) return max + 1
                pp = prev
                prev = cur
            }
            return prev[b.length]
        }
    }
}
