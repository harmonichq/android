package com.harmonichq.analysis.meals

import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.GlucoseSeries
import com.harmonichq.analysis.rules.HIGH
import com.harmonichq.analysis.rules.Meal
import com.harmonichq.analysis.rules.STALE
import com.harmonichq.analysis.rules.Silence
import com.harmonichq.analysis.rules.explained
import com.harmonichq.analysis.rules.mealPeak
import com.harmonichq.analysis.rules.meals
import com.harmonichq.analysis.rules.nextAfter
import com.harmonichq.analysis.rules.slopeBefore
import kotlin.time.Duration.Companion.minutes

/** Whether a meal's bolus was late: [silence] is why not, and null where it was. */
data class LateBolus(val silence: Silence?, /** Before the bolus, in mg/dL a minute. */ val slope: Double?, val bg: Double?)

/**
 * Whether [meal] was bolused late, into a rise of its own that then ran high. The lists are in time order, and [basal]
 * and [boluses] can be those around the meal.
 */
fun lateBolus(meal: Meal, readings: List<CgmReading>, basal: List<BasalEvent>, boluses: List<BolusEvent>): LateBolus {
    val glucose = GlucoseSeries(readings, STALE)
    val slope = glucose.slopeBefore(meal.t)
    val bg = glucose.nearest(meal.t)
    fun silence(): Silence? {
        if (slope == null) return Silence.TOO_FEW_READINGS
        if (slope <= RISING) return Silence.DID_NOT_HAPPEN
        if (explained(meal.t, readings, basal)) return Silence.EXPLAINED
        if (boluses.any { it.t >= meal.t - 60.minutes && it.t < meal.t && it.completion == "Completed" && it.carbs != null && it.carbs > 0 }) return Silence.EARLIER_BOLUS
        if (bg != null && bg > 250.0) return Silence.ALREADY_HIGH
        val peak = mealPeak(meal.t, meals(boluses).nextAfter(meal.t)?.t, readings) ?: return Silence.TOO_FEW_READINGS
        return if (peak.bg!! <= HIGH) Silence.STAYED_IN_RANGE else null
    }
    return LateBolus(silence(), slope, bg)
}

/** Whether a rise is a meal with no bolus: [silence] is why not, and null where it is. */
data class MissedMeal(val silence: Silence?, val slope: Double?)

/** Whether glucose rises at [t] from a meal with no bolus. [rebound]: the rise is known to be the rebound of a low. */
fun missedMeal(t: WallTime, readings: List<CgmReading>, basal: List<BasalEvent>, boluses: List<BolusEvent>, rebound: Boolean = false): MissedMeal {
    val slope = GlucoseSeries(readings, STALE).slopeBefore(t)
    return MissedMeal(
        when {
            slope == null -> Silence.TOO_FEW_READINGS
            slope <= RISING -> Silence.DID_NOT_HAPPEN
            explained(t, readings, basal) -> Silence.EXPLAINED
            boluses.any { it.t >= t - 150.minutes && it.t < t && it.carbs != null && it.carbs >= 10 } -> Silence.DID_NOT_HAPPEN
            rebound -> Silence.EXPLAINED
            else -> null
        },
        slope,
    )
}

/** From this slope down, in mg/dL a minute, glucose is flat before a meal. */
internal const val RISING = 1.0
