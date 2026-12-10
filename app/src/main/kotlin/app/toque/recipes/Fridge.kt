package app.toque.recipes

import android.content.Context
import app.toque.core.cook.Norm
import app.toque.core.i18n.I18n
import app.toque.core.json.Json
import app.toque.core.json.list
import app.toque.core.json.obj
import app.toque.core.recipes.RecipeTranslator
import app.toque.core.recipes.SearchIndex

/** Mon frigo : ingrédients par rayon (assets/robot/frigo.json) et recettes possibles avec ce qu'on a. */
class Fridge(c: Context) {
    class Shelf(val title: String, val items: List<String>)
    class Found(val entry: SearchIndex.Entry, val got: Int, val missing: List<String>)

    private val pots = Pots.get(c)
    val shelves: List<Shelf> = Json.parse(c.assets.open("robot/frigo.json").use { it.readBytes().toString(Charsets.UTF_8) }).list()
        .map { e -> Shelf(e.obj()["t"].toString(), e.obj()["l"].list().map { it.toString() }) }
        .let { l -> val i = l.indexOfFirst { it.title == "Épices" }; l.take(i) + Shelf("Petits pots", pots.names) + l.drop(i) }
    val all: List<String> = shelves.flatMap { it.items }

    /** Ce que le mot désigne dans une liste d'ingrédients : mots entiers, pluriels compris. */
    private class Word(val stem: String, val re: Regex)

    private fun word(w: String): Word? {
        val parts = norm(w).split(SPACE).filter { it.length > 1 }
        if (parts.isEmpty()) return null
        val stems = parts.map { Regex.escape(it.replace(END, "")) + "(s|x)?" }
        return Word(" " + parts[0].replace(END, ""), Regex(" " + stems.joinToString("[ ,]+(?:[a-z]+ )?") + "(?![a-z])"))
    }

    private class Cached(
        val entry: SearchIndex.Entry,
        val names: List<String>,
        val origIdx: IntArray,
        val norms: List<String>,
    )

    private var cachedFor: SearchIndex? = null
    private var cached: List<Cached> = emptyList()

    /** À appeler hors du fil principal. Toutes les recettes qui utilisent au moins deux ingrédients (un si on n'en a qu'un). */
    @Synchronized
    fun search(repo: RecipeRepo, have: List<String>): List<Found> {
        if (have.isEmpty()) return emptyList()
        val index = repo.index
        if (cachedFor !== index) {
            val lists = repo.ingredientNames()
            cached = index.entries.filter { it.plat in PLATS }.mapNotNull { e ->
                val raw = lists[e.id] ?: return@mapNotNull null
                val names = ArrayList<String>(raw.size)
                val idx = ArrayList<Int>(raw.size)
                val norms = ArrayList<String>(raw.size)
                for ((k, rawName) in raw.withIndex()) {
                    if (rawName.isNotEmpty() && !PANTRY.containsMatchIn(Norm.of(rawName))) {
                        names += rawName
                        idx += k
                        norms += " " + norm(rawName) + " "
                    }
                }
                if (names.size < 2) null else Cached(e, names, idx.toIntArray(), norms)
            }
            cachedFor = index
        }
        val words = have.mapNotNull { word(it) }
        val mine = have.filter { w -> pots.pots.any { it.name == w || w in it.alias } }
        val covered = HashMap<String, Boolean>()
        val translate = repo.translateEnabled()
        val lang = I18n.code
        val phrases = if (translate) repo.phrasesFor(lang) else emptyMap()
        val cachedTrans = if (translate) repo.cachedIngredientNames(lang) else emptyMap()
        val out = ArrayList<Found>()
        for (item in cached) {
            val e = item.entry
            if (!repo.allowed(e)) continue
            var got = 0
            val missIndices = ArrayList<Int>()
            for ((i, n) in item.norms.withIndex()) {
                val orig = item.names[i]
                if (words.any { n.contains(it.stem) && it.re.containsMatchIn(n) } ||
                    (mine.isNotEmpty() && covered.getOrPut(orig) { pots.covers(orig, mine) })) {
                    got++
                } else {
                    missIndices += i
                }
            }
            if (got == 0 || (have.size >= 2 && got < 2)) continue
            val missing = if (translate) {
                val tIngs = cachedTrans[e.id]
                missIndices.map { i ->
                    val tName = tIngs?.getOrNull(item.origIdx[i])?.substringBefore(',')?.substringBefore('(')?.trim()
                    if (!tName.isNullOrBlank()) tName else RecipeTranslator.translateIngredient(item.names[i], lang, phrases)
                }
            } else {
                missIndices.map { item.names[it] }
            }
            out += Found(e, got, missing)
        }
        return out.sortedByDescending { it.got * 3 - it.missing.size * 1.6 + (if (it.missing.isEmpty()) 10 else 0) + (if (it.entry.image.isNotBlank()) 1 else 0) }
    }

    companion object {
        private val SPACE = Regex("\\s+")
        private val END = Regex("[sx]$")
        private val PUNCT = Regex("[’'\\-]")
        private val PLATS = setOf("Plats", "Soupes", "Entrées", "Accompagnements", "Desserts", "Gâteaux", "Tartes et cakes salés")

        /** On l'a toujours, ou c'est facultatif : ne compte pas comme « il manque » (même liste que le téléphone). */
        private val PANTRY = Regex("\\b(sel|poivre|huile|eau|sucre|farine|epices?|bouillon|vinaigre|levure|cumin|paprika|curry|curcuma|cannelle|muscade|origan|thym|laurier|romarin|moutarde|sauce soja|concentre|maizena|fecule|bicarbonate|vanille|piment|herbes de provence|ail en poudre|gingembre moulu|coriandre moulue|glacons|matiere grasse|persil|ciboulette|coriandre|basilic|aneth|menthe|cerfeuil|estragon|herbes)\\b")

        fun norm(s: String) = Norm.of(s).replace(PUNCT, " ")

        @Volatile private var instance: Fridge? = null
        fun get(c: Context): Fridge = instance ?: synchronized(this) { instance ?: Fridge(c.applicationContext).also { instance = it } }
    }
}
