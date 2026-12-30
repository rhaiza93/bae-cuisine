package app.toque.web

import java.io.IOException
import java.net.Socket

/**
 * Flux en direct (SSE) : l'état est poussé dès qu'il change, « : ping » toutes les 15 s.
 * [MAX_STREAMS] flux au plus (mémoire du robot) et [MAX_PER_DEVICE] par appareil ; un fil par flux, pour qu'un
 * téléphone lent ne bloque pas les autres. Plein : le flux le plus ancien (de cet appareil, sinon de tous) est fermé,
 * s'il a plus de [MIN_AGE_MS] ; sinon refus (503). Une connexion morte (téléphone en veille, Wi-Fi coupé) ne garde donc
 * pas sa place jusqu'au délai TCP, sans que des onglets en trop se chassent sans fin. Le fil d'un flux fermé s'arrête
 * aussitôt (pas d'accumulation de fils).
 *
 * WEB-N4 : un appareil **non appairé** ne ferme jamais le flux d'un téléphone appairé (il ne chasse que des flux
 * non appairés, anciens) ; un téléphone appairé reprend en priorité la place d'un flux non appairé, même récent.
 *
 * W2-7 : le flux d'un téléphone appairé garde l'identifiant de l'appareil ; le retirer ([closeDevice]) ferme ses flux,
 * qui ne gardent ni la place ni la priorité d'un appairé.
 */
class EventHub(private val onError: (Throwable) -> Unit = {}, private val clock: () -> Long = System::currentTimeMillis) {
    private class Slot(val ip: String, val at: Long, val paired: Boolean, val device: String?)
    private val lock = Object()
    private val streams = LinkedHashMap<Socket, Slot>()   // ordre d'arrivée : le premier est le plus ancien
    private var latest = ""
    private var version = 0L
    @Volatile private var running = true

    /** Réserve une place pour [ip], en fermant au besoin un flux ancien ; faux si aucune place (503 avant tout envoi). */
    fun reserve(ip: String, socket: Socket, paired: Boolean = false, device: String? = null): Boolean {
        val evicted = ArrayList<Socket>()
        synchronized(lock) {
            if (!running) return false
            val now = clock()
            val old = { e: Map.Entry<Socket, Slot> -> now - e.value.at >= MIN_AGE_MS }
            if (streams.values.count { it.ip == ip } >= MAX_PER_DEVICE) {
                val e = streams.entries.firstOrNull { it.value.ip == ip && old(it) } ?: return false
                evicted += e.key
            }
            if (streams.size - evicted.size >= MAX_STREAMS) {
                val free = { e: Map.Entry<Socket, Slot> -> e.key !in evicted && !e.value.paired }
                val e = (if (paired) streams.entries.firstOrNull { free(it) } ?: streams.entries.firstOrNull { it.key !in evicted && old(it) }
                    else streams.entries.firstOrNull { free(it) && old(it) }) ?: return false
                evicted += e.key
            }
            for (s in evicted) streams.remove(s)
            streams[socket] = Slot(ip, now, paired, device)
            if (evicted.isNotEmpty()) lock.notifyAll()   // les fils des flux fermés se réveillent et s'arrêtent
        }
        for (s in evicted) try { s.close() } catch (_: Throwable) {}
        return true
    }

    fun count(): Int = synchronized(lock) { streams.size }

    /** Ferme les flux réservés par l'appareil [device] (identifiant de `Pairing.devices`), retiré ou expiré. */
    fun closeDevice(device: String) {
        val gone = synchronized(lock) {
            val g = streams.entries.filter { it.value.device == device }.map { it.key }
            for (s in g) streams.remove(s)
            if (g.isNotEmpty()) lock.notifyAll()
            g
        }
        for (s in gone) try { s.close() } catch (_: Throwable) {}
    }

    /** Nouvel état (JSON) ; ignoré s'il n'a pas changé. */
    fun publish(json: String) = synchronized(lock) {
        if (json == latest) return@synchronized
        latest = json
        version++
        lock.notifyAll()
    }

    /** Sert le flux sur une connexion déjà réservée, jusqu'à sa fermeture (appelé sur un fil dédié). */
    fun serve(socket: Socket) {
        try {
            val out = socket.getOutputStream()
            HttpWriter.writeSseHead(out)
            var seen = -1L
            while (running) {
                var data: String? = null
                var gone = false
                synchronized(lock) {
                    if (version == seen && socket in streams) lock.wait(PING_MS)
                    gone = socket !in streams
                    if (version != seen) { seen = version; data = latest }
                }
                if (!running || gone) break
                val d = data
                out.write((if (d != null && d.isNotEmpty()) "data: $d\n\n" else ": ping\n\n").toByteArray(Charsets.UTF_8))
                out.flush()
            }
        } catch (_: IOException) {
            // téléphone parti
        } catch (_: InterruptedException) {
        } catch (e: Throwable) {
            onError(e)
        } finally {
            synchronized(lock) { streams.remove(socket) }
            try { socket.close() } catch (_: Throwable) {}
        }
    }

    fun stop() {
        val all = synchronized(lock) {
            running = false
            lock.notifyAll()
            ArrayList(streams.keys)
        }
        for (s in all) try { s.close() } catch (_: Throwable) {}
    }

    companion object {
        // un fil par flux en direct : 4 téléphones au plus, 2 par téléphone (un onglet + une reconnexion en cours) ;
        // au-delà, l'appli passe en interrogation toutes les secondes, sans fil réservé
        const val MAX_STREAMS = 4
        const val MAX_PER_DEVICE = 2
        const val PING_MS = 15_000L
        /** Un flux plus récent n'est jamais fermé pour en accueillir un autre. */
        const val MIN_AGE_MS = 30_000L
    }
}
