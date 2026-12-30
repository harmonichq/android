package com.harmonichq.ui.tuning

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.inRange
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The carb-rise test's start panel in the app, over a made-up round. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class StartPanelTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var now: FakeNow

    private fun open(rounds: FakeRounds, state: NowState = inRange()): FakeRounds {
        now = FakeNow(state)
        rule.setContent { StartWired(rounds, now) }
        return rounds
    }

    private fun text(words: String) = rule.onNodeWithText(words)
    private fun gone(words: String) = rule.onAllNodesWithText(words).fetchSemanticsNodes().let { assertEquals(words, 0, it.size) }

    @Test
    fun `Start opens the panel, and its Start goes to Now, which the row then opens`() {
        val rounds = open(FakeRounds())
        rule.toPage()
        rule.start().performClick()
        rule.inPanel("20 g").performClick()
        rule.inPanel("Start").performClick()
        rule.waitForIdle()
        assertEquals(listOf("start 20"), rounds.asked)
        rule.onNodeWithContentDescription("Home, 1 waiting").assertIsSelected()
        rule.onNodeWithContentDescription("Insights").performClick() // still on the page he left
        rule.onNodeWithText("On Home").assertExists()
    }

    @Test
    fun `Start is dark while something is in the way, or the pump has not said what is on board`() {
        val rounds = open(FakeRounds(RoundState(check = StartCheck(0.0, InTheWay.bloodSugar(64)))))
        rule.toPage()
        rule.start().performClick()
        text("Blood sugar").assertExists(); text("64").assertExists(); gone("On board")
        rule.inPanel("Start").assertIsNotEnabled()
        rounds.state = RoundState(check = StartCheck(null, null))
        rule.inPanel("Start").assertIsNotEnabled()
        rounds.state = RoundState(check = StartCheck(0.0, null))
        rule.inPanel("Start").assertIsEnabled()
    }
}
