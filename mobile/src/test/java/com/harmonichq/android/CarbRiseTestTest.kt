package com.harmonichq.android

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.database.sqlite.SQLiteDatabase
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import com.harmonichq.ui.insights.Estimate
import com.harmonichq.ui.tuning.ControlIq
import com.harmonichq.ui.tuning.InTheWay
import com.harmonichq.ui.tuning.RoundReport
import com.harmonichq.ui.tuning.RoundStep
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.itemLruCache
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog.BolusSource
import io.mockk.mockk
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlin.random.Random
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
 * The carb-rise test as the app runs it, over the app's own rounds and stores: a made-up pump and sensor in,
 * the card, the notification, the report and the kept reading out. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class CarbRiseTestTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val present = Instant.ofEpochSecond(Instant.now().epochSecond)
    private var now = present - Duration.ofHours(12)
    private var seq = 100L
    private val pumpX2Log = PumpX2Log()
    @get:Rule
    val rule = createEmptyComposeRule()
    private var lastBasal: Instant? = null

    private val readings = mutableListOf<GlucoseReading>()
    private val feed = object : GlucoseFeed {
        override val changes = MutableStateFlow<GlucoseReading?>(null)
        override fun latest() = readings.lastOrNull()
        override fun since(sinceMs: Long) = if (feedFails) error("made up") else readings.filter { it.timeMs >= sinceMs }
    }
    private var feedFails = false
    /** The pump's history cannot be read. */
    private var historyFails = false
    private var connected = true
    private var bolusUnderWay: Boolean? = false
    private var carbsAsked: Int? = 0
    /** The app's own answers in place of these, from HarmonicSuggestions and the engine's store. */
    private val own = CarbRiseTest.sources(app)
    private var ownAnswers = false
    private var ownCarbRatio = false
    private var placeTaken = false
    private var otherRound = false
    private var onBoard: Double? = 0.0
    private var eaten = listOf<Carbs>()
    private var historyRead = true
    private var suggestionsEnded = 0
    private var carbLogFails = false
    /** What the pump says when it is asked: null for nothing. */
    private var pumpSays: Boolean? = null

    private lateinit var controlIq: ControlIqWatch
    private lateinit var rounds: TuningRounds
    private lateinit var test: CarbRiseTest

    @Before
    fun setUp() {
        mockk<Runnable>() // before the first database: the tests after this could not attach mockk to this JVM
        StoreOnAndroid.use()
        BadHistory.newProcess()
        itemLruCache.evictAll()
        field(HarmonicData::class.java, "pumpClock").set(HarmonicData, null)
        Prefs(app).setCurrentPumpSid(SID)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        SQLiteDatabase.openOrCreateDatabase(HarmonicData.storeFile(app), null).use {
            it.execSQL("create table carb_entries (id integer primary key, t text not null, grams real, certainty text not null, source text not null, note text, created_at text not null)")
        }
        basal()
        newProcess()
        answers(on = true)
        reads(120)
    }

    @After
    fun tearDown() {
        ShadowLooper.idleMainLooper()
        BadHistory.newProcess()
        pumpX2Log.restore()
        endRounds()
        field(TuningRounds::class.java, "instance").set(null, null)
    }

    private fun field(of: Class<*>, name: String) = of.getDeclaredField(name).apply { isAccessible = true }

    private fun newProcess() {
        endRounds()
        controlIq = ControlIqWatch(ControlIqWatch.file(app), { connected }, { now }, { Duration.between(present - Duration.ofDays(3), now) }, { HarmonicData.pumpClock(app) }, { pumpSays?.let(::answers) })
        rounds = TuningRounds(
            app, controlIq, { at, grams, note -> check(!carbLogFails) { "made up" }; log(at, grams, note) },
            { store("delete from carb_entries where id = ?", it) }, { now },
        )
        field(TuningRounds::class.java, "instance").set(null, rounds)
        test = CarbRiseTest(
            app, rounds, controlIq,
            CarbRiseTest.Sources(
                feed, { connected }, { if (ownAnswers) own.bolusUnderWay() else bolusUnderWay }, { if (ownAnswers) own.carbsAsked() else carbsAsked }, { placeTaken }, { onBoard },
                history = { at -> if (historyRead) SuggestionInputs(at, emptyList(), emptyList(), emptyList(), eaten, PumpProfile(listOf(ProfileSegment(0, 0.8, 40.0, 10.0, 110.0))), SuggestionLimits(10.0)) else null },
                carbRatio = { if (ownCarbRatio) own.carbRatio(it) else 10.0 }, endSuggestion = { suggestionsEnded++ },
                // Made up: the more readings, the closer.
                estimate = { it.size.takeIf { n -> n > 0 }?.let { n -> Estimate(40.0, 40 - 12.0 / n, 40 + 12.0 / n) } },
            ),
            { otherRound },
        ) { now }
        field(CarbRiseTest::class.java, "instance").set(null, test)
    }

    private fun log(at: Instant, grams: Double?, note: String?) =
        store("insert into carb_entries (t, grams, certainty, source, note, created_at) values (?, ?, 'exact', 'manual', ?, '')", wall(at), grams, note)

    private fun store(sql: String, vararg values: Any?) =
        SQLiteDatabase.openDatabase(HarmonicData.storeFile(app).path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL(sql, values) }

    private fun logged() = SQLiteDatabase.openDatabase(HarmonicData.storeFile(app).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        db.rawQuery("select t, grams from carb_entries", null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0) to c.getDouble(1)) } }
    }

    private fun wall(at: Instant) = LocalDateTime.ofInstant(at, ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
    private fun pumpTime(at: Instant) = LocalDateTime.ofInstant(at, ZoneId.systemDefault()).toEpochSecond(ZoneOffset.UTC) - 1199145600L

    private fun answers(on: Boolean) {
        HarmonicData.pumpClockRead(app, pumpTime(now), now)
        controlIq.onPumpMessage(ControlIQInfoV2Response(on, 150, 1, 40, 0, 0, 0, 0, 0, 0, 0, 0))
    }

    private fun keep(item: HistoryLogItem) = runBlocking { HistoryLogDatabase.getDatabase(app).historyLogDao().insert(item) }

    /** The pump's basal record, one every five minutes. */
    private fun basal() = ByteArray(26).let { b ->
        fun put(i: Int, v: Long, n: Int) = repeat(n) { b[i + it] = (v shr (8 * it)).toByte() }
        put(0, 279, 2); put(2, pumpTime(now), 4); put(6, seq, 4); put(14, 1000, 2); put(16, 1000, 2)
        keep(HistoryLogItem(seq, SID, 279, b, pumpTime(now), LocalDateTime.now(), LocalDateTime.now())); seq++
    }

    private fun pumpGaveBolus(by: BolusSource = BolusSource.GUI) {
        val bolus = BolusDeliveryHistoryLog(pumpTime(now), seq, 7, 0, setOf(BolusDeliveryHistoryLog.BolusType.CORRECTION), by, 0, 1_000, 0, 0, 0, 1_000)
        keep(HistoryLogItem(seq, SID, 280, bolus.cargo, pumpTime(now), LocalDateTime.now(), LocalDateTime.now())); seq++
    }

    private fun reads(mgdl: Int) {
        readings += GlucoseReading(now.toEpochMilli(), mgdl.takeIf { it >= 40 }, null, if (mgdl < 40) Bound.BELOW else Bound.NONE)
        feed.changes.value = readings.last()
    }

    /** What the pump last said Control-IQ was, which it says again at each reading. */
    private var on = true

    /** Five minutes on: a reading, the pump's answer, its history, and a look. */
    private fun five(mgdl: Int?) {
        now += Duration.ofMinutes(5)
        if (connected) { answers(on); basal() }
        if (mgdl != null) reads(mgdl)
        look()
    }

    private fun readings(vararg mgdl: Int) = mgdl.forEach { five(it) }
    private fun turns(controlIqOn: Boolean) { now += Duration.ofMinutes(1); on = controlIqOn; answers(on); look() }
    private fun fetch() { runBlocking { TuningRounds.historyStored() }; look() }
    private val card get() = test.state.round
    private val report get() = test.state.report
    private fun start(grams: Int = 15) = runBlocking { test.start(grams) }
    private fun inTheWay() = runBlocking { test.check(); test.state.check!!.inTheWay }
    /** [what] he did, and all it sets off: a look on the main thread takes the test's lock after it. */
    private fun did(what: () -> Unit) { orWithout { what(); ShadowLooper.idleMainLooper() }; look() }
    private fun orWithout(then: () -> Unit) = if (historyFails) withoutHistory(app, then) else then()

    /** One reading missed, and the next [mgdl] 40 seconds late. */
    private fun late(mgdl: Int) { five(null); now += Duration.ofSeconds(40); five(mgdl) }

    /** The pump's settings as a sync captured them. */
    private fun profile(segments: String) {
        store("create table profile_settings (captured_at text, idp integer, active_idp integer, dia_min integer, segments_json text)")
        store("insert into profile_settings values (?, 1, 1, 300, ?)", wall(now), segments)
    }

    /** Another test from nothing, some hours on. */
    private fun setUpAgain() {
        listOf(CarbRiseTest.file(app), TuningRounds.file(app)).forEach { it.delete() }
        store("delete from carb_entries")
        now += Duration.ofMinutes(5); on = true
        basal(); newProcess(); answers(on = true); reads(120); look()
    }

    private fun woken() = shadowOf(app.getSystemService(AlarmManager::class.java)).peekNextScheduledAlarm()?.triggerAtMs?.let(Instant::ofEpochMilli)

    private fun look() = orWithout {
        val after = CoroutineScope(Dispatchers.Main).launch { test.look() }
        val end = System.nanoTime() + 10_000_000_000
        while (!after.isCompleted) {
            check(System.nanoTime() < end) { "never looked" }
            ShadowLooper.idleMainLooper()
            Thread.sleep(1)
        }
    }

    private val posted: Notification? get() = manager.activeNotifications.singleOrNull()?.notification
    private val title get() = posted?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
    private val text get() = posted?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
    private val actions get() = posted?.actions.orEmpty().map { it.title.toString() }
    private fun Notification.alerts() = flags and Notification.FLAG_ONLY_ALERT_ONCE == 0
    private fun press(action: String) = did { posted!!.actions.single { it.title == action }.actionIntent.send() }

    /** Started, Control-IQ turned off, and flat for the half hour: "Eat 15 g now". */
    private fun toldToEat() {
        assertTrue(start())
        turns(controlIqOn = false)
        readings(120, 121, 120, 119, 120, 121, 120)
        assertEquals("Eat 15 g now", card!!.says)
    }

    /** From there to the report: he eats, and glucose goes 57 up and stays. */
    private fun levelledOff() {
        toldToEat()
        did(test::done)
        readings(120, 126, 136, 147, 157, 165, 171, 174, 176, 177, 177, 177, 177, 177, 177, 177, 177, 177)
        assertEquals(RoundStep.ControlIqOn, card!!.step)
    }

    // Starting

    @Test
    fun `nothing in the way of a start says what is on board`() {
        assertNull(inTheWay())
        assertEquals(0.0, test.state.check!!.onBoard!!, 0.0)
        assertFalse(test.pausesBoluses)
    }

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
        blocked(InTheWay("Pre-bolus", "Pending"), { placeTaken = true }, { placeTaken = false })
        blocked(InTheWay("On board", "1.20 U"), { onBoard = 1.2 }, { onBoard = 0.3 })
        blocked(InTheWay("Last carbs", "40 min ago"), { eaten = listOf(Carbs(now - Duration.ofMinutes(40), 20.0)) }, { eaten = listOf(Carbs(now - Duration.ofHours(4), 20.0)) })
        blocked(InTheWay("Last carbs", "No data"), { historyRead = false }, { historyRead = true })
        blocked(InTheWay("Pump not connected"), { connected = false }, { connected = true; answers(true) })
        blocked(InTheWay("Bolus running"), { bolusUnderWay = true }, { bolusUnderWay = false })
        blocked(InTheWay("Blood sugar", "64"), { reads(64) }, { readings.removeLast() })
        blocked(InTheWay("Blood sugar", "<40"), { reads(39) }, { readings.removeLast() })
        blocked(InTheWay("Old reading"), { now += Duration.ofMinutes(14) }, { now -= Duration.ofMinutes(14) })
        blocked(InTheWay("No reading"), { now += Duration.ofMinutes(40) }, { now -= Duration.ofMinutes(40) })
        blocked(InTheWay("Notifications off"), { shadowOf(manager).setNotificationsEnabled(false) }, { shadowOf(manager).setNotificationsEnabled(true) })
    }

    @Test
    fun `the pump has to have said what is on board`() {
        onBoard = null
        assertFalse(start())
        assertNull(card)
    }

    @Test
    fun `carbs logged with no amount were eaten too`() {
        log(now - Duration.ofMinutes(50), null, null)
        assertEquals(InTheWay("Last carbs", "50 min ago"), inTheWay())
        assertFalse(start())
    }

    @Test
    fun `what the app does not know is not taken for none`() {
        HarmonicSuggestions.useForTesting(HarmonicSuggestions.Sources(now = { now }))
        ownAnswers = true
        assertEquals(InTheWay("Bolus", "No data"), inTheWay())
        HarmonicSuggestions.onPumpMessage(CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0))
        assertEquals("nothing worked out yet", InTheWay("Carbs needed", "No data"), inTheWay())
        assertFalse(start())
        ownAnswers = false
        assertTrue(start()); turns(controlIqOn = false)
        ownAnswers = true
        readings(120, 121, 120, 119, 120, 121, 120)
        assertEquals("Waiting for steady glucose", card!!.says)
    }

    // The steps

    @Test
    fun `it goes from Start to a counted reading`() {
        assertTrue(start())
        assertEquals("a live suggestion goes at Start", 1, suggestionsEnded)
        assertTrue(test.pausesBoluses)
        assertEquals(listOf("Carb-rise test · 1 of 5", "Turn Control-IQ off"), listOf(card!!.title, card!!.says))
        assertEquals("Turn Control-IQ off" to "Carb-rise test · 1 of 5", title to text)
        assertTrue(posted!!.alerts())

        turns(controlIqOn = false)
        assertEquals("Waiting for steady glucose", card!!.says)
        assertEquals("Carb-rise test · 2 of 5 · Control-IQ Off", text)
        assertFalse(posted!!.alerts())
        readings(120, 121, 119)
        assertEquals(10, card!!.flatMinutes)
        assertFalse(card!!.canLog)
        readings(120, 121, 120, 121)
        assertEquals("Eat 15 g now", card!!.says)
        assertEquals("Eat 15 g now", title)
        assertTrue(posted!!.alerts())
        assertEquals(listOf("Done"), actions)

        press("Done")
        assertEquals(listOf(wall(now) to 15.0), logged())
        assertEquals("Wait to level off", card!!.says)
        assertTrue(card!!.undo)
        readings(121, 126, 136, 147, 157, 165, 171, 174)
        assertEquals(40, card!!.sinceCarbs)
        assertEquals(54.0, card!!.rise!!.toDouble(), 2.0)
        readings(176, 177, 177, 177, 177, 177, 177, 177, 177)
        assertEquals("90 minutes at the soonest", RoundStep.Level, card!!.step)
        five(177)
        assertEquals("Turn Control-IQ on", card!!.says)
        assertEquals(ControlIq.Off, card!!.controlIq)
        assertEquals("the pump's history is still to be read", false, report!!.ready)
        assertTrue(posted!!.alerts())
        assertEquals(listOf("Dismiss"), actions)

        five(177); fetch()
        val measured = report!!.measured!!
        assertEquals(57.0, measured.rise.toDouble(), 3.0)
        assertEquals(measured.rise / 15.0, measured.perGram, 0.05)
        assertEquals(measured.perGram * 10, measured.correctionFactor.toDouble(), 0.51)
        assertEquals(null to Estimate(40.0, 28.0, 52.0), report!!.before to report!!.after)
        assertEquals("New", report!!.word)

        turns(controlIqOn = true)
        assertNull(card)
        assertNull(posted)
        assertFalse(test.pausesBoluses)
        assertTrue("the report still waits", test.state.waiting && !test.state.startable)
        did { test.save(otherCarbs = false) }
        assertTrue(test.state.startable)
        val kept = rounds.record.value.readings(TuningSetting.CORRECTION_FACTOR).single()
        assertEquals(ReadingSource.CARB_RISE_TEST, kept.source)
        assertEquals(ReadingUnit.MGDL_PER_GRAM, kept.unit)
        assertEquals(measured.perGram, kept.value, 1e-9)
        assertEquals("the carb ratio programmed then", 10.0, kept.carbRatio!!, 0.0)
        newProcess()
        assertEquals(kept, rounds.record.value.readings.single())
    }

    // The ledger's F9 (#162, #309).
    @Test
    @Config(sdk = [36])
    fun `its notification is not folded with another`() {
        assertTrue(start())
        assertEquals(emptyList<Int>(), manager.countedForFolding())
        assertEquals(1, manager.shown().size)
        assertEquals(manager.shown(), manager.summaries())
        assertTrue(manager.summariesStayOffTheWatch())
    }

    @Test
    fun `its notification is no other's`() {
        fun titles() = manager.activeNotifications.map { it.notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString() }
        look()
        HistoryNotice(app).let { h -> h.javaClass.getDeclaredMethod("post", String::class.java, String::class.java).apply { isAccessible = true }.invoke(h, "Pump history is unavailable", "made up") }
        look()
        assertEquals("not taken down while no test runs", listOf("Pump history is unavailable"), titles())
        assertTrue(start()); look()
        assertEquals("nor replaced by one that does", setOf("Pump history is unavailable", "Turn Control-IQ off"), titles().toSet())
    }

    /** With the service not running, as without the phone's Bluetooth permission, nothing else would look. */
    @Test
    fun `the app opened again has the round at once, with no service`() {
        assertTrue(start())
        endRounds()
        val again = CarbRiseTest.of(app)
        val end = System.nanoTime() + 10_000_000_000
        while (again.state.round == null) { check(System.nanoTime() < end) { "never looked" }; ShadowLooper.idleMainLooper(); Thread.sleep(1) }
    }

    @Test
    fun `with the readings not readable, it is on Now after a restart, does not ask him to eat, and still ends`() = endsWhile { feedFails = it }

    @Test
    fun `with the history not readable, it is on Now after a restart, does not ask him to eat, and still ends`() = endsWhile { historyFails = it }

    /** Control-IQ may be off: what [fails] neither takes the test off Now nor keeps it from its last step. In the running app, whose service does not run here: [look] stands in for it. */
    private fun endsWhile(fails: (Boolean) -> Unit) {
        val asks = listOf("Turn Control-IQ off", "Waiting for steady glucose", "Eat 15 g now", "Wait to level off", "Turn Control-IQ on")
        fun asksFor(name: String, says: String?) {
            rule.waitForIdle()
            for (s in asks) assertEquals("$name: $s on Now", if (s == says) 1 else 0, rule.onAllNodesWithText(s, useUnmergedTree = true).fetchSemanticsNodes().size)
            assertEquals("$name: the notification", says, title)
        }
        val steps = listOf<Triple<String, String, () -> Unit>>(
            Triple("step 1", "Turn Control-IQ off") { assertTrue(start()) },
            Triple("step 2", "Waiting for steady glucose") { assertTrue(start()); turns(controlIqOn = false); five(120) },
            Triple("step 3", "Waiting for steady glucose") { toldToEat() },
            Triple("step 4", "Wait to level off") { toldToEat(); did(test::done); five(120) },
        )
        val x = { did(test::end) }
        val ways = listOf<Triple<String, Boolean?, () -> Unit>>(
            Triple("X, On", true, x), Triple("X, Off", false, x), Triple("X, no answer", null, x), Triple("carbs", false) { log(now, 20.0, null); orWithout { runBlocking { TuningRounds.historyStored() } }; look() },
        )
        for ((step, shown, to) in steps) for ((way, says, end) in if (step == "step 4") ways + Triple("2 hours", false) { now += Duration.ofHours(2); look() } else ways) {
            val name = "$way at $step"
            to()
            fails(true)
            newProcess(); answers(on); look()
            openApp {
                asksFor(name, shown)
                pumpSays = says
                says?.let { on = it; if (step != "step 1") answers(it) }
                end()
                now += Duration.ofSeconds(10); says?.let(::answers); look()
                // An old answer is good for 11 minutes.
                if (says == null) { now += Duration.ofMinutes(12); look() }
                asksFor("$name, ended", if (says == true) null else "Turn Control-IQ on")
            }
            fails(false); pumpSays = null
            setUpAgain()
        }
    }

    @Test
    fun `it has no report, and nothing is kept, until its readings can be read`() {
        toldToEat(); did(test::done)
        feedFails = true
        repeat(24) { five(177) }
        assertEquals("Turn Control-IQ on", card!!.says)
        five(177); fetch()
        assertFalse(report!!.ready)
        did { test.save(otherCarbs = null) }
        assertNull(rounds.record.value.rounds.single().verdict)
        feedFails = false; look()
        assertTrue(report!!.ready)
    }

    @Test
    fun `it goes on where it was after a restart`() {
        assertTrue(start())
        newProcess(); look()
        assertEquals("Turn Control-IQ off", card!!.says)
        assertTrue("no second alert", !posted!!.alerts())
        assertTrue(test.pausesBoluses)
        turns(controlIqOn = false)
        readings(120, 121, 120, 119)
        newProcess(); answers(on = false); look()
        readings(120, 121, 120)
        assertEquals("Eat 15 g now", card!!.says)
        did(test::done)
        val ate = now
        newProcess(); now += Duration.ofMinutes(130); answers(on = false); look()
        assertEquals("over at two hours, though the app was away", ate + Duration.ofMinutes(120), rounds.record.value.rounds.single().ending!!.at)
        assertEquals("Turn Control-IQ on", card!!.says)
        assertTrue(posted!!.alerts())
    }

    @Test
    fun `step 3 goes back while something it needs is missing, and does not alert again in the same flat stretch`() {
        toldToEat()
        fun back(set: () -> Unit, undo: () -> Unit) {
            set(); look()
            assertEquals("Waiting for steady glucose", card!!.says)
            assertTrue("Done stays", card!!.canLog)
            undo(); look()
            assertEquals("Eat 15 g now", card!!.says)
            assertFalse(posted!!.alerts())
        }
        back({ carbsAsked = 15 }, { carbsAsked = 0 })
        back({ bolusUnderWay = true }, { bolusUnderWay = false })
        back({ connected = false }, { connected = true })
        five(110)
        assertEquals("falling", "Waiting for steady glucose", card!!.says)
        readings(110, 110, 110, 111, 110, 110, 110, 110)
        assertEquals("Eat 15 g now", card!!.says)
        assertTrue("a new flat stretch", rounds.record.value.running != null)
    }

    @Test
    fun `step 3 goes back on a slow drift under the low threshold, and on a reading over 10 minutes old`() {
        assertTrue(start()); turns(controlIqOn = false)
        readings(74, 74, 73, 73, 72, 72, 71)
        assertEquals("Eat 15 g now", card!!.says)
        five(70)
        assertEquals("Eat 15 g now", card!!.says)
        five(69)
        assertEquals("Waiting for steady glucose", card!!.says)
        five(70)
        assertEquals("Eat 15 g now", card!!.says)
        now += Duration.ofMinutes(10); answers(on = false); look()
        assertEquals("Eat 15 g now", card!!.says)
        now += Duration.ofSeconds(1); look()
        assertEquals("Waiting for steady glucose", card!!.says)
    }

    @Test
    fun `it never asks him to eat while low`() {
        assertTrue(start()); turns(controlIqOn = false)
        readings(66, 67, 66, 67, 66, 67, 66, 66)
        assertEquals("Waiting for steady glucose", card!!.says)
        assertEquals(35, card!!.flatMinutes)
    }

    @Test
    fun `a gap starts the flat count again, and two hours without is Not today, once`() {
        assertTrue(start()); turns(controlIqOn = false)
        readings(120, 121, 120, 121)
        five(null); five(null); five(120)
        assertEquals(0, card!!.flatMinutes)
        repeat(20) { five(if (it % 2 == 0) 100 else 140) }
        assertTrue(card!!.notToday)
        assertTrue(test.state.waiting)
        assertTrue(posted!!.alerts())
        five(100)
        assertNotNull("it still waits", card)
        newProcess(); look()
        assertFalse(posted!!.alerts())
    }

    @Test
    fun `a rise before Done reads Ate, holds, and Done logs when it began`() {
        toldToEat()
        val began = now
        readings(126, 137, 148)
        assertEquals("Ate the 15 g", card!!.says)
        assertEquals("Ate the 15 g", title)
        connected = false; look()
        assertEquals("it never goes back", "Ate the 15 g", card!!.says)
        connected = true; answers(on = false)
        did(test::done)
        assertEquals(listOf(wall(began) to 15.0), logged())
        assertEquals(15, card!!.sinceCarbs)
        did(test::undo)
        assertEquals(emptyList<Any>(), logged())
        assertEquals("Ate the 15 g", card!!.says)
        assertEquals(emptyList<OwnCarbs>(), rounds.record.value.running!!.ownCarbs)
    }

    @Test
    fun `undo before a rise asks him to eat again`() {
        toldToEat()
        did(test::done)
        did(test::undo)
        assertEquals("Eat 15 g now", card!!.says)
        did(test::done)
        assertEquals(1, logged().size)
        did(test::undoOver)
        assertFalse(card!!.undo)
    }

    @Test
    fun `carbs that could not be logged say so, and Done can be tapped again`() {
        toldToEat()
        carbLogFails = true
        did(test::done)
        assertTrue(card!!.notLogged && card!!.canLog)
        carbLogFails = false
        did(test::done)
        assertEquals(RoundStep.Level, card!!.step)
        assertFalse(card!!.notLogged)
    }

    @Test
    fun `Done after it went back to step 2 ends it at once, spoiled, and asks for Control-IQ`() {
        toldToEat()
        carbsAsked = 15; look()
        assertEquals("Waiting for steady glucose", card!!.says)
        did(test::done)
        val at = now
        assertEquals(listOf(wall(at) to 15.0), logged())
        assertEquals("Turn Control-IQ on", card!!.says)
        assertFalse(card!!.undo)
        assertEquals(false, report!!.ready)
        carbsAsked = 0
        newProcess(); answers(on = false); look()
        five(120); fetch()
        assertEquals(listOf("Not level", at.toEpochMilli(), RoundStep.Flat), report!!.spoiled!!.let { listOf(it.reason, it.at, it.step) })
        did { test.save(otherCarbs = null) }
        assertEquals(Verdict.Spoiled(SpoiledBy.NOT_LEVEL), rounds.record.value.rounds.single().verdict)
        assertEquals(emptyList<Reading>(), rounds.record.value.readings)
    }

    @Test
    fun `a bolus of Control-IQ's own at step 1 changes nothing, and his ends it`() {
        assertTrue(start())
        now += Duration.ofMinutes(2)
        pumpGaveBolus(BolusSource.CONTROL_IQ_AUTO_BOLUS); look()
        assertEquals("Turn Control-IQ off", card!!.says)
        turns(controlIqOn = false)
        five(120); fetch()
        assertEquals("Waiting for steady glucose", card!!.says)
        assertNull(rounds.record.value.rounds.single().ending)
        did(test::end); turns(controlIqOn = true); fetch()
        did { test.save(otherCarbs = null) }
        reads(120)
        assertTrue(start())
        now += Duration.ofMinutes(2)
        pumpGaveBolus(); pumpSays = true; look()
        assertNull(card)
    }

    @Test
    fun `with none started, nothing it is told begins one, posts or pauses`() {
        val began = test.state
        listOf(CarbRiseTest.Actions.DONE, CarbRiseTest.Actions.DISMISS, CarbRiseTest.Actions.SWIPED, CarbRiseTest.Actions.LOOK).forEach {
            app.sendBroadcast(android.content.Intent(app, CarbRiseTest.Actions::class.java).setAction(it)); look()
        }
        did(test::done); did(test::undo); did(test::end)
        turns(controlIqOn = false)
        readings(120, 121, 120, 121, 120, 121, 120, 121)
        assertEquals(began, test.state)
        assertFalse(test.pausesBoluses)
        assertNull(posted)
        assertFalse(CarbRiseTest.file(app).exists())
        assertEquals(emptyList<Round>(), rounds.record.value.rounds)
    }

    // Endings

    @Test
    fun `ended at step 1 with Control-IQ still on, it goes, with no report`() {
        assertTrue(start())
        pumpSays = true
        did(test::end)
        assertNull(card); assertNull(report); assertNull(posted)
        assertFalse(test.pausesBoluses)
        assertTrue(test.state.startable)
    }

    @Test
    fun `ended at step 1 with no answer from the pump, it asks for Control-IQ until the pump says on`() {
        assertTrue(start())
        did(test::end)
        assertNull("the pump has a moment", card)
        assertTrue(test.pausesBoluses)
        assertFalse("the test is still held", test.state.startable)
        assertFalse(start())
        now += Duration.ofSeconds(11); look()
        assertEquals("Turn Control-IQ on" to ControlIq.Unknown, card!!.says to card!!.controlIq)
        assertTrue(posted!!.alerts())
        assertEquals("Carb-rise test · 5 of 5 · Control-IQ Unknown", text)
        newProcess(); look()
        assertEquals("Turn Control-IQ on", card!!.says)
        turns(controlIqOn = true)
        assertNull(card); assertNull(report)
    }

    @Test
    fun `carbs logged at step 1 end it`() {
        assertTrue(start())
        now += Duration.ofMinutes(2)
        log(now, 20.0, null)
        pumpSays = true
        look()
        assertNull(card); assertNull(report)
        assertEquals(emptyList<Round>(), rounds.record.value.rounds)
    }

    @Test
    fun `a bolus spoils it, and Control-IQ is asked for`() {
        toldToEat()
        did(test::done)
        five(125)
        pumpGaveBolus()
        val at = now
        five(130); fetch(); look()
        assertEquals("Turn Control-IQ on", card!!.says)
        assertEquals(listOf("Bolus", at.toEpochMilli(), RoundStep.Level), report!!.spoiled!!.let { listOf(it.reason, it.at, it.step) })
        assertNull(report!!.measured)
        did { test.save(otherCarbs = null) }
        assertEquals("Spoiled", report!!.word)
        assertEquals(Verdict.Spoiled(SpoiledBy.ENDED_TOO_SOON), rounds.record.value.rounds.single().verdict)
        assertEquals(emptyList<Reading>(), rounds.record.value.readings)
        turns(controlIqOn = true)
        assertNull(report)
    }

    @Test
    fun `glucose still moving at two hours is Not level, and no sensor is No reading`() {
        toldToEat(); did(test::done)
        repeat(24) { five(120 + 5 * it) }
        five(240); fetch()
        assertEquals("Not level", report!!.spoiled!!.reason)
    }

    @Test
    fun `a lost sensor ends at two hours with No reading`() {
        toldToEat(); did(test::done)
        readings(125, 140, 160)
        repeat(21) { five(null) }
        five(null); fetch()
        assertEquals("No reading", report!!.spoiled!!.reason)
    }

    @Test
    fun `other carbs eaten spoil it by his word`() {
        levelledOff()
        five(177); fetch()
        did { test.save(otherCarbs = null) }
        assertFalse("he has not said", report!!.answered)
        did { test.save(otherCarbs = true) }
        assertEquals("Other carbs", report!!.spoiled!!.reason)
        assertEquals(emptyList<Reading>(), rounds.record.value.readings)
    }

    @Test
    fun `Control-IQ not confirmed off all through does not count`() {
        toldToEat(); did(test::done)
        readings(120, 126, 136)
        connected = false
        readings(147, 157, 165)
        connected = true
        readings(171, 174, 176, 177, 177, 177, 177, 177, 177, 177, 177, 177)
        five(177); fetch()
        assertEquals("Control-IQ unknown", report!!.spoiled!!.reason)
    }

    @Test
    fun `a test whose carbs were logged after glucose rose is counted, by the pump's own carb ratio`() {
        ownCarbRatio = true
        profile("[[0, 0.8, 40, 12.0, 110]]")
        toldToEat()
        readings(126, 137, 148)
        assertEquals("Ate the 15 g", card!!.says)
        did(test::done)
        readings(158, 165, 171, 174, 176, 177, 177, 177, 177, 177, 177, 177, 177, 177, 177, 177)
        five(177); fetch()
        assertEquals(true, report!!.ready)
        turns(controlIqOn = true)
        did { test.save(otherCarbs = false) }
        assertEquals(12.0, rounds.record.value.readings.single().carbRatio!!, 0.0)
        assertTrue(test.state.startable)
    }

    @Test
    fun `with no carb ratio to be had it is spoiled, and the next test can start`() {
        ownCarbRatio = true
        levelledOff()
        five(177); fetch()
        assertEquals("No carb ratio", report!!.spoiled?.reason)
        did { test.save(otherCarbs = null) }
        assertEquals("Spoiled", report!!.word)
        turns(controlIqOn = true)
        assertTrue(test.state.startable)
    }

    @Test
    fun `a round whose start was lost still asks for Control-IQ, and goes once it is on`() {
        toldToEat()
        TuningRounds.file(app).delete()
        newProcess(); answers(on = false); look()
        now += Duration.ofSeconds(11); look()
        assertEquals("Turn Control-IQ on", card!!.says)
        assertTrue(test.pausesBoluses)
        turns(controlIqOn = true)
        assertNull(card)
        assertTrue(test.state.startable)
    }

    @Test
    fun `glucose that fell before the carbs and then stayed is not a rise`() {
        for (before in listOf(listOf(130, 128, 127, 125, 123, 122, 120), listOf(128, 126, 125, 124, 123, 121, 120))) {
            setUpAgain()
            assertTrue(start()); turns(controlIqOn = false)
            readings(*before.toIntArray())
            assertEquals("Eat 15 g now", card!!.says)
            did(test::done)
            repeat(25) { five(120) }
            fetch()
            assertEquals("Not level", report!!.spoiled?.reason)
        }
    }

    @Test
    fun `a fall before the carbs is taken off and a rise left on, so that the reading is never low, nor high by more than the bound`() {
        // Both close to the steepest that is steady: 10 down, or 5 up, in 30 minutes. The carbs' own rise is 60.
        val falling = listOf(130, 128, 127, 125, 123, 122, 120)
        val rising = listOf(115, 116, 117, 118, 118, 119, 120)
        fun tooHigh(before: List<Int>, byItself: Double, levelAfter: Int): Double {
            setUpAgain()
            assertTrue(start()); turns(controlIqOn = false)
            readings(*before.toIntArray())
            assertEquals("Eat 15 g now", card!!.says)
            did(test::done)
            for (i in 1..24) five((120 + minOf(60.0, 60.0 * i / levelAfter) + byItself * i).roundToInt())
            five(null); fetch()
            return report!!.measured!!.rise.toDouble() - 60
        }
        fun within(what: String, range: ClosedRange<Double>, got: Double) = assertTrue("$what: $got", got in range)
        within("falls on", -1.0..1.0, tooHigh(falling, -1.6, levelAfter = 10))
        within("stops rising", -1.0..1.0, tooHigh(rising, 0.0, levelAfter = 10))
        // From the carbs to the middle of the last half hour is 75 minutes when it ends at 90, and 105 at two hours.
        within("stops falling, 90 minutes", 20.0..25.0, tooHigh(falling, 0.0, levelAfter = 10))
        within("stops falling, two hours", 30.0..35.0, tooHigh(falling, 0.0, levelAfter = 18))
        within("rises on, 90 minutes", 10.0..12.5, tooHigh(rising, 0.8, levelAfter = 10))
        within("rises on, two hours", 15.0..17.5, tooHigh(rising, 0.8, levelAfter = 19))
    }

    /** What the report says glucose rose by, as [reported]. */
    private fun measured(before: List<Int>, doneAfter: Int? = 0, after: (Int) -> Double): Int = reported(before, doneAfter, after = after).measured!!.rise

    /**
     * The report on glucose going on as [after] once he was told to eat at the last of [before]. He taps Done [doneAfter]
     * readings from then, before a rise is seen; or, null, once it reads "Ate", with a restart since. The [missed] of the readings never come.
     */
    private fun reported(before: List<Int>, doneAfter: Int?, missed: Set<Int> = emptySet(), after: (Int) -> Double): RoundReport {
        setUpAgain()
        assertTrue(start()); turns(controlIqOn = false)
        readings(*before.toIntArray())
        assertEquals("Eat 15 g now", card!!.says)
        if (doneAfter == 0) did(test::done)
        for (i in 1..45) {
            five(after(i).roundToInt().takeIf { i !in missed })
            if (i == doneAfter) { assertEquals("Eat 15 g now", card!!.says); did(test::done) }
            if (doneAfter == null && card!!.says == "Ate the 15 g") { did(test::done); newProcess(); answers(on = false); look() }
        }
        assertEquals(1, logged().size)
        five(null); fetch()
        return report!!
    }

    @Test
    fun `a fall that began or turned within the hour before the carbs does not make the rise read low`() {
        // Each falls on by 10 in 30 minutes, and the carbs raise it by 50.
        for (before in listOf(
            listOf(130, 130, 130, 130, 130, 130, 130, 128, 127, 125, 123, 122, 120),
            listOf(120, 122, 123, 125, 127, 128, 130, 128, 127, 125, 123, 122, 120),
            listOf(125, 127, 128, 130, 128, 127, 125),
        )) {
            val rise = measured(before) { before.last() + minOf(50.0, 5.0 * it) - 10 / 6.0 * it }
            assertTrue("$before: $rise", rise in 49..55)
        }
    }

    @Test
    fun `carbs logged after glucose rose are measured from the drift before he was told to eat`() {
        val falling = listOf(130, 128, 127, 125, 123, 122, 120)
        val eaten = listOf(119, 120, 121, 125, 132, 140, 146, 152, 155)
        val rise = measured(falling, doneAfter = null) { eaten.getOrNull(it - 1)?.toDouble() ?: (155 - 10 / 6.0 * (it - 9)) }
        assertTrue("$rise", rise in 49..55)
        // Level when told to eat, falling from then on, and eaten half an hour later.
        val since = measured(List(7) { 130 }, doneAfter = null) { 130 - 10 / 6.0 * it + (5.0 * (it - 6)).coerceIn(0.0, 50.0) }
        assertTrue("$since", since in 45..55)
    }

    @Test
    fun `Done some minutes after he ate does not hide a fall`() {
        val eaten = listOf(119, 120, 121, 125, 132, 140, 146, 152, 155)
        val rise = measured(listOf(130, 128, 127, 125, 123, 122, 120), doneAfter = 3) { eaten.getOrNull(it - 1)?.toDouble() ?: (155 - 10 / 6.0 * (it - 9)) }
        assertTrue("$rise", rise in 49..55)
    }

    @Test
    fun `a rise that stopped while he waited does not make a late log read low`() {
        // Level at 120 for an hour, and then he eats.
        val eaten = listOf(121, 126, 136, 147, 155, 161, 165, 168)
        val rise = measured(listOf(115, 116, 117, 118, 118, 119, 120), doneAfter = null) { if (it <= 12) 120.0 else (eaten.getOrNull(it - 13) ?: 170).toDouble() }
        assertTrue("$rise", rise in 49..55)
    }

    @Test
    fun `a fall after glucose crept up while he waited is not missed`() {
        // Up to 130 in an hour, then falling as he eats, and on.
        val eaten = listOf(128, 127, 125, 123, 123, 124, 128, 137, 145, 151, 157, 160)
        val report = reported(List(7) { 120 }, doneAfter = null) { if (it <= 12) 120 + 5 / 6.0 * it else eaten.getOrNull(it - 13)?.toDouble() ?: (160 - 10 / 6.0 * (it - 24)) }
        assertEquals("steeper than a test allows, by the last quarter of an hour", "Not level", report.spoiled?.reason)
    }

    @Test
    fun `glucose that turned in the last quarter of an hour is not steady, though the half hour is`() {
        for (before in listOf(listOf(128, 128, 128, 128, 126, 123, 121), listOf(120, 120, 120, 120, 121, 122, 123))) {
            setUpAgain()
            assertTrue(start()); turns(controlIqOn = false)
            readings(*before.toIntArray())
            assertEquals("Waiting for steady glucose", card!!.says)
            assertEquals(30, card!!.flatMinutes)
        }
    }

    @Test
    fun `glucose that crept up through a long wait does not end a late log's test before the carbs acted`() {
        // Up 13 in 80 minutes, and then he eats.
        val rise = measured(List(7) { 120 }, doneAfter = null) { 120 + 5 / 6.0 * minOf(it, 16) + (5.0 * (it - 16)).coerceIn(0.0, 50.0) }
        assertTrue("$rise", rise in 49..65)
    }

    @Test
    fun `a fall that stopped long before he ate is not taken off`() {
        // Level at 120 for two hours after he was told to eat.
        val rise = measured(listOf(130, 128, 127, 125, 123, 122, 120), doneAfter = null) { 120 + (5.0 * (it - 24)).coerceIn(0.0, 50.0) }
        assertTrue("$rise", rise in 49..55)
    }

    @Test
    fun `carbs logged late with too few readings before them are No reading`() {
        val told = now
        // Level for the half hour and when he was told to eat. Then 25 minutes are missing, and the first reading after is when the rise began.
        val points = ((-6..0) + (6..40)).map { CarbRise.Point(told + Duration.ofMinutes(5L * it), 120 + (5.0 * (it - 6)).coerceIn(0.0, 50.0)) }
        val eaten = CarbRise.Eaten(CarbRise.riseBegan(points.filter { it.at >= told })!!, told, dated = true)
        assertEquals(told + Duration.ofMinutes(30), eaten.at)
        assertEquals(CarbRise.Outcome.NoReading, CarbRise.outcome(points, eaten, eaten.at + CarbRise.SOONEST))
    }

    @Test
    fun `a rise no faster than flat glucose may drift is not taken for the carbs`() {
        val report = reported(List(7) { 120 }, doneAfter = null) { 120 + 5 / 6.0 * minOf(it, 24) }
        assertEquals("Not level", report.spoiled?.reason)
    }

    /**
     * Made-up glucose that drifts, turning up to three times, until he eats at once or up to three hours after he was told to,
     * and goes on or stops. The carbs raise it by 50. Done is tapped as he eats, up to 15 minutes later, or once a rise is seen.
     * The limits are those the ADR gives.
     */
    @Test
    fun `whatever drifts, turns and waits there are, the reading is low only for a fall that began as he ate, and by no more than it fell`() {
        val told = now
        fun at(i: Int) = told + Duration.ofMinutes(5L * i)
        val random = Random(221)
        val became = mutableMapOf<String, Int>()
        val counted = mutableMapOf<String, Int>()
        repeat(150_000) {
            val ate = if (random.nextInt(3) == 0) 0 else random.nextInt(if (random.nextInt(3) == 0) 37 else 17)
            val turns = List(1 + random.nextInt(3)) { -12 + random.nextInt(13 + ate) }.distinct().sorted()
            val slopes = List(turns.size + 1) { listOf(-10.0, -7.5, -5.0, -2.5, 0.0, 2.5, 5.0).random(random) }
            val goesOn = random.nextBoolean()
            val levelAfter = listOf(8, 12, 17, 21).random(random)
            val rounded = random.nextBoolean()
            val missed = if (random.nextInt(3) == 0) -5 + random.nextInt(5 + ate) else null
            /** Readings from eating to Done; null for one tapped once a rise is seen. */
            val doneAfter = listOf(0, 1, 2, 3, null, null).random(random)
            var byItself = 130.0
            fun carbs(i: Int) = 50.0 * (i - ate).coerceIn(0, levelAfter) / levelAfter
            val points = (-12..80).map { i ->
                if (i > -12) byItself += (if (i <= ate) slopes[turns.count { i > it }] else if (goesOn) slopes.last() else 0.0) / 6
                (byItself + carbs(i)).let { CarbRise.Point(at(i), if (rounded) it.roundToInt().toDouble() else it) }
            }.filter { missed == 0 || it.at != missed?.let(::at) }
            val before = points.filter { it.at <= told }
            val what = "after $ate, turns $turns, $slopes, goes on $goesOn, level after $levelAfter, rounded $rounded, missed $missed, Done after $doneAfter"
            fun became(what: String) { became.merge(what, 1, Int::plus) }
            if (CarbRise.minutes(CarbRise.flatSince(before, told)!!, told) < 30 || !CarbRise.isSteady(before)) return@repeat became("not told to eat")
            if (doneAfter != null && CarbRise.riseBegan(points.filter { it.at >= told && it.at <= at(ate + doneAfter) }) != null) return@repeat became("a rise seen before Done")
            val eaten = if (doneAfter != null) CarbRise.Eaten(at(ate + doneAfter), told)
                else CarbRise.Eaten(CarbRise.riseBegan(points.filter { it.at >= told }) ?: return@repeat became("no rise seen"), told, dated = true)
            val until = CarbRise.finished(points, eaten, points.last().at)!!
            val rise = (CarbRise.outcome(points, eaten, until) as? CarbRise.Outcome.Rise ?: return@repeat became("not level")).mgdl
            became("counted")
            val end = CarbRise.minutes(told, until) / 5
            val tooHigh = rise - (end - 6..end).map(::carbs).average()
            val fellAsHeAte = turns.indices.any { turns[it] > ate - 3 && slopes[it + 1] < slopes[it] }
            // What half a mg/dL off each reading can do to the shorter line, carried on for 105 minutes.
            val rounding = if (!rounded) 0.0 else if (missed == null) 9.5 else 11.7
            assertTrue("$what: $tooHigh", tooHigh >= -rounding - if (fellAsHeAte) 10 / 6.0 * (end - 3 - ate) + 1 else 1e-6)
            // In the last half hour of the wait a fall can have stopped, and it may have risen by itself, too.
            val wait = CarbRise.minutes(told, eaten.at) / 5
            assertTrue("$what: $tooHigh", tooHigh <= 10 / 6.0 * (end - 3 - wait) + 15 / 6.0 * minOf(wait, 6) + 3 + if (rounded) 1 else 0)
            fun counted(what: String) { counted.merge(what, 1, Int::plus) }
            counted(if (doneAfter == null) "logged late" else if (doneAfter == 0) "Done at once" else "Done some minutes late")
            counted(if (ate == 0) "ate at once" else if (ate < 12) "waited" else if (ate < 24) "waited an hour or more" else "waited two hours or more"); if (missed != null) counted("one missed")
            counted(if (fellAsHeAte) "fell as he ate" else if (slopes.last() < 0) "falling before" else if (slopes.last() > 0) "rising before" else "level before")
            counted("${turns.size} turns"); counted(if (goesOn) "goes on" else "stops"); if (CarbRise.minutes(eaten.at, until) >= 120) counted("two hours")
        }
        // None is left out unseen.
        assertEquals(150_000, became.values.sum())
        assertTrue("$became", became["counted"]!! > 30_000 && (became["no rise seen"] ?: 0) < 1_000)
        val kinds = listOf(
            "Done at once", "Done some minutes late", "logged late", "ate at once", "waited", "waited an hour or more", "waited two hours or more", "one missed", "fell as he ate",
            "falling before", "rising before", "level before", "1 turns", "2 turns", "3 turns", "goes on", "stops", "two hours",
        )
        for (kind in kinds) assertTrue("$kind: $counted", (counted[kind] ?: 0) > 500)
    }

    @Test
    fun `carbs that raised nothing do not count for a rise that was there before them`() {
        assertTrue(start()); turns(controlIqOn = false)
        readings(115, 116, 117, 118, 118, 119, 120)
        did(test::done)
        for (i in 1..24) five((120 + 0.8 * i).roundToInt())
        five(null); fetch()
        assertEquals("Not level", report!!.spoiled?.reason)
    }

    @Test
    fun `glucose that creeps up more than half of what it may fall is not steady`() {
        assertTrue(start()); turns(controlIqOn = false)
        readings(114, 115, 116, 117, 118, 119, 120)
        assertEquals("Waiting for steady glucose", card!!.says)
        assertEquals(30, card!!.flatMinutes)
        readings(120, 120, 120, 120)
        assertEquals("Eat 15 g now", card!!.says)
        readings(120, 122, 123, 125, 126, 128, 129, 130)
        assertEquals("Eat 15 g now", card!!.says)
        did(test::done)
        repeat(24) { five(130 + minOf(60, 6 * (it + 1))) }
        five(null); fetch()
        assertEquals("he ate on a steeper one", "Not level", report!!.spoiled?.reason)
    }

    @Test
    fun `glucose that drifts more than a test can count is not steady, however flat it looks`() {
        assertTrue(start()); turns(controlIqOn = false)
        readings(130, 130, 130, 121, 120, 120, 120)
        assertEquals("Waiting for steady glucose", card!!.says)
        assertEquals(30, card!!.flatMinutes)
        // The step down has moved to the start of the stretch, where it tilts the line less.
        readings(120, 120, 120)
        assertEquals("Eat 15 g now", card!!.says)
    }

    @Test
    fun `a rise over a drift that turned too steep by the time he ate does not count`() {
        assertTrue(start()); turns(controlIqOn = false)
        readings(120, 120, 120, 120, 120, 120, 120)
        assertEquals("Eat 15 g now", card!!.says)
        readings(116, 113, 110, 107, 104, 101)
        did(test::done)
        repeat(25) { five(101 + minOf(90, 9 * (it + 1))) }
        fetch()
        assertEquals("Not level", report!!.spoiled?.reason)
    }

    @Test
    fun `two readings missed in the half hour before the carbs are No reading, and one is not`() {
        /** Told to eat at 120, and Done 30 minutes on, without those [missed] of the six readings since. */
        fun ends(vararg missed: Int): RoundReport {
            setUpAgain()
            assertTrue(start()); turns(controlIqOn = false)
            readings(120, 120, 120, 120, 120, 120, 120)
            for (i in 1..6) five(120.takeIf { i !in missed })
            assertEquals("Eat 15 g now", card!!.says)
            did(test::done)
            for (i in 1..25) five(120 + minOf(50, 5 * i))
            fetch()
            return report!!
        }
        assertEquals(50, ends(3).measured!!.rise)
        assertEquals("the one due as he ate", 50, ends(6).measured!!.rise)
        assertEquals("No reading", ends(2, 4).spoiled?.reason)
        assertEquals("No reading", ends(3, 6).spoiled?.reason)
    }

    @Test
    fun `two readings missed as he ate are No reading too when a fall made the rise show late`() {
        // Falling as told, he eats half an hour on, and the carbs only just outweigh the fall at first.
        val report = reported(List(7) { 120 }, doneAfter = null, missed = setOf(5, 6)) { 120 - 7.5 / 6 * it + (50 / 17.0 * (it - 6)).coerceIn(0.0, 50.0) }
        assertEquals("No reading", report.spoiled?.reason)
    }

    @Test
    fun `he is not told to eat with two readings missed in the half hour`() {
        assertTrue(start()); turns(controlIqOn = false)
        readings(120, 121); five(null); readings(120, 120); five(null); five(120)
        assertEquals(30, card!!.flatMinutes)
        assertEquals("Waiting for steady glucose", card!!.says)
        // The first of them is over half an hour ago.
        readings(120, 121, 120)
        assertEquals("Eat 15 g now", card!!.says)
    }

    @Test
    fun `one missed reading is no gap, though the next comes seconds late`() {
        assertTrue(start()); turns(controlIqOn = false)
        readings(120, 121, 120)
        late(121)
        assertEquals(21, card!!.flatMinutes)
        readings(120, 121)
        assertEquals("Eat 15 g now", card!!.says)
        did(test::done)
        readings(121, 126, 136, 147, 157, 165, 171, 174, 176, 177, 177, 177, 177, 177)
        late(177)
        readings(177, 177, 177)
        five(177); fetch()
        assertNotNull(report!!.measured)
    }

    @Test
    fun `the report remembers that it has slid up`() {
        levelledOff()
        five(177); fetch()
        assertFalse(report!!.shown)
        did(test::reportShown)
        assertTrue(report!!.shown)
        newProcess(); answers(on = false); look()
        assertTrue(report!!.shown)
    }

    // The notification

    @Test
    fun `the reminders go on with notifications off, for when they are on again`() {
        levelledOff()
        now += Duration.ofMinutes(15); look()
        assertTrue(posted!!.alerts())
        assertEquals("the one after the second", now + Duration.ofMinutes(15), woken())
        shadowOf(manager).setNotificationsEnabled(false)
        repeat(3) {
            now += Duration.ofMinutes(15); look()
            assertEquals(now + Duration.ofMinutes(15), woken())
        }
        shadowOf(manager).setNotificationsEnabled(true)
        now += Duration.ofMinutes(15)
        app.sendBroadcast(android.content.Intent(app, CarbRiseTest.Actions::class.java).setAction(CarbRiseTest.Actions.LOOK)); look()
        assertEquals("Turn Control-IQ on", title)
    }

    @Test
    fun `ended at step 1, the phone wakes when the pump's time to answer is up`() {
        assertTrue(start())
        did(test::end)
        assertNull(card)
        assertEquals(now + Duration.ofSeconds(10), woken())
    }

    @Test
    fun `Dismiss counts when its tap starts the app`() {
        levelledOff()
        newProcess()
        press("Dismiss")
        now += Duration.ofMinutes(30); look()
        assertEquals("Turn Control-IQ on", title)
        assertFalse(posted!!.alerts())
    }

    @Test
    fun `a swipe and the alarm do their part when they start the app`() {
        levelledOff()
        manager.cancelAll(); newProcess()
        app.sendBroadcast(android.content.Intent(app, CarbRiseTest.Actions::class.java).setAction(CarbRiseTest.Actions.SWIPED)); look()
        assertEquals("Turn Control-IQ on", title)
        assertFalse(posted!!.alerts())
        now += Duration.ofMinutes(15); newProcess()
        app.sendBroadcast(android.content.Intent(app, CarbRiseTest.Actions::class.java).setAction(CarbRiseTest.Actions.LOOK)); look()
        assertTrue(posted!!.alerts())
    }

    @Test
    fun `Done on Eat 15 g now stands when only the pump's word is missing`() {
        toldToEat()
        connected = false
        press("Done")
        assertEquals("Wait to level off", card!!.says)
        did(test::undo)
        connected = true; answers(on = false); look()
        assertEquals("Eat 15 g now", title)
        newProcess(); connected = false; carbsAsked = null; bolusUnderWay = null
        press("Done")
        assertEquals("Wait to level off", card!!.says)
        assertEquals(1, logged().size)
    }

    @Test
    fun `Done on Eat 15 g now spoils it when carbs were asked for meanwhile`() {
        toldToEat()
        carbsAsked = 15
        press("Done")
        assertEquals("Turn Control-IQ on", card!!.says)
    }

    @Test
    fun `Turn Control-IQ on alerts every 15 minutes until Dismiss, and a swipe is not Dismiss`() {
        levelledOff()
        assertTrue(posted!!.alerts())
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        assertEquals("woken for the next", (now + Duration.ofMinutes(15)).toEpochMilli(), alarms.peekNextScheduledAlarm()!!.triggerAtMs)
        manager.cancelAll()
        runBlocking { test.swiped() }
        assertEquals("Turn Control-IQ on", title)
        assertFalse(posted!!.alerts())
        now += Duration.ofMinutes(15); look()
        assertTrue(posted!!.alerts())
        press("Dismiss")
        manager.cancelAll(); runBlocking { test.swiped() }
        now += Duration.ofMinutes(30); look()
        assertFalse(posted!!.alerts())
        assertNotNull(card)
    }

    @Test
    fun `notifications turned off in a round show on the card, and what they would have said comes once they are on`() {
        assertTrue(start())
        shadowOf(manager).setNotificationsEnabled(false)
        turns(controlIqOn = false)
        assertTrue(card!!.notificationsOff)
        did(test::end)
        assertTrue(card!!.notificationsOff)
        shadowOf(manager).setNotificationsEnabled(true)
        look()
        assertFalse(card!!.notificationsOff)
        assertEquals("Turn Control-IQ on", title)
        assertTrue(posted!!.alerts())
    }

    @Test
    fun `under Carbs needed or a pre-bolus it says the step, with no Done, and only step 5 alerts`() {
        toldToEat()
        placeTaken = true; carbsAsked = 15; look()
        assertEquals("Waiting for steady glucose" to "Carb-rise test · 2 of 5 · Control-IQ Off", title to text)
        assertEquals(emptyList<String>(), actions)
        assertFalse(posted!!.alerts())
        assertTrue("on Now it stays, for when he opens the round there", card!!.canLog)
        did(test::end)
        assertEquals("Turn Control-IQ on" to "Carb-rise test · 5 of 5 · Control-IQ Off", title to text)
        assertTrue(posted!!.alerts())
        assertEquals(listOf("Dismiss"), actions)
    }

    @Test
    fun `nothing starts while another round runs`() {
        on = false; answers(on)
        runBlocking { assertTrue(rounds.start(RoundKind.OVERNIGHT_BASAL) is TuningRounds.Start.Started) }
        look()
        assertFalse("Start is dark", test.state.canStart)
        assertTrue("this test is not what is in the way", test.state.startable)
        assertFalse(start())
        assertNull(card)
        assertFalse(CarbRiseTest.file(app).exists())
        assertFalse("its own rules, not this test's", test.pausesBoluses)
        assertEquals(RoundKind.OVERNIGHT_BASAL, rounds.record.value.running!!.kind)
        now += Duration.ofMinutes(1)
        runBlocking { rounds.end() }
        otherRound = true; look() // such as an overnight round's first step or its report, which the rounds kept do not say
        assertFalse(test.state.canStart)
        assertFalse(start())
        otherRound = false; look()
        assertTrue(test.state.canStart)
        assertTrue(start())
        assertFalse("its own round is not another", test.state.otherRuns)
    }

    private companion object {
        const val SID = 90_001
    }
}
