package app.toque.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Le script d'écran d'accueil voyage **dans l'APK**, et c'est celui du dépôt.
 *
 * `HomeScreenSetting.set` l'ouvre dans les assets (`robot/set-home.sh`), le recopie dans le dossier
 * privé de Bae et le lance en root. Absent de l'APK, « Démarrer sur Bae » échoue toujours avec
 * « Script d'accueil illisible dans l'application », et le filet ne peut être ni posé ni réparé.
 * Une seule source dans le dépôt, `tools/robot/set-home.sh`, utilisée aussi par
 * `tools\install-robot.ps1` : une copie à la main finirait par diverger.
 */
class SetHomeAssetTest {

    @Test fun `le script embarque est exactement celui du depot`() {
        val source = File("../tools/robot/set-home.sh")
        val embarque = File("build/generated/robotAssets/robot/set-home.sh")
        assertTrue("source introuvable : ${source.absolutePath}", source.isFile)
        assertTrue(
            "le script n'a pas été recopié dans les assets (tâche copyRobotScripts) : ${embarque.absolutePath}",
            embarque.isFile,
        )
        assertEquals(source.readText(), embarque.readText())
    }

    /** Le chemin que Bae ouvre est bien celui où la compilation le dépose. */
    @Test fun `Bae ouvre le script la ou la compilation le depose`() {
        val code = File("src/main/kotlin/app/toque/ui/HomeScreenSetting.kt").readText()
        assertTrue(code.contains("ASSET = \"robot/set-home.sh\""))
    }

    /**
     * Bae lance ce script en root : jamais depuis `/data/local/tmp`, dossier de l'utilisateur `shell`
     * où un chemin fixe peut être remplacé d'avance par un lien symbolique.
     */
    @Test fun `Bae ne lance jamais le script en root depuis data local tmp`() {
        val code = File("src/main/kotlin/app/toque/ui/HomeScreenSetting.kt").readLines()
            .filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("//") || it.trimStart().startsWith("/*") }
            .joinToString("\n")
        assertFalse("un chemin de /data/local/tmp est revenu dans le code lancé en root :\n$code", code.contains("/data/local/tmp"))
    }
}
