package app.toque.recipes

import android.app.AlarmManager
import android.app.IntentService
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import app.toque.Logbook
import app.toque.Prefs
import app.toque.TimeSync
import app.toque.ToqueApp
import app.toque.core.cook.CookEngine
import app.toque.core.Startup
import app.toque.core.recipes.SyncClock
import app.toque.machine.MachineService
import app.toque.startForegroundServiceSafely
import app.toque.ui.MainActivity
import app.toque.web.WebControl
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Calendar

/** Synchro nocturne des recettes (03 h 30) depuis monsieur-cuisine.com. */
@Suppress("DEPRECATION")
class SyncService : IntentService("toque-synchro") {
    override fun onHandleIntent(intent: Intent?) {
        // Sur le Connect il n'y a rien à redéposer : un IntentService qui se termine est terminé.
        syncNow(this)
    }

    companion object {
        /** Identifiant du travail de synchro auprès de `JobScheduler` (Android 8 et plus). */
        const val JOB_ID = 1830

        /** Durée maximale pendant laquelle la synchro garde le processeur et le Wi-Fi éveillés. */
        const val SYNC_MAX_MS = 45 * 60_000L

        /**
         * Le travail lui-même, commun aux deux chemins (service d'arrière-plan sur le Connect,
         * `JobScheduler` sur le Smart). La décision — synchroniser, s'abstenir, ou revenir plus
         * tard — est prise par [SyncClock.due], en Kotlin pur, là où elle s'éprouve.
         *
         * Écran éteint, Android endort le processeur et le Wi-Fi : la synchro les garde éveillés
         * jusqu'au bout ([SYNC_MAX_MS] au plus), sans rallumer l'écran. Les verrous entourent le
         * seul travail réseau, et sont rendus dans un `finally` : une synchro qui échoue ne laisse
         * pas la tablette éveillée jusqu'à la fin du délai.
         *
         * @return ce qui a été décidé, pour que l'appelant sache s'il doit se redéposer.
         */
        fun syncNow(c: Context): SyncClock.Due {
            val app = ToqueApp.of(c)
            val due = SyncClock.due(app.prefs.autoSync, OnlineSync.busy(), app.prefs.lastSyncMs, System.currentTimeMillis())
            if (due != SyncClock.Due.RUN) return due
            // Mode sans échec : l'interface plante à la suite, la sortie de secours est à l'écran. On n'y ajoute
            // pas un quart d'heure de travail lourd (appli d'origine relancée, base recopiée) qui pourrait en être la cause.
            if (app.crashes.safeMode) {
                app.log.write("synchro", "synchro nocturne sautée : mode sans échec (plantages à la suite)")
                return SyncClock.Due.SKIP
            }
            // APP-M1 : jamais un quart d'heure de synchro (processeur, Wi-Fi, écritures) pendant une cuisson.
            if (cooking(app)) {
                postpone(c)
                app.log.write("synchro", "synchro nocturne repoussée de 30 min : cuisson en cours")
                return SyncClock.Due.SKIP
            }
            val cpu = (c.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bae:synchro").apply { setReferenceCounted(false) }
            val wifi = (c.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL, "bae:synchro").apply { setReferenceCounted(false) }
            cpu.acquire(SYNC_MAX_MS)
            try {
                wifi.acquire()
                OnlineSync(c, app.prefs, app.recipes, app.log).sync()
            } finally {
                if (wifi.isHeld) wifi.release()
                if (cpu.isHeld) cpu.release()
            }
            return due
        }

        /** Programme ou recette guidée en cours (le moteur tourne, ou une recette attend un geste). */
        private fun cooking(app: ToqueApp): Boolean {
            val busy = try { app.machine.snapshot.busy } catch (_: Throwable) { false }
            val phase = try { WebControl.phase() } catch (_: Throwable) { "" }
            return busy || CookEngine.occupies(phase)
        }

        /** Un seul nouvel essai, 30 min plus tard (l'alarme quotidienne reste en place). */
        private fun postpone(c: Context) {
            val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(c, 1, Intent(c, SyncAlarm::class.java), PendingIntent.FLAG_UPDATE_CURRENT)
            am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 30 * 60_000L, pi)
        }

        /**
         * Alarme quotidienne de 3 h 30. APP-M1 : au démarrage du robot l'horloge peut encore être en
         * 1970 ; 3 h 30 calculé ce jour-là est « passé » dès la mise à l'heure, et l'alarme partait
         * aussitôt (synchro au démarrage, parfois pendant une cuisson). Sur une horloge pas crédible on
         * ne programme rien : `TimeSync` rappelle cette fonction une fois l'heure réglée.
         */
        fun schedule(c: Context) {
            if (System.currentTimeMillis() < TimeSync.MIN_PLAUSIBLE_MS) return
            val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(c, 0, Intent(c, SyncAlarm::class.java), PendingIntent.FLAG_UPDATE_CURRENT)
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 3); set(Calendar.MINUTE, 30); set(Calendar.SECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_MONTH, 1)
            }
            am.setInexactRepeating(AlarmManager.RTC_WAKEUP, cal.timeInMillis, AlarmManager.INTERVAL_DAY, pi)
        }
    }
}

