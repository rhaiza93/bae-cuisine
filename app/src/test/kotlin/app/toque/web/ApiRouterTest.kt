package app.toque.web

import app.toque.core.json.Json
import app.toque.core.json.obj
import app.toque.core.machine.LinkState
import app.toque.core.machine.Snapshot
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.util.zip.GZIPInputStream

class FakeJournal : Journal {
    val lines = ArrayList<Journal.Line>()
    override var days = 7
    override fun entries(min: Char, query: String, max: Int) =
        lines.asReversed().filter { "IAE".indexOf(it.level) >= "IAE".indexOf(min) && (query.isEmpty() || it.msg.contains(query)) }.take(max)
    override fun counts() = lines.groupingBy { it.level }.eachCount()
    override fun sizeBytes() = 4096L
    override fun fullText() = "Journal\n" + lines.joinToString("\n") { it.msg }
    override fun clear() = lines.clear()
    override fun add(level: Char, tag: String, msg: String) { lines += Journal.Line("2026-11-22 10:00:00.000", level, tag, msg) }
}

class FakeBackend : WebBackend {
    override val journal = FakeJournal()
    var snapshot = Snapshot(link = LinkState.READY, hasSample = true, bowlDetected = true, weightG = 120, actualTempC = 23)
    val big = Json.write(mapOf("recipes" to (1..400).map { mapOf("id" to "r$it", "title" to "Recette numéro $it", "keywords" to "farine sucre beurre") }))
        .toByteArray()
    override fun info() = mapOf("name" to "Toque", "recipes" to 400)
    override fun recipeList() = WebBackend.CachedJson(Response.gzip(big))
    override fun recipeDetail(id: String) = if (id == "tarte é") mapOf("id" to id, "steps" to emptyList<Any>()) else null
    override fun image(id: String, large: Boolean) = if (id == "r1") WebBackend.Image(byteArrayOf(1, 2, 3)) else null
    override fun asset(rel: String) = if (rel == "index.html") "<!doctype html>".toByteArray() else null
    override fun state() = StateJson.state(snapshot)
    override fun news() = mapOf("news" to listOf(mapOf("id" to "mc-9", "seen" to 1_766_000_000_000L)), "days" to 30, "max" to 12)
}

class ApiRouterTest {
    private val backend = FakeBackend()
    private val limiter = RateLimiter()
    private val pairing = Pairing(limiter)
    private val hub = EventHub()
    private val router = ApiRouter(backend, pairing, limiter, hub)
    private var server: WebServer? = null

    @After fun stop() { server?.stop() }

    private fun req(method: String, path: String, body: String? = null, token: String? = null, host: String = "192.168.1.20:8080",
                    type: String = "application/json", ip: String = "10.0.0.5", gzip: Boolean = false): Response {
        val q = path.indexOf('?')
        val h = HashMap<String, String>()
        h["host"] = host
        if (body != null) h["content-type"] = type
        if (token != null) h["authorization"] = "Bearer $token"
        if (gzip) h["accept-encoding"] = "gzip, deflate"
        return router.handle(Request(method, if (q < 0) path else path.substring(0, q), if (q < 0) emptyMap() else HttpParser.parseQuery(path.substring(q + 1)),
            h, (body ?: "").toByteArray(), ip))
    }

    private fun json(r: Response) = Json.parse(String(r.body, Charsets.UTF_8)).obj()
    private fun pair(ip: String = "10.0.0.5"): String = json(req("POST", "/api/pair", "{\"code\":\"${pairing.open()}\",\"device\":\"Mozilla/5.0 (iPhone; CPU iPhone OS 17_0)\"}", ip = ip))["token"] as String

    /** Un POST refusé pour son type (page piégée, text/plain) n'entame pas le quota de commandes du téléphone. */
    @Test fun aNonJsonPostDoesNotSpendTheCommandQuota() {
        val t = pair("10.0.0.7")
        repeat(120) { assertEquals(415, req("POST", "/api/control", "{}", type = "text/plain", ip = "10.0.0.7").status) }
        assertEquals(404, req("POST", "/api/sim", "{}", token = t, ip = "10.0.0.7").status)
    }

