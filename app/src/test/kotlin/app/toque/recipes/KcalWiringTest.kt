package app.toque.recipes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * La page du téléphone filtre et planifie par `r.kcal` (courses.js, `kcalOf`) : le résumé d'une recette doit le
 * porter. Le catalogue ne se prépare pas dans un test JVM (SQLite) : on vérifie les branchements dans la source.
 */
class KcalWiringTest {
    private fun source(path: String): String =
        listOf(File("src/main/kotlin/app/toque/$path"), File("app/src/main/kotlin/app/toque/$path")).first { it.isFile }.readText()

    private val repo = source("recipes/RecipeRepo.kt")

    @Test fun `chaque resume envoye au telephone porte ses calories`() {
        val summaries = Regex("""RecipeJson\.summary\(([^\n]*)\)""").findAll(repo).map { it.groupValues[1] }.toList()
        assertTrue("aucun résumé trouvé", summaries.isNotEmpty())
        for (s in summaries) assertTrue("résumé sans calories : $s", s.contains("kcal = kcal"))
    }

    @Test fun `la fiche porte les memes calories que la liste`() =
        assertTrue(source("web/RobotBackend.kt").contains("kcal = app.recipes.shownKcal(r)"))

    @Test fun `le catalogue deja prepare est refait pour y ajouter les calories`() {
        val v = Regex("""PREPARE_VERSION = (\d+)""").find(repo)!!.groupValues[1].toInt()
        assertTrue("PREPARE_VERSION $v : un catalogue préparé sans « kcal » serait gardé", v >= 5)
        assertEquals(1, Regex("""PREPARE_VERSION = """).findAll(repo).count())
    }
}
