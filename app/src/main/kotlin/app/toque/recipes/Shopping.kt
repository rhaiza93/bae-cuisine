package app.toque.recipes

import android.content.Context
import app.toque.core.cook.Norm
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.json.Json
import app.toque.core.recipes.Ingredient
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.SearchIndex
import java.util.Random

/** Semaine et courses, mêmes tables et mêmes calculs que courses.js sur le téléphone. Prix moyens estimés, pas relevés. */
class Shopping(private val context: Context) {
    class Line(val key: String, val label: String, val qty: String, val euros: Double, val pantry: Boolean)
    class Group(val title: String, val lines: List<Line>, val isPantry: Boolean = false, val isSupermarket: Boolean = false)
    class Result(val groups: List<Group>, val total: Double)

    private class Price(val re: Regex, val label: String, val store: String, val aisle: String, val euros: Double, val per: String, val piece: Double, val pantry: Boolean)
    private class Measure(val re: Regex, val kind: String, val f: Double)
    private class Sum(val label: String, val store: String, val aisle: String, val pantry: Boolean, val price: Price?) {
        var g = 0.0
        var ml = 0.0
        var u = 0.0
        var euros = 0.0
    }

    private val prices = ArrayList<Price>()
    private val units = ArrayList<Measure>()

    init {
        try {
            val m = Json.parse(context.assets.open("robot/prix.json").use { it.readBytes().toString(Charsets.UTF_8) }) as Map<*, *>
            for (e in m["P"] as List<*>) {
                val x = e as List<*>
                prices += Price(Regex(x[0] as String), x[1] as String, x[2] as String, x[3] as String, (x[4] as Number).toDouble(), x[5] as String, (x[6] as Number).toDouble(), x[7] == true)
            }
            for (e in m["U"] as List<*>) {
                val x = e as List<*>
                units += Measure(Regex(x[0] as String), x[1] as String, (x[2] as Number).toDouble())
            }
        } catch (_: Throwable) {
            // table illisible : la liste reste affichée, sans prix
        }
    }

    private fun norm(s: String) = Norm.of(s).replace('’', '\'').replace('ʼ', '\'')

    private fun split(i: Ingredient): Pair<String, String> {
        val n = norm(i.name).trim()
        val m = PREFIX.find(n) ?: return n to i.unit
        val u = m.groupValues[1]
        return n.substring(m.value.length) to i.unit.ifEmpty { if (PIECES.matches(u)) "" else u }
    }

    private fun qty(q0: String, unit: String): Pair<String, Double>? {
        val q = q0.replace(',', '.').trim()
        val n = FRACTION.find(q)?.let { it.groupValues[1].toDouble() / it.groupValues[2].toDouble() }
            ?: RANGE.find(q)?.groupValues?.get(2)?.toDoubleOrNull()
            ?: NUMBER.find(q)?.value?.toDoubleOrNull() ?: 0.0
        if (n <= 0.0) return null
        val u = norm(unit).trim()
        for (x in units) if (x.re.containsMatchIn(u)) return x.kind to n * x.f
        return "u" to n
    }

    private fun base(q: Pair<String, Double>?, e: Price?): Pair<String, Double>? {
        if (q == null) return null
        val (k, n) = q
        if (e == null) return q
        if (e.per == "u") return "u" to (if (k == "u") n else if (e.piece > 0) n / e.piece else n)
        if (e.per == "l" && k == "g") return "ml" to n
        if (k == "u") return if (e.piece > 0) (if (e.per == "l") "ml" else "g") to n * e.piece else q
        return q
    }

    private fun cost(b: Pair<String, Double>?, e: Price?): Double {
        if (b == null || e == null) return 0.0
        if (e.per == "u") return if (b.first == "u") b.second * e.euros else 0.0
        return if (b.first == "u") 0.0 else b.second / 1000 * e.euros
    }

    private fun entry(name: String): Price? {
        val n = ARTICLE.replace(name, "").trim()
        return prices.firstOrNull { it.re.containsMatchIn(n) }
    }

    fun list(recipes: List<Recipe>, people: Int): Result {
        val sums = LinkedHashMap<String, Sum>()
        for (r in recipes) {
            val f = if (people > 0 && r.servings > 0) people.toDouble() / r.servings else 1.0
            for (i in r.allIngredients) {
                if (SKIP.containsMatchIn(norm(i.name))) continue
                val (name, unit) = split(i)
                val e = entry(name)
                val key = e?.label ?: TAIL.replace(name, "").trim()
                val s = sums.getOrPut(key) { Sum(e?.label ?: i.name, e?.store ?: "Supermarché", e?.aisle ?: "Autres", e?.pantry ?: false, e) }
                val b = base(qty(i.qty, unit), e)
                if (b != null) {
                    when (b.first) { "g" -> s.g += b.second * f; "ml" -> s.ml += b.second * f; else -> s.u += b.second * f }
                    s.euros += cost(b, e) * f
                }
            }
        }
        val groups = LinkedHashMap<Pair<Int, String>, Pair<String, ArrayList<Line>>>()
        for ((k, s) in sums) {
            val rank = if (s.pantry) 9 else if (s.store == "Supermarché") 0 else 1
            val rawKey = if (s.pantry) "__pantry__" else "${s.store}|${s.aisle}"
            val title = if (s.pantry) tr("Placard (vérifie)") else tr(s.store) + if (s.aisle.isEmpty()) "" else " · " + tr(s.aisle)
            val entry = groups.getOrPut(rank to rawKey) { title to ArrayList() }
            entry.second.add(Line(k, tr(s.label).replaceFirstChar { it.uppercaseChar() }, text(s), s.euros, s.pantry))
        }
        return Result(
            groups.entries.sortedWith(compareBy({ it.key.first }, { it.value.first })).map { g ->
                val rank = g.key.first
                Group(g.value.first, g.value.second.sortedBy { it.label }, isPantry = rank == 9, isSupermarket = rank == 0)
            },
            sums.values.filter { !it.pantry }.sumOf { it.euros },
        )
    }