    /** Refus dès l'en-tête : une commande non appairée ; jamais l'appairage, l'envoi d'APK ni un téléphone appairé. */
    @Test fun anUnpairedCommandIsRefusedBeforeItsBody() {
        fun head(path: String, token: String? = null, method: String = "POST") = Head(method, path, emptyMap(),
            HashMap<String, String>().apply { put("host", "192.168.1.20:8080"); if (token != null) put("authorization", "Bearer $token") },
            "10.0.0.5", false)
        assertEquals(401, router.refuseBeforeBody(head("/api/control"))?.status)
        assertEquals(401, router.refuseBeforeBody(head("/api/cook", token = "faux"))?.status)
        assertEquals(null, router.refuseBeforeBody(head("/api/pair")))
        assertEquals(null, router.refuseBeforeBody(head(app.toque.core.update.ApkUpload.PATH)))
        assertEquals(null, router.refuseBeforeBody(head("/api/state", method = "GET")))
        assertEquals(null, router.refuseBeforeBody(head("/api/control", token = pair())))
    }

    private fun events(token: String?, ip: String): Socket {
        val s = Socket()
        val r = router.handle(Request("GET", "/api/events", if (token != null) mapOf("t" to token) else emptyMap(),
            hashMapOf("host" to "192.168.1.20:8080"), ByteArray(0), ip), s)
        assertTrue(r.sse)
        return s
    }

    /** Retirer un appareil ferme son flux en direct (et la priorité d'appairé qu'il gardait). */
    @Test fun revokingADeviceClosesItsLiveStream() {
        val a = pair(ip = "10.0.0.5"); val b = pair(ip = "10.0.0.6")
        val sa = events(a, "10.0.0.5"); val sb = events(b, "10.0.0.6"); val sc = events(null, "10.0.0.7")
        assertEquals(3, hub.count())
        // retiré depuis un autre téléphone
        val idA = json(req("GET", "/api/devices", token = b))["devices"].let { (it as List<*>).map { d -> (d as Map<*, *>) } }.first { it["self"] == false }["id"] as String
        assertEquals(200, req("POST", "/api/devices/revoke", "{\"id\":\"$idA\"}", token = b).status)
        assertEquals(2, hub.count())
        assertTrue("flux de l'appareil retiré fermé", sa.isClosed)
        assertFalse(sb.isClosed); assertFalse(sc.isClosed)
        // « me déconnecter »
        assertEquals(200, req("POST", "/api/pair/forget", "{}", token = b).status)
        assertTrue(sb.isClosed)
        assertEquals(1, hub.count())
        // retiré depuis l'écran du robot (Pairing.revoke direct)
        val c = pair(ip = "10.0.0.8")
        val s2 = events(c, "10.0.0.8")
        pairing.revoke(pairing.devices().single().id)
        assertTrue(s2.isClosed)
        assertFalse(sc.isClosed)
    }

    /** Gestion des appareils depuis le téléphone : liste (dernière utilisation, « ce téléphone »), retrait, « me déconnecter ». */
    @Test fun devicesCanBeListedRevokedAndLeft() {
        assertEquals(401, req("GET", "/api/devices").status)
        val a = pair("10.0.0.5")
        val b = pair("10.0.0.6")
        val list = json(req("GET", "/api/devices", token = a))["devices"] as List<*>
        assertEquals(2, list.size)
        val me = list.map { it.obj() }.single { it["self"] == true }
        val other = list.map { it.obj() }.single { it["self"] == false }
        assertTrue(me.containsKey("lastUsedAt") && me.containsKey("createdAt"))
        assertEquals(400, req("POST", "/api/devices/revoke", "{\"id\":\"x\"}", token = a).status)
        assertEquals(200, req("POST", "/api/devices/revoke", "{\"id\":\"${other["id"]}\"}", token = a).status)
        assertEquals(401, req("GET", "/api/devices", token = b).status)
        assertEquals(200, req("POST", "/api/pair/forget", "{}", token = a).status)
        assertEquals(401, req("GET", "/api/devices", token = a).status)
        assertTrue(backend.journal.lines.any { it.tag == "appairage" && it.msg.contains("retiré") })
    }

    /** Une rafale de codes faux depuis une adresse ne remplit pas le journal (une ligne par minute). */
    @Test fun wrongCodesAreLoggedOncePerMinutePerAddress() {
        pairing.open()
        val before = backend.journal.lines.size
        repeat(Pairing.FREE_FAILS) { req("POST", "/api/pair", "{\"code\":\"abcdef\"}", ip = "10.0.0.9") }
        assertEquals(1, backend.journal.lines.size - before)
    }

    @Test fun foreignHostRefused() {
        assertEquals(421, req("GET", "/api/info", host = "evil.example").status)
        assertEquals(421, req("GET", "/", host = "").status)
        assertEquals(200, req("GET", "/api/info", host = "localhost:8080").status)
    }

    @Test fun staticFiles() {
        val r = req("GET", "/")
        assertEquals(200, r.status)
        assertEquals("text/html; charset=utf-8", r.type)
        assertEquals("no-cache", r.headers["Cache-Control"])
        assertEquals(404, req("GET", "/nope.js").status)
        assertEquals(403, req("GET", "/..%2fAndroidManifest.xml").status)
        assertEquals(400, req("GET", "/index.html%00").status)
        assertEquals(405, req("POST", "/index.html", "{}").status)
    }

