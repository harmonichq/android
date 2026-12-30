package com.harmonichq.meals

import com.harmonichq.meals.Much.Counts.Measure
import com.harmonichq.meals.Much.Counts.Servings
import com.harmonichq.meals.Much.Counts.Share
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** Every food and figure is made up. */
class MuchTest {
    private fun recipe(servings: Double) = Recipe("Bean soup", listOf(food("Beans", 200.0, "g", 120)), servings, Instant.EPOCH)
    private fun food(name: String, amount: Double, unit: String, carbs: Int) = Ingredient(name, "", amount, Macros(calories = carbs * 4, carbs = carbs, protein = 0, fat = 0), unit = unit)
    private fun carbs(words: String, counts: Much.Counts, vararg foods: Ingredient) = Much(words, counts).of(foods.toList())?.map { it.macros.carbs }

    @Test fun `a share is of the whole and a serving is one of those it makes`() {
        // 120 g in all: a serving of 6 is 20 g, and a quarter of one 5 g.
        fun carbs(words: String, counts: Much.Counts, servings: Double) = recipe(servings).let { made -> Much(words, counts).of(made)?.let(made::of)?.macros?.carbs }
        assertEquals("a quarter of the batch he did not split", 30, carbs("1/4 serving", Servings, 1.0))
        assertEquals("1/24 of it", 5, carbs("1/4 serving", Servings, 6.0))
        assertEquals(30, carbs("1/4", Share, 1.0))
        assertEquals(30, carbs("1/4", Share, 6.0))
        assertEquals(40, carbs("two servings", Servings, 6.0))
        assertNull("more than it makes", carbs("2 servings", Servings, 1.0))
        assertNull("what it weighs is not known", carbs("150 g", Measure, 1.0))
    }

    @Test fun `his ways to write a share`() {
        for ((words, share) in mapOf(
            "1/4" to 0.25, "1 / 4" to 0.25, "¼" to 0.25, "0.25" to 0.25, "25%" to 0.25, "25 percent" to 0.25, "a quarter" to 0.25, "one quarter" to 0.25, "A Quarter of" to 0.25, "a fourth" to 0.25, "quarter" to 0.25,
            "half" to 0.5, "half of" to 0.5, "a half" to 0.5, "one-half" to 0.5, "half the batch" to 0.5, "a third" to 1 / 3.0, "two thirds" to 2 / 3.0, "two-thirds" to 2 / 3.0, "three quarters" to 0.75, "an eighth" to 0.125, "1/8th" to 0.125,
            "100%" to 1.0, "12.5%" to 0.125,
        )) assertEquals(words, share, Much(words, Share).of(recipe(1.0)) ?: -1.0, 1e-9)
        for (words in listOf("1", "2", "1 1/2", "150%", "one and a half", "0", "0%", "1/0", "-1/4", "some", "a bit", "1/4 serving", "150 g", "half a cup", "most", "about half", "half or so", "a quarter to a third")) {
            assertNull(words, Much(words, Share).of(recipe(1.0)))
        }
    }

    @Test fun `his ways to count servings`() {
        for ((words, count) in mapOf(
            "1/4 serving" to 0.25, "a serving" to 1.0, "one serving of" to 1.0, "1 1/2 servings" to 1.5, "1½ servings" to 1.5, "one and a half servings" to 1.5, "half a serving" to 0.5, "half of a serving" to 0.5, "a quarter serving" to 0.25,
            "a quarter of a serving" to 0.25, "2" to 2.0, "two" to 2.0, "2.5 servings" to 2.5, "one and three quarters servings" to 1.75,
        )) assertEquals(words, count, Much(words, Servings).of(recipe(6.0)) ?: -1.0, 1e-9)
        for (words in listOf("some servings", "2 bowls", "serving", "25%", "0 servings", "twenty servings", "1/4 serving more")) assertNull(words, Much(words, Servings).of(recipe(6.0)))
    }

    @Test fun `a number in words before a fraction is no mixed number`() {
        val servings = listOf("one 1/4 serving", "two 1/4 servings", "one 1/2 serving", "two ¼ servings", "one 1 / 4 serving", "two-1/4 servings", "two one-quarter servings", "2 one-quarter servings", "one 1/4", "3 x 1/4 serving", "3 times 1/4 serving")
        assertEquals("none is read", emptyMap<String, Double>(), servings.associateWith { Much(it, Servings).of(recipe(6.0)) }.filterValues { it != null })
        for (words in listOf("one 1/4", "two 1/8", "a one 1/4")) assertNull(words, Much(words, Share).of(recipe(1.0)))
        assertNull(carbs("two 1/4 cups", Measure, food("Beans", 0.5, "cup", 20)))
        for ((words, count) in mapOf("one and a half servings" to 1.5, "one and 1/2 servings" to 1.5, "1 1/2 servings" to 1.5, "1½ servings" to 1.5, "two and one half servings" to 2.5, "two thirds of a serving" to 2 / 3.0, "a 1/4 serving" to 0.25)) {
            assertEquals(words, count, Much(words, Servings).of(recipe(6.0)) ?: -1.0, 1e-9)
        }
    }

    @Test fun `a share of a past meal is of each food, and any other amount only of one food in its own unit`() {
        val rice = food("Rice", 200.0, "g", 60)
        val beans = food("Beans", 0.5, "cup", 20)
        assertEquals(listOf(30, 10), carbs("half", Share, rice, beans))
        assertEquals(listOf(45), carbs("150 g", Measure, rice))
        assertEquals(listOf(45), carbs("150g of", Measure, rice))
        assertEquals(listOf(45), carbs("150 grams", Measure, rice))
        assertEquals(listOf(60), carbs("1 1/2 cups", Measure, beans))
        assertEquals(listOf(40), carbs("a cup", Measure, beans))
        for (words in listOf("150", "150 kg", "5 oz", "a cup", "g", "0 g", "150 big g")) assertNull(words, carbs(words, Measure, rice))
        assertNull(carbs("150 g", Measure, rice, beans))
        assertNull("its serving is not known", carbs("2 servings", Servings, rice))
        assertEquals(listOf(90), carbs("3 servings", Servings, food("Bar", 1.0, Ingredient.SERVING, 30)))
    }
}
