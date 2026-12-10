package app.toque.recipes

import app.toque.core.cook.Norm
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.SearchIndex
import app.toque.core.recipes.StepMachine
import app.toque.core.recipes.StepProgram
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Batch cooking : portage de batch.js (choix, ordre qui salit le moins le bol, consigne entre deux recettes, conservation). */
object Batch {
    class Keep(val fridge: Int, val freezer: Int, val note: String) {
        fun text(): String = (if (fridge > 0) tr("frigo jusqu'à %s", until(fridge)) else tr("pas au frigo")) +
            " · " + (if (freezer > 0) tr("congélation %d mois", freezer) else tr("pas de congélation"))
    }

    class Profile(
        val sweet: Boolean, val hot: Boolean, val dry: Boolean, val fish: Boolean, val meat: Boolean, val odor: Boolean, val coldStart: Boolean,
        val robotMin: Int, val offMin: Int, val stops: Int, val keep: Keep,
    ) {
        /** Ce qui salit le moins d'abord, l'odorant et le poisson en dernier. */
        val group: Int get() = if (dry && !hot && !odor && !meat) 0 else if (sweet) 1 else if (!odor && !meat) 2 else if (!fish) 3 else 4
    }

    /** Que faire du bol avant cette recette : 0 essuyer, 1 rincer, 2 laver. */
    class Wash(val level: Int, val text: String)

    class Item(val recipe: Recipe, val profile: Profile) {
        var before: Wash? = null
    }

    class Plan(val items: List<Item>, val robotMin: Int, val washes: Int)

    private fun heats(m: StepMachine?) = m != null && (m.tempC > 0 || m.program == StepProgram.TOAST || m.program == StepProgram.STEAM)

    fun profile(r: Recipe, theme: String, plat: String, stops: Int): Profile {
        val t = Norm.of(r.allIngredients.joinToString(" ") { it.name } + " " + r.title)
        val tt = Norm.of(r.title)
        val machines = r.steps.mapNotNull { it.machine }
        val sec = machines.sumOf { it.seconds }
        val first = machines.firstOrNull()
        val hot = machines.any { heats(it) }
        val dry = !hot && !LIQUID.containsMatchIn(t) && (DRY_ONLY.containsMatchIn(tt) || machines.all { it.seconds <= 60 })
        val fish = FISH.containsMatchIn(t)
        val robotMin = maxOf(1, Math.round(sec / 60.0).toInt())
        return Profile(theme == "Sucré", hot, dry, fish, MEAT.containsMatchIn(t), ODOR.containsMatchIn(t) || fish,
            first != null && !heats(first) && first.speed >= 4, robotMin, maxOf(0, r.totalMinutes - robotMin - r.prepMinutes), stops,
            keep(plat, tt, t, theme == "Sucré", fish))
    }

    /** Plat refroidi en moins de 2 h, en boîte fermée, réfrigérateur à 4 °C (jours au frais, mois au congélateur). */
    private fun keep(plat: String, tt: String, t: String, sweet: Boolean, fish: Boolean): Keep = when {
        fish -> Keep(2, 2, tr("poisson : 2 jours maximum au frais"))
        RICE.containsMatchIn(tt) || (RICE.containsMatchIn(t) && plat == "Plats") -> Keep(1, 1, tr("riz : refroidir en moins d'1 h, à manger le lendemain"))
        CREAM.containsMatchIn(tt) -> Keep(2, 0, tr("à base d'œufs ou de crème : ne se congèle pas"))
        DOUGH.containsMatchIn(tt) -> Keep(2, 2, tr("pâte filmée au contact"))
        plat == "Sauces et bases" -> Keep(4, 3, tr("en bocal fermé, ou en portions au congélateur"))
        plat == "Soupes" -> Keep(3, 3, tr("se congèle très bien en portions"))
        plat == "Pains" -> Keep(0, 2, tr("2 jours à température ambiante, sinon congeler en tranches"))
        sweet -> Keep(3, 2, "")
        else -> Keep(3, 3, "")
    }

    fun order(list: List<Item>): List<Item> = list.sortedWith(compareBy<Item> { it.profile.group }.thenByDescending { it.profile.offMin }.thenBy { Norm.of(it.recipe.title) })

    fun between(a: Profile, b: Profile, next: String): Wash = when {
        (a.fish && !b.fish) || (a.odor && !b.odor) || (a.meat && b.sweet) ->
            Wash(2, tr("Lave le bol, la lame et le couvercle à l'eau chaude savonneuse, sinon le goût passe dans « %s ».", next))
        a.hot && b.coldStart -> Wash(1, tr("Rince le bol à l'eau froide : il doit être froid pour hacher sans chauffer."))
        a.dry && !a.hot -> Wash(0, tr("Un coup d'essuie-tout dans le bol suffit."))
        a.sweet && !b.sweet -> Wash(1, tr("Rince le bol et la lame à l'eau chaude."))
        else -> Wash(1, tr("Rince rapidement le bol à l'eau chaude."))
    }

