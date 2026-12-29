package app.toque

import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import app.toque.core.machine.JobState
import app.toque.core.machine.LedLogic
import app.toque.core.machine.LedMode
import app.toque.core.machine.Limits
import app.toque.core.machine.Rgb
import app.toque.core.machine.Snapshot
import app.toque.web.WebControl
import java.io.OutputStream

/**
 * Anneau lumineux du robot (autour du bouton) : rouge, vert, bleu dans /sys/class/leds. Écrit par une commande root
 * gardée ouverte. Purement décoratif : une erreur l'éteint sans jamais gêner la cuisson.
 */
class LedRing(private val app: ToqueApp) {
    private val thread = HandlerThread("toque-led", android.os.Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
    private val h = Handler(thread.looper)
    @Volatile private var snapshot = Snapshot()
    @Volatile private var doneAt = 0L
    @Volatile private var touchAt = 0L
    @Volatile private var refusedAt = 0L
    @Volatile private var phoneAt = 0L
    private var lastState: JobState? = null
    private var process: Process? = null
    private var out: OutputStream? = null
    private var shown: Rgb? = null
    private var failures = 0
    private var ratio: Double? = null

    private val tick = object : Runnable {
        override fun run() {
            val wait = try { step() } catch (_: Throwable) { close(); 2_000L }
            if (failures < 5) h.postDelayed(this, wait)
        }
    }

    fun start() {
        // écran éteint ou rallumé : l'anneau suit tout de suite, sans attendre l'image suivante
        try {
            val f = android.content.IntentFilter().apply { addAction(android.content.Intent.ACTION_SCREEN_OFF); addAction(android.content.Intent.ACTION_SCREEN_ON) }
            app.registerReceiver(object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, i: android.content.Intent) = wake()
            }, f)
        } catch (_: Throwable) {}
        app.machine.onSnapshot { s ->
            if (s.state == JobState.FINISHED && lastState != JobState.FINISHED) doneAt = SystemClock.elapsedRealtime()
            if (s.running) doneAt = 0L
            lastState = s.state
            snapshot = s
        }
        h.post(tick)
    }

    /** Petit éclat quand on tourne le bouton ou qu'on appuie dessus. */
    fun touch() {
        touchAt = SystemClock.elapsedRealtime()
        h.removeCallbacks(tick)
        h.post(tick)
    }

    /** Thème du repos changé dans les réglages : l'anneau le montre tout de suite. */
    fun refresh() = wake()

    /** Minuteur terminé : même lumière que « c'est prêt », une minute. */
    fun notice() {
        doneAt = SystemClock.elapsedRealtime()
        h.removeCallbacks(tick)
        h.post(tick)
    }

    /** Réglage refusé : trois éclats rouges. */
    fun refused() { refusedAt = SystemClock.elapsedRealtime(); wake() }

    /** Commande arrivée d'un téléphone : quatre éclats bleu clair, on sait d'où ça vient. */
    fun phone() { phoneAt = SystemClock.elapsedRealtime(); wake() }

    private fun wake() {
        h.removeCallbacks(tick)
        h.post(tick)
    }

    /** Écran allumé ? En cas de doute, oui : l'anneau garde alors sa lumière habituelle. */
    private fun screenOn(): Boolean = try {
        (app.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager).isInteractive
    } catch (_: Throwable) { true }

    /** Part du poids demandé déjà versée (null : pas de pesée en cours). */
    private fun weighed(): Double? {
        val add = (WebControl.run()?.get("add") as? Map<*, *>) ?: return null
        val grams = (add["grams"] as? Number)?.toInt() ?: 0
        val from = (add["startWeight"] as? Number)?.toInt() ?: return null
        return if (grams <= 0) null else (snapshot.weightG - from).toDouble() / grams
    }

    /** Renvoie l'attente avant la prochaine image. */
    private fun step(): Long {
        val now = SystemClock.elapsedRealtime()
        val phase = try { WebControl.phase() } catch (_: Throwable) { "" }
        val mode = if (!app.prefs.ledRing) LedMode.OFF
        else {
            fun since(at: Long) = if (at > 0) now - at else -1
            ratio = if (phase == "add") try { weighed() } catch (_: Throwable) { null } else null
            LedLogic.asleep(LedLogic.mode(snapshot, phase, since(doneAt), since(touchAt), since(refusedAt), since(phoneAt), ratio != null), screenOn(),
                snapshot.hasSample && snapshot.actualTempC >= Limits.HOT_C)
        }
        val theme = app.prefs.ringTheme
        show(LedLogic.color(mode, snapshot.actualTempC, now, ratio ?: 0.0, snapshot.hot, theme, app.prefs.ringLeds.resolve(app.boardModel)))
        return if (mode == LedMode.TOUCH) 120L
        else if (mode == LedMode.IDLE && !LedLogic.stillIdle(theme)) 150L
        else if (LedLogic.still(mode)) 700L else 100L
    }

    private fun show(c: Rgb) {
        if (c == shown) return
        val o = out ?: open() ?: return
        o.write(LedLogic.shellLine(c, L).toByteArray())
        o.flush()
        shown = c
        failures = 0
    }

    private fun open(): OutputStream? = try {
        val p = ProcessBuilder("su", "-c", "sh").redirectErrorStream(true).start()
        // les messages éventuels sont jetés, sinon la commande se bloquerait
        Thread({ try { val b = ByteArray(512); while (p.inputStream.read(b) >= 0) { /* rien */ } } catch (_: Throwable) {} }, "toque-led-sortie")
            .apply { isDaemon = true }.start()
        process = p
        out = p.outputStream
        out
    } catch (e: Throwable) {
        failures++
        app.log.write("anneau", "indisponible : ${e.message}")
        null
    }

    private fun close() {
        failures++
        try { out?.close() } catch (_: Throwable) {}
        process?.destroy()
        process = null
        out = null
        shown = null
    }

    private companion object {
        const val L = "/sys/class/leds"
    }
}
