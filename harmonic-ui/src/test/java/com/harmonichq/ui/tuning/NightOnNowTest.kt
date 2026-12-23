package com.harmonichq.ui.tuning

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.CurrentBolus
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NowState
import com.harmonichq.bolus.Outcome
import com.harmonichq.ui.now.carbsNeeded
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.now.pending
import com.harmonichq.ui.now.suggested
import com.harmonichq.ui.pump.FakePump
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The overnight basal round and its bedtime offer in Now's slot, and the night's report, in the app, over a made-up night. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class NightOnNowTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var now: FakeNow
    private val pump = FakePump(connected(onBoard = 0.0))
    private var made by mutableIntStateOf(0)

    /** Turns the phone: the screen is made again, and keeps nothing of its own. */
    private fun turn() { made++; rule.waitForIdle() }

    private fun open(night: OvernightState, state: NowState = inRange()): FakeOvernight {
        now = FakeNow(state)
        return FakeOvernight(night).also { rule.setContent { key(made) { NightWired(it, now = now, pump = pump) } } }
    }

    private val offered = OvernightState(asksAtBedtime = true, offered = true, check = StartCheck(0.0, null))

    private fun text(words: String) = rule.onNodeWithText(words)
    private fun has(words: String) = rule.onNodeWithText(words, substring = true).assertExists()
    private fun top(words: String) = text(words).fetchSemanticsNode().boundsInRoot.top
    private fun gone(vararg words: String) = words.forEach { w -> assertEquals(w, 0, rule.onAllNodesWithText(w).fetchSemanticsNodes().size) }
    private fun endsRound() = rule.onAllNodesWithText("Ends round", useUnmergedTree = true).fetchSemanticsNodes().size
    private fun x(name: String) = rule.onNodeWithContentDescription(name)

    @Test
    fun `each step stands in full, with no suggested bolus beside it, and X asks first`() {
        val night = open(OvernightState(round = nightOff()), inRange().copy(suggestion = suggested()))
        text(OVERNIGHT_BASAL).assertExists(); has("Step 1 of 3"); text("Turn Control-IQ off").assertExists(); text("On pump").assertExists()
        gone("Deliver", "Done"); assertEquals(2, endsRound())
        night.state = OvernightState(round = morning())
        has("Step 2 of 3"); text("Waiting for morning").assertExists(); text("3 of 6 h · Drift +6 mg/dL").assertExists()
        gone("On pump"); assertEquals(2, endsRound())
        x("End round").performClick()
        rule.onNode(isDialog()).assertExists()
        assertEquals(emptyList<String>(), night.asked)
        turn()
        text("End").performClick()
        assertEquals(listOf("end"), night.asked)
        night.state = OvernightState(round = nightOn())
        has("Step 3 of 3"); text("Turn Control-IQ on").assertExists(); text("On pump").assertExists()
        x("End round").assertDoesNotExist()
        assertEquals("nothing ends it now", 0, endsRound())
        night.state = OvernightState()
        text("Deliver").assertExists()
    }

    @Test
    fun `notifications off is on the card at every step, and on the line`() {
        val night = open(OvernightState(round = nightOff().copy(notificationsOff = true)))
        text("Notifications off").assertExists()
        night.state = OvernightState(round = morning().copy(notificationsOff = true)); text("Notifications off · 3 of 6 h · Drift +6 mg/dL").assertExists()
        night.state = OvernightState(round = nightOn().copy(notificationsOff = true)); text("Notifications off").assertExists()
        now.state = now.state.copy(carbsNeeded = carbsNeeded())
        text("Turn Control-IQ on").assertExists(); text("Notifications off").assertExists()
    }

    @Test
    fun `under Carbs needed it is a line in the step's words, which a tap swaps in`() {
        val night = open(OvernightState(round = nightOff()), inRange().copy(carbsNeeded = carbsNeeded()))
        text("Low in 25 min").assertExists(); text("Turn Control-IQ off").assertExists(); gone("On pump"); x("End round").assertDoesNotExist()
        night.state = OvernightState(round = morning())
        text("Overnight basal ·").assertExists(); text("Step 2").assertExists(); text("3 of 6 h").assertExists(); gone("Waiting for morning")
        text("3 of 6 h").performClick()
        text("Waiting for morning").assertExists(); text("Carbs needed ·").assertExists(); x("End round").assertExists()
        night.state = OvernightState(round = nightOn())
        text("Turn Control-IQ on").assertExists(); assertTrue(top("Turn Control-IQ on") < top("Carbs needed ·"))
    }

    @Test
    fun `with three the list has its X`() {
        val night = open(OvernightState(round = morning()), inRange().copy(carbsNeeded = carbsNeeded(), preBolus = pending()))
        x("End round").assertDoesNotExist()
        has("more").performClick()
        x("End round").performClick()
        text("End").performClick()
        assertEquals(listOf("end"), night.asked)
    }

    @Test
    fun `the Bolus and Log carbs panels say it ends the round, until step 3`() {
        val night = open(OvernightState(round = morning()))
        text("Bolus").performClick()
        assertEquals("on both buttons and in the panel", 3, endsRound())
        night.state = OvernightState(round = nightOn())
        rule.waitForIdle()
        assertEquals(0, endsRound())
        text("Control-IQ Off").assertExists()
    }

    // The offer

    @Test
    fun `the offer's Start opens the start panel, which alone starts a night, and no badge stands for it`() {
        val night = open(offered)
        text(OVERNIGHT_BASAL).assertExists(); text("Test tonight").assertExists()
        x("Now").assertIsSelected()
        text("Start").performClick()
        text("Off overnight").assertExists()
        assertEquals(emptyList<String>(), night.asked)
        turn()
        text("Off overnight").assertExists()
    }

    @Test
    fun `X on the offer is not tonight`() {
        val night = open(offered)
        rule.mainClock.advanceTimeBy(600)
        x("Dismiss").performClick()
        assertEquals(listOf("dismiss"), night.asked)
        gone("Test tonight")
        text("Nothing needed").assertExists()
    }

    @Test
    fun `the offer is the line under a suggested bolus, and waits for everything before that`() {
        val night = open(offered, inRange().copy(suggestion = suggested()))
        text("Deliver").assertExists(); text("Test tonight").assertExists(); gone("Start")
        text("Test tonight").performClick()
        text("Start").assertExists(); text("Suggested bolus ·").assertExists(); gone("Deliver")
        for ((name, state) in mapOf(
            "Carbs needed" to inRange().copy(carbsNeeded = carbsNeeded()), "a pre-bolus" to inRange().copy(preBolus = pending()),
            "a bolus" to inRange().copy(bolus = CurrentBolus("b7", 670, 45, Outcome.SENT, running = true)), "an old reading" to inRange().run { copy(nowMs = nowMs + 11 * 60_000L) },
        )) {
            now.state = state
            rule.waitForIdle()
            gone("Test tonight")
            now.state = inRange()
            text("Test tonight").assertExists(name)
        }
        pump.status = connected().copy(connected = false)
        gone("Test tonight")
        pump.status = connected()
        night.state = offered.copy(offered = false, round = nightOff())
        gone("Test tonight")
    }

    /** Deliver sends at once, and a reading over 180 both ends the offer and brings a suggestion, in the same place. */
    @Test
    fun `a tap meant for the offer's Start never delivers a bolus`() {
        val night = open(offered)
        text("Start").assertExists()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { night.state = offered.copy(offered = false); now.state = now.state.copy(suggestion = suggested()) }
        Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeBy(100)
        text("Deliver").performClick()
        rule.mainClock.advanceTimeBy(100)
        assertEquals(emptyList<String>(), now.sent)
        rule.mainClock.advanceTimeBy(600)
        text("Deliver").performClick()
        rule.mainClock.advanceTimeBy(100)
        assertEquals(1, now.sent.size)
    }

    /** The offer comes up into the suggestion's place, its X where that one's was. */
    @Test
    fun `a double tap on a suggestion's X leaves the offer`() {
        val night = open(offered, inRange().copy(suggestion = suggested()))
        rule.mainClock.advanceTimeBy(600)
        rule.mainClock.autoAdvance = false
        x("Dismiss").performClick()
        rule.runOnUiThread { now.state = inRange() }
        Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeBy(100)
        text("Start").assertExists()
        x("Dismiss").performClick()
        rule.mainClock.advanceTimeBy(100)
        assertEquals(emptyList<String>(), night.asked)
        rule.mainClock.advanceTimeBy(500)
        x("Dismiss").performClick()
        rule.mainClock.advanceTimeBy(100)
        assertEquals(listOf("dismiss"), night.asked)
    }

    @Test
    fun `a Start goes on through a turn of the phone, and opens Now`() {
        val night = open(offered)
        night.hold = CompletableDeferred()
        text("Start").performClick()
        rule.runOnIdle { OvernightPanels.of(night).start() }
        turn()
        assertTrue(OvernightPanels.of(night).starting)
        night.hold!!.complete(Unit)
        rule.waitForIdle()
        assertEquals(listOf("start"), night.asked)
        x("Now, 1 waiting").assertIsSelected()
        text("Turn Control-IQ off").assertExists()
    }

    // The report

    @Test
    fun `the report slides up by itself once, when nothing comes first, and keeps his answer through a turn`() {
        val night = open(OvernightState(round = nightOn(), report = OvernightReport(ready = false)), inRange().copy(carbsNeeded = carbsNeeded()))
        night.state = OvernightState(round = nightOn(), report = countedNight().copy(shown = false))
        rule.waitForIdle()
        gone("Carbs eaten")
        now.state = inRange()
        text("Carbs eaten").assertExists()
        assertEquals(listOf("shown"), night.asked)
        text("Done").assertIsNotEnabled()
        text("No").performClick()
        turn()
        text("No").assertIsSelected(); text("Counted").assertExists()
        text("Done").performClick()
        rule.waitForIdle()
        assertEquals(listOf("shown", "save false"), night.asked)
        gone("Carbs eaten")
    }

    @Test
    fun `the report is the line under step 3, which opens it, and is left in full once the round has gone`() {
        val night = open(OvernightState(round = nightOn(), report = countedNight()))
        text("Overnight basal ·").assertExists(); text("New").assertExists()
        text("Check report").performClick()
        text("Carbs eaten").assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        night.state = OvernightState(report = spoiledNight())
        x("Now, 1 waiting").assertExists()
        text("Check report").performClick()
        text("Bolus, 2:26 PM").assertExists(); gone("Turn Control-IQ on")
    }
}