    fun plan(list: List<Item>): Plan {
        val items = order(list)
        for ((i, it) in items.withIndex()) it.before = if (i == 0) null else between(items[i - 1].profile, it.profile, it.recipe.title)
        return Plan(items, items.sumOf { it.profile.robotMin + it.profile.stops } + maxOf(0, items.size - 1) * 4, items.count { it.before?.level == 2 })
    }

    fun until(days: Int): String {
        val d = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, days) }
        return SimpleDateFormat("EEE d", I18n.locale).format(d.time)
    }

    /** Se garde, pas trop longue, pas trop d'arrêts. */
    fun suitable(e: SearchIndex.Entry): Boolean = e.plat in KEEP_PLATS && !NOT_AHEAD.containsMatchIn(Norm.of(e.title)) && e.totalMinutes in 10..150 && e.stops <= 5 &&
        !CLEAN.containsMatchIn(Norm.of(e.title))

    /** Une soupe, deux plats, une base, un dessert. */
    fun suggest(list: List<SearchIndex.Entry>): List<String> {
        val pool = list.filter { suitable(it) }.shuffled()
        val out = ArrayList<String>()
        val wanted: List<(SearchIndex.Entry) -> Boolean> = listOf({ it.plat == "Soupes" }, { it.plat == "Plats" }, { it.plat == "Plats" }, { it.plat == "Sauces et bases" }, { it.plat == "Desserts" || it.plat == "Gâteaux" })
        // liste déjà mélangée : le premier parmi les mieux notés (favori, photo)
        for (test in wanted) pool.filter { test(it) && it.id !in out }.maxByOrNull { (if (it.favorite) 3 else 0) + (if (it.image.isNotBlank()) 1 else 0) }?.let { out += it.id }
        return out
    }

    private val KEEP_PLATS = setOf("Plats", "Soupes", "Sauces et bases", "Desserts", "Gâteaux", "Pains", "Accompagnements", "Tartes et cakes salés", "Petit-déjeuner", "Confiseries", "Entrées")
    private val NOT_AHEAD = Regex("\\b(frites?|salade verte|tartare|carpaccio|ceviche|smoothie|milk ?shake|omelette|souffle|cocktail|mojito|granite|chantilly|oeufs? (mollets?|poches?|brouilles?)|tempura|beignets?)\\b")
    private val ODOR = Regex("\\b(ail|oignons?|echalotes?|poireaux?|curry|cumin|piment|harissa|gingembre|citronnelle|lardons?|bacon|chorizo|anchois|munster|maroilles|roquefort)\\b")
    private val FISH = Regex("\\b(poisson|saumon|thon|cabillaud|colin|merlu|lieu|sardines?|maquereaux?|truite|dorade|crevettes?|moules?|calamars?|seiche|crabe|fruits de mer|surimi|petoncles?|coquillages?|crustaces?|saint-jacques|st-jacques|saint jacques|gambas|langoustines?|homard|ecrevisses?|huitres?|palourdes?|poulpes?|encornets?|lottes?|rougets?|harengs?|haddock|eglefin|fletan|turbot|tilapia|pangasius|soles?|raies?|perches?|limande|espadon|bulots?|praires?|anguille|chipirons?|tourteau)\\b")
    private val MEAT = Regex("\\b(viande|boeuf|veau|porc|agneau|poulet|dinde|canard|lapin|saucisses?|jambon|lardons?|chorizo|merguez|steak|hache)\\b")
    private val RICE = Regex("\\b(riz|risotto|paella|biryani|pilaf|arroz)\\b")
    private val CREAM = Regex("\\b(creme anglaise|creme patissiere|mousse|tiramisu|panna cotta|flan|creme brulee|ile flottante|mayonnaise|aioli)\\b")
    private val DOUGH = Regex("\\b(pate a pizza|pate brisee|pate sablee|pate feuilletee|pate a pain|pate a crepes?|pate a gaufres?)\\b")
    private val DRY_ONLY = Regex("\\b(chapelure|sucre glace|sucre vanille|poudre|epices? moulues?|gomasio|praline|concassees?)\\b")
    private val LIQUID = Regex("\\b(eau|lait|creme|huile|bouillon|jus|vin|sauce)\\b")
    private val CLEAN = Regex("^(nettoyage|rincage|prelavage|detartrage)")
}
