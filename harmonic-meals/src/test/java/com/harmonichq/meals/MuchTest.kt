package com.harmonichq.meals

import com.harmonichq.meals.Much.Counts.Measure
import com.harmonichq.meals.Much.Counts.Servings
import com.harmonichq.meals.Much.Counts.Share
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/** Every food and figure is made up. */
class MuchTest {
    private fun food(name: String, amount: Double, unit: String, carbs: Int) = Ingredient(name, "", amount, Macros(calories = carbs * 4, carbs = carbs, protein = 0, fat = 0), unit = unit)
    private fun of(servings: Double, much: Much?) = Said.Cooked("", Recipe("Bean soup", listOf(food("Beans", 200.0, "g", 120)), servings, Instant.EPOCH), much).run { count?.let(recipe::of)?.macros?.carbs }
    private fun of(much: Much, vararg foods: Ingredient) = Said.Eaten("", listOf(PastMeal("m", Meal("Lunch", foods.toList()), LocalDate.EPOCH, "lunch")), much).foods.map { it.second?.macros?.carbs }

    @Test fun `a quarter serving is of one of those a recipe makes, and a quarter is of all of it`() {
        // 120 g in all: a serving of 6 is 20 g.
        assertEquals(5, of(6.0, Much(0.25, Servings)))
        assertEquals(30, of(6.0, Much(0.25, Share)))
        assertEquals("he did not split it", 30, of(1.0, Much(0.25, Servings)))
    }

    @Test fun `what cannot be worked out has no amount`() {
        assertEquals("he has not said", null, of(6.0, null))
        assertEquals("more than it makes", null, of(6.0, Much(7.0, Servings)))
        assertEquals("nobody weighed it", null, of(6.0, Much(150.0, Measure, "g")))
        val rice = food("Rice", 200.0, "g", 60)
        assertEquals(listOf(45), of(Much(150.0, Measure, "g"), rice))
        assertEquals("another unit", listOf(null), of(Much(1.0, Measure, "cup"), rice))
        assertEquals("not counted in servings", listOf(null), of(Much(2.0, Servings), rice))
        assertEquals(listOf(60), of(Much(2.0, Servings), food("Bar", 1.0, Ingredient.SERVING, 30)))
        assertEquals("of which of the two", listOf(null, null), of(Much(150.0, Measure, "g"), rice, rice))
    }

    @Test fun `a weight counts for a food kept by another weight, and a volume for none`() {
        val turkey = food("Turkey", 100.0, "g", 40)
        for (much in listOf(Much(4.0, Measure, "oz"), Much(4.0, Measure, "ounces"), Much(0.25, Measure, "lb"), Much(0.25, Measure, "Pounds"))) assertEquals("$much", listOf(45), of(much, turkey))
        assertEquals(listOf(80), of(Much(0.2, Measure, "kg"), turkey))
        assertEquals("100 g of 4 oz", listOf(35), of(Much(100.0, Measure, "grams"), food("Turkey", 4.0, "oz", 40)))
        assertEquals("4 oz", "113.4 g", Much(4.0, Measure, "oz").of(turkey)!!.portion)
        for (unit in listOf("ml", "cup", "fl oz")) assertEquals(unit, listOf(null), of(Much(4.0, Measure, unit), turkey))
        assertEquals("a drink kept in ml", listOf(null), of(Much(4.0, Measure, "oz"), food("Juice", 100.0, "ml", 10)))
    }
}
