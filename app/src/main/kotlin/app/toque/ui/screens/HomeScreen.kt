package app.toque.ui.screens

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.machine.Snapshot
import app.toque.core.recipes.RecipeFilter
import app.toque.core.recipes.SearchIndex
import app.toque.ui.Flag
import app.toque.ui.Icon
import app.toque.ui.ImageLoader
import app.toque.ui.MainActivity
import app.toque.ui.Parts
import app.toque.ui.Screen
import app.toque.ui.Ui
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

/** Accueil d'après la maquette : l'idée du jour en grand, à droite ce qu'on cherche le plus. */
class HomeScreen(a: MainActivity) : Screen(a) {
    override val title get() = greeting()
    override val tab = "accueil"

    private lateinit var heroImg: ImageView
    private lateinit var heroTitle: TextView
    private lateinit var heroMeta: TextView
    private lateinit var tiles: LinearLayout
    private lateinit var world: LinearLayout
    private lateinit var st: LinearLayout
    private lateinit var stateTitle: TextView
    private lateinit var stateSub: TextView
    private var hero: SearchIndex.Entry? = null
    private var nextId: String? = null
    private var shown: List<SearchIndex.Entry>? = null
    private var unsub: (() -> Unit)? = null
    // rangée du bas : nouveautés Lidl (s'il y en a) ou cuisines du monde, au choix par l'en-tête
    private lateinit var newsTitle: TextView
    private lateinit var worldTitle: TextView
    private var news: List<SearchIndex.Entry> = emptyList()
    private var groups: List<Map.Entry<String, List<SearchIndex.Entry>>> = emptyList()
    private var showNews = true

