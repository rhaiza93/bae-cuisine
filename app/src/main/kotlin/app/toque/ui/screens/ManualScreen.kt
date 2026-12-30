package app.toque.ui.screens

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.core.machine.BoardOffer
import app.toque.core.i18n.tr
import app.toque.core.i18n.trKey
import app.toque.core.machine.Accessory
import app.toque.core.machine.JobKind
import app.toque.core.machine.JobSpec
import app.toque.core.machine.JobState
import app.toque.core.machine.Limits
import app.toque.core.machine.Programs
import app.toque.core.machine.SafetyPolicy
import app.toque.core.machine.Snapshot
import app.toque.core.protocol.Direction
import app.toque.ui.HoldButton
import app.toque.ui.Icon
import app.toque.ui.MainActivity
import app.toque.ui.Parts
import app.toque.ui.Screen
import app.toque.ui.TempRing
import app.toque.ui.Ui
import app.toque.ui.ValueCard

/**
 * Cuisson manuelle. Les réglages incompatibles sont corrigés à la saisie (vitesse limitée en
 * chauffe, en sens inverse ou avec le fouet) plutôt que refusés au démarrage.
 */
class ManualScreen(a: MainActivity, preset: app.toque.core.recipes.StepMachine? = null, label: String = "") : Screen(a) {
    override val title = if (label.isEmpty()) JobKind.MANUAL.label else label
    override val tab = "robot"
    override val wide = true

    private var seconds = preset?.seconds?.takeIf { it > 0 } ?: 60
    /**
     * Consigne **en degrés de la table de la base**, et non en cran de l'application : la table du fil
     * du Smart compte un degré de plus (40 °C), que `Setting.temperatureLevel` ne sait pas désigner.
     * [spec] retraduit par `BoardOffer.withTemperature`. Un réglage de recette est ramené au degré de
     * la base le plus proche sans dépasser (42 °C : 40 °C sur un Smart, 37 °C sur un Connect).
     */
    private var tempC = preset?.tempC?.let { BoardOffer.boardDegreeAtMost(it, a.codec) } ?: 0
    private var speed = preset?.speed?.coerceIn(1, 10) ?: 2
    private var reverse = preset?.reverse ?: false
    private var accessory = preset?.accessory ?: Accessory.BLADE
    private var selected = 0

    private lateinit var timeCard: ValueCard
    private lateinit var tempCard: ValueCard
    private lateinit var speedCard: ValueCard
    private lateinit var dirRow: LinearLayout
    private lateinit var accRow: LinearLayout
    private lateinit var ring: TempRing
    private lateinit var weight: TextView
    private lateinit var startBtn: LinearLayout
    private lateinit var hint: TextView
    private lateinit var turbo: HoldButton
    private var live = false
    private var wasLive = false
    private var pendingEdit = false
    private var timeEdited = false
    private var configuredSeconds = seconds
    private val pushLive = Runnable { sendAdjust() }

    override fun build(): View {
        val root = Ui.horizontal(c, Gravity.TOP)
        root.setPadding(Ui.u(24), Ui.u(8), Ui.u(24), Ui.u(20))
        val left = Ui.vertical(c)
        val cards = Ui.horizontal(c)
        timeCard = ValueCard(c, tr("Durée"), Icon.Kind.CLOCK)
        tempCard = ValueCard(c, tr("Température"), Icon.Kind.THERMO)
        speedCard = ValueCard(c, tr("Vitesse"), Icon.Kind.SPEED)
        val all = listOf(timeCard, tempCard, speedCard)
        for ((i, card) in all.withIndex()) {
            card.onSelect = { selected = i; refresh() }
            card.onMinus = { change(i, -1) }
            card.onPlus = { change(i, 1) }
            cards.addView(card, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { if (i < 2) rightMargin = Ui.u(14) })
        }
        left.addView(cards, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))

