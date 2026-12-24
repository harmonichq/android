package com.harmonichq.analysis.estimates

import com.harmonichq.analysis.python.sum
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.BolusOnBoard
import com.harmonichq.analysis.rules.InsulinCurve
import com.harmonichq.analysis.rules.between
import kotlin.time.Duration.Companion.minutes

/** The setting whose insulin brought a low about. */
enum class Cause { BASAL, CORRECTION_FACTOR, CARB_RATIO, UNKNOWN }

/**
 * A low of under 70, at its lowest reading, and what brought it about. [bolus] is the one with the most still to act
 * then, [bolusUnits], out of the [onBoard] of all. It is null where next to none was on board, so basal did it.
 */
data class CausedLow(val t: WallTime, val bg: Double, val onBoard: Double, val cause: Cause, val bolus: BolusEvent?, val bolusUnits: Double?)

private const val UNDER = 70.0
private val SAME_LOW = 30.minutes

/** With no more bolus insulin than this on board, a low is a fasting one. */
private const val FASTING = 0.1

/** Glucose from here up is one that a correction is given for. */
private const val RAN_HIGH = 180.0

/** Every low in [readings], by time. Readings under 70 up to 30 minutes apart are one low, whatever lies between them. */
fun causedLows(readings: List<CgmReading>, boluses: List<BolusEvent>): List<CausedLow> {
    val onBoard = BolusOnBoard(boluses, InsulinCurve.ACCOUNTING)
    val runs = ArrayList<MutableList<CgmReading>>()
    for (reading in readings) {
        if (reading.bg == null || reading.bg >= UNDER) continue
        val open = runs.lastOrNull()
        if (open != null && reading.t - open.last().t <= SAME_LOW) open += reading else runs += mutableListOf(reading)
    }
    return runs.map { run ->
        val lowest = run.minBy { it.bg!! }
        val left = onBoard.byBolusAt(lowest.t)
        val total = sum(left.map { it.second })
        if (total <= FASTING) return@map CausedLow(lowest.t, lowest.bg!!, total, Cause.BASAL, null, null)
        val (bolus, units) = left[0]
        val before = readings.between(bolus.t, lowest.t).mapNotNull { it.bg }.maxOrNull()
        CausedLow(lowest.t, lowest.bg!!, total, cause(bolus, listOfNotNull(bolus.bg, before).any { it >= RAN_HIGH }), bolus, units)
    }
}

/** What [bolus] was for, going by its own parts, and by whether glucose [ranHigh] at it or since. */
private fun cause(bolus: BolusEvent, ranHigh: Boolean): Cause {
    val corrects = bolus.correctionUnits?.let { it > 0 }
    return when {
        bolus.carbs != null && bolus.carbs > 0 -> if (ranHigh && corrects != false) Cause.CORRECTION_FACTOR else Cause.CARB_RATIO
        corrects == true || ranHigh -> Cause.CORRECTION_FACTOR
        else -> Cause.UNKNOWN
    }
}

/** Lows on fewer nights than this do not recur. */
internal const val RECURS = 2

private const val HALF_HOUR = 30
private const val NIGHT_ENDS = 6 * 60

/**
 * The lows that basal brought about between midnight and 06:00, out of [all]. [setSince] is when the rate at each half
 * hour was last changed, for those that were.
 */
class NightLows(all: List<CausedLow>, private val setSince: Map<Int, WallTime>) {
    private val lows = all.filter { it.cause == Cause.BASAL && it.t.minuteOfDay < NIGHT_ENDS }.sortedBy { it.t }

    /** Those in one half hour of the day, by time. */
    fun at(halfHour: Int): List<CausedLow> = lows.filter { it.t.minuteOfDay / HALF_HOUR == halfHour }

    /** Whether the rate at [halfHour] has lows to answer for: one of its own, and one on two nights or more at any hour, since that rate was set. */
    fun recurAt(halfHour: Int): Boolean {
        val since = setSince[halfHour]?.day ?: Long.MIN_VALUE
        return at(halfHour).isNotEmpty() && lows.map { it.t.day }.distinct().count { it >= since } >= RECURS
    }
}
