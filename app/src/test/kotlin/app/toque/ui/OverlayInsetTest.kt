package app.toque.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Le voile des fenêtres laisse toujours Pause et Stop touchables (UI-H1). */
class OverlayInsetTest {

    @Test fun theMachineBarStaysOutsideTheScrim() {
        assertEquals(96, OverlayInset.bottom(barVisible = true, barHeight = 96, stopZoneTop = null, rootTop = 0, rootHeight = 800))
        // la barre visible prime : la rangée d'un écran ne la remplace pas
        assertEquals(96, OverlayInset.bottom(barVisible = true, barHeight = 96, stopZoneTop = 500, rootTop = 0, rootHeight = 800))
    }

    @Test fun withoutTheBarTheScreenStopRowStaysOutside() {
        // cuisson guidée : barre masquée, la rangée Pause/Stop de l'écran commence à y = 680
        assertEquals(120, OverlayInset.bottom(barVisible = false, barHeight = 96, stopZoneTop = 680, rootTop = 0, rootHeight = 800))
        // racine décalée dans la fenêtre (barre d'état) : la marge se compte depuis le bas de la racine
        assertEquals(120, OverlayInset.bottom(barVisible = false, barHeight = 96, stopZoneTop = 704, rootTop = 24, rootHeight = 800))
    }

    @Test fun nothingToKeepOutsideMeansAFullScrim() {
        assertEquals(0, OverlayInset.bottom(barVisible = false, barHeight = 96, stopZoneTop = null, rootTop = 0, rootHeight = 800))
        // une rangée annoncée sous le bas de l'écran ne réserve rien
        assertEquals(0, OverlayInset.bottom(barVisible = false, barHeight = 96, stopZoneTop = 900, rootTop = 0, rootHeight = 800))
    }

    @Test fun theDialogKeepsTwoThirdsOfTheScreen() {
        // une rangée annoncée trop haut ne mange pas la fenêtre : un tiers de l'écran au plus
        assertEquals(266, OverlayInset.bottom(barVisible = false, barHeight = 96, stopZoneTop = 100, rootTop = 0, rootHeight = 800))
    }
}
