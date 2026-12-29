package app.toque.web

import app.toque.core.machine.LinkState
import app.toque.core.machine.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Ce que la page téléphone reçoit comme **mesure**. Une jauge en direct ne doit jamais afficher un
 * zéro qui n'est pas une mesure : sur le Smart la base annonce 0 °C au repos, bol bouillant compris,
 * et le poids net est inconnu tant que le bol vide n'a pas été pesé. L'état publié doit donc porter
 * de quoi écrire « — », et pas seulement le chiffre.
 */
class StateJsonHonestyTest {
    @Test fun aSmartPublishesWhatItDoesNotKnow() {
        val smart = Snapshot(
            link = LinkState.READY, hasSample = true, bowlDetected = true,
            actualTempC = 0, tempReliable = false, contentMayBeHot = true,
            weightG = 0, weightKnown = false, emptyBowlRefsMissing = true,
        )
        val m = StateJson.machine(smart)
        assertEquals(false, m["tempKnown"])
        assertEquals(true, m["contentMayBeHot"])
        assertEquals(false, m["weightKnown"])
        // le verdict de sûreté, que la page consulte au lieu de le redériver
        assertEquals(true, m["hot"])
        // et de quoi expliquer le « — » de la balance au lieu de le laisser passer pour une panne
        assertEquals(true, m["emptyBowlRefsMissing"])
    }

    /** Référence de bol vide contredite : publiée, pour que la page propose de repeser le bol vide. */
    @Test fun aDoubtfulScaleReferenceIsPublished() {
        assertEquals(true, StateJson.machine(Snapshot(link = LinkState.READY, hasSample = true, scaleReferenceDoubtful = true))["scaleReferenceDoubtful"])
        assertEquals(false, StateJson.machine(Snapshot(link = LinkState.READY, hasSample = true))["scaleReferenceDoubtful"])
    }

    /** Une mesure positive reste vraie même sur cette base : elle sous-estime, elle ne surestime pas. */
    @Test fun aPositiveReadingStaysAMeasurement() {
        val m = StateJson.machine(Snapshot(link = LinkState.READY, hasSample = true, actualTempC = 80, tempReliable = false))
        assertEquals(true, m["tempKnown"])
        assertEquals(80, m["tempC"])
    }

    /** Le Connect ne change pas : sa sonde répond, tout est connu. */
    @Test fun aConnectPublishesEverythingAsKnown() {
        val m = StateJson.machine(Snapshot(link = LinkState.READY, hasSample = true, actualTempC = 23))
        assertEquals(true, m["tempKnown"])
        assertEquals(false, m["contentMayBeHot"])
        assertEquals(true, m["weightKnown"])
        assertEquals(false, m["hot"])
        assertEquals(false, m["emptyBowlRefsMissing"])
        assertEquals(false, m["emptyBowlRefsMeasured"])
    }
}
