package app.toque.web

import app.toque.core.recipes.Ingredient
import app.toque.core.recipes.IngredientGroup
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.Step
import app.toque.core.recipes.StepMachine
import app.toque.core.recipes.StepProgram
import app.toque.core.recipes.Weigh
import org.junit.Assert.assertEquals
import org.junit.Test

/** Même résultat que autonomie.js (classify, analyze, summary, detail) sur des cas simples. */
class RecipeJsonTest {
    private val soup = Recipe(
        id = "soupe-1", title = "Soupe de carottes", tags = listOf("rapide", "theme:Salé"), servings = 4, totalMinutes = 30,
        image = "soupe.jpg",
        ingredients = listOf(IngredientGroup(items = listOf(Ingredient("500", "g", "carottes"), Ingredient("1", "", "oignon"), Ingredient("1", "l", "eau")))),
        steps = listOf(
            Step("Mettre l'oignon dans le bol.", weigh = Weigh("oignon", 100)),
            Step("Hacher.", StepMachine(StepProgram.MANUAL, seconds = 5, speed = 5)),
            Step("Ajouter les carottes et l'eau.", StepMachine(StepProgram.MANUAL, seconds = 1200, speed = 1, tempC = 100)),
            Step("Mixer.", StepMachine(StepProgram.MANUAL, seconds = 30, speed = 8)),
            Step("Laisser reposer 10 min avant de servir."),
        ),
    )

    @Test fun analyzeStops() {
        val a = RecipeJson.analyze(soup)
        assertEquals(listOf("add", "auto", "add", "auto", "end"), a.steps.map { it["stop"] })
        assertEquals(true, a.hotBlend)                  // mixer vitesse 8 après 100 °C
        assertEquals(true, a.steps[3]["hot"])
        assertEquals(10, a.steps[4]["timerMinutes"])
        assertEquals(1, a.stops)                        // l'ajout des carottes
        assertEquals("manuel", (a.steps[1]["machine"] as Map<*, *>)["program"])
    }

    @Test fun summaryShape() {
        val s = RecipeJson.summary(soup, favorite = true)
        assertEquals(listOf("id", "title", "theme", "cuisine", "plat", "minutes", "servings", "difficulty", "source", "image",
            "stops", "tags", "ing", "favorite"), s.keys.toList())
        assertEquals(false, RecipeJson.summary(soup, favorite = false).containsKey("favorite"))
        assertEquals("Salé", s["theme"]); assertEquals("Français", s["cuisine"]); assertEquals("Soupes", s["plat"])
        assertEquals(listOf("rapide"), s["tags"]); assertEquals(true, s["image"]); assertEquals("imported", s["source"])
        assertEquals(listOf("carottes", "oignon", "eau"), s["ing"])
        val d = RecipeJson.detail(soup, false)
        assertEquals(true, d["hotBlend"]); assertEquals(5, (d["steps"] as List<*>).size)
    }

    /** WEB-M5 : même forme que autonomie.js, calories par portion seulement quand elles sont connues. */
    @Test fun summaryCarriesKcalWhenKnown() {
        assertEquals(420, RecipeJson.summary(soup, favorite = false, kcal = 420)["kcal"])
        assertEquals(false, RecipeJson.summary(soup, favorite = false, kcal = 0).containsKey("kcal"))
        assertEquals(false, RecipeJson.summary(soup, favorite = false).containsKey("kcal"))
        assertEquals("kcal", RecipeJson.summary(soup, favorite = true, kcal = 300).keys.last { it != "favorite" })
    }

    @Test fun classify() {
        fun c(title: String, vararg ing: String) =
            RecipeClass.classify(Recipe(id = "x", title = title, ingredients = listOf(IngredientGroup(items = ing.map { Ingredient(name = it) }))))
        assertEquals(RecipeClass.Result("Salé", "Arabe", "Plats"), c("Tajine de poulet"))
        assertEquals(RecipeClass.Result("Sucré", "Français", "Gâteaux"), c("Gâteau au yaourt", "sucre", "farine", "œufs"))
        assertEquals("Tartes et cakes salés", c("Cake au jambon", "jambon", "farine").plat)
        assertEquals("Italien", c("Risotto aux champignons").cuisine)
        assertEquals("Salé", c("Pain de campagne", "farine", "sel").theme)
    }

    @Test fun normalize() {
        assertEquals("creme brulee oeuf", RecipeJson.norm("Crème Brûlée Œuf"))
        assertEquals(90, RecipeJson.minutesIn("Laisser lever 1 h 30"))
        assertEquals(0, RecipeJson.minutesIn("Mixer 30 s"))
    }
}
