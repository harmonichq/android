package com.harmonichq.analysis.changes

import com.harmonichq.analysis.rows.DayPart
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Snapshot
import com.harmonichq.analysis.rows.WallTime
import kotlin.time.Duration.Companion.days

/** Changes this close are taken as one. */
internal val AT_ONCE = 1.days

/** A setting that is put back within this time was only tried. */
internal val TRIED = DAYS_TO_JUDGE.days

/** A change that the history shows, whether it is saved or not. The first ones are as in [Trial]. */
internal data class SeenChange(
    val parameter: Parameter?,
    val slot: Int?,
    val block: DayPart?,
    val segments: List<Int>?,
    val at: WallTime,
    val before: Double?,
    val after: Double?,
    /** Where the pump's settings show it: the reading of them before, and the part of the day that moved. */
    val onPump: OnPump? = null,
    /** Where only what was given shows it: the first record of that day, by which older versions of the app dated it. */
    val firstThatDay: WallTime? = null,
    /** Of a basal rate that only what was given shows: the change in each half hour. */
    val halfHours: List<SeenChange> = emptyList(),
) {
    class OnPump(val readBefore: WallTime, val part: DayPart)

    /** Its name in the history. */
    val id: String get() {
        val slot = slot?.let { clock(it).replace(':', '-') } ?: "all"
        val end = block?.takeIf { parameter == Parameter.CARB_RATIO }?.let { "-${it.end}" }.orEmpty()
        return "${parameter?.key ?: WHOLE_PROFILE}-$slot-${"$at".filter(Char::isDigit)}$end"
    }
}

/** Every change of settings in the [history] that was not put back, under the times that those of them in [saved] have there. */
internal fun seenChanges(history: History, saved: List<Trial>): List<SeenChange> {
    val pump = pumpChanges(history.snapshots)
    val onPump = pump.filterIndexed { i, change -> !(i > 0 && putsBack(pump[i - 1], change)) && !(i < pump.lastIndex && putsBack(change, pump[i + 1])) }
        .flatMap { seenOnPump(it, history.snapshots) }
    val given = atOnce(byPart(given(history).filterNot { one -> onPump.any { it.shows(one) } }))
    val changedOnPump = pump.map { it.at }.toSet()
    val savedAs = savedAs(given, saved, history.snapshots, changedOnPump)
    return onPump.filterNot { savedFromGiven(it, saved, changedOnPump) } + given.map { one -> savedAs[one]?.let { one.copy(at = it.changedAt, slot = it.slot) } ?: one }
}

/** Whether [next] moved back just what [change] moved, soon after it. */
internal fun putsBack(change: PumpChange, next: PumpChange): Boolean =
    change.moved.isNotEmpty() && next.at - change.at <= TRIED && next.moved == change.moved.mapValues { (_, moved) -> moved.map { Moved(it.part, it.after, it.before) } }

private fun seenOnPump(change: PumpChange, snapshots: List<Snapshot>): List<SeenChange> {
    val whole = DayPart(0, 1440)
    val (parameter, moved) = change.moved.entries.singleOrNull()
        ?: return listOf(SeenChange(null, null, null, null, change.at, null, null, SeenChange.OnPump(change.readBefore, whole)))
    return moved.map { (part, before, after) ->
        val block = part.takeIf { it != whole && (parameter == Parameter.CARB_RATIO || parameter == Parameter.BASAL_RATE) }
        val segments = if (block == null || parameter != Parameter.CARB_RATIO) null
        else (snapshots.first { it.capturedAt == change.at }.schedule(parameter).map { it.start }.filter { it in block } + block.start).distinct().sorted()
        SeenChange(parameter, part.start.takeIf { part != whole }, block, segments, change.at, before, after, SeenChange.OnPump(change.readBefore, part))
    }
}

