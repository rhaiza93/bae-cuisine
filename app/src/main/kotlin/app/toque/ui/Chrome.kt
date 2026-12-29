package app.toque.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.toque.Prefs
import app.toque.core.machine.BoardOffer
import app.toque.core.i18n.tr
import app.toque.core.machine.JobState
import app.toque.core.machine.LinkState
import app.toque.core.machine.MachineEvent
import app.toque.core.machine.Snapshot
import app.toque.core.protocol.Mcc
import app.toque.ui.screens.CookScreen
import app.toque.ui.screens.RecipeSheets
import app.toque.ui.screens.RunScreen
import app.toque.web.WebControl

/** Écran de l'appli (vue construite une fois, réutilisée). */
abstract class Screen(val a: MainActivity) {
    abstract val title: String
    /** Onglet allumé dans la barre de gauche. */
    open val tab: String = ""
    /** Tout l'écran : la barre de gauche est cachée (cuisson, réglage manuel). */
    open val wide: Boolean = false
    val view: View by lazy { build() }
    val c: Context get() = a

    protected abstract fun build(): View
    open fun onShow() {}
    open fun onHide() {}
    open fun onSnapshot(s: Snapshot) {}
    open fun onEvent(e: MachineEvent) {}
    open fun onKnob(delta: Int): Boolean = false
    open fun onKnobPress(): Boolean = false
    /** Élément encadré en premier au bouton (sinon le premier de l'écran). */
    open fun knobStart(): View? = null
    open fun canLeave(): Boolean = true

    private val ticker = Ticker({ r, ms -> mainHandler.postDelayed(r, ms) }, { r -> mainHandler.removeCallbacks(r) })

    /**
     * Rafraîchissement périodique de l'écran (UI-B13) : à lancer dans [onShow], à arrêter par [stopTicking]
     * dans [onHide]. La boucle ne survit pas à un [stopTicking] fait pendant son propre tour (UI-M1) et se
     * met en pause tant que l'appli est cachée (UI-M2).
     */
    protected fun startTicking(every: Long, firstAfter: Long = every, body: () -> Unit) = ticker.start(every, firstAfter, body)
    protected fun stopTicking() = ticker.stop()
    /** Appli cachée / revenue (onStop / onStart de l'activité). */
    fun pauseTicking() = ticker.pause()
    fun resumeTicking() = ticker.resume()

    private companion object {
        val mainHandler = Handler(Looper.getMainLooper())
    }
}

