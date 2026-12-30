package app.toque.web

import app.toque.core.json.obj
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** WEB-M7 : coupure secteur pendant une écriture, ou fichier abîmé : on ne repart jamais de zéro en écrasant tout. */
class UserStoreTest {
    private val dir: File = Files.createTempDirectory("userstore").toFile()
    private val file = File(dir, "web.json")

    @After fun clean() { dir.deleteRecursively() }

    private fun noteOf(s: UserStore, id: String) = s.notesJson()["notes"].obj()[id].obj()["note"]

    @Test fun truncatedFileIsReadBackFromThePreviousVersion() {
        val s = UserStore(file)
        s.note("soupe", mapOf("note" to "Bonne"))
        s.note("tarte", mapOf("note" to "Parfaite"))
        file.writeText(file.readText().take(20))          // écriture coupée
        val again = UserStore(file)
        assertEquals("Bonne", noteOf(again, "soupe"))     // version précédente relue
        assertTrue("copie de l'abîmé gardée", dir.listFiles()!!.any { it.name.startsWith("web.json.bad") })
    }

    @Test fun unreadableFileIsKeptAsideBeforeBeingReplaced() {
        file.writeText("{\"notes\": {\"soupe\": {\"note\": \"Bonne\"")   // illisible, sans copie précédente
        val s = UserStore(file)
        s.note("tarte", mapOf("note" to "Parfaite"))
        val bad = dir.listFiles()!!.single { it.name.startsWith("web.json.bad") }
        assertTrue(bad.readText().contains("Bonne"))
    }

    /** Version précédente relue : rev ne revient pas à une valeur déjà vue par les téléphones. */
    @Test fun revisionNeverGoesBackAfterAFallback() {
        val s = UserStore(file)
        s.note("soupe", mapOf("note" to "Bonne"))
        s.note("tarte", mapOf("note" to "Parfaite"))
        val seen = s.rev
        file.writeText("{")
        assertTrue(UserStore(file).rev > seen)
    }
}
