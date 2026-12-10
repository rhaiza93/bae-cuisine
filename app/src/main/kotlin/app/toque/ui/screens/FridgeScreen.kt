package app.toque.ui.screens

import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import app.toque.core.i18n.tr
import app.toque.core.json.list
import app.toque.core.json.obj
import app.toque.recipes.Fridge
import app.toque.ui.Icon
import app.toque.ui.MainActivity
import app.toque.ui.Parts
import app.toque.ui.Screen
import app.toque.ui.Ui
import app.toque.web.WebControl
import java.util.concurrent.Executors

/**
 * Mon frigo : rayons à gauche, ingrédients en grand à droite, recherche en haut. Gardé d'une fois sur l'autre et
 * partagé avec les téléphones (on peut le remplir là-bas, au clavier ou à la voix).
 */
class FridgeScreen(a: MainActivity) : Screen(a) {
    override val title get() = tr("Mon frigo")
    override val tab = "accueil"

    private val fridge by lazy { Fridge.get(c) }
    private val have = LinkedHashSet<String>()
    private var shelf = -1
    private var query = ""
    private var rev = -1L
    private var generation = 0
    private var found: List<Fridge.Found> = emptyList()
    private lateinit var input: EditText
    private lateinit var shelves: LinearLayout
    private lateinit var grid: LinearLayout
    private lateinit var go: LinearLayout
    private lateinit var note: android.widget.TextView
    private val saveLater = Runnable { save() }
    private val searchLater = Runnable { search() }

