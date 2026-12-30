package com.harmonichq.android

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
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
import com.harmonichq.clock.PumpClock
import com.harmonichq.data.HarmonicData
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.history.BadHistory
import com.harmonichq.suggestions.Carbs
import com.harmonichq.suggestions.ProfileSegment
import com.harmonichq.suggestions.PumpProfile
import com.harmonichq.suggestions.SuggestionInputs
import com.harmonichq.suggestions.SuggestionLimits
import com.harmonichq.ui.tuning.ControlIq
import com.harmonichq.ui.tuning.InTheWay
import com.harmonichq.ui.tuning.OvernightNow
import com.harmonichq.ui.tuning.OvernightStep
import com.jwoglom.controlx2.MainActivity
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.itemLruCache
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CGMGlucoseAlertSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQSleepScheduleResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQSleepScheduleResponse.SleepSchedule
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentEGVGuiDataResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog.BolusSource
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
 * An overnight basal round as the app runs it, over the app's own rounds and stores: a made-up pump and sensor in, the
 * offer, the steps, the notifications, the report and the kept reading out. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class OvernightBasalRoundTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val zone = TimeZone.getDefault()
    @get:Rule
    val rule = createEmptyComposeRule()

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
    private var otherRound = false
    private var suggestionsEnded = 0
    private var correctionFactor: Double? = 40.0
    private var basalFails = false
    private var feedFails = false
    /** The pump's history cannot be read. */
    private var historyFails = false
    private val pumpX2Log = PumpX2Log()
    private val asked = mutableListOf<String>()

    /** What the pump answers when it is asked for Control-IQ, and at each reading: null for nothing. */
    private var pumpSays: Boolean? = true
    /** The rate programmed, and what drives it: 1 the profile. */
    private var rate = 850
    private var source = 1
    /** What it gives, when that is not the rate programmed. */
    private var given: Int? = null

    private lateinit var controlIq: ControlIqWatch
    private lateinit var rounds: TuningRounds
    private lateinit var pump: BedtimePump
    private lateinit var night: OvernightBasalRound

    @Before
    fun setUp() {
        mockk<Runnable>() // before the first database: the tests after this could not attach mockk to this JVM
        StoreOnAndroid.use()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        evening = LocalDate.now().minusDays(12).with(TemporalAdjusters.previousOrSame(DayOfWeek.THURSDAY))
        now = at(22, 32)
        BadHistory.newProcess()
        itemLruCache.evictAll()
        field(HarmonicData::class.java, "pumpClock").set(HarmonicData, null)
        Prefs(app).setCurrentPumpSid(SID)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        SQLiteDatabase.openOrCreateDatabase(HarmonicData.storeFile(app), null).use {
            it.execSQL("create table carb_entries (id integer primary key, t text not null, grams real, certainty text not null, source text not null, note text, created_at text not null)")
        }
        app.getSharedPreferences("harmonic-tuning", 0).edit().putBoolean("ask at bedtime", true).commit()
        evenings()
        newProcess()
        answers()
        mutedFrom(null)
        lowAlert()
        reads(118)
    }

    @After
    fun tearDown() {
        ShadowLooper.idleMainLooper()
        BadHistory.newProcess()
        pumpX2Log.restore()
        endRounds()
        field(TuningRounds::class.java, "instance").set(null, null)
        TimeZone.setDefault(zone)
    }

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
        night = OvernightBasalRound(
            app, rounds, controlIq, pump,
            OvernightBasalRound.Sources(RoundSources(
                CarbRiseTest.Sources(
                    feed, { connected }, { bolusUnderWay }, { carbsAsked }, { false }, { onBoard },
                    history = { SuggestionInputs(it, emptyList(), emptyList(), emptyList(), eaten, PumpProfile(listOf(ProfileSegment(0, 0.85, 40.0, 10.0, 110.0))), SuggestionLimits(10.0)) },
                    carbRatio = { null }, endSuggestion = { suggestionsEnded++ }, estimate = { null },
                ),
                pumpClock = { HarmonicData.pumpClock(app) }, preBolusPending = { preBolus }, otherRound = { otherRound },
                basal = { from, until -> if (basalFails) error("made up") else own.round.basal(from, until) }, correctionFactor = { correctionFactor },
            ), onScreen, { delivered }),
        ) { now }
        field(OvernightBasalRound::class.java, "instance").set(null, night)
    }

    private fun logs(at: Instant = now, grams: Double? = 20.0) =
        SQLiteDatabase.openDatabase(HarmonicData.storeFile(app).path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("insert into carb_entries (t, grams, certainty, source, note, created_at) values (?, ?, 'exact', 'manual', null, '')", arrayOf<Any?>(wall(at), grams))
        }

    private fun wall(at: Instant) = LocalDateTime.ofInstant(at, ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
    private fun pumpTime(at: Instant) = at.epochSecond - 1199145600L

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

    private fun pumpGaveBolus(by: BolusSource = BolusSource.GUI) {
        val bolus = BolusDeliveryHistoryLog(pumpTime(now), seq, 7, 0, setOf(BolusDeliveryHistoryLog.BolusType.CORRECTION), by, 0, 1_000, 0, 0, 0, 1_000)
        keep(HistoryLogItem(seq, SID, 280, bolus.cargo, pumpTime(now), LocalDateTime.now(), LocalDateTime.now())); seq++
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

    /** On to a time of the night, a reading every five minutes, going [perHour] from what it is, a [wobble] either side. */
    private fun until(time: Instant, perHour: Double = 0.0, wobble: Int = 0) {
        val (from, begin) = readings.last().mgdl!! to now
        var i = 0
        while (now + Duration.ofMinutes(5) <= time) {
            val hours = Duration.between(begin, now + Duration.ofMinutes(5)).toMinutes() / 60.0
            five((from + perHour * hours).roundToInt() + if (++i / 12 % 2 == 0) wobble else -wobble)
        }
    }

    private fun turns(controlIqOn: Boolean) { now += Duration.ofMinutes(1); pumpSays = controlIqOn; answers(); look() }
    private fun fetch() { runBlocking { TuningRounds.historyStored() }; look() }
    private val card get() = night.state.round
    private val report get() = night.state.report
    private val OvernightNow.progress get() = notes.joinToString(" · ") { it.words }
    private fun start() = runBlocking { night.start() }
    private fun inTheWay() = runBlocking { night.check(); night.state.check!!.inTheWay }
    private fun did(what: () -> Unit) { orWithout { what(); ShadowLooper.idleMainLooper() }; look() }
    private fun orWithout(then: () -> Unit) = if (historyFails) withoutHistory(app, then) else then()
    private fun asks() = did { night.askAtBedtime(true) }

    /** The round's own look, as [TuningRounds.follow] has it, then the night's. */
    private fun look() = orWithout {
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
    private val round get() = posted(5305)
    private val offer get() = posted(5306)
    private val Notification.title get() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private val Notification.lines get() = extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString().lines()
    private val Notification.buttons get() = actions.orEmpty().map { it.title.toString() }
    private fun Notification.alerts() = flags and Notification.FLAG_ONLY_ALERT_ONCE == 0
    private fun Notification.press(name: String) = did { actions.single { it.title == name }.actionIntent.send() }

    /** Whether the phone made a sound since this was last asked. The notification is only posted again for something new. */
    private fun rang() = (round?.alerts() == true).also { manager.cancel(5305) }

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

    /** Waiting for morning, with Control-IQ off since 10:33 PM. */
    private fun waiting() {
        assertTrue(start())
        turns(controlIqOn = false)
        assertEquals(OvernightStep.Morning, card!!.step)
    }

    // Bedtime, and the offer

    @Test
    fun `with Mute off bedtime is 10 PM to midnight, by the pump's clock`() {
        now = at(21, 40); asks()
        assertNull(offer)
        assertEquals("the phone wakes for it", at(22), woken())
        now = at(22); reads(118); answers(); lowAlert(); look()
        assertEquals("Test tonight", offer!!.title)
        assertEquals(listOf("Overnight basal", "118 · On board 0.00 U", "Control-IQ off overnight"), offer!!.lines)
        assertEquals(listOf("Start", "Dismiss"), offer!!.buttons)
        assertTrue(offer!!.alerts())
        assertTrue(night.state.offered)
        assertFalse("the offer has no badge", night.state.waiting)
        until(at(23, 55))
        assertNotNull(offer)
        five(118)
        assertNotNull("midnight", offer)
        five(118)
        assertNull(offer)
    }

    @Test
    fun `bedtime is an hour either side of Mute's start`() {
        // His pump's Sleep is another time, which says nothing here (#377).
        val nine = SleepSchedule(1, 127, 21 * 60, 7 * 60)
        pump.onPumpMessage(ControlIQSleepScheduleResponse(nine, nine, nine, nine))
        fun window(start: LocalTime?) = mutedFrom(start).let {
            val bedtime = (0..15 * 4).map { at(16) + Duration.ofMinutes(15L * it) }.filter { t -> now = t; reads(118); answers(); lowAlert(); inTheWay()?.label != "Bedtime" }
            bedtime.first() to bedtime.last()
        }
        assertEquals(at(22, 30) to at(0, 30), window(LocalTime.of(23, 30)))
        assertEquals("after midnight", at(0) to at(2), window(LocalTime.of(1, 0)))
        assertEquals("not past 3 AM", at(1, 30) to at(3), window(LocalTime.of(2, 30)))
        assertEquals("no time for the night", at(22) to at(0), window(LocalTime.of(14, 0)))
        assertEquals("Mute off", at(22) to at(0), window(null))
        assertTrue("ControlIQSleepScheduleRequest" !in asked)
    }

    /** A phone taken two time zones west: he goes to bed by it, and the pump's settings change by the pump's. */
    @Test
    fun `bedtime follows the phone's clock, and midnight the pump's`() {
        val ahead = PumpClock.unmeasured(ZoneOffset.UTC).measured(pumpTime(now) + 2 * 3600, now)
        fun tonight(clock: PumpClock) = BedtimeOffer(app, BedtimeOffer.Kind("made up", 1, OvernightBasal.COUNTS_WITH, Duration.ofHours(12), ""), RoundNotices(app, OvernightBasalRound.Actions::class.java), pump, { clock }, { emptyList() }).tonight(now)
        mutedFrom(LocalTime.of(23, 15))
        val night = tonight(ahead)!!
        assertEquals(at(22, 15) to at(0, 15), night.opens to night.closes)
        assertEquals(at(22) to at(4), night.midnight to night.morning)
        // Seconds between the clocks take no time that he can set out of the night.
        fun drifted(seconds: Long) = tonight(PumpClock.unmeasured(ZoneOffset.UTC).measured(pumpTime(now) + seconds, now))!!.run { opens.plusSeconds(seconds) to closes.plusSeconds(seconds) }
        mutedFrom(LocalTime.of(3, 0))
        assertEquals(at(2) to at(3), drifted(150))
        mutedFrom(LocalTime.of(18, 0))
        assertEquals(at(17) to at(19), drifted(-150))
        assertNull("the pump's clock was never read", tonight(PumpClock.unmeasured(ZoneOffset.UTC)))
    }

    @Test
    fun `it is not offered while the switch is off`() {
        did { night.askAtBedtime(false) }
        assertNull(offer)
        assertTrue("nor is the pump asked anything", asked.isEmpty())
    }

    @Test
    fun `an offer asks the pump for its low alert, and never for its Sleep schedules`() {
        newProcess(); answers(); asks()
        assertTrue("CGMGlucoseAlertSettingsRequest" in asked)
        assertTrue("ControlIQSleepScheduleRequest" !in asked)
    }

    @Test
    fun `the offer goes with a condition and comes back with no second sound`() {
        asks()
        assertTrue(offer!!.alerts())
        fun without(set: () -> Unit, undo: () -> Unit) {
            set(); look()
            assertNull(offer)
            undo(); look()
            assertFalse("comes back silently", offer!!.alerts())
        }
        without({ onBoard = 0.4 }, { onBoard = 0.0 })
        without({ onBoard = null }, { onBoard = 0.0 })
        without({ carbsAsked = 15 }, { carbsAsked = 0 })
        without({ bolusUnderWay = true }, { bolusUnderWay = false })
        without({ preBolus = true }, { preBolus = false })
        without({ otherRound = true }, { otherRound = false })
        without({ reads(181) }, { readings.removeLast() })
        without({ reads(69) }, { readings.removeLast() })
        without({ eaten = listOf(Carbs(now - Duration.ofHours(3), 20.0)) }, { eaten = emptyList() })
    }

    @Test
    fun `the offer stands with the pump's low alert off, and the panel says so`() {
        asks()
        lowAlert(on = false); look()
        assertNotNull(offer)
        assertEquals(InTheWay("Low alert", "Off on pump"), inTheWay())
        assertFalse(start())
        assertNull(card)
    }

    @Test
    fun `Dismiss, X and a delivered suggestion each end the offer for that night alone`() {
        fun endsIt(how: () -> Unit) {
            asks()
            assertNotNull(offer)
            how(); look()
            assertNull(offer); assertFalse(night.state.offered)
            newProcess(); answers(); lowAlert(); look()
            assertNull("not after a restart either", offer)
            evening = evening.plusDays(1); now = at(22, 32); reads(118); answers(); lowAlert(); look()
            assertTrue("the next night it alerts again", offer!!.alerts())
        }
        evening = evening.minusDays(4); now = at(22, 32); reads(118); answers(); lowAlert()
        endsIt { offer!!.press("Dismiss") }
        endsIt { did(night::dismissOffer) }
        endsIt { delivered = listOf(now) }
    }

    // Starting

    @Test
    fun `what stands in the way is named, and nothing starts`() {
        fun blocked(by: InTheWay, set: () -> Unit, undo: () -> Unit) {
            set()
            assertEquals(by, inTheWay())
            assertFalse(start())
            assertNull(card)
            undo()
            assertNull(inTheWay())
        }
        blocked(InTheWay("Carbs needed", "15 g"), { carbsAsked = 15 }, { carbsAsked = 0 })
        blocked(InTheWay("Carbs needed", "No data"), { carbsAsked = null }, { carbsAsked = 0 })
        blocked(InTheWay("On board", "0.31 U"), { onBoard = 0.31 }, { onBoard = 0.3 })
        blocked(InTheWay("Last carbs", "40 min ago"), { eaten = listOf(Carbs(now - Duration.ofMinutes(40), 20.0)) }, { eaten = emptyList() })
        blocked(InTheWay("Pump not connected"), { connected = false }, { connected = true; answers() })
        blocked(InTheWay("Bolus running"), { bolusUnderWay = true }, { bolusUnderWay = false })
        blocked(InTheWay("Bolus", "No data"), { bolusUnderWay = null }, { bolusUnderWay = false })
        blocked(InTheWay("Pre-bolus", "Pending"), { preBolus = true }, { preBolus = false })
        blocked(InTheWay("Pre-bolus", "Pending"), { preBolus = null }, { preBolus = false })
        blocked(InTheWay("Blood sugar", "64"), { reads(64) }, { readings.removeLast() })
        blocked(InTheWay("Blood sugar", "<40"), { reads(39) }, { readings.removeLast() })
        blocked(InTheWay("Blood sugar", "181"), { reads(181) }, { readings.removeLast() })
        blocked(InTheWay("Blood sugar", ">400"), { reads(401) }, { readings.removeLast() })
        blocked(InTheWay("Low alert", "Off on pump"), { lowAlert(on = false) }, { lowAlert() })
        blocked(InTheWay("Low alert", "Unknown"), { lowAlert(reading = false) }, { lowAlert() })
        blocked(InTheWay("Old reading"), { now += Duration.ofMinutes(12) }, { now -= Duration.ofMinutes(12) })
        blocked(InTheWay("No reading"), { now += Duration.ofMinutes(40) }, { now -= Duration.ofMinutes(40) })
        blocked(InTheWay("Low alert", "Unknown"), { now += Duration.ofMinutes(12); reads(118) }, { readings.removeLast(); now -= Duration.ofMinutes(12) })
        blocked(InTheWay("Bedtime", "Over"), { now = at(0, 1); reads(118); answers(); lowAlert() }, { readings.removeLast(); now = at(22, 32); lowAlert(); answers() })
        blocked(InTheWay("Ask to test at bedtime", "Off"), { did { night.askAtBedtime(false) } }, { asks() })
        blocked(InTheWay("Notifications off"), { shadowOf(manager).setNotificationsEnabled(false) }, { shadowOf(manager).setNotificationsEnabled(true) })
        onBoard = null
        assertFalse(start())
        onBoard = 0.0; otherRound = true
        assertFalse(start())
    }

    @Test
    fun `what ends the offer while the start panel is open darkens its Start`() {
        fun ends(how: () -> Unit) {
            asks()
            assertNotNull(offer)
            assertNull(inTheWay())
            how()
            assertFalse("at the tap, before anything looked again", start())
            assertEquals(InTheWay("Bedtime", "Over"), night.state.check!!.inTheWay)
            look()
            assertNull(card)
            again()
        }
        ends { delivered = listOf(now) }
        delivered = emptyList()
        ends { did(night::dismissOffer) }
    }

    // The steps

    @Test
    fun `a night goes from Start to a counted reading, with no sound until he is up`() {
        asks()
        assertTrue(start())
        assertNull("no more offer tonight", offer)
        assertEquals("a live suggestion goes at Start", 1, suggestionsEnded)
        assertTrue(night.pausesBoluses)
        assertTrue(night.state.waiting)
        assertEquals("Turn Control-IQ off", card!!.says)
        assertEquals("Turn Control-IQ off" to listOf("Overnight basal · Step 1 of 3"), round!!.title to round!!.lines)
        assertTrue(rang())
        assertEquals("step 1 is over at 3 AM", at(3), woken())

        turns(controlIqOn = false)
        assertEquals("Waiting for morning", card!!.says)
        assertEquals("0 of 6 h", card!!.progress)
        assertFalse(night.state.waiting)
        assertFalse(rang())
        assertEquals(at(6), woken())
        until(at(0))
        assertEquals("0 of 6 h", card!!.progress)
        until(at(3, 5), perHour = 2.0)
        assertEquals("3 of 6 h · Drift +6 mg/dL", card!!.progress)
        until(at(5, 58), perHour = 2.0)
        assertEquals("5 of 6 h", card!!.progress.substringBefore(" ·"))
        assertFalse(rang())

        five((118 + 12)); five(130)
        assertFalse(report!!.ready)
        assertTrue(night.state.waiting)
        assertEquals(listOf("Overnight basal · Step 3 of 3", "Control-IQ Off"), round!!.lines)
        silent()
        five(130); fetch()
        val measured = report!!.measured!!
        assertEquals(12.0, measured.night.drift!!.toDouble(), 1.0)
        assertEquals(6, measured.hours)
        assertEquals("0.85, and 2 an hour at 40 a unit", 0.90, measured.night.value, 0.01)
        assertEquals(at(0).atZone(ZoneOffset.UTC).toLocalDateTime(), measured.night.at)

        turns(controlIqOn = true)
        assertNull(card); assertNull(round)
        assertFalse(night.pausesBoluses)
        assertTrue("the report still waits", night.state.waiting && !night.state.startable)
        did { night.save(null) }
        assertNotNull("he has to answer", report)
        did { night.save(carbsEaten = false) }
        gone()
        assertTrue(night.state.startable)
        val kept = rounds.record.value.readings.single()
        assertEquals(ReadingSource.OVERNIGHT_BASAL_ROUND to TuningSetting.OVERNIGHT_BASAL, kept.source to kept.setting)
        assertEquals(2.0, kept.value, 0.2)
        assertEquals(ReadingUnit.MGDL_PER_HOUR, kept.unit)
        assertEquals(listOf(BasalFrom(0, 0.85)), kept.basal)
        assertEquals(0.85, kept.basalRate!!, 1e-9)
        assertEquals(40.0, kept.correctionFactor!!, 0.0)
        newProcess()
        assertEquals(kept, rounds.record.value.readings.single())
    }

    @Test
    fun `with Control-IQ off late the hours run from then`() {
        assertTrue(start())
        until(at(1, 5))
        assertEquals(OvernightStep.ControlIqOff, card!!.step)
        turns(controlIqOn = false)
        assertEquals("0 of 5 h", card!!.progress)
        until(at(2, 10))
        assertEquals("1 of 5 h", card!!.progress.substringBefore(" ·"))
        until(at(6, 5)); fetch()
        assertEquals(5, report!!.measured!!.hours)
        did { night.save(carbsEaten = false) }
        assertEquals(listOf(BasalFrom(63, 0.85)), rounds.record.value.readings.single().basal)
    }

    @Test
    fun `with Control-IQ off already it waits at once`() {
        pumpSays = false; answers()
        assertTrue(start())
        assertEquals("Waiting for morning", card!!.says)
        assertFalse(rang())
        did(night::end)
        sounds()
    }

    @Test
    fun `it goes on where it was after a restart`() {
        assertTrue(start())
        rang(); newProcess(); answers(); look()
        assertEquals(OvernightStep.ControlIqOff, card!!.step)
        assertFalse("no second alert", rang())
        turns(controlIqOn = false)
        until(at(1, 5))
        newProcess(); answers(); look()
        assertEquals("1 of 6 h", card!!.progress.substringBefore(" ·"))
        assertTrue(night.pausesBoluses)
        newProcess(); now = at(7, 30); answers(); look()
        assertEquals("over at 6 AM, though the app was away", at(6), rounds.record.value.rounds.single().ending!!.at)
        silent()
        newProcess(); answers(); look()
        silent()
    }

    // The endings: the pump Off, On, not answering and not connected, by night and by day

    @Test
    fun `at 6 AM with no answer it is silent too, and says Unknown`() {
        waiting(); until(at(5, 30)); rang()
        pumpSays = null; connected = false
        now = at(6); look()
        assertEquals(ControlIq.Unknown, card!!.controlIq)
        silent()
    }

    @Test
    fun `at 6 AM with Control-IQ on again a moment before, the night ended early and nothing is asked`() {
        waiting(); until(at(5, 54)); rang()
        turns(controlIqOn = true)
        assertNull(card); assertNull(round)
        assertFalse("the report is there once the history is", report!!.ready)
    }

    @Test
    fun `after 6 AM his first bolus or carbs set off the sound`() {
        fun by(what: () -> Unit) {
            waiting(); until(at(6, 5))
            silent()
            now += Duration.ofMinutes(5); what(); look()
            sounds()
            turns(controlIqOn = true)
            assertNull(card); assertNull(round)
            again()
        }
        by { logs() }
        by { pumpGaveBolus() }
    }

    @Test
    fun `a bolus Control-IQ gives sets off nothing`() {
        waiting(); until(at(6, 5))
        pumpGaveBolus(BolusSource.CONTROL_IQ_AUTO_BOLUS); look()
        silent()
    }

    @Test
    fun `Dismiss on the silent notification stops the sound that was to come`() {
        waiting(); until(at(6, 5))
        round!!.press("Dismiss")
        logs(); look()
        assertEquals("Turn Control-IQ on", card!!.says)
        assertFalse(rang())
        later(15)
        assertFalse(rang())
    }

    @Test
    fun `ended early by him, it sounds until the pump says on`() {
        fun by(what: () -> Unit) {
            waiting(); until(at(1)); rang()
            what(); look()
            sounds()
            round?.press("Dismiss") ?: runBlocking { night.dismiss() }
            later(15)
            assertFalse("Dismiss ends the sound", rang())
            assertEquals("the card stays", "Turn Control-IQ on", card!!.says)
            turns(controlIqOn = true)
            assertNull(card)
            again()
        }
        by { did(night::end) }
        by { logs() }
        by { pumpGaveBolus() }
    }

    @Test
    fun `ended early with the pump gone, it sounds all the same`() {
        waiting(); until(at(1)); rang()
        pumpSays = null; connected = false
        did(night::end)
        now += Duration.ofMinutes(12); look()
        assertEquals("Control-IQ Unknown", card!!.warning)
        now += Duration.ofMinutes(15); look()
        assertTrue(rang())
    }

    @Test
    fun `the carb-rise test cannot start from a night's Start until it is over, step 1 included`() {
        val test = CarbRiseTest.of(app)
        fun canStart(): Boolean { runBlocking { test.check() }; return test.state.canStart }
        assertTrue(canStart())
        assertTrue(start())
        assertNull("no round is kept yet", rounds.record.value.running)
        assertFalse(canStart())
        assertTrue("the night is not kept from going on by itself", test.state.startable)
        did(night::end)
        gone()
        assertTrue(canStart())
    }

    @Test
    fun `X at step 1 asks the pump`() {
        fun x(): Unit { assertTrue(start()); rang(); did(night::end) }
        // On: nothing is asked of him.
        x()
        gone()
        assertFalse(night.pausesBoluses)
        assertTrue(night.state.startable)
        again()
        // Off, though it had said On.
        assertTrue(start()); rang(); pumpSays = false
        did(night::end)
        assertNull("no report", report)
        sounds()
        again()
        // No answer: the pump has a moment first.
        assertTrue(start()); rang(); pumpSays = null
        did(night::end)
        assertNull(card)
        assertTrue(night.pausesBoluses)
        assertFalse(night.state.startable && start())
        now += Duration.ofSeconds(10); look()
        assertEquals("Control-IQ Unknown", card!!.warning)
        assertTrue(rang())
        pumpSays = true; answers(); look()
        gone()
        again()
        // Not connected.
        assertTrue(start()); rang(); connected = false
        did(night::end)
        now += Duration.ofSeconds(10); look()
        assertTrue(rang())
        assertEquals(ControlIq.Unknown, card!!.controlIq)
    }

    @Test
    fun `a bolus or carbs at step 1 end it, by the going rule`() {
        assertTrue(start()); rang()
        logs(); look()
        gone()
        again()
        assertTrue(start()); rang()
        pumpGaveBolus(BolusSource.CONTROL_IQ_AUTO_BOLUS); look()
        assertEquals("Control-IQ is still on, and gives its own", OvernightStep.ControlIqOff, card!!.step)
        pumpSays = false; pumpGaveBolus(); look()
        sounds()
    }

    @Test
    fun `step 1 lapses at 3 AM, and is silent unless the pump says on`() {
        fun lapse(at3: () -> Unit) { assertTrue(start()); until(at(2, 55)); rang(); at3(); now = at(3); look() }
        lapse {}
        gone()
        again()
        lapse { pumpSays = null }
        now += Duration.ofSeconds(10); look()
        assertEquals(ControlIq.Unknown, card!!.controlIq)
        silent()
        now += Duration.ofMinutes(5); logs(); look()
        sounds()
        again()
        lapse { connected = false; pumpSays = null }
        now += Duration.ofSeconds(10); look()
        silent()
        pumpGaveBolus(); look()
        sounds()
    }

    @Test
    fun `Control-IQ found off at 3 AM is a lapse, not a round`() {
        assertTrue(start()); until(at(2, 55)); rang()
        now = at(3, 1); pumpSays = false; answers(); look()
        assertTrue(rounds.record.value.rounds.isEmpty())
        assertNull(report)
        silent()
    }

    @Test
    fun `a lapse with him at the app in the 15 minutes before sounds at once`() {
        fun lapse(seen: Instant) {
            assertTrue(start()); until(at(2, 40)); rang()
            now = seen; onScreen.value = true; look(); onScreen.value = false
            pumpSays = null; now = at(3); look(); now += Duration.ofSeconds(10); look()
        }
        lapse(at(2, 50))
        sounds()
        again()
        lapse(at(2, 44))
        silent()
    }

    @Test
    fun `a bolus before the lapse that comes to light after it is something he did`() {
        assertTrue(start()); until(at(2, 55)); rang()
        pumpSays = null; now = at(3); look(); now += Duration.ofSeconds(10); look()
        assertFalse(rang())
        now = at(2, 57); pumpGaveBolus(); now = at(3, 5); look()
        assertTrue(rang())
    }

    @Test
    fun `gone with Control-IQ on, it is watched for 30 minutes`() {
        fun x() { assertTrue(start()); rang(); did(night::end); gone() }
        // Off within them.
        x(); five(118); gone()
        turns(controlIqOn = false)
        assertNull(report)
        assertTrue(night.pausesBoluses)
        sounds()
        again()
        // On all through them: Off after is his own business.
        x(); repeat(6) { five(118) }
        later(1); gone()
        turns(controlIqOn = false)
        gone()
        again()
        // Not asked through all of them: the first answer after counts.
        x(); five(118)
        connected = false; pumpSays = null; now += Duration.ofMinutes(50); look()
        gone()
        assertFalse("nothing is asked of him while nobody knows", night.pausesBoluses)
        connected = true; pumpSays = false; answers(); look()
        sounds()
        again()
        // A lapse with him asleep: silent.
        assertTrue(start()); until(at(2, 55)); rang(); now = at(3); answers(); look(); gone()
        turns(controlIqOn = false)
        silent()
    }

    /** Every way a night ends, at each step, against everything the pump can say. */
    @Test
    fun `however it ends, it asks for Control-IQ unless the pump says on, and sounds at night only for him`() {
        val pump = mapOf(
            "On" to { pumpSays = true }, "Off" to { pumpSays = false }, "no answer" to { pumpSays = null },
            "not connected" to { pumpSays = null; connected = false },
        )
        val his = mapOf("X" to { did(night::end) }, "carbs" to { logs() }, "a bolus" to { pumpGaveBolus() })
        fun check(name: String, says: String, sound: Boolean, step1: Boolean) {
            now += Duration.ofSeconds(10); answers(); look()
            val heard = rang()
            // An old answer is good for 11 minutes: until then the pump has only not said otherwise.
            if (says != "On" && says != "Off") { now += Duration.ofMinutes(12); look() }
            if (says == "On") {
                assertNull(name, card); assertNull(name, round); assertFalse(name, night.pausesBoluses)
            } else {
                assertEquals(name, "Turn Control-IQ on", card!!.says)
                assertEquals(name, if (says == "Off") "Control-IQ Off" else "Control-IQ Unknown", card!!.warning)
                assertEquals(name, "Turn Control-IQ on", round?.title ?: "Turn Control-IQ on")
                assertTrue(name, night.pausesBoluses)
                assertEquals(name, sound, heard)
                later(15)
                assertEquals("$name, again", sound, rang())
            }
            assertEquals("$name, its report", step1, report == null)
            again()
        }
        for ((says, set) in pump) {
            for ((way, end) in his) {
                assertTrue(start()); rang(); set(); end(); look()
                check("$way at step 1, $says", says, sound = true, step1 = true)
                waiting(); until(at(1)); rang(); set(); end(); look()
                check("$way at step 2, $says", says, sound = true, step1 = false)
            }
            assertTrue(start()); until(at(2, 55)); rang(); set(); now = at(3); look()
            check("a lapse, $says", says, sound = false, step1 = true)
            waiting(); until(at(5, 55)); rang(); set(); now = at(6); look()
            check("6 AM, $says", says, sound = false, step1 = false)
        }
    }

    @Test
    fun `a restart while the pump is asked, or watched, changes nothing`() {
        assertTrue(start()); rang(); pumpSays = null
        did(night::end)
        now += Duration.ofSeconds(4); newProcess(); look()
        assertNull("the pump still has a moment", card); assertNull(round)
        assertTrue(night.pausesBoluses)
        assertEquals("the phone wakes for its end", now + Duration.ofSeconds(6), woken())
        now += Duration.ofSeconds(6); look()
        assertEquals(ControlIq.Unknown, card!!.controlIq)
        assertTrue(rang())
        again()
        assertTrue(start()); rang(); pumpSays = null
        did(night::end)
        now += Duration.ofSeconds(4); newProcess(); pumpSays = true; answers(); look()
        gone()
        assertFalse("it said on in time", night.pausesBoluses)
        again()
        assertTrue(start()); rang(); did(night::end); gone()
        newProcess(); gone()
        pumpSays = false; five(118)
        sounds()
    }

    @Test
    fun `the watch is dropped when another round starts`() {
        assertTrue(start()); did(night::end); gone()
        otherRound = true; look()
        otherRound = false; turns(controlIqOn = false)
        gone()
        again()
        assertTrue(start()); did(night::end); gone()
        assertFalse("once a night", start())
        pumpSays = null; evening = evening.plusDays(1); now = at(22, 32); reads(118); lowAlert(); look(); gone()
        assertTrue("one of its own, the next night", start())
        turns(controlIqOn = false)
        assertEquals(OvernightStep.Morning, card!!.step)
    }

    @Test
    fun `a round whose record was lost asks for Control-IQ`() {
        waiting(); rang()
        TuningRounds.file(app).delete()
        newProcess(); answers(); look()
        assertNull(report)
        silent()
    }

    @Test
    fun `a night's own file that is lost or cannot be read is made again from its round`() {
        fun without(spoil: (File) -> Unit) { spoil(OvernightBasalRound.file(app)); newProcess(); answers(); look() }
        val broken = { f: File -> f.writeText("{\"startedAt\":") }
        waiting(); until(at(1, 5)); rang()
        without(broken)
        assertEquals("1 of 6 h", card!!.progress.substringBefore(" ·"))
        assertTrue(night.pausesBoluses)
        without { it.delete() }
        assertEquals(OvernightStep.Morning, card!!.step)
        until(at(6, 5)); fetch()
        without { it.delete() }
        silent()
        without(broken)
        silent()
        assertEquals(6, report!!.measured!!.hours)
        did { night.save(false) }
        // Answered, and Control-IQ still off.
        for (spoil in listOf<(File) -> Unit>(broken, { it.delete() })) {
            without(spoil)
            silent()
            assertTrue(report!!.answered)
            assertTrue(night.pausesBoluses)
        }
        logs(); look()
        sounds()
        turns(controlIqOn = true)
        assertNull(card)
        // It stands in the way of nothing after.
        without { it.delete() }
        assertNull(report)
        evening = evening.plusDays(1); now = at(22, 32); reads(118); answers(); lowAlert(); look()
        assertNotNull("the next offer", offer)
        // Nor does one that was over before it began, with no file.
        assertTrue(start()); did(night::end)
        without(broken)
        gone()
    }

    @Test
    fun `it looks by itself at each reading, and at what the pump says`() {
        assertTrue(start()); rang()
        val following = CoroutineScope(Dispatchers.Main).launch { night.follow() }
        fun waits(what: String, holds: () -> Boolean) {
            val end = System.nanoTime() + 10_000_000_000
            while (!holds()) { check(System.nanoTime() < end) { "never: $what" }; ShadowLooper.idleMainLooper(); Thread.sleep(1) }
        }
        try {
            now += Duration.ofMinutes(1); pumpSays = false; answers()
            night.onPumpMessage(ControlIQInfoV2Response(false, 150, 1, 40, 0, 0, 0, 0, 0, 0, 0, 0))
            waits("Control-IQ off") { card?.step == OvernightStep.Morning }
            now = at(6, 1); answers(); reads(118)
            waits("6 AM") { card?.step == OvernightStep.ControlIqOn }
        } finally {
            following.cancel()
        }
    }

    @Test
    fun `a failed read of the history does not stop it asking for Control-IQ`() {
        waiting(); until(at(1)); rang()
        basalFails = true
        until(at(6, 5)); fetch()
        assertFalse(report!!.ready)
        logs(); look()
        sounds()
        basalFails = false; look()
        assertTrue(report!!.ready)
    }

    @Test
    fun `with notifications off it says so, and sounds once they are on`() {
        waiting(); until(at(1)); rang()
        shadowOf(manager).setNotificationsEnabled(false)
        did(night::end)
        assertTrue(card!!.notificationsOff)
        assertFalse(rang())
        shadowOf(manager).setNotificationsEnabled(true); look()
        assertTrue(rang())
    }

    // In the running app, with this night in it

    /** The app open on Now; with [restarted] its process is a new one. Its service does not run here: [look] stands in for it. */
    private fun <T> inApp(restarted: Boolean = false, what: (ActivityScenario<MainActivity>) -> T): T {
        if (restarted) newProcess()
        return openApp(what)
    }

    private fun onNow(words: String) = rule.onAllNodesWithText(words).fetchSemanticsNodes().size

    /** What Now and the notification ask of him is the same, or there is neither. */
    private fun asksFor(name: String, step: OvernightStep?) {
        rule.waitForIdle()
        for (s in listOf("Turn Control-IQ off", "Waiting for morning", "Turn Control-IQ on")) {
            val asked = if (step?.ordinal == listOf("Turn Control-IQ off", "Waiting for morning", "Turn Control-IQ on").indexOf(s)) 1 else 0
            assertEquals("$name: $s on Now", asked, onNow(s))
        }
        assertEquals("$name: the notification", card?.says, round?.title)
        rule.onNodeWithContentDescription("End round").run { if (step == null || step == OvernightStep.ControlIqOn) assertDoesNotExist() else assertExists() }
        assertEquals("$name: Ends round", if (step == null || step == OvernightStep.ControlIqOn) 0 else 2, rule.onAllNodesWithText("Ends round", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun `the switch is on Basal's page, off, and nothing is offered until he turns it on`() {
        app.getSharedPreferences("harmonic-tuning", 0).edit().clear().commit()
        newProcess(); answers(); lowAlert(); look()
        inApp {
            assertNull(offer); assertFalse(night.state.offered)
            rule.onNodeWithContentDescription("Insights").performClick()
            rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()
            rule.onNodeWithText("Basal").performScrollTo().performClick()
            rule.onNodeWithContentDescription("Ask for overnight test at bedtime").performScrollTo().assertIsOff()
            five(118)
            assertNull(offer); assertFalse(night.state.offered)
            rule.onNodeWithContentDescription("Ask for overnight test at bedtime").performClick()
            look()
            rule.onNodeWithContentDescription("Ask for overnight test at bedtime").assertIsOn()
            assertTrue(night.state.offered)
            assertEquals("Test tonight", offer!!.title)
            assertTrue("it starts nothing", rounds.record.value.rounds.isEmpty()); assertNull(card)
        }
        inApp(restarted = true) { answers(); lowAlert(); look(); assertTrue("kept", night.state.offered) }
    }

    @Test
    fun `Start on the panel puts step 1 on Now`() {
        look()
        inApp {
            it.onActivity { a -> com.harmonichq.ui.tuning.OvernightPanels.of(OvernightBasalRound.of(a)).openStart() }
            rule.waitUntil("nothing in the way: ${night.state}", 10_000) { ShadowLooper.idleMainLooper(); night.state.check?.let { c -> c.onBoard != null && c.inTheWay == null } == true }
            rule.onNodeWithText("Start").performClick()
            rule.waitUntil("started", 10_000) { ShadowLooper.idleMainLooper(); card != null }
            rule.onNodeWithContentDescription("Home, 1 waiting").assertIsSelected()
            asksFor("started", OvernightStep.ControlIqOff)
        }
    }

    /** The endings of docs/design/tuning-rounds.md against all the pump can say, with the app open, and once more after a restart at that point. */
    @Test
    fun `however a night ends, Now and the notification ask for Control-IQ unless the pump says on, after a restart too`() {
        val pump = mapOf(
            "On" to { pumpSays = true }, "Off" to { pumpSays = false }, "no answer" to { pumpSays = null },
            "not connected" to { pumpSays = null; connected = false },
        )
        fun x() { rule.onNodeWithContentDescription("End round").performClick(); rule.onNodeWithText("End").performClick(); ShadowLooper.idleMainLooper(); look() }
        val ends = listOf<Triple<String, Boolean, () -> Unit>>(
            Triple("X at step 1", false) { x() }, Triple("a bolus at step 1", false) { pumpGaveBolus(); look() }, Triple("carbs at step 1", false) { logs(); look() },
            Triple("3 AM", false) { now = at(3); look() },
            Triple("X at step 2", true) { x() }, Triple("a bolus at step 2", true) { pumpGaveBolus(); look() }, Triple("carbs at step 2", true) { logs(); look() },
            Triple("6 AM", true) { now = at(6); look() },
        )
        for ((says, set) in pump) for ((way, waits, end) in ends) {
            val name = "$way, $says"
            fun goesOnAfterARestart(step: OvernightStep) = inApp(restarted = true) { if (connected) answers(); look(); asksFor("$name, restarted", step) }
            assertTrue(start())
            inApp { asksFor(name, OvernightStep.ControlIqOff) }
            goesOnAfterARestart(OvernightStep.ControlIqOff)
            if (waits) {
                turns(controlIqOn = false)
                inApp { asksFor(name, OvernightStep.Morning) }
                goesOnAfterARestart(OvernightStep.Morning)
            }
            if (way == "3 AM") until(at(2, 55)); if (way == "6 AM") until(at(5, 55))
            inApp {
                set(); end()
                now += Duration.ofSeconds(10); answers(); look()
                // An old answer is good for 11 minutes.
                if (pumpSays == null) { now += Duration.ofMinutes(12); look() }
                asksFor(name, if (says == "On") null else OvernightStep.ControlIqOn)
                if (says != "On") rule.onNodeWithContentDescription("Home, 1 waiting").assertExists()
            }
            inApp(restarted = true) {
                answers(); look()
                asksFor("$name, restarted", if (says == "On") null else OvernightStep.ControlIqOn)
                connected = true; pumpSays = true; answers(); look()
                asksFor("$name, then on", null)
            }
            again()
        }
    }

    /** Control-IQ may be off: nothing that cannot be read takes the night off Now, or keeps it from its last step. */
    @Test
    fun `with the readings or the history not readable, it is on Now after a restart and still ends`() {
        val fails = mapOf("readings" to { on: Boolean -> feedFails = on }, "history" to { on: Boolean -> historyFails = on })
        val pump = mapOf("On" to { pumpSays = true }, "Off" to { pumpSays = false }, "no answer" to { pumpSays = null })
        val ends = listOf<Triple<String, Boolean, () -> Unit>>(
            Triple("X at step 1", false) { did(night::end) }, Triple("carbs at step 1", false) { logs(); look() }, Triple("3 AM", false) { now = at(3); look() },
            Triple("X at step 2", true) { did(night::end) }, Triple("carbs at step 2", true) { logs(); look() }, Triple("6 AM", true) { now = at(6); look() },
        )
        for ((what, fail) in fails) for ((says, set) in pump) for ((way, waits, end) in ends) {
            val name = "$way, $says, no $what"
            if (waits) waiting() else assertTrue(start())
            if (way == "3 AM") until(at(2, 55)); if (way == "6 AM") until(at(5, 55))
            fail(true)
            inApp(restarted = true) {
                answers(); look()
                asksFor(name, if (waits) OvernightStep.Morning else OvernightStep.ControlIqOff)
                set(); end()
                now += Duration.ofSeconds(10); answers(); look()
                if (pumpSays == null) { now += Duration.ofMinutes(12); look() }
                asksFor("$name, ended", if (says == "On") null else OvernightStep.ControlIqOn)
            }
            fail(false)
            again()
        }
        waiting(); until(at(5, 55)); feedFails = true
        until(at(6, 5)); fetch()
        assertEquals("Turn Control-IQ on", card!!.says)
        assertFalse("not worked out from readings it does not have", report!!.ready)
        feedFails = false; look()
        assertNotNull(report!!.measured)
    }

    /** With the service not running, as without the phone's Bluetooth permission, nothing else would look. */
    @Test
    fun `the app opened again shows the round at once, with no service`() {
        waiting(); until(at(1))
        endRounds(); field(TuningRounds::class.java, "instance").set(null, null)
        inApp {
            rule.waitUntil("asked", 10_000) { ShadowLooper.idleMainLooper(); OvernightBasalRound.of(app).state.round != null }
            assertEquals(1, onNow("Turn Control-IQ on"))
        }
    }

    @Test
    fun `with no service it looks again when a look fails, and each minute while the app is open`() {
        waiting(); until(at(1, 55))
        newProcess()
        feedFails = true
        fun minute() { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1)); repeat(100) { ShadowLooper.idleMainLooper(); Thread.sleep(2) } }
        val following = CoroutineScope(Dispatchers.Main).launch { night.followOnScreen() }
        try {
            minute()
            assertEquals("1 of 6 h", card!!.progress)
            feedFails = false
            minute()
            assertEquals("the drift too", "1 of 6 h · Drift 0 mg/dL", card!!.progress)
            now = at(2, 1); minute()
            assertEquals("not on screen", "1 of 6 h", card!!.progress.substringBefore(" ·"))
            onScreen.value = true; minute()
            assertEquals("2 of 6 h", card!!.progress.substringBefore(" ·"))
            now = at(3, 1); minute()
            assertEquals("3 of 6 h", card!!.progress.substringBefore(" ·"))
        } finally {
            following.cancel()
        }
    }

    // What a night comes to

    private fun spoiled() = report!!.spoiled!!.let { it.reason to it.at?.let(Instant::ofEpochMilli) }

    @Test
    fun `three hours count, and less is spoiled by what ended it`() {
        waiting(); until(at(3, 5)); did(night::end); five(118); fetch()
        assertEquals(3, report!!.measured!!.hours)
        again()
        waiting(); until(at(2, 55)); val ended = now; did(night::end); five(118); fetch()
        assertEquals("Ended" to ended, spoiled())
        did { night.save(null) }
        assertEquals(Verdict.Spoiled(SpoiledBy.ENDED_TOO_SOON), rounds.record.value.rounds.last().verdict)
        assertTrue(rounds.record.value.readings.isEmpty())
        again()
        waiting(); until(at(1)); val bolus = now; pumpGaveBolus(); look(); five(118); fetch()
        assertEquals("Bolus" to bolus, spoiled())
        again()
        waiting(); until(at(1)); val ate = now; logs(); look(); five(118); fetch()
        assertEquals("Carbs" to ate, spoiled())
        again()
        waiting(); until(at(1)); turns(controlIqOn = true); val on = now; five(118); fetch()
        assertEquals("Control-IQ on" to on, spoiled())
    }

    @Test
    fun `a temporary rate or a stop at any time of it spoils the night`() {
        fun during(what: Int, from: Instant) {
            waiting(); until(from)
            source = what; five(118); source = 1
            until(at(6, 5)); fetch()
        }
        during(2, at(2))
        assertEquals("Temporary basal" to null, spoiled())
        OvernightBasalRound.file(app).asOnceWritten()
        // Nothing but the file can say so now.
        source = 1; basalFails = true
        newProcess(); look()
        assertEquals("the night's own file is read back", "Temporary basal" to null, spoiled())
        basalFails = false
        did { night.save(null) }
        assertEquals(Verdict.Spoiled(SpoiledBy.TEMPORARY_BASAL), rounds.record.value.rounds.single().verdict)
        TuningRounds.file(app).asOnceWritten()
        newProcess()
        assertEquals("it is read back", Verdict.Spoiled(SpoiledBy.TEMPORARY_BASAL), rounds.record.value.rounds.single().verdict)
        again()
        during(2, at(22, 45))
        assertEquals("before midnight too", "Temporary basal" to null, spoiled())
        again()
        during(0, at(2))
        assertEquals("Basal stopped" to null, spoiled())
        // At step 1 Control-IQ is on, and may stop it itself.
        fun atStep1(then: () -> Unit) { again(); assertTrue(start()); then(); turns(controlIqOn = false); source = 1; given = null; until(at(6, 5)); fetch() }
        atStep1 { source = 3; given = 0; repeat(3) { five(118) } }
        assertNotNull("by Control-IQ, for 11 minutes until it was off", report!!.measured)
        atStep1 { source = 3; given = 0; repeat(4) { five(118) } }
        assertEquals("for 16", "Basal stopped" to null, spoiled())
        atStep1 { source = 0; five(118); source = 1; five(118) }
        assertEquals("by him, for 5", "Basal stopped" to null, spoiled())
        atStep1 {}
        assertNotNull(report!!.measured)
        // Before Start.
        again { now = at(21); source = 3; given = 0; basal(); now = at(21, 20); source = 1; given = null; basal() }
        waiting(); until(at(6, 5)); fetch()
        assertEquals("20 minutes, an hour and a half before", "Basal stopped" to null, spoiled())
        atStep1 { source = 2; five(118); source = 1; five(118) }
        assertEquals("a temporary rate then does spoil it", "Temporary basal" to null, spoiled())
    }

    @Test
    fun `up and down is not steady, and a hole is no reading`() {
        waiting(); until(at(6, 5), wobble = 25); fetch()
        assertEquals("Not steady" to null, spoiled())
        again()
        waiting(); until(at(2)); repeat(7) { five(null) }; until(at(6, 5)); fetch()
        assertEquals("No reading" to null, spoiled())
        again()
        waiting(); until(at(2)); five(39); readings.removeLast().let { readings += it }; reads(118); until(at(6, 5)); fetch()
        assertEquals("a LOW has no number", "No reading" to null, spoiled())
    }

    @Test
    fun `the pump away over 11 minutes, or no correction factor, spoils it`() {
        waiting(); until(at(2))
        connected = false; five(118); five(118); five(118); connected = true
        until(at(6, 5)); fetch(); fetch(); fetch()
        assertEquals("Control-IQ unknown", spoiled().first)
        again()
        correctionFactor = null
        waiting(); until(at(6, 5)); fetch()
        assertEquals("No correction factor" to null, spoiled())
    }

    @Test
    fun `carbs eaten is his own word at the end`() {
        waiting(); until(at(6, 5)); fetch()
        did { night.save(carbsEaten = true) }
        assertEquals("Carbs eaten", report!!.spoiled!!.reason)
        assertEquals(Verdict.Spoiled(SpoiledBy.OTHER_CARBS), rounds.record.value.rounds.single().verdict)
        assertTrue(rounds.record.value.readings.isEmpty())
    }

    @Test
    fun `the rates programmed through the night are kept with it`() {
        waiting(); until(at(3)); rate = 1050
        until(at(6, 5)); fetch()
        assertEquals(0.95, report!!.measured!!.night.value, 0.01)
        did { night.save(false) }
        assertEquals(listOf(0.85, 1.05), rounds.record.value.readings.single().basal.map { it.rate })
        assertEquals(180.0, rounds.record.value.readings.single().basal[1].minute.toDouble(), 5.0)
    }

    /** Another night from nothing, the one before. */
    private fun again(then: () -> Unit = {}) {
        listOf(OvernightBasalRound.file(app), TuningRounds.file(app), ControlIqWatch.file(app), File(ControlIqWatch.file(app).parentFile, "confirmed")).forEach { it.delete() }
        SQLiteDatabase.openDatabase(HarmonicData.storeFile(app).path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("delete from carb_entries") }
        evening = evening.plusDays(1); now = at(22, 32)
        connected = true; pumpSays = true; rate = 850; readings.clear()
        manager.cancelAll()
        evenings(then); newProcess(); answers(); lowAlert(); reads(118); look()
    }

    private companion object { const val SID = 90_002 }
}
