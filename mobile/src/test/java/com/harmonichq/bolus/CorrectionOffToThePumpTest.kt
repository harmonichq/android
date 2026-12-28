package com.harmonichq.bolus

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.MutableLiveData
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.android.ControlX2Now
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.shell.HarmonicApp
import com.jwoglom.controlx2.DataStore
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.shared.InitiateConfirmedBolusSerializer
import com.jwoglom.controlx2.shared.PumpMessageSerializer
import com.jwoglom.pumpx2.pump.PumpState
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.models.KnownApiVersion
import com.jwoglom.pumpx2.pump.messages.request.control.BolusPermissionRequest
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.RemoteCarbEntryRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBolusStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LastBolusStatusV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.control.BolusPermissionResponse
import com.jwoglom.pumpx2.pump.messages.response.control.InitiateBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.RemoteCarbEntryResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.BolusCalcDataSnapshotResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBGResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * A bolus with Correction off (#165), from the Bolus panel all the way to a pump that exists only in
 * this test: ControlX2's calculator, the app's Now, the bolus layer and ControlX2's signed bolus path,
 * as the app joins them. Each check in front of the pump still holds. Every value is made up: 1 U per
 * 10 g, target 110, 1 U per 34, 0.80 U on board, 45 g at 62.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class CorrectionOffToThePumpTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var requests: BolusRequests
    private val kept = mutableListOf<JSONObject>()
    private val received = java.util.concurrent.CopyOnWriteArrayList<Message>()
    private val boluses get() = received.filterIsInstance<InitiateBolusRequest>()
    /** What asks the pump to do something. The bolus layer may still be reading an earlier test's bolus. */
    private val actions get() = received.filter { it is BolusPermissionRequest || it is RemoteCarbEntryRequest || it is InitiateBolusRequest }

    /** The pump is delivering a bolus started on it. */
    @Volatile private var busy = false
    /** The pump will not take the bolus, as for one over its max bolus. */
    @Volatile private var refuses = false
    /** Bolus messages whose signature did not check out against the stored secret, as PumpCommHandler checks it. */
    @Volatile private var badSignatures = 0

    @Before
    fun setUp() {
        context = rule.activity.applicationContext
        Prefs(context).setInsulinDeliveryActions(true)
        PumpState.setPumpAPIVersion(KnownApiVersion.API_V2_5.get())
        ControlX2PumpLink.attach(
            context, { true },
            sendMessages = { PumpMessageSerializer.fromBulkBytes(it).forEach(::receive) },
            sendSignedBolus = { bytes ->
                val secret = context.getSharedPreferences("WearX2", Context.MODE_PRIVATE).getString("initiateBolusSecret", "")!!
                val confirmed = InitiateConfirmedBolusSerializer.fromBytes(secret, bytes)
                if (confirmed.left) receive(confirmed.right) else badSignatures++
            },
        ) { 90_001 }
        requests = BolusRequests.open(folder.newFolder(), ControlX2PumpLink)

        val ds = DataStore()
        ds.bolusCalcDataSnapshot.value = BolusCalcDataSnapshotResponse(false, 0, 800, 120, 110, 34, true, 10_000, 25_000, 0, false, false, false)
        ds.bolusCalcLastBG.value = LastBGResponse(0, 0, 0)
        val reading = GlucoseReading(System.currentTimeMillis() - 60_000, 62, Trend.FLAT)
        val feed = object : GlucoseFeed {
            override fun latest() = reading
            override fun since(sinceMs: Long) = listOf(reading)
            override val changes = MutableStateFlow<GlucoseReading?>(reading)
        }
        val now = ControlX2Now(
            context, MutableLiveData(), ControlX2Quotes(ds, { _, _ -> }, { null }, { 0L }), feed, requests = { requests },
            harmonic = { _, _, _ -> com.harmonichq.suggestions.Comparison.Failed("not asked") }, keep = { kept += it },
        )
        val pump = object : com.harmonichq.ui.pump.PumpLink by com.harmonichq.ui.pump.PumpLink.None {
            override val status = PumpStatus(connected = true, onBoard = 0.80)
        }
        rule.setContent { HarmonicApp(pump = pump, now = now) }
        rule.waitUntil(5_000) { ShadowLooper.idleMainLooper(); now.state.readings.isNotEmpty() && now.state.bolusAllowed }
    }

    /** The bolus ends, so the process's one bolus in flight is free for the next test. */
    @After
    fun tearDown() {
        requests.onPumpMessage(CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0))
        ControlX2PumpLink.detach()
        PumpState.setPumpAPIVersion(null)
        context.getSharedPreferences("WearX2", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun receive(message: Message) {
        received += message
        val answer: Message = when (message) {
            is CurrentBolusStatusRequest -> if (busy) CurrentBolusStatusResponse(1, 150, 0, 1_000, 0, 0) else CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0)
            is LastBolusStatusV2Request -> LastBolusStatusV2Response(0, 199, 0, 1_000, 3, 0, 0, 0, 1_000)
            is BolusPermissionRequest -> BolusPermissionResponse(0, 200, 0)
            is TimeSinceResetRequest -> TimeSinceResetResponse(500_000_000L, 1_000_000L)
            is RemoteCarbEntryRequest -> RemoteCarbEntryResponse(0)
            is InitiateBolusRequest -> if (refuses) InitiateBolusResponse(1, message.bolusID, 1) else InitiateBolusResponse(0, message.bolusID, 0)
            else -> return
        }
        requests.onPumpMessage(answer)
    }

    private fun tap(text: String) {
        rule.onNodeWithText(text).performClick()
        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()
    }

    /** Bolus, 45 g, Correction off, and Next twice to the recap: 4.50 U. */
    private fun toRecap() {
        tap("Bolus")
        rule.onNode(hasSetTextAction() and hasText("Carbs", substring = true)).performTextInput("45")
        rule.mainClock.advanceTimeBy(300)
        rule.onNode(isToggleable() and hasText("Correction")).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Below 70, 2.21 U not taken off").assertExists()
        tap("Next")
        tap("Next")
        assertTrue("only Deliver sends", actions.isEmpty())
    }

    private fun comes(text: String) = rule.waitUntil(10_000) { ShadowLooper.idleMainLooper(); rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun theCarbDoseGoesSignedOnceAndAllAsFood() {
        toRecap()
        rule.onNodeWithText("Deliver").performClick()
        comes("Sent to pump")

        assertEquals(0, badSignatures)
        val sent = boluses.single()
        assertEquals(listOf(4_500L, 4_500L, 0L), listOf(sent.totalVolume, sent.foodVolume, sent.correctionVolume))
        assertEquals(listOf(45, 0, 0), listOf(sent.bolusCarbs, sent.bolusBG, sent.bolusIOB.toInt()))
        assertFalse(kept.single().getBoolean("correction"))
    }

    @Test
    fun withInsulinDeliveryActionsTurnedOffNothingReachesThePump() {
        toRecap()
        Prefs(context).setInsulinDeliveryActions(false)
        rule.onNodeWithText("Deliver").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Deliver").fetchSemanticsNodes().isEmpty() }
        rule.waitForIdle()
        assertTrue(actions.isEmpty())
    }

    @Test
    fun aPumpAlreadyRunningABolusIsNotSentAnother() {
        toRecap()
        busy = true
        rule.onNodeWithText("Deliver").performClick()
        comes("Not sent")
        assertTrue(actions.isEmpty())
    }

    /** Harmonic keeps no max bolus of its own: the pump refuses one over its max. */
    @Test
    fun aBolusThePumpRefusesReadsNotSentAndIsNotSentAgain() {
        toRecap()
        refuses = true
        rule.onNodeWithText("Deliver").performClick()
        comes("Not sent")
        assertEquals(1, boluses.size)
    }
}