        val options = Ui.horizontal(c)
        dirRow = Ui.horizontal(c)
        accRow = Ui.horizontal(c)
        options.addView(dirRow)
        options.addView(Ui.spacer(c, w = 14))
        options.addView(accRow)
        options.addView(Ui.spacer(c, weight = 1f), LinearLayout.LayoutParams(0, 1, 1f))
        turbo = HoldButton(c, tr("Turbo"), onDown = {
            a.turboPress(accessory)
        }, onUp = { a.machine.turboUp() })
        // Turbo masqué si la base de ce robot ne l'exécute pas (jamais un nom de modèle).
        turbo.visibility = if (BoardOffer.offersTurbo(a.codec)) View.VISIBLE else View.GONE
        options.addView(turbo, Ui.lp(Ui.WRAP, Ui.u(64)))
        left.addView(options, Ui.lp(Ui.MATCH, Ui.WRAP, t = 20))
        root.addView(left, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { rightMargin = Ui.u(24) })

        val right = Ui.vertical(c, Gravity.CENTER_HORIZONTAL)
        ring = TempRing(c)
        right.addView(ring, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        weight = Ui.text(c, "", 20f, Ui.TEXT, Ui.DISPLAY)
        right.addView(weight, Ui.lp(Ui.WRAP, Ui.WRAP, t = 6))
        hint = Ui.text(c, "", 16f, Ui.WARN).apply { gravity = Gravity.CENTER }
        right.addView(hint, Ui.lp(Ui.MATCH, Ui.WRAP, t = 8))
        startBtn = Ui.button(c, tr("Démarrer"), Ui.Style.PRIMARY, Icon.Kind.PLAY, height = 80, textSize = 24f) { start() }
        right.addView(startBtn, Ui.lp(Ui.MATCH, Ui.WRAP, t = 12))
        root.addView(right, LinearLayout.LayoutParams(Ui.u(280), Ui.MATCH))
        refresh()
        return root
    }

    /** Les degrés que **la base** sait tenir, 0 (sans chauffe) compris : c'est ce qui offre les 40 °C du Smart. */
    private val tempSteps: List<Int> get() = a.codec.boardTemperaturesC

    private fun nextSeconds(s: Int, dir: Int): Int {
        val step = when {
            dir > 0 && s < 60 || dir < 0 && s <= 60 -> 5
            dir > 0 && s < 600 || dir < 0 && s <= 600 -> 30
            else -> 60
        }
        val max = ((if (speed > 6) Limits.MAX_MS_HIGH_SPEED else Limits.MAX_MS_DEFAULT) / 1000).toInt()
        return (s + dir * step).coerceIn(5, max)
    }

    private fun change(card: Int, dir: Int) {
        val s = a.snapshot
        when (card) {
            0 -> seconds = nextSeconds(seconds, dir)
            1 -> {
                val i = tempSteps.indexOf(tempC).coerceAtLeast(0)
                tempC = tempSteps[(i + dir).coerceIn(0, tempSteps.size - 1)]
                if (tempC > 0 && speed > Limits.MAX_SPEED_HEATED) {
                    speed = Limits.MAX_SPEED_HEATED
                    a.toast(tr("En chauffe, vitesse %d maximum", Limits.MAX_SPEED_HEATED))
                }
            }
            2 -> {
                var max = a.codec.maxSpeed
                var why = trKey("Vitesse %d maximum")
                if (tempC > 0) { max = Limits.MAX_SPEED_HEATED; why = trKey("En chauffe, vitesse %d maximum") }
                if (reverse && max > Limits.MAX_SPEED_REVERSE) { max = Limits.MAX_SPEED_REVERSE; why = trKey("En sens inverse, vitesse %d maximum") }
                if (accessory.maxSpeed < max) { max = accessory.maxSpeed; why = trKey("Avec le fouet, vitesse %d maximum") }
                val next = (speed + dir).coerceIn(1, a.codec.maxSpeed)
                if (next > max) a.toast(tr(why, max)) else speed = next
            }
        }
        val maxS = ((if (speed > 6) Limits.MAX_MS_HIGH_SPEED else Limits.MAX_MS_DEFAULT) / 1000).toInt()
        if (seconds > maxS) seconds = maxS
        refresh()
        if (live && s.kind?.name == "MANUAL") {
            if (card == 0) timeEdited = true
            pendingEdit = true
            view.removeCallbacks(pushLive)
            view.postDelayed(pushLive, 350)
        }
    }

