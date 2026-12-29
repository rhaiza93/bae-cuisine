package app.toque.ui.screens

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.core.cook.CookEngine
import app.toque.core.cook.StepDoses
import app.toque.core.cook.Stop
import app.toque.core.i18n.tr
import app.toque.core.machine.Accessory
import app.toque.core.machine.Snapshot
import app.toque.core.recipes.StepMachine
import app.toque.core.recipes.StepProgram
import app.toque.ui.Icon
import app.toque.ui.MainActivity
import app.toque.ui.Parts
import app.toque.ui.ProgressLine
import app.toque.ui.Scenes
import app.toque.ui.Screen
import app.toque.ui.Ui
import app.toque.web.WebControl

/** Cuisson pilotée par le robot, la même que celle lancée du téléphone : le temps en grand, l'étape, le prochain arrêt. */
class RunScreen(a: MainActivity) : Screen(a) {
    override val title get() = tr("Cuisson en cours")
    override val tab = "robot"
    override val wide = true

    private lateinit var segments: LinearLayout
    private lateinit var ring: Ring
    private lateinit var big: TextView
    private lateinit var small: TextView
    private lateinit var measures: TextView
    private lateinit var sceneBox: FrameLayout
    private lateinit var recipe: TextView
    private lateinit var head: TextView
    private lateinit var body: TextView
    private lateinit var weigh: LinearLayout
    private lateinit var weighText: TextView
    private lateinit var weighBar: ProgressLine
    private lateinit var next: TextView
    private lateinit var needs: TextView
    private lateinit var buttons: LinearLayout
    private lateinit var trBtn: LinearLayout
    private lateinit var trLabel: TextView
    private var showingOriginal = false
    private var key = ""
    private var weightOk = false
    private var count = -1L

