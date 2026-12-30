package app.toque.core.cook

import app.toque.core.i18n.I18n
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Un lancement refusé faute d'accord doit se reconnaître quelle que soit la langue : l'interface propose alors
 * l'accord au lieu d'un message sans issue. Reconnu jusqu'ici par le mot « mixage chaud », c'est-à-dire en
 * français seulement, et jamais pour le Turbo seul (le cas d'un Smart, bol présumé chaud).
 */
class ConsentPromptTest {
    @After fun french() = I18n.select("fr")

    private fun install(code: String) {
        val dir = File("../app/src/main/assets/lang")
        I18n.install(dir.listFiles()!!.filter { it.name.endsWith(".json") }.map { I18n.parse(it.name.removeSuffix(".json"), it.readText()) })
        I18n.select(code)
    }

    @Test fun `les trois demandes d'accord sont reconnues dans chaque langue`() {
        for (code in listOf("fr", "en", "de")) {
            install(code)
            assertTrue(code, CookEngine.isConsentPrompt(CookEngine.blendConsentPrompt))
            assertTrue(code, CookEngine.isConsentPrompt(CookEngine.turboConsentPrompt))
            assertTrue(code, CookEngine.isConsentPrompt(CookEngine.bothConsentPrompt))
        }
    }

    @Test fun `un autre refus n'est pas une demande d'accord`() {
        install("en")
        assertFalse(CookEngine.isConsentPrompt(null))
        assertFalse(CookEngine.isConsentPrompt(""))
        assertFalse(CookEngine.isConsentPrompt(CookEngine.REVIEW_REFUSAL))
        assertFalse(CookEngine.isConsentPrompt(CookEngine.HOT_MESSAGE))
    }
}
