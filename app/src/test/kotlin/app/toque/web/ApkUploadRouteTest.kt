package app.toque.web

import app.toque.core.json.Json
import app.toque.core.json.obj
import app.toque.core.update.ApkArchive
import app.toque.core.update.ApkFacts
import app.toque.core.update.ApkUpload
import app.toque.core.update.UploadSlot
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Envoi d'un APK depuis l'interface web : POST /api/update (corps brut écrit dans un fichier) et GET /api/update. */
class ApkUploadRouteTest {
    private val cert = "c".repeat(64)
    private val dir = File(System.getProperty("java.io.tmpdir"), "bae-route-test-" + System.nanoTime())

    /** Faux PackageManager : le nom de la première entrée de l'archive dit ce qu'elle contient. */
    private inner class FakeHost : UpdateHost {
        var inspected = 0
        var inspectError: Throwable? = null
        var installedError: Throwable? = null
        override val dir: File get() = this@ApkUploadRouteTest.dir
        override fun installed(): ApkFacts {
            installedError?.let { throw it }
            return ApkFacts("app.toque", 13, "1.4.0", setOf(cert))
        }
        override fun inspect(file: File): ApkFacts? {
            inspected++
            inspectError?.let { throw it }
            val first = try { ZipFile(file).use { it.entries().nextElement().name } } catch (_: Exception) { return null }
            return when (first) {
                "A" -> ApkFacts("app.toque", 14, "1.5.0", setOf(cert))
                "K" -> ApkFacts("app.toque", 14, "1.5.0", setOf("d".repeat(64)))   // autre clé
                else -> null
            }
        }
    }

    private val host = FakeHost()
    private val slot = UploadSlot()
    private val backend = FakeBackend()
    private val limiter = RateLimiter()
    private val pairing = Pairing(limiter)
    private val hub = EventHub()
    /** Budget de décompression réduit (8 Mo) : une bombe ZIP de test reste petite. */
    private val router = ApiRouter(backend, pairing, limiter, hub,
        updates = ApkUploadRoute(slot, host, ApkArchive.Limits(maxBytes = 8L * 1024 * 1024)))
    private var server: WebServer? = null
    private val clients = ArrayList<Socket>()

    @After fun clean() {
        server?.stop()
        for (c in clients) try { c.close() } catch (_: Throwable) {}
        dir.deleteRecursively()
    }

    private fun token(): String {
        val code = pairing.open()
        val r = router.handle(Request("POST", "/api/pair", emptyMap(), mapOf("host" to "127.0.0.1", "content-type" to "application/json"),
            "{\"code\":\"$code\",\"device\":\"Mozilla/5.0 (Windows NT 10.0; Win64; x64)\"}".toByteArray(), "10.0.0.9"))
        return Json.parse(String(r.body, Charsets.UTF_8)).obj()["token"] as String
    }

    private fun raw(body: ByteArray, token: String?, type: String? = ApkUpload.TYPE, length: String? = body.size.toString()): ByteArray {
        val head = StringBuilder("POST /api/update HTTP/1.1\r\nHost: 192.168.1.20:8080\r\n")
        if (type != null) head.append("Content-Type: $type\r\n")
        if (length != null) head.append("Content-Length: $length\r\n")
        if (token != null) head.append("Authorization: Bearer $token\r\n")
        head.append("\r\n")
        return head.toString().toByteArray() + body
    }

    /** Comme WebServer : l'en-tête est lu, puis la route lit elle-même le corps. */
    private fun upload(bytes: ByteArray): Response = upload(ByteArrayInputStream(bytes))
    /** « 100 Continue » envoyés : seulement une fois tous les contrôles passés, juste avant de lire le corps. */
    private var continues = 0
    private fun upload(input: InputStream): Response {
        val head = HttpParser.readHead(input, "10.0.0.9")!!
        return router.upload(head, input, null) { continues++ }
    }

