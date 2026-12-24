package com.jwoglom.controlx2.util

import com.jwoglom.controlx2.db.historylog.HistoryLogDummyDao
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BGHistoryLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDateTime
import java.util.Collections

/**
 * Gaps in ControlX2's history log after the pump was away (#57): a made-up pump that answers each
 * history request at once, and the log in memory.
 */
@RunWith(RobolectricTestRunner::class)
class HistoryLogFetcherGapTest {
    private val sid = 164
    private val data: MutableList<HistoryLogItem> = Collections.synchronizedList(mutableListOf())
    private val repo = HistoryLogRepo(HistoryLogDummyDao(data))

    private fun store(seqs: LongRange) = seqs.forEach {
        data += HistoryLogItem(seqId = it, pumpSid = sid, typeId = 16, cargo = ByteArray(26),
            pumpTimeSec = it * 300, pumpTime = LocalDateTime.now())
    }

    private fun stored(range: LongRange) = repo.getAllIds(sid, range.first, range.last).toSet()

    /** The pump holds [first]..[last]; returns when the fetcher is done. */
    private fun connect(first: Long, last: Long) = runBlocking {
        lateinit var fetcher: HistoryLogFetcher
        fetcher = HistoryLogFetcher(
            historyLogRepo = repo,
            pumpSid = sid,
            // A history request returns `count` records ending at `start`.
            commandSender = { start, count ->
                ((start - count + 1)..start).forEach {
                    fetcher.onStreamResponse(BGHistoryLog(it * 300, it, 120, 0, 0, 0f, 110, 50, 0, 0, 0))
                }
            },
            requestDelayMs = 0,
            pollIntervalMs = 1,
            fetchGroupTimeoutMs = 1000,
        )
        val scope = CoroutineScope(Dispatchers.Default + Job())
        fetcher.onStatusResponse(HistoryLogStatusResponse(last - first + 1, first, last), scope)
        withTimeout(60_000) { scope.coroutineContext[Job]!!.children.forEach { it.join() } }
    }

    @Test
    fun twoDaysAwayFetchesEveryRecordSinceTheNewestStored() {
        // 6,000 records is under two days of Connor's pump (about 3,400 a day); before #57 only the
        // newest InitialHistoryLogCount (5,000) were fetched.
        store(1L..1000L)
        connect(first = 1, last = 7000)
        assertEquals((1L..7000L).toSet(), stored(1L..7000L))
    }

    @Test
    fun aHoleBelowTheNewestRecordIsFetched() {
        // A fetch cut off midway: it fetches newest first, so the hole sits below the newest record.
        store(1L..9000L)
        store(9201L..10000L)
        connect(first = 1, last = 10000)
        assertEquals((1L..10000L).toSet(), stored(1L..10000L))
    }
}
