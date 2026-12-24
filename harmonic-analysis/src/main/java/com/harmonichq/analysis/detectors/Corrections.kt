package com.harmonichq.analysis.detectors

import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rules.BolusOnBoard
import com.harmonichq.analysis.rules.GlucoseSeries
import com.harmonichq.analysis.rules.HIGH
import com.harmonichq.analysis.rules.InsulinCurve
import com.harmonichq.analysis.rules.LOW
import com.harmonichq.analysis.rules.Low
import com.harmonichq.analysis.rules.STALE
import com.harmonichq.analysis.rules.Silence
import com.harmonichq.analysis.rules.between
import com.harmonichq.analysis.rules.explained
import com.harmonichq.analysis.rules.firstIndex
import com.harmonichq.analysis.rules.slopeBefore
import com.harmonichq.analysis.rules.wallMinutes
import kotlin.time.Duration.Companion.minutes

/** Corrections up to this far apart are stacked. */
private val STACKED = 60.minutes

/** Above this slope, in mg/dL a minute, a correction chases a rise. */
private const val CHASING = 0.5

/** From this much insulin on board up, in units, a correction lands on insulin still at work. */
private const val AT_WORK = 0.5

/**
 * Whether Connor gave this as a correction. One with carbs is, if a unit or more of what was asked for was correction.
 * One without carbs is, whatever its size. Where the pump did not say who gave it, that takes a unit or more.
 */
val BolusEvent.isCorrection: Boolean
    get() = when {
        units == null || automatic == true -> false
        carbs != null && carbs != 0.0 -> correctionUnits != null && correctionUnits >= 1.0
        else -> automatic == false || units >= 1.0
    }

/** The corrections among [this] that gave any insulin. One cancelled before it did is stacked with none. */
private fun List<BolusEvent>.givenCorrections() = filter { it.isCorrection && it.units!! > 0 }

/**
 * Whether corrections were stacked and a low followed. [first] and [second] are the pair judged, null where no two
 * were stacked, and [start] is the first of the run that they are in: corrections each up to an hour after the one
 * before. [nadir] is the low, only where [silence] is null.
 */
data class StackedCorrections(
    val silence: Silence?, val first: BolusEvent? = null, val second: BolusEvent? = null, val nadir: CgmReading? = null, val start: BolusEvent? = null,
)

/**
 * Judges every two of [corrections] that are stacked, by whether the second landed on insulin still at work and a low
 * came in the four hours after it. A second one that chases a high still rising is no mistake. Of more than one pair
 * that brought on a low the last counts, and of none that did the last is told.
 *
 * Insulin at work is that of all [boluses] before the second, for food too, as with one correction alone.
 */
fun stackedCorrections(corrections: List<BolusEvent>, readings: List<CgmReading>, basal: List<BasalEvent>, boluses: List<BolusEvent>): StackedCorrections {
    val glucose = GlucoseSeries(readings, STALE)
    var start: BolusEvent? = null
    val judged = corrections.givenCorrections().zipWithNext().mapNotNull { (first, second) ->
        if (second.t - first.t > STACKED) return@mapNotNull null.also { start = null }
        val run = start ?: first.also { start = it }
        val nadir = readings.between(second.t, second.t + 240.minutes).filter { it.t > second.t && it.bg != null && it.bg <= LOW }.minByOrNull { it.bg!! }
        val silence = when {
            chases(second, glucose) -> Silence.DID_NOT_HAPPEN
            explained(second.t, readings, basal) -> Silence.EXPLAINED
            atWorkBefore(second, boluses) < AT_WORK -> Silence.DID_NOT_HAPPEN
            nadir == null -> Silence.NO_LOW_FOLLOWED
            else -> null
        }
        StackedCorrections(silence, first, second, nadir.takeIf { silence == null }, run)
    }
    return judged.lastOrNull { it.silence == null } ?: judged.lastOrNull() ?: StackedCorrections(Silence.DID_NOT_HAPPEN)
}

/** Whether [correction] was given to a high that was still rising. */
private fun chases(correction: BolusEvent, glucose: GlucoseSeries): Boolean {
    val bg = glucose.nearest(correction.t)
    val slope = glucose.slopeBefore(correction.t)
    return bg != null && bg >= HIGH && slope != null && slope > CHASING
}

/** The insulin on board when [correction] landed, without its own or that of a bolus at the same time. */
private fun atWorkBefore(correction: BolusEvent, boluses: List<BolusEvent>): Double =
    BolusOnBoard(boluses.subList(0, boluses.firstIndex { it.t >= correction.t }), InsulinCurve.ACCOUNTING).at(correction.t)

/** The corrections among [this], in time order, with no other within an hour, before or after. */
internal fun List<BolusEvent>.notStacked(): List<BolusEvent> = filter { it.isCorrection }.let { all -> all.filterIndexed { i, _ -> !all.stackedAt(i) } }

private fun List<BolusEvent>.stackedAt(i: Int) = listOfNotNull(getOrNull(i - 1), getOrNull(i + 1)).any { (it.t - this[i].t).absoluteValue <= STACKED }

/** Whether one correction on insulin still at work drove a low. [correction] is the one judged, null where none came before it. */
data class CorrectionOnBoard(val silence: Silence?, val correction: BolusEvent? = null)

/**
 * Judges the last correction in the five hours before [low]. One with another within an hour, before or after, is
 * stacked, and not judged here. Unlike with those, a rise from any glucose excuses it.
 */
fun correctionOnBoard(low: Low, readings: List<CgmReading>, basal: List<BasalEvent>, boluses: List<BolusEvent>): CorrectionOnBoard {
    val corrections = boluses.givenCorrections()
    val last = corrections.firstIndex { it.t > low.nadir.t } - 1
    val correction = corrections.getOrNull(last)?.takeIf { it.t >= low.nadir.t - wallMinutes(InsulinCurve.ACCOUNTING.minutes) } ?: return CorrectionOnBoard(Silence.DID_NOT_HAPPEN)
    val slope = GlucoseSeries(readings, STALE).slopeBefore(correction.t)
    return CorrectionOnBoard(
        when {
            corrections.stackedAt(last) || atWorkBefore(correction, boluses) < AT_WORK || slope != null && slope > CHASING -> Silence.DID_NOT_HAPPEN
            explained(correction.t, readings, basal) -> Silence.EXPLAINED
            else -> null
        },
        correction,
    )
}
