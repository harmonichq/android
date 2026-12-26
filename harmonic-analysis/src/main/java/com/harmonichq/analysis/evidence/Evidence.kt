package com.harmonichq.analysis.evidence

import com.harmonichq.analysis.causes.Cause
import com.harmonichq.analysis.causes.Episode
import com.harmonichq.analysis.causes.MealEaten
import com.harmonichq.analysis.causes.WentLow
import com.harmonichq.analysis.detectors.notStacked
import com.harmonichq.analysis.estimates.Frequency
import com.harmonichq.analysis.insights.CountedOver
import com.harmonichq.analysis.insights.INSIGHTS_DAYS
import com.harmonichq.analysis.insights.Insights
import com.harmonichq.analysis.insights.Pattern
import com.harmonichq.analysis.insights.PatternKind
import com.harmonichq.analysis.insights.Tally
import com.harmonichq.analysis.insights.broughtOn
import com.harmonichq.analysis.insights.count
import com.harmonichq.analysis.insights.habit
import com.harmonichq.analysis.python.quantiles
import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.Silence
import com.harmonichq.analysis.rules.between
import com.harmonichq.analysis.rules.meals
import com.harmonichq.analysis.rules.minutesSince
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.floor
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/** Where each line of a chart starts, by what the app calls it. */
enum class Start(val key: String) { MEAL_BOLUS("bolus"), LOWEST("nadir"), CORRECTION("correction"), MEAL("meal_start") }

/** The middle glucose [minute] minutes from the start, and the quarter to either side of it. */
data class Band(val minute: Int, val quarter: Double, val median: Double, val threeQuarters: Double)

/**
 * What a pattern, or a habit that is in none, looks like: glucose around each time it happened ([own]) and around the
 * [usual] times, over [minutes] from [start]. A habit has its own [tally].
 */
class Evidence(val start: Start, val minutes: IntRange, val own: List<Band>, val usual: List<Band>, val tally: Tally? = null)

/**
 * The evidence behind the patterns in [insights], and behind missed meals, by [the name][PatternKind.subject] of each. A
 * pattern that only a carb ratio is behind has none.
 */
fun evidence(history: History, insights: Insights): Map<String, Evidence> {
    val now = history.lastReadingOrBasal() ?: return emptyMap()
    val from = now - INSIGHTS_DAYS.days
    // A low that was told not to be real is drawn all the same: the engine has it so.
    val glucose = Around(history.readings(from - 1.days))
    val boluses = history.boluses(from - 1.days)
    val patterns = insights.patterns.filter { it.habits.isNotEmpty() }.associate { it.kind.subject to evidence(it, insights.episodes, glucose, boluses.between(from, now) { bolus -> bolus.t }) }
    val missed = missedMeals(insights.episodes, glucose, meals(boluses).filter { it.completed && it.t in from..now }.map { it.t })
    return if (missed == null) patterns else patterns + (Cause.MISSED_MEAL.habit to missed)
}

private fun evidence(pattern: Pattern, episodes: List<Episode>, glucose: Around, boluses: List<BolusEvent>): Evidence {
    val own = broughtOn(episodes, pattern.kind).map { it.start }.distinct()
    val minutes = pattern.kind.drawn
    val (start, usual) = when (pattern.kind) {
        PatternKind.HIGHS_AFTER_MEALS, PatternKind.LOWS_AFTER_MEALS -> Start.MEAL_BOLUS to mealsWithout(pattern, episodes)
        PatternKind.HIGHS_AFTER_LOWS -> Start.LOWEST to episodes.flatMap { it.happenings }.filterIsInstance<WentLow>().map { it.t }
        PatternKind.LOWS_AFTER_CORRECTIONS -> Start.CORRECTION to boluses.notStacked().map { it.t }
    }
    return Evidence(start, minutes, glucose.bands(own, minutes), glucose.bands(usual - own.toSet(), minutes))
}

/** The minutes from the start that a pattern's chart has. */
internal val PatternKind.drawn: IntRange
    get() = when (this) {
        PatternKind.HIGHS_AFTER_MEALS, PatternKind.LOWS_AFTER_MEALS -> -30..240
        PatternKind.HIGHS_AFTER_LOWS -> 0..180
        PatternKind.LOWS_AFTER_CORRECTIONS -> 0..240
    }

/** The meals that none of the pattern's habits came close to. */
private fun mealsWithout(pattern: Pattern, episodes: List<Episode>): List<WallTime> {
    val causes = pattern.habits.map { it.cause }
    return episodes.flatMap { it.happenings.zip(it.judgements) }
        .filter { (one, judged) -> one is MealEaten && judged.none { it.cause in causes && it.silence in NEARLY } }.map { it.first.t }
}

/** Why something was not found that was nearly there. */
private val NEARLY = setOf(Silence.NOT_BY_ENOUGH, Silence.EXPLAINED, Silence.EARLIER_BOLUS, Silence.ALREADY_HIGH, Silence.NO_LOW_FOLLOWED)

/** The missed meals counted in [episodes], each the driver of its own. */
internal fun missedMeals(episodes: List<Episode>) = episodes.mapNotNull { it.driver }.filter { it.cause == Cause.MISSED_MEAL }

/** Highs with no bolus for a meal, from where each starts, beside the [meals] there was a bolus for. */
private fun missedMeals(episodes: List<Episode>, glucose: Around, meals: List<WallTime>): Evidence? {
    val missed = missedMeals(episodes).map { it.at }.ifEmpty { return null }
    val minutes = -60..300
    return Evidence(Start.MEAL, minutes, glucose.bands(missed, minutes), glucose.bands(meals, minutes), Tally(Frequency(missed.size, count(episodes, CountedOver.HIGHS)), CountedOver.HIGHS))
}

/** The [readings], in time order, around different times. */
internal class Around(private val readings: List<CgmReading>) {
    /**
     * Every five of the [minutes] from each of [starts], where three or more have a reading within two and a half. Of
     * two readings the nearer counts. A start with no reading in the first ten minutes is left out.
     */
    fun bands(starts: List<WallTime>, minutes: IntRange): List<Band> {
        val values = TreeMap<Int, MutableList<Double>>()
        for (start in starts) {
            val near = readings.between(start + minutes.first.minutes - HALF, start + minutes.last.minutes + HALF)
                .mapNotNull { reading -> reading.bg?.let { round(reading.t.minutesSince(start), 1) to it } }
            if (near.none { (minute) -> minute >= minutes.first && minute <= minutes.first + 10 }) continue
            near.groupBy { (minute) -> floor(minute / 5 + 0.5).toInt() * 5 }.filterKeys { it in minutes }
                .forEach { (at, of) -> values.getOrPut(at, ::ArrayList) += of.minBy { (minute) -> abs(minute - at) }.second }
        }
        return values.filterValues { it.size >= 3 }.map { (minute, of) -> quantiles(of, 4).let { (quarter, median, more) -> Band(minute, quarter, median, more) } }
    }

    private companion object {
        val HALF = 2.5.minutes
    }
}
