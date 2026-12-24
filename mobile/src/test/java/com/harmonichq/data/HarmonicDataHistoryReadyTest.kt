package com.harmonichq.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.chaquo.python.PyObject
import com.chaquo.python.Python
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * When the suggestions may be worked out from the pump's history ([HarmonicData.pumpHistoryReady], #179), over the
 * real history file, fetch and sync. The engine's Python cannot load here, so a stand-in takes the
 * records. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], instrumentedPackages = ["com.chaquo.python"], shadows = [HarmonicDataHistoryReadyTest.FakePython::class, HarmonicDataHistoryReadyTest.FakePyObject::class])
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
        fails = false
        repairFails = false
        repairs = 0
        fills = emptyList()
        fillFails = false
        holding = null
        store(1..10)
        fetch(10)
    }

    @After
    fun tearDown() {
        holding?.countDown()
        HarmonicData.stop()
        BadHistory.newProcess()
        context.getSharedPreferences("harmonic-data", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun store(seqs: IntRange, type: Int = 279) = runBlocking {
        seqs.forEach { repo.insert(HistoryLogItem(it.toLong(), SID, type, ByteArray(26).also { c -> c[0] = type.toByte(); c[1] = (type shr 8).toByte() }, timeOf(it.toLong()), LocalDateTime.now())) }
    }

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
            fails = true
            val held = CountDownLatch(1).also { holding = it }
            fiveMinutes.complete(Unit)
            assertTrue(reached.await(10, TimeUnit.SECONDS))
            assertTrue("while the next sync runs", HarmonicData.pumpHistoryReady)
            held.countDown()
            val until = System.currentTimeMillis() + 5_000
            while (HarmonicData.pumpHistoryReady && System.currentTimeMillis() < until) Thread.sleep(10)
            assertFalse("once it failed", HarmonicData.pumpHistoryReady)
        } finally {
            unmockkStatic("kotlinx.coroutines.DelayKt")
        }
    }

    /** Issue #170: boluses that lost their carbs get them back once, when all of the pump's history could be read. */
    @Test
    fun bolusesAreRepairedOnceAndOnlyFromWholeHistory() {
        runBlocking {
            listOf(64, 65, 66, 20).forEachIndexed { i, type ->
                val seq = 11L + i
                repo.insert(HistoryLogItem(seq, SID, type, ByteArray(26).also { it[0] = type.toByte() }, timeOf(seq), LocalDateTime.now()))
            }
        }
        BadHistory.newProcess()
        java.io.File(bad.file.path + ".whole").delete()
        sync()
        assertEquals("history is not whole", 0, repairs)

        fetch(14)
        repairFails = true
        sync()
        assertEquals(1, repairs)
        repairFails = false
        sync()
        assertEquals("tried again after it failed", 2, repairs)
        sync()
        assertEquals("done once", 2, repairs)
    }

    /** Issue #323: boluses stored without settings get the profile's once: those of the pump's history, then the website's. */
    @Test
    fun pastBolusesGetTheirSettingsOnceAfterTheRepair() {
        store(11..14, type = 20)
        fetch(14)
        repairFails = true
        sync()
        assertEquals("the repair is not done", emptyList<Boolean>(), fills)
        repairFails = false
        fillFails = true
        sync()
        assertEquals(listOf(false), fills)
        fillFails = false
        sync()
        assertEquals("started over after it failed", listOf(false, false, true), fills)
        sync()
        assertEquals("done once", listOf(false, false, true), fills)
        runBlocking { HarmonicData.moveHistory(context, java.io.File("made-up")) }
        sync()
        assertEquals("again after the website's history is moved", listOf(false, false, true, false, true), fills)
    }

    @Implements(Python::class)
    class FakePython {
        @Implementation fun getModule(name: String): PyObject = pyObject()

        companion object {
            @JvmStatic @Implementation fun isStarted() = true
            @JvmStatic @Implementation fun getInstance(): Python = ReflectionHelpers.callConstructor(Python::class.java)
        }
    }

    /** Every module and every answer. */
    @Implements(PyObject::class)
    class FakePyObject {
        @Implementation fun callAttr(name: String, vararg args: Any?): PyObject {
            if (name == "record_pump_history") {
                holding?.let { reached.countDown(); it.await() }
                if (fails) error("made-up failure")
            }
            if (name == "repair_boluses") {
                repairs++
                if (repairFails) error("made-up failure")
            }
            if (name == "fill_boluses") {
                fills += args[2] as Boolean
                if (fillFails) error("made-up failure")
            }
            return pyObject()
        }
        @Implementation fun get(key: Any?): PyObject = pyObject()
        @Implementation fun toBoolean() = true
        @Implementation fun toInt() = 1
        @Implementation override fun toString() = """{"cgm_readings": 1}"""
    }

    private companion object {
        /** The engine's write of pump history waits for this, once [reached]. */
        @Volatile var holding: CountDownLatch? = null
        val reached = CountDownLatch(1)
        @Volatile var fails = false
        @Volatile var repairs = 0
        @Volatile var repairFails = false
        /** For each fill of past boluses, whether it was the website's. */
        @Volatile var fills = emptyList<Boolean>()
        @Volatile var fillFails = false

        fun pyObject(): PyObject = ReflectionHelpers.callConstructor(PyObject::class.java, ClassParameter.from(Long::class.javaPrimitiveType, 1L))
    }
}
