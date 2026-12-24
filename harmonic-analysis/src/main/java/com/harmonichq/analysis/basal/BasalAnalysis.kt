package com.harmonichq.analysis.basal

import com.harmonichq.analysis.estimates.BasalStep
import com.harmonichq.analysis.estimates.CausedLow
import com.harmonichq.analysis.estimates.Estimate
import com.harmonichq.analysis.estimates.NightLows
import com.harmonichq.analysis.estimates.SteadyMinute
import com.harmonichq.analysis.estimates.SteadyTime
import com.harmonichq.analysis.estimates.basalStep
import com.harmonichq.analysis.estimates.causedLows
import com.harmonichq.analysis.estimates.directions
import com.harmonichq.analysis.estimates.medianEstimate
import com.harmonichq.analysis.python.median
import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Programmed
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rows.basalSlotChanges
import com.harmonichq.analysis.rules.GlucoseSeries
import com.harmonichq.analysis.rules.falseLows
import com.harmonichq.analysis.rules.wallMinutes
import com.harmonichq.analysis.rules.without
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.minutes

/** One day on which basal alone held glucose level at some time in a half hour: the [rate] that did, and glucose as the half hour began and ended. */
data class SteadyNight(val day: Long, val rate: Double, val startGlucose: Double?, val endGlucose: Double?)

/** What the history says of the basal rate in one half hour of the day. */
data class BasalHalfHour(
    /** Counted from midnight. */
    val index: Int,
    /** The rate set now, in units an hour. */
    val set: Double?,
    /** The rate that held glucose level, as a median of [nights]. */
    val measured: Estimate,
    val step: BasalStep,
    val nights: List<SteadyNight>,
    /** The lows that basal brought about in it, by time. */
    val lows: List<CausedLow>,
    /** Whether they and those of other nights ask for a lower rate. */
    val lowsRecur: Boolean,
) {
    /** Which way the rate should move, where it should. */
    val direction: String? get() = if (step.verdict.moves) (if (step.rate!! > set!!) "raise" else "lower") else null
}

private const val HALF_HOURS = 48
private const val HALF_HOUR = 30

/** The nights since a change that can show whether those before it agree. */
private const val FEWEST_TO_JOIN = 3

/**
 * The day's 48 half hours, from the last [days] days of [history]. Only the nights since a half hour's rate was last
 * changed count for it. With [joinAgreeing], those before count too where they agree with enough of the nights since.
 */
fun basalAnalysis(history: History, days: Int, joinAgreeing: Boolean): List<BasalHalfHour> {
    val now = history.lastReadingOrBasal() ?: WallTime(0)
    val from = now - days.days
    val end = now + 1.microseconds
    // A bolus of the day before can still be acting.
    val boluses = history.boluses(from - 1.days, end)
    val readings = history.readings(from, end)
    val changed = basalSlotChanges(history.basal()).mapNotNull { (slot, t) -> t?.let { slot to it } }.toMap()

    val steady = SteadyTime(history.basal(from, end), readings, boluses, history.pumpEvents().filter { it.t in from..now }, history.carbEntries(from, end).filter { it.enteredAt <= now })
        .minutes().groupBy { it.t.minuteOfDay / HALF_HOUR }
    val pointing = directions(List(HALF_HOURS) { ways(steady[it].orEmpty()) })
    val lows = NightLows(
        causedLows(history.readings(from - 1.days, end).without(falseLows(history.readings(), history.promptResponses)), boluses).filter { it.t >= from }, changed,
    )
    val set = setRates(history.snapshots.maxByOrNull { it.capturedAt }?.schedule(Parameter.BASAL_RATE).orEmpty(), history.basal(from, end))
    val glucose = GlucoseSeries(readings, 10.minutes)

    return List(HALF_HOURS) { i ->
        val (before, since) = steady[i].orEmpty().partition { minute -> changed[i]?.let { minute.t < it } ?: false }
        val counted = if (joinAgreeing && agree(before, since)) before + since else since
        val nights = nightly(counted).map { (day, rate) ->
            val start = WallTime(0) + day.toInt().days + (i * HALF_HOUR).minutes
            SteadyNight(day, rate, glucose.nearest(start)?.let { round(it, 1) }, glucose.nearest(start + HALF_HOUR.minutes)?.let { round(it, 1) })
        }
        val measured = medianEstimate(nights.map { it.rate })
        BasalHalfHour(i, set[i], measured, basalStep(set[i], measured, pointing[i] ?: 0, lows.recurAt(i)), nights, lows.at(i), lows.recurAt(i))
    }
}

/** Each night's own rate, by day. */
private fun nightly(minutes: List<SteadyMinute>): Map<Long, Double> = minutes.groupBy { it.t.day }.toSortedMap().mapValues { (_, of) -> median(of.map { it.rate }) }

/** For each night, 1 where basal gave more than the profile had then and -1 where less. A night that gave the same is left out. */
private fun ways(minutes: List<SteadyMinute>): List<Int> = minutes.filter { it.programmed != null }.groupBy { it.t.day }.values
    .map { of -> median(of.map { it.rate - it.programmed!! }) }.filter { it != 0.0 }.map { if (it > 0) 1 else -1 }

/** Whether the nights since a change, where there are enough, measure the same rate as those before it. */
private fun agree(before: List<SteadyMinute>, since: List<SteadyMinute>): Boolean {
    if (before.isEmpty()) return false
    val (old, new) = listOf(before, since).map { medianEstimate(nightly(it).values.toList()) }
    return new.n >= FEWEST_TO_JOIN && old.lo!! <= new.hi!! && new.lo!! <= old.hi!!
}

/** The rate set at each half hour: the active profile's or, where the pump's settings were never read, the last that [basal] shows. */
private fun setRates(profile: List<Programmed>, basal: List<BasalEvent>): List<Double?> {
    if (profile.isNotEmpty()) return profile.sortedBy { it.start }.let { sorted -> List(HALF_HOURS) { i -> sorted.lastOrNull { it.start <= i * HALF_HOUR }?.value } }
    val latest = arrayOfNulls<BasalEvent>(HALF_HOURS)
    for (event in basal) {
        if (event.programmed == null) continue
        val end = event.t + wallMinutes(event.minutes?.takeIf { it != 0.0 } ?: HALF_HOUR.toDouble())
        for (t in generateSequence(event.t) { it + HALF_HOUR.minutes }.takeWhile { it < end }) {
            val i = t.minuteOfDay / HALF_HOUR
            if (latest[i].let { it == null || event.t > it.t }) latest[i] = event
        }
    }
    return latest.map { it?.programmed }
}
