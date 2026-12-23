package com.harmonichq.ui.insights

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.geometry.Offset
import com.harmonichq.ui.tuning.FakeRounds
import com.harmonichq.ui.tuning.RoundState
import com.harmonichq.ui.tuning.counted
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Insights and the watched change, driven through the shell as he would use them. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class InsightsScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun open(link: FakeInsights) {
        rule.setContent { HarmonicApp(insights = link, tuning = FakeTuning()) }
        rule.onNodeWithContentDescription("Insights").performClick()
    }

    /** From Patterns, which it opens on. */
    private fun toTuning() = rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()

    /** Down the list to what has [text]. */
    private fun to(text: String) = rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true) or hasAnyDescendant(hasText(text, substring = true)))

    @Test
    fun thePatternsFollowTheEnginesOrderAndLeaveOutWhatItDidNotQueue() {
        val titles = InsightsModel.of(Made.settingFirst).patterns.map { it.title }
        assertEquals(listOf("Highs after meals", "Highs after treating lows", "Lows after meals", "Lows after correcting highs"), titles)
        assertEquals(listOf("Highs after meals", "Highs after treating lows", "Lows after correcting highs"), InsightsModel.of(Made.withLists).patterns.map { it.title })
    }

    @Test
    fun theFirstPatternIsOpenAndARowOpensInItsPlace() {
        open(FakeInsights(Made.patternFirst))
        to("43 of 137 meals")
        rule.onNodeWithText("43 of 137 meals").assertExists()
        to("Lows after meals")
        rule.onNodeWithText("Lows after meals").performClick()
        // The open one closes to its row; the tapped one shows its chart.
        rule.onNodeWithContentDescription("Lows after meals, against Typical").assertExists()
        rule.onNodeWithContentDescription("Highs after meals, against Typical").assertDoesNotExist()
        rule.onNodeWithContentDescription("Close").performClick()
        rule.onNodeWithContentDescription("Lows after meals, against Typical").assertDoesNotExist()
    }

    @Test
    fun aRowPrintsThePeakLevelWithItsRiseOverTypical() {
        open(FakeInsights(Made.patternFirst))
        // Highs after treating lows peaks at 247, 83 over Typical's 164.
        to("Lows after meals")
        rule.onNodeWithText("247").assertExists()
        rule.onNodeWithText("▲ 83").assertExists()
        rule.onNodeWithText("▼ 68").assertExists()
    }

    @Test
    fun doneTellsTheEngineAndChangesNothingElse() {
        val link = FakeInsights(Made.settingFirst)
        open(link)
        toTuning()
        rule.onNodeWithText("Done").performClick()
        assertEquals(listOf("done setting:basal_rate"), link.writes)
    }

    @Test
    fun theWatchedCardOpensTheChangeAndBackReturns() {
        open(FakeInsights(Made.patternFirst))
        rule.onNodeWithContentDescription("Watched change").assertDoesNotExist()
        toTuning()
        rule.onNodeWithContentDescription("Watched change").performClick()
        rule.onNodeWithText("In range").assertExists()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Tuning").assertIsSelected()
        rule.onNodeWithContentDescription("Watched change").assertExists()
    }

    @Test
    fun endTrialShowsOnlyOnceTheEngineAcceptsIt() {
        val link = FakeInsights(Made.patternFirst)
        open(link)
        toTuning()
        rule.onNodeWithContentDescription("Watched change").performClick()
        rule.onNodeWithText("End Trial").assertDoesNotExist()
        link.answers = Made.matured
        rule.onNodeWithText("End Trial").performScrollTo().performClick()
        assertEquals(listOf("end basal_rate-02-00-20261111000000"), link.writes)
    }

    @Test
    fun nothingWatchedHasNoCard() {
        open(FakeInsights(Made.settingFirst))
        toTuning()
        rule.onNodeWithContentDescription("Watched change").assertDoesNotExist()
    }

    @Test
    fun theLastAnswersStayWhileNewOnesAreRead() {
        val link = FakeInsights(Made.patternFirst)
        open(link)
        rule.waitForIdle()
        assertTrue(link.refreshes > 0)
        rule.onNodeWithText("43 of 137 meals").assertExists()
        link.answers = Made.settingFirst
        rule.onNodeWithText("41 of 136 meals").assertExists()
        toTuning()
        rule.onNodeWithText("Done").assertExists()
    }

    @Test
    fun swipingAPatternLeftSnoozesItAndUndoRestoresIt() {
        val link = FakeInsights(Made.patternFirst)
        open(link)
        to("Lows after meals")
        rule.onNodeWithText("Lows after meals").performTouchInput { swipeLeft() }
        rule.waitForIdle()
        assertEquals(listOf("snooze pattern:lows_after_meals"), link.writes)
        rule.onNodeWithText("Lows after meals").assertDoesNotExist()
        rule.onNodeWithText("Snoozed until Dec 31").assertExists()
        rule.onNodeWithText("Patterns").assertIsSelected()
        rule.onNodeWithText("Undo").performClick()
        assertEquals("restore pattern:lows_after_meals", link.writes.last())
        rule.onNodeWithText("Lows after meals").assertExists()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun snoozeIsAnActionForAScreenReader() {
        val link = FakeInsights(Made.patternFirst)
        open(link)
        to("Lows after meals")
        rule.onNode(hasText("Lows after meals").and(hasClickAction())).assertExists()
        rule.onAllNodes(hasAnyDescendant(hasText("Lows after meals")).and(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)))
            .onFirst().performCustomAccessibilityActionWithLabel("Snooze")
        assertEquals(listOf("snooze pattern:lows_after_meals"), link.writes)
    }

    @Test
    fun previousListsEveryEarlierTrialNewestFirstWithItsResult() {
        open(FakeInsights(Made.withLists))
        toTuning()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Previous"))
        rule.onNodeWithText("Previous").performClick()
        val dates = listOf("0.95 → 0.85 U/h · Oct 14", "9.0 → 8.0 g/U · Sep 20", "1.25 → 1.40 U/h · Sep 2")
        val tops = dates.map { rule.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
        listOf("Better", "Unclear", "Worse").forEach { rule.onNodeWithText(it).assertExists() }
    }

    @Test
    fun restoreSendsTheSuggestionBackAndLeavesAnEmptySnoozedPage() {
        val link = FakeInsights(Made.withLists)
        open(link)
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Snoozed"))
        rule.onNodeWithText("Snoozed").performClick()
        rule.onNodeWithText("Until Dec 31").assertExists()
        rule.onNodeWithText("Restore").performClick()
        assertEquals(listOf("restore pattern:lows_after_meals"), link.writes)
        rule.onNodeWithText("Lows after meals").assertExists()
        rule.onNodeWithText("Snoozed").assertDoesNotExist()
    }

    @Test
    fun itOpensOnPatternsWithWhatWaitsCountedOnTuningUntilHeIsThere() {
        val rounds = FakeRounds()
        rule.setContent { HarmonicApp(insights = FakeInsights(Made.severalMoves), tuning = FakeTuning(Made.everySource), rounds = rounds) }
        rule.onNodeWithContentDescription("Insights").performClick()
        rule.onNodeWithText("Patterns").assertIsSelected()
        rule.onNodeWithText("Overnight basal").assertDoesNotExist()
        rule.onNodeWithContentDescription("Tuning, 4 waiting").assertExists()
        rounds.state = RoundState(report = counted())
        rule.onNodeWithContentDescription("Tuning, 5 waiting").assertExists()
        rounds.state = RoundState(report = counted().copy(answered = true))
        rule.onNodeWithContentDescription("Tuning, 4 waiting").performClick()
        rule.onNodeWithText("Tuning").assertIsSelected()
        rule.onNodeWithText("Highs after meals").assertDoesNotExist()
        rule.onNodeWithContentDescription("Tuning, 4 waiting").assertDoesNotExist()
    }

    @Test
    fun withNothingWaitingTuningHasNoCount() {
        open(FakeInsights(Made.allAgrees))
        rule.onNodeWithText("Tuning").assertExists()
        rule.onNodeWithContentDescription("waiting", substring = true).assertDoesNotExist()
    }

    @Test
    fun eachSettingIsListedOnceAndItsRowIsTheOneWayIn() {
        open(FakeInsights(Made.settingFirst))
        toTuning()
        listOf("Overnight basal", "Carb ratio", "Correction factor").forEach { rule.onAllNodesWithText(it).assertCountEquals(1) }
        // A tap on Tuning where he is already goes nowhere.
        rule.onNodeWithText("Tuning").performClick()
        rule.onNodeWithContentDescription("Back").assertDoesNotExist()
        rule.onNodeWithText("Carb ratio").performClick()
        rule.onNodeWithText("Everyday meals").assertExists()
    }

    @Test
    fun theTabIsKeptAcrossTheOthersAndOnceBackHasLeftInsights() {
        open(FakeInsights(Made.settingFirst))
        toTuning()
        rule.onNodeWithContentDescription("Day").performClick()
        rule.onNodeWithContentDescription("Insights").performClick()
        rule.onNodeWithText("Tuning").assertIsSelected()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithContentDescription("Now").assertIsSelected()
        rule.onNodeWithContentDescription("Insights").performClick()
        rule.onNodeWithText("Tuning").assertIsSelected()
    }

    @Test
    fun theTabIsKeptWhenThePhoneIsTurnedAndWhenAndroidRestoresTheApp() {
        val saved = StateRestorationTester(rule)
        saved.setContent { HarmonicApp(insights = FakeInsights(Made.settingFirst), tuning = FakeTuning()) }
        rule.onNodeWithContentDescription("Insights").performClick()
        toTuning()
        saved.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Tuning").assertIsSelected()
        rule.onNodeWithText("Overnight basal").assertExists()
    }

    @Test
    fun aSwipeNeverChangesTab() {
        val link = FakeInsights(Made.settingFirst)
        open(link)
        toTuning()
        // Under the last setting: a row's own swipes are its Snooze and its tap.
        val list = rule.onNode(hasScrollToNodeAction())
        list.performTouchInput { swipe(bottomRight - Offset(20f, 20f), bottomLeft + Offset(20f, -20f)) }
        list.performTouchInput { swipe(bottomLeft + Offset(20f, -20f), bottomRight - Offset(20f, 20f)) }
        rule.onNodeWithText("Tuning").assertIsSelected()
        rule.onNodeWithText("Patterns").performClick()
        rule.onNodeWithText("Lows after meals").performTouchInput { swipeRight() }
        rule.onNodeWithText("Patterns").assertIsSelected()
        assertEquals(emptyList<String>(), link.writes)
    }

    @Test
    fun withNoPatternsItSaysNone() {
        val none = Made.settingFirst.copy(guidance = Guidance(Made.settingFirst.guidance.candidates.filter { it.kind != "pattern" }))
        open(FakeInsights(none))
        rule.onNodeWithText("None").assertExists()
    }
}
