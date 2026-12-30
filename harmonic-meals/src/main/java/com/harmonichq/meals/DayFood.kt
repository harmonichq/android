package com.harmonichq.meals


/** Figures of a food as eaten, or of several together. One that SparkyFitness does not have is null, never 0. */
data class Figures(val calories: Double?, val protein: Double?, val carbs: Double?, val fat: Double?) {
    companion object {
        /** A figure one of [all] lacks adds nothing to its sum, and one that they all lack is null. Nothing eaten is 0. */
        fun sum(all: List<Figures>): Figures {
            fun of(one: (Figures) -> Double?): Double? = if (all.isEmpty()) 0.0 else all.mapNotNull(one).takeIf { it.isNotEmpty() }?.sum()
            return Figures(of { it.calories }, of { it.protein }, of { it.carbs }, of { it.fat })
        }
    }
}

/** A food in his diary: [amount] is as he reads it, "1 cup". */
data class DiaryFood(val name: String, val amount: String, val figures: Figures)

/** A row of a meal: a food, or a meal he saved, whose [foods] stand together under its [name]. */
data class DiaryRow(val name: String, val foods: List<DiaryFood>, val saved: Boolean) {
    val figures get() = Figures.sum(foods.map { it.figures })
}

/** What he ate at one of his mealtimes, by his [name] for it. [lows]: the one he keeps for lows (#427). */
data class DiaryMeal(val name: String, val rows: List<DiaryRow>, val lows: Boolean) {
    val figures get() = Figures.sum(rows.map { it.figures })
}

/**
 * One day's food (#431): calories [eaten] and [left], less than 0 when he is over, both SparkyFitness's own by the settings he has there; the whole
 * day's [burn], null when it knows none; the grams of protein, carbs and fat that are his [goals], calories aside; and the [meals] with
 * something in them, in his order, the one for lows last.
 */
data class DayFood(val eaten: Int, val left: Int, val burn: Int?, val goals: Figures, val meals: List<DiaryMeal>) {
    /** By the two figures he sees, so that the three always add up. */
    val goal get() = eaten + left

    /** What he burned less what he ate; less than 0 when he ate more. */
    val deficit get() = burn?.let { it - eaten }

    /** The foods' own, which supplements are not in. */
    val figures get() = Figures.sum(meals.map { it.figures })
}

/** How the calories of [Figures] split by where they come from, 4 a gram of protein and carbs and 9 of fat, in parts of 1; null with no grams of any. */
fun Figures.split(): Triple<Double, Double, Double>? {
    val (p, c, f) = Triple((protein ?: 0.0) * 4, (carbs ?: 0.0) * 4, (fat ?: 0.0) * 9)
    val all = p + c + f
    return if (all > 0) Triple(p / all, c / all, f / all) else null
}

