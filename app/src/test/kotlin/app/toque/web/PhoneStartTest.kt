package app.toque.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Robot en veille : aucun départ demandé par un téléphone sans quelqu'un devant le robot. */
class PhoneStartTest {
    private var on = false
    /** Temps que met l'écran à s'allumer (null : jamais). */
    private var delay: Long? = 700
    private var clock = 1_000L
    private var where = ""
    private var waited = 0L
    private var woken = false
    private var asks = 0
    private val ran = ArrayList<String>()
    private var outcome = WebBackend.Outcome(200, mapOf("ok" to true))

    private val gate = PhoneStart(object : PhoneStart.Screen {
        override fun isOn(): Boolean { if (woken && delay.let { it != null && waited >= it }) on = true; return on }
        override fun wake() { woken = true; waited = 0 }
        override fun show() {}
        override fun ask() { asks++ }
        override fun pause(ms: Long) { waited += ms }
    }, { clock }, { where }, { path, body -> ran += path + (body["action"] ?: ""); outcome })

    private val none = emptyMap<String, Any?>()
    private fun action(a: String) = mapOf<String, Any?>("action" to a)
    private val starts = listOf("/api/cook" to none, "/api/manual" to none, "/api/warm" to none,
        "/api/control" to action("resume"), "/api/control" to action("added"), "/api/control" to action("skip"), "/api/control" to action("timer"))

    private fun sleep() { on = false; woken = false }

    @Test fun ecranAllumeCommeAvant() {
        on = true
        for ((p, b) in starts) assertNull("$p $b", gate.gate(p, b))
        assertEquals(0, asks)
        assertNull(gate.pending())
    }

    @Test fun enVeilleRienNePartSansConfirmation() {
        for ((p, b) in starts) {
            sleep(); ran.clear()
            assertEquals("$p $b", 409, gate.gate(p, b)?.status)
            assertTrue(on)
            assertTrue(ran.isEmpty())
            assertNull(gate.accept(gate.pending()!!))
            assertEquals(listOf(p + (b["action"] ?: "")), ran)
            assertNull(gate.pending())
        }
    }

    /** L'écran est allumé, mais par le téléphone : rappuyer ne suffit pas, même après l'expiration. */
    @Test fun rappuyerSurLeTelephoneNeContournePas() {
        repeat(3) { assertEquals(409, gate.gate("/api/manual", none)?.status) }
        clock += PhoneStart.VALID_MS
        assertNull(gate.pending())
        assertEquals(409, gate.gate("/api/manual", none)?.status)
        assertTrue(ran.isEmpty())
        gate.touched()   // quelqu'un touche le robot
        assertNull(gate.gate("/api/manual", none))
        assertNull(gate.pending())
    }

    @Test fun demandeExpireeOuAnnulee() {
        gate.gate("/api/manual", none)
        val p = gate.pending()!!
        clock += PhoneStart.VALID_MS
        assertNotNull(gate.accept(p))
        sleep(); gate.gate("/api/manual", none)
        val q = gate.pending()!!
        gate.cancel(q)
        assertNotNull(gate.accept(q))
        assertTrue(ran.isEmpty())
    }

    @Test fun seuleLaDerniereDemandeCompte() {
        gate.gate("/api/manual", none)
        val old = gate.pending()!!
        gate.gate("/api/warm", none)
        assertNotNull(gate.accept(old))
        assertNull(gate.accept(gate.pending()!!))
        assertEquals(listOf("/api/warm"), ran)
    }

    @Test fun etapeChangeeEntreTemps() {
        where = "1 2 add"
        gate.gate("/api/control", action("added"))
        val p = gate.pending()!!
        where = "1 3 add"
        assertNotNull(gate.accept(p))
        assertTrue(ran.isEmpty())
    }

    @Test fun refusDuMoteurTransmis() {
        gate.gate("/api/manual", none)
        outcome = WebBackend.Outcome(409, mapOf("error" to "Ferme le couvercle."))
        assertEquals("Ferme le couvercle.", gate.accept(gate.pending()!!))
    }

    @Test fun ecranQuiNeSAllumePas() {
        delay = null
        for ((p, b) in starts) {
            assertEquals(409, gate.gate(p, b)?.status)
            assertNull(gate.pending())
            assertTrue(waited <= PhoneStart.WAIT_MS)
        }
        assertEquals(0, asks)
    }

    /** Arrêter ne dépend jamais de l'écran, et abandonne la demande en attente ; la mise en veille aussi. */
    @Test fun arretToujoursPossible() {
        for ((p, b) in listOf("/api/control" to action("stop"), "/api/sleep" to none)) {
            sleep(); gate.gate("/api/manual", none)
            assertNotNull(gate.pending())
            assertNull(gate.gate(p, b))
            assertNull(gate.pending())
        }
        sleep(); delay = null
        for (a in listOf("stop", "pause", "wait", "clear")) assertNull(a, gate.gate("/api/control", action(a)))
        assertNull(gate.gate("/api/tare", none))
    }
}
