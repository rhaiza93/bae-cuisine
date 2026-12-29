package app.toque.web

import app.toque.core.update.ApkArchive
import app.toque.core.update.ApkFacts
import app.toque.core.update.ApkUpload
import app.toque.core.update.UploadSlot
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest

/** Ce que l'envoi d'un APK demande à l'appli (PackageManager sur le robot, faux dans les tests JVM). */
interface UpdateHost {
    /** Dossier du cache de l'appli réservé à l'envoi (vidé au démarrage). */
    val dir: File
    /** Appli installée : paquet, version, certificats. */
    fun installed(): ApkFacts
    /** APK reçu : null s'il est illisible. Certificats vides si la signature ne peut être lue. */
    fun inspect(file: File): ApkFacts?
}

/**
 * POST /api/update : corps brut (APK, `application/vnd.android.package-archive`) écrit directement dans
 * [UpdateHost.dir], jamais en mémoire. Appelée par [WebServer] juste après l'en-tête, une fois l'appairage vérifié
 * par [ApiRouter.upload]. Vérifications (taille, type, un seul envoi, paquet, certificat, version) : [ApkUpload] ;
 * contrôle d'archive (bombe ZIP) AVANT PackageManager : [ApkArchive].
 * Rien n'est installé ici : l'envoi attend un appui sur l'écran du robot (MainActivity).
 */
class ApkUploadRoute(val slot: UploadSlot, private val host: UpdateHost, private val limits: ApkArchive.Limits = ApkArchive.Limits()) {
    /** Réponse et ligne de journal (niveau, message), notée par le routeur. */
    class Outcome(val response: Response, val level: Char, val log: String)

    /** [beforeBody] : appelé une fois tous les contrôles passés, juste avant de lire le corps (« 100 Continue »). */
    fun receive(head: Head, input: InputStream, device: String, socket: Socket?, beforeBody: () -> Unit = {}): Outcome {
        if (!ApkUpload.typeAccepted(head.header("content-type")))
            return refuse(input, socket, 415, "Envoie le fichier .apk tel quel (type ${ApkUpload.TYPE}).")
        val len = when (val l = ApkUpload.checkLength(head.headers["content-length"])) {
            is ApkUpload.Length.Refused -> return refuse(input, socket, l.status, l.message)
            is ApkUpload.Length.Ok -> l.bytes
        }
        val dir = host.dir
        val ticket = slot.begin(device, len, dir)
            ?: return refuse(input, socket, 409, "Une mise à jour est déjà en cours d'envoi ou attend sur l'écran du robot.")
        val file = File(dir, ticket.name)
        val sha: String
        try {
            dir.mkdirs()
            file.delete()
            // getAllocatableBytes n'existe qu'à partir de l'API 26 (le robot est en Android 6)
            //noinspection UsableSpace
            if (dir.usableSpace in 1 until len + SPARE_BYTES) {
                slot.aborted(ticket)
                return refuse(input, socket, 507, "Pas assez de place sur le robot pour cette mise à jour.")
            }
            socket?.soTimeout = ApkUpload.READ_TIMEOUT_MS
            beforeBody()
            sha = copy(input, file, len)
        } catch (e: HttpError) {
            file.delete()
            slot.aborted(ticket)
            return Outcome(Response.error(e.status, e.message ?: "Envoi refusé"), 'A', "mise à jour : envoi interrompu (${e.message})")
        } catch (e: IOException) {
            file.delete()
            slot.aborted(ticket)
            val timeout = e is SocketTimeoutException
            return Outcome(Response.error(if (timeout) 408 else 400, if (timeout) "Envoi trop lent : réessaie." else "Envoi interrompu."), 'A',
                "mise à jour : envoi interrompu (${if (timeout) "délai" else "connexion"})")
        } catch (e: Throwable) {
            file.delete()
            slot.aborted(ticket)
            throw e
        }
        // Tout ce qui suit la copie rend la place quoi qu'il arrive (une Error d'un APK forgé comprise) : sinon l'état
        // resterait « réception » (409 ensuite) et le fichier sur le disque.
        val p = try {
            ApkArchive.check(file, limits)?.let { why ->
                slot.rejected(ticket, file, why)
                return Outcome(Response.json(422, LinkedHashMap(slot.view()).apply { put("error", why) }), 'A', "mise à jour refusée : $why")
            }
            val facts = try { host.inspect(file) } catch (_: Exception) { null }
            slot.received(ticket, file, sha, len, facts, host.installed())
        } catch (e: Throwable) {
            slot.rejected(ticket, file, CHECK_FAILED)
            return Outcome(Response.json(422, LinkedHashMap(slot.view()).apply { put("error", CHECK_FAILED) }), 'A',
                "mise à jour refusée : vérification impossible (${e.javaClass.simpleName})")
        }
        val view = slot.view()
        if (p == null) {
            val why = view["reason"]?.toString() ?: "Mise à jour refusée."
            return Outcome(Response.json(422, LinkedHashMap(view).apply { put("error", why) }), 'A', "mise à jour refusée : $why")
        }
        return Outcome(Response.json(202, view), 'I',
            "mise à jour reçue de ${p.device} : version ${p.candidate.versionName} (${p.candidate.versionCode}), " +
                "${p.size / 1024} Ko, SHA-256 ${p.sha256.take(16)}… ; en attente de confirmation sur l'écran du robot")
    }

    fun status(): Response = Response.json(200, slot.view())

    /** Corps → fichier, SHA-256 calculé au passage ; délai total proportionnel à la taille ([ApkUpload.deadlineMs]). */
    private fun copy(input: InputStream, file: File, len: Long): String {
        val md = MessageDigest.getInstance("SHA-256")
        val deadline = System.nanoTime() + ApkUpload.deadlineMs(len) * 1_000_000
        var got = 0L
        FileOutputStream(file).use { out ->
            val buf = ByteArray(64 * 1024)
            while (got < len) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), len - got).toInt())
                if (n < 0) throw HttpError(400, "Envoi incomplet : réessaie.")
                out.write(buf, 0, n)
                md.update(buf, 0, n)
                got += n
                if (System.nanoTime() > deadline) throw HttpError(408, "Envoi trop lent : réessaie.")
            }
            out.fd.sync()
        }
        return ApkUpload.hex(md.digest())
    }

    companion object {
        /** Fichier, PackageManager ou appli installée illisible pendant la vérification. */
        const val CHECK_FAILED = "Vérification impossible : envoi refusé."
        /** Place laissée libre sur la tablette après l'envoi (installation, journal, base de recettes). */
        const val SPARE_BYTES = 32L * 1024 * 1024

        /**
         * Refus avant lecture du corps : un peu du corps est lu et jeté (1 Mo ou 1 s au plus), pour que le navigateur
         * lise la réponse au lieu d'une connexion coupée ; la connexion est ensuite fermée par [WebServer].
         */
        fun drain(input: InputStream, socket: Socket?) {
            try {
                socket?.soTimeout = 300
                val end = System.nanoTime() + 1_000_000_000L
                val buf = ByteArray(16 * 1024)
                var left = 1024 * 1024
                while (left > 0 && System.nanoTime() < end) {
                    val n = input.read(buf, 0, minOf(buf.size, left))
                    if (n < 0) break
                    left -= n
                }
            } catch (_: IOException) {
            }
        }

        fun refuse(input: InputStream, socket: Socket?, status: Int, message: String): Outcome {
            if (socket != null) drain(input, socket)
            return Outcome(Response.error(status, message), 'A', "mise à jour refusée : $message")
        }
    }
}
