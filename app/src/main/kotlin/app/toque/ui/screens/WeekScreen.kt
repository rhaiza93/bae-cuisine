package app.toque.ui.screens

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.i18n.trKey
import app.toque.core.json.list
import app.toque.core.json.obj
import app.toque.recipes.Shopping
import app.toque.ui.Icon
import app.toque.ui.MainActivity
import app.toque.ui.Parts
import app.toque.ui.Screen
import app.toque.ui.Ui
import app.toque.web.WebControl

/** Ma semaine et les courses : la même semaine que sur les téléphones de la maison (cocher ici la coche là-bas). */
class WeekScreen(a: MainActivity) : Screen(a) {
    override val title get() = tr("Ma semaine")
    override val tab = "semaine"

    private lateinit var tabs: FrameLayout
    private lateinit var tools: LinearLayout
    private lateinit var body: LinearLayout
    private var which = 0
    private var rev = -1L
    private var busy = false
    private val loadedMeals = HashMap<String, app.toque.core.recipes.Recipe>()
    private val shopping by lazy { Shopping(c.applicationContext) }

    override fun build(): View {
        val root = Ui.vertical(c)
        root.setPadding(Ui.u(20), Ui.u(4), Ui.u(20), 0)
        val bar = Ui.horizontal(c)
        tabs = FrameLayout(c)
        bar.addView(tabs, LinearLayout.LayoutParams(Ui.u(300), Ui.WRAP))
        bar.addView(Ui.spacer(c, weight = 1f), LinearLayout.LayoutParams(0, 1, 1f))
        tools = Ui.horizontal(c)
        bar.addView(tools)
        root.addView(bar)
        body = Ui.vertical(c)
        body.setPadding(0, 0, 0, Ui.u(20))
        root.addView(Ui.scroll(c, body), LinearLayout.LayoutParams(Ui.MATCH, 0, 1f).apply { topMargin = Ui.u(16) })
        return root
    }

    private fun week(): Map<String, Any?> = WebControl.store?.weekJson()?.get("week")?.obj() ?: emptyMap()

    private fun save(change: Map<String, Any?>) {
        val store = WebControl.store ?: return
        store.saveWeek(LinkedHashMap(week()).apply { putAll(change) }) { a.app.recipes.get(it) != null }
        refresh(true)
    }

    private fun ids() = week()["ids"].list().filterIsInstance<String>()

    private fun propose(replace: String? = null) {
        if (busy) return
        val w = week()
        val n = ((w["n"] as? Number)?.toInt() ?: 5).coerceIn(1, 7)
        val old = ids()
        busy = true
        a.toast(tr("Je cherche…"))
        Thread {
            val next = try {
                val keep = if (replace == null) w["locked"].list().filterIsInstance<String>() else old - replace
                shopping.plan(a.app.recipes, if (replace == null) n else old.size, ((w["maxMin"] as? Number)?.toInt() ?: 0), keep, (if (replace == null) emptySet() else setOf(replace)))
            } catch (_: Throwable) {
                emptyList()
            }
            view.post {
                busy = false
                if (next.isEmpty()) a.toast(tr("Rien trouvé"), Ui.WARN)
                else {
                    // un repas changé reste à sa place dans la semaine
                    val list = if (replace == null) next else { val neu = next.firstOrNull { it !in old }; old.map { if (it == replace && neu != null) neu else it } }
                    save(mapOf("n" to n, "people" to ((w["people"] as? Number)?.toInt() ?: 2), "ids" to list))
                }
            }
        }.start()
    }

    private fun refresh(force: Boolean = false) {
        val store = WebControl.store
        if (store == null) {
            body.removeAllViews()
            body.addView(Ui.text(c, tr("Active l'appli téléphone dans les Réglages pour partager la semaine."), 19f, Ui.TEXT2))
            return
        }
        if (!force && store.rev == rev) return
        rev = store.rev
        val w = week()
        val list = ids()
        val recipes = list.mapNotNull { id -> loadedMeals[id] ?: a.app.recipes.get(id)?.also { loadedMeals[id] = it } }
        tabs.removeAllViews()
        tabs.addView(Parts.segments(c, listOf(tr("Repas"), tr("Courses")), which) { which = it; refresh(true) })
        tools.removeAllViews()
        body.removeAllViews()
        if (which == 0) meals(recipes, (w["people"] as? Number)?.toInt() ?: 2) else shop(recipes, w)
    }

