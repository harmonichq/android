package com.harmonichq.ui.meals

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import kotlinx.coroutines.CompletableDeferred

/** A made-up SparkyFitness server. */
class FakeMeals(account: MealAccount = MealAccount.Connected("food.example.com")) : MealLink {
    override var account by mutableStateOf(account)
    override var connecting by mutableStateOf(false)
    val asked = mutableListOf<String>()
    /** The meals it was told to save, and those it has. */
    val saved = mutableListOf<Pair<Meal, Long>>()
    val diary = mutableListOf<Pair<Meal, Long>>()
    /** It keeps the meal and its answer is lost: [failure] comes after. */
    var keepsAnyway = false
    val connects = mutableListOf<Pair<String, String>>()
    var meal = BOWL
    var failure: MealFailure? = null
    /** Holds each answer until it is completed. */
    var hold: CompletableDeferred<Unit>? = null

    override fun connect(address: String, key: String) {
        connects += address to key
    }

    override fun disconnect() {
        account = MealAccount.NotConnected()
    }

    override suspend fun estimate(words: String): Meal {
        asked += words
        answer()
        return meal
    }

    override suspend fun saved(meal: Meal, atMs: Long): Boolean {
        answer()
        return meal to atMs in diary
    }

    override suspend fun save(meal: Meal, atMs: Long) {
        saved += meal to atMs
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
        val COOKIE = Meal("Chocolate Chip Cookie", listOf(food("Chocolate chip cookie", "1 large", 220, 28, 2, 11)))
    }
}
