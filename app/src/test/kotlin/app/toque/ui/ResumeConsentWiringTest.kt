package app.toque.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/** La reprise d'une recette propose l'accord sur chacune des demandes du moteur, et pas sur un mot français. */
class ResumeConsentWiringTest {
    private val source: String = listOf(File("src/main/kotlin/app/toque/ui/MainActivity.kt"), File("app/src/main/kotlin/app/toque/ui/MainActivity.kt"))
        .first { it.isFile }.readText()

    private val resume: String = source.substring(source.indexOf("fun resumeRecipe(")).let { it.substring(0, it.indexOf("\n    }")) }

    @Test fun `les deux refus de la reprise passent par la reconnaissance du moteur`() =
        assertEquals(2, Regex("""CookEngine\.isConsentPrompt\(e(rr|2)\)""").findAll(resume).count())

    @Test fun `plus de reconnaissance par un mot francais`() =
        assertFalse(resume.contains("\"mixage chaud\" in"))
}
