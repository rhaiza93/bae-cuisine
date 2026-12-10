package app.toque.ui.screens

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import app.toque.core.i18n.tr
import app.toque.core.i18n.trKey
import app.toque.core.json.list
import app.toque.core.json.obj
import app.toque.core.recipes.SearchIndex
import app.toque.recipes.RecipeRepo
import app.toque.ui.Icon
import app.toque.ui.MainActivity
import app.toque.ui.Screen
import app.toque.ui.Ui
import app.toque.web.WebControl
import java.util.Calendar

/** Filtres du téléphone : OU dans un groupe, ET entre les groupes. */
object Filters {
    enum class Mode { OR, ONE, AND }
    class Group(val id: String, val label: String, val mode: Mode)
    class Item(val id: String, val group: String, val label: String, val test: (SearchIndex.Entry) -> Boolean)

    val groups = listOf(Group("temps", trKey("Temps"), Mode.ONE), Group("viande", trKey("Ingrédient principal"), Mode.OR), Group("robot", trKey("Le robot"), Mode.AND),
        Group("kcal", trKey("Calories par portion"), Mode.ONE), Group("listes", trKey("Mes listes"), Mode.AND), Group("origine", trKey("Origine"), Mode.OR))

    /** Notes et cuissons faites (téléphones) : lues une fois par liste. */
    fun items(repo: RecipeRepo): List<Item> {
        val notes = WebControl.store?.notesJson()?.get("notes")?.obj() ?: emptyMap()
        fun made(e: SearchIndex.Entry) = notes[e.id]?.obj()?.get("made").list().isNotEmpty()
        val month = Calendar.getInstance().get(Calendar.MONTH) + 1
        fun kw(vararg w: String): (SearchIndex.Entry) -> Boolean = { e -> w.any { it in e.kw } }
        val vege = repo.regimes.bits(listOf("vege"))
        return listOf(
            Item("t20", "temps", trKey("20 min")) { it.totalMinutes in 1..20 },
            Item("t30", "temps", trKey("30 min")) { it.totalMinutes in 1..30 },
            Item("t45", "temps", trKey("45 min")) { it.totalMinutes in 1..45 },
            Item("t60", "temps", trKey("1 h")) { it.totalMinutes in 1..60 },
            Item("poulet", "viande", trKey("Poulet"), kw("poulet", "volaille", "dinde")),
            Item("boeuf", "viande", trKey("Bœuf"), kw("boeuf", "veau")),
            Item("porc", "viande", trKey("Porc"), kw("porc", "lardon", "jambon")),
            Item("agneau", "viande", trKey("Agneau"), kw("agneau", "mouton")),
            Item("poisson", "viande", trKey("Poisson"), kw("saumon", "poisson", "cabillaud", "thon", "crevette", "colin", "moule", "calamar")),
            Item("sansviande", "viande", trKey("Sans viande ni poisson")) { it.diets and vege != 0 },
            Item("auto", "robot", trKey("Presque tout seul (2 arrêts)")) { it.stops <= 2 },
            Item("facile", "robot", trKey("Facile")) { it.difficulty <= 1 },
            Item("saison", "robot", trKey("De saison")) { it.kw.isNotEmpty() && repo.regimes.inSeason(it.kw, month) },
            Item("k350", "kcal", trKey("350 max")) { it.kcal in 1..350 },
            Item("k500", "kcal", trKey("500 max")) { it.kcal in 1..500 },
            Item("k700", "kcal", trKey("700 max")) { it.kcal in 1..700 },
            Item("fav", "listes", trKey("Favoris")) { it.favorite },
            Item("note", "listes", trKey("4 étoiles et plus")) { ((notes[it.id]?.obj()?.get("rating") as? Number)?.toInt() ?: 0) >= 4 },
            Item("deja", "listes", trKey("Déjà faites")) { made(it) },
            Item("jamais", "listes", trKey("Jamais faites")) { !made(it) },
            Item("batch", "listes", trKey("Batch cooking")) { e -> e.tags.any { it.equals("batch cooking", true) } },
            Item("bae", "origine", trKey("Sélection Bae")) { it.id.startsWith("perso-") || it.id.startsWith("monde-") },
            Item("mc", "origine", trKey("Monsieur Cuisine")) { it.id.startsWith("web-") },
            Item("moi", "origine", trKey("Créées par moi")) { it.id.startsWith("user-") },
        )
    }

