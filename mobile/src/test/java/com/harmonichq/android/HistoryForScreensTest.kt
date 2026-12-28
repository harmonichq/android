package com.harmonichq.android

import android.os.Looper
import androidx.lifecycle.LiveData
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import com.jwoglom.controlx2.util.HistoryLogFetcher
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BGHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.CartridgeFilledHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.LocalDateTime
import java.util.Collections

/** What reading the pump's history costs the phone (#403): the queries that one reading's records cause. Every record is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class HistoryForScreensTest {
    private val sid = 164
    private val queries: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), HistoryLogDatabase::class.java)
        .setQueryCallback({ sql, _ -> queries += sql.replace(Regex("\\s+"), " ").trim() }, Runnable::run).build()
    private val repo = HistoryLogRepo(db.historyLogDao())
    private val onScreen = MutableStateFlow(false)
    private val main = shadowOf(Looper.getMainLooper())

    /** The pump's history up to [LAST]: a cartridge fill, and a basal record in every eleven. */
    private fun history() = runBlocking {
        (1..LAST).forEach { store(it, if (it == 100L) CARTRIDGE else if (it % 11 == 0L) BASAL else OTHER) }
    }

    @Suppress("DEPRECATION")
    private suspend fun store(seq: Long, type: Int) = repo.insert(HistoryLogItem(seq, sid, type, ByteArray(26), seq * 26, LocalDateTime.now()))

    @After
    fun close() = db.close()

    private fun watched(types: List<Class<out HistoryLog>>, count: Int): LiveData<List<HistoryLogItem>> =
        latestRecords(repo, sid, types, count, onScreen).also { it.observeForever {} }

    private fun LiveData<List<HistoryLogItem>>.newest() = value?.firstOrNull()?.seqId

    /** Lets what is under way finish; the clock of the main thread stands still meanwhile. */
    private fun settle() = repeat(20) { main.idle(); Thread.sleep(10) }

    private fun until(what: String, met: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!met() && System.nanoTime() < end) { main.idle(); Thread.sleep(2) }
        assertTrue(what, met())
    }

    private fun screenQueries() = queries.filter { it.contains("ORDER BY seqId DESC LIMIT") }.groupingBy { it }.eachCount().values.toList()

    /** One fetch of the [READING] records the pump wrote since [LAST], which come some milliseconds apart, as over Bluetooth. */
    private fun fetch() {
        lateinit var fetcher: HistoryLogFetcher
        fetcher = HistoryLogFetcher(
            repo, sid,
            commandSender = { start, count ->
                ((start - count + 1)..start).forEach { fetcher.onStreamResponse(BGHistoryLog(it * 26, it, 120, 0, 0, 0f, 110, 50, 0, 0, 0)); Thread.sleep(30) }
            },
            requestDelayMs = 0, pollIntervalMs = 10,
        )
        val scope = CoroutineScope(Dispatchers.Default + Job())
        runBlocking(Dispatchers.IO) { fetcher.onStatusResponse(HistoryLogStatusResponse(LAST + READING, 1, LAST + READING), scope) }
        until("the fetch ended") { scope.coroutineContext[Job]!!.children.none { it.isActive } }
        settle()
    }

    @Test
    fun awayOneReadingsRecordsAreReadOnceForEachOfTheTwo() {
        history()
        val now = watched(ControlX2Now.HISTORY, ControlX2Now.HISTORY_ITEMS)
        val cartridge = watched(listOf(CartridgeFilledHistoryLog::class.java), 1)
        until("both were read") { now.value != null && cartridge.value != null }
        settle()
        queries.clear()

        fetch()
        main.idleFor(Duration.ofMinutes(5))
        settle()

        assertEquals(listOf(1, 1), screenQueries())
        assertEquals(100L, cartridge.newest())
    }

    @Test
    fun awayRecordsStoredMinutesApartAreReadAfterFiveMinutes() {
        history()
        val now = watched(ControlX2Now.HISTORY, ControlX2Now.HISTORY_ITEMS)
        until("it was read") { now.newest() == LAST }
        settle()
        queries.clear()

        for (minute in 1L..4) {
            runBlocking { store(LAST + minute, BASAL) }
            settle()
            main.idleFor(Duration.ofMinutes(1))
            settle()
            assertEquals("after $minute min", emptyList<Int>(), screenQueries())
        }
        main.idleFor(Duration.ofMinutes(1))

        until("all are there") { now.newest() == LAST + 4 }
        settle()
        assertEquals(listOf(1), screenQueries())
    }

    @Test
    fun awayARecordIsThereOnceTheWaitIsOver() {
        history()
        val now = watched(ControlX2Now.HISTORY, ControlX2Now.HISTORY_ITEMS)
        until("it was read") { now.newest() == LAST }
        settle()

        runBlocking { store(LAST + 1, BASAL); store(LAST + 2, BASAL) }
        settle()
        assertEquals(LAST, now.newest())
        main.idleFor(Duration.ofMinutes(5))

        until("both are there") { now.newest() == LAST + 2 }
    }

    @Test
    fun onScreenARecordIsThereAtOnce() {
        history()
        onScreen.value = true
        val now = watched(ControlX2Now.HISTORY, ControlX2Now.HISTORY_ITEMS)
        until("it was read") { now.newest() == LAST }
        settle()

        for (seq in LAST + 1..LAST + 3) {
            runBlocking { store(seq, BASAL) }
            until("record $seq is there") { now.newest() == seq }
        }
    }

    @Test
    fun backOnScreenEveryRecordIsThereAtOnce() {
        history()
        val now = watched(ControlX2Now.HISTORY, ControlX2Now.HISTORY_ITEMS)
        until("it was read") { now.newest() == LAST }
        settle()
        runBlocking { store(LAST + 1, BASAL) }
        settle()
        assertEquals("the wait is not over", LAST, now.newest())

        onScreen.value = true

        until("it is there") { now.newest() == LAST + 1 }
    }

    @Test
    fun aFetchDoesNotCountTheWholeHistory() {
        history()
        queries.clear()

        fetch()

        assertEquals(emptyList<String>(), queries.filter { it.contains("COUNT(") && !it.contains("seqId >= ?") })
        assertEquals((1..LAST + READING).toList(), runBlocking(Dispatchers.IO) { repo.getAllIds(sid, 1, Long.MAX_VALUE) })
    }

    private companion object {
        /** A multiple of eleven, so the newest is a basal record. */
        const val LAST = 1100L
        const val READING = 11L
        const val CARTRIDGE = 33
        const val BASAL = 279
        const val OTHER = 500
    }
}
