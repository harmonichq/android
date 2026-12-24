package com.harmonichq.analysis.changes

import com.harmonichq.analysis.rows.DayPart
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.Snapshot
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.meals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/** A change is judged once this many days since it have what it is judged by. */
const val DAYS_TO_JUDGE = 14

/** How long a change is watched, unless it is ended by hand or by another change. */
internal val WATCHED = 28.days

/** A change that is or was watched, and the [days] since it with what it is judged by. */
data class WatchedChange(val trial: Trial, val days: Int) {
    val complete: Boolean get() = days >= DAYS_TO_JUDGE
}

/** Every change saved, those still short of days first, and then the last first. [active] is the one that the app watches now. */
data class WatchedChanges(val all: List<WatchedChange>, val active: WatchedChange?, /** Whether [active] can be ended. */ val canEnd: Boolean)

fun watchedChanges(store: Rows, history: History): WatchedChanges {
    val now = history.latestRecord() ?: return WatchedChanges(emptyList(), null, false)
    val saved = oneEach(trials(store), history.snapshots)
    val meals = meals(history.boluses()).map { it.t }
    val all = saved.map { WatchedChange(it.trial, daysSince(it.trial, meals, history, now)) }
        .sortedWith(compareBy<WatchedChange> { it.complete }.thenByDescending { it.trial.changedAt }.thenBy { it.trial.id })
    val (last, revision) = store.rows("SELECT trial_id, reconciled_input_revision FROM follow_up_frontier", emptyList()).firstOrNull() ?: listOf(null, null)
    val trial = saved.firstOrNull { last in it.ids }?.trial
    val active = all.firstOrNull { it.trial.id == trial?.id && it.trial.ending == null && it.trial.changedAt + WATCHED > now }
    // After any other write, the changes must first be looked for again.
    val current = revision == store.rows("SELECT revision FROM input_data_revision WHERE id = 1", emptyList()).single()[0]
    return WatchedChanges(all, active, canEnd = active != null && active.complete && current)
}

/** A change, with its part of the day, and the [ids] it was saved under. */
internal class Saved(val trial: Trial, val ids: List<String>, /** Whether only the basal records show it. */ val ofHalfHours: Boolean = false)

/**
 * Each of [trials] once. An older version of the app saved a basal change that only the basal records show as one for each half
 * hour, and one that the settings show without its part of the day. The saved ones stay as they are.
 */
internal fun oneEach(trials: List<Trial>, snapshots: List<Snapshot>): List<Saved> {
    val seen = pumpChanges(snapshots).associateBy { it.at }
    val (old, whole) = trials.partition { it.parameter == Parameter.BASAL_RATE && it.block == null && it.slot != null }
    val (onPump, given) = old.partition { it.changedAt in seen }
    return whole.map { Saved(it, listOf(it.id)) } +
        onPump.map { Saved(it.copy(block = partOnPump(it, seen.getValue(it.changedAt))), listOf(it.id)) } +
        asOneChange(given.map { HalfHour(it.slot!! / 30, it.changedAt, it.before, it.after, it) }).map { (halfHours, part) ->
            // The one that was ended by hand, so that it is not hidden.
            val shown = halfHours.firstOrNull { it.ending?.how == HowEnded.BY_HAND } ?: halfHours.first()
            Saved(shown.copy(block = part), halfHours.map { it.id }, ofHalfHours = true)
        }
}

private fun partOnPump(trial: Trial, change: PumpChange): DayPart? =
    change.moved[Parameter.BASAL_RATE]?.takeIf { change.moved.size == 1 }
        ?.firstOrNull { it.part.start == trial.slot && it.part != DayPart(0, 1440) && it.before == trial.before && it.after == trial.after }?.part

/** The days with a meal, for a carb ratio, or with a reading, up to the end of the 14th that has one, or for two weeks if that is later. */
private fun daysSince(trial: Trial, meals: List<WallTime>, history: History, now: WallTime): Int {
    val last = minOf(now, trial.changedAt + WATCHED)
    val times = when (trial.parameter) {
        Parameter.CARB_RATIO -> meals.filter { trial.block == null || it.minuteOfDay in trial.block }
        else -> history.readings(from = trial.changedAt, until = last + 1.seconds).map { it.t }
    }.filter { it > trial.changedAt && it <= last }
    val days = times.map { it.day }.distinct()
    val enough = days.getOrNull(DAYS_TO_JUDGE - 1) ?: return days.size
    val end = trial.changedAt + DAYS_TO_JUDGE.days
    return times.filter { it.day <= enough || it <= end }.map { it.day }.distinct().size
}
