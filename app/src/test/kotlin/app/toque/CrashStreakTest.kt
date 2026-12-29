package app.toque

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CrashStreakTest {

    private fun streak(): Pair<CrashStreak, File> {
        val dir = Files.createTempDirectory("streak").toFile()
        val f = File(dir, CrashStreak.FILE)
        return CrashStreak(f) to f
    }

    @Test fun `sans fichier, aucun plantage`() {
        val (s, _) = streak()
        assertEquals(0, s.count)
    }

    @Test fun `les plantages s'additionnent jusqu'a une vie saine`() {
        val (s, _) = streak()
        s.record(100_000)
        s.record(200_000)
        assertEquals(2, s.count)
        s.healthy()
        assertEquals(0, s.count)
    }

    /**
     * Mode sans échec à 2 plantages à la suite : la sortie de secours est proposée à l'écran avant que
     * le filet (3) ne rende l'accueil de lui-même. Une vie saine en sort.
     */
    @Test fun `le mode sans echec commence au deuxieme plantage a la suite`() {
        val (s, _) = streak()
        s.record(100_000)
        assertFalse(s.safeMode)
        s.record(200_000)
        assertTrue(s.safeMode)
        s.healthy()
        assertFalse(s.safeMode)
    }

    /** bae-home.sh (root, sh) lit la première ligne : un nombre seul, rien d'autre. */
    @Test fun `la premiere ligne est le compteur seul, lisible par le script`() {
        val (s, f) = streak()
        s.record(5_000)
        s.record(60_000)
        assertEquals("2", f.readLines().first())
    }

    @Test fun `deux plantages a moins de 10 s sur la meme horloge sont une boucle`() {
        val (s, _) = streak()
        assertFalse(s.record(100_000))
        assertTrue(s.record(105_000))
        assertFalse(s.record(200_000))
    }

    /**
     * APP-M7 : l'horloge est `elapsedRealtime`, remise à zéro au démarrage du robot. Un instant
     * enregistré plus grand que maintenant vient d'un démarrage précédent : pas « récent ».
     * (L'ancienne garde à l'horloge murale se trompait quand l'heure passait de 1970 à aujourd'hui.)
     */
    @Test fun `un instant d'un demarrage precedent n'est pas recent`() {
        val (s, _) = streak()
        s.record(9_000_000)
        assertFalse(s.record(3_000))
        assertEquals(2, s.count)
    }

    @Test fun `un fichier abime vaut zero, sans exception`() {
        val (s, f) = streak()
        f.writeText("n'importe quoi\n")
        assertEquals(0, s.count)
        assertFalse(s.record(1_000))
        assertEquals(1, s.count)
    }

    @Test fun `le script du filet lit le meme fichier`() {
        val script = File("../tools/robot/set-home.sh").readText()
        assertTrue("bae-home.sh doit lire ${CrashStreak.FILE}", script.contains("files/${CrashStreak.FILE}"))
    }
}
