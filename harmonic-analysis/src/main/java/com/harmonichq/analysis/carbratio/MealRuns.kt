package com.harmonichq.analysis.carbratio

import com.harmonichq.analysis.estimates.Cause
import com.harmonichq.analysis.estimates.CausedLow
import com.harmonichq.analysis.python.fmean
import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.python.sum
import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CarbEntry
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.CorrectionFactors
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.BolusOnBoard
import com.harmonichq.analysis.rules.Dose
import com.harmonichq.analysis.rules.GlucoseSeries
import com.harmonichq.analysis.rules.InsulinActivity
import com.harmonichq.analysis.rules.InsulinCurve
import com.harmonichq.analysis.rules.TreatedLow
import com.harmonichq.analysis.rules.between
import com.harmonichq.analysis.rules.doses
import com.harmonichq.analysis.rules.treatedLows
import com.harmonichq.analysis.rules.wallMinutes
import kotlin.math.floor
import kotlin.math.max
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.minutes

/**
 * Meals so close together that what the last one ended at is down to all of them, and what they say of the carb ratio:
 * [carbs] took [insulin]. One meal by itself is a run too.
 */
data class MealRun(
    /** The bolus of each meal, by time. */
    val boluses: List<BolusEvent>,
    /** The carbs that treated a low which each meal brought about, by meal. */
    val rescues: List<List<CarbEntry>>,
    /** All the carbs, with those that treated a low. */
    val carbs: Double,
    /** The insulin that would have brought glucose back to where it started. */
    val insulin: Double,
    /** What it measures: grams for each unit. */
    val ratio: Double,
    val startGlucose: Double?,
    /** Glucose five hours after the last meal. Null without readings then. */
    val endGlucose: Double?,
    /** The insulin that the change in glucose stands for, which is in [insulin]. Null where the change is not known, and [insulin] is then what was given. */
    val changeUnits: Double?,
    /** Whether glucose fell by more than all the insulin explains. The run then says which way the ratio is off, not by how much. */
    val overshot: Boolean,
    /** Whether next to no insulin of an earlier meal was still acting at the start. False too where the history does not go back far enough to tell. */
    val apart: Boolean,
) {
    val t: WallTime get() = boluses.first().t
    val last: WallTime get() = boluses.last().t
}

private const val MEAL_CARBS = 10.0
private const val MEAL_UNITS = 0.3

/** How long after a meal its insulin and carbs may still show. A meal within this of the one before is in the same run. */
internal val MEAL_LASTS = 315.minutes
private val END_FROM = 285.minutes
private const val END_READINGS = 3

private const val NOT_COMPLETED_UNITS = 0.1
private val GIVEN_AGAIN = 5.minutes

private const val EARLIER_MEAL_UNITS = 0.5
private val BEFORE = 300.minutes

/** With more than this on board, the pump holds its corrections back or they are for something else, so none is counted. */
private const val MUCH_ON_BOARD = 3.0

private const val COMPLETED = "Completed"
private const val STOPPED = "algorithmDelivery (control-iq suspension)"

