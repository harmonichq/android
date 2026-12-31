package com.harmonichq.android

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.harmonichq.bolus.SentExtended
import com.harmonichq.clock.PumpClock
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.OpenStore
import com.harmonichq.data.StoreReads
import com.harmonichq.glucose.Glucose
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.history.BadHistory
import com.harmonichq.history.HistoryFile
import com.harmonichq.suggestions.BasalDelivery
import com.harmonichq.suggestions.Bolus
import com.harmonichq.suggestions.CarbSource
import com.harmonichq.suggestions.Carbs
import com.harmonichq.suggestions.ForecastAnswer
import com.harmonichq.suggestions.ForecastSuggestion
import com.harmonichq.suggestions.PumpRecord
import com.harmonichq.suggestions.StopLog
import com.harmonichq.suggestions.SuggestionLimits
import com.harmonichq.ui.settings.SuggestionSettings
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogTable
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentEGVGuiDataResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentEGVGuiDataResponse.EGVStatus
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusRequestedMsg1HistoryLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlin.math.sin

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
        StoreOnAndroid.use()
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
        HarmonicData::class.java.getDeclaredField("pumpClock").apply { isAccessible = true }.set(HarmonicData, null)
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
    private fun basal(sid: Int, seq: Long, at: Instant, milliunits: Int, programmed: Int = 1000, source: Int = 0) = ByteArray(26).let { b ->
        fun put(i: Int, v: Long, n: Int) = repeat(n) { b[i + it] = (v shr (8 * it)).toByte() }
        put(0, 279, 2); put(2, wall(at), 4); put(6, seq, 4); put(10, source.toLong(), 2); put(14, milliunits.toLong(), 2); put(16, programmed.toLong(), 2)
        item(sid, seq, 279, at, b)
    }

    /** A reading the pump rejected: its mg/dL at 16 and the sensor's time at 18. */
    private fun rejected(sid: Int, seq: Long, sensor: Long, mgdl: Int = 0) = ByteArray(26).let { b ->
        repeat(2) { b[16 + it] = (mgdl shr (8 * it)).toByte() }
        repeat(4) { b[18 + it] = (sensor shr (8 * it)).toByte() }
        item(sid, seq, 428, min(0), b)
    }

    /** Of extended bolus 78, in thousandths of a unit, [now] of it at once and [later] of it over two hours: all it has given by [at]. */
    private fun progress(seq: Long, at: Instant, now: Int, later: Int, given: Int, running: Boolean = true) =
        item(7, seq, 280, at, BolusDeliveryHistoryLog.buildCargo(wall(at), seq, 78, if (running) 1 else 0, 2, 0, 78, now, later, 0, 120, given))

    private fun log() = AdvisorHistory.log(app).since(LocalDateTime.ofInstant(min(-300), pumpOffset))

    /** #324: what it gave at once and each piece of the rest at its own time, with what it is still to give. */
    @Test
    fun anExtendedBolusIsReadAsItIsGiven() {
        fun first(units: Float) = item(7, 510, 20, min(-60), BolusCompletedHistoryLog(wall(min(-60)), 510, 3, 78, units, units, units).cargo)
        val asked = item(7, 509, 64, min(-61), BolusRequestedMsg1HistoryLog(wall(min(-61)), 509, 78, 1, true, 45, 142, 0.5f, 9_000L).cargo)
        fun bolus(given: Double, toCome: Double) = PumpRecord(PumpRecord.Kind.BOLUS, wall(min(-60)), 2.0, requested = 5.0, carbs = 45.0, bolusId = 78, extended = PumpRecord.Extended(given, toCome))
        fun later(minute: Long, units: Double) = PumpRecord(PumpRecord.Kind.LATER, wall(min(minute)), units, bolusId = 78)
        keep(asked, first(2f), progress(511, min(-60), 2000, 3000, 2000), progress(512, min(-55), 2000, 3000, 2125), progress(513, min(-50), 2000, 3000, 2250))
        assertEquals(mapOf(510L to bolus(2.25, 2.75), 512L to later(-55, 0.125), 513L to later(-50, 0.125)), log())

        // Stopped: its end and the pump's last word are in the same second, and count once.
        keep(item(7, 514, 21, min(-48), BolexCompletedHistoryLog(wall(min(-48)), 514, 0, 78, 0f, 0.5f, 3f).cargo), progress(515, min(-48), 2000, 3000, 2500, running = false))
        assertEquals(mapOf(510L to bolus(2.5, 0.0), 512L to later(-55, 0.125), 513L to later(-50, 0.125), 514L to later(-48, 0.25)), log())
    }

    @Test
    fun anExtendedBolusWithNothingAtOnceIsKnownByTheStartOfItsLaterPart() {
        keep(item(7, 520, 59, min(-10), BolexActivatedHistoryLog(wall(min(-10)), 520, 78, 0, 0f, 2f).cargo), progress(521, min(-10), 0, 2000, 0), progress(522, min(-5), 0, 2000, 83))
        val start = PumpRecord(PumpRecord.Kind.BOLUS, wall(min(-10)), 0.0, requested = 2.0, bolusId = 78, extended = PumpRecord.Extended(0.083, 2 - 0.083))
        assertEquals(mapOf(520L to start, 522L to PumpRecord(PumpRecord.Kind.LATER, wall(min(-5)), 0.083, bolusId = 78)), log())
    }

    /** After an outage the pump's newest records are fetched first. */
    @Test
    fun anExtendedBolusWhoseStartIsNotFetchedYetCountsFromItsFirstRecord() {
        keep(progress(513, min(-50), 2000, 3000, 2250), progress(514, min(-45), 2000, 3000, 2375))
        val first = PumpRecord(PumpRecord.Kind.BOLUS, wall(min(-50)), 2.25, requested = 5.0, bolusId = 78, extended = PumpRecord.Extended(2.375, 2.625))
        assertEquals(mapOf(513L to first, 514L to PumpRecord(PumpRecord.Kind.LATER, wall(min(-45)), 0.125, bolusId = 78)), log())

        // Only its last two records: the end of the later part, then the whole of it.
        runBlocking(Dispatchers.IO) { HistoryLogDatabase.getDatabase(app).clearAllTables() }
        keep(item(7, 540, 21, min(-20), BolexCompletedHistoryLog(wall(min(-20)), 540, 3, 78, 0f, 3f, 3f).cargo), progress(541, min(-20), 2000, 3000, 5000, running = false))
        assertEquals(5.0, log().values.sumOf { it.amount }, 1e-9)

        // Nothing at once, and only the end of that nothing.
        runBlocking(Dispatchers.IO) { HistoryLogDatabase.getDatabase(app).clearAllTables() }
        keep(item(7, 550, 20, min(-15), BolusCompletedHistoryLog(wall(min(-15)), 550, 3, 78, 0f, 0f, 0f).cargo), progress(552, min(-5), 0, 2000, 250))
        assertEquals(listOf(0.25 to PumpRecord.Extended(0.25, 1.75)), log().values.map { it.amount to it.extended })
    }

    /** #324: suggestions wait for a bolus's later part, which neither the end of its part at once nor the later part's start tells of. */
    @Test
    fun theLaterPartIsNotKnownBeforeItsFirstProgressRecord() {
        keep(
            item(7, 560, 20, min(-6), BolusCompletedHistoryLog(wall(min(-6)), 560, 3, 78, 0f, 2f, 2f).cargo),
            item(7, 561, 59, min(-6), BolexActivatedHistoryLog(wall(min(-6)), 561, 78, 0, 0f, 3f).cargo),
        )
        assertEquals(emptyList<PumpRecord.Extended>(), log().values.mapNotNull { it.extended })
        keep(progress(562, min(-1), 2000, 3000, 2250))
        assertEquals(1, log().values.count { it.extended != null })
    }

    /** #324: known only from every record since the send, up to the pump's newest. */
    @Test
    fun aBolusThePumpNeverTookIsKnownByAllItsRecordsSince() {
        val clock = clock()
        HarmonicData::class.java.getDeclaredField("pumpClock").apply { isAccessible = true }.set(HarmonicData, clock)
        fun neverTook(newest: Long, id: Int = 78) = runBlocking(Dispatchers.IO) { AdvisorHistory.neverTook(app, SentExtended("e1", min(-12).epochSecond, id, unanswered = true), newest, now) }
        keep(*(0L..4L).map { basal(7, 700 + it, min(-22 + 5 * it), 1000) }.toTypedArray())
        assertEquals(true, neverTook(704))
        assertEquals("the phone lacks the newest", false, neverTook(705))
        // The records of another bolus say nothing of it; the start of its later part does.
        keep(item(7, 705, 59, min(-1), BolexActivatedHistoryLog(wall(min(-1)), 705, 78, 0, 0f, 2f).cargo))
        assertEquals(true, neverTook(705, id = 79))
        assertEquals(false, neverTook(705))
        keep(basal(7, 707, min(0), 1000))
        assertEquals("a hole", false, neverTook(707, id = 79))
    }

    private fun inputs() = AdvisorHistory.inputs(app, now, SuggestionSettings(boluses = true, carbs = true), clock())

    /** The pump's clock as the phone last saved it, read in the zone the phone is in now. */
    private fun clock() = PumpClock.unmeasured(ZoneId.of(pacific)).measured(wall(min(-780)), min(-780)).let { PumpClock.decode(ZoneId.systemDefault(), it.encode()) }

    private fun assertDated() = inputs().getOrThrow().let {
        assertEquals(listOf(Bolus(min(-4), 4.0, pumpId = 77)), it.boluses)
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

    /** A suggestion is worked out from these or not at all (#230). */
    @Test
    fun aReadOfTheStoreThatFailsOrComesLateGivesNoInputs() {
        keep(basal(7, 499, min(-9), 1600), bolus(7, 500, min(-4), 4f))
        fun reads(then: () -> Unit) {
            StoreReads.open = { context ->
                val open = StoreReads.onAndroid(context)
                object : OpenStore by open {
                    override fun close() = open.close().also { then() }
                }
            }
        }
        fun later(ms: Long) { SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + ms) }
        reads { later(9_000) }
        assertDated()
        reads { later(11_000) }
        assertEquals(true, inputs().isFailure)
        reads { error("the store cannot be read") }
        assertEquals(true, inputs().isFailure)
    }

    /** The pump's own record of a bolus the store does not have yet gives the grams entered with it (#295). */
    @Test
    fun carbsOfABolusNotStoredYetComeFromThePumpsRecord() {
        val asked = BolusRequestedMsg1HistoryLog.buildCargo(wall(min(-3)), 500, 77, 0, false, 45, 118, 0f, 10_000)
        keep(item(7, 501, 64, min(-3), asked), bolus(7, 502, min(-2), 4.5f), basal(7, 499, min(-9), 1600), bolus(7, 500, min(-4), 4f))
        val read = inputs().getOrThrow()
        assertEquals(listOf(4.0, 4.5), read.boluses.map { it.units })
        assertEquals(listOf(Carbs(min(-2), 45.0, CarbSource.WITH_BOLUS)), read.carbs)
    }

    /**
     * What a bolus's two records say, from the pump's bytes put where the pump puts them, so that PumpX2 cannot read
     * another field without this failing (#240). Each number needs both of its bytes, and no two are the same.
     */
    @Test
    fun aBolusIsReadFromThePumpsOwnBytes() {
        fun record(type: Int, seq: Long, at: Instant, write: ByteBuffer.() -> Unit) = ByteBuffer.allocate(26).order(ByteOrder.LITTLE_ENDIAN).run {
            putShort(type.toShort()).putInt(wall(at).toInt()).putInt(seq.toInt())
            write()
            item(7, seq, type, at, array())
        }
        // Numbers no other test here has: the process keeps what it parsed by pump and number.
        // Asked for: bolus id, type, correction, carbs, blood sugar, on board, carb ratio.
        val asked = record(64, 601, min(-3)) { putShort(513).put(1).put(1).putShort(300).putShort(258).putFloat(1.25f).putInt(10_000) }
        // Over: how it ended, bolus id, on board, delivered, requested.
        val over = record(20, 602, min(-2)) { putShort(3).putShort(513).putFloat(7.5f).putFloat(3f).putFloat(6f) }
        // Rates: whose, flags, the one it ran at, the profile's, Control-IQ's, a temporary one's.
        val rate = record(279, 603, min(-1)) { putShort(3).putShort(3).putShort(1600).putShort(1000).putShort(1700).putShort(1800) }
        keep(asked, over, rate)
        assertEquals(
            mapOf(
                602L to PumpRecord(PumpRecord.Kind.BOLUS, wall(min(-2)), 3.0, requested = 6.0, carbs = 300.0, bolusId = 513),
                603L to PumpRecord(PumpRecord.Kind.BASAL, wall(min(-1)), 1.6, 1.0),
            ),
            AdvisorHistory.log(app).since(LocalDateTime.ofInstant(min(-60), pumpOffset)),
        )
    }

    /** What a stop was, and what rules one out (#378), from the pump's bytes put where the pump puts them. */
    @Test
    fun aStopIsReadFromThePumpsOwnBytes() {
        var seq = 700L // Numbers no other test here has, as in aBolusIsReadFromThePumpsOwnBytes.
        fun record(type: Int, sid: Int = 7, write: ByteBuffer.() -> Unit = {}) = ByteBuffer.allocate(26).order(ByteOrder.LITTLE_ENDIAN).run {
            val at = min(-60 + seq - 700)
            putShort(type.toShort()).putInt(wall(at).toInt()).putInt(seq.toInt())
            write()
            item(sid, seq++, type, at, array())
        }
        fun stopped(why: Int) = record(11) { putInt(0x01020304).putShort(120).put(why.toByte()) }
        fun mode(now: Int, before: Int) = record(229) { put(now.toByte()).put(before.toByte()) }
        keep(
            stopped(0), stopped(1), stopped(2), stopped(3), stopped(9), record(12), record(33), record(61), record(63),
            mode(2, 0), mode(0, 2), mode(1, 0), record(279), record(12, sid = 8),
        )
        fun stops(newest: Long) = runBlocking(Dispatchers.IO) { AdvisorHistory.stops(app, now, newest) }
        val log = stops(712)
        val kinds = listOf(StopLog.Kind.STOPPED_BY_WEARER) + List(4) { StopLog.Kind.STOPPED } + StopLog.Kind.RESUMED + List(3) { StopLog.Kind.SITE } + List(2) { StopLog.Kind.EXERCISE } + List(2) { StopLog.Kind.OTHER }
        assertEquals(kinds, log.records.toSortedMap().values.map { it.kind })
        assertEquals((700L..712L).toSet(), log.records.keys)
        assertEquals(wall(min(-60)), log.records.getValue(700).pumpTimeSec)
        assertEquals(listOf(712L, true, true, true, false, false), listOf(log.newest, log.has(712L..710L), log.has(700L..712L), log.has(705L..705L), log.has(699L..712L), log.has(700L..713L)))

        // One that comes after they were read is not among them, whatever the phone has by then.
        val hole = stops(715)
        val late = arrayOf(record(33), record(279)); keep(*late)
        assertEquals(listOf(false, true), listOf(hole, stops(715)).map { it.has(714L..715L) })
    }

    /** 65535 is the pump's "no value" (#327): the forecast takes the rate scheduled then, as if the pump had recorded it. */
    @Test
    fun aBasalRecordWithNoProgrammedRateTakesTheScheduledOne() {
        store {
            it.execSQL("delete from bolus_events")
            it.execSQL("update basal_events set basal_rate = 0, seq_num = 611")
            it.execSQL("update profile_settings set segments_json = '[[0, 1.0, 40, 9.0, 80]]'")
        }
        Glucose.fromPump(app, (99 downTo 0).map { GlucoseReading(min(-5L * it).toEpochMilli(), (170 + 15 * sin(it / 7.0)).roundToInt(), null) })
        fun answer() = ForecastSuggestion.at(inputs().getOrThrow(), 0.0, false) as ForecastAnswer.Amount
        keep(basal(7, 611, min(-9), 0)) // Numbers no other test here has, as in aBolusIsReadFromThePumpsOwnBytes.
        val recorded = answer()
        store { it.execSQL("update basal_events set seq_num = 612") }
        HistoryLogDatabase.getDatabase(app).openHelper.writableDatabase.execSQL("delete from $HistoryLogTable")
        keep(basal(7, 612, min(-9), 0, programmed = 65535))
        assertEquals(listOf(BasalDelivery(min(-9), 5.0, 0.0, 1.0)), inputs().getOrThrow().basal)
        assertEquals(recorded, answer())
    }

    /** What the overnight and carb ratio rounds go by (#327): the rate scheduled at the pump's time of day, and none made up. */
    @Test
    fun aRoundTakesTheScheduledRateWhereThePumpRecordedNone() {
        for (at in listOf(min(-60), now)) HarmonicData.pumpClockRead(app, wall(at), at)
        val minute = Math.floorMod(wall(min(-9)) / 60, 1440L).toInt()
        fun scheduled(segments: String) = store { it.execSQL("update profile_settings set segments_json = '$segments'") }
        scheduled("[[0, 9.0, 40, 8.0, 110], [$minute, 0.7, 40, 8.0, 110]]")
        keep(basal(7, 613, min(-9), 0, programmed = 65535, source = 3))
        fun basal() = RoundSources.basal(app, min(-5), now)
        val b = basal().single()
        assertEquals(listOf(0.7, 0.0), listOf(b.programmed, b.given))
        assertEquals(true, b.stopped)
        store { it.execSQL("delete from profile_settings") }
        assertEquals(true, runCatching { basal() }.isFailure)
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
        assertEquals(SuggestionLimits(maxOnBoard = 7.5, largestMinutes = 45), AdvisorHistory.inputs(app, now, saved, clock()).getOrThrow().settings)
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
        assertEquals(false, AdvisorHistory.wasRejected(app, now, clock(), now))
        keep(rejected(7, 505, wall(min(0)) - 150))
        assertEquals(listOf(true, false, false), accepted())
        assertEquals(true, AdvisorHistory.wasRejected(app, now, clock(), now))
    }

    /** The pump's clock runs two minutes slow: its times are moved by that before they are matched. */
    @Test
    fun aRejectedReadingIsMovedOntoThePhonesClock() {
        val slow = PumpClock.unmeasured(ZoneId.of(pacific)).measured(wall(min(-782)), min(-780))
        keep(rejected(7, 503, wall(min(-6))))
        assertEquals(true, AdvisorHistory.wasRejected(app, min(-2), slow, now))
        assertEquals(false, AdvisorHistory.wasRejected(app, min(-7), slow, now))
    }

    /** The pump's clock asked every five minutes until [until] minutes from now, in the zone the phone was in before it moved. */
    private fun home(until: Long) = (-780L..until step 5).fold(PumpClock.unmeasured(ZoneId.of(pacific))) { c, m -> c.measured(wall(min(m)), min(m)) }

    /** The zone the phone moves to, by how far: as a trip either way, and as daylight saving starts and ends. */
    private val moves = listOf("Etc/GMT+5", "Etc/GMT+10", "Etc/GMT+7", "Etc/GMT+9")

    /**
     * What is suggested now from the pump's own records, with the phone in [zone] for the last three minutes. All but the newest reading
     * came before that. The newest is 30 mg/dL higher, and comes from the pump, and with [copy] from the sensor too. The
     * pump rejected the one [rejectedBack] readings before it. [askedAgain]: the phone has asked the pump's clock since it moved.
     */
    private fun suggested(zone: String, askedAgain: Boolean, copy: Boolean, rejectedBack: Int? = null, raisedBack: Int = 0): ForecastAnswer {
        forgetReadings()
        app.deleteDatabase("harmonic-glucose.db")
        TimeZone.setDefault(TimeZone.getTimeZone(pacific))
        val before = home(-5)
        fun value(back: Int) = (170 + 15 * sin(back / 7.0)).roundToInt() + if (back == raisedBack) 30 else 0
        fun fromPump(back: Int, clock: PumpClock) =
            Glucose.fromPump(app, PumpGlucose.readings(CurrentEGVGuiDataResponse(wall(min(-5L * back)), value(back), EGVStatus.VALID.id(), 0), clock, now))
        for (back in 99 downTo 1) fromPump(back, before)
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        val moved = PumpClock.decode(ZoneId.systemDefault(), before.encode()).let { if (askedAgain) it.measured(wall(now), now) else it }
        if (copy) Glucose.fromPump(app, listOf(GlucoseReading(now.toEpochMilli(), value(0), null)))
        fromPump(0, moved)
        HistoryLogDatabase.getDatabase(app).openHelper.writableDatabase.execSQL("delete from $HistoryLogTable")
        keep(rejected(7, 600, wall(min(-5L * (rejectedBack ?: 1000)))))
        val inputs = AdvisorHistory.inputs(app, now, SuggestionSettings(boluses = true, largestMinutes = 120), moved).getOrThrow()
        return ForecastSuggestion.at(inputs, 0.0, false)
    }

    private fun ForecastAnswer.hundredths() = (this as? ForecastAnswer.Amount)?.hundredths

    private fun nothingDelivered() = store {
        it.execSQL("delete from bolus_events")
        it.execSQL("delete from basal_events")
        it.execSQL("update profile_settings set segments_json = '[[0, 1.0, 40, 9.0, 80]]'")
    }

    /** #181: a rejected reading counted as good after a change of zone, and 1.45 U was suggested where nothing should be. */
    @Test
    fun aRejectedNewestReadingGivesNoSuggestionAfterAChangeOfZone() {
        nothingDelivered()
        assertEquals("the same reading, not rejected", 145, suggested(pacific, askedAgain = true, copy = true).hundredths())
        for (zone in listOf(pacific) + moves) for (askedAgain in listOf(true, false)) for (copy in listOf(true, false)) {
            val answer = suggested(zone, askedAgain, copy, rejectedBack = 0)
            assertEquals("$zone, asked again $askedAgain, copy $copy", null, answer.hundredths())
            assertEquals("$zone, asked again $askedAgain, copy $copy", ForecastAnswer.Stop.READING_REJECTED, (answer as? ForecastAnswer.None)?.stop)
        }
    }

    /** A rejection fetched after the suggestion ends it, also when the phone moved in between. */
    @Test
    fun aRejectionFetchedAfterAMoveIsOfTheReadingItWasMadeFor() {
        for (askedAgain in listOf(true, false)) for (zone in moves) {
            val moved = PumpClock.decode(ZoneId.of(zone), home(-5).encode()).let { if (askedAgain) it.measured(wall(now), now) else it }
            keep(rejected(7, 503, wall(min(-10))))
            assertEquals("$zone, asked again $askedAgain", listOf(false, true, false), listOf(-15L, -10, -5).map { AdvisorHistory.wasRejected(app, min(it), moved, now) })
        }
    }

    /** One the pump rejected ten minutes ago is still taken as rejected, and the amount is the one from before the change. */
    @Test
    fun anOlderRejectedReadingChangesNoAmountAfterAChangeOfZone() {
        nothingDelivered()
        val counted = suggested(pacific, askedAgain = true, copy = true, raisedBack = 2).hundredths()
        val stayed = suggested(pacific, askedAgain = true, copy = true, rejectedBack = 2, raisedBack = 2).hundredths()
        assertNotEquals(counted, stayed)
        for (zone in moves) for (askedAgain in listOf(true, false))
            assertEquals("$zone, asked again $askedAgain", stayed, suggested(zone, askedAgain, copy = true, rejectedBack = 2, raisedBack = 2).hundredths())
    }

    /** The pump's newest reading, which nothing else sent, is where it was taken: the amount comes from it. */
    @Test
    fun theNewestReadingCountsWhereItWasTakenAfterAChangeOfZone() {
        nothingDelivered()
        for (zone in moves) for (askedAgain in listOf(true, false))
            assertEquals("$zone, asked again $askedAgain", 145, suggested(zone, askedAgain, copy = false).hundredths())
    }

    /** The phone's own clock ran an hour ahead, and the feed kept the reading there: it is still the rejected one once the clock is right. */
    @Test
    fun aRejectedReadingKeptWhileThePhonesClockWasAheadIsStillRejected() {
        val right = home(-70).measured(wall(min(-65)), min(-5)).let { (-45L..0 step 5).fold(it) { c, m -> c.measured(wall(min(m)), min(m)) } }
        assertKeptIsRejected(sensor = -60, kept = 0, right)
        assertKeptIsRejected(sensor = -60, kept = 0, right, low = true)
    }

    /** The app before #181 kept a reading that arrived just after a move three hours early. */
    @Test
    fun aRejectedReadingKeptInTheWrongPlaceBeforeTheUpdateIsStillRejected() {
        val moved = PumpClock.decode(ZoneId.of("Etc/GMT+5"), home(-185).encode()).let { (-175L..0 step 5).fold(it) { c, m -> c.measured(wall(min(m)), min(m)) } }
        assertKeptIsRejected(sensor = -180, kept = -360, moved)
    }

    /** Only a reading of the rejected one's value counts as it there: another can have that place by right. */
    private fun assertKeptIsRejected(sensor: Long, kept: Long, clock: PumpClock, low: Boolean = false) {
        forgetReadings()
        app.deleteDatabase("harmonic-glucose.db")
        HistoryLogDatabase.getDatabase(app).openHelper.writableDatabase.execSQL("delete from $HistoryLogTable")
        nothingDelivered()
        Glucose.fromPump(app, listOf(if (low) GlucoseReading(min(kept).toEpochMilli(), null, null, com.harmonichq.glucose.Bound.BELOW) else GlucoseReading(min(kept).toEpochMilli(), 200, null)))
        keep(rejected(7, 503, wall(min(sensor)), mgdl = 150))
        assertEquals(false, AdvisorHistory.wasRejected(app, min(kept), clock, now))
        keep(rejected(7, 504, wall(min(sensor)), mgdl = if (low) 39 else 200))
        assertEquals(true, AdvisorHistory.wasRejected(app, min(kept), clock, now))
        val inputs = AdvisorHistory.inputs(app, now, SuggestionSettings(boluses = true), clock)
        assertEquals(listOf(false), inputs.getOrThrow().glucose.map { it.accepted })
    }

    /** The pump's clock was set an hour back since: the record can be from either side, and the reading counts as rejected on both. */
    @Test
    fun aRejectionThatCanBeOfTwoReadingsMarksBoth() {
        keep(rejected(7, 503, wall(min(-90))))
        val set = (-25L..0 step 5).fold(home(-30)) { c, m -> c.measured(wall(min(m)) - 3600, min(m)) }
        assertEquals(true, AdvisorHistory.wasRejected(app, min(-90), set, now))
        assertEquals(true, AdvisorHistory.wasRejected(app, min(-30), set, now))
        assertEquals(false, AdvisorHistory.wasRejected(app, min(-60), set, now))
    }
}
