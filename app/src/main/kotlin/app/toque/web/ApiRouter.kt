package app.toque.web

import app.toque.core.i18n.tr
import app.toque.core.json.Json
import app.toque.core.update.ApkUpload
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Routes de l'API (contrat : docs/API-WEB.md, référence : tools/web-dev/robot-simule.js).
 * Les commandes moteur/chauffe passent par [WebBackend.command] → CookEngine → MachineController (Safety.kt) ;
 * une route que le robot ne traite pas répond 404.
 */
class ApiRouter(
    private val backend: WebBackend,
    private val pairing: Pairing,
    private val limiter: RateLimiter,
    private val hub: EventHub,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Envoi d'un APK depuis le PC (POST/GET /api/update) ; `null` : route absente (501). */
    private val updates: ApkUploadRoute? = null,
) {
    private val alerts = HashMap<String, Long>()

    // un appareil retiré (téléphone, écran du robot) ou expiré perd aussitôt ses flux en direct
    init { pairing.onRevoked = { id -> hub.closeDevice(id) } }

    /**
     * Refus **dès l'en-tête**, avant de lire le moindre octet du corps : une commande (POST /api/…, hors appairage
     * et envoi d'APK, qui ont leurs propres contrôles) d'un appareil non appairé reçoit son 401 tout de suite.
     * Sans quoi un corps annoncé de 100 Ko, envoyé au compte-gouttes, gardait un fil (de tri, quand le serveur
     * est saturé) jusqu'à 10 s avant le refus, et retardait le Stop d'un téléphone appairé.
     * null : la requête suit son cours ([handle] refait tous les contrôles).
     */
    fun refuseBeforeBody(head: Head): Response? {
        if (head.method != "POST" || !head.path.startsWith("/api/") || head.path == "/api/pair" || head.path == ApkUpload.PATH) return null
        if (!WebSecurity.hostAllowed(head.header("host"))) return Response.text(421, tr("Hôte non autorisé"))
        if (pairing.authorized(head.header("authorization"))) return null
        val ip = head.ip
        if (limiter.limited("all:$ip", 900, 60_000)) return Response.error(429, tr("Trop de requêtes : réessaie dans une minute."))
        alertOnce("401:$ip", "commande refusée : appareil non appairé ($ip)")
        return Response.error(401, tr("Appaire d'abord ce téléphone avec le code affiché sur le robot."))
    }

    /**
     * POST /api/update, appelé par [WebServer] juste après l'en-tête : le corps (l'APK) n'est pas encore
     * lu. **Mêmes contrôles que les autres commandes** — hôte, débit, appareil appairé — avant d'en lire
     * le moindre octet. [beforeBody] (le « 100 Continue » d'un client qui l'a demandé) n'est appelé qu'une
     * fois l'envoi accepté, juste avant la lecture du corps : un refus n'invite personne à envoyer 64 Mo.
     */
    fun upload(head: Head, input: java.io.InputStream, socket: Socket?, beforeBody: () -> Unit = {}): Response {
        if (!WebSecurity.hostAllowed(head.header("host"))) return Response.text(421, tr("Hôte non autorisé"))
        val ip = head.ip
        if (limiter.limited("all:$ip", 900, 60_000)) return Response.error(429, tr("Trop de requêtes : réessaie dans une minute."))
        if (limiter.limited("post:$ip", 90, 60_000)) return Response.error(429, tr("Trop de commandes : réessaie dans une minute."))
        val auth = head.header("authorization")
        if (!pairing.authorized(auth)) {
            alertOnce("401:$ip", "mise à jour refusée : appareil non appairé ($ip)")
            return ApkUploadRoute.refuse(
                input, socket, 401, tr("Appaire d'abord cet appareil avec le code affiché sur le robot."),
            ).response
        }
        val up = updates ?: return ApkUploadRoute.refuse(
            input, socket, 501, tr("Mise à jour par l'interface web indisponible."),
        ).response
        val o = up.receive(head, input, pairing.deviceOf(auth) ?: ip, socket, beforeBody)
        backend.journal.add(o.level, "maj", o.log)
        return o.response
    }

    fun handle(req: Request, socket: Socket? = null): Response {
        // anti « DNS rebinding » : seul un accès par adresse IP, localhost ou nom .local est accepté
        if (!WebSecurity.hostAllowed(req.header("host"))) return Response.text(421, tr("Hôte non autorisé"))
        val p = req.path
        if (!p.startsWith("/api/")) return static(req)
        val ip = req.ip
        if (limiter.limited("all:$ip", 900, 60_000)) return Response.error(429, tr("Trop de requêtes : réessaie dans une minute."))
        val post = req.method == "POST"
        if (req.method == "GET") get(req, p, socket)?.let { return it }
        if (!post) return Response.error(if (req.method == "GET") 404 else 405, if (req.method == "GET") tr("Inconnu") else tr("Méthode non autorisée"))

        // pas de requête « simple » cross-site (text/plain sans pré-vol CORS) : JSON obligatoire. Vérifié avant le
        // quota de commandes : une page piégée ne peut pas épuiser celui du téléphone.
        if (!WebSecurity.isJson(req.header("content-type"))) return Response.error(415, tr("JSON attendu."))
        if (limiter.limited("post:$ip", 90, 60_000)) return Response.error(429, tr("Trop de commandes : réessaie dans une minute."))
        if (p == "/api/pair") return pair(ip, parseBody(req.body))
        val auth = req.header("authorization")
        if (!pairing.authorized(auth)) {
            alertOnce("401:$ip", "commande refusée : appareil non appairé ($ip)")
            return Response.error(401, tr("Appaire d'abord ce téléphone avec le code affiché sur le robot."))
        }
        // corps analysé seulement pour un téléphone appairé
        val body = parseBody(req.body)
        when (p) {
            "/api/pair/forget" -> {
                val name = pairing.deviceOf(auth)   // le flux en direct de l'appareil se ferme avec lui (onRevoked)
                pairing.revokeToken(auth)
                backend.journal.add('I', "appairage", "téléphone retiré par lui-même : ${name ?: ip}")
                return Response.json(200, mapOf("ok" to true))
            }
            "/api/devices/revoke" -> {
                val id = body["id"] as? String ?: ""
                val d = pairing.devices().firstOrNull { it.id == id } ?: return Response.error(400, tr("Appareil inconnu"))
                pairing.revoke(d.id)
                backend.journal.add('I', "appairage", "téléphone retiré depuis ${pairing.deviceOf(auth) ?: ip} : ${d.name}")
                return Response.json(200, mapOf("ok" to true))
            }
        }
        return postAuthed(req, p, body)
    }

    private fun get(req: Request, p: String, socket: Socket?): Response? {
        when {
            p == "/api/info" -> return Response.json(200, backend.info())
            p == "/api/recipes" -> {
                val c = backend.recipeList() ?: return Response.error(503, tr("Recettes en cours de chargement : réessaie dans un instant."))
                val gz = req.acceptsGzip()
                val r = Response(200, Response.JSON, if (gz) c.gzip else c.json()).with("Cache-Control", "no-store").with("Vary", "Accept-Encoding")
                return if (gz) r.with("Content-Encoding", "gzip") else r
            }
            p.startsWith("/api/recipes/") -> {
                val id = UrlCodec.decode(p.removePrefix("/api/recipes/"))
                val d = backend.recipeDetail(id) ?: return Response.error(404, tr("Recette introuvable"))
                return Response.json(200, d, req)
            }
            p.startsWith("/api/image/") -> {
                val id = UrlCodec.decode(p.removePrefix("/api/image/"))
                val img = backend.image(id, req.query["s"] == "l") ?: return Response.empty(404)
                img.redirect?.let { return Response(302).with("Location", it).with("Cache-Control", "max-age=86400") }
                // pas « immutable » sous une adresse fixe : une photo remplacée par une synchro revient en un jour
                return Response(200, img.type, img.bytes ?: ByteArray(0)).with("Cache-Control", "public, max-age=86400")
            }
            p == "/api/events" -> {
                // refus AVANT le 200 (aucune place libre, ni flux assez ancien à fermer) : l'appli voit une vraie
                // erreur et retente plus tard, au lieu d'osciller. Jeton en paramètre (?t=…) : EventSource n'envoie
                // pas d'en-tête ; un appareil non appairé garde le flux, mais ne chasse jamais celui d'un téléphone appairé
                val device = pairing.deviceIdOf(req.header("authorization")) ?: req.query["t"]?.let { pairing.deviceIdOf("Bearer $it") }
                if (socket == null || !hub.reserve(req.ip, socket, device != null, device)) return Response.error(503, tr("Trop de flux en direct."))
                return Response(200, sse = true)
            }
            p == "/api/state" -> return Response.json(200, backend.state())
            // partagés entre téléphones, gardés sur le robot ; le canal ntfy n'est montré qu'aux téléphones appairés
            p == "/api/settings" -> return Response.json(200, backend.settings(pairing.authorized(req.header("authorization"))))
            p == "/api/week" -> return Response.json(200, backend.week())
            // nouveautés Lidl : identifiants et date de première vue, comme la liste des recettes (le téléphone filtre)
            p == "/api/news" -> return Response.json(200, backend.news(), req)
        }
        if (!p.startsWith("/api/logs") && p != "/api/history" && p != "/api/reminders" && p != "/api/notes" &&
            p != "/api/update" && p != "/api/devices" && p != "/api/export"
        ) return null
        val auth = req.header("authorization")
        if (!pairing.authorized(auth)) return Response.error(401, tr("Appaire d'abord ce téléphone avec le code affiché sur le robot."))
        return when (p) {
            // appareils appairés, vus du téléphone : dernière utilisation, « ce téléphone », délai d'expiration
            "/api/devices" -> {
                val me = pairing.deviceIdOf(auth)
                Response.json(200, mapOf("devices" to pairing.devices().map {
                    linkedMapOf("id" to it.id, "name" to it.name, "createdAt" to it.createdAt, "lastUsedAt" to it.lastUsedAt, "self" to (it.id == me))
                }, "expireDays" to Pairing.EXPIRE_MS / 86_400_000L), req)
            }
            // Export des données de l'utilisateur : un fichier JSON à garder (lecture seule, rien n'est importé)
            "/api/export" -> {
                val data = backend.export() ?: return Response.error(501, tr("Export indisponible."))
                val name = "bae-cuisine-donnees-" + SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(clock())) + ".json"
                Response(200, Response.JSON, Json.write(data, true).toByteArray(Charsets.UTF_8))
                    .with("Content-Disposition", "attachment; filename=\"$name\"").with("Cache-Control", "no-store")
            }
            "/api/history" -> Response.json(200, backend.history(), req)
            "/api/notes" -> Response.json(200, backend.notes(), req)   // notes personnelles : téléphone appairé
            "/api/reminders" -> Response.json(200, backend.reminders(), req)
            // suivi de l'envoi en cours : le navigateur sait où il en est sans tenir la connexion
            "/api/update" -> updates?.status() ?: Response.error(501, tr("Mise à jour par l'interface web indisponible."))
            "/api/logs" -> logs(req)
            "/api/logs/export" -> {
                val name = "journal-robot-" + SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.ROOT).format(Date(clock())) + ".txt"
                Response(200, Response.TEXT, backend.journal.fullText().toByteArray(Charsets.UTF_8))
                    .with("Content-Disposition", "attachment; filename=\"$name\"").with("Cache-Control", "no-store")
            }
            else -> null
        }
    }

    private fun logs(req: Request): Response {
        val min = when (req.query["min"]?.uppercase(Locale.ROOT)) { "A" -> 'A'; "E" -> 'E'; else -> 'I' }
        val q = (req.query["q"] ?: "").take(80)
        val max = (req.query["max"]?.toDoubleOrNull()?.toInt() ?: 300).let { if (it < 1) 300 else it }.coerceIn(1, 1000)
        val j = backend.journal
        val entries = j.entries(min, q, max).map { linkedMapOf("time" to it.time, "level" to it.level.toString(), "tag" to it.tag, "msg" to it.msg) }
        val counts = j.counts()
        val c = linkedMapOf("I" to (counts['I'] ?: 0), "A" to (counts['A'] ?: 0), "E" to (counts['E'] ?: 0))
        return Response.json(200, linkedMapOf("entries" to entries, "counts" to c, "total" to c.values.sum(),
            "days" to j.days, "sizeKB" to Math.round(j.sizeBytes() / 1024.0)), req)
    }

    private fun pair(ip: String, body: Map<String, Any?>): Response {
        val ua = (body["device"] as? String ?: "").take(200)
        return when (val r = pairing.attempt(ip, body["code"], ua)) {
            is Pairing.Result.Paired -> {
                backend.journal.add('I', "appairage", "téléphone appairé : ${Pairing.deviceName(ua)}")
                Response.json(200, mapOf("token" to r.token))
            }
            Pairing.Result.Wrong -> {
                // une ligne par minute et par adresse : une rafale de codes faux ne remplit pas le journal
                alertOnce("pair-wrong:$ip", "appairage : code incorrect depuis $ip")
                Response.error(403, tr("Code incorrect : regarde l'écran du robot."))
            }
            is Pairing.Result.Wait -> {
                alertOnce("pair-wait:$ip", "appairage : trop d'essais depuis $ip, ralenti")
                Response.error(429, tr("Trop d'essais : réessaie dans %d s.", (r.ms + 999) / 1000))
            }
            Pairing.Result.Closed -> {
                alertOnce("pair-closed:$ip", "appairage : essai depuis $ip alors qu'il est fermé")
                Response.error(403, tr("Appairage fermé : sur le robot, ouvre Réglages › Appli téléphone › Appairer un téléphone."))
            }
        }
    }

    private fun postAuthed(req: Request, p: String, body: Map<String, Any?>): Response {
        val j = backend.journal
        when (p) {
            "/api/logs/settings" -> {
                val d = (body["days"] as? Number)?.toDouble() ?: (body["days"] as? String)?.toDoubleOrNull() ?: Double.NaN
                val days = Math.round(d).toInt()
                if (d.isNaN() || days < 1 || days > 90) return Response.error(400, tr("Durée de 1 à 90 jours."))
                j.days = days
                j.add('I', "journal", "conservation : $days jour(s)")
                return Response.json(200, mapOf("ok" to true, "days" to days))
            }
            "/api/logs/clear" -> {
                j.clear()
                j.add('I', "journal", "journal effacé depuis le téléphone")
                return Response.json(200, mapOf("ok" to true))
            }
            "/api/logs" -> {   // erreur JavaScript ou incohérence vue par le téléphone
                if (limiter.limited("logs:${req.ip}", 20, 60_000)) return Response.error(429, tr("Trop d'entrées."))
                val lvl = if (body["level"] == "E") 'E' else 'A'
                val where = (body["where"] as? String)?.take(120)
                j.add(lvl, "téléphone", str(body["msg"]).take(500) + (if (!where.isNullOrEmpty()) " ($where)" else ""))
                return Response.json(200, mapOf("ok" to true))
            }
        }
        val out = try {
            backend.command(p, body)
        } catch (e: Throwable) {
            j.add('E', "refus", describeSafe(p, body) + " → erreur interne : $e")
            return Response.error(500, tr("Erreur interne"))
        }
        if (out != null) {
            // chaque commande et chaque refus sont notés (comme le simulateur)
            val lvl = if (out.status >= 500) 'E' else if (out.status >= 400) 'A' else 'I'
            j.add(lvl, if (lvl == 'I') "commande" else "refus", describeSafe(p, body) + (if (out.status >= 400) " → " + (out.error ?: "erreur ${out.status}") else ""))
            return Response.json(out.status, out.body)
        }
        return Response.error(404, tr("Inconnu"))
    }

    private fun describeSafe(p: String, body: Map<String, Any?>): String = try { backend.describe(p, body) } catch (_: Throwable) { p }

    private fun static(req: Request): Response {
        if (req.method != "GET" && req.method != "HEAD") return Response.empty(405).with("Allow", "GET, HEAD")
        return when (val r = StaticPath.resolve(req.path)) {
            is StaticPath.Result.Refused -> Response.empty(r.status)
            is StaticPath.Result.Ok -> {
                val mime = StaticPath.mime(r.rel)
                val entry = staticCache[r.rel] ?: run {
                    val bytes = backend.asset(r.rel) ?: return Response.text(404, tr("Introuvable"))
                    val crc = java.util.zip.CRC32().apply { update(bytes) }
                    // fichiers texte compressés une seule fois (~4 fois moins) ; seul le gzip reste en mémoire (~120 Ko)
                    val gz = if (TEXT_EXT.containsMatchIn(r.rel)) Response.gzip(bytes) else null
                    StaticEntry("\"" + java.lang.Long.toHexString(crc.value) + "-" + bytes.size + "\"", gz).also { staticCache[r.rel] = it }
                }
                // le téléphone a déjà la bonne version : rien à renvoyer
                if (req.header("if-none-match") == entry.etag) return Response(304).with("ETag", entry.etag).with("Cache-Control", "no-cache")
                if (entry.gzip != null && req.acceptsGzip())
                    return Response(200, mime, entry.gzip).with("Cache-Control", "no-cache").with("ETag", entry.etag)
                        .with("Content-Encoding", "gzip").with("Vary", "Accept-Encoding")
                val bytes = backend.asset(r.rel) ?: return Response.text(404, tr("Introuvable"))
                Response(200, mime, bytes).with("Cache-Control", "no-cache").with("ETag", entry.etag)
            }
        }
    }

    /** Fichiers de l'appli web : figés dans l'APK, donc compressés et identifiés une fois pour toutes. */
    private class StaticEntry(val etag: String, val gzip: ByteArray?)
    private val staticCache = java.util.concurrent.ConcurrentHashMap<String, StaticEntry>()
    private val TEXT_EXT = Regex("""\.(js|css|html|svg|json|webmanifest)$""")

    private fun alertOnce(key: String, msg: String) {
        val now = clock()
        synchronized(alerts) {
            if (now - (alerts[key] ?: 0L) < 60_000) return
            if (alerts.size > 500) alerts.clear()
            alerts[key] = now
        }
        backend.journal.add('A', "sécurité", msg)
    }

    private fun str(v: Any?): String = when (v) { null -> ""; is String -> v; else -> v.toString() }

    companion object {
        val DEFAULT_SETTINGS: Map<String, Any?> = linkedMapOf(
            "ntfy" to linkedMapOf("on" to false, "topic" to ""),
            "nutrition" to linkedMapOf("kcal" to 2000, "dinnerShare" to 35, "protein" to 0),
            "kid" to false,
        )

        /** Corps JSON ; illisible ou trop imbriqué → objet vide (comme le simulateur). */
        @Suppress("UNCHECKED_CAST")
        fun parseBody(bytes: ByteArray): Map<String, Any?> = try {
            // une requête du téléphone n'a jamais besoin de plus : refus net d'un corps « [[[[… » (COOK-M2)
            if (bytes.isEmpty()) emptyMap() else Json.parse(String(bytes, Charsets.UTF_8), maxDepth = 32) as? Map<String, Any?> ?: emptyMap()
        } catch (_: Throwable) {
            emptyMap()
        }
    }
}
