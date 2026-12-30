package app.toque.machine

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import app.toque.Logbook
import app.toque.Prefs
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.machine.Accessory
import app.toque.core.machine.BoardModel
import app.toque.core.machine.NO_EMPTY_BOWL_REF
import app.toque.core.machine.UnknownBoardTransport
import app.toque.core.machine.ControllerConfig
import app.toque.core.machine.JobState
import app.toque.core.machine.MachineEvent
import app.toque.core.machine.MachineLoop
import app.toque.core.machine.MonotonicClock
import app.toque.core.machine.RootSerialTransport
import app.toque.core.machine.SimBoard
import app.toque.core.machine.SimTransport
import app.toque.core.machine.LinkState
import app.toque.core.machine.Snapshot
import app.toque.core.machine.TcpTransport
import app.toque.core.machine.Transport
import app.toque.core.machine.Verdict
import app.toque.core.protocol.Direction
import app.toque.ui.MainActivity

/**
 * Service de pilotage, dans son propre processus (« :machine ») : un plantage de l'interface
 * n'interrompt jamais un programme en cours, qui se termine et s'arrête normalement.
 */
class MachineService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val clients = ArrayList<Messenger>()
    private var loop: MachineLoop? = null
    private var sim: SimBoard? = null
    private var lastSent: Snapshot? = null
    private var lastSentAt = 0L
    private var lastNotified = ""
    private var probeVerified = false
    private lateinit var prefs: Prefs
    private lateinit var log: Logbook
    private val watcher by lazy { SnapshotWatcher(log) }

    private val messenger = Messenger(Handler(Looper.getMainLooper()) { msg ->
        try {
            handle(msg)
        } catch (t: Throwable) {
            log.write("machine", "message ${msg.what} en échec : $t")
        }
        true
    })

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        log = Logbook(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                loop?.emergencyStop()
                log.crash("machine", error)
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, error)
        }
        startForeground(NOTIFICATION_ID, notification(tr("Base moteur"), tr("Démarrage…")))
        createLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        loop?.shutdown()
        loop = null
        super.onDestroy()
    }

    private fun createLoop() {
        loop?.shutdown()
        prefs = Prefs(this) // relit le fichier écrit par l'interface
        val mode = prefs.mode
        sim = null
        val model = HardwareProbe.model
        // Le même codec pour la boucle et pour le pont série (sa trame STOP) ; en démo et avec le
        // jumeau, c'est celui du Connect quel que soit le robot (cf. BoardModel.codecFor).
        val codec = BoardModel.codecFor(mode == Prefs.Mode.HARDWARE, model)
        val factory: () -> Transport = when (mode) {
            Prefs.Mode.DEMO -> {
                val board = SimBoard(MonotonicClock)
                sim = board
                ({ SimTransport(board) })
            }
            Prefs.Mode.TWIN -> {
                val host = prefs.twinHost
                val port = prefs.twinPort
                ({ TcpTransport(host, port) })
            }
            Prefs.Mode.HARDWARE -> {
                log.write("machine", "robot : ${model?.name ?: "non reconnu"} (${HardwareProbe.signals})")
                if (model == null) {
                    val signals = HardwareProbe.signals
                    ({ UnknownBoardTransport(signals) })
                } else {
                    val vendor = prefs.vendorPackage
                    ({ RootSerialTransport(model, codec, vendor) })
                }
            }
        }
        probeVerified = mode == Prefs.Mode.HARDWARE && prefs.probeSeen
        if (probeVerified) {
            prefs.probeSeen = true
            log.write("capteurs", "sonde du bol déjà vérifiée (mémorisée)")
        }
        val hardware = mode == Prefs.Mode.HARDWARE
        val l = MachineLoop(
            transportFactory = factory,
            config = ControllerConfig(
                requireBowl = prefs.requireBowl, hotRamp = prefs.hotRamp, probeSeen = probeVerified,
                // Référence de bol vide : propre au robot, donc ignorée hors liaison réelle.
                emptyBowlG = if (mode == Prefs.Mode.HARDWARE) prefs.emptyBowlG else NO_EMPTY_BOWL_REF,
                emptyBowlCoveredG =
                    if (mode == Prefs.Mode.HARDWARE) prefs.emptyBowlCoveredG else NO_EMPTY_BOWL_REF,
            ),
            onSnapshot = { s -> main.post { publish(s, hardware) } },
            onEvent = { e -> main.post { broadcastEvent(e) } },
            log = { line -> log.write("machine", line) },
            codec = codec,
        )
        loop = l
        l.start()
        log.write("machine", "boucle démarrée en mode ${mode.label}")
    }

    /** [hardware] : la boucle qui a publié [s] est branchée sur le robot (et non une démo ou le jumeau). */
    private fun publish(s: Snapshot, hardware: Boolean) {
        try { watcher.observe(s) } catch (_: Throwable) {}
        // Référence de bol vide : conservée à CHAQUE changement, pas seulement quand on la relève. Une
        // référence abandonnée par doute (cf. MachineController.observeTare) doit rester abandonnée au
        // redémarrage suivant, sans quoi l'état sûr se changerait tout seul en état optimiste.
        // Seulement depuis une boucle branchée sur le robot : celle d'une démo ne sait rien de son bol, et
        // une mesure encore en route d'une boucle remplacée garde le mode de la sienne.
        if (hardware && s.emptyBowlG != prefs.emptyBowlG) {
            prefs.emptyBowlG = s.emptyBowlG
            // `== NO_EMPTY_BOWL_REF` et non `< 0` : une référence négative est une référence (carte tarée bas).
            log.write("capteurs", if (s.emptyBowlG == NO_EMPTY_BOWL_REF) "référence de bol vide oubliée" else "poids du bol vide : ${s.emptyBowlG} g")
        }
        // La seconde référence, couvercle posé, suit la même règle : c'est elle qui sert pendant toute chauffe.
        if (hardware && s.emptyBowlCoveredG != prefs.emptyBowlCoveredG) {
            prefs.emptyBowlCoveredG = s.emptyBowlCoveredG
            log.write("capteurs", if (s.emptyBowlCoveredG == NO_EMPTY_BOWL_REF) "référence de bol vide avec couvercle oubliée" else "poids du bol vide avec couvercle : ${s.emptyBowlCoveredG} g")
        }
        if (!probeVerified && s.actualTempC > 0 && s.bowlDetected && prefs.mode == Prefs.Mode.HARDWARE) {
            probeVerified = true
            prefs.probeSeen = true
            log.write("capteurs", "sonde du bol vérifiée : ${s.actualTempC} °C")
        }
        val now = System.currentTimeMillis()
        val prev = lastSent
        val changed = prev == null || prev.copy(sampleAgeMs = 0, txFrames = 0, rxFrames = 0, txHex = "") !=
            s.copy(sampleAgeMs = 0, txFrames = 0, rxFrames = 0, txHex = "")
        if (!changed && now - lastSentAt < 1_000) return
        lastSent = s
        lastSentAt = now
        val m = Message.obtain(null, Ipc.SNAPSHOT)
        m.data = Ipc.snapshotToBundle(s)
        send(m)
        updateNotification(s)
    }

    private fun updateNotification(s: Snapshot) {
        val text = when {
            s.hasFault -> tr("Alerte : %s", s.faultMessage)
            s.state == JobState.RUNNING -> tr("%s · reste %s", s.jobLabel, formatClock(s.remainingMs))
            s.state == JobState.PAUSED -> tr("%s en pause", s.jobLabel)
            else -> s.link.label + if (s.transportName.isNotEmpty()) " · ${s.transportName}" else ""
        }
        if (text == lastNotified) return
        lastNotified = text
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, notification(tr("Base moteur"), text))
    }

    private fun broadcastEvent(e: MachineEvent) {
        val m = Message.obtain(null, Ipc.EVENT)
        m.data = Bundle().apply {
            putString("type", e.type.name)
            putString("message", e.message)
            putBoolean("byStop", e.byStop)
        }
        send(m)
        log.write("évènement", "${e.type} ${e.message}" + if (e.byStop) " (sur Stop)" else "")
    }

    private fun send(template: Message) {
        val dead = ArrayList<Messenger>()
        for (c in clients) {
            try {
                val m = Message.obtain(template)
                c.send(m)
            } catch (_: RemoteException) {
                dead += c
            }
        }
        clients.removeAll(dead)
        template.recycle()
    }

    /** Chaque commande reçue (de l'écran du robot ou, plus tard, du téléphone) est notée. */
    private fun logCommand(what: Int, d: Bundle) {
        val txt = when (what) {
            Ipc.REGISTER, Ipc.UNREGISTER -> return
            Ipc.START_JOB -> Ipc.bundleToJob(d)?.let { j ->
                "démarrer « ${j.label} » (${j.kind}, ${j.phases.size} phase(s), ${j.totalMs / 1000} s, ${j.accessory}" +
                    (if (j.hotBlendConfirmed) ", mixage chaud accepté" else "") + ")"
            } ?: "démarrer : programme illisible"
            Ipc.PAUSE -> "pause"
            Ipc.RESUME -> "reprendre" + if (d.getBoolean("hot")) " (mixage chaud accepté)" else ""
            Ipc.STOP -> "stop"
            Ipc.CLEAR -> "effacer le programme terminé"
            Ipc.ADJUST -> "ajuster : " + listOfNotNull(
                if (d.containsKey("speed")) "vitesse " + d.getInt("speed") else null,
                if (d.containsKey("temp")) "température niveau " + d.getInt("temp") else null,
                if (d.containsKey("reverse")) (if (d.getBoolean("reverse")) "sens inverse" else "sens normal") else null,
                if (d.containsKey("totalMs")) "durée " + d.getLong("totalMs") / 1000 + " s" else null,
            ).joinToString(", ")
            Ipc.TURBO_DOWN -> "Turbo appuyé (" + (d.getString("accessory") ?: "lame") +
                (if (d.getBoolean("hot")) ", bol peut-être chaud accepté" else "") + ")"
            Ipc.TURBO_UP -> "Turbo relâché"
            Ipc.TARE -> "balance remise à zéro"
            Ipc.CALIBRATE_SCALE -> "bol vide pesé (sans couvercle)"
            Ipc.CALIBRATE_SCALE_COVERED -> "bol vide pesé (couvercle posé)"
            Ipc.DECLARE_NOT_HOT -> "contenu déclaré non chaud"
            Ipc.ACK_FAULT -> "alerte acquittée"
            Ipc.RECONFIGURE -> "changement de mode de liaison"
            Ipc.SUSPEND_PORT -> "port série libéré (appli Lidl)"
            Ipc.RESUME_PORT -> "port série repris"
            Ipc.SIM -> "commande du simulateur"
            else -> "message $what"
        }
        log.write("commande", txt)
    }

    private fun reply(to: Messenger?, id: Int, v: Verdict) {
        if (!v.ok) log.warn("sécurité", "refusé : " + v.violations.joinToString(" ; ") { it.code + " — " + it.message })
        if (to == null) return
        val m = Message.obtain(null, Ipc.REPLY, id, 0)
        m.data = Ipc.verdictToBundle(v)
        try {
            to.send(m)
        } catch (_: RemoteException) {
        }
    }

    private fun handle(msg: Message) {
        val l = loop ?: return
        val to = msg.replyTo
        val id = msg.arg1
        val data = msg.data
        data.getString(Ipc.LANG)?.let { if (it != I18n.code) I18n.select(it) }
        logCommand(msg.what, data)
        when (msg.what) {
            Ipc.REGISTER -> {
                if (to != null && clients.none { it.binder == to.binder }) clients += to
                lastSent = null
            }
            Ipc.UNREGISTER -> clients.removeAll { it.binder == to?.binder }
            Ipc.START_JOB -> {
                val spec = Ipc.bundleToJob(data)
                if (spec == null) reply(to, id, Verdict.refuse("ipc", tr("Programme illisible")))
                else l.post { c -> reply(to, id, c.startJob(spec)) }
            }
            Ipc.PAUSE -> l.post { c -> reply(to, id, c.pause()) }
            Ipc.RESUME -> {
                val hot = data.getBoolean("hot")
                l.post { c -> reply(to, id, c.resume(hot)) }
            }
            Ipc.STOP -> l.post { c -> reply(to, id, c.stop()) }
            Ipc.CLEAR -> l.post { c -> c.clearFinished(); reply(to, id, Verdict.OK) }
            Ipc.ADJUST -> {
                val speed = if (data.containsKey("speed")) data.getInt("speed") else null
                val temp = if (data.containsKey("temp")) data.getInt("temp") else null
                val dir = if (data.containsKey("reverse"))
                    (if (data.getBoolean("reverse")) Direction.COUNTER_CLOCKWISE else Direction.CLOCKWISE) else null
                val total = if (data.containsKey("totalMs")) data.getLong("totalMs") else null
                val hot = data.getBoolean("hot")
                l.post { c -> reply(to, id, c.adjust(speed, temp, dir, total, hot)) }
            }
            Ipc.TURBO_DOWN -> {
                val acc = try { Accessory.valueOf(data.getString("accessory") ?: "") } catch (_: Exception) { Accessory.BLADE }
                l.post { c -> reply(to, id, c.turboPress(acc, data.getBoolean("hot"))) }
            }
            Ipc.TURBO_UP -> l.post { c -> c.turboRelease() }
            Ipc.TARE -> l.post { c -> c.tare() }
            // La référence est conservée par `publish`, qui suit chacun de ses changements (la seconde pesée
            // oubliée par une nouvelle première comprise) : ici on ne fait que la relever.
            Ipc.CALIBRATE_SCALE -> l.post { c -> reply(to, id, c.calibrateEmptyBowl()) }
            Ipc.CALIBRATE_SCALE_COVERED -> l.post { c -> reply(to, id, c.calibrateEmptyBowlCovered()) }
            Ipc.DECLARE_NOT_HOT -> l.post { c -> reply(to, id, c.declareContentsNotHot()) }
            Ipc.ACK_FAULT -> l.post { c -> reply(to, id, c.acknowledgeFault()) }
            Ipc.RECONFIGURE -> Thread {
                val busy = try { l.call { it.busy } } catch (_: Exception) { true }
                main.post {
                    if (busy) reply(to, id, Verdict.refuse("busy", tr("Impossible pendant un programme")))
                    else {
                        createLoop()
                        reply(to, id, Verdict.OK)
                    }
                }
            }.start()
            Ipc.SUSPEND_PORT -> Thread {
                val v = try { l.suspendPortVerdict() } catch (_: Exception) {
                    Verdict.refuse("timeout", tr("La base moteur ne répond pas : réessaie dans un instant"))
                }
                reply(to, id, v)
            }.start()
            Ipc.RESUME_PORT -> {
                l.resumePort()
                reply(to, id, Verdict.OK)
            }
            Ipc.SIM -> {
                val b = sim
                if (b != null) {
                    if (data.containsKey("lid")) b.lidOpen = data.getBoolean("lid")
                    if (data.containsKey("error")) b.errorCode = data.getInt("error")
                    if (data.containsKey("weight")) b.contentWeightG = data.getInt("weight")
                }
            }
        }
    }

    private fun notification(title: String, text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT)
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) {
            ensureChannel()
            Notification.Builder::class.java.getConstructor(Context::class.java, String::class.java).newInstance(this, CHANNEL)
        } else Notification.Builder(this)
        return b.setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    /** Canal de notification (Android 8+), créé par réflexion pour rester compatible Android 6. */
    private fun ensureChannel() {
        try {
            val cls = Class.forName("android.app.NotificationChannel")
            val channel = cls.getConstructor(String::class.java, CharSequence::class.java, Int::class.javaPrimitiveType)
                .newInstance(CHANNEL, tr("Base moteur"), 2)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE)
            nm.javaClass.getMethod("createNotificationChannel", cls).invoke(nm, channel)
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 7
        private const val CHANNEL = "machine"

        fun formatClock(ms: Long): String {
            val s = (ms + 999) / 1000
            return if (s >= 3600) String.format("%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
            else String.format("%02d:%02d", s / 60, s % 60)
        }
    }
}

