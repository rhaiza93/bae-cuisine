package app.toque.web

import app.toque.core.i18n.tr
import app.toque.core.i18n.trKey
import app.toque.core.io.SafeFile
import app.toque.core.json.Json
import app.toque.core.json.list
import app.toque.core.json.obj
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Appairage d'un téléphone. La personne ouvre l'appairage sur l'écran du robot ([open]) : un code à
 * 6 chiffres y est affiché quelques minutes, pour un seul téléphone. Le téléphone qui donne le bon code
 * reçoit un jeton aléatoire ; seule son empreinte SHA-256 est gardée (fichier [file]), avec le nom de
 * l'appareil, pour survivre aux redémarrages et pouvoir le retirer ([revoke]).
 *
 * Contre la force brute : délai croissant par appareil après [FREE_FAILS] échecs (jamais de blocage net
 * qui gênerait les autres). « Appareil » = son adresse IPv4, ou son **préfixe /64** en IPv6 ([addressKey]) :
 * un hôte IPv6 tire autant d'adresses qu'il veut dans son /64, elles ne comptent que pour une. Les adresses
 * suivies sont bornées ([MAX_TRACKED]) par éviction de la moins récemment vue — jamais toutes d'un coup,
 * ce qui offrait à mille adresses jetables d'effacer les délais de toutes les autres.
 *
 * Le code ne change **pas** sur des échecs (WEB-N3) : tirer un nouveau code ne change rien aux chances d'un
 * essai au hasard, et faisait changer le code affiché pendant que la personne le tapait. Les échecs de la
 * fenêtre sont comptés ([suspectAttempts], à montrer sur le robot).
 *
 * **Afflux venu de plusieurs adresses (W2-3).** Fermer la fenêtre à [MAX_FAILS_PER_OPENING] échecs offrait un
 * déni d'appairage à une dizaine d'adresses (chacune fait ~10 essais en [OPEN_MS]). Au-delà de ce seuil la
 * fenêtre **ralentit** au lieu de se fermer : un code jugé au plus toutes les [SLOW_MS], toutes adresses
 * confondues. Les adresses qui ont fait l'afflux sont alors chacune en attente (délai croissant) et le tour
 * libre revient vite à la personne, dont l'adresse n'a rien raté. La force brute reste bornée : à
 * [MAX_FAILS_HARD] codes faux la fenêtre se ferme (≤ 1,5e-4 de chance par ouverture), et seul un geste sur
 * l'écran du robot la rouvre ([open], compteur remis à zéro).
 *
 * Chaque jeton garde sa date de dernière utilisation ; inutilisé pendant [EXPIRE_MS], il ne vaut plus rien et
 * l'appareil disparaît de la liste (WEB-N5 : un jeton volé sur le Wi-Fi ne vaut pas pour toujours).
 *
 * **Horloge (W2-1).** Le robot n'a pas de pile : il démarre en 1970 et ne connaît l'heure qu'après NTP
 * (`TimeSync`). Une heure sous [SANE_MS] n'est pas crédible : avec elle, aucune expiration n'est calculée et
 * aucune date d'usage n'est notée. Une date (usage, appairage) enregistrée sous ce plancher est **remplacée
 * par l'heure courante** dès que celle-ci est crédible, au lieu de faire expirer l'appareil : sans quoi tous
 * les téléphones étaient désappairés à la première mise à l'heure.
 */
