package com.harmonichq.analysis.rules

import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.WallTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

private val SHORTEST = 3.hours
private val RISE_WITHIN = 30.minutes
private val EDGE = 60.minutes

/**
 * The rest of each night, by when it starts: one at most, between 22:00 and 08:00. A bolus with carbs splits the
 * night, and the longest part stays, if it is three hours or more. A rise like a meal's in its first or last hour
 * cuts it to where that rise starts. Readings must cover half of what is left. A reading with no value covers its
 * time as any other.
 *
 * A rise in the first hour stays in the rest, though the engine says that it goes. No bolus outside those hours moves them.
 */
fun rests(readings: List<CgmReading>, boluses: List<BolusEvent>): List<Span> {
    val meals = boluses.filter { it.carbs != null && it.carbs > 0 }.map { it.t }
    val days = listOfNotNull(readings.firstOrNull()?.t, readings.lastOrNull()?.t, meals.firstOrNull(), meals.lastOrNull()).map { it.day }
    if (days.isEmpty()) return emptyList()
    return (days.min()..days.max()).mapNotNull { day ->
        val midnight = WallTime(0) + (day + 1).toInt().days
        rest(midnight - 2.hours, midnight + 8.hours, meals, readings)
    }
}

private fun rest(opens: WallTime, closes: WallTime, meals: List<WallTime>, readings: List<CgmReading>): Span? {
    val cuts = listOf(opens) + meals.between(opens, closes) { it }.filter { it > opens && it < closes } + closes
    val part = cuts.zipWithNext(::Span).maxBy { it.length }
    if (part.length < SHORTEST) return null
    val rest = Span(
        riseIn(readings.between(part.start, part.start + EDGE)) ?: part.start,
        lastRiseIn(readings.between(part.end - EDGE, part.end)) ?: part.end,
    )
    return rest.takeIf { it.length >= SHORTEST && covered(it, readings) * 2 >= it.length }
}

private val Span.length: Duration get() = end - start

/** Where glucose first starts to rise by 30 mg/dL or more in 30 minutes. */
private fun riseIn(readings: List<CgmReading>): WallTime? = readings.firstOrNull { from ->
    rises(from, readings.last { it.t <= from.t + RISE_WITHIN })
}?.t

/** Where the last such rise starts. */
private fun lastRiseIn(readings: List<CgmReading>): WallTime? = readings.asReversed().firstNotNullOfOrNull { to ->
    readings.first { it.t >= to.t - RISE_WITHIN }.takeIf { rises(it, to) }
}?.t

private fun rises(from: CgmReading, to: CgmReading) = from.bg != null && to.bg != null && to.bg - from.bg >= 30.0

/** How much of [span] lies between readings, or a reading and its end, no more than ten minutes apart. */
private fun covered(span: Span, readings: List<CgmReading>): Duration {
    val within = readings.between(span.start, span.end)
    if (within.isEmpty()) return Duration.ZERO
    return (listOf(span.start) + within.map { it.t } + span.end).zipWithNext { a, b -> b - a }.filter { it <= 10.minutes }
        .fold(Duration.ZERO, Duration::plus)
}
