package app.toque.core

import app.toque.core.machine.BoardOffer
import app.toque.core.protocol.ConnectCodec
import app.toque.core.protocol.SmartCodec
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * La cuisson manuelle se règle en degrés de la table de la base. Un réglage venu d'une recette est ramené
 * au degré de cette table le plus proche sans dépasser : 42 °C donne 40 °C sur un Smart, que la table de
 * l'application ignore, et 37 °C sur un Connect.
 */
class BoardDegreeTest {
    private val connect = ConnectCodec
    private val smart = SmartCodec()

    @Test fun smartGardeSes40Degres() {
        assertEquals(40, BoardOffer.boardDegreeAtMost(42, smart))
        assertEquals(40, BoardOffer.boardDegreeAtMost(40, smart))
    }

    @Test fun connectRetombeA37() {
        assertEquals(37, BoardOffer.boardDegreeAtMost(42, connect))
        assertEquals(37, BoardOffer.boardDegreeAtMost(40, connect))
    }

    @Test fun degreDeLaTableInchange() {
        assertEquals(100, BoardOffer.boardDegreeAtMost(100, connect))
        assertEquals(100, BoardOffer.boardDegreeAtMost(100, smart))
    }

    @Test fun sousLePremierCranPasDeChauffe() {
        assertEquals(0, BoardOffer.boardDegreeAtMost(0, smart))
        assertEquals(0, BoardOffer.boardDegreeAtMost(20, connect))
    }
}
