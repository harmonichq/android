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

    /** This much of [food], or null when that is in another unit that does not convert. */
    fun of(food: Ingredient): Ingredient? = when (counts) {
        Counts.Share -> food.amount * amount
        Counts.Servings -> amount.takeIf { food.unit == Ingredient.SERVING }
        Counts.Measure -> {
            val (said, kept) = one(unit.trim().lowercase()) to one(food.unit.lowercase())
            if (said == kept) amount else WEIGHTS[said]?.let { a -> WEIGHTS[kept]?.let { b -> amount * a / b } }
        }
    }?.let(food::scaled)

    private companion object {
        /** The grams in one of each. An ounce of a drink kept in ml is a volume, and ml is not here. */
        val WEIGHTS = listOf(1.0 to listOf("g", "gram"), 1000.0 to listOf("kg", "kilogram"), 28.349523125 to listOf("oz", "ounce"), 453.59237 to listOf("lb", "pound"))
            .flatMap { (grams, names) -> names.map { it to grams } }.toMap()
    }
}
