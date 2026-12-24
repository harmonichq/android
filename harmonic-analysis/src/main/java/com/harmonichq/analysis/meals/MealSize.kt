package com.harmonichq.analysis.meals

import com.harmonichq.analysis.python.median
import com.harmonichq.analysis.python.quantiles
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.GlucoseSeries
import com.harmonichq.analysis.rules.HIGH
import com.harmonichq.analysis.rules.falseLows
import com.harmonichq.analysis.rules.firstIndex
import com.harmonichq.analysis.rules.STALE
import com.harmonichq.analysis.rules.mealPeak
import com.harmonichq.analysis.rules.meals
import com.harmonichq.analysis.rules.slopeBefore
import com.harmonichq.analysis.rules.without
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** Overview's windows, in days. */
val WINDOWS = listOf(14, 30, 90)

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
fun mealSize(store: Rows): Map<String, Any?> {
    // The day of the last reading that is kept: of two either side of midnight in one slot, that is the first.
    val end = History(store).readingDays()?.let { days ->
        val last = History(store, WallTime(0) + (days.last - 1).toInt().days, null).readings().last()
        WallTime(0) + (last.t.day + 1).toInt().days
    }
    val climbs = end?.let { climbs(store, it) }.orEmpty()
    return WINDOWS.associate { days ->
        val within = climbs.filter { it.t >= end!! - days.days }
        "$days" to mapOf("horizon_hours" to HORIZON_HOURS, "sizes" to SIZES.map { (from, to) -> size(from, to, within) })
    }
}

/** The meals that count in the widest window before [end]. */
private fun climbs(store: Rows, end: WallTime): List<Climb> {
    val start = end - WINDOWS.max().days
    // From two days before, for a meal, a slot or a false low that runs over the window's start.
    val history = History(store, start - 2.days, end)
    val readings = history.readings().let { it.without(falseLows(it, history.promptResponses)) }.filter { it.bg != null }
    val glucose = GlucoseSeries(readings, STALE)
    /** The last reading in the 15 minutes up to [t]. */
    fun at(t: WallTime): Double? = readings.getOrNull(readings.firstIndex { it.t > t } - 1)?.takeIf { t - it.t <= 15.minutes }?.bg
    val meals = meals(history.boluses())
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
