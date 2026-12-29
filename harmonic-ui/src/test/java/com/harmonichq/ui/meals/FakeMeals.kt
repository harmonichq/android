package com.harmonichq.ui.meals

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.Measure
import com.harmonichq.meals.Past
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.Product
import kotlinx.coroutines.CompletableDeferred
import java.time.LocalDate
import java.time.LocalTime

/** A made-up SparkyFitness server. */
class FakeMeals(account: MealAccount = MealAccount.Connected("food.example.com")) : MealLink {
    override var account by mutableStateOf(account)
    override var connecting by mutableStateOf(false)
    val asked = mutableListOf<String>()
    /** The meals it was told to save, and those it has. */
    val saved = mutableListOf<Pair<Meal, Long>>()
    val mealtimes = mutableListOf<Mealtime>()
    val diary = mutableListOf<Pair<Meal, Long>>()
    /** It keeps the meal and its answer is lost: [failure] comes after. */
    var keepsAnyway = false
    val connects = mutableListOf<Pair<String, String>>()
    /** Its estimate of any words, but for those in [estimates]. */
    var meal = BOWL
    val estimates = mutableMapOf<String, Meal>()
    /** What he has eaten before, and his foods. */
    var past = emptyList<PastMeal>()
    var foods = emptyList<Meal>()
    var pastFailure: MealFailure? = null
    val searched = mutableListOf<String>()
    /** The products by their barcodes, and those it was asked for. */
    val products = mutableMapOf(BAR_CODE to BAR, BITES_CODE to BITES, OATS_CODE to OATS)
    val lookedUp = mutableListOf<String>()
    var failure: MealFailure? = null
    /** Holds each answer until it is completed. */
    var hold: CompletableDeferred<Unit>? = null

    /** The same for what he has eaten and his foods. */
    var holdLists: CompletableDeferred<Unit>? = null

    override fun connect(address: String, key: String) {
        connects += address to key
    }

    override fun disconnect() {
        account = MealAccount.NotConnected()
    }

    override suspend fun estimate(words: String): Meal {
        asked += words
        answer()
        return estimates[words] ?: meal
    }

    override suspend fun past(nowMs: Long, kept: List<PastMeal>): Past {
        holdLists?.await()
        return Past(past, pastFailure)
    }

    override suspend fun foods(words: String): List<Meal> {
        searched += words
        val found = foods
        holdLists?.await()
        return found
    }

    override suspend fun product(digits: String): Product {
        lookedUp += digits
        answer()
        return products[digits] ?: throw MealException(MealFailure.NotFound)
    }

    override suspend fun saved(meal: Meal, atMs: Long): Boolean {
        answer()
        return meal to atMs in diary
    }

    override suspend fun save(meal: Meal, atMs: Long, mealtime: Mealtime) {
        saved += meal to atMs
        mealtimes += mealtime
        if (keepsAnyway) diary += meal to atMs
        answer()
        if (!keepsAnyway) diary += meal to atMs
    }

    private suspend fun answer() {
        hold?.await()
        failure?.let { throw MealException(it) }
    }

    companion object {
        val FEAST = Meal("Party Platter", listOf(food("Party platter", "1 platter", 6400, 1010, 180, 190)))
        const val WORDS = "cup of rice, a grilled chicken thigh with teriyaki, some broccoli"
        private fun food(name: String, portion: String, calories: Int, carbs: Int, protein: Int, fat: Int, unsure: Boolean = false) = Ingredient(name, portion, 100.0, Macros(calories, carbs, protein, fat), unsure)

        val BOWL = Meal("Chicken Rice Bowl", listOf(
            food("White rice, cooked", "1 cup", 205, 45, 4, 0), food("Grilled chicken thigh", "1 medium", 210, 0, 26, 11),
            food("Teriyaki sauce", "2 tbsp", 48, 9, 2, 0, unsure = true), food("Steamed broccoli", "1 cup", 55, 8, 4, 1),
        ))
        val DINNER = Meal("Teriyaki Chicken Dinner", listOf(food("Homemade sourdough grilled cheese sandwich", "1 sandwich, about 2 slices of bread and butter", 1180, 112, 38, 64)) + BOWL.ingredients + listOf(
            food("Miso soup", "1 bowl", 84, 8, 6, 3), food("Edamame", "1/2 cup", 94, 7, 9, 4), food("Pickled ginger", "1 tbsp", 8, 2, 0, 0), food("Green tea with honey", "1 mug", 64, 17, 0, 0, unsure = true),
        ))
        /** Everyday meals, the last eaten first; the fake phone's day is [today]. */
        fun eaten(today: LocalDate) = listOf(
            PastMeal("p1", LATTE, today.minusDays(1), "breakfast", LocalTime.of(8, 5)),
            PastMeal("p2", BOWL, today.minusDays(1), "lunch", LocalTime.of(12, 40)),
            PastMeal("p3", LATTE, today.minusDays(2), "breakfast", LocalTime.of(7, 50)),
            PastMeal("p4", Meal("Turkey Sandwich", listOf(food("Turkey sandwich", "180 g", 390, 41, 26, 13))), today.minusDays(3), "lunch", LocalTime.of(12, 15)),
            PastMeal("p5", Meal("Oatmeal with Banana", listOf(food("Oatmeal", "240 g", 158, 27, 6, 3), food("Banana", "118 g", 105, 27, 1, 0))), today.minusDays(4), "breakfast", LocalTime.of(8, 20)),
            PastMeal("p6", Meal("Spaghetti Bolognese", listOf(food("Spaghetti bolognese", "400 g", 560, 72, 28, 17))), today.minusDays(9), "dinner", LocalTime.of(19, 10)),
        )
        /** The model named it otherwise than he did. */
        val LATTE = Meal("Milk Coffee", listOf(
            Ingredient("Whole milk", "240 g", 240.0, Macros(146, 12, 8, 8)), Ingredient("Espresso", "60 g", 60.0, Macros(5, 1, 0, 0)),
        ), words = "iced latte")
        val OAT_MILK = Meal("Oat Milk", listOf(food("Oat Milk", "100 g", 48, 7, 1, 2)))
        val BANANA = Meal("Banana", listOf(food("Banana", "1 medium", 105, 27, 1, 0)))
        val EGGS = Meal("Scrambled Eggs", listOf(food("Scrambled eggs", "2 large", 180, 2, 12, 13)))
        const val BAR_CODE = "0012345678905"
        const val BITES_CODE = "12345670"
        const val OATS_CODE = "10012345678902"
        const val NOBODYS_CODE = "012345678905"
        val BAR = Product("Oat crunch bar", 1.0, "bar", 1.0, listOf(190.0, 29.0, 3.0, 7.0), weighs = Measure(40.0, "g"))
        /** One with no carbs listed, and one with no serving size, whose figures are for 100 g. */
        val BITES = Product("Granola bites", 30.0, "g", 30.0, listOf(140.0, null, 3.0, 6.0))
        val OATS = Product("Rolled oats", 100.0, "g", null, listOf(380.0, 60.0, 13.0, 7.0))
        val COOKIE = Meal("Chocolate Chip Cookie", listOf(food("Chocolate chip cookie", "1 large", 220, 28, 2, 11)))
    }
}
