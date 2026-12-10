package app.toque.ui.screens

import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.Prefs
import app.toque.core.i18n.tr
import app.toque.core.i18n.trKey
import app.toque.core.recipes.RecipeFilter
import app.toque.core.recipes.SearchIndex
import app.toque.ui.Icon
import app.toque.ui.ImageLoader
import app.toque.ui.MainActivity
import app.toque.ui.Screen
import app.toque.ui.Ui
import java.util.concurrent.Executors

/**
 * Catalogue des recettes Lidl : recherche instantanée tolérante (accents, pluriels, fautes de
 * frappe), filtres, et recherche par ingrédients (séparés par des virgules).
 */
class RecipesScreen(a: MainActivity, private val focusSearch: Boolean = false, start: RecipeFilter = RecipeFilter(), private var query: String = "") : Screen(a) {
    override val title = tr("Recettes")
    override val tab = "recettes"

    private var filter = start.copy(favoritesOnly = false, maxMinutes = 0)
    private val chosen = LinkedHashSet<String>().apply { if (start.favoritesOnly) add("fav"); if (start.maxMinutes in 1..30) add("t30") }
    private var sort = 0
    private lateinit var filterBtn: LinearLayout
    private lateinit var themes: LinearLayout
    private lateinit var cuisines: LinearLayout
    private var results: List<SearchIndex.Hit> = emptyList()
    private var generation = 0
    private lateinit var input: EditText
    private lateinit var chips: LinearLayout
    private lateinit var grid: GridView
    private lateinit var count: TextView
    private lateinit var empty: LinearLayout
    private lateinit var emptyText: TextView
    private val adapter = Adapter()
    private var unsub: (() -> Unit)? = null
    private val runSearch = Runnable { search() }

