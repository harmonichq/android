package com.harmonichq.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import java.time.LocalDateTime

/**
 * What one pass of [HarmonicData.start] writes to the store while the pump is away. The app makes the store itself, and
 * triggers in it note each write, or make one fail. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class HarmonicDataSyncTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, HistoryLogDatabase::class.java).allowMainThreadQueries().build()
    private val repo = HistoryLogRepo(db.historyLogDao())

    @Before
    fun setUp() {
        prefs().edit().clear().putBoolean("dexcomApart", true).commit()
        markPrefs().edit().clear().commit()
        // The process's readings: an earlier test's would drop this test's as repeats of the same reading.
        Glucose::class.java.getDeclaredField("store").apply { isAccessible = true }.set(null, null)
        store()
    }

    /** The store, made by the app's first write, noting in `written` each table a row goes into. */
    private fun store() = runBlocking {
        HarmonicData.storeFile(context).parentFile!!.listFiles()!!.forEach { it.delete() }
        HarmonicData.takeOutCarbs(context, HarmonicData.logCarbs(context, 0, 1.0))
        sql("create table written (name text)")
        for (table in listOf(BASAL, GLUCOSE, SETTINGS_ROWS)) sql("create trigger note_$table after insert on $table begin insert into written values ('$table'); end")
    }

    private fun <T> open(work: (SQLiteDatabase) -> T): T = SQLiteDatabase.openDatabase(HarmonicData.storeFile(context).path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING).use(work)
    private fun sql(sql: String) = open { it.execSQL(sql) }
    private fun rows(sql: String): List<String> = open { db -> db.rawQuery(sql, null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } } }

    /** The tables that rows went into, in order. */
    private fun written() = rows("select name from written")
    private fun readings() = rows("select cast(bg as integer) from $GLUCOSE order by t")
    private fun failing(table: String) = sql("create trigger failing before insert on $table begin select raise(abort, 'made-up failure'); end")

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

    private fun waitFor(table: String) {
        val until = System.currentTimeMillis() + 10_000
        while (table !in written() && System.currentTimeMillis() < until) Thread.sleep(50)
        assertTrue("$table not among ${written()}", table in written())
    }

    @Test
    fun glucoseIsSavedWhenThePumpsSettingsCannotBeRead() {
        aReading()
        HarmonicData.start(context, repo, readSettings = { error("pump not connected") }) { PUMP }
        waitFor(GLUCOSE)
    }

    /** A read waits a minute for the pump to come back before it gives up. */
    @Test
    fun glucoseDoesNotWaitForThePumpToComeBack() {
        aReading()
        HarmonicData.start(context, repo, readSettings = { awaitCancellation() }) { PUMP }
        waitFor(GLUCOSE)
    }

    @Test
    fun glucoseAndSettingsAreSavedWhenPumpHistoryCannotBe() {
        aReading()
        aPumpRecord()
        failing(BASAL)
        HarmonicData.start(context, repo, readSettings = { SETTINGS }) { PUMP }
        waitFor(SETTINGS_ROWS)
        waitFor(GLUCOSE)
    }

    @Test
    fun settingsAreSavedWhenGlucoseCannotBe() {
        aReading()
        failing(GLUCOSE)
        HarmonicData.start(context, repo, readSettings = { SETTINGS }) { PUMP }
        waitFor(SETTINGS_ROWS)
        assertEquals(emptyList<String>(), readings())
    }

    /** The pump's readings go first, so the phone's copy of one is left out, not written and then deleted. */
    @Test
    fun pumpHistoryIsWrittenBeforeGlucose() {
        aReading()
        aPumpRecord()
        HarmonicData.start(context, repo, readSettings = { SETTINGS }) { PUMP }
        waitFor(GLUCOSE)
        assertEquals(listOf(BASAL, GLUCOSE), written().take(2))
    }

    /** ADR 152: a pass that brings nothing new gives the screens nothing to work out again. */
    @Test
    fun aPassThatBringsNothingNewCausesNoWork() {
        aReading()
        aPumpRecord()
        sync()
        val before = HarmonicData.writes.value
        markPrefs().edit().clear().commit()
        prefs().edit().remove("pumpAddedThroughMs").commit()
        sync()
        assertEquals(before, HarmonicData.writes.value)
        assertEquals(listOf(BASAL, GLUCOSE), written())
    }

    /** The sensor sends the readings of an hour out of reach after its newest one went in (#194). */
    @Test
    fun aReadingThatArrivesLateIsHandedOver() {
        val now = System.currentTimeMillis()
        Glucose.fromPump(context, listOf(GlucoseReading(now, 120, null)))
        HarmonicData.start(context, repo, readSettings = { SETTINGS }) { PUMP }
        waitFor(GLUCOSE)
        HarmonicData.stop()
        sql("delete from written")
        Glucose.fromPump(context, listOf(GlucoseReading(now - 60 * 60_000, 97, null)))
        HarmonicData.start(context, repo, readSettings = { SETTINGS }) { PUMP }
        waitFor(GLUCOSE)
        assertEquals(listOf("97", "120"), readings())
    }

    /** Each reading is stored with its moment, and the phone's offset from UTC now, for Day (#181). */
    @Test
    fun aReadingIsHandedOverWithItsMomentAndTheZone() {
        val now = System.currentTimeMillis()
        Glucose.fromPump(context, listOf(GlucoseReading(now, 120, null)))
        sync()
        assertEquals(listOf("${now / 1000}"), rows("select moment from lived_readings"))
        val offset = java.time.ZoneId.systemDefault().rules.getOffset(java.time.Instant.now()).totalSeconds
        assertEquals("$offset", rows("select offset from lived_zones order by since").last())
    }

    /** One sync, through to its last part: the settings, which are asked for after glucose is done. */
    private fun sync() {
        val asked = CompletableDeferred<Unit>()
        HarmonicData.start(context, repo, readSettings = { asked.complete(Unit); error("pump not connected") }) { PUMP }
        runBlocking { withTimeout(10_000) { asked.await() } }
        HarmonicData.stop()
    }

    @Test
    fun aReadingThatWasHandedOverIsNotHandedOverAgain() {
        aReading()
        sync()
        assertEquals(listOf("120"), readings())
        sql("delete from $GLUCOSE")
        val before = HarmonicData.writes.value
        sync()
        assertEquals(emptyList<String>(), readings())
        assertEquals(before, HarmonicData.writes.value)
    }

    @Test
    fun aFailedWriteHandsTheSameReadingsOverAgain() {
        aReading()
        failing(GLUCOSE)
        sync()
        assertEquals(emptyList<String>(), readings())
        sql("drop trigger failing")
        sync()
        assertEquals(listOf("120"), readings())
    }

    /** Before #194 a sync kept the time of the newest reading it handed over, and none older followed. */
    @Test
    fun theFirstSyncAfterTheUpdateHandsOverEveryReading() {
        val now = System.currentTimeMillis()
        prefs().edit().putLong("glucoseSyncedThroughMs", now).commit()
        Glucose.fromPump(context, listOf(GlucoseReading(now - 20 * 60 * 60_000, 83, null), GlucoseReading(now, 120, null)))
        sync()
        assertEquals(listOf("83", "120"), readings())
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
        assertEquals(listOf("83", "120"), readings())
        sql("delete from $GLUCOSE")
        sync()
        assertEquals("once", emptyList<String>(), readings())
        assertFalse(prefs().contains("glucoseMark"))
    }

    /** The phone's readings start again without the mark, as when Android deletes a damaged database: their numbers do too. */
    @Test
    fun aMarkPastEveryReadingHandsOverEveryReading() {
        markPrefs().edit().putLong("glucoseMark", 1_000_000).commit()
        aReading()
        sync()
        assertEquals(listOf("120"), readings())
        sql("delete from $GLUCOSE")
        sync()
        assertEquals("once", emptyList<String>(), readings())
    }

    private companion object {
        const val PUMP = 7
        const val BASAL = "basal_events"
        const val GLUCOSE = "cgm_readings"
        const val SETTINGS_ROWS = "profile_settings"

        /** The pump's settings, as `PumpSettingsDetails` gives them. */
        const val SETTINGS = """{"profiles": {"activeIdp": 1, "profile": [{"idp": 1, "name": "Made up", "insulinDuration": 300, "carbEntry": 1, "maxBolus": 25000, "timeDependentSegments": []}]}, "controlIqSettings": {}}"""
    }
}