/** The runs in some rows, each kind in time order. [insulinSince] is when the history of insulin starts. */
class MealRuns(
    private val boluses: List<BolusEvent>,
    private val readings: List<CgmReading>,
    private val basal: List<BasalEvent>,
    private val entries: List<CarbEntry>,
    lows: List<CausedLow>,
    private val factors: CorrectionFactors,
    private val insulinSince: WallTime,
) {
    private val lows = lows.filter { it.cause == Cause.CARB_RATIO }

    /** The lows that carbs headed off after a meal, by the time of the carbs. */
    val headedOff: List<TreatedLow> = treatedLows(entries, boluses, readings).filter { it.fromMeal }

    private val glucose = GlucoseSeries(readings, 10.minutes)
    private val onBoard = BolusOnBoard(boluses, InsulinCurve.ACCOUNTING)
    private val corrections = boluses.filter { it.units != null && it.units > 0 && (it.carbs == null || it.carbs == 0.0) }
    private val stopped = boluses.filter { it.stopped && it.carbs != null && it.carbs > 0 && it.units != null && it.units >= NOT_COMPLETED_UNITS }
    private val longest = wallMinutes(basal.maxOfOrNull { it.minutes ?: 0.0 } ?: 0.0)

    /** Every run that can be read, by time. One with a bolus that the pump did not finish, or with carbs in it that no meal accounts for, is left out. */
    fun all(): List<MealRun> {
        val runs = ArrayList<MutableList<BolusEvent>>()
        for (bolus in boluses) {
            if (bolus.carbs == null || bolus.carbs < MEAL_CARBS || bolus.units == null || bolus.units < MEAL_UNITS) continue
            val open = runs.lastOrNull()
            if (open != null && bolus.t - open.last().t <= MEAL_LASTS) open += bolus else runs += mutableListOf(bolus)
        }
        return runs.mapNotNull(::read)
    }

    private fun read(meals: List<BolusEvent>): MealRun? {
        if (meals.any(::inDoubt)) return null
        val first = meals.first()
        val end = endOf(meals.last().t)
        val start = startGlucose(first)
        val factor = factors.at(first)
        val change = if (end == null || start == null || factor == null) null else round((end.bg - start) / factor, 3)

        val rescues = rescuesOf(meals)
        val eaten = rescues.flatten()
        if (entries.any { it.t > first.t && it.t <= meals.last().t + MEAL_LASTS && it !in eaten }) return null
        if (eaten.isNotEmpty() && (change == null || eaten.any { it.grams == null })) return null

        val doses = meals.flatMap { it.doses() }
        val corrected = meals.flatMapIndexed { i, meal -> correctionsAfter(meal, until(meals, i)) }
        var overshot = false
        val insulin = if (change == null) sum(doses.map { it.units }) + sum(corrected.map { it.units }) else {
            fun acted(of: List<Dose>) = InsulinActivity(of, InsulinCurve.ACCOUNTING).units(first.t, end!!.t)
            val moved = meals.flatMapIndexed { i, meal -> basalMoves(meal.t, if (i == meals.lastIndex) end!!.t else minOf(until(meals, i), end!!.t)) }
            val fromBasal = acted(moved) - acted(moved.map { it.copy(units = -it.units) })
            val fromBoluses = acted(doses) + acted(corrected)
            val total = fromBoluses + fromBasal + change
            val least = LEAST * (fromBoluses + max(fromBasal, 0.0))
            overshot = total < least
            max(total, least)
        }
        val carbs = sum(meals.map { it.carbs!! }) + sum(eaten.map { it.grams!! })
        return MealRun(meals, rescues, round(carbs, 3), round(insulin, 4), round(carbs / insulin, 3), start, end?.bg, change, overshot, apart(first))
    }

    /** Whether the pump did not finish [meal], or it is one that was stopped and given again, or an extended one whose later part is not known. */
    private fun inDoubt(meal: BolusEvent) = meal.stopped || meal.incomplete || stopped.any { it.t < meal.t && meal.t <= it.t + GIVEN_AGAIN }

    private val BolusEvent.stopped get() = completion != null && completion != COMPLETED

    private fun startGlucose(meal: BolusEvent) = meal.bg ?: glucose.nearest(meal.t)

    private class End(val bg: Double, val t: WallTime)

    /** Glucose around five hours after the last meal at [t], and the mean time of its readings. */
    private fun endOf(t: WallTime): End? {
        val around = readings.between(t + END_FROM, t + MEAL_LASTS).filter { it.bg != null }
        if (around.size < END_READINGS) return null
        val from = around.first().t
        val mean = fmean(around.map { (it.t.micros - from.micros) / 1e6 })
        return End(round(fmean(around.map { it.bg!! }), 1), from + wallSeconds(mean))
    }

    private fun until(meals: List<BolusEvent>, i: Int): WallTime = (meals[i].t + MEAL_LASTS).let { end -> meals.getOrNull(i + 1)?.let { minOf(end, it.t) } ?: end }

    private fun correctionsAfter(meal: BolusEvent, until: WallTime): List<Dose> =
        if (meal.onBoard != null && meal.onBoard > MUCH_ON_BOARD) emptyList()
        else corrections.between(meal.t, until) { it.t }.filter { it.t > meal.t }.flatMap { it.doses() }

    /** What Control-IQ gave more or less than the profile between two times, less being below zero, each at the start of its record. */
    private fun basalMoves(from: WallTime, to: WallTime): List<Dose> = basal.between(from - longest, to) { it.t }.mapNotNull {
        if (it.rate == null || it.programmed == null || it.minutes == null || it.minutes <= 0) return@mapNotNull null
        val own = it.deliveryType == "algorithmDelivery" || it.deliveryType == STOPPED || it.deliveryType != "tempDelivery" && it.rate == 0.0 && it.programmed > 0
        val start = maxOf(it.t, from)
        val end = minOf(it.t + wallMinutes(it.minutes), to)
        if (!own || end <= start) return@mapNotNull null
        val units = (it.rate - it.programmed) * ((end.micros - start.micros) / 1e6 / 60.0) / 60.0
        if (units == 0.0) null else Dose(start, units)
    }

    /**
     * The carbs that treated a low which one of [meals] brought about, by meal. First those that headed one off before it
     * showed. Then those within half an hour of one that did, where the meal started from 70 to 180 and glucose stayed under
     * 180 after them: a higher peak may be the carbs' own doing.
     */
    private fun rescuesOf(meals: List<BolusEvent>): List<List<CarbEntry>> {
        val claimed = HashSet<CarbEntry>()
        fun CarbEntry.after(meal: BolusEvent) = t > meal.t && t <= meal.t + MEAL_LASTS && this !in claimed
        val before = meals.map { meal ->
            headedOff.filter { it.bolus!!.t == meal.t && it.entry.after(meal) }.map { it.entry }.also { claimed += it }
        }
        return meals.mapIndexed { i, meal ->
            val shown = lows.filter { it.bolus!!.t == meal.t && it.t > meal.t && it.t <= meal.t + MEAL_LASTS }
            val near = entries.filter { entry -> entry.source == "manual" && entry.after(meal) && shown.any { (it.t - entry.t).absoluteValue <= 30.minutes } }
            if (near.isEmpty() || startGlucose(meal).let { it == null || it !in 70.0..180.0 }) return@mapIndexed before[i]
            val from = near.minOf { it.t }
            if (readings.between(from, meal.t + MEAL_LASTS).any { it.t > from && it.bg != null && it.bg >= 180.0 }) return@mapIndexed before[i]
            claimed += near
            before[i] + near
        }
    }

    private fun apart(first: BolusEvent): Boolean {
        if (insulinSince > first.t - BEFORE) return false
        var units = 0.0
        for ((bolus, left) in onBoard.byBolusAt(first.t)) if (bolus.t < first.t && bolus.carbs != null && bolus.carbs > 0) units += left
        return units < EARLIER_MEAL_UNITS
    }

    private companion object {
        /** A run took no less than this part of its insulin, however far glucose fell. */
        const val LEAST = 0.1

        /** Python's `timedelta(seconds=seconds)`, of zero or more. */
        fun wallSeconds(seconds: Double): Duration {
            val whole = floor(seconds)
            return (whole.toLong() * 1_000_000 + Math.rint((seconds - whole) * 1e6).toLong()).microseconds
        }
    }
}
