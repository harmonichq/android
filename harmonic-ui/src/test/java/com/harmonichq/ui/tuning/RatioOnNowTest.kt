package com.harmonichq.ui.tuning

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.carbsNeeded
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.now.pending
import com.harmonichq.ui.now.suggested
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The carb ratio round in Now's slot, and its report, in the app, over a made-up round. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class RatioOnNowTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var now: FakeNow

    private fun open(ratio: CarbRatioState, state: NowState = inRange()): FakeCarbRatio {
        now = FakeNow(state)
        return FakeCarbRatio(ratio).also { rule.setContent { RatioWired(it, now = now) } }
    }

    private fun text(words: String) = rule.onNodeWithText(words)
    private fun has(words: String) = rule.onNodeWithText(words, substring = true).assertExists()
    private fun top(words: String) = text(words).fetchSemanticsNode().boundsInRoot.top
    private fun gone(vararg words: String) = words.forEach { w -> assertEquals(w, 0, rule.onAllNodesWithText(w).fetchSemanticsNodes().size) }
    private fun endsRound() = rule.onAllNodesWithText("Ends round", useUnmergedTree = true).fetchSemanticsNodes().size
    private fun x(name: String) = rule.onNodeWithContentDescription(name)

    @Test
    fun `each step stands in full, with no suggested bolus beside it, and X asks first`() {
        val ratio = open(CarbRatioState(round = ratioOff()), inRange().copy(suggestion = suggested()))
        text(CARB_RATIO).assertExists(); has("Step 1 of 5"); text("Turn Control-IQ off").assertExists(); text("On pump").assertExists()
        gone("Deliver", "Done"); assertEquals(2, endsRound())
        ratio.state = CarbRatioState(round = ratioFlat())
        text("Waiting for steady glucose").assertExists(); text("12 of 30 min").assertExists(); gone("On pump", "Done"); assertEquals(2, endsRound())
        ratio.state = CarbRatioState(round = ratioEat())
        has("Step 3 of 5"); text("Eat 20 g now").assertExists(); assertEquals(2, endsRound())
        rule.mainClock.advanceTimeBy(600)
        text("Done").performClick()
        assertEquals(listOf("done"), ratio.asked)
        ratio.state = CarbRatioState(round = ratioLevel())
        text("Wait to level off").assertExists(); text("1 of 3 h · Change +22 mg/dL").assertExists(); gone("Done"); assertEquals(2, endsRound())
        x("End round").performClick()
        rule.onNode(isDialog()).assertExists()
        text("End").performClick()
        assertEquals(listOf("done", "end"), ratio.asked)
        ratio.state = CarbRatioState(round = ratioOn())
        has("Step 5 of 5"); text("Turn Control-IQ on").assertExists(); text("On pump").assertExists()
        x("End round").assertDoesNotExist()
        assertEquals("nothing ends it now", 0, endsRound())
        ratio.state = CarbRatioState()
        text("Deliver").assertExists()
    }

    @Test
    fun `while it asks for its bolus, Bolus does not say it ends the round, and Log carbs and a pre-bolus do`() {
        val ratio = open(CarbRatioState(round = ratioBolus()))
        text("Bolus and eat 20 g").assertExists(); gone("Done")
        assertEquals("on Log carbs alone", 1, endsRound())
        text("Bolus").performClick()
        assertEquals("not in the panel", 1, endsRound())
        text("Pre-bolus").performClick()
        assertEquals("a pre-bolus", 2, endsRound())
        rule.onAllNodesWithText("Pre-bolus").onLast().performClick()
        ratio.state = CarbRatioState(round = ratioEat())
        rule.waitForIdle()
        assertEquals("a second one", 3, endsRound())
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        ratio.state = CarbRatioState(round = ratioBolus())
        text("Log carbs").performClick()
        rule.waitForIdle()
        assertEquals("on Log carbs and in its panel", 2, endsRound())
    }

    @Test
    fun `under Carbs needed it is a line with no Done, which a tap swaps in`() {
        val ratio = open(CarbRatioState(round = ratioEat().copy(canSayAte = false)), inRange().copy(carbsNeeded = carbsNeeded()))
        text("Low in 25 min").assertExists(); text("Eat 20 g now").assertExists(); gone("Done"); x("End round").assertDoesNotExist()
        text("Eat 20 g now").performClick()
        gone("Done"); text("Carbs needed ·").assertExists(); x("End round").assertExists()
        ratio.state = CarbRatioState(round = ratioLevel())
        text("Carbs needed ·").performClick()
        text("Carb ratio ·").assertExists(); text("Step 4").assertExists(); text("1 of 3 h").assertExists(); gone("Wait to level off")
        ratio.state = CarbRatioState(round = ratioOn())
        text("Turn Control-IQ on").assertExists(); assertTrue(top("Low in 25 min") < top("Turn Control-IQ on"))
    }

    @Test
    fun `with three the list has its X`() {
        val ratio = open(CarbRatioState(round = ratioLevel()), inRange().copy(carbsNeeded = carbsNeeded(), preBolus = pending()))
        x("End round").assertDoesNotExist()
        has("more").performClick()
        x("End round").performClick()
        text("End").performClick()
        assertEquals(listOf("end"), ratio.asked)
    }

    @Test
    fun `notifications off is on the card at every step`() {
        val ratio = open(CarbRatioState())
        for (round in listOf(ratioOff(), ratioFlat(), ratioBolus(), ratioEat(), ratioLevel(), ratioOn())) {
            ratio.state = CarbRatioState(round = round.copy(notificationsOff = true))
            has("Notifications off")
        }
    }

    @Test
    fun `the report slides up by itself once, when nothing comes first, and stays a line until it is answered`() {
        val ratio = open(CarbRatioState(round = ratioOn(), report = CarbRatioReport(ready = false)), inRange().copy(carbsNeeded = carbsNeeded()))
        ratio.state = CarbRatioState(round = ratioOn(), report = countedRatio().copy(shown = false))
        rule.waitForIdle()
        gone("Other carbs eaten")
        now.state = inRange()
        text("Other carbs eaten").assertExists()
        assertEquals(listOf("shown"), ratio.asked)
        text("Done").assertIsNotEnabled()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        text("Carb ratio ·").assertExists()
        ratio.state = CarbRatioState(report = countedRatio())
        x("Home, 1 waiting").assertIsSelected()
        text("Check report").performClick()
        text("No").performClick(); text("Done").performClick()
        rule.waitForIdle()
        assertEquals(listOf("shown", "save false"), ratio.asked)
        gone("Other carbs eaten")
    }
}
