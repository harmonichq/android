package com.harmonichq.ui.tuning

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.carbsNeeded
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.now.suggested
import com.harmonichq.ui.pump.FakePump
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The overnight correction round and its bedtime offer in Now's slot, and its report, in the app, over a made-up night. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class CorrectionOnNowTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var now: FakeNow
    private val pump = FakePump(connected(onBoard = 0.1))
    private val night = FakeOvernight(OvernightState())
    private var made by mutableIntStateOf(0)

    /** Turns the phone: the screen is made again, and keeps nothing of its own. */
    private fun turn() { made++; rule.waitForIdle() }

    private fun open(correction: CorrectionState, state: NowState = inRange()): FakeCorrection {
        now = FakeNow(state)
        return FakeCorrection(correction).also { rule.setContent { key(made) { CorrectionWired(it, now = now, pump = pump, overnight = night) } } }
    }

    private fun text(words: String) = rule.onNodeWithText(words)
    private fun has(words: String) = rule.onNodeWithText(words, substring = true).assertExists()
    private fun gone(vararg words: String) = words.forEach { w -> assertEquals(w, 0, rule.onAllNodesWithText(w).fetchSemanticsNodes().size) }
    private fun endsRound() = rule.onAllNodesWithText("Ends round", useUnmergedTree = true).fetchSemanticsNodes().size
    private fun x(name: String) = rule.onNodeWithContentDescription(name)
    private fun bolus() = rule.onAllNodesWithText("Bolus").filterToOne(hasClickAction())

    @Test
    fun `each step stands in full, with no suggested bolus beside it, and X asks first`() {
        val round = open(CorrectionState(round = correctionBolus()), inRange().copy(suggestion = suggested()))
        text(OVERNIGHT_CORRECTION).assertExists(); has("Step 1 of 4"); text("Bolus the correction").assertExists(); gone("On pump", "Deliver", "Done")
        assertEquals("its tag, and Now's button", 2, rule.onAllNodesWithText("Bolus", useUnmergedTree = true).fetchSemanticsNodes().size)
        round.state = CorrectionState(round = correctionOff())
        has("Step 2 of 4"); text("Turn Control-IQ off").assertExists(); text("On pump").assertExists(); gone("Deliver")
        round.state = CorrectionState(round = correctionMorning())
        has("Step 3 of 4"); text("Waiting for morning").assertExists(); text("3 of 7 h · Drop 74 mg/dL").assertExists(); gone("On pump", "Deliver")
        x("End round").performClick()
        rule.onNode(isDialog()).assertExists()
        assertEquals(emptyList<String>(), round.asked)
        turn()
        text("End").performClick()
        assertEquals(listOf("end"), round.asked)
        round.state = CorrectionState(round = correctionOn())
        has("Step 4 of 4"); text("Turn Control-IQ on").assertExists(); text("On pump").assertExists(); gone("Deliver")
        x("End round").assertDoesNotExist()
        round.state = CorrectionState()
        text("Deliver").assertExists()
    }

    @Test
    fun `Bolus does not say it ends the round while step 1 asks for the round's own, and does from then to step 4`() {
        val round = open(CorrectionState(round = correctionBolus()))
        assertEquals("Log carbs alone", 1, endsRound())
        bolus().performClick()
        assertEquals("nor in its panel", 1, endsRound())
        round.state = CorrectionState(round = correctionBolus().copy(bolused = true)); rule.waitForIdle()
        assertEquals("once the pump has begun it", 3, endsRound())
        for (r in listOf(correctionOff(), correctionMorning())) { round.state = CorrectionState(round = r); rule.waitForIdle(); assertEquals(3, endsRound()) }
        gone("Control-IQ Off")
        round.state = CorrectionState(round = correctionOn()); rule.waitForIdle()
        assertEquals(0, endsRound())
        text("Control-IQ Off").assertExists()
    }

    @Test
    fun `notifications off is on the card at every step, and on the line`() {
        val round = open(CorrectionState(round = correctionBolus().copy(notificationsOff = true)))
        text("Notifications off").assertExists()
        for (r in listOf(correctionOff(), correctionOn())) { round.state = CorrectionState(round = r.copy(notificationsOff = true)); text("Notifications off").assertExists() }
        round.state = CorrectionState(round = correctionMorning().copy(notificationsOff = true)); text("Notifications off · 3 of 7 h · Drop 74 mg/dL").assertExists()
        now.state = now.state.copy(carbsNeeded = carbsNeeded())
        text("Notifications off").assertExists()
    }

    @Test
    fun `the grey 1 stands for every step that asks and the report, and not for the offer or the wait`() {
        val round = open(correctionOffer())
        x("Home").assertIsSelected()
        for (r in listOf(correctionBolus(), correctionOff(), correctionOn())) { round.state = CorrectionState(round = r); x("Home, 1 waiting").assertExists() }
        round.state = CorrectionState(round = correctionMorning()); x("Home").assertExists()
        round.state = CorrectionState(report = countedCorrection()); x("Home, 1 waiting").assertExists()
    }

    // The offer

    @Test
    fun `the offer says what the low alert is, and its Start opens the start panel, which alone starts a round`() {
        val round = open(correctionOffer(LowAlert.Off))
        text(OVERNIGHT_CORRECTION).assertExists(); text("Test tonight").assertExists(); text("Low alert: Off on pump").assertExists()
        round.state = correctionOffer(LowAlert.Unknown); text("Low alert: Unknown").assertExists()
        round.state = correctionOffer(); text("Low alert: Pump, under 70").assertExists()
        rule.mainClock.advanceTimeBy(600)
        text("Start").performClick()
        text("Second bolus, carbs, Control-IQ on").assertExists()
        assertEquals(emptyList<String>(), round.asked)
        turn()
        round.hold = CompletableDeferred()
        rule.runOnIdle { CorrectionPanels.of(round).start() }
        turn()
        round.hold!!.complete(Unit); rule.waitForIdle()
        assertEquals(listOf("start"), round.asked)
        x("Home, 1 waiting").assertIsSelected(); text("Bolus the correction").assertExists()
    }

    @Test
    fun `X on the offer is not tonight`() {
        val round = open(correctionOffer())
        rule.mainClock.advanceTimeBy(600)
        x("Dismiss").performClick()
        assertEquals(listOf("dismiss"), round.asked)
        gone("Test tonight")
    }

    @Test
    fun `under a suggested bolus it is the line, which a tap swaps in with its low alert, and waits under Carbs needed`() {
        val round = open(correctionOffer(), inRange().copy(suggestion = suggested()))
        text("Deliver").assertExists(); text("Test tonight").assertExists(); gone("Start")
        round.state = correctionOffer(LowAlert.Off); text("Overnight correction ·").assertExists(); gone("Low alert: Off on pump")
        text("Test tonight").performClick()
        text("Low alert: Off on pump").assertExists(); text("Start").assertExists()
        now.state = inRange().copy(carbsNeeded = carbsNeeded()); rule.waitForIdle()
        gone("Test tonight")
    }

    @Test
    fun `were both offers there, the overnight basal's alone stands`() {
        night.state = OvernightState(offered = true)
        open(correctionOffer())
        text(OVERNIGHT_BASAL).assertExists(); text("Test tonight").assertExists(); gone(OVERNIGHT_CORRECTION)
    }

    /** Deliver sends at once: a suggestion can take the offer's place under his finger. */
    @Test
    fun `a tap meant for the offer's Start never delivers a bolus`() {
        val round = open(correctionOffer())
        text("Start").assertExists()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { round.state = round.state.copy(offered = false); now.state = now.state.copy(suggestion = suggested()) }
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

    // The report

    @Test
    fun `the report slides up by itself once, and is the line under step 4`() {
        val round = open(CorrectionState(round = correctionOn(), report = CorrectionReport(ready = false)), inRange().copy(carbsNeeded = carbsNeeded()))
        round.state = CorrectionState(round = correctionOn(), report = countedCorrection().copy(shown = false)); rule.waitForIdle()
        gone("Carbs eaten")
        now.state = inRange()
        text("Carbs eaten").assertExists()
        assertEquals(listOf("shown"), round.asked)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        text("Check report").performClick()
        text("No").performClick(); turn(); text("No").assertIsSelected()
        text("Done").performClick(); rule.waitForIdle()
        assertEquals(listOf("shown", "save false"), round.asked)
        gone("Carbs eaten")
    }
}
