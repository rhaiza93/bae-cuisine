package app.toque.recipes

import app.toque.core.cook.Norm
import app.toque.core.json.Json

/**
 * Régimes, allergies et saisons : les règles du téléphone (assets/robot/regimes.json, extrait de courses.js).
 * Aide au choix, pas une garantie : pour une allergie grave, lire les étiquettes.
 */
class Regimes(json: String) {
    class Diet(val id: String, val label: String, val bit: Int, val forbid: List<Regex>, val tag: String)

    val diets: List<Diet>
    private val clean: Regex
    private val season: List<Pair<String, Set<Int>>>
    private val expand: Map<String, List<String>>

    init {
        val m = Json.parse(json) as Map<*, *>
        diets = (m["diets"] as List<*>).mapIndexed { i, e ->
            val d = e as Map<*, *>
            Diet(d["id"] as String, d["label"] as String, 1 shl i, (d["forbid"] as List<*>).map { Regex(it as String) }, d["tag"] as String)
        }
        clean = Regex(m["clean"] as String)
        season = (m["season"] as List<*>).map { e -> val x = e as List<*>; (x[0] as String) to (x[1] as List<*>).map { (it as Number).toInt() }.toSet() }
        expand = (m["expand"] as Map<*, *>).entries.associate { (k, v) -> k.toString() to ((v as? List<*>)?.map { it.toString() } ?: emptyList()) }
    }

    /** Texte comparé aux règles : tous les ingrédients et le titre, sans accents. */
    fun keywords(ingredients: List<String>, title: String): String = Norm.of(ingredients.joinToString(" ") + " " + title)

    /** Un bit par régime respecté. */
    fun mask(kw: String, tags: List<String>): Int {
        val k = clean.replace(" $kw ") { r ->
            val v = r.value
            when {
                v.startsWith("noix de cajou") -> "cajou"
                v.startsWith("beurre de cacahuete") -> " cacahuete "
                v.startsWith("caviar") -> " aubergine "
                v.startsWith("vinaigre") -> " vinaigre "
                else -> " "
            }
        }
        val t = tags.map { Norm.of(it) }
        var out = 0
        for (d in diets) if ((d.tag.isNotEmpty() && d.tag in t) || d.forbid.none { it.containsMatchIn(k) }) out = out or d.bit
        return out
    }

    fun bits(ids: Collection<String>): Int = diets.filter { it.id in ids }.fold(0) { a, d -> a or d.bit }

    fun inSeason(kw: String, month: Int): Boolean {
        val k = " " + TOMATES.replace(kw, "tomate") + " "
        var found = false
        for ((p, months) in season) {
            if (!k.contains(" $p") || (p == "pomme" && PATATE.containsMatchIn(k))) continue
            if (month !in months) return false
            found = true
        }
        return found
    }

    /** Aliment exclu (« champignon », « fruits de mer »…), pluriels compris. */
    fun excluded(word: String): Regex? {
        val k = Norm.of(word).trim()
        if (k.isEmpty()) return null
        val words = (expand[k] ?: expand[k.removeSuffix("s")] ?: listOf(k)).map { Regex.escape(it.removeSuffix("s")) + "(s|x)?" }
        return Regex("[^a-z](" + words.joinToString("|") + ")[^a-z]")
    }

    companion object {
        private val TOMATES = Regex("tomates? cerises?")
        private val PATATE = Regex("pommes? de terre")

        /** Calories d'un bocal ou d'un pain entier données pour une portion : valeur ignorée (même règle que le téléphone). */
        fun batchKcal(kcal: Int, servings: Int, plat: String): Boolean {
            val s = if (servings > 0) servings else 1
            return kcal > 1500 || (kcal > 1000 && s <= 2) || (kcal > 700 && s <= 3 && plat in setOf("Sauces et bases", "Bases sucrées", "Pains", "Confiseries"))
        }

        /** Calories par portion affichées, dans la liste comme dans la fiche : 0 si inconnues ou d'un bocal entier. */
        fun shownKcal(kcal: Int, servings: Int, plat: String): Int =
            if (kcal <= 0 || batchKcal(kcal, servings, plat)) 0 else kcal
    }
}
