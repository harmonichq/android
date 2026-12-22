package com.harmonichq.android

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.harmonichq.clock.PumpClock
import com.harmonichq.data.HarmonicData
import com.harmonichq.glucose.Glucose
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.history.BadHistory
import com.harmonichq.history.HistoryFile
import com.harmonichq.suggestions.BasalDelivery
import com.harmonichq.suggestions.Bolus
import com.harmonichq.suggestions.SuggestionSettings as RuleSettings
import com.harmonichq.ui.settings.SuggestionSettings
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogTable
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.TimeZone

/** The suggestions' inputs from the phone's own databases. Every record is made up; no pump is reached. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AdvisorHistoryTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val phoneZone = TimeZone.getDefault()
    private val pacific = "America/Los_Angeles"
    private val pumpOffset = ZoneOffset.ofHours(-8)
    private val now = Instant.now().let { Instant.ofEpochSecond(it.epochSecond) }

    private fun min(m: Long) = now.plus(Duration.ofMinutes(m))
    private fun wall(at: Instant) = at.epochSecond + pumpOffset.totalSeconds - 1199145600L

    @Before
    fun start() {
        BadHistory.newProcess()
        forgetReadings()
        TimeZone.setDefault(TimeZone.getTimeZone(pacific))
        Prefs(app).setCurrentPumpSid(7)
        store { db ->
            db.execSQL("create table bolus_events (seq_num integer primary key, t text not null, insulin real, carbs real, requested_insulin real)")
            db.execSQL("create table basal_events (seq_num integer primary key, t text not null, duration_mins real, basal_rate real)")
            db.execSQL("create table carb_entries (id integer primary key, t text not null, grams real)")
            db.execSQL("create table profile_settings (captured_at text, idp integer, active_idp integer, dia_min integer, segments_json text)")
            db.execSQL("insert into profile_settings values ('2026-01-01 08:00:00', 1, 1, 300, '[[0, 1.0, 40, 8.0, 110]]')")
            db.execSQL("insert into bolus_events values (500, '${stored(min(-4))}', 4.0, null, 4.0)")
            db.execSQL("insert into basal_events values (499, '${stored(min(-9))}', 5.0, 1.6)")
        }
    }

    @After
    fun end() {
        TimeZone.setDefault(phoneZone)
        synced(false)
        BadHistory.newProcess()
    }

    /** Whether the last sync wrote a whole pump history to the store (#179). */
    private fun synced(yes: Boolean) = HarmonicData::class.java.getDeclaredField("pumpHistoryStoredAt").apply { isAccessible = true }
        .set(HarmonicData, if (yes) HistoryFile.failedWrites else null)

    /** The glucose feed keeps one open store for its life; each test has its own. */
    private fun forgetReadings() = Glucose::class.java.getDeclaredField("store").apply { isAccessible = true }.set(null, null)

    private fun store(write: (SQLiteDatabase) -> Unit) = SQLiteDatabase.openOrCreateDatabase(HarmonicData.storeFile(app), null).use(write)
    private fun stored(at: Instant) = LocalDateTime.ofInstant(at, ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

    private fun keep(vararg items: HistoryLogItem) = runBlocking {
        items.forEach { HistoryLogDatabase.getDatabase(app).historyLogDao().insert(it) }
        BadHistory.fetched()
        synced(true)
    }

    private fun item(sid: Int, seq: Long, type: Int, at: Instant, cargo: ByteArray) =
        HistoryLogItem(seq, sid, type, cargo, wall(at), LocalDateTime.now(), LocalDateTime.now())

    private fun bolus(sid: Int, seq: Long, at: Instant, units: Float) =
        item(sid, seq, 20, at, BolusCompletedHistoryLog(wall(at), seq, 3, 77, units, units, units).cargo)

    /** The pump's bytes: little-endian type, time and sequence number, then the rate it ran at 14 and the profile's at 16. */
    private fun basal(sid: Int, seq: Long, at: Instant, milliunits: Int) = ByteArray(26).let { b ->
        fun put(i: Int, v: Long, n: Int) = repeat(n) { b[i + it] = (v shr (8 * it)).toByte() }
        put(0, 279, 2); put(2, wall(at), 4); put(6, seq, 4); put(14, milliunits.toLong(), 2); put(16, 1000, 2)
        item(sid, seq, 279, at, b)
    }

    /** A reading the pump rejected: the sensor's time at 18. */
    private fun rejected(sid: Int, seq: Long, sensor: Long) = ByteArray(26).let { b ->
        repeat(4) { b[18 + it] = (sensor shr (8 * it)).toByte() }
        item(sid, seq, 428, min(0), b)
    }

    private fun inputs() = AdvisorHistory.inputs(app, now, SuggestionSettings(boluses = true, carbs = true), clock())

    /** The pump's clock as the phone last saved it, read in the zone the phone is in now. */
    private fun clock() = PumpClock.unmeasured(ZoneId.of(pacific)).measured(wall(min(-780)), min(-780)).let { PumpClock.decode(ZoneId.systemDefault(), it.encode()) }

    private fun assertDated() = inputs().getOrThrow().let {
        assertEquals(listOf(Bolus(min(-4), 4.0)), it.boluses)
        assertEquals(listOf(BasalDelivery(min(-9), 5.0, 1.6, 1.0)), it.basal)
    }

    @Test
    fun theHistoryKeepsItsTimesWhenThePhoneChangesZone() {
        keep(basal(7, 499, min(-9), 1600), bolus(7, 500, min(-4), 4f))
        assertDated()
        for (zone in listOf("America/New_York", "Pacific/Honolulu")) {
            TimeZone.setDefault(TimeZone.getTimeZone(zone))
            assertDated()
        }
    }

    @Test
    fun onlyTheConnectedPumpsRecordsAreRead() {
        // Another pump counted to the same numbers, hours ago.
        keep(basal(8, 499, min(-309), 1600), bolus(8, 500, min(-304), 4f))
        assertEquals("Could not read the pump's history", inputs().exceptionOrNull()?.message)
        keep(basal(7, 499, min(-9), 1600), bolus(7, 500, min(-4), 4f))
        assertDated()
    }

    @Test
    fun aHistoryDatabaseThatCannotOpenGivesNoInputs() {
        val file = app.getDatabasePath(HistoryLogTable).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { it.version = 99 }
        assertEquals("Could not read the pump's history", inputs().exceptionOrNull()?.message)
    }

    /** The store and the records are there, but may lack a bolus (#179). */
    @Test
    fun aHistoryThatIsNotReadyGivesNoInputs() {
        keep(basal(7, 499, min(-9), 1600), bolus(7, 500, min(-4), 4f))
        assertDated()
        synced(false)
        assertEquals("Could not read the pump's history", inputs().exceptionOrNull()?.message)
    }

    @Test
    fun aStoreWithNoProfileOrNoStoreGivesNoInputs() {
        keep(basal(7, 499, min(-9), 1600), bolus(7, 500, min(-4), 4f))
        store { it.execSQL("delete from profile_settings") }
        assertEquals("Could not read the pump's history", inputs().exceptionOrNull()?.message)
        HarmonicData.storeFile(app).delete()
        assertEquals("Could not read the pump's history", inputs().exceptionOrNull()?.message)
    }

    @Test
    fun glucoseComesFromThePhonesFeed() {
        keep(basal(7, 499, min(-9), 1600), bolus(7, 500, min(-4), 4f))
        Glucose.fromPump(app, listOf(GlucoseReading(min(-5).toEpochMilli(), 150, null), GlucoseReading(min(0).toEpochMilli(), 160, null)))
        assertEquals(listOf(min(-5) to 150.0, now to 160.0), inputs().getOrThrow().glucose.map { it.time to it.mgdl })
    }

    /** Max on board and Largest as he saved them before oref0 was removed: the keys are the app's own, and the rules get both. */
    @Test
    fun theSavedMaxOnBoardAndLargestReachTheRules() {
        keep(basal(7, 499, min(-9), 1600), bolus(7, 500, min(-4), 4f))
        val prefs = app.getSharedPreferences("harmonic-suggestions", Context.MODE_PRIVATE)
        prefs.edit().putInt("maxOnBoardHundredths", 750).putInt("largestMinutes", 45).commit()
        val saved = HarmonicSuggestions.Settings(app).settings
        prefs.edit().clear().commit()
        assertEquals(RuleSettings(maxOnBoard = 7.5, largestMinutes = 45), AdvisorHistory.inputs(app, now, saved, clock()).getOrThrow().settings)
    }

    private fun accepted() = inputs().getOrThrow().glucose.map { it.accepted }

    /** Dexcom's LOW has no value: it is passed as 40, which the rule's low check stops at. HIGH is left out, and said. */
    @Test
    fun lowIsPassedAsFortyAndHighIsSaidToHaveNoValue() {
        keep(basal(7, 499, min(-9), 1600), bolus(7, 500, min(-4), 4f))
        Glucose.fromPump(app, listOf(GlucoseReading(min(-10).toEpochMilli(), 150, null), GlucoseReading(min(-5).toEpochMilli(), null, null, com.harmonichq.glucose.Bound.BELOW)))
        assertEquals(listOf(150.0, 40.0), inputs().getOrThrow().glucose.map { it.mgdl })
        assertEquals(false, inputs().getOrThrow().newestHasNoValue)
        Glucose.fromPump(app, listOf(GlucoseReading(min(0).toEpochMilli(), null, null, com.harmonichq.glucose.Bound.ABOVE)))
        assertEquals(listOf(150.0, 40.0), inputs().getOrThrow().glucose.map { it.mgdl })
        assertEquals(true, inputs().getOrThrow().newestHasNoValue)
    }

    /** The pump's record of a rejection names the sensor's time, at most 150 seconds from the phone's. */
    @Test
    fun aReadingThePumpRejectedIsMarked() {
        keep(basal(7, 499, min(-9), 1600), bolus(7, 500, min(-4), 4f))
        Glucose.fromPump(app, listOf(-10L, -5L, 0L).map { GlucoseReading(min(it).toEpochMilli(), 150, null) })
        assertEquals(listOf(true, true, true), accepted())
        keep(rejected(8, 501, wall(min(0))), rejected(7, 502, wall(min(-20))))
        assertEquals("another pump's, and another reading's", listOf(true, true, true), accepted())
        keep(rejected(7, 503, wall(min(-5)) + 149))
        assertEquals(listOf(true, false, true), accepted())
        keep(rejected(7, 504, wall(min(0)) - 151))
        assertEquals(listOf(true, false, true), accepted())
        assertEquals(false, AdvisorHistory.wasRejected(app, now, clock()))
        keep(rejected(7, 505, wall(min(0)) - 150))
        assertEquals(listOf(true, false, false), accepted())
        assertEquals(true, AdvisorHistory.wasRejected(app, now, clock()))
    }

    /** The pump's clock runs two minutes slow: its times are moved by that before they are matched. */
    @Test
    fun aRejectedReadingIsMovedOntoThePhonesClock() {
        val slow = PumpClock.unmeasured(ZoneId.of(pacific)).measured(wall(min(-782)), min(-780))
        keep(rejected(7, 503, wall(min(-6))))
        assertEquals(true, AdvisorHistory.wasRejected(app, min(-2), slow))
        assertEquals(false, AdvisorHistory.wasRejected(app, min(-7), slow))
    }
}