/** Barre supérieure : retour, titre, état de la base, heure. */
class TopBar(private val a: MainActivity) : LinearLayout(a) {
    private val back = Icon(a, Icon.Kind.BACK, Ui.TEXT)
    private val titleView = Ui.ellipsize(Ui.text(a, "", 27f, Ui.TEXT, Ui.DISPLAY))
    private val temp = Ui.chip(a, "", Icon.Kind.THERMO, Ui.TEXT2)
    private val lid = Ui.chip(a, tr("Couvercle ouvert"), Icon.Kind.LID, Ui.WARN, 0x33FFC14D)
    private val link = Ui.chip(a, "", Icon.Kind.LINK, Ui.TEXT2)
    private val clock = Ui.text(a, "", 22f, Ui.TEXT, Ui.LIGHT)
    private val wifi = WifiIcon(a)
    private val recipe = Ui.chip(a, "", Icon.Kind.BOOK, Ui.ACCENT, Ui.ACCENT_BG)
    private val timer = Ui.chip(a, "", Icon.Kind.TIMER, Ui.ACCENT, Ui.ACCENT_BG)
    private val home = Icon(a, Icon.Kind.HOME, Ui.TEXT2)
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            clock.text = MainActivity.now()
            wifi.refresh()
            timer.visibility = if (KitchenTimer.running) View.VISIBLE else View.GONE
            if (KitchenTimer.running) Ui.chipText(timer).text = Ui.clock(KitchenTimer.remainingMs())
            handler.postDelayed(this, if (KitchenTimer.running) 1_000 else 5_000)
        }
    }
    private var adminTaps = 0
    private var adminFirst = 0L

    init {
        orientation = HORIZONTAL
        setGravity(Gravity.CENTER_VERTICAL)
        setPadding(Ui.u(10), 0, Ui.u(18), 0)
        setBackgroundColor(Ui.BG)
        back.setPadding(Ui.u(10), Ui.u(10), Ui.u(10), Ui.u(10))
        back.background = Ui.pressable(Ui.round(0, 30f), 30f)
        back.setOnClickListener { a.back() }
        addView(back, LayoutParams(Ui.u(52), Ui.u(52)))
        addView(titleView, LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = Ui.u(6) })
        addView(recipe, Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
        recipe.visibility = View.GONE
        recipe.isClickable = true
        recipe.setOnClickListener {
            val id = WebControl.activeId()
            val live = a.app.sessions.all().firstOrNull { it.recipeId == id }
            if (live != null) a.resumeRecipe(live) else RecipeSheets.sessions(a)
        }
        addView(timer, Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
        timer.visibility = View.GONE
        timer.setOnClickListener { a.openTab("robot") }
        addView(lid, Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
        addView(link, Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
        addView(temp, Ui.lp(Ui.WRAP, Ui.WRAP, r = 8))
        // touche l'icône : choix du réseau
        wifi.setPadding(Ui.u(9), Ui.u(9), Ui.u(9), Ui.u(9))
        wifi.background = Ui.pressable(Ui.round(0, 30f), 30f)
        wifi.contentDescription = tr("Wi-Fi")
        wifi.setOnClickListener { a.openAndroidSettings(android.provider.Settings.ACTION_WIFI_SETTINGS) }
        addView(wifi, LayoutParams(Ui.u(48), Ui.u(48)).apply { rightMargin = Ui.u(6) })
        addView(clock, Ui.lp(Ui.WRAP, Ui.WRAP, r = 6))
        home.setPadding(Ui.u(10), Ui.u(10), Ui.u(10), Ui.u(10))
        home.background = Ui.pressable(Ui.round(0, 30f), 30f)
        home.setOnClickListener { a.home() }
        addView(home, LayoutParams(Ui.u(52), Ui.u(52)))
        lid.visibility = View.GONE
        temp.visibility = View.GONE
        // Accès caché aux réglages Android : 5 appuis rapides sur l'heure.
        clock.setOnClickListener {
            val now = System.currentTimeMillis()
            if (now - adminFirst > 3_000) { adminFirst = now; adminTaps = 0 }
            if (++adminTaps >= 5) {
                adminTaps = 0
                a.openAndroidSettings()
            }
        }
    }

    fun startClock() {
        handler.removeCallbacks(tick)
        tick.run()
    }

    fun stopClock() = handler.removeCallbacks(tick)

    fun setTitle(t: String, canGoBack: Boolean) {
        titleView.text = t
        back.visibility = if (canGoBack) View.VISIBLE else View.GONE
        // la barre de gauche a déjà « Accueil » : la maison ne sert que sur les écrans en plein
        home.visibility = if (canGoBack && a.current?.wide == true) View.VISIBLE else View.GONE
        setPadding(Ui.u(if (canGoBack) 10 else 20), 0, Ui.u(18), 0)
        updateRecipe()
    }

    private fun updateRecipe() {
        val here = a.current
        val n = a.app.sessions.all().size
        val text = when (WebControl.phase()) {
            "", "done", "stopped" -> if (n == 0) "" else if (n == 1) tr("Reprendre") else tr("Reprendre (%d)", n)
            "add", "hand" -> tr("À toi")
            "paused" -> tr("En pause")
            else -> tr("En cours")
        }
        recipe.visibility = if (text.isEmpty() || here is RunScreen || here is CookScreen) View.GONE else View.VISIBLE
        Ui.chipText(recipe).text = text
    }

    fun update(s: Snapshot) {
        updateRecipe()
        lid.visibility = if (s.hasSample && s.lidOpen) View.VISIBLE else View.GONE
        // Fond du bol ; la sonde du Connect n'envoie rien sous 37 °C. Sur une base qui renvoie 0 °C à
        // l'arrêt quelle que soit la chaleur du bol (le Smart), jamais une valeur basse qui se lirait
        // « froid » : « inconnue », ou « chaud ? » tant que le contenu est présumé chaud.
        if (s.hasSample && s.bowlDetected) {
            temp.visibility = View.VISIBLE
            val unreadable = BoardOffer.unreadableTemp(a.codec, s)
            Ui.chipText(temp).text = unreadable
                ?: (BowlTemp.label(s.actualTempC) + "C" + (if (BowlTemp.moving && s.actualTempC > 0) " …" else ""))
            val col = when {
                unreadable != null -> if (s.contentMayBeHot) Ui.WARN else Ui.TEXT2
                s.actualTempC >= 40 -> Ui.tempColor(s.actualTempC)
                else -> Ui.TEXT2
            }
            Ui.chipText(temp).setTextColor(col)
            (temp.getChildAt(0) as Icon).color = col
        } else temp.visibility = View.GONE
        val demo = a.prefs.mode == Prefs.Mode.DEMO
        val (label, color) = when {
            s.hasFault -> tr("Alerte") to Ui.DANGER
            s.link == LinkState.READY -> (if (demo) tr("Démo") else tr("Prête")) to (if (demo) Ui.COOL else Ui.OK)
            s.link == LinkState.ARMING -> tr("Connexion…") to Ui.WARN
            s.link == LinkState.LOST -> tr("Liaison perdue") to Ui.DANGER
            else -> tr("Base absente") to Ui.TEXT3
        }
        Ui.chipText(link).text = label
        Ui.chipText(link).setTextColor(color)
        (link.getChildAt(0) as Icon).color = color
    }
}

/** Fine barre de progression arrondie. */
class ProgressLine(c: Context) : View(c) {
    var progress = 0f
        set(v) {
            field = v.coerceIn(0f, 1f)
            invalidate()
        }
    var color = Ui.ACCENT
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        paint.color = Ui.SURFACE3
        r.set(0f, 0f, width.toFloat(), h)
        canvas.drawRoundRect(r, h / 2, h / 2, paint)
        paint.color = color
        r.set(0f, 0f, maxOf(h, width * progress), h)
        if (progress > 0f) canvas.drawRoundRect(r, h / 2, h / 2, paint)
    }
}

/**
 * Barre machine persistante : visible dès qu'un programme tourne, est en pause, vient de
 * finir, ou qu'une alerte est active — sur tous les écrans.
 */
class MachineBar(private val a: MainActivity) : FrameLayout(a) {
    private val jobRow = Ui.horizontal(a)
    private val faultRow = Ui.horizontal(a)
    private val label = Ui.ellipsize(Ui.text(a, "", 20f, Ui.TEXT, Ui.MEDIUM))
    private val state = Ui.ellipsize(Ui.text(a, "", 16f, Ui.TEXT2))
    private val time = Ui.text(a, "", 40f, Ui.TEXT, Ui.LIGHT)
    private val progress = ProgressLine(a)
    private val chips = Ui.horizontal(a)
    private val speedChip = Ui.chip(a, "", Icon.Kind.SPEED, Ui.TEXT)
    private val tempChip = Ui.chip(a, "", Icon.Kind.THERMO, Ui.TEXT)
    private val dirChip = Ui.chip(a, tr("Inverse"), Icon.Kind.REVERSE, Ui.COOL)
    private val pauseBtn: LinearLayout
    private val stopBtn: LinearLayout
    private val okBtn: LinearLayout
    private val faultText = Ui.text(a, "", 19f, Ui.TEXT, Ui.MEDIUM)
    private var last: Snapshot? = null

    init {
        setBackgroundColor(Ui.SURFACE)
        // Programme
        jobRow.setPadding(Ui.u(22), Ui.u(12), Ui.u(18), Ui.u(12))
        val left = Ui.vertical(a)
        left.addView(label)
        left.addView(state, Ui.lp(t = 4))
        jobRow.addView(left, LinearLayout.LayoutParams(Ui.u(230), Ui.WRAP))
        val mid = Ui.vertical(a, Gravity.CENTER_HORIZONTAL)
        mid.addView(time, Ui.lp(Ui.WRAP, Ui.WRAP))
        mid.addView(progress, Ui.lp(Ui.MATCH, Ui.u(6), t = 6))
        jobRow.addView(mid, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = Ui.u(10); rightMargin = Ui.u(16) })
        chips.addView(speedChip, Ui.lp(Ui.WRAP, Ui.WRAP, r = 8))
        chips.addView(tempChip, Ui.lp(Ui.WRAP, Ui.WRAP, r = 8))
        chips.addView(dirChip, Ui.lp(Ui.WRAP, Ui.WRAP, r = 8))
        jobRow.addView(chips)
        pauseBtn = Ui.button(a, "", Ui.Style.SECONDARY, Icon.Kind.PAUSE, height = 64) { onPause() }
        stopBtn = Ui.button(a, "", Ui.Style.DANGER, Icon.Kind.STOP, height = 64) {
            a.machine.stop()
        }
        okBtn = Ui.button(a, "OK", Ui.Style.SECONDARY, Icon.Kind.CHECK, height = 64) { a.machine.clearFinished() }
        jobRow.addView(pauseBtn, Ui.lp(Ui.u(84), Ui.WRAP, l = 6))
        jobRow.addView(stopBtn, Ui.lp(Ui.u(84), Ui.WRAP, l = 10))
        jobRow.addView(okBtn, Ui.lp(Ui.WRAP, Ui.WRAP, l = 10))
        addView(jobRow, Ui.flp(Ui.MATCH, Ui.WRAP))
        // Alerte
        faultRow.setPadding(Ui.u(22), Ui.u(14), Ui.u(18), Ui.u(14))
        faultRow.setBackgroundColor(0xFF3A1416.toInt())
        faultRow.addView(Icon(a, Icon.Kind.WARNING, Ui.DANGER), LinearLayout.LayoutParams(Ui.u(34), Ui.u(34)).apply { rightMargin = Ui.u(14) })
        faultRow.addView(faultText, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        faultRow.addView(Ui.button(a, tr("Acquitter"), Ui.Style.SECONDARY, Icon.Kind.CHECK, height = 60) {
            a.machine.acknowledge { v -> a.refusal(v) }
        })
        addView(faultRow, Ui.flp(Ui.MATCH, Ui.WRAP))
        visibility = View.GONE
    }

    private fun onPause() {
        val s = last ?: return
        if (s.state == JobState.PAUSED) {
            a.machine.resume(s.hotBlendConfirmed) { v ->
                if (!v.ok && v.has(app.toque.core.machine.SafetyPolicy.HOT_BLEND)) {
                    // le motif de la sécurité, qui ne cite une température que si c'en est une (le Smart lit 0 °C à l'arrêt)
                    val why = v.reason(app.toque.core.machine.SafetyPolicy.HOT_BLEND).orEmpty()
                    a.confirm(tr("Contenu chaud"), why + "\n\n" + tr("Reprendre le mixage ?"), tr("Reprendre"), icon = Icon.Kind.THERMO) {
                        a.machine.resume(true) { a.refusal(it) }
                    }
                } else a.refusal(v)
            }
        } else a.machine.pause { a.refusal(it) }
    }

    fun update(s: Snapshot) {
        last = s
        val st = s.state
        val showJob = s.jobActive || s.turboActive
        visibility = if (showJob || s.hasFault) View.VISIBLE else View.GONE
        faultRow.visibility = if (s.hasFault) View.VISIBLE else View.GONE
        jobRow.visibility = if (!s.hasFault && showJob) View.VISIBLE else View.GONE
        if (s.hasFault) {
            faultText.text = s.faultMessage
            return
        }
        if (!showJob) return
        if (s.turboActive) {
            label.text = "Turbo"
            state.text = tr("Relâchez pour arrêter")
            time.text = "●"
            progress.progress = 0f
            setButtons(running = false, ended = false, turbo = true)
            return
        }
        label.text = s.jobLabel
        state.text = when (st) {
            JobState.STARTING -> if (s.elapsedMs == 0L) tr("Démarrage…") else tr("Reprise…")
            JobState.RUNNING -> if (s.waitingStop) tr("Changement de sens…") else if (s.phaseCount > 1) tr("En cours · phase %d/%d", s.phaseIndex + 1, s.phaseCount) else tr("En cours")
            JobState.STOPPING -> tr("Arrêt du moteur…")
            JobState.PAUSED -> when (s.pauseReason) {
                "LID" -> tr("Pause : couvercle ouvert")
                "SAFETY" -> tr("Interrompu par sécurité")
                else -> tr("En pause")
            }
            JobState.FINISHED -> tr("Terminé")
            JobState.ABORTED -> s.endReason
            null -> ""
        }
        state.setTextColor(when (st) {
            JobState.PAUSED -> Ui.WARN
            JobState.FINISHED -> Ui.OK
            JobState.ABORTED -> Ui.DANGER
            else -> Ui.TEXT2
        })
        time.text = if (st == JobState.FINISHED) "00:00" else Ui.clock(s.remainingMs)
        progress.progress = if (s.totalMs > 0) s.elapsedMs.toFloat() / s.totalMs else 0f
        progress.color = if (s.jobTempLevel > 0) Ui.ACCENT else Ui.COOL
        Ui.chipText(speedChip).text = if (s.jobKind == "STEAM") tr("Vapeur") else tr("Vitesse %d", s.jobSpeed)
        tempChip.visibility = if (s.jobTempLevel > 0) View.VISIBLE else View.GONE
        Ui.chipText(tempChip).text = "${Mcc.celsiusForLevel(s.jobTempLevel)} °C"
        dirChip.visibility = if (s.jobReverse && s.jobKind == "MANUAL") View.VISIBLE else View.GONE
        val ended = st == JobState.FINISHED || st == JobState.ABORTED
        setButtons(running = st != JobState.PAUSED, ended = ended, turbo = false)
    }

    private fun setButtons(running: Boolean, ended: Boolean, turbo: Boolean) {
        pauseBtn.visibility = if (ended || turbo) View.GONE else View.VISIBLE
        stopBtn.visibility = if (ended) View.GONE else View.VISIBLE
        okBtn.visibility = if (ended) View.VISIBLE else View.GONE
        (pauseBtn.getChildAt(0) as Icon).set(if (running) Icon.Kind.PAUSE else Icon.Kind.PLAY)
        chips.visibility = if (turbo) View.GONE else View.VISIBLE
    }

}
