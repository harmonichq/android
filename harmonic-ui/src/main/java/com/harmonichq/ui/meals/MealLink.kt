package com.harmonichq.ui.meals

import com.harmonichq.meals.Candy
import com.harmonichq.meals.DayFood
import com.harmonichq.meals.Diary
import com.harmonichq.meals.DiaryFood
import com.harmonichq.meals.DiaryMeal
import com.harmonichq.meals.DiaryRow
import com.harmonichq.meals.Found
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Library
import com.harmonichq.meals.Listed
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.MealLine
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.Past
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.Product
import com.harmonichq.meals.Recipes
import com.harmonichq.meals.SparkyFitness
import java.time.LocalDate
import java.time.LocalTime

/**
 * His SparkyFitness server as Harmonic's screens see it: whether it is set up, and what it does with a meal.
 * The app's implementation keeps the API key encrypted; the screens never hold it once it is taken.
 * [account], [connecting], [candies], [waiting], [hasLows] and [written] are read during composition, so an implementation backs them with Compose state.
 */
interface MealLink {
    val account: MealAccount

    /** The address and key are being tried and SparkyFitness has not answered yet. */
    val connecting: Boolean

    /** Tries [address] and [key], and keeps them once SparkyFitness takes them. */
    fun connect(address: String, key: String)

    /** Forgets the address and the key. */
    fun disconnect()

    /** The meal [words] say, as SparkyFitness estimates it, of the restaurant or maker [brand] if he named one, or a [MealException]. It keeps nothing there. */
    suspend fun estimate(words: String, brand: String?): Meal

    /** What the food databases he has on in SparkyFitness list for [words], such as a restaurant and a dish, or a [MealException]. It asks no model and keeps nothing there. */
    suspend fun listed(words: String): List<Listed>

    /** What he has eaten in the days up to [nowMs], the last first, or a [MealException]. It asks no model. [kept] is its last answer, which saves it calls. */
    suspend fun past(nowMs: Long, kept: List<PastMeal>): Past

    /** His foods in SparkyFitness with all of [words] in their name, each as a meal of one serving, or a [MealException]. It asks no model. */
    suspend fun foods(words: String): List<Meal>

    /** All of his own foods there that have every figure, each as one serving, or a [MealException]. It asks no model. */
    suspend fun library(): Library

    /** His own recipes there, or a [MealException]. It asks no model. */
    suspend fun recipes(): Recipes

    /** The product with the barcode [digits], or a [MealException]. It asks no model and keeps nothing there. */
    suspend fun product(digits: String): Product

    /**
     * Saves [meal] in SparkyFitness as his [mealtime], eaten at [atMs], or throws a [MealException], after which it may be saved all the same.
     * With [MealFailure.NoLows] it is not, and [hasLows] is false. Returns the diary's id of it, if SparkyFitness said it.
     */
    suspend fun save(meal: Meal, atMs: Long, mealtime: Mealtime): String?

    /** [meal] as eaten at [atMs] in the diary, null when SparkyFitness does not have it, or a [MealException]. */
    suspend fun saved(meal: Meal, atMs: Long): SparkyFitness.Kept?

    /** Keeps [line] on the phone (#453). It does not wait for it, and a line that cannot be kept fails nothing. */
    fun record(line: MealLine)

    /** His candies, the default first (#427); none while SparkyFitness is not set up. */
    val candies: List<Candy>

    /** What he has logged that his diary does not have yet. */
    val waiting: Diary.Waiting

    /** Whether his diary has a meal for lows, as it last said; null until it has. */
    val hasLows: Boolean?

    /** Asks for [hasLows] again, and tries what is [waiting]. */
    fun lookForLows()

    /** Adds [candy], or puts it in the place of the one with its id. Nothing in SparkyFitness changes. */
    fun keep(candy: Candy)
    fun remove(candy: Candy)
    fun makeDefault(candy: Candy)

    /** His foods in SparkyFitness with all of [words] in their name, those with a figure missing too, or a [MealException]. */
    suspend fun search(words: String): List<Found>

    /** What he ate on [day] and what is left of it (#431), or a [MealException]. It asks no model and keeps nothing there. */
    suspend fun day(day: LocalDate): DayFood