    override fun build(): View {
        val root = Ui.vertical(c)
        root.setPadding(Ui.u(20), Ui.u(4), Ui.u(20), Ui.u(14))
        val bar = Ui.horizontal(c)
        val field = Ui.horizontal(c)
        field.setPadding(Ui.u(18), 0, Ui.u(8), 0)
        field.background = Ui.round(Ui.SURFACE, 20f, Ui.STROKE, 1f)
        field.addView(Icon(c, Icon.Kind.SEARCH, Ui.TEXT2), LinearLayout.LayoutParams(Ui.u(24), Ui.u(24)).apply { rightMargin = Ui.u(12) })
        input = EditText(c).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.uf(20f))
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.TEXT3)
            hint = tr("poulet, riz, crème…")
            background = null
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c1: Int, a1: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c1: Int) {}
                override fun afterTextChanged(s: Editable?) { query = s?.toString() ?: ""; drawGrid() }
            })
            setOnEditorActionListener { _, _, _ -> addTyped(); true }
        }
        field.addView(input, LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        bar.addView(field, LinearLayout.LayoutParams(0, Ui.u(56), 1f).apply { rightMargin = Ui.u(12) })
        bar.addView(Ui.button(c, tr("Mes courses"), Ui.Style.SECONDARY, Icon.Kind.PLUS, height = 56, textSize = 18f) { addShopping() }, Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
        bar.addView(Ui.button(c, tr("Vider"), Ui.Style.GHOST, height = 56, textSize = 18f) {
            if (have.isNotEmpty()) a.confirm(tr("Vider le frigo ?"), tr("%d ingrédients seront retirés, ici et sur les téléphones.", have.size), tr("Vider"), icon = Icon.Kind.FRIDGE) { have.clear(); changed() }
        })
        root.addView(bar)

        val mid = Ui.horizontal(c, Gravity.TOP)
        shelves = Ui.vertical(c)
        mid.addView(Ui.scroll(c, shelves), LinearLayout.LayoutParams(Ui.u(220), Ui.MATCH).apply { rightMargin = Ui.u(18) })
        grid = Ui.vertical(c)
        mid.addView(Ui.scroll(c, grid), LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        root.addView(mid, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f).apply { topMargin = Ui.u(14); bottomMargin = Ui.u(12) })

        val bottom = Ui.horizontal(c)
        note = Ui.text(c, "", 16f, Ui.TEXT2)
        bottom.addView(note, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        go = Ui.button(c, tr("Voir les recettes"), Ui.Style.PRIMARY, Icon.Kind.BOOK, height = 60) { a.hideKeyboard(); a.push(FridgeResults(a, found, have.size)) }
        bottom.addView(go, Ui.lp(Ui.u(330), Ui.WRAP))
        root.addView(bottom)
        return root
    }

    // ------------------------------------------------------------------ choix

    private fun pick(w: String) {
        if (!have.remove(w)) have += w
        changed()
    }

    private fun changed() {
        drawShelves()
        drawGrid()
        view.removeCallbacks(saveLater)
        view.postDelayed(saveLater, 500)
        view.removeCallbacks(searchLater)
        view.postDelayed(searchLater, 350)
    }

    /** « poulet, riz et crème » : tout d'un coup. Un mot inconnu est gardé tel quel. */
    private fun addTyped() {
        val words = query.split(',', ';', '\n').flatMap { it.split(" et ") }.map { it.trim() }.filter { it.length > 1 }
        a.hideKeyboard()
        if (words.isEmpty()) return
        for (w in words) have += known(w)
        input.setText("")
        a.toast(if (words.size == 1) tr("Ajouté") else tr("%d ajoutés", words.size), Ui.OK)
        changed()
    }

    private fun stem(s: String) = Fridge.norm(s).trim().removeSuffix("s").removeSuffix("x")

    private fun known(w: String): String {
        val k = stem(w)
        return fridge.all.firstOrNull { stem(it) == k || stem(tr(it)) == k } ?: w.replaceFirstChar { it.uppercaseChar() }
    }

    /** Ce qui a été coché dans la liste de courses est à la maison. */
    private fun addShopping() {
        val bought = WebControl.store?.weekJson()?.get("week")?.obj()?.get("checked").list().map { it.toString().substringBefore(" (").trim() }.filter { it.isNotEmpty() }
        if (bought.isEmpty()) { a.toast(tr("Coche d'abord ce que tu as acheté dans Semaine › Courses"), Ui.TEXT); return }
        val before = have.size
        for (w in bought) have += known(w)
        a.toast(tr("%d ajoutés", have.size - before), Ui.OK)
        changed()
    }

    private fun save() {
        val list = have.toList()
        Thread { WebControl.store?.let { it.saveSettings(mapOf("fridge" to list)); rev = it.rev } }.start()
    }

    private fun read() {
        val store = WebControl.store ?: return
        if (store.rev == rev) return
        rev = store.rev
        val now = store.fridge()
        if (now == have.toList()) return
        have.clear()
        have += now
        drawShelves()
        drawGrid()
        search()
    }

    // ------------------------------------------------------------------ dessin

    private fun drawShelves() {
        shelves.removeAllViews()
        fun line(label: String, n: Int, on: Boolean, click: () -> Unit) {
            val row = Ui.horizontal(c)
            row.setPadding(Ui.u(14), 0, Ui.u(12), 0)
            row.background = Ui.pressable(Ui.round(if (on) Ui.ACCENT_BG else 0, 14f), 14f)
            row.addView(Ui.ellipsize(Ui.text(c, label, 18f, if (on) Ui.ACCENT else Ui.TEXT, Ui.MEDIUM)), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            if (n > 0) row.addView(Ui.text(c, "$n", 18f, Ui.ACCENT, Ui.DISPLAY))
            row.isClickable = true
            row.contentDescription = label
            row.setOnClickListener { if (query.isNotEmpty()) input.setText(""); a.hideKeyboard(); click(); drawShelves(); drawGrid() }
            shelves.addView(row, LinearLayout.LayoutParams(Ui.MATCH, Ui.u(48)))
        }
        line(tr("Ce que j'ai"), have.size, shelf == MINE && query.isEmpty()) { shelf = MINE }
        for ((i, s) in fridge.shelves.withIndex()) line(tr(s.title), s.items.count { it in have }, shelf == i && query.isEmpty()) { shelf = i }
    }

    private fun drawGrid() {
        grid.removeAllViews()
        val q = Fridge.norm(query.substringAfterLast(',').trim())
        val items = when {
            q.length >= 2 -> {
                val hits = fridge.all.filter { w ->
                    val fw = Fridge.norm(w)
                    val tw = Fridge.norm(tr(w))
                    fw.split(" ").any { it.startsWith(q) } || fw.startsWith(q) || tw.split(" ").any { it.startsWith(q) } || tw.startsWith(q)
                }
                hits.take(24)
            }
            shelf == MINE -> have.toList()
            else -> fridge.shelves[shelf].items
        }
        if (q.length >= 2 && items.none { stem(it) == stem(q) || stem(tr(it)) == stem(q) }) {
            val w = query.substringAfterLast(',').trim().replaceFirstChar { it.uppercaseChar() }
            grid.addView(Ui.button(c, tr("Ajouter « %s »", w), Ui.Style.SECONDARY, Icon.Kind.PLUS, height = 56, textSize = 18f) { input.setText(""); if (have.add(w)) changed() }, Ui.lp(Ui.MATCH, Ui.WRAP, b = 10))
        }
        if (items.isEmpty() && q.length < 2) grid.addView(Ui.text(c, tr("Rien pour l'instant. Choisis un rayon, ou tape plusieurs ingrédients séparés par des virgules."), 19f, Ui.TEXT2).apply { setLineSpacing(0f, 1.2f) }, Ui.lp(t = 10))
        for (four in items.chunked(4)) {
            val line = Ui.horizontal(c)
            for (k in 0..3) {
                val w = four.getOrNull(k)
                if (w == null) { line.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f).apply { if (k < 3) rightMargin = Ui.u(10) }); continue }
                val on = w in have
                val label = tr(w)
                val t = Ui.text(c, label, if (label.length > 13) 16f else 18f, if (on) Ui.ON_ACCENT else Ui.TEXT, Ui.MEDIUM).apply { gravity = Gravity.CENTER; maxLines = 2; setPadding(Ui.u(6), 0, Ui.u(6), 0) }
                t.background = Ui.pressable(Ui.round(if (on) Ui.ACCENT else Ui.SURFACE, 16f), 16f)
                t.isClickable = true
                t.contentDescription = label
                t.setOnClickListener { pick(w); if (query.isNotEmpty()) input.setText("") }
                line.addView(t, LinearLayout.LayoutParams(0, Ui.u(58), 1f).apply { if (k < 3) rightMargin = Ui.u(10) })
            }
            grid.addView(line, Ui.lp(Ui.MATCH, Ui.WRAP, b = 10))
        }
    }

    private fun search() {
        val gen = ++generation
        val list = have.toList()
        val countText = if (list.size > 1) tr("%d ingrédients", list.size) else tr("1 ingrédient")
        note.text = if (list.isEmpty()) tr("Sel, huile, farine, herbes… sont toujours comptés.") else countText
        exec.execute {
            val r = try { fridge.search(a.app.recipes, list) } catch (_: Throwable) { emptyList() }
            view.post {
                if (gen != generation) return@post
                found = r
                val full = r.count { it.missing.isEmpty() }
                val near = r.count { it.missing.size in 1..2 }
                val n = FridgeResults.shown(r)
                Ui.chipText(go).text = if (n == 0) tr("Aucune recette") else if (n == 1) tr("Voir 1 recette") else tr("Voir %d recettes", n)
                Ui.setButtonEnabled(go, n > 0)
                if (list.isNotEmpty()) note.text = tr("%s · %d avec tout, %d presque", countText, full, near)
            }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            read()
            view.postDelayed(this, 2_000)
        }
    }

    override fun onShow() {
        if (shelf < 0) shelf = 0
        val store = WebControl.store
        if (store != null && rev < 0) { have += store.fridge(); rev = store.rev }
        drawShelves()
        drawGrid()
        search()
        view.removeCallbacks(tick)
        view.postDelayed(tick, 2_000)
    }

    override fun onHide() {
        view.removeCallbacks(tick)
    }

    private companion object {
        const val MINE = 1000
        val exec = Executors.newSingleThreadExecutor()
    }
}

