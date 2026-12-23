package com.harmonichq.ui.overview

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.Made
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Overview tab, driven through the shell as he would use it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class OverviewScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun open(overview: FakeOverview) {
        rule.setContent { HarmonicApp(pump = FakePump(Made.connected), overview = overview) }
        rule.onNodeWithContentDescription("Overview").performClick()
    }

    private fun shows(text: String) = rule.onNodeWithText(text, substring = true).assertExists()
    private fun hides(text: String) = rule.onNodeWithText(text, substring = true).assertDoesNotExist()

    @Test
    fun opensOnFourteenDaysAsTheEngineAnswered() {
        open(FakeOverview())
        rule.onNodeWithText("14 days").assertIsSelected()
        shows("May 11 to 25")
        shows("77.1")
        // 54–69 is under 70 less under 54: 2.6 − 1.0.
        shows("1.6 %")
        // Mean 143.6 against 156.0 before: ▼ 12.
        shows("144")
        rule.onNodeWithText("12").assertExists()
    }

    @Test
    fun mealSizeShowsClimbAndAtThreeHoursWithTheirMiddleHalf() {
        open(FakeOverview())
        shows("25–75%")
        shows("At 3 h")
        // At 3 h read from fewer meals than the size counts says so.
        shows("55 of 75 meals")
        shows("1 of 6 meals")
        // Dropped with the website's card (ADR 602).
        hides("Peak at")
        hides("10–90%")
    }

    @Test
    fun theWorkingMarkFollowsTheEngineAndGoesWhenTheAnswersLand() {
        val overview = FakeOverview(emptyMap()).apply { updating = true }
        open(overview)
        shows("Processing data")
        hides("Updating")
        // The first answers land while newer ones are still worked out: the small mark, over them.
        overview.answers.putAll(MadeOverview.all)
        shows("77.1")
        hides("Processing data")
        shows("Updating")
        overview.updating = false
        hides("Updating")
        // With no answers and nothing being worked out (an empty store), the page stays as it was.
        overview.answers.clear()
        hides("Processing data")
    }

    @Test
    fun aBasalEstimateStillBeingWorkedOutIsNotNoData() {
        val fourteen = MadeOverview.answer(Window.Days14)
        val overview = FakeOverview(mapOf(Window.Days14 to fourteen.copy(basal = null))).apply { updating = true }
        open(overview)
        shows("Processing data")
        hides("No data")
        val below = rule.onNodeWithText("Climb by meal size").fetchSemanticsNode().positionInRoot
        overview.answers[Window.Days14] = fourteen
        hides("Processing data")
        // The chart takes the mark's place: the card under it has not moved.
        assertEquals(below, rule.onNodeWithText("Climb by meal size").fetchSemanticsNode().positionInRoot)
        overview.answers[Window.Days14] = fourteen.copy(basal = emptyList())
        shows("No data")
    }

    @Test
    fun switchingWindowsShowsThatWindowAtOnceWithoutAskingAgain() {
        val overview = FakeOverview()
        open(overview)
        rule.waitForIdle()
        val asked = overview.refreshes
        rule.onNodeWithText("30 days").performClick()
        shows("74.3")
        shows("Apr 25 to May 25")
        hides("77.1")
        rule.onNodeWithText("90 days").performClick()
        shows("71.8")
        rule.onNodeWithText("14 days").performClick()
        shows("77.1")
        assertEquals(asked, overview.refreshes)
    }

    @Test
    fun aWindowKeepsItsLastAnswerUntilTheNewOneLands() {
        val overview = FakeOverview()
        open(overview)
        shows("77.1")
        val fourteen = MadeOverview.answer(Window.Days14)
        overview.answers[Window.Days14] = fourteen.copy(outcomes = fourteen.outcomes.copy(metrics = fourteen.outcomes.metrics.copy(tir = 78.4)))
        shows("78.4")
        hides("77.1")
    }

    @Test
    fun opensAndComesBackToTheFrontAskingTheEngineAgain() {
        val overview = FakeOverview()
        open(overview)
        rule.waitForIdle()
        assertEquals(1, overview.refreshes)
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
        assertEquals(2, overview.refreshes)
    }

    @Test
    fun theChosenWindowStaysWhenHeLeavesTheTabAndComesBack() {
        open(FakeOverview())
        rule.onNodeWithText("90 days").performClick()
        rule.onNodeWithContentDescription("Now").performClick()
        rule.onNodeWithContentDescription("Overview").performClick()
        rule.onNodeWithText("90 days").assertIsSelected()
        shows("71.8")
    }
}
