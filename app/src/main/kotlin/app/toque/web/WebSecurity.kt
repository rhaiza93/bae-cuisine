package app.toque.web

/** Protections communes, identiques à tools/web-dev/robot-simule.js (voir docs/SECURITE.md). */
object WebSecurity {
    /** style-src garde 'unsafe-inline' (variables d'animation des schémas SVG) ; aucun script en ligne. */
    val HEADERS: List<Pair<String, String>> = listOf(
        "X-Content-Type-Options" to "nosniff",
        "Referrer-Policy" to "no-referrer",
        "X-Frame-Options" to "DENY",
        "Content-Security-Policy" to "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; " +
            "img-src 'self' https: data:; connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'",
    )

    private val HOST_OK = Regex("""^(localhost|127\.0\.0\.1|::1|\d{1,3}(\.\d{1,3}){3}|[a-z0-9-]+\.local)$""", RegexOption.IGNORE_CASE)
    private val PORT = Regex(""":\d+$""")

    /** Anti « DNS rebinding » : seul un accès par adresse IP, localhost ou nom .local est accepté (sinon 421). */
    fun hostAllowed(hostHeader: String): Boolean {
        val h = hostHeader.trim()
        // IPv6 littérale, toujours entre crochets dans un Host : une adresse ne se « rebinde » pas
        if (h.startsWith("[")) {
            val end = h.indexOf(']')
            if (end < 0) return false
            val rest = h.substring(end + 1)
            return (rest.isEmpty() || PORT.matches(rest)) && IPV6.matches(h.substring(1, end))
        }
        return HOST_OK.matches(h.replace(PORT, ""))
    }
    private val IPV6 = Regex("""^[0-9a-f]{0,4}(:[0-9a-f]{0,4}){2,7}(%(25)?[0-9a-z._-]+)?$""", RegexOption.IGNORE_CASE)

    /** Requête « simple » cross-site (text/plain sans pré-vol CORS) refusée : JSON obligatoire pour un POST. */
    fun isJson(contentType: String): Boolean = Regex("""^application/json\b""", RegexOption.IGNORE_CASE).containsMatchIn(contentType)
}

/**
 * Fichier demandé dans le dossier web/ des ressources : chemin décodé puis normalisé,
 * il doit rester dans web/ (403 sinon) ; octet nul ou encodage invalide → 400.
 */
object StaticPath {
    sealed class Result {
        data class Ok(val rel: String) : Result()
        data class Refused(val status: Int) : Result()
    }

    fun resolve(rawPath: String): Result {
        val decoded = try {
            if (rawPath == "/") "index.html" else UrlCodec.decode(rawPath).trimStart('/')
        } catch (_: HttpError) {
            return Result.Refused(400)
        }
        if (decoded.indexOf('\u0000') >= 0) return Result.Refused(400)
        val parts = ArrayList<String>()
        for (seg in decoded.replace('\\', '/').split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> { if (parts.isEmpty()) return Result.Refused(403); parts.removeAt(parts.size - 1) }
                else -> parts += seg
            }
        }
        if (parts.isEmpty()) return Result.Refused(403)
        // « ../web/x » ou un retour au-dessus de web/ en cours de route : refusé comme dans le simulateur
        if (decoded.replace('\\', '/').split('/').contains("..")) return Result.Refused(403)
        return Result.Ok(parts.joinToString("/"))
    }

    private val TYPES = mapOf(
        "html" to "text/html; charset=utf-8", "js" to "text/javascript; charset=utf-8", "css" to "text/css; charset=utf-8",
        "svg" to "image/svg+xml", "png" to "image/png", "webp" to "image/webp", "woff2" to "font/woff2", "webmanifest" to "application/manifest+json",
        "json" to "application/json", "jpg" to "image/jpeg", "jpeg" to "image/jpeg",
        "ico" to "image/x-icon", "txt" to "text/plain; charset=utf-8",
    )

    fun mime(rel: String): String = TYPES[rel.substringAfterLast('/').substringAfterLast('.', "").lowercase()] ?: "application/octet-stream"
}

/** Limites de débit par clé (« all:ip », « pair:ip »…), fenêtre fixe comme dans le simulateur. */
class RateLimiter(private val clock: () -> Long = System::currentTimeMillis) {
    private class Bucket(var n: Int, val reset: Long)
    private val buckets = HashMap<String, Bucket>()
    private var lastSweep = 0L

    /** Compte un appel ; vrai si la limite est dépassée. */
    @Synchronized
    fun limited(key: String, max: Int, windowMs: Long): Boolean {
        val now = clock()
        sweep(now)
        val b = buckets[key]
        if (b == null || now > b.reset) { buckets[key] = Bucket(1, now + windowMs); return false }
        return ++b.n > max
    }

    /** Nombre d'appels comptés dans la fenêtre en cours (0 si expirée). */
    @Synchronized
    fun count(key: String): Int {
        val b = buckets[key] ?: return 0
        return if (clock() > b.reset) 0 else b.n
    }

    private fun sweep(now: Long) {
        if (now - lastSweep < 60_000 && buckets.size < 5_000) return
        lastSweep = now
        buckets.entries.removeAll { now > it.value.reset }
    }
}
