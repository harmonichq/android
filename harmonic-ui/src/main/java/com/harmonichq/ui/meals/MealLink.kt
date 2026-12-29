package com.harmonichq.ui.meals

import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.Past
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.Product
import com.harmonichq.meals.Recipe

/**
 * His SparkyFitness server as Harmonic's screens see it: whether it is set up, and what it does with a meal.
 * The app's implementation keeps the API key encrypted; the screens never hold it once it is taken.
 * [account] and [connecting] are read during composition, so an implementation backs them with Compose state.
 */
interface MealLink {
    val account: MealAccount

    /** The address and key are being tried and SparkyFitness has not answered yet. */
    val connecting: Boolean

    /** Tries [address] and [key], and keeps them once SparkyFitness takes them. */
    fun connect(address: String, key: String)

    /** Forgets the address and the key. */
    fun disconnect()

    /** The meal [words] say, as SparkyFitness estimates it, or a [MealException]. It keeps nothing there. */
    suspend fun estimate(words: String): Meal

    /** What he has eaten in the days up to [nowMs], the last first, or a [MealException]. It asks no model. [kept] is its last answer, which saves it calls. */
    suspend fun past(nowMs: Long, kept: List<PastMeal>): Past

    /** His foods in SparkyFitness with all of [words] in their name, each as a meal of one serving, or a [MealException]. It asks no model. */
    suspend fun foods(words: String): List<Meal>

    /** His own recipes there, or a [MealException]. It asks no model. */
    suspend fun recipes(): List<Recipe>

    /** The product with the barcode [digits], or a [MealException]. It asks no model and keeps nothing there. */
    suspend fun product(digits: String): Product

    /** Saves [meal] in SparkyFitness as his [mealtime], eaten at [atMs], or throws a [MealException], after which it may be saved all the same. */
    suspend fun save(meal: Meal, atMs: Long, mealtime: Mealtime)

    /** Whether SparkyFitness has [meal] as eaten at [atMs], or a [MealException]. */
    suspend fun saved(meal: Meal, atMs: Long): Boolean

    /** SparkyFitness is not set up: no line about a meal stands anywhere. */
    object None : MealLink {
        override val account = MealAccount.NotConnected()
        override val connecting = false
        override fun connect(address: String, key: String) = Unit
        override fun disconnect() = Unit
        override suspend fun estimate(words: String): Meal = throw MealException(MealFailure.CantReach)
        override suspend fun past(nowMs: Long, kept: List<PastMeal>): Past = throw MealException(MealFailure.CantReach)
        override suspend fun foods(words: String): List<Meal> = throw MealException(MealFailure.CantReach)
        override suspend fun recipes(): List<Recipe> = throw MealException(MealFailure.CantReach)
        override suspend fun product(digits: String): Product = throw MealException(MealFailure.CantReach)
        override suspend fun save(meal: Meal, atMs: Long, mealtime: Mealtime) = throw MealException(MealFailure.CantReach)
        override suspend fun saved(meal: Meal, atMs: Long): Boolean = throw MealException(MealFailure.CantReach)
    }
}

/** Where the SparkyFitness server stands. */
sealed interface MealAccount {
    /** None is set up. [address] is what its box starts with; [refused] says why the last try did not go through. */
    data class NotConnected(val address: String = "", val refused: String? = null) : MealAccount
    /** Set up: [server] is its address as shown, with no "https://". */
    data class Connected(val server: String) : MealAccount
}
