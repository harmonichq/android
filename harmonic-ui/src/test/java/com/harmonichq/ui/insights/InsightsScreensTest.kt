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
import androidx.compose.ui.test.getBoundsInRoot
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
    fun theKeyNamesPatternOnlyWhenItsLineIsDrawn() {
        val link = FakeInsights(Made.tooFewForALine)
        open(link)
        rule.onNodeWithText("Typical").assertExists()
        rule.onNodeWithText("Pattern").assertDoesNotExist()
        link.answers = Made.patternFirst
        rule.onNodeWithText("Pattern").assertExists()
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
        rule.onNodeWithText("Basal").performClick()
        rule.onNodeWithText("Done").performScrollTo().performClick()
        assertEquals(listOf("done setting:basal_rate"), link.writes)
    }

    /** To Basal's page, which opens on the hours being watched. */
    private fun toChange() {
        toTuning()
        rule.onNodeWithText("Basal").performClick()
        rule.onNodeWithContentDescription("Watched change").performScrollTo().performClick()
    }

    @Test
    fun theWatchedChangeIsAtItsHoursAndBackReturnsThere() {
        open(FakeInsights(Made.patternFirst))
        toTuning()
        rule.onNodeWithText("Day 6 of 14", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Basal").performClick()
        rule.onNodeWithContentDescription("Watched change").performScrollTo().performClick()
        rule.onNodeWithText("In range").assertExists()
        rule.onNodeWithText("2 to 5 AM").assertExists()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithContentDescription("Watched change").assertExists()
    }

    @Test
    fun endTrialShowsOnlyOnceTheEngineAcceptsItAndThenItsResultIsThere() {
        val link = FakeInsights(Made.patternFirst)
        open(link)
        toChange()
        rule.onNodeWithText("End Trial").assertDoesNotExist()
        link.answers = Made.matured
        rule.onNodeWithText("End Trial").performScrollTo().performClick()
        val id = "basal_rate-02-00-20261111000000"
        assertEquals(listOf("end $id"), link.writes)
        val trial = Made.matured.changes.trials.single()
        link.answers = Made.matured.copy(changes = Changes(trials = listOf(trial.copy(targetMetrics = listOf("tbr"), ending = Ending(listOf(Assessed("tbr", "favorable")))))))
        rule.onNodeWithText("Better").assertExists()
        rule.onNodeWithText("End Trial").assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Changes").performScrollTo().assertExists()
        rule.onNodeWithText("Better").assertExists()
    }

    @Test
    fun aSnoozeThatCouldNotBeSavedIsNotShownAndItsCardIsWhereItWas() {
        val link = FakeInsights(Made.withLists)
        open(link)
        to("Highs after treating lows")
        val was = rule.onNodeWithText("Highs after treating lows").getBoundsInRoot()
        link.saves = false
        repeat(2) {
            rule.onNodeWithText("Highs after treating lows").performTouchInput { swipeLeft() }
            rule.waitForIdle()
            rule.onNodeWithText("Couldn't save").assertExists()
            rule.onNodeWithText("Snoozed until", substring = true).assertDoesNotExist()
            assertEquals("it slides back", was, rule.onNodeWithText("Highs after treating lows").getBoundsInRoot())
        }
        link.saves = true
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Highs after treating lows").performTouchInput { swipeLeft() }
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Snoozed until", substring = true).assertExists()
        rule.onNodeWithText("Couldn't save").assertDoesNotExist()
        // The pattern is not on the page now: the bar says that its Undo was not saved, and has it still.
        link.saves = false
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1_000)
        assertEquals("restore", link.writes.last().substringBefore(" "))
        rule.onNodeWithText("Couldn't save").assertExists()
        link.saves = true
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Undo").assertDoesNotExist()
        rule.onNodeWithText("Couldn't save").assertDoesNotExist()
        assertEquals(was, rule.onNodeWithText("Highs after treating lows").getBoundsInRoot())
    }

    @Test
    fun snoozesThatFailAfterAWhileEachSaySoAndNoneComesBackSwiped() {
        val link = FakeInsights(Made.withLists).also { it.saves = false; it.slow = true }
        open(link)
        val names = listOf("Highs after treating lows", "Lows after correcting highs")
        to(names.last())
        val was = names.map { rule.onNodeWithText(it).getBoundsInRoot() }
        for (name in names) {
            rule.onNodeWithText(name).performTouchInput { swipeLeft() }
            rule.waitForIdle()
            rule.onNodeWithText(name).assertDoesNotExist()
        }
        rule.runOnIdle { link.settle() }
        rule.onAllNodesWithText("Couldn't save").assertCountEquals(2)
        rule.runOnIdle { link.refresh() }
        rule.onNodeWithText("Couldn't save").assertDoesNotExist()
        rule.waitForIdle()
        assertEquals("none is swiped", was, names.map { rule.onNodeWithText(it).getBoundsInRoot() })
    }

    @Test
    fun anUndoThatTakesLongToFailSaysSoInTheBar() {
        val link = FakeInsights(Made.withLists)
        open(link)
        to("Highs after treating lows")
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Highs after treating lows").performTouchInput { swipeLeft() }
        rule.mainClock.advanceTimeBy(1_000)
        link.saves = false
        link.slow = true
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(20_000)
        rule.runOnUiThread { link.settle() }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Couldn't save").assertExists()
        rule.mainClock.advanceTimeBy(7_000)
        rule.onNodeWithText("Undo").assertDoesNotExist()
    }

    @Test
    fun aRestoreOrAnEndThatCouldNotBeSavedSaysSoWhereItWasTapped() {
        val link = FakeInsights(Made.withLists)
        open(link)
        link.saves = false
        to("Snoozed")
        rule.onNodeWithText("Snoozed").performClick()
        rule.onNodeWithText("Couldn't save").assertDoesNotExist()
        rule.onAllNodesWithText("Restore")[0].performClick()
        rule.onNodeWithText("Couldn't save").assertExists()
        rule.onAllNodesWithText("Restore")[0].assertExists()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Couldn't save").assertDoesNotExist()
        link.answers = Made.matured
        toChange()
        rule.onNodeWithText("End Trial").performScrollTo().performClick()
        rule.onNodeWithText("Couldn't save").assertExists()
        rule.onNodeWithText("End Trial").assertExists()
    }

    @Test
    fun nothingWatchedHasNoRow() {
        open(FakeInsights(Made.settingFirst))
        toTuning()
        rule.onNodeWithText("Basal").performClick()
        rule.onNodeWithContentDescription("Watched change").assertDoesNotExist()
        rule.onNodeWithText("Changes").assertDoesNotExist()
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
        rule.onNodeWithText("1.80 → 1.44", useUnmergedTree = true).assertExists()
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
    fun earlierChangesOfTheHoursAreListedNewestFirstWithTheirResult() {
        open(FakeInsights(Made.withLists.copy(changes = Made.withLists.changes.copy(activeId = null, activeKind = null))))
        toTuning()
        rule.onNodeWithText("Basal").performClick()
        val dates = listOf("12 to 2 AM · Oct 14", "5 to 8 AM · Sep 2")
        val tops = dates.map { rule.onNodeWithText(it).performScrollTo(); it }.map { rule.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted(), tops)
        listOf("0.95 → 0.85", "1.25 → 1.40", "Better", "Worse").forEach { rule.onNodeWithText(it).assertExists() }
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
    fun itOpensOnPatternsWithWhatWaitsCountedOnTuning() {
        val link = FakeInsights(Made.severalMoves)
        rule.setContent { HarmonicApp(insights = link, tuning = FakeTuning(Made.everySource)) }
        rule.onNodeWithContentDescription("Insights").performClick()
        rule.onNodeWithText("Patterns").assertIsSelected()
        rule.onNodeWithText("Basal").assertDoesNotExist()
        rule.onNodeWithContentDescription("Tuning, 4 waiting").assertExists()
        link.answers = Made.severalMoves.copy(changes = Made.matured.changes) // one he can end
        rule.onNodeWithContentDescription("Tuning, 5 waiting").performClick()
        rule.onNodeWithContentDescription("Tuning, 5 waiting").assertIsSelected()
        rule.onNodeWithText("Highs after meals").assertDoesNotExist()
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
        listOf("Basal", "Carb ratio", "Correction factor").forEach { rule.onAllNodesWithText(it).assertCountEquals(1) }
        // A tap on Tuning where he is already goes nowhere.
        rule.onNodeWithText("Tuning").performClick()
        rule.onNodeWithContentDescription("Back").assertDoesNotExist()
        rule.onNodeWithText("Carb ratio").performClick()
        rule.onNodeWithText("Meals").assertExists()
    }

    @Test
    fun theTabIsKeptAcrossTheOthersAndOnceBackHasLeftInsights() {
        open(FakeInsights(Made.settingFirst))
        toTuning()
        rule.onNodeWithContentDescription("Glucose").performClick()
        rule.onNodeWithContentDescription("Insights").performClick()
        rule.onNodeWithText("Tuning").assertIsSelected()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithContentDescription("Home").assertIsSelected()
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
        rule.onNodeWithText("Basal").assertExists()
    }

    @Test
    fun aSwipeNeverChangesTab() {
        val link = FakeInsights(Made.settingFirst)
        open(link)
        toTuning()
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
