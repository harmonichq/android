package com.harmonichq.ui.meals

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.PastMeal
import com.harmonichq.meals.Recipes
import com.harmonichq.meals.Said
import com.harmonichq.meals.Sorted
import kotlinx.coroutines.CompletableDeferred

/** A made-up Claude. It finds a past meal by its id, among those it is given. */
class FakeClaude(account: ClaudeAccount = ClaudeAccount.Connected) : ClaudeLink {
    override var account by mutableStateOf(account)
    override var connecting by mutableStateOf(false)
    val connects = mutableListOf<String>()
    /** The words it was asked about, and the meals and recipes it was given with the last. */
    val asked = mutableListOf<String>()
    var given = emptyList<PastMeal>()
    var givenRecipes = Recipes()
    var failure: MealFailure? = null
    /** Holds each answer until it is completed. */
    var hold: CompletableDeferred<Unit>? = null
    /** Its answer; without one all he typed is food to estimate. */
    var parts: ((List<PastMeal>) -> List<Said>)? = null
    var mealtime: Mealtime? = null

    override fun connect(key: String) {
        connects += key
    }

    override fun disconnect() {
        account = ClaudeAccount.NotConnected()
    }

    override suspend fun sort(words: String, meals: List<PastMeal>, recipes: Recipes, nowMs: Long): Sorted {
        asked += words
        given = meals
        givenRecipes = recipes
        hold?.await()
        failure?.let { throw MealException(it) }
        return Sorted(parts?.invoke(meals) ?: listOf(Said.Food(words)), mealtime)
    }
}
