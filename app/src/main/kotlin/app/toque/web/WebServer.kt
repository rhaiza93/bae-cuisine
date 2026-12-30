package app.toque.web

import app.toque.core.i18n.tr
import app.toque.core.update.ApkUpload
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Petit serveur HTTP/1.1 (java.net, aucune bibliothèque) : un fil d'accueil, un groupe borné de fils de travail,
 * keep-alive court, un fil par flux SSE (16 au plus). Toute erreur est capturée et signalée par [onError] :
 * le serveur ne fait jamais tomber l'interface.
 *
 * Quand tous les fils de travail sont pris (un iPhone qui charge la page, un client lent), une nouvelle
 * connexion ne fait pas la queue derrière eux : un fil de **tri** ([TRIAGE_WORKERS], délai [TRIAGE_MS]) lit son
 * en-tête, sert sur place une commande ([URGENT] : arrêt, pause, réglage manuel) et ne met en file que le
 * reste, en-tête déjà lu. Un Stop n'attend donc jamais une connexion lente.
 *
 * Ce délai court vaut aussi pour le **corps**. Une commande d'un appareil non appairé est refusée dès l'en-tête
 * ([ApiRouter.refuseBeforeBody]), sans lire son corps ; celui d'une route urgente est plafonné à
 * [URGENT_MAX_BODY] et lu en [TRIAGE_MS] ; une même adresse n'occupe pas plus de [MAX_TRIAGE_PER_IP] fils de
 * tri (le reste de ses connexions attend en file, comme sans saturation).
 */
