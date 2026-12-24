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

/**
 * Whether corrections were stacked and a low followed. [first] and [second] are the pair judged, null where no two
 * were stacked. [nadir] is the low, only where [silence] is null.
 */
data class StackedCorrections(val silence: Silence?, val first: BolusEvent? = null, val second: BolusEvent? = null, val nadir: CgmReading? = null)

/**
 * Judges the last two of [corrections] that are stacked, by whether the second landed on insulin still at work and a
 * low came in the four hours after it. A second one that chases a high still rising is no mistake.
 *
 * Insulin on board is that of [corrections] alone, with the second itself in it, so only a very small or an extended
 * one falls short.
 */
fun stackedCorrections(corrections: List<BolusEvent>, readings: List<CgmReading>, basal: List<BasalEvent>): StackedCorrections {
    val (first, second) = corrections.filter { it.isCorrection }.zipWithNext().lastOrNull { (a, b) -> b.t - a.t <= STACKED }
        ?: return StackedCorrections(Silence.DID_NOT_HAPPEN)
    fun silent(why: Silence) = StackedCorrections(why, first, second)
    val glucose = GlucoseSeries(readings, STALE)
    val bg = glucose.nearest(second.t)
    val slope = glucose.slopeBefore(second.t)
    if (bg != null && bg >= HIGH && slope != null && slope > CHASING) return silent(Silence.DID_NOT_HAPPEN)
    if (explained(second.t, readings, basal)) return silent(Silence.EXPLAINED)
    if (BolusOnBoard(corrections, InsulinCurve.ACCOUNTING).at(second.t) < AT_WORK) return silent(Silence.DID_NOT_HAPPEN)
    val nadir = readings.between(second.t, second.t + 240.minutes).filter { it.t > second.t && it.bg != null && it.bg <= LOW }.minByOrNull { it.bg!! }
        ?: return silent(Silence.NO_LOW_FOLLOWED)
    return StackedCorrections(null, first, second, nadir)
}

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
    val curve = InsulinCurve.ACCOUNTING
    val corrections = boluses.filter { it.isCorrection }
    val last = corrections.firstIndex { it.t > low.nadir.t } - 1
    val correction = corrections.getOrNull(last)?.takeIf { it.t >= low.nadir.t - wallMinutes(curve.minutes) } ?: return CorrectionOnBoard(Silence.DID_NOT_HAPPEN)
    val before = boluses.subList(0, boluses.firstIndex { it.t >= correction.t })
    val slope = GlucoseSeries(readings, STALE).slopeBefore(correction.t)
    return CorrectionOnBoard(
        when {
            corrections.stackedAt(last) || BolusOnBoard(before, curve).at(correction.t) < AT_WORK || slope != null && slope > CHASING -> Silence.DID_NOT_HAPPEN
            explained(correction.t, readings, basal) -> Silence.EXPLAINED
            else -> null
        },
        correction,
    )
}
