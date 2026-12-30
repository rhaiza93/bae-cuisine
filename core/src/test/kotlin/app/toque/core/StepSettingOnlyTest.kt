package app.toque.core

import app.toque.core.i18n.I18n
import app.toque.core.i18n.Language
import app.toque.core.recipes.Step
import app.toque.core.recipes.StepMachine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Étape réduite à son réglage : enchaînable, que son texte soit le résumé français enregistré ou celui de l'interface. */
class StepSettingOnlyTest {
    private val m = StepMachine(seconds = 300, speed = 1, tempC = 100)

    @Test fun texteEnregistreEnFrancaisAvecInterfaceEnAnglais() {
        I18n.install(listOf(Language("xx", "Test", mapOf("vitesse %d" to "speed %d"))))
        I18n.select("xx")
        try {
            // le résumé de l'interface est traduit, la recette garde le français (COOK-H2)
            assertTrue(m.summary != m.frenchSummary)
            assertTrue(Step(m.frenchSummary, m).settingOnly)
            assertTrue(Step(m.summary, m).settingOnly)
            assertTrue(Step("", m).settingOnly)
            assertFalse(Step("Ajouter les carottes puis " + m.frenchSummary, m).settingOnly)
            assertFalse(Step(m.frenchSummary).settingOnly)
        } finally {
            I18n.install(emptyList())
            I18n.select("fr")
        }
    }
}
