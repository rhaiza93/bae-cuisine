package app.toque

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DataAlertsTest {
    @After fun reset() { DataAlerts.onAlert = null; DataAlerts.drain() }

    @Test fun `un message est dit une fois, puis la file est vide`() {
        DataAlerts.add("a"); DataAlerts.add("a"); DataAlerts.add("b")
        assertEquals(listOf("a", "b"), DataAlerts.drain())
        assertTrue(DataAlerts.drain().isEmpty())
    }

    @Test fun `l'interface est prevenue a chaque ajout`() {
        var calls = 0
        DataAlerts.onAlert = Runnable { calls++ }
        DataAlerts.add("a")
        assertEquals(1, calls)
    }

    @Test fun `un rappel qui plante n'empeche pas l'ajout`() {
        DataAlerts.onAlert = Runnable { throw IllegalStateException() }
        DataAlerts.add("a")
        assertEquals(listOf("a"), DataAlerts.drain())
    }
}
