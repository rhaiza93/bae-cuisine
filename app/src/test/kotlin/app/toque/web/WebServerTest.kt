package app.toque.web

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket

/** Fils de travail tous pris par des connexions lentes : un Stop ne fait pas la queue derrière elles. */
class WebServerTest {
    private val limiter = RateLimiter()
    private val pairing = Pairing(limiter)
    private var now = 1_000_000L
    private val hub = EventHub(clock = { now })
    private val router = ApiRouter(FakeBackend(), pairing, limiter, hub)
    private var server: WebServer? = null
    private val clients = ArrayList<Socket>()

    @After fun clean() {
        server?.stop()
        for (c in clients) try { c.close() } catch (_: Throwable) {}
    }

    private fun start(workers: Int, queue: Int): Int {
        val s = WebServer(router, hub, workers = workers, queue = queue) { _, e -> throw AssertionError(e) }
        s.start(0)
        server = s
        return s.port
    }

    private fun connect(port: Int): Socket = Socket().also {
        it.connect(InetSocketAddress("127.0.0.1", port), 2000)
        it.soTimeout = 3000
        clients += it
    }

    /** Envoie une requête et lit le statut. */
    private fun send(sock: Socket, port: Int, method: String, path: String, body: String? = null): Int {
        val b = body ?: ""
        val head = "$method $path HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n" +
            (if (body != null) "Content-Type: application/json\r\nContent-Length: ${b.toByteArray().size}\r\n" else "") + "\r\n"
        sock.getOutputStream().write((head + b).toByteArray())
        val r = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
        return r.readLine().split(" ")[1].toInt()
    }

    @Test fun aStopNeverWaitsBehindSlowConnections() {
        val port = start(workers = 2, queue = 24)
        connect(port); connect(port)                  // les deux fils de travail attendent un en-tête (10 s)
        Thread.sleep(150)
        val t0 = System.currentTimeMillis()
        // non appairé : 401, mais **servi** tout de suite, pas mis en file derrière les connexions lentes
        assertEquals(401, send(connect(port), port, "POST", "/api/control", "{\"action\":\"stop\"}"))
        assertTrue("servi sans attendre les connexions lentes", System.currentTimeMillis() - t0 < 1500)
    }

    @Test fun anOrdinaryRequestIsQueuedNotRefused() {
        val port = start(workers = 1, queue = 24)
        val slow = connect(port)                      // occupe le seul fil…
        Thread.sleep(150)
        val page = connect(port).apply { soTimeout = 15_000 }
        page.getOutputStream().write("GET /api/info HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n".toByteArray())
        Thread.sleep(150)
        slow.close()                                  // … puis le libère
        val r = BufferedReader(InputStreamReader(page.getInputStream(), Charsets.UTF_8))
        assertEquals("trié puis mis en file, pas refusé", 200, r.readLine().split(" ")[1].toInt())
    }