    private fun setReverse(r: Boolean) {
        if (r && speed > Limits.MAX_SPEED_REVERSE) {
            speed = Limits.MAX_SPEED_REVERSE
            a.toast(tr("En sens inverse, vitesse %d maximum", Limits.MAX_SPEED_REVERSE))
        }
        reverse = r
        refresh()
        if (live) { pendingEdit = true; view.removeCallbacks(pushLive); view.postDelayed(pushLive, 200) }
    }

    private fun setAccessory(acc: Accessory) {
        if (live) return
        accessory = acc
        if (speed > acc.maxSpeed) {
            speed = acc.maxSpeed
            a.toast(tr("%s : vitesse %d maximum", acc.label, acc.maxSpeed))
        }
        refresh()
    }

    private fun spec(hot: Boolean = false): JobSpec {
        val base = Programs.manual(
            speed, 0, if (reverse) Direction.COUNTER_CLOCKWISE else Direction.CLOCKWISE,
            seconds * 1000L, accessory, hot,
        )
        if (tempC == 0) return base
        val phase = base.phases[0]
        // `withTemperature` pose le couple (cran de l'application, cran du fil) que le codec exige cohérent.
        // Il rend null pour un degré hors de la table de la base, ce que [tempSteps] interdit déjà : on
        // retombe alors sur le réglage **sans chauffe**, le seul repli sûr.
        val set = BoardOffer.withTemperature(phase.setting, tempC, a.codec) ?: return base
        return base.copy(phases = listOf(phase.copy(setting = set)))
    }

    /** Le réglage de la phase en préparation : seule source des deux crans de température. */
    private fun settingFor() = spec().phases[0].setting

    private fun start() {
        val s = a.snapshot
        if (s.state == JobState.PAUSED && s.kind?.name == "MANUAL") {
            a.machine.resume(s.hotBlendConfirmed) { a.refusal(it) }
            return
        }
        configuredSeconds = seconds
        a.startJob(spec())
    }

    private fun sendAdjust() {
        pendingEdit = false
        val s = a.snapshot
        if (!s.jobActive || s.kind?.name != "MANUAL") return
        // La durée n'est renvoyée que si elle a été modifiée : changer la vitesse ne relance pas le minuteur.
        val total: Long? = if (timeEdited) s.elapsedMs + seconds * 1000L else null
        timeEdited = false
        // Les deux crans voyagent ensemble, sans quoi un réglage à 40 °C en cours de programme retomberait
        // à 37 °C (cf. `MachineController.adjust`).
        val set = settingFor()
        a.machine.adjust(speed, set.temperatureLevel, reverse, total, s.hotBlendConfirmed, set.smartTemperatureLevel) { v ->
            if (!v.ok && v.has(SafetyPolicy.HOT_BLEND)) {
                // le motif de la sécurité, qui ne cite une température que si c'en est une
                val why = v.reason(SafetyPolicy.HOT_BLEND).orEmpty()
                a.confirm(tr("Contenu chaud"), why + "\n\n" + tr("Passer à la vitesse %d ?", speed), tr("Confirmer"), icon = Icon.Kind.THERMO) {
                    a.machine.adjust(speed, set.temperatureLevel, reverse, total, true, set.smartTemperatureLevel) { a.refusal(it) }
                }
            } else a.refusal(v)
        }
    }

    private fun refresh() {
        val maxS = if (speed > 6) "max 15 min" else "max 99 min"
        timeCard.set(Ui.clock(seconds * 1000L), "", maxS)
        if (tempC == 0) tempCard.set("—", "", tr("Sans chauffe"), Ui.TEXT2)
        else tempCard.set("$tempC", "°C", if (tempC >= 100) tr("Ébullition") else if (tempC >= 60) tr("Cuisson") else tr("Tiédir"), Ui.tempColor(tempC))
        speedCard.set("$speed", "", when (speed) {
            1 -> tr("Mijoter")
            2, 3 -> tr("Mélanger")
            in 4..6 -> tr("Hacher")
            else -> tr("Mixer")
        } + if (reverse) " · " + tr("inverse") else "")
        timeCard.select(selected == 0)
        tempCard.select(selected == 1)
        speedCard.select(selected == 2)

        dirRow.removeAllViews()
        dirRow.addView(Parts.segments(c, listOf(tr("Sens normal"), tr("Inverse")), if (reverse) 1 else 0, 54) { setReverse(it == 1) }, Ui.lp(Ui.u(236), Ui.WRAP))
        accRow.removeAllViews()
        accRow.addView(Parts.segments(c, listOf(Accessory.BLADE.label, Accessory.WHISK.label), if (accessory == Accessory.WHISK) 1 else 0, 54) { setAccessory(if (it == 1) Accessory.WHISK else Accessory.BLADE) }, Ui.lp(Ui.u(180), Ui.WRAP))

        val v = SafetyPolicy.checkJob(spec(), a.snapshot.heat, a.codec)
            .filter { it.code != SafetyPolicy.HOT_BLEND }
        hint.text = v.firstOrNull()?.message ?: if (a.snapshot.hot && speed >= 4) tr("Contenu chaud : confirmation demandée") else ""
        Ui.setButtonEnabled(startBtn, v.isEmpty())
    }

