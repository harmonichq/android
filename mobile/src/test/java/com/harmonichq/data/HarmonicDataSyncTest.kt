package com.harmonichq.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.harmonichq.glucose.Glucose
import com.harmonichq.glucose.GlucoseReading
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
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
import java.util.concurrent.CopyOnWriteArrayList

/**
 * What one pass of [HarmonicData.start] hands the engine while the pump is away. The engine's
 * Python cannot load here, so a stand-in notes each call. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], instrumentedPackages = ["com.chaquo.python"], shadows = [HarmonicDataSyncTest.FakePython::class, HarmonicDataSyncTest.FakePyObject::class])
class HarmonicDataSyncTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, HistoryLogDatabase::class.java).allowMainThreadQueries().build()
    private val repo = HistoryLogRepo(db.historyLogDao())

    @Before
    fun setUp() {
        calls.clear()
        handed.clear()
        failing = null
        changed = 1
        prefs().edit().clear().putBoolean("dexcomApart", true).commit()
        markPrefs().edit().clear().commit()
        // The process's readings: an earlier test's would drop this test's as repeats of the same reading.
        Glucose::class.java.getDeclaredField("store").apply { isAccessible = true }.set(null, null)
    }

    @After
    fun tearDown() {
        HarmonicData.stop()
        db.close()
        prefs().edit().clear().commit()
        markPrefs().edit().clear().commit()
    }

    private fun prefs() = context.getSharedPreferences("harmonic-data", Context.MODE_PRIVATE)

    private fun markPrefs() = context.getSharedPreferences("harmonic-glucose-mark", Context.MODE_PRIVATE)

    private fun aReading() = System.currentTimeMillis().let { Glucose.fromPump(context, listOf(GlucoseReading(it, 120, null))) }

    private fun aPumpRecord() = runBlocking {
        repo.insert(HistoryLogItem(1, PUMP, 279, ByteArray(26).also { it[0] = 23; it[1] = 1 }, 596_966_400L, LocalDateTime.now()))
    }

    private fun waitFor(call: String) {
        val until = System.currentTimeMillis() + 5_000
        while (call !in calls && System.currentTimeMillis() < until) Thread.sleep(20)
        assertTrue("$call not among $calls", call in calls)
    }

    @Test
    fun glucoseIsSavedWhenThePumpsSettingsCannotBeRead() {
        aReading()
        HarmonicData.start(context, repo, readSettings = { error("pump not connected") }) { PUMP }
        waitFor("record_glucose")
    }

    /** A read waits a minute for the pump to come back before it gives up. */
    @Test
    fun glucoseDoesNotWaitForThePumpToComeBack() {
        aReading()
        HarmonicData.start(context, repo, readSettings = { awaitCancellation() }) { PUMP }
        waitFor("record_glucose")
    }

    @Test
    fun glucoseAndSettingsAreSavedWhenPumpHistoryCannotBe() {
        aReading()
        aPumpRecord()
        failing = "record_pump_history"
        HarmonicData.start(context, repo, readSettings = { "{}" }) { PUMP }
        waitFor("record_settings")
        waitFor("record_glucose")
    }

    @Test
    fun settingsAreSavedWhenGlucoseCannotBe() {
        aReading()
        failing = "record_glucose"
        HarmonicData.start(context, repo, readSettings = { "{}" }) { PUMP }
        waitFor("record_settings")
        waitFor("record_glucose")
    }

    /** The pump's readings go first, so the phone's copy of one is left out, not written and then deleted. */
    @Test
    fun pumpHistoryIsWrittenBeforeGlucose() {
        aReading()
        aPumpRecord()
        HarmonicData.start(context, repo, readSettings = { "{}" }) { PUMP }
        waitFor("record_glucose")
        assertEquals("record_pump_history", calls.first())
    }

    /** ADR 152: a pass that brings nothing new gives the engine nothing to calculate again. */
    @Test
    fun aPassThatBringsNothingNewCausesNoWork() {
        aReading()
        aPumpRecord()
        changed = 0
        val before = HarmonicData.writes.value
        val asked = CompletableDeferred<Unit>()
        HarmonicData.start(context, repo, readSettings = { asked.complete(Unit); error("pump not connected") }) { PUMP }
        runBlocking { asked.await() }
        waitFor("record_glucose")
        HarmonicData.stop()
        assertEquals(before, HarmonicData.writes.value)
    }

    /** The sensor sends the readings of an hour out of reach after its newest one went in (#194). */
    @Test
    fun aReadingThatArrivesLateIsHandedOver() {
        val now = System.currentTimeMillis()
        Glucose.fromPump(context, listOf(GlucoseReading(now, 120, null)))
        HarmonicData.start(context, repo, readSettings = { "{}" }) { PUMP }
        waitFor("record_glucose")
        HarmonicData.stop()
        calls.clear()
        handed.clear()
        Glucose.fromPump(context, listOf(GlucoseReading(now - 60 * 60_000, 97, null)))
        HarmonicData.start(context, repo, readSettings = { "{}" }) { PUMP }
        waitFor("record_glucose")
        assertTrue("97 not in $handed", handed.any { "\"mgdl\":97" in it })
    }

    /** Each reading goes with its moment, and the phone's offset from UTC now, for Day (#181). */
    @Test
    fun aReadingIsHandedOverWithItsMomentAndTheZone() {
        val now = System.currentTimeMillis()
        Glucose.fromPump(context, listOf(GlucoseReading(now, 120, null)))
        sync()
        assertTrue("$handed", "\"moment\":${now / 1000}" in handed.single())
        val offset = java.time.ZoneId.systemDefault().rules.getOffset(java.time.Instant.now()).totalSeconds
        assertTrue("$zones", zones!!.endsWith(",$offset]]"))
    }

    /** One sync, through to its last part: the settings, which are asked for after glucose is done. */
    private fun sync() {
        val asked = CompletableDeferred<Unit>()
        HarmonicData.start(context, repo, readSettings = { asked.complete(Unit); error("pump not connected") }) { PUMP }
        runBlocking { withTimeout(5_000) { asked.await() } }
        HarmonicData.stop()
    }

    @Test
    fun aSyncWithNoNewReadingDoesNotCallTheEngineForGlucose() {
        aReading()
        sync()
        assertTrue("$calls", "record_glucose" in calls)
        calls.clear()
        val before = HarmonicData.writes.value
        sync()
        assertTrue("$calls", "record_glucose" !in calls)
        assertEquals(before, HarmonicData.writes.value)
    }

    @Test
    fun aFailedWriteHandsTheSameReadingsOverAgain() {
        aReading()
        failing = "record_glucose"
        sync()
        failing = null
        sync()
        assertEquals(2, handed.size)
        assertEquals(handed[0], handed[1])
    }

    /** Before #194 a sync kept the time of the newest reading it handed over, and none older followed. */
    @Test
    fun theFirstSyncAfterTheUpdateHandsOverEveryReading() {
        val now = System.currentTimeMillis()
        prefs().edit().putLong("glucoseSyncedThroughMs", now).commit()
        Glucose.fromPump(context, listOf(GlucoseReading(now - 20 * 60 * 60_000, 83, null), GlucoseReading(now, 120, null)))
        sync()
        assertTrue("$handed", handed.single().let { "\"mgdl\":83" in it && "\"mgdl\":120" in it })
    }

    /**
     * Before #187 the mark was kept beside the store's own, and went with them to a new phone. A mark
     * found there may not be about this phone's readings, so it is not used.
     */
    @Test
    fun anInstallWithTheOldMarkHandsOverEveryReadingOnce() {
        val now = System.currentTimeMillis()
        Glucose.fromPump(context, listOf(GlucoseReading(now - 20 * 60 * 60_000, 83, null), GlucoseReading(now, 120, null)))
        val (_, through) = Glucose.after(context, 0)
        prefs().edit().putLong("glucoseMark", through).commit()
        sync()
        assertTrue("$handed", handed.single().let { "\"mgdl\":83" in it && "\"mgdl\":120" in it })
        sync()
        assertEquals(1, handed.size)
        assertFalse(prefs().contains("glucoseMark"))
    }

    /** The phone's readings start again without the mark, as when Android deletes a damaged database: their numbers do too. */
    @Test
    fun aMarkPastEveryReadingHandsOverEveryReading() {
        markPrefs().edit().putLong("glucoseMark", 1_000_000).commit()
        aReading()
        sync()
        assertEquals(1, handed.size)
        sync()
        assertEquals(1, handed.size)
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
            if (name == "record_glucose") { handed += args[2].toString(); zones = args[3].toString() }
            calls += name
            if (name == failing) error("made-up failure")
            return pyObject()
        }
        @Implementation fun toInt() = changed
        @Implementation override fun toString() = """{"cgm_readings": $changed}"""
    }

    private companion object {
        const val PUMP = 7

        /** The engine's functions, in the order the sync called them. */
        val calls = CopyOnWriteArrayList<String>()

        /** The readings each write of glucose gave the engine. */
        val handed = CopyOnWriteArrayList<String>()

        /** The phone's offsets from UTC, as the last write of glucose gave them. */
        @Volatile var zones: String? = null

        /** Rows the engine says each write changed. */
        @Volatile var changed = 1

        /** The engine's function that fails. */
        @Volatile var failing: String? = null

        fun pyObject(): PyObject = ReflectionHelpers.callConstructor(PyObject::class.java, ClassParameter.from(Long::class.javaPrimitiveType, 1L))
    }
}