/**
 * L'alarme de 3 h 30. Elle réveille l'appli alors qu'elle est en arrière-plan, par définition.
 *
 * Sur Android 8, `startService` y est interdit comme ailleurs — mais la réponse n'est pas la même
 * que pour la base moteur : une synchro de recettes n'a aucune raison d'être un service de premier
 * plan avec sa notification permanente ; elle dure une quinzaine de minutes la première fois, ne
 * pilote rien, et peut attendre que le réseau soit là. C'est le cas d'école de `JobScheduler`,
 * qui existe dans la plateforme depuis l'API 21 (`JobIntentService`, qui serait plus court à
 * écrire, vit dans AndroidX : le dépôt n'en a pas et n'en prendra pas).
 *
 * L'heure reste portée par l'alarme et non par un travail périodique : `JobScheduler` ne sait pas
 * viser 3 h 30, et cette heure-là compte (le robot cuisine le jour). L'alarme garde donc son rôle
 * de réveil, et ne fait plus que **déposer** le travail.
 */
class SyncAlarm : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        // Android 6 (Connect) : l'appel d'origine, mot pour mot. La garde reste collée à l'appel —
        // un `startService` nu loin de sa garde est le défaut qu'on corrige (BackgroundServiceStartTest
        // l'exige dans les cinq lignes). Le réveil de l'alarme ne dure que le temps de onReceive :
        // une minute de plus pour que la synchro démarre (les verrous longs sont pris par syncNow).
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 26) {
            val pm = c.getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bae:synchro-depart").acquire(60_000L)
            c.startService(Intent(c, SyncService::class.java))
            return
        }
        val js = c.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        js.schedule(
            JobInfo.Builder(SyncService.JOB_ID, ComponentName(c, SyncJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                // Sans réseau au réveil, le système attend ; au-delà d'une heure il lance quand
                // même, et la synchro renoncera d'elle-même : mieux vaut un essai raté noté au
                // journal qu'un travail qui reste en attente jusqu'au prochain redémarrage.
                .setOverrideDeadline(3600_000L)
                .build(),
        )
    }
}

/**
 * La synchro nocturne sous Android 8 et plus. `onStartJob` est appelé sur le fil principal : le
 * travail part sur son propre fil et rend la main au système par `jobFinished`, sans quoi le
 * système considérerait le travail en cours indéfiniment.
 *
 * **Plafond de dix minutes.** `JobScheduler` appelle `onStopJob` au bout d'une dizaine de minutes,
 * or la première synchro en demande une quinzaine. Ce qui rend la coupure supportable :
 * `OnlineSync.run` appelle `OnlineSync.save` dès que le lot atteint 25 recettes, et `save` réécrit
 * l'index dans la foulée ; la reprise relit cet index et n'a plus à refaire ces fiches.
 *
 * **Rien ici n'arrête le travail en cours.** La boucle sur les recettes de `OnlineSync.run` ne
 * consulte aucun signal d'annulation : passé `onStopJob`, le fil poursuit jusqu'à la fin de la
 * synchro ou jusqu'à ce que le système récupère le processus, sans le verrou de veille du travail.
 * L'interrompre ne marcherait pas : `OnlineSync.pause` avale `InterruptedException` sans rétablir
 * le drapeau. Une annulation coopérative demanderait de traverser les boucles d'`OnlineSync` :
 * c'est un chantier à part, pas celui du démarrage du robot.
 */
class SyncJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread({
            var due = SyncClock.Due.SKIP
            try {
                due = SyncService.syncNow(applicationContext)
            } catch (t: Throwable) {
                // `OnlineSync.sync` rattrape déjà toute Exception ; ce qui arrive ici est ce qu'il ne
                // rattrape pas (une Error). On le note plutôt que de le laisser au gestionnaire par
                // défaut du fil, et on redépose le travail : rien ne dit que la synchro a abouti.
                Logbook(applicationContext).error("synchro", "synchro nocturne en échec : $t")
                due = SyncClock.Due.RETRY
            } finally {
                // RETRY : la synchro n'a pas eu lieu (une autre tenait la place) ou son issue est
                // inconnue (le `catch` ci-dessus). Il faut alors redéposer le travail, sinon rien ne
                // le reprend avant la prochaine alarme.
                jobFinished(params, due == SyncClock.Due.RETRY)
            }
        }, "toque-synchro").start()
        return true
    }

    /**
     * Travail coupé par le système (plafond des dix minutes, réseau perdu…). `true` : le travail est
     * reprogrammé. Avec `false` la coupure serait simplement abandonnée et rien ne reprendrait la
     * synchro avant la prochaine alarme de 3 h 30 (`SyncService.schedule`), alors que la reprise
     * avance (cf. l'enregistrement tous les 25 en tête de classe). Le fil en cours, lui, n'est pas
     * arrêté : voir la même remarque.
     */
    override fun onStopJob(params: JobParameters): Boolean = true
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        // APP-B5 : le receveur est exporté (il doit recevoir BOOT_COMPLETED), donc joignable par une
        // intention explicite de n'importe quelle appli. BOOT_COMPLETED est une diffusion protégée :
        // seul le système peut l'envoyer. Toute autre action est ignorée.
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        // Trois étapes indépendantes : aucune ne doit emporter les autres. C'est le cœur du défaut
        // corrigé ici — l'exception levée par la deuxième faisait sauter le receveur entier, donc
        // l'ouverture automatique de Bae, qui n'a jamais pu fonctionner sur le Smart.
        val failures = Startup.runSteps(
            listOf(
                "synchro nocturne" to { SyncService.schedule(c) },
                "service de pilotage" to { c.startForegroundServiceSafely(Intent(c, MachineService::class.java)) },
                "ouverture de Bae" to { openBae(c) },
            ),
        )
        if (failures.isNotEmpty()) report(c, failures)
    }

    private fun openBae(c: Context) {
        if (!Prefs(c).bootLaunch) return
        // Le robot n'a pas de bouton Accueil : Toque s'ouvre tout seul au démarrage, puis repasse
        // devant 20 s plus tard au cas où l'appli d'origine (écran d'accueil) se serait ouverte après lui.
        val open = Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        c.startActivity(open)
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.set(
            AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 20_000,
            PendingIntent.getActivity(c, 1, open, PendingIntent.FLAG_UPDATE_CURRENT),
        )
    }

    /**
     * Un démarrage incomplet se lit dans le journal, trace comprise. On ne tait rien : c'est le
     * silence, et non l'exception, qui a caché ce défaut pendant tout le portage.
     */
    private fun report(c: Context, failures: List<Startup.Failure>) {
        val log = Logbook(c)
        for (f in failures) {
            val sw = StringWriter()
            f.error.printStackTrace(PrintWriter(sw))
            log.error("démarrage", "étape « ${f.name} » en échec, le démarrage continue : $sw")
        }
    }
}
