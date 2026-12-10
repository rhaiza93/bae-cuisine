package app.toque.ui.screens

import android.view.Gravity
import android.widget.LinearLayout
import app.toque.core.cook.Norm
import app.toque.core.cook.Stop
import app.toque.core.cook.StepAnalysis
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.recipes.Recipe
import app.toque.ui.Icon
import app.toque.ui.KnobNav
import app.toque.ui.MainActivity
import app.toque.ui.Parts
import app.toque.ui.Scenes
import app.toque.ui.Ui
import app.toque.web.WebControl
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Fenêtres de la fiche recette : « Prêt pour » et « Il me manque », comme sur le téléphone. */
object RecipeSheets {
    class Plan(val robotMin: Int, val prep: Int, val total: Int, val start: Long, val launch: Long, val end: Long)

    /** Même calcul que le téléphone : préparation, robot (arrêts compris), 5 min de marge. */
    fun plan(r: Recipe, serve: Long): Plan {
        val steps = StepAnalysis.plan(r).steps
        val robot = maxOf(1, Math.round(steps.sumOf { it.machine?.seconds ?: 0 } / 60.0 +
            steps.count { it.stop == Stop.ADD || it.stop == Stop.HAND } * 1.5 + steps.sumOf { it.timerMinutes }).toInt())
        val total0 = maxOf(r.totalMinutes, robot)
        val prep = if (r.prepMinutes > 0) r.prepMinutes else Math.round((total0 - robot) * 0.4).toInt().coerceIn(5, 20)
        val total = maxOf(total0, robot + prep)
        val start = serve - (total + 5) * 60_000L
        val launch = start + prep * 60_000L
        return Plan(robot, prep, total, start, launch, launch + robot * 60_000L)
    }

    private fun hm(ms: Long) = SimpleDateFormat("HH:mm", I18n.locale).format(Date(ms))

