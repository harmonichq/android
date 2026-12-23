package com.harmonichq.ui.tuning

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.carbsNeeded
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.now.needingCarbs
import com.harmonichq.ui.now.pending
import com.harmonichq.ui.now.suggested
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The carb-rise test's place in Now's slot, its Undo and its report in the app, over a made-up round. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class RoundOnNowTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var now: FakeNow
    private var made by mutableIntStateOf(0)

    /** Turns the phone: the screen is made again, and keeps nothing of its own. */
    private fun turn() { made++; rule.waitForIdle() }

    /** Waits until what came into the full place takes a tap. */
    private fun settle() { rule.mainClock.advanceTimeBy(600); rule.waitForIdle() }

    private fun open(rounds: FakeRounds, state: NowState = inRange()): FakeRounds {
        now = FakeNow(state)
        rule.setContent { key(made) { StartWired(rounds, now) } }
        return rounds
    }

    private fun text(words: String) = rule.onNodeWithText(words)
    private fun top(words: String) = text(words).fetchSemanticsNode().boundsInRoot.top
    private fun gone(words: String) = rule.onAllNodesWithText(words).fetchSemanticsNodes().let { assertEquals(words, 0, it.size) }

    /** The words that start with these, whose size the slot fits to its width. */
    private fun has(words: String) = rule.onNodeWithText(words, substring = true).assertExists()

    @Test
    fun `the round stands in full, with its step and minutes in the label, and no suggested bolus beside it`() {
        val rounds = open(FakeRounds(RoundState(round = eat())), inRange().copy(suggestion = suggested()))
        text(CARB_RISE_TEST).assertExists(); has("Step 3 of 5")
        text("Eat 15 g now").assertExists(); text("Done").assertExists()
        gone("Deliver"); gone("On pump")
        rounds.state = RoundState(round = flat())
        text("Waiting for steady glucose").assertExists(); has("Step 2 of 5 · 12 of 30 min"); gone("Done")
        rounds.state = RoundState(round = level())
        has("Step 4 of 5 · 40 of 90 min"); text("Rise 31 mg/dL").assertExists()
        rounds.state = RoundState(round = controlIqOn())
        text("Turn Control-IQ on").assertExists(); text("On pump").assertExists()
        rule.onNodeWithContentDescription("End round").assertDoesNotExist()
        rounds.state = RoundState()
        text("Deliver").assertExists()
    }

    /** Carbs needed keeps the full place until he taps the line; Done and X are only in full. */
    @Test
    fun `under Carbs needed the round is a line, which a tap swaps in`() {
        val rounds = open(FakeRounds(RoundState(round = flat())), inRange().copy(carbsNeeded = carbsNeeded()))
        text("Low in 25 min").assertExists()
        has("Step 2"); has("12 of 30 min"); gone("Waiting for steady glucose")
        rounds.state = RoundState(round = eat().copy(risen = true))
        text("Ate the 15 g").assertExists(); gone("Done")
        rule.onNodeWithContentDescription("End round").assertDoesNotExist()
        text("Ate the 15 g").performClick()
        text("Carbs needed ·").assertExists()
        settle()
        text("Done").performClick()
        assertEquals(listOf("done"), rounds.asked)
        rounds.state = RoundState(round = level().copy(undo = true))
        text("Low in 25 min").assertExists(); text("Log").assertExists(); text("15 g logged").assertExists() // in full again, over the bar
        rounds.state = RoundState(round = level())
        text("Low in 25 min").assertExists(); gone("Wait to level off")
        text("40 of 90 min").performClick()
        rule.onNodeWithContentDescription("End round").performClick()
        text("End").performClick()
        assertEquals(listOf("done", "end"), rounds.asked)
    }

    /** Its button is where the one before it was: a tap meant for that does nothing. */
    @Test
    fun `Done takes no tap for a moment after the round comes into the full place`() {
        val rounds = open(FakeRounds(RoundState(round = eat())), inRange().copy(carbsNeeded = carbsNeeded()))
        text("Log").assertExists()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { now.state = now.state.copy(carbsNeeded = null) }
        Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeBy(100)
        text("Done").performClick()
        rule.mainClock.advanceTimeBy(100)
        assertEquals(emptyList<String>(), rounds.asked)
        rule.mainClock.advanceTimeBy(500)
        text("Done").performClick()
        rule.mainClock.advanceTimeBy(100)
        assertEquals(listOf("done"), rounds.asked)
    }

    @Test
    fun `turning the phone keeps the start panel, the report with his answer, and the End round question`() {
        val rounds = open(FakeRounds())
        rounds.hold = CompletableDeferred()
        rule.toPage()
        text("Start test").performScrollTo().performClick()
        rule.inPanel("20 g").performClick()
        turn()
        text("Measures").assertExists()
        rule.inPanel("20 g").assertIsSelected()
        text("Start").performClick()
        turn()
        text("Start").assertIsNotEnabled()
        rounds.hold!!.complete(Unit)
        rule.waitForIdle()
        text("Turn Control-IQ off").assertExists()
        assertEquals("sent once", listOf("start 20"), rounds.asked)

        rule.onNodeWithContentDescription("End round").performClick()
        turn()
        rule.onNode(isDialog()).assertExists()
        text("Cancel").performClick()

        rounds.state = RoundState(round = controlIqOn(), report = counted())
        text("Check report").performClick()
        text("Yes").performClick()
        text("Spoiled").assertExists()
        turn()
        text("Yes").assertIsSelected()
        text("Done").performClick()
        assertEquals(listOf("start 20", "save true"), rounds.asked)
    }

    @Test
    fun `with three the list has the round's Done and X`() {
        val rounds = open(FakeRounds(RoundState(round = eat().copy(risen = true))), inRange().copy(carbsNeeded = carbsNeeded(), preBolus = pending()))
        gone("Done")
        has("more").performClick()
        text("Ate the 15 g").assertExists()
        rule.mainClock.advanceTimeBy(600)
        text("Done").performClick()
        rule.onNodeWithContentDescription("End round").performClick()
        text("End").performClick()
        assertEquals(listOf("done", "end"), rounds.asked)
    }

    @Test
    fun `carbs asked for with no card are a line of the round's`() {
        open(FakeRounds(RoundState(round = flat())), inRange().copy(forecast = needingCarbs()))
        text("Carbs needed 15 g").assertExists()
        gone("Log")
    }

    @Test
    fun `a round that ends while End round is asked asks no more`() {
        val rounds = open(FakeRounds(RoundState(round = level())))
        rule.onNodeWithContentDescription("End round").performClick()
        rounds.state = RoundState(round = controlIqOn())
        gone("End"); rule.onNode(isDialog()).assertDoesNotExist()
    }

    @Test
    fun `Done, Undo and End do what they say, End only once confirmed`() {
        val rounds = open(FakeRounds(RoundState(round = eat())))
        settle()
        text("Done").performClick()
        rounds.state = RoundState(round = level().copy(undo = true))
        text("15 g logged").assertExists()
        text("Undo").performClick()
        rule.onNodeWithContentDescription("End round").performClick()
        rule.onNode(isDialog()).assertExists()
        assertEquals(listOf("done", "undo"), rounds.asked)
        text("End").performClick()
        assertEquals(listOf("done", "undo", "end"), rounds.asked)
        rounds.state = RoundState(round = controlIqOn())
        rule.onAllNodesWithText("End round").fetchSemanticsNodes().let { assertEquals(0, it.size) }
    }

    @Test
    fun `the bar goes after ten seconds`() {
        val rounds = open(FakeRounds(RoundState(round = level().copy(undo = true))))
        rule.mainClock.advanceTimeBy(9_000)
        text("15 g logged").assertExists()
        rule.mainClock.advanceTimeBy(1_500)
        gone("15 g logged")
        assertEquals(listOf("undo over"), rounds.asked)
    }

    @Test
    fun `Bolus and Log carbs say they end it, on the buttons and in their panels, until step 5`() {
        val rounds = open(FakeRounds(RoundState(round = level())))
        assertEquals(2, rule.onAllNodesWithText("Ends round", useUnmergedTree = true).fetchSemanticsNodes().size)
        text("Log carbs").performClick()
        rule.onNode(hasSetTextAction()).assertExists()
        assertEquals(3, rule.onAllNodesWithText("Ends round", useUnmergedTree = true).fetchSemanticsNodes().size)
        rounds.state = RoundState(round = controlIqOn())
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithText("Ends round", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun `the report slides up by itself once, and Done saves his answer`() {
        val rounds = open(FakeRounds(RoundState(round = controlIqOn(), report = RoundReport(ready = false))))
        gone("Other carbs eaten")
        rounds.state = RoundState(round = controlIqOn(), report = counted().copy(shown = false))
        text("Other carbs eaten").assertExists()
        assertEquals(listOf("shown"), rounds.asked)
        gone("Counted")
        text("Done").assertIsNotEnabled()
        text("No").performClick()
        text("Counted").assertExists()
        text("±20 % → ±18 %").assertExists()
        text("Yes").performClick()
        text("Spoiled").assertExists(); text("Other carbs").assertExists()
        text("No").performClick()
        text("Done").performClick()
        rule.waitForIdle()
        assertEquals(listOf("shown", "save false"), rounds.asked)
        gone("Other carbs eaten")
        text("Counted").assertExists() // on the line
    }

    @Test
    fun `the report waits for Carbs needed`() {
        val rounds = open(FakeRounds(RoundState(round = controlIqOn(), report = counted().copy(shown = false))), inRange().copy(carbsNeeded = carbsNeeded()))
        gone("Other carbs eaten")
        assertEquals(emptyList<String>(), rounds.asked)
        now.state = now.state.copy(carbsNeeded = null)
        text("Other carbs eaten").assertExists()
    }

    @Test
    fun `a report is the line under step 5, which opens it, and is left in full once the round has gone`() {
        val rounds = open(FakeRounds(RoundState(round = controlIqOn(), report = RoundReport(ready = false))))
        rule.onNode(hasText("Report") and hasClickAction()).assertIsNotEnabled()
        rounds.state = RoundState(round = controlIqOn(), report = counted())
        text("Turn Control-IQ on").assertExists(); text("New").assertExists()
        text("Check report").performClick()
        text("Other carbs eaten").assertExists()
        assertEquals("on Now and in the report", 2, rule.onAllNodesWithText("On pump").fetchSemanticsNodes().size)
        rounds.state = RoundState(report = counted())
        text("On").assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        now.state = now.state.copy(preBolus = pending())
        assertTrue("under whatever stands there", top("Pre-bolus") < top("Check report"))
        text("Check report").performClick()
        text("Other carbs eaten").assertExists()
        gone("On pump")
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        now.state = now.state.copy(preBolus = null)
        rule.waitForIdle()
        text("Check report").performClick()
        text("Other carbs eaten").assertExists()
        rule.onNodeWithContentDescription("Now, 1 waiting").assertExists()
        assertEquals(emptyList<String>(), rounds.asked)
    }

    @Test
    fun `the report's band shows the range before as an outline only once the test counts`() {
        val rounds = open(FakeRounds(RoundState(report = counted())))
        text("Check report").performClick()
        text("±20 %").assertExists()
        text("No").performClick()
        text("±20 % → ±18 %").assertExists()
        rounds.state = RoundState(report = counted().copy(before = null, after = null))
        text("No data").assertExists()
    }
}
