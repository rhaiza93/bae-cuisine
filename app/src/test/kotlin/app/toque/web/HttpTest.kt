package app.toque.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** Analyse HTTP, chemins des fichiers, hôte, limites de débit. */
class HttpTest {
    private fun parse(raw: String) = HttpParser.read(ByteArrayInputStream(raw.toByteArray(Charsets.UTF_8)), "1.2.3.4")

    private fun status(raw: String): Int = try { parse(raw); 0 } catch (e: HttpError) { e.status }

    @Test fun getWithQueryAndKeepAlive() {
        val r = parse("GET /api/logs?min=A&q=bol+vide%20ok&max=5 HTTP/1.1\r\nHost: 192.168.1.20:8080\r\nAccept-Encoding: gzip, br\r\n\r\n")!!
        assertEquals("GET", r.method)
        assertEquals("/api/logs", r.path)
        assertEquals("A", r.query["min"])
        assertEquals("bol vide ok", r.query["q"])
        assertEquals("192.168.1.20:8080", r.header("HOST"))
        assertTrue(r.keepAlive)
        assertTrue(r.acceptsGzip())
    }

    @Test fun postBodyAndTwoRequestsOnOneConnection() {
        val raw = "POST /api/pair HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\nContent-Length: 15\r\n\r\n{\"code\":\"1234\"}" +
            "GET / HTTP/1.1\nHost: localhost\nConnection: close\n\n"
        val input = ByteArrayInputStream(raw.toByteArray())
        val a = HttpParser.read(input, "ip")!!
        assertEquals("{\"code\":\"1234\"}", String(a.body))
        val b = HttpParser.read(input, "ip")!!
        assertEquals("/", b.path)
        assertFalse(b.keepAlive)
        assertNull(HttpParser.read(input, "ip"))
    }

    @Test fun refusals() {
        assertEquals(413, status("POST /api/logs HTTP/1.1\r\nContent-Length: 100001\r\n\r\n"))
        assertEquals(411, status("POST /api/logs HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n"))
        assertEquals(400, status("GET /x HTTP/1.1\r\nContent-Length: -1\r\n\r\n"))
        assertEquals(400, status("GET /x HTTP/1.1\r\nContent-Length: 5\r\nContent-Length: 6\r\n\r\n"))
        assertEquals(400, status("GET /x HTTP/1.1\r\nA: b\r\n folded\r\n\r\n"))
        assertEquals(400, status("get /x HTTP/1.1\r\n\r\n"))
        assertEquals(400, status("GET http://evil/x HTTP/1.1\r\n\r\n"))
        assertEquals(505, status("GET /x HTTP/2.0\r\n\r\n"))
        assertEquals(400, status("GET /x\u0000 HTTP/1.1\r\n\r\n"))
        assertEquals(400, status("GET /x HTTP/1.1\r\nHost: a\r\n"))            // coupé avant la ligne vide
        assertEquals(400, status("POST /x HTTP/1.1\r\nContent-Length: 10\r\n\r\nabc"))  // corps incomplet
        assertEquals(400, status("GET /?q=%zz HTTP/1.1\r\n\r\n"))
        assertEquals(431, status("GET / HTTP/1.1\r\nX: " + "a".repeat(HttpParser.MAX_HEAD) + "\r\n\r\n"))
        assertEquals(431, status("GET / HTTP/1.1\r\n" + (1..80).joinToString("") { "H$it: v\r\n" } + "\r\n"))
        assertNull(parse(""))
    }

    @Test fun urlDecoding() {
        assertEquals("é a", UrlCodec.decode("%C3%A9%20a"))
        assertEquals("a+b", UrlCodec.decode("a+b"))
        assertEquals("a b", UrlCodec.decode("a+b", plusIsSpace = true))
        for (bad in listOf("%", "%4", "%G0", "%C3", "%FF%FE")) {
            try { UrlCodec.decode(bad); fail(bad) } catch (e: HttpError) { assertEquals(400, e.status) }
        }
    }

