package com.harmonichq.data

import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Made-up pump records: ControlX2's history log as a list, each record with the pump time it
 * happened and the time ControlX2 stored it.
 */
class PumpHistorySyncTest {
    private val stored = mutableListOf<HistoryLogItem>()
    private val written = mutableListOf<List<Long>>()
    private val sync = PumpHistorySync(
        object : PumpHistorySync.Log {
            override suspend fun addedAfter(addedAfterMs: Long) = stored.filter { ms(it.addedTime) > addedAfterMs }
            override suspend fun since(pumpTimeSec: Long) = stored.filter { it.pumpTimeSec >= pumpTimeSec }
        },
    ) { window -> written += window.map { it.seqId } }

    private val day = 24 * 60 * 60L
    private val start = 600_000_000L
    private val at = LocalDateTime.of(2026, 12, 17, 9, 0)

    private fun ms(t: LocalDateTime) = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** ControlX2 stores records [seqs], five minutes apart from [startSec] on, at [addedAt]. */
    private fun store(seqs: LongRange, startSec: Long, addedAt: LocalDateTime) {
        seqs.forEachIndexed { i, seq ->
            stored += HistoryLogItem(seqId = seq, pumpSid = 1, typeId = 279, cargo = ByteArray(26),
                pumpTimeSec = startSec + i * 300L, pumpTime = at, addedTime = addedAt)
        }
    }

    @Test
    fun recordsStoredAfterAnOutageAreWrittenThoughNewerOnesCameFirst() = runBlocking {
        store(1L..288L, start, at)
        var mark = sync.pass(0)
        // Three days away from the pump. On reconnect the fetcher stores the newest day first,
        // a pass runs, then it stores the two days before it.
        store(1153L..1440L, start + 4 * day, at.plusDays(4))
        mark = sync.pass(mark)
        store(289L..1152L, start + day, at.plusDays(4).plusMinutes(2))
        written.clear()
        sync.pass(mark)

        val seqs = written.flatten().toSet()
        assertTrue("every record from the outage is written", (289L..1152L).all { it in seqs })
    }

    @Test
    fun aPassWithNothingNewWritesNothing() = runBlocking {
        store(1L..288L, start, at)
        val mark = sync.pass(0)
        written.clear()
        assertEquals(mark, sync.pass(mark))
        assertEquals(emptyList<List<Long>>(), written)
    }

    @Test
    fun aLongBackfillIsWrittenAWeekAtATimeEachWithTheDayBefore() = runBlocking {
        store(1L..(20 * 288L), start, at)
        sync.pass(0)
        assertEquals(3, written.size)
        // The second week starts a day early: its first records are the end of the first week's.
        assertEquals(7 * 288L - 288 + 1, written[1].first())
        assertEquals((1L..(20 * 288L)).toSet(), written.flatten().toSet())
    }

    /** One bolus: the pump's three request records at [startSec], its start, and its completion [minutes] later. */
    private fun storeBolus(firstSeq: Long, startSec: Long, minutes: Long, addedAt: LocalDateTime) {
        listOf(64, 65, 66, 55, 20).forEachIndexed { i, type ->
            val time = if (type == 20) startSec + minutes * 60 else startSec
            stored += HistoryLogItem(seqId = firstSeq + i, pumpSid = 1, typeId = type, cargo = ByteArray(26),
                pumpTimeSec = time, pumpTime = at, addedTime = addedAt)
        }
    }

    /** Every write with bolus completion [seq] in it has its three requests and its start too: it is stored from those alone. */
    private fun assertNeverWrittenWithoutItsRequests(seq: Long) {
        val writes = written.filter { seq in it }
        assertTrue("the bolus is written", writes.isNotEmpty())
        writes.forEach { assertTrue("written with its requests", it.containsAll(listOf(seq - 4, seq - 3, seq - 2, seq - 1))) }
    }

    /** Issue #170: a day later, the edge of the day written again falls between a bolus's request and its completion. */
    @Test
    fun aBolusKeepsItsRequestsWhenTheNextDaysPassesReachIt() = runBlocking {
        storeBolus(1, start, minutes = 7, addedAt = at)
        var mark = sync.pass(0)
        // A new record every five minutes, each with its own pass, from 20 minutes before the bolus is a day old.
        for (i in 0L..8L) {
            val minute = i * 5 - 18
            store((10 + i)..(10 + i), start + day + minute * 60, at.plusDays(1).plusMinutes(minute))
            mark = sync.pass(mark)
        }
        assertNeverWrittenWithoutItsRequests(5)
        assertTrue("the bolus is not written again for good", 5L !in written.last())
    }

    @Test
    fun aBolusAcrossAWeeksEdgeInALongBackfillKeepsItsRequests() = runBlocking {
        store(1L..(8 * 288L), start, at)
        // The second week is written from six days in.
        storeBolus(10_001, start + 6 * day - 120, minutes = 5, addedAt = at)
        sync.pass(0)
        assertEquals(2, written.count { 10_005L in it })
        assertNeverWrittenWithoutItsRequests(10_005)
    }
}
