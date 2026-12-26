package com.harmonichq.analysis.evidence

import com.harmonichq.analysis.causes.Cause
import com.harmonichq.analysis.causes.MealEaten
import com.harmonichq.analysis.causes.WentHigh
import com.harmonichq.analysis.causes.WentLow
import com.harmonichq.analysis.detectors.highestAfter
import com.harmonichq.analysis.detectors.lowestAfter
import com.harmonichq.analysis.detectors.overTreatedLow
import com.harmonichq.analysis.insights.Counted
import com.harmonichq.analysis.insights.Insights
import com.harmonichq.analysis.insights.LastDays
import com.harmonichq.analysis.insights.PatternKind
import com.harmonichq.analysis.insights.broughtOn
import com.harmonichq.analysis.insights.habit
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.GlucoseSeries
import com.harmonichq.analysis.rules.STALE
import kotlin.time.Duration.Companion.days

/**
 * One time that a pattern counts, at [t], with the [causes] found for it. Glucose went from [from], where the chart
 * starts it, [to] the highest or lowest that it is counted for. Each is null where it is not known. [told] is when Day tells
 * of its causes. [carbs] are a meal's.
 */
class Event(val t: WallTime, val told: WallTime, val causes: List<Cause>, val carbs: Double?, val from: Double?, val to: Double?)

/** What is behind a pattern: every one of the [events] in its count, and the line of each cause where it has more than one. */
class Behind(val events: List<Event>, val lines: Map<Cause, List<Band>>) {
    /** How many of the events have each cause, the most first. One with two causes counts for both. */
    val causes: List<Pair<Cause, Int>> get() = events.flatMap { it.causes }.groupingBy { it }.eachCount().toList().sortedWith(compareByDescending<Pair<Cause, Int>> { it.second }.thenBy { it.first })
}

/** What is behind each of the patterns in [insights], and behind missed meals, by [the name][PatternKind.subject] of each. */
fun behind(history: History, insights: Insights): Map<String, Behind> {
    // The same as they were counted in.
    val last = LastDays.of(history) ?: return emptyMap()
    val (readings, basal, boluses) = Triple(last.readings, last.basal, last.boluses)
    val glucose = GlucoseSeries(readings, STALE)
    val drawn = Around(history.readings(last.from - 1.days))

    fun event(kind: PatternKind, one: Counted): Event {
        val meal = (one.what as? MealEaten)?.meal
        val low = (one.what as? WentLow)?.low
        val to = when (kind) {
            PatternKind.HIGHS_AFTER_MEALS -> highestAfter(meal!!, readings, boluses)
            PatternKind.LOWS_AFTER_MEALS -> lowestAfter(meal!!, readings, basal, boluses)
            PatternKind.HIGHS_AFTER_LOWS -> overTreatedLow(low!!, readings, boluses).rebound?.peak
            PatternKind.LOWS_AFTER_CORRECTIONS -> low!!.nadir
        }
        return Event(one.t, one.told, one.causes, meal?.carbs, glucose.nearest(one.start), to?.bg)
    }

    val patterns = insights.patterns.associate { pattern ->
        val counted = broughtOn(insights.episodes, pattern.kind)
        val causes = counted.flatMap { it.causes }.distinct()
        val lines = if (causes.size < 2) emptyMap() else causes.associateWith { cause ->
            drawn.bands(counted.filter { cause in it.causes }.map { it.start }.distinct(), pattern.kind.drawn)
        }
        pattern.kind.subject to Behind(counted.map { event(pattern.kind, it) }, lines)
    }
    val missed = missedMeals(insights.episodes)
        .map { driver ->
            val high = (driver.happening as WentHigh).high
            Event(driver.at, high.peak.t, listOf(driver.cause), null, glucose.nearest(driver.at), high.peak.bg)
        }
    return if (missed.isEmpty()) patterns else patterns + (Cause.MISSED_MEAL.habit to Behind(missed, emptyMap()))
}
