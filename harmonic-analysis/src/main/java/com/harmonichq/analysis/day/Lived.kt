package com.harmonichq.analysis.day

import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rows.onePerSlot
import com.harmonichq.analysis.rules.Span
import kotlin.time.Duration.Companion.seconds

/**
 * A stretch of a day through which the phone's clock ran on. [span] is by that clock, and [offset] is its seconds ahead
 * of UTC. [before] and [after] are the minutes that the clock moved at either end, null where it did not.
 */
internal class Stretch(val span: Span, val offset: Long, val before: Long?, val after: Long?)

/** Where an event of the day goes: the time by the clock, and which of the day's stretches it is in. */
internal class Place(val t: WallTime, val stretch: Int)

/**
 * A day on which the phone's clock changed, in the order it was lived ([ADR 181](docs/adr/adr-181-days-as-lived.md)).
 * The history keeps wall-clock times, which come round twice when the clock goes back; the app's own tables beside it
 * (`lived.py`) keep when each reading and record was, in seconds since 1970. What was stored before those has no moment.
 */
internal class LivedDay private constructor(private val store: Rows, private val day: Span, val stretches: List<Stretch>) {
    private fun Stretch.from() = span.start.seconds - offset
    private fun Stretch.until() = span.end.seconds - offset

    private fun at(moment: Long): Place? = stretches.indexOfFirst { moment >= it.from() && moment < it.until() }.takeIf { it >= 0 }
        ?.let { Place(wall(moment + stretches[it].offset), it) }

    /** Where a time with no moment goes: the first stretch that has it, or that is nearest to it. With [last], the last one. */
    private fun at(t: WallTime, last: Boolean = false) = Place(
        t, stretches.indices.let { if (last) it.reversed() else it }.minBy { i -> maxOf(stretches[i].span.start - t, t - stretches[i].span.end, 0.seconds) }
    )

    /** Where each of [items] goes, which are of [table] in the order of their times. Of rows with one time the first goes to the first of the items. */
    fun <T> places(table: String, items: List<T>, time: (T) -> WallTime): List<Pair<T, Place>> =
        items.zip(places(table, items.map(time))).sortedWith(compareBy({ it.second.stretch }, { it.second.t }))

    private fun places(table: String, times: List<WallTime>): List<Place> {
        val moments = HashMap<String, ArrayDeque<Long?>>()
        store.rows(
            "SELECT r.t, l.moment FROM $table r LEFT JOIN lived_records l ON l.kind = 'pump' AND l.id = r.seq_num " +
                "WHERE r.t >= ? AND r.t < ? ORDER BY r.t, r.rowid", listOf("${day.start}", "${day.end}")
        ).forEach { (t, moment) -> moments.getOrPut(t as String, ::ArrayDeque) += moment as Long? }
        return times.map { moments["$it"]?.removeFirstOrNull()?.let { moment -> at(moment) } ?: at(it) }
    }

    /**
     * Where what was found at each of [times] goes: with the bolus of its minute, of those given at [boluses], or else to
     * the last stretch that has the time, since of two readings at one time the history keeps the later.
     */
    fun foundPlaces(times: List<WallTime>, boluses: List<WallTime>): List<Place> {
        val given = boluses.map { it.minute }.zip(places("bolus_events", boluses)).toMap()
        return times.map { given[it.minute] ?: at(it, last = true) }
    }

    /** Where each entry of the carb log goes, by its number, in the order given. */
    fun carbPlaces(entries: List<Pair<Long, WallTime>>): List<Place> {
        val moments = store.rows("SELECT id, moment FROM lived_records WHERE kind = 'carb'", emptyList()).associate { it[0] to it[1] as Long }
        return entries.map { (id, t) -> moments[id]?.let { at(it) } ?: at(t) }
    }

    /** The day's readings in the order lived: those kept by their moment, and those from before that. */
    fun readings(): List<Pair<CgmReading, Place>> {
        val byMoment = sortedMapOf<Long, Double?>()
        for (stretch in stretches) {
            store.rows("SELECT moment, bg FROM lived_readings WHERE moment >= ? AND moment < ?", listOf("${stretch.from()}", "${stretch.until()}"))
                .forEach { (moment, bg) -> byMoment[moment as Long] = (bg as Number?)?.toDouble() }
        }
        store.rows("SELECT t, bg FROM cgm_readings WHERE t >= ? AND t < ? AND t NOT IN (SELECT t FROM lived_times)", listOf("${day.start}", "${day.end}"))
            .forEach { (t, bg) ->
                val moment = at(WallTime.parse(t as String)).let { it.t.seconds - stretches[it.stretch].offset }
                if (moment !in byMoment) byMoment[moment] = (bg as Number?)?.toDouble()
            }
        // One for each five minutes, by the rule for the history, with a moment in place of the time.
        return onePerSlot(byMoment.map { (moment, bg) -> CgmReading(wall(moment), bg) })
            .mapNotNull { reading -> at(reading.t.seconds)?.let { reading to it } }
    }

    companion object {
        /** Null for a day the clock did not change on. */
        fun of(store: Rows, day: Span): LivedDay? {
            if (store.rows("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'lived_zones'", emptyList()).isEmpty()) return null
            val zones = store.rows("SELECT since, offset FROM lived_zones ORDER BY since", emptyList()).map { (since, offset) -> since as Long to offset as Long }
            val stretches = zones.mapIndexedNotNull { i, (since, offset) ->
                val next = zones.getOrNull(i + 1)
                val start = if (i == 0) day.start else maxOf(wall(since + offset), day.start)
                val end = if (next == null) day.end else minOf(wall(next.first + offset), day.end)
                if (start >= end) null else Stretch(
                    Span(start, end), offset,
                    if (start > day.start) Math.floorDiv(offset - zones[i - 1].second, 60L) else null,
                    if (end < day.end) Math.floorDiv(next!!.second - offset, 60L) else null,
                )
            }
            return if (stretches.any { it.before != null || it.after != null }) LivedDay(store, day, stretches) else null
        }

        private fun wall(seconds: Long) = WallTime(seconds * 1_000_000)
        private val WallTime.seconds: Long get() = micros / 1_000_000
        private val WallTime.minute: Long get() = seconds / 60
    }
}
