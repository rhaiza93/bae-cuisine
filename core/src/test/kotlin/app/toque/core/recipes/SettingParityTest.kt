package app.toque.core.recipes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Le robot (Cookomix.setting) et la page du téléphone (parseSetting dans app.js) lisent les réglages d'une étape
 * importée. Ils doivent répondre pareil : une seule liste de cas, `reglages-importes.txt`, vérifiée des deux côtés.
 */
class SettingParityTest {
    private val cases: File = listOf(File("src/test/resources/reglages-importes.txt"), File("core/src/test/resources/reglages-importes.txt")).first { it.isFile }

    private fun describe(m: StepMachine?): String = when {
        m == null -> "aucun"
        m.program == StepProgram.TURBO -> "turbo ${m.pulses}"
        m.program == StepProgram.KNEAD -> "petrir ${m.seconds}"
        m.program == StepProgram.STEAM -> "vapeur ${m.seconds}"
        else -> "manuel ${m.seconds} v${m.speed} ${m.tempC}" + if (m.reverse) " inverse" else ""
    }

    @Test fun `le robot lit chaque cas comme attendu`() {
        val wrong = cases.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.mapNotNull { line ->
            val (text, expected) = line.split('\t')
            val got = describe(Cookomix.setting(text))
            if (got == expected) null else "$text : attendu « $expected », lu « $got »"
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    @Test fun `la page du telephone lit chaque cas comme le robot`() {
        val root = cases.absoluteFile.parentFile.parentFile.parentFile.parentFile.parentFile
        val script = File(root, "tools/web-dev/test-reglages.js")
        assumeTrue("node absent : test de la page non joué", nodeAvailable())
        val p = ProcessBuilder("node", script.path, File(root, "app/src/main/assets/web").path, cases.path).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue("node ne répond pas", p.waitFor(60, TimeUnit.SECONDS))
        assertEquals(out, 0, p.exitValue())
    }

    private fun nodeAvailable(): Boolean = try {
        val p = ProcessBuilder("node", "--version").redirectErrorStream(true).start()
        p.inputStream.readBytes()
        p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0
    } catch (_: Exception) {
        false
    }
}
