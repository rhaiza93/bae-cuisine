package app.toque.core.recipes

import java.text.Normalizer

object TextNorm {
    private val STOP = hashSetOf(
        "de", "du", "des", "la", "le", "les", "l", "d", "et", "a", "au", "aux", "en", "un", "une",
        "pour", "sur", "par", "ou", "son", "sa", "ses", "mon", "ma", "mes", "the", "of", "with", "y",
        "recette", "recettes",
    )

    /** Minuscules sans accents, mots séparés par une espace. Sans expression régulière : bien plus rapide sur le robot. */
    fun normalize(s: String): String {
        val low = s.lowercase()
        var ascii = true
        for (c in low) if (c.code > 127) { ascii = false; break }
        val t = if (ascii) low
        else Normalizer.normalize(low.replace("œ", "oe").replace("æ", "ae").replace("ß", "ss"), Normalizer.Form.NFD)
        val out = StringBuilder(t.length)
        var gap = false
        for (c in t) {
            if (c in 'a'..'z' || c in '0'..'9') {
                if (gap && out.isNotEmpty()) out.append(' ')
                gap = false
                out.append(c)
            } else if (c.code < 128 || Character.getType(c) != Character.NON_SPACING_MARK.toInt()) gap = true
        }
        return out.toString()
    }

    /** Pluriels français simples : pommes -> pomme, choux -> chou, gâteaux -> gateau. */
    fun stem(w: String): String = when {
        w.length > 4 && w.endsWith("aux") -> w.dropLast(1)
        w.length > 3 && (w.endsWith("s") || w.endsWith("x")) && !w.endsWith("ss") -> w.dropLast(1)
        else -> w
    }

    fun tokens(s: String, keepStopWords: Boolean = false): List<String> {
        val n = normalize(s)
        if (n.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        for (w in n.split(' ')) {
            if (w.isEmpty()) continue
            if (!keepStopWords && w in STOP) continue
            out += stem(w)
        }
        return out
    }

    /** Lettres doublées ramenées à une seule. */
    fun single(s: String): String {
        val b = StringBuilder(s.length)
        for (ch in s) if (b.isEmpty() || b[b.length - 1] != ch) b.append(ch)
        return b.toString()
    }

    /** Distance de Damerau-Levenshtein (transpositions adjacentes) bornée par [max]. */
    fun distance(a: String, b: String, max: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > max) return max + 1
        val n = a.length
        val m = b.length
        var prev2 = IntArray(m + 1)
        var prev = IntArray(m + 1) { it }
        var cur = IntArray(m + 1)
        for (i in 1..n) {
            cur[0] = i
            var rowMin = cur[0]
            for (j in 1..m) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var v = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = minOf(v, prev2[j - 2] + 1)
                cur[j] = v
                if (v < rowMin) rowMin = v
            }
            if (rowMin > max) return max + 1
            val t = prev2
            prev2 = prev
            prev = cur
            cur = t
        }
        return prev[m]
    }
}

/** Filtres de la liste de recettes. */
data class RecipeFilter(
    val category: String = "",
    val favoritesOnly: Boolean = false,
    val source: RecipeSource? = null,
    val maxMinutes: Int = 0,
    val theme: String = "",
    val cuisine: String = "",
    val plat: String = "",
    /** Filtres et profil de l'écran (null : tout). */
    val accept: ((SearchIndex.Entry) -> Boolean)? = null,
)

/**
 * Index de recherche en mémoire : tolérant aux accents, aux pluriels et aux fautes de frappe,
 * pondéré (titre > catégorie/tags > ingrédients > étapes). Quelques millisecondes pour
 * des milliers de recettes, même sur la tablette d'origine.
 */
class SearchIndex private constructor(private val core: Core, val entries: List<Entry>) {

    constructor(recipes: List<Recipe>) : this(Docs(recipes.map { docOf(it) }))

    constructor(docs: Docs) : this(Core(docs.list), docs.list.map { it.entry })

    class Entry(
        val id: String,
        val title: String,
        val category: String,
        val tags: List<String>,
        val favorite: Boolean,
        val source: RecipeSource,
        val totalMinutes: Int,
        val image: String,
        val machineSteps: Int,
        val normTitle: String,
        val rating: Double = 0.0,
        val ratingCount: Int = 0,
        /** Classement du téléphone : Salé/Sucré, cuisine du monde, type de plat, nombre d'arrêts. */
        val theme: String = "",
        val cuisine: String = "",
        val plat: String = "",
        val stops: Int = 0,
        /** Ingrédients et titre sans accents (filtres, aliments exclus) ; vide tant que le catalogue n'est pas préparé. */
        val kw: String = "",
        /** Un bit par régime respecté. */
        val diets: Int = 0,
        val difficulty: Int = 1,
        val kcal: Int = 0,
    ) {
        fun withFavorite(on: Boolean) = if (on == favorite) this else Entry(id, title, category, tags, on, source, totalMinutes, image,
            machineSteps, normTitle, rating, ratingCount, theme, cuisine, plat, stops, kw, diets, difficulty, kcal)
    }

