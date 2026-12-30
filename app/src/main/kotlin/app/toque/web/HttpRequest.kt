package app.toque.web

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale

/** Erreur de requête : renvoyée telle quelle au client, la connexion est ensuite fermée. */
class HttpError(val status: Int, message: String) : Exception(message)

/** Requête HTTP/1.x déjà lue en entier (le corps est petit : 100 Ko au plus). */
class Request(
    val method: String,
    /** Chemin tel qu'envoyé (encore encodé), sans la partie « ?… ». */
    val path: String,
    val query: Map<String, String>,
    /** Noms d'en-têtes en minuscules. */
    val headers: Map<String, String>,
    val body: ByteArray,
    val ip: String,
    val http10: Boolean = false,
) {
    fun header(name: String): String = headers[name.lowercase(Locale.ROOT)] ?: ""

    val keepAlive: Boolean
        get() {
            val c = header("connection").lowercase(Locale.ROOT)
            return if (http10) c == "keep-alive" else c != "close"
        }

    fun acceptsGzip(): Boolean = GZIP.containsMatchIn(header("accept-encoding"))

    private companion object { val GZIP = Regex("""\bgzip\b""") }
}

/** En-tête d'une requête, corps pas encore lu. Noms d'en-têtes en minuscules. */
class Head(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val ip: String,
    val http10: Boolean = false,
) {
    fun header(name: String): String = headers[name.lowercase(Locale.ROOT)] ?: ""
}

/** Lecture d'une requête sur le flux d'une connexion. Aucune bibliothèque : juste ce dont l'appli a besoin. */
object HttpParser {
    const val MAX_HEAD = 16 * 1024
    const val MAX_HEADERS = 64
    const val MAX_BODY = 100_000
    /** Délais totaux : en-tête 5 s après son premier octet, corps 10 s (slowloris). */
    const val HEAD_DEADLINE_NS = 5_000_000_000L
    const val BODY_DEADLINE_NS = 10_000_000_000L
    private val METHOD = Regex("[A-Z]{1,10}")
    private val TOKEN = Regex("""[!#$%&'*+.^_`|~0-9A-Za-z-]+""")

    /** null : le client a fermé la connexion avant d'envoyer quoi que ce soit (fin normale d'un keep-alive). */
    /**
     * [deadlineNs] : délai total de l'en-tête, puis du corps (par défaut [HEAD_DEADLINE_NS] et [BODY_DEADLINE_NS]).
     * Le tri du serveur saturé le raccourcit : une commande tient en un paquet.
     */
    fun read(input: InputStream, ip: String, maxBody: Int = MAX_BODY, deadlineNs: Long? = null): Request? {
        val head = readHead(input, ip, deadlineNs ?: HEAD_DEADLINE_NS) ?: return null
        return readBody(head, input, maxBody, deadlineNs ?: BODY_DEADLINE_NS)
    }

    /**
     * En-tête seul (le corps reste dans le flux) : la route d'envoi d'un APK ([ApkUploadRoute]) lit
     * elle-même son corps, vers un fichier, avec ses propres limites ; toutes les autres passent par
     * [readBody] (100 Ko au plus).
     */
    fun readHead(input: InputStream, ip: String, deadlineNs: Long = HEAD_DEADLINE_NS): Head? {
        val head = readHeadText(input, deadlineNs) ?: return null
        val lines = head.split('\n').map { it.removeSuffix("\r") }
        val parts = lines[0].split(' ')
        if (parts.size != 3 || !METHOD.matches(parts[0])) throw HttpError(400, "Requête invalide")
        val version = parts[2]
        if (version != "HTTP/1.1" && version != "HTTP/1.0") throw HttpError(505, "Version HTTP non prise en charge")
        val target = parts[1]
        if (!target.startsWith("/") || target.length > 4096) throw HttpError(400, "Adresse invalide")

        val headers = HashMap<String, String>()
        for (l in lines.drop(1)) {
            if (l.isEmpty()) continue
            if (l[0] == ' ' || l[0] == '\t') throw HttpError(400, "En-tête invalide")
            val i = l.indexOf(':')
            if (i <= 0) throw HttpError(400, "En-tête invalide")
            val name = l.substring(0, i)
            if (!TOKEN.matches(name)) throw HttpError(400, "En-tête invalide")
            val key = name.lowercase(Locale.ROOT)
            val value = l.substring(i + 1).trim()
            val prev = headers[key]
            if (prev != null && key == "content-length" && prev != value) throw HttpError(400, "Longueur incohérente")
            headers[key] = if (prev != null && key != "content-length" && key != "host") "$prev, $value" else value
            if (headers.size > MAX_HEADERS) throw HttpError(431, "Trop d'en-têtes")
        }
        if (headers.containsKey("transfer-encoding")) throw HttpError(411, "Longueur requise")
        val lenText = headers["content-length"]
        if (lenText != null && (lenText.isEmpty() || lenText.length > 9 || !lenText.all { it in '0'..'9' }))
            throw HttpError(400, "Longueur invalide")
        val q = target.indexOf('?')
        val path = if (q < 0) target else target.substring(0, q)
        val query = if (q < 0) emptyMap() else parseQuery(target.substring(q + 1))
        return Head(parts[0], path, query, headers, ip, version == "HTTP/1.0")
    }

