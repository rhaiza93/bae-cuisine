package app.toque.ui.screens

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import app.toque.core.i18n.tr
import app.toque.core.json.Json
import app.toque.core.json.list
import app.toque.core.json.obj
import app.toque.recipes.Batch
import app.toque.ui.Icon
import app.toque.ui.MainActivity
import app.toque.ui.Parts
import app.toque.ui.Screen
import app.toque.ui.Ui
import app.toque.web.WebControl

/** Batch cooking : plusieurs recettes à la suite, dans l'ordre qui salit le moins le bol. Gardé sur le robot. */
class BatchScreen(a: MainActivity) : Screen(a) {
    override val title get() = tr("Batch cooking")
    override val tab = "semaine"

    private var sel = ArrayList<String>()
    private var ids = ArrayList<String>()
    private var idx = 0
    private var active = false
    private lateinit var list: LinearLayout
    private lateinit var side: LinearLayout
    private var generation = 0

    init {
        try {
            val m = Json.parse(a.prefs.batch).obj()
            sel = ArrayList(m["sel"].list().map { it.toString() })
            ids = ArrayList(m["ids"].list().map { it.toString() })
            idx = (m["idx"] as? Number)?.toInt() ?: 0
            active = m["active"] == true && ids.isNotEmpty()
        } catch (_: Throwable) {
        }
    }

    private fun save() {
        a.prefs.batch = Json.write(linkedMapOf("sel" to sel, "ids" to ids, "idx" to idx, "active" to active))
    }

    override fun build(): View {
        val root = Ui.horizontal(c, Gravity.TOP)
        root.setPadding(Ui.u(20), Ui.u(4), Ui.u(20), Ui.u(16))
        list = Ui.vertical(c)
        root.addView(Ui.scroll(c, list), LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { rightMargin = Ui.u(22) })
        side = Ui.vertical(c)
        root.addView(side, LinearLayout.LayoutParams(Ui.u(290), Ui.MATCH))
        return root
    }

    private fun refresh() {
        val gen = ++generation
        val repo = a.app.recipes
        Thread({
            if (!active && sel.isEmpty()) {
                // départ : les repas de la semaine qui se gardent, sinon une proposition
                val byId = repo.shown().associateBy { it.id }
                val week = WebControl.store?.weekJson()?.get("week")?.obj()?.get("ids").list().mapNotNull { byId[it.toString()] }.filter { Batch.suitable(it) }.map { it.id }
                sel = ArrayList((if (week.size >= 2) week else Batch.suggest(repo.shown())).take(6))
                save()
            }
            val entries = repo.index.entries.associateBy { it.id }
            val items = (if (active) ids else sel).mapNotNull { id -> repo.get(id)?.let { r -> val e = entries[id]; Batch.Item(r, Batch.profile(r, e?.theme ?: "", e?.plat ?: "", e?.stops ?: 0)) } }
            val plan = Batch.plan(items)
            view.post { if (gen == generation) show(plan) }
        }, "toque-batch").start()
    }

    private fun show(p: Batch.Plan) {
        list.removeAllViews()
        side.removeAllViews()
        if (active) session(p) else prepare(p)
    }

    // ------------------------------------------------------------------ préparation