class Pairing(
    @Suppress("UNUSED_PARAMETER") limiter: RateLimiter? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
    private val file: File? = null,
) {
    sealed class Result {
        data class Paired(val token: String) : Result()
        object Wrong : Result()
        /** Trop d'échecs récents depuis cet appareil : réessayer dans [ms]. */
        data class Wait(val ms: Long) : Result()
        /** Appairage fermé : à ouvrir sur l'écran du robot. */
        object Closed : Result()
    }

    /** Téléphone appairé : [id] sert à le retirer ; le jeton lui-même n'est jamais gardé. */
    data class Device(val id: String, val name: String, val createdAt: Long, val lastUsedAt: Long = createdAt)

    private class Entry(val hash: String, val name: String, var createdAt: Long, var usedAt: Long, var savedUse: Long = usedAt)
    private class Fails(var n: Int, var until: Long, var last: Long)

    /** Dernier code jugé pendant le ralenti global (cf. [SLOW_MS]). */
    private var lastJudged = Long.MIN_VALUE

    private var openCode = ""
    private var openUntil = 0L
    private var failsThisOpening = 0

    /** Codes faux reçus depuis l'ouverture de la fenêtre, tous appareils confondus (à montrer sur le robot). */
    val suspectAttempts: Int
        @Synchronized get() = failsThisOpening
    // ordre d'accès : l'aînée est la moins récemment vue, évincée au-delà de MAX_TRACKED
    private val fails = object : LinkedHashMap<String, Fails>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Fails>?) = size > MAX_TRACKED
    }
    private val entries = LinkedHashMap<String, Entry>()   // empreinte → appareil

    /** Prévenu (sur le fil appelant) quand le code, la fenêtre ou la liste des téléphones change. */
    @Volatile var onChanged: (() -> Unit)? = null

    /** Prévenu (identifiant comme dans [devices]) quand un appareil est retiré ou expire : ses flux en direct se ferment. */
    @Volatile var onRevoked: ((String) -> Unit)? = null

    init { load() }

    /** Code à afficher sur le robot, ou "" si l'appairage est fermé. */
    val code: String
        @Synchronized get() = if (isOpen()) openCode else ""

    /** Fin de la fenêtre d'appairage (0 si fermée). */
    val openUntilMs: Long
        @Synchronized get() = if (isOpen()) openUntil else 0L

    /** Ouvre l'appairage pour [OPEN_MS] avec un nouveau code ; retourne ce code. */
    fun open(): String {
        val c = synchronized(this) {
            openCode = random.nextInt(1_000_000).toString().padStart(6, '0')
            openUntil = clock() + OPEN_MS
            failsThisOpening = 0
            lastJudged = Long.MIN_VALUE
            openCode
        }
        changed()
        return c
    }

    fun close() {
        synchronized(this) { openCode = ""; openUntil = 0L }
        changed()
    }

    private fun isOpen() = openCode.isNotEmpty() && clock() <= openUntil

    fun attempt(ip: String, given: Any?, device: String?): Result {
        var notify = false
        val key = addressKey(ip)
        val r = synchronized(this) {
            val now = clock()
            if (!isOpen()) return Result.Closed
            val f = fails[key]
            if (f != null && now < f.until) return Result.Wait(f.until - now)
            // ralenti global après un afflux (W2-3) : un code jugé au plus toutes les SLOW_MS
            if (failsThisOpening >= MAX_FAILS_PER_OPENING) {
                if (lastJudged != Long.MIN_VALUE && now - lastJudged < SLOW_MS) return Result.Wait(SLOW_MS - (now - lastJudged))
                lastJudged = now
            }
            val text = (given as? String) ?: (given as? Number)?.toLong()?.toString() ?: ""
            val ok = text.length == 6 && text.all { it in '0'..'9' } &&
                MessageDigest.isEqual(text.toByteArray(Charsets.US_ASCII), openCode.toByteArray(Charsets.US_ASCII))
            if (!ok) {
                val g = f ?: Fails(0, 0L, 0L).also { fails[key] = it }
                if (now - g.last > FORGET_MS) g.n = 0
                g.n++
                g.last = now
                if (g.n > FREE_FAILS) g.until = now + minOf(1000L shl (g.n - FREE_FAILS - 1).coerceAtMost(20), MAX_DELAY_MS)
                // le code ne change pas (WEB-N3) ; un afflux ralentit la fenêtre, puis la ferme à MAX_FAILS_HARD
                if (++failsThisOpening == MAX_FAILS_PER_OPENING) lastJudged = now
                if (failsThisOpening >= MAX_FAILS_HARD) { openCode = ""; openUntil = 0L }
                notify = true
                Result.Wrong
            } else {
                fails.remove(key)
                val token = ByteArray(24).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 0xff) }
                entries[sha256(token)] = Entry(sha256(token), deviceName(device ?: ""), now, now)
                while (entries.size > MAX_DEVICES) entries.remove(entries.keys.first())
                openCode = ""   // un appairage par ouverture
                openUntil = 0L
                save()
                notify = true
                Result.Paired(token)
            }
        }
        if (notify) changed()
        return r
    }

    /**
     * « Authorization: Bearer <jeton> » d'un téléphone appairé. Recherche par empreinte : rien à comparer en clair.
     * Note la dernière utilisation (écrite au plus une fois par [SAVE_USE_MS]) ; un jeton expiré est retiré.
     */
    fun authorized(header: String): Boolean = entryOf(header) != null

    /** Entrée valide de cet en-tête (dernière utilisation mise à jour), null sinon. */
    private fun entryOf(header: String): Entry? {
        if (!header.startsWith("Bearer ")) return null
        val t = header.substring(7)
        if (t.isEmpty() || t.length > 200) return null
        val h = sha256(t)
        var expired = false
        val e = synchronized(this) {
            val e = entries[h] ?: return null
            val now = clock()
            if (expire(e, now)) { entries.remove(h); save(); expired = true; null }
            else {
                // heure pas crédible : rien n'est daté avec elle (la date gardée reste, à corriger plus tard)
                if (credible(now)) {
                    e.usedAt = maxOf(e.usedAt, now)
                    if (e.usedAt - e.savedUse >= SAVE_USE_MS) save()
                }
                e
            }
        }
        if (expired) { revoked(h.take(12)); changed() }
        return e
    }

    /**
     * Nom à afficher pour l'appareil appairé qui envoie cet en-tête, ou `null` s'il ne l'est pas : la
     * fenêtre de confirmation sur le robot doit pouvoir dire **qui** demande la mise à jour.
     */
    fun deviceOf(header: String): String? = entryOf(header)?.let { displayName(it.name) }

    /** Identifiant (comme dans [devices]) de l'appareil qui envoie cet en-tête, null s'il ne l'est pas. */
    fun deviceIdOf(header: String): String? = entryOf(header)?.hash?.take(12)

    fun devices(): List<Device> {
        val gone = ArrayList<String>()
        val list = synchronized(this) {
            val now = clock()
            val redate = credible(now) && entries.values.any { !credible(it.usedAt) || !credible(it.createdAt) }
            if (entries.values.removeAll { e -> expire(e, now).also { if (it) gone += e.hash.take(12) } } || redate) save()
            entries.values.map { Device(it.hash.take(12), displayName(it.name), it.createdAt, it.usedAt) }
        }
        for (id in gone) revoked(id)
        return list
    }

    /**
     * Cet appareil est-il expiré à [now] ? Jamais si [now] n'est pas crédible. Une date gardée sous le plancher
     * (appairage ou usage daté avant NTP, fichier d'avant la date d'usage) est d'abord remplacée par [now] :
     * l'appareil reste, et son délai d'expiration part de là. Appelée sous le verrou ; l'appelant enregistre.
     */
    private fun expire(e: Entry, now: Long): Boolean {
        if (!credible(now)) return false
        if (!credible(e.createdAt)) e.createdAt = now
        if (!credible(e.usedAt)) { e.usedAt = now; e.savedUse = 0L }   // écart ≥ SAVE_USE_MS : écrit tout de suite
        return now - e.usedAt > EXPIRE_MS
    }

    fun revoke(id: String) {
        val removed = synchronized(this) {
            val k = entries.keys.firstOrNull { it.startsWith(id) && id.length >= 12 } ?: return
            entries.remove(k)
            save()
            k.take(12)
        }
        revoked(removed)
        changed()
    }

    /** « Me déconnecter » : le téléphone retire son propre jeton. */
    fun revokeToken(header: String): Boolean {
        val id = deviceIdOf(header) ?: return false
        revoke(id)
        return true
    }

    private fun changed() { try { onChanged?.invoke() } catch (_: Throwable) {} }
    private fun revoked(id: String) { try { onRevoked?.invoke(id) } catch (_: Throwable) {} }

    private fun load() {
        val f = file ?: return
        // fichier illisible et sauvegarde illisible : on repart sans appareil, chacun se réappaire
        val r = (try {
            SafeFile.read(f) { b -> Json.parse(String(b, Charsets.UTF_8)) as? Map<*, *> ?: throw IllegalArgumentException("pas un objet JSON") }
        } catch (_: Exception) {
            null
        } as? SafeFile.Loaded.Ok)?.value
        val m = r?.obj() ?: return
        for (d in m["devices"].list()) {
            val o = (d as? Map<*, *>)?.obj() ?: continue
            val h = o["hash"] as? String ?: continue
            if (h.length != 64) continue
            val created = (o["created"] as? Number)?.toLong() ?: 0L
            // fichier d'avant la date d'utilisation : compté comme utilisé maintenant (pas d'expiration surprise)
            // si l'heure est crédible ; sinon 0, « à dater » — remplacé par l'heure dès qu'elle l'est (W2-1)
            val now = clock()
            val used = (o["used"] as? Number)?.toLong() ?: if (credible(now)) maxOf(created, now) else 0L
            entries[h] = Entry(h, o["name"] as? String ?: "", created, used)
        }
    }

    private fun save() {
        val f = file ?: return
        for (e in entries.values) e.savedUse = e.usedAt
        val list = entries.values.map { linkedMapOf("hash" to it.hash, "name" to it.name, "created" to it.createdAt, "used" to it.usedAt) }
        try { SafeFile.writeText(f, Json.write(linkedMapOf("devices" to list))) } catch (_: Exception) {}
    }

    companion object {
        const val OPEN_MS = 180_000L
        const val FREE_FAILS = 3
        const val MAX_DELAY_MS = 300_000L
        /** Codes faux par ouverture, toutes adresses confondues, avant fermeture de la fenêtre. */
        const val MAX_FAILS_PER_OPENING = 100
        /** Pendant le ralenti (au-delà de [MAX_FAILS_PER_OPENING]) : un code jugé au plus toutes les… */
        const val SLOW_MS = 3_000L
        /** Codes faux par ouverture au-delà desquels la fenêtre se ferme (force brute : ≤ 1,5e-4 par ouverture). */
        const val MAX_FAILS_HARD = 150
        /** Adresses (ou préfixes /64) dont les échecs sont suivis ; au-delà, la moins récemment vue est oubliée. */
        const val MAX_TRACKED = 1000
        /**
         * Plancher d'heure crédible : 1er janvier 2026 UTC, avant toute version de cette appli. Sous lui, l'horloge
         * est celle d'un robot pas encore mis à l'heure (1970) : rien n'expire, rien n'est daté avec elle.
         */
        const val SANE_MS = 1_767_225_600_000L

        fun credible(t: Long) = t >= SANE_MS

        /**
         * Clé de suivi des échecs : l'adresse IPv4 telle quelle (y compris écrite `::ffff:a.b.c.d`), le préfixe
         * /64 d'une adresse IPv6 (la portée `%wlan0` est ignorée). Lecture purement textuelle, sans DNS.
         */
        fun addressKey(ip: String): String {
            val a = ip.substringBefore('%').trim().lowercase()
            if (!a.contains(':')) return a
            Regex("^::(?:ffff:)?(\\d{1,3}(?:\\.\\d{1,3}){3})$").find(a)?.let { return it.groupValues[1] }
            val halves = a.split("::", limit = 2)
            val head = halves[0].split(':').filter { it.isNotEmpty() }
            val tail = if (halves.size == 2) halves[1].split(':').filter { it.isNotEmpty() } else emptyList()
            val groups = if (halves.size == 2) head + List((8 - head.size - tail.size).coerceAtLeast(0)) { "0" } + tail else head
            if (groups.size != 8 || groups.any { g -> g.length > 4 || !g.all { it in '0'..'9' || it in 'a'..'f' } }) return a
            return groups.take(4).joinToString(":") { it.trimStart('0').ifEmpty { "0" } } + "::/64"
        }
        /** Jeton inutilisé pendant ce délai : retiré (180 jours). */
        const val EXPIRE_MS = 180L * 86_400_000L
        /** Dernière utilisation écrite sur le disque au plus une fois par jour (mémoire flash). */
        const val SAVE_USE_MS = 86_400_000L
        const val MAX_DEVICES = 32
        /** Échecs oubliés après ce délai sans essai. */
        private const val FORGET_MS = 3_600_000L

        fun sha256(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }

        private val COMPUTER = trKey("Ordinateur")
        private val UNKNOWN = trKey("Appareil inconnu")

        /** Nom gardé (en français pour les noms génériques) → nom affiché dans la langue de l'interface. */
        fun displayName(stored: String): String = if (stored == COMPUTER || stored == UNKNOWN || stored.isEmpty()) tr(stored.ifEmpty { UNKNOWN }) else stored

        /** Nom tiré de l'en-tête User-Agent du navigateur du téléphone (gardé tel quel, traduit à l'affichage). */
        fun deviceName(ua: String): String {
            if (ua.contains("iPhone")) return "iPhone"
            if (ua.contains("iPad")) return "iPad"
            val android = Regex("Android [^;)]*;\\s*([^;)]+?)(?:\\s+Build/[^;)]*)?\\)").find(ua)
            if (android != null) {
                val model = android.groupValues[1].trim()
                return if (model.isEmpty() || model == "K" || model.startsWith("wv")) "Android" else "Android · " + model.take(30)
            }
            if (ua.contains("Android")) return "Android"
            if (ua.contains("Windows") || ua.contains("Macintosh") || ua.contains("Linux") || ua.contains("CrOS")) return COMPUTER
            return UNKNOWN
        }
    }
}
