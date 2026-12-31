package com.harmonichq.android

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.database.sqlite.SQLiteFullException
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.MutableLiveData
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.Later
import com.harmonichq.bolus.LoggedCarbs
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.PumpLink
import com.harmonichq.data.PreBolusRecord
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.SuggestionRecord
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.history.BadHistory
import com.harmonichq.history.HistoryFile
import com.harmonichq.suggestions.Bolus
import com.harmonichq.suggestions.CarbsAnswer
import com.harmonichq.suggestions.CarbSource
import com.harmonichq.suggestions.Carbs
import com.harmonichq.suggestions.CarbsLeft
import com.harmonichq.suggestions.CarbsRequired
import com.harmonichq.suggestions.Comparison
import com.harmonichq.suggestions.Decision
import com.harmonichq.suggestions.DecisionRecord
import com.harmonichq.suggestions.ForecastAnswer
import com.harmonichq.suggestions.ForecastSuggestion
import com.harmonichq.suggestions.Glucose
import com.harmonichq.suggestions.SuggestionInputs
import com.harmonichq.suggestions.SuggestionLimits
import com.harmonichq.suggestions.ProfileSegment
import com.harmonichq.suggestions.PumpLog
import com.harmonichq.suggestions.PumpProfile
import com.harmonichq.suggestions.PumpRecord
import com.harmonichq.suggestions.Standing
import com.harmonichq.ui.now.Compared
import com.harmonichq.ui.now.ForecastNow
import com.harmonichq.ui.now.PreBolus
import com.harmonichq.ui.now.RunningExtended
import com.harmonichq.ui.now.Suggestion
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import com.jwoglom.controlx2.util.HistoryLogFetcher
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.models.ApiVersion
import com.jwoglom.pumpx2.pump.messages.models.KnownApiVersion
import com.jwoglom.pumpx2.pump.messages.request.control.BolusPermissionRequest
import com.jwoglom.pumpx2.pump.messages.request.control.CancelBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.RemoteCarbEntryRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQIOBRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBolusStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HistoryLogStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HomeScreenMirrorRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.control.BolusPermissionResponse
import com.jwoglom.pumpx2.pump.messages.response.control.CancelBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.InitiateBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.RemoteCarbEntryResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQIOBResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV1Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HomeScreenMirrorResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HomeScreenMirrorResponse.BasalStatusIcon
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusAbstractResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLogParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import com.harmonichq.bolus.PreBolusBook
import com.harmonichq.bolus.PreBoluses
import com.harmonichq.bolus.Quote
import com.harmonichq.watch.WatchBolus
import com.harmonichq.watch.WatchBolusKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQSleepScheduleRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQSleepScheduleResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQSleepScheduleResponse.SleepSchedule
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.TimeZone