    fun accept(repo: RecipeRepo, chosen: Set<String>): ((SearchIndex.Entry) -> Boolean)? {
        if (chosen.isEmpty()) return null
        val all = items(repo).filter { it.id in chosen }
        val byGroup = groups.mapNotNull { g -> all.filter { it.group == g.id }.takeIf { it.isNotEmpty() }?.let { g.mode to it } }
        return { e -> byGroup.all { (mode, list) -> if (mode == Mode.AND) list.all { it.test(e) } else list.any { it.test(e) } } }
    }
}

/** Page des filtres : deux colonnes, le nombre de recettes obtenu toujours affiché. */
class FiltersScreen(a: MainActivity, private val chosen: MutableSet<String>, private val count: (Set<String>) -> Int) : Screen(a) {
    override val title get() = tr("Filtres")
    override val tab = "recettes"

    private lateinit var cols: LinearLayout
    private lateinit var go: LinearLayout
    private val items by lazy { Filters.items(a.app.recipes) }

    override fun build(): View {
        val root = Ui.vertical(c)
        root.setPadding(Ui.u(24), Ui.u(4), Ui.u(24), Ui.u(16))
        cols = Ui.horizontal(c, Gravity.TOP)
        root.addView(Ui.scroll(c, cols), LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        val bar = Ui.horizontal(c)
        bar.addView(Ui.button(c, tr("Tout effacer"), Ui.Style.GHOST, height = 60) { chosen.clear(); render() }, Ui.lp(Ui.WRAP, Ui.WRAP, r = 14))
        go = Ui.button(c, tr("Voir"), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 60) { a.back() }
        bar.addView(go, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        root.addView(bar, Ui.lp(Ui.MATCH, Ui.WRAP, t = 12))
        render()
        return root
    }

    private fun render() {
        cols.removeAllViews()
        val half = (Filters.groups.size + 1) / 2
        for ((k, part) in listOf(Filters.groups.take(half), Filters.groups.drop(half)).withIndex()) {
            val col = Ui.vertical(c)
            for (g in part) {
                col.addView(Ui.text(c, tr(g.label), 18f, Ui.TEXT2, Ui.MEDIUM), Ui.lp(t = 14, b = 10))
                for (pair in items.filter { it.group == g.id }.chunked(2)) {
                    val line = Ui.horizontal(c)
                    for ((n, it) in pair.withIndex()) {
                        val lbl = tr(it.label)
                        val t = Ui.toggleChip(c, lbl, it.id in chosen) { toggle(it, g) }
                        t.gravity = Gravity.CENTER
                        t.setPadding(Ui.u(6), 0, Ui.u(6), 0)
                        t.maxLines = 2
                        if (lbl.length > 18) t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ui.uf(15f))
                        line.addView(t, LinearLayout.LayoutParams(0, Ui.u(50), 1f).apply { if (n == 0) rightMargin = Ui.u(10) })
                    }
                    if (pair.size == 1) line.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f))
                    col.addView(line, Ui.lp(Ui.MATCH, Ui.WRAP, b = 10))
                }
            }
            cols.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { if (k == 0) rightMargin = Ui.u(30) })
        }
        val n = count(chosen)
        Ui.chipText(go).text = if (n == 0) tr("Aucune recette") else if (n == 1) tr("Voir 1 recette") else tr("Voir %d recettes", n)
        Ui.setButtonEnabled(go, n > 0)
    }

    private fun toggle(it: Filters.Item, g: Filters.Group) {
        if (!chosen.remove(it.id)) {
            if (g.mode == Filters.Mode.ONE) for (x in items) if (x.group == g.id) chosen.remove(x.id)
            chosen += it.id
        }
        render()
    }
}