class WebServer(
    private val router: ApiRouter,
    private val hub: EventHub,
    workers: Int = WORKERS,
    queue: Int = QUEUE,
    private val onError: (String, Throwable) -> Unit,
) {
    private var server: ServerSocket? = null
    private var acceptThread: Thread? = null
    // core = max : sinon un ThreadPoolExecutor n'ajoute des fils qu'une fois la file pleine ; les fils inactifs s'arrêtent
    private val pool = ThreadPoolExecutor(workers, workers, 30, TimeUnit.SECONDS, ArrayBlockingQueue(queue)) { r ->
        Thread(r, "toque-web").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }
    }.apply { allowCoreThreadTimeOut(true) }
    private val triagePool = ThreadPoolExecutor(TRIAGE_WORKERS, TRIAGE_WORKERS, 30, TimeUnit.SECONDS, ArrayBlockingQueue(TRIAGE_QUEUE)) { r ->
        Thread(r, "toque-web-tri").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }
    @Volatile var port: Int = 0
        private set
    // connexions ouvertes : fermées à l'arrêt, sinon un téléphone appairé pouvait encore commander le moteur
    // pendant quelques minutes sur une connexion gardée ouverte (audit de merme01)
    private val open: MutableSet<Socket> = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Socket, Boolean>())
    @Volatile private var stopped = false

    /** Ouvre le port ; lève une IOException s'il est pris. */
    @Synchronized
    fun start(port: Int) {
        if (server != null) return
        val s = ServerSocket()
        try {
            s.reuseAddress = true
            s.bind(InetSocketAddress(port), 50)
        } catch (e: IOException) {
            try { s.close() } catch (_: Throwable) {}
            throw e
        }
        server = s
        this.port = s.localPort
        acceptThread = Thread({ acceptLoop(s) }, "toque-web-accueil").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        val s = server ?: return
        server = null
        stopped = true
        try { s.close() } catch (_: Throwable) {}
        for (c in open.toList()) try { c.close() } catch (_: Throwable) {}
        open.clear()
        hub.stop()
        pool.shutdownNow()
        triagePool.shutdownNow()
        acceptThread = null
    }

    private fun acceptLoop(s: ServerSocket) {
        while (!s.isClosed) {
            try { acceptOne(s) } catch (e: Throwable) { onError("accueil", e) }
        }
    }

    private fun acceptOne(s: ServerSocket) {
        val socket = try { s.accept() } catch (e: IOException) {
            if (s.isClosed) return
            onError("accueil", e); return
        } catch (e: Throwable) {
            onError("accueil", e); return
        }
        // un même appareil ne peut occuper que 7 fils sur 9 (connexions lentes « slowloris ») : le Stop d'un autre
        // téléphone passe toujours
        val ip = socket.inetAddress?.hostAddress ?: "?"
        if (!enter(ip)) {
            try {
                socket.soTimeout = 1000
                HttpWriter.write(socket.getOutputStream(), Response.error(503, tr("Trop de connexions depuis cet appareil.")), false)
            } catch (_: Throwable) {
            }
            try { socket.close() } catch (_: Throwable) {}
            return
        }
        // un fil de travail libre : la connexion y va ; tous pris, elle passe par le tri au lieu d'attendre derrière eux
        if (pool.activeCount < pool.maximumPoolSize && offer(socket, ip, null, null)) return
        // une même adresse ne prend pas tous les fils de tri : sa connexion de plus attend en file
        if (!enterTriage(ip)) { if (!offer(socket, ip, null, null)) busy(socket, ip); return }
        try {
            triagePool.execute { try { triage(socket, ip) } finally { leaveTriage(ip) } }
        } catch (_: RejectedExecutionException) {
            leaveTriage(ip)
            if (!offer(socket, ip, null, null)) busy(socket, ip)
        }
    }

    /** Confie la connexion aux fils de travail (file comprise), en-tête éventuellement déjà lu ; false si la file est pleine. */
    private fun offer(socket: Socket, ip: String, first: Head?, input: BufferedInputStream?): Boolean = try {
        pool.execute { try { connection(socket, first = first, input0 = input) } finally { leave(ip) } }
        true
    } catch (_: RejectedExecutionException) {
        false
    }

    /** Saturé : on refuse proprement plutôt que d'empiler les connexions en mémoire. */
    private fun busy(socket: Socket, ip: String) {
        leave(ip)
        try {
            socket.soTimeout = 1000
            HttpWriter.write(socket.getOutputStream(), Response.error(503, tr("Robot occupé : réessaie dans un instant.")), false)
        } catch (_: Throwable) {
        }
        try { socket.close() } catch (_: Throwable) {}
    }

    /**
     * Fil de tri : l'**en-tête** est lu en [TRIAGE_MS] au plus. Une commande urgente est servie ici même (corps
     * plafonné et lu vite, voir [connection]), puis la connexion fermée ; le reste rejoint les fils de travail,
     * en-tête déjà lu ; un client muet ou lent est fermé.
     */
    private fun triage(socket: Socket, ip: String) {
        var handed = false
        open += socket
        try {
            if (stopped) return
            socket.tcpNoDelay = true
            socket.soTimeout = TRIAGE_MS
            val input = BufferedInputStream(socket.getInputStream(), 8192)
            val head = try {
                HttpParser.readHead(input, ip, TRIAGE_MS * 1_000_000L)
            } catch (e: HttpError) {
                HttpWriter.write(socket.getOutputStream(), Response.error(e.status, e.message ?: tr("Requête invalide")), false)
                null
            } catch (_: SocketTimeoutException) {
                null
            } ?: return
            if (head.method == "POST" && head.path in URGENT) {
                handed = true
                try { connection(socket, urgentOnly = true, first = head, input0 = input) } finally { leave(ip) }
                return
            }
            open -= socket
            handed = offer(socket, ip, head, input)
            if (!handed) { handed = true; busy(socket, ip) }
        } catch (_: IOException) {
        } catch (e: Throwable) {
            onError("tri", e)
        } finally {
            if (!handed) {
                open -= socket
                try { socket.close() } catch (_: Throwable) {}
                leave(ip)
            }
        }
    }

    /**
     * Une connexion, requête après requête. [urgentOnly] : servie par le tri, une seule commande urgente, délais
     * courts. Avant de lire un corps : longueur annoncée contrôlée et commande d'un appareil non appairé refusée
     * ([ApiRouter.refuseBeforeBody]) ; « 100 Continue » seulement pour une requête admise.
     */
    private fun connection(socket: Socket, urgentOnly: Boolean = false, first: Head? = null, input0: BufferedInputStream? = null) {
        var handedOff = false
        open += socket
        if (stopped) { open -= socket; try { socket.close() } catch (_: Throwable) {}; return }
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = if (urgentOnly) TRIAGE_MS else FIRST_TIMEOUT_MS
            val input = input0 ?: BufferedInputStream(socket.getInputStream(), 8192)
            val out = BufferedOutputStream(socket.getOutputStream(), 16384)
            val ip = socket.inetAddress?.hostAddress ?: "?"
            var served = 0
            var pending = first
            while (served < MAX_PER_CONNECTION) {
                val head = pending?.also { pending = null } ?: try {
                    HttpParser.readHead(input, ip) ?: break
                } catch (e: HttpError) {
                    HttpWriter.write(out, Response.error(e.status, e.message ?: tr("Requête invalide")), false)
                    break
                } catch (_: SocketTimeoutException) {
                    break
                }
                if (stopped) break
                served++
                // « Expect: 100-continue » (curl, scripts du PC pour l'envoi d'APK) : on répond sans attendre, sans quoi
                // le client patiente une seconde avant d'envoyer son corps ; mais seulement une fois la requête admise :
                // un refus n'invite pas à envoyer le corps
                val expects = head.method == "POST" && head.header("expect").equals("100-continue", ignoreCase = true)
                val proceed = { if (expects) { out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1)); out.flush() } }
                val urgentRoute = head.method == "POST" && head.path in URGENT
                if (urgentOnly && !urgentRoute) {
                    HttpWriter.write(out, Response.error(503, tr("Robot occupé : réessaie dans un instant.")), false)
                    break
                }
                // Envoi d'un APK : seule route dont le corps (jusqu'à 64 Mo) va dans un fichier, lu par
                // la route elle-même plutôt qu'en mémoire. Un seul envoi à la fois ; la connexion est
                // fermée ensuite.
                if (head.method == "POST" && head.path == ApkUpload.PATH) {
                    val res = try {
                        router.upload(head, input, socket, proceed)
                    } catch (e: HttpError) {
                        Response.error(e.status, e.message ?: tr("Requête invalide"))
                    } catch (e: IOException) {
                        throw e
                    } catch (e: Throwable) {
                        onError("POST " + ApkUpload.PATH, e)
                        Response.error(500, tr("Erreur interne"))
                    }
                    HttpWriter.write(out, res, false)
                    break
                }
                // route urgente : petit corps, lu vite ; un Stop tient en quelques dizaines d'octets
                val maxBody = if (urgentRoute) URGENT_MAX_BODY else HttpParser.MAX_BODY
                val refusal = try {
                    HttpParser.checkLength(head, maxBody)
                    router.refuseBeforeBody(head)
                } catch (e: HttpError) {
                    Response.error(e.status, e.message ?: tr("Requête invalide"))
                }
                if (refusal != null) {
                    // corps non lu : connexion fermée après la réponse (un peu du corps est jeté d'abord, borné, pour
                    // que le client lise la réponse plutôt qu'une connexion coupée)
                    HttpWriter.write(out, refusal, false)
                    discard(input, socket, head)
                    break
                }
                proceed()
                if (urgentRoute) socket.soTimeout = TRIAGE_MS
                val req = try {
                    HttpParser.readBody(head, input, maxBody, if (urgentRoute) TRIAGE_MS * 1_000_000L else HttpParser.BODY_DEADLINE_NS)
                } catch (e: HttpError) {
                    HttpWriter.write(out, Response.error(e.status, e.message ?: tr("Requête invalide")), false)
                    break
                } catch (_: SocketTimeoutException) {
                    break
                }
                val res = try {
                    router.handle(req, socket)
                } catch (e: HttpError) {
                    Response.error(e.status, e.message ?: tr("Requête invalide"))
                } catch (e: Throwable) {
                    onError(req.method + " " + req.path.take(80), e)
                    Response.error(500, tr("Erreur interne"))
                }
                if (res.sse) {
                    handedOff = true
                    socket.soTimeout = 0
                    Thread({ hub.serve(socket) }, "toque-web-sse").apply { isDaemon = true; start() }
                    return
                }
                // servie par le tri, ou d'autres attendent un fil : on rend celui-ci au lieu de le garder pour un keep-alive
                val keep = req.keepAlive && served < MAX_PER_CONNECTION && res.status < 400 && !urgentOnly && pool.queue.isEmpty()
                HttpWriter.write(out, res, keep, head = req.method == "HEAD")
                if (!keep) break
                socket.soTimeout = IDLE_TIMEOUT_MS
            }
        } catch (_: IOException) {
            // client parti en cours de route : rien à signaler
        } catch (e: Throwable) {
            onError("connexion", e)
        } finally {
            open -= socket
            if (!handedOff) try { socket.close() } catch (_: Throwable) {}
        }
    }

    /** Jette ce qui reste du corps d'une requête refusée : [DISCARD_BYTES] ou [DISCARD_MS] au plus. */
    private fun discard(input: BufferedInputStream, socket: Socket, head: Head) {
        val len = (head.headers["content-length"]?.toIntOrNull() ?: 0).coerceAtMost(DISCARD_BYTES)
        if (len <= 0) return
        try {
            socket.soTimeout = DISCARD_MS
            val end = System.nanoTime() + DISCARD_MS * 1_000_000L
            val buf = ByteArray(4096)
            var left = len
            while (left > 0 && System.nanoTime() < end) {
                val n = input.read(buf, 0, minOf(buf.size, left))
                if (n < 0) break
                left -= n
            }
        } catch (_: IOException) {
        }
    }

    /** Fils de tri en cours (essais). */
    internal fun triaging(): Int = synchronized(perTriage) { perTriage.values.sum() }

    companion object {
        // un iPhone ouvre 6 connexions d'un coup : en refuser une, c'est une page sans mise en forme
        const val WORKERS = 9
        const val QUEUE = 24
        const val FIRST_TIMEOUT_MS = 10_000
        const val IDLE_TIMEOUT_MS = 3_000
        const val MAX_PER_CONNECTION = 200
        const val MAX_PER_IP = 7
        /** Tri : délai total de la requête (une commande tient en un paquet). */
        const val TRIAGE_MS = 1_000
        const val TRIAGE_WORKERS = 4
        const val TRIAGE_QUEUE = 16
        /** Commandes servies sur place par le tri : un Stop passe toujours. */
        val URGENT = setOf("/api/control", "/api/manual")
        /** Corps d'une route urgente (Stop, pause, réglage manuel : quelques dizaines d'octets). */
        const val URGENT_MAX_BODY = 4096
        /** Fils de tri qu'une même adresse peut occuper en même temps (sur [TRIAGE_WORKERS]). */
        const val MAX_TRIAGE_PER_IP = 2
        private const val DISCARD_BYTES = 16 * 1024
        private const val DISCARD_MS = 300
    }

    // HashMap sous verrou : ConcurrentHashMap.merge n'existe qu'à partir d'Android 7 (le robot est en Android 6)
    private val perIp = HashMap<String, Int>()

    private fun enter(ip: String): Boolean = synchronized(perIp) {
        val n = perIp[ip] ?: 0
        if (n >= MAX_PER_IP) false else { perIp[ip] = n + 1; true }
    }

    private fun leave(ip: String) = synchronized(perIp) {
        val n = (perIp[ip] ?: 0) - 1
        if (n > 0) perIp[ip] = n else perIp.remove(ip)
        Unit
    }

    private val perTriage = HashMap<String, Int>()

    private fun enterTriage(ip: String): Boolean = synchronized(perTriage) {
        val n = perTriage[ip] ?: 0
        if (n >= MAX_TRIAGE_PER_IP) false else { perTriage[ip] = n + 1; true }
    }

    private fun leaveTriage(ip: String) = synchronized(perTriage) {
        val n = (perTriage[ip] ?: 0) - 1
        if (n > 0) perTriage[ip] = n else perTriage.remove(ip)
        Unit
    }
}
