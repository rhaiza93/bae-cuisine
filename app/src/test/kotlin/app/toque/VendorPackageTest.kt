package app.toque

import app.toque.core.machine.BoardModel
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * L'appli d'origine est celle du modèle détecté. Sur un Smart, celle du Connect (`de.silpion.mc2`)
 * faisait viser au retour à l'appli d'origine, et à l'écran de démarrage, un paquet absent du robot.
 */
class VendorPackageTest {
    @Test fun smart() = assertEquals(BoardModel.SMART.stockPackage, Prefs.defaultVendorPackage(BoardModel.SMART))
    @Test fun connect() = assertEquals("de.silpion.mc2", Prefs.defaultVendorPackage(BoardModel.CONNECT))
    @Test fun robotNonReconnu() = assertEquals("de.silpion.mc2", Prefs.defaultVendorPackage(null))
}
