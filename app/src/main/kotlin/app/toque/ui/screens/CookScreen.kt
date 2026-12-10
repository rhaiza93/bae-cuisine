package app.toque.ui.screens

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.core.cook.StepDoses
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.machine.Accessory
import app.toque.core.machine.EventType
import app.toque.core.machine.JobKind
import app.toque.core.machine.JobSpec
import app.toque.core.machine.JobState
import app.toque.core.machine.MachineEvent
import app.toque.core.machine.SafetyPolicy
import app.toque.core.machine.Snapshot
import app.toque.core.protocol.Mcc
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.RecipeTranslator
import app.toque.core.recipes.StepProgram
import app.toque.recipes.OnlineTranslator
import app.toque.ui.HoldButton
import app.toque.ui.Icon
import app.toque.ui.MainActivity
import app.toque.ui.ProgressLine
import app.toque.ui.Screen
import app.toque.ui.Ui

/**
 * Cuisine pas à pas. Chaque étape « machine » se lance d'un appui ; à la fin du programme,
 * l'étape suivante s'affiche toute seule. Les réglages qui se suivent sans geste à faire entre
 * eux partent ensemble, en un seul programme : la machine passe de l'un à l'autre sans arrêter
 * la lame (sauf changement de sens). La progression est mémorisée (reprise après coupure).
 */
class CookScreen(a: MainActivity, private val recipe: Recipe, startStep: Int, private var resumeMs: Long = 0) : Screen(a) {
    val recipeId: String get() = recipe.id
    /** Un réglage lancé d'ici tourne encore (ou est en pause). */
    val working: Boolean get() = launchedStep >= 0 && a.snapshot.jobActive
    private val resumeStep = startStep
    private lateinit var needs: LinearLayout
    override val title: String get() = shown.title
    private val canonical = a.app.recipes.getCanonical(recipe.id) ?: recipe
    private val plan = a.app.recipes.plan(recipe)
    private var shown: Recipe = recipe
    private val canToggle = I18n.code != "fr" && RecipeTranslator.looksFrench(canonical)
    private var showingOriginal = canToggle && recipe.title == canonical.title && recipe.steps == canonical.steps
    private var translateLabel: TextView? = null
    private lateinit var sceneBox: FrameLayout
    private var index = startStep.coerceIn(0, maxOf(0, recipe.steps.size - 1))
    private val owned by lazy { app.toque.web.WebControl.store?.fridge() ?: emptyList() }
    private val reviewed = HashSet<Int>()
    private val done = HashSet<Int>()
    private var launchedStep = -1
    /** Étapes couvertes par le programme lancé (plusieurs quand elles sont enchaînées). */
    private var launchedCount = 1
    /** Dernière phase de la série vue à l'écran (on ne suit que les changements de phase). */
    private var seenPhase = -1
    /** « Mixer quand même » à chaud déjà accepté pendant cette recette : pas de nouvelle question. */
    private var hotBlendOk = false
    /** Message fixe de l'étape (vérification, refus), réaffiché hors cuisson. */
    private var panelInfo = ""

    private lateinit var segments: LinearLayout
    private lateinit var counter: TextView
    private lateinit var text: TextView
    private lateinit var weighBox: LinearLayout
    private lateinit var weighLabel: TextView
    private lateinit var weighValue: TextView
    private lateinit var weighBar: ProgressLine
    private lateinit var panel: LinearLayout
    private lateinit var prevBtn: LinearLayout
    private lateinit var nextBtn: LinearLayout
    private lateinit var nextLabel: TextView

