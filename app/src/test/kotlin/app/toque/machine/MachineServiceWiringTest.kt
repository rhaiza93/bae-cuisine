package app.toque.machine

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Le service ne se lance pas dans un test JVM : on vérifie ses branchements dans la source.
 *
 * Le contrôleur juge tout avec le codec de sa boucle : trames envoyées à la carte, crans de vitesse et
 * de température acceptés, présomption de contenu chaud (`!codec.temperatureReliable`). Une boucle créée
 * sans codec prend celui du Connect, même sur un Smart.
 */
class MachineServiceWiringTest {
    private val source: String = listOf(File("src/main/kotlin/app/toque/machine/MachineService.kt"), File("app/src/main/kotlin/app/toque/machine/MachineService.kt"))
        .first { it.isFile }.readText()

    private fun body(signature: String, end: String = "\n    }"): String {
        val start = source.indexOf(signature)
        assertTrue("$signature introuvable", start >= 0)
        return source.substring(start, source.indexOf(end, start))
    }

    @Test fun `la boucle machine recoit le codec du robot detecte`() =
        assertTrue(body("val l = MachineLoop(", "\n        )").contains("codec = codec"))

    @Test fun `une reference de bol vide abandonnee le reste apres une relance`() {
        val publish = body("private fun publish(")
        assertTrue(publish.contains("prefs.emptyBowlG = s.emptyBowlG"))
        assertTrue(publish.contains("prefs.emptyBowlCoveredG = s.emptyBowlCoveredG"))
    }
}
