package com.harmonichq.meals

import java.time.LocalTime

/** Figures of a food as eaten, or of several together. One that SparkyFitness does not have is null, never 0. */
data class Figures(val calories: Double?, val protein: Double?, val carbs: Double?, val fat: Double?) {
    operator fun times(by: Double) = Figures(calories?.times(by), protein?.times(by), carbs?.times(by), fat?.times(by))

    companion object {
        /** A figure one of [all] lacks adds nothing to its sum, and one that they all lack is null. Nothing eaten is 0. */
        fun sum(all: List<Figures>): Figures {
            fun of(one: (Figures) -> Double?): Double? = if (all.isEmpty()) 0.0 else all.mapNotNull(one).takeIf { it.isNotEmpty() }?.sum()
            return Figures(of { it.calories }, of { it.protein }, of { it.carbs }, of { it.fat })
        }
    }
}

/**
 * A food in his diary, by its [id] there: [quantity] [unit] of it. The diary has its figures for a serving, [each], whose [size] is null or 0 where
 * SparkyFitness counts it as 100. [name], [brand] and [each] are the entry's own, whatever the food there has become since. [again] is what he ate as Meal
 * takes it (#443), null with a figure missing or an amount that cannot be worked out. [fiberEach] is grams of fiber in a serving, null when the entry does not say.
 */
data class DiaryFood(
    val id: String, val name: String, val quantity: Double, val unit: String, val each: Figures, val size: Double? = 1.0, val servingUnit: String? = unit, val brand: String? = null,
    val fiberEach: Double? = null, val again: Ingredient? = null,
) {
    /** Its figures for what he ate. */
    val figures get() = each * (quantity / serving)
    /** Grams of it in what he ate; null when the entry does not say. */
    val fiber get() = fiberEach?.times(quantity / serving)

    /** How much he ate, as he reads it: "1 cup". */
    val amount get() = Ingredient.portion(quantity, unit).trim()

    /** The same food with the [figures] he typed for what he ate; one that is null stays as it is. */
    fun with(figures: Figures) = (figures * (serving / quantity)).run {
        copy(each = Figures(calories ?: each.calories, protein ?: each.protein, carbs ?: each.carbs, fat ?: each.fat))
    }

    private val serving get() = size?.takeIf { it > 0 } ?: 100.0
}

/** A row of a meal, by its [id] in his diary: a food, or a meal he [saved], whose [foods] stand together under its [name]. The diary may have no [time] for it. */
data class DiaryRow(val id: String, val name: String, val foods: List<DiaryFood>, val saved: Boolean, val time: LocalTime? = null) {
    val figures get() = Figures.sum(foods.map { it.figures })
}

/** What he ate at one of his mealtimes, by his name for it there, its [type]. */
data class DiaryMeal(val type: String, val rows: List<DiaryRow>) {
    val name get() = type.replaceFirstChar(Char::uppercase)
    /** The one he keeps for lows (#427). */
    val lows get() = Mealtime.BloodSugar.has(type)
    val figures get() = Figures.sum(rows.map { it.figures })
}

/** The [calories] he burns in a whole day, and the [deficit]: that less what he ate, less than 0 when he ate more. Each is rounded by itself, so they can be 1 apart. */
data class Burn(val calories: Int, val deficit: Int)

/**
 * One day's food (#431): calories [eaten] and [left], less than 0 when he is over, and the [burn], null when SparkyFitness knows none, all its own by
 * the settings he has there; the grams of protein, carbs and fat that are his [goals], calories aside; and the [meals] with
 * something in them, in his order, the one for lows last.
 */
data class DayFood(val eaten: Int, val left: Int, val burn: Burn?, val goals: Figures, val meals: List<DiaryMeal>) {
    /** By the two figures he sees, so that the three always add up. */
    val goal get() = eaten + left

    /** The foods' own, which supplements are not in. */
    val figures get() = Figures.sum(meals.map { it.figures })
}

/** How the calories of [Figures] split by where they come from, 4 a gram of protein and carbs and 9 of fat, in parts of 1; null with no grams of any. */
fun Figures.split(): Triple<Double, Double, Double>? {
    val (p, c, f) = Triple((protein ?: 0.0) * 4, (carbs ?: 0.0) * 4, (fat ?: 0.0) * 9)
    val all = p + c + f
    return if (all > 0) Triple(p / all, c / all, f / all) else null
}

