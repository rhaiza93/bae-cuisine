package app.toque.ui

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.toque.core.i18n.tr

/** Minuteur de cuisine du robot (indépendant de la cuisson) : continue quand on change d'écran. */
object KitchenTimer {
    private val main = Handler(Looper.getMainLooper())
    private var endAt = 0L
    private var minutes = 0
    var onEnd: ((String) -> Unit)? = null
    private val fire = Runnable {
        endAt = 0L
        onEnd?.invoke(tr("Minuteur %s terminé", Parts.minutes(minutes)))
    }

    val running: Boolean get() = endAt > 0L

    fun remainingMs(): Long = if (endAt == 0L) 0L else (endAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L)

    fun start(min: Int) {
        cancel()
        minutes = min
        endAt = SystemClock.elapsedRealtime() + min * 60_000L
        main.postDelayed(fire, min * 60_000L)
    }

    fun cancel() {
        main.removeCallbacks(fire)
        endAt = 0L
    }
}
