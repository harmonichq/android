package com.harmonichq.android

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.PumpLink
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.SuggestionRecord
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.oref.Bolus
import com.harmonichq.oref.CarbsReq
import com.harmonichq.oref.Glucose
import com.harmonichq.oref.Oref0Inputs
import com.harmonichq.oref.Oref0Settings
import com.harmonichq.oref.Oref0Suggestion
import com.harmonichq.oref.Predictions
import com.harmonichq.oref.ProfileSegment
import com.harmonichq.oref.PumpLog
import com.harmonichq.oref.PumpProfile
import com.harmonichq.oref.Standing
import com.harmonichq.ui.now.Suggestion
import com.jwoglom.controlx2.Prefs
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.models.ApiVersion
import com.jwoglom.pumpx2.pump.messages.models.KnownApiVersion
import com.jwoglom.pumpx2.pump.messages.request.control.BolusPermissionRequest
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.RemoteCarbEntryRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBolusStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.control.BolusPermissionResponse
import com.jwoglom.pumpx2.pump.messages.response.control.InitiateBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.RemoteCarbEntryResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV1Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * The two cards and their notifications as the app runs them: readings in, notifications and boluses
 * out, over a pump and an oref0 that exist only in this test. Every value is made up.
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
    private val asked = AtomicInteger()
    private val pumpAsked = AtomicInteger()
    @Volatile private var hold: CompletableDeferred<Unit>? = null
    private var whilePumpAsked: () -> Unit = {}
    @Volatile private var whileStoreRead: () -> Unit = {}
    private lateinit var sources: HarmonicSuggestions.Sources
    @Volatile private var units = 0.3
    @Volatile private var grams = 15
    /** Why the history could not be read, or null when it can. */
    @Volatile private var unread: String? = null
    @Volatile private var counted = emptyList<Bolus>()
    @Volatile private var last = LastBolusStatusV2Response(0, 0, 0, 0, 0, 0, 0, 0, 0)
    /** The pump allows the bolus, then will not take it, as for one over its max bolus. */
    @Volatile private var refuses = false
    private val toPump = CopyOnWriteArrayList<Message>()
    private lateinit var requests: BolusRequests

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
            val answer = when (message) {
                is BolusPermissionRequest -> BolusPermissionResponse(0, 200, 0)
                is TimeSinceResetRequest -> TimeSinceResetResponse(500_000_000L, 1_000_000L)
                is RemoteCarbEntryRequest -> RemoteCarbEntryResponse(0)
                is InitiateBolusRequest -> if (refuses) InitiateBolusResponse(1, message.bolusID, 1) else InitiateBolusResponse(0, message.bolusID, 0)
                is CurrentBolusStatusRequest -> noBolus()
                else -> lastBolus()
            }
            // As CommService hands every pump message to both.
            HarmonicSuggestions.onPumpMessage(answer)
            requests.onPumpMessage(answer)
        }
    }
    private val pump = FakePump()

    private fun noBolus() = CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0)
    private fun lastBolus() = last
    /** The pump's clock, which runs with the phone's across every test here. */
    private fun pumpTime() = 900_000_000L + Duration.between(FIRST, now).seconds

    @Before fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        Prefs(app).setInsulinDeliveryActions(true)
        requests = BolusRequests.open(folder.newFolder(), pump)
        sources = HarmonicSuggestions.Sources(
            now = { now }, feed = { feed }, pump = pump, requests = { requests },
            askPump = { _, _ ->
                pumpAsked.incrementAndGet()
                whilePumpAsked()
                // The process keeps this clock: from a pump time later than any other test's, it moves none of theirs.
                HarmonicData.pumpClockRead(app, pumpTime(), now)
                listOf(ControlIQInfoV1Response(true, 150, 1, 40, 0, 0, 0, 0, 0), lastBolus(), noBolus()).forEach(HarmonicSuggestions::onPumpMessage)
            },
            log = { PumpLog { emptyMap() } },
            inputs = { _, at, _, _ ->
                whileStoreRead()
                unread?.let { Result.failure(IllegalStateException(it)) } ?: Result.success(Oref0Inputs(at, listOf(Glucose(Instant.ofEpochMilli(feed.latest()!!.timeMs), 200.0)), emptyList(), emptyList(), emptyList(),
                    PumpProfile(listOf(ProfileSegment(0, 0.85, 34.0, 10.0, 110.0)), 5.0), Oref0Settings(10.0, 3.4)))
            },
            ask = {
                counted = it.boluses
                asked.incrementAndGet()
                hold?.await()
                Oref0Suggestion(units, "made up", 172.0, Predictions(null, null, null, null), 0.62, 200.0, 0.8, 12.0, null, null, emptyList(), if (grams > 0) CarbsReq(grams, 25) else null)
            },
        )
        HarmonicSuggestions.useForTesting(sources)
        switches(true)
        HarmonicSuggestions.start(app)
    }

    /**
     * The bolus ends, so the process's one bolus in flight is free for the next test, and what was
     * stopped lets go of its locks before this test's main thread is gone.
     */
    @After fun tearDown() {
        requests.onPumpMessage(noBolus())
        HarmonicSuggestions.useForTesting(HarmonicSuggestions.Sources())
        drawn()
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
        val before = asked.get()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("oref0 answered") { asked.get() > before && (HarmonicSuggestions.standing(app) as? Standing.Answered)?.at == now }
        drawn()
    }

    private fun later(minutes: Long, seconds: Long = 0) { now += Duration.ofMinutes(minutes).plusSeconds(seconds) }
    /** The look every 30 seconds, while the phone is awake. */
    private fun look() = ShadowLooper.idleMainLooper(30, java.util.concurrent.TimeUnit.SECONDS)
    private fun posted(title: String): Notification? =
        manager.activeNotifications.map { it.notification }.firstOrNull { it.extras.getCharSequence(Notification.EXTRA_TITLE).toString().startsWith(title) }
    private fun alerts(n: Notification) = n.flags and Notification.FLAG_ONLY_ALERT_ONCE == 0
    private fun press(n: Notification, action: String) = n.actions.single { it.title == action }.actionIntent.send()
    private val dose get() = posted("Suggested")
    private val carbs get() = posted("Carbs needed")

    private fun assertBothGone() {
        until("both notifications gone") { dose == null && carbs == null }
        assertNull(HarmonicSuggestions.shown)
        assertNull(HarmonicSuggestions.shownCarbs)
    }

    /** The clocks agree to within ten seconds, so a bolus that just ended can be dated a few seconds ahead (#181). */
    @Test fun `a bolus the pump dates seconds ahead is counted`() {
        last = LastBolusStatusV2Response(1, 77, pumpTime() + 5, 4_000, 3, 0, 0, 0, 4_000)
        reading()
        assertEquals(listOf(Bolus(now, 4.0)), counted)
    }

    @Test fun `history that cannot be dated suggests nothing, and compare says why`() {
        unread = "Could not date the pump's history"
        val result = CoroutineScope(Dispatchers.Default).async { HarmonicSuggestions.compare(app, 0) }
        until("compared") { result.isCompleted }
        assertEquals(unread, runBlocking { result.await() }.exceptionOrNull()?.message)
        val read = AtomicInteger()
        whileStoreRead = { read.incrementAndGet() }
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("the history read") { read.get() > 0 }
        drawn()
        assertEquals(0, asked.get())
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

    /** A reading reaches the phone some seconds after its time, so both have gone when it comes; oref0 never stopped suggesting. */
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
        assertEquals(0, asked.get())
        assertBothGone()
    }

    @Test fun `both go when the pump is not connected`() {
        reading()
        pump.connected = false
        look()
        assertBothGone()
    }

    /** #166: ending for want of a reading is not oref0 stopping. */
    @Test fun `dismissed ones stay dismissed through a missed reading`() = staysDismissed { later(10, 1); look() }

    @Test fun `dismissed ones stay dismissed through a dropped pump link`() = staysDismissed { pump.connected = false; look(); pump.connected = true; later(5) }

    private fun staysDismissed(ended: () -> Unit) {
        reading()
        press(dose!!, "Dismiss")
        press(carbs!!, "Dismiss")
        assertBothGone()
        ended()
        assertBothGone()
        reading()
        assertBothGone()
        // oref0 stops, then starts again: new ones, which alert.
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

    @Test fun `dismissed Carbs needed alerts again when it asks for ten grams more`() {
        reading()
        press(carbs!!, "Dismiss")
        until("Carbs needed gone") { carbs == null }
        later(5)
        grams = 20
        reading()
        assertNull(carbs)
        later(5)
        grams = 25
        reading()
        assertEquals("Carbs needed 25 g", carbs!!.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertTrue(alerts(carbs!!))
        assertEquals(25, HarmonicSuggestions.shownCarbs!!.grams)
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

    /** oref0 is asked all the same, for its row. */
    @Test fun `switches turned off while the pump is asked suggest nothing`() {
        whilePumpAsked = { switches(false) }
        reading()
        assertBothGone()
    }

    /** The switch waits for oref0's answer: the answer must not put back what the switch then ends. */
    @Test fun `switches turned off while oref0 works leave nothing behind`() {
        hold = CompletableDeferred()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("oref0 asked") { asked.get() == 1 }
        switches(false)
        hold!!.complete(Unit)
        until("oref0 answered") { HarmonicSuggestions.standing(app) is Standing.Answered }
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

    private val notSent get() = posted("Not sent")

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

    private fun deliver(s: Suggestion): Answer? {
        val answer = CoroutineScope(Dispatchers.Main).async { HarmonicSuggestions.deliver(app, s, from = "phone") }
        until("answered") { answer.isCompleted }
        return runBlocking { answer.await() }
    }

    /** Only a sent one counts: Day marks its bolus Suggested. */
    @Test fun `a refused one is kept as not sent, not as delivered`() {
        refuses = true
        reading()
        deliver(HarmonicSuggestions.shown!!)
        val kinds = SuggestionRecord.file(app).readLines().map { JSONObject(it) }.filter { it.optString("what") != "carbs" }.map { it.getString("kind") }
        assertEquals(listOf("offered", "notSent"), kinds)
    }

    @Test fun `with nothing standing the row asks oref0 for itself alone, at most every 30 seconds`() {
        feed.changes.value = null
        HarmonicSuggestions.stop()
        HarmonicSuggestions.start(app)
        reading()
        pump.connected = false
        look()
        assertBothGone()
        pump.connected = true
        val before = asked.get()
        until("the row's answer") { HarmonicSuggestions.standing(app) is Standing.Answered }
        assertEquals(before + 1, asked.get())
        assertBothGone()
        HarmonicSuggestions.onPumpMessage(InitiateBolusResponse(0, 150, 0))
        repeat(5) { HarmonicSuggestions.standing(app); Thread.sleep(20); ShadowLooper.idleMainLooper() }
        assertEquals("not again so soon", before + 1, asked.get())
        later(0, 30)
        until("the row's next answer") { HarmonicSuggestions.standing(app) is Standing.Answered }
        assertEquals(before + 2, asked.get())
        assertBothGone()
    }

    @Test fun `the row never asks oref0 beside a reading`() {
        hold = CompletableDeferred()
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 200, Trend.FLAT)
        until("oref0 asked") { asked.get() == 1 }
        later(0, 31)
        repeat(5) { HarmonicSuggestions.standing(app); ShadowLooper.idleMainLooper() }
        hold!!.complete(Unit)
        until("the dose shown") { dose != null }
        assertEquals(1, asked.get())
        assertEquals("nor the pump", 1, pumpAsked.get())
    }

    private companion object {
        val FIRST: Instant = Instant.now()
    }
}