    @Test fun staticPathTraversal() {
        fun res(p: String) = StaticPath.resolve(p)
        assertEquals(StaticPath.Result.Ok("index.html"), res("/"))
        assertEquals(StaticPath.Result.Ok("fonts/oswald.woff2"), res("/fonts/oswald.woff2"))
        assertEquals(StaticPath.Result.Ok("app.js"), res("//./app.js"))
        for (p in listOf("/../secret", "/%2e%2e/secret", "/..%2fsecret", "/fonts/../../x", "/..\\x", "/%2e%2e%5cx", "/a/../app.js"))
            assertEquals(p, StaticPath.Result.Refused(403), res(p))
        assertEquals(StaticPath.Result.Refused(400), res("/app.js%00.png"))
        assertEquals(StaticPath.Result.Refused(400), res("/%E0%A4%A"))
        assertEquals("text/javascript; charset=utf-8", StaticPath.mime("app.js"))
        assertEquals("font/woff2", StaticPath.mime("fonts/x.woff2"))
        assertEquals("application/octet-stream", StaticPath.mime("x.exe"))
    }

    /** Flux en direct : un navigateur coupé (Wi-Fi, flux fermé pour faire de la place) ne revient pas à la seconde. */
    @Test fun sseAsksBrowsersToWaitBeforeReconnecting() {
        val out = ByteArrayOutputStream()
        HttpWriter.writeSseHead(out)
        assertTrue(String(out.toByteArray(), Charsets.UTF_8).endsWith("\r\n\r\nretry: 3000\n\n"))
    }

    @Test fun hostCheck() {
        for (h in listOf("localhost", "localhost:8080", "127.0.0.1:8080", "192.168.1.20", "[::1]:8080", "robot.local", "Toque-1.LOCAL:80",
                "[fe80::1c2b:3cff:fe4d:5e6f]:8080", "[fd00::12]", "[fe80::1%25wlan0]:8080"))   // IPv6 littérale
            assertTrue(h, WebSecurity.hostAllowed(h))
        for (h in listOf("", "evil.com", "192.168.1.20.evil.com", "robot.local.evil.com", "a.b.local", "localhost.", "1.2.3",
                "[evil.com]:80", "[fe80::1]x", "[fe80::1", "fe80::1"))
            assertFalse(h, WebSecurity.hostAllowed(h))
    }

    @Test fun jsonContentType() {
        assertTrue(WebSecurity.isJson("application/json"))
        assertTrue(WebSecurity.isJson("Application/JSON; charset=utf-8"))
        assertFalse(WebSecurity.isJson("text/plain"))
        assertFalse(WebSecurity.isJson("application/jsonp"))
    }

    @Test fun rateLimiterWindow() {
        var now = 1_000L
        val l = RateLimiter { now }
        repeat(3) { assertFalse(l.limited("k", 3, 60_000)) }
        assertTrue(l.limited("k", 3, 60_000))
        assertEquals(4, l.count("k"))
        assertFalse(l.limited("autre", 3, 60_000))
        now += 60_001
        assertEquals(0, l.count("k"))
        assertFalse(l.limited("k", 3, 60_000))
    }

    @Test fun responseHeaders() {
        val out = ByteArrayOutputStream()
        HttpWriter.write(out, Response.json(200, mapOf("a" to 1)).with("X-Test", "a\r\nInjected: 1"), keepAlive = true)
        val text = out.toString("UTF-8")
        assertTrue(text.startsWith("HTTP/1.1 200 OK\r\n"))
        for (h in listOf("X-Frame-Options: DENY", "X-Content-Type-Options: nosniff", "Referrer-Policy: no-referrer",
            "frame-ancestors 'none'", "script-src 'self'", "Cache-Control: no-store", "Content-Length: 7", "Connection: keep-alive"))
            assertTrue(h, text.contains(h))
        assertFalse(text.contains("\r\nInjected"))
        assertTrue(text.endsWith("\r\n\r\n{\"a\":1}"))
    }
}
