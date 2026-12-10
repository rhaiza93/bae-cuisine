package app.toque.ui.screens

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.json.list
import app.toque.core.json.obj
import app.toque.core.recipes.SearchIndex
import app.toque.recipes.Shopping
import app.toque.ui.MainActivity
import app.toque.ui.Parts
import app.toque.ui.Screen
import app.toque.ui.Ui
import app.toque.web.WebControl
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Historique des cuissons et statistiques, partagés avec les téléphones. */
class ActivityScreen(a: MainActivity, private var which: Int = 0) : Screen(a) {
    override val title get() = tr("Mon activité")
    override val tab = "reglages"

    private lateinit var tabs: FrameLayout
    private lateinit var body: LinearLayout

    override fun build(): View {
        val root = Ui.vertical(c)
        root.setPadding(Ui.u(20), Ui.u(4), Ui.u(20), 0)
        tabs = FrameLayout(c)
        root.addView(tabs, Ui.lp(Ui.u(380), Ui.WRAP))
        body = Ui.vertical(c)
        body.setPadding(0, 0, 0, Ui.u(24))
        root.addView(Ui.scroll(c, body), LinearLayout.LayoutParams(Ui.MATCH, 0, 1f).apply { topMargin = Ui.u(14) })
        return root
    }

    override fun onShow() = show(which)

    private fun show(k: Int) {
        which = k
        tabs.removeAllViews()
        tabs.addView(Parts.segments(c, listOf(tr("Historique"), tr("Statistiques")), k) { show(it) })
        body.removeAllViews()
        val store = WebControl.store
        if (store == null) { empty(tr("Active l'appli téléphone dans les Réglages pour garder l'historique.")); return }
        if (k == 0) history(store.historyJson()["history"].list().map { it.obj() }) else stats(store.notesJson()["notes"].obj())
    }

    private fun empty(t: String) = body.addView(Ui.text(c, t, 19f, Ui.TEXT2).apply { setLineSpacing(0f, 1.2f) }, Ui.lp(t = 16))

    private fun date(v: Any?): Date? = try { ISO.parse(v.toString()) } catch (_: Throwable) { null }

    // ------------------------------------------------------------------ historique