    private fun json(r: Response) = Json.parse(String(r.body, Charsets.UTF_8)).obj()
    private fun status(token: String?): Response = router.handle(Request("GET", "/api/update", emptyMap(),
        HashMap<String, String>().apply { put("host", "127.0.0.1"); if (token != null) put("authorization", "Bearer $token") }, ByteArray(0), "10.0.0.9"))
    /** Vraie archive (entrée non compressée de [n] octets, nommée [first]) : elle passe le contrôle d'archive. */
    private fun apk(n: Int = 1000, first: Char = 'A'): ByteArray {
        val data = ByteArray(n) { (it % 251).toByte() }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            val e = ZipEntry(first.toString()).apply { method = ZipEntry.STORED; size = n.toLong(); compressedSize = n.toLong(); crc = CRC32().apply { update(data) }.value }
            z.putNextEntry(e); z.write(data); z.closeEntry()
        }
        return out.toByteArray()
    }
    private fun files() = dir.listFiles()?.toList().orEmpty()

    /** « 100 Continue » n'invite à envoyer 64 Mo qu'un appareil appairé dont l'envoi sera lu. */
    @Test fun continueOnlyOnceTheUploadIsAccepted() {
        upload(raw(apk(), token = null))
        val t = token()
        upload(raw(apk(), t, type = "application/octet-stream"))
        upload(raw(apk(), t, length = (ApkUpload.MAX_BYTES + 1).toString()))
        assertEquals("aucun refus n'invite à envoyer", 0, continues)
        assertEquals(202, upload(raw(apk(), t)).status)
        assertEquals(1, continues)
        assertEquals("second envoi : 409, sans invitation", 409, upload(raw(apk(), t)).status)
        assertEquals(1, continues)
    }

    @Test fun nonAppaireRefuse() {
        assertEquals(401, upload(raw(apk(), token = null)).status)
        assertEquals(401, upload(raw(apk(), token = "faux")).status)
        assertEquals(UploadSlot.State.IDLE, slot.state)
        assertTrue(files().isEmpty())
        assertEquals(401, status(null).status)
    }

    @Test fun mauvaisTypeRefuse() {
        val t = token()
        assertEquals(415, upload(raw(apk(), t, type = "application/octet-stream")).status)
        assertEquals(415, upload(raw(apk(), t, type = null)).status)
        assertEquals(UploadSlot.State.IDLE, slot.state)
    }

    @Test fun sansLongueurRefuse() {
        assertEquals(411, upload(raw(apk(), token(), length = null)).status)
        assertEquals(UploadSlot.State.IDLE, slot.state)
    }

    @Test fun tropGrosRefuseSansLireLeCorps() {
        val r = upload(raw(apk(10), token(), length = (ApkUpload.MAX_BYTES + 1).toString()))
        assertEquals(413, r.status)
        assertEquals(0, host.inspected)
        assertTrue(files().isEmpty())
        assertEquals(UploadSlot.State.IDLE, slot.state)
    }

    @Test fun envoiCorrectEnAttenteDeConfirmation() {
        val t = token()
        val body = apk(300_000)   // bien au-delà des 100 Ko des autres routes
        val r = upload(raw(body, t))
        assertEquals(202, r.status)
        val v = json(r)
        assertEquals("waiting", v["state"])
        assertEquals("1.5.0", v["version"])
        // L'envoyeur est nommé comme dans la liste des appareils appairés (ici un PC). Ce que la fenêtre de
        // confirmation doit surtout prouver, c'est que l'APK porte la même clé de signature que l'appli
        // installée — et qu'un appui a eu lieu sur le robot.
        assertEquals("Ordinateur", v["device"])
        assertEquals(ApkUpload.sha256(body), v["sha256"])
        assertEquals(1, files().size)
        assertTrue(files()[0].readBytes().contentEquals(body))
        assertEquals(UploadSlot.State.WAITING, slot.state)
        val s = status(t)
        assertEquals(200, s.status)
        assertEquals("waiting", json(s)["state"])
        assertTrue("noté dans le journal", backend.journal.lines.any { it.msg.contains("1.5.0") })
    }

    @Test fun secondEnvoiRefusePendantLAttente() {
        val t = token()
        assertEquals(202, upload(raw(apk(), t)).status)
        val second = upload(raw(apk(), t))
        assertEquals(409, second.status)
        assertEquals("waiting", json(status(t))["state"])
        assertEquals(1, host.inspected)
    }

    @Test fun apkSigneParUneAutreCleRefuseEtEfface() {
        val t = token()
        val r = upload(raw(apk(first = 'K'), t))
        assertEquals(422, r.status)
        assertTrue(json(r)["error"].toString().contains("autre clé"))
        assertTrue(files().isEmpty())
        val s = json(status(t))
        assertEquals("refused", s["state"])
        assertTrue(s["reason"].toString().contains("autre clé"))
        assertEquals("place libre après un refus", 202, upload(raw(apk(), t)).status)
    }

    @Test fun fichierIllisibleRefuse() {
        val r = upload(raw(apk(first = 'Z'), token()))
        assertEquals(422, r.status)
        assertTrue(files().isEmpty())
    }

    @Test fun pasUneArchiveRefuseeSansPackageManager() {
        val r = upload(raw(ByteArray(1000) { 'A'.code.toByte() }, token()))
        assertEquals(422, r.status)
        assertEquals(0, host.inspected)
        assertTrue(files().isEmpty())
    }

    @Test fun bombeZipRefuseeAvantPackageManager() {
        val t = token()
        val bomb = ByteArrayOutputStream().also { o ->
            ZipOutputStream(o).use { z -> z.putNextEntry(ZipEntry("A")); z.write(ByteArray(10 * 1024 * 1024)); z.closeEntry() }
        }.toByteArray()
        assertTrue("petite une fois compressée", bomb.size < 100_000)
        val r = upload(raw(bomb, t))
        assertEquals(422, r.status)
        assertTrue(json(r)["error"].toString(), json(r)["error"].toString().contains("décompressée"))
        assertEquals("jamais confiée à PackageManager", 0, host.inspected)
        assertTrue(files().isEmpty())
        assertEquals("refused", json(status(t))["state"])
        assertEquals("place libre", 202, upload(raw(apk(), t)).status)
    }

    @Test fun erreurGraveDePackageManagerLibereLaPlace() {
        val t = token()
        host.inspectError = StackOverflowError()
        val r = upload(raw(apk(), t))
        assertEquals(422, r.status)
        assertTrue(json(r)["error"].toString().contains("Vérification impossible"))
        assertTrue("fichier effacé", files().isEmpty())
        assertEquals(UploadSlot.State.REFUSED, slot.state)
        host.inspectError = null
        assertEquals("place libre", 202, upload(raw(apk(), t)).status)
    }

    @Test fun appliInstalleeIllisibleLibereLaPlace() {
        val t = token()
        host.installedError = IllegalStateException("PackageManager mort")
        val r = upload(raw(apk(), t))
        assertEquals(422, r.status)
        assertTrue(files().isEmpty())
        assertEquals(UploadSlot.State.REFUSED, slot.state)
    }

    @Test fun envoiIncompletRefuseEtEfface() {
        val t = token()
        val full = raw(apk(10), t, length = "1000")
        val r = upload(full)
        assertEquals(400, r.status)
        assertTrue(files().isEmpty())
        assertEquals(UploadSlot.State.IDLE, slot.state)
        assertEquals(202, upload(raw(apk(), t)).status)
    }

    @Test fun lesAutresRoutesGardentLeurPlafondDe100Ko() {
        val big = "{\"x\":\"" + "a".repeat(HttpParser.MAX_BODY) + "\"}"
        val input = ByteArrayInputStream(("POST /api/notes HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\nContent-Length: ${big.length}\r\n\r\n$big").toByteArray())
        try {
            HttpParser.read(input, "10.0.0.9")
            throw AssertionError("413 attendu")
        } catch (e: HttpError) {
            assertEquals(413, e.status)
        }
    }

    // ------------------------------------------------------------------ par le vrai serveur

    private fun start(): Int {
        val s = WebServer(router, hub) { _, e -> throw AssertionError(e) }
        s.start(0)
        server = s
        return s.port
    }

    private fun connect(port: Int): Socket = Socket().also {
        it.connect(InetSocketAddress("127.0.0.1", port), 2000)
        it.soTimeout = 3000
        clients += it
    }

    private fun statusLine(sock: Socket): Int = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8)).readLine().split(" ")[1].toInt()

    @Test fun envoiParLeServeur() {
        val port = start()
        val t = token()
        val sock = connect(port)
        sock.getOutputStream().write(raw(apk(500_000), t))
        assertEquals(202, statusLine(sock))
        assertEquals(UploadSlot.State.WAITING, slot.state)
    }

    /** Un envoi lent (client qui n'envoie plus rien) n'empêche pas un Stop d'arriver. */
    @Test fun unEnvoiLentNeBloquePasLeStop() {
        val port = start()
        val t = token()
        val slow = connect(port)
        val all = raw(apk(2_000_000), t)
        slow.getOutputStream().write(all, 0, all.size - 1_900_000)   // en-tête et début du corps, puis plus rien
        val started = System.currentTimeMillis() + 2000
        while (slot.state != UploadSlot.State.RECEIVING && System.currentTimeMillis() < started) Thread.sleep(10)
        assertEquals("envoi en cours de réception", UploadSlot.State.RECEIVING, slot.state)
        val t0 = System.currentTimeMillis()
        val (control, _) = send(connect(port), port, "{\"action\":\"stop\"}")
        assertEquals("traitée (refus d'appairage), pas bloquée par l'envoi", 401, control)
        assertTrue(System.currentTimeMillis() - t0 < 2000)
        assertEquals("l'envoi lent garde sa place", UploadSlot.State.RECEIVING, slot.state)
        val busy = connect(port)
        busy.getOutputStream().write(raw(apk(), t))
        assertEquals("un second envoi est refusé tout de suite", 409, statusLine(busy))
        slow.close()
        val end = System.currentTimeMillis() + 3000
        while (slot.state == UploadSlot.State.RECEIVING && System.currentTimeMillis() < end) Thread.sleep(20)
        assertFalse("client parti : place libérée", slot.state == UploadSlot.State.RECEIVING)
        assertTrue(files().isEmpty())
    }

    private fun send(sock: Socket, port: Int, body: String): Pair<Int, Socket> {
        val head = "POST /api/control HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\n\r\n"
        sock.getOutputStream().write((head + body).toByteArray())
        return statusLine(sock) to sock
    }
}
