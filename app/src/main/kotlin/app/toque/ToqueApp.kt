package app.toque

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Process
import app.toque.core.i18n.I18n
import app.toque.machine.MachineClient
import app.toque.recipes.RecipeRepo
import app.toque.ui.MainActivity
import app.toque.web.WebControl
import java.util.Locale

class ToqueApp : Application() {
    lateinit var prefs: Prefs
        private set
    lateinit var log: Logbook
        private set
    val machine: MachineClient by lazy { MachineClient(this) }
    val recipes: RecipeRepo by lazy { RecipeRepo(this, prefs) }
    /** Recettes commencées, à reprendre. */
    val sessions: Sessions by lazy { Sessions(prefs) }
    val led: LedRing by lazy { LedRing(this) }
    val sounds: app.toque.ui.Sounds by lazy { app.toque.ui.Sounds(this, prefs) }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        log = Logbook(this)
        LanguageFiles.install(this, log)
        I18n.select(I18n.resolve(prefs.language, Locale.getDefault().language).code)
        if (!isMainProcess()) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                log.crash("interface", error)
                val now = System.currentTimeMillis()
                val recent = now - prefs.lastCrashMs < 10_000
                prefs.lastCrashMs = now
                if (recent) throw error // évite une boucle de relances
                // Relance discrète de l'interface ; le processus machine, lui, continue.
                val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val pi = PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_ONE_SHOT)
                (getSystemService(Context.ALARM_SERVICE) as AlarmManager).set(AlarmManager.RTC, System.currentTimeMillis() + 800, pi)
                Process.killProcess(Process.myPid())
                System.exit(10)
            } catch (_: Throwable) {
                previous?.uncaughtException(thread, error)
            }
        }
        log.write("interface", "démarrage")
        try { Tls.install(this) } catch (e: Throwable) { log.write("réseau", "certificats : $e") }
        TimeSync.start(this, prefs, log)
        // serveur de l'appli téléphone (Réglages › Appli téléphone) : une erreur ne doit jamais empêcher l'interface de démarrer
        try { WebControl.apply(this) } catch (e: Throwable) { log.error("web", "démarrage impossible : $e") }
        app.toque.recipes.VendorGuard.start(this)
        try { led.start() } catch (e: Throwable) { log.write("anneau", "$e") }
        // photos des recettes Bae gardées sur le robot : 1 min après le démarrage, en priorité minimale, une seule
        // fois (rien à faire ensuite tant que le catalogue ne change pas) ; sans réseau, abandon après 5 échecs
        Thread({
            try {
                Thread.sleep(60_000)
                app.toque.recipes.OnlineSync(this, prefs, recipes, log).baePhotos()
            } catch (e: Throwable) {
                log.write("synchro", "photos Bae : $e")
            }
        }, "toque-photos").apply { priority = Thread.MIN_PRIORITY; isDaemon = true }.start()
    }

    private fun isMainProcess(): Boolean {
        val pid = Process.myPid()
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val name = am.runningAppProcesses?.firstOrNull { it.pid == pid }?.processName ?: return true
        return name == packageName
    }

    companion object {
        fun of(c: Context): ToqueApp = c.applicationContext as ToqueApp
    }
}