    private fun token() = (pairing.attempt("ip-test", pairing.open(), "x") as Pairing.Result.Paired).token
    private fun reader(sock: Socket) = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))

    /**
     * « Expect: 100-continue » reçoit sa réponse intermédiaire avant que le corps soit envoyé (sans quoi curl attend
     * une seconde), mais seulement une fois la requête admise : un non appairé reçoit son 401 sans invitation.
     */
    @Test fun expectContinueIsAnsweredOnlyOnceAdmitted() {
        val port = start(workers = WebServer.WORKERS, queue = WebServer.QUEUE)
        val body = "{\"action\":\"stop\"}"
        fun head(auth: String) = ("POST /api/control HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nContent-Type: application/json\r\n" +
            "Content-Length: ${body.length}\r\nExpect: 100-continue\r\n$auth\r\n").toByteArray()
        val sock = connect(port)
        sock.getOutputStream().write(head("Authorization: Bearer ${token()}\r\n"))
        val r = reader(sock)
        assertEquals("HTTP/1.1 100 Continue", r.readLine())
        assertEquals("", r.readLine())
        sock.getOutputStream().write(body.toByteArray())
        val answer = r.readLine()
        assertTrue(answer, answer.startsWith("HTTP/1.1 ") && !answer.startsWith("HTTP/1.1 401"))
        val other = connect(port)
        other.getOutputStream().write(head(""))
        assertTrue("401 sans 100 Continue", reader(other).readLine().startsWith("HTTP/1.1 401"))
    }

    /** Une commande non appairée est refusée dès l'en-tête : un corps annoncé, jamais envoyé, ne garde pas le fil. */
    @Test fun anUnpairedCommandIsRefusedFromItsHead() {
        val port = start(workers = WebServer.WORKERS, queue = WebServer.QUEUE)
        for (path in listOf("/api/control", "/api/manual", "/api/cook")) {
            val sock = connect(port)
            val t0 = System.currentTimeMillis()
            sock.getOutputStream().write(("POST $path HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nContent-Type: application/json\r\n" +
                "Content-Length: ${WebServer.URGENT_MAX_BODY}\r\n\r\n{").toByteArray())
            assertTrue(path, reader(sock).readLine().startsWith("HTTP/1.1 401"))
            assertTrue("$path : sans attendre le corps", System.currentTimeMillis() - t0 < 800)
        }
    }

    /** Corps d'une route urgente plafonné (petite taille, délai court), même pour un téléphone appairé. */
    @Test fun anUrgentRouteBodyIsSmallAndQuick() {
        val port = start(workers = WebServer.WORKERS, queue = WebServer.QUEUE)
        val t = token()
        val big = connect(port)
        big.getOutputStream().write(("POST /api/control HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nContent-Type: application/json\r\n" +
            "Authorization: Bearer $t\r\nContent-Length: ${WebServer.URGENT_MAX_BODY + 1}\r\n\r\n").toByteArray())
        assertTrue(reader(big).readLine().startsWith("HTTP/1.1 413"))
        // corps au compte-gouttes : la connexion est rendue en un délai court, pas en 10 s
        val slow = connect(port).apply { soTimeout = 8000 }
        val t0 = System.currentTimeMillis()
        slow.getOutputStream().write(("POST /api/control HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nContent-Type: application/json\r\n" +
            "Authorization: Bearer $t\r\nContent-Length: 200\r\n\r\n{").toByteArray())
        val end = try { slow.getInputStream().read() } catch (_: java.io.IOException) { -1 }
        assertTrue("réponse ou fermeture", end == -1 || end == 'H'.code)
        assertTrue("en ${System.currentTimeMillis() - t0} ms", System.currentTimeMillis() - t0 < WebServer.TRIAGE_MS * 3L)
    }

    /** Une même adresse n'occupe pas tous les fils de tri ; le reste de ses connexions attend en file. */
    @Test fun oneAddressCannotHoldEveryTriageThread() {
        val port = start(workers = 1, queue = 24)
        connect(port)                                 // occupe le seul fil de travail
        Thread.sleep(150)
        repeat(WebServer.TRIAGE_WORKERS) { connect(port) }   // muettes : passent par le tri
        Thread.sleep(150)
        assertEquals(WebServer.MAX_TRIAGE_PER_IP, server!!.triaging())
    }

    /** Un téléphone en veille garde ses flux morts : après MIN_AGE_MS, le plus ancien de cet appareil cède sa place. */
    @Test fun anOldStreamOfTheSameDeviceMakesRoomForANewOne() {
        val a = Socket(); val b = Socket(); val c = Socket()
        assertTrue(hub.reserve("ip1", a))
        assertTrue(hub.reserve("ip1", b))
        assertFalse("flux récents : pas de chasse entre onglets", hub.reserve("ip1", c))
        now += EventHub.MIN_AGE_MS
        assertTrue("le plus ancien flux de cet appareil est fermé", hub.reserve("ip1", c))
        assertTrue(a.isClosed)
        assertFalse(b.isClosed)
        assertEquals(EventHub.MAX_PER_DEVICE, hub.count())
    }

    @Test fun aFullHubClosesTheOldestStream() {
        val s = (0 until EventHub.MAX_STREAMS).map { Socket().also { x -> assertTrue(hub.reserve("ip$it", x)) } }
        assertFalse(hub.reserve("ip-new", Socket()))
        now += EventHub.MIN_AGE_MS
        assertTrue(hub.reserve("ip-new", Socket()))
        assertTrue(s[0].isClosed)
        assertEquals(EventHub.MAX_STREAMS, hub.count())
    }

    /** Le fil d'un flux fermé pour faire de la place s'arrête tout de suite (sinon les fils s'accumulent). */
    @Test fun anEvictedStreamThreadStopsAtOnce() {
        val srv = java.net.ServerSocket(0)
        try {
            val client = Socket("127.0.0.1", srv.localPort).also { clients += it }
            val side = srv.accept().also { clients += it }
            assertTrue(hub.reserve("ip1", side))
            val t = Thread { hub.serve(side) }.apply { isDaemon = true; start() }
            Thread.sleep(100)
            now += EventHub.MIN_AGE_MS
            assertTrue(hub.reserve("ip1", Socket()))
            assertTrue(hub.reserve("ip1", Socket()))
            t.join(2000)
            assertFalse("fil arrêté", t.isAlive)
            assertTrue(client.isConnected)
        } finally {
            srv.close()
        }
    }

    /** Un appareil non appairé ne chasse jamais le flux d'un téléphone appairé. */
    @Test fun anUnpairedDeviceNeverEvictsAPairedStream() {
        val paired = (0 until EventHub.MAX_STREAMS).map { Socket().also { x -> assertTrue(hub.reserve("ip$it", x, paired = true)) } }
        now += EventHub.MIN_AGE_MS
        assertFalse(hub.reserve("intrus", Socket(), paired = false))
        assertTrue(paired.none { it.isClosed })
        // un appairé trouve encore sa place (flux ancien d'un autre appairé)
        assertTrue(hub.reserve("ip-new", Socket(), paired = true))
    }

    /** Un téléphone appairé reprend la place d'un flux non appairé, même récent. */
    @Test fun aPairedPhoneTakesThePlaceOfAnUnpairedStream() {
        val free = (0 until EventHub.MAX_STREAMS).map { Socket().also { x -> assertTrue(hub.reserve("ip$it", x, paired = false)) } }
        assertTrue(hub.reserve("phone", Socket(), paired = true))
        assertTrue(free[0].isClosed)
        // un non appairé ne chasse un autre non appairé qu'après MIN_AGE_MS
        assertFalse(hub.reserve("intrus", Socket(), paired = false))
    }

    @Test fun aSilentClientIsClosedByTheTriage() {
        val port = start(workers = 1, queue = 24)
        connect(port)
        Thread.sleep(150)
        val mute = connect(port)
        val t0 = System.currentTimeMillis()
        assertEquals("fermé, sans réponse", -1, mute.getInputStream().read())
        assertTrue(System.currentTimeMillis() - t0 < WebServer.TRIAGE_MS + 1500)
    }
}