    override fun build(): View {
        val root = Ui.horizontal(c, Gravity.TOP)
        root.setPadding(Ui.u(20), Ui.u(4), Ui.u(20), Ui.u(16))

        val card = FrameLayout(c)
        card.background = Ui.round(Ui.SURFACE, 24f)
        Parts.clipRound(card, 24f)
        heroImg = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        card.addView(heroImg, Ui.flp())
        card.addView(View(c).apply { background = Parts.shade() }, Ui.flp(Ui.MATCH, Ui.u(230), Gravity.BOTTOM))
        val txt = Ui.horizontal(c, Gravity.BOTTOM)
        txt.setPadding(Ui.u(22), 0, Ui.u(18), Ui.u(20))
        val col = Ui.vertical(c)
        col.addView(Ui.text(c, tr("Idée du jour"), 16f, Ui.TEXT))
        heroTitle = Ui.ellipsize(Parts.title(c, "", 32f), 2)
        col.addView(heroTitle, Ui.lp(t = 4))
        heroMeta = Ui.text(c, "", 17f, 0xFFD8D2CA.toInt())
        col.addView(heroMeta, Ui.lp(t = 6))
        txt.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val play = FrameLayout(c)
        play.background = Ui.round(Ui.ACCENT, 34f)
        play.addView(Icon(c, Icon.Kind.PLAY, Ui.ON_ACCENT), Ui.flp(Ui.u(26), Ui.u(26), Gravity.CENTER))
        txt.addView(play, LinearLayout.LayoutParams(Ui.u(64), Ui.u(64)).apply { leftMargin = Ui.u(12) })
        card.addView(txt, Ui.flp(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM))
        card.isClickable = true
        card.setOnClickListener { hero?.let { open(it.id) } }
        root.addView(card, LinearLayout.LayoutParams(0, Ui.MATCH, 0.9f).apply { rightMargin = Ui.u(18) })

        val right = Ui.vertical(c)
        val search = Ui.horizontal(c)
        search.setPadding(Ui.u(20), 0, Ui.u(20), 0)
        search.background = Ui.pressable(Ui.round(Ui.SURFACE, 20f, Ui.ACCENT, 1.5f), 20f)
        search.addView(Icon(c, Icon.Kind.SPARKLES, Ui.ACCENT), LinearLayout.LayoutParams(Ui.u(26), Ui.u(26)).apply { rightMargin = Ui.u(14) })
        search.addView(Ui.text(c, tr("J'ai envie de…"), 21f, Ui.TEXT2))
        search.isClickable = true
        search.setOnClickListener { a.push(WishScreen(a)) }
        val searchRow = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
        searchRow.addView(search, LinearLayout.LayoutParams(0, Ui.u(66), 1f))
        // drapeau discret : un appui propose français ou anglais
        val flagBtn = android.widget.FrameLayout(c)
        flagBtn.background = Ui.pressable(Ui.round(Ui.SURFACE, 20f, Ui.STROKE, 1f), 20f)
        flagBtn.addView(Flag(c, if (I18n.code.startsWith("en")) "en" else "fr"), Ui.flp(Ui.u(34), Ui.u(23), Gravity.CENTER))
        flagBtn.contentDescription = "Langue · Language"
        flagBtn.isClickable = true
        flagBtn.setOnClickListener { languagePicker(flagBtn) }
        searchRow.addView(flagBtn, LinearLayout.LayoutParams(Ui.u(66), Ui.u(66)).apply { leftMargin = Ui.u(12) })
        right.addView(searchRow, Ui.lp(Ui.MATCH, Ui.u(66)))
        val chips = Ui.horizontal(c)
        val quick = listOf<Triple<String, Icon.Kind, () -> Screen>>(
            Triple(tr("Rapide"), Icon.Kind.CLOCK) { RecipesScreen(a, start = RecipeFilter(maxMinutes = 30)) },
            Triple(tr("Favoris"), Icon.Kind.STAR) { RecipesScreen(a, start = RecipeFilter(favoritesOnly = true)) },
            Triple(tr("Mon frigo"), Icon.Kind.FRIDGE) { FridgeScreen(a) },
        )
        for ((k, q) in quick.withIndex()) {
            val t = Ui.horizontal(c, Gravity.CENTER)
            t.addView(Icon(c, q.second, Ui.TEXT2), LinearLayout.LayoutParams(Ui.u(22), Ui.u(22)).apply { rightMargin = Ui.u(10) })
            t.addView(Ui.text(c, q.first, 18f, Ui.TEXT, Ui.MEDIUM))
            t.background = Ui.pressable(Ui.round(Ui.SURFACE, 18f), 18f)
            t.isClickable = true
            t.setOnClickListener { a.push(q.third()) }
            chips.addView(t, LinearLayout.LayoutParams(0, Ui.u(56), 1f).apply { if (k < quick.size - 1) rightMargin = Ui.u(12) })
        }
        right.addView(chips, Ui.lp(Ui.MATCH, Ui.WRAP, t = 14))

        tiles = Ui.horizontal(c)
        right.addView(tiles, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f).apply { topMargin = Ui.u(18) })

