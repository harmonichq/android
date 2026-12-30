package com.harmonichq.meals

/** How much he has of a past meal, of one food in it or of a recipe, as Claude read his words: [amount], and what it [counts]. A measure has a [unit]. */
data class Much(val amount: Double, val counts: Counts, val unit: String = "") {
    enum class Counts {
        /** Of the whole of it. */
        Share,
        Servings,
        /** A weight, a volume or a count of something, by its unit. */
        Measure,
    }

    /** The count for [Recipe.of], or null for a measure: what a recipe weighs is not known. */
    fun of(recipe: Recipe): Double? = when (counts) {
        Counts.Share -> amount * recipe.servings
        Counts.Servings -> amount
        Counts.Measure -> null
    }

    /** This much of [food], or null when that is in another unit. */
    fun of(food: Ingredient): Ingredient? = when (counts) {
        Counts.Share -> food.amount * amount
        Counts.Servings -> amount.takeIf { food.unit == Ingredient.SERVING }
        Counts.Measure -> amount.takeIf { one(unit.trim().lowercase()) == one(food.unit.lowercase()) }
    }?.let(food::scaled)
}