/**
 * The two cards and their notifications as the app runs them: readings in, notifications and boluses
 * out, over a pump, a Carbs needed and a forecast that exist only in this test. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class HarmonicSuggestionsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(NotificationManager::class.java)
    @Volatile private var now: Instant = Instant.now()
    private val feed = object : GlucoseFeed {
        override val changes = MutableStateFlow<GlucoseReading?>(null)
        override fun latest() = changes.value
        override fun since(sinceMs: Long) = listOfNotNull(changes.value)
    }
    /** Readings Carbs needed was worked out for. */
    private val workedOut = AtomicInteger()
    private val pumpAsked = AtomicInteger()
    @Volatile private var hold: CompletableDeferred<Unit>? = null
    private var whilePumpAsked: () -> Unit = {}
    @Volatile private var whileStoreRead: () -> Unit = {}
    private lateinit var sources: HarmonicSuggestions.Sources
    /** What the forecast offers, unless [forecast] says otherwise. */
    @Volatile private var units = 0.3
    /** The pump's On board, in thousandths; null and it does not answer. */
    @Volatile private var onBoard: Long? = 2_345L
    /** In place of [forecast], given the inputs and the On board handed on. */
    @Volatile private var rule: ((SuggestionInputs, Double?) -> ForecastAnswer)? = null
    @Volatile private var throws = false
    /** The readings to the one at this time; with them, the app's own rules in place of the made-up answers. */
    @Volatile private var history: ((Instant) -> List<Glucose>)? = null
    @Volatile private var handed: Double? = null
    @Volatile private var eaten = emptyList<Carbs>()
    private val carbWrites = MutableStateFlow(0L)
    /** What the pump says of a bolus when asked at a reading. */
    @Volatile private var bolusStatus = noBolus()
    private val figures = ForecastAnswer.Figures(151.6, 0.617, 0.4, listOf(170.0, 151.6), 200.0, 110.0, 40.0, atMaxOnBoard = false, bolusWait = false)
    @Volatile private var forecast: () -> ForecastAnswer = {
        if (units < 0.05) ForecastAnswer.None(ForecastAnswer.Stop.TOO_SMALL, figures) else ForecastAnswer.Amount((units * 100).roundToInt(), figures)
    }
    @Volatile private var grams = 15
    @Volatile private var roundRuns = false
    /** What the pump's home screen says of basal; null and it does not answer. */
    @Volatile private var basalIcon: BasalStatusIcon? = BasalStatusIcon.BASAL
    @Volatile private var lowest = 60.5
    /** Why the history could not be read, or null when it can. */
    @Volatile private var unread: String? = null
    @Volatile private var counted = emptyList<Bolus>()
    @Volatile private var countedCarbs = emptyList<Carbs>()
    @Volatile private var last: LastBolusStatusAbstractResponse = LastBolusStatusV2Response(0, 0, 0, 0, 0, 0, 0, 0, 0)
    /** Whether the phone has fetched the pump's record of [last]. */
    @Volatile private var recorded = true
    /** Its carbs, which come in a record of their own: null before that one. */
    @Volatile private var recordedCarbs: Double? = 0.0
    /** What the phone has of the later part of [last], null with none. */
    @Volatile private var extendedPart: PumpRecord.Extended? = null
    /** Whether the phone's records up to a number show that the pump never took a bolus it did not answer. */
    @Volatile private var neverTook: (newest: Long) -> Boolean = { false }
    /** How often the pump was asked for new history. */
    private val historyAsked = AtomicInteger()
    /** The number of the pump's newest record, as it answers when asked for new history; null and it does not. */
    @Volatile private var newestRecord: Long? = null
    @Volatile private var whileHistoryAsked: () -> Unit = {}
    /** Control-IQ's activity: 1 is Sleep, 2 Exercise; null and the pump does not answer. */
    @Volatile private var activity: Int? = 0
    /** The pump's Sleep schedules, as it answers a second after it is asked; null and it does not. */
    @Volatile private var schedules: ControlIQSleepScheduleResponse? = null
    /** The pump allows the bolus, then will not take it, as for one over its max bolus. */
    @Volatile private var refuses = false
    @Volatile private var lags = false
    /** The link drops as the pump is sent a bolus, and it says nothing of it. */
    @Volatile private var loses = false
    @Volatile private var whileRefusing: () -> Unit = {}
    private val toPump = CopyOnWriteArrayList<Message>()
    private lateinit var requests: BolusRequests
    private val opened = mutableListOf<String>()

    private inner class FakePump : PumpLink {
        @Volatile override var connected = true
        override val bolusAllowed = true
        override val controlX2Pending = false
        override val pumpSid = 90_001
        override val apiVersion: ApiVersion = KnownApiVersion.API_V2_5.get()
        override fun send(message: Message) = receive(message)
        override fun sendBolus(request: InitiateBolusRequest) = receive(request)
        private fun receive(message: Message) {
            toPump += message
            if (loses && message is InitiateBolusRequest) { connected = false; return }
            val answer = when (message) {
                is BolusPermissionRequest -> BolusPermissionResponse(0, 200, 0)
                is TimeSinceResetRequest -> TimeSinceResetResponse(500_000_000L, 1_000_000L)
                is RemoteCarbEntryRequest -> RemoteCarbEntryResponse(0)
                is InitiateBolusRequest -> if (refuses) InitiateBolusResponse(1, message.bolusID, 1).also { whileRefusing() } else InitiateBolusResponse(0, message.bolusID, 0)
                is CancelBolusRequest -> CancelBolusResponse(0, message.bolusId, 0)
                // Its last-bolus report lags: past the 10 seconds a cancel waits for it.
                is CurrentBolusStatusRequest -> noBolus().also { if (lags) ShadowSystemClock.advanceBy(Duration.ofSeconds(11)) }
                else -> lastBolus()
            }
            // As CommService hands every pump message to both. The bolus layer can still be asking after its test: the next one has its own pump.
            if (!over) HarmonicSuggestions.onPumpMessage(answer)
            requests.onPumpMessage(answer)
        }
    }
    private val pump = FakePump()
    @Volatile private var over = false

    private fun noBolus() = CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0)
    private fun homeScreen(basal: BasalStatusIcon) = HomeScreenMirrorResponse(4, 255, 200, 200, 200, basal.id(), 0, false, true)
    private fun controlIq(activity: Int) = ControlIQInfoV1Response(true, 150, 1, 40, activity, 0, 0, 0, 0)
    private fun lastBolus() = last
    private fun lastRecord(b: LastBolusStatusAbstractResponse) =
        PumpRecord(PumpRecord.Kind.BOLUS, b.timestamp, b.deliveredVolume / 1000.0, requested = b.deliveredVolume / 1000.0, carbs = recordedCarbs, bolusId = b.bolusId, extended = extendedPart)
    /** The pump's clock, which runs with the phone's across every test here. */
    private fun pumpTime() = 900_000_000L + Duration.between(FIRST, now).seconds

    @Before fun setUp() {
        BadHistory.newProcess()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        Prefs(app).setInsulinDeliveryActions(true)
        requests = BolusRequests.open(folder.newFolder(), pump)
        sources = HarmonicSuggestions.Sources(
            now = { now }, feed = { feed }, pump = pump, requests = { requests },
            askPump = askPump@{ _, messages ->
                if (messages.any { it is HistoryLogStatusRequest }) {
                    historyAsked.incrementAndGet()
                    whileHistoryAsked()
                    newestRecord?.let { HarmonicSuggestions.onPumpMessage(HistoryLogStatusResponse(it, 1, it)) }
                    return@askPump
                }
                pumpAsked.incrementAndGet()
                whilePumpAsked()
                if (messages.any { it is ControlIQSleepScheduleRequest }) schedules?.let { Handler(Looper.getMainLooper()).postDelayed({ HarmonicSuggestions.onPumpMessage(it) }, 1_000) }
                // The process keeps this clock: from a pump time later than any other test's, it moves none of theirs.
                HarmonicData.pumpClockRead(app, pumpTime(), now)
                listOfNotNull(activity?.let(::controlIq), lastBolus(), bolusStatus, onBoard?.takeIf { messages.any { it is ControlIQIOBRequest } }?.let { ControlIQIOBResponse(0, 0, 0, it, 1) },
                    basalIcon?.takeIf { messages.any { it is HomeScreenMirrorRequest } }?.let(::homeScreen)).forEach(HarmonicSuggestions::onPumpMessage)
            },
            log = { PumpLog { if (recorded) mapOf(1L to lastRecord(last)) else emptyMap() } },
            inputs = { _, at, _, clock ->
                val eaten = eaten // as the store has them when the read begins
                whileStoreRead()
                unread?.let { Result.failure(IllegalStateException(it)) } ?: Result.success(SuggestionInputs(at, Instant.ofEpochMilli(feed.latest()!!.timeMs).let { history?.invoke(it) ?: listOf(Glucose(it, 200.0, accepted = !AdvisorHistory.wasRejected(app, it, clock, now))) }, emptyList(), emptyList(), eaten,
                    PumpProfile(listOf(ProfileSegment(0, 0.85, 34.0, 10.0, 110.0))), SuggestionLimits(10.0)))
            },
            carbsNeeded = carbsNeeded@{ inputs ->
                counted = inputs.boluses
                countedCarbs = inputs.carbs
                workedOut.incrementAndGet()
                hold?.let { runBlocking { it.await() } }
                if (throws) return@carbsNeeded CarbsAnswer.NoAnswer(ForecastAnswer.Cause.FAILED, IllegalStateException("made up"))
                if (history != null) return@carbsNeeded CarbsRequired.at(inputs)
                if (grams > 0) CarbsAnswer.Needed(grams, 25, 200.0, 12.0, listOf(120.0, lowest), 75.0, 40.0, 8.0) else CarbsAnswer.None(12.0)
            },
            neverTook = { _, _, newest, _ -> neverTook(newest) },
            workOut = workOut@{ inputs, onBoard, carbsAsked ->
                handed = onBoard
                rule?.let { return@workOut it(inputs, onBoard) }
                if (history != null) return@workOut ForecastSuggestion.at(inputs, onBoard, carbsAsked)
                if (inputs.glucose.last().accepted) forecast() else ForecastAnswer.None(ForecastAnswer.Stop.READING_REJECTED, figures)
            },
            roundRuns = { roundRuns },
            carbWrites = carbWrites,
            openWatch = { opened += it },
        )
        HarmonicSuggestions.useForTesting(sources)
        switches(true)
        // Settled, so that no test waits for the pump's schedule or goes by the hour it runs at (#377).
        HarmonicSuggestions.settings(app).turnMute(false)
        HarmonicSuggestions.start(app)
    }

    /**
     * The bolus ends, so the process's one bolus in flight is free for the next test, and what was
     * stopped lets go of its locks before this test's main thread is gone. A test can end when the pump
     * has the bolus and the bolus layer has yet to write its answer: ended before that, the bolus would
     * stay in flight for the rest of the process, its log's folder being gone (#195).
     */
    @After fun tearDown() {
        until("the pump's answer written") { requests.current()?.outcome != Outcome.SENDING }
        requests.onPumpMessage(noBolus())
        assertNull("a bolus left in flight for the next test", requests.current())
        over = true
        HarmonicSuggestions.useForTesting(HarmonicSuggestions.Sources())
        drawn()
        BadHistory.newProcess()
    }

    private fun switches(on: Boolean) = HarmonicSuggestions.settings(app).run { turnBoluses(on); turnCarbs(on) }

    private fun until(what: String, met: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        ShadowLooper.idleMainLooper()
        while (!met()) {
            check(System.nanoTime() < end) { "never: $what" }
            Thread.sleep(5)
            ShadowLooper.idleMainLooper()
        }
    }

    /** Waits for a reading being worked out to be drawn: this takes the same lock after it, and it draws before letting go of the main thread. */
    private fun drawn() {
        val after = CoroutineScope(Dispatchers.Main).launch { HarmonicSuggestions.dismiss(app, "no such suggestion") }
        until("the reading drawn") { after.isCompleted }
    }

    /** A new reading taken now, and all it sets off. */
    private fun reading() {
        val before = workedOut.get()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("worked out") { workedOut.get() > before && HarmonicSuggestions.standing(app).let { (it as? Standing.Answered)?.at ?: (it as? Standing.Failed)?.at } == now }
        drawn()
    }

    private fun later(minutes: Long, seconds: Long = 0) { now += Duration.ofMinutes(minutes).plusSeconds(seconds) }
    /** The look every 30 seconds, while the phone is awake. */
    private fun look() = ShadowLooper.idleMainLooper(30, java.util.concurrent.TimeUnit.SECONDS)
    private fun posted(title: String): Notification? =
        manager.activeNotifications.map { it.notification }.firstOrNull { it.extras.getCharSequence(Notification.EXTRA_TITLE).toString().startsWith(title) }
    private fun alerts(n: Notification) = n.groupAlertBehavior != Notification.GROUP_ALERT_SUMMARY
    private fun press(n: Notification, action: String) = n.actions.single { it.title == action }.actionIntent.send()
    private val dose get() = posted("Suggested")
    private val carbs get() = posted("Carbs needed")

    private fun assertBothGone() {
        until("both notifications gone") { dose == null && carbs == null }
        assertNull(HarmonicSuggestions.shown)
        assertNull(HarmonicSuggestions.shownCarbs)
    }

    @Test fun `carbs asked for and a bolus running are not known without a lately heard answer`() {
        val lately = Duration.ofMinutes(11)
        fun known() = HarmonicSuggestions.carbsAskedWithin(lately) to HarmonicSuggestions.bolusUnderWay(app, lately)
        assertEquals("before the first reading", null to null, known())
        grams = 0; reading()
        assertEquals(0 to false, known())
        later(12)
        assertEquals("an old answer", null to null, known())
        unread = "made up"
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("the history could not be read") { known() == null to false }
        unread = null; throws = true; later(5); reading()
        assertEquals("not worked out", null to false, known())
        throws = false; later(5); reading()
        pump.connected = false; later(1); look()
        until("dropped with the pump") { known().first == null }
    }

    @Test fun `a tuning round pauses suggested boluses and leaves Carbs needed`() {
        reading()
        val live = HarmonicSuggestions.shown!!
        roundRuns = true
        assertNull("not even one tapped as the round starts", runBlocking { HarmonicSuggestions.deliver(app, live, from = "phone") })
        HarmonicSuggestions.roundStarted(app)
        until("the suggestion gone") { dose == null && HarmonicSuggestions.shown == null }
        assertNotNull(carbs)
        later(5); reading()
        assertNull(dose); assertNull(HarmonicSuggestions.shown)
        assertNotNull(carbs); assertNotNull(HarmonicSuggestions.shownCarbs)
        assertEquals(15, HarmonicSuggestions.carbsAskedWithin(Duration.ofMinutes(11)))
        roundRuns = false
        later(5); reading()
        assertNotNull(dose)
        assertTrue(toPump.none { it is InitiateBolusRequest })
    }

    @Test fun `a stopped pump ends the suggestion, and Carbs needed goes on with its alerts`() {
        reading()
        val live = HarmonicSuggestions.shown!!
        basalIcon = BasalStatusIcon.SUSPEND
        fromPump(homeScreen(BasalStatusIcon.SUSPEND)) // the pump says its home screen changed, and is asked for it
        // The main thread has yet to take it away.
        assertNotNull(HarmonicSuggestions.shown)
        val tapped = CoroutineScope(Dispatchers.IO).async { HarmonicSuggestions.deliver(app, live, from = "phone") }
        for (i in 1..100) if (!tapped.isCompleted) Thread.sleep(50) // the main thread stays as it is
        assertTrue("not even one tapped as the pump stops", tapped.isCompleted && runBlocking { tapped.await() } == null)
        assertNull("nor on the watch", HarmonicSuggestions.liveNow(app))
        until("the suggestion gone") { dose == null && HarmonicSuggestions.current == null }
        assertNotNull(carbs)
        grams = 0; later(5); reading()
        assertNull(carbs)
        grams = 15; later(5); reading()
        assertTrue("Carbs needed alerts", alerts(carbs!!)); assertNotNull(HarmonicSuggestions.shownCarbs)
        assertNull(dose); assertNull(HarmonicSuggestions.current)
        assertEquals("the page offers none either", 0, (asNowShowsIt(HarmonicSuggestions.standing(app), HarmonicSuggestions.settings(app).settings) as ForecastNow.Answer).suggested)
        basalIcon = BasalStatusIcon.BASAL
        HarmonicSuggestions.onPumpMessage(homeScreen(BasalStatusIcon.BASAL))
        look()
        assertNull("not before the next reading", HarmonicSuggestions.current)
        assertEquals(0, (asNowShowsIt(HarmonicSuggestions.standing(app), HarmonicSuggestions.settings(app).settings) as ForecastNow.Answer).suggested)
        later(5); reading()
        assertTrue("back at the first reading, and it alerts", alerts(dose!!))
        assertTrue(toPump.none { it is InitiateBolusRequest })
    }

    /** As the pump's own thread hands it over. */
    private fun fromPump(message: Message) = Thread { HarmonicSuggestions.onPumpMessage(message) }.run { start(); join() }

    @Test fun `a tap that waits while the pump stops sends nothing`() {
        reading()
        val live = HarmonicSuggestions.shown!!
        val reads = CountDownLatch(1); val go = CountDownLatch(1)
        whileStoreRead = { reads.countDown(); go.await(10, TimeUnit.SECONDS) }
        carbWrites.value++
        until("the store being read") { reads.count == 0L }
        val tapped = CoroutineScope(Dispatchers.IO).async { HarmonicSuggestions.deliver(app, live, from = "phone") }
        Thread.sleep(200) // it now waits for that read
        fromPump(homeScreen(BasalStatusIcon.SUSPEND))
        go.countDown()
        until("the tap answered") { tapped.isCompleted }
        assertNull(runBlocking { tapped.await() })
        assertTrue(toPump.none { it is InitiateBolusRequest })
        until("the suggestion gone") { dose == null && HarmonicSuggestions.current == null }
    }

    @Test fun `a pump that stops while the store is read suggests nothing`() {
        whileStoreRead = { whileStoreRead = {}; fromPump(homeScreen(BasalStatusIcon.SUSPEND)); Thread.sleep(200) } // the main thread has taken it: nothing was live
        reading()
        assertNull(dose); assertNull(HarmonicSuggestions.current); assertNotNull(carbs)
    }

    @Test fun `a pump that stops while a reading is worked out suggests nothing`() {
        hold = CompletableDeferred()
        val before = workedOut.get()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("being worked out") { workedOut.get() > before }
        HarmonicSuggestions.onPumpMessage(homeScreen(BasalStatusIcon.SUSPEND))
        hold!!.complete(Unit)
        until("Carbs needed up") { carbs != null }
        drawn()
        assertNull(dose); assertNull(HarmonicSuggestions.current)
    }

    @Test fun `basal at zero or cut by Control-IQ is not a stopped pump`() {
        for (icon in BasalStatusIcon.entries - BasalStatusIcon.SUSPEND - BasalStatusIcon.HIDE) {
            basalIcon = icon
            reading()
            assertNotNull("$icon", HarmonicSuggestions.shown)
            later(5)
        }
    }

    @Test fun `a pump that does not say whether it is stopped has no suggestion, and Carbs needed`() {
        reading()
        press(dose!!, "Dismiss")
        until("dismissed") { HarmonicSuggestions.shown == null }
        basalIcon = null
        later(5)
        val before = workedOut.get()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("given up on") { ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS); workedOut.get() > before }
        drawn()
        assertNull(dose); assertNull(HarmonicSuggestions.current); assertNotNull(carbs)
        basalIcon = BasalStatusIcon.BASAL
        later(5); reading()
        assertTrue("back, and it alerts", alerts(dose!!)); assertNotNull(HarmonicSuggestions.shown)
    }

    @Test fun `a home screen with no basal icon does not say, and has no suggestion`() {
        basalIcon = BasalStatusIcon.HIDE
        reading()
        assertNull(dose); assertNull(HarmonicSuggestions.current); assertNotNull(carbs)
    }

    @Test fun `Exercise ends the suggestion, and Carbs needed goes on with its alerts`() {
        reading()
        val live = HarmonicSuggestions.shown!!
        activity = 2
        fromPump(controlIq(2)) // no reading: the pump says it by itself
        // The main thread has yet to take it away.
        assertNotNull(HarmonicSuggestions.shown)
        val tapped = CoroutineScope(Dispatchers.IO).async { HarmonicSuggestions.deliver(app, live, from = "phone") }
        for (i in 1..100) if (!tapped.isCompleted) Thread.sleep(50) // the main thread stays as it is
        assertTrue("not even one tapped as Exercise starts", tapped.isCompleted && runBlocking { tapped.await() } == null)
        assertNull("nor on the watch", HarmonicSuggestions.liveNow(app))
        until("the suggestion gone") { dose == null && HarmonicSuggestions.current == null }
        assertNull(onWatch.suggestion)
        assertNull("nor from the watch", fromWatch(live.id))
        assertNotNull(carbs)
        grams = 0; later(5); reading()
        assertNull(carbs)
        grams = 15; later(5); reading()
        assertTrue("Carbs needed alerts", alerts(carbs!!)); assertNotNull(HarmonicSuggestions.shownCarbs)
        assertNull(dose); assertNull(HarmonicSuggestions.current)
        assertEquals("the page offers none either", 0, (asNowShowsIt(HarmonicSuggestions.standing(app), HarmonicSuggestions.settings(app).settings) as ForecastNow.Answer).suggested)
        activity = 0
        HarmonicSuggestions.onPumpMessage(controlIq(0))
        look()
        assertNull("not before the next reading", HarmonicSuggestions.current)
        assertEquals(0, (asNowShowsIt(HarmonicSuggestions.standing(app), HarmonicSuggestions.settings(app).settings) as ForecastNow.Answer).suggested)
        later(5); reading()
        assertTrue("back at the first reading, and it alerts", alerts(dose!!))
        assertTrue(toPump.none { it is InitiateBolusRequest })
    }

    @Test fun `a tap that waits while Exercise starts sends nothing`() {
        reading()
        val live = HarmonicSuggestions.shown!!
        val reads = CountDownLatch(1); val go = CountDownLatch(1)
        whileStoreRead = { reads.countDown(); go.await(10, TimeUnit.SECONDS) }
        carbWrites.value++
        until("the store being read") { reads.count == 0L }
        val tapped = CoroutineScope(Dispatchers.IO).async { HarmonicSuggestions.deliver(app, live, from = "phone") }
        Thread.sleep(200) // it now waits for that read
        fromPump(controlIq(2))
        go.countDown()
        until("the tap answered") { tapped.isCompleted }
        assertNull(runBlocking { tapped.await() })
        assertTrue(toPump.none { it is InitiateBolusRequest })
        until("the suggestion gone") { dose == null && HarmonicSuggestions.current == null }
    }

    @Test fun `Exercise that starts while a reading is worked out suggests nothing`() {
        hold = CompletableDeferred()
        val before = workedOut.get()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("being worked out") { workedOut.get() > before }
        HarmonicSuggestions.onPumpMessage(controlIq(2))
        hold!!.complete(Unit)
        until("Carbs needed up") { carbs != null }
        drawn()
        assertNull(dose); assertNull(HarmonicSuggestions.current)
    }

    /** No answer, or an activity PumpX2 has no name for (4). */
    @Test fun `a pump that does not say its activity has no suggestion, and Carbs needed`() {
        for (unsaid in listOf(null, 4)) {
            activity = 0
            reading()
            assertNotNull(HarmonicSuggestions.shown)
            activity = unsaid
            later(5)
            val before = workedOut.get()
            feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
            until("given up on") { ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS); workedOut.get() > before }
            drawn()
            assertNull("$unsaid", dose); assertNull("$unsaid", HarmonicSuggestions.current); assertNotNull("$unsaid", carbs)
            later(5)
        }
    }

    /** Exercise may have ended since: nothing is suggested, and the page does not say it is on. */
    @Test fun `after Exercise, a pump that does not say its activity gives no reason`() {
        fun page() = asNowShowsIt(HarmonicSuggestions.standing(app), HarmonicSuggestions.settings(app).settings) as ForecastNow.Answer
        grams = 0
        activity = 2
        reading()
        assertEquals("Exercise on", page().reason?.words)
        activity = null
        later(5)
        val before = workedOut.get()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("given up on") { ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS); workedOut.get() > before }
        drawn()
        assertNull(HarmonicSuggestions.current)
        assertEquals(now.toEpochMilli() to null, page().run { ranMs to reason })
    }

    /** The clocks agree to within ten seconds, so a bolus that just ended can be dated a few seconds ahead (#181). */
    @Test fun `a bolus the pump dates seconds ahead is counted`() {
        last = LastBolusStatusV2Response(1, 77, pumpTime() + 5, 4_000, 3, 0, 0, 0, 4_000)
        reading()
        assertEquals(listOf(Bolus(now, 4.0, pumpId = 77)), counted)
    }

    /** From the pump's bytes put where the pump puts them, in both answers it can give, so that PumpX2 cannot read another field without this failing (#240). */
    @Test fun `the pump's last bolus and its number are read from its own bytes`() {
        for (answer in listOf(LastBolusStatusResponse(), LastBolusStatusV2Response())) {
            // Status, bolus id, two unused, when, delivered, how it ended, who asked, type, extended for; the newer answer also has requested.
            val bytes = ByteBuffer.allocate(answer.props().size).order(ByteOrder.LITTLE_ENDIAN)
                .put(1).putShort(513).putShort(0).putInt((pumpTime() - 60).toInt()).putInt(4_000).put(3).put(7).put(8).putInt(0)
            if (answer is LastBolusStatusV2Response) bytes.putInt(5_000)
            answer.parse(bytes.array())
            last = answer
            reading()
            val read = counted.single()
            assertEquals(answer.javaClass.simpleName, Bolus(read.time, 4.0, pumpId = 513), read)
            // The pump dates in whole seconds.
            assertEquals(answer.javaClass.simpleName, 60.0, Duration.between(read.time, now).toMillis() / 1000.0, 1.0)
            later(5)
        }
    }

    /** The compare step's answer, once the pump has been asked. */
    private fun compared(grams: Int, preBolus: String? = null, target: Int = 110): Comparison {
        val result = CoroutineScope(Dispatchers.Default).async { HarmonicSuggestions.compare(app, grams, target, preBolus) }
        until("compared") {
            ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS) // the wait for the pump's answers
            result.isCompleted
        }
        return runBlocking { result.await() }
    }

    /** From the id the pre-bolus was sent under to the pump's own number for it (#295): 12 g on board at 10 g to the unit would use up 1.20 U of any other bolus. */
    @Test fun `a Finish takes off its own pre-bolus in full`() {
        grams = 0; reading()
        runBlocking { requests.bolus("p1", now.epochSecond, 200, 0) }
        last = LastBolusStatusV2Response(1, 200, pumpTime(), 2_000, 3, 0, 0, 0, 2_000)
        requests.onPumpMessage(noBolus())
        requests.onPumpMessage(last)
        later(15); reading()
        rule = { inputs, _ -> ForecastAnswer.None(ForecastAnswer.Stop.TOO_SMALL, figures.copy(bolusInsulinActing = inputs.boluses.sumOf { it.units })) }
        val finish = (compared(45, "p1") as Comparison.Answer).uncovered
        val bolus = (compared(45) as Comparison.Answer).uncovered
        assertEquals("another bolus", 0.80, bolus, 1e-9)
        // About 1.84 U of the 2.00 U is acting 15 minutes on; the made-up figure's other 0.16 U is met by the carbs.
        assertEquals(1.84, finish, 0.02)
        assertEquals("an id that was never sent", bolus, (compared(45, "p2") as Comparison.Answer).uncovered, 1e-9)
    }

    @Test fun `history that cannot be dated suggests nothing, and compare says why`() {
        unread = "Could not date the pump's history"
        assertEquals(Comparison.Failed(unread!!), compared(0))
        val read = AtomicInteger()
        whileStoreRead = { read.incrementAndGet() }
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("the history read") { read.get() > 0 }
        drawn()
        assertEquals(0, workedOut.get())
        assertNull(dose)
        until("the row says why") { (HarmonicSuggestions.standing(app) as? Standing.Failed)?.why == unread }
    }

    @Test fun `each alerts once when it starts, then updates silently`() {
        reading()
        assertEquals(30, HarmonicSuggestions.shown!!.hundredths)
        assertEquals(15, HarmonicSuggestions.shownCarbs!!.grams)
        assertTrue(alerts(dose!!))
        assertTrue(alerts(carbs!!))
        later(5)
        units = 0.4
        reading()
        assertEquals("Suggested 0.40 U", dose!!.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertFalse(alerts(dose!!))
        assertFalse(alerts(carbs!!))
    }

    @Test fun `both go ten minutes after their reading, at the next look`() {
        reading()
        later(9)
        look()
        assertNotNull(dose)
        assertNotNull(carbs)
        later(1, 1)
        assertNull("off Now at once", HarmonicSuggestions.shown)
        assertNull(HarmonicSuggestions.shownCarbs)
        look()
        assertBothGone()
    }

    /** The 30-second look stops while the phone sleeps. No time passes on its clock here. */
    @Test fun `a pump message ends them too, once they are old`() {
        reading()
        later(9)
        HarmonicSuggestions.onPumpMessage(noBolus())
        ShadowLooper.idleMainLooper()
        assertNotNull(dose)
        later(1, 1)
        HarmonicSuggestions.onPumpMessage(noBolus())
        assertBothGone()
    }

    /** A reading reaches the phone some seconds after its time, so both have gone when it comes; neither had stopped being asked for. */
    @Test fun `the reading after a missed one brings both back silently`() {
        reading()
        later(10, 1)
        look()
        assertBothGone()
        reading()
        assertFalse(alerts(dose!!))
        assertFalse(alerts(carbs!!))
    }

    /** The process died and CommService started again: nothing is live in the new one. */
    @Test fun `notifications an earlier process left go at the start`() {
        reading()
        assertNotNull(dose)
        HarmonicSuggestions.useForTesting(sources)
        assertNotNull(dose)
        feed.changes.value = null
        HarmonicSuggestions.start(app)
        assertBothGone()
    }

    /** CommService stopped and started again in one process. */
    @Test fun `a restart does not post an old suggestion again`() {
        reading()
        HarmonicSuggestions.stop()
        manager.cancelAll()
        later(20)
        feed.changes.value = null
        HarmonicSuggestions.start(app)
        assertNull(dose)
        assertNull(carbs)
    }

    /** The pump's history was read just before the bolus, so its insulin would not be counted. */
    @Test fun `a bolus starting while the store is read suggests nothing`() {
        whileStoreRead = { HarmonicSuggestions.onPumpMessage(InitiateBolusResponse(0, 150, 0)) }
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        repeat(50) { Thread.sleep(10); ShadowLooper.idleMainLooper() }
        assertEquals(0, workedOut.get())
        assertBothGone()
    }

    @Test fun `both go when the pump is not connected`() {
        reading()
        pump.connected = false
        look()
        assertBothGone()
    }

    /** #166, #381: nothing comes back on old numbers. The next reading brings the bolus back, and Carbs needed stays dismissed. */
    @Test fun `dismissed ones stay dismissed through a missed reading`() = staysDismissed { later(10, 1); look() }

    @Test fun `dismissed ones stay dismissed through a dropped pump link`() = staysDismissed { pump.connected = false; look(); pump.connected = true; look(); later(5) }

    private fun staysDismissed(ended: () -> Unit) {
        reading()
        press(dose!!, "Dismiss")
        press(carbs!!, "Dismiss")
        assertBothGone()
        ended()
        assertBothGone()
        units = 0.4
        reading()
        assertTrue(alerts(dose!!)); assertEquals(40, HarmonicSuggestions.shown!!.hundredths)
        assertNull(carbs); assertNull(HarmonicSuggestions.shownCarbs)
        // Neither asked for, then both again: new ones, which alert.
        later(5)
        units = 0.0
        grams = 0
        reading()
        later(5)
        units = 0.3
        grams = 15
        reading()
        assertTrue(alerts(dose!!))
        assertTrue(alerts(carbs!!))
    }

    @Test fun `dismissed Carbs needed alerts again when it asks for five grams more`() {
        reading()
        press(carbs!!, "Dismiss")
        until("Carbs needed gone") { carbs == null }
        later(5)
        grams = 19
        reading()
        assertNull(carbs)
        later(5)
        grams = 20
        reading()
        assertEquals("Carbs needed 20 g", carbs!!.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertTrue(alerts(carbs!!))
        assertEquals(20, HarmonicSuggestions.shownCarbs!!.grams)
    }

    @Test fun `a switch turned off takes away its own card and notification alone`() {
        reading()
        HarmonicSuggestions.settings(app).turnBoluses(false)
        until("the dose gone") { dose == null }
        assertNull(HarmonicSuggestions.shown)
        assertNotNull(carbs)
        HarmonicSuggestions.settings(app).turnCarbs(false)
        assertBothGone()
    }

    /** It is worked out all the same, for its row. */
    @Test fun `switches turned off while the pump is asked suggest nothing`() {
        whilePumpAsked = { switches(false) }
        reading()
        assertBothGone()
    }

    /** The switch waits for the answer: it must not put back what the switch then ends. */
    @Test fun `switches turned off while a reading is worked out leave nothing behind`() {
        hold = CompletableDeferred()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("being worked out") { workedOut.get() == 1 }
        switches(false)
        hold!!.complete(Unit)
        until("worked out") { HarmonicSuggestions.standing(app) is Standing.Answered }
        drawn()
        assertBothGone()
    }

    private val bolusesSent get() = toPump.filterIsInstance<InitiateBolusRequest>()

    @Test fun `the notification's Deliver sends its amount once`() {
        reading()
        press(dose!!, "Deliver")
        until("the bolus sent") { bolusesSent.isNotEmpty() }
        assertEquals(300L, bolusesSent.single().totalVolume)
        until("the dose gone") { dose == null }
    }

    @Test fun `Deliver on a notification left from an old reading sends nothing`() {
        // Pressed at the real time, as the bolus layer has a clock of its own and turns down one from the future.
        later(-10, -1)
        reading()
        val left = dose!!
        later(10, 1)
        press(left, "Deliver")
        repeat(50) { Thread.sleep(10); ShadowLooper.idleMainLooper() }
        assertTrue(toPump.none { it is BolusPermissionRequest || it is InitiateBolusRequest })
    }

    // On the watch (#316). Garmin Connect leaves out a notification that is local only and ongoing.

    private fun offWatch(n: Notification?) = n!!.flags.let { it and Notification.FLAG_LOCAL_ONLY != 0 && it and Notification.FLAG_ONGOING_EVENT != 0 }
    private val onWatch = SuggestionsOnWatch(app) {}
    private fun said(what: SuggestionsOnWatch.() -> Unit) { onWatch.what(); ShadowLooper.idleMainLooper() }

    /** What Garmin Connect 5.31.1 reads for the watch's buttons (GNCSNotificationParser.parseWearableActions). */
    private fun watchButtons(n: Notification?) = Notification.WearableExtender(n!!).actions
    private fun titles(actions: Iterable<Notification.Action>) = actions.map { it.title.toString() }
    private fun pressOnWatch(n: Notification?, action: String) = watchButtons(n).single { it.title == action }.actionIntent.send()
    /** Changed later, it does not buzz the watch again: Garmin Connect asks both flags for that, of the first one too. */
    private fun changesSilently(n: Notification?) =
        n!!.flags.let { it and Notification.FLAG_ONLY_ALERT_ONCE != 0 && it and Notification.FLAG_ONGOING_EVENT != 0 }

    @Test fun `both notifications go to the watch, which buzzes once for each`() {
        said { posts(false) } // as the watch app does now; one that has never said is the same
        reading()
        repeat(3) {
            assertFalse(offWatch(dose)); assertFalse(offWatch(carbs))
            assertTrue(changesSilently(dose) && changesSilently(carbs))
            assertEquals("an ongoing one is copied only at high priority", listOf(1, 1), listOf(dose!!.priority, carbs!!.priority))
            assertEquals("the phone alerts once", it == 0, alerts(dose!!)); assertEquals(it == 0, alerts(carbs!!))
            look()
            lowest -= 1; units += 0.1; later(5); reading()
        }
    }

    @Test fun `the watch's buttons have Open and one Dismiss, and the phone's are as they were`() {
        reading()
        assertEquals(listOf("Deliver", "Open", "Dismiss"), titles(watchButtons(dose)))
        assertEquals(listOf("Open", "Dismiss"), titles(watchButtons(carbs)))
        assertEquals(listOf("Deliver", "Dismiss"), titles(dose!!.actions.asIterable()))
        assertEquals(listOf("Dismiss"), titles(carbs!!.actions.asIterable()))
        for (n in listOf(dose!!, carbs!!)) assertTrue("a tap on the phone opens the app there", n.contentIntent.isActivity)
    }

    @Test fun `Open on the watch opens the watch app on that one, and changes nothing`() {
        reading()
        pressOnWatch(dose, "Open"); pressOnWatch(carbs, "Open")
        drawn()
        assertEquals(listOf("suggestion", "carbsNeeded"), opened)
        assertNotNull(dose); assertNotNull(carbs)
        assertTrue(toPump.none { it is InitiateBolusRequest })
    }

    /** #381: a suggested bolus until the next reading only, on the phone and the watch, each time. */
    @Test fun `a dismissed suggestion comes back at the next reading with its amount, and alerts again`() {
        reading()
        var last = onWatch.suggestion!!
        val dismisses = listOf<() -> Unit>({ press(dose!!, "Dismiss") }, { pressOnWatch(dose, "Dismiss") }, { asked { dismissSuggestion(last.id, last.run) } }, { phone().let { it.refresh(); it.dismiss(it.state.suggestion!!) } })
        for (dismiss in dismisses) {
            dismiss()
            until("gone") { dose == null && HarmonicSuggestions.shown == null }
            assertNull(onWatch.suggestion)
            units += 0.1; later(5); reading()
            assertTrue(alerts(dose!!))
            assertEquals((units * 100).roundToInt(), HarmonicSuggestions.shown!!.hundredths)
            val next = onWatch.suggestion!!
            assertNotEquals("the watch alerts for a new run", last.run, next.run)
            last = next
        }
        assertTrue(bolusesSent.isEmpty())
    }

    @Test fun `Dismiss on the watch hides the bolus until the next reading, and Carbs needed until a reading asks for none`() {
        reading()
        pressOnWatch(dose, "Dismiss"); pressOnWatch(carbs, "Dismiss")
        assertBothGone()
        later(5); reading()
        assertTrue(alerts(dose!!)); assertNull(carbs)
        grams = 0; units = 0.0; later(5); reading()
        grams = 15; units = 0.3; later(5); reading()
        assertTrue(alerts(dose!!) && alerts(carbs!!))
    }

    @Test fun `Deliver on the watch sends its amount once, however often it is pressed`() {
        reading()
        val copy = dose
        pressOnWatch(copy, "Deliver"); pressOnWatch(copy, "Deliver"); press(copy!!, "Deliver")
        until("the bolus sent") { bolusesSent.isNotEmpty() && dose == null }
        drawn()
        assertEquals(300L, bolusesSent.single().totalVolume)
    }

    @Test fun `Deliver on a copy still showing another amount sends nothing`() {
        reading()
        val copy = dose
        units = 0.4; later(0, 5); reading()
        pressOnWatch(copy, "Deliver")
        repeat(50) { Thread.sleep(10); ShadowLooper.idleMainLooper() }
        assertTrue(bolusesSent.isEmpty())
        assertNotNull("the new amount is his to deliver", dose)
        pressOnWatch(dose, "Deliver")
        until("the bolus sent") { bolusesSent.isNotEmpty() }
        assertEquals(400L, bolusesSent.single().totalVolume)
    }

    // A watch app from before harmonichq/garmin#42 posts its own.

    @Test fun `once an older watch app has posted its own, the phone's stay off the watch, buttons and all`() {
        said { posts(true) }
        reading()
        assertTrue(offWatch(dose)); assertTrue(offWatch(carbs))
        assertTrue("the phone still alerts", alerts(dose!!) && alerts(carbs!!))
        said { posted(suggestion!!.run); posted(carbsNeeded!!.run) }
        look()
        assertTrue(offWatch(dose)); assertTrue(offWatch(carbs))
        later(5); reading()
        assertTrue("as it goes on", offWatch(dose) && offWatch(carbs))
        assertFalse(alerts(dose!!) || alerts(carbs!!))
    }

    /** Garmin Connect alerts for one it had held back when it is posted again in place, and not for the same words after a cancel (mapStatus). */
    @Test fun `an older watch app that does not post its own in time leaves the alert to the phone's`() {
        said { posts(true) }
        reading()
        said { posted(carbsNeeded!!.run) }
        look()
        assertFalse(offWatch(dose))
        assertFalse("the phone has alerted already", alerts(dose!!))
        assertTrue("the one that came is not repeated", offWatch(carbs))

        grams = 0; units = 0.0; later(5); reading()
        grams = 15; units = 0.3; later(5); reading()
        assertTrue("the next waits for the watch app again", offWatch(dose) && offWatch(carbs))
        look()
        assertFalse(offWatch(dose) || offWatch(carbs))
        said { posted(suggestion!!.run) }
        assertTrue("its word came late", offWatch(dose))
    }

    @Test fun `updating the watch app lets the phone's go to the watch at once`() {
        said { posts(true) }
        reading()
        said { posts(false) }
        assertFalse(offWatch(dose) || offWatch(carbs))
    }

    @Test fun `a suggestion taken back within the wait is not posted again`() {
        said { posts(true) }
        reading()
        asked { dismissSuggestion(suggestion!!.id, null) }
        look()
        assertNull(dose)
    }

    @Test fun `the watch is shown the live suggestion, Carbs needed, the forecast and carbs on board`() {
        reading()
        val at = now.toEpochMilli()
        assertEquals(listOf(30, 62, 152, 110), onWatch.suggestion!!.run { listOf(hundredths, needed, lowest, target) })
        assertEquals(at, onWatch.suggestion!!.readingMs)
        assertEquals(listOf(15, 25, 61), onWatch.carbsNeeded!!.run { listOf(grams, lowInMinutes, lowest) })
        assertEquals(listOf(170, 152), onWatch.forecast!!.line)
        assertEquals(152 to at + 10 * 60_000, onWatch.forecast!!.run { lowest to lowestMs })
        later(10, 1)
        assertNull(onWatch.suggestion); assertNull(onWatch.carbsNeeded); assertNull(onWatch.forecast)
    }

    private fun <T> asked(what: suspend SuggestionsOnWatch.() -> T): T {
        val answer = CoroutineScope(Dispatchers.Main).async { onWatch.what() }
        until("answered") { answer.isCompleted }
        return runBlocking { answer.await() }
    }
    private fun fromWatch(id: String, hundredths: Int = 30) = asked { deliver("w1", Instant.now().epochSecond, id, hundredths) }

    @Test fun `Deliver from the watch sends the dose he set, under the watch's own id`() {
        reading()
        assertEquals("w1" to Outcome.SENT, fromWatch(onWatch.suggestion!!.id, 40)!!.run { id to outcome })
        assertEquals(400L, bolusesSent.single().totalVolume)
        until("withdrawn") { dose == null }
        assertEquals("Day calls the bolus Suggested by the dose he set", listOf(40), SuggestionRecord.delivered(app).map { it.second })
        lines().single { it.optString("kind") == "delivered" }.let {
            assertEquals("with what was suggested, so the change shows", listOf<Any>(30, 40, "watch", "w1"), listOf("hundredths", "asked", "from", "bolusId").map(it::get))
        }
        assertNull(onWatch.suggestion); assertNull("paused while it runs", onWatch.forecast)
    }

    @Test fun `Deliver from the watch on an old, replaced or dismissed suggestion, or while a bolus runs, sends nothing`() {
        reading()
        val first = onWatch.suggestion!!.id
        later(5); reading()
        assertNull("replaced", fromWatch(first))
        val second = onWatch.suggestion!!.id
        later(10, 1)
        assertNull("old", fromWatch(second))
        reading()
        val third = onWatch.suggestion!!.id
        asked { dismissSuggestion(third, null) }
        assertNull("dismissed", fromWatch(third))
        units = 0.0; later(5); reading()
        units = 0.3; later(5); reading()
        val fourth = onWatch.suggestion!!.id
        HarmonicSuggestions.onPumpMessage(CurrentBolusStatusResponse(1, 201, 0, 1_000, 0, 0))
        assertNull("a bolus runs", fromWatch(fourth))
        assertTrue(bolusesSent.isEmpty())
    }

    @Test fun `Dismiss from the watch holds when a reading arrives as he taps`() {
        reading()
        val bolus = onWatch.suggestion!!
        val needed = onWatch.carbsNeeded!!
        later(5); reading()
        asked { dismissSuggestion(bolus.id, bolus.run); dismissCarbs(needed.id, needed.run) }
        assertBothGone()
    }

    @Test fun `a bolus sent from the watch's panel is written down with its quote, as the phone's is`() {
        val quote = Quote(carbs = 30, bloodSugar = 190, hundredths = 400, forCarbs = 300, forBloodSugar = 120, onBoard = -20, carbRatio = 10_000, target = 110, correctionFactor = 50)
        fun line(hundredths: Int, offered: Int, correction: Boolean): JSONObject {
            onWatch.sent(WatchBolus(WatchBolusKind.BOLUS, hundredths, offered, correction, quote, Answer("w1", Outcome.SENT)))
            return lines().last()
        }
        line(450, 400, true).let {
            assertEquals(listOf<Any>("panel", "bolus", "w1", "sent", 400, 450, true, "watch"), listOf("what", "kind", "bolusId", "firstOutcome", "offered", "typed", "correction", "from").map(it::get))
            assertEquals(listOf(30, 300), listOf("carbs", "forCarbs").map(it.getJSONObject("quote")::get))
        }
        line(300, 300, false).let { assertEquals(listOf(300, JSONObject.NULL, false), listOf("offered", "typed", "correction").map(it::get)) }
    }

    @Test fun `carbs logged on the watch go in the carb log and answer Carbs needed`() {
        val logged = mutableListOf<LoggedCarbs>()
        reading()
        asked { SuggestionsOnWatch(app) { logged += it }.logged(LoggedCarbs("k1", now.epochSecond, 15), null, null, inDiary = false) }
        assertEquals(listOf(15), logged.map { it.grams })
        assertNull(carbs); assertNull(onWatch.carbsNeeded)
        comesBackOnceTakenOut()
    }

    @Test fun `carbs logged on the phone answer Carbs needed until they are taken out on Day`() {
        reading()
        val phone = ControlX2Now(app, MutableLiveData(), quotes = { _, _ -> null }, feed = feed, requests = { null }, clockMs = { now.toEpochMilli() },
            carbLog = { timeMs, grams -> eaten = eaten + Carbs(Instant.ofEpochMilli(timeMs), grams.toDouble()); 1 })
        phone.refresh()
        assertNotNull(phone.state.carbsNeeded)
        assertEquals(Outcome.LOGGED, asked { phone.logCarbs(15) }.outcome)
        assertNull(phone.state.carbsNeeded)
        assertNull(carbs); assertNull(HarmonicSuggestions.shownCarbs)
        comesBackOnceTakenOut()
    }

    /** Carbs needed was answered by 15 g logged now, which are in the carb log at the next reading, and not at the one after. */
    private fun comesBackOnceTakenOut() {
        eaten = listOf(Carbs(Instant.ofEpochSecond(now.epochSecond), 15.0))
        later(5); reading()
        assertNull("still in the log", carbs)
        eaten = emptyList()
        carbWrites.value++
        later(5); reading()
        assertTrue(alerts(carbs!!))
        assertNotNull(HarmonicSuggestions.shownCarbs); assertNotNull(onWatch.carbsNeeded)
    }

    /** As the watch's carbs from before #316 are, all at once. */
    @Test fun `carbs eaten days ago leave Carbs needed and carbs on board as they are`() {
        reading()
        history = straight(150.0, 150.0) // for carbs on board; Carbs needed stands on the reading before
        log(6.0)
        until("carbs logged now on board") { HarmonicSuggestions.carbsLeft?.grams == 6.0 }
        val asked = onWatch.carbsNeeded!!.id
        eaten = listOf(Carbs(now - Duration.ofDays(5), 40.0), Carbs(now - Duration.ofDays(1), 30.0)) + eaten + Carbs(now, 1.0)
        carbWrites.value++
        until("worked out again") { HarmonicSuggestions.carbsLeft?.grams == 7.0 }
        assertNotNull(carbs)
        assertEquals(asked, onWatch.carbsNeeded!!.id)
    }

    private val notSent get() = posted("Not sent")

    @Test fun `the pump history notice and Not sent stand side by side, and each goes alone`() {
        val bad = BadHistory(app)
        fun open() = runBlocking { HistoryLogRepo(HistoryLogDatabase.getDatabase(app).historyLogDao()).getCount(BadHistory.SID).first() }
        val following = CoroutineScope(Dispatchers.Main).launch { HistoryNotice(app).follow() }
        try {
            refuses = true
            reading()
            press(dose!!, "Deliver")
            until("Not sent said") { notSent != null }
            BadHistory.newProcess()
            bad.file.delete() // the reading opened one, to look for its rejection
            bad.newer()
            open()
            until("history said") { posted("Pump history is unavailable") != null }
            assertNotNull(notSent)

            BadHistory.newProcess()
            bad.file.delete()
            open()
            until("history's gone") { posted("Pump history is unavailable") == null }
            assertNotNull("history opening leaves it", notSent)

            BadHistory.newProcess()
            bad.file.delete()
            bad.newer()
            open()
            until("history said again") { posted("Pump history is unavailable") != null }
            refuses = false
            requests.onPumpMessage(noBolus())
            press(dose!!, "Deliver")
            until("Not sent gone") { notSent == null }
            assertNotNull("delivering leaves it", posted("Pump history is unavailable"))
            until("the second bolus sent") { bolusesSent.size == 2 }
        } finally {
            following.cancel()
            BadHistory.newProcess()
        }
    }

    // The ledger's F9 (#162, #309): Android 16 folds two that share no group with a summary.
    @Test @Config(sdk = [36]) fun `the suggestion, Carbs needed and Not sent are not folded together`() {
        refuses = true
        reading()
        assertNull(dose!!.group)
        press(dose!!, "Deliver")
        until("Not sent said") { notSent != null }
        assertEquals("only the suggestion, left as the watch has always had it", listOf(5301), manager.countedForFolding())
        assertEquals(listOf("Deliver", "Dismiss"), dose!!.actions.map { it.title.toString() })
        assertEquals(listOf(5301, 5302, 5303), manager.shown())
        assertEquals(listOf(5302, 5303), manager.summaries())
        assertTrue(manager.summariesStayOffTheWatch())

        press(carbs!!, "Dismiss")
        until("Carbs needed gone") { carbs == null }
        assertEquals(listOf(5303), manager.summaries())
        refuses = false
        press(dose!!, "Deliver")
        until("sent the second time") { bolusesSent.size == 2 && dose == null }
        assertEquals(emptyList<Int>(), manager.shown())
        assertEquals(emptyList<Int>(), manager.summaries())
    }

    @Test @Config(sdk = [36]) fun `cleared by hand, Carbs needed and Not sent take their summaries with them`() {
        refuses = true
        reading()
        press(dose!!, "Deliver")
        until("Not sent said") { notSent != null }
        // Android calls these when it has taken the notification away.
        carbs!!.deleteIntent.send()
        ShadowLooper.idleMainLooper()
        assertEquals(listOf(5303), manager.summaries())
        val tap = shadowOf(notSent!!.contentIntent).savedIntent
        notSent!!.deleteIntent.send()
        ShadowLooper.idleMainLooper()
        assertEquals(emptyList<Int>(), manager.summaries())

        // Tapped, Android takes it away and calls nothing, but the app opens.
        press(dose!!, "Deliver")
        until("Not sent said again") { notSent != null }
        manager.cancel(5303)
        HarmonicSuggestions.opened(app, tap)
        assertEquals(emptyList<Int>(), manager.summaries())
        assertNotNull("clearing them leaves the suggestion", dose)
    }

    /** The ledger's F21 (#162): a refused bolus is said, and the suggestion is still his to deliver. */
    @Test fun `a refused Deliver on the notification says Not sent and keeps the suggestion`() {
        refuses = true
        reading()
        press(dose!!, "Deliver")
        until("Not sent said") { notSent != null }
        assertEquals("0.30 U", notSent!!.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertTrue(alerts(notSent!!))
        assertEquals(1, bolusesSent.size)
        assertEquals(30, HarmonicSuggestions.shown!!.hundredths)
        assertFalse("it is the one he already knows", alerts(dose!!))
        // The next reading changes the suggestion, and leaves what he has not seen.
        // Seconds later, as the bolus layer has a clock of its own and turns down a request from the future.
        later(0, 5)
        reading()
        assertNotNull(notSent)

        refuses = false
        press(dose!!, "Deliver")
        until("sent the second time") { bolusesSent.size == 2 && dose == null }
        assertNull("no longer true", notSent)
    }

    /** Now's panel says Not sent; its Try again must find the suggestion there to send. */
    @Test fun `Try again on Now sends the refused suggestion again`() {
        refuses = true
        reading()
        val shown = HarmonicSuggestions.shown!!
        assertEquals(Outcome.NOT_SENT, deliver(shown)!!.outcome)
        assertNull("the panel says it", notSent)
        assertEquals(shown, HarmonicSuggestions.shown)
        refuses = false
        assertEquals(Outcome.SENT, deliver(shown)!!.outcome)
        assertEquals(2, bolusesSent.size)
        assertNull(HarmonicSuggestions.shown)
    }

    private fun deliver(s: Suggestion, alsoDismissed: Boolean = false): Answer? {
        val answer = CoroutineScope(Dispatchers.Main).async { HarmonicSuggestions.deliver(app, s, from = "phone", alsoDismissed = alsoDismissed) }
        until("answered") { answer.isCompleted }
        return runBlocking { answer.await() }
    }

    private fun phone() = ControlX2Now(app, MutableLiveData(), quotes = { _, _ -> null }, feed = feed, requests = { requests }, clockMs = { now.toEpochMilli() },
        // To the second, as the carb log has them.
        carbLog = { timeMs, grams -> eaten = eaten + Carbs(Instant.ofEpochSecond(timeMs / 1000), grams.toDouble()); 1 }).also { it.refresh() }

    /** Off Now, the notifications and the watch, with both still the Forecast page's. */
    private fun assertOnlyOnThePage(phone: ControlX2Now) {
        phone.refresh()
        assertBothGone()
        assertNull(onWatch.suggestion); assertNull(onWatch.carbsNeeded)
        assertNull(phone.state.suggestion); assertNull(phone.state.carbsNeeded)
        assertEquals(30 to 15, phone.state.currentSuggestion?.hundredths to phone.state.currentCarbs?.grams)
    }

    /** Connor, 2026-12-25: "I should still get the actions I can take" (#366). */
    @Test fun `a dismissed suggestion is on the Forecast page alone, and nothing else delivers it`() {
        reading()
        val phone = phone()
        val onNotification = dose!!
        phone.dismiss(phone.state.suggestion!!); phone.dismiss(phone.state.carbsNeeded!!)
        assertOnlyOnThePage(phone)
        press(onNotification, "Deliver"); drawn()
        assertNull("the watch", fromWatch(phone.state.currentSuggestion!!.id))
        assertNull("Now", asked { phone.deliver(phone.state.currentSuggestion!!) })
        assertTrue(bolusesSent.isEmpty())
        val first = phone.state.currentSuggestion!!
        later(5); reading()
        phone.refresh()
        phone.dismiss(phone.state.suggestion!!)
        assertOnlyOnThePage(phone)
        assertNull("replaced", asked { phone.deliver(first, alsoDismissed = true) })
        val second = phone.state.currentSuggestion!!
        later(10, 1)
        phone.refresh()
        assertNull("old", phone.state.currentSuggestion); assertNull(phone.state.currentCarbs)
        assertNull("old", asked { phone.deliver(second, alsoDismissed = true) })
        assertTrue(bolusesSent.isEmpty())
    }

    @Test fun `the Forecast page's Deliver sends a dismissed suggestion once, and leaves nothing to send again`() {
        reading()
        val phone = phone()
        phone.dismiss(phone.state.suggestion!!); phone.dismiss(phone.state.carbsNeeded!!)
        assertOnlyOnThePage(phone)
        val s = phone.state.currentSuggestion!!
        assertEquals(Outcome.SENT, asked { phone.deliver(s, alsoDismissed = true) }!!.outcome)
        assertNull("again", asked { phone.deliver(s, alsoDismissed = true) })
        assertEquals(300L, bolusesSent.single().totalVolume)
        assertNull(phone.state.currentSuggestion)
        assertEquals("delivered", kinds().last())
    }

    @Test fun `a dismissed suggestion takes every check before a bolus`() {
        reading()
        val phone = phone()
        phone.dismiss(phone.state.suggestion!!)
        drawn()
        val s = phone.state.currentSuggestion!!
        fun refused(why: String) = assertNull(why, asked { phone.deliver(s, alsoDismissed = true) })
        pump.connected = false; refused("the pump not connected"); pump.connected = true
        Prefs(app).setInsulinDeliveryActions(false); refused("delivery off"); Prefs(app).setInsulinDeliveryActions(true)
        roundRuns = true; refused("a tuning round"); roundRuns = false
        HarmonicSuggestions.preBolusChanged(app); drawn(); refused("a pre-bolus was sent")
        phone.refresh()
        assertNull(phone.state.currentSuggestion); assertNull(phone.state.currentCarbs)
        later(5); reading()
        phone.refresh()
        val next = phone.state.currentSuggestion!!
        HarmonicSuggestions.onPumpMessage(CurrentBolusStatusResponse(1, 201, 0, 1_000, 0, 0))
        assertNull("a bolus runs", asked { phone.deliver(next, alsoDismissed = true) })
        assertTrue(bolusesSent.isEmpty())
    }

    @Test fun `a dismissed suggestion that was not sent comes back dismissed`() {
        refuses = true
        reading()
        val phone = phone()
        phone.dismiss(phone.state.suggestion!!); phone.dismiss(phone.state.carbsNeeded!!)
        assertOnlyOnThePage(phone)
        val s = phone.state.currentSuggestion!!
        assertEquals(Outcome.NOT_SENT, asked { phone.deliver(s, alsoDismissed = true) }!!.outcome)
        assertNull("the panel says it", notSent)
        assertOnlyOnThePage(phone)
        assertEquals(s, phone.state.currentSuggestion)
        refuses = false
        assertEquals(Outcome.SENT, asked { phone.deliver(s, alsoDismissed = true) }!!.outcome)
        assertEquals(2, bolusesSent.size)
    }

    @Test fun `a switch turned off leaves the Forecast page nothing to act on`() {
        reading()
        val phone = phone()
        phone.dismiss(phone.state.suggestion!!); phone.dismiss(phone.state.carbsNeeded!!)
        assertOnlyOnThePage(phone)
        switches(false)
        drawn(); phone.refresh()
        assertNull(phone.state.currentSuggestion); assertNull(phone.state.currentCarbs)
    }

    /** Carbs logged on the page for one he dismissed: it is not there to log twice, and alerts for nothing. */
    @Test fun `carbs logged for a dismissed Carbs needed are not offered again`() {
        reading()
        val phone = phone()
        phone.dismiss(phone.state.carbsNeeded!!)
        drawn(); phone.refresh()
        assertEquals(15, phone.state.currentCarbs!!.grams)
        assertEquals(Outcome.LOGGED, asked { phone.logCarbs(15) }.outcome)
        assertNull(phone.state.currentCarbs); assertNull(carbs)
        later(5); reading(); phone.refresh()
        assertNull("still in the log", phone.state.currentCarbs); assertNull(carbs)
        eaten = emptyList()
        later(5); reading(); phone.refresh()
        assertEquals("taken out on Day", 15, phone.state.currentCarbs!!.grams)
        assertNull("dismissed by hand, it stays away", carbs); assertNull(phone.state.carbsNeeded)
    }

    /** Logged from Now, it was answered, not dismissed: the page does not ask him to log them again. */
    @Test fun `carbs logged from Now leave the Forecast page no Log`() {
        reading()
        val phone = phone()
        asked { phone.logCarbs(15) }
        assertNull(phone.state.carbsNeeded); assertNull(phone.state.currentCarbs)
        later(5); reading(); phone.refresh()
        assertNull(phone.state.currentCarbs)
    }

    /** Only a sent one counts: Day marks its bolus Suggested. */
    @Test fun `a refused one is kept as not sent, not as delivered`() {
        refuses = true
        reading()
        deliver(HarmonicSuggestions.shown!!)
        assertEquals(listOf("offered", "notSent"), kinds())
    }

    private fun lines() = SuggestionRecord.file(app).takeIf { it.exists() }?.readLines().orEmpty().map { JSONObject(it) }.filter { it.optString("what") != "carbs" }
    private fun kinds() = lines().map { it.getString("kind") }
    private fun text(n: Notification) = n.extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    @Test fun `the suggestion and Carbs needed say Lowest`() {
        reading()
        assertEquals(Suggestion(HarmonicSuggestions.shown!!.id, 30, lowest = 152, stillNeeded = 62), HarmonicSuggestions.shown)
        assertEquals("Lowest 152 · Still needed 0.62 U", text(dose!!))
        assertEquals("Lowest 61 · Low in 25 min", text(carbs!!))
    }

    @Test fun `Lowest under 40 reads under 40 in the notification`() {
        for ((figure, words) in listOf(40.0 to "40", 39.0 to "<40", 20.0 to "<40")) {
            lowest = figure
            reading()
            assertEquals("Lowest $words · Low in 25 min", text(carbs!!))
            later(5)
        }
    }

    @Test fun `an offer is kept with the forecast it came from`() {
        forecast = { ForecastAnswer.Amount(45, figures) }
        reading()
        val line = lines().single()
        assertEquals(45, line.getInt("hundredths"))
        assertEquals(listOf(151.6, 0.617, 0.4), listOf("lowest", "stillNeeded", "bolusInsulinActing").map(line::getDouble))
        assertEquals("[170,151.6]", line.getJSONArray("line").toString())
        assertEquals(listOf(200.0, 110.0, 40.0), listOf("bloodSugar", "target", "correctionFactor").map(line::getDouble))
        assertTrue("nothing of oref0's", listOf("bg", "iob", "cob", "eventualBg", "insulinReq", "reason").none(line::has))
    }

    @Test fun `an offer is kept with what an extended bolus was still to give`() {
        forecast = { ForecastAnswer.Amount(45, figures.copy(bolusInsulinActing = 1.6, toCome = 1.2)) }
        reading()
        assertEquals(listOf(1.6, 1.2), listOf("bolusInsulinActing", "extendedToCome").map(lines().single()::getDouble))
    }

    /** Those saved, once there are [count]: they are saved beside the rest. */
    private fun decisions(count: Int): List<Decision> {
        fun all() = buildList { assertEquals(0, DecisionRecord(HarmonicSuggestions.decisions(app)).read { add(it) }) }
        until("$count decisions saved") { all().size >= count }
        return all().also { assertEquals(count, it.size) }
    }

    @Test fun `each reading leaves one decision, offered or not`() {
        reading()
        later(5); units = 0.0; reading()
        later(5); activity = 2; units = 0.3; reading()
        look(); HarmonicSuggestions.standing(app) // between readings nothing is saved
        val (offered, small, exercise) = decisions(3)
        assertEquals(listOf(null, "TOO_SMALL", "EXERCISE"), listOf(offered, small, exercise).map { it.silence })
        assertEquals(lines().first().run { getString("run") to getString("id") }, offered.suggestion!!.run { run to id })
        assertNull(small.suggestion)
        assertEquals("Carbs needed at each", 3, listOf(offered, small, exercise).mapNotNull { it.carbsNeeded?.id }.toSet().size)
        assertEquals(now.toEpochMilli(), exercise.reading.toEpochMilli())
        assertEquals(Decision.Trigger.NEW_READING, exercise.trigger)
        assertEquals(2.345, exercise.moment!!.onBoard!!, 0.0)
        assertEquals(200.0, exercise.moment!!.inputs!!.glucose.single().mgdl, 0.0)
        assertTrue("under the app's commit", exercise.commit.isNotEmpty())
    }

    @Test fun `a decision says that the pump gave no On board, and what it last gave`() {
        reading()
        val before = now
        onBoard = null
        later(5)
        val worked = workedOut.get()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("given up on") { ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS); workedOut.get() > worked }
        val (heard, unheard) = decisions(2)
        assertEquals(2.345, heard.moment!!.onBoard!!, 0.0)
        assertNull(unheard.moment!!.onBoard)
        assertEquals(2.345 to before.toEpochMilli(), unheard.lastOnBoard!!.run { units to at.toEpochMilli() })
        assertEquals(now.toEpochMilli(), unheard.pumpAsked!!.toEpochMilli())
    }

    @Test fun `a decision tells a tuning round from the switch, and says what threw`() {
        roundRuns = true; reading()
        roundRuns = false; HarmonicSuggestions.settings(app).turnBoluses(false); later(5); reading()
        whileStoreRead = { error("made up") }
        later(5); feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        val all = decisions(3)
        assertEquals(listOf("TUNING_ROUND", "BOLUSES_OFF", "THREW"), all.map { it.silence })
        assertNull(all.last().moment)
        assertTrue(all.last().error!!.contains("made up"))
        assertEquals(now.toEpochMilli(), all.last().reading.toEpochMilli())
        whileStoreRead = {}; pump.connected = false
        later(5); feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        assertEquals("PUMP_NOT_CONNECTED" to null, decisions(4).last().run { silence to pumpAsked })
    }

    @Test fun `a rejected reading worked out again leaves a decision that says so`() {
        reading()
        val taken = now
        fetchRejection(701, pumpTime())
        val (first, again) = decisions(2)
        assertEquals(Decision.Trigger.NEW_READING to Decision.Trigger.READING_REJECTED, first.trigger to again.trigger)
        assertEquals(taken.toEpochMilli(), again.reading.toEpochMilli())
        assertEquals("READING_REJECTED", again.silence)
    }

    /** From the decision to the pump's own record of the bolus: the offer's id, the bolus's, then the pump's number for it. */
    @Test fun `an offer is followed from its decision to the pump's bolus`() {
        later(-5) // delivered at the real time, as the bolus layer has a clock of its own
        reading()
        press(dose!!, "Dismiss")
        until("dismissed") { "dismissed" in kinds() }
        later(5); reading()
        assertEquals(Outcome.SENT, deliver(HarmonicSuggestions.shown!!)!!.outcome)
        val (dismissed, delivered) = decisions(2)
        fun line(kind: String) = lines().single { it.getString("kind") == kind }
        assertEquals(dismissed.suggestion!!.id, line("dismissed").getString("id"))
        assertEquals(delivered.suggestion!!.id, line("delivered").getString("id"))
        assertEquals(bolusesSent.single().bolusID, requests.pumpBolusId(line("delivered").getString("bolusId")))
    }

    private fun carbLines(kind: String) = SuggestionRecord.file(app).readLines().map { JSONObject(it) }.filter { it.optString("what") == "carbs" && it.getString("kind") == kind }
    private fun JSONObject.entry() = if (has("answeredAt")) getLong("answeredAt") to getInt("answeredGrams") else null
    private fun logOnWatch(grams: Int) = asked { SuggestionsOnWatch(app) {}.logged(LoggedCarbs("k1", now.epochSecond, grams), null, null, inDiary = false) }

    @Test fun `carbs that answer Carbs needed are on its line, from the phone and the watch`() {
        for (log in listOf<(Int) -> Unit>({ asked { phone().logCarbs(it) } }, ::logOnWatch)) {
            SuggestionRecord.file(app).delete()
            HarmonicSuggestions.useForTesting(sources); switches(true); HarmonicSuggestions.start(app)
            later(5); reading()
            log(12)
            assertEquals(now.epochSecond * 1000 to 12, carbLines("dismissed").single().entry())
            assertEquals(emptyList<JSONObject>(), carbLines("answered"))

            HarmonicSuggestions.useForTesting(sources); HarmonicSuggestions.start(app)
            SuggestionRecord.file(app).delete()
            later(5); reading()
            press(carbs!!, "Dismiss")
            until("dismissed") { carbLines("dismissed").isNotEmpty() }
            log(13)
            assertNull("by hand", carbLines("dismissed").single().entry())
            assertEquals(now.epochSecond * 1000 to 13, carbLines("answered").single().entry())
            assertEquals(carbLines("dismissed").single().getString("id"), carbLines("answered").single().getString("id"))
        }
        assertEquals("Day and the parts of boluses pass over both", emptyList<Any>(), SuggestionRecord.delivered(app))
    }

    @Test fun `decisions that cannot be saved change nothing else`() {
        fun all(): List<Any?> {
            SuggestionRecord.file(app).delete()
            toPump.clear(); pumpAsked.set(0); feed.changes.value = null
            HarmonicSuggestions.useForTesting(sources); switches(true); HarmonicSuggestions.start(app)
            now = Instant.now() // as the bolus layer has a clock of its own
            reading()
            val texts = listOf(text(dose!!), text(carbs!!))
            press(carbs!!, "Dismiss")
            until("dismissed") { carbLines("dismissed").isNotEmpty() }
            assertEquals(Outcome.SENT, deliver(HarmonicSuggestions.shown!!)!!.outcome)
            until("the dose gone") { dose == null }
            until("answered") { requests.current()?.outcome != Outcome.SENDING }
            requests.onPumpMessage(noBolus())
            val lines = SuggestionRecord.file(app).readLines().map { l -> JSONObject(l).apply { listOf("t", "run", "id", "bolusId").forEach(::remove) }.toString() }
            return listOf(texts, lines, toPump.filter { it is BolusPermissionRequest || it is InitiateBolusRequest }.map { it.javaClass }, pumpAsked.get())
        }
        val folder = HarmonicSuggestions.decisions(app)
        val saved = all()
        decisions(1)
        assertTrue(folder.deleteRecursively() && folder.createNewFile())
        assertEquals(saved, all())
        assertTrue(folder.isFile)
    }

    /** Lines his phone kept while oref0 was in the app: Day still finds the suggestions the pump took among them, beside a new one. */
    @Test fun `lines kept while oref0 was in the app are still read`() {
        val old = """"bg":212,"iob":1.1,"cob":4,"eventualBg":180,"insulinReq":0.9,"reason":"made up""""
        listOf(
            """{"t":1000,"run":"r1","id":"a","kind":"offered","hundredths":30,$old}""",
            """{"t":2000,"run":"r1","id":"a","kind":"delivered","hundredths":30,$old,"from":"phone","outcome":"sent","bolusId":"b1"}""",
            """{"t":3000,"what":"carbs","run":"r2","id":"c","kind":"offered","grams":15,"lowInMinutes":25,"bg":90,"iob":1.1,"cob":0,"eventualBg":60,"reason":"made up"}""",
            """{"t":4000,"what":"panel","kind":"bolus","bolusId":"b2","firstOutcome":"sent","offered":670,"typed":null,"oref0":{"smbUnits":0.3,"reason":"made up","error":null,"predictions":{"iob":[200,190]},"log":[]}}""",
            """{"t":5000,"run":"r3","id":"d","kind":"delivered","hundredths":45,"lowest":151.6,"stillNeeded":0.617,"from":"notification","outcome":"sent","bolusId":"b3"}""",
        ).forEach { SuggestionRecord.append(app, JSONObject(it)) }
        assertEquals(listOf(2_000L to 30, 5_000L to 45), SuggestionRecord.delivered(app))
    }

    @Test fun `Carbs needed is kept with what it came from`() {
        reading()
        val line = SuggestionRecord.file(app).readLines().map { JSONObject(it) }.single { it.optString("what") == "carbs" }
        assertEquals(listOf(15, 25), listOf("grams", "lowInMinutes").map(line::getInt))
        assertEquals(
            listOf(60.5, 200.0, 12.0, 75.0, 40.0, 8.0),
            listOf("lowest", "bloodSugar", "carbsOnBoard", "lowThreshold", "correctionFactor", "carbRatio").map(line::getDouble),
        )
        assertEquals("[120,60.5]", line.getJSONArray("line").toString())
        assertTrue("nothing of oref0's", listOf("bg", "iob", "cob", "eventualBg", "reason").none(line::has))
    }

    /** Max on board is held against the pump's own figure, asked at this reading: one from before the ask is not known. */
    @Test fun `the pump's On board counts only when it answers at this reading`() {
        HarmonicSuggestions.onPumpMessage(ControlIQIOBResponse(0, 0, 0, 1_000, 1))
        later(5)
        onBoard = null
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("being worked out") {
            ShadowLooper.idleMainLooper(500, java.util.concurrent.TimeUnit.MILLISECONDS) // the wait for its answers
            workedOut.get() > 0
        }
        drawn()
        assertNull(handed)
        later(5)
        onBoard = 3_500
        reading()
        assertEquals(3.5, handed!!, 0.0)
    }

    @Test fun `a forecast that cannot be worked out leaves Carbs needed`() {
        forecast = { ForecastAnswer.NoAnswer(ForecastAnswer.Cause.FAILED, RuntimeException("made up")) }
        reading()
        assertNull(dose)
        assertNotNull(carbs)
        assertEquals(emptyList<String>(), kinds())
    }

    @Test fun `an On board that comes a second after the rest is waited for`() {
        onBoard = null
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        repeat(50) { Thread.sleep(10); ShadowLooper.idleMainLooper() }
        assertEquals("not without it", 0, workedOut.get())
        ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS)
        HarmonicSuggestions.onPumpMessage(ControlIQIOBResponse(0, 0, 0, 2_000, 1))
        until("being worked out") {
            ShadowLooper.idleMainLooper(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            workedOut.get() > 0
        }
        drawn()
        assertEquals(2.0, handed!!, 0.0)
    }

    /** Now's older figure would leave 2 U of room under a Max on board of 3 U; the pump's own now is over it. */
    @Test fun `Max on board holds against the pump's On board now, not an older one`() {
        var said: ForecastAnswer? = null
        rule = { inputs, onBoard ->
            val newest = inputs.glucose.single().time
            val history = (99 downTo 0).map { Glucose(newest - Duration.ofMinutes(5L * it), 200.0 + it % 7) }
            ForecastSuggestion.at(inputs.copy(glucose = history, settings = SuggestionLimits(3.0)), onBoard, carbsAsked = false).also { said = it }
        }
        onBoard = 1_000
        reading()
        assertTrue("$said", said is ForecastAnswer.Amount)
        later(5)
        onBoard = 3_500
        reading()
        assertEquals(ForecastAnswer.Stop.OVER_MAX_ON_BOARD, (said as ForecastAnswer.None).stop)
        assertNull(dose)
    }

    /** Whether carbs are needed is then not known: the old suggestion must not stay there to deliver, and no new one is offered. */
    @Test fun `a Carbs needed that throws ends what was shown and keeps a dismissal`() {
        reading()
        press(carbs!!, "Dismiss")
        until("Carbs needed gone") { carbs == null }
        val shown = HarmonicSuggestions.shown!!
        later(5)
        throws = true
        reading()
        assertBothGone()
        assertNull(deliver(shown))
        assertTrue(bolusesSent.isEmpty())
        later(5)
        throws = false
        reading()
        assertNotNull(dose)
        assertNull("dismissed", carbs)
    }

    /** With the app's own rules, on 100 readings: 30 g at 10 g to the unit is 3.00 U, over what the bolus rule still needs. */
    @Test fun `the compare step prices the carbs and adds what a reading still needs`() {
        history = straight(150.0, 250.0)
        onBoard = 0
        reading()
        val stillNeeded = ((HarmonicSuggestions.standing(app) as Standing.Answered).forecast as ForecastAnswer.Amount).figures.stillNeeded
        assertEquals(3.0 + stillNeeded, (compared(30) as Comparison.Answer).required, 1e-9)
    }

    /** The profile's target is 110 and its correction factor 34 (#376). */
    @Test fun `the compare step aims at the target it is given`() {
        history = straight(150.0, 250.0)
        onBoard = 0
        reading()
        val profiles = compared(30) as Comparison.Answer
        val higher = compared(30, target = 150) as Comparison.Answer
        assertEquals(40 / 34.0, profiles.required - higher.required, 1e-9)
        assertEquals(listOf(110.0, 150.0), listOf(profiles, higher).map { it.figures.target })
    }

    /** The pump is asked again when the step opens: its On board from the reading before is not used. */
    @Test fun `the compare step works from the pump's On board as it is now`() {
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("the reading worked out") { workedOut.get() > 0 }
        drawn()
        later(1)
        onBoard = 3_500
        assertTrue(compared(0) is Comparison.Answer)
        assertEquals(3.5, handed!!, 0.0)
        later(1)
        onBoard = null
        history = straight(150.0, 250.0)
        assertEquals(Comparison.NoAnswer(ForecastAnswer.Cause.VALUE_MISSING), compared(30))
    }

    /** [count] readings, level at [from] and then in a straight line to [to] over the last hour. */
    private fun straight(from: Double, to: Double, count: Int = 100) = { newest: Instant ->
        (count - 1 downTo 0).map { Glucose(newest - Duration.ofMinutes(5L * it), to + (from - to) * minOf(it, 12) / 12.0) }
    }

    /** The app's own rules, over made-up readings: a rise with little on board is offered a bolus, a fall asks for carbs in its place. */
    @Test fun `a reading that asks for carbs offers no bolus`() {
        history = straight(150.0, 250.0)
        onBoard = 0
        reading()
        assertNotNull(dose)
        assertNull(carbs)
        later(5)
        history = straight(150.0, 90.0)
        onBoard = 1_000
        reading()
        until("the dose gone") { dose == null }
        assertNull(HarmonicSuggestions.shown)
        val standing = HarmonicSuggestions.standing(app) as Standing.Answered
        val bolus = standing.forecast as ForecastAnswer.None
        assertEquals(ForecastAnswer.Stop.CARBS_ASKED, bolus.stop)
        assertEquals("Lowest ${bolus.figures!!.lowest.roundToInt()}", text(carbs!!).substringBefore(" ·"))
    }

    /** 20 g eaten and glucose level since: what is still to digest is worked out at each reading, whatever waits for a bolus. */
    @Test fun `carbs on board are worked out while a bolus runs and while a pre-bolus is pending`() {
        history = straight(150.0, 150.0)
        eaten = listOf(Carbs(now.minusSeconds(60), 20.0))
        fun next() {
            later(5)
            feed.changes.value = GlucoseReading(now.toEpochMilli(), 150, Trend.FLAT)
            until("carbs on board of this reading") { HarmonicSuggestions.carbsLeft?.reading == Instant.ofEpochMilli(now.toEpochMilli()) }
            assertTrue(HarmonicSuggestions.carbsLeft!!.grams in 1.0..20.0)
            drawn()
        }
        bolusStatus = CurrentBolusStatusResponse(1, 77, 1L, 4_000L, 1, 1)
        next()
        val ofReading = HarmonicSuggestions.carbsLeft
        assertEquals(Standing.BolusRunning, HarmonicSuggestions.standing(app))
        // Asking starts a look. Left running, it answers for the next reading, with the bolus still running (#248).
        until("the look's own carbs on board") { HarmonicSuggestions.carbsLeft !== ofReading }
        drawn()
        bolusStatus = noBolus()
        PreBolusRecord.start(app, "p1", now.toEpochMilli(), 308, 80, 88)
        try {
            next()
            assertTrue(HarmonicSuggestions.standing(app) is Standing.Answered)
        } finally {
            PreBolusRecord.file(app).delete()
        }
    }

    /** A pre-bolus down to 80 that was sent [minutesAgo], as the app writes it down; given its keeper. */
    private fun withPreBolus(minutesAgo: Long, belowTarget: Int = 88, act: (PreBoluses) -> Unit) {
        PreBolusRecord.start(app, "p1", now.minusSeconds(minutesAgo * 60).toEpochMilli(), 308, 80, belowTarget)
        try { act(HarmonicPreBolus.make(app) { now.toEpochMilli() }) } finally { PreBolusRecord.file(app).delete() }
    }
    private fun send(id: String, hundredths: Int, grams: Int) {
        runBlocking { requests.bolus(id, now.epochSecond, hundredths, grams) }
        requests.onPumpMessage(noBolus())
    }
    private fun target() = ((HarmonicSuggestions.standing(app) as Standing.Answered).forecast as ForecastAnswer.Amount).figures.target

    /** The app's own rules, down to the pre-bolus's target while it is pending, and to the profile's once its X has ended it (#399). */
    @Test fun `after a pre-bolus a suggestion aims at its target, and ends with it`() {
        history = straight(150.0, 250.0)
        onBoard = 0
        withPreBolus(minutesAgo = 10) { preBoluses ->
            reading()
            assertEquals(80.0, target(), 0.0)
            assertNotNull(dose); assertNotNull(HarmonicSuggestions.shown)
            assertEquals(80, onWatch.suggestion!!.target)
            preBoluses.end("p1")
            until("the dose gone") { dose == null && HarmonicSuggestions.current == null }
            later(5); reading()
            assertEquals(110.0, target(), 0.0)
            assertNotNull(dose)
            preBoluses.undo("p1")
            until("the usual one gone") { dose == null }
            later(5); reading()
            assertEquals(80.0, target(), 0.0)
        }
    }

    @Test fun `a Finish brings the usual target back`() {
        history = straight(150.0, 250.0)
        onBoard = 0
        withPreBolus(minutesAgo = 10) { preBoluses ->
            reading()
            assertEquals(80.0, target(), 0.0)
            preBoluses.sending("b9", PreBoluses.Sending.Finish(500, "p1", carbs = 40, preBolusLine = 88))
            preBoluses.answered("b9", Answer("b9", Outcome.SENT))
            later(5); reading()
            assertEquals(110.0, target(), 0.0)
        }
    }

    /** The pump took the Finish, but its answer was lost and he never checked it: the pre-bolus is still written down as pending. */
    @Test fun `a Finish never written down brings the usual target back, one with no carbs too`() {
        history = straight(150.0, 250.0)
        onBoard = 0
        withPreBolus(minutesAgo = 10) {
            send("p1", 308, 0)
            send("m1", 200, 0)
            assertNotNull(PreBolusRecord.pending(app, now.toEpochMilli()))
            later(5); reading()
            assertEquals(110.0, target(), 0.0)
        }
    }

    /** Neither is its Finish: a suggestion he delivered, and a bolus the pump refused. */
    @Test fun `a delivered suggestion and a bolus not sent leave the pre-bolus's target`() {
        history = straight(150.0, 250.0)
        onBoard = 0
        withPreBolus(minutesAgo = 10) {
            send("p1", 308, 0)
            reading()
            press(dose!!, "Deliver")
            until("written down") { lines().any { it.optString("kind") == "delivered" } }
            requests.onPumpMessage(noBolus())
            refuses = true
            send("m1", 200, 40)
            later(5); reading()
            assertEquals(80.0, target(), 0.0)
        }
    }

    /** Delivers what this reading suggests, and gives what of it is past the insulin needed to reach the usual 110, in hundredths. */
    private fun deliverSuggested(): Int {
        val before = lines().count { it.optString("kind") == "delivered" }
        press(dose!!, "Deliver")
        until("written down") { lines().count { it.optString("kind") == "delivered" } > before }
        requests.onPumpMessage(noBolus())
        val line = lines().last { it.optString("kind") == "delivered" }
        val needed = (line.getDouble("lowest") - 110) / line.getDouble("correctionFactor") - line.getDouble("bolusInsulinActing")
        return kotlin.math.floor(maxOf(0.0, line.getInt("hundredths") - maxOf(0.0, needed) * 100) + 1e-6).toInt()
    }
    private fun PreBoluses.toTakeOff() = waiting()!!.suggestedBelow

    /** #399. Two of them delivered, one dismissed and one the pump refused: seconds apart, as the pump is sent nothing dated ahead of the phone's clock. */
    @Test fun `a Finish has what the delivered suggestions put below the usual target`() {
        history = straight(100.0, 112.0)
        onBoard = 0
        withPreBolus(minutesAgo = 5) { preBoluses ->
            reading()
            assertEquals("nothing delivered yet", 0, preBoluses.toTakeOff())
            val first = deliverSuggested()
            assertTrue("$first", first > 0)
            assertEquals(first, preBoluses.toTakeOff())

            val delivered = toPump.count { it is InitiateBolusRequest }
            val quote = Quote(carbs = 45, bloodSugar = 110, hundredths = 450, forCarbs = 450, forBloodSugar = 0, onBoard = 0, carbRatio = 10_000, target = 110, correctionFactor = 34)
            val before = CoroutineScope(Dispatchers.Main).async { phone().finish(PreBolus("p1", 0, 308, 80, 88), 362, 45, 88, Compared(quote, 362, null, null, correction = true)) }
            until("answered") { before.isCompleted }
            assertEquals("a Finish worked out before it", Outcome.NOT_SENT, runBlocking { before.await() }.outcome)
            assertEquals(delivered, toPump.count { it is InitiateBolusRequest })

            later(0, 3); reading()
            refuses = true
            press(dose!!, "Deliver")
            until("Not sent said") { notSent != null }
            assertEquals("not sent", first, preBoluses.toTakeOff())
            refuses = false

            later(0, 3); reading()
            val second = deliverSuggested()
            assertTrue("$second", second > 0)
            assertEquals(first + second, preBoluses.toTakeOff())

            later(0, 3); reading()
            press(dose!!, "Dismiss")
            until("dismissed") { dose == null }
            assertEquals("dismissed", first + second, preBoluses.toTakeOff())

            // The 30 minutes run out, and the app starts again: a Finish opened before that still asks.
            later(30)
            val after = HarmonicPreBolus.make(app) { now.toEpochMilli() }
            assertNull(after.waiting())
            assertEquals(first + second, after.find("p1")!!.suggestedBelow)
            assertEquals(first + second, phone().suggested(PreBolus("p1", 0, 308, 80, 88)).values.sumOf { it.belowTarget })
        }
    }

    /** Pre-bolus, a suggestion delivered and Finish, for one given at or over the usual 110 (0.88 U below it), at 100 and at 80. */
    @Test fun `a meal's Finish is less by the pre-bolus's part and the suggestion's`() {
        for (belowTarget in listOf(88, 58, 0)) {
            history = straight(100.0, 112.0)
            onBoard = 0
            withPreBolus(minutesAgo = 5, belowTarget) { preBoluses ->
                later(0, 2); reading()
                val suggested = deliverSuggested()
                assertTrue("$suggested", suggested > 0)
                val meal = Quote(carbs = 45, bloodSugar = 110, hundredths = 450, forCarbs = 450, forBloodSugar = 0, onBoard = 0, carbRatio = 10_000, target = 110, correctionFactor = 34)
                val p = preBoluses.waiting()!!
                val lines = listOf(PreBoluses.line(meal, p, 340), PreBoluses.suggestedLine(meal, p, 340))
                assertEquals(listOf(belowTarget, suggested), lines)
                assertEquals(450 - belowTarget - suggested, PreBoluses.finishDose(meal, lines.sum()))
            }
        }
    }

    /** It may never have reached the pump. A pre-bolus waits only once the pump has it, too. */
    @Test fun `a suggestion the pump has not confirmed is not taken off until it is`() {
        history = straight(100.0, 112.0)
        onBoard = 0
        withPreBolus(minutesAgo = 5) { preBoluses ->
            reading()
            val whole = ((HarmonicSuggestions.standing(app) as Standing.Answered).forecast as ForecastAnswer.Amount).run { figures.belowUsualTarget(hundredths) }
            assertTrue("$whole", whole > 0)
            loses = true
            press(dose!!, "Deliver")
            until("written down") { lines().any { it.optString("kind") == "delivered" } }
            assertEquals("noAnswer", lines().single { it.optString("kind") == "delivered" }.getString("outcome"))
            assertEquals(0, preBoluses.toTakeOff())
            loses = false
            pump.connected = true
            requests.onPumpMessage(LastBolusStatusV2Response(1, 200, pumpTime() + 5, 400, 3, 0, 0, 0, 400))
            assertEquals("the pump says it had it", whole, preBoluses.toTakeOff())
            preBoluses.end("p1")
            preBoluses.undo("p1")
            assertEquals("and X and Undo keep it", whole, preBoluses.toTakeOff())
        }
    }

    @Test fun `of a size he set on the watch, what goes below target is taken off`() {
        history = straight(100.0, 112.0)
        onBoard = 0
        withPreBolus(minutesAgo = 5) { preBoluses ->
            reading()
            val f = ((HarmonicSuggestions.standing(app) as Standing.Answered).forecast as ForecastAnswer.Amount)
            assertEquals(Outcome.SENT, fromWatch(onWatch.suggestion!!.id, 60)!!.outcome)
            assertEquals(f.figures.belowUsualTarget(f.hundredths) + 60 - f.hundredths, preBoluses.toTakeOff())
            assertEquals("of the size worked out, for its food and correction parts", f.figures.belowUsualTarget(f.hundredths), lines().single { it.optString("kind") == "delivered" }.getInt("belowTarget"))
        }
    }

    /** The pump's own word of 0.10 U in, of 0.40 U: the 0.30 U that never went in is not taken off. */
    @Test fun `what the pump did not deliver of a suggestion is not taken off`() {
        history = straight(100.0, 112.0)
        onBoard = 0
        withPreBolus(minutesAgo = 5) { preBoluses ->
            reading()
            press(dose!!, "Deliver")
            until("written down") { lines().any { it.optString("kind") == "delivered" } }
            val line = lines().single { it.optString("kind") == "delivered" }
            assertEquals(40, line.getInt("hundredths"))
            val whole = preBoluses.toTakeOff()
            assertTrue("$whole", whole in 31..39)
            last = LastBolusStatusV2Response(1, 200, pumpTime() + 5, 100, 3, 0, 0, 0, 400)
            runBlocking { requests.check("c1", now.epochSecond, line.getString("bolusId")) }
            assertEquals(whole - 30, preBoluses.toTakeOff())
        }
    }

    /** Some of it can have gone in: nothing is known to take off, but a Finish from before it is out of date. */
    @Test fun `a suggestion canceled with no word of how much went in is still one since`() {
        history = straight(100.0, 112.0)
        onBoard = 0
        withPreBolus(minutesAgo = 5) { preBoluses ->
            reading()
            press(dose!!, "Deliver")
            until("written down") { lines().any { it.optString("kind") == "delivered" } }
            val id = lines().single { it.optString("kind") == "delivered" }.getString("bolusId")
            pump.connected = false
            assertEquals(Outcome.CANCEL_NO_ANSWER, runBlocking { requests.cancel("x1", now.epochSecond, id) }.outcome)
            assertEquals(setOf(id), preBoluses.waiting()!!.suggested.keys)
            assertEquals(0, preBoluses.toTakeOff())
            pump.connected = true
            last = LastBolusStatusV2Response(1, 200, pumpTime() + 5, 0, 3, 0, 0, 0, 400)
            runBlocking { requests.check("c1", now.epochSecond, id) }
            assertEquals("the pump says nothing went in", emptySet<String>(), preBoluses.waiting()!!.suggested.keys)
        }
    }

    @Test fun `a Finish is not sent while the pre-bolus's record cannot be read`() {
        val unreadable = object : PreBolusBook {
            override fun waiting(nowMs: Long) = null
            override fun find(id: String) = error("the record cannot be read")
            override fun started(id: String, t: Long, hundredths: Int, target: Int, belowTarget: Int) {}
            override fun finished(preBolusId: String, t: Long, hundredths: Int, carbs: Int, preBolusLine: Int) {}
            override fun ended(id: String, t: Long) {}
            override fun undone(id: String, t: Long) {}
        }
        val phone = ControlX2Now(app, MutableLiveData(), quotes = { _, _ -> null }, feed = feed, requests = { requests }, clockMs = { now.toEpochMilli() }, preBoluses = PreBoluses(unreadable, target = { 80 }))
        val quote = Quote(carbs = 45, bloodSugar = 110, hundredths = 450, forCarbs = 450, forBloodSugar = 0, onBoard = 0, carbRatio = 10_000, target = 110, correctionFactor = 34)
        val finish = CoroutineScope(Dispatchers.Main).async { phone.finish(PreBolus("p1", 0, 308, 80, 88), 362, 45, 88, Compared(quote, 362, null, null, correction = true)) }
        until("answered") { finish.isCompleted }
        assertEquals(Outcome.NOT_SENT, runBlocking { finish.await() }.outcome)
        assertEquals(0, toPump.count { it is InitiateBolusRequest })
    }

    /** 0.30 U of 0.40 U went in, which the pump says only as a Finish worked out without it is about to be sent. */
    @Test fun `a Finish worked out before the pump said how much of a canceled suggestion went in is not sent`() {
        history = straight(100.0, 112.0)
        onBoard = 0
        withPreBolus(minutesAgo = 5) { preBoluses ->
            reading()
            press(dose!!, "Deliver")
            until("written down") { lines().any { it.optString("kind") == "delivered" } }
            val line = lines().single { it.optString("kind") == "delivered" }
            lags = true
            val canceled = runBlocking { requests.cancel("x1", now.epochSecond, line.getString("bolusId")) }
            lags = false
            assertEquals(Outcome.CANCELED to null, canceled.outcome to canceled.deliveredMilliunits)
            val then = preBoluses.waiting()!!
            assertEquals(0, then.suggestedBelow)
            last = LastBolusStatusV2Response(1, 200, pumpTime() + 5, 300, 3, 0, 0, 0, 400)
            val sent = toPump.count { it is InitiateBolusRequest }

            val quote = Quote(carbs = 45, bloodSugar = 110, hundredths = 450, forCarbs = 450, forBloodSugar = 0, onBoard = 0, carbRatio = 10_000, target = 110, correctionFactor = 34)
            val finish = CoroutineScope(Dispatchers.Main).async { phone().finish(PreBolus("p1", then.sentMs, 308, 80, 88, then.suggested), 362, 45, 88, Compared(quote, 362, null, null, correction = true)) }
            until("answered") { finish.isCompleted }

            assertEquals(Outcome.NOT_SENT, runBlocking { finish.await() }.outcome)
            assertEquals(sent, toPump.count { it is InitiateBolusRequest })
            assertEquals("and the next one takes it off", line.getInt("belowTarget") - 10, preBoluses.toTakeOff())
        }
    }

    @Test fun `a suggestion delivered after the lower target ended is not taken off`() {
        history = straight(150.0, 250.0)
        onBoard = 0
        withPreBolus(minutesAgo = 10) { preBoluses ->
            send("p1", 308, 0)
            reading()
            preBoluses.end("p1")
            until("the dose gone") { dose == null && HarmonicSuggestions.current == null }
            later(0, 3); reading()
            assertEquals(110.0, target(), 0.0)
            deliverSuggested()
            preBoluses.undo("p1")
            assertEquals(0, preBoluses.toTakeOff())
        }
    }

    @Test fun `30 minutes after the pre-bolus its suggestion is not sent, and goes`() {
        history = straight(150.0, 250.0)
        onBoard = 0
        withPreBolus(minutesAgo = 25) {
            reading()
            val phone = phone()
            val s = phone.state.suggestion!!
            later(5)
            assertNull(HarmonicSuggestions.shown); assertNull(onWatch.suggestion)
            assertNull(asked { phone.deliver(s) })
            assertTrue(bolusesSent.isEmpty())
            phone.refresh()
            until("the dose gone, and the answer") { dose == null && (HarmonicSuggestions.standing(app) as? Standing.Answered)?.until == null }
        }
    }

    /** As with Exercise that starts then: the one worked out with the pre-bolus does not outlast its X. */
    @Test fun `the X while a reading is worked out leaves no suggestion down to the pre-bolus's target`() {
        history = straight(150.0, 250.0)
        onBoard = 0
        withPreBolus(minutesAgo = 10) { preBoluses ->
            whileStoreRead = {
                whileStoreRead = {}
                preBoluses.end("p1")
                Thread.sleep(300) // what it ends is ended before the reading is settled
            }
            reading()
            assertEquals(110.0, target(), 0.0)
        }
    }

    @Test fun `carbs asked for while a pre-bolus is pending have no notification`() {
        withPreBolus(minutesAgo = 10) {
            reading()
            assertNull(carbs); assertNull(HarmonicSuggestions.shownCarbs); assertNull(HarmonicSuggestions.currentCarbs)
            it.end("p1")
            later(5); reading()
            assertNotNull(carbs)
        }
    }

    private fun log(grams: Double) {
        eaten = eaten + Carbs(now, grams)
        carbWrites.value++
    }

    @Test fun `logged carbs are on board at once, without a reading, and leave the forecast as it was`() {
        history = straight(150.0, 150.0)
        reading()
        val reading = now
        assertEquals(0.0, HarmonicSuggestions.carbsLeft!!.grams, 0.0)
        val stood = HarmonicSuggestions.standing(app)
        val asked = pumpAsked.get()
        val answers = workedOut.get()
        now = now.plusSeconds(60)
        pump.connected = false // Carbs can be logged then too.
        log(12.0)
        until("the logged carbs on board") { HarmonicSuggestions.carbsLeft == CarbsLeft(12.0, Instant.ofEpochMilli(reading.toEpochMilli())) }
        log(5.0)
        until("both on board") { HarmonicSuggestions.carbsLeft?.grams == 17.0 }
        // The first corrected on Day, then taken out of the log.
        eaten = listOf(eaten[0].copy(grams = 2.0), eaten[1])
        carbWrites.value++
        until("what it was corrected to on board") { HarmonicSuggestions.carbsLeft?.grams == 7.0 }
        eaten = eaten.drop(1)
        carbWrites.value++
        until("only the other on board") { HarmonicSuggestions.carbsLeft?.grams == 5.0 }
        assertSame(stood, HarmonicSuggestions.standing(app))
        assertEquals("the pump is not asked", asked, pumpAsked.get())
        assertEquals("nothing else is worked out", answers, workedOut.get())
    }

    @Test fun `logged carbs that could not be looked at do not stop the next`() {
        history = straight(150.0, 150.0)
        reading()
        val looked = AtomicInteger()
        whileStoreRead = { looked.incrementAndGet(); error("made up") }
        log(12.0)
        until("looked at") { looked.get() > 0 }
        drawn()
        assertEquals(0.0, HarmonicSuggestions.carbsLeft!!.grams, 0.0)
        whileStoreRead = {}
        log(5.0)
        until("both on board") { HarmonicSuggestions.carbsLeft?.grams == 17.0 }
    }

    @Test fun `carbs logged after a reading has read the store are on board after it`() {
        history = straight(150.0, 150.0)
        reading()
        later(5)
        val storeRead = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        val reads = AtomicInteger()
        whileStoreRead = { if (reads.incrementAndGet() == 1) { storeRead.countDown(); check(goOn.await(10, TimeUnit.SECONDS)) } }
        val before = workedOut.get()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 150, Trend.FLAT)
        until("the store read without the carbs") { storeRead.count == 0L }
        log(12.0)
        until("on board at once") { HarmonicSuggestions.carbsLeft?.grams == 12.0 }
        goOn.countDown()
        until("the reading worked out") { workedOut.get() > before }
        drawn()
        until("still on board") { HarmonicSuggestions.carbsLeft == CarbsLeft(12.0, Instant.ofEpochMilli(now.toEpochMilli())) }
    }

    /** A meal of 45 g and 4.50 U ended half a minute ago, and the phone has not fetched its record. */
    private fun mealJustEnded() {
        history = straight(150.0, 150.0)
        recorded = false
        last = LastBolusStatusV2Response(1, 77, pumpTime() - 30, 4_500, 3, 0, 0, 0, 4_500)
    }

    /** What the store and the pump's log give once the record is fetched. */
    private fun mealFetched() {
        eaten = listOf(Carbs(now.minusSeconds(30), 45.0, CarbSource.WITH_BOLUS))
        recordedCarbs = 45.0
        recorded = true
    }

    @Test fun `a bolus that just ended is counted with its carbs, its record asked for first`() {
        mealJustEnded()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 150, Trend.FLAT)
        until("the pump asked for its history") { historyAsked.get() == 1 }
        repeat(20) { Thread.sleep(5); ShadowLooper.idleMainLooper() }
        assertEquals("not without the carbs", 0, workedOut.get())
        recordedCarbs = null
        recorded = true
        ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS)
        repeat(20) { Thread.sleep(5); ShadowLooper.idleMainLooper() }
        assertEquals("nor with the bolus's record alone", 0, workedOut.get())
        mealFetched()
        until("worked out") { ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS); workedOut.get() > 0 }
        drawn()
        assertEquals(listOf(4.5), counted.map { it.units })
        assertEquals(listOf(45.0), countedCarbs.map { it.grams })
        assertEquals(45.0, HarmonicSuggestions.carbsLeft!!.grams, 0.5)
        assertNull("nothing goes low", carbs)
        later(5); reading()
        assertEquals("not asked for again", 1, historyAsked.get())
        assertTrue(toPump.none { it is InitiateBolusRequest })
    }

    @Test fun `the compare step asks for the record of a bolus that just ended`() {
        reading()
        mealJustEnded()
        val asked = CoroutineScope(Dispatchers.Default).async { HarmonicSuggestions.compare(app, 18, 110) }
        until("the pump asked for its history") { historyAsked.get() == 1 }
        mealFetched()
        until("compared") { ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS); asked.isCompleted }
        assertEquals(45.0, (runBlocking { asked.await() } as Comparison.Answer).carbsOnBoard!!, 0.5)
    }

    @Test fun `carbs of a bolus whose record comes late are on board once it is fetched, without a reading`() {
        mealJustEnded()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 150, Trend.FLAT)
        until("worked out without it") { ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS); workedOut.get() > 0 }
        drawn()
        assertEquals("its insulin counts", listOf(4.5), counted.map { it.units })
        assertEquals(0.0, HarmonicSuggestions.carbsLeft!!.grams, 0.0)
        val answers = workedOut.get()
        mealFetched()
        HarmonicSuggestions.historyStored()
        until("on board") { HarmonicSuggestions.carbsLeft!!.grams > 44 }
        assertEquals("its insulin, still counted once", 4.5, HarmonicSuggestions.insulinLeft!!.bolus, 0.01)
        assertEquals("the forecast waits for the next reading", answers, workedOut.get())
    }

    /** Its history is fetched as at any time: asking at each reading would hold each one up. */
    @Test fun `a bolus from a while ago that has no record holds up no reading`() {
        reading()
        mealJustEnded()
        later(15); reading()
        assertEquals(0, historyAsked.get())
        assertEquals(listOf(4.5), counted.map { it.units })
    }

    @Test fun `a forecast that is not warmed up asks for no carbs`() {
        history = straight(150.0, 90.0, count = 90)
        onBoard = 1_000
        reading()
        assertBothGone()
        assertEquals(CarbsAnswer.NoAnswer(ForecastAnswer.Cause.NOT_WARMED_UP), (HarmonicSuggestions.standing(app) as Standing.Answered).carbs)
    }

    /** Fetches a made-up pump's one new record: that it rejected the reading its sensor took at [sensor] on its clock. */
    private fun fetchRejection(seq: Long, sensor: Long, afterwards: suspend () -> Unit = {}) = runBlocking(Dispatchers.IO) {
        val sid = Prefs(app).currentPumpSid()
        val record = ByteBuffer.allocate(26).order(ByteOrder.LITTLE_ENDIAN).putShort(428).putInt(pumpTime().toInt()).putInt(seq.toInt())
            .putShort(16, 200).putInt(18, sensor.toInt()).array()
        lateinit var fetcher: HistoryLogFetcher
        fetcher = HistoryLogFetcher(
            historyLogRepo = HistoryLogRepo(HistoryLogDatabase.getDatabase(app).historyLogDao()),
            pumpSid = sid,
            commandSender = { _, _ ->
                fetcher.onStreamResponse(HistoryLogParser.parse(record))
                afterwards()
            },
            requestDelayMs = 0,
            pollIntervalMs = 1,
        )
        val scope = CoroutineScope(Dispatchers.Default + Job())
        fetcher.onStatusResponse(HistoryLogStatusResponse(1, seq, seq), scope)
        scope.coroutineContext[Job]!!.children.forEach { it.join() }
    }

    /** Issue #177: the rejection reaches the phone after the suggestion, which ends without a newer reading. */
    @Test fun `a fetch that brings the pump's rejection of its reading ends the suggestion`() {
        reading()
        val run = lines().single().getString("run")
        val answers = workedOut.get()
        fetchRejection(1, pumpTime() - 300)
        drawn()
        assertNotNull("the reading before it", dose)
        assertEquals(answers, workedOut.get())
        fetchRejection(2, pumpTime())
        until("the suggestion gone") { dose == null }
        until("worked out again") { workedOut.get() == answers + 1 }
        drawn()
        assertNull(HarmonicSuggestions.shown)
        assertNotNull("Carbs needed stays", carbs)
        assertEquals(listOf("offered", "readRejected", "lapsed"), kinds())
        assertEquals(setOf(run), lines().map { it.getString("run") }.toSet())
    }

    /** The pump had allowed the bolus, which took the answer away: refused, both are back, and the rejection still ends them. */
    @Test fun `the pump's rejection of its reading ends a suggestion that came back Not sent`() {
        refuses = true
        reading()
        press(dose!!, "Deliver")
        until("Not sent said") { notSent != null }
        assertNotNull("his to deliver again", HarmonicSuggestions.shown)
        assertTrue("the answer behind it", HarmonicSuggestions.standing(app) is Standing.Answered)
        fetchRejection(1, pumpTime())
        until("the suggestion gone") { dose == null && HarmonicSuggestions.shown == null }
        assertEquals(listOf("offered", "notSent", "readRejected", "lapsed"), kinds())
    }

    @Test fun `a rejection fetched while the pump had the bolus ends a suggestion that came back Not sent`() {
        refuses = true
        val rejected = pumpTime()
        whileRefusing = {
            fetchRejection(1, rejected)
            // What the fetch set off has run on the main thread, before the pump's answer is known.
            CountDownLatch(1).let { ran -> Handler(Looper.getMainLooper()).post { ran.countDown() }; check(ran.await(5, TimeUnit.SECONDS)) }
        }
        reading()
        val shown = HarmonicSuggestions.shown!!
        later(0, 1) // the first look's On board is too old for the second
        onBoard = null // the pump keeps the second look waiting
        assertEquals(Outcome.NOT_SENT, deliver(shown)!!.outcome)
        assertNull("never back", HarmonicSuggestions.shown)
        assertNull(dose)
        assertNull(deliver(shown))
        until("the pump asked again") { pumpAsked.get() == 2 }
        assertEquals("still waiting", 1, workedOut.get())
        ShadowLooper.idleMainLooper(5, TimeUnit.SECONDS)
        until("the new answer") { (HarmonicSuggestions.standing(app) as Standing.Answered).rejected }
        assertEquals(listOf("offered", "notSent", "readRejected", "lapsed"), kinds())
        assertEquals(1, bolusesSent.size)
    }

    /** Working the reading out again asks the pump first, for up to five seconds, and may fail: the suggestion is gone before that. */
    @Test fun `a rejected reading's suggestion cannot be delivered while the pump is asked again`() {
        reading()
        val shown = HarmonicSuggestions.shown!!
        val answers = workedOut.get()
        val rejected = pumpTime()
        later(0, 1) // the On board it was worked out with is too old for the second look
        onBoard = null // the pump is slow to answer
        fetchRejection(1, rejected)
        until("the suggestion ended") { "lapsed" in kinds() }
        assertEquals("still waiting for the pump", answers, workedOut.get())
        assertNull(deliver(shown))
        assertEquals(0, bolusesSent.size)
        HarmonicSuggestions.onPumpMessage(ControlIQIOBResponse(0, 0, 0, 2_000, 1))
        until("being worked out") {
            ShadowLooper.idleMainLooper(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            workedOut.get() > answers
        }
        drawn()
        assertEquals(listOf("offered", "readRejected", "lapsed"), kinds())
    }

    @Test fun `a rejected reading's suggestion is gone while the next reading is worked out`() {
        reading()
        val shown = HarmonicSuggestions.shown!!
        val rejected = pumpTime()
        later(0, 30)
        onBoard = null // the pump keeps the next reading waiting
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("the pump asked again") { pumpAsked.get() == 2 }
        fetchRejection(1, rejected)
        until("the suggestion gone") { dose == null && HarmonicSuggestions.shown == null }
        assertNull(deliver(shown))
        assertEquals("still waiting", 1, workedOut.get())
        assertTrue(bolusesSent.isEmpty())
    }

    @Test fun `a rejected reading's suggestion is gone though it cannot be worked out again`() {
        reading()
        val shown = HarmonicSuggestions.shown!!
        whilePumpAsked = { error("made up") }
        fetchRejection(1, pumpTime())
        until("the pump asked") { pumpAsked.get() == 2 }
        drawn()
        assertNull(HarmonicSuggestions.shown)
        assertNull(dose)
        assertNull(deliver(shown))
        assertTrue(bolusesSent.isEmpty())
    }

    /** With both switches off there is no suggestion to end: the answer behind the row is still worked out again, once. */
    @Test fun `a fetch that brings the pump's rejection works the row's answer out again`() {
        switches(false)
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("the row's answer") { HarmonicSuggestions.standing(app) is Standing.Answered }
        assertBothGone()
        assertEquals(ForecastAnswer.Amount(30, figures), (HarmonicSuggestions.standing(app) as Standing.Answered).forecast)
        fetchRejection(1, pumpTime())
        until("worked out again") { (HarmonicSuggestions.standing(app) as Standing.Answered).forecast is ForecastAnswer.None }
        val answers = workedOut.get()
        fetchRejection(2, pumpTime())
        drawn()
        assertEquals("not at every fetch", answers, workedOut.get())
        assertBothGone()
        assertEquals(emptyList<String>(), kinds())
    }

    /** #214: history that reached the phone during a bolus moves the chart's Lowest, so it moves the card's too. */
    @Test fun `after a bolus Carbs needed is worked out again with the chart`() {
        reading()
        later(1)
        HarmonicSuggestions.onPumpMessage(InitiateBolusResponse(0, 150, 0))
        lowest = 63.0
        grams = 2
        until("worked out again") { HarmonicSuggestions.standing(app) is Standing.Answered }
        until("the card") { HarmonicSuggestions.shownCarbs?.grams == 2 }
        val stands = (HarmonicSuggestions.standing(app) as Standing.Answered).carbs as CarbsAnswer.Needed
        assertEquals(stands.lowest.roundToInt(), HarmonicSuggestions.shownCarbs!!.lowest)
        assertEquals("Lowest 63 · Low in 25 min", text(carbs!!))
        assertFalse(alerts(carbs!!))
    }

    @Test fun `with nothing standing the row is worked out for itself alone, at most every 30 seconds`() {
        feed.changes.value = null
        HarmonicSuggestions.stop()
        HarmonicSuggestions.start(app)
        reading()
        pump.connected = false
        look()
        assertBothGone()
        pump.connected = true
        val before = workedOut.get()
        until("the row's answer") { HarmonicSuggestions.standing(app) is Standing.Answered }
        assertEquals(before + 1, workedOut.get())
        assertBothGone()
        HarmonicSuggestions.onPumpMessage(InitiateBolusResponse(0, 150, 0))
        repeat(5) { HarmonicSuggestions.standing(app); Thread.sleep(20); ShadowLooper.idleMainLooper() }
        assertEquals("not again so soon", before + 1, workedOut.get())
        later(0, 30)
        until("the row's next answer") { HarmonicSuggestions.standing(app) is Standing.Answered }
        assertEquals(before + 2, workedOut.get())
        assertBothGone()
    }

    @Test fun `the row is never worked out beside a reading`() {
        hold = CompletableDeferred()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("being worked out") { workedOut.get() == 1 }
        later(0, 31)
        repeat(5) { HarmonicSuggestions.standing(app); ShadowLooper.idleMainLooper() }
        hold!!.complete(Unit)
        until("the dose shown") { dose != null }
        assertEquals(1, workedOut.get())
        assertEquals("nor the pump", 1, pumpAsked.get())
    }

    /** The phone's storage fills up just after the rejection is kept (#179): the fetch ends early, and the rejection still counts. */
    @Test fun `a rejection counts though the fetch could not store the rest`() {
        reading()
        val answers = workedOut.get()
        fetchRejection(1, pumpTime()) { runCatching { HistoryFile.writing { throw SQLiteFullException("made up") } } }
        until("the suggestion gone") { dose == null }
        until("worked out again") { workedOut.get() == answers + 1 }
        drawn()
        assertNull(HarmonicSuggestions.shown)
    }

    // Basal missed while the pump was stopped (#378), from the pump's records as the phone keeps them.

    /** The connected pump's records: basal every five minutes for five hours, but for a stop he made from [from] to 3 minutes ago. The phone lacks the last [unfetched]. */
    private fun stoppedByHim(from: Long = 48, unfetched: Int = 0) {
        history = { newest -> (99L downTo 0L).map { Glucose(newest - Duration.ofMinutes(it * 5), 125.0 + it % 2) } }
        onBoard = 0
        // The phone has asked the pump its time all along.
        val at = now
        for (ago in 330L downTo 0L step 10) (at - Duration.ofMinutes(ago)).let { HarmonicData.pumpClockRead(app, 900_000_000L + Duration.between(FIRST, it).seconds, it) }
        val events = (301L downTo 1L step 5).filter { it > from || it < 3 }.map { it to 279 } + (from to 11) + (3L to 12)
        records = events.sortedByDescending { it.first }.mapIndexed { i, (ago, type) ->
            val seq = SEQ.addAndGet(1)
            val pumpTime = pumpTime() - ago * 60
            HistoryLogItem(seq, Prefs(app).currentPumpSid(), type, ByteBuffer.allocate(26).order(ByteOrder.LITTLE_ENDIAN).putShort(type.toShort()).putInt(pumpTime.toInt()).putInt(seq.toInt()).array(), pumpTime, LocalDateTime.now(), LocalDateTime.now())
        }
        newestRecord = records.last().seqId
        fetch(records.dropLast(unfetched))
    }
    private var records = emptyList<HistoryLogItem>()
    private fun fetch(items: List<HistoryLogItem>) = runBlocking(Dispatchers.IO) { items.forEach { HistoryLogDatabase.getDatabase(app).historyLogDao().insert(it) } }

    /** A reading that may wait for the pump's newest records. */
    private fun slowReading() {
        val before = workedOut.get()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 125, Trend.FLAT)
        until("worked out") { ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS); workedOut.get() > before }
        drawn()
    }

    @Test fun `basal missed in a stop he made is made up in the one suggestion, and kept in its record`() {
        stoppedByHim()
        slowReading()
        // 45 minutes at 0.85 U/h is 0.64 U, on the 0.39 U the forecast calls for. Half, held to 30 minutes of basal, is 0.40 U.
        val s = HarmonicSuggestions.shown!!
        assertEquals(40, s.hundredths)
        assertEquals(1.03, s.stillNeeded!! / 100.0, 0.03)
        assertEquals("Suggested 0.40 U", dose!!.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Lowest ${s.lowest} · Still needed 1.${"%02d".format(s.stillNeeded!! - 100)} U", text(dose!!))
        assertEquals(64, HarmonicSuggestions.forecastNow(app)!!.missedBasal)
        val line = lines().single()
        assertEquals(0.6375, line.getDouble("missedBasal"), 1e-3)
        assertEquals(listOf(40, 15), listOf("hundredths", "withoutMissedBasal").map(line::getInt))
        assertEquals("nothing is sent but by his tap", 0, toPump.filterIsInstance<InitiateBolusRequest>().size)
    }

    @Test fun `once a bolus has come, missed basal is not offered again, after a restart either`() {
        stoppedByHim()
        slowReading()
        press(dose!!, "Deliver")
        until("sent") { toPump.any { it is InitiateBolusRequest } && requests.current()?.outcome == Outcome.SENT }
        requests.onPumpMessage(noBolus())
        // It delivered the 0.40 U.
        last = LastBolusStatusV2Response(1, 78, pumpTime() + 60, 400, 3, 0, 0, 0, 400)
        later(5); slowReading()
        assertNull(HarmonicSuggestions.forecastNow(app)!!.missedBasal)
        HarmonicSuggestions.useForTesting(sources)
        switches(true)
        HarmonicSuggestions.start(app)
        slowReading()
        assertNull(HarmonicSuggestions.forecastNow(app)!!.missedBasal)
    }

    @Test fun `one not sent leaves missed basal for the next reading`() {
        stoppedByHim()
        slowReading()
        refuses = true
        press(dose!!, "Deliver")
        until("refused") { requests.current() == null && toPump.any { it is InitiateBolusRequest } }
        later(5); slowReading()
        assertEquals(64, HarmonicSuggestions.forecastNow(app)!!.missedBasal)
    }

    @Test fun `the end of the stop is asked for, and waited for`() {
        stoppedByHim(unfetched = 2)
        whileHistoryAsked = { fetch(records.takeLast(2)) }
        slowReading()
        assertEquals(1, historyAsked.get())
        assertEquals(64, HarmonicSuggestions.forecastNow(app)!!.missedBasal)
    }

    /** The pump sends its newest records first. */
    @Test fun `a fetch that has brought the newest record alone is waited for`() {
        stoppedByHim(unfetched = 2)
        whileHistoryAsked = { fetch(records.takeLast(1)) }
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 125, Trend.FLAT)
        until("the pump asked for its history") { historyAsked.get() == 1 }
        repeat(2) {
            repeat(20) { Thread.sleep(5); ShadowLooper.idleMainLooper() }
            ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS)
        }
        assertEquals(0, workedOut.get())
        fetch(records)
        until("worked out") { ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS); workedOut.get() > 0 }
        drawn()
        assertEquals(64, HarmonicSuggestions.forecastNow(app)!!.missedBasal)
    }

    @Test fun `while the phone lacks a record nothing is made up, and the suggestion comes as ever`() {
        stoppedByHim(unfetched = 1)
        slowReading()
        assertNull(HarmonicSuggestions.forecastNow(app)!!.missedBasal)
        assertEquals(15, HarmonicSuggestions.shown!!.hundredths)
        assertFalse(lines().single().has("missedBasal"))
        fetch(records)
        later(5); slowReading()
        assertEquals(64, HarmonicSuggestions.forecastNow(app)!!.missedBasal)
    }

    @Test fun `with Exercise on nothing is made up`() {
        stoppedByHim()
        activity = 2
        slowReading()
        assertNull(HarmonicSuggestions.forecastNow(app)!!.missedBasal)
        assertNull("nor suggested", HarmonicSuggestions.shown)
    }

    @Test fun `muted it is on Now with no notification`() {
        stoppedByHim()
        mutedFor(60)
        slowReading()
        assertEquals(40, HarmonicSuggestions.shown!!.hundredths)
        assertNull(dose)
    }

    // Mute (#377).

    private val mute get() = HarmonicSuggestions.settings(app)
    private fun local(at: Instant) = at.atZone(ZoneId.systemDefault()).toLocalTime()

    /** Mute on, since an hour ago and for some [minutes] more: when it ends. */
    private fun mutedFor(minutes: Long): Instant {
        val end = (now + Duration.ofMinutes(minutes)).truncatedTo(ChronoUnit.MINUTES)
        mute.turnMute(true)
        mute.muteFrom(local((now - Duration.ofHours(1)).truncatedTo(ChronoUnit.MINUTES)))
        mute.muteUntil(local(end))
        return end
    }

    @Test fun `the pump's Sleep does not silence a suggestion`() {
        activity = 1
        reading()
        assertTrue(alerts(dose!!))
        assertFalse(onWatch.suggestion!!.quiet)
    }

    @Test fun `while muted it is on Now with no notification, and Carbs needed notifies`() {
        val end = mutedFor(10)
        reading()
        assertNull(dose)
        assertEquals(30, HarmonicSuggestions.shown!!.hundredths)
        assertTrue(onWatch.suggestion!!.quiet)
        assertTrue(alerts(carbs!!))
        now = end - Duration.ofSeconds(1); reading()
        assertNull(dose)
        now = end; reading()
        assertTrue(alerts(dose!!))
        assertFalse("not again", alerts(carbs!!))
        assertFalse(onWatch.suggestion!!.quiet)
        later(5); reading()
        assertFalse(alerts(dose!!))
    }

    @Test fun `with Mute carb notifications on, Carbs needed is on Now alone until End`() {
        mute.turnMuteCarbs(true)
        mute.turnMute(false)
        reading()
        assertTrue("with Mute off it silences nothing", alerts(carbs!!))
        later(5)
        val end = mutedFor(12)
        reading()
        assertNull("one that is up is taken down", carbs); assertNull(dose)
        assertEquals(15, HarmonicSuggestions.shownCarbs!!.grams)
        // Another run, which starts muted.
        grams = 0; later(3); reading()
        grams = 15; mute.turnMuteBoluses(false); later(3); reading()
        assertNull(carbs)
        assertEquals(15, HarmonicSuggestions.shownCarbs!!.grams)
        assertNotNull("boluses are not muted", dose)
        now = end; reading()
        assertTrue(alerts(carbs!!))
        later(5); reading()
        assertFalse(alerts(carbs!!))
    }

    @Test fun `what alerted before Start comes back silently at End`() {
        reading()
        assertTrue(alerts(dose!!) && alerts(carbs!!))
        val end = mutedFor(12); mute.turnMuteCarbs(true)
        later(5); reading()
        assertNull(dose); assertNull(carbs)
        now = end; reading()
        assertFalse(alerts(dose!!) || alerts(carbs!!))
    }

    @Test fun `a muted reading's decision says so`() {
        mutedFor(60); mute.turnMuteCarbs(true)
        reading()
        val decision = decisions(1).single()
        assertEquals("MUTED", decision.silence)
        assertTrue(decision.suggestion!!.quiet && decision.carbsNeeded!!.quiet)
        assertEquals(true to true, decision.moment!!.run { quiet to carbsQuiet })
    }

    /** As the update leaves it: Mute has yet to start from the pump. */
    private fun updated() {
        HarmonicSuggestions.stop()
        app.getSharedPreferences("harmonic-suggestions", 0).edit().clear().commit()
        HarmonicSuggestions.useForTesting(sources)
        switches(true)
        HarmonicSuggestions.start(app)
    }

    @Test fun `the first reading after the update is quiet by the pump's schedule`() {
        val here = TimeZone.getDefault()
        try {
            // Wherever it is after 11 PM now.
            TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.ofHours(Math.floorMod(23 - now.atZone(ZoneOffset.UTC).hour + 12, 24) - 12)))
            val off = SleepSchedule(0, 0, 0, 0)
            schedules = ControlIQSleepScheduleResponse(SleepSchedule(1, 127, 23 * 60, 9 * 60), off, off, off)
            updated()
            slowReading()
            assertEquals(30, HarmonicSuggestions.shown!!.hundredths)
            assertNull(dose)
            assertNotNull(carbs)
            assertEquals(LocalTime.of(23, 0) to LocalTime.of(9, 0), mute.settings.run { muteStart to muteEnd })
        } finally {
            HarmonicSuggestions.stop()
            TimeZone.setDefault(here)
        }
    }

    @Test fun `a pump that does not give its schedules still gives the last bolus's carbs`() {
        updated()
        mealJustEnded()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 150, Trend.FLAT)
        until("the pump asked for its history") { ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS); historyAsked.get() == 1 }
        mealFetched()
        until("worked out") { ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS); workedOut.get() > 0 }
        drawn()
        assertEquals(listOf(45.0), countedCarbs.map { it.grams })
        assertFalse(mute.settings.mute)
    }

    @Test fun `stops that cannot be read leave the suggestion as ever`() {
        HarmonicSuggestions.useForTesting(HarmonicSuggestions.Sources(
            now = sources.now, feed = sources.feed, pump = pump, askPump = sources.askPump, requests = sources.requests, log = sources.log, inputs = sources.inputs,
            stops = { _, _, _ -> error("made up") }, carbsNeeded = sources.carbsNeeded, workOut = sources.workOut, roundRuns = sources.roundRuns, carbWrites = carbWrites,
        ))
        switches(true)
        HarmonicSuggestions.start(app)
        stoppedByHim()
        slowReading()
        assertEquals(15, HarmonicSuggestions.shown!!.hundredths)
    }

    private companion object {
        /** No two tests' records share a number: the process keeps what it parsed by pump and number. */
        val SEQ = java.util.concurrent.atomic.AtomicLong(1_000_000)
        val FIRST: Instant = Instant.now()
    }

    // --- An extended bolus Harmonic sent (#324) ---

    /** 4.50 U sent under [id], half of it over two hours; the pump's last bolus is then the part given at once. */
    private fun sendExtended(id: String = "e1") {
        runBlocking { requests.bolus(id, Instant.now().epochSecond, 450, 0, Later(225, 120)) }
        if (loses || refuses) return
        last = LastBolusStatusV2Response(1, 200, pumpTime(), 2_250, 3, 0, 8, 0, 2_250)
        requests.onPumpMessage(noBolus())
        requests.onPumpMessage(last)
        assertNull("the part now is over", requests.current())
    }

    /** A reading that nothing may be worked out for. */
    private fun assertPausedAtAReading(why: String) {
        later(5)
        val asked = pumpAsked.get(); val before = workedOut.get()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("the pump asked") { pumpAsked.get() > asked }
        // It waits some seconds for a record that is not there.
        repeat(20) { Thread.sleep(20); ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS) }
        drawn()
        assertEquals(why, before, workedOut.get())
        assertBothGone()
        assertNull(HarmonicSuggestions.liveNow(app))
    }

    @Test fun `both wait until the pump's history has an extended bolus's later part`() {
        reading()
        val live = HarmonicSuggestions.shown!!
        recorded = false
        sendExtended()
        assertNull("not even one tapped then", runBlocking { HarmonicSuggestions.deliver(app, live, from = "phone") })
        assertPausedAtAReading("with none of it in the history")
        recorded = true
        assertPausedAtAReading("with only its part at once")
        assertEquals(Comparison.Failed("Waiting for the pump's record of the extended bolus"), compared(45))
        extendedPart = PumpRecord.Extended(0.0, 2.25)
        later(5); reading()
        assertNotNull(dose); assertNotNull(carbs)
        assertTrue(compared(45) is Comparison.Answer)
        assertEquals("only his own", 1, toPump.count { it is InitiateBolusRequest })
    }

    /** Ended only by records that go on past the time the pump was seen without it. */
    @Test fun `an extended bolus with no answer that the pump never took ends its pause`() {
        loses = true
        sendExtended()
        loses = false; pump.connected = true
        requests.onPumpMessage(noBolus())
        ShadowSystemClock.advanceBy(Duration.ofSeconds(11))
        requests.onPumpMessage(noBolus())
        assertNull("it no longer holds the pump", requests.current())
        newestRecord = 60
        assertPausedAtAReading("not known yet")
        assertPausedAtAReading("the records do not reach that far")
        neverTook = { it == 60L }
        later(5); reading()
        assertNotNull(dose); assertNotNull(carbs)
    }

    /** As in the app, where every answer about the pump's newest record ends in a look at the history. */
    @Test fun `an extended bolus with no answer asks for the pump's history once a reading`() {
        loses = true
        sendExtended()
        loses = false; pump.connected = true
        requests.onPumpMessage(noBolus())
        ShadowSystemClock.advanceBy(Duration.ofSeconds(11))
        requests.onPumpMessage(noBolus())
        newestRecord = 60
        whileHistoryAsked = { Handler(Looper.getMainLooper()).post { HarmonicSuggestions.historyStored() } }
        assertPausedAtAReading("not known yet")
        assertEquals(1, historyAsked.get())
        assertPausedAtAReading("nor at the next")
        assertEquals(2, historyAsked.get())
        neverTook = { true }
        HarmonicSuggestions.historyStored()
        until("its records end the pause") { drawn(); HarmonicSuggestions.standing(app); workedOut.get() > 0 }
        assertEquals(2, historyAsked.get())
    }

    @Test fun `a second extended bolus that is refused does not end the first one's pause`() {
        reading() // The pump's clock is known from here.
        sendExtended()
        refuses = true
        sendExtended("e2")
        refuses = false
        assertEquals(listOf("e1"), requests.extended().map { it.id })
        assertPausedAtAReading("the first is not in the history")
        extendedPart = PumpRecord.Extended(0.0, 2.25)
        later(5); reading()
        assertNotNull(dose)
    }

    /** Once the part at once is over, the pump is asked for its records, some seconds apart and not for ever. */
    @Test fun `Now asks for the record of an extended bolus, and Stop ends it`() {
        var asks = 0; var passed = 0L
        val phone = ControlX2Now(app, MutableLiveData(), quotes = { _, _ -> null }, feed = feed, requests = { requests }, clockMs = { now.toEpochMilli() + passed },
            pump = ControlX2Now.Asked({ pump.connected }, { asks++ }, { null }, { null }))
        sendExtended()
        phone.refresh(); phone.refresh()
        assertEquals("at once, and not at every look", 1, asks)
        repeat(20) { passed += 10_000; phone.refresh() }
        assertEquals(6, asks)
        passed = 0 // The bolus layer goes by the phone's real clock.

        last = LastBolusStatusV2Response(1, 200, pumpTime(), 300, 0, 0, 4, 200, 2_250)
        val stopped = CoroutineScope(Dispatchers.Main).async { phone.stop(RunningExtended(200, 450, 2_250, 1_950, now.toEpochMilli() + 7_000_000)) }
        until("stopped") { stopped.isCompleted }
        runBlocking { stopped.await() }.let { assertEquals(Outcome.CANCELED to 2_550L, it.outcome to it.deliveredMilliunits) }
        assertEquals(1, toPump.count { it is CancelBolusRequest })
        assertEquals(1, toPump.count { it is InitiateBolusRequest })
    }
}
