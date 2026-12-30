package app.toque.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Le cadre de la molette se pose seul sur un autre élément quand l'écran se reconstruit sous lui
 * (« Lancer » prend la place de « J'ai vérifié »). Un deuxième appui rapide ne doit pas déclencher
 * ce nouvel élément sans que la personne l'ait vu.
 */
class KnobGuardTest {
    @Test fun `appui juste apres un deplacement tout seul, ignore`() =
        assertTrue(KnobGuard.ignorePress(now = 10_300, relocatedAt = 10_000))

    @Test fun `appui apres avoir vu le cadre, accepte`() =
        assertFalse(KnobGuard.ignorePress(now = 10_000 + KnobGuard.RELOCATE_GUARD_MS, relocatedAt = 10_000))

    @Test fun `cadre place par la personne elle-meme, jamais de garde`() =
        assertFalse(KnobGuard.ignorePress(now = 300, relocatedAt = 0))
}
