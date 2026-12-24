package com.harmonichq.analysis.changes

import com.harmonichq.analysis.carbratio.MealRuns
import com.harmonichq.analysis.carbratio.countedRuns
import com.harmonichq.analysis.estimates.SteadyTime
import com.harmonichq.analysis.python.quantiles
import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.python.sum
import com.harmonichq.analysis.rows.CarbEntry
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.CorrectionFactors
import com.harmonichq.analysis.rows.DayPart
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Programmed
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rows.ratioBlocks
import com.harmonichq.analysis.rules.GlucoseSeries
import com.harmonichq.analysis.rules.Meal
import com.harmonichq.analysis.rules.Span
import com.harmonichq.analysis.rules.falseLows
import com.harmonichq.analysis.rules.firstIndex
import com.harmonichq.analysis.rules.joined
import com.harmonichq.analysis.rules.mealPeak
import com.harmonichq.analysis.rules.meals
import com.harmonichq.analysis.rules.minutesSince
import com.harmonichq.analysis.rules.nextAfter
import com.harmonichq.analysis.rules.rests
import com.harmonichq.analysis.rules.without
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** What one side of a comparison is worked out from. */
internal class Found(
    val side: Side,
    val readings: List<CgmReading>,
    /** The days with readings for most of the time that counts. */
    val coveredDays: Int,
    /** For each night's rest with readings for most of the hours that count, whether glucose was under 70 in them. For a basal rate alone. */
    val lowNights: List<Boolean>,
    /** For a carb ratio alone. */
    val meals: List<MealGlucose>,
)

/** Glucose around one meal: where it started, the highest within three hours, and the lowest after that within six. A next meal ends both. */
internal class MealGlucose(val start: Double?, val peak: Double?, val low: Double?)

/** The history before [until] that counts for a [trial]. A low that was not real is left out of it. */
internal class Evidence(private val trial: Trial, private val history: History, private val until: WallTime, private val basis: Basis) {
    private val readings = history.readings(until = until).let { it.without(falseLows(it, history.promptResponses)) }
    private val boluses = history.boluses(until = until)
    private val basal = history.basal(until = until)
    private val snapshots = history.snapshots.filter { it.capturedAt <= until }
    private val meals = meals(boluses)
    private val rests by lazy { rests(readings, boluses) }

    /** The part of the day that the curve is of: for a correction factor or a target it is all of it, whichever part was changed. */
    private val hours = if (trial.parameter == Parameter.BASAL_RATE) trial.part else DayPart(0, 1440)

    fun of(span: Span): Found {
        val own = readings.from(span)
        val ownMeals = if (trial.parameter == Parameter.CARB_RATIO) meals.filter { it.t in span && (trial.block == null || it.t.minuteOfDay in trial.block) } else emptyList()
        val rests = if (trial.parameter == Parameter.BASAL_RATE) rests.filter { it.start in span }.map { Span(it.start, minOf(it.end, span.end)) } else emptyList()
        val counts = when (trial.parameter) {
            Parameter.CARB_RATIO -> ownMeals.map { Span(it.t, minOf(span.end, it.t + MEAL_COUNTS)) }
            Parameter.BASAL_RATE -> rests.flatMap { it.within(trial.part) }
            else -> listOf(span)
        }.filter { it.start < it.end }.joined()
        val counted = counts.flatMap { own.from(it) }.filter { it.bg != null }
        val coveredDays = daysOf(span).count { day -> covered(counts.mapNotNull { it.and(day) }, counted.from(day)) }

        val episodes = if (trial.parameter == Parameter.CARB_RATIO) ownMeals.map { around(it, own) }.filter { it.any { (minute, _) -> minute < 0 } } else nights(counted)
        val side = Side(span, counted.size, enough(span, coveredDays), episodes.size, curve(episodes))
        val lowNights = rests.mapNotNull { rest ->
            val within = counted.from(rest)
            if (covered(counts.mapNotNull { it.and(rest) }, within)) within.any { it.bg!! < 70.0 } else null
        }
        return Found(side, counted, coveredDays, lowNights, glucoseOf(ownMeals, own))
    }

    // Whether there is enough to go by.

    private fun enough(span: Span, coveredDays: Int): Boolean = when (trial.parameter) {
        Parameter.BASAL_RATE -> steadyNights(span) >= FEWEST_NIGHTS
        Parameter.CARB_RATIO -> runsIn(span) >= FEWEST_RUNS
        else -> span.end - span.start >= FEWEST_DAYS.days && coveredDays >= FEWEST_DAYS
    }

    /** The nights on which basal alone held glucose level at the rate that was set when [span] began, in the half hour that has the fewest. */
    private fun steadyNights(span: Span): Int {
        val set = schedule(Parameter.BASAL_RATE, span.start).sortedBy { it.start }
        fun setAt(slot: Int) = set.lastOrNull { it.start <= slot }?.value
        val nights = SteadyTime(basal, readings, boluses, history.pumpEvents().filter { it.t < until }, entries(span)).minutes(span.start, span.end)
            .filter { it.t.minuteOfDay in trial.part && it.programmed != null && (set.isEmpty() || it.programmed == setAt(it.t.minuteOfDay / 30 * 30)) }
            .groupBy { it.t.minuteOfDay / 30 * 30 }.mapValues { (_, minutes) -> minutes.distinctBy { it.t.day }.size }
        return (0 until 1440 step 30).filter { it in trial.part }.minOfOrNull { nights[it] ?: 0 } ?: 0
    }

