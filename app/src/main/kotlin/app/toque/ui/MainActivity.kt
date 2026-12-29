package app.toque.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.CrashStreak
import app.toque.ui.screens.CookScreen
import app.toque.Sessions
import app.toque.Prefs
import app.toque.R
import app.toque.ToqueApp
import app.toque.core.cook.CookEngine
import app.toque.core.cook.StepAnalysis
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.machine.Accessory
import app.toque.core.machine.EventType
import app.toque.core.machine.JobSpec
import app.toque.core.machine.MachineEvent
import app.toque.core.machine.PauseReason
import app.toque.core.machine.RootShell
import app.toque.core.machine.SafetyPolicy
import app.toque.core.machine.Snapshot
import app.toque.core.machine.Verdict
import app.toque.core.machine.VendorReturn
import app.toque.core.update.ApkUpload
import app.toque.core.update.UploadSlot
import app.toque.machine.MachineClient
import app.toque.recipes.LidlSync
import app.toque.recipes.SyncService
import app.toque.ui.screens.RecipeScreen
import app.toque.ui.screens.RecipeSheets
import app.toque.ui.screens.HomeScreen
import app.toque.ui.screens.RecipesScreen
import app.toque.ui.screens.RobotScreen
import app.toque.ui.screens.RunScreen
import app.toque.ui.screens.SettingsScreen
import app.toque.ui.screens.WeekScreen
import app.toque.web.PhoneStart
import app.toque.update.Updater
import app.toque.web.WebControl
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Écran d'accueil du robot (lanceur) : une seule activité, des écrans empilés. */
class MainActivity : Activity() {
    lateinit var app: ToqueApp
        private set
    private lateinit var root: FrameLayout
    private lateinit var content: FrameLayout
    private lateinit var overlay: FrameLayout
    private lateinit var topBar: TopBar
    private lateinit var machineBar: MachineBar
    private lateinit var rail: Rail
    private val stack = ArrayList<Screen>()
    private val main = Handler(Looper.getMainLooper())
    private var unsubscribe: (() -> Unit)? = null
    private var unsubscribeEvents: (() -> Unit)? = null
    private var toastView: TextView? = null
    private var lastKnobMs = 0L
    private var shownAt = 0L
    private var lastPhase = ""
    private var knobLong = false
    private var knobDown = false
    private val knob by lazy {
        KnobNav({ if (overlay.visibility == View.VISIBLE) listOf<View>(overlay) else listOf<View>(content, machineBar, rail, topBar) },
            { if (overlay.visibility == View.VISIBLE) null else current?.knobStart() })
    }
    /** Appui long : arrêt du programme en cours, sinon retour. */
    private val knobHold = Runnable { onKnobHold() }
    var knobListener: ((KeyEvent) -> Unit)? = null