    override fun build(): View {
        val root = Ui.vertical(c)
        root.setPadding(Ui.u(24), Ui.u(4), Ui.u(24), Ui.u(18))
        segments = Ui.horizontal(c)
        root.addView(segments, Ui.lp(Ui.MATCH, Ui.u(6), b = 14))

        val body = Ui.horizontal(c, Gravity.TOP)
        sceneBox = FrameLayout(c)
        sceneBox.background = Ui.round(Ui.SURFACE, 22f)
        app.toque.ui.Parts.clipRound(sceneBox, 22f)
        body.addView(sceneBox, LinearLayout.LayoutParams(Ui.u(290), Ui.MATCH).apply { rightMargin = Ui.u(22) })
        val left = Ui.vertical(c)
        val headRow = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
        counter = Ui.text(c, "", 17f, Ui.TEXT2, Ui.MEDIUM).apply { letterSpacing = 0.06f }
        headRow.addView(counter, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        if (canToggle) {
            val trBtn = Ui.button(c, "", Ui.Style.GHOST, Icon.Kind.GLOBE, height = 42, textSize = 15f) { toggleTranslation() }
            translateLabel = trBtn.getChildAt(1) as? TextView
            updateTranslateButton()
            headRow.addView(trBtn, Ui.lp(Ui.WRAP, Ui.WRAP, l = 8))
        }
        left.addView(headRow, Ui.lp(Ui.MATCH, Ui.WRAP))
        text = Ui.text(c, "", 26f, Ui.TEXT).apply { setLineSpacing(0f, 1.18f) }
        needs = Ui.vertical(c)
        val words = Ui.vertical(c)
        words.addView(text)
        words.addView(needs, Ui.lp(Ui.MATCH, Ui.WRAP, t = 16))
        left.addView(Ui.scroll(c, words), LinearLayout.LayoutParams(Ui.MATCH, 0, 1f).apply { topMargin = Ui.u(12) })

        weighBox = Ui.vertical(c)
        weighBox.background = Ui.round(Ui.SURFACE, 22f)
        weighBox.setPadding(Ui.u(20), Ui.u(14), Ui.u(16), Ui.u(14))
        val wRow = Ui.horizontal(c)
        wRow.addView(Icon(c, Icon.Kind.SCALE, Ui.COOL), LinearLayout.LayoutParams(Ui.u(28), Ui.u(28)).apply { rightMargin = Ui.u(12) })
        weighLabel = Ui.ellipsize(Ui.text(c, "", 18f, Ui.TEXT, Ui.MEDIUM), 2)
        wRow.addView(weighLabel, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        weighValue = Ui.text(c, "", 30f, Ui.TEXT, Ui.LIGHT)
        wRow.addView(weighValue, Ui.lp(Ui.WRAP, Ui.WRAP, r = 14))
        wRow.addView(Ui.button(c, tr("Tare"), Ui.Style.SECONDARY, height = 52) { a.machine.tare() })
        weighBox.addView(wRow)
        weighBar = ProgressLine(c).apply { color = Ui.COOL }
        weighBox.addView(weighBar, Ui.lp(Ui.MATCH, Ui.u(8), t = 10))
        left.addView(weighBox, Ui.lp(t = 12))
        body.addView(left, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { rightMargin = Ui.u(22) })

        panel = Ui.vertical(c)
        panel.background = Ui.round(Ui.SURFACE, 26f)
        panel.setPadding(Ui.u(18), Ui.u(18), Ui.u(18), Ui.u(18))
        body.addView(panel, LinearLayout.LayoutParams(Ui.u(290), Ui.MATCH))
        root.addView(body, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))

        val nav = Ui.horizontal(c)
        prevBtn = Ui.button(c, tr("Précédent"), Ui.Style.GHOST, Icon.Kind.BACK, height = 64) { go(index - 1) }
        nav.addView(prevBtn)
        nav.addView(Ui.spacer(c, weight = 1f), LinearLayout.LayoutParams(0, 1, 1f))
        nav.addView(Ui.button(c, tr("Plus tard"), Ui.Style.GHOST, Icon.Kind.CLOCK, height = 64) {
            setAside()
            a.toast(tr("Mise de côté. Touche « Reprendre » en haut pour y revenir."), Ui.OK)
            a.home()
        })
        nav.addView(Ui.spacer(c, weight = 1f), LinearLayout.LayoutParams(0, 1, 1f))
        nextBtn = Ui.button(c, tr("Suivant"), Ui.Style.SECONDARY, Icon.Kind.CHEVRON, height = 64) { next() }
        nextLabel = nextBtn.getChildAt(1) as TextView
        nav.addView(nextBtn)
        root.addView(nav, Ui.lp(t = 14))
        render()
        return root
    }

    private fun next() {
        if (index >= recipe.steps.size - 1) {
            a.app.sessions.remove(recipe.id)
            a.liveCook = null
            a.cue(app.toque.ui.Sounds.Cue.DONE)
            a.toast(tr("Bon appétit !"), Ui.OK)
            a.back()
        } else go(index + 1)
    }

    private fun go(i: Int) {
        if (i < 0 || i >= recipe.steps.size) return
        index = i
        resumeMs = 0
        remember()
        render()
    }

    private fun remember(step: Int = index, remainingMs: Long = 0) =
        a.app.sessions.put(app.toque.Sessions.Session(recipe.id, recipe.title, false, step, recipe.steps.size, remainingMs, System.currentTimeMillis()))

    /** Temps restant de l'étape en cours si le robot tourne pour elle, sinon 0. */
    private fun remaining(): Long {
        val s = a.snapshot
        if (!working || index < launchedStep || s.state == JobState.FINISHED || s.state == JobState.ABORTED) return 0
        val end = (launchedStep..index).sumOf { (recipe.steps[it].machine?.seconds ?: 0) * 1000L }
        return if (launchedCount == 1) s.remainingMs else (end - s.elapsedMs).coerceAtLeast(0)
    }

    /** Mise de côté : le robot s'arrête et se libère, la recette reprendra ici avec le temps restant. */
    fun setAside() {
        val left = if (working) remaining() else if (index == resumeStep) resumeMs else 0
        if (working) {
            a.machine.stop()
            view.postDelayed({ a.machine.clearFinished() }, 1_500)
        }
        launchedStep = -1
        launchedCount = 1
        a.liveCook = null
        remember(index, left)
    }

    /** De retour alors que le robot a fini pendant l'absence : on passe à la suite. */
    override fun onShow() {
        if (launchedStep < 0) return
        val s = a.snapshot
        if (s.jobActive && s.state != JobState.FINISHED) return
        val finished = launchedStep + launchedCount - 1
        val ok = s.state == JobState.FINISHED
        launchedStep = -1
        launchedCount = 1
        if (!ok) { render(); return }
        for (k in 0..finished) done += k
        a.machine.clearFinished()
        go(minOf(finished + 1, recipe.steps.size - 1))
    }

    private fun updateTranslateButton() {
        translateLabel?.text = if (showingOriginal) tr("Traduire la recette") else tr("Voir en français")
    }

    private fun toggleTranslation() {
        if (!showingOriginal) {
            showingOriginal = true
            shown = canonical
            updateTranslateButton()
            a.refreshTitle()
            render()
            return
        }
        showingOriginal = false
        val phrases = a.app.recipes.phrasesFor(I18n.code)
        val cached = a.app.recipes.cachedTranslation(recipe.id, I18n.code, RecipeTranslator.hash(canonical))
        shown = RecipeTranslator.translate(canonical, I18n.code, phrases, cached)
        updateTranslateButton()
        a.refreshTitle()
        render()
        if (a.app.recipes.needsOnlineTranslation(recipe.id)) {
            translateLabel?.text = tr("Traduction en cours…")
            OnlineTranslator.upgradeAsync(a.app.recipes, a.app.log, recipe.id) {
                view.post {
                    if (view.parent == null || showingOriginal) return@post
                    val c2 = a.app.recipes.cachedTranslation(recipe.id, I18n.code, RecipeTranslator.hash(canonical))
                    shown = RecipeTranslator.translate(canonical, I18n.code, a.app.recipes.phrasesFor(I18n.code), c2)
                    updateTranslateButton()
                    a.refreshTitle()
                    render()
                }
            }
        }
    }

    private fun render() {
        val n = recipe.steps.size
        segments.removeAllViews()
        for (i in 0 until n) {
            val v = View(c)
            v.background = Ui.round(if (i < index) Ui.ACCENT else if (i == index) Ui.TEXT else Ui.SURFACE3, 4f)
            segments.addView(v, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { if (i < n - 1) rightMargin = Ui.u(6) })
        }
        if (n == 0) {
            counter.text = ""
            text.text = tr("Cette recette ne contient pas d'étapes.")
            weighBox.visibility = View.GONE
            panel.removeAllViews()
            return
        }
        drawScene()
        val step = shown.steps.getOrNull(index) ?: recipe.steps[index]
        counter.text = tr("ÉTAPE %d SUR %d", index + 1, n)
        text.text = step.text.ifBlank { step.machine?.summary ?: "" }
        drawNeeds(step.text)
        val w = step.weigh
        weighBox.visibility = if (w != null) View.VISIBLE else View.GONE
        if (w != null) weighLabel.text = tr("Pesez %d g", w.grams) + if (w.label.isNotBlank()) " · ${w.label}" else ""
        Ui.setButtonEnabled(prevBtn, index > 0)
        nextLabel.text = if (index == n - 1) tr("Terminer") else tr("Suivant")
        buildPanel()
        onSnapshot(a.snapshot)
    }

    /** Ce qu'il faut verser à cette étape, avec la dose (et le petit pot qu'on a à la place). */
    private fun drawNeeds(stepText: String) {
        needs.removeAllViews()
        val pots = app.toque.recipes.Pots.get(c)
        val baseDoses = StepDoses.of(canonical, index)
        val doses = if (showingOriginal || shown === canonical) baseDoses else RecipeTranslator.translateDoses(canonical, shown, baseDoses)
        val dispAll = shown.allIngredients
        val canonAll = canonical.allIngredients
        for (d in doses) {
            val idx = dispAll.indexOfFirst { it === d.ingredient || it == d.ingredient }
            val matchIng = if (idx in canonAll.indices) canonAll[idx] else d.ingredient
            val row = Ui.horizontal(c, Gravity.BOTTOM)
            row.addView(Ui.text(c, d.qty, 27f, Ui.ACCENT, Ui.DISPLAY), Ui.lp(Ui.WRAP, Ui.WRAP, r = 12))
            row.addView(Ui.text(c, d.name + if (d.total) " " + tr("(en tout)") else "", 20f, Ui.TEXT).apply { setLineSpacing(0f, 1.05f) }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            needs.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP, b = 8))
            pots.alternatives(matchIng, owned).firstOrNull()?.let { needs.addView(Ui.text(c, tr("ou %s", it.text), 17f, Ui.TEXT2), Ui.lp(Ui.MATCH, Ui.WRAP, b = 10)) }
        }
        // l'étape dit déjà la quantité : il ne reste que le petit pot à proposer
        val shown = doses.map { it.name }.toSet()
        val canonStepText = canonical.steps.getOrNull(index)?.text ?: stepText
        for ((n, t) in pots.forStep(canonical, canonStepText, owned)) if (n !in shown) needs.addView(Ui.text(c, tr("%s : ou %s", n, t), 17f, Ui.TEXT2), Ui.lp(Ui.MATCH, Ui.WRAP, b = 8))
        needs.visibility = if (needs.childCount == 0) View.GONE else View.VISIBLE
    }

