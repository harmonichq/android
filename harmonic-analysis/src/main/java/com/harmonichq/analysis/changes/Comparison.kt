package com.harmonichq.analysis.changes

import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Snapshot
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rows.basalHeld
import com.harmonichq.analysis.rows.heldByBoluses
import com.harmonichq.analysis.rows.inForce
import com.harmonichq.analysis.rules.Span
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.microseconds

/** Glucose as it was before a change to the pump's settings and since. */
data class Comparison(val before: Side, val after: Side, val outcomes: List<Outcome>) {
    /** Whether there is anything to show: either side has a reading. */
    val readable: Boolean get() = before.readings > 0 || after.readings > 0
}

/** One side of a [Comparison]: the readings that the setting could have moved, from [Span.start] and before [Span.end] of [span]. */
data class Side(
    val span: Span,
    val readings: Int,
    /** Whether there are enough nights, meals or days in it to say better or worse. */
    val enough: Boolean,
    /** How many nights, meals or days [curve] is of. */
    val episodes: Int,
    /** Empty with fewer than three [episodes]. */
    val curve: List<CurvePoint>,
)

/** Glucose around [minute], over all the episodes of a side. For a carb ratio it counts from the bolus, and else from the start of the part of the day. */
data class CurvePoint(val minute: Int, val low: Double, val median: Double, val high: Double)

/** How a trial's figures compare, from the [history] before [until]. Null where the settings before it, or the change itself, cannot be told, and where its [Trial.basis] is missing or later than [until]. */
fun compare(trial: Trial, history: History, until: WallTime): Comparison? {
    val basis = trial.basis?.takeIf { it.settingsReadAt <= until } ?: return null
    val (before, after) = sides(trial, history, until) ?: return null
    val evidence = Evidence(trial, history, until, basis)
    val then = evidence.of(before)
    val now = evidence.of(after)
    return Comparison(then.side, now.side, outcomes(trial.parameter, then, now))
}

private val FURTHEST_BACK = 90.days

/** When what was changed was last different before the change, up to 90 days, and from the change until it was different again. */
private fun sides(trial: Trial, history: History, until: WallTime): Pair<Span, Span>? {
    val changed = trial.changedAt
    val earliest = listOfNotNull(
        history.readings(until = until).firstOrNull()?.t, history.boluses(until = until).firstOrNull()?.t, history.basal(until = until).firstOrNull()?.t,
    ).minOrNull() ?: return null
    val held = heldBySettings(trial, history.snapshots.filter { it.capturedAt <= until }).takeIf { of -> of.any { it.first == changed } }
        ?: heldByDelivery(trial, history, until) ?: return null
    val i = held.indexOfFirst { it.first == changed }
    if (i < 1 || held[i].second == null || held[i - 1].second == null) return null
    val start = maxOf(held[i - 1].first, changed - FURTHEST_BACK, minOf(earliest, changed))
    val end = minOf(until, held.getOrNull(i + 1)?.first ?: until)
    return Span(start, changed) to Span(changed, maxOf(changed, end))
}

/** What was changed as the pump's settings have it, from each time that it was different. Null where they do not say. */
private fun heldBySettings(trial: Trial, snapshots: List<Snapshot>): List<Pair<WallTime, Any?>> {
    val minutes = (0 until 1440).filter { it in trial.part }
    fun of(snapshot: Snapshot): Any? {
        val values = (trial.parameter?.let(::listOf) ?: Parameter.entries).map { parameter -> inForce(snapshot.schedule(parameter).ifEmpty { return null }, minutes) }
        return if (trial.parameter == null) values to snapshot.activeProfile else values
    }
    val held = ArrayList<Pair<WallTime, Any?>>()
    var last: Snapshot? = null
    for (snapshot in snapshots.sortedBy { it.capturedAt }) {
        // Nearly every reading of the settings is the same as the one before.
        if (last != null && last.profile(last.activeProfile) == snapshot.profile(snapshot.activeProfile) && last.activeProfile == snapshot.activeProfile) continue
        last = snapshot
        val value = of(snapshot)
        if (held.isEmpty() || held.last().second != value) held += snapshot.capturedAt to value
    }
    return held
}

/** What was changed as the basal records or the boluses have it, for a change that no reading of the settings is dated by. Null where they have no such change either. */
private fun heldByDelivery(trial: Trial, history: History, until: WallTime): List<Pair<WallTime, Any?>>? {
    val end = until + 1.microseconds
    val held = when {
        trial.parameter == Parameter.BASAL_RATE -> basalHeld(history.basal(until = end), trial.slot ?: 0)
        trial.block != null || trial.slot != null -> return null
        trial.parameter == Parameter.CORRECTION_FACTOR -> heldByBoluses(history.boluses(until = end)) { it.correctionFactor }
        trial.parameter == Parameter.CARB_RATIO -> heldByBoluses(history.boluses(until = end)) { it.carbRatio }
        else -> return null
    }
    val i = (1..held.lastIndex).firstOrNull { i ->
        held[i].start == trial.changedAt || held[i].firstThatDay == trial.changedAt &&
            (trial.before == null || trial.before == held[i - 1].value) && (trial.after == null || trial.after == held[i].value)
    } ?: return null
    return held.mapIndexed { at, it -> (if (at == i) trial.changedAt else it.start) to it.value }
}
