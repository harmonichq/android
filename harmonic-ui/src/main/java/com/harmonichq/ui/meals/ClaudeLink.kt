package com.harmonichq.ui.meals

import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Listed
import com.harmonichq.meals.Looked
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.Recipes
import com.harmonichq.meals.Sorted

/**
 * Claude as Harmonic's screens see it: whether his API key is set up, and which part of his words is a meal he has eaten before, a recipe of his or a food he has saved, and what a dish of a restaurant he names has (#419, #456).
 * The app's implementation keeps the key encrypted; the screens never hold it once it is taken.
 * [account] and [connecting] are read during composition, so an implementation backs them with Compose state.
 */
interface ClaudeLink {
    val account: ClaudeAccount

    /** The key is being tried and Claude has not answered yet. */
    val connecting: Boolean

    /** Tries [key], and keeps it once Claude takes it. */
    fun connect(key: String)

    /** Forgets the key. */
    fun disconnect()

    /** His [words], typed at [nowMs], sorted by the [meals] of his diary, his [recipes] and the foods he has [saved], with the [brands] he has more of, or a [MealException]. One request, and none of it is estimated. */
    suspend fun sort(words: String, meals: List<PastMeal>, recipes: Recipes, saved: List<Ingredient>, brands: List<String>, nowMs: Long): Sorted

    /** The food he calls [name] in his [words], of the restaurant or maker [brand]: one of those [listed], or an estimate from the web, which takes up to 11 minutes with its checks. Or a [MealException]. It costs him money each time. */
    suspend fun look(words: String, name: String, brand: String, listed: List<Listed>): Looked

    /** No key is set up: SparkyFitness estimates all he types. */
    object None : ClaudeLink {
        override val account = ClaudeAccount.NotConnected()
        override val connecting = false
        override fun connect(key: String) = Unit
        override fun disconnect() = Unit
        override suspend fun sort(words: String, meals: List<PastMeal>, recipes: Recipes, saved: List<Ingredient>, brands: List<String>, nowMs: Long): Sorted = throw MealException(MealFailure.CantReachClaude)
        override suspend fun look(words: String, name: String, brand: String, listed: List<Listed>): Looked = throw MealException(MealFailure.CantReachClaude)
    }
}

/** Where the Claude key stands. */
sealed interface ClaudeAccount {
    /** None is set up; [refused] says why the last try did not go through. */
    data class NotConnected(val refused: String? = null) : ClaudeAccount
    data object Connected : ClaudeAccount
}
