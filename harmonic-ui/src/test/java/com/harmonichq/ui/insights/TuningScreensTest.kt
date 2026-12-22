package com.harmonichq.ui.insights

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Tuning on Insights and its page, driven through the shell as he would use them (docs/design/tuning.md). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class TuningScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun open(insights: FakeInsights, tuning: FakeTuning = FakeTuning(), start: RoundStart? = null) {
        rule.setContent { HarmonicApp(insights = insights, tuning = tuning, carbRiseTest = start) }
        rule.onNodeWithContentDescription("Insights").performClick()
    }

    private fun settings(answers: InsightsAnswers?, state: TuningState = Made.rounds()) = tuning(answers?.let(InsightsModel::of), state)

    @Test
    fun theBarIsFullAtTenPercentAndAQuarterAtTwenty() {
        assertEquals(listOf(0f, 0.25f, 1f, 1f), listOf(null, 20.0, 10.0, 4.0).map(::barFill))
        assertEquals("a range half as wide as its value either way", 50.0, Estimate(2.0, 1.0, 3.0).margin!!, 0.0)
    }

    @Test
    fun aSuggestionFromHistoryShowsWhenTheEngineQueuesIt() {
        assertEquals(listOf(1, 0, 0), settings(Made.settingFirst).map { it.suggestions.size })
        // The engine did not queue this one; what it measured still stands, and nothing is said of it.
        val quiet = settings(Made.patternFirst)[0]
        assertTrue(quiet.suggestions.isEmpty() && quiet.range != null)
        assertFalse(quiet.looksRight)
    }

    @Test
    fun aLowerBasalForRecurringLowsShowsWithNoNightsToMeasure() {
        val basal = settings(Made.lowerForLows)[0]
        val answered = settings(Made.lowerForLowsAnswered)[0]
        assertTrue(answered.suggestions.isEmpty())
        assertFalse("the other half hours agree, but these still ask for a move", basal.looksRight || answered.looksRight)
        assertEquals("a half hour with no nights has no share in the figure", listOf("1.76", "30 nights"), listOf(basal.measuredText, basal.evidence))
        assertEquals(listOf(1.62, 1.9), listOf(basal.range!!.lo, basal.range!!.hi))
        open(FakeInsights(Made.lowerForLows))
        rule.onNodeWithText("1.44 U/h", substring = true).assertExists()
        rule.onNodeWithText("4 to 7:30 AM").performClick()
        rule.onNodeWithContentDescription("Nights, against the estimate").assertDoesNotExist()
        listOf("Estimate", "Range").forEach { rule.onNodeWithText(it).assertDoesNotExist() }
        rule.onNodeWithText("Nights").assertExists()
        rule.onNodeWithText("Done").assertExists()
        rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Suggested 1.44").assertExists()
    }

    @Test
    fun aRunWhoseFirstHalfHourHasNoNightsShowsTheEvidenceOfOneThatHas() {
        val s = settings(Made.lowerPartMeasured)[0].suggestions.single()
        assertEquals(listOf(240, 450, 25), listOf(s.startMin, s.endMin, s.count))
        assertEquals(0.9635, s.estimate!!.value, 0.0)
    }

    @Test
    fun aSuggestionWithNothingMeasuredStandsOverNoData() {
        val basal = settings(Made.onlyLows)[0]
        assertEquals(1, basal.suggestions.size)
        assertTrue(basal.range == null && basal.measuredText == null && !basal.looksRight)
    }

    @Test
    fun aPartWithTooFewMealsIsNotServedAndASettingWithNoOtherReadsNoData() {
        open(FakeInsights(Made.allAgrees.copy(analyze = Made.allAgrees.analyze.copy(icBlocks = emptyList()))))
        rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()
        rule.onNodeWithText("No data").assertExists()
    }

    @Test
    fun aPartMeasuredAsZeroAmongOthersShowsTheirWholeSpanAndAnEmptyBar() {
        val basal = settings(Made.oneHalfHourAtZero)[0]
        assertEquals(listOf(0.0, 1.9), listOf(basal.range!!.lo, basal.range!!.hi))
        assertEquals(0f, barFill(basal.range!!.margin))
        open(FakeInsights(Made.oneHalfHourAtZero))
        rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()
        rule.onNodeWithText("0.00 to 1.90").assertExists()
        rule.onNodeWithText("30 nights").assertExists() // with no ± before it
    }

    @Test
    fun aSettingThatAgreesWithThePumpHasItsValueAndLooksRight() {
        val (basal, ratio) = settings(Made.allAgrees)
        assertEquals(listOf("1.76", "9.6"), listOf(basal, ratio).map { it.measuredText })
        assertEquals(listOf("30 nights", "34 meals"), listOf(basal, ratio).map { it.evidence })
        assertTrue(basal.looksRight && ratio.looksRight)
        assertFalse("another carb ratio was programmed since", settings(Made.allAgrees, Made.rounds(Made.oneSegment.map { it.copy(carbRatioThousandths = 11_000) }))[1].looksRight)
    }

    @Test
    fun aRangeThatExcludesTheProgrammedValueNeverLooksRightThoughNoMoveIsAskedFor() {
        val ratio = settings(Made.heldForMeals)[1]
        assertEquals("9.1", ratio.measuredText)
        assertTrue(ratio.suggestions.isEmpty())
        assertFalse(ratio.looksRight)
    }

    @Test
    fun theWholeSettingIsTheMeanOfItsPartsGiveOrTakeTheLeastPreciseOnesMargin() {
        val basal = settings(Made.settingFirst)[0]
        assertEquals("1.49", basal.measuredText) // eight half hours at 1.76 and four at 0.9635
        assertEquals(37.7, basal.range!!.margin!!, 0.01) // 0.9635 in 0.7875 to 1.514
        assertEquals(listOf(0.93, 2.06), listOf(basal.range!!.lo, basal.range!!.hi)) // 1.4945 less and plus 37.7 %: 0.931 and 2.058
        assertEquals("one part has its own range", listOf(8.6, 10.6), settings(Made.settingFirst)[1].range!!.let { listOf(it.lo, it.hi) })
        assertEquals("the same nights count once", "30 nights", basal.evidence)
        // By meals: 30 at 8.3 and 10 at 9.3 are 8.55.
        val one = Made.twoRatios.analyze.icBlocks.let { (a, b) -> listOf(a.copy(currentValues = listOf(8.0), estimate = Estimate(9.3, 9.0, 9.6)), b) }
        assertEquals(8.55, settings(Made.twoRatios.copy(analyze = Analyze(icBlocks = one)))[1].measured.single(), 1e-9)
    }

    @Test
    fun programmedValuesThatDifferAreMeasuredLowToHigh() {
        val ratio = settings(Made.twoRatios, Made.rounds(Made.threeSegments))[1]
        assertEquals("8.3 to 9.8", ratio.measuredText)
        assertEquals("8.0 to 10.0", ratio.programmedText)
        // The least precise is 8.3 in 7.3 to 9.3, 12.05 %: 8.3 less that is 7.30, and 9.8 plus it is 10.98.
        assertEquals(listOf(7.3, 11.0), listOf(ratio.range!!.lo, ratio.range!!.hi))
        assertEquals("40 meals", ratio.evidence)
        assertTrue("each part has its own hours' value in its range", ratio.looksRight)
    }

    @Test
    fun aSnoozedSuggestionLeavesNeitherWord() {
        val insights = FakeInsights(Made.basalSnoozed)
        val tuning = FakeTuning(Made.correctionSuggested)
        open(insights, tuning)
        tuning.snooze(tuning.state.suggestions.single().subject)
        rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Suggested", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Looks right").assertExists() // the carb ratio's alone
        rule.onNodeWithText("38 to 52").assertExists() // what was measured stands
    }

    @Test
    fun looksRightNeedsTheRangeToIncludeEverySegment() {
        val factor = { state: TuningState -> settings(null, state)[2] }
        assertTrue(factor(Made.rounds()).looksRight)
        assertTrue(factor(Made.rounds(Made.threeSegments)).looksRight) // 30 to 38, in 30 to 46
        val one = Made.threeSegments.mapIndexed { i, s -> if (i == 0) s.copy(correction = 29) else s }
        assertFalse(factor(Made.rounds(one)).looksRight)
        assertFalse("nothing is measured", factor(Made.noRounds).looksRight)
        assertFalse("the profile is not known", factor(Made.rounds(emptyList())).looksRight)
    }

    @Test
    fun onlyTheNightsSegmentsCountForOvernightBasal() {
        val (basal, ratio, factor) = settings(null, Made.rounds(Made.threeSegments))
        assertEquals(listOf("1.80", "8.0 to 10.0", "30 to 38"), listOf(basal, ratio, factor).map { it.programmedText })
    }

    @Test
    fun suggestedHasAValueOnlyForOneSuggestionForTheNightOrTheWholeDay() {
        assertEquals("1.44", settings(Made.settingFirst)[0].suggested)
        assertEquals("37", settings(null, Made.correctionSuggested)[2].suggested)
        assertEquals(null, settings(null, Made.correctionTwice)[2].suggested)
        assertEquals(null, settings(Made.daytimeBasal)[0].suggested)
    }

    @Test
    fun aDaytimeBasalSuggestionIsNamedAndLeavesTheNightsValueAlone() {
        open(FakeInsights(Made.daytimeBasal))
        rule.onNodeWithText("Basal 2 to 5 PM").assertExists()
        assertEquals("1.76", settings(Made.daytimeBasal)[0].measuredText)
    }

    @Test
    fun aTapOnTheLineOpensItsEvidenceAndTheChevronClosesIt() {
        open(FakeInsights(Made.settingFirst))
        rule.onNodeWithText("Estimate").assertDoesNotExist()
        rule.onNodeWithText("4 to 7:30 AM").performClick()
        rule.onNodeWithText("0.79 to 1.51").assertExists()
        rule.onNodeWithContentDescription("Nights, against the estimate").assertExists()
        rule.onAllNodesWithContentDescription("Close").onFirst().performClick()
        rule.onNodeWithText("0.79 to 1.51").assertDoesNotExist()
        rule.onNodeWithContentDescription("Highs after meals, against Typical").assertExists() // its pattern stays as it was
    }

    @Test
    fun doneAndSnoozeOnTheCorrectionFactorGoToTheRoundsNotTheEngine() {
        val insights = FakeInsights(Made.patternFirst)
        val tuning = FakeTuning(Made.correctionTwice)
        open(insights, tuning)
        rule.onNodeWithText("12 to 7:30 AM").performScrollTo().performTouchInput { swipeLeft() }
        rule.onNodeWithText("Snoozed until Dec 31").assertExists()
        rule.onNodeWithText("12 to 7:30 AM").assertDoesNotExist()
        rule.onNodeWithText("Undo").performClick()
        rule.onNodeWithText("12 to 7:30 AM").assertExists()
        rule.onNodeWithText("6 PM to 12 AM").performScrollTo().performClick()
        rule.onNodeWithText("38 to 52").assertExists()
        val (night, evening) = Made.correctionTwice.suggestions.map { it.subject }
        assertEquals(listOf("snooze $night", "restore $night"), tuning.writes)
        rule.onNodeWithContentDescription("Tests, against the estimate").assertExists()
        rule.onNodeWithText("12 to 7:30 AM").performClick() // one line is open at a time
        rule.onAllNodesWithText("Done").onLast().performClick()
        assertEquals("done $evening", tuning.writes.last())
        assertEquals(emptyList<String>(), insights.writes)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun snoozingASettingIsAnActionForAScreenReaderAndTheListHoldsBothKinds() {
        val insights = FakeInsights(Made.withLists)
        val tuning = FakeTuning(Made.correctionSuggested)
        open(insights, tuning)
        rule.onNode(hasAnyDescendant(hasText("37 mg/dL/U", substring = true)) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
            .performCustomAccessibilityActionWithLabel("Snooze")
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Snoozed"))
        rule.onNodeWithText("Snoozed").performClick()
        rule.onNodeWithText("Lows after meals").assertExists()
        rule.onNodeWithText("Correction factor").assertExists() // for the whole day: no hours
    }

    @Test
    fun aTapElsewhereOpensThePageAndBackReturnsToInsights() {
        open(FakeInsights(Made.settingFirst))
        rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()
        listOf("Suggested 1.44", "Programmed 1.80", "±38 % · 30 nights", "±10 % · 34 meals", "±20 % · 3 tests", "30 to 46").forEach { rule.onNodeWithText(it).assertExists() }
        rule.onNodeWithContentDescription("Insights").assertIsSelected()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Patterns").assertExists()
    }

    @Test
    fun startOpensTheCarbRiseTestAndIsDarkWhileItCannot() {
        var opened = 0
        open(FakeInsights(Made.patternFirst), start = RoundStart(enabled = true) { opened++ })
        rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Start").performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, opened)
    }

    @Test
    fun startIsDarkWhileARoundRunsAndGoneWithoutTheTest() {
        open(FakeInsights(Made.patternFirst), start = RoundStart(enabled = false) {})
        rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Start").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun tuningStandsBeforeTheEnginesFirstAnswersAndPatternsHasNoTitleWithNone() {
        open(FakeInsights(null).also { it.updating = true }, FakeTuning(Made.correctionSuggested))
        rule.onNodeWithText("Processing data").assertExists()
        rule.onNodeWithText("Done").assertExists()
        rule.onNodeWithText("Patterns").assertDoesNotExist()
    }

    @Test
    fun everyDoneCanBeReachedBeforeTheEnginesFirstAnswers() {
        val state = Made.correctionTwice
        val many = List(8) { i -> state.suggestions[0].copy(subject = "$i", startMin = i * 180, endMin = i * 180 + 180) }
        val tuning = FakeTuning(state.copy(suggestions = many))
        open(FakeInsights(null), tuning)
        rule.onNodeWithText("9 PM to 12 AM").performScrollTo().performClick()
        rule.onAllNodesWithText("Done").onLast().performScrollTo().performClick()
        assertEquals(listOf("done 7"), tuning.writes)
    }
}