    /** The runs of meals that measure the ratio of the block, whose end is known, where one that is part here counts as that part. */
    private fun runsIn(span: Span): Double {
        val blocks = ratioBlocks(schedule(Parameter.CARB_RATIO, span.start))
        val block = blocks.singleOrNull { trial.block != null && it.start == trial.block.start && it.end % 1440 == trial.block.end % 1440 && (trial.segments == null || it.segments == trial.segments) }
        if (block == null || boluses.isEmpty()) return 0.0
        val factors = basis.correctionFactor?.let { CorrectionFactors(it) } ?: CorrectionFactors(snapshots)
        val runs = MealRuns(boluses, readings, basal, entries(span), emptyList(), factors, boluses.first().t).all().filter { it.t in span }
        return sum(countedRuns(runs, blocks, snapshots).filter { it.run.endGlucose != null }.map { it.shares[block.start] ?: 0.0 })
    }

    private fun schedule(parameter: Parameter, at: WallTime): List<Programmed> = snapshots.filter { it.capturedAt <= at }.maxByOrNull { it.capturedAt }?.schedule(parameter).orEmpty()

    /** The carbs that had been entered by the end of [span]. */
    private fun entries(span: Span): List<CarbEntry> = history.carbEntries(until = until).filter { it.enteredAt <= span.end }

    // What the curves and the meals' own figures are of.

    /** Each night's, or day's, readings by the minutes since [hours] began. */
    private fun nights(readings: List<CgmReading>): List<List<Pair<Double, Double>>> = readings.map { reading ->
        val minute = Math.floorMod(reading.t.minuteOfDay - hours.start, 1440)
        (reading.t - minute.minutes).day to (minute.toDouble() to reading.bg!!)
    }.groupBy({ it.first }, { it.second }).values.toList()

    private fun around(meal: Meal, readings: List<CgmReading>): List<Pair<Double, Double>> =
        readings.from(Span(meal.t - CURVE_BEFORE.minutes, meal.t + CURVE_AFTER.minutes + 1.minutes)).filter { it.bg != null }
            .map { it.t.minutesSince(meal.t) to it.bg!! }.filter { it.first <= CURVE_AFTER }.map { round(it.first, 1) to it.second }

    private fun curve(episodes: List<List<Pair<Double, Double>>>): List<CurvePoint> {
        if (episodes.size < FEWEST_FOR_CURVE) return emptyList()
        val meals = trial.parameter == Parameter.CARB_RATIO
        val step = if (meals) 5 else 10
        val points = episodes.flatten()
        return (if (meals) -CURVE_BEFORE..CURVE_AFTER else 0..hours.length).step(step).mapNotNull { minute ->
            val near = points.filter { it.first >= minute - step / 2.0 && it.first < minute + step / 2.0 }.map { it.second }
            if (near.size < FEWEST_FOR_CURVE) return@mapNotNull null
            val (low, median, high) = quantiles(near, 4).map { round(it, 1) }
            CurvePoint(minute, low, median, high)
        }
    }

    private fun glucoseOf(own: List<Meal>, readings: List<CgmReading>): List<MealGlucose> {
        val glucose = GlucoseSeries(readings, 10.minutes)
        return own.map { meal ->
            val next = meals.nextAfter(meal.t)?.t
            val peak = mealPeak(meal.t, next, readings)
            val end = (meal.t + 6.hours).let { if (next != null) minOf(next, it) else it }
            val low = if (peak == null || end - meal.t < 3.hours) null else readings.filter { it.bg != null && it.t > peak.t && it.t <= end }.minOfOrNull { it.bg!! }
            MealGlucose(meal.first.bg ?: glucose.nearest(meal.t), peak?.bg, low)
        }
    }

    private companion object {
        /** How long after a meal its readings count. */
        val MEAL_COUNTS = 5.hours

        const val FEWEST_NIGHTS = 14
        const val FEWEST_RUNS = 8.0
        const val FEWEST_DAYS = 30

        const val CURVE_BEFORE = 30
        const val CURVE_AFTER = 240
        const val FEWEST_FOR_CURVE = 3

        /** The least of the time that must have readings, at one for each five minutes. */
        const val COVERED = 0.7

        fun covered(time: List<Span>, readings: List<CgmReading>): Boolean {
            val minutes = sum(time.map { it.end.minutesSince(it.start) })
            return minutes > 0 && readings.size / (minutes / 5.0) >= COVERED
        }

        operator fun Span.contains(t: WallTime) = t >= start && t < end

        fun Span.and(other: Span): Span? = Span(maxOf(start, other.start), minOf(end, other.end)).takeIf { it.start < it.end }

        fun List<CgmReading>.from(span: Span): List<CgmReading> = firstIndex { it.t >= span.start }.let { subList(it, maxOf(it, firstIndex { r -> r.t >= span.end })) }

        fun midnight(day: Long) = WallTime(0) + day.toInt().days

        fun daysOf(span: Span): List<Span> = (span.start.day..span.end.day).mapNotNull { Span(midnight(it), midnight(it + 1)).and(span) }

        val DayPart.length get() = if (end > start) end - start else end + 1440 - start

        /** The pieces of a night's rest that are in [part] of the day. */
        fun Span.within(part: DayPart): List<Span> =
            (start.day - 1..end.day).mapNotNull { day -> (midnight(day) + part.start.minutes).let { Span(it, it + part.length.minutes) }.and(this) }
    }
}