    private fun history(all: List<Map<String, Any?>>) {
        if (all.isEmpty()) { empty(tr("Rien encore. Chaque cuisson lancée sur le robot ou depuis un téléphone s'ajoute ici.")); return }
        fun minutes(e: Map<String, Any?>): Int {
            val s = date(e["start"]) ?: return 0
            val f = date(e["end"]) ?: return 0
            return maxOf(1, Math.round((f.time - s.time) / 60_000.0).toInt())
        }
        figures(listOf("${all.size}" to (if (all.size > 1) tr("cuissons") else tr("cuisson")), Parts.minutes(all.sumOf { minutes(it) }) to tr("de robot"),
            "${all.count { ((it["maxC"] as? Number)?.toInt() ?: 0) >= 60 }}" to tr("avec chauffe")))
        var day = ""
        val titles = a.app.recipes.index.entries.associateBy { it.id }
        for (e in all.take(60)) {
            val d = date(e["start"]) ?: continue
            val label = SimpleDateFormat("EEEE d MMMM", I18n.locale).format(d).replaceFirstChar { it.uppercaseChar() }
            if (label != day) {
                day = label
                body.addView(Ui.text(c, label, 17f, Ui.TEXT2, Ui.MEDIUM), Ui.lp(t = 18, b = 8))
            }
            val row = Ui.horizontal(c)
            row.setPadding(Ui.u(18), Ui.u(14), Ui.u(18), Ui.u(14))
            row.background = Ui.pressable(Ui.round(Ui.SURFACE, 18f), 18f)
            row.addView(Ui.text(c, SimpleDateFormat("HH:mm", I18n.locale).format(d), 20f, Ui.TEXT2, Ui.DISPLAY), LinearLayout.LayoutParams(Ui.u(76), Ui.WRAP))
            val col = Ui.vertical(c)
            col.addView(Ui.ellipsize(Ui.text(c, e["title"].toString().replace(tr("Mode manuel · %s", ""), tr("Manuel · %s", "")).replace("Mode manuel · ", tr("Manuel · %s", "")), 19f, Ui.TEXT, Ui.MEDIUM)))
            val max = (e["maxC"] as? Number)?.toInt() ?: 0
            val stopped = e["outcome"] == "arrêtée"
            col.addView(Ui.text(c, listOf(minutes(e).let { if (it > 0) Parts.minutes(it) else tr("en cours") }, if (max >= 37) tr("jusqu'à %d °C", max) else tr("sans chauffe"),
                if (stopped) tr("arrêtée avant la fin") else "").filter { it.isNotEmpty() }.joinToString(" · "), 16f, if (stopped) Ui.WARN else Ui.TEXT2), Ui.lp(t = 4))
            row.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            val id = e["id"].toString()
            if (id in titles) {
                row.isClickable = true
                row.setOnClickListener { a.openRecipe(id) }
            }
            body.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP, b = 10))
        }
    }

    // ------------------------------------------------------------------ statistiques

    private fun stats(notes: Map<String, Any?>) {
        val entries = a.app.recipes.index.entries.associateBy { it.id }
        val made = ArrayList<Pair<SearchIndex.Entry, Date>>()
        for ((id, n) in notes) {
            val e = entries[id] ?: continue
            for (x in n.obj()["made"].list()) date(x)?.let { made += e to it }
        }
        made.sortByDescending { it.second.time }
        if (made.isEmpty()) { empty(tr("Pas encore de données. Chaque recette menée au bout, ou marquée « Je l'ai faite » sur le téléphone, compte ici.")); return }
        val last = made.filter { System.currentTimeMillis() - it.second.time < 30 * 86_400_000L }
        val kcal = last.mapNotNull { a.app.recipes.nutrition(it.first.id)?.getOrNull(0)?.takeIf { k -> k > 0 } }
        val figs = Ui.vertical(c)
        body.addView(figs)
        fun draw(euros: String) {
            figs.removeAllViews()
            figures(listOf("${made.size}" to (if (made.size > 1) tr("plats cuisinés") else tr("plat cuisiné")), "${last.size}" to tr("ces 30 jours"), euros to tr("d'ingrédients (estimé)"),
                (if (kcal.isEmpty()) "—" else "${kcal.sum() / kcal.size}") to tr("kcal par portion")), figs)
        }
        draw("…")
        // coût : fiches complètes lues à part
        Thread({
            val total = try {
                val shop = Shopping(c.applicationContext)
                last.take(40).sumOf { (e, _) -> a.app.recipes.getCanonical(e.id)?.let { shop.list(listOf(it), 0).total } ?: 0.0 }
            } catch (_: Throwable) {
                0.0
            }
            view.post { if (which == 1) draw(if (total > 0) "≈ ${Math.round(total)} €" else "—") }
        }, "toque-stats").start()

        val months = (5 downTo 0).map { back ->
            val m = Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, 1); add(Calendar.MONTH, -back) }
            SimpleDateFormat("MMM", I18n.locale).format(m.time) to made.count { x ->
                val d = Calendar.getInstance().apply { time = x.second }
                d.get(Calendar.MONTH) == m.get(Calendar.MONTH) && d.get(Calendar.YEAR) == m.get(Calendar.YEAR)
            }
        }
        bars(tr("Par mois"), months)
        bars(tr("Tes plats préférés"), made.groupBy { it.first.title }.map { it.key to it.value.size }.sortedByDescending { it.second }.take(5))
        bars(tr("Tes cuisines"), made.groupBy { it.first.cuisine }.map { tr(it.key) to it.value.size }.filter { it.first.isNotEmpty() }.sortedByDescending { it.second }.take(5))
    }

    private fun bars(title: String, rows: List<Pair<String, Int>>) {
        body.addView(Parts.title(c, title, 24f), Ui.lp(t = 24, b = 10))
        val max = maxOf(1, rows.maxOfOrNull { it.second } ?: 1)
        for ((l, n) in rows) {
            val line = Ui.horizontal(c)
            line.addView(Ui.ellipsize(Ui.text(c, l, 18f, Ui.TEXT)), LinearLayout.LayoutParams(Ui.u(270), Ui.WRAP).apply { rightMargin = Ui.u(14) })
            val track = Ui.horizontal(c)
            track.background = Ui.round(Ui.SURFACE2, 8f)
            if (n > 0) track.addView(View(c).apply { background = Ui.round(Ui.ACCENT, 8f) }, LinearLayout.LayoutParams(0, Ui.u(16), n.toFloat()))
            track.addView(View(c), LinearLayout.LayoutParams(0, Ui.u(16), (max - n).toFloat()))
            line.addView(track, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            line.addView(Ui.text(c, "$n", 20f, Ui.TEXT, Ui.DISPLAY).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(Ui.u(50), Ui.WRAP))
            body.addView(line, Ui.lp(Ui.MATCH, Ui.WRAP, b = 10))
        }
    }

    private fun figures(list: List<Pair<String, String>>, into: LinearLayout = body) {
        val line = Ui.horizontal(c)
        for ((k, f) in list.withIndex()) {
            val card = Ui.card(c, 20f)
            card.addView(Ui.text(c, f.first, 34f, Ui.TEXT, Ui.DISPLAY))
            card.addView(Ui.text(c, f.second, 16f, Ui.TEXT2), Ui.lp(t = 2))
            line.addView(card, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { if (k < list.size - 1) rightMargin = Ui.u(14) })
        }
        into.addView(line, Ui.lp(Ui.MATCH, Ui.WRAP))
    }

    private companion object {
        val ISO = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
    }
}