    /** The calories of each day [from] to [to], at most a year (#443), with none of its meals, or a [MealException]. */
    suspend fun days(from: LocalDate, to: LocalDate): Map<LocalDate, DayFood>

    /**
     * Puts [food] in the place of the diary's entry with its id (#431), or throws a [MealException], after which it may have been done all the same. So may
     * what [move], [time] and [delete] do. Each can be asked again, and ends the same.
     */
    suspend fun correct(food: DiaryFood)

    /** Moves [row] of [meal] on [day] to [mealtime], or its own when that is null, on the day [to]: a saved meal with its foods. */
    suspend fun move(row: DiaryRow, meal: DiaryMeal, day: LocalDate, mealtime: Mealtime?, to: LocalDate)

    /** [row] was eaten at [time]. */
    suspend fun time(row: DiaryRow, time: LocalTime)

    /** Deletes [row], a saved meal with its foods. */
    suspend fun delete(row: DiaryRow)

    /** Deletes [food] of the saved meal [of], and the meal with its last food. */
    suspend fun delete(food: DiaryFood, of: DiaryRow)

    /** How many meals, candies and changes his diary has taken since the app started: a day read before the last of them is old. */
    val written: Int

    /** SparkyFitness is not set up: no line about a meal stands anywhere. */
    object None : MealLink {
        override val account = MealAccount.NotConnected()
        override val connecting = false
        override fun connect(address: String, key: String) = Unit
        override fun disconnect() = Unit
        override suspend fun estimate(words: String, brand: String?): Meal = throw MealException(MealFailure.CantReach)
        override suspend fun listed(words: String): List<Listed> = throw MealException(MealFailure.CantReach)
        override suspend fun past(nowMs: Long, kept: List<PastMeal>): Past = throw MealException(MealFailure.CantReach)
        override suspend fun foods(words: String): List<Meal> = throw MealException(MealFailure.CantReach)
        override suspend fun library(): Library = throw MealException(MealFailure.CantReach)
        override suspend fun recipes(): Recipes = throw MealException(MealFailure.CantReach)
        override suspend fun product(digits: String): Product = throw MealException(MealFailure.CantReach)
        override suspend fun save(meal: Meal, atMs: Long, mealtime: Mealtime): String? = throw MealException(MealFailure.CantReach)
        override suspend fun saved(meal: Meal, atMs: Long): SparkyFitness.Kept? = throw MealException(MealFailure.CantReach)
        override fun record(line: MealLine) = Unit
        override val candies = emptyList<Candy>()
        override val waiting = Diary.Waiting(0)
        override val hasLows = null
        override fun lookForLows() = Unit
        override fun keep(candy: Candy) = Unit
        override fun remove(candy: Candy) = Unit
        override fun makeDefault(candy: Candy) = Unit
        override suspend fun search(words: String): List<Found> = throw MealException(MealFailure.CantReach)
        override suspend fun day(day: LocalDate): DayFood = throw MealException(MealFailure.CantReach)
        override suspend fun days(from: LocalDate, to: LocalDate): Map<LocalDate, DayFood> = throw MealException(MealFailure.CantReach)
        override suspend fun correct(food: DiaryFood) = throw MealException(MealFailure.CantReach)
        override suspend fun time(row: DiaryRow, time: LocalTime) = throw MealException(MealFailure.CantReach)
        override suspend fun move(row: DiaryRow, meal: DiaryMeal, day: LocalDate, mealtime: Mealtime?, to: LocalDate) = throw MealException(MealFailure.CantReach)
        override suspend fun delete(row: DiaryRow) = throw MealException(MealFailure.CantReach)
        override suspend fun delete(food: DiaryFood, of: DiaryRow) = throw MealException(MealFailure.CantReach)
        override val written = 0
    }
}

/** Where the SparkyFitness server stands. */
sealed interface MealAccount {
    /** None is set up. [address] is what its box starts with; [refused] says why the last try did not go through. */
    data class NotConnected(val address: String = "", val refused: String? = null) : MealAccount
    /** Set up: [server] is its address as shown, with no "https://". */
    data class Connected(val server: String) : MealAccount
}
