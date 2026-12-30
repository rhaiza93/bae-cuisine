package app.toque.machine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Le cran de la table du fil (les 40 °C du Smart) traverse l'IPC avec le programme. Sans lui, un réglage à
 * 40 °C choisi dans l'interface repartait à 37 °C de l'autre côté.
 */
class IpcSmartLevelsTest {
    @Test fun `aucun cran du fil s'ecrit -1`() =
        assertArrayEquals(intArrayOf(-1, 2), Ipc.smartWire(listOf(null, 2)))

    @Test fun `relu tel quel, -1 redevient aucun`() =
        assertEquals(listOf(null, 2), Ipc.smartLevels(intArrayOf(-1, 2), 2))

    @Test fun `un pair plus ancien ne les envoie pas, aucune phase n'en a`() =
        assertEquals(listOf(null, null), Ipc.smartLevels(null, 2))

    @Test fun `taille fausse, programme refuse`() =
        assertNull(Ipc.smartLevels(intArrayOf(3), 2))
}
