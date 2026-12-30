package com.harmonichq.ui.tuning

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.insights.FakeTuning
import com.harmonichq.ui.insights.Made
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The carb ratio round on its setting's page, in its panels and on Bolus, over a made-up round. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class CarbRatioPanelsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun text(words: String) = rule.onNodeWithText(words)
    private fun shows(words: String) = rule.onAllNodesWithText(words).fetchSemanticsNodes().isNotEmpty()
    private fun toPage() = rule.toPage("Carb ratio")

    @Test
    fun `Start on its page opens the panel on the grams he keeps, which it keeps, and Start goes to Now`() {
        val ratio = FakeCarbRatio(); val tuning = FakeTuning(Made.everySource)
        rule.setContent { RatioWired(ratio, tuning = tuning) }
        toPage()
        rule.start("ratio test").performClick()
        text("20 g").assertIsSelected()
        text("15 g").performClick()
        assertEquals(listOf("ratio carbs 15"), tuning.writes)
        listOf("Fast carbs only", "About 3 h 30 min", "Off until the end", "Second bolus, other carbs, Control-IQ on", "0.00 U").forEach { rule.onNode(hasTextExactly(it)).assertExists() }
        rule.inPanel("Start").performClick()
        rule.waitForIdle()
        assertEquals(listOf("start 15"), ratio.asked)
        assertFalse(CarbRatioPanels.of(ratio).up)
        rule.onNodeWithContentDescription("Home, 1 waiting").assertIsSelected()
        ratio.state = ratio.state.copy(round = ratioLevel())
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Home").assertExists()
    }

    @Test
    fun `each round darkens the other's Start, and its own leads to Now`() {
        val ratio = FakeCarbRatio(); val rounds = FakeRounds(); val night = FakeOvernight()
        rule.setContent { RatioWired(ratio, rounds, night) }
        rule.toTuning()
        /** What each has at the end of its row: Start, lit or dark, or On Now. */
        fun starts(ratioTest: Boolean?, carbRise: Boolean?) = listOf(Triple("Carb ratio", "ratio test", ratioTest), Triple("Correction factor", "carb-rise test", carbRise)).forEach { (setting, test, lit) ->
            text(setting).performScrollTo().performClick()
            when (lit) { null -> text("On Home").assertExists(); true -> rule.start(test).assertIsEnabled(); false -> rule.start(test).assertIsNotEnabled() }
            rule.onNodeWithContentDescription("Back").performClick()
        }
        starts(true, true)
        ratio.state = ratio.state.copy(round = ratioLevel()); starts(null, false)
        ratio.state = CarbRatioState(report = countedRatio()); starts(false, false)
        ratio.state = CarbRatioState(); starts(true, true)
        rounds.state = RoundState(round = controlIqOn()); starts(false, null)
        rounds.state = RoundState(); night.state = OvernightState(round = morning()); starts(false, false)
    }

    @Test
    fun `a report he answers goes back to the page its test was started on, but stays on Now while Control-IQ is off`() {
        val ratio = FakeCarbRatio()
        rule.setContent { RatioWired(ratio) }
        toPage()
        fun run(round: CarbRatioNow?) {
            rule.start("ratio test").performClick()
            rule.inPanel("Start").performClick()
            rule.waitForIdle()
            ratio.state = CarbRatioState(round = round, report = countedRatio(), check = StartCheck(0.0, null))
            rule.runOnIdle { CarbRatioPanels.of(ratio).openReport() }
            text("No").performClick()
            text("Done").performClick()
            rule.waitForIdle()
        }
        run(null)
        rule.onNodeWithContentDescription("Insights").assertIsSelected()
        text("Ratio test").assertExists()
        ratio.state = CarbRatioState(check = StartCheck(0.0, null))
        run(ratioOn())
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Home", substring = true) and androidx.compose.ui.test.isSelectable()).assertIsSelected()
    }

    @Test
    fun `without startsCarbRatio there is no test to start`() {
        rule.setContent { HarmonicApp(tuning = FakeTuning(Made.everySource), carbRatio = FakeCarbRatio()) }
        toPage()
        assertFalse(shows("Start")); assertFalse(shows("Ratio test"))
    }

    @Test
    fun `Start is dark with a reason, and before the pump says what is on board`() {
        val ratio = FakeCarbRatio(CarbRatioState(check = StartCheck(0.0, InTheWay("Last carbs", "50 min ago"))))
        rule.setContent { RatioWired(ratio) }
        rule.runOnIdle { CarbRatioPanels.of(ratio).openStart(20) }
        text("Last carbs").assertExists(); text("50 min ago").assertExists()
        text("Start").assertIsNotEnabled()
        ratio.state = CarbRatioState(check = StartCheck(null, null)); text("Start").assertIsNotEnabled()
        ratio.state = CarbRatioState(check = StartCheck(0.0, null)); text("Start").assertIsEnabled()
        ratio.state = ratio.state.copy(otherRuns = true); text("Start").assertIsNotEnabled()
        ratio.state = ratio.state.copy(otherRuns = false, round = ratioOn()); text("Start").assertIsNotEnabled()
    }

    @Test
    fun `the report asks about other carbs, and No counts it`() {
        val ratio = FakeCarbRatio(CarbRatioState(round = ratioOn(), report = countedRatio()))
        rule.setContent { RatioWired(ratio) }
        rule.runOnIdle { CarbRatioPanels.of(ratio).openReport() }
        assertFalse(shows("Counted"))
        listOf("118 mg/dL", "131 mg/dL", "8.8 g/U", "Fast carbs only", "±17 %").forEach { text(it).assertExists() }
        text("Done").assertIsNotEnabled()
        text("Yes").performClick()
        text("Spoiled").assertExists(); text("Other carbs").assertExists(); text("4 of 5").assertExists()
        text("No").performClick()
        text("Counted").assertExists(); assertTrue(rule.onAllNodesWithText("±17 % → ±", substring = true).fetchSemanticsNodes().isNotEmpty() || shows("±17 %"))
        assertEquals("on the card and in the report", 2, rule.onAllNodesWithText("Turn Control-IQ on").fetchSemanticsNodes().size); text("Off").assertExists()
        text("Done").performClick()
        assertEquals(listOf("save false"), ratio.asked)
    }

    @Test
    fun `a spoiled report has no question`() {
        val ratio = FakeCarbRatio(CarbRatioState(report = spoiledRatio()))
        rule.setContent { RatioWired(ratio) }
        rule.runOnIdle { CarbRatioPanels.of(ratio).openReport() }
        text("Spoiled").assertExists(); text("4 of 5").assertExists()
        assertFalse(shows("Other carbs eaten")); assertFalse(shows("Turn Control-IQ on"))
        text("Done").performClick()
        assertEquals(listOf("save null"), ratio.asked)
    }

    @Test
    fun `from its last step Bolus says what Control-IQ is`() {
        val ratio = FakeCarbRatio(CarbRatioState(round = ratioBolus()))
        rule.setContent { RatioWired(ratio) }
        text("Bolus").performClick()
        assertFalse(shows("Control-IQ Off"))
        ratio.state = CarbRatioState(round = ratioOn()); text("Control-IQ Off").assertExists()
        ratio.state = CarbRatioState(); assertFalse(shows("Control-IQ Off"))
    }

    @Test
    fun `the words of each step`() {
        fun CarbRatioNow.words() = listOf(title, says, notes.map { it.words })
        assertEquals(listOf("Carb ratio · Step 1 of 5", "Turn Control-IQ off", emptyList<String>()), ratioOff().words())
        assertEquals(listOf("Carb ratio · Step 2 of 5", "Waiting for steady glucose", listOf("12 of 30 min")), ratioFlat().words())
        assertEquals(listOf("Carb ratio · Step 3 of 5", "Bolus and eat 20 g", emptyList<String>()), ratioBolus().words())
        assertEquals(listOf("Carb ratio · Step 3 of 5", "Eat 20 g now", emptyList<String>()), ratioEat().words())
        assertEquals(listOf("Carb ratio · Step 4 of 5", "Wait to level off", listOf("1 of 3 h", "Change +22 mg/dL")), ratioLevel().words())
        assertEquals("0 of 3 h", ratioLevel().copy(sinceBolus = 59).brief!!.words)
        assertEquals(listOf("Carb ratio · Step 5 of 5", "Turn Control-IQ on", emptyList<String>()), ratioOn().words())
        assertEquals(listOf(true, false, true, true, false, true), listOf(ratioOff(), ratioFlat(), ratioBolus(), ratioEat(), ratioLevel(), ratioOn()).map { it.asks })
        ratioFlat().copy(notToday = true).run { assertTrue(asks); assertEquals("Not today", brief!!.words) }
    }
}
