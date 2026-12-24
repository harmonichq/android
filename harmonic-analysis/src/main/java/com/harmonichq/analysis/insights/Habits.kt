package com.harmonichq.analysis.insights

import com.harmonichq.analysis.causes.Cause
import com.harmonichq.analysis.causes.CorrectionGiven
import com.harmonichq.analysis.causes.Episode
import com.harmonichq.analysis.causes.MealEaten
import com.harmonichq.analysis.causes.WentHigh
import com.harmonichq.analysis.causes.WentLow
import com.harmonichq.analysis.estimates.Frequency
import com.harmonichq.analysis.python.fmean
import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.python.sum
import kotlin.math.exp
import kotlin.math.sqrt

/** What a cause is counted out of. */
enum class CountedOver(val noun: String) { MEALS("meals"), LOWS("lows"), PAIRS_OF_CORRECTIONS("correction clusters"), HIGHS("highs") }

internal val Cause.countedOver: CountedOver
    get() = when (this) {
        Cause.CARB_UNDERCOUNT, Cause.LATE_BOLUS, Cause.MEAL_OVER_DELIVERY -> CountedOver.MEALS
        Cause.OVER_TREATED_LOW, Cause.CORRECTION_ON_BOARD -> CountedOver.LOWS
        Cause.STACKED_CORRECTIONS -> CountedOver.PAIRS_OF_CORRECTIONS
        Cause.MISSED_MEAL -> CountedOver.HIGHS
    }

/** Whether it brings on a high, and not a low. */
internal val Cause.bringsHigh: Boolean
    get() = when (this) {
        Cause.CARB_UNDERCOUNT, Cause.LATE_BOLUS, Cause.OVER_TREATED_LOW, Cause.MISSED_MEAL -> true
        Cause.MEAL_OVER_DELIVERY, Cause.STACKED_CORRECTIONS, Cause.CORRECTION_ON_BOARD -> false
    }

internal val Cause.title: String
    get() = when (this) {
        Cause.CARB_UNDERCOUNT -> "Carb undercount"
        Cause.LATE_BOLUS -> "Late bolus"
        Cause.MEAL_OVER_DELIVERY -> "Meal over-delivery"
        Cause.OVER_TREATED_LOW -> "Over-treated low"
        Cause.STACKED_CORRECTIONS -> "Correction stacking"
        Cause.CORRECTION_ON_BOARD -> "Correction on active insulin"
        Cause.MISSED_MEAL -> "Missed / unannounced meal"
    }

internal val Cause.habit: String get() = "habit:$key"

/** What a habit's place among the suggestions rests on. */
enum class Footing {
    /** Its true rate and its harm are enough even at the low end of what they can be. */
    SURE,

    /** The low end is not enough, but it happened four times or more and did much harm. */
    HARMFUL,

    /** Neither, or it is counted out of fewer than three. */
    UNSURE,
}

/** A cause that comes back. [harm], from 0 to 1, is how far out of range its episodes went, on average. */
data class Habit(val cause: Cause, val seen: Frequency, val harm: Double) {
    val priority: Int = priority(harm, seen.lo)

    private val score = seen.lo * harm

    val footing: Footing = when {
        seen.of < 3 -> Footing.UNSURE
        score >= 0.04 -> Footing.SURE
        seen.times >= 4 && harm >= 0.5 -> Footing.HARMFUL
        else -> Footing.UNSURE
    }

    val seriousness: Seriousness = when {
        score >= 0.33 -> Seriousness.HIGH
        score >= 0.12 -> Seriousness.MEDIUM
        score >= 0.04 -> Seriousness.LOW
        else -> Seriousness.INFO
    }
}

enum class Seriousness(val key: String) { INFO("info"), LOW("low"), MEDIUM("medium"), HIGH("high") }

/** Where something stands among the suggestions, out of 100. [worth] and [often] are from 0 to 1. */
internal fun priority(worth: Double, often: Double): Int = round(100.0 * sqrt(worth.coerceIn(0.0, 1.0) * often.coerceIn(0.0, 1.0))).toInt()

/**
 * The habits in some [episodes], those that are more than [Footing.UNSURE] first, and each of the two by all the harm
 * done, the most first. Once is not a habit, but for a low treated with too much.
 */
fun habits(episodes: List<Episode>): List<Habit> = episodes.filter { it.driver != null }.groupBy { it.driver!!.cause }
    .filter { (cause, of) -> of.size >= 2 || cause == Cause.OVER_TREATED_LOW }
    .map { (cause, of) ->
        Habit(cause, Frequency(of.size, count(episodes, cause.countedOver)), fmean(of.map { 1.0 - exp(-it.severity / 3000.0) })) to sum(of.map { it.severity })
    }
    .sortedByDescending { it.second }.map { it.first }.partition { it.footing != Footing.UNSURE }.let { (surer, unsure) -> surer + unsure }

/** How many there were to count out of. */
internal fun count(episodes: List<Episode>, over: CountedOver): Int {
    val happenings = episodes.flatMap { it.happenings }
    return when (over) {
        CountedOver.MEALS -> happenings.count { it is MealEaten }
        CountedOver.LOWS -> happenings.count { it is WentLow }
        CountedOver.HIGHS -> happenings.count { it is WentHigh }
        // Each correction makes a pair with the one before it, however long before.
        CountedOver.PAIRS_OF_CORRECTIONS -> maxOf(0, happenings.count { it is CorrectionGiven } - 1)
    }
}