    /** Le geste de l'étape en 3D, animé, avec le réglage en gros. */
    private fun drawScene() {
        sceneBox.removeAllViews()
        val st = plan.steps.getOrNull(index) ?: return
        val sc = app.toque.ui.Scenes.of(st)
        val col = Ui.vertical(c)
        col.addView(app.toque.ui.Scenes.animated(c, sc, st.machine), LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        val cap = Ui.vertical(c)
        cap.setPadding(Ui.u(18), Ui.u(14), Ui.u(18), Ui.u(16))
        cap.addView(Ui.text(c, sc.verb, 17f, Ui.ACCENT, Ui.MEDIUM))
        cap.addView(app.toque.ui.Parts.title(c, sc.key, 30f), Ui.lp(t = 2))
        if (sc.note.isNotEmpty()) cap.addView(Ui.ellipsize(Ui.text(c, sc.note, 16f, 0xFFD8D2CA.toInt()), 2), Ui.lp(t = 3))
        col.addView(cap)
        sceneBox.addView(col, Ui.flp())
    }

    private lateinit var startBtn: View
    private var turboBtn: HoldButton? = null
    private var reviewBtn: View? = null
    private var panelState: TextView? = null

    private fun buildPanel() {
        panel.removeAllViews()
        turboBtn = null
        reviewBtn = null
        val m = recipe.steps[index].machine
        if (m == null) {
            val box = Ui.vertical(c, Gravity.CENTER)
            box.addView(Icon(c, Icon.Kind.CHECK, Ui.TEXT3), LinearLayout.LayoutParams(Ui.u(48), Ui.u(48)))
            box.addView(Ui.text(c, tr("Pas de réglage machine pour cette étape"), 18f, Ui.TEXT2).apply { gravity = Gravity.CENTER }, Ui.lp(t = 12))
            panel.addView(box, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
            startBtn = Ui.button(c, tr("Étape suivante"), Ui.Style.SECONDARY, Icon.Kind.CHEVRON, height = 70) { next() }
            panel.addView(startBtn)
            return
        }
        val grid = Ui.vertical(c)
        fun line(icon: Icon.Kind, label: String, value: String, color: Int = Ui.TEXT) {
            val r = Ui.horizontal(c)
            r.addView(Icon(c, icon, Ui.TEXT2), LinearLayout.LayoutParams(Ui.u(22), Ui.u(22)).apply { rightMargin = Ui.u(10) })
            r.addView(Ui.text(c, label, 17f, Ui.TEXT2), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            r.addView(Ui.text(c, value, 24f, color, Ui.LIGHT))
            grid.addView(r, Ui.lp(t = 10))
        }
        if (m.program == StepProgram.TURBO) {
            line(Icon.Kind.BOLT, tr("Impulsions"), if (m.pulses > 0) "× ${m.pulses}" else tr("au besoin"))
        } else {
            line(Icon.Kind.CLOCK, tr("Durée"), Ui.duration(m.seconds))
            if (m.program == StepProgram.MANUAL) {
                line(Icon.Kind.THERMO, tr("Température"), if (m.tempC > 0) "${Mcc.celsiusForLevel(m.temperatureLevel)} °C" else "—",
                    if (m.tempC > 0) Ui.tempColor(m.tempC) else Ui.TEXT2)
                line(Icon.Kind.SPEED, tr("Vitesse"), "${m.speed}")
                if (m.reverse) line(Icon.Kind.REVERSE, tr("Sens"), tr("Inverse"), Ui.COOL)
                if (m.accessory == Accessory.WHISK) line(Icon.Kind.WHISK, tr("Accessoire"), Accessory.WHISK.label, Ui.WARN)
            }
        }
        val content = Ui.vertical(c)
        content.addView(grid)
        panel.addView(Ui.scroll(c, content), LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        val chained = if (a.prefs.chainSteps) chainLength(index) else 0
        if (chained > 0) {
            val next = (index + 1..index + chained).map { recipe.steps[it].machine!!.summary }
            val list = next.take(4).joinToString("\n") { "• $it" } +
                if (next.size > 4) "\n" + tr("… et %d autres", next.size - 4) else ""
            content.addView(Ui.text(c, tr("Puis, enchaînés automatiquement :") + "\n" + list, 15f, Ui.TEXT2)
                .apply { setLineSpacing(0f, 1.1f) }, Ui.lp(t = 10))
        }
        panelState = Ui.text(c, "", 16f, Ui.WARN).apply { setLineSpacing(0f, 1.1f) }
        content.addView(panelState, Ui.lp(t = 12))

        val violations = m.violations()
        val step = recipe.steps[index]
        panelInfo = ""
        if (violations.isNotEmpty()) {
            panelInfo = tr("Réglage refusé par la sécurité : %s. Utilisez la cuisson manuelle.", violations.first().message)
        }
        if (step.needsReview && index !in reviewed && violations.isEmpty()) {
            val rb = Ui.button(c, tr("J'ai vérifié ce réglage"), Ui.Style.GHOST, Icon.Kind.CHECK, height = 56, textSize = 17f) {
                reviewed += index
                buildPanel()
                onSnapshot(a.snapshot)
            }
            reviewBtn = rb
            panel.addView(rb, Ui.lp(b = 10))
            panelInfo = tr("Réglage importé : vérifiez-le avant de lancer.")
        }
        panelState?.text = panelInfo
        if (m.program == StepProgram.TURBO) {
            val t = HoldButton(c, tr("Maintenir pour Turbo"), onDown = {
                a.machine.turboDown(m.accessory) { v -> if (!v.ok) a.refusal(v) }
            }, onUp = { a.machine.turboUp() })
            turboBtn = t
            startBtn = t
            panel.addView(t, Ui.lp(Ui.MATCH, Ui.u(70)))
        } else {
            startBtn = Ui.button(c, if (index == resumeStep && resumeMs > 0) tr("Reprendre %s", Ui.clock(resumeMs)) else tr("Lancer"), Ui.Style.PRIMARY, Icon.Kind.PLAY, height = 66, textSize = 21f) { launch() }
            panel.addView(startBtn, Ui.lp(t = 10))
        }
        if (m.program == StepProgram.MANUAL) {
            panel.addView(Ui.button(c, tr("Ajuster à la main"), Ui.Style.GHOST, Icon.Kind.SETTINGS, height = 52, textSize = 17f) {
                a.push(ManualScreen(a, m))
            }, Ui.lp(t = 8))
        }
        val blocked = violations.isNotEmpty() || (step.needsReview && index !in reviewed)
        Ui.setButtonEnabled(startBtn, !blocked)
    }

    private fun launch() {
        val first = index
        val m = recipe.steps[first].machine ?: return
        val left = if (first == resumeStep) resumeMs else 0
        val series = if (left > 0) null else series(first)
        val whole = series ?: m.toJob(tr("Étape %d · %s", first + 1, recipe.title), hotBlendConfirmed = hotBlendOk) ?: return
        // reprise : seulement le temps qui restait
        val job = if (left <= 0 || left >= whole.totalMs) whole else whole.copy(totalMs = left, phases = if (whole.cyclic) whole.phases else whole.phases.map { it.copy(durationMs = left) })
        val count = series?.phases?.size ?: 1
        remember(first)
        a.liveCook = this
        a.startJob(job, onHotConfirmed = { hotBlendOk = true }) { v ->
            if (v.ok) {
                resumeMs = 0
                launchedStep = first
                launchedCount = count
                seenPhase = 0
            }
        }
    }

    /**
     * Réglages enchaînés à partir de [first], réunis en un seul programme (une phase par étape) :
     * la machine passe directement au réglage suivant, sans arrêt ni nouvel appui. Uniquement
     * des réglages manuels avec le même accessoire ; sinon les étapes s'enchaînent une à une.
     */
    private fun series(first: Int): JobSpec? {
        if (!a.prefs.chainSteps) return null
        val n = chainLength(first)
        if (n == 0) return null
        val machines = (first..first + n).map { recipe.steps[it].machine ?: return null }
        if (machines.any { it.program != StepProgram.MANUAL || it.accessory != machines[0].accessory }) return null
        val phases = machines.map { it.toJob("", hotBlendOk)?.phases?.singleOrNull() ?: return null }
        val spec = JobSpec(
            kind = JobKind.MANUAL,
            label = tr("Étapes %d à %d · %s", first + 1, first + n + 1, recipe.title),
            phases = phases,
            totalMs = phases.sumOf { it.durationMs },
            cyclic = false,
            accessory = machines[0].accessory,
            hotBlendConfirmed = hotBlendOk,
        )
        return spec.takeIf { SafetyPolicy.checkJob(it, null).isEmpty() }
    }

    /**
     * L'étape [i] continue directement la précédente : un réglage machine seul (pas de texte
     * à suivre, pas de pesée), après une autre étape machine. Le Turbo reste toujours à l'appui.
     */
    private fun continues(i: Int): Boolean {
        val s = recipe.steps.getOrNull(i) ?: return false
        val m = s.machine ?: return false
        val prev = recipe.steps.getOrNull(i - 1)?.machine ?: return false
        return m.program != StepProgram.TURBO && prev.program != StepProgram.TURBO && s.weigh == null &&
            (s.text.isBlank() || s.text == m.summary) && m.violations().isEmpty()
    }

    /** Nombre d'étapes qui s'enchaîneront après l'étape [i]. */
    private fun chainLength(i: Int): Int {
        var n = 0
        while (continues(i + n + 1)) n++
        return n
    }

    override fun onSnapshot(s: Snapshot) {
        val w = recipe.steps.getOrNull(index)?.weigh
        if (w != null) {
            val g = app.toque.ui.BowlScale.grams
            weighValue.text = if (s.hasSample) "$g g" else "—"
            weighBar.progress = if (w.grams > 0) g.toFloat() / w.grams else 0f
            weighBar.color = if (g > w.grams * 1.05f) Ui.WARN else if (g >= w.grams * 0.95f) Ui.OK else Ui.COOL
        }
        val running = launchedStep >= 0 && s.jobActive
        if (running && launchedCount > 1 && s.phaseIndex != seenPhase &&
            s.state != JobState.FINISHED && s.state != JobState.ABORTED) {
            // Série en cours : à chaque nouveau réglage, l'écran passe à l'étape correspondante.
            seenPhase = s.phaseIndex
            val current = launchedStep + s.phaseIndex.coerceIn(0, launchedCount - 1)
            for (k in launchedStep until current) done += k
            reviewed += current
            if (current != index) {
                go(current)
                return
            }
        }
        val m = recipe.steps.getOrNull(index)?.machine ?: return
        val mine = running && index >= launchedStep && index < launchedStep + launchedCount
        val ps = panelState
        if (m.program != StepProgram.TURBO && ::startBtn.isInitialized) {
            startBtn.visibility = if (mine && s.state != JobState.FINISHED && s.state != JobState.ABORTED) View.GONE else View.VISIBLE
            if (s.busy && !mine) Ui.setButtonEnabled(startBtn, false)
            else if (reviewBtn == null && m.violations().isEmpty()) Ui.setButtonEnabled(startBtn, !s.busy)
        }
        if (!mine && ps != null) {
            if (index in done) {
                ps.setTextColor(Ui.OK)
                ps.text = tr("Étape terminée")
            } else {
                ps.setTextColor(Ui.WARN)
                ps.text = panelInfo
            }
        }
        if (mine && ps != null) {
            ps.setTextColor(Ui.TEXT2)
            ps.text = when (s.state) {
                JobState.RUNNING, JobState.STARTING -> tr("En cours… reste %s", Ui.clock(s.remainingMs))
                JobState.STOPPING -> tr("Arrêt du moteur…")
                JobState.PAUSED -> tr("En pause")
                JobState.FINISHED -> tr("Terminé")
                JobState.ABORTED -> s.endReason
                null -> ""
            }
        }
        turboBtn?.let { t ->
            t.isEnabled = !s.busy || s.turboActive
            t.alpha = if (t.isEnabled) 1f else 0.35f
        }
    }

    override fun onEvent(e: MachineEvent) {
        if (e.type == EventType.JOB_FINISHED && launchedStep >= 0 && index >= launchedStep && index < launchedStep + launchedCount) {
            val finished = launchedStep + launchedCount - 1
            for (k in launchedStep..finished) done += k
            launchedStep = -1
            launchedCount = 1
            if (index != finished) go(finished)
            // Étapes non réunissables en un programme (vapeur puis réglage…) : la suivante part seule.
            val chain = a.prefs.chainSteps && continues(finished + 1)
            view.postDelayed({
                if (index == finished) {
                    a.machine.clearFinished()
                    if (index < recipe.steps.size - 1) {
                        // Étape enchaînée : le réglage a été vu avec la première étape de la série.
                        if (chain) reviewed += finished + 1
                        go(finished + 1)
                        if (chain) launch()
                    }
                }
            }, if (chain) 400L else 1_500L)
        }
    }

    override val wide = true

    override fun knobStart(): View? = when {
        recipe.steps.isEmpty() -> null
        startBtn.isEnabled && startBtn.visibility == View.VISIBLE -> startBtn
        else -> nextBtn
    }
}
