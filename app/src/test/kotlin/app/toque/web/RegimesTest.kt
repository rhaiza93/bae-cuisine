package app.toque.web

import app.toque.core.json.Json
import app.toque.core.recipes.RecipeCodec
import app.toque.core.recipes.RecipeSource
import app.toque.recipes.Regimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Le robot donne les mêmes réponses que le téléphone (régimes, allergies, saisons) : regimes-attendus.json vient de courses.js. */
class RegimesTest {
    private fun asset(p: String): File = listOf(File("src/main/assets/$p"), File("app/src/main/assets/$p")).first { it.isFile }
    private val regimes = Regimes(asset("robot/regimes.json").readText())

    @Test fun sameAnswersAsThePhone() {
        val expected = Json.parse(javaClass.classLoader!!.getResource("regimes-attendus.json")!!.readText()) as Map<*, *>
        var seen = 0
        for (f in listOf("toque-recettes-perso.json", "toque-recettes-monde.json")) {
            for (r in RecipeCodec.decodeFile(asset("recettes/$f").readText(), RecipeSource.IMPORTED).first) {
                val e = expected[r.id] as? Map<*, *> ?: continue
                seen++
                val kw = regimes.keywords(r.allIngredients.map { it.name }, r.title)
                val m = regimes.mask(kw, r.tags)
                assertEquals("${r.id} : régimes", e["diets"], regimes.diets.filter { m and it.bit != 0 }.map { it.id })
                assertEquals("${r.id} : saisons", (e["months"] as List<*>).map { (it as Number).toInt() }, (1..12).filter { regimes.inSeason(kw, it) })
            }
        }
        assertTrue("trop peu de recettes comparées ($seen)", seen > 150)
        assertEquals(15, regimes.diets.size)
    }

    @Test fun exclusions() {
        val re = regimes.excluded("champignons")!!
        assertTrue(re.containsMatchIn(" 200 g champignon de paris "))
        assertFalse(re.containsMatchIn(" carottes "))
        assertTrue(Regimes.batchKcal(2000, 4, "Plats"))
        assertFalse(Regimes.batchKcal(600, 4, "Plats"))
    }

    @Test fun caloriesAfficheesIdentiquesDansLaFicheEtLaListe() {
        // une seule règle : valeur d'un bocal entier ignorée (0), sinon la valeur lue
        assertEquals(0, Regimes.shownKcal(2000, 4, "Plats"))
        assertEquals(0, Regimes.shownKcal(800, 2, "Pains"))
        assertEquals(600, Regimes.shownKcal(600, 4, "Plats"))
        assertEquals(0, Regimes.shownKcal(-5, 4, "Plats"))
    }
}