/**
 * Surveille les instantanés du moteur : note les changements d'état (liaison, programme, couvercle, bol, panne)
 * et signale les incohérences qui trahissent un bug (moteur ou chauffe sans programme, surchauffe,
 * capteurs muets, trames invalides…). Chaque alerte est notée au plus une fois par minute.
 */
/** Variation de poids brut à partir de laquelle le relevé de la balance écrit une ligne, en grammes. */
private const val SCALE_LOG_G = 20

private class SnapshotWatcher(private val log: Logbook) {
    private var prev: Snapshot? = null
    private val lastAlert = HashMap<String, Long>()
    private val since = HashMap<String, Long>()
    private var framesMark = 0L
    private var framesAt = 0L
    /** Dernier brut consigné au journal de la balance, et quand (cf. le relevé « balance »). */
    private var lastLoggedRaw = Int.MIN_VALUE
    private var lastScaleLogMs = 0L

    private fun alert(key: String, level: Logbook.Level, text: String) {
        val now = System.currentTimeMillis()
        if (now - (lastAlert[key] ?: 0L) < 60_000) return
        lastAlert[key] = now
        log.add(level, "incohérence", text)
    }

    /** Vrai si la condition dure depuis au moins [ms] (évite les fausses alertes d'un instant de transition). */
    private fun lasting(key: String, cond: Boolean, ms: Long): Boolean {
        val now = System.currentTimeMillis()
        if (!cond) { since.remove(key); return false }
        val t = since.getOrPut(key) { now }
        return now - t >= ms
    }

