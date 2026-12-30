package app.toque.recipes

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * `SyncGuard` (core) et `DataAlerts` ne protègent rien s'ils ne sont pas appelés. `SyncGuard` a existé,
 * testé, importé par `OnlineSync`, sans être appelé : une liste du site tronquée effaçait le catalogue.
 * Ni la synchro ni l'activité ne se lancent dans un test JVM : on vérifie le branchement dans la source.
 */
class DataWiringTest {
    private fun source(path: String): String =
        listOf(File("src/main/kotlin/app/toque/$path"), File("app/src/main/kotlin/app/toque/$path")).first { it.isFile }.readText()

    private fun body(src: String, signature: String): String {
        val start = src.indexOf(signature)
        assertTrue("$signature introuvable", start >= 0)
        return src.substring(start, src.indexOf("\n    }", start))
    }

    private val sync = source("recipes/OnlineSync.kt")

    @Test fun `la synchro demande a SyncGuard avant d'effacer des recettes`() {
        val run = body(sync, "private fun run(")
        val ask = run.indexOf("SyncGuard.mayRemove(")
        assertTrue("SyncGuard.mayRemove absent de la synchro", ask >= 0)
        assertTrue("removeAllExcept appelé avant la garde", run.indexOf("removeAllExcept(") > ask)
    }

    @Test fun `les refus de suppression survivent d'une synchro a l'autre`() {
        assertTrue(body(sync, "private fun writeIndex(").contains("\"refusals\""))
        assertTrue(body(sync, "private fun readIndex(").contains("Refusals.fromMap"))
    }

    @Test fun `l'index de synchro est ecrit et relu par SafeFile`() {
        assertTrue(body(sync, "private fun writeIndex(").contains("SafeFile.writeText("))
        assertTrue(body(sync, "private fun readIndex(").contains("SafeFile.read("))
    }

    @Test fun `des recettes creees illisibles sont dites a l'ecran`() {
        val load = body(source("recipes/RecipeRepo.kt"), "private fun loadUsers(")
        assertTrue(load.substringAfter("Loaded.Broken").contains("DataAlerts.add("))
        assertTrue(load.substringAfter("fromBackup").contains("DataAlerts.add("))
    }

    @Test fun `l'activite ecoute les alertes de donnees et s'en defait`() {
        val main = source("ui/MainActivity.kt")
        assertTrue(body(main, "override fun onStart(").contains("DataAlerts.onAlert = dataAlert"))
        assertTrue(body(main, "override fun onStop(").contains("DataAlerts.onAlert = null"))
    }
}
