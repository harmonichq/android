package com.harmonichq.data

import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import java.time.ZoneId

/**
 * Pump history from ControlX2's history log into Harmonic's store. Each pass writes every record
 * ControlX2 stored since the pass before, whatever its pump time: after a disconnect ControlX2's
 * fetcher stores the newest records first and the older ones after them (#57).
 *
 * A pass writes a week at a time, each week with the day before it, so no delivery's length is cut
 * at a week's edge. The engine makes a bolus anew from its completion each time that is written, and
 * without its requests the bolus loses its carbs and settings (#170). So the bolus requests of one
 * day more go with each write; a request whose completion is not in the write changes nothing.
 */
internal class PumpHistorySync(
    private val log: Log,
    private val write: (List<HistoryLogItem>) -> Unit,
) {
    /** ControlX2's history log, for the record types the store keeps. */
    interface Log {
        /** Records ControlX2 stored after [addedAfterMs] (epoch milliseconds). */
        suspend fun addedAfter(addedAfterMs: Long): List<HistoryLogItem>

        /** Records with a pump time at or after [pumpTimeSec]. */
        suspend fun since(pumpTimeSec: Long): List<HistoryLogItem>
    }

    /** Writes what ControlX2 stored after [addedThroughMs]; returns the mark for the next pass. */
    suspend fun pass(addedThroughMs: Long): Long {
        // A record stored a moment before the last pass's newest can be committed after that pass
        // read the log; it comes in with the next new one.
        val added = log.addedAfter(addedThroughMs - LATE_COMMIT_MS)
        val through = added.maxOfOrNull { added(it) } ?: return addedThroughMs
        if (through <= addedThroughMs) return addedThroughMs
        var start = added.minOf { it.pumpTimeSec }
        val items = log.since(start - OVERLAP_SEC - REQUESTS_SEC).sortedBy { it.pumpTimeSec }
        val last = items.last().pumpTimeSec
        while (start <= last) {
            val end = start + WINDOW_SEC
            val from = start - OVERLAP_SEC
            val requestsFrom = from - REQUESTS_SEC
            write(items.filter {
                it.pumpTimeSec < end &&
                    (it.pumpTimeSec >= from || it.pumpTimeSec >= requestsFrom && it.typeId in PumpEvents.BOLUS_REQUEST_TYPE_IDS)
            })
            start = end
        }
        return through
    }

    private fun added(item: HistoryLogItem) = item.addedTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    companion object {
        /** Pump history re-read before the first new record. */
        const val OVERLAP_SEC = 24 * 60 * 60L
        /** Bolus requests written from before that, so every bolus in it finds its own. */
        private const val REQUESTS_SEC = 24 * 60 * 60L
        /** Pump history is written a week at a time. */
        const val WINDOW_SEC = 7 * 24 * 60 * 60L
        private const val LATE_COMMIT_MS = 60_000L
    }
}