    fun observe(s: Snapshot) {
        val p = prev
        prev = s
        // --- changements d'état
        if (p == null || p.link != s.link) {
            val lvl = if (p != null && p.link == LinkState.READY) Logbook.Level.WARN else Logbook.Level.INFO
            log.add(lvl, "liaison", "liaison : ${s.link.name}" + if (s.transportName.isNotEmpty()) " (${s.transportName})" else "")
        }
        if (s.faultCode != (p?.faultCode ?: "")) {
            if (s.faultCode.isNotEmpty()) log.error("panne", "alerte ${s.faultCode} : ${s.faultMessage}")
            else log.write("panne", "alerte levée")
        }
        if (s.boardErrorCode != 0 && s.boardErrorCode != (p?.boardErrorCode ?: 0)) log.error("panne", "code d'erreur de la carte moteur : ${s.boardErrorCode}")
        if (p != null) {
            if (s.jobActive && !p.jobActive) log.write("programme", "démarré : « ${s.jobLabel} » (${s.jobKind}), ${s.phaseCount} phase(s), ${s.totalMs / 1000} s")
            if (s.jobActive && s.jobState != p.jobState && s.jobState.isNotEmpty())
                log.write("programme", "état : ${s.jobState}" + if (s.pauseReason.isNotEmpty()) " (${s.pauseReason})" else "")
            if (s.jobActive && s.phaseIndex != p.phaseIndex)
                log.write("programme", "phase ${s.phaseIndex + 1}/${s.phaseCount} : vitesse ${s.jobSpeed}, température niveau ${s.jobTempLevel}" + if (s.jobReverse) ", sens inverse" else "")
            if (!s.jobActive && p.jobActive) log.write("programme", "terminé : « ${p.jobLabel} »" + if (s.endReason.isNotEmpty()) " (${s.endReason})" else "")
            if (s.lidOpen != p.lidOpen) log.write("capteurs", if (s.lidOpen) "couvercle ouvert" else "couvercle fermé")
            if (s.actualTempC != p.actualTempC) log.write("capteurs", "température ${p.actualTempC} → ${s.actualTempC} °C" + if (s.heaterOn) " (chauffe en marche)" else " (chauffe arrêtée)")
            if (s.bowlDetected != p.bowlDetected) log.write("capteurs", if (s.bowlDetected) "bol en place" else "bol retiré")
            if (s.lidOpen != p.lidOpen || s.bowlDetected != p.bowlDetected || s.scaleState != p.scaleState) log.write("capteurs", "trame ${s.rxHex} · ${s.weightG} g ${s.scaleState} · ${s.actualTempC} °C")
            if (s.accessory != p.accessory) log.write("capteurs", "accessoire : ${s.accessory}")
            // **Relevé de la balance, pour que ce qui s'affiche puisse être expliqué après coup.**
            // Le poids affiché est le résultat de trois choses — la lecture brute de la carte, la référence
            // de bol vide de la configuration en cours, et le zéro logiciel de « Zéro » — et aucune des
            // trois n'était tracée : un chiffre faux à l'écran ne laissait aucune piste. Rythmé à une ligne
            // par seconde et par variation franche, pour ne pas noyer le journal.
            // `lastLoggedRaw` traité à part : la soustraction depuis `Int.MIN_VALUE` déborde, et
            // `Math.abs(Int.MIN_VALUE)` vaut `Int.MIN_VALUE` — négatif, donc jamais au-dessus du seuil.
            // La première ligne ne s'écrivait pas du tout, ce qu'une lecture du journal sur le robot a
            // montré ; d'où ce premier terme, et non un simple écart.
            val premier = lastLoggedRaw == Int.MIN_VALUE
            val dw = if (premier) Int.MAX_VALUE else Math.abs(s.rawScaleG - lastLoggedRaw)
            if ((dw > SCALE_LOG_G || s.tareWaiting != p.tareWaiting) &&
                android.os.SystemClock.elapsedRealtime() - lastScaleLogMs > 1_000
            ) {
                lastLoggedRaw = s.rawScaleG
                lastScaleLogMs = android.os.SystemClock.elapsedRealtime()
                log.write(
                    "balance",
                    "brut ${s.rawScaleG} g · affiché " + (if (s.weightKnown) "${s.weightG} g" else "—") +
                        " · net réel " + (s.netLoadG?.let { "$it g" } ?: "inconnu") +
                        " · références " + (if (s.emptyBowlG == app.toque.core.machine.NO_EMPTY_BOWL_REF) "absentes"
                            else "nu ${s.emptyBowlG} / couvert ${s.emptyBowlCoveredG}") +
                        " · couvercle " + (if (s.lidOpen) "ouvert" else "fermé") +
                        (if (s.tareWaiting) " · tare en attente" else "") +
                        " · " + s.scaleState,
                )
            }
        }
        // --- incohérences
        if (!s.hasSample) return
        if (s.lidOpen && s.motorOn) alert("lid-motor", Logbook.Level.ERROR, "moteur en marche couvercle ouvert (${s.rpm} tr/min)")
        if (s.motorOn && !s.bowlDetected) alert("bowl-motor", Logbook.Level.ERROR, "moteur en marche sans bol détecté")
        if (lasting("motor-idle", s.motorOn && !s.jobActive && !s.turboActive, 3_000))
            alert("motor-idle", Logbook.Level.ERROR, "moteur en marche sans programme ni Turbo depuis plus de 3 s")
        if (lasting("heat-idle", s.heaterOn && !s.jobActive, 3_000)) alert("heat-idle", Logbook.Level.ERROR, "chauffe allumée sans programme depuis plus de 3 s")
        if (s.actualTempC > 140) alert("overheat", Logbook.Level.ERROR, "température mesurée ${s.actualTempC} °C (au-delà de 140 °C)")
        else if (lasting("overshoot", s.targetTempC > 0 && s.actualTempC > s.targetTempC + 20, 20_000))
            alert("overshoot", Logbook.Level.WARN, "température ${s.actualTempC} °C pour ${s.targetTempC} °C demandés, depuis plus de 20 s")
        if (s.jobActive && s.speedLevel > 3 && s.actualTempC >= 60 && !s.turboActive && !s.hotBlendConfirmed && s.accessory == "BLADE")
            alert("hot-blend", Logbook.Level.WARN, "vitesse ${s.speedLevel} sur un bol à ${s.actualTempC} °C sans accord de mixage chaud")
        if (s.jobActive && s.weightG > 2_500) alert("weight", Logbook.Level.WARN, "poids mesuré ${s.weightG} g pendant un programme (bol 2,2 kg max)")
        if (s.link == LinkState.READY && s.sampleAgeMs > 3_000) alert("stale", Logbook.Level.WARN, "pas de nouvelle mesure des capteurs depuis ${s.sampleAgeMs / 1000} s")
        if (lasting("no-motor", s.jobActive && s.jobState == "RUNNING" && !s.motorOn && !s.heaterOn && s.jobSpeed > 0, 5_000))
            alert("no-motor", Logbook.Level.WARN, "programme en cours mais ni moteur ni chauffe depuis 5 s (vitesse demandée ${s.jobSpeed})")
        val now = System.currentTimeMillis()
        if (now - framesAt > 60_000) { framesAt = now; framesMark = s.invalidFrames }
        else if (s.invalidFrames - framesMark > 20) {
            alert("frames", Logbook.Level.WARN, "${s.invalidFrames - framesMark} trames invalides en moins d'une minute (liaison série)")
            framesMark = s.invalidFrames
        }
    }
}
