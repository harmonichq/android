package com.harmonichq.analysis.rows

import com.harmonichq.analysis.python.round

/**
 * How far back a setting has been what it is now. [start] is its last change that anything shows. With none,
 * [provenFrom] is how far back it is known to have been the same.
 */
data class Epoch(val start: WallTime?, val provenFrom: WallTime?)

/** One day's commonest value of a setting, and the first record of that day. */
private class OfDay(val day: Long, val value: Double, val first: WallTime)

/** When the last run of days at one value began, or null where every day has the same. */
private fun lastChange(days: List<OfDay>): WallTime? =
    days.indexOfLast { it.value != days.last().value }.let { if (it < 0) null else days[it + 1].first }

private fun byDay(records: List<Pair<WallTime, Double>>): List<OfDay> = records.groupBy { it.first.day }.map { (day, of) ->
    // Of two values as common, the higher.
    val counts = of.groupingBy { it.second }.eachCount()
    OfDay(day, counts.entries.maxWith(compareBy({ it.value }, { it.key })).key, of.first().first)
}.sortedBy { it.day }

/**
 * When the programmed basal rate last changed in each part of the day, [slotMinutes] long and counted from midnight.
 * Null for a part where it never did. A part's rate on a day is its commonest: the times of the records move
 * from day to day, so a part that a segment starts in has two rates on every day.
 */
fun basalSlotChanges(basal: List<BasalEvent>, slotMinutes: Int = 30): Map<Int, WallTime?> =
    basal.filter { it.programmed != null }.sortedBy { it.t }.groupBy { it.t.minuteOfDay / slotMinutes }
        .mapValues { (_, records) -> lastChange(byDay(records.map { it.t to round(it.programmed!!, 6) })) }

/** When the programmed basal rate last changed at any time of day. */
fun basalEpoch(basal: List<BasalEvent>, slotMinutes: Int = 30): Epoch = Epoch(basalSlotChanges(basal, slotMinutes).values.filterNotNull().maxOrNull(), null)

/** The active profile's carb ratio, from the pump's settings as they were read from it. */
fun carbRatioEpoch(snapshots: List<Snapshot>): Epoch {
    val sorted = snapshots.sortedBy { it.capturedAt }
    val now = sorted.lastOrNull()?.schedule(Parameter.CARB_RATIO) ?: return Epoch(null, null)
    val other = sorted.indexOfLast { it.schedule(Parameter.CARB_RATIO) != now }
    return if (other < 0) Epoch(null, sorted.first().capturedAt) else Epoch(sorted[other + 1].capturedAt, null)
}

/**
 * The carb ratio, from the one that the pump put on each bolus. These go back further than the settings do.
 * A day's commonest value counts only where the next or last day with a bolus has it too: a day can have only
 * its breakfast, at another time of day's ratio.
 */
fun carbRatioEpochFromBoluses(boluses: List<BolusEvent>): Epoch {
    val days = byDay(boluses.filter { it.carbRatio != null }.sortedBy { it.t }.map { it.t to round(it.carbRatio!!, 6) })
    if (days.isEmpty()) return Epoch(null, null)
    val settled = days.filterIndexed { i, day -> day.value == days.getOrNull(i - 1)?.value || day.value == days.getOrNull(i + 1)?.value }
    if (settled.isEmpty()) return Epoch(null, days.first().first)
    val start = lastChange(settled)
    return Epoch(start, if (start == null) settled.first().first else null)
}

/** What the settings and the boluses say together: the later change, or else the earlier proof. Null proof where the boluses prove it back to [windowStart]. */
fun together(settings: Epoch, boluses: Epoch, windowStart: WallTime): Epoch {
    val start = listOfNotNull(settings.start, boluses.start).maxOrNull()
    if (start != null || boluses.provenFrom != null && boluses.provenFrom <= windowStart) return Epoch(start, null)
    return Epoch(null, listOfNotNull(settings.provenFrom, boluses.provenFrom).minOrNull())
}
