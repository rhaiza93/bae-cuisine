package app.toque.core.cook

import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.recipes.Ingredient
import app.toque.core.recipes.Recipe
import java.util.Locale

/** Doses à rappeler à chaque étape : les ingrédients nommés dans son texte, avec leur quantité. */
object StepDoses {
    /** [qty] « 400 g », [name] « pommes de terre », [total] : l'ingrédient sert à plusieurs étapes (quantité en tout). */
    class Dose(val ingredient: Ingredient, val qty: String, val name: String, val total: Boolean) {
        val text: String get() = listOf(qty, name).filter { it.isNotEmpty() }.joinToString(" ") + if (total) " " + tr("(en tout)") else ""
    }

    private val NOT_WORD = Regex("[^a-z0-9]+")
    private val END = Regex("(aux|eaux|s|x)$")
    private val STATED = Regex("\\d[\\d.,/ ]*(g|gr|kg|ml|cl|l|c|cuil\\w*|cuillere\\w*|pincees?|gousses?|brins?|feuilles?|tranches?|morceaux?|boites?|sachets?|cubes?)?( a (cafe|soupe))?( (de|d|du|des|la|le|les|l))*( \\w+)? ?$")
    private val ADD = Regex("\\b(ajout\\w*|mett\\w*|mets|vers\\w*|incorpor\\w*|pes\\w*|parsem\\w*|dispos\\w*|plac\\w*|introdui\\w*|plong\\w*)\\b")
    private val ALL = Regex("\\b(tous les ingredients|tout le reste)\\b")
    private val OTHERS = Regex("\\b(tous les autres|reste des ingredients|autres ingredients|ingredients restants)\\b")
    private val GENERIC = setOf("de", "du", "des", "la", "le", "les", "et", "en", "au", "aux", "a", "d", "l", "un", "une", "ou", "frais", "fraiche", "fraiches", "cuit", "cuits", "cuite", "cuites", "moulu", "moulue",
        "sec", "seche", "secs", "seches", "gros", "grosse", "petit", "petite", "petits", "petites", "haut", "hauts", "blanc", "blancs", "filet", "filets", "morceau", "morceaux", "brin", "brins", "gousse", "gousses",
        "feuille", "feuilles", "branche", "branches", "tranche", "tranches", "boite", "boites", "sachet", "sachets", "cube", "cubes", "cuisse", "cuisses", "pincee", "pincees", "tige", "tiges", "bouquet", "poignee", "pour", "avec", "sans", "entier", "entiere")

    private fun words(s: String) = Norm.of(s).split(NOT_WORD).filter { it.isNotEmpty() }
    private fun stem(w: String) = w.replace(END, "").take(7)
    private fun keys(i: Ingredient): List<String> {
        val all = words(i.name.substringBefore(',').substringBefore('('))
        val good = all.filter { it.length > 2 && it !in GENERIC }
        // « blancs de poulet » → poulet ; « 2 blancs d'œufs » garde blanc s'il ne reste rien
        return good.ifEmpty { all.filter { it.length > 2 } }.map { stem(it) }.distinct()
    }

    /** Ingrédients nommés à chaque étape. */
    private fun match(r: Recipe): List<List<Ingredient>> {
        val items = r.allIngredients.map { it to keys(it) }.filter { it.second.isNotEmpty() }
        val count = HashMap<String, Int>()
        for ((_, k) in items) for (w in k) count[w] = (count[w] ?: 0) + 1
        val seen = HashSet<Ingredient>()
        return r.steps.map { s ->
            val t = words(s.text).map { stem(it) }.toSet()
            val text = words(s.text).joinToString(" ")
            val found = when {
                ALL.containsMatchIn(text) -> items.map { it.first }
                OTHERS.containsMatchIn(text) -> items.map { it.first }.filter { it !in seen } + items.filter { hit(it.second, t, count) }.map { it.first }
                else -> items.filter { hit(it.second, t, count) }.map { it.first }
            }.distinct()
            seen += found
            found
        }
    }

    private fun hit(k: List<String>, t: Set<String>, count: Map<String, Int>): Boolean {
        val present = k.filter { it in t }
        if (present.isEmpty()) return false
        // un mot qui n'appartient qu'à cet ingrédient suffit ; un mot partagé (« pâte de curry », « pâte de tamarin ») demande tous les mots
        return present.any { count[it] == 1 } || present.size == k.size
    }

    fun of(r: Recipe, index: Int, scale: Double = 1.0): List<Dose> {
        val step = r.steps.getOrNull(index) ?: return emptyList()
        val all = match(r)
        val adding = r.steps.map { ADD.containsMatchIn(Norm.of(it.text)) }
        val text = " " + words(step.text).joinToString(" ") + " "
        val out = ArrayList<Dose>()
        for (i in all[index]) {
            if (i.qty.isBlank()) continue
            val first = all.indexOfFirst { i in it }
            if (index != first && !adding[index]) continue
            if (stated(text, i)) continue
            val uses = all.indices.count { i in all[it] && (adding[it] || it == first) }
            out += Dose(i, quantity(i, scale), i.name.substringBefore(',').substringBefore('(').trim(), uses > 1)
        }
        return out
    }

    /** L'étape dit déjà combien (« ajouter 100 g de sucre ») : rien à rappeler, et surtout pas le total. */
    private fun stated(text: String, i: Ingredient): Boolean {
        val k = keys(i)
        val w = text.trim().split(" ")
        for ((n, x) in w.withIndex()) {
            if (stem(x) !in k) continue
            val before = w.subList(maxOf(0, n - 6), n).joinToString(" ")
            if (STATED.containsMatchIn(before)) return true
        }
        return false
    }

    private val NUMBER = Regex("^(\\d+(?:[.,]\\d+)?)$")

    private fun quantity(i: Ingredient, scale: Double): String {
        val n = NUMBER.find(i.qty.trim())?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
        val q = if (scale == 1.0 || n == null) i.qty.trim() else {
            val v = n * scale
            if (v >= 20 || v == Math.floor(v)) Math.round(v).toString() else String.format(I18n.locale, "%.1f", v).removeSuffix(",0").removeSuffix(".0")
        }
        return (q + " " + i.unit.trim()).trim()
    }
}