    /** Recette réduite à ce qu'il faut pour la chercher ; [terms] : mots par poids (titre, catégorie, ingrédients, étapes). */
    class Doc(val entry: Entry, val terms: String)
    class Docs(val list: List<Doc>)

    /**
     * Recettes contenant un mot : numéro × 32 + [ING] (le mot est dans un ingrédient) + poids du premier
     * champ où il apparaît, dans un tableau d'entiers (pas d'objet par recette).
     */
    private class Posting {
        var a = IntArray(4)
        var n = 0
        fun add(doc: Int, weight: Int, ingredient: Boolean) {
            if (n == a.size) a = a.copyOf(n * 2)
            a[n++] = doc * 32 + (if (ingredient) ING else 0) + weight
        }
        /** Le mot revient dans un champ suivant de la même recette : seul le drapeau ingrédient change. */
        fun repeat(doc: Int, ingredient: Boolean): Boolean {
            if (n == 0 || a[n - 1] shr 5 != doc) return false
            if (ingredient) a[n - 1] = a[n - 1] or ING
            return true
        }
        inline fun each(f: (Int, Int) -> Unit) {
            for (i in 0 until n) f(a[i] shr 5, a[i] and 15)
        }
        inline fun eachIngredient(f: (Int) -> Unit) {
            for (i in 0 until n) if (a[i] and ING != 0) f(a[i] shr 5)
        }
        companion object { const val ING = 16 }
    }

    private class Core(docs: List<Doc>) {
        val postings = HashMap<String, Posting>(16384)
        val vocabulary: Array<String>

        init {
            for ((index, d) in docs.withIndex()) {
                val t = d.terms
                var w = 0
                var from = 0
                for (i in 0..t.length) {
                    val c = if (i < t.length) t[i] else ' '
                    if (c != ' ' && c != SEP) continue
                    if (i > from) {
                        val word = t.substring(from, i)
                        var p = postings[word]
                        if (p == null) { p = Posting(); postings[word] = p }
                        if (!p.repeat(index, w == 2)) p.add(index, WEIGHTS[minOf(w, 3)], w == 2)
                    }
                    if (c == SEP) w++
                    from = i + 1
                }
            }
            vocabulary = postings.keys.toTypedArray().also { java.util.Arrays.sort(it) }
        }
    }

    /** Même index, favoris changés (instantané : rien n'est recalculé). */
    fun withFavorites(favorites: Set<String>) = SearchIndex(core, entries.map { it.withFavorite(it.id in favorites) })

    private val vocabulary get() = core.vocabulary
    private val postings get() = core.postings

    data class Hit(val entry: Entry, val score: Double, val matched: Int)

    companion object {
        private const val W_INGREDIENT = 4
        private const val SEP = '|'
        private val WEIGHTS = intArrayOf(10, 5, W_INGREDIENT, 1)

        fun docOf(r: Recipe): Doc {
            val seen = HashSet<String>()
            val terms = StringBuilder()
            fun add(text: String) {
                for (t in TextNorm.tokens(text)) if (seen.add(t)) terms.append(t).append(' ')
            }
            add(r.title)
            terms.append(SEP)
            add(r.category)
            for (t in r.tags) add(t)
            terms.append(SEP)
            // les mots des ingrédients sont tous écrits, même déjà vus dans le titre : la recherche par
            // ingrédients doit les trouver (l'index ne compte qu'une fois un mot répété)
            val ing = HashSet<String>()
            for (x in r.allIngredients) for (t in TextNorm.tokens(x.name)) if (ing.add(t)) { seen += t; terms.append(t).append(' ') }
            terms.append(SEP)
            for (x in r.steps) add(x.text)
            return Doc(Entry(r.id, r.title, r.category, r.tags, r.favorite, r.source, r.totalMinutes, r.image,
                r.machineSteps, TextNorm.normalize(r.title), r.rating, r.ratingCount), terms.toString())
        }
    }

    val categories: List<String> by lazy {
        entries.map { it.category }.filter { it.isNotBlank() }.distinct().sortedBy { TextNorm.normalize(it) }
    }

    private fun prefixMatches(token: String): List<String> {
        var lo = java.util.Arrays.binarySearch(vocabulary, token)
        if (lo < 0) lo = -lo - 1
        val out = ArrayList<String>()
        var i = lo
        while (i < vocabulary.size && vocabulary[i].startsWith(token) && out.size < 64) {
            out += vocabulary[i]
            i++
        }
        return out
    }

