package com.harmonichq.ui.tuning

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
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

/** The overnight basal round on its setting's page, in its panels and on Bolus, over a made-up round. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class OvernightPanelsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun text(words: String) = rule.onNodeWithText(words)
    private fun shows(words: String) = rule.onAllNodesWithText(words).fetchSemanticsNodes().isNotEmpty()
    private fun open(night: FakeOvernight, rounds: FakeRounds = FakeRounds()) = rule.setContent { NightWired(night, rounds) }
    private fun OvernightNow.progress() = notes.joinToString(" · ") { it.words }
    private fun toPage() { rule.toTuning(); text("Overnight basal").performScrollTo().performClick() }

    @Test
    fun `his switch is on Overnight basal's page, off until he turns it on`() {
        val night = FakeOvernight()
        open(night); toPage()
        val row = text("Ask to test at bedtime").performScrollTo()
        row.assertIsOff().performClick()
        assertEquals(listOf("ask true"), night.asked)
        row.assertIsOn()
        assertFalse("a night starts at bedtime alone", shows("Start test"))
    }

    @Test
    fun `the switch is there only where the app asks for it`() {
        rule.setContent { HarmonicApp(tuning = FakeTuning(Made.noRounds), overnight = FakeOvernight()) }
        toPage()
        assertFalse(shows("Ask to test at bedtime")); assertFalse(shows("Tests"))
    }

    @Test
    fun `Start goes to Now, which asks for him, and the other round's Start is dark`() {
        val night = FakeOvernight()
        open(night); rule.toTuning()
        rule.runOnIdle { OvernightPanels.of(night).openStart() }
        listOf("Off overnight", "Bolus, carbs, Control-IQ on", "0.00 U").forEach { text(it).assertExists() }
        text("Start").performClick()
        rule.waitForIdle()
        assertEquals(listOf("start"), night.asked)
        assertFalse(OvernightPanels.of(night).up)
        rule.onNodeWithContentDescription("Now, 1 waiting").assertIsSelected()
        rule.toTuning()
        text("Start test").performScrollTo().assertIsNotEnabled()
        night.state = night.state.copy(round = morning())
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Now").assertExists()
    }

    @Test
    fun `Start is dark with a reason, before the pump says what is on board, and while a round stands`() {
        val night = FakeOvernight(OvernightState(check = StartCheck(0.0, InTheWay("Low alert", "Off on pump"))))
        open(night)
        rule.runOnIdle { OvernightPanels.of(night).openStart() }
        text("Low alert").assertExists(); text("Off on pump").assertExists()
        assertFalse(shows("On board · 0.00 U"))
        text("Start").assertIsNotEnabled()
        night.state = OvernightState(check = StartCheck(null, null)); text("Start").assertIsNotEnabled()
        night.state = OvernightState(check = StartCheck(0.0, null)); text("Start").assertIsEnabled()
        night.state = night.state.copy(otherRuns = true); text("Start").assertIsNotEnabled()
        night.state = night.state.copy(otherRuns = false, round = nightOn()); text("Start").assertIsNotEnabled()
    }

    @Test
    fun `the report asks about carbs, and No counts it`() {
        val night = FakeOvernight(OvernightState(round = nightOn(), report = countedNight()))
        open(night)
        rule.runOnIdle { OvernightPanels.of(night).openReport() }
        assertFalse(shows("Counted")); text("+12 mg/dL").assertExists(); text("0.89 U/h").assertExists(); text("±26 %").assertExists()
        text("Done").assertIsNotEnabled()
        text("Yes").performClick()
        text("Spoiled").assertExists(); text("Carbs eaten").let { assertTrue(shows("Carbs eaten")) }; text("±26 %").assertExists()
        text("No").performClick()
        text("Counted").assertExists(); text("±26 % → ±21 %").assertExists()
        assertEquals("on Now and in the report", 2, rule.onAllNodesWithText("Turn Control-IQ on").fetchSemanticsNodes().size); text("Off").assertExists()
        text("Done").performClick()
        assertEquals(listOf("save false"), night.asked)
    }

    @Test
    fun `a spoiled report has no question`() {
        val night = FakeOvernight(OvernightState(report = spoiledNight()))
        open(night)
        rule.runOnIdle { OvernightPanels.of(night).openReport() }
        text("Spoiled").assertExists(); text("2 of 3").assertExists()
        assertFalse(shows("Carbs eaten")); assertFalse(shows("Turn Control-IQ on"))
        text("Done").performClick()
        assertEquals(listOf("save null"), night.asked)
    }

    @Test
    fun `from either round's last step Bolus says what Control-IQ is, and is not changed otherwise`() {
        val night = FakeOvernight(OvernightState(round = morning())); val rounds = FakeRounds()
        open(night, rounds)
        text("Bolus").performClick()
        assertFalse(shows("Control-IQ Off"))
        night.state = OvernightState(round = nightOn()); text("Control-IQ Off").assertExists()
        text("Next").assertExists()
        night.state = OvernightState(round = nightOn().copy(controlIq = ControlIq.Unknown)); text("Control-IQ Unknown").assertExists()
        night.state = OvernightState()
        assertFalse(shows("Control-IQ Unknown"))
        rounds.state = RoundState(round = controlIqOn()); text("Control-IQ Off").assertExists()
    }

    @Test
    fun `the words of each step`() {
        assertEquals(listOf("Overnight basal · Step 1 of 3", "Turn Control-IQ off"), nightOff().run { listOf(title, says) })
        assertEquals(listOf("Overnight basal · Step 2 of 3", "Waiting for morning", "3 of 6 h · Drift +6 mg/dL"), morning().run { listOf(title, says, progress()) })
        assertEquals("0 of 6 h · Drift −3 mg/dL", morning().copy(hours = 0 to 6, drift = -3).progress())
        assertEquals("0 of 6 h", morning().copy(hours = 0 to 6, drift = null).progress())
        assertEquals(listOf("Overnight basal · Step 3 of 3", "Turn Control-IQ on", "Control-IQ Off"), nightOn().run { listOf(title, says, warning) })
        assertEquals(listOf(true, false, true), listOf(nightOff(), morning(), nightOn()).map { it.asks })
    }
}
