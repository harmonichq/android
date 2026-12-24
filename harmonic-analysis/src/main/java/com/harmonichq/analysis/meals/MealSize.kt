package com.harmonichq.analysis.meals

import com.harmonichq.analysis.python.median
import com.harmonichq.analysis.python.quantiles
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.GlucoseSeries
import com.harmonichq.analysis.rules.HIGH
import com.harmonichq.analysis.rules.firstIndex
import com.harmonichq.analysis.rules.STALE
import com.harmonichq.analysis.rules.Windows
import com.harmonichq.analysis.rules.mealPeak
import com.harmonichq.analysis.rules.meals
import com.harmonichq.analysis.rules.slopeBefore
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

private const val HORIZON_HOURS = 3

/** Each size's carbs, from the first up to but not the second. */
private val SIZES = listOf(null to 25, 25 to 40, 40 to 60, 60 to null)

/** A meal that counts: how far glucose climbed after it, and how far it had moved three hours on, where that is known. */
private class Climb(val t: WallTime, val carbs: Double, val climb: Double, val atThreeHours: Double?)

/**
 * How far glucose climbs after meals of each size: Overview's Meal size, by the days of each window, named as the app reads it.
 *
 * A meal counts when glucose was in range and flat before its bolus, so that the climb is the meal's own. One bolused
 * into a rise, or with too few readings to tell, does not.
 */
fun mealSize(windows: Windows): Map<Int, Map<String, Any?>> {
    val climbs = windows.end?.let { climbs(windows, it) }.orEmpty()
    return Windows.DAYS.associateWith { days ->
        val within = climbs.filter { it.t >= windows.end!! - days.days }
        mapOf("horizon_hours" to HORIZON_HOURS, "sizes" to SIZES.map { (from, to) -> size(from, to, within) })
    }
}

/** The meals that count in the widest window before [end]. */
private fun climbs(windows: Windows, end: WallTime): List<Climb> {
    val start = end - Windows.DAYS.max().days
    val readings = windows.readings
    val glucose = GlucoseSeries(readings, STALE)
    /** The last reading in the 15 minutes up to [t]. */
    fun at(t: WallTime): Double? = readings.getOrNull(readings.firstIndex { it.t > t } - 1)?.takeIf { t - it.t <= 15.minutes }?.bg
    val meals = meals(windows.history!!.boluses())
    return meals.mapIndexedNotNull { i, meal ->
        if (meal.t < start) return@mapIndexedNotNull null
        val before = at(meal.t)?.takeIf { it <= HIGH } ?: return@mapIndexedNotNull null
        glucose.slopeBefore(meal.t)?.takeIf { it <= RISING } ?: return@mapIndexedNotNull null
        val next = meals.getOrNull(i + 1)?.t
        val peak = mealPeak(meal.t, next, readings) ?: return@mapIndexedNotNull null
        val later = meal.t + HORIZON_HOURS.hours
        Climb(meal.t, meal.carbs, peak.bg!! - before, if (next == null || next > later) at(later)?.minus(before) else null)
    }
}

private fun size(from: Int?, to: Int?, climbs: List<Climb>): Map<String, Any?> {
    val meals = climbs.filter { (from == null || it.carbs >= from) && (to == null || it.carbs < to) }
    val later = meals.mapNotNull { it.atThreeHours }
    return mapOf(
        "carbs_from" to from, "carbs_to" to to, "count" to meals.size,
        "climb" to line(meals.map { it.climb }), "at_3h" to line(later) + ("count" to later.size),
    )
}

/** The middle one, and the middle half. One value alone is all three. */
private fun line(values: List<Double>): Map<String, Double?> {
    val quarters = if (values.size > 1) quantiles(values, 100).let { it[24] to it[74] } else values.firstOrNull() to values.firstOrNull()
    return mapOf("median" to values.takeIf { it.isNotEmpty() }?.let(::median), "p25" to quarters.first, "p75" to quarters.second)
}
