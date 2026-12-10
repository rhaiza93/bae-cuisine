package app.toque.web

import app.toque.core.i18n.tr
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
 */
class WebServer(
    private val router: ApiRouter,
    private val hub: EventHub,
    private val onError: (String, Throwable) -> Unit,
) {
    private var server: ServerSocket? = null
    private var acceptThread: Thread? = null
    // core = max : sinon un ThreadPoolExecutor n'ajoute des fils qu'une fois la file pleine ; les fils inactifs s'arrêtent
    private val pool = ThreadPoolExecutor(WORKERS, WORKERS, 30, TimeUnit.SECONDS, ArrayBlockingQueue(QUEUE)) { r ->
        Thread(r, "toque-web").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }
    }.apply { allowCoreThreadTimeOut(true) }
    @Volatile var port: Int = 0
        private set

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
        try { s.close() } catch (_: Throwable) {}
        hub.stop()
        pool.shutdownNow()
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
        try {
            pool.execute { try { connection(socket) } finally { leave(ip) } }
        } catch (_: RejectedExecutionException) {
            leave(ip)
            // saturé : on refuse proprement plutôt que d'empiler les connexions en mémoire
            try {
                socket.soTimeout = 1000
                HttpWriter.write(socket.getOutputStream(), Response.error(503, tr("Robot occupé : réessaie dans un instant.")), false)
            } catch (_: Throwable) {
            }
            try { socket.close() } catch (_: Throwable) {}
        }
    }

    private fun connection(socket: Socket) {
        var handedOff = false
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = FIRST_TIMEOUT_MS
            val input = BufferedInputStream(socket.getInputStream(), 8192)
            val out = BufferedOutputStream(socket.getOutputStream(), 16384)
            val ip = socket.inetAddress?.hostAddress ?: "?"
            var served = 0
            while (served < MAX_PER_CONNECTION) {
                val req = try {
                    HttpParser.read(input, ip) ?: break
                } catch (e: HttpError) {
                    HttpWriter.write(out, Response.error(e.status, e.message ?: tr("Requête invalide")), false)
                    break
                } catch (_: SocketTimeoutException) {
                    break
                }
                served++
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
                val keep = req.keepAlive && served < MAX_PER_CONNECTION && res.status < 400
                HttpWriter.write(out, res, keep, head = req.method == "HEAD")
                if (!keep) break
                socket.soTimeout = IDLE_TIMEOUT_MS
            }
        } catch (_: IOException) {
            // client parti en cours de route : rien à signaler
        } catch (e: Throwable) {
            onError("connexion", e)
        } finally {
            if (!handedOff) try { socket.close() } catch (_: Throwable) {}
        }
    }

    companion object {
        // un iPhone ouvre 6 connexions d'un coup : en refuser une, c'est une page sans mise en forme
        const val WORKERS = 9
        const val QUEUE = 24
        const val FIRST_TIMEOUT_MS = 10_000
        const val IDLE_TIMEOUT_MS = 3_000
        const val MAX_PER_CONNECTION = 200
        const val MAX_PER_IP = 7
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
}
