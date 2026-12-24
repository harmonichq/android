package com.harmonichq.analysis.meals

import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rules.between
import com.harmonichq.analysis.rules.Silence
import com.harmonichq.analysis.rules.Windows
import com.harmonichq.analysis.rules.meals
import kotlin.time.Duration.Companion.hours

/** The same as `meals_answers.py`, from Kotlin. */
fun mealsAnswers(store: Rows): Map<String, Any?> {
    val history = History(store)
    val readings = history.readings()
    val basal = history.basal()
    val boluses = history.boluses()
    return mapOf(
        "meal_size" to mealSize(Windows(store)).mapKeys { "${it.key}" },
        "late" to meals(boluses).map { meal ->
            val (from, to) = meal.t - 5.hours to meal.t + 5.hours
            lateBolus(meal, readings.between(from, to), basal.between(from, to) { it.t }, boluses.between(from, to) { it.t }).let { listOf(text(it.silence), it.slope, it.bg) }
        },
        "missed" to readings.filterIndexed { i, _ -> i % 7 == 0 }.mapIndexed { i, reading ->
            val (from, to) = reading.t - 5.hours to reading.t + 5.hours
            missedMeal(reading.t, readings.between(from, to), basal.between(from, to) { it.t }, boluses.between(from, to) { it.t }, rebound = i % 5 == 0)
                .let { listOf(text(it.silence), it.slope) }
        },
    )
}

private fun text(silence: Silence?) = when (silence) {
    null -> null
    Silence.TOO_FEW_READINGS -> "insufficient_data"
    Silence.DID_NOT_HAPPEN -> "no_trigger"
    Silence.EXPLAINED -> "upstream_cause"
    Silence.EARLIER_BOLUS -> "owned_by_prior_bolus"
    Silence.ALREADY_HIGH -> "prior_high_baseline"
    Silence.STAYED_IN_RANGE -> "stayed_in_range"
    else -> error("$silence is not a reason of these two")
}
