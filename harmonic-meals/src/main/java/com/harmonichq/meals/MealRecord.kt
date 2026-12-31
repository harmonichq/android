package com.harmonichq.meals

import com.google.gson.Gson
import java.io.File

/**
 * One line of [MealRecord] about a meal he approved (#453). [meal] is Harmonic's own id of it, which all its lines have, and [t] when the line's event was, in epoch ms.
 * A field that has nothing to say is left out of the line.
 */
sealed class MealLine(val kind: String) {
    abstract val meal: String
    abstract val t: Long

    /** He approved it, eaten at [ate], to be saved as [name] and as his [mealtime]. Whether his diary took it, [InDiary] says. */
    data class Approved(override val meal: String, override val t: Long, val ate: Long, val name: String, val mealtime: String, val foods: List<Food>) : MealLine("approved")

    /** His diary has it, under the id [diary]; null when SparkyFitness gave none. */
    data class InDiary(override val meal: String, override val t: Long, val diary: String?) : MealLine("inDiary")

    /**
     * Its [carbs] went to a bolus or to the carb log, as [to] says, by the request [request]. [entry] is the store's id of carbs logged on the phone. [sent] is all the carbs
     * that request had: another number when he had more than one meal in Carbs, or typed over them. [typed]: Carbs never held the meal's, and it is taken to be this one
     * because he typed exactly its grams.
     */
    data class Fed(override val meal: String, override val t: Long, val to: String, val request: String, val entry: Long?, val carbs: Int, val sent: Int, val typed: Boolean) : MealLine("fed") {
        companion object {
            const val BOLUS = "bolus"
            const val CARBS = "carbs"
        }
    }

    /**
     * A food as he approved it. [from] is one of the names below. [barcode], [recipe] by its name and [pastMeal] by its id in his diary say where it came from, also once
     * [from] is [OWN] because he changed a figure. [parts] are the ingredients of an estimate of several, and [estimate] what the model said, when its figures are others now.
     */
    data class Food(
        val name: String, val amount: Double, val unit: String, val calories: Int, val carbs: Int, val protein: Int, val fat: Int, val from: String,
        val barcode: String? = null, val recipe: String? = null, val pastMeal: String? = null, val parts: List<Food>? = null, val estimate: List<Food>? = null,
    ) {
        constructor(food: Ingredient, from: String, barcode: String? = null, recipe: String? = null, pastMeal: String? = null, parts: List<Food>? = null, estimate: List<Food>? = null) :
            this(food.name, food.amount, food.unit, food.macros.calories, food.macros.carbs, food.macros.protein, food.macros.fat, from, barcode, recipe, pastMeal, parts, estimate)

        companion object {
            const val ESTIMATE = "estimate"
            const val BARCODE = "barcode"
            const val SAVED_FOOD = "saved food"
            const val PAST_MEAL = "past meal"
            const val RECIPE = "recipe"
            /** A food database listed it, or it was estimated from the web (#456). */
            const val DATABASE = "database"
            const val WEB = "web estimate"
            const val OWN = "own"
        }
    }
}

/** What is known of a meal when he approves it and nowhere else later (#453): one JSON line for each [MealLine], in [file]. Nothing reads it yet. */
class MealRecord(private val file: File) {
    @Synchronized
    fun add(line: MealLine) {
        file.parentFile?.mkdirs()
        file.appendText(Gson().toJson(line) + "\n")
    }
}
