package com.harmonichq.android

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import com.harmonichq.ui.tuning.CarbRatioPanels
import com.harmonichq.ui.tuning.ControlIq
import com.harmonichq.ui.tuning.InTheWay
import com.harmonichq.ui.tuning.RoundStep
import com.jwoglom.controlx2.MainActivity
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.itemLruCache
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog.BolusSource
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusRequestedMsg1HistoryLog
import io.mockk.mockk
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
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
 * A carb ratio round as the app runs it, over the app's own rounds and stores: a made-up pump and sensor in, the steps, the
 * notifications, the report and the kept reading out. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class CarbRatioRoundTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val zone = TimeZone.getDefault()
    private val pumpX2Log = PumpX2Log()
    @get:Rule
    val rule = createEmptyComposeRule()

    private var day = LocalDate.now().minusDays(200)
    private lateinit var now: Instant
    private var seq = 100L
    private var bolusId = 40

    private val readings = mutableListOf<GlucoseReading>()
    private val feed = object : GlucoseFeed {
        override val changes = MutableStateFlow<GlucoseReading?>(null)
        override fun latest() = readings.lastOrNull()
        override fun since(sinceMs: Long) = if (feedFails) error("made up") else readings.filter { it.timeMs >= sinceMs }
    }
    private var connected = true
    private var bolusUnderWay: Boolean? = false
    private var carbsAsked: Int? = 0
    /** Carbs needed, or an old reading, has Now's place. */
    private var placeTaken = false
    private var onBoard: Double? = 0.0
    private var eaten = listOf<Carbs>()
    private var preBolus: Boolean? = false
    private var preBoluses = listOf<Instant>()
    private var otherRound = false
    private var suggestionsEnded = 0
    private var correctionFactor: Double? = 40.0
    private var basalFails = false
    private var feedFails = false
    /** The pump's history, and the pre-boluses, cannot be read. */
    private var bolusesFail = false
    /** The pump's history alone cannot. */
    private var historyFails = false

    /** What the pump answers when it is asked for Control-IQ, and at each reading: null for nothing. */
    private var pumpSays: Boolean? = true
    /** What drives the pump's basal: 1 the profile. */
    private var source = 1

    private lateinit var controlIq: ControlIqWatch
    private lateinit var rounds: TuningRounds
    private lateinit var ratio: CarbRatioRound

    @Before
    fun setUp() {
        mockk<Runnable>() // before the first database: the tests after this could not attach mockk to this JVM
        StoreOnAndroid.use()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        now = at(12)
        BadHistory.newProcess()
        itemLruCache.evictAll()
        field(HarmonicData::class.java, "pumpClock").set(HarmonicData, null)
        Prefs(app).setCurrentPumpSid(SID)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        SQLiteDatabase.openOrCreateDatabase(HarmonicData.storeFile(app), null).use {
            it.execSQL("create table carb_entries (id integer primary key, t text not null, grams real, certainty text not null, source text not null, note text, created_at text not null)")
        }
        morning()
        newProcess()
        answers()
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

    private fun at(hour: Int, minute: Int = 0) = day.atTime(hour, minute).toInstant(ZoneOffset.UTC)
    private fun field(of: Class<*>, name: String) = of.getDeclaredField(name).apply { isAccessible = true }

    private fun newProcess() {
        endRounds()
        controlIq = ControlIqWatch(ControlIqWatch.file(app), { connected }, { now }, { Duration.between(Instant.EPOCH, now) }, { HarmonicData.pumpClock(app) }, { if (connected) answers() })
        rounds = TuningRounds(app, controlIq, { _, _, _ -> error("this round logs nothing") }, {}, { now })
        field(TuningRounds::class.java, "instance").set(null, rounds)
        val own = CarbRatioRound.sources(app)
        ratio = CarbRatioRound(
            app, rounds, controlIq,
            CarbRatioRound.Sources(RoundSources(
                CarbRiseTest.Sources(
                    feed, { connected }, { bolusUnderWay }, { carbsAsked }, { placeTaken }, { onBoard },
                    history = { SuggestionInputs(it, emptyList(), emptyList(), emptyList(), eaten, PumpProfile(listOf(ProfileSegment(0, 0.85, 40.0, 10.0, 110.0))), SuggestionLimits(10.0)) },
                    carbRatio = { 10.0 }, endSuggestion = { suggestionsEnded++ }, estimate = { null },
                ),
                pumpClock = { HarmonicData.pumpClock(app) }, preBolusPending = { preBolus }, otherRound = { otherRound },
                basal = { from, until -> if (basalFails) error("made up") else own.round.basal(from, until) }, correctionFactor = { correctionFactor },
            ), { from, until -> if (bolusesFail) error("made up") else preBoluses.any { it in from..until } }),
        ) { now }
        field(CarbRatioRound::class.java, "instance").set(null, ratio)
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

    private fun keep(type: Int, cargo: ByteArray) = runBlocking {
        HistoryLogDatabase.getDatabase(app).historyLogDao().insert(HistoryLogItem(seq, SID, type, cargo, pumpTime(now), LocalDateTime.now(), LocalDateTime.now()))
        seq++
    }

    /** The pump's basal record, one every five minutes. */
    private fun basal() = ByteArray(26).let { b ->
        fun put(i: Int, v: Long, n: Int) = repeat(n) { b[i + it] = (v shr (8 * it)).toByte() }
        put(0, 279, 2); put(2, pumpTime(now), 4); put(6, seq, 4); put(10, source.toLong(), 2); put(14, if (source == 0) 0 else 850, 2); put(16, 850, 2)
        keep(279, b)
    }

    /** The pump's basal record of the morning, with its clock read as it began. */
    private fun morning() { now = at(8); HarmonicData.pumpClockRead(app, pumpTime(now), now); basal(); now = at(12); basal() }

    private fun bolusRecord(id: Int, status: Int, delivered: Int, by: BolusSource, later: Int) = keep(
        280, BolusDeliveryHistoryLog(pumpTime(now), seq, id, status, setOf(BolusDeliveryHistoryLog.BolusType.CORRECTION), by, 0, 2_000, later, 0, 0, delivered).cargo,
    )

    /** The pump begins a bolus he gave with [grams], and says so in its history. */
    private fun begins(grams: Int = 20, by: BolusSource = BolusSource.GUI, later: Int = 0) {
        bolusId++
        keep(64, BolusRequestedMsg1HistoryLog.buildCargo(pumpTime(now), seq, bolusId, 0, false, grams, 118, 0f, 10_000))
        bolusRecord(bolusId, 1, 0, by, later)
    }

    /** It is over, with [delivered] of the 2 units given. */
    private fun over(delivered: Double = 2.0, by: BolusSource = BolusSource.GUI, later: Int = 0) {
        keep(20, BolusCompletedHistoryLog.buildCargo(pumpTime(now), seq, 3, bolusId, 0f, delivered.toFloat(), 2f))
        bolusRecord(bolusId, 0, (delivered * 1000).roundToInt(), by, later)
    }

    /** A bolus of 2 units, given in a minute. */
    private fun gives(grams: Int = 20, delivered: Double = 2.0, by: BolusSource = BolusSource.GUI, later: Int = 0) {
        begins(grams, by, later); now += Duration.ofMinutes(1); over(delivered, by, later); look()
    }

    private fun reads(mgdl: Int) {
        readings += GlucoseReading(now.toEpochMilli(), mgdl.takeIf { it in 40..400 }, null, if (mgdl < 40) Bound.BELOW else if (mgdl > 400) Bound.ABOVE else Bound.NONE)
        feed.changes.value = readings.last()
    }

    /** Five minutes on: a reading, the pump's answers, its history, and a look. */
    private fun five(mgdl: Int?) {
        now += Duration.ofMinutes(5)
        if (connected) { answers(); basal() }
        if (mgdl != null) reads(mgdl)
        look()
    }

    private fun turns(controlIqOn: Boolean) { now += Duration.ofMinutes(1); pumpSays = controlIqOn; answers(); look() }
    private fun fetch() { runBlocking { TuningRounds.historyStored() }; look() }
    private val card get() = ratio.state.round
    private val report get() = ratio.state.report
    private fun start(grams: Int = 20) = runBlocking { ratio.start(grams) }
    private fun inTheWay() = runBlocking { ratio.check(); ratio.state.check!!.inTheWay }
    private fun did(what: () -> Unit) { what(); ShadowLooper.idleMainLooper(); look() }

    /** The round's own look, as [TuningRounds.follow] has it, then this one's. */
    private fun look() = if (bolusesFail || historyFails) withoutHistory(app) { looks() } else looks()

    private fun looks() {
        runBlocking { rounds.takeOutCarbs() }
        val after = CoroutineScope(Dispatchers.Main).launch { ratio.look() }
        val end = System.nanoTime() + 10_000_000_000
        while (!after.isCompleted) {
            check(System.nanoTime() < end) { "never looked" }
            ShadowLooper.idleMainLooper()
            Thread.sleep(1)
        }
    }

    private fun woken() = shadowOf(app.getSystemService(AlarmManager::class.java)).peekNextScheduledAlarm()?.triggerAtMs?.let(Instant::ofEpochMilli)
    private val round get() = manager.activeNotifications.singleOrNull { it.id == 5307 }?.notification
    private val Notification.title get() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private val Notification.lines get() = extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString().lines()
    private val Notification.buttons get() = actions.orEmpty().map { it.title.toString() }
    private fun Notification.press(name: String) = did { actions.single { it.title == name }.actionIntent.send() }

    /** Whether the phone made a sound since this was last asked. The notification is only posted again for something new. */
    private fun rang() = (round?.let { it.flags and Notification.FLAG_ONLY_ALERT_ONCE == 0 } == true).also { manager.cancel(5307) }
    private fun later(minutes: Long) { now += Duration.ofMinutes(minutes); answers(); look() }

    /** Turn Control-IQ on: at once, and every 15 minutes. */
    private fun sounds() {
        assertEquals("Turn Control-IQ on", card!!.says)
        assertEquals("Turn Control-IQ on", round!!.title)
        assertEquals(listOf("Dismiss"), round!!.buttons)
        assertTrue("at once", rang())
        later(14)
        assertFalse("not before 15 minutes", rang())
        assertEquals("the phone wakes for it", now + Duration.ofMinutes(1), woken())
        later(1)
        assertTrue("every 15 minutes", rang())
    }

    private fun gone() { assertNull(card); assertNull(round); assertNull(report) }

    // To each step

    private fun waiting(grams: Int = 20) { assertTrue(start(grams)); turns(controlIqOn = false); assertEquals(RoundStep.Flat, card!!.step) }
    private fun asked(grams: Int = 20) { waiting(grams); repeat(7) { five(118) }; assertEquals("Bolus and eat $grams g", card!!.says) }
    private fun given() { asked(); gives(); assertEquals("Eat 20 g now", card!!.says) }
    private fun eaten() { given(); did(ratio::done); assertEquals(RoundStep.Level, card!!.step) }

    /** The rest of three hours after the bolus: up to 166 in an hour, down to [after] in another, and level. */
    private fun levels(after: Int = 131) {
        val bolusAt = rounds.record.value.rounds.last().startedAt
        while (now < bolusAt + Duration.ofHours(3)) {
            val m = Duration.between(bolusAt, now).toMinutes() + 5
            five(if (m <= 60) 118 + (m * 0.8).roundToInt() else if (m < 120) (166 + (after - 166) * (m - 60) / 60.0).roundToInt() else after)
        }
    }

    // Starting

    @Test
    fun `what stands in the way is named, and nothing starts`() {
        fun blocked(by: InTheWay, set: () -> Unit, undo: () -> Unit) {
            set()
            assertEquals(by, inTheWay())
            assertFalse(start())
            gone()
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
        blocked(InTheWay("Blood sugar", ">400"), { reads(401) }, { readings.removeLast() })
        blocked(InTheWay("Old reading"), { now += Duration.ofMinutes(12) }, { now -= Duration.ofMinutes(12) })
        blocked(InTheWay("No reading"), { now += Duration.ofMinutes(40) }, { now -= Duration.ofMinutes(40) })
        blocked(InTheWay("Notifications off"), { shadowOf(manager).setNotificationsEnabled(false) }, { shadowOf(manager).setNotificationsEnabled(true) })
        reads(250)
        assertNull("high is no reason", inTheWay())
        onBoard = null
        assertFalse(start())
        onBoard = 0.0; otherRound = true
        assertFalse(start())
        otherRound = false
        assertTrue(start())
        assertFalse("one at a time", start())
    }

    @Test
    fun `a round of another kind that runs in the record stops it`() {
        pumpSays = false; answers()
        runBlocking { rounds.start(RoundKind.CARB_RISE_TEST) }
        assertFalse(start())
        gone()
    }

    // The steps

    @Test
    fun `a round goes from Start to a counted reading`() {
        assertTrue(start())
        assertEquals("a live suggestion goes at Start", 1, suggestionsEnded)
        assertTrue(ratio.pausesBoluses); assertTrue(ratio.state.waiting); assertFalse(ratio.state.startable)
        assertEquals("Turn Control-IQ off", card!!.says)
        assertEquals("Turn Control-IQ off" to listOf("Carb ratio · Step 1 of 5"), round!!.title to round!!.lines)
        assertTrue(rang())
        five(118)
        assertFalse("once", rang())

        turns(controlIqOn = false)
        assertEquals("Waiting for steady glucose", card!!.says)
        assertFalse(ratio.state.waiting)
        repeat(6) { five(118) }
        assertEquals("25 of 30 min", card!!.brief!!.words)
        assertFalse(rang())
        five(118)
        assertEquals("Bolus and eat 20 g", card!!.says)
        assertEquals("Bolus and eat 20 g" to listOf("Carb ratio · Step 3 of 5", "Control-IQ Off"), round!!.title to round!!.lines)
        assertTrue("no Done before the bolus", round!!.buttons.isEmpty() && !card!!.canSayAte)
        assertTrue(rang())
        five(118)
        assertFalse("once", rang())
        assertTrue("nothing is in the record yet", rounds.record.value.rounds.isEmpty())

        val bolusAt = now
        gives()
        assertEquals("Eat 20 g now", card!!.says)
        assertEquals(listOf("Done"), round!!.buttons)
        assertTrue(rang())
        val kept = rounds.record.value.running!!
        assertEquals(listOf(RoundKind.CARB_RATIO, bolusAt, bolusId, 20), listOf(kept.kind, kept.startedAt, kept.bolus, kept.grams))
        round.let { five(118) }
        assertFalse("it says so once", rang())
        did(ratio::done)
        assertEquals("Wait to level off", card!!.says)
        assertEquals(listOf("0 of 3 h", "Change 0 mg/dL"), card!!.notes.map { it.words })
        assertFalse(ratio.state.waiting)
        assertFalse(rang())
        assertEquals("the phone wakes for its end", bolusAt + Duration.ofHours(3), woken())
        levels()

        assertFalse(report!!.ready)
        assertEquals("Turn Control-IQ on", card!!.says)
        assertEquals(listOf("Carb ratio · Step 5 of 5", "Control-IQ Off"), round!!.lines)
        sounds()
        fetch()
        val measured = report!!.measured!!
        // 1.94 of the 2 units have acted, and 13 mg/dL at 40 a unit are 0.325 more: 20 g for 2.265.
        assertEquals(8.83, measured.value, 0.01)
        assertEquals("20 g · 118 → 131", measured.made)
        assertEquals(bolusAt.atZone(ZoneOffset.UTC).toLocalDateTime(), measured.at)

        turns(controlIqOn = true)
        assertNull(card); assertNull(round)
        assertFalse(ratio.pausesBoluses)
        assertTrue("the report still waits", ratio.state.waiting && !ratio.state.startable)
        did { ratio.save(null) }
        assertNull("he has to answer", rounds.record.value.rounds.single().verdict)
        did { ratio.save(otherCarbs = false) }
        gone()
        assertTrue(ratio.state.startable)
        val reading = rounds.record.value.readings.single()
        assertEquals(listOf(ReadingSource.CARB_RATIO_ROUND, TuningSetting.CARB_RATIO, ReadingUnit.GRAMS_PER_UNIT), listOf(reading.source, reading.setting, reading.unit))
        assertEquals(listOf(20.0, 2.0, 40.0, 10.0), listOf(reading.grams, reading.units, reading.correctionFactor, reading.carbRatio))
        newProcess()
        assertEquals(reading, rounds.record.value.readings.single())
    }

    @Test
    fun `other carbs is his own word at the end`() {
        eaten(); levels(); fetch()
        did { ratio.save(otherCarbs = true) }
        assertEquals("Other carbs", report!!.spoiled!!.reason)
        assertTrue(rounds.record.value.readings.isEmpty())
    }

    @Test
    fun `step 3 goes back when glucose moves, and asks again`() {
        asked(); rang()
        five(104) // 14 lower
        assertEquals(RoundStep.Flat, card!!.step)
        assertFalse(rang())
        repeat(6) { five(104) }
        assertEquals("Bolus and eat 20 g", card!!.says)
        assertTrue("anew", rang())
        fun goesBack(by: () -> Unit) { by(); look(); assertEquals(RoundStep.Flat, card!!.step) }
        goesBack { connected = false }
        connected = true; look()
        goesBack { carbsAsked = 15 }
        carbsAsked = 0; look()
        goesBack { carbsAsked = null }
        carbsAsked = 0; look()
        assertEquals(RoundStep.Eat, card!!.step)
        goesBack { now += Duration.ofMinutes(11) }
    }

    @Test
    fun `once its bolus is in, step 3 never goes back`() {
        given()
        for (mgdl in listOf(104, 90, 66)) { five(mgdl); assertEquals("Eat 20 g now", card!!.says) }
        now += Duration.ofMinutes(12); look()
        assertEquals("with no reading", "Eat 20 g now", card!!.says)
        connected = false; look()
        assertEquals("nor the pump", "Eat 20 g now", card!!.says)
    }

    @Test
    fun `a bolus as step 3 had just gone back is still its own`() {
        asked()
        five(104)
        assertEquals(RoundStep.Flat, card!!.step)
        now += Duration.ofMinutes(4); gives()
        assertEquals("Eat 20 g now", card!!.says)
        again()
        asked(); five(104); now += Duration.ofMinutes(6); gives()
        assertEquals("not 6 minutes after", "Bolus", report!!.spoiled!!.reason)
    }

    @Test
    fun `under Carbs needed there is no Done, and none of its own sounds`() {
        given(); rang()
        carbsAsked = 15; placeTaken = true; look()
        assertFalse(card!!.canSayAte)
        assertTrue(round!!.buttons.isEmpty())
        did(ratio::done)
        assertEquals("nor by a tap from before", RoundStep.Eat, card!!.step)
        carbsAsked = 0; placeTaken = false; look()
        assertTrue(card!!.canSayAte)
        again()
        asked(); rang()
        placeTaken = true; gives()
        assertFalse(rang())
        placeTaken = false; look()
        assertTrue("then it says to eat", rang())
        placeTaken = true; did(ratio::end)
        assertTrue("Turn Control-IQ on sounds even then", rang())
    }

    @Test
    fun `glucose that rises says he ate`() {
        given()
        five(120); five(126); five(134); five(142)
        assertEquals(RoundStep.Level, card!!.step)
    }

    @Test
    fun `Done on the notification is the same`() {
        given()
        round!!.press("Done")
        assertEquals(RoundStep.Level, card!!.step)
    }

    @Test
    fun `after two hours of waiting it says not today`() {
        waiting()
        repeat(24) { five(if (it % 2 == 0) 118 else 135) }
        assertTrue(card!!.notToday); assertTrue(ratio.state.waiting)
        assertTrue(rang())
        five(118)
        assertFalse("once", rang())
    }

    @Test
    fun `it goes on where it was after a restart at each step`() {
        fun restarts() { rang(); val was = card; newProcess(); answers(); look(); assertEquals(was, card); assertFalse("no second alert", rang()); assertTrue(ratio.pausesBoluses) }
        assertTrue(start()); restarts()
        turns(controlIqOn = false); repeat(3) { five(118) }; restarts()
        repeat(4) { five(118) }; assertEquals(RoundStep.Eat, card!!.step); restarts()
        gives(); assertTrue(card!!.bolused); restarts()
        did(ratio::done); five(120); restarts()
        levels(); restarts()
        fetch(); restarts()
        assertEquals(8.83, report!!.measured!!.value, 0.01)
        did { ratio.save(false) }; restarts()
        assertTrue(report!!.answered)
        turns(controlIqOn = true); gone()
        newProcess(); answers(); look(); gone()
    }

    @Test
    fun `away as the bolus was given, and to the end, it ends then`() {
        asked()
        val bolusAt = now
        begins(); now += Duration.ofMinutes(1); over()
        while (now < bolusAt + Duration.ofMinutes(200)) {
            now += Duration.ofMinutes(5); val m = Duration.between(bolusAt, now).toMinutes(); basal(); answers()
            reads(if (m <= 60) 118 + (m * 0.8).roundToInt() else if (m < 120) (166 - 35 * (m - 60) / 60.0).roundToInt() else 131)
        }
        newProcess(); answers(); look(); fetch()
        assertEquals(Ending(EndedBy.FINISHED, bolusAt + Duration.ofHours(3)), rounds.record.value.rounds.single().ending)
        assertEquals(8.83, report!!.measured!!.value, 0.05)
    }

    // Its own bolus, and others

    private fun live(vararg statuses: Int, id: Int) {
        val following = CoroutineScope(Dispatchers.Main).launch { rounds.follow() }
        ShadowLooper.idleMainLooper()
        statuses.forEach { rounds.onPumpMessage(CurrentBolusStatusResponse(it, id, pumpTime(now), 2_000, BolusSource.GUI.id(), 1)) }
        val end = System.nanoTime() + 300_000_000
        while (System.nanoTime() < end) { ShadowLooper.idleMainLooper(); Thread.sleep(5) }
        following.cancel()
        look()
    }

    @Test
    fun `it says to eat once the bolus is delivered, and the history makes it no second one`() {
        asked(); rang()
        bolusUnderWay = true
        live(1, id = bolusId + 1)
        val kept = rounds.record.value.rounds.single()
        assertEquals("while the pump gives it", "Bolus and eat 20 g", card!!.says)
        assertFalse(card!!.canSayAte)
        assertFalse("with no second sound", rang())
        live(0, id = 0)
        assertEquals("Eat 20 g now", card!!.says)
        assertTrue(rang())
        bolusUnderWay = false
        now += Duration.ofSeconds(1); begins(); now += Duration.ofMinutes(1); over()
        five(118); five(119)
        assertEquals("Eat 20 g now", card!!.says)
        assertEquals(kept, rounds.record.value.rounds.single())
        levels(); fetch()
        assertEquals(8.8, report!!.measured!!.value, 0.1)
    }

    @Test
    fun `with no word that it was delivered, it says to eat after 5 minutes and never asks for another`() {
        asked()
        begins(); look()
        assertEquals("Bolus and eat 20 g", card!!.says)
        assertEquals("the phone wakes for it", now + Duration.ofMinutes(5), woken())
        connected = false
        now += Duration.ofMinutes(4); look()
        assertEquals("Bolus and eat 20 g", card!!.says)
        now += Duration.ofMinutes(1); look()
        assertEquals("Eat 20 g now", card!!.says)
    }

    @Test
    fun `any other bolus ends it, and Control-IQ's own is never the round's`() {
        eaten()
        gives(by = BolusSource.CONTROL_IQ_AUTO_BOLUS, grams = 0); look()
        assertEquals("Control-IQ's own names itself", EndedBy.AUTOMATIC_BOLUS, rounds.record.value.rounds.single().ending!!.by)
        again()
        asked(); gives(by = BolusSource.CONTROL_IQ_AUTO_BOLUS, grams = 0)
        assertEquals("never the round's own", "Bolus and eat 20 g", card!!.says)
        again()
        eaten(); val second = now
        gives(grams = 0); sounds(); five(118); fetch()
        assertEquals(Ending(EndedBy.BOLUS, second), rounds.record.value.rounds.single().ending)
        assertEquals("Bolus" to RoundStep.Level, report!!.spoiled!!.let { it.reason to it.step })
    }

    @Test
    fun `a bolus that cannot be measured by ends it, by its reason`() {
        fun ends(why: String, how: () -> Unit) {
            asked(); how(); look(); five(118); fetch()
            assertEquals(why, report!!.spoiled!!.reason)
            assertEquals(why, "Turn Control-IQ on", card!!.says)
            did { ratio.save(null) }
            assertTrue(rounds.record.value.readings.isEmpty())
            again()
        }
        ends("Other carbs") { gives(grams = 35) }
        ends("Other carbs") { gives(grams = 0) }
        ends("Bolus canceled") { gives(delivered = 1.2) }
        ends("Extended bolus") { gives(later = 800) }
        ends("Pre-bolus") { preBoluses = listOf(now); gives(grams = 0) }
        ends("Pre-bolus") { gives(); preBoluses = listOf(now); look() }
    }

    @Test
    fun `carbs at any time of it end it, and those for a low are Other carbs too`() {
        eaten()
        repeat(4) { five(110) }; five(66)
        logs(grams = 15.0); look(); sounds(); five(80); fetch()
        assertEquals("Other carbs", report!!.spoiled!!.reason)
        again()
        eaten(); logs(grams = null); look()
        assertEquals("with no amount", "Turn Control-IQ on", card!!.says)
    }

    @Test
    fun `what he does right after it ends is none of it`() {
        eaten(); levels()
        now += Duration.ofMinutes(1); logs(grams = 40.0); gives(grams = 40); preBoluses = listOf(now); five(131); fetch()
        assertEquals(8.83, report!!.measured!!.value, 0.01)
    }

    // The endings: the pump Off, On, not answering and not connected

    /** Every way a round ends, at each step, against everything the pump can say. */
    @Test
    fun `however it ends, it asks for Control-IQ unless the pump says on, and sounds`() {
        val pump = mapOf(
            "On" to { pumpSays = true }, "Off" to { pumpSays = false }, "no answer" to { pumpSays = null },
            "not connected" to { pumpSays = null; connected = false },
        )
        val his = mapOf("X" to { did(ratio::end) }, "carbs" to { logs() }, "a bolus" to { gives(grams = 5) }, "a pre-bolus" to { preBoluses = listOf(now) })
        val steps = mapOf<String, () -> Unit>("step 1" to { assertTrue(start()) }, "step 2" to { waiting(); five(118) }, "step 3" to { asked() }, "step 3, bolus in" to { given() }, "step 4" to { eaten() })
        for ((says, set) in pump) for ((way, end) in his) for ((step, to) in steps) {
            val name = "$way at $step, $says"
            to(); rang(); set(); end(); look()
            now += Duration.ofSeconds(10); answers(); look()
            val heard = rang()
            // An old answer is good for 11 minutes: until then the pump has only not said otherwise.
            if (says != "On" && says != "Off") { now += Duration.ofMinutes(12); look() }
            if (says == "On") {
                assertNull(name, card); assertNull(name, round); assertFalse(name, ratio.pausesBoluses)
            } else {
                assertEquals(name, "Turn Control-IQ on", card!!.says)
                assertEquals(name, if (says == "Off") "Control-IQ Off" else "Control-IQ Unknown", card!!.warning)
                assertTrue(name, ratio.pausesBoluses)
                assertTrue(name, heard)
                later(15)
                assertTrue("$name, again", rang())
            }
            assertEquals("$name, its report", step == "step 1", report == null)
            again()
        }
    }

    @Test
    fun `Control-IQ on again ends it at each step after the first`() {
        for (to in listOf<() -> Unit>({ waiting() }, { asked() }, { given() }, { eaten() })) {
            to(); turns(controlIqOn = true)
            assertNull(card); assertNull(round)
            five(118); fetch()
            assertEquals("Control-IQ on", report!!.spoiled!!.reason)
            did { ratio.save(null) }
            gone()
            again()
        }
    }

    @Test
    fun `ended before its bolus, the report says at which step, and nothing is in the record`() {
        waiting(); five(118); did(ratio::end)
        assertEquals("Ended" to RoundStep.Flat, report!!.spoiled!!.let { it.reason to it.step })
        again()
        asked(); did(ratio::end)
        assertEquals("Ended" to RoundStep.Eat, report!!.spoiled!!.let { it.reason to it.step })
        did(ratio::reportShown)
        assertTrue(report!!.shown)
        newProcess(); answers(); look()
        assertTrue("after a restart too", report!!.shown)
        did { ratio.save(null) }
        assertTrue(report!!.answered)
        assertTrue(rounds.record.value.rounds.isEmpty())
        assertEquals("Turn Control-IQ on", card!!.says)
        turns(controlIqOn = true)
        gone()
    }

    @Test
    fun `gone with Control-IQ on, it is watched for 30 minutes`() {
        fun x() { assertTrue(start()); rang(); did(ratio::end); gone(); assertTrue(ratio.state.startable) }
        x(); five(118); gone()
        turns(controlIqOn = false)
        assertNull(report)
        sounds()
        again()
        x(); repeat(6) { five(118) }
        later(1); turns(controlIqOn = false)
        gone()
        again()
        x()
        assertTrue("another can start meanwhile", start())
        assertEquals(RoundStep.ControlIqOff, card!!.step)
    }

    @Test
    fun `X at step 1 gives the pump a moment to answer, also over a restart`() {
        assertTrue(start()); rang(); pumpSays = null
        did(ratio::end)
        assertNull(card); assertTrue(ratio.pausesBoluses); assertFalse(start())
        now += Duration.ofSeconds(4); newProcess(); look()
        assertNull(card)
        assertEquals("the phone wakes for its end", now + Duration.ofSeconds(6), woken())
        now += Duration.ofSeconds(6); look()
        assertEquals(ControlIq.Unknown, card!!.controlIq)
        assertTrue(rang())
        pumpSays = true; answers(); look()
        gone()
    }

    @Test
    fun `Dismiss ends the sound and not the card`() {
        eaten(); did(ratio::end)
        assertTrue(rang()); later(15)
        round!!.press("Dismiss")
        rang()
        later(15)
        assertFalse(rang())
        assertEquals("Turn Control-IQ on", card!!.says)
        turns(controlIqOn = true)
        assertNull(card)
    }

    @Test
    fun `with notifications off it says so, and sounds once they are on`() {
        eaten(); rang()
        shadowOf(manager).setNotificationsEnabled(false)
        did(ratio::end)
        assertTrue(card!!.notificationsOff)
        assertFalse(rang())
        shadowOf(manager).setNotificationsEnabled(true); look()
        assertTrue(rang())
    }

    // What lasts

    @Test
    fun `its own file lost or broken, it is made again from its round`() {
        val broken = { f: File -> f.writeText("{\"startedAt\":") }
        for (spoil in listOf<(File) -> Unit>(broken, { it.delete() })) {
            fun without() { spoil(CarbRatioRound.file(app)); newProcess(); answers(); look() }
            given(); now += Duration.ofMinutes(8); answers(); without()
            assertEquals("9 minutes after the bolus", "Eat 20 g now", card!!.says)
            now += Duration.ofMinutes(2); answers(); without()
            assertEquals("11 minutes after, he is not told to eat again", RoundStep.Level, card!!.step)
            assertTrue(ratio.pausesBoluses)
            levels(); without(); fetch()
            assertEquals("Turn Control-IQ on", card!!.says)
            assertEquals(8.83, report!!.measured!!.value, 0.01)
            did { ratio.save(false) }
            without()
            assertEquals("answered, and Control-IQ still off", "Turn Control-IQ on", card!!.says)
            turns(controlIqOn = true); gone()
            without(); gone()
            again()
        }
    }

    @Test
    fun `its record lost, it asks for Control-IQ`() {
        eaten(); rang()
        TuningRounds.file(app).delete()
        newProcess(); answers(); look()
        assertEquals("No history", report!!.spoiled!!.reason)
        sounds()
        did { ratio.save(null) }
        turns(controlIqOn = true)
        gone()
    }

    @Test
    fun `stopped between the record and its own file, it is one round`() {
        asked()
        val before = CarbRatioRound.file(app).readText()
        gives()
        CarbRatioRound.file(app).writeText(before)
        newProcess(); answers(); look()
        assertEquals("Eat 20 g now", card!!.says)
        assertEquals(1, rounds.record.value.rounds.size)
    }

    @Test
    fun `a failed read of the history does not stop it asking for Control-IQ`() {
        eaten(); basalFails = true
        levels(); fetch()
        assertFalse(report!!.ready)
        sounds()
        basalFails = false; look()
        assertTrue(report!!.ready)
    }

    @Test
    fun `with the boluses not readable all through, it ends at 3 hours and asks for Control-IQ`() {
        eaten(); rang()
        bolusesFail = true
        val bolusAt = rounds.record.value.running!!.startedAt
        levels()
        assertEquals(Ending(EndedBy.FINISHED, bolusAt + Duration.ofHours(3)), rounds.record.value.rounds.single().ending)
        sounds()
        bolusesFail = false; fetch()
        assertEquals(8.83, report!!.measured!!.value, 0.01)
    }

    @Test
    fun `it looks by itself at each reading, and at what the pump says`() {
        assertTrue(start()); rang()
        val following = CoroutineScope(Dispatchers.Main).launch { ratio.follow() }
        fun waits(what: String, holds: () -> Boolean) {
            val end = System.nanoTime() + 10_000_000_000
            while (!holds()) { check(System.nanoTime() < end) { "never: $what" }; ShadowLooper.idleMainLooper(); Thread.sleep(1) }
        }
        try {
            now += Duration.ofMinutes(1); pumpSays = false; answers()
            ratio.onPumpMessage(ControlIQInfoV2Response(false, 150, 1, 40, 0, 0, 0, 0, 0, 0, 0, 0))
            waits("Control-IQ off") { card?.step == RoundStep.Flat }
            repeat(7) { now += Duration.ofMinutes(5); answers(); reads(118); ShadowLooper.idleMainLooper() }
            waits("steady") { card?.step == RoundStep.Eat }
        } finally {
            following.cancel()
        }
    }

    // What it comes to

    private fun spoiled() = report!!.spoiled!!.reason

    @Test
    fun `what may read wrong does not count`() {
        // Moving as he bolused.
        asked()
        five(124); gives(); did(ratio::done); levels(); fetch()
        assertTrue("6 up in five minutes is within flat", report!!.ready)
        again()
        // Still moving at three hours.
        eaten()
        repeat(35) { five(120 + it * 2) }; five(190); fetch()
        assertEquals("Not level", spoiled())
        again()
        // No readings in the last half hour.
        eaten(); repeat(30) { five(131) }; repeat(6) { five(null) }; fetch()
        assertEquals("No reading", spoiled())
        again()
        // The pump away for more than 11 minutes.
        eaten(); connected = false; repeat(3) { five(131) }; connected = true; levels(); fetch(); fetch(); fetch()
        assertEquals("Control-IQ unknown", spoiled())
        again()
        // Another basal than the profile's.
        eaten(); source = 2; five(120); source = 1; levels(); fetch()
        assertEquals("Temporary basal", spoiled())
        CarbRatioRound.file(app).asOnceWritten(); basalFails = true; newProcess(); answers(); look()
        assertEquals("read back", "Temporary basal", spoiled())
        again()
        eaten(); source = 0; five(120); source = 1; levels(); fetch()
        assertEquals("Basal stopped", spoiled())
        again()
        correctionFactor = null
        eaten(); levels(); fetch()
        assertEquals("No correction factor", spoiled())
        correctionFactor = 40.0
        again()
        // 21 lower at 40 a unit is over a quarter of the 2 units.
        eaten(); levels(after = 97); fetch()
        assertEquals("Not level", spoiled())
        again()
        // Carbs from before Start, logged once it ran.
        val began = now
        eaten(); logs(at = began - Duration.ofHours(2)); levels(); fetch()
        assertEquals("Other carbs", spoiled())
    }

    @Test
    fun `ended lower is a weaker ratio`() {
        eaten(); levels(after = 100); fetch()
        // 1.94 less 18 at 40 a unit, 0.45: 20 g for 1.49.
        assertEquals(13.42, report!!.measured!!.value, 0.05)
    }

    // In the running app, with this round in it

    /** The app open on Now; with [restarted] its process is a new one. Its service does not run here: [look] stands in for it. */
    private fun inApp(restarted: Boolean = false, what: (ActivityScenario<MainActivity>) -> Unit) {
        if (restarted) { newProcess(); if (connected) answers(); look() }
        openApp(what)
    }

    private fun shown(words: String) = rule.onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().size

    /** What Now and the notification ask of him is the same, or there is neither. */
    private fun asksFor(name: String, says: String?) {
        rule.waitForIdle()
        for (s in listOf("Turn Control-IQ off", "Waiting for steady glucose", "Bolus and eat 20 g", "Eat 20 g now", "Wait to level off", "Turn Control-IQ on"))
            assertEquals("$name: $s on Now", (if (s == says) 1 else 0) + if (s == says && s == "Turn Control-IQ on" && CarbRatioPanels.of(ratio).up) 1 else 0, shown(s))
        assertEquals("$name: the notification", says, round?.title)
        val runs = says != null && says != "Turn Control-IQ on"
        assertEquals("$name: X", if (runs) 1 else 0, rule.onAllNodesWithContentDescription("End round").fetchSemanticsNodes().size)
        assertEquals("$name: Ends round", if (!runs) 0 else if (says == "Bolus and eat 20 g") 1 else 2, shown("Ends round"))
    }

    private val steps = mapOf<String, Pair<String, () -> Unit>>(
        "step 1" to ("Turn Control-IQ off" to { assertTrue(start()) }), "step 2" to ("Waiting for steady glucose" to { waiting(); five(118) }),
        "step 3" to ("Bolus and eat 20 g" to { asked() }), "step 3, bolus in" to ("Eat 20 g now" to { given() }), "step 4" to ("Wait to level off" to { eaten(); five(120) }),
    )

    @Test
    fun `Start on Carb ratio's page opens the panel, and Start puts step 1 on Now`() {
        look()
        inApp {
            rule.onNodeWithContentDescription("Insights").performClick()
            rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()
            rule.onNodeWithText("Carb ratio").performScrollTo().performClick()
            rule.onNodeWithContentDescription("Start ratio test").performScrollTo().performClick()
            rule.onNodeWithText("Fast carbs only").assertExists()
            rule.waitUntil("nothing in the way: ${ratio.state}", 10_000) { ShadowLooper.idleMainLooper(); ratio.state.check?.let { c -> c.onBoard != null && c.inTheWay == null } == true }
            rule.onAllNodesWithText("Start").onLast().performClick()
            rule.waitUntil("started", 10_000) { ShadowLooper.idleMainLooper(); card != null }
            rule.onNodeWithContentDescription("Home, 1 waiting").assertIsSelected()
            asksFor("started", "Turn Control-IQ off")
        }
    }

    @Test
    fun `each step is on Now and in the notification, after a restart too`() {
        for ((step, to) in steps) {
            val (says, go) = to
            go()
            inApp { asksFor(step, says) }
            inApp(restarted = true) { asksFor("$step, restarted", says) }
            again()
        }
    }

    /** The endings of docs/design/tuning-rounds.md against all the pump can say, with the app open, and once more after a restart at that point. */
    @Test
    fun `however it ends, Now and the notification ask for Control-IQ unless the pump says on, after a restart too`() {
        val pump = mapOf(
            "On" to { pumpSays = true }, "Off" to { pumpSays = false }, "no answer" to { pumpSays = null },
            "not connected" to { pumpSays = null; connected = false },
        )
        val his = mapOf(
            "X" to { rule.onNodeWithContentDescription("End round").performClick(); rule.onNodeWithText("End").performClick(); ShadowLooper.idleMainLooper(); look() },
            "carbs" to { logs(); look() }, "a bolus" to { gives(grams = 5) }, "a pre-bolus" to { preBoluses = listOf(now); look() },
        )
        val hours = "3 hours" to { now = rounds.record.value.running!!.startedAt + Duration.ofHours(3); look() }
        for ((says, set) in pump) for ((step, to) in steps) for ((way, end) in if (step == "step 4") his + hours else his) {
            val name = "$way at $step, $says"
            to.second()
            val then = if (says == "On") null else "Turn Control-IQ on"
            inApp {
                set(); end()
                now += Duration.ofSeconds(10); answers(); look()
                // An old answer is good for 11 minutes.
                if (pumpSays == null) { now += Duration.ofMinutes(12); look() }
                asksFor(name, then)
                if (then != null) rule.onNodeWithContentDescription("Home, 1 waiting").assertExists()
            }
            inApp(restarted = true) {
                asksFor("$name, restarted", then)
                connected = true; pumpSays = true; answers(); look()
                asksFor("$name, then on", null)
            }
            again()
        }
    }

    @Test
    fun `with the history not readable, a bolus the pump was seen giving is the round's, and he is told to eat`() {
        for (over in listOf(false, true)) {
            asked(); rang(); historyFails = true
            now += Duration.ofSeconds(30)
            live(1, id = bolusId + 1)
            val began = now
            look()
            assertEquals("while the pump gives it", "Bolus and eat 20 g", card!!.says)
            assertEquals(began, rounds.record.value.running!!.startedAt)
            if (over) live(0, id = 0) else { now = began + Duration.ofMinutes(5); answers(); reads(118) }
            look()
            assertEquals("Eat 20 g now", card!!.says)
            assertTrue(card!!.bolusEnds); assertTrue(rang())
            historyFails = false
            now = began; begins(); now += Duration.ofMinutes(5); over(); look()
            assertEquals("the history makes it no second one", "Eat 20 g now", card!!.says)
            again()
        }
    }

    @Test
    fun `with the history, the carb log or the pre-boluses not readable at step 2, it does not ask for a bolus`() {
        fun carbs(from: String, to: String) = SQLiteDatabase.openDatabase(HarmonicData.storeFile(app).path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("alter table $from rename to $to") }
        val fails = mapOf<String, (Boolean) -> Unit>(
            "history" to { historyFails = it }, "carb log" to { if (it) carbs("carb_entries", "away") else carbs("away", "carb_entries") }, "pre-boluses" to { bolusesFail = it },
        )
        for ((what, fail) in fails) {
            waiting(); rang()
            fail(true)
            repeat(8) { five(118) }
            assertEquals(what, "Waiting for steady glucose", card!!.says)
            assertFalse(what, rang())
            fail(false); look()
            assertEquals("$what again", "Bolus and eat 20 g", card!!.says)
            again()
        }
    }

    /** With the service not running, as without the phone's Bluetooth permission, nothing else would look. */
    @Test
    fun `the app opened again shows the round at once, with no service`() {
        eaten()
        endRounds(); field(TuningRounds::class.java, "instance").set(null, null)
        inApp {
            rule.waitUntil("asked", 10_000) { ShadowLooper.idleMainLooper(); CarbRatioRound.of(app).state.round != null }
            assertEquals(1, shown("Turn Control-IQ on"))
        }
    }

    /** Control-IQ may be off: nothing that cannot be read takes the round off Now, or keeps it from its last step. */
    @Test
    fun `with the readings or the boluses not readable, it is on Now after a restart, asks for no bolus, and still ends`() {
        val fails = mapOf("readings" to { on: Boolean -> feedFails = on }, "boluses" to { on: Boolean -> bolusesFail = on })
        for ((what, fail) in fails) for ((step, to) in steps) {
            val name = "$step, no $what"
            val (says, go) = to
            go()
            fail(true)
            inApp(restarted = true) {
                asksFor(name, if (step == "step 3") "Waiting for steady glucose" else says)
                did(ratio::end)
                now += Duration.ofSeconds(10); answers(); look()
                asksFor("$name, X", if (step == "step 1") null else "Turn Control-IQ on")
            }
            fail(false)
            again()
        }
        eaten(); rang(); feedFails = true
        levels()
        assertEquals("Turn Control-IQ on", card!!.says); assertTrue(rang())
        fetch()
        assertFalse("not worked out from readings it does not have", report!!.ready)
        feedFails = false; look()
        assertTrue(report!!.ready)
    }

    @Test
    fun `with no service it looks again when a look could not read all`() {
        asked(); newProcess(); answers(); feedFails = true
        fun minute() { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1)); repeat(100) { ShadowLooper.idleMainLooper(); Thread.sleep(2) } }
        val following = CoroutineScope(Dispatchers.Main).launch { ratio.followOnScreen() }
        try {
            minute()
            assertEquals("Waiting for steady glucose", card!!.says)
            feedFails = false; minute()
            assertEquals("Bolus and eat 20 g", card!!.says)
        } finally {
            following.cancel()
        }
    }

    /** Another day from nothing. */
    private fun again() {
        listOf(CarbRatioRound.file(app), TuningRounds.file(app), ControlIqWatch.file(app), File(ControlIqWatch.file(app).parentFile, "confirmed")).forEach { it.delete() }
        SQLiteDatabase.openDatabase(HarmonicData.storeFile(app).path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("delete from carb_entries") }
        day = day.plusDays(1); now = at(12)
        connected = true; pumpSays = true; source = 1; readings.clear(); preBoluses = emptyList(); bolusUnderWay = false; carbsAsked = 0; placeTaken = false; basalFails = false
        manager.cancelAll()
        morning(); newProcess(); answers(); reads(118); look()
    }

    private companion object { const val SID = 90_003 }
}
