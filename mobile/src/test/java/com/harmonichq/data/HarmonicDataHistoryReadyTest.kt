package com.harmonichq.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.history.BadHistory
import com.harmonichq.history.BadHistory.Companion.SID
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import com.jwoglom.controlx2.util.HistoryLogFetcher
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BGHistoryLog
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * When the suggestions may be worked out from the pump's history ([HarmonicData.pumpHistoryReady], #179), over the
 * real history file, fetch, sync and store. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class HarmonicDataHistoryReadyTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val bad = BadHistory(context)
    private val db get() = HistoryLogDatabase.getDatabase(context)
    private val repo get() = HistoryLogRepo(db.historyLogDao())
    private var asks = 0

    /** Records the pump does not send, or that come too late. */
    private var lost = emptySet<Long>()

    private var secondsApart = 300L

    /** The first record after the pump's clock was set 12 hours ahead. */
    private var setAheadAt = Long.MAX_VALUE
    private fun timeOf(seqId: Long) = 596_966_400L + secondsApart * seqId + if (seqId >= setAheadAt) 12 * 60 * 60 else 0

    @Before
    fun setUp() {
        mockk<Runnable>() // before the first database: mockk could not attach to this JVM after one
        BadHistory.newProcess()
        HarmonicData.storeFile(context).parentFile!!.listFiles()!!.forEach { it.delete() }
        store(1..10)
        fetch(10)
    }

    @After
    fun tearDown() {
        HarmonicData.stop()
        BadHistory.newProcess()
        context.getSharedPreferences("harmonic-data", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun store(seqs: IntRange) = runBlocking { seqs.forEach { repo.insert(record(it.toLong(), 279, timeOf(it.toLong()))) } }

    /** A record as the pump sends it, with zeros for all it says. */
    private fun record(seq: Long, type: Int, time: Long): HistoryLogItem {
        val b = ByteArray(26)
        fun put(at: Int, value: Long, n: Int) = repeat(n) { b[at + it] = (value shr (8 * it)).toByte() }
        put(0, type.toLong(), 2); put(2, time, 4); put(6, seq, 4)
        return HistoryLogItem(seq, SID, type, b, time, LocalDateTime.now())
    }

    private fun <T> open(work: (SQLiteDatabase) -> T): T = SQLiteDatabase.openDatabase(HarmonicData.storeFile(context).path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING).use(work)
    private fun sql(sql: String) = open { it.execSQL(sql) }
    private fun one(sql: String): String? = open { db -> db.rawQuery(sql, null).use { c -> if (c.moveToNext()) c.getString(0) else null } }

    /** One pass of the sync, to the end of its pump history part. */
    private fun sync() {
        val done = CompletableDeferred<Unit>()
        HarmonicData.start(context, repo, readSettings = { done.complete(Unit); error("no settings") }) { SID }
        runBlocking { withTimeout(10_000) { done.await() } }
    }

    /** The pump, holding records 1 to [last], says so, and is asked for what history lacks. */
    private fun fetch(last: Long) = runBlocking(Dispatchers.Default) {
        asks = 0
        lateinit var fetcher: HistoryLogFetcher
        fetcher = HistoryLogFetcher(
            historyLogRepo = repo,
            pumpSid = SID,
            commandSender = { start, count ->
                asks++
                ((start - count + 1)..start).minus(lost).forEach {
                    runCatching { fetcher.onStreamResponse(BGHistoryLog(timeOf(it), it, 120, 0, 0, 0f, 110, 50, 0, 0, 0)) }
                }
            },
            requestDelayMs = 0, pollIntervalMs = 1, fetchGroupTimeoutMs = 50,
        )
        val scope = CoroutineScope(Dispatchers.Default + Job())
        fetcher.onStatusResponse(HistoryLogStatusResponse(last, 1, last), scope)
        withTimeout(60_000) { scope.coroutineContext[Job]!!.children.forEach { it.join() } }
    }

    @Test
    fun afterAFullDiskAndARestartItWaitsForTheMissingRecordsAndASyncAfterThem() {
        sync()
        assertTrue(HarmonicData.pumpHistoryReady)
        bad.diskFull(db, true)
        fetch(960)
        assertFalse(HarmonicData.pumpHistoryReady)

        HarmonicData.stop()
        BadHistory.newProcess()
        sync()
        assertFalse("the records since are not there", HarmonicData.pumpHistoryReady)
        fetch(960)
        assertFalse("they are not in the engine's store", HarmonicData.pumpHistoryReady)
        sync()
        assertTrue(HarmonicData.pumpHistoryReady)
    }

    /** A full disk and a restart, then a fetch that never gets [seqId] of the pump's [last] records. */
    private fun neverGetting(seqId: Long, last: Long = 960) {
        bad.diskFull(db, true)
        fetch(960)
        HarmonicData.stop()
        BadHistory.newProcess()
        lost = setOf(seqId)
        repeat(3) { fetch(last) }
        sync()
    }

    /** It may be a bolus that still acts. */
    @Test
    fun aMissingRecordOfTheLastTwelveHoursIsNeverGivenUp() {
        secondsApart = 10
        neverGetting(1000, last = 4000)
        assertFalse(HarmonicData.pumpHistoryReady)
        lost = emptySet()
        fetch(4000)
        sync()
        assertTrue("once it comes", HarmonicData.pumpHistoryReady)
    }

    /** As on a flight east: the newest record then reads 12 hours after the one above the gap. */
    @Test
    fun settingThePumpsClockAheadDoesNotMakeARecentGapOld() {
        setAheadAt = 998
        neverGetting(995, last = 1000)
        assertFalse(HarmonicData.pumpHistoryReady)
    }

    @Test
    fun theNewestRecordMissingIsNeverGivenUp() {
        neverGetting(1000, last = 1000) // the full disk still had room for record 960
        assertFalse(HarmonicData.pumpHistoryReady)
    }

    @Test
    fun anOlderMissingRecordIsGivenUpAfterThreeFetches() {
        neverGetting(1000, last = 4000)
        assertTrue(HarmonicData.pumpHistoryReady)
    }

    /** As after an update from a version that did not say whether history was whole. */
    @Test
    fun historyNoFetchHasFinishedIsNotReady() {
        BadHistory.newProcess()
        java.io.File(bad.file.path + ".whole").delete()
        sync()
        assertFalse(HarmonicData.pumpHistoryReady)
        fetch(10)
        sync()
        assertTrue(HarmonicData.pumpHistoryReady)
    }

    /** Hours of records, each of which would be asked for and thrown away. */
    @Test
    fun aFullDiskEndsTheFetchUntilThePumpsNextStatus() {
        bad.diskFull(db, true)
        repeat(2) {
            fetch(960)
            assertTrue("$asks requests", asks in 1..5)
        }
        bad.diskFull(db, false)
        fetch(960)
        assertEquals(960L, runBlocking { repo.getCount(SID).first() })
    }

    @Test
    fun itStaysReadyWhileALaterSyncRunsAndNotOnceOneFails() {
        val fiveMinutes = CompletableDeferred<Unit>()
        var passes = 0
        mockkStatic("kotlinx.coroutines.DelayKt")
        try {
            coEvery { delay(300_000L) } coAnswers { if (++passes == 1) fiveMinutes.await() else awaitCancellation() }
            sync()
            assertTrue(HarmonicData.pumpHistoryReady)

            store(11..12)
            // Another holds the store, so the sync's write waits for it, and fails after some seconds.
            open { db ->
                db.beginTransactionNonExclusive()
                fiveMinutes.complete(Unit)
                Thread.sleep(500)
                assertTrue("while the next sync runs", HarmonicData.pumpHistoryReady)
                val until = System.currentTimeMillis() + 30_000
                while (HarmonicData.pumpHistoryReady && System.currentTimeMillis() < until) Thread.sleep(10)
                assertFalse("once it failed", HarmonicData.pumpHistoryReady)
                db.endTransaction()
            }
        } finally {
            unmockkStatic("kotlinx.coroutines.DelayKt")
        }
    }

    /** A bolus and its three requests, as records 11 to 14, then the sync that stores it. */
    private fun aBolus() {
        runBlocking { listOf(64, 65, 66, 20).forEachIndexed { i, type -> repo.insert(record(11L + i, type, timeOf(11L + i))) } }
        sync()
        assertEquals("0", one("select food_insulin from bolus_events where seq_num = 14"))
    }

    /** As #170 left it. Nothing the pump sent since is about it, so only the repair can bring it back. */
    private fun loseItsRequests() = sql("update bolus_events set food_insulin = null, pump_iob = null, bolus_options = null where seq_num = 14")
    private fun hasItsRequests() = one("select food_insulin from bolus_events where seq_num = 14") != null
    private fun changesFail(fail: Boolean) = sql(if (fail) "create trigger failing before update on bolus_events begin select raise(abort, 'made-up failure'); end" else "drop trigger failing")

    /** Issue #170: boluses that lost their carbs get them back once, when all of the pump's history could be read. */
    @Test
    fun bolusesAreRepairedOnceAndOnlyFromWholeHistory() {
        BadHistory.newProcess()
        java.io.File(bad.file.path + ".whole").delete()
        aBolus()
        loseItsRequests()
        sync()
        assertFalse("history is not whole", hasItsRequests())

        fetch(14)
        changesFail(true)
        sync()
        assertFalse(hasItsRequests())
        changesFail(false)
        sync()
        assertTrue("tried again after it failed", hasItsRequests())
        loseItsRequests()
        sync()
        assertFalse("done once", hasItsRequests())
    }

    /** Issue #323: boluses stored without settings get the profile's once, after the repair, those that came from the website too. */
    @Test
    fun pastBolusesGetTheirSettingsOnceAfterTheRepair() {
        BadHistory.newProcess()
        java.io.File(bad.file.path + ".whole").delete()
        aBolus()
        loseItsRequests()
        // One of which the phone has no events, between two captures of the same profile.
        sql("insert into bolus_events (seq_num, t, description, insulin, carbs, bolus_options) values (1, '2026-01-02 12:00:00', 'made up', 1.0, 10.0, 0)")
        for (day in 1..3 step 2) sql("insert into profile_settings (captured_at, idp, active_idp, name, segments_json) values ('2026-01-0$day 12:00:00', 1, 1, 'made up', '[[0, 0.8, 50, 10.0, 110]]')")
        fun settings() = one("select isf from bolus_events where seq_num = 1")
        fetch(14)
        changesFail(true)
        sync()
        assertEquals("the repair is not done", null, settings())
        changesFail(false)
        sql("create trigger unfilled before update of isf on bolus_events when new.seq_num = 1 begin select raise(abort, 'made-up failure'); end")
        sync()
        assertTrue(hasItsRequests())
        assertEquals(null, settings())
        sql("drop trigger unfilled")
        sync()
        assertEquals("started over after it failed", "50", settings()?.removeSuffix(".0"))
        sql("delete from filled_settings")
        sql("update bolus_events set isf = null, target_bg = null, carb_ratio = null where seq_num = 1")
        sync()
        assertEquals("done once", null, settings())
    }
}
