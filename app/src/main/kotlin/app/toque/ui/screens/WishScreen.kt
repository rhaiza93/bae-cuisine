package app.toque.ui.screens

import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import app.toque.core.i18n.tr
import app.toque.core.i18n.trKey
import app.toque.core.recipes.RecipeFilter
import app.toque.core.recipes.SearchIndex
import app.toque.recipes.Wish
import app.toque.ui.Icon
import app.toque.ui.MainActivity
import app.toque.ui.Parts
import app.toque.ui.Screen
import app.toque.ui.Ui
import java.util.concurrent.Executors

/** « J'ai envie de… » : une phrase normale, des recettes (même compréhension que le téléphone). */
class WishScreen(a: MainActivity, private var wanted: String = "") : Screen(a) {
    override val title get() = tr("J'ai envie de…")
    override val tab = "accueil"

    private lateinit var input: EditText
    private lateinit var body: LinearLayout
    private var generation = 0
    private var showAll = false
    private val later = Runnable { run() }

    override fun build(): View {
        val root = Ui.vertical(c)
        root.setPadding(Ui.u(20), Ui.u(4), Ui.u(20), 0)
        val field = Ui.horizontal(c)
        field.setPadding(Ui.u(20), 0, Ui.u(10), 0)
        field.background = Ui.round(Ui.SURFACE, 20f, Ui.ACCENT, 1.5f)
        field.addView(Icon(c, Icon.Kind.SPARKLES, Ui.ACCENT), LinearLayout.LayoutParams(Ui.u(26), Ui.u(26)).apply { rightMargin = Ui.u(14) })
        input = EditText(c).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.uf(22f))
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.TEXT3)
            hint = tr("poulet et riz, léger sans porc en 20 min…")
            background = null
            setSingleLine()
            setText(wanted)
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c1: Int, a1: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c1: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    wanted = s?.toString() ?: ""
                    showAll = false
                    view.removeCallbacks(later)
                    view.postDelayed(later, 350)
                }
            })
            setOnEditorActionListener { _, _, _ -> a.hideKeyboard(); true }
        }
        field.addView(input, LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        val clear = Icon(c, Icon.Kind.CLOSE, Ui.TEXT2)
        clear.setPadding(Ui.u(10), Ui.u(10), Ui.u(10), Ui.u(10))
        clear.contentDescription = tr("Effacer")
        clear.setOnClickListener { input.setText("") }
        field.addView(clear, LinearLayout.LayoutParams(Ui.u(48), Ui.u(48)))
        root.addView(field, Ui.lp(Ui.MATCH, Ui.u(64)))
        body = Ui.vertical(c)
        body.setPadding(0, 0, 0, Ui.u(20))
        root.addView(Ui.scroll(c, body), LinearLayout.LayoutParams(Ui.MATCH, 0, 1f).apply { topMargin = Ui.u(14) })
        return root
    }

    private fun ideas() {
        body.removeAllViews()
        body.addView(Ui.text(c, tr("Parle normalement : ingrédients, durée, cuisine, « sans… ». Les fautes de frappe sont comprises."), 18f, Ui.TEXT2), Ui.lp(t = 6, b = 18))
        for (pair in IDEAS.chunked(2)) {
            val line = Ui.horizontal(c)
            for ((k, t) in pair.withIndex()) {
                val label = tr(t)
                val b = Ui.text(c, label, 19f, Ui.TEXT, Ui.MEDIUM).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(Ui.u(22), 0, Ui.u(16), 0) }
                b.background = Ui.pressable(Ui.round(Ui.SURFACE, 18f), 18f)
                b.isClickable = true
                b.setOnClickListener { input.setText(label); a.hideKeyboard() }
                line.addView(b, LinearLayout.LayoutParams(0, Ui.u(66), 1f).apply { if (k == 0) rightMargin = Ui.u(14) })
            }
            body.addView(line, Ui.lp(Ui.MATCH, Ui.WRAP, b = 14))
        }
    }

    private fun run() {
        val gen = ++generation
        val q = wanted.trim()
        if (q.isEmpty()) { ideas(); return }
        val query = IDEAS.firstOrNull { tr(it).equals(q, ignoreCase = true) } ?: q
        val repo = a.app.recipes
        val app = c.applicationContext
        exec.execute {
            val w = engine(app)
            val r = w.search(repo.shown(), query)
            // rien compris (nom de recette mal écrit…) : la recherche classique, plus tolérante sur les titres
            val other = if (r.list.isEmpty()) repo.index.search(query, RecipeFilter(accept = { repo.allowed(it) }), 12).map { it.entry } else emptyList()
            view.post { if (gen == generation) show(r, other) }
        }
    }

    private fun show(r: Wish.Result, other: List<SearchIndex.Entry>) {
        body.removeAllViews()
        val words = r.parsed.ings.map { it.word } + r.parsed.understood
        if (words.isNotEmpty() && other.isEmpty()) {
            val scroller = app.toque.ui.TapHScrollView(c).apply { isHorizontalScrollBarEnabled = false }
            val line = Ui.horizontal(c)
            line.addView(Ui.text(c, tr("Compris :"), 16f, Ui.TEXT2), Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
            for (w in words) line.addView(Ui.chip(c, w, null, Ui.ACCENT, Ui.ACCENT_BG, 16f), Ui.lp(Ui.WRAP, Ui.WRAP, r = 8))
            scroller.addView(line)
            body.addView(scroller, Ui.lp(b = 12))
        }
        if (r.typos.isNotEmpty() && other.isEmpty()) body.addView(Ui.text(c, tr("Corrigé : %s", r.typos.joinToString(", ")), 16f, Ui.TEXT2), Ui.lp(b = 10))
        val full = r.list.filter { it.full }.map { it.entry }
        val part = r.list.filter { !it.full }.map { it.entry }
        when {
            other.isNotEmpty() -> { head(tr("D'après le nom")); grid(other) }
            r.list.isEmpty() -> body.addView(Ui.text(c, tr("Rien ne correspond. Enlève une condition, ou essaie un autre ingrédient."), 19f, Ui.TEXT2), Ui.lp(t = 20))
            full.isNotEmpty() -> {
                head(if (full.size == 1) tr("1 idée") else tr("%d idées", full.size))
                grid(full.take(if (showAll) 36 else 12))
                if (!showAll && full.size > 12) body.addView(Ui.button(c, tr("Voir plus"), Ui.Style.SECONDARY, height = 56) { showAll = true; show(r, other) }, Ui.lp(Ui.MATCH, Ui.WRAP, t = 4))
            }
        }
        if (part.isNotEmpty() && r.parsed.ings.size > 1) {
            head(tr("Avec une partie des ingrédients"))
            grid(part.take(9))
        }
    }

    private fun head(t: String) = body.addView(Parts.title(c, t, 26f), Ui.lp(t = 8, b = 12))

    private fun grid(list: List<SearchIndex.Entry>) {
        for (three in list.chunked(3)) {
            val line = Ui.horizontal(c, Gravity.TOP)
            for (k in 0..2) {
                val e = three.getOrNull(k)
                val v = if (e == null) View(c) else Parts.recipeCard(c, a.app.recipes, e) { a.openRecipe(e.id) }
                line.addView(v, LinearLayout.LayoutParams(0, if (e == null) 1 else Ui.WRAP, 1f).apply { if (k < 2) rightMargin = Ui.u(14) })
            }
            body.addView(line, Ui.lp(Ui.MATCH, Ui.WRAP, b = 14))
        }
    }

    override fun onShow() {
        run()
        if (wanted.isEmpty()) view.postDelayed({
            if (wanted.isEmpty()) {
                input.requestFocus()
                (c.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }
        }, 150)
    }

    private companion object {
        val exec = Executors.newSingleThreadExecutor()
        @Volatile var wish: Wish? = null
        fun engine(c: Context): Wish = wish ?: Wish(c.assets.open("robot/envie.json").use { it.readBytes().toString(Charsets.UTF_8) }).also { wish = it }
        val IDEAS = listOf(
            trKey("J'ai du poulet et du riz"), trKey("Rapide et léger"), trKey("Un dessert au chocolat"),
            trKey("Pâtes au fromage en 20 min"), trKey("Végé épicé"), trKey("Soupe réconfortante"),
            trKey("Poisson sans gluten"), trKey("Asiatique sans porc"), trKey("Pour les enfants"),
            trKey("Le robot fait tout"),
        )
    }
}
