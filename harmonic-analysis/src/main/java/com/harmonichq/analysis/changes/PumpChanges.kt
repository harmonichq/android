package com.harmonichq.analysis.changes

import com.harmonichq.analysis.rows.DayPart
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Profile
import com.harmonichq.analysis.rows.Snapshot
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rows.inForce
import kotlin.time.Duration.Companion.days

/** A setting went from [before] to [after] in this [part] of the day. */
data class Moved(val part: DayPart, val before: Double, val after: Double)

/**
 * A change to what the pump gives insulin by, as two readings of its settings show it: another profile, or other values in
 * the active one. It was made after [readBefore] and by [at]. [moved] is empty where one of the profiles is not in the later reading, or the two are the same.
 */
data class PumpChange(val at: WallTime, val readBefore: WallTime, val moved: Map<Parameter, List<Moved>>)

/** Every such change, oldest first. */
fun pumpChanges(snapshots: List<Snapshot>): List<PumpChange> = snapshots.sortedBy { it.capturedAt }.zipWithNext().mapNotNull { (before, now) ->
    val switched = before.activeProfile != now.activeProfile
    // Of a switch, both profiles as they are now: an edit to one that was not active is no change to what was given.
    val old = (if (switched) now else before).profile(before.activeProfile)
    val new = now.profile(now.activeProfile)
    val moved = if (old == null || new == null || old == new) emptyMap() else moved(old, new)
    if (switched || moved.isNotEmpty()) PumpChange(now.capturedAt, before.capturedAt, moved) else null
}

private fun moved(old: Profile, new: Profile): Map<Parameter, List<Moved>> =
    Parameter.entries.associateWith { parameter ->
        val then = old.schedule(parameter)
        val now = new.schedule(parameter)
        if (then == now) return@associateWith emptyList()
        val starts = (listOf(0) + then.map { it.start } + now.map { it.start }).distinct().sorted()
        val runs = ArrayList<Moved>()
        for ((i, start) in starts.withIndex()) {
            val end = starts.getOrElse(i + 1) { 1440 }
            val before = inForce(then, listOf(start)).single() ?: continue
            val after = inForce(now, listOf(start)).single() ?: continue
            if (before == after) continue
            val last = runs.lastOrNull()
            if (last != null && last.part.end == start && last.before == before && last.after == after) runs[runs.lastIndex] = last.copy(part = DayPart(last.part.start, end))
            else runs += Moved(DayPart(start, end), before, after)
        }
        overMidnight(runs)
    }.filterValues { it.isNotEmpty() }

/** The same move at the end of the day and at its start is one. */
private fun overMidnight(runs: List<Moved>): List<Moved> {
    val first = runs.firstOrNull() ?: return runs
    val last = runs.last()
    val joined = if (runs.size > 1 && first.part.start == 0 && last.part.end == 1440 && first.before == last.before && first.after == last.after)
        listOf(first.copy(part = DayPart(last.part.start, first.part.end))) + runs.subList(1, runs.lastIndex)
    else runs
    return joined.map { if (it.part.end == 1440 && it.part.start > 0) it.copy(part = DayPart(it.part.start, 0)) else it }
}

/** A change of the basal rate that was seen in one half hour of the day, counted from midnight, first given at [at]. */
internal class HalfHour<T>(val index: Int, val at: WallTime, val before: Double?, val after: Double?, val of: T)

/**
 * Puts together the half hours that are one change: side by side, over midnight too, from and to the same rates, and each first
 * given within a day of the next. Each comes with its part of the day, which is null for the whole day.
 */
internal fun <T> asOneChange(halfHours: List<HalfHour<T>>): List<Pair<List<T>, DayPart?>> {
    val ordered = halfHours.sortedWith(compareBy({ it.at }, { it.index }))
    val byIndex = ordered.groupBy { it.index }
    val next = HashMap<HalfHour<T>, HalfHour<T>>()
    val follows = HashSet<HalfHour<T>>()
    for (one in ordered) {
        fun apart(other: HalfHour<T>) = (other.at - one.at).absoluteValue
        byIndex[(one.index + 1) % 48].orEmpty().filter { it !in follows && it.before == one.before && it.after == one.after && apart(it) <= 1.days }
            .minByOrNull(::apart)?.let { next[one] = it; follows += it }
    }
    val seen = HashSet<HalfHour<T>>()
    fun from(first: HalfHour<T>) = generateSequence(first) { next[it] }.takeWhile(seen::add).toList()
    val runs = ordered.filter { it !in follows }.map(::from) +
        // What is left goes round the whole day. It reads from midnight.
        ordered.filter { it in follows }.mapNotNull { one ->
            if (one in seen) null else from(one).let { ring -> ring.indices.minBy { ring[it].index }.let { ring.drop(it) + ring.take(it) } }
        }
    return runs.map { run -> run.map { it.of } to if (run.size >= 48) null else DayPart(run.first().index * 30, (run.last().index + 1) * 30 % 1440) }
}