    override fun onSnapshot(s: Snapshot) {
        ring.set(if (s.hasSample) s.actualTempC else 0, if (s.jobActive && s.jobTempLevel > 0) a.codec.celsiusForLevel(s.jobTempLevel) else tempC,
            s.speedLevel, BoardOffer.unreadableTemp(a.codec, s))
        // « — » plutôt qu'un faux zéro quand le poids net n'est pas connu (cf. Snapshot.weightKnown),
        // et tant qu'une remise à zéro demandée n'est pas tranchée (cf. Snapshot.tareWaiting).
        weight.text = if (!s.hasSample) tr("Base non connectée")
            else if (s.running) ""
            else if (!s.weightKnown || s.tareWaiting) "—"
            else "${app.toque.ui.BowlScale.grams} g"
        val manualJob = s.kind?.name == "MANUAL" && (s.state == JobState.RUNNING || s.state == JobState.STARTING || s.state == JobState.PAUSED)
        live = manualJob && s.state != JobState.PAUSED
        tempCard.repeatEnabled = !live
        speedCard.repeatEnabled = !live
        if (live && !pendingEdit) {
            // Pendant la cuisson, la carte Durée affiche le temps restant.
            val remaining = ((s.remainingMs + 999) / 1000).toInt().coerceAtLeast(1)
            if (remaining != seconds) {
                seconds = remaining
                timeCard.set(Ui.clock(seconds * 1000L), "", tr("restant"))
            }
        }
        if (wasLive && !live && !manualJob) {
            seconds = configuredSeconds
            refresh()
        }
        wasLive = live
        val busy = s.busy
        startBtn.visibility = if (busy && s.state != JobState.PAUSED) View.GONE else View.VISIBLE
        (startBtn.getChildAt(1) as TextView).text = when {
            // ce qui empêche de démarrer est écrit sur le bouton, pas seulement dans un message qui passe
            !s.hasSample -> tr("Base absente")
            !s.bowlDetected -> tr("Pose le bol")
            s.lidOpen -> tr("Ferme le couvercle")
            s.state == JobState.PAUSED && manualJob -> tr("Reprendre")
            else -> tr("Démarrer")
        }
        startBtn.alpha = if (!s.hasSample || !s.bowlDetected || s.lidOpen) 0.45f else 1f
        startBtn.contentDescription = (startBtn.getChildAt(1) as TextView).text
        turbo.isEnabled = !busy || s.turboActive
        turbo.alpha = if (turbo.isEnabled) 1f else 0.35f
        if (live) hint.text = tr("Réglages appliqués en direct")
        else if (!busy) refreshHintOnly()
    }

    private fun refreshHintOnly() {
        val v = SafetyPolicy.checkJob(spec(), a.snapshot.heat, a.codec)
            .filter { it.code != SafetyPolicy.HOT_BLEND }
        hint.text = v.firstOrNull()?.message ?: if (a.snapshot.hot && speed >= 4) tr("Contenu chaud : confirmation demandée") else ""
    }

    override fun knobStart(): View = timeCard

    /** Rien d'encadré pendant la cuisson : l'appui met en pause (il ne démarre jamais). */
    override fun onKnobPress(): Boolean {
        if (a.snapshot.state != JobState.RUNNING) return false
        a.machine.pause { a.refusal(it) }
        return true
    }
}