    @Test fun readRoutes() {
        assertEquals("Toque", json(req("GET", "/api/info"))["name"])
        val st = json(req("GET", "/api/state"))
        assertTrue(st.containsKey("run"))
        assertNull(st["run"])
        val m = st["machine"].obj()
        assertEquals(true, m["ready"]); assertEquals("ok", m["link"]); assertEquals(120L, (m["weightG"] as Number).toLong())
        assertEquals(200, req("GET", "/api/recipes/tarte%20%C3%A9").status)
        assertEquals(404, req("GET", "/api/recipes/inconnue").status)
        val img = req("GET", "/api/image/r1?s=l")
        assertEquals(200, img.status)
        // pas « immutable » sous une adresse fixe : une photo remplacée par une synchro revient en un jour
        assertEquals("public, max-age=86400", img.headers["Cache-Control"])
        assertEquals(404, req("GET", "/api/image/r2").status)
        assertEquals(404, req("GET", "/api/sim").status)
        assertEquals(401, req("GET", "/api/notes").status)   // notes personnelles : téléphone appairé seulement
        // nouveautés Lidl : publiques comme la liste des recettes (aucune donnée personnelle, pas filtrées par le profil)
        val n = req("GET", "/api/news")
        assertEquals(200, n.status)
        assertEquals("mc-9", (json(n)["news"] as List<*>).single().obj()["id"])
        assertEquals(30L, json(n)["days"])
    }

    @Test fun recipesGzipWhenAccepted() {
        val plain = req("GET", "/api/recipes")
        assertNull(plain.headers["Content-Encoding"])
        val gz = req("GET", "/api/recipes", gzip = true)
        assertEquals("gzip", gz.headers["Content-Encoding"])
        assertTrue(gz.body.size < plain.body.size / 3)
        assertEquals(String(plain.body), GZIPInputStream(gz.body.inputStream()).readBytes().toString(Charsets.UTF_8))
    }

    @Test fun postNeedsJsonAndPairing() {
        assertEquals(415, req("POST", "/api/cook", "{}", type = "text/plain").status)
        assertEquals(401, req("POST", "/api/cook", "{\"id\":\"x\"}").status)
        assertEquals(401, req("GET", "/api/logs").status)
        assertEquals(401, req("GET", "/api/logs/export").status)
        assertEquals(401, req("GET", "/api/logs", token = "forged").status)
        assertEquals(403, req("POST", "/api/pair", "{\"code\":\"abcd\"}").status)
        assertEquals(405, req("PUT", "/api/info").status)
    }

    /** Une commande que le robot ne traite pas répond 404, plus « pas encore sur le robot » (501) : elles y sont toutes. */
    @Test fun unknownCommandsAre404OncePaired() {
        val t = pair()
        for (p in listOf("/api/cook", "/api/control", "/api/manual", "/api/tare", "/api/favorite", "/api/sim"))
            assertEquals(p, 404, req("POST", p, "{\"action\":\"stop\"}", token = t).status)
    }

    @Test fun journalRoutes() {
        val t = pair()
        assertTrue(backend.journal.lines.any { it.tag == "appairage" && it.msg.contains("iPhone") })
        backend.journal.add('E', "machine", "surchauffe")
        val logs = json(req("GET", "/api/logs?min=A&max=10", token = t))
        val entries = logs["entries"] as List<*>
        assertEquals("surchauffe", (entries[0] as Map<*, *>)["msg"])
        assertEquals(1L, (logs["counts"].obj()["E"] as Number).toLong())
        assertEquals(7L, (logs["days"] as Number).toLong())
        assertEquals(4L, (logs["sizeKB"] as Number).toLong())

        val ex = req("GET", "/api/logs/export", token = t)
        assertTrue(ex.headers["Content-Disposition"]!!.matches(Regex("attachment; filename=\"journal-robot-\\d{4}-\\d{2}-\\d{2}-\\d{4}\\.txt\"")))
        assertEquals(Response.TEXT, ex.type)

        assertEquals(400, req("POST", "/api/logs/settings", "{\"days\":0}", token = t).status)
        assertEquals(400, req("POST", "/api/logs/settings", "{\"days\":\"x\"}", token = t).status)
        assertEquals(200, req("POST", "/api/logs/settings", "{\"days\":30}", token = t).status)
        assertEquals(30, backend.journal.days)

        assertEquals(200, req("POST", "/api/logs", "{\"level\":\"E\",\"msg\":\"TypeError\",\"where\":\"app.js\"}", token = t).status)
        assertTrue(backend.journal.lines.any { it.level == 'E' && it.tag == "téléphone" && it.msg == "TypeError (app.js)" })
        repeat(19) { req("POST", "/api/logs", "{\"msg\":\"x\"}", token = t) }
        assertEquals(429, req("POST", "/api/logs", "{\"msg\":\"x\"}", token = t).status)

        assertEquals(200, req("POST", "/api/logs/clear", "{}", token = t).status)
        assertEquals(1, backend.journal.lines.size)
    }

