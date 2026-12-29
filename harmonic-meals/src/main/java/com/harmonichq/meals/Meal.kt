package com.harmonichq.meals

/** Calories in kcal, and grams of carbs, protein and fat, whole as he sees and approves them. */
data class Macros(val calories: Int, val carbs: Int, val protein: Int, val fat: Int) {
    operator fun plus(o: Macros) = Macros(calories + o.calories, carbs + o.carbs, protein + o.protein, fat + o.fat)

    companion object {
        val ZERO = Macros(0, 0, 0, 0)
    }
}

/** A food SparkyFitness already has, by its ids there. */
data class KnownFood(val foodId: String, val variantId: String)

/**
 * One ingredient as eaten: [portion] in words, [grams] by weight, its [macros]. [unsure] is the model's own low
 * confidence. [others] are its other nutrients by SparkyFitness's names, for the diary only. [known] is the food
 * in SparkyFitness that [macros] come from; none once he has changed a figure.
 */
data class Ingredient(
    val name: String,
    val portion: String,
    val grams: Double,
    val macros: Macros,
    val unsure: Boolean = false,
    val others: Map<String, Double> = emptyMap(),
    val known: KnownFood? = null,
) {
    /** With the figures he typed. The food they came from no longer has them. */
    fun with(typed: Macros) = if (typed == macros) this else copy(macros = typed, unsure = false, known = null)
}

/** A meal and its ingredients. Its [total] is always the sum of the figures shown, never the model's own total. */
data class Meal(val name: String, val ingredients: List<Ingredient>) {
    val total: Macros get() = ingredients.fold(Macros.ZERO) { sum, i -> sum + i.macros }
}

/** Why SparkyFitness did not do what was asked, in the words the screens show. */
enum class MealFailure(val words: String) {
    CantReach("Can't reach SparkyFitness"),
    KeyRefused("API key refused"),
    ReadOnlyKey("API key is read-only"),
    NoModel("No AI provider set up in SparkyFitness"),
    TooSlow("SparkyFitness took too long"),
    NoFood("No food found"),
    Failed("SparkyFitness couldn't do it"),
}

/** Carries only [failure]: never the address, the key or what the server said, since exceptions reach logs. */
open class MealException(val failure: MealFailure) : Exception(failure.name)
