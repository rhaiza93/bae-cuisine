package app.toque.recipes

import android.content.Context
import app.toque.core.cook.Norm
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.json.Json
import app.toque.core.json.list
import app.toque.core.json.obj
import app.toque.core.recipes.Ingredient
import app.toque.core.recipes.Recipe

/**
 * Petits pots d'assaisonnement (ciboulette séchée, ail en poudre, curry…) à la place du frais, dose convertie.
 * Même table et mêmes réponses que guide.js (assets/robot/petits-pots.json). Doses usuelles, à ajuster en goûtant.
 */
class Pots(json: String) {
    class Pot(val name: String, val alias: List<String>, val re: Regex, val not: Regex?, val per: Map<String, Double>, val tip: String, val countable: String)
    class Alt(val pot: Pot, val text: String)

    val pots: List<Pot> = Json.parse(json).list().map { x ->
        val m = x.obj()
        Pot(m["pot"].toString(), m["alias"].list().map { it.toString() }, Regex(m["re"].toString()), (m["not"] as? String)?.takeIf { it.isNotEmpty() }?.let { Regex(it) },
            m["per"].obj().mapValues { (it.value as Number).toDouble() }, m["tip"]?.toString() ?: "", m["count"]?.toString() ?: "")
    }
    val names: List<String> get() = pots.map { it.name }.distinct()

    private class Parsed(val n: Double, val unit: String, val name: String)

    private fun parse(i: Ingredient, scale: Double): Parsed {
        var name = norm(i.name).trim()
        val p = PREFIX.find(name)
        var unit = unit(norm(i.unit).trim())
        if (p != null) {
            name = name.substring(p.value.length)
            if (unit == "piece") unit = unit(p.groupValues[1])
        }
        var n = qty(i.qty)
        when (unit) { "kg" -> { n *= 1000; unit = "g" }; "cl" -> { n *= 10; unit = "ml" }; "l" -> { n *= 1000; unit = "ml" } }
        return Parsed(n * scale, unit, name)
    }

    /** Pots qui remplacent cet ingrédient, avec la dose. [owned] null : tous. */
    fun alternatives(i: Ingredient, owned: Collection<String>? = null, scale: Double = 1.0): List<Alt> {
        val q = parse(i, scale)
        return pots.filter { p -> (owned == null || p.name in owned || p.alias.any { it in owned }) && p.re.containsMatchIn(q.name) && p.not?.containsMatchIn(q.name) != true }
            .map { p -> Alt(p, text(p, q)) }.groupBy { it.pot.name }.values.map { l -> l.firstOrNull { it.text[0] == '≈' || it.text[0].isDigit() } ?: l[0] }
    }

    private fun text(p: Pot, q: Parsed): String {
        val k = p.per[q.unit]
        val lower = tr(p.name).replaceFirstChar { it.lowercase(I18n.locale) }
        val of = if (I18n.code == "fr") (if (p.name[0].lowercaseChar() in "aeiouéèêyh") "d'" else "de ") + p.name.replaceFirstChar { it.lowercaseChar() } else lower
        if (k == null || q.n <= 0) return tr("%s, à ton goût", lower)
        if (p.countable.isNotEmpty()) return "${maxOf(1, Math.round(q.n * k).toInt())} " + tr(p.countable)
        return "≈ " + dose(q.n * k) + " " + of
    }

    fun covers(name: String, owned: Collection<String>): Boolean = alternatives(Ingredient(name = name), owned).isNotEmpty()

    /** Remplacements à rappeler pendant une étape : ingrédients nommés dans son texte. */
    fun forStep(r: Recipe, text: String, owned: Collection<String>): List<Pair<String, String>> {
        if (owned.isEmpty() || text.isBlank()) return emptyList()
        val words = Norm.of(text).split(NOT_WORD).filter { it.isNotEmpty() }.map { stem(it) }.toSet()
        val out = ArrayList<Pair<String, String>>()
        for (i in r.allIngredients) {
            val alt = alternatives(i, owned).firstOrNull() ?: continue
            val key = parse(i, 1.0).name.split(NOT_WORD).firstOrNull { it.length > 1 } ?: continue
            if (stem(key) in words) out += i.name.substringBefore(',').substringBefore('(').trim() to alt.text
        }
        return out.distinct()
    }