    fun ready(a: MainActivity, r: Recipe) {
        val now = System.currentTimeMillis()
        // par défaut : le prochain repas possible, arrondi au quart d'heure
        val first = plan(r, now)
        val cal = Calendar.getInstance().apply { timeInMillis = now + (first.total + 10) * 60_000L }
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        cal.set(Calendar.MINUTE, (cal.get(Calendar.MINUTE) / 15 + 1) * 15)
        val earliest = cal.timeInMillis
        var serve = earliest

        val card = Ui.card(a, 26f, Ui.SURFACE2)
        card.setPadding(Ui.u(28), Ui.u(22), Ui.u(28), Ui.u(20))
        card.addView(Parts.title(a, tr("Prêt pour"), 30f))
        card.addView(Ui.ellipsize(Ui.text(a, r.title, 17f, Ui.TEXT2)), Ui.lp(t = 4))
        val value = Ui.text(a, "", 52f, Ui.TEXT, Ui.DISPLAY).apply { gravity = Gravity.CENTER }
        val lines = Ui.text(a, "", 18f, Ui.TEXT).apply { setLineSpacing(0f, 1.35f) }
        fun show() {
            val p = plan(r, serve)
            val tomorrow = Calendar.getInstance().apply { timeInMillis = serve }.get(Calendar.DAY_OF_YEAR) != Calendar.getInstance().get(Calendar.DAY_OF_YEAR)
            value.text = if (tomorrow) tr("%s (demain)", hm(serve)) else hm(serve)
            lines.text = tr("%s   commence à préparer (%d min)\n%s   lance le robot (%s)\n%s   le robot a fini\n%s   à table",
                hm(p.start), p.prep, hm(p.launch), Parts.minutes(p.robotMin), hm(p.end), hm(serve))
        }
        fun move(d: Int) { serve = (serve + d * 15 * 60_000L).coerceIn(earliest, earliest + 23 * 3_600_000L); show() }
        val row = Ui.horizontal(a)
        row.addView(Ui.button(a, "", Ui.Style.SECONDARY, Icon.Kind.MINUS, height = 60) { move(-1) }, Ui.lp(Ui.u(80), Ui.WRAP))
        row.addView(value, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        row.addView(Ui.button(a, "", Ui.Style.SECONDARY, Icon.Kind.PLUS, height = 60) { move(1) }, Ui.lp(Ui.u(80), Ui.WRAP))
        KnobNav.adjustable(row) { d -> move(d) }
        card.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP, t = 14))
        card.addView(lines, Ui.lp(t = 14))
        card.addView(Ui.text(a, tr("Les rappels arrivent sur le robot, et sur ton téléphone si les alertes y sont activées."), 15f, Ui.TEXT2), Ui.lp(t = 12))
        val buttons = Ui.horizontal(a, Gravity.END)
        buttons.addView(Ui.button(a, tr("Fermer"), Ui.Style.GHOST, height = 56) { a.closeOverlay() })
        buttons.addView(Ui.button(a, tr("Me prévenir"), Ui.Style.PRIMARY, Icon.Kind.CLOCK, height = 56) {
            val p = plan(r, serve)
            val group = "pret-" + r.id.take(40)
            val store = WebControl.store
            if (store == null) { a.toast(tr("Rappels indisponibles"), Ui.WARN); return@button }
            store.deleteReminders("", group)
            val soon = System.currentTimeMillis() + 40_000
            val list = listOf(
                Triple(p.start, tr("Commence : %s", r.title), tr("Prépare les ingrédients (%d min).", p.prep)),
                Triple(p.launch, tr("Lance le robot : %s", r.title), tr("Pour manger à %s.", hm(serve))),
            ).filter { it.first > soon }.map { linkedMapOf<String, Any?>("at" to it.first, "title" to it.second, "text" to it.third, "group" to group, "recipeId" to r.id) }
            val err = if (list.isEmpty()) null else store.addReminders(list)
            a.closeOverlay()
            a.toast(err ?: if (list.isEmpty()) tr("C'est maintenant : commence !") else tr("Rappel noté pour %s", hm(p.start)), if (err == null) Ui.OK else Ui.WARN)
        }, Ui.lp(Ui.WRAP, Ui.WRAP, l = 12))
        card.addView(buttons, Ui.lp(Ui.MATCH, Ui.WRAP, t = 16))
        show()
        a.showOverlay(card, 640)
    }

    /** Recettes commencées : reprendre où on était, ou depuis le début. [only] : une seule recette. */
    fun sessions(a: MainActivity, only: String? = null) {
        val running = WebControl.activeId() ?: ""
        val list = a.app.sessions.all().filter { only == null || it.recipeId == only }
        if (list.isEmpty()) return
        // une seule, et elle tourne : on y va directement
        if (list.size == 1 && list[0].recipeId == running) { a.resumeRecipe(list[0]); return }
        val card = Ui.card(a, 26f, Ui.SURFACE2)
        card.setPadding(Ui.u(28), Ui.u(24), Ui.u(28), Ui.u(20))
        card.addView(Parts.title(a, if (list.size > 1) tr("Recettes en cours") else list[0].title, 30f), Ui.lp(b = 4))
        val col = Ui.vertical(a)
        for (s in list) {
            val live = s.recipeId == running
            val box = Ui.vertical(a)
            if (list.size > 1) {
                box.background = Ui.round(Ui.SURFACE3, 18f)
                box.setPadding(Ui.u(18), Ui.u(14), Ui.u(18), Ui.u(14))
                box.addView(Ui.ellipsize(Ui.text(a, s.title, 20f, Ui.TEXT, Ui.MEDIUM)))
            }
            box.addView(Ui.text(a, tr("Étape %d sur %d", s.step + 1, s.steps) + " · " + (if (live) tr("en cours") else app.toque.Sessions.since(s.at)) + if (s.auto) "" else " · " + tr("pas à pas"), 17f, if (live) Ui.OK else Ui.TEXT2), Ui.lp(t = 4))
            if (!live && app.toque.Sessions.tooLong(s.at)) box.addView(Ui.text(a, tr("Plus de 2 h : ne reprends pas un plat resté tiède."), 16f, Ui.WARN), Ui.lp(t = 4))
            val row = Ui.horizontal(a)
            row.addView(Ui.button(a, if (live) tr("Ouvrir") else tr("Reprendre"), Ui.Style.PRIMARY, Icon.Kind.PLAY, height = 58, textSize = 19f) { a.closeOverlay(); a.resumeRecipe(s) }, LinearLayout.LayoutParams(0, Ui.WRAP, 1.2f).apply { rightMargin = Ui.u(10) })
            if (!live) {
                row.addView(Ui.button(a, tr("Depuis le début"), Ui.Style.SECONDARY, Icon.Kind.REVERSE, height = 58, textSize = 18f) { a.closeOverlay(); a.resumeRecipe(s, true) }, LinearLayout.LayoutParams(0, Ui.WRAP, 1.2f).apply { rightMargin = Ui.u(6) })
                val x = Icon(a, Icon.Kind.CLOSE, Ui.TEXT2)
                x.setPadding(Ui.u(15), Ui.u(15), Ui.u(15), Ui.u(15))
                x.background = Ui.pressable(Ui.round(0, 26f), 26f)
                x.isClickable = true
                x.contentDescription = tr("Oublier %s", s.title)
                x.setOnClickListener { a.app.sessions.remove(s.recipeId); a.closeOverlay(); sessions(a, only) }
                row.addView(x, LinearLayout.LayoutParams(Ui.u(54), Ui.u(54)))
            }
            box.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP, t = 14))
            col.addView(box, Ui.lp(Ui.MATCH, Ui.WRAP, t = 10))
        }
        if (list.size > 2) card.addView(Ui.scroll(a, col), LinearLayout.LayoutParams(Ui.MATCH, Ui.u(330))) else card.addView(col)
        card.addView(Ui.button(a, tr("Fermer"), Ui.Style.GHOST, height = 52) { a.closeOverlay() }, Ui.lp(Ui.MATCH, Ui.WRAP, t = 14))
        a.showOverlay(card, 700)
    }

    /** « Remplacer la crème par… » depuis la liste des ingrédients. */
    fun replace(a: MainActivity, name: String, alts: List<String>) {
        val card = Ui.card(a, 26f, Ui.SURFACE2)
        card.setPadding(Ui.u(30), Ui.u(24), Ui.u(30), Ui.u(22))
        card.addView(Ui.text(a, tr("Remplacer"), 17f, Ui.TEXT2))
        card.addView(Parts.title(a, name, 30f), Ui.lp(t = 2, b = 8))
        for (x in alts) {
            val row = Ui.horizontal(a)
            row.setPadding(0, Ui.u(10), 0, Ui.u(10))
            row.addView(Icon(a, Icon.Kind.SWAP, Ui.ACCENT), LinearLayout.LayoutParams(Ui.u(22), Ui.u(22)).apply { rightMargin = Ui.u(14) })
            row.addView(Ui.text(a, x, 20f, Ui.TEXT).apply { setLineSpacing(0f, 1.1f) }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            card.addView(row)
        }
        card.addView(Ui.text(a, tr("Même quantité sauf indication. Le robot ne change rien tout seul."), 16f, Ui.TEXT2), Ui.lp(t = 10))
        card.addView(Ui.button(a, tr("Fermer"), Ui.Style.SECONDARY, height = 54) { a.closeOverlay() }, Ui.lp(Ui.MATCH, Ui.WRAP, t = 18))
        a.showOverlay(card, 640)
    }

    fun missing(a: MainActivity, r: Recipe, canonical: Recipe? = null) {
        val canonAll = canonical?.allIngredients ?: r.allIngredients
        val dispAll = r.allIngredients
        val seen = HashSet<String>()
        val items = dispAll.mapIndexedNotNull { idx, disp ->
            val key = disp.name.trim()
            val canon = canonAll.getOrNull(idx) ?: disp
            if (key.isEmpty() || Norm.of(canon.name).startsWith("eau") || Norm.of(key).startsWith("eau") || !seen.add(key)) null
            else disp to canon
        }
        val card = Ui.card(a, 26f, Ui.SURFACE2)
        card.setPadding(Ui.u(28), Ui.u(22), Ui.u(28), Ui.u(18))
        card.addView(Parts.title(a, tr("Il me manque…"), 30f))
        card.addView(Ui.text(a, tr("Verse le remplaçant au même moment, même quantité sauf indication."), 16f, Ui.TEXT2), Ui.lp(t = 4))
        val col = Ui.vertical(a)
        val pots = app.toque.recipes.Pots.get(a)
        for ((disp, canon) in items) {
            val alts = pots.alternatives(canon).map { it.text } + Scenes.substitutes(a, canon.name).map { tr(it) }
            val line = Ui.vertical(a)
            line.setPadding(0, Ui.u(10), 0, Ui.u(10))
            line.addView(Ui.text(a, disp.name, 18f, Ui.TEXT, Ui.MEDIUM))
            line.addView(Ui.text(a, if (alts.isEmpty()) tr("Pas de remplaçant sûr") else alts.joinToString("  ·  "), 16f, if (alts.isEmpty()) Ui.TEXT3 else Ui.ACCENT)
                .apply { setLineSpacing(0f, 1.1f) }, Ui.lp(t = 3))
            col.addView(line)
            col.addView(Ui.divider(a))
        }
        card.addView(Ui.scroll(a, col), LinearLayout.LayoutParams(Ui.MATCH, Ui.u(330)).apply { topMargin = Ui.u(8) })
        card.addView(Ui.button(a, tr("Fermer"), Ui.Style.SECONDARY, height = 54) { a.closeOverlay() }, Ui.lp(Ui.MATCH, Ui.WRAP, t = 12))
        a.showOverlay(card, 720)
    }
}
