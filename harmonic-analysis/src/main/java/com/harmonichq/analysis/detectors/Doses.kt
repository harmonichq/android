package com.harmonichq.analysis.detectors

import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.CorrectionFactors
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.GlucoseSeries
import com.harmonichq.analysis.rules.Low
import com.harmonichq.analysis.rules.Meal
import com.harmonichq.analysis.rules.Rebound
import com.harmonichq.analysis.rules.STALE
import com.harmonichq.analysis.rules.Silence
import com.harmonichq.analysis.rules.Span
import com.harmonichq.analysis.rules.between
import com.harmonichq.analysis.rules.explained
import com.harmonichq.analysis.rules.firstIndex
import com.harmonichq.analysis.rules.meals
import com.harmonichq.analysis.rules.nextAfter
import com.harmonichq.analysis.rules.reboundAfter
import com.harmonichq.analysis.rules.suspends
import kotlin.time.Duration.Companion.minutes

/**
 * Why [meal] was not one with far more carbs than were counted, or null where it was. Its high, in the five hours up to
 * the next meal, is turned into the carbs that would explain it, by the settings of its first bolus.
 */
fun carbUndercount(meal: Meal, readings: List<CgmReading>, basal: List<BasalEvent>, boluses: List<BolusEvent>, factors: CorrectionFactors): Silence? {
    val factor = factors.at(meal.first) ?: return Silence.TOO_FEW_READINGS
    val ratio = meal.first.carbRatio?.takeIf { it > 0 } ?: return Silence.TOO_FEW_READINGS
    val units = meal.units?.takeIf { it > 0 } ?: return Silence.TOO_FEW_READINGS
    val start = GlucoseSeries(readings, STALE).nearest(meal.t) ?: return Silence.TOO_FEW_READINGS
    val peak = highestAfter(meal, readings, boluses)?.bg ?: return Silence.TOO_FEW_READINGS
    if (peak < 200.0) return Silence.DID_NOT_HAPPEN
    if (explained(meal.t, readings, basal)) return Silence.EXPLAINED
    val implied = (units + (peak - start) / factor) * ratio
    return if (implied / meal.carbs >= 1.5 || implied - meal.carbs >= 30.0) null else Silence.NOT_BY_ENOUGH
}

/** The highest reading in the five hours after [meal], up to the next one. */
internal fun highestAfter(meal: Meal, readings: List<CgmReading>, boluses: List<BolusEvent>): CgmReading? {
    val end = listOfNotNull(meal.t + 300.minutes, meals(boluses).nextAfter(meal.t)?.t).min()
    return readings.between(meal.t, end).filter { it.t > meal.t && it.bg != null }.maxByOrNull { it.bg!! }
}

/**
 * Why [meal] did not get too much insulin, or null where it did: Control-IQ suspended basal for more than ten minutes,
 * and glucose came to 75 or under by 45 minutes after. A suspend belongs to the last meal in the two hours before it
 * starts. Of more than one, the first that finds this counts, and else the first.
 */
fun mealSuspend(meal: Meal, readings: List<CgmReading>, basal: List<BasalEvent>, boluses: List<BolusEvent>): Silence? {
    val judged = suspendsOf(meal, basal, boluses).map { nearLow(it, readings) }
    return if (judged.isEmpty()) Silence.TOO_FEW_READINGS else if (null in judged) null else judged[0]
}

/** The lowest reading that [mealSuspend] finds a low in after [meal]. Null where it finds none. */
internal fun lowestAfter(meal: Meal, readings: List<CgmReading>, basal: List<BasalEvent>, boluses: List<BolusEvent>): CgmReading? =
    suspendsOf(meal, basal, boluses).filter { nearLow(it, readings) == null }.flatMap { around(it, readings) }.filter { it.bg != null }.minByOrNull { it.bg!! }

private fun suspendsOf(meal: Meal, basal: List<BasalEvent>, boluses: List<BolusEvent>): List<Span> {
    val meals = meals(boluses).filter { it.completed }
    return suspends(basal).filter { suspend ->
        val last = meals.getOrNull(meals.firstIndex { it.t > suspend.start } - 1)
        last != null && last.t >= suspend.start - 120.minutes && last.t == meal.t
    }
}

private fun nearLow(suspend: Span, readings: List<CgmReading>): Silence? = when {
    suspend.end - suspend.start <= 10.minutes -> Silence.DID_NOT_HAPPEN
    around(suspend, readings).any { it.bg != null && it.bg <= 75.0 } -> null
    else -> Silence.NO_LOW_FOLLOWED
}

private fun around(suspend: Span, readings: List<CgmReading>) = readings.between(suspend.start, suspend.end + 45.minutes)

/** Whether [low] was treated with too many carbs: [silence] is why not. [rebound] is what came after it, up to the next meal. */
data class OverTreatedLow(val silence: Silence?, val rebound: Rebound?)

/**
 * Judges a low by its rebound alone: one to 160 or more was treated with too much. A bolus with 20 g or more ends the
 * rebound where it comes after the low, and explains it where it comes in the ten minutes before.
 */
fun overTreatedLow(low: Low, readings: List<CgmReading>, boluses: List<BolusEvent>): OverTreatedLow {
    val nadir = low.nadir.t
    val rebound = reboundAfter(nadir, readings, mealAfter(nadir, boluses))
    val peak = rebound?.peak?.bg
    return OverTreatedLow(
        when {
            peak == null -> Silence.TOO_FEW_READINGS
            mealAt(nadir, boluses) -> Silence.MEAL_AT_THE_LOW
            peak >= REBOUNDED -> null
            peak >= 140.0 -> Silence.NOT_BY_ENOUGH
            else -> Silence.DID_NOT_HAPPEN
        },
        rebound,
    )
}

/** From this glucose up, a low rebounded. */
private const val REBOUNDED = 160.0

/** When the first bolus after a low with enough carbs for a meal came: what follows it is the meal's. */
internal fun mealAfter(nadir: WallTime, boluses: List<BolusEvent>): WallTime? = boluses.firstOrNull { it.t > nadir && it.isMeal }?.t

/** Whether such a bolus came in the ten minutes before a low, or with it. */
private fun mealAt(nadir: WallTime, boluses: List<BolusEvent>): Boolean = boluses.any { it.t >= nadir - 10.minutes && it.t <= nadir && it.isMeal }

private val BolusEvent.isMeal: Boolean get() = carbs != null && carbs >= 20.0