    override fun build(): View {
        val root = Ui.vertical(c)
        root.setPadding(Ui.u(24), Ui.u(2), Ui.u(24), Ui.u(16))
        segments = Ui.horizontal(c)
        root.addView(segments, Ui.lp(Ui.MATCH, Ui.u(6), b = 14))
        val line = Ui.horizontal(c, Gravity.TOP)

        val left = Ui.vertical(c, Gravity.CENTER_HORIZONTAL)
        val dial = FrameLayout(c)
        ring = Ring(c)
        dial.addView(ring, Ui.flp())
        val col = Ui.vertical(c, Gravity.CENTER)
        big = Ui.text(c, "", 64f, Ui.TEXT, Ui.DISPLAY)
        small = Ui.text(c, "", 18f, Ui.TEXT2).apply { gravity = Gravity.CENTER }
        col.addView(big, Ui.lp(Ui.WRAP, Ui.WRAP))
        col.addView(small, Ui.lp(Ui.WRAP, Ui.WRAP, t = 4))
        dial.addView(col, Ui.flp(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        left.addView(dial, LinearLayout.LayoutParams(Ui.u(330), 0, 1f))
        measures = Ui.text(c, "", 20f, Ui.TEXT2, Ui.MEDIUM).apply { gravity = Gravity.CENTER }
        left.addView(measures, Ui.lp(Ui.MATCH, Ui.WRAP, t = 10))
        line.addView(left, LinearLayout.LayoutParams(Ui.u(340), Ui.MATCH).apply { rightMargin = Ui.u(26) })

        val right = Ui.vertical(c)
        val top = Ui.horizontal(c, Gravity.TOP)
        sceneBox = FrameLayout(c)
        sceneBox.background = Ui.round(Ui.SURFACE, 18f)
        top.addView(sceneBox, LinearLayout.LayoutParams(Ui.u(150), Ui.u(176)).apply { rightMargin = Ui.u(18) })
        val txt = Ui.vertical(c)
        val titleRow = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
        recipe = Ui.ellipsize(Ui.text(c, "", 17f, Ui.TEXT2))
        titleRow.addView(recipe, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        trBtn = Ui.button(c, tr("Voir en français"), Ui.Style.GHOST, Icon.Kind.GLOBE, height = 40, textSize = 15f) {
            showingOriginal = !showingOriginal
            refresh()
        }
        trLabel = trBtn.getChildAt(1) as TextView
        trBtn.visibility = View.GONE
        titleRow.addView(trBtn, Ui.lp(Ui.WRAP, Ui.WRAP, l = 8))
        txt.addView(titleRow, Ui.lp(Ui.MATCH, Ui.WRAP))
        head = Parts.title(c, "", 28f)
        head.maxLines = 2
        txt.addView(head, Ui.lp(t = 4))
        body = Ui.text(c, "", 19f, Ui.TEXT).apply { setLineSpacing(0f, 1.12f); maxLines = 6 }
        txt.addView(body, Ui.lp(t = 8))
        needs = Ui.text(c, "", 22f, Ui.ACCENT, Ui.MEDIUM).apply { setLineSpacing(0f, 1.15f); maxLines = 5 }
        txt.addView(needs, Ui.lp(t = 10))
        top.addView(txt, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        right.addView(top, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))

        weigh = Ui.card(c, 18f)
        weighText = Ui.text(c, "", 24f, Ui.TEXT, Ui.DISPLAY)
        weigh.addView(weighText)
        weighBar = ProgressLine(c)
        weigh.addView(weighBar, Ui.lp(Ui.MATCH, Ui.u(10), t = 10))
        right.addView(weigh, Ui.lp(Ui.MATCH, Ui.WRAP, t = 10))
        next = Ui.ellipsize(Ui.text(c, "", 18f, Ui.ACCENT, Ui.MEDIUM), 2)
        right.addView(next, Ui.lp(Ui.MATCH, Ui.WRAP, t = 10))
        buttons = Ui.horizontal(c)
        right.addView(buttons, Ui.lp(Ui.MATCH, Ui.WRAP, t = 14))
        line.addView(right, LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        root.addView(line, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        return root
    }

    private fun act(action: String) {
        WebControl.control(action)?.let { a.toast(it, Ui.WARN) }
        refresh()
    }

    private fun num(v: Any?) = (v as? Number)?.toLong() ?: 0L

    private fun setting(m: Map<*, *>?): StepMachine? {
        if (m == null) return null
        return StepMachine(StepProgram.of(m["program"] as? String) ?: StepProgram.MANUAL, num(m["seconds"]).toInt(), num(m["speed"]).toInt(), num(m["tempC"]).toInt(),
            m["reverse"] == true, if (m["accessory"] == "whisk") Accessory.WHISK else Accessory.BLADE, num(m["pulses"]).toInt())
    }

    private fun refresh() {
        val v = WebControl.run()
        if (v == null) {
            if (a.current === this) a.back()
            return
        }
        val s = a.snapshot
        val phase = v["phase"] as? String ?: ""
        val step = num(v["step"]).toInt()
        val steps = num(v["steps"]).toInt()
        val remaining = num(v["remainingMs"])
        val total = num(v["stepMs"])
        val m = setting(v["setting"] as? Map<*, *>)
        val add = v["add"] as? Map<*, *>
        val grams = num(add?.get("grams")).toInt()
        val scene = if (phase == CookEngine.HAND || phase == CookEngine.TIMER) Scenes.hand(v["text"] as? String ?: "") else Scenes.of(if (phase == CookEngine.ADD) null else m, if (phase == CookEngine.ADD) Stop.ADD else "", grams)

        val hasOrig = v["origTitle"] != null || v["origText"] != null
        if (!hasOrig) showingOriginal = false
        val orig = showingOriginal && hasOrig
        trBtn.visibility = if (hasOrig) View.VISIBLE else View.GONE
        if (hasOrig) trLabel.text = if (orig) tr("Traduire la recette") else tr("Voir en français")
        recipe.text = "${if (orig) (v["origTitle"] ?: v["title"]) else v["title"]}"
        // « — » plutôt qu'un chiffre quand la balance n'a pas de net à annoncer, et rien du tout tant
        // qu'une remise à zéro demandée n'est pas tranchée (cf. Snapshot.weightKnown, Snapshot.tareWaiting).
        measures.text = listOf(if (s.actualTempC > 0) "${s.actualTempC} °C" else tr("moins de 37 °C"), if (s.speedLevel > 0) tr("vitesse %d", s.speedLevel) else tr("lame arrêtée"),
            if (s.running || !s.weightKnown) "" else if (s.tareWaiting) "—" else "${app.toque.ui.BowlScale.grams} g").filter { it.isNotEmpty() }.joinToString("   ·   ")
        val k = "$phase/$step/${v["message"]}/$orig"
        if (k != key) {
            key = k
            segments.removeAllViews()
            for (i in 0 until steps) {
                val seg = View(c)
                seg.background = Ui.round(if (i < step || phase == CookEngine.DONE) Ui.OK else if (i == step) Ui.ACCENT else Ui.SURFACE3, 4f)
                segments.addView(seg, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { if (i < steps - 1) rightMargin = Ui.u(5) })
            }
            sceneBox.removeAllViews()
            if (scene.image != null && phase != CookEngine.DONE) sceneBox.addView(Scenes.animated(c, scene, if (phase == CookEngine.COOKING) m else null), Ui.flp())
            else sceneBox.addView(Icon(c, if (phase == CookEngine.DONE) Icon.Kind.CHECK else Icon.Kind.POT, if (phase == CookEngine.DONE) Ui.OK else Ui.ACCENT), Ui.flp(Ui.u(64), Ui.u(64), Gravity.CENTER))
            head.text = when (phase) {
                CookEngine.ADD -> tr("À toi : ajoute")
                CookEngine.HAND -> tr("À toi")
                CookEngine.COUNTDOWN -> if (step == 0) tr("Ça démarre") else tr("Ça repart")
                CookEngine.PAUSED -> tr("En pause")
                CookEngine.DONE -> tr("C'est prêt")
                CookEngine.STOPPED -> tr("Arrêté")
                CookEngine.TIMER -> tr("Minuteur")
                else -> scene.verb + " · " + scene.key
            }
            val finishList = ((if (orig) v["origFinish"] else null) ?: v["finish"]) as? List<*>
            val stepText = (if (orig) v["origText"] else null) as? String ?: (v["text"] as? String ?: "")
            body.text = if (phase == CookEngine.DONE) (finishList?.joinToString("\n") ?: "") else stepText +
                ((v["message"] as? String)?.takeIf { it.isNotEmpty() }?.let { "\n" + it } ?: "") + swaps(v)
            needs.text = if (phase == CookEngine.DONE || phase == CookEngine.STOPPED) "" else doses(v, orig)
            needs.visibility = if (needs.text.isEmpty()) View.GONE else View.VISIBLE
            buildButtons(phase, v)
        }
        big.text = when (phase) {
            CookEngine.COUNTDOWN -> "${num(v["countdown"])}"
            CookEngine.DONE -> "✓"
            CookEngine.COOKING, CookEngine.TIMER, CookEngine.PAUSED -> if (remaining > 0) Ui.clock(remaining) else "—"
            CookEngine.ADD -> if (grams > 0) "$grams g" else "+"
            else -> "…"
        }
        small.text = when (phase) {
            CookEngine.COUNTDOWN -> if (step == 0) tr("secondes avant de démarrer") else tr("secondes avant de repartir")
            CookEngine.DONE -> tr("Bon appétit")
            CookEngine.ADD -> add?.get("label")?.toString()?.ifEmpty { tr("à ajouter") } ?: tr("à ajouter")
            else -> tr("étape %d sur %d", step + 1, steps)
        }
        ring.set(when (phase) {
            CookEngine.DONE -> 1f
            CookEngine.COUNTDOWN -> 1f - num(v["countdown"]) / 5f
            else -> if (total > 0) 1f - remaining.toFloat() / total else 0f
        }, when (phase) { CookEngine.DONE -> Ui.OK; CookEngine.ADD, CookEngine.HAND, CookEngine.PAUSED -> Ui.WARN; else -> Ui.ACCENT })
        weigh.visibility = if (phase == CookEngine.ADD && grams > 0) View.VISIBLE else View.GONE
        if (weigh.visibility == View.VISIBLE) {
            val got = maxOf(0, s.weightG - num(add?.get("startWeight")).toInt())
            val left = grams - got
            val over = got > grams * 1.1
            val okNow = left <= grams * 0.05 && !over
            if (okNow && !weightOk) a.cue(app.toque.ui.Sounds.Cue.WEIGHT)
            if (over && weightOk) a.cue(app.toque.ui.Sounds.Cue.REFUSED)
            weightOk = okNow
            weighText.text = if (over) tr("Trop : +%d g", got - grams) else if (left <= grams * 0.05) tr("Poids atteint") else tr("Encore %d g", left)
            weighBar.color = if (over) Ui.DANGER else if (left <= grams * 0.05) Ui.OK else Ui.COOL
            weighBar.progress = got.toFloat() / grams
        }
        if (phase == CookEngine.COUNTDOWN) num(v["countdown"]).let { if (it != count) { count = it; a.cue(app.toque.ui.Sounds.Cue.COUNT) } } else count = -1L
        val stop = v["nextStop"] as? Map<*, *>
        val stopText = ((if (orig) stop?.get("origText") else null) ?: stop?.get("text"))?.toString() ?: ""
        next.text = if (phase == CookEngine.COOKING && stop != null) tr("Prochain arrêt dans %s : %s", Ui.clock(num(stop["inMs"])), stopText) else if (phase == CookEngine.COOKING) tr("Rien à faire") else ""
    }

    private var full: app.toque.core.recipes.Recipe? = null

    /** Petits pots qu'on a, pour les ingrédients de l'étape. */
    private fun swaps(v: Map<String, Any?>): String {
        val owned = WebControl.store?.fridge() ?: return ""
        val id = v["recipeId"] as? String ?: return ""
        if (full?.id != id) full = a.app.recipes.getCanonical(id)
        val r = full ?: return ""
        val stepText = r.steps.getOrNull(num(v["step"]).toInt())?.text ?: (v["text"] as? String ?: "")
        return app.toque.recipes.Pots.get(c).forStep(r, stepText, owned).joinToString("") { "\n" + tr("%s : ou %s", it.first, it.second) }
    }

    /** Doses de l'étape, aux portions demandées. */
    private fun doses(v: Map<String, Any?>, orig: Boolean): String {
        val id = v["recipeId"] as? String ?: return ""
        val stepIdx = num(v["step"]).toInt()
        val scale = (v["scale"] as? Number)?.toDouble() ?: 1.0
        val list = if (orig) a.app.recipes.getCanonical(id)?.let { StepDoses.of(it, stepIdx, scale) } ?: emptyList() else a.app.recipes.doses(id, stepIdx, scale)
        return list.joinToString("\n") { it.text }
    }

    private fun buildButtons(phase: String, v: Map<String, Any?>) {
        buttons.removeAllViews()
        fun b(label: String, style: Ui.Style, icon: Icon.Kind?, action: () -> Unit) {
            buttons.addView(Ui.button(c, label, style, icon, height = 66) { action() }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { if (buttons.childCount > 0) leftMargin = Ui.u(12) })
        }
        when (phase) {
            CookEngine.COOKING -> b(tr("Pause"), Ui.Style.SECONDARY, Icon.Kind.PAUSE) { act("pause") }
            CookEngine.PAUSED -> b(tr("Reprendre"), Ui.Style.PRIMARY, Icon.Kind.PLAY) { act("resume") }
            CookEngine.ADD -> b(tr("C'est ajouté"), Ui.Style.PRIMARY, Icon.Kind.CHECK) { act("added") }
            CookEngine.HAND -> {
                b(tr("C'est fait"), Ui.Style.PRIMARY, Icon.Kind.CHECK) { act("added") }
                val t = num(v["timerMinutes"])
                if (t > 0) b(tr("Minuteur %s", Parts.minutes(t.toInt())), Ui.Style.SECONDARY, Icon.Kind.TIMER) { WebControl.control("timer", t.toDouble())?.let { a.toast(it, Ui.WARN) }; refresh() }
            }
            CookEngine.TIMER -> b(tr("C'est fait"), Ui.Style.PRIMARY, Icon.Kind.CHECK) { act("added") }
            CookEngine.COUNTDOWN -> b(tr("Attendre"), Ui.Style.SECONDARY, Icon.Kind.PAUSE) { act("wait") }
            CookEngine.DONE, CookEngine.STOPPED -> b(tr("Terminer"), Ui.Style.PRIMARY, Icon.Kind.CHECK) { WebControl.control("clear")?.let { a.toast(it, Ui.WARN) }; refresh() }
        }
        if (phase != CookEngine.DONE && phase != CookEngine.STOPPED && v["recipeId"] != "manuel") b(tr("Plus tard"), Ui.Style.SECONDARY, Icon.Kind.CLOCK) {
            if (WebControl.park(a.app) != null) {
                a.toast(tr("Mise de côté. Touche « Reprendre » en haut pour y revenir."), Ui.OK)
                a.home()
            }
        }
        if (phase != CookEngine.DONE && phase != CookEngine.STOPPED) b(tr("Stop"), Ui.Style.DANGER, Icon.Kind.STOP) { act("stop") }
    }

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            view.postDelayed(this, 300)
        }
    }

    override fun onShow() {
        key = ""
        view.removeCallbacks(tick)
        view.post(tick)
    }

    override fun onHide() {
        view.removeCallbacks(tick)
    }

    /** Appui sans cadre : pause si ça tourne, sinon rien (on encadre d'abord un bouton). */
    override fun onKnobPress(): Boolean {
        if (WebControl.phase() != CookEngine.COOKING) return false
        act("pause")
        return true
    }

    override fun knobStart(): View? = buttons.getChildAt(0)

    /** UI-H1 : la rangée de boutons (Pause, Stop…) reste hors du voile des fenêtres. */
    override fun stopZoneTop(): Int? {
        if (!::buttons.isInitialized || !buttons.isShown || buttons.height == 0) return null
        val at = IntArray(2)
        buttons.getLocationInWindow(at)
        return at[1] - Ui.u(8)
    }

    /** Anneau de progression. */
    private class Ring(c: Context) : View(c) {
        private var p = 0f
        private var color = Ui.ACCENT
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val r = RectF()

        fun set(progress: Float, color: Int) {
            val n = progress.coerceIn(0f, 1f)
            if (Math.abs(n - p) < 0.001f && color == this.color) return
            p = n
            this.color = color
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = Ui.uf(18f)
            val d = minOf(width, height) - w
            r.set((width - d) / 2, (height - d) / 2, (width + d) / 2, (height + d) / 2)
            paint.strokeWidth = w
            paint.color = Ui.SURFACE3
            canvas.drawArc(r, 0f, 360f, false, paint)
            paint.color = color
            if (p > 0f) canvas.drawArc(r, -90f, 360f * p, false, paint)
        }
    }

    @Suppress("UNUSED_PARAMETER")
    override fun onSnapshot(s: Snapshot) = Unit
}