    // ------------------------------------------------------------------ repas

    private fun meals(recipes: List<app.toque.core.recipes.Recipe>, people: Int) {
        val st = Ui.horizontal(c)
        st.addView(Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.MINUS, height = 50) { save(mapOf("people" to (people - 1).coerceAtLeast(1))) }, Ui.lp(Ui.u(56), Ui.WRAP))
        st.addView(Ui.text(c, tr("%d pers.", people), 20f, Ui.TEXT, Ui.DISPLAY).apply { gravity = Gravity.CENTER }, Ui.lp(Ui.u(96), Ui.WRAP))
        st.addView(Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.PLUS, height = 50) { save(mapOf("people" to (people + 1).coerceAtMost(20))) }, Ui.lp(Ui.u(56), Ui.WRAP))
        tools.addView(st, Ui.lp(Ui.WRAP, Ui.WRAP, r = 14))
        tools.addView(Ui.button(c, tr("Batch"), Ui.Style.SECONDARY, Icon.Kind.POT, height = 54, textSize = 18f) { a.push(BatchScreen(a)) }, Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
        tools.addView(Ui.button(c, tr("Proposer"), Ui.Style.PRIMARY, Icon.Kind.SYNC, height = 54, textSize = 18f) { propose() })
        if (recipes.isEmpty()) {
            body.addView(Ui.text(c, tr("Pas encore de semaine. Touche « Proposer », ou prépare-la sur ton téléphone."), 20f, Ui.TEXT2), Ui.lp(t = 20))
            return
        }
        for ((r, three) in recipes.withIndex().chunked(3).withIndex()) {
            val line = Ui.horizontal(c, Gravity.TOP)
            for (k in 0..2) {
                val it = three.getOrNull(k)
                val v = if (it == null) View(c) else meal(it.value, tr(DAYS[it.index % 7]))
                line.addView(v, LinearLayout.LayoutParams(0, if (it == null) 1 else Ui.WRAP, 1f).apply { if (k < 2) rightMargin = Ui.u(16) })
            }
            body.addView(line, Ui.lp(Ui.MATCH, Ui.WRAP, t = if (r == 0) 0 else 18))
        }
    }

    private fun meal(r: app.toque.core.recipes.Recipe, day: String): View {
        val card = Ui.vertical(c)
        card.background = Ui.pressable(Ui.round(Ui.SURFACE, 22f), 22f)
        val pic = FrameLayout(c)
        pic.addView(Parts.photo(c, a.app.recipes, r.title, r.image, 22f, Ui.u(260), true), Ui.flp())
        val tag = Ui.text(c, day, 17f, Ui.TEXT, Ui.DISPLAY)
        tag.background = Ui.round(0xCC0B0D0F.toInt(), 12f)
        tag.setPadding(Ui.u(12), Ui.u(5), Ui.u(12), Ui.u(5))
        pic.addView(tag, Ui.flp(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.START).apply { setMargins(Ui.u(12), Ui.u(12), 0, 0) })
        card.addView(pic, LinearLayout.LayoutParams(Ui.MATCH, Ui.u(116)))
        val row = Ui.horizontal(c)
        row.setPadding(Ui.u(16), Ui.u(10), Ui.u(6), Ui.u(12))
        val col = Ui.vertical(c)
        col.addView(Ui.ellipsize(Ui.text(c, r.title, 18f, Ui.TEXT, Ui.MEDIUM), 2).apply { minLines = 2 })
        col.addView(Ui.text(c, if (r.totalMinutes > 0) Parts.minutes(r.totalMinutes) else "", 16f, Ui.TEXT2), Ui.lp(t = 4))
        row.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val swap = Icon(c, Icon.Kind.SYNC, Ui.TEXT2)
        swap.setPadding(Ui.u(14), Ui.u(14), Ui.u(14), Ui.u(14))
        swap.background = Ui.pressable(Ui.round(0, 24f), 24f)
        swap.isClickable = true
        swap.contentDescription = tr("Changer %s", r.title)
        swap.setOnClickListener { propose(r.id) }
        row.addView(swap, LinearLayout.LayoutParams(Ui.u(52), Ui.u(52)))
        card.addView(row)
        card.isClickable = true
        card.contentDescription = tr("%s : %s", day, r.title)
        card.setOnClickListener { a.openRecipe(r.id) }
        return card
    }

    // ------------------------------------------------------------------ courses

    private fun shop(recipes: List<app.toque.core.recipes.Recipe>, w: Map<String, Any?>) {
        val people = (w["people"] as? Number)?.toInt() ?: 2
        val canonical = recipes.map { a.app.recipes.getCanonical(it.id) ?: it }
        val res = shopping.list(canonical, people)
        val checked = w["checked"].list().map { it.toString() }.toHashSet()
        if (res.total > 0) tools.addView(Ui.text(c, "≈ " + euro(res.total), 28f, Ui.TEXT, Ui.DISPLAY))
        val left = Ui.vertical(c)
        val right = Ui.vertical(c)
        val cols = Ui.horizontal(c, Gravity.TOP)
        cols.addView(left, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = Ui.u(44) })
        cols.addView(right, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        body.addView(cols)
        var l = 0
        var r = 0
        fun block(title: String, lines: List<View>) {
            val into = if (l <= r) left else right
            if (into === left) l += lines.size + 2 else r += lines.size + 2
            into.addView(Ui.text(c, title, 18f, Ui.ACCENT, Ui.MEDIUM), Ui.lp(t = 4, b = 6))
            for (x in lines) into.addView(x)
            into.addView(Ui.spacer(c, h = Ui.u(18)))
        }
        for (g in res.groups) block(if (g.isSupermarket) g.title.removePrefix(tr("Supermarché") + " · ") else g.title, g.lines.map { x -> line(x, x.label in checked) {
            if (!checked.remove(x.label)) checked += x.label
            save(mapOf("checked" to checked.toList()))
        } })
        val extra = w["extra"].list().map { it.toString() }
        if (extra.isNotEmpty()) block(tr("Ajouts"), extra.map { Ui.text(c, it, 19f, Ui.TEXT).apply { setPadding(0, Ui.u(8), 0, Ui.u(8)) } })
        if (res.groups.isEmpty() && extra.isEmpty()) body.addView(Ui.text(c, tr("Rien à acheter : prépare d'abord la semaine."), 20f, Ui.TEXT2), Ui.lp(t = 20))
    }

    private fun euro(x: Double) = if (x >= 10) "${Math.round(x)} €" else String.format(I18n.locale, "%.2f €", x)

    private fun line(l: Shopping.Line, on: Boolean, toggle: () -> Unit): View {
        val row = Ui.horizontal(c)
        row.setPadding(0, Ui.u(10), 0, Ui.u(10))
        val box = FrameLayout(c)
        box.background = if (on) Ui.round(Ui.OK, 7f) else Ui.round(0, 7f, Ui.TEXT3, 1.5f)
        if (on) box.addView(Icon(c, Icon.Kind.CHECK, Ui.BG), Ui.flp(Ui.u(16), Ui.u(16), Gravity.CENTER))
        row.addView(box, LinearLayout.LayoutParams(Ui.u(24), Ui.u(24)).apply { rightMargin = Ui.u(12) })
        val t = Ui.ellipsize(Ui.text(c, l.label + if (l.qty.isEmpty()) "" else "  " + l.qty, 19f, if (on) Ui.TEXT3 else Ui.TEXT))
        if (on) t.paintFlags = t.paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
        row.addView(t, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        if (l.euros > 0 && !l.pantry) row.addView(Ui.text(c, euro(l.euros), 16f, Ui.TEXT2))
        row.isClickable = true
        row.setOnClickListener { toggle() }
        return row
    }

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            view.postDelayed(this, 2_000)
        }
    }

    override fun onShow() {
        view.removeCallbacks(tick)
        refresh(true)
        view.postDelayed(tick, 2_000)
    }

    override fun onHide() {
        view.removeCallbacks(tick)
    }

    private companion object {
        val DAYS = listOf(trKey("Lun"), trKey("Mar"), trKey("Mer"), trKey("Jeu"), trKey("Ven"), trKey("Sam"), trKey("Dim"))
    }
}
