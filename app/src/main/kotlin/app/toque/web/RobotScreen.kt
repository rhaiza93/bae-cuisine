package app.toque.web

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.PowerManager
import android.view.Display
import app.toque.ToqueApp
import app.toque.ui.MainActivity
import app.toque.ui.Sounds

/** Écran du robot, pour [PhoneStart]. */
class RobotScreen(private val app: ToqueApp) : PhoneStart.Screen {
    private val power = app.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val displays = app.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager

    override fun isOn(): Boolean = power.isInteractive && displays.getDisplay(Display.DEFAULT_DISPLAY)?.state == Display.STATE_ON

    @Suppress("DEPRECATION")
    override fun wake() {
        app.log.write("web", "départ demandé par un téléphone, écran éteint : on l'allume")
        // allumé tant que la demande attend ; verrou rendu tout seul, puis MainActivity garde l'écran allumé pendant la recette
        power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE, "bae:depart").acquire(PhoneStart.VALID_MS)
        app.sounds.play(Sounds.Cue.YOUR_TURN)
    }

    override fun show() {
        if (!MainActivity.visible) app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun ask() { WebControl.onPhoneStart?.invoke() }

    override fun pause(ms: Long) = Thread.sleep(ms)
}
