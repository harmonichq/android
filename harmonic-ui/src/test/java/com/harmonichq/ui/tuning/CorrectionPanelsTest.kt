package com.harmonichq.ui.tuning

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import com.harmonichq.ui.insights.BasalHeld
import com.harmonichq.ui.insights.BedtimeSwitch
import com.harmonichq.ui.insights.Test as InsightsTest
import com.harmonichq.ui.insights.TestControl
import com.harmonichq.ui.insights.TuningPages
import com.harmonichq.ui.insights.FakeInsights
import com.harmonichq.ui.insights.FakeTuning
import com.harmonichq.ui.insights.InsightsModel
import com.harmonichq.ui.insights.Made
import com.harmonichq.ui.insights.RoundStart
import com.harmonichq.ui.insights.Setting
import com.harmonichq.ui.insights.SettingPage
import com.harmonichq.ui.insights.TuningState
import com.harmonichq.ui.insights.basalHeld
import com.harmonichq.ui.theme.HarmonicTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The overnight correction's panels and its switch, with made-up values. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
class CorrectionPanelsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun text(s: String) = rule.onNodeWithText(s, substring = false)
    private fun shows(s: String) = rule.onAllNodesWithText(s).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `Start is dark until nothing stands in the way and the pump's low alert is on`() {
        val correction = FakeCorrection()
        rule.setContent { CorrectionWired(correction) }
        rule.runOnIdle { CorrectionPanels.of(correction).openStart() }
        text("Pump, under 70").assertExists(); text("Start").assertIsEnabled()
        for (alert in listOf(LowAlert.Off, LowAlert.Unknown)) {
            correction.state = correction.state.copy(lowAlert = alert)
            text(alert.words).assertExists(); text("Start").assertIsNotEnabled()
        }
        correction.state = CorrectionState(lowAlert = LowAlert.On(75), check = StartCheck(0.1, InTheWay("Overnight basal", "Outside range")))
        text("Outside range").assertExists(); text("Pump, under 75").assertExists(); text("Start").assertIsNotEnabled()
        correction.state = CorrectionState(lowAlert = LowAlert.On(70), check = StartCheck(0.1, null))
        correction.state = correction.state.copy(otherRuns = true)
        text("Start").assertIsNotEnabled()
        correction.state = correction.state.copy(otherRuns = false)
        text("Start").performClick(); rule.waitForIdle()
        assertEquals(listOf("start"), correction.asked)
        rule.onNodeWithContentDescription("Home, 1 waiting").assertIsSelected()
        assertFalse(correction.state.startable)
    }

    @Test
    fun `the report counts on his No, and Yes spoils it`() {
        val correction = FakeCorrection(CorrectionState(round = correctionOn(), report = countedCorrection()))
        rule.setContent { CorrectionWired(correction) }
        rule.runOnIdle { CorrectionPanels.of(correction).openReport() }
        text("Done").assertIsNotEnabled()
        assertFalse(shows("Counted"))
        text("Yes").performClick()
        text("Spoiled").assertExists(); assertTrue(rule.onAllNodesWithText("Carbs eaten").fetchSemanticsNodes().size == 2)
        text("No").performClick()
        text("Counted").assertExists(); assertEquals("on Now and in the report", 2, rule.onAllNodesWithText("Turn Control-IQ on").fetchSemanticsNodes().size)
        text("Done").performScrollTo().performClick()
        assertEquals(listOf("save false"), correction.asked)
    }

    @Test
    fun `a spoiled one asks nothing`() {
        val correction = FakeCorrection(CorrectionState(report = spoiledCorrection()))
        rule.setContent { CorrectionWired(correction) }
        rule.runOnIdle { CorrectionPanels.of(correction).openReport() }
        text("Spoiled").assertExists(); text("3 of 4").assertExists()
        assertFalse(shows("Carbs eaten")); assertFalse(shows("Turn Control-IQ on"))
        text("Done").performClick()
        assertEquals(listOf("save null"), correction.asked)
    }

    @Test
    fun `the switch is not on Correction factor's page unless it is passed, and is dark until the basal has been tested`() {
        val correction = FakeCorrection()
        var held = BasalHeld.NotTested
        fun switch() = correction.bedtimeSwitch(held)
        assertFalse(switch().enabled); assertEquals("After 2 overnight tests", switch().under)
        held = BasalHeld.OutsideRange
        assertTrue(switch().enabled); assertEquals("Overnight basal outside range", switch().under)
        held = BasalHeld.Known
        assertTrue(switch().enabled); assertEquals("At bedtime", switch().under)
        rule.setContent { CorrectionPage(switch()) }
        rule.atBedtime("overnight correction").performClick()
        assertEquals(listOf("ask true"), correction.asked)
        held = BasalHeld.NotTested
        assertTrue("one that is on can be turned off", switch().enabled)
    }

    @Test
    fun `without the switch the page has only its test by day`() {
        rule.setContent { CorrectionPage(null) }
        text("Carb-rise test").assertExists()
        assertFalse(shows("Overnight correction"))
    }

    @Test
    fun `a stronger factor the nights alone ask for says so, and for which hours`() {
        var state by mutableStateOf(Made.everySource)
        rule.setContent { CorrectionPage(null, state) }
        assertFalse(shows("Only with overnight corrections"))
        state = state.copy(strongerWaits = listOf(0 to 1440))
        rule.waitForIdle()
        listOf("Stronger factor", "Only with overnight corrections").forEach { text(it).assertExists() }
        state = state.copy(strongerWaits = listOf(720 to 1440))
        rule.waitForIdle()
        text("Stronger factor 12 PM to 12 AM").assertExists()
    }

    @Test
    fun `the overnight basal is held by two nights, and every rate inside the range`() {
        val model = InsightsModel.of(Made.severalMoves)
        val held = Made.everySource.copy(testNights = Made.testNights(0.85, 0.85), nightsHold = true)
        fun at(rate: Double) = basalHeld(model, held.copy(programmed = listOf(Made.lockProfile.first().copy(startMinutes = 0, basalMilliunits = (rate * 1000).toInt()))))
        assertEquals(BasalHeld.Known, at(0.85))
        assertEquals(BasalHeld.OutsideRange, at(1.6))
        assertEquals(BasalHeld.OutsideRange, at(0.3))
        assertEquals(BasalHeld.NotTested, basalHeld(model, held.copy(nightsHold = false)))
        assertEquals("with no range at all", BasalHeld.OutsideRange, basalHeld(null, held.copy(testNights = emptyList())))
        assertEquals("with no profile read", BasalHeld.OutsideRange, basalHeld(model, held.copy(programmed = emptyList())))
    }

    @Test
    fun `the words of each step`() {
        fun CorrectionNow.progress() = notes.joinToString(" · ") { it.words }.ifEmpty { null }
        fun CorrectionNow.words() = listOf(title, says, progress())
        assertEquals(listOf("Overnight correction · Step 1 of 4", "Bolus the correction", null), correctionBolus().words())
        assertEquals(listOf("Overnight correction · Step 2 of 4", "Turn Control-IQ off", null), correctionOff().words())
        assertEquals(listOf("Overnight correction · Step 3 of 4", "Waiting for morning", "3 of 7 h · Drop 74 mg/dL"), correctionMorning().words())
        assertEquals(listOf("Overnight correction · Step 4 of 4", "Turn Control-IQ on", null), correctionOn().words())
        assertEquals("0 of 7 h", correctionMorning().copy(hours = 0 to 7, drop = null).progress())
        assertEquals("0 of 7 h · Drop −4 mg/dL", correctionMorning().copy(hours = 0 to 7, drop = -4).progress())
        assertEquals(listOf(true, true, false, true), listOf(correctionBolus(), correctionOff(), correctionMorning(), correctionOn()).map { it.asks })
        assertNull(correctionBolus().warning)
        assertFalse("the offer waits for nothing", CorrectionState(offered = true).waiting)
    }
}

/** Correction factor's page with its test by day, and [switch]. */
@androidx.compose.runtime.Composable
fun CorrectionPage(switch: BedtimeSwitch?, state: TuningState = Made.everySource) = HarmonicTheme {
    SettingPage(
        Setting.CorrectionFactor, FakeInsights(Made.severalMoves), FakeTuning(state),
        listOfNotNull(InsightsTest.CarbRise to TestControl(RoundStart(true) {}), switch?.let { InsightsTest.NightCorrection to TestControl(switch = it) }).toMap(), TuningPages(), onBack = {},
    )
}
