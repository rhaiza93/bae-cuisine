package app.toque.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * `KitchenTimer.restore` et `KitchenTimer.pendingMessage` n'ont d'effet que si l'interface les appelle.
 * Ils ont existé sans être appelés : un minuteur ne survivait pas à une relance de Bae, et une fin arrivée
 * sans interface n'était jamais dite. L'activité ne se lance pas dans un test JVM : on vérifie le branchement
 * dans sa source.
 */
class KitchenTimerWiringTest {
    private val source: String = listOf(File("src/main/kotlin/app/toque/ui/MainActivity.kt"), File("app/src/main/kotlin/app/toque/ui/MainActivity.kt"))
        .first { it.isFile }.readText()

    private fun body(signature: String): String {
        val start = source.indexOf(signature)
        assertTrue("$signature introuvable", start >= 0)
        return source.substring(start, source.indexOf("\n    }", start))
    }

    @Test fun `l'ouverture de l'interface passe par la reprise du minuteur`() =
        assertTrue(body("override fun onCreate(").contains("resumeKitchenTimer()"))

    @Test fun `l'interface reprend le minuteur d'avant une relance`() =
        assertTrue(body("private fun resumeKitchenTimer()").contains("KitchenTimer.restore(this)"))

    @Test fun `l'interface dit la fin arrivee pendant son absence`() =
        assertTrue(body("private fun resumeKitchenTimer()").contains("KitchenTimer.pendingMessage"))

    @Test fun `une activite detruite ne recoit plus la fin`() =
        assertTrue(body("override fun onDestroy()").contains("KitchenTimer.onEnd = null"))
}