    private fun text(s: Sum): String {
        fun big(v: Double, small: String, large: String) = if (v >= 1000) String.format(I18n.locale, "%.1f", v / 1000).removeSuffix(",0").removeSuffix(".0") + " " + large
        else "${Math.ceil(v / 10).toInt() * 10} $small"
        val p = ArrayList<String>()
        if (s.g > 0) p += big(s.g, "g", "kg")
        if (s.ml > 0) p += big(s.ml, "ml", "l")
        if (s.u > 0) {
            val n = Math.ceil(s.u - .05).toInt()
            p += "$n" + if (s.price?.per == "u") "" else " " + if (n > 1) tr("pièces") else tr("pièce")
        }
        return p.joinToString(" + ")
    }

    /**
     * Repas du soir qui partagent leurs produits frais et varient les cuisines. Tirage parmi 70 plats au hasard : le
     * téléphone compare tout le catalogue, le robot n'en a pas la puissance.
     */
    fun plan(repo: RecipeRepo, n: Int, maxMinutes: Int, locked: List<String>, avoid: Set<String>): List<String> {
        val rnd = Random()
        val pool = repo.shown().filter { e -> good(e) && (maxMinutes == 0 || e.totalMinutes in 1..maxMinutes) && e.id !in avoid && e.id !in locked }.shuffled(rnd).take(70)
        val fulls = pool.mapNotNull { e -> repo.get(e.id)?.let { e to fresh(it) } }.filter { it.second.size >= 2 }
        val chosen = ArrayList<String>(locked.take(n))
        val have = HashSet<String>()
        val cuisines = HashMap<String, Int>()
        for (id in chosen) repo.get(id)?.let { have += fresh(it) }
        while (chosen.size < n) {
            // note tirée une fois par recette : maxByOrNull ne l'appelle qu'une fois par élément
            val best = fulls.filter { it.first.id !in chosen }.maxByOrNull { (e, f) ->
                val shared = f.count { it in have }
                shared * 3.0 - (f.size - shared) * .8 - maxOf(0, (cuisines[e.cuisine] ?: 0) - 1) * 3 - (if (e.totalMinutes > 90) 6 else if (e.totalMinutes > 60) 3 else 0) +
                    (if (e.stops <= 2) 1 else 0) + (if (e.favorite) 2 else 0) + rnd.nextDouble() * 2.5
            } ?: break
            chosen += best.first.id
            have += best.second
            cuisines[best.first.cuisine] = (cuisines[best.first.cuisine] ?: 0) + 1
        }
        return chosen
    }

    private fun good(e: SearchIndex.Entry) = e.theme == "Salé" && (e.plat == "Plats" || e.plat == "Soupes") && e.image.isNotBlank() && e.stops <= 5 && !TECH.containsMatchIn(e.normTitle) && MAIN.containsMatchIn(e.kw)

    /** Produits frais d'une recette (ceux qu'on ne garde pas au placard). */
    private fun fresh(r: Recipe): Set<String> = r.allIngredients.mapNotNull { i -> entry(split(i).first)?.takeIf { !it.pantry && it.label != "Eau" }?.label }.toSet()

    companion object {
        /** Un vrai repas : protéine ou féculent (pas un beurre aromatisé ni une entrée froide). */
        val MAIN = Regex("poulet|boeuf|porc|agneau|veau|dinde|canard|saumon|poisson|cabillaud|thon|crevette|oeuf|lentille|pois chiche|haricot|tofu|riz|pates|nouille|spaghetti|semoule|boulgour|quinoa|pomme de terre|pommes de terre|gnocchi|polenta")
        private val PREFIX = Regex("^(brins?|feuilles?|gousses?|tranches?|pincees?|boites?|sachets?|bottes?|morceaux?|poignees?|tiges?|branches?|bouquets?|tablettes?|carres?|cubes?|pots?|briques?|verres?|filets?|paves?|zestes?|jus) (de |d')")
        val PIECES = Regex("^(filets?|paves?|jus|zestes?)$")
        val ARTICLE = Regex("^(de |d'|du |des |la |le |les )")
        val TAIL = Regex("\\s*\\(.*\\)|,.*$")
        val FRACTION = Regex("^(\\d+)/(\\d+)$")
        val RANGE = Regex("^([\\d.]+)\\s*(?:-|a|à)\\s*([\\d.]+)$")
        val NUMBER = Regex("^\\d+(\\.\\d+)?")
        val SKIP = Regex("plat a gratin|steamtop|soudeuse|sachet pour cuisson|bocaux|^moule|papier|film|glacons|^en plus|pour le moule|^eau$|^eau froide|^eau chaude|^eau tiede")
        val TECH = Regex("^(cuisson|faire|preparer|bouillon|fond|sauce|pate|base|beurre|huile|confiture|chutney)\\b|craquelin|mousse|bagna|verrine|toast|tartinade|\\bdip\\b|chips|cracker|amuse|aperitif|smoothie|glace|sorbet|oeufs? (poches|durs|mollets|brouilles)")
    }
}
