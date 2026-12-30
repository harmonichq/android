package com.harmonichq.ui.food

import com.harmonichq.meals.Burn
import com.harmonichq.meals.DayFood
import com.harmonichq.meals.DiaryFood
import com.harmonichq.meals.DiaryMeal
import com.harmonichq.meals.DiaryRow
import com.harmonichq.meals.Figures
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Macros
import java.time.LocalTime

/** The days that mockups/food_page.py draws. Every food and figure is made up. */
internal object FakeFood {
    /** Its id is its name. */
    fun food(name: String, amount: String, calories: Int?, protein: Int?, carbs: Int?, fat: Int?, fiber: Int? = null) =
        DiaryFood(name, name, amount.substringBefore(' ').toDouble(), amount.substringAfter(' ', ""), Figures(calories?.toDouble(), protein?.toDouble(), carbs?.toDouble(), fat?.toDouble()), amount.substringBefore(' ').toDouble(), fiberEach = fiber?.toDouble(),
            again = if (calories == null || protein == null || carbs == null || fat == null) null else amount.substringAfter(' ', "").let { unit -> Ingredient(name, amount, amount.substringBefore(' ').toDouble(), Macros(calories, carbs, protein, fat), unit = unit) })
    fun one(name: String, amount: String, calories: Int?, protein: Int?, carbs: Int?, fat: Int?, fiber: Int? = null) = DiaryRow(name, name, listOf(food(name, amount, calories, protein, carbs, fat, fiber)), saved = false)
    fun meal(name: String, vararg rows: DiaryRow) = DiaryMeal(name.lowercase(), rows.toList())
    val sandwich = DiaryRow(
        "m1", "Turkey sandwich",
        listOf(food("Sourdough bread", "2 slices", 218, 8, 42, 2, 2), food("Turkey breast", "4 oz", 118, 24, 2, 1), food("Cheddar", "1 oz", 115, 7, 1, 9), food("Mayonnaise", "12 g", 82, 0, 0, 9)), saved = true, LocalTime.of(12, 10, 33),
    )

    fun day(eaten: Int, goal: Int, burn: Int?, vararg meals: DiaryMeal) = DayFood(eaten, goal - eaten, burn?.let { Burn(it, it - eaten) }, Figures(null, goal * 0.3 / 4, goal * 0.4 / 4, goal * 0.3 / 9), meals.toList())

    val TODAY = day(
        1276, 2000, 2500,
        meal("Breakfast", one("Greek yogurt", "1 cup", 170, 20, 9, 6), one("Granola", "40 g", 181, 4, 30, 5), one("Blueberries", "1 cup", 84, 1, 20, 0)),
        meal("Lunch", sandwich, one("Apple", "1 medium", 95, 0, 25, 0, 4).copy(time = LocalTime.of(12, 10))), meal("Snacks", one("Almonds", "1 oz", 165, 6, 6, 14)), meal("Blood sugar", one("Skittles", "12 pieces", 48, 0, 11, 0)),
    )
    val PAST = day(
        1834, 2280, 2850,
        meal("Breakfast", one("Oatmeal", "1 bowl", 310, 10, 54, 6)), meal("Lunch", one("Lentil soup", "2 servings", 380, 24, 56, 6), one("Sourdough bread", "1 slice", 110, 4, 21, 1)),
        meal("Dinner", one("Salmon", "6 oz", 350, 38, 0, 21), one("Brown rice", "1 cup", 218, 5, 46, 2), one("Broccoli", "1 cup", 55, 4, 11, 1)),
        meal("Snacks", one("Protein bar", "1 bar", 210, 20, 23, 7), one("Banana", "1 medium", 105, 1, 27, 0)),
        meal("Blood sugar", one("Skittles", "16 pieces", 64, 0, 14, 1), one("Skittles", "8 pieces", 32, 0, 7, 0)),
    )
    val OVER = day(
        2013, 1760, 2200,
        meal("Breakfast", one("Pancakes", "3", 520, 14, 78, 16)), meal("Lunch", sandwich), meal("Dinner", one("Beef tacos", "3 tacos", 690, 36, 58, 34)), meal("Snacks", one("Ice cream", "1 cup", 270, 5, 32, 14)),
    )
    val EMPTY = day(0, 1840, 2300)
}
