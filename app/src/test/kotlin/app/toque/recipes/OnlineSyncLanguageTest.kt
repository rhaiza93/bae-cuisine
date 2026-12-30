package app.toque.recipes

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Les recettes synchronisées sont demandées en français, quelle que soit la langue de l'interface : les
 * règles de lecture (arrêts « à toi », fouet, ajouts pesés…) sont écrites pour des textes français, et la
 * traduction se fait à l'affichage. La synchro ne se lance pas dans un test JVM : on lit sa source.
 */
class OnlineSyncLanguageTest {
    private val source: String = listOf(File("src/main/kotlin/app/toque/recipes/OnlineSync.kt"), File("app/src/main/kotlin/app/toque/recipes/OnlineSync.kt"))
        .first { it.isFile }.readText()

    @Test fun `la synchro demande les recettes en francais`() {
        val run = source.substring(source.indexOf("private fun run("))
        assertTrue(run.substringBefore("\n    }").contains("McOnline.RECIPE_LANGUAGE"))
        assertFalse(run.substringBefore("\n    }").contains("languageFor(I18n.code)"))
    }
}