    /** Termes candidats pour un mot de la requête, avec leur qualité de correspondance. */
    private fun candidates(token: String): Map<String, Double> {
        val c = HashMap<String, Double>()
        if (postings.containsKey(token)) c[token] = 1.0
        if (token.length >= 2) for (t in prefixMatches(token)) if (t != token) c[t] = maxOf(c[t] ?: 0.0, 0.75)
        if (token.length >= 4) {
            val max = if (token.length >= 8) 2 else 1
            for (t in vocabulary) {
                if (c.containsKey(t)) continue
                if (kotlin.math.abs(t.length - token.length) > maxOf(max, 2)) continue
                if (t[0] != token[0] && token.length < 6) continue
                // lettres doublées ou oubliées : « passuj » trouve « pasulj »
                if (token.length >= 5 && t.length >= 5 && t.startsWith(token.substring(0, 2)) && TextNorm.distance(TextNorm.single(token), TextNorm.single(t), 1) <= 1) {
                    c[t] = 0.45
                    continue
                }
                if (kotlin.math.abs(t.length - token.length) > max) continue
                val d = TextNorm.distance(token, t, max)
                if (d <= max) c[t] = if (d == 1) 0.55 else 0.35
            }
        }
        return c
    }

    private fun accepts(e: Entry, f: RecipeFilter): Boolean {
        if (f.category.isNotEmpty() && e.category != f.category) return false
        if (f.favoritesOnly && !e.favorite) return false
        if (f.theme.isNotEmpty() && e.theme != f.theme) return false
        if (f.cuisine.isNotEmpty() && e.cuisine != f.cuisine) return false
        if (f.plat.isNotEmpty() && e.plat != f.plat) return false
        if (f.accept != null && !f.accept.invoke(e)) return false
        if (f.source != null && e.source != f.source) return false
        if (f.maxMinutes > 0 && (e.totalMinutes <= 0 || e.totalMinutes > f.maxMinutes)) return false
        return true
    }

    fun search(query: String, filter: RecipeFilter = RecipeFilter(), limit: Int = 500): List<Hit> {
        val tokens = TextNorm.tokens(query).distinct()
        if (tokens.isEmpty()) {
            return entries.filter { accepts(it, filter) }
                .sortedWith(compareByDescending<Entry> { it.favorite }.thenBy { it.normTitle })
                .take(limit).map { Hit(it, 0.0, 0) }
        }
        val perToken = tokens.map { tok ->
            val scores = HashMap<Int, Double>()
            for ((term, quality) in candidates(tok)) {
                val p = postings[term] ?: continue
                p.each { doc, weight ->
                    val s = quality * weight
                    if (s > (scores[doc] ?: 0.0)) scores[doc] = s
                }
            }
            scores
        }
        val normQuery = TextNorm.normalize(query)
        val totals = HashMap<Int, Double>()
        val counts = HashMap<Int, Int>()
        for (scores in perToken) for ((doc, s) in scores) {
            totals[doc] = (totals[doc] ?: 0.0) + s
            counts[doc] = (counts[doc] ?: 0) + 1
        }
        val hits = ArrayList<Hit>()
        for ((doc, total) in totals) {
            val e = entries[doc]
            if (!accepts(e, filter)) continue
            val matched = counts[doc] ?: 0
            var score = total
            if (matched == tokens.size) score += 100.0
            if (e.normTitle.startsWith(normQuery)) score += 20.0 else if (e.normTitle.contains(normQuery)) score += 10.0
            if (e.favorite) score += 1.0
            hits += Hit(e, score, matched)
        }
        val full = hits.filter { it.matched == tokens.size }
        val result = if (full.isNotEmpty()) full else hits
        return result.sortedWith(compareByDescending<Hit> { it.score }.thenBy { it.entry.normTitle }).take(limit)
    }

    /**
     * « Qu'est-ce que je peux faire avec… » : classe par nombre d'ingrédients présents. Seuls les
     * ingrédients comptent (pas le titre ni la catégorie) ; un ingrédient de plusieurs mots (« pommes de
     * terre ») demande tous ses mots ; pas de préfixe (« lait » ne trouve pas « laitue »), une faute de
     * frappe seulement à partir de 5 lettres.
     */
    fun withIngredients(list: List<String>, filter: RecipeFilter = RecipeFilter()): List<Hit> {
        val wanted = list.map { it.trim() }.filter { it.isNotEmpty() }
        if (wanted.isEmpty()) return emptyList()
        val counts = HashMap<Int, Int>()
        for (w in wanted) {
            var docs: HashSet<Int>? = null
            for (tok in TextNorm.tokens(w)) {
                val found = HashSet<Int>()
                for ((term, q) in candidates(tok)) {
                    if (q < 1.0 && (tok.length < 5 || q < 0.45 || q > 0.55)) continue
                    // un ingrédient est un mot entier : « lait » ne doit pas trouver « laitue » (audit de merme01) ;
                    // un pluriel ou une faute de frappe sur un mot long passent encore
                    if (q < 1.0 && term.startsWith(tok) && term.length - tok.length > 1) continue
                    postings[term]?.eachIngredient { found += it }
                }
                docs = if (docs == null) found else docs.apply { retainAll(found) }
            }
            for (d in docs ?: continue) counts[d] = (counts[d] ?: 0) + 1
        }
        return counts.filter { accepts(entries[it.key], filter) }
            .map { Hit(entries[it.key], it.value.toDouble(), it.value) }
            .sortedWith(compareByDescending<Hit> { it.matched }.thenBy { it.entry.normTitle })
    }
}