    override fun build(): View {
        val root = Ui.vertical(c)
        root.setPadding(Ui.u(20), Ui.u(4), Ui.u(20), 0)

        val bar = Ui.horizontal(c)
        themes = Ui.horizontal(c)
        themes.background = Ui.round(Ui.SURFACE2, 18f)
        themes.setPadding(Ui.u(5), Ui.u(5), Ui.u(5), Ui.u(5))
        bar.addView(themes, Ui.lp(Ui.WRAP, Ui.WRAP, r = 14))
        val field = Ui.horizontal(c)
        field.setPadding(Ui.u(20), 0, Ui.u(10), 0)
        field.background = Ui.round(Ui.SURFACE, 32f, Ui.STROKE, 1f)
        field.addView(Icon(c, Icon.Kind.SEARCH, Ui.TEXT2), LinearLayout.LayoutParams(Ui.u(26), Ui.u(26)).apply { rightMargin = Ui.u(12) })
        input = EditText(c).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.uf(21f))
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.TEXT3)
            hint = tr("Recette, ingrédient… (ex. : poulet, curry)")
            background = null
            setSingleLine()
            setText(query)
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c1: Int, a1: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c1: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString() ?: ""
                    view.removeCallbacks(runSearch)
                    view.postDelayed(runSearch, 120)
                }
            })
            setOnEditorActionListener { _, _, _ -> a.hideKeyboard(); true }
        }
        field.addView(input, LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        val clear = Icon(c, Icon.Kind.CLOSE, Ui.TEXT2)
        clear.setPadding(Ui.u(10), Ui.u(10), Ui.u(10), Ui.u(10))
        clear.setOnClickListener { input.setText("") }
        field.addView(clear, LinearLayout.LayoutParams(Ui.u(48), Ui.u(48)))
        bar.addView(field, LinearLayout.LayoutParams(0, Ui.u(56), 1f))
        filterBtn = Ui.button(c, tr("Filtres"), Ui.Style.SECONDARY, Icon.Kind.SETTINGS, height = 56, textSize = 18f) { openFilters() }
        bar.addView(filterBtn, Ui.lp(Ui.WRAP, Ui.WRAP, l = 12))
        val add = Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.PLUS, height = 56) { a.push(CreateScreen(a)) }
        add.contentDescription = tr("Créer une recette")
        bar.addView(add, Ui.lp(Ui.u(64), Ui.WRAP, l = 10))
        count = Ui.text(c, "", 17f, Ui.TEXT2)
        root.addView(bar)

        val scroller = app.toque.ui.TapHScrollView(c).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        chips = Ui.horizontal(c)
        scroller.addView(chips)
        root.addView(scroller, Ui.lp(t = 10, b = 10))

        val body = FrameLayout(c)
        grid = app.toque.ui.TapGridView(c).apply {
            numColumns = 3
            horizontalSpacing = Ui.u(14)
            verticalSpacing = Ui.u(14)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            selector = android.graphics.drawable.ColorDrawable(0)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, 0, 0, Ui.u(20))
            clipToPadding = false
            adapter = this@RecipesScreen.adapter
            setOnItemClickListener { _, _, pos, _ ->
                val hit = results.getOrNull(pos) ?: return@setOnItemClickListener
                a.openRecipe(hit.entry.id)
            }
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(v: AbsListView?, state: Int) {
                    if (state != AbsListView.OnScrollListener.SCROLL_STATE_IDLE) a.hideKeyboard()
                }
                override fun onScroll(v: AbsListView?, first: Int, visible: Int, total: Int) {}
            })
        }
        body.addView(grid, Ui.flp())
        empty = Ui.vertical(c, Gravity.CENTER)
        empty.addView(Icon(c, Icon.Kind.BOOK, Ui.TEXT3), LinearLayout.LayoutParams(Ui.u(64), Ui.u(64)))
        emptyText = Ui.text(c, "", 21f, Ui.TEXT2).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.2f) }
        empty.addView(emptyText, Ui.lp(Ui.u(640), Ui.WRAP, t = 16))
        body.addView(empty, Ui.flp())
        val line = Ui.horizontal(c, Gravity.TOP)
        cuisines = Ui.vertical(c)
        line.addView(Ui.scroll(c, cuisines), LinearLayout.LayoutParams(Ui.u(178), Ui.MATCH).apply { rightMargin = Ui.u(14) })
        val list = Ui.vertical(c)
        val head = Ui.horizontal(c)
        head.addView(count, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        sortText = Ui.text(c, "", 17f, Ui.ACCENT, Ui.MEDIUM).apply { setPadding(Ui.u(12), Ui.u(4), 0, Ui.u(8)) }
        sortText.isClickable = true
        sortText.setOnClickListener { sort = (sort + 1) % SORTS.size; search() }
        head.addView(sortText)
        list.addView(head)
        list.addView(body, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        line.addView(list, LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        root.addView(line, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        return root
    }

    private var byCuisine: List<Pair<String, Int>> = emptyList()
    private lateinit var sortText: android.widget.TextView

    private fun openFilters() {
        val base = filter
        a.push(FiltersScreen(a, chosen) { set ->
            val rule = Filters.accept(a.app.recipes, set)
            a.app.recipes.shown().count { e -> (base.theme.isEmpty() || e.theme == base.theme) && (base.cuisine.isEmpty() || e.cuisine == base.cuisine) &&
                (base.plat.isEmpty() || e.plat == base.plat) && (rule == null || rule(e)) }
        })
    }

    private fun set(f: RecipeFilter) {
        filter = f
        buildChips()
        search()
    }

    /** Salé/Sucré, cuisines du monde à gauche, types de plat en haut : le nombre affiché est celui qu'on obtient. */
    private fun buildChips() {
        Ui.chipText(filterBtn).text = if (chosen.isEmpty()) tr("Filtres") else tr("Filtres · %d", chosen.size)
        val repo = a.app.recipes
        val f = filter
        val set = chosen.toSet()
        val gen = ++chipsGeneration
        // comptages faits à part : l'écran s'ouvre sans attendre
        searchExec.execute {
            val rule = Filters.accept(repo, set)
            val all = repo.shown().let { l -> if (rule == null) l else l.filter(rule) }
            val inTheme = all.filter { f.theme.isEmpty() || it.theme == f.theme }
            val by = inTheme.groupBy { it.cuisine }.map { it.key to it.value.size }.filter { it.first.isNotEmpty() }.sortedByDescending { it.second }
            val here = inTheme.filter { f.cuisine.isEmpty() || it.cuisine == f.cuisine }
            val plats = here.groupBy { it.plat }.map { it.key to it.value.size }.filter { it.first.isNotEmpty() }.sortedByDescending { it.second }
            val labels = Filters.items(repo).filter { it.id in set }.map { it.id to tr(it.label) }
            view.post { if (gen == chipsGeneration) drawChips(inTheme.size, by, here.size, plats, labels) }
        }
    }

    private var chipsGeneration = 0

    private fun drawChips(total: Int, by: List<Pair<String, Int>>, here: Int, plats: List<Pair<String, Int>>, labels: List<Pair<String, String>>) {
        Ui.chipText(filterBtn).text = if (chosen.isEmpty()) tr("Filtres") else tr("Filtres · %d", chosen.size)
        themes.removeAllViews()
        for ((label, t) in listOf(tr("Tout") to "", tr("Salé") to "Salé", tr("Sucré") to "Sucré")) {
            val on = filter.theme == t
            val v = Ui.text(c, label, 17f, if (on) Ui.TEXT else Ui.TEXT2, Ui.MEDIUM).apply { gravity = Gravity.CENTER }
            v.background = Ui.pressable(Ui.round(if (on) Ui.SURFACE3 else 0, 14f), 14f)
            v.isClickable = true
            v.setOnClickListener { set(filter.copy(theme = t, plat = "", cuisine = "")) }
            themes.addView(v, LinearLayout.LayoutParams(Ui.u(74), Ui.u(46)))
        }
        byCuisine = by
        cuisines.removeAllViews()
        fun cuisine(label: String, value: String, n: Int) {
            val on = filter.cuisine == value
            val row = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
            row.setPadding(Ui.u(12), 0, Ui.u(10), 0)
            row.background = Ui.pressable(Ui.round(if (on) Ui.ACCENT_BG else 0, 14f), 14f)
            row.addView(Ui.ellipsize(Ui.text(c, label, 17f, if (on) Ui.ACCENT else Ui.TEXT, Ui.MEDIUM)), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            row.addView(Ui.text(c, "$n", 15f, Ui.TEXT2))
            row.isClickable = true
            row.contentDescription = label
            row.setOnClickListener { set(filter.copy(cuisine = value, plat = "")) }
            cuisines.addView(row, LinearLayout.LayoutParams(Ui.MATCH, Ui.u(48)))
        }
        cuisine(tr("Toutes"), "", total)
        for ((k, n) in byCuisine) cuisine(tr(k), k, n)

        chips.removeAllViews()
        fun chip(label: String, selected: Boolean, f: RecipeFilter) {
            chips.addView(Ui.toggleChip(c, label, selected) { set(f) }, Ui.lp(Ui.WRAP, Ui.WRAP, r = 8))
        }
        chip(tr("Tout %d", here), filter.plat.isEmpty(), filter.copy(plat = ""))
        // un filtre choisi se retire d'un appui
        for ((id, label) in labels) chips.addView(Ui.toggleChip(c, "$label  ×", true) { chosen.remove(id); buildChips(); search() }, Ui.lp(Ui.WRAP, Ui.WRAP, r = 8))
        for ((p, n) in plats)
            chip("${tr(p)} $n", filter.plat == p, filter.copy(plat = if (filter.plat == p) "" else p))
    }

    private fun search() {
        val gen = ++generation
        val q = query
        val repo = a.app.recipes
        val set = chosen.toSet()
        val base = filter
        val index = repo.index
        val how = sort
        sortText.text = tr("Tri : %s", tr(SORTS[how]))
        searchExec.execute {
            val rule = Filters.accept(repo, set)
            val f = base.copy(accept = { e -> repo.allowed(e) && (rule == null || rule(e)) })
            val found = if (q.contains(',')) index.withIngredients(q.split(','), f) else index.search(q, f, 3000)
            val hits = when (how) {
                1 -> found.sortedBy { if (it.entry.totalMinutes > 0) it.entry.totalMinutes else 999 }
                2 -> found.sortedWith(compareBy({ it.entry.stops }, { if (it.entry.totalMinutes > 0) it.entry.totalMinutes else 999 }))
                3 -> found.sortedBy { it.entry.normTitle }
                // sans recherche : d'abord celles qui donnent envie (photo, plat, note), pas l'ordre alphabétique
                else -> if (q.isBlank()) found.sortedByDescending { h -> (if (h.entry.favorite) 8 else 0) + (if (h.entry.image.isNotBlank()) 4 else 0) + (if (h.entry.plat == "Plats") 2 else 0) + h.entry.rating + (h.entry.id.hashCode() and 7) / 4.0 } else found
            }
            view.post {
                if (gen != generation) return@post
                results = hits
                adapter.notifyDataSetChanged()
                refreshEmpty()
            }
        }
    }

    private fun refreshEmpty() {
        val repo = a.app.recipes
        val none = repo.loaded && repo.count == 0
        count.text = if (results.isEmpty()) "" else if (results.size == 1) tr("1 recette") else tr("%d recettes", results.size)
        empty.visibility = if (results.isEmpty() && repo.loaded) View.VISIBLE else View.GONE
        emptyText.text = when {
            none && a.prefs.mode == Prefs.Mode.HARDWARE ->
                tr("Les recettes Lidl apparaîtront après la première synchronisation.\nRéglages › Recettes Lidl › Synchroniser.")
            none -> tr("Les recettes Lidl apparaîtront après la première synchronisation, une fois Bae Cuisine installé sur le robot.")
            "fav" in chosen && query.isBlank() -> tr("Aucun favori pour l'instant.\nTouchez l'étoile d'une recette pour l'ajouter.")
            else -> tr("Aucune recette ne correspond.\nAstuce : séparez plusieurs ingrédients par des virgules.")
        }
    }

    private var builtFor: Any? = null

    /** Rien n'a changé depuis la dernière fois : on garde l'écran tel quel (retour instantané). */
    private fun refreshIfNeeded() {
        val k = listOf(System.identityHashCode(a.app.recipes.shown()), filter, chosen.toList(), query, sort, a.app.recipes.favoritesRev)
        if (k == builtFor) return
        builtFor = k
        buildChips()
        search()
    }

    override fun onShow() {
        refreshIfNeeded()
        unsub = a.app.recipes.onChange { builtFor = null; refreshIfNeeded() }
        if (focusSearch) view.postDelayed({
            input.requestFocus()
            (c.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }, 150)
    }

    override fun onHide() {
        unsub?.invoke()
    }

    override fun knobStart(): View = grid

    private companion object {
        /** Un seul fil de recherche partagé par tous les écrans Recettes. */
        val searchExec = Executors.newSingleThreadExecutor()
        val SORTS = listOf(trKey("Pertinence"), trKey("Les plus rapides"), trKey("Les plus autonomes"), trKey("De A à Z"))
    }

    private inner class Adapter : BaseAdapter() {
        override fun getCount() = results.size
        override fun getItem(position: Int) = results[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val holder = (convertView?.tag as? Holder) ?: Holder(c)
            holder.bind(results[position].entry)
            return holder.root
        }
    }

    private inner class Holder(c: Context) {
        val root = Ui.vertical(c)
        val imageBox = FrameLayout(c)
        val image = app.toque.ui.PhotoView(c, Ui.uf(22f), true)
        val initials = Ui.text(c, "", 44f, 0x55FFFFFF, Ui.THIN)
        val title = Ui.ellipsize(Ui.text(c, "", 18f, Ui.TEXT, Ui.MEDIUM), 2)
        val meta = Ui.ellipsize(Ui.text(c, "", 15f, Ui.TEXT2))
        val star = Icon(c, Icon.Kind.STAR_FILLED, Ui.ACCENT)

        init {
            root.tag = this
            // l'appui se voit tout de suite
            root.background = Ui.pressable(Ui.round(Ui.SURFACE, 22f), 22f)
            root.layoutParams = AbsListView.LayoutParams(AbsListView.LayoutParams.MATCH_PARENT, Ui.u(214))
            imageBox.addView(initials, Ui.flp(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
            imageBox.addView(image, Ui.flp())
            imageBox.addView(star, Ui.flp(Ui.u(26), Ui.u(26), Gravity.TOP or Gravity.END).apply { setMargins(0, Ui.u(10), Ui.u(10), 0) })
            root.addView(imageBox, LinearLayout.LayoutParams(Ui.MATCH, Ui.u(128)))
            root.addView(title, Ui.lp(l = 14, t = 10, r = 12))
            root.addView(meta, Ui.lp(l = 14, t = 4, r = 12))
        }

        fun bind(e: SearchIndex.Entry) {
            title.text = e.title
            val parts = ArrayList<String>()
            if (e.totalMinutes > 0) parts += app.toque.ui.Parts.minutes(e.totalMinutes)
            if (e.cuisine.isNotBlank()) parts += tr(e.cuisine)
            parts += app.toque.ui.Parts.stops(e)
            meta.text = parts.joinToString(" · ")
            star.visibility = if (a.app.recipes.isFavorite(e.id)) View.VISIBLE else View.GONE
            val file = a.app.recipes.thumbFile(e.image)
            imageBox.background = if (file == null) Ui.gradient(Ui.placeholderColors(e.title), 22f) else null
            initials.text = if (file == null) Ui.initials(e.title) else ""
            ImageLoader.load(image, file, Ui.u(240))
        }
    }
}
