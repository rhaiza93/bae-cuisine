package app.toque.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Les scripts de `tools/robot/` s'exécutent dans le shell d'Android, qui n'accepte **que** des fins
 * de ligne Unix : un seul retour chariot et il lit le `\r` comme un caractère de commande, échoue sur
 * « : not found » puis sur une erreur de syntaxe, et le script ne fait rien.
 *
 * Pourquoi un essai et pas seulement `.gitattributes` : le dépôt déclare bien `*.sh text eol=lf`,
 * mais cela ne protège que ce qui est **commité**. Une copie du dossier de travail peut porter des
 * CRLF (fichier créé sous Windows avant la règle, outil qui réécrit le fichier…), et ce sont ces
 * copies-là que lisent `tools/install-robot.ps1` **et** la recopie de `set-home.sh` dans les assets de
 * l'APK. C'est arrivé : le filet anti-enfermement de la tâche 11 a été installé sur un vrai robot en
 * étant inexécutable, et aucun essai ne l'a vu — ceux qui existaient affirmaient sur le *texte* du
 * script, qui est le même avec ou sans `\r`.
 */
class RobotScriptsTest {
    private val dir = File("../tools/robot")

    private fun scripts(): List<File> {
        assertTrue("dossier introuvable : ${dir.absolutePath}", dir.isDirectory)
        val found = dir.listFiles()!!.filter { it.name.endsWith(".sh") }.sortedBy { it.name }
        // Sans cette borne, un dossier vide ou mal localisé rendrait l'essai vert sans rien vérifier.
        assertTrue("aucun script trouvé dans ${dir.absolutePath}", found.isNotEmpty())
        return found
    }

    @Test fun aRobotScriptNeverCarriesWindowsLineEndings() {
        for (f in scripts()) {
            assertFalse(
                "${f.name} contient un retour chariot (CRLF) : le shell d'Android ne l'exécutera pas",
                f.readBytes().contains('\r'.code.toByte()),
            )
        }
    }

    @Test fun aRobotScriptStartsWithAShellLine() {
        for (f in scripts()) {
            val first = f.readBytes().takeWhile { it != '\n'.code.toByte() }.toByteArray().decodeToString()
            assertTrue("${f.name} ne commence pas par un #! : $first", first.startsWith("#!"))
        }
    }
}