    private fun prepare(p: Batch.Plan) {
        for (it in p.items) {
            it.before?.let { w -> list.addView(wash(w), Ui.lp(Ui.MATCH, Ui.WRAP, b = 10)) }
            val row = row(it, -1) { open(it) }
            val x = Icon(c, Icon.Kind.CLOSE, Ui.TEXT2)
            x.setPadding(Ui.u(14), Ui.u(14), Ui.u(14), Ui.u(14))
            x.background = Ui.pressable(Ui.round(0, 24f), 24f)
            x.isClickable = true
            x.contentDescription = tr("Retirer %s", it.recipe.title)
            x.setOnClickListener { _ -> sel.remove(it.recipe.id); save(); refresh() }
            row.addView(x, LinearLayout.LayoutParams(Ui.u(52), Ui.u(52)))
            list.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP, b = 10))
        }
        if (p.items.isEmpty()) list.addView(Ui.text(c, tr("Aucune recette. Touche « Autre proposition »."), 19f, Ui.TEXT2), Ui.lp(t = 12))
        figure(Parts.minutes(p.robotMin), tr("au robot"))
        figure("${p.items.size}", if (p.items.size > 1) tr("recettes") else tr("recette"))
        figure("${p.washes}", if (p.washes > 1) tr("lavages du bol") else tr("lavage du bol"))
        side.addView(Ui.text(c, tr("Fais refroidir chaque plat en moins de 2 h, puis en boîte fermée au frais."), 16f, Ui.TEXT2).apply { setLineSpacing(0f, 1.2f) }, Ui.lp(t = 10))
        side.addView(Ui.spacer(c, weight = 1f), LinearLayout.LayoutParams(1, 0, 1f))
        if (sel.size < 8) side.addView(Ui.button(c, tr("Ajouter"), Ui.Style.GHOST, Icon.Kind.PLUS, height = 54, textSize = 18f) { add() }, Ui.lp(Ui.MATCH, Ui.WRAP))
        side.addView(Ui.button(c, tr("Autre proposition"), Ui.Style.GHOST, Icon.Kind.SYNC, height = 54, textSize = 18f) { sel = ArrayList(Batch.suggest(a.app.recipes.shown())); save(); refresh() }, Ui.lp(Ui.MATCH, Ui.WRAP, t = 10))
        val go = Ui.button(c, tr("Commencer"), Ui.Style.PRIMARY, Icon.Kind.PLAY, height = 66) {
            ids = ArrayList(p.items.map { it.recipe.id })
            idx = 0
            active = true
            save()
            refresh()
        }
        Ui.setButtonEnabled(go, p.items.size >= 2)
        side.addView(go, Ui.lp(Ui.MATCH, Ui.WRAP, t = 12))
    }

    private fun add() {
        val repo = a.app.recipes
        val pool = repo.shown().filter { Batch.suitable(it) && it.id !in sel }
        val card = Ui.card(c, 26f, Ui.SURFACE2)
        card.setPadding(Ui.u(26), Ui.u(22), Ui.u(26), Ui.u(18))
        card.addView(Parts.title(c, tr("Ajouter"), 30f))
        card.addView(Ui.text(c, tr("Des recettes qui se gardent plusieurs jours."), 16f, Ui.TEXT2), Ui.lp(t = 4, b = 10))
        val col = Ui.vertical(c)
        for (e in (pool.filter { it.favorite } + pool.filter { it.image.isNotBlank() }.shuffled()).distinctBy { it.id }.take(20)) {
            val row = Ui.horizontal(c)
            row.setPadding(Ui.u(6), Ui.u(8), Ui.u(6), Ui.u(8))
            row.background = Ui.pressable(Ui.round(0, 14f), 14f)
            row.addView(Parts.photo(c, repo, e.title, e.image, 12f, Ui.u(70)), LinearLayout.LayoutParams(Ui.u(64), Ui.u(52)).apply { rightMargin = Ui.u(14) })
            row.addView(Ui.ellipsize(Ui.text(c, e.title, 18f, Ui.TEXT, Ui.MEDIUM)), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            row.addView(Ui.text(c, Parts.minutes(e.totalMinutes), 16f, Ui.TEXT2))
            row.isClickable = true
            row.setOnClickListener { sel.add(e.id); save(); a.closeOverlay(); refresh() }
            col.addView(row)
        }
        card.addView(Ui.scroll(c, col), LinearLayout.LayoutParams(Ui.MATCH, Ui.u(340)))
        card.addView(Ui.button(c, tr("Fermer"), Ui.Style.GHOST, height = 52) { a.closeOverlay() }, Ui.lp(Ui.MATCH, Ui.WRAP, t = 10))
        a.showOverlay(card, 700)
    }

    // ------------------------------------------------------------------ session

    private fun session(p: Batch.Plan) {
        val byId = p.items.associateBy { it.recipe.id }
        for ((i, id) in ids.withIndex()) {
            val it = byId[id] ?: continue
            list.addView(row(it, i) { open(it) }, Ui.lp(Ui.MATCH, Ui.WRAP, b = 10))
        }
        val cur = ids.getOrNull(idx)?.let { byId[it] }
        side.addView(Ui.text(c, tr("Recette %d sur %d", minOf(idx + 1, ids.size), ids.size), 17f, Ui.ACCENT, Ui.MEDIUM))
        if (cur == null) side.addView(Ui.text(c, tr("Fiche introuvable."), 18f, Ui.TEXT2), Ui.lp(t = 10))
        else {
            side.addView(Ui.ellipsize(Parts.title(c, cur.recipe.title, 28f), 3), Ui.lp(t = 8))
            cur.before?.let { w -> side.addView(wash(w), Ui.lp(Ui.MATCH, Ui.WRAP, t = 14)) }
            if (cur.profile.keep.note.isNotEmpty()) side.addView(Ui.text(c, tr("Conservation : %s.", cur.profile.keep.note), 16f, Ui.TEXT2).apply { setLineSpacing(0f, 1.2f) }, Ui.lp(t = 12))
        }
        side.addView(Ui.spacer(c, weight = 1f), LinearLayout.LayoutParams(1, 0, 1f))
        if (cur != null) side.addView(Ui.button(c, tr("Ouvrir la recette"), Ui.Style.PRIMARY, Icon.Kind.PLAY, height = 66) { open(cur) }, Ui.lp(Ui.MATCH, Ui.WRAP))
        side.addView(Ui.button(c, if (idx + 1 >= ids.size) tr("Faite, terminer") else tr("Faite, suivante"), Ui.Style.SECONDARY, Icon.Kind.CHECK, height = 58, textSize = 19f) { next() }, Ui.lp(Ui.MATCH, Ui.WRAP, t = 10))
        side.addView(Ui.button(c, tr("Arrêter le batch"), Ui.Style.GHOST, height = 50, textSize = 17f) {
            a.confirm(tr("Arrêter le batch ?"), tr("Les plats déjà cuisinés restent faits. Tu pourras en relancer un autre."), tr("Arrêter"), icon = Icon.Kind.STOP) { active = false; idx = 0; save(); refresh() }
        }, Ui.lp(Ui.MATCH, Ui.WRAP, t = 8))
    }

    private fun next() {
        idx++
        if (idx >= ids.size) {
            active = false
            idx = 0
            a.toast(tr("Batch terminé : tout est prêt pour la semaine"), Ui.OK)
        }
        save()
        refresh()
    }

    // ------------------------------------------------------------------ éléments

    private fun open(it: Batch.Item) = a.push(RecipeScreen(a, it.recipe))

    private fun row(it: Batch.Item, i: Int, click: () -> Unit): LinearLayout {
        val row = Ui.horizontal(c)
        val done = active && i < idx
        row.background = Ui.pressable(Ui.round(if (active && i == idx) Ui.ACCENT_BG else Ui.SURFACE, 18f), 18f)
        row.setPadding(Ui.u(12), Ui.u(12), Ui.u(8), Ui.u(12))
        row.addView(Parts.photo(c, a.app.recipes, it.recipe.title, it.recipe.image, 14f, Ui.u(90)), LinearLayout.LayoutParams(Ui.u(84), Ui.u(66)).apply { rightMargin = Ui.u(16) })
        val col = Ui.vertical(c)
        col.addView(Ui.ellipsize(Ui.text(c, it.recipe.title, 19f, if (done) Ui.TEXT3 else Ui.TEXT, Ui.MEDIUM)))
        col.addView(Ui.ellipsize(Ui.text(c, tr("%s au robot · %s", Parts.minutes(it.profile.robotMin), it.profile.keep.text()), 16f, Ui.TEXT2)), Ui.lp(t = 5))
        row.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        if (done) row.addView(Icon(c, Icon.Kind.CHECK, Ui.OK), LinearLayout.LayoutParams(Ui.u(26), Ui.u(26)).apply { rightMargin = Ui.u(10) })
        row.isClickable = true
        row.setOnClickListener { click() }
        return row
    }

    private fun wash(w: Batch.Wash): View {
        val col = if (w.level == 2) Ui.WARN else Ui.TEXT2
        val row = Ui.horizontal(c)
        row.setPadding(Ui.u(12), 0, Ui.u(12), 0)
        row.addView(Icon(c, Icon.Kind.SPARKLES, col), LinearLayout.LayoutParams(Ui.u(20), Ui.u(20)).apply { rightMargin = Ui.u(12) })
        row.addView(Ui.text(c, w.text, 16f, col).apply { setLineSpacing(0f, 1.15f) }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        return row
    }

    private fun figure(v: String, label: String) {
        val row = Ui.horizontal(c, Gravity.BOTTOM)
        row.addView(Ui.text(c, v, 34f, Ui.TEXT, Ui.DISPLAY))
        row.addView(Ui.text(c, label, 17f, Ui.TEXT2), Ui.lp(Ui.WRAP, Ui.WRAP, l = 10, b = 6))
        side.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP, b = 8))
    }

    override fun onShow() = refresh()
}