/** Each change in what was given: the settings on each bolus, and the basal rate in each half hour. */
private fun given(history: History): List<SeenChange> {
    fun of(parameter: Parameter, slot: Int?): List<SeenChange> {
        val held = history.given(parameter, slot ?: 0)
        return (1..held.lastIndex).filter { !held.putBack(it) && !(it < held.lastIndex && held.putBack(it + 1)) }
            .map { SeenChange(parameter, slot, null, null, held[it].start, held[it - 1].value, held[it].value, firstThatDay = held[it].firstThatDay) }
    }
    return listOf(Parameter.CORRECTION_FACTOR, Parameter.CARB_RATIO, Parameter.TARGET).flatMap { of(it, null) } + (0 until 1440 step 30).flatMap { of(Parameter.BASAL_RATE, it) }
}

/** Whether this change on the pump is what [given] shows. It was made after the reading of the settings before, so what was given can show it first. */
private fun SeenChange.shows(given: SeenChange): Boolean =
    parameter == null && (at - given.at).absoluteValue <= AT_ONCE ||
        parameter == given.parameter && onPump!!.readBefore < given.at && before == given.before && after == given.after && (given.slot == null || given.slot in onPump.part)

private fun byPart(given: List<SeenChange>): List<SeenChange> {
    val (basal, other) = given.partition { it.parameter == Parameter.BASAL_RATE }
    return other + asOneChange(basal.map { HalfHour(it.slot!! / 30, it.at, it.before, it.after, it) })
        .map { (halfHours, part) -> halfHours.first().let { it.copy(slot = it.slot.takeIf { part != null }, block = part, halfHours = halfHours) } }
}

/** Several settings that changed at once are one change of the profile. */
private fun atOnce(given: List<SeenChange>): List<SeenChange> = buildList {
    val done = HashSet<SeenChange>()
    for (one in given) {
        if (one in done) continue
        val near = given.filter { (it.at - one.at).absoluteValue <= AT_ONCE }
        if (near.distinctBy { it.parameter }.size > 1) {
            done += near
            add(SeenChange(null, null, null, null, near.maxOf { it.at }, null, null, firstThatDay = near.maxOf { it.firstThatDay!! }))
        } else add(one)
    }
}

/** Whether a change on the pump is already [saved] by the time that it was first given, from before the settings were read. */
private fun savedFromGiven(change: SeenChange, saved: List<Trial>, changedOnPump: Set<WallTime>): Boolean =
    saved.none { it.changedAt == change.at && it.parameter == change.parameter } && saved.any {
        it.changedAt !in changedOnPump && it.parameter == change.parameter && it.changedAt > change.onPump!!.readBefore && it.changedAt <= change.at + AT_ONCE &&
            (it.parameter == null || it.before == change.before && it.after == change.after && (it.slot == null || it.slot in change.onPump.part))
    }

/** Which of [saved] each of the changes [given] is, where an older version of the app saved it by the first record of the day or by the half hour. */
private fun savedAs(given: List<SeenChange>, saved: List<Trial>, snapshots: List<Snapshot>, changedOnPump: Set<WallTime>): Map<SeenChange, Trial> = buildMap {
    val sorted = given.sortedBy { it.at }
    for (trial in saved) {
        if (trial.changedAt in changedOnPump) continue
        sorted.firstOrNull {
            it.parameter == trial.parameter && it.slot == trial.slot && it.block == trial.block && trial.isOfDay(it.firstThatDay, it.before, it.after)
        }?.let { putIfAbsent(it, trial) }
    }
    val shown = oneEach(saved, snapshots).filter { it.ofHalfHours }.flatMap { of -> of.ids.map { it to of.trial } }.toMap()
    for (one in sorted) {
        if (one in this) continue
        saved.firstOrNull { trial ->
            trial.id in shown && one.halfHours.any {
                it.slot == trial.slot && it.before == trial.before && it.after == trial.after && (trial.changedAt == it.at || trial.changedAt == it.firstThatDay)
            }
        }?.let { put(one, shown.getValue(it.id)) }
    }
}

/** A [minute] of the day as it is saved: "06:30". */
internal fun clock(minute: Int): String = "${minute / 60}".padStart(2, '0') + ":" + "${minute % 60}".padStart(2, '0')
