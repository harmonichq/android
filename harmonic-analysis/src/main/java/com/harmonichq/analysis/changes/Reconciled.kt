package com.harmonichq.analysis.changes

import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.WallTime

/** What is to be saved after something was written to the history: the changes that are [new], those that are over now, with how they ended, and the suggestions marked as done that wait no longer. */
data class Reconciled(val new: List<Trial>, /** By their names. */ val ended: Map<String, Ending>, val settled: List<Settled>, /** The change to watch, or null for none. */ val watched: Watched?)

/** The change that is watched, by its [id], and when it was made. */
data class Watched(val id: String, val changedAt: WallTime)

/** Looks through the whole [history] for changes that are not in [saved], which has the last first, and for what ended those that go on or settled what is [done]. [watched] is the one until now. */
fun reconciled(saved: List<Trial>, done: List<DoneSuggestion>, watched: Watched?, history: History): Reconciled {
    val now = history.latestRecord() ?: return Reconciled(emptyList(), emptyMap(), emptyList(), watched)
    val seen = seenChanges(history, saved).sortedWith(compareByDescending<SeenChange> { it.at }.thenBy { it.id })
    val basis = history.snapshots.lastOrNull()?.takeIf { it.schedule(Parameter.CORRECTION_FACTOR).isNotEmpty() }?.let { Basis(it.capturedAt, null) }
    val known = saved.map { it.id }.toSet()
    val new = seen.filter { it.id !in known }.distinctBy { it.id }
        .map { Trial(it.id, it.parameter, it.slot, it.block, it.segments, it.at, it.before, it.after, basis, null) }
    val all = (saved + new).sortedWith(compareBy({ it.changedAt }, { it.id }))
    val newest = seen.firstOrNull()?.takeIf { watched == null || it.at > watched.changedAt }
    return Reconciled(new, Endings(all, seen, history, now).all(), settled(done, history), newest?.let { Watched(it.id, it.at) } ?: watched)
}

/** What the end of a change [at] this time is saved with: what its figures had become by [until]. The [trial] has its part of the day, as [watchedChanges] gives it. */
fun ending(trial: Trial, how: HowEnded, at: WallTime, history: History, until: WallTime = at) =
    Ending(how, at, compare(trial, history, until)?.outcomes.orEmpty().associate { it.figure to it.verdict })

/** How each of the changes in [all] that goes on is over. [all] has the first change first. */
private class Endings(private val all: List<Trial>, seen: List<SeenChange>, private val history: History, private val now: WallTime) {
    private val pump = pumpChanges(history.snapshots)

    /** The number of the edit that each change was a part of: those that each came within a day of the one before. */
    private val edit: Map<String, Int> = buildMap {
        for ((i, trial) in all.withIndex()) {
            val last = all.getOrNull(i - 1)
            put(trial.id, if (last == null) 0 else getValue(last.id) + if (trial.changedAt - last.changedAt > AT_ONCE) 1 else 0)
        }
    }
    private val starts = seen.map { it.at to edit.getValue(it.id) }.sortedBy { it.first }
    private val shown = oneEach(all, history.snapshots).flatMap { of -> of.ids.map { it to of.trial.block } }.toMap()

    fun all(): Map<String, Ending> = all.filter { it.ending == null }.mapNotNull { trial ->
        val runsOut = trial.changedAt + WATCHED
        val (how, at) = putBackAt(trial)?.let { HowEnded.REVERTED to it }
            ?: starts.firstOrNull { (start, of) -> start > trial.changedAt && start < runsOut && of != edit.getValue(trial.id) }?.let { HowEnded.SUPERSEDED to it.first }
            ?: if (now >= runsOut) HowEnded.RAN_OUT to runsOut else return@mapNotNull null
        trial.id to ending(trial.copy(block = shown[trial.id]), how, at, history)
    }.toMap()

    private fun putBackAt(trial: Trial): WallTime? {
        pump.zipWithNext().firstOrNull { (change, next) -> change.at == trial.changedAt && putsBack(change, next) }?.let { return it.second.at }
        if (trial.parameter == null || trial.parameter == Parameter.CARB_RATIO && trial.block != null) return null
        // A change of the basal rate over the whole day is read at midnight.
        val held = history.given(trial.parameter, trial.slot ?: 0)
        return (2..held.lastIndex).firstOrNull { held.putBack(it) && if (trial.block == null) trial.isTo(held[it - 1], held[it - 2]) else trial.changedAt == held[it - 1].start }?.let { held[it].start }
    }
}
