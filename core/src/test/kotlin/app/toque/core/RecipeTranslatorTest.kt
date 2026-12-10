package app.toque.core

import app.toque.core.cook.StepAnalysis
import app.toque.core.cook.StepDoses
import app.toque.core.recipes.Ingredient
import app.toque.core.recipes.IngredientGroup
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.RecipeCodec
import app.toque.core.recipes.RecipeSource
import app.toque.core.recipes.RecipeTranslator
import app.toque.core.recipes.Step
import app.toque.core.recipes.StepMachine
import app.toque.core.recipes.StepProgram
import app.toque.core.recipes.Weigh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RecipeTranslatorTest {
    private val recettesDir = File("../app/src/main/assets/recettes")

    @Test fun allBundledRecipesHaveEnAndDePhraseCoverage() {
        val en = RecipeTranslator.decodePhrases(File(recettesDir, "phrases-en.json").readText())
        val de = RecipeTranslator.decodePhrases(File(recettesDir, "phrases-de.json").readText())
        assertTrue(en.size >= 1300)
        assertTrue(de.size >= 1300)

        for (file in listOf("toque-recettes-perso.json", "toque-recettes-monde.json")) {
            val recipes = RecipeCodec.decodeFile(File(recettesDir, file).readText(), RecipeSource.IMPORTED).first
            assertTrue(recipes.isNotEmpty())
            for (r in recipes) {
                for ((lang, phrases) in listOf("en" to en, "de" to de)) {
                    val tr = RecipeTranslator.translate(r, lang, phrases)
                    assertTrue("Missing title translation in $lang for ${r.id}", en.containsKey(r.title.trim()))
                    for (it in r.allIngredients) {
                        if (it.unit.isNotBlank()) assertTrue("Missing unit '${it.unit}' in $lang", phrases.containsKey(it.unit.trim()))
                        if (it.name.isNotBlank()) assertTrue("Missing ing '${it.name}' in $lang", phrases.containsKey(it.name.trim()))
                        if (it.note.isNotBlank()) assertTrue("Missing note '${it.note}' in $lang", phrases.containsKey(it.note.trim()))
                    }
                    for (s in r.steps) {
                        if (s.text.isNotBlank()) assertTrue("Missing step '${s.text}' in $lang (${r.id})", phrases.containsKey(s.text.trim()))
                        s.weigh?.label?.takeIf { it.isNotBlank() }?.let { wl ->
                            assertTrue("Missing weigh '$wl' in $lang", phrases.containsKey(wl.trim()))
                        }
                    }
                    assertEquals(r.allIngredients.size, tr.allIngredients.size)
                    assertEquals(r.steps.size, tr.steps.size)
                }
            }
        }
    }

    @Test fun ruleFallbackTranslatesUnseenFrenchRecipeAndPreservesStopsAndDoses() {
        val fr = Recipe(
            id = "web-999",
            title = "Velouté de pommes de terre aux carottes",
            servings = 4,
            ingredients = listOf(
                IngredientGroup(
                    "Dans le bol",
                    listOf(
                        Ingredient("400", "g", "pommes de terre", "en dés"),
                        Ingredient("2", "gousses", "ail", "pelées"),
                        Ingredient("1", "c. à soupe", "huile d'olive", "facultatif"),
                    ),
                ),
            ),
            steps = listOf(
                Step("Mettre l'ail dans le bol, hacher.", StepMachine(StepProgram.MANUAL, 5, 5)),
                Step("Ajouter l'huile d'olive et les pommes de terre, faire revenir.", StepMachine(StepProgram.MANUAL, 180, 1, 120), Weigh("Pommes de terre", 400)),
            ),
        )
        assertTrue(RecipeTranslator.looksFrench(fr))

        val en = RecipeTranslator.translate(fr, "en")
        assertTrue(en.ingredients[0].items[0].name.contains("potatoes", ignoreCase = true))
        assertEquals("cloves", en.ingredients[0].items[1].unit)
        assertEquals("tbsp", en.ingredients[0].items[2].unit)
        assertEquals("400", en.ingredients[0].items[0].qty)
        assertEquals(400, en.steps[1].weigh?.grams)
        assertTrue(en.steps[0].text.contains("bowl", ignoreCase = true))
        assertTrue(en.steps[1].text.contains("sauté", ignoreCase = true) || en.steps[1].text.contains("potatoes", ignoreCase = true))

        val de = RecipeTranslator.translate(fr, "de")
        assertTrue(de.ingredients[0].items[0].name.contains("Kartoffeln"))
        assertEquals("Zehen", de.ingredients[0].items[1].unit)
        assertEquals("EL", de.ingredients[0].items[2].unit)
        assertTrue(de.steps[0].text.contains("Mixtopf"))

        val canonPlan = StepAnalysis.plan(fr)
        val dispPlan = RecipeTranslator.translatePlan(canonPlan, en)
        assertEquals(canonPlan.stops, dispPlan.stops)
        assertEquals(canonPlan.steps.map { it.stop }, dispPlan.steps.map { it.stop })
        assertEquals(en.steps[0].text, dispPlan.steps[0].text)
        assertEquals(fr.title, dispPlan.origTitle)
        assertEquals(fr.steps[0].text, dispPlan.steps[0].origText)
        assertEquals("Pommes de terre", dispPlan.steps[1].origWeighLabel)

        val canonDoses = StepDoses.of(fr, 0)
        val dispDoses = RecipeTranslator.translateDoses(fr, en, canonDoses)
        assertEquals(canonDoses.size, dispDoses.size)
        assertTrue(dispDoses.any { it.name.contains("garlic", ignoreCase = true) })
    }

    @Test fun alreadyEnglishOrGermanRecipeIsNotTouched() {
        val enOfficial = Recipe(
            id = "web-123",
            title = "Creamy Pumpkin Soup",
            ingredients = listOf(IngredientGroup("", listOf(Ingredient("500", "g", "pumpkin", "diced"), Ingredient("1", "tbsp", "olive oil")))),
            steps = listOf(Step("Put pumpkin in the bowl and chop."), Step("Add water and simmer for 20 min.")),
        )
        assertFalse(RecipeTranslator.looksFrench(enOfficial))
        assertEquals(enOfficial, RecipeTranslator.translate(enOfficial, "en"))
    }

    @Test fun cachedTranslationJsonRoundTripAppliesCleanly() {
        val fr = Recipe(
            id = "user-1",
            title = "Ma soupe",
            notes = "Servir chaud.",
            ingredients = listOf(IngredientGroup("Base", listOf(Ingredient("2", "c. à soupe", "crème", "fraîche")))),
            steps = listOf(Step("Mélanger.", weigh = Weigh("Crème", 30))),
        )
        val tr = RecipeTranslator.RecipeTranslation(
            title = "My soup",
            notes = "Serve hot.",
            groups = listOf("Base"),
            items = listOf(RecipeTranslator.ItemTranslation("tbsp", "heavy cream", "fresh")),
            steps = listOf(RecipeTranslator.StepTranslation("Mix gently.", "Cream")),
        )
        val decoded = RecipeTranslator.decode(RecipeTranslator.encode(tr))
        assertNotNull(decoded)
        val out = RecipeTranslator.translate(fr, "en", cached = decoded)
        assertEquals("My soup", out.title)
        assertEquals("Serve hot.", out.notes)
        assertEquals("tbsp", out.allIngredients[0].unit)
        assertEquals("heavy cream", out.allIngredients[0].name)
        assertEquals("fresh", out.allIngredients[0].note)
        assertEquals("Mix gently.", out.steps[0].text)
        assertEquals("Cream", out.steps[0].weigh?.label)
        assertEquals(30, out.steps[0].weigh?.grams)
    }
}
