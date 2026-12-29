package app.toque.core

import app.toque.core.machine.HomeApp
import app.toque.core.machine.VendorReturn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Retour définitif à l'appli d'origine : rien n'est dit fait sans avoir été constaté, et au premier
 * échec, ce qui a été changé est remis comme avant (Bae garde la main, en Machine réelle).
 */
class VendorReturnTest {

    /** Robot simulé : note chaque geste, répond ce qu'on lui dit. */
    private class FakeRobot(
        val installed: Boolean = true,
        val motorService: Boolean = true,
        val motorOk: Boolean = true,
        var home: HomeApp.Home = HomeApp.Home.BAE,
        val homeProblem: String? = null,
    ) : VendorReturn.Robot {
        val did = ArrayList<String>()
        override val stockPackage = "com.tecpal.device.mc30"
        override fun stockInstalled() = installed
        override fun hasMotorService() = motorService
        override fun setStockMotor(enabled: Boolean): Boolean {
            did += "moteur " + (if (enabled) "rendu" else "coupé")
            return if (enabled) motorOk else true
        }
        override fun home() = home
        override fun giveHomeBack(): String? {
            did += "accueil rendu"
            if (homeProblem == null) home = HomeApp.Home.STOCK
            return homeProblem
        }
        override fun dropGuard() { did += "filet retiré" }
    }

    @Test fun nothingIsTouchedWithoutTheStockApp() {
        val r = FakeRobot(installed = false)
        val problem = VendorReturn.run(r)
        assertNotNull(problem)
        assertTrue(problem!!.contains("com.tecpal.device.mc30"))
        assertEquals(emptyList<String>(), r.did)
    }

    @Test fun aMotorNotGivenBackStopsEverythingAndIsUndone() {
        val r = FakeRobot(motorOk = false)
        assertNotNull(VendorReturn.run(r))
        // l'état relu n'est pas le bon : on remet le moteur à Bae, on ne touche pas à l'accueil
        assertEquals(listOf("moteur rendu", "moteur coupé"), r.did)
    }

    @Test fun aHomeNotGivenBackPutsTheMotorBack() {
        val r = FakeRobot(homeProblem = "accueil relu : Bae")
        val problem = VendorReturn.run(r)
        assertNotNull(problem)
        assertTrue(problem!!.contains("accueil relu : Bae"))
        assertEquals(listOf("moteur rendu", "accueil rendu", "moteur coupé"), r.did)
    }

    @Test fun bothGivenBackAndRead() {
        val r = FakeRobot()
        assertNull(VendorReturn.run(r))
        // set-home.sh retire lui-même le filet quand il rend l'accueil : rien de plus ici
        assertEquals(listOf("moteur rendu", "accueil rendu"), r.did)
    }

    @Test fun theNetGoesOnlyUnderAHomeReadAsTheStockOne() {
        // déjà sur l'appli d'origine : le filet n'a plus rien à protéger
        val stock = FakeRobot(home = HomeApp.Home.STOCK)
        assertNull(VendorReturn.run(stock))
        assertEquals(listOf("moteur rendu", "filet retiré"), stock.did)
        // lecture ratée ou sélecteur : Bae peut encore être choisie au démarrage, le filet reste
        for (h in listOf(HomeApp.Home.UNKNOWN, HomeApp.Home.CHOOSER, HomeApp.Home.OTHER)) {
            val r = FakeRobot(home = h)
            assertNull(VendorReturn.run(r))
            assertEquals("$h", listOf("moteur rendu"), r.did)
        }
    }

    @Test fun aRobotWithoutMotorServiceOnlyHasItsHomeGivenBack() {
        val r = FakeRobot(motorService = false)
        assertNull(VendorReturn.run(r))
        assertEquals(listOf("accueil rendu"), r.did)
        // et un accueil raté ne « recoupe » pas un moteur qu'on n'a pas touché
        val r2 = FakeRobot(motorService = false, homeProblem = "non")
        assertNotNull(VendorReturn.run(r2))
        assertEquals(listOf("accueil rendu"), r2.did)
    }
}
