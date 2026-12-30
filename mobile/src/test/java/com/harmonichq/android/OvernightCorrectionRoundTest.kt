package com.harmonichq.android

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.harmonichq.data.HarmonicData
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.Glucose
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.history.BadHistory
import com.harmonichq.suggestions.Carbs
import com.harmonichq.suggestions.ProfileSegment
import com.harmonichq.suggestions.PumpProfile
import com.harmonichq.suggestions.SuggestionInputs
import com.harmonichq.suggestions.SuggestionLimits
import com.harmonichq.ui.tuning.CorrectionNow
import com.harmonichq.ui.tuning.CorrectionStep
import com.harmonichq.ui.tuning.InTheWay
import com.harmonichq.ui.tuning.LowAlert
import com.jwoglom.controlx2.MainActivity
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.itemLruCache
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CGMGlucoseAlertSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQSleepScheduleResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQSleepScheduleResponse.SleepSchedule
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentEGVGuiDataResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog.BolusSource
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusRequestedMsg1HistoryLog
import io.mockk.mockk
import java.io.File
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * An overnight correction as the app runs it, over the app's own rounds and stores: a made-up pump and sensor in, the offer, the steps, the
 * notifications, the report and the kept reading out. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class OvernightCorrectionRoundTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val zone = TimeZone.getDefault()
    /** A Thursday evening, past by now. */
    private lateinit var evening: LocalDate
    private lateinit var now: Instant
    private var seq = 100L

    private val readings = mutableListOf<GlucoseReading>()
    private val feed = object : GlucoseFeed {
        override val changes = MutableStateFlow<GlucoseReading?>(null)
        override fun latest() = readings.lastOrNull()
        override fun since(sinceMs: Long) = if (feedFails) error("made up") else readings.filter { it.timeMs >= sinceMs }
    }
    private val onScreen = MutableStateFlow(false)
    private var connected = true
    private var bolusUnderWay: Boolean? = false
    private var carbsAsked: Int? = 0
    private var onBoard: Double? = 0.0
    private var eaten = listOf<Carbs>()
    private var preBolus: Boolean? = false
    private var delivered = listOf<Instant>()
    private var preBoluses = listOf<Instant>()
    /** A bolus sent from the phone is under way, or has no answer. */
    private var bolusSent = false
    private var basalHolds = true
    /** The pump's history, and the pre-boluses, cannot be read. */
    private var bolusesFail = false
    /** The pre-boluses alone cannot be. */
    private var preBolusesFail = false
    private var feedFails = false
    private var bolusId = 40
    /** The overnight basal's "Test tonight" stands. */
    private var basalOffered = false
    private var otherRound = false
    private var suggestionsEnded = 0
    private var correctionFactor: Double? = 40.0
    /** The higher of the one measured and the pump's, where they differ. */
    private var highestFactor: Double? = null
    private var basalFails = false
    private val asked = mutableListOf<String>()

    /** What the pump answers when it is asked for Control-IQ, and at each reading: null for nothing. */
    private var pumpSays: Boolean? = true
    /** The rate programmed, and what drives it: 1 the profile. */
    private var rate = 850
    private var source = 1
    /** What it gives, when that is not the rate programmed. */
    private var given: Int? = null

    private val pumpX2Log = PumpX2Log()
    @get:Rule
    val rule = createEmptyComposeRule()

    private lateinit var controlIq: ControlIqWatch
    private lateinit var rounds: TuningRounds
    private lateinit var pump: BedtimePump
    private lateinit var night: OvernightCorrectionRound

    @Before
    fun setUp() {
        mockk<Runnable>() // before the first database: the tests after this could not attach mockk to this JVM
        StoreOnAndroid.use()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        evening = LocalDate.now().minusDays(200).with(TemporalAdjusters.previousOrSame(DayOfWeek.THURSDAY))
        now = at(22, 32)
        BadHistory.newProcess()
        itemLruCache.evictAll()
        field(HarmonicData::class.java, "pumpClock").set(HarmonicData, null)
        Prefs(app).setCurrentPumpSid(SID)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        SQLiteDatabase.openOrCreateDatabase(HarmonicData.storeFile(app), null).use {
            it.execSQL("create table carb_entries (id integer primary key, t text not null, grams real, certainty text not null, source text not null, note text, created_at text not null)")
        }
        app.getSharedPreferences("harmonic-tuning", 0).edit().putBoolean("ask at bedtime correction", true).commit()
        evenings()
        newProcess()
        answers()
        mutedFrom(null)
        lowAlert()
        steady()
        measured()
    }

    @After
    fun tearDown() {
        ShadowLooper.idleMainLooper()
        BadHistory.newProcess()
        pumpX2Log.restore()
        endRounds()
        field(TuningRounds::class.java, "instance").set(null, null)
        forgetReadings()
        TimeZone.setDefault(zone)
    }

    /** The app's own store of readings, which an earlier test's process may have opened. */
    private fun forgetReadings() = field(Glucose::class.java, "store").set(null, null)

    /** A time of this night, by the clock: from noon on the evening's, before it the morning's. */
    private fun at(hour: Int, minute: Int = 0) = evening.plusDays(if (hour < 12) 1 else 0).atTime(hour, minute).toInstant(ZoneOffset.UTC)

    private fun field(of: Class<*>, name: String) = of.getDeclaredField(name).apply { isAccessible = true }

    private fun newProcess() {
        endRounds()
        controlIq = ControlIqWatch(ControlIqWatch.file(app), { connected }, { now }, { Duration.between(Instant.EPOCH, now) }, { HarmonicData.pumpClock(app) }, { if (connected) answers() })
        rounds = TuningRounds(app, controlIq, { _, _, _ -> error("a night logs nothing") }, {}, { now })
        field(TuningRounds::class.java, "instance").set(null, rounds)
        pump = OvernightBasalRound.pump(app, { now }) { asked += it.javaClass.simpleName }
        val own = OvernightBasalRound.sources(app)
        field(OvernightBasalRound::class.java, "instance").set(null, OvernightBasalRound(app, rounds, controlIq, pump, own) { now })
        night = OvernightCorrectionRound(
            app, rounds, controlIq, pump,
            OvernightCorrectionRound.Sources(RoundSources(
                CarbRiseTest.Sources(
                    feed, { connected }, { bolusUnderWay }, { carbsAsked }, { false }, { onBoard },
                    history = { SuggestionInputs(it, emptyList(), emptyList(), emptyList(), eaten, PumpProfile(listOf(ProfileSegment(0, 0.85, 40.0, 10.0, 110.0))), SuggestionLimits(10.0)) },
                    carbRatio = { null }, endSuggestion = { suggestionsEnded++ }, estimate = { null },
                ),
                pumpClock = { HarmonicData.pumpClock(app) }, preBolusPending = { preBolus }, otherRound = { otherRound },
                basal = { from, until -> if (basalFails) error("made up") else own.round.basal(from, until) }, correctionFactor = { correctionFactor },
            ), onScreen, { delivered }, { basalOffered },
                preBolus = { from, until -> if (bolusesFail || preBolusesFail) error("made up") else preBoluses.any { it in from..until } }, bolusSent = { bolusSent }, basalHolds = { basalHolds }, knownFactor = { highestFactor ?: correctionFactor }),
        ) { now }
        field(OvernightCorrectionRound::class.java, "instance").set(null, night)
    }

    private fun logs(at: Instant = now, grams: Double? = 20.0) =
        SQLiteDatabase.openDatabase(HarmonicData.storeFile(app).path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("insert into carb_entries (t, grams, certainty, source, note, created_at) values (?, ?, 'exact', 'manual', null, '')", arrayOf<Any?>(wall(at), grams))
        }

    private fun wall(at: Instant) = LocalDateTime.ofInstant(at, ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
    /** How far the pump's clock is ahead of the phone's, in seconds. */
    private var pumpAhead = 0L
    private fun pumpTime(at: Instant) = at.epochSecond - 1199145600L + pumpAhead

    private fun answers() {
        val on = pumpSays ?: return
        HarmonicData.pumpClockRead(app, pumpTime(now), now)
        controlIq.onPumpMessage(ControlIQInfoV2Response(on, 150, 1, 40, 0, 0, 0, 0, 0, 0, 0, 0))
    }

    /** Mute's Start, on the phone's clock; null for Mute off. */
    private fun mutedFrom(start: LocalTime?) = HarmonicSuggestions.settings(app).run { turnMute(start != null); if (start != null) muteFrom(start) }

    private fun lowAlert(on: Boolean = true, reading: Boolean = true) {
        pump.onPumpMessage(CGMGlucoseAlertSettingsResponse(200, 1, 60, 0, 70, if (on) 1 else 0, 30, 0))
        pump.onPumpMessage(CurrentEGVGuiDataResponse(pumpTime(now), 118, if (reading) 1 else 0, 0))
    }

    private fun keep(item: HistoryLogItem) = runBlocking { HistoryLogDatabase.getDatabase(app).historyLogDao().insert(item) }

    /** The pump's basal record, one every five minutes. */
    private fun basal() = ByteArray(26).let { b ->
        fun put(i: Int, v: Long, n: Int) = repeat(n) { b[i + it] = (v shr (8 * it)).toByte() }
        put(0, 279, 2); put(2, pumpTime(now), 4); put(6, seq, 4); put(10, source.toLong(), 2); put(14, if (source == 0) 0 else (given ?: rate).toLong(), 2); put(16, rate.toLong(), 2)
        keep(HistoryLogItem(seq, SID, 279, b, pumpTime(now), LocalDateTime.now(), LocalDateTime.now())); seq++
    }

    /** The pump's basal record of the evening until now, with its clock read as it began. */
    private fun evenings(then: () -> Unit = {}) { val until = now; now = at(20); HarmonicData.pumpClockRead(app, pumpTime(now), now); basal(); then(); now = until; basal() }

    private fun keep(type: Int, cargo: ByteArray) { keep(HistoryLogItem(seq, SID, type, cargo, pumpTime(now), LocalDateTime.now(), LocalDateTime.now())); seq++ }

    /** Two nights that measured the basal it has now, each with a small drift. */
    private fun measured(rate: Double = 0.85) = runBlocking {
        for (ago in listOf(3L, 2L)) rounds.add(
            Reading(
                ReadingSource.OVERNIGHT_BASAL_ROUND, TuningSetting.OVERNIGHT_BASAL, 1.0, ReadingUnit.MGDL_PER_HOUR, 1.0, at(0) - Duration.ofDays(ago), hours = 6.0,
                basal = listOf(BasalFrom(0, rate)), basalRate = rate, correctionFactor = 40.0,
            ),
        )
    }

    /** An hour of readings until now, all of them [mgdl]. */
    private fun steady(mgdl: Int = 236) { val until = now; for (m in 60L downTo 0 step 5) { now = until - Duration.ofMinutes(m); reads(mgdl) } }

    private fun bolusRecord(id: Int, status: Int, delivered: Int, by: BolusSource, later: Int) = keep(
        280, BolusDeliveryHistoryLog(pumpTime(now), seq, id, status, setOf(BolusDeliveryHistoryLog.BolusType.CORRECTION), by, 0, 2_500, later, 0, 0, delivered).cargo,
    )

    /** The pump begins a bolus, and says so in its history. */
    private fun begins(grams: Int = 0, by: BolusSource = BolusSource.GUI, later: Int = 0) {
        bolusId++
        keep(64, BolusRequestedMsg1HistoryLog.buildCargo(pumpTime(now), seq, bolusId, 0, false, grams, 236, 0f, 10_000))
        bolusRecord(bolusId, 1, 0, by, later)
    }

    /** It is over, with [delivered] of the 2.5 units given. */
    private fun over(delivered: Double = 2.5, by: BolusSource = BolusSource.GUI, later: Int = 0) {
        keep(20, BolusCompletedHistoryLog.buildCargo(pumpTime(now), seq, 3, bolusId, 0f, delivered.toFloat(), 2.5f))
        bolusRecord(bolusId, 0, (delivered * 1000).roundToInt(), by, later)
    }

    /** A bolus of 2.5 units, given in a minute. */
    private fun gives(grams: Int = 0, delivered: Double = 2.5, by: BolusSource = BolusSource.GUI, later: Int = 0) {
        begins(grams, by, later); now += Duration.ofMinutes(1); over(delivered, by, later); look()
    }

    /** The pump says, as it gives it, that it gives the last bolus begun. */
    private fun delivering() {
        val following = CoroutineScope(Dispatchers.Main).launch { rounds.follow() }
        ShadowLooper.idleMainLooper()
        rounds.onPumpMessage(CurrentBolusStatusResponse(1, bolusId, pumpTime(now), 2_500, BolusSource.GUI.id(), 1))
        val end = System.nanoTime() + 300_000_000
        while (System.nanoTime() < end) { ShadowLooper.idleMainLooper(); Thread.sleep(5) }
        following.cancel()
    }

    private fun reads(mgdl: Int) {
        readings += GlucoseReading(now.toEpochMilli(), mgdl.takeIf { it in 40..400 }, null, if (mgdl < 40) Bound.BELOW else if (mgdl > 400) Bound.ABOVE else Bound.NONE)
        feed.changes.value = readings.last()
    }

    /** Five minutes on: a reading, the pump's answers, its history, and a look. */
    private fun five(mgdl: Int?) {
        now += Duration.ofMinutes(5)
        if (connected) { answers(); basal(); lowAlert() }
        if (mgdl != null) reads(mgdl)
        look()
    }

    /** Glucose [hours] after the bolus: down 118 in 3 hours, and level. */
    private fun after(hours: Double) = (236 - 118 * (hours / 3).coerceIn(0.0, 1.0)).roundToInt()

    /** On to a time of the night, a reading every five minutes. */
    private fun until(time: Instant, glucose: (Double) -> Int? = ::after) {
        while (now + Duration.ofMinutes(5) <= time) five(glucose(Duration.between(bolusAt, now + Duration.ofMinutes(5)).toMinutes() / 60.0))
    }

    private val bolusAt get() = rounds.record.value.rounds.lastOrNull()?.let { runBlocking { rounds.boluses(it.since) }.first { b -> b.id == it.bolus }.at } ?: now

    private fun turns(controlIqOn: Boolean) { now += Duration.ofMinutes(1); pumpSays = controlIqOn; answers(); look() }
    private fun fetch() { runBlocking { TuningRounds.historyStored() }; look() }
    private val card get() = night.state.round
    private val report get() = night.state.report
    private val CorrectionNow.progress get() = notes.joinToString(" · ") { it.words }
    private fun start() = runBlocking { night.start() }
    private fun inTheWay() = runBlocking { night.check(); night.state.check!!.inTheWay }
    private fun did(what: () -> Unit) { what(); ShadowLooper.idleMainLooper(); look() }
    private fun asks() = did { night.askAtBedtime(true) }

    /** The round's own look, as [TuningRounds.follow] has it, then this one's. */
    private fun look() = if (bolusesFail) withoutHistory(app) { looks() } else looks()

    private fun looks() {
        runBlocking { rounds.takeOutCarbs() }
        val after = CoroutineScope(Dispatchers.Main).launch { night.look() }
        val end = System.nanoTime() + 10_000_000_000
        while (!after.isCompleted) {
            check(System.nanoTime() < end) { "never looked" }
            ShadowLooper.idleMainLooper()
            Thread.sleep(1)
        }
    }

    private fun woken() = shadowOf(app.getSystemService(AlarmManager::class.java)).peekNextScheduledAlarm()?.triggerAtMs?.let(Instant::ofEpochMilli)
    private fun posted(id: Int) = manager.activeNotifications.singleOrNull { it.id == id }?.notification
    private val round get() = posted(5309)
    private val offer get() = posted(5310)
    private val Notification.title get() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private val Notification.lines get() = extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString().lines()
    private val Notification.buttons get() = actions.orEmpty().map { it.title.toString() }
    private fun Notification.alerts() = flags and Notification.FLAG_ONLY_ALERT_ONCE == 0
    private fun Notification.press(name: String) = did { actions.single { it.title == name }.actionIntent.send() }

    /** Whether the phone made a sound since this was last asked. The notification is only posted again for something new. */
    private fun rang() = (round?.alerts() == true).also { manager.cancel(5309) }

    private fun later(minutes: Long) { now += Duration.ofMinutes(minutes); answers(); look() }

    /** Turn Control-IQ on: at once, and every 15 minutes. */
    private fun sounds() {
        assertEquals("Turn Control-IQ on", card!!.says)
        assertEquals("Turn Control-IQ on", round!!.title)
        assertTrue("at once", rang())
        later(14)
        assertFalse("not before 15 minutes", rang())
        assertEquals("the phone wakes for it", now + Duration.ofMinutes(1), woken())
        later(1)
        assertTrue("every 15 minutes", rang())
        later(15)
        assertTrue(rang())
    }

    /** Turn Control-IQ on, with nothing heard. */
    private fun silent() {
        assertEquals("Turn Control-IQ on", card!!.says)
        assertEquals("Turn Control-IQ on", round!!.title)
        assertEquals(listOf("Dismiss"), round!!.buttons)
        assertFalse(rang())
        repeat(3) { later(15); assertFalse(rang()) }
    }

    private fun gone() { assertNull(card); assertNull(round); assertNull(report) }

    // To each step

    private fun bolused() { assertTrue(start()); gives(); assertEquals("Turn Control-IQ off", card!!.says) }
    /** Waiting for morning, with the bolus at 10:32 PM and Control-IQ off two minutes later. */
    private fun waiting() { assertNull(inTheWay()); bolused(); turns(controlIqOn = false); assertEquals(CorrectionStep.Morning, card!!.step) }

    /** 6 AM, with the pump's history of it read. */
    private fun morning() { until(at(6)); five(after(9.0)); fetch() }

    // Bedtime, and the offer

    @Test
    fun `the offer says what the pump's low alert is, and opens the start panel`() {
        look()
        assertTrue(night.state.offered)
        assertEquals("Test tonight", offer!!.title)
        assertEquals(listOf("Overnight correction", "236 · On board 0.00 U", "Control-IQ off overnight", "Low alert: Pump, under 70"), offer!!.lines)
        assertEquals(listOf("Start", "Dismiss"), offer!!.buttons)
        assertTrue(offer!!.alerts())
        assertEquals(OvernightCorrectionRound.START, shadowOf(offer!!.actions.first().actionIntent).savedIntent.extras!!.keySet().single())
        lowAlert(on = false); look()
        assertEquals("Low alert: Off on pump", offer!!.lines.last())
        assertFalse(offer!!.alerts())
        lowAlert(reading = false); look()
        assertEquals("Low alert: Unknown", offer!!.lines.last())
        assertEquals(LowAlert.Unknown, night.state.lowAlert)
    }

    @Test
    fun `bedtime is an hour either side of Mute's start, no sooner than 10 PM, and leaves five hours`() {
        fun offered(h: Int, m: Int = 0): Boolean { now = at(h, m); readings.clear(); steady(); answers(); lowAlert(); basal(); look(); return night.state.offered }
        // His pump's Sleep is another time, which says nothing here (#377).
        val two = SleepSchedule(1, 127, 2 * 60, 7 * 60)
        pump.onPumpMessage(ControlIQSleepScheduleResponse(two, two, two, two))
        mutedFrom(LocalTime.of(21, 30))
        assertFalse(offered(21, 59))
        assertTrue(offered(22))
        assertTrue(offered(22, 30))
        assertFalse(offered(22, 31))
        mutedFrom(LocalTime.of(0, 30))
        assertFalse(offered(23, 29))
        assertTrue(offered(23, 30))
        assertTrue(offered(1))
        assertFalse(offered(1, 1))
        mutedFrom(null)
        assertFalse("Mute off", offered(21, 59))
        assertTrue(offered(22))
        assertTrue(offered(0))
        assertFalse(offered(0, 1))
        assertTrue("ControlIQSleepScheduleRequest" !in asked)
    }

    /** The pump's clock 40 seconds ahead, then the phone taken two time zones west. */
    @Test
    fun `bedtime follows the phone's clock, and the five hours the pump's`() {
        fun offered(h: Int, m: Int = 0): Boolean { now = at(h, m); readings.clear(); steady(); answers(); lowAlert(); basal(); look(); return night.state.offered }
        pumpAhead = 40
        mutedFrom(LocalTime.of(1, 0))
        assertFalse("not as with Mute off", offered(23, 30))
        assertTrue(offered(0, 30))
        pumpAhead = 2 * 3600
        mutedFrom(LocalTime.of(21, 30))
        assertFalse(offered(20, 29))
        assertTrue(offered(20, 30))
        assertTrue(offered(22, 30))
        assertFalse(offered(22, 31))
        mutedFrom(LocalTime.of(22, 45))
        assertTrue(offered(23))
        assertFalse("1 AM on the pump", offered(23, 1))
    }

    @Test
    fun `it is off until he turns it on, and apart from the overnight basal's`() {
        did { night.askAtBedtime(false) }
        assertNull(offer)
        assertFalse(night.state.offered)
        OvernightBasalRound.of(app).askAtBedtime(true); ShadowLooper.idleMainLooper(); look()
        assertFalse(night.state.asksAtBedtime)
        assertNull(offer)
        did { night.askAtBedtime(true) }
        assertTrue(night.state.offered)
        did(night::dismissOffer)
        assertFalse(night.state.offered)
        assertNull(offer)
    }

    @Test
    fun `what stands in the way is named, and nothing starts`() {
        fun blocked(by: InTheWay, set: () -> Unit, undo: () -> Unit) {
            set()
            assertEquals(by, inTheWay())
            assertFalse(start())
            gone()
            look()
            assertFalse(night.state.offered)
            undo()
            assertNull(inTheWay())
        }
        blocked(InTheWay("Carbs needed", "15 g"), { carbsAsked = 15 }, { carbsAsked = 0 })
        blocked(InTheWay("On board", "0.31 U"), { onBoard = 0.31 }, { onBoard = 0.3 })
        blocked(InTheWay("Pump not connected"), { connected = false }, { connected = true; answers(); lowAlert() })
        blocked(InTheWay("Bolus running"), { bolusUnderWay = true }, { bolusUnderWay = false })
        blocked(InTheWay("Pre-bolus", "Pending"), { preBolus = true }, { preBolus = false })
        blocked(InTheWay("Overnight basal", "Outside range"), { basalHolds = false }, { basalHolds = true })
        blocked(InTheWay("Blood sugar", "180"), { reads(180) }, { readings.removeLast() })
        blocked(InTheWay("Blood sugar", ">400"), { reads(401) }, { readings.removeLast() })
        val steady = readings.toList()
        blocked(InTheWay("Blood sugar", "Falling"), { readings.clear(); (0..12).forEach { readings += GlucoseReading((now - Duration.ofMinutes(60L - 5 * it)).toEpochMilli(), 290 - 4 * it, null, Bound.NONE) } }, { readings.clear(); readings += steady })
        readings.clear(); steady(181)
        assertNull("the least there is", inTheWay())
        onBoard = null
        assertFalse(start())
        onBoard = 0.0; otherRound = true
        assertFalse(start())
        otherRound = false; lowAlert(on = false)
        assertFalse("nothing else would wake him", start())
        lowAlert(reading = false)
        assertFalse(start())
        lowAlert()
        assertTrue(start())
        assertFalse("one at a time", start())
    }

    // The steps

    @Test
    fun `a night goes from Start to a counted reading, and is silent until he is up`() {
        assertTrue(start())
        assertEquals(1, suggestionsEnded)
        assertNull("the offer is over", offer)
        assertTrue(night.pausesBoluses)
        assertEquals("Overnight correction · Step 1 of 4", card!!.title)
        assertEquals("Bolus the correction", card!!.says)
        assertEquals("Bolus the correction", round!!.title)
        assertTrue(rang())
        assertNull("no round yet", rounds.record.value.running)
        begins(); look()
        assertEquals("until it is in", "Bolus the correction", card!!.says)
        now += Duration.ofMinutes(1); over(); look()
        assertEquals("Turn Control-IQ off", card!!.says)
        assertTrue(rang())
        turns(controlIqOn = false)
        assertEquals("Waiting for morning", card!!.says)
        assertFalse(rang())
        until(at(1, 35))
        assertEquals("3 of 7 h · Drop 118 mg/dL", card!!.progress)
        until(at(5, 58))
        assertFalse(rang())
        assertEquals("the phone wakes for morning", at(6), woken())
        now = at(6); answers(); reads(118); look()
        assertEquals("Turn Control-IQ on", card!!.says)
        silent()
        assertEquals("history is still to come", false, report!!.ready)
        five(118); fetch()
        val r = report!!.measured!!
        assertEquals(118.0, r.drop, 2.0)
        assertEquals(47.0, r.night.value, 1.0)
        did { night.save(false) }
        val reading = rounds.record.value.readings(TuningSetting.CORRECTION_FACTOR).single()
        assertEquals(ReadingSource.OVERNIGHT_CORRECTION_ROUND, reading.source)
        assertEquals(ReadingUnit.MGDL_PER_UNIT, reading.unit)
        assertEquals(1.0, reading.weight, 0.0)
        assertEquals(2.5, reading.units!!, 1e-9)
        assertEquals(7.4, reading.hours!!, 0.1)
        turns(controlIqOn = true)
        gone()
        assertFalse(night.pausesBoluses)
        assertFalse(OvernightCorrectionRound.file(app).exists())
    }

    @Test
    fun `with Control-IQ off before the bolus it measures from the bolus`() {
        assertTrue(start())
        turns(controlIqOn = false)
        assertEquals("Bolus the correction", card!!.says)
        gives()
        assertEquals("Waiting for morning", card!!.says)
        morning()
        assertEquals(47.0, report!!.measured!!.night.value, 1.0)
    }

    @Test
    fun `Control-IQ's own bolus is never his, and its units are in the reading`() {
        assertTrue(start())
        gives(delivered = 0.4, by = BolusSource.CONTROL_IQ_AUTO_BOLUS)
        assertEquals("Bolus the correction", card!!.says)
        gives(); turns(controlIqOn = false)
        assertEquals("Waiting for morning", card!!.says)
        morning()
        did { night.save(false) }
        assertEquals(2.9, rounds.record.value.readings(TuningSetting.CORRECTION_FACTOR).single().units!!, 0.02)
    }

    @Test
    fun `step 1 lapses in 30 minutes, or at 1 AM, and with no bolus is silent`() {
        assertTrue(start()); rang()
        assertEquals(now + Duration.ofMinutes(30), woken())
        now += Duration.ofMinutes(30); pumpSays = false; answers(); reads(236); look()
        silent()
        assertNull(report)
        turns(controlIqOn = true); gone()
        mutedFrom(LocalTime.MIDNIGHT); again(at(0, 50))
        assertTrue(start()); rang()
        assertEquals(at(1), woken())
        now = at(1); pumpSays = false; answers(); reads(236); look()
        silent()
    }

    @Test
    fun `a bolus begun after step 1 was over is late, and sounds`() {
        assertTrue(start()); rang()
        pumpSays = false
        now = at(23, 4); begins(); now += Duration.ofMinutes(1); over(); answers(); reads(236); look()
        sounds()
        assertNull(rounds.record.value.running)
    }

    @Test
    fun `step 2 lapses 30 minutes after the bolus, and sounds`() {
        bolused(); rang()
        val at = now - Duration.ofMinutes(1) + Duration.ofMinutes(30)
        assertEquals(at, woken())
        while (now + Duration.ofMinutes(5) < at) five(230)
        assertEquals("Turn Control-IQ off", card!!.says)
        now = at; pumpSays = null; look()
        now += Duration.ofMinutes(12); look()
        assertEquals("Control-IQ Unknown", card!!.warning)
        sounds()
    }

    @Test
    fun `what makes it unsafe before Control-IQ is off ends it, and with a bolus in it sounds`() {
        val unsafe = mapOf<String, () -> Unit>(
            "falling" to { readings.clear(); (0..12).forEach { readings += GlucoseReading((now - Duration.ofMinutes(60L - 5 * it)).toEpochMilli(), 290 - 4 * it, null, Bound.NONE) } },
            "under 70" to { reads(69) }, "LOW" to { reads(39) }, "HIGH" to { reads(401) }, "Carbs needed" to { carbsAsked = 15 }, "the low alert off" to { lowAlert(on = false) },
        )
        for ((name, set) in unsafe) for (bolus in listOf(false, true)) {
            if (bolus) bolused() else assertTrue(start())
            rang(); pumpSays = false; set(); look(); now += Duration.ofSeconds(10); answers(); look()
            assertEquals(name, "Turn Control-IQ on", card!!.says)
            assertEquals("$name, bolus $bolus", bolus, rang())
            assertNull(name, rounds.record.value.running)
            again()
        }
        assertTrue(start()); reads(180); look(); now += Duration.ofMinutes(1); look()
        gone()
        again()
        steady(183); bolused(); reads(179); look()
        assertEquals("it comes down once he has bolused", "Turn Control-IQ off", card!!.says)
    }

    @Test
    fun `it does not measure while the low alert or carbs needed is unknown, and after a restart waits for them`() {
        bolused()
        newProcess(); pumpSays = false; answers(); look()
        assertEquals("Turn Control-IQ off", card!!.says)
        assertNull(rounds.record.value.running)
        now += Duration.ofMinutes(5); carbsAsked = null; reads(230); lowAlert(); answers(); look()
        assertNull(rounds.record.value.running)
        carbsAsked = 0; look()
        assertEquals("Waiting for morning", card!!.says)
        again()
        bolused()
        newProcess(); pumpSays = false; answers(); look(); rang()
        now += Duration.ofMinutes(6); reads(230); answers(); look()
        assertEquals("Turn Control-IQ on", card!!.says)
        now += Duration.ofSeconds(10); answers(); look()
        assertTrue(rang())
    }

    // How it ends

    /** Every way a night ends, at each step, against everything the pump can say. */
    @Test
    fun `however it ends, it asks for Control-IQ unless the pump says on, and before a bolus sounds only for him`() {
        val pump = mapOf(
            "On" to { pumpSays = true }, "Off" to { pumpSays = false }, "no answer" to { pumpSays = null },
            "not connected" to { pumpSays = null; connected = false },
        )
        val his = mapOf(
            "X" to { did(night::end) }, "carbs" to { logs() }, "a bolus with carbs" to { gives(grams = 20) }, "a pre-bolus" to { preBoluses = listOf(now) },
            "a canceled bolus" to { gives(delivered = 1.0) }, "an extended bolus" to { gives(later = 1_000) },
        )
        fun check(name: String, says: String, sound: Boolean, measured: Boolean) {
            now += Duration.ofSeconds(10); answers(); look()
            val heard = rang()
            // An old answer is good for 11 minutes: until then the pump has only not said otherwise.
            if (says != "On" && says != "Off") { now += Duration.ofMinutes(12); look() }
            if (says == "On") {
                assertNull(name, card); assertNull(name, round); assertFalse(name, night.pausesBoluses)
            } else {
                assertEquals(name, "Turn Control-IQ on", card!!.says)
                assertEquals(name, if (says == "Off") "Control-IQ Off" else "Control-IQ Unknown", card!!.warning)
                assertTrue(name, night.pausesBoluses)
                assertEquals(name, sound, heard)
                later(15)
                assertEquals("$name, again", sound, rang())
            }
            assertEquals("$name, its report", measured, report != null)
            preBoluses = emptyList()
            again()
        }
        for ((says, set) in pump) {
            for ((way, end) in his) {
                assertTrue(start()); rang(); set(); end(); look()
                check("$way at step 1, $says", says, sound = true, measured = false)
                bolused(); rang(); set(); end(); look()
                check("$way at step 2, $says", says, sound = true, measured = false)
                waiting(); until(at(1)); rang(); set(); end(); look()
                check("$way at step 3, $says", says, sound = true, measured = true)
            }
            assertTrue(start()); rang(); set(); now += Duration.ofMinutes(30); look()
            check("a lapse at step 1, $says", says, sound = false, measured = false)
            bolused(); rang(); set(); now += Duration.ofMinutes(30); look()
            check("a lapse at step 2, $says", says, sound = true, measured = false)
            waiting(); until(at(5, 55)); rang(); set(); now = at(6); look()
            check("6 AM, $says", says, sound = false, measured = true)
        }
    }

    @Test
    fun `a bolus found late sounds when it is found, and one with no answer at once`() {
        fun lapse() { assertTrue(start()); rang(); pumpSays = false; now += Duration.ofMinutes(30); answers(); reads(236); look() }
        lapse()
        assertFalse(rang())
        later(15); assertFalse(rang())
        val then = now; now = at(22, 40); begins(); over(); now = then + Duration.ofMinutes(1); look()
        assertTrue(rang())
        later(15); assertTrue(rang())
        again()
        assertTrue(start()); bolusSent = true; look(); bolusSent = false
        rang(); pumpSays = false; now += Duration.ofMinutes(30); answers(); reads(236); look()
        assertTrue("it may be in", rang())
        again()
        lapse(); assertFalse(rang())
        logs(at(22, 45)); later(1)
        assertTrue("carbs too", rang())
    }

    @Test
    fun `history that cannot be read stops no ending, and nobody can tell whether he bolused`() {
        assertTrue(start()); rang(); pumpSays = false; answers()
        bolusesFail = true
        now += Duration.ofMinutes(30); reads(236); answers(); look()
        assertEquals("Turn Control-IQ on", card!!.says)
        assertTrue(rang())
        bolusesFail = false
        again()
        bolused(); rang(); pumpSays = false; bolusesFail = true
        now += Duration.ofMinutes(3); answers(); look()
        assertNull("not measured on what cannot be read", rounds.record.value.running)
        now += Duration.ofMinutes(27); reads(236); answers(); look()
        assertEquals("Turn Control-IQ on", card!!.says)
        assertTrue(rang())
        bolusesFail = false
    }

    @Test
    fun `with no bolus in the history, carbs or pre-boluses that cannot be read for 6 minutes end step 1 with a sound`() {
        fun carbLog(from: String, to: String) = SQLiteDatabase.openDatabase(HarmonicData.storeFile(app).path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("alter table $from rename to $to") }
        val fails = mapOf<String, (Boolean) -> Unit>(
            "pre-boluses" to { preBolusesFail = it }, "carbs" to { if (it) carbLog("carb_entries", "away") else carbLog("away", "carb_entries") },
        )
        for ((what, fail) in fails) for (late in listOf(false, true)) {
            assertTrue(what, start()); rang(); pumpSays = false; fail(true)
            five(236)
            assertEquals(what, "Bolus the correction", card!!.says)
            // The phone may sleep past the step's own time too.
            now += Duration.ofMinutes(if (late) 25 else 1); reads(236); answers(); lowAlert(); look()
            now += Duration.ofMinutes(5); reads(236); answers(); lowAlert(); look()
            assertEquals(what, "Turn Control-IQ on", card!!.says)
            assertTrue("$what, late $late", rang())
            fail(false)
            again()
        }
    }

    @Test
    fun `what could not be read one night does not end the next`() {
        assertTrue(start()); preBolusesFail = true; five(236)
        did(night::end); preBolusesFail = false
        evening = evening.plusDays(1); now = at(22, 32); readings.clear(); evenings(); answers(); lowAlert(); steady(); look()
        preBolusesFail = true
        assertTrue(start())
        assertEquals("Bolus the correction", card!!.says)
        five(236)
        assertEquals("Bolus the correction", card!!.says)
    }

    @Test
    fun `X and carbs end it at each step with the pump's history unreadable, and it sounds`() {
        val steps = mapOf<String, () -> Unit>("step 1" to { assertTrue(start()) }, "step 2" to { bolused() }, "step 3" to { waiting(); until(at(1)) })
        for ((way, end) in mapOf("X" to { did(night::end) }, "carbs" to { logs() })) for ((step, to) in steps) {
            val name = "$way at $step"
            to(); rang(); pumpSays = false; bolusesFail = true
            end(); look(); now += Duration.ofSeconds(10); answers(); look()
            assertEquals(name, "Turn Control-IQ on", card!!.says)
            assertTrue(name, rang())
            later(15)
            assertTrue("$name, again", rang())
            assertNull(name, rounds.record.value.running)
            assertEquals("$name, its report", if (step == "step 3") false else null, report?.ready)
            bolusesFail = false
            again()
        }
    }

    @Test
    fun `a second bolus while the pump's history cannot be read ends it by the pump's own word, or once it can be`() {
        fun second(live: Boolean) {
            rang(); pumpSays = false; answers(); bolusesFail = true
            begins(); if (live) delivering(); now += Duration.ofMinutes(1); over(); look()
        }
        bolused(); second(live = false)
        assertEquals("nothing says so yet", "Turn Control-IQ off", card!!.says)
        assertNull("and it is not measured", rounds.record.value.running)
        bolusesFail = false; look(); now += Duration.ofSeconds(10); answers(); look()
        assertEquals("Turn Control-IQ on", card!!.says)
        assertTrue(rang())
        assertNull(report)
        again()
        waiting(); until(at(1)); second(live = true)
        assertEquals("Turn Control-IQ on", card!!.says)
        assertTrue(rang())
        bolusesFail = false
        again()
        waiting(); until(at(1)); second(live = false)
        assertEquals("Waiting for morning", card!!.says)
        assertFalse(rang())
        bolusesFail = false; look()
        assertEquals("Turn Control-IQ on", card!!.says)
        assertTrue(rang())
    }

    @Test
    fun `a second bolus that history shows only after 6 AM still ends it when it was given`() {
        waiting(); until(at(1)); rang(); val second = now; bolusesFail = true
        gives(); until(at(5, 58)); now = at(6); answers(); reads(118); look()
        assertEquals("Turn Control-IQ on", card!!.says)
        assertFalse(rang())
        bolusesFail = false; look()
        assertTrue("he had bolused", rang())
        five(118); five(118); fetch()
        assertEquals(Ending(EndedBy.BOLUS, second), rounds.record.value.rounds.single().ending)
        assertEquals("Bolus", report!!.spoiled!!.reason)
    }

    @Test
    fun `a night whose history cannot be read at 6 AM still ends, and is worked out once it can be`() {
        waiting(); until(at(5, 55)); rang(); bolusesFail = true
        now = at(6); answers(); reads(118); look()
        assertEquals("Turn Control-IQ on", card!!.says)
        assertFalse(rang())
        assertFalse(report!!.ready)
        bolusesFail = false
        five(118); fetch()
        assertNull(report!!.spoiled)
        assertEquals(47.0, report!!.measured!!.night.value, 1.0)
    }

    @Test
    fun `after 6 AM his first bolus or carbs set off the sound, and Control-IQ's own do not`() {
        waiting(); morning()
        silent()
        gives(by = BolusSource.CONTROL_IQ_AUTO_BOLUS)
        assertFalse(rang())
        logs(); look()
        assertTrue(rang())
        round?.press("Dismiss") ?: run { later(15); round!!.press("Dismiss") }
        rang(); later(15)
        assertFalse(rang())
        assertEquals("Turn Control-IQ on", card!!.says)
    }

    @Test
    fun `it goes on where it was after a restart, and from its round when its own file is lost`() {
        assertTrue(start()); newProcess(); lowAlert(); look()
        assertEquals("Bolus the correction", card!!.says)
        gives(); newProcess(); lowAlert(); look()
        assertEquals("Turn Control-IQ off", card!!.says)
        turns(controlIqOn = false); until(at(2)); newProcess(); look()
        assertEquals("Waiting for morning", card!!.says)
        for (spoil in listOf<(File) -> Unit>({ it.delete() }, { it.writeText("{") })) {
            spoil(OvernightCorrectionRound.file(app)); newProcess(); look()
            assertEquals("Waiting for morning", card!!.says)
            assertEquals("3 of 7 h · Drop 118 mg/dL", card!!.progress)
        }
        morning()
        OvernightCorrectionRound.file(app).delete(); newProcess(); look()
        assertEquals(47.0, report!!.measured!!.night.value, 1.0)
    }

    @Test
    fun `a round kept by the record alone is found again, and one whose record is lost sounds`() {
        bolused()
        val before = OvernightCorrectionRound.file(app).readText()
        turns(controlIqOn = false)
        OvernightCorrectionRound.file(app).writeText(before); newProcess(); look()
        assertEquals("Waiting for morning", card!!.says)
        assertEquals(1, rounds.record.value.rounds.size)
        TuningRounds.file(app).delete(); newProcess(); rang(); look(); now += Duration.ofSeconds(10); answers(); look()
        assertEquals("Turn Control-IQ on", card!!.says)
        assertTrue(rang())
    }

    @Test
    fun `gone with Control-IQ on, it is watched for 30 minutes`() {
        bolused(); rang(); did(night::end); now += Duration.ofSeconds(10); answers(); look()
        gone()
        assertFalse(night.pausesBoluses)
        pumpSays = false; later(5)
        assertEquals("Turn Control-IQ on", card!!.says)
        assertTrue(rang())
    }

    // With something not readable

    @Test
    fun `a bolus the pump was seen giving is the round's own with no history, and step 1 asks for no other`() {
        assertTrue(start()); rang(); bolusesFail = true
        begins(); delivering(); look()
        assertTrue("Bolus ends it now", card!!.bolusEnds)
        now += Duration.ofMinutes(5); reads(236); answers(); lowAlert(); look()
        assertEquals("Turn Control-IQ off", card!!.says)
        turns(controlIqOn = false)
        assertNull("not measured on what cannot be read", rounds.record.value.running)
        over(); bolusesFail = false; look()
        assertEquals("Waiting for morning", card!!.says)
    }

    @Test
    fun `step 1 does not go on asking for a bolus while nobody can tell whether he has given it, and goes with a sound`() {
        assertTrue(start()); rang(); pumpSays = false; bolusesFail = true
        look()
        assertEquals("Bolus the correction", card!!.says)
        now += Duration.ofMinutes(5); reads(236); answers(); lowAlert(); look()
        assertEquals("Bolus the correction", card!!.says)
        now += Duration.ofMinutes(1); answers(); lowAlert(); look()
        now += Duration.ofSeconds(10); answers(); look()
        assertEquals("Turn Control-IQ on", card!!.says)
        assertTrue(rang())
        bolusesFail = false
    }

    @Test
    fun `without the readings nothing begins to measure, and steps 1 and 2 go once the last is old`() {
        for (bolus in listOf(false, true)) {
            if (bolus) bolused() else assertTrue(start())
            rang(); feedFails = true
            pumpSays = false; answers(); look()
            assertEquals(if (bolus) "Turn Control-IQ off" else "Bolus the correction", card!!.says)
            assertNull(rounds.record.value.running)
            now += Duration.ofMinutes(16); answers(); lowAlert(); look(); now += Duration.ofSeconds(10); answers(); look()
            assertEquals("Turn Control-IQ on", card!!.says)
            assertEquals("bolus $bolus", bolus, rang())
            feedFails = false
            again()
        }
    }

    @Test
    fun `a night whose readings cannot be read at 6 AM still ends, and is worked out once they can be`() {
        waiting(); until(at(5, 55)); feedFails = true
        until(at(6, 5)); fetch()
        assertEquals("Turn Control-IQ on", card!!.says)
        assertFalse(report!!.ready)
        feedFails = false; look()
        assertEquals(47.0, report!!.measured!!.night.value, 1.0)
    }

    @Test
    fun `with no service it looks again when a look fails, and each minute while the app is open`() {
        waiting(); until(at(1, 20)); newProcess(); answers(); lowAlert(); feedFails = true
        fun minute() { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1)); repeat(100) { ShadowLooper.idleMainLooper(); Thread.sleep(2) } }
        val following = CoroutineScope(Dispatchers.Main).launch { night.followOnScreen() }
        try {
            minute(); assertEquals("2 of 7 h", card!!.progress)
            feedFails = false; minute()
            assertTrue(card!!.progress, card!!.progress.startsWith("2 of 7 h · Drop"))
            now = at(1, 40); minute(); assertTrue("not on screen", card!!.progress.startsWith("2 of 7 h"))
            onScreen.value = true; minute(); assertTrue(card!!.progress, card!!.progress.startsWith("3 of 7 h"))
        } finally {
            following.cancel()
        }
    }

    @Test
    fun `of the two offers the overnight basal's stands, on Now and as a notification`() {
        basalOffered = true; look()
        assertFalse(night.state.offered); assertNull(offer)
        basalOffered = false; look()
        assertTrue(night.state.offered); assertEquals("Test tonight", offer!!.title)
    }

    // In the running app, with this night in it

    /** The app open on Now; with [restarted] its process is a new one. Its service does not run here: [look] stands in for it. */
    private fun <T> inApp(restarted: Boolean = false, what: (ActivityScenario<MainActivity>) -> T): T {
        if (restarted) { val alert = connected; newProcess(); if (alert) { answers(); lowAlert() } }
        return openApp(what)
    }

    private fun onNow(words: String) = rule.onAllNodesWithText(words).fetchSemanticsNodes().size

    /** What Now and the notification ask of him is the same, or there is neither. */
    private fun asksFor(name: String, step: CorrectionStep?) {
        rule.waitForIdle()
        listOf("Bolus the correction", "Turn Control-IQ off", "Waiting for morning", "Turn Control-IQ on").forEachIndexed { i, s -> assertEquals("$name: $s on Now", if (step?.ordinal == i) 1 else 0, onNow(s)) }
        assertEquals("$name: the notification", card?.says, round?.title)
        val running = step != null && step != CorrectionStep.ControlIqOn
        rule.onNodeWithContentDescription("End round").run { if (running) assertExists() else assertDoesNotExist() }
        assertEquals("$name: Ends round", if (!running) 0 else if (step == CorrectionStep.Bolus) 1 else 2, rule.onAllNodesWithText("Ends round", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    private fun to(step: CorrectionStep) { when (step) { CorrectionStep.Bolus -> assertTrue(start()); CorrectionStep.ControlIqOff -> bolused(); else -> { waiting(); until(at(1)) } } }

    private val says = mapOf(
        "On" to { pumpSays = true }, "Off" to { pumpSays = false }, "no answer" to { pumpSays = null }, "not connected" to { pumpSays = null; connected = false },
    )

    /** Each ending of [step] against all the pump can say, with the app open and once more after a restart. */
    private fun walk(step: CorrectionStep, vararg more: Pair<String, () -> Unit>) {
        val ends = mapOf<String, () -> Unit>(
            "X" to { rule.onNodeWithContentDescription("End round").performClick(); rule.onNodeWithText("End").performClick(); ShadowLooper.idleMainLooper() },
            "carbs" to { logs() }, *more,
        )
        for ((pump, set) in says) for ((way, end) in ends) {
            val name = "$way at $step, $pump"
            val asked = if (pump == "On") null else CorrectionStep.ControlIqOn
            to(step)
            inApp { asksFor(name, step) }
            inApp(restarted = true) {
                look(); asksFor("$name, restarted", step)
                set(); end(); look()
                now += Duration.ofSeconds(10); answers(); look()
                // An old answer is good for 11 minutes.
                if (pumpSays == null) { now += Duration.ofMinutes(12); look() }
                asksFor("$name, ended", asked)
                if (asked != null) rule.onNodeWithContentDescription("Home, 1 waiting").assertExists()
            }
            inApp(restarted = true) {
                look(); asksFor("$name, ended and restarted", asked)
                connected = true; pumpSays = true; answers(); look()
                asksFor("$name, then on", null)
            }
            preBoluses = emptyList()
            again()
        }
    }

    private fun falls() { readings.clear(); (0..12).forEach { readings += GlucoseReading((now - Duration.ofMinutes(60L - 5 * it)).toEpochMilli(), 290 - 4 * it, null, Bound.NONE) } }
    private val unsafe = arrayOf<Pair<String, () -> Unit>>(
        "falling" to { falls() }, "low" to { reads(69) }, "Carbs needed" to { carbsAsked = 15 }, "the low alert off" to { lowAlert(on = false) }, "30 minutes" to { now += Duration.ofMinutes(30); reads(236) },
    )

    @Test
    fun `however step 1 ends, Now and the notification ask for Control-IQ unless the pump says on, after a restart too`() = walk(
        CorrectionStep.Bolus, "a bolus with carbs" to { gives(grams = 20) }, "a pre-bolus" to { preBoluses = listOf(now) }, "a canceled bolus" to { gives(delivered = 1.0) },
        "an extended bolus" to { gives(later = 1_000) }, *unsafe,
    )

    @Test
    fun `however step 2 ends, Now and the notification ask for Control-IQ unless the pump says on, after a restart too`() = walk(CorrectionStep.ControlIqOff, "a second bolus" to { gives() }, *unsafe)

    @Test
    fun `however step 3 ends, Now and the notification ask for Control-IQ unless the pump says on, after a restart too`() = walk(CorrectionStep.Morning, "a second bolus" to { gives() }, "6 AM" to { now = at(6); reads(118) })

    @Test
    fun `the 1 AM limit takes step 1 to its last step on Now too, unless the pump says on, after a restart too`() {
        for ((pump, set) in says) {
            val asked = if (pump == "On") null else CorrectionStep.ControlIqOn
            mutedFrom(LocalTime.MIDNIGHT); again(at(0, 50)) // Bedtime is midnight, and 10 minutes are left.
            assertTrue(pump, start())
            inApp {
                asksFor("before, $pump", CorrectionStep.Bolus)
                set(); now = at(1); reads(236); answers(); look()
                now += Duration.ofSeconds(10); answers(); look()
                if (pumpSays == null) { now += Duration.ofMinutes(12); look() }
                asksFor("1 AM, $pump", asked)
            }
            inApp(restarted = true) { look(); asksFor("1 AM, $pump, restarted", asked) }
        }
    }

    @Test
    fun `with notifications off Now says so at each step and still asks for Control-IQ, and the notification comes once they are on`() {
        for ((pump, set) in says) for (step in CorrectionStep.entries - CorrectionStep.ControlIqOn) {
            val name = "$step, $pump"
            fun off(asked: String) { rule.waitForIdle(); assertEquals(name, 1, onNow(asked)); rule.onNodeWithText("Notifications off", substring = true).assertExists(name); assertNull(name, round) }
            to(step)
            shadowOf(manager).setNotificationsEnabled(false); manager.cancelAll(); look()
            inApp(restarted = true) {
                look(); off(card!!.says)
                set(); did(night::end)
                now += Duration.ofSeconds(10); answers(); look()
                if (pumpSays == null) { now += Duration.ofMinutes(12); look() }
                if (pump == "On") { rule.waitForIdle(); assertNull(name, card) } else off("Turn Control-IQ on")
                shadowOf(manager).setNotificationsEnabled(true); look()
                asksFor("$name, on again", if (pump == "On") null else CorrectionStep.ControlIqOn)
                if (pump != "On") assertTrue("$name, heard", rang())
            }
            connected = true
            again()
        }
    }

    /** Control-IQ may be off: nothing that cannot be read takes the round off Now, or keeps it from its last step. */
    @Test
    fun `with the readings or the history not readable, it is on Now after a restart and still ends`() {
        val fails = mapOf("readings" to { on: Boolean -> feedFails = on }, "history" to { on: Boolean -> bolusesFail = on })
        val ends = mapOf<String, (CorrectionStep) -> Unit>("X" to { did(night::end) }, "carbs" to { logs(); look() }, "its time" to { now = if (it == CorrectionStep.Morning) at(6) else now + Duration.ofMinutes(30); look() })
        for ((what, fail) in fails) for ((pump, set) in says) for (step in CorrectionStep.entries - CorrectionStep.ControlIqOn) for ((way, end) in ends) {
            val name = "$way at $step, $pump, no $what"
            to(step); fail(true)
            inApp(restarted = true) {
                look(); asksFor(name, step)
                set(); end(step)
                now += Duration.ofSeconds(10); answers(); look()
                if (pumpSays == null) { now += Duration.ofMinutes(12); look() }
                asksFor("$name, ended", if (pump == "On") null else CorrectionStep.ControlIqOn)
            }
            fail(false); connected = true
            again()
        }
    }

    /** With the service not running, as without the phone's Bluetooth permission, nothing else would look. */
    @Test
    fun `the app opened again shows the round at once, with no service`() {
        waiting(); until(at(1))
        endRounds(); field(TuningRounds::class.java, "instance").set(null, null)
        inApp {
            rule.waitUntil("asked", 10_000) { ShadowLooper.idleMainLooper(); OvernightCorrectionRound.of(app).state.round != null }
            assertEquals(1, onNow("Turn Control-IQ on"))
        }
    }

    /** How many wait for the app to come on screen: each round there is, and the engine's pages once the app was open. */
    private val looking get() = (field(HarmonicData::class.java, "shown").get(HarmonicData) as MutableStateFlow<*>).subscriptionCount.value

    /** [first] is what makes the rounds in a process that has none; then one is started, now by the phone's clock, and the app is opened and left. */
    private fun coldStart(name: String, first: () -> Unit) {
        fun settle() { val end = System.nanoTime() + 300_000_000; while (System.nanoTime() < end) { ShadowLooper.idleMainLooper(); Thread.sleep(5) } }
        endRounds(); field(TuningRounds::class.java, "instance").set(null, null); forgetReadings()
        OvernightCorrectionRound.file(app).delete(); manager.cancelAll()
        settle()
        val before = looking
        first(); settle()
        val own = OvernightCorrectionRound.of(app)
        val started = Instant.ofEpochMilli(System.currentTimeMillis())
        Glucose.feed(app).latest() // its file is there
        SQLiteDatabase.openDatabase(app.getDatabasePath("harmonic-glucose.db").path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("insert into readings (time_ms, mgdl, bound, arrived_ms, source) values (?, 236, 'NONE', ?, 'PUMP')", arrayOf<Any?>(started.toEpochMilli(), started.toEpochMilli()))
        }
        OvernightCorrectionRound.file(app).apply { parentFile!!.mkdirs() }.writeText(
            JSONObject().put("startedAt", started.toEpochMilli()).put("midnight", started.plusSeconds(3_600).toEpochMilli()).put("morning", started.plusSeconds(8 * 3_600).toEpochMilli())
                .put("given", false).put("bolused", false).put("byHim", false).put("awake", false).put("dismissed", false).put("reportShown", false).put("backOn", false).toString(),
        )
        field(OvernightCorrectionRound::class.java, "loaded").setBoolean(own, false)
        CoroutineScope(Dispatchers.Main).launch { own.look() }; settle()
        fun stands(at: String) {
            assertEquals("$name, $at", "Bolus the correction", round?.title)
            assertEquals("$name, $at: the alarm", started + Duration.ofMinutes(30), woken())
        }
        stands("started")
        for (on in listOf(true, false)) { HarmonicData.onScreen(on); settle(); stands("on screen $on") }
        assertTrue(name, own === OvernightCorrectionRound.of(app))
        assertEquals("$name: one of each kind looks", 4, looking - before)
    }

    @Test
    fun `whatever makes the rounds first in a new process, there is one of this kind and it keeps its notification and alarm`() {
        app.getSharedPreferences("harmonic-tuning", 0).edit().putBoolean("ask at bedtime correction", false).commit() // these rounds go by the phone's clock, and bedtime's own alarm at 22:00 may come first
        inApp { }
        coldStart("this round") { OvernightCorrectionRound.of(app) }
        coldStart("the overnight basal") { OvernightBasalRound.of(app) }
        for (action in listOf("LOOK", "DISMISS", "SWIPED")) coldStart(action) {
            app.sendBroadcast(Intent(app, OvernightCorrectionRound.Actions::class.java).setAction("com.harmonichq.android.correction.$action")); ShadowLooper.idleMainLooper()
        }
        endingTuning { coldStart("Start on the offer") { ActivityScenario.launch<MainActivity>(Intent(app, MainActivity::class.java).putExtra(OvernightCorrectionRound.START, true)).close() } }
    }

    @Test
    fun `the switch is on Correction factor's page, off and dark, and nothing is offered`() {
        app.getSharedPreferences("harmonic-tuning", 0).edit().clear().commit()
        newProcess(); answers(); lowAlert(); look()
        inApp {
            assertFalse(night.state.offered); assertNull(offer); assertEquals(0, onNow("Test tonight"))
            rule.onNodeWithContentDescription("Insights").performClick()
            rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()
            rule.onNodeWithText("Correction factor").performScrollTo().performClick()
            rule.onNodeWithContentDescription("Ask for overnight correction at bedtime").performScrollTo().assertIsOff().assertIsNotEnabled()
            five(236)
            assertFalse(night.state.offered); assertNull(offer)
        }
    }

    @Test
    fun `Start on the offer's notification opens the start panel, dark without the low alert, and its Start puts step 1 on Now`() {
        look()
        inApp {
            val start = shadowOf(offer!!.actions.first().actionIntent).savedIntent
            assertEquals(MainActivity::class.java.name, start.component!!.className)
            it.onActivity { a -> InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(a, start) }
            rule.waitUntil("nothing in the way: ${night.state}", 10_000) { ShadowLooper.idleMainLooper(); night.state.check?.let { c -> c.onBoard != null && c.inTheWay == null } == true }
            rule.onNodeWithText("Second bolus, carbs, Control-IQ on").assertExists()
            assertNull("the panel starts nothing", card)
            lowAlert(on = false); runBlocking { night.check() }
            rule.onNodeWithText("Off on pump").assertExists(); rule.onNodeWithText("Start").assertIsNotEnabled()
            lowAlert(); runBlocking { night.check() }
            rule.onNodeWithText("Start").assertIsEnabled().performClick()
            rule.waitUntil("started", 10_000) { ShadowLooper.idleMainLooper(); card != null }
            rule.onNodeWithContentDescription("Home, 1 waiting").assertIsSelected()
            asksFor("started", CorrectionStep.Bolus)
        }
    }

    // What it came to

    private fun spoiled() = report!!.spoiled!!.reason

    @Test
    fun `five hours after the bolus count, and less is spoiled by what ended it`() {
        waiting(); until(at(3, 30)); did(night::end); five(118); five(118); fetch()
        assertEquals("Ended", spoiled())
        again(); waiting(); until(at(3, 35)); logs(); five(118); five(118); fetch()
        assertEquals(47.0, report!!.measured!!.night.value, 1.0)
        did { night.save(true) }
        assertEquals("Carbs eaten", spoiled())
        assertTrue(rounds.record.value.readings(TuningSetting.CORRECTION_FACTOR).isEmpty())
    }

    @Test
    fun `basal that is not what the nights measured spoils it, changed before the round or in it`() {
        waiting(); until(at(2)); rate = 1000; morning()
        assertEquals("Basal changed", spoiled())
        again(); rate = 1000; basal(); waiting(); morning()
        assertEquals("Basal changed", spoiled())
        again(); waiting(); until(at(4)); did(night::end); rate = 1000; five(118); five(118); fetch()
        assertEquals("after its end", 47.0, report!!.measured!!.night.value, 1.0)
        again(); waiting(); until(at(2)); source = 2; five(118); source = 1; morning()
        assertEquals("Temporary basal", spoiled())
        again(); waiting(); until(at(2)); source = 0; five(118); source = 1; morning()
        assertEquals("Basal stopped", spoiled())
    }

    @Test
    fun `its report says each other thing that spoils it`() {
        fun night(expected: String, set: () -> Unit = {}, late: () -> Unit = {}, glucose: (Double) -> Int? = ::after) {
            again(); set(); waiting(); until(at(2), glucose); late(); until(at(6), glucose); five(glucose(7.6)); fetch()
            assertEquals(expected, spoiled())
            correctionFactor = 40.0; eaten = emptyList()
        }
        night("No reading") { if (it in 2.0..2.7) null else after(it) }
        night("Not level") { after(it) + if (it > 5) 40 else 0 }
        night("Small drop") { 236 - (30 * (it / 3).coerceIn(0.0, 1.0)).roundToInt() }
        night("Small drop") { 236 - (45 * (it / 3).coerceIn(0.0, 1.0)).roundToInt() }
        night("No correction factor", { correctionFactor = null })
        night("Carbs eaten", late = { logs(at(20, 30)) })
        again(); waiting(); until(at(3)); five(39); morning()
        assertEquals("No reading", spoiled())
        again(); waiting(); until(at(1)); gives(); five(118); five(118); fetch()
        assertEquals("Bolus", report!!.spoiled!!.reason)
    }

    @Test
    fun `a night is held against the higher of the factors known, and kept with it`() {
        highestFactor = 60.0
        waiting(); morning(); did { night.save(false) }; turns(controlIqOn = true)
        val kept = rounds.record.value.readings(TuningSetting.CORRECTION_FACTOR).single()
        assertEquals(listOf(true, 60.0), listOf(kept.counted, kept.correctionFactor))
        highestFactor = 70.0 // This night too reads 47.
        again(); waiting(); morning()
        assertEquals("Small drop", report!!.spoiled!!.reason)
    }

    @Test
    fun `a stored reading stands by its own units, whatever is programmed later`() {
        waiting(); morning(); did { night.save(false) }; turns(controlIqOn = true)
        val was = rounds.record.value.readings(TuningSetting.CORRECTION_FACTOR).single()
        rate = 1200; correctionFactor = 90.0; newProcess(); answers(); basal(); look()
        assertEquals(was, rounds.record.value.readings(TuningSetting.CORRECTION_FACTOR).single())
        assertEquals(was.value, CorrectionFactorEstimate.value(was) { 25.0 }!!, 1e-9)
    }

    @Test
    fun `while it runs no other round starts and no bolus is suggested`() {
        assertTrue(start())
        assertTrue(roundPausesBoluses(app))
        assertTrue(OvernightBasalRound.sources(app).round.otherRound())
        assertTrue(CarbRatioRound.sources(app).round.otherRound())
    }

    @Test
    fun `it looks by itself at each reading, and at what the pump says`() {
        val following = CoroutineScope(Dispatchers.Main).launch { night.follow() }
        fun waits(what: String, holds: () -> Boolean) {
            val end = System.nanoTime() + 10_000_000_000
            while (!holds()) { check(System.nanoTime() < end) { "never: $what" }; ShadowLooper.idleMainLooper(); Thread.sleep(1) }
        }
        try {
            waits("the offer") { night.state.offered }
            CoroutineScope(Dispatchers.Main).launch { night.start() }
            waits("step 1") { card?.says == "Bolus the correction" }
            begins(); now += Duration.ofMinutes(1); over(); reads(236)
            waits("step 2") { card?.says == "Turn Control-IQ off" }
            pumpSays = false; answers(); night.onPumpMessage(ControlIQInfoV2Response(false, 150, 1, 40, 0, 0, 0, 0, 0, 0, 0, 0))
            waits("step 3") { card?.says == "Waiting for morning" }
        } finally {
            following.cancel()
        }
    }

    /** Another night from nothing, at 10:32 PM or another time of it. */
    private fun again(time: Instant? = null) {
        listOf(OvernightCorrectionRound.file(app), TuningRounds.file(app), ControlIqWatch.file(app), File(ControlIqWatch.file(app).parentFile, "confirmed")).forEach { it.delete() }
        SQLiteDatabase.openDatabase(HarmonicData.storeFile(app).path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("delete from carb_entries") }
        val into = time?.let { Duration.between(at(22, 32), it) } ?: Duration.ZERO
        evening = evening.plusDays(1); now = at(22, 32) + into
        connected = true; pumpSays = true; rate = 850; source = 1; carbsAsked = 0; bolusSent = false; readings.clear()
        manager.cancelAll()
        evenings(); newProcess(); measured(); answers(); lowAlert(); steady(); look()
    }

    private companion object { const val SID = 90_004 }
}
