package app.toque.web

import android.content.Context
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.MulticastSocket

/**
 * Le robot répond au nom « bae.local » sur le Wi-Fi (mDNS, RFC 6762) : le téléphone ouvre http://bae.local
 * au lieu de l'adresse IP. Seules les questions « adresse IPv4 de bae.local » reçoivent une réponse ;
 * tout le reste est ignoré. iPhone, Mac, Windows 10+ et Linux comprennent les noms .local ; sur certains
 * Android il faut garder l'adresse IP (affichée aussi dans les réglages).
 */
class Mdns(private val context: Context, val name: String = NAME, private val ip: () -> String?, private val onError: (Throwable) -> Unit) {
    @Volatile private var socket: MulticastSocket? = null
    private var lock: WifiManager.MulticastLock? = null
    private val group = InetAddress.getByName("224.0.0.251")
    private val labels = name.split('.')

    fun start() {
        try {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            lock = wifi.createMulticastLock("bae-mdns").apply { setReferenceCounted(false); acquire() }
        } catch (e: Throwable) { onError(e) }
        val s = MulticastSocket(null as java.net.SocketAddress?)
        try {
            s.reuseAddress = true
            s.bind(java.net.InetSocketAddress(5353))
            s.timeToLive = 255
            s.joinGroup(group)
        } catch (e: Throwable) {
            // port pris, Wi-Fi absent… : rien ne reste ouvert, verrou multicast compris
            try { s.close() } catch (_: Throwable) {}
            try { lock?.release() } catch (_: Throwable) {}
            lock = null
            throw e
        }
        socket = s
        Thread({ loop(s) }, "bae-mdns").apply { isDaemon = true; start() }
        // annonce spontanée : les appareils qui écoutent apprennent l'adresse tout de suite
        Thread({ for (i in 0 until 2) { try { Thread.sleep(1000L * (i + 1)); announce(s) } catch (_: Throwable) {} } }, "bae-mdns-annonce").apply { isDaemon = true; start() }
    }

    fun stop() {
        try { socket?.close() } catch (_: Throwable) {}
        socket = null
        try { lock?.release() } catch (_: Throwable) {}
        lock = null
    }

    private fun loop(s: MulticastSocket) {
        val buf = ByteArray(1500)
        while (socket === s) {
            try {
                val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                val q = asked(p.data, p.length) ?: continue
                val addr = ip() ?: continue
                val legacy = p.port != 5353   // simple résolveur DNS : réponse directe, avec l'identifiant et la question
                val out = answer(addr, if (legacy) q.id else 0, if (legacy) q.question else null, cacheFlush = !legacy)
                val direct = legacy || q.unicast
                s.send(DatagramPacket(out, out.size, if (direct) p.address else group, if (direct) p.port else 5353))
            } catch (e: Throwable) {
                if (socket !== s) return
                onError(e)
                try { Thread.sleep(1000) } catch (_: InterruptedException) { return }
            }
        }
    }

    private fun announce(s: MulticastSocket) {
        val addr = ip() ?: return
        val out = answer(addr, 0, null, cacheFlush = true)
        s.send(DatagramPacket(out, out.size, group, 5353))
    }

    private class Question(val id: Int, val question: ByteArray, val unicast: Boolean)

    /** La requête demande-t-elle l'adresse IPv4 (A ou ANY) de notre nom ? */
    private fun asked(d: ByteArray, len: Int): Question? {
        if (len < 12) return null
        val id = u16(d, 0)
        if (u16(d, 2) and 0x8000 != 0) return null   // une réponse, pas une question
        val qd = u16(d, 4)
        var i = 12
        repeat(qd.coerceAtMost(16)) {
            val start = i
            val (n, next) = readName(d, i, len) ?: return null
            i = next
            if (i + 4 > len) return null
            val type = u16(d, i)
            val cls = u16(d, i + 2)
            i += 4
            if (n.equals(name, ignoreCase = true) && (type == 1 || type == 255) && (cls and 0x7FFF) == 1) {
                return Question(id, d.copyOfRange(start, i), cls and 0x8000 != 0)
            }
        }
        return null
    }

    private fun readName(d: ByteArray, from: Int, len: Int): Pair<String, Int>? {
        val parts = ArrayList<String>()
        var i = from
        var end = -1
        var jumps = 0
        while (i < len) {
            val l = d[i].toInt() and 0xFF
            if (l == 0) { i++; break }
            if (l and 0xC0 == 0xC0) {   // pointeur de compression
                if (i + 1 >= len || ++jumps > 8) return null
                if (end < 0) end = i + 2
                i = ((l and 0x3F) shl 8) or (d[i + 1].toInt() and 0xFF)
                continue
            }
            if (i + 1 + l > len || l > 63) return null
            parts += String(d, i + 1, l, Charsets.UTF_8)
            i += 1 + l
        }
        return parts.joinToString(".") to (if (end >= 0) end else i)
    }

    private fun answer(ip: String, id: Int, question: ByteArray?, cacheFlush: Boolean): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        fun w16(v: Int) { out.write(v shr 8 and 0xFF); out.write(v and 0xFF) }
        w16(id); w16(0x8400); w16(if (question != null) 1 else 0); w16(1); w16(0); w16(0)
        if (question != null) out.write(question)
        for (l in labels) { val b = l.toByteArray(Charsets.UTF_8); out.write(b.size); out.write(b) }
        out.write(0)
        w16(1)                                  // A
        w16(if (cacheFlush) 0x8001 else 0x0001) // IN
        w16(0); w16(120)                        // TTL 120 s
        w16(4)
        for (p in ip.split('.')) out.write(p.toInt() and 0xFF)
        return out.toByteArray()
    }

    private fun u16(d: ByteArray, i: Int) = ((d[i].toInt() and 0xFF) shl 8) or (d[i + 1].toInt() and 0xFF)

    companion object {
        const val NAME = "bae.local"
    }
}