        val head = Ui.horizontal(c)
        newsTitle = Ui.text(c, "", 21f, Ui.TEXT, Ui.MEDIUM).apply { setPadding(0, Ui.u(6), Ui.u(22), Ui.u(6)) }
        newsTitle.isClickable = true
        newsTitle.setOnClickListener { showNews = true; drawRow() }
        head.addView(newsTitle)
        worldTitle = Ui.text(c, tr("Cuisines du monde"), 21f, Ui.TEXT, Ui.MEDIUM).apply { setPadding(0, Ui.u(6), 0, Ui.u(6)) }
        worldTitle.isClickable = true
        worldTitle.setOnClickListener { showNews = false; drawRow() }
        head.addView(worldTitle, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val all = Ui.text(c, tr("Tout voir"), 17f, Ui.ACCENT, Ui.MEDIUM).apply { setPadding(Ui.u(10), Ui.u(6), 0, Ui.u(6)) }
        all.isClickable = true
        all.setOnClickListener {
            val ids = news.mapTo(HashSet()) { it.id }
            if (showNews && ids.isNotEmpty()) a.push(RecipesScreen(a, start = RecipeFilter(accept = { it.id in ids }))) else a.openTab("recettes")
        }
        head.addView(all)
        right.addView(head, Ui.lp(Ui.MATCH, Ui.WRAP, t = 18))
        world = Ui.horizontal(c, Gravity.TOP)
        right.addView(world, Ui.lp(Ui.MATCH, Ui.WRAP, t = 10))

        // seulement quand il y a quelque chose à dire : recette en cours, rappel, repas prévu
        st = Ui.horizontal(c)
        st.background = Ui.pressable(Ui.round(Ui.SURFACE, 18f, Ui.STROKE, 1f), 18f)
        st.setPadding(Ui.u(18), Ui.u(10), Ui.u(18), Ui.u(10))
        val sc = Ui.vertical(c)
        stateTitle = Ui.ellipsize(Ui.text(c, "", 18f, Ui.TEXT, Ui.MEDIUM))
        stateSub = Ui.ellipsize(Ui.text(c, "", 15f, Ui.TEXT2))
        sc.addView(stateTitle)
        sc.addView(stateSub, Ui.lp(t = 3))
        st.addView(sc, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        st.addView(Icon(c, Icon.Kind.CHEVRON, Ui.TEXT3), LinearLayout.LayoutParams(Ui.u(20), Ui.u(20)))
        st.isClickable = true
        st.setOnClickListener {
            if (!a.snapshot.hasSample && a.prefs.mode == app.toque.Prefs.Mode.HARDWARE) {
                // accès root refusé (demande sans réponse au démarrage) : seul Magisk peut le rendre, à la main
                a.packageManager.getLaunchIntentForPackage("com.topjohnwu.magisk")?.let { a.prefs.returnBubble = true; app.toque.ui.ReturnBubble.start(a); a.startActivity(it); return@setOnClickListener }
            }
            val next = nextId?.let { a.app.recipes.get(it) }
            if (a.app.sessions.all().isNotEmpty()) RecipeSheets.sessions(a) else if (next != null) a.push(RecipeScreen(a, next)) else a.openTab("robot")
        }
        right.addView(st, Ui.lp(Ui.MATCH, Ui.WRAP, t = 16))
        root.addView(right, LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        return root
    }

    private fun open(id: String) {
        a.openRecipe(id)
    }

    private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        in 5..11 -> tr("Bonjour")
        in 12..17 -> tr("Bon après-midi")
        else -> tr("Bonsoir")
    } + " · " + SimpleDateFormat("EEEE d MMMM", I18n.locale).format(Date())

    private fun refresh() {
        val all = a.app.recipes.shown()
        if (all === shown) return
        tiles.removeAllViews()
        world.removeAllViews()
        if (all.isEmpty()) {
            heroTitle.text = tr("Chargement des recettes…")
            heroMeta.text = ""
            return
        }
        shown = all
        val day = Calendar.getInstance().get(Calendar.DAY_OF_YEAR)
        val ideas = all.filter { it.theme == "Salé" && it.image.isNotBlank() && it.plat == "Plats" && it.totalMinutes >= 20 && app.toque.recipes.Shopping.MAIN.containsMatchIn(it.kw) && it.stops in 0..4 }
        val pool = if (ideas.isEmpty()) all else ideas
        hero = (0 until minOf(12, pool.size)).map { pool[(day * 7919 + it * 31) % pool.size] }.firstOrNull { a.app.recipes.imageFile(it.image) != null } ?: pool[(day * 7919) % pool.size]
        hero?.let { h ->
            heroTitle.text = h.title
            heroMeta.text = Parts.meta(h) + " · " + Parts.stops(h)
            ImageLoader.load(heroImg, a.app.recipes.imageFile(h.image), Ui.u(440))
        }
        for ((k, theme) in listOf("Salé", "Sucré").withIndex()) {
            val list = all.filter { it.theme == theme }
            val pic = list.filter { it.image.isNotBlank() }.let { if (it.isEmpty()) null else it[(day * 31 + k * 17) % it.size] }
            val box = Parts.photo(c, a.app.recipes, theme, pic?.image ?: "", 20f, Ui.u(220))
            box.addView(View(c).apply { background = Parts.shade() }, Ui.flp())
            val t = Ui.vertical(c)
            t.setPadding(Ui.u(16), 0, Ui.u(16), Ui.u(12))
            t.addView(Parts.title(c, tr(theme), 26f))
            box.addView(t, Ui.flp(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM))
            box.isClickable = true
            box.contentDescription = tr(theme)
            box.setOnClickListener { a.push(RecipesScreen(a, start = RecipeFilter(theme = theme))) }
            tiles.addView(box, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { if (k == 0) rightMargin = Ui.u(12) })
        }
        groups = all.filter { it.cuisine.isNotEmpty() && it.cuisine != "Français" }.groupBy { it.cuisine }.entries.sortedByDescending { it.value.size }.take(5)
        // nouveautés Lidl : état en mémoire, filtré par le profil (shown) ; calculé seulement quand le catalogue change
        news = a.app.recipes.newsShown()
        drawRow()
    }

    /** Rangée du bas : les 5 dernières nouveautés, ou les cuisines du monde. */
    private fun drawRow() {
        world.removeAllViews()
        val withNews = news.isNotEmpty() && showNews
        newsTitle.visibility = if (news.isEmpty()) View.GONE else View.VISIBLE
        newsTitle.text = tr("Nouveautés · %d", news.size)
        newsTitle.setTextColor(if (withNews) Ui.TEXT else Ui.TEXT3)
        worldTitle.setTextColor(if (withNews) Ui.TEXT3 else Ui.TEXT)
        if (withNews) {
            for (e in news.take(5)) {
                val col = Ui.vertical(c, Gravity.CENTER_HORIZONTAL)
                col.addView(Parts.photo(c, a.app.recipes, e.title, e.image, 36f, Ui.u(72)), LinearLayout.LayoutParams(Ui.u(72), Ui.u(72)))
                col.addView(Ui.ellipsize(Ui.text(c, e.title, 15f, Ui.TEXT, Ui.MEDIUM)), Ui.lp(Ui.WRAP, Ui.WRAP, t = 8))
                col.isClickable = true
                col.contentDescription = e.title
                col.setOnClickListener { open(e.id) }
                world.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = Ui.u(4); rightMargin = Ui.u(4) })
            }
            return
        }
        for (g in groups) {
            val col = Ui.vertical(c, Gravity.CENTER_HORIZONTAL)
            val pic = g.value.firstOrNull { it.image.isNotBlank() && a.app.recipes.thumbFile(it.image) != null }
            col.addView(Parts.photo(c, a.app.recipes, g.key, pic?.image ?: "", 36f, Ui.u(72)), LinearLayout.LayoutParams(Ui.u(72), Ui.u(72)))
            col.addView(Ui.ellipsize(Ui.text(c, tr(g.key), 16f, Ui.TEXT, Ui.MEDIUM)), Ui.lp(Ui.WRAP, Ui.WRAP, t = 8))
            col.isClickable = true
            col.contentDescription = tr(g.key)
            col.setOnClickListener { a.push(RecipesScreen(a, start = RecipeFilter(cuisine = g.key))) }
            world.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        }
    }

    // titre du repas prévu, gardé tant que l'index et le repas ne changent pas : refreshState() suit chaque instantané
    // machine, et l'index a près de 3 000 entrées
    private var mealKey: Pair<SearchIndex, String>? = null
    private var mealName: String? = null

    private fun mealTitle(id: String): String? {
        val key = a.app.recipes.index to id
        if (mealKey != key) { mealName = key.first.entries.firstOrNull { it.id == id }?.title; mealKey = key }
        return mealName
    }

    /** Carte du bas : recette en cours, prochain rappel, repas prévu, sinon état du robot. */
    private fun refreshState() {
        val s = a.snapshot
        val store = app.toque.web.WebControl.store
        val rem = store?.nextReminder()?.takeIf { it.first - System.currentTimeMillis() < 12 * 3_600_000L }
        val day = (Calendar.getInstance().get(Calendar.DAY_OF_WEEK) + 5) % 7   // lundi = 0
        val mealId = store?.mealOfDay(day)
        val meal = mealId?.let { mealTitle(it) }
        val started = a.app.sessions.all()
        val guided = started.firstOrNull()
        nextId = rem?.third?.takeIf { it.isNotEmpty() } ?: mealId
        val problem = s.hasFault || !s.hasSample
        st.visibility = if (guided != null || rem != null || meal != null || problem) View.VISIBLE else View.GONE
        when {
            guided != null -> {
                stateTitle.text = if (started.size > 1) tr("%d recettes en cours", started.size) else tr("Reprendre %s", guided.title)
                stateSub.text = if (started.size > 1) started.joinToString(" · ") { it.title } else tr("Étape %d sur %d", guided.step + 1, guided.steps) + " · " + app.toque.Sessions.since(guided.at)
            }
            rem != null -> { stateTitle.text = rem.second; stateSub.text = tr("Rappel à %s", SimpleDateFormat("HH:mm", I18n.locale).format(Date(rem.first))) }
            meal != null -> { stateTitle.text = tr("Ce soir : %s", meal); stateSub.text = tr("Prévu dans ta semaine") }
            else -> {
                stateTitle.text = tr("Robot")
                stateSub.text = if (s.hasFault) s.faultMessage else tr("Base non connectée · si ça dure, touche ici : Magisk › Superutilisateur › autorise Bae")
            }
        }
    }

    override fun onShow() {
        refresh()
        refreshState()
        unsub = a.app.recipes.onChange { refresh() }
        startTicking(10_000) {
            refreshState()
            a.refreshTitle()
        }
    }

    override fun onHide() {
        unsub?.invoke()
        stopTicking()
    }

    override fun onSnapshot(s: Snapshot) {
        refreshState()
    }
    private fun languagePicker(anchor: View) {
        val box = Ui.vertical(c)
        box.setPadding(Ui.u(10), Ui.u(10), Ui.u(10), Ui.u(10))
        box.background = Ui.round(Ui.SURFACE2, 20f, Ui.STROKE, 1f)
        val pop = android.widget.PopupWindow(box, Ui.u(260), LinearLayout.LayoutParams.WRAP_CONTENT, true)
        pop.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
        pop.isOutsideTouchable = true
        for ((code, name) in listOf("fr" to "Français", "en" to "English")) {
            val on = I18n.code.startsWith(code)
            val row = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
            row.setPadding(Ui.u(14), 0, Ui.u(14), 0)
            row.background = Ui.pressable(Ui.round(if (on) Ui.ACCENT_BG else 0, 14f), 14f)
            row.addView(Flag(c, code), LinearLayout.LayoutParams(Ui.u(36), Ui.u(24)).apply { rightMargin = Ui.u(14) })
            row.addView(Ui.text(c, name, 20f, if (on) Ui.ACCENT else Ui.TEXT, Ui.MEDIUM))
            row.isClickable = true
            row.setOnClickListener {
                pop.dismiss()
                if (!on) { a.prefs.language = code; a.applyLanguage(reopen = false) }
            }
            box.addView(row, Ui.lp(Ui.MATCH, Ui.u(62)))
        }
        pop.showAsDropDown(anchor, anchor.width - Ui.u(260), Ui.u(8))
    }
}