    companion object {
        private val NOT_WORD = Regex("[^a-z0-9]+")
        private val PREFIX = Regex("^(brins?|branches?|tiges?|feuilles?|gousses?|bouquets?|bottes?|poignees?|morceaux?|cubes?|pincees?) (?:de |d')")
        private val STEM = Regex("(aux|eaux|s|x)$")
        private val RANGE = Regex("^(\\d+(?:[.,]\\d+)?)\\s*(?:-|a|à)\\s*(\\d+(?:[.,]\\d+)?)")
        private val FRACTION = Regex("^(\\d+)\\s*/\\s*(\\d+)")
        private val NUMBER = Regex("^\\d+(?:[.,]\\d+)?")
        private val MIXED = Regex("^(\\d+)\\s+(\\d+)\\s*/\\s*(\\d+)")

        private fun norm(s: String) = Norm.of(s).replace('’', '\'').replace('ʼ', '\'')
        private fun stem(w: String) = w.replace(STEM, "").take(7)

        fun unit(u: String): String = when {
            u.isEmpty() -> "piece"
            Regex("^(g|gr|grammes?)$").matches(u) -> "g"
            u == "kg" || u == "ml" || u == "cl" || u == "l" -> u
            Regex("^c\\.? ?c|^c(uil)?(lere)?s?\\.? ?a ?c|cafe").containsMatchIn(u) -> "cc"
            Regex("^c\\.? ?s|^c(uil)?(lere)?s?\\.? ?a ?s|soupe").containsMatchIn(u) -> "cs"
            u.startsWith("pincee") -> "pincee"
            u.startsWith("botte") || u.startsWith("bouquet") -> "botte"
            u.startsWith("poignee") -> "poignee"
            u.startsWith("brin") || u.startsWith("branche") || u.startsWith("tige") -> "brin"
            u.startsWith("feuille") -> "feuille"
            u.startsWith("gousse") -> "gousse"
            u.startsWith("cube") -> "cube"
            u == "cm" -> "cm"
            u.startsWith("morceau") -> "morceau"
            else -> u
        }

        fun qty(s: String): Double {
            val t = s.trim().replace("½", "1/2").replace("¼", "1/4").replace("¾", "3/4")
            MIXED.find(t)?.let { return it.groupValues[1].toDouble() + it.groupValues[2].toDouble() / it.groupValues[3].toDouble() }
            FRACTION.find(t)?.let { return it.groupValues[1].toDouble() / it.groupValues[2].toDouble() }
            RANGE.find(t)?.let { return it.groupValues[2].replace(',', '.').toDouble() }
            return NUMBER.find(t)?.value?.replace(',', '.')?.toDouble() ?: 0.0
        }

        /** Dose lisible à partir de cuillères à café. */
        fun dose(tsp: Double): String {
            if (tsp < 0.12) return tr("1 pincée")
            fun frac(v: Double): String {
                val whole = Math.floor(v).toInt()
                val f = when (Math.round((v - whole) * 4).toInt()) { 1 -> "¼"; 2 -> "½"; 3 -> "¾"; else -> "" }
                return if (whole == 0) f else if (f.isEmpty()) "$whole" else "$whole $f"
            }
            if (tsp < 2.75) return frac(if (tsp <= 1) maxOf(0.25, Math.round(tsp * 4) / 4.0) else Math.round(tsp * 2) / 2.0) + " " + tr("c. à café")
            return frac(maxOf(1.0, Math.round(tsp / 3 * 2) / 2.0)) + " " + tr("c. à soupe")
        }

        @Volatile private var instance: Pots? = null
        fun get(c: Context): Pots = instance ?: synchronized(this) {
            instance ?: Pots(c.assets.open("robot/petits-pots.json").use { it.readBytes().toString(Charsets.UTF_8) }).also { instance = it }
        }
    }
}