    /** Longueur annoncée au-delà de [maxBody] : 413, sans lire un octet du corps. */
    fun checkLength(head: Head, maxBody: Int = MAX_BODY) {
        val len = head.headers["content-length"]?.toInt() ?: 0
        if (len > maxBody) throw HttpError(413, if (maxBody == MAX_BODY) "Requête trop grosse (100 Ko maximum)." else "Requête trop grosse.")
    }

    /** Corps en mémoire, [maxBody] octets au plus (413 sinon), lu en [bodyDeadlineNs] au total. */
    fun readBody(head: Head, input: InputStream, maxBody: Int = MAX_BODY, bodyDeadlineNs: Long = BODY_DEADLINE_NS): Request {
        checkLength(head, maxBody)
        val len = head.headers["content-length"]?.toInt() ?: 0
        val body = ByteArray(len)
        var got = 0
        val bodyStart = System.nanoTime()
        while (got < len) {
            val n = input.read(body, got, len - got)
            if (n < 0) throw HttpError(400, "Requête incomplète")
            got += n
            // délai TOTAL (pas seulement par lecture) : un client qui envoie au compte-gouttes ne garde pas le fil
            if (System.nanoTime() - bodyStart > bodyDeadlineNs) throw HttpError(408, "Requête trop lente")
        }
        return Request(head.method, head.path, head.query, head.headers, body, head.ip, head.http10)
    }

    /** En-tête jusqu'à la ligne vide ; « \n » seul est accepté comme fin de ligne. */
    private fun readHeadText(input: InputStream, deadlineNs: Long): String? {
        val buf = ByteArrayOutputStream(512)
        var headStart = 0L
        var last = -1
        var prevLast = -1
        while (true) {
            val b = input.read()
            if (b < 0) {
                if (buf.size() == 0) return null
                throw HttpError(400, "Requête incomplète")
            }
            if (buf.size() == 0 && (b == '\r'.code || b == '\n'.code)) continue  // lignes vides avant la requête : tolérées
            if (buf.size() == 0) headStart = System.nanoTime()
            else if (System.nanoTime() - headStart > deadlineNs) throw HttpError(408, "Requête trop lente")
            buf.write(b)
            if (buf.size() > MAX_HEAD) throw HttpError(431, "En-têtes trop longs")
            if (b == '\n'.code && (last == '\n'.code || (last == '\r'.code && prevLast == '\n'.code))) break
            prevLast = last
            last = b
        }
        val bytes = buf.toByteArray()
        if (bytes.any { it.toInt() == 0 }) throw HttpError(400, "Requête invalide")
        return String(bytes, Charsets.ISO_8859_1).trimEnd('\r', '\n')
    }

    fun parseQuery(q: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (pair in q.split('&')) {
            if (pair.isEmpty()) continue
            val i = pair.indexOf('=')
            val k = UrlCodec.decode(if (i < 0) pair else pair.substring(0, i), plusIsSpace = true)
            val v = if (i < 0) "" else UrlCodec.decode(pair.substring(i + 1), plusIsSpace = true)
            if (!out.containsKey(k)) out[k] = v
            if (out.size > 32) break
        }
        return out
    }
}

/** Décodage « %xx » strict (comme decodeURIComponent) : séquence mal formée → 400. */
object UrlCodec {
    fun decode(s: String, plusIsSpace: Boolean = false): String {
        if (s.indexOf('%') < 0 && !(plusIsSpace && s.indexOf('+') >= 0)) return s
        val out = ByteArrayOutputStream(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '%' -> {
                    if (i + 2 >= s.length) throw HttpError(400, "Adresse invalide")
                    val h = hex(s[i + 1]); val l = hex(s[i + 2])
                    if (h < 0 || l < 0) throw HttpError(400, "Adresse invalide")
                    out.write(h * 16 + l)
                    i += 3
                    continue
                }
                c == '+' && plusIsSpace -> out.write(' '.code)
                c.code < 0x80 -> out.write(c.code)
                else -> out.write(c.toString().toByteArray(Charsets.UTF_8))
            }
            i++
        }
        val dec = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            dec.decode(ByteBuffer.wrap(out.toByteArray())).toString()
        } catch (_: CharacterCodingException) {
            throw HttpError(400, "Adresse invalide")
        }
    }

    private fun hex(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }
}
