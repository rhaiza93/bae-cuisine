package app.toque.core.recipes

import org.junit.Assert.assertEquals
import org.junit.Test

/** COOK-M8 : « Qu'est-ce que je peux faire avec… » ne regarde que les ingrédients, mot pour mot. */
class WithIngredientsTest {
    private fun r(id: String, title: String, vararg ing: String, category: String = "") =
        Recipe(id = id, title = title, category = category,
            ingredients = listOf(IngredientGroup(items = ing.map { Ingredient(name = it) })),
            steps = listOf(Step("Mélanger")))

    private val idx = SearchIndex(listOf(
        r("puree", "Purée", "pommes de terre", "lait", "beurre"),
        r("compote", "Compote", "pommes", "sucre"),
        r("salade", "Salade verte", "laitue", "huile"),
        r("tarte", "Tarte aux pommes", "pâte brisée", "sucre", category = "Desserts lait"),
        r("gratin", "Gratin de pommes de terre", "pommes de terre", "crème", "lait"),
    ))

    private fun ids(vararg wanted: String) = idx.withIngredients(wanted.toList()).map { it.entry.id }.sorted()

    @Test fun multiWordIngredientNeedsAllItsWords() {
        assertEquals(listOf("gratin", "puree"), ids("pommes de terre"))
    }

    @Test fun noPrefixMatch() {
        assertEquals(listOf("gratin", "puree"), ids("lait"))
    }

    @Test fun titleAndCategoryAreNotIngredients() {
        // « Tarte aux pommes » n'a pas de pommes dans ses ingrédients ; « Desserts lait » est une catégorie
        assertEquals(listOf("compote"), ids("pommes").filter { it != "gratin" && it != "puree" })
        assertEquals(false, "tarte" in ids("lait"))
    }

    @Test fun wordInTitleAndIngredientsStillCounts() {
        // « pommes » est d'abord vu dans le titre « Gratin de pommes de terre », puis dans les ingrédients
        assertEquals(true, "gratin" in ids("pommes"))
    }

    @Test fun pluralAndSmallTypoStillMatch() {
        assertEquals(true, "compote" in ids("pomme"))
        assertEquals(true, "salade" in ids("laitues"))
    }

    @Test fun rankedByIngredientsFound() {
        val hits = idx.withIngredients(listOf("pommes de terre", "crème"))
        assertEquals("gratin", hits.first().entry.id)
        assertEquals(2, hits.first().matched)
    }
}