/** Recettes possibles : d'abord celles où tout y est, puis celles où il manque une ou deux choses. */
class FridgeResults(a: MainActivity, private val found: List<Fridge.Found>, private val count: Int) : Screen(a) {
    override val title get() = tr("Avec ce que j'ai")
    override val tab = "accueil"

    override fun build(): View {
        val col = Ui.vertical(c)
        col.setPadding(Ui.u(20), Ui.u(4), Ui.u(20), Ui.u(24))
        val full = found.filter { it.missing.isEmpty() }
        val near = found.filter { it.missing.size in 1..2 }
        block(col, if (full.size == 1) tr("1 recette avec tout") else tr("%d recettes avec tout", full.size), full.take(24))
        block(col, tr("Il manque une ou deux choses"), near.take(24))
        if (full.size + near.size < FEW) block(col, tr("Il manque trois ou quatre choses"), found.filter { it.missing.size in 3..4 }.take(18))
        return Ui.scroll(c, col)
    }

    companion object {
        private const val FEW = 9

        fun shown(r: List<Fridge.Found>): Int {
            val near = r.count { it.missing.size <= 2 }
            return minOf(48, near) + if (near < FEW) minOf(18, r.count { it.missing.size in 3..4 }) else 0
        }
    }

    private fun block(col: LinearLayout, title: String, list: List<Fridge.Found>) {
        if (list.isEmpty()) return
        col.addView(Parts.title(c, title, 26f), Ui.lp(t = 8, b = 14))
        for (three in list.chunked(3)) {
            val line = Ui.horizontal(c, Gravity.TOP)
            for (k in 0..2) {
                val f = three.getOrNull(k)
                val v = if (f == null) View(c) else Parts.recipeCard(c, a.app.recipes, f.entry, if (f.missing.isEmpty()) tr("Tout y est") else tr("Il manque : %s", f.missing.joinToString(", ")), ok = f.missing.isEmpty()) { a.openRecipe(f.entry.id) }
                line.addView(v, LinearLayout.LayoutParams(0, if (f == null) 1 else Ui.WRAP, 1f).apply { if (k < 2) rightMargin = Ui.u(14) })
            }
            col.addView(line, Ui.lp(Ui.MATCH, Ui.WRAP, b = 14))
        }
    }
}