    @Test fun rateLimits() {
        pairing.open()
        repeat(Pairing.FREE_FAILS + 1) { req("POST", "/api/pair", "{}", ip = "10.9.9.9") }   // échecs puis ralenti : jamais 500
        assertEquals(429, req("POST", "/api/pair", "{}", ip = "10.9.9.9").status)
        repeat(900 - (Pairing.FREE_FAILS + 2)) { req("GET", "/api/info", ip = "10.9.9.9") }
        assertEquals(429, req("GET", "/api/info", ip = "10.9.9.9").status)
        assertEquals(200, req("GET", "/api/info", ip = "10.9.9.8").status)
    }

    @Test fun badBodyIsEmptyObject() {
        assertTrue(ApiRouter.parseBody("[".repeat(50_000).toByteArray()).isEmpty())
        assertTrue(ApiRouter.parseBody("not json".toByteArray()).isEmpty())
        assertTrue(ApiRouter.parseBody("[1,2]".toByteArray()).isEmpty())
        assertEquals("1", ApiRouter.parseBody("{\"a\":\"1\"}".toByteArray())["a"])
    }

    // ---------------------------------------------------------------- vrai serveur sur un port libre (jamais 8090)

    private fun startServer(): Int {
        val s = WebServer(router, hub) { _, e -> throw AssertionError(e) }
        s.start(0)
        server = s
        return s.port
    }

    private fun rawGet(port: Int, path: String): Pair<Socket, BufferedReader> {
        val sock = Socket()
        sock.connect(InetSocketAddress("127.0.0.1", port), 2000)
        sock.soTimeout = 3000
        sock.getOutputStream().write("GET $path HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n".toByteArray())
        return sock to BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
    }

    @Test fun realServerKeepAliveAndErrors() {
        val port = startServer()
        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 3000
            val out = sock.getOutputStream()
            out.write("GET /api/info HTTP/1.1\r\nHost: localhost\r\n\r\nGET /api/state HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".toByteArray())
            val text = sock.getInputStream().readBytes().toString(Charsets.UTF_8)
            assertEquals(2, Regex("HTTP/1.1 200 OK").findAll(text).count())
            assertTrue(text.contains("\"name\":\"Toque\""))
            assertTrue(text.contains("\"machine\":{"))
        }
        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 3000
            sock.getOutputStream().write("POST /api/logs HTTP/1.1\r\nHost: localhost\r\nContent-Length: 999999\r\n\r\n".toByteArray())
            val text = sock.getInputStream().readBytes().toString(Charsets.UTF_8)
            assertTrue(text, text.startsWith("HTTP/1.1 413"))
        }
    }

    @Test fun sseStreamsAndLimits() {
        val port = startServer()
        hub.publish(Json.write(backend.state()))
        val open = ArrayList<Socket>()
        try {
            repeat(EventHub.MAX_PER_DEVICE) {
                val (s, r) = rawGet(port, "/api/events")
                open += s
                assertEquals("HTTP/1.1 200 OK", r.readLine())
                var line: String
                do { line = r.readLine() } while (!line.startsWith("data: "))
                assertTrue(line.contains("\"machine\""))
            }
            // flux de trop du même appareil, les autres étant récents : refusé avant tout envoi
            val (s5, r5) = rawGet(port, "/api/events")
            open += s5
            assertTrue(r5.readLine().startsWith("HTTP/1.1 503"))
            assertEquals(EventHub.MAX_PER_DEVICE, hub.count())
            // les autres requêtes passent toujours
            val (s6, r6) = rawGet(port, "/api/state")
            open += s6
            assertTrue(r6.readLine().startsWith("HTTP/1.1 200"))
        } finally {
            open.forEach { it.close() }
        }
        val deadline = System.currentTimeMillis() + 3000
        hub.publish("{\"x\":1}")   // écrit sur les sockets fermées → les flux se libèrent
        while (hub.count() > 0 && System.currentTimeMillis() < deadline) { hub.publish("{\"x\":" + System.nanoTime() + "}"); Thread.sleep(20) }
        assertEquals(0, hub.count())
    }
}
