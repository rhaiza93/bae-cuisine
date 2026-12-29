package app.toque.web

import app.toque.core.json.Json
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.zip.GZIPOutputStream

/** Réponse complète en mémoire. [sse] : la connexion devient un flux d'événements (voir [EventHub]). */
class Response(
    val status: Int,
    val type: String? = null,
    val body: ByteArray = ByteArray(0),
    val headers: LinkedHashMap<String, String> = LinkedHashMap(),
    val sse: Boolean = false,
) {
    fun with(name: String, value: String): Response { headers[name] = value; return this }

    companion object {
        const val JSON = "application/json; charset=utf-8"
        const val TEXT = "text/plain; charset=utf-8"
        const val GZIP_ABOVE = 20_000

        /** JSON ; les grosses réponses sont compressées si le client accepte gzip (comme le simulateur). */
        fun json(status: Int, obj: Any?, req: Request? = null): Response {
            val bytes = Json.write(obj).toByteArray(Charsets.UTF_8)
            val r = Response(status, JSON, bytes).with("Cache-Control", "no-store")
            if (bytes.size > GZIP_ABOVE && req != null && req.acceptsGzip())
                return Response(status, JSON, gzip(bytes), r.headers).with("Content-Encoding", "gzip").with("Vary", "Accept-Encoding")
            return r
        }

        fun error(status: Int, message: String) = json(status, mapOf("error" to message))
        fun text(status: Int, text: String) = Response(status, TEXT, text.toByteArray(Charsets.UTF_8))
        fun empty(status: Int) = Response(status)

        fun gzip(bytes: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(bytes.size / 4 + 64)
            object : GZIPOutputStream(out) { init { def.setLevel(java.util.zip.Deflater.BEST_COMPRESSION) } }.use { it.write(bytes) }
            return out.toByteArray()
        }
    }
}

object HttpWriter {
    private val REASONS = mapOf(
        200 to "OK", 202 to "Accepted", 302 to "Found", 304 to "Not Modified", 400 to "Bad Request", 401 to "Unauthorized", 403 to "Forbidden",
        404 to "Not Found", 405 to "Method Not Allowed", 408 to "Request Timeout", 411 to "Length Required",
        413 to "Payload Too Large", 415 to "Unsupported Media Type", 421 to "Misdirected Request", 422 to "Unprocessable Entity",
        429 to "Too Many Requests", 431 to "Request Header Fields Too Large", 500 to "Internal Server Error",
        501 to "Not Implemented", 503 to "Service Unavailable", 505 to "HTTP Version Not Supported", 507 to "Insufficient Storage",
    )

    fun reason(status: Int) = REASONS[status] ?: "Status"

    /** En-tête de réponse (sécurité comprise) ; le corps suit sauf pour HEAD. */
    fun write(out: OutputStream, r: Response, keepAlive: Boolean, head: Boolean = false) {
        val sb = StringBuilder(512)
        sb.append("HTTP/1.1 ").append(r.status).append(' ').append(reason(r.status)).append("\r\n")
        for ((k, v) in WebSecurity.HEADERS) sb.append(k).append(": ").append(v).append("\r\n")
        if (r.type != null) sb.append("Content-Type: ").append(r.type).append("\r\n")
        for ((k, v) in r.headers) sb.append(k).append(": ").append(clean(v)).append("\r\n")
        sb.append("Content-Length: ").append(r.body.size).append("\r\n")
        sb.append("Connection: ").append(if (keepAlive) "keep-alive" else "close").append("\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.UTF_8))
        if (!head) out.write(r.body)
        out.flush()
    }

    /** En-tête d'un flux SSE (pas de longueur : la connexion reste ouverte). */
    fun writeSseHead(out: OutputStream) {
        val sb = StringBuilder(512)
        sb.append("HTTP/1.1 200 OK\r\n")
        for ((k, v) in WebSecurity.HEADERS) sb.append(k).append(": ").append(v).append("\r\n")
        sb.append("Content-Type: text/event-stream\r\nCache-Control: no-store\r\nConnection: keep-alive\r\nX-Accel-Buffering: no\r\n\r\n")
        // 3 s avant qu'un navigateur se reconnecte : un flux fermé pour faire de la place, ou une rafale de
        // téléphones qui perdent le Wi-Fi ensemble, ne martèle pas le serveur chaque seconde
        sb.append("retry: 3000\n\n")
        out.write(sb.toString().toByteArray(Charsets.UTF_8))
        out.flush()
    }

    /** Pas de retour à la ligne dans une valeur d'en-tête (injection d'en-têtes). */
    private fun clean(v: String) = v.replace('\r', ' ').replace('\n', ' ')
}