    val prefs: Prefs get() = app.prefs
    val machine get() = app.machine
    val codec: app.toque.core.protocol.BoardCodec get() = app.codec
    val snapshot: Snapshot get() = app.machine.snapshot

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = ToqueApp.of(this)
        val dm = resources.displayMetrics
        Ui.init(dm.widthPixels, dm.heightPixels)
        // Écran allumé seulement quand c'est utile (keepScreenOn) : sinon la veille d'Android s'applique.
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Ui.BG))

        root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)
        val column = Ui.vertical(this)
        topBar = TopBar(this)
        column.addView(topBar, Ui.lp(Ui.MATCH, Ui.u(60)))
        content = FrameLayout(this)
        column.addView(content, Ui.lp(Ui.MATCH, 0, 1f))
        machineBar = MachineBar(this)
        column.addView(machineBar, Ui.lp(Ui.MATCH, Ui.WRAP))
        rail = Rail(this)
        val frame = Ui.horizontal(this, Gravity.TOP)
        frame.addView(rail, LinearLayout.LayoutParams(Ui.u(88), Ui.MATCH))
        frame.addView(column, LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        root.addView(frame, Ui.flp())
        BowlScale.init(prefs, codec)
        WebControl.onReminder = { title, text ->
            main.post {
                cue(Sounds.Cue.TIMER)
                app.led.notice()
                if (overlay.visibility != View.VISIBLE) confirm(title, text, tr("OK"), tr("Fermer"), icon = Icon.Kind.CLOCK) {} else toast(title, Ui.WARN)
            }
        }
        WebControl.onPhoneStart = { main.post { askStart() } }
        WebControl.onUpdate = { offerUpdate() }
        KitchenTimer.onEnd = { msg ->
            cue(Sounds.Cue.TIMER)
            app.led.notice()
            confirm(msg, tr("Le temps est écoulé."), tr("OK"), tr("Fermer"), icon = Icon.Kind.TIMER) {}
        }
        overlay = FrameLayout(this)
        overlay.visibility = View.GONE
        root.addView(overlay, Ui.flp())
        setContentView(root)

        app.machine.connect()
        app.recipes.load()
        SyncService.schedule(this)
        push(HomeScreen(this))
        val crashes = app.crashes.count
        if (reopenSettings) {
            reopenSettings = false
            push(SettingsScreen(this))
        } else if (crashes >= CrashStreak.SAFE_MODE_AT && !safeModeShown) {
            // mode sans échec : la sortie de secours est proposée avant tout le reste
            safeModeShown = true
            main.postDelayed({ if (!isFinishing) showSafeMode(crashes) }, 800)
        } else if (savedInstanceState == null && !donationShown &&
            crashes == 0 && !prefs.vendorSession
        ) {
            // une fois par démarrage de l'interface : pas après un changement de langue, ni après une relance sur crash,
            // ni au retour de l'appli d'origine (stateNotNeeded : savedInstanceState est toujours null)
            main.postDelayed({ if (!isFinishing && overlay.visibility != View.VISIBLE) { donationShown = true; showDonation() } }, 800)
        }
    }

    /**
     * Mode sans échec : l'interface a planté plusieurs fois de suite. Sur ce robot sans bouton, c'est
     * la sortie de secours à l'écran : revenir à l'appli d'origine (moteur et écran d'accueil rendus),
     * sans passer par les Réglages, qui peuvent être justement l'écran qui plante.
     */
    private fun showSafeMode(crashes: Int) {
        app.log.write("interface", "mode sans échec : $crashes plantages à la suite")
        confirm(
            tr("Bae Cuisine a planté plusieurs fois"),
            tr("L'interface a planté %d fois de suite. Si elle continue, reviens à l'appli d'origine du robot : elle reprend le moteur et redevient l'écran de démarrage. Tu pourras rouvrir Bae Cuisine ensuite.", crashes),
            tr("Revenir à l'appli d'origine"), tr("Continuer"), danger = true, dismissOnScrim = false,
            // la fenêtre surgit d'elle-même : un appui destiné à l'écran d'accueil ne doit rien confirmer
            armDelayMs = ARM_DELAY_MS,
        ) { giveBackToVendor() }
    }

    /**
     * Retour définitif à l'appli d'origine (Réglages › Appli d'origine, ou mode sans échec).
     *
     * Rien n'est dit « fait » sans avoir été constaté : l'ordre et les retours en arrière sont ceux de
     * [VendorReturn] (appli d'origine installée, moteur rendu et relu, accueil rendu et relu ; au premier
     * échec, ce qui a été changé est remis et Bae reste en Machine réelle). Seulement ensuite : mode Démo,
     * plus d'ouverture au démarrage, appli d'origine ouverte.
     */
    fun giveBackToVendor() {
        toast(tr("Retour à l'appli d'origine…"))
        Thread {
            val sync = LidlSync(this, prefs, app.recipes, app.log)
            val problem = VendorReturn.run(object : VendorReturn.Robot {
                override val stockPackage get() = sync.pkg
                override fun stockInstalled() = sync.installed()
                override fun hasMotorService() = sync.components().hardwareService != null
                override fun setStockMotor(enabled: Boolean) = sync.setVendorHardware(enabled)
                override fun home() = HomeScreenSetting.current(prefs)
                override fun giveHomeBack() = HomeScreenSetting.set(this@MainActivity, prefs, false)
                override fun dropGuard() = HomeScreenSetting.dropGuard()
            })
            main.post {
                if (problem != null) {
                    app.log.write("appli d'origine", "retour refusé : $problem")
                    confirm(tr("Retour à l'appli d'origine impossible"), problem, tr("OK"), tr("Fermer")) {}
                    return@post
                }
                app.log.write("appli d'origine", "retour définitif : moteur et démarrage rendus")
                app.crashes.healthy()
                prefs.mode = Prefs.Mode.DEMO
                prefs.bootLaunch = false
                machine.reconfigure {
                    Thread {
                        val launch = sync.components().launch
                        main.post {
                            if (launch != null) startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            else toast(tr("Appli d'origine introuvable"), Ui.WARN)
                        }
                    }.start()
                }
            }
        }.start()
    }

    /** Demande de don à chaque démarrage : QR code PayPal à scanner avec le téléphone (le robot n'a pas de navigateur fiable). */
    fun showDonation() {
        val card = Ui.card(this, 28f, Ui.SURFACE2)
        card.setPadding(Ui.u(32), Ui.u(28), Ui.u(32), Ui.u(26))
        val row = Ui.horizontal(this, Gravity.CENTER_VERTICAL)
        val qr = android.widget.ImageView(this).apply {
            setImageResource(R.drawable.don_paypal_qr)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            background = Ui.round(0xFFFFFFFF.toInt(), Ui.uf(16f))
            setPadding(Ui.u(8), Ui.u(8), Ui.u(8), Ui.u(8))
            contentDescription = tr("QR code PayPal pour faire un don")
        }
        row.addView(qr, LinearLayout.LayoutParams(Ui.u(220), Ui.u(220)).apply { rightMargin = Ui.u(28) })
        val col = Ui.vertical(this)
        col.addView(Ui.text(this, tr("Tu aimes Bae best bae cuisine ?"), 26f, Ui.TEXT, Ui.MEDIUM))
        col.addView(Ui.text(this, tr("L'appli est gratuite et sans pub. Si elle te rend service, scanne le code avec ton téléphone pour faire un petit don par PayPal."), 19f, Ui.TEXT2)
            .apply { setLineSpacing(0f, 1.2f) }, Ui.lp(t = 12, b = 22))
        col.addView(Ui.button(this, tr("Plus tard"), Ui.Style.SECONDARY, null, height = 60) { closeOverlay() }, Ui.lp(Ui.WRAP, Ui.WRAP))
        row.addView(col, Ui.lp(0, Ui.WRAP, 1f))
        card.addView(row)
        showOverlay(card, 760)
    }

    /** Applique la langue choisie dans les réglages : l'interface est reconstruite, on revient aux réglages. */
    fun applyLanguage(reopen: Boolean = true) {
        I18n.select(I18n.resolve(prefs.language, Locale.getDefault().language).code)
        app.recipes.reloadDisplay()
        reopenSettings = reopen
        recreate()
    }

    /** Recette finie ou arrêtée : la suivante doit de nouveau s'afficher. */
    private fun ended(phase: String) = phase == "done" || phase == "stopped"

    override fun onStart() {
        super.onStart()
        visible = true
        unsubscribe = app.machine.onSnapshot { s ->
        BowlTemp.feed(s)
        BowlScale.feed(s)
            topBar.update(s)
            machineBar.update(s)
            val phase = WebControl.phase()
            if (phase.isNotEmpty() && (lastPhase.isEmpty() || (ended(lastPhase) && !ended(phase))) && current !is RunScreen && overlay.visibility != View.VISIBLE) push(RunScreen(this))
            if (phase != lastPhase) when (phase) {
                "add", "hand" -> cue(Sounds.Cue.YOUR_TURN)
                "done" -> cue(Sounds.Cue.DONE)
            }
            lastPhase = phase
            keepScreenOn(s.busy || (phase.isNotEmpty() && phase != "done") || s.hot)
            if (current is RunScreen && !s.hasFault) machineBar.visibility = View.GONE
            stack.lastOrNull()?.onSnapshot(s)
        }
        unsubscribeEvents = app.machine.onEvent { e -> onMachineEvent(e) }
        topBar.startClock()
        askStart()
        started = true
        offerUpdate()
    }

    override fun onResume() {
        super.onResume()
        immersive()
        prefs.returnBubble = false
        ReturnBubble.stop(this)
        // Afficher son écran une fois ne prouve pas qu'on est utilisable : le témoin du filet anti-enfermement
        // (bae-home.sh) n'est écrit qu'après ALIVE_AFTER_MS d'écran, et le compteur de plantages n'est remis à
        // zéro qu'après HEALTHY_AFTER_MS sans plantage. Une Bae qui plante à chaque écran n'y arrive jamais.
        main.removeCallbacks(aliveMark)
        main.removeCallbacks(healthyMark)
        main.postDelayed(aliveMark, CrashStreak.ALIVE_AFTER_MS)
        main.postDelayed(healthyMark, CrashStreak.HEALTHY_AFTER_MS)
        if (prefs.vendorSession) endVendorSession()
    }

    override fun onStop() {
        visible = false
        unsubscribe?.invoke()
        unsubscribeEvents?.invoke()
        topBar.stopClock()
        started = false
        main.removeCallbacks(updateWatch)
        super.onStop()
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    private var screenKeptOn = false

    /** Garde l'écran allumé pendant un programme (ou une pause), une recette en cours ou un bol chaud, pas au repos. */
    private fun keepScreenOn(on: Boolean) {
        if (on == screenKeptOn) return
        screenKeptOn = on
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    @Suppress("DEPRECATION")
    private fun immersive() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
    }

    // ------------------------------------------------------------------ navigation

    val current: Screen? get() = stack.lastOrNull()
    val depth: Int get() = stack.size

    private var openingAt = 0L
    private val opener = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Ouvre une fiche : la lecture et l'analyse se font hors de l'écran, un deuxième appui pendant ce temps est ignoré. */
    fun openRecipe(id: String) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - openingAt < 1_500) return
        openingAt = now
        val from = current
        opener.execute {
            val canon = try { app.recipes.getCanonical(id) } catch (_: Throwable) { null }
            val r = canon?.let { try { app.recipes.get(id) } catch (_: Throwable) { it } }
            if (canon != null) for (i in canon.allIngredients) Scenes.substitutes(this, i.name)
            val plan = r?.let { app.recipes.plan(it) }
            main.post {
                openingAt = 0L
                if (r == null) toast(tr("Recette introuvable"), Ui.WARN)
                else if (current === from) push(RecipeScreen(this, r, plan))
                android.util.Log.i("bae", "fiche ouverte en ${android.os.SystemClock.elapsedRealtime() - now} ms")
            }
        }
    }

    /** Pas à pas laissé pendant que le robot tourne : on retrouve le même écran, pas une copie. */
    var liveCook: CookScreen? = null

    /** Reprend une recette commencée, où on en était ([fromStart] : depuis le début). */
    fun resumeRecipe(s: Sessions.Session, fromStart: Boolean = false) {
        val running = WebControl.activeId()
        if (s.auto) {
            if (running == s.recipeId) { if (current !is RunScreen) push(RunScreen(this)); return }
            // une autre recette attendait : elle se met de côté toute seule
            if (running != null) { if (WebControl.phase() == "cooking") { toast(tr("Une autre recette cuit : mets-la de côté d'abord"), Ui.WARN); return }; WebControl.park(app) }
            if (WebControl.phase().isNotEmpty()) WebControl.control("clear")
            val at = if (fromStart) 0 else s.step
            val left = if (fromStart) 0L else s.remainingMs
            val err = WebControl.cook(s.recipeId, false, at, left, s.scale)
            // réglages importés pas encore vérifiés pour cette recette : demandés à la reprise aussi, puis retenus
            val toCheck = if (err == CookEngine.REVIEW_REFUSAL) app.recipes.get(s.recipeId)?.let { app.reviews.pending(it) }.orEmpty() else emptyList()
            when {
                err == null -> push(RunScreen(this))
                toCheck.isNotEmpty() -> RecipeSheets.reviewSettings(this, toCheck) { prints ->
                    val e2 = WebControl.cook(s.recipeId, false, at, left, s.scale, reviewed = prints)
                    when {
                        e2 == null -> push(RunScreen(this))
                        "mixage chaud" in e2 -> confirm(tr("Mixage chaud"), tr("Cette recette mixe un contenu chaud : gobelet en place, garde tes distances."), tr("D'accord"), icon = Icon.Kind.THERMO) {
                            val e3 = WebControl.cook(s.recipeId, true, at, left, s.scale, reviewed = prints)
                            if (e3 == null) push(RunScreen(this)) else toast(e3, Ui.WARN)
                        }
                        else -> toast(e2, Ui.WARN)
                    }
                }
                err == tr("Autorise le mixage chaud pour lancer cette recette.") || "mixage chaud" in err -> confirm(tr("Mixage chaud"), tr("Cette recette mixe un contenu chaud : gobelet en place, garde tes distances."), tr("D'accord"), icon = Icon.Kind.THERMO) {
                    val e2 = WebControl.cook(s.recipeId, true, at, left, s.scale)
                    if (e2 == null) push(RunScreen(this)) else toast(e2, Ui.WARN)
                }
                else -> { app.log.write("programme", "reprise refusée : $err"); cue(Sounds.Cue.REFUSED); toast(err, Ui.WARN) }
            }
            return
        }
        val live = liveCook
        if (!fromStart && live != null && live.recipeId == s.recipeId && live.working) { if (current !== live) push(live); return }
        val r = app.recipes.get(s.recipeId)
        if (r == null) { app.sessions.remove(s.recipeId); toast(tr("Recette introuvable"), Ui.WARN) }
        else push(CookScreen(this, r, if (fromStart) 0 else s.step, if (fromStart) 0L else s.remainingMs))
    }

    /** Le robot est-il libre pour autre chose ? Une recette qui attend se met de côté ; si elle tourne, on demande. */
    private fun freeRobot(then: () -> Unit) {
        val phase = WebControl.phase()
        if (WebControl.activeId() != null && phase != "cooking") {
            WebControl.park(app)?.let { toast(tr("« %s » mise de côté", it), Ui.OK) }
            then()
            return
        }
        val live = liveCook?.takeIf { it.working && current !== it }
        if (!snapshot.busy || (live == null && phase != "cooking")) { then(); return }
        val name = live?.title ?: WebControl.run()?.get("title")?.toString() ?: tr("la recette")
        confirm(tr("Mettre « %s » de côté ?", name), tr("Le robot s'arrête, puis lance ton réglage. Tu reprendras la recette où elle en est."), tr("Mettre de côté et lancer"), icon = Icon.Kind.CLOCK) {
            if (live != null) live.setAside() else WebControl.park(app)
            var tries = 0
            val wait = object : Runnable {
                override fun run() {
                    if (!snapshot.busy) { machine.clearFinished(); main.postDelayed({ then() }, 300) } else if (++tries < 40) main.postDelayed(this, 200) else toast(tr("Le robot ne s'est pas arrêté : réessaie"), Ui.WARN)
                }
            }
            main.postDelayed(wait, 600)
        }
    }

    fun push(s: Screen) {
        app.log.write("écran", s.title)
        hideKeyboard()
        stack.lastOrNull()?.onHide()
        stack += s
        show(s)
    }

    /** Remplace l'écran courant (pas de retour vers lui). */
    fun replace(s: Screen) {
        hideKeyboard()
        stack.removeLastOrNull()?.onHide()
        stack += s
        show(s)
    }

    fun back() {
        if (stack.size <= 1) return
        val top = stack.last()
        if (!top.canLeave()) return
        hideKeyboard()
        top.onHide()
        stack.removeAt(stack.size - 1)
        show(stack.last())
    }

    fun home() {
        hideKeyboard()
        while (stack.size > 1) stack.removeAt(stack.size - 1).onHide()
        show(stack.first())
    }

    /** Onglet de la barre de gauche : l'écran demandé, posé sur l'accueil. */
    fun openTab(key: String) {
        if (current?.canLeave() == false) return
        val t0 = android.os.SystemClock.elapsedRealtime()
        // un seul affichage : l'accueil n'est pas redessiné au passage
        if (key == "accueil") home() else if (stack.size > 1) { hideKeyboard(); while (stack.size > 1) stack.removeAt(stack.size - 1).onHide() }
        when (key) {
            "recettes" -> push(recipesTab ?: RecipesScreen(this).also { recipesTab = it })
            "robot" -> push(robotTab ?: RobotScreen(this).also { robotTab = it })
            "semaine" -> push(weekTab ?: WeekScreen(this).also { weekTab = it })
            "reglages" -> push(SettingsScreen(this))
        }
        android.util.Log.i("bae", "onglet $key en ${android.os.SystemClock.elapsedRealtime() - t0} ms")
    }

    // gardés entre deux visites : construits une fois
    private var recipesTab: RecipesScreen? = null
    private var robotTab: RobotScreen? = null
    private var weekTab: WeekScreen? = null

    private fun show(s: Screen) {
        rail.visibility = if (s.wide) View.GONE else View.VISIBLE
        rail.select(s.tab)
        knob.clear()
        shownAt = System.currentTimeMillis()
        content.removeAllViews()
        val v = s.view
        (v.parent as? FrameLayout)?.removeView(v)
        content.addView(v, Ui.flp())
        topBar.setTitle(s.title, stack.size > 1)
        s.onShow()
        s.onSnapshot(snapshot)
    }

    fun refreshTitle() {
        current?.let { topBar.setTitle(it.title, stack.size > 1) }
    }

    override fun onBackPressed() {
        if (overlay.visibility == View.VISIBLE) {
            closeOverlay()
            return
        }
        back()
    }

    // ------------------------------------------------------------------ bouton rotatif

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        WebControl.phoneStart?.touched()
        knobListener?.let { l ->
            if (event.action == KeyEvent.ACTION_DOWN) l(event)
            return true
        }
        val k = event.keyCode
        // bouton du Monsieur Cuisine Connect : F6 à droite, F7 à gauche, F5 à l'appui (relevé sur le robot)
        val own = k == KeyEvent.KEYCODE_F5 || k == KeyEvent.KEYCODE_F6 || k == KeyEvent.KEYCODE_F7
        if (!own && currentFocus is android.widget.EditText) return super.dispatchKeyEvent(event)
        val left = prefs.knobLeft.let { if (it >= 0) it == k else k == KeyEvent.KEYCODE_F7 || k == KeyEvent.KEYCODE_DPAD_LEFT }
        val right = prefs.knobRight.let { if (it >= 0) it == k else k == KeyEvent.KEYCODE_F6 || k == KeyEvent.KEYCODE_DPAD_RIGHT }
        val press = prefs.knobPress.let {
            if (it >= 0) it == k else k == KeyEvent.KEYCODE_F5 || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER
        }
        if ((left || right || press) && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) app.led.touch()
        if (left || right) {
            if (event.action == KeyEvent.ACTION_DOWN) knobTurn(if (right) 1 else -1)
            return true
        }
        if (press) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                knobDown = true
                knobLong = false
                main.removeCallbacks(knobHold)
                main.postDelayed(knobHold, 800)
            } else if (event.action == KeyEvent.ACTION_UP) {
                main.removeCallbacks(knobHold)
                val ok = knobDown && !knobLong && !event.isCanceled
                knobDown = false
                if (ok) knobPress()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun onKnobHold() {
        if (!knobDown) return
        knobLong = true
        when {
            snapshot.busy -> machine.stop()
            overlay.visibility == View.VISIBLE -> closeOverlay()
            else -> back()
        }
    }

    private fun knobTurn(delta: Int) {
        cue(Sounds.Cue.NOTCH)
        currentFocus?.let { if (it is android.widget.EditText) { hideKeyboard(); it.clearFocus() } }
        if (overlay.visibility != View.VISIBLE && current?.onKnob(delta) == true) return
        knob.rotate(delta)
    }

    private fun knobPress() {
        // un double appui ne doit pas valider un bouton de l'écran qui vient d'apparaître
        if (System.currentTimeMillis() - shownAt < 500) return
        cue(Sounds.Cue.TAP)
        if (knob.press()) return
        if (overlay.visibility != View.VISIBLE && current?.onKnobPress() == true) return
        knob.focusFirst()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        WebControl.phoneStart?.touched()
        if (ev.action == MotionEvent.ACTION_DOWN) {
            knob.clear()
            cue(Sounds.Cue.TAP)
        }
        return super.dispatchTouchEvent(ev)
    }

    private val aliveMark = Runnable { HomeScreenSetting.markAlive(this) }
    private val healthyMark = Runnable { app.crashes.healthy() }

    override fun onPause() {
        knobDown = false
        main.removeCallbacks(knobHold)
        main.removeCallbacks(aliveMark)
        main.removeCallbacks(healthyMark)
        super.onPause()
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_SCROLL) {
            // Encodeur rotatif (AXIS_SCROLL) ou molette (AXIS_VSCROLL)
            val v = event.getAxisValue(AXIS_SCROLL).let { if (it == 0f) -event.getAxisValue(MotionEvent.AXIS_VSCROLL) else it }
            val now = System.currentTimeMillis()
            if (v != 0f && now - lastKnobMs > 40) {
                lastKnobMs = now
                knobTurn(if (v > 0) 1 else -1)
                return true
            }
        }
        return super.dispatchGenericMotionEvent(event)
    }

    // ------------------------------------------------------------------ évènements machine

    private fun onMachineEvent(e: MachineEvent) {
        current?.onEvent(e)
        when (e.type) {
            EventType.JOB_STARTED -> cue(Sounds.Cue.START)
            EventType.JOB_FINISHED -> if (WebControl.phase().isEmpty()) cue(Sounds.Cue.DONE)
            EventType.FAULT -> { cue(Sounds.Cue.ALARM); toast(e.message, Ui.DANGER) }
            EventType.LID_OPENED -> if (snapshot.busy || snapshot.state != null) toast(tr("Couvercle ouvert : pause"), Ui.WARN)
            EventType.JOB_PAUSED -> { cue(Sounds.Cue.PAUSE); if (e.message != PauseReason.USER.label) toast(e.message, Ui.WARN) }
            EventType.TURBO_END -> toast(e.message, Ui.TEXT2)
            else -> Unit
        }
    }

    fun cue(c: Sounds.Cue) = app.sounds.play(c)

    // ------------------------------------------------------------------ dialogues et messages

    /** Bouton Veille de la barre de gauche : écran éteint tout de suite, refusé pendant une cuisson ou une recette. */
    fun sleepScreen() {
        val phase = WebControl.phase()
        if (snapshot.busy || (phase.isNotEmpty() && phase != "done")) {
            toast(tr("Cuisson en cours : pas de mise en veille"), Ui.WARN)
            return
        }
        Thread({
            if (!RootShell.run("input keyevent 26").ok) main.post { toast(tr("Mise en veille impossible (accès root refusé)"), Ui.WARN) }
        }, "bae-veille").start()
    }

    fun toast(message: String, color: Int = Ui.TEXT) {
        toastView?.let { root.removeView(it) }
        // un refus ou une alerte se voit de loin : fond plein, plus gros, en haut de l'écran
        val strong = color == Ui.WARN || color == Ui.DANGER
        val t = Ui.text(this, message, if (strong) 23f else 19f, if (strong) Ui.BG else color, Ui.MEDIUM)
        t.setPadding(Ui.u(28), Ui.u(if (strong) 20 else 14), Ui.u(28), Ui.u(if (strong) 20 else 14))
        t.background = if (strong) Ui.round(color, 24f) else Ui.round(Ui.SURFACE3, 40f, Ui.STROKE, 1f)
        t.gravity = Gravity.CENTER
        t.maxWidth = Ui.u(820)
        val lp = Ui.flp(Ui.WRAP, Ui.WRAP, (if (strong) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL)
        if (strong) lp.topMargin = Ui.u(80) else lp.bottomMargin = Ui.u(110)
        root.addView(t, lp)
        toastView = t
        t.alpha = 0f
        t.animate().alpha(1f).setDuration(150).start()
        main.postDelayed({
            if (toastView === t) {
                t.animate().alpha(0f).setDuration(200).withEndAction { root.removeView(t); if (toastView === t) toastView = null }.start()
            }
        }, if (strong) 4_500 else 3_200)
    }

    fun refusal(v: Verdict) {
        if (!v.ok) {
            cue(Sounds.Cue.REFUSED)
            app.led.refused()
            toast(v.message, Ui.WARN)
        }
    }

    /** Affiche une carte modale au centre de l'écran. */
    fun showOverlay(card: View, width: Int = 640, dismissOnScrim: Boolean = true) {
        hideKeyboard()
        knob.clear()
        shownAt = System.currentTimeMillis()
        overlayClosed.also { overlayClosed = null }?.invoke()
        overlay.removeAllViews()
        overlay.setBackgroundColor(Ui.SCRIM)
        overlay.isClickable = true
        overlay.setOnClickListener { if (dismissOnScrim) closeOverlay() }
        card.isClickable = true
        overlay.addView(card, Ui.flp(Ui.u(width), Ui.WRAP, Gravity.CENTER))
        overlay.visibility = View.VISIBLE
        overlay.alpha = 0f
        overlay.animate().alpha(1f).setDuration(120).start()
    }

    fun closeOverlay() {
        if (snapshot.turboActive) machine.turboUp()
        knob.clear()
        overlay.visibility = View.GONE
        overlayClosed.also { overlayClosed = null }?.invoke()
        overlay.removeAllViews()
    }

    private var asked: PhoneStart.Pending? = null
    private var overlayClosed: (() -> Unit)? = null

    /** Départ demandé par un téléphone alors que l'écran était éteint : rien ne part sans « Démarrer », ici. */
    private fun askStart() {
        val gate = WebControl.phoneStart ?: return
        val p = gate.pending() ?: return
        if (!visible || p === asked) return
        confirm(tr("Départ demandé par un téléphone"), WebControl.describeStart(p) + "\n\n" + tr("Vérifie que personne n'a les mains dans le bol, puis touche Démarrer."),
            tr("Démarrer"), icon = Icon.Kind.WARNING) { gate.accept(p)?.let { toast(it, Ui.WARN) } }
        asked = p
        // fermé sans « Démarrer » (Annuler, à côté, retour, autre fenêtre) : demande abandonnée. Après onYes, d'où le post.
        overlayClosed = { main.post { gate.cancel(p) }; if (asked === p) asked = null }
        main.postDelayed({ if (asked === p) { closeOverlay(); toast(tr("Départ annulé : pas de réponse."), Ui.WARN) } }, PhoneStart.VALID_MS)
    }

    /**
     * Dialogue de confirmation ; [onNo] : bouton [no] touché ; [dismissOnScrim] faux : seuls les boutons le ferment ;
     * [armDelayMs] : les boutons ignorent les touchers pendant ce délai après l'affichage (un appui destiné à l'écran
     * d'en dessous, au moment où la fenêtre apparaît d'elle-même, ne doit rien confirmer).
     */
    fun confirm(title: String, message: String, yes: String, no: String = tr("Annuler"),
                danger: Boolean = false, icon: Icon.Kind = Icon.Kind.WARNING, onNo: (() -> Unit)? = null,
                dismissOnScrim: Boolean = true, armDelayMs: Long = 0, onYes: () -> Unit): View {
        val shownAt = SystemClock.uptimeMillis()
        val armed = { SystemClock.uptimeMillis() - shownAt >= armDelayMs }
        val card = Ui.card(this, 28f, Ui.SURFACE2)
        card.setPadding(Ui.u(32), Ui.u(28), Ui.u(32), Ui.u(26))
        val head = Ui.horizontal(this)
        head.addView(Icon(this, icon, if (danger) Ui.DANGER else Ui.ACCENT), LinearLayout.LayoutParams(Ui.u(34), Ui.u(34)).apply { rightMargin = Ui.u(14) })
        head.addView(Ui.text(this, title, 26f, Ui.TEXT, Ui.MEDIUM))
        card.addView(head)
        card.addView(Ui.text(this, message, 19f, Ui.TEXT2).apply { setLineSpacing(0f, 1.2f) }, Ui.lp(t = 16, b = 26))
        val row = Ui.horizontal(this, Gravity.END or Gravity.CENTER_VERTICAL)
        row.addView(Ui.button(this, no, Ui.Style.GHOST, height = 60) { if (armed()) { closeOverlay(); onNo?.invoke() } })
        row.addView(Ui.spacer(this, w = 14))
        row.addView(Ui.button(this, yes, if (danger) Ui.Style.DANGER else Ui.Style.PRIMARY, height = 60) {
            if (armed()) {
                closeOverlay()
                onYes()
            }
        })
        card.addView(row)
        showOverlay(card, 680, dismissOnScrim)
        return card
    }

    // ------------------------------------------------------------------ mise à jour envoyée depuis le PC

    /** Fenêtre de l'envoi affiché (null : aucune) ; elle n'est montrée que sur l'écran du robot, jamais confirmable à distance. */
    private var updateCard: View? = null
    private var updateCardId = ""
    private var started = false
    private val updateWatch = Runnable { offerUpdate() }

    private fun updateCardShown() = updateCard != null && overlay.visibility == View.VISIBLE && overlay.getChildAt(0) === updateCard

    /** Programme en cours (moteur, ou recette pilotée pas finie) : pas de mise à jour, comme SettingsScreen.installUpdate. */
    private fun programRunning(): Boolean = snapshot.busy || WebControl.phase().let { it.isNotEmpty() && it != "done" && it != "stopped" }

    /**
     * Montre l'envoi en attente par-dessus n'importe quel écran, dès que l'écran est libre (pas d'autre fenêtre,
     * pas de programme) ; vérifie chaque seconde tant qu'un envoi attend (expiration, fenêtre fermée par le bouton rotatif).
     */
    private fun offerUpdate() {
        main.removeCallbacks(updateWatch)
        val p = WebControl.pendingUpdate()
        if (p == null) {
            if (updateCardShown()) {
                closeOverlay()
                toast(tr("Mise à jour oubliée : pas de confirmation à temps."), Ui.WARN)
            }
            updateCard = null
            return
        }
        if (!started) return
        if (!(updateCardShown() && updateCardId == p.id) && overlay.visibility != View.VISIBLE && !programRunning()) {
            cue(Sounds.Cue.TIMER)
            app.led.notice()
            updateCardId = p.id
            updateCard = confirm(
                tr("Mise à jour reçue"),
                tr("Version installée : %s (%d)", p.installed.versionName, p.installed.versionCode) + "\n" +
                    tr("Nouvelle version : %s (%d)", p.candidate.versionName, p.candidate.versionCode) + "\n" +
                    tr("Taille : %s Mo", String.format(Locale.getDefault(), "%.1f", p.size / 1048576.0)) + "\n" +
                    tr("SHA-256 : %s…", ApkUpload.shortSha(p.sha256)) + "\n" +
                    tr("Envoyée par : %s", p.device) + "\n\n" +
                    tr("Même clé de signature que l'appli installée. Bae Cuisine va s'installer puis redémarrer (environ une minute) ; " +
                        "le moteur reste arrêté. Sans réponse, l'envoi est oublié au bout de %d min.", (ApkUpload.EXPIRY_MS / 60_000).toInt()),
                tr("Installer"), tr("Refuser"), icon = Icon.Kind.SYNC, dismissOnScrim = false, armDelayMs = ARM_DELAY_MS,
                onNo = {
                    WebControl.refuseUpdate(p.id)
                    app.log.write("maj", "mise à jour ${p.candidate.versionName} refusée sur l'écran du robot")
                },
            ) { installUpload(p) }
        }
        main.postDelayed(updateWatch, 1000)
    }

    /** « Installer » touché : même chemin que SettingsScreen.installUpdate (moteur suspendu, Updater.install). */
    private fun installUpload(p: UploadSlot.Pending) {
        if (programRunning()) {
            toast(tr("Arrêtez d'abord le programme en cours"), Ui.WARN)
            offerUpdate()   // la fenêtre revient à la fin du programme (si l'envoi n'a pas expiré)
            return
        }
        val ok = WebControl.confirmUpdate(p.id)
        if (ok == null) {
            toast(tr("Cette mise à jour n'attend plus : renvoie-la depuis le PC."), Ui.WARN)
            return
        }
        app.log.write("maj", "mise à jour ${p.candidate.versionName} acceptée sur l'écran du robot (SHA-256 ${p.sha256.take(16)}…)")
        machine.suspendPort { v ->
            if (!v.ok) {
                // délai dépassé : la suspension peut encore arriver plus tard au service ; on la défait aussitôt
                if (v.has(MachineClient.TIMEOUT)) machine.resumePort()
                refusal(v); WebControl.updateFailed(p.id, v.message); return@suspendPort
            }
            toast(tr("Installation de la version %s… Bae Cuisine va redémarrer.", p.candidate.versionName))
            Updater.onInstallError = { msg -> uploadFailed(p.id, msg) }
            Thread {
                try {
                    Updater(this).install(ok.file)
                } catch (e: Updater.Failure) {
                    main.post { uploadFailed(p.id, e.message ?: tr("Erreur"), e.keepPortSuspended) }
                } catch (e: Exception) {
                    app.log.crash("maj", e)
                    main.post { uploadFailed(p.id, tr("Erreur inattendue : %s", e.message)) }
                }
            }.start()
        }
    }

    /** [keepPortSuspended] : pm tourne peut-être encore (Updater.Failure) ; le moteur reste suspendu jusqu'au redémarrage. */
    private fun uploadFailed(id: String, message: String, keepPortSuspended: Boolean = false) {
        if (!keepPortSuspended) machine.resumePort()
        WebControl.updateFailed(id, message)
        toast(message, Ui.WARN)
    }

    /**
     * Démarre un programme ; si le contenu est chaud, demande d'abord la confirmation
     * de mixage (comme l'appli d'origine, mais avant tout mouvement).
     */
    fun startJob(spec: JobSpec, onHotConfirmed: () -> Unit = {}, done: (Verdict) -> Unit = {}) = freeRobot { launchJob(spec, onHotConfirmed, done) }

    private fun launchJob(spec: JobSpec, onHotConfirmed: () -> Unit, done: (Verdict) -> Unit) {
        machine.start(spec) { v ->
            if (!v.ok && v.has(SafetyPolicy.HOT_BLEND) && v.violations.size == 1) {
                confirm(
                    tr("Contenu chaud"),
                    tr("Le bol est à %d °C. Mixer chaud peut provoquer des projections.\n\n" +
                        "Vérifiez que le couvercle est verrouillé, que le gobelet est en place et que le bol n'est pas trop rempli.", snapshot.actualTempC) +
                        if (prefs.hotRamp) " " + tr("La vitesse montera progressivement.") else "",
                    tr("Mixer quand même"), icon = Icon.Kind.THERMO,
                ) {
                    onHotConfirmed()
                    machine.start(spec.copy(hotBlendConfirmed = true)) { v2 -> refusal(v2); done(v2) }
                }
            } else {
                refusal(v)
                done(v)
            }
        }
    }

    /**
     * Appui Turbo, avec la même porte de sortie que [startJob] : sur une base dont la température n'est pas
     * exploitable, le Turbo n'est plus refusé sec mais **confirmable** (cf. `SafetyPolicy`), et sans cette
     * offre le bouton n'aurait affiché qu'un refus sans issue. Une température *mesurée* chaude donne,
     * elle, un `turbo_hot` que rien n'ouvre : le refus s'affiche alors tel quel.
     *
     * « Turbo quand même » ne lance **rien** (relecture du 29/12) : le doigt a quitté le bouton pour toucher
     * la question, et un Turbo parti à ce moment ne s'arrêterait plus en relâchant. L'accord vaut pour le
     * prochain appui maintenu, et lui seul ([turboConsent]).
     */
    /** Accord « Turbo quand même » en attente du prochain appui maintenu (cf. [turboPress]). */
    private val turboConsent = HoldConsent { SystemClock.elapsedRealtime() }

    fun turboPress(accessory: Accessory, done: (Verdict) -> Unit = {}) {
        machine.turboDown(accessory, turboConsent.take()) { v ->
            if (!v.ok && v.has(SafetyPolicy.HOT_BLEND) && v.violations.size == 1) {
                confirm(
                    tr("Contenu peut-être chaud"),
                    v.violations.first().message + "\n\n" +
                        tr("Le Turbo lance la lame à fond : sur un contenu chaud il peut provoquer des projections. " +
                            "Vérifiez que le couvercle est verrouillé et que le gobelet est en place."),
                    tr("Turbo quand même"), icon = Icon.Kind.THERMO,
                ) {
                    turboConsent.give()
                    toast(tr("Accord noté : maintiens de nouveau Turbo pour le lancer."), Ui.TEXT2)
                    done(v)
                }
            } else {
                refusal(v)
                done(v)
            }
        }
    }

    fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        currentFocus?.let { imm.hideSoftInputFromWindow(it.windowToken, 0) }
    }

    // ------------------------------------------------------------------ appli d'origine

    /** Retour depuis l'appli d'origine : on la coupe du moteur, on reprend la main, on importe. */
    private fun endVendorSession() {
        prefs.vendorSession = false
        toast(tr("Reprise de la main sur le robot…"))
        Thread {
            val sync = LidlSync(this, prefs, app.recipes, app.log)
            sync.forceStop()
            sync.setVendorHardware(false)
            main.post { machine.resumePort() }
            val r = sync.importNow()
            main.post { toast(r.message, if (r.ok) Ui.OK else Ui.WARN) }
        }.start()
    }

    fun openVendorApp() {
        if (snapshot.busy) {
            toast(tr("Arrêtez d'abord le programme en cours"), Ui.WARN)
            return
        }
        confirm(
            tr("Ouvrir l'appli d'origine"),
            tr("Bae Cuisine libère le moteur et lance l'appli Monsieur Cuisine d'origine, qui se synchronise avec les serveurs Lidl comme d'habitude.\n\n" +
                "Revenez ensuite à Bae Cuisine avec le bouton « Retour à Bae Cuisine » affiché par-dessus (vous pouvez le déplacer) : les recettes seront importées automatiquement."),
            tr("Ouvrir"), icon = Icon.Kind.SYNC,
        ) {
            machine.suspendPort { v ->
                if (!v.ok) { if (v.has(MachineClient.TIMEOUT)) machine.resumePort(); refusal(v); return@suspendPort }
                Thread {
                    // Sans bouton de retour, impossible de revenir à Toque : on n'ouvre pas.
                    if (!ReturnBubble.ensurePermission(this)) {
                        main.post {
                            toast(tr("Impossible d'afficher le bouton « Retour à Bae Cuisine » (root ?) : ouverture annulée"), Ui.WARN)
                            machine.resumePort()
                        }
                        return@Thread
                    }
                    val sync = LidlSync(this, prefs, app.recipes, app.log)
                    val enabled = sync.setVendorHardware(true)
                    val launch = sync.components().launch
                    main.post {
                        if (!enabled || launch == null) {
                            toast(tr("Appli d'origine indisponible (root ?)"), Ui.WARN)
                            machine.resumePort()
                        } else {
                            prefs.vendorSession = true
                            prefs.returnBubble = true
                            ReturnBubble.start(this)
                            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }
                }.start()
            }
        }
    }

    /** Paramètres Android (accès caché), avec le bouton « Retour à Toque » pour en revenir. */
    fun openAndroidSettings(action: String = android.provider.Settings.ACTION_SETTINGS) {
        Thread {
            val ok = ReturnBubble.ensurePermission(this)
            main.post {
                if (!ok) {
                    toast(tr("Impossible d'afficher le bouton « Retour à Bae Cuisine » (root ?) : ouverture annulée"), Ui.WARN)
                    return@post
                }
                prefs.returnBubble = true
                ReturnBubble.start(this)
                try {
                    startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {
                    prefs.returnBubble = false
                    ReturnBubble.stop(this)
                }
            }
        }.start()
    }

    companion object {
        /** Bae est affiché (lu par le serveur de l'appli téléphone). */
        @Volatile var visible = false
            private set
        private var reopenSettings = false
        /** Popup de don déjà montrée dans ce processus (l'Activity peut être recréée plusieurs fois). */
        private var donationShown = false
        /** Mode sans échec déjà proposé dans ce processus : une seule fois, même si l'Activity est recréée. */
        private var safeModeShown = false

        /** Fenêtre de mise à jour : touchers ignorés pendant ce délai après son apparition. */
        private const val ARM_DELAY_MS = 700L

        /** MotionEvent.AXIS_SCROLL (API 26), valeur fixe pour Android 6. */
        private const val AXIS_SCROLL = 26
        /** Heure affichée ; le fuseau peut changer en cours de route (réglage automatique). */
        fun now(): String = SimpleDateFormat("HH:mm", I18n.locale).apply { timeZone = java.util.TimeZone.getDefault() }.format(Date())
    }
}
