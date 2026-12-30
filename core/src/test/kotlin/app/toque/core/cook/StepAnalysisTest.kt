package app.toque.core.cook

import org.junit.Assert.assertEquals
import org.junit.Test

/** COOK-M7 : durées lues dans le texte d'une étape sans réglage machine (minuteur proposé). */
class StepAnalysisTest {
    private fun m(text: String) = StepAnalysis.minutesIn(text)

    @Test fun hoursAndMinutes() {
        assertEquals(90, m("Laisser lever 1 h 30"))
        assertEquals(90, m("Laisser lever 1h30"))
        assertEquals(90, m("Laisser reposer 1 heure 30"))
        assertEquals(120, m("Laisser reposer 2 heures au frais"))
        assertEquals(75, m("Cuire au four 1 h 15 min"))
    }

    @Test fun decimalHours() {
        assertEquals(90, m("Laisser reposer 1,5 h"))
        assertEquals(90, m("Laisser reposer 1.5 h"))
    }

    @Test fun minutes() {
        assertEquals(20, m("Cuire au four 20 min"))
        assertEquals(20, m("Cuire au four 20 minutes"))
        assertEquals(10, m("Laisser reposer 10 à 15 min"))
        assertEquals(0, m("Mixer 30 s"))
    }

    @Test fun wordsThatLookLikeUnits() {
        // « 2 hauts de cuisse » n'est pas 2 h ; « mince » n'est pas « min »
        assertEquals(0, m("Mettre 2 hauts de cuisse dans le four"))
        assertEquals(0, m("Couvrir avec 3 minces tranches de lard"))
        assertEquals(25, m("Disposer 2 hauts de cuisse et cuire au four 25 min"))
    }

    @Test fun needsAContextWord() {
        assertEquals(0, m("Ajouter 2 h de patience"))
        assertEquals(0, m("Mixer 10 min vitesse 4"))
    }

    @Test fun absurdNumbersAreCapped() {
        assertEquals(StepAnalysis.MAX_TIMER_MINUTES, m("Cuire au four 99999999999 min"))
        assertEquals(StepAnalysis.MAX_TIMER_MINUTES, m("Laisser reposer 99999999999 h"))
    }
}
