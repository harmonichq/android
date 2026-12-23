package com.harmonichq.ui.insights

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.pump.ProfileSegment
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import com.harmonichq.ui.tuning.FakeOvernight
import com.harmonichq.ui.tuning.FakeCarbRatio
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.tuning.FakeRounds
import com.harmonichq.ui.tuning.RoundPanels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/** Insights' Tuning tab and its settings' pages, driven through the shell as he would use them (docs/design/tuning-rounds.md). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class TuningScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun open(insights: FakeInsights, tuning: FakeTuning = FakeTuning(), start: RoundStart? = null) {
        rule.setContent { HarmonicApp(insights = insights, tuning = tuning, carbRiseTest = start) }
        rule.onNodeWithContentDescription("Insights").performClick()
        openTuning()
    }

    private fun settings(answers: InsightsAnswers?, state: TuningState = Made.rounds()) = tuning(answers?.let(InsightsModel::of), state)

    /** The carb ratio with the correction factor known exactly, so that it widens nothing. */
    private fun ratio(answers: InsightsAnswers, programmed: List<ProfileSegment> = Made.oneSegment) =
        settings(answers, Estimate(38.0, 38.0, 38.0, margin = 0.0).let { Made.rounds(programmed).copy(correctionFactor = it, factorWithoutNights = it) })[1]

    private fun SettingTuning.printed() = lowToHigh(whole.measured)
    private fun SettingTuning.span() = whole.range!!.let { listOf(it.lo, it.hi) }

    /** Somewhere on screen, alone or in a card read as one. */
    private fun shows(text: String) = rule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).onFirst().assertExists()
    private fun hides(text: String) = rule.onNodeWithText(text, substring = true, useUnmergedTree = true).assertDoesNotExist()

    private fun onTuning() {
        rule.onNodeWithText("Tuning").assertIsSelected()
        rule.onNodeWithText("Correction factor").assertExists()
    }
    private fun openTuning() = rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()
    private fun openPage(setting: String) { rule.onNodeWithText(setting).performScrollTo().performClick() }

    @Test
    fun aRangesMarginIsHalfItsWidth() {
        assertEquals("a range half as wide as its value either way", 50.0, Estimate(2.0, 1.0, 3.0).margin!!, 0.0)
    }

    @Test
    fun aSuggestionFromHistoryShowsWhenTheEngineQueuesIt() {
        assertEquals(listOf(1, 0, 0), settings(Made.settingFirst).map { it.suggestions.size })
        // The engine did not queue this one; what it measured still stands, and nothing is said of it.
        val quiet = settings(Made.patternFirst)[0]
        assertTrue(quiet.suggestions.isEmpty() && quiet.whole.range != null)
    }

    @Test
    fun nothingIsSuggestedWhileThePumpsValuesAreNotKnown() {
        assertEquals(listOf(0, 0, 0), settings(Made.bothSettings, Made.correctionSuggested.copy(programmed = emptyList())).map { it.suggestions.size })
        open(FakeInsights(Made.bothSettings), FakeTuning(Made.rounds(emptyList())))
        rule.onNodeWithText("Done").assertDoesNotExist()
        for (setting in listOf("Overnight basal", "Carb ratio", "Correction factor")) {
            openPage(setting)
            shows("On pump"); shows("Unknown")
            rule.onNodeWithContentDescription("Back").performClick()
        }
    }

    @Test
    fun aLowerBasalForRecurringLowsHasNoDataAndItsLowsAsReadings() {
        val basal = settings(Made.lowerForLows)[0]
        assertTrue(settings(Made.lowerForLowsAnswered)[0].suggestions.isEmpty())
        assertEquals("a half hour with no nights has no share in the figure", "1.76" to 30, basal.printed() to basal.readings)
        assertEquals(listOf(1.62, 1.9), basal.span())
        open(FakeInsights(Made.lowerForLows))
        rule.onNodeWithText("4 to 7:30 AM").performClick()
        listOf("Measured 4 to 7:30 AM", "No data", "1.80 → 1.44").forEach(::shows)
        listOf("Estimate", "Goal", "Everyday nights").forEach(::hides)
        rule.onNodeWithText("Lows").performClick()
        shows("Nov 9, 4:50 AM")
        shows("mg/dL")
        assertEquals("the lowest of each night", listOf(61.0, 52.0), settings(Made.lowerForLows)[0].suggestions.single().sources.single().readings.map { it.value })
    }

    @Test
    fun aRunWhoseFirstHalfHourHasNoNightsShowsTheEvidenceOfOneThatHas() {
        val s = settings(Made.lowerPartMeasured)[0].suggestions.single()
        assertEquals(listOf(240, 450, 25), listOf(s.startMin, s.endMin, s.sources.single().readings.size))
        assertEquals(0.9635, s.estimate!!.value, 0.0)
    }

    @Test
    fun aSuggestionWithNothingMeasuredStandsOverNoData() {
        val basal = settings(Made.onlyLows)[0]
        assertEquals(1, basal.suggestions.size)
        assertTrue(basal.whole.range == null && basal.whole.measured.isEmpty())
    }

    @Test
    fun aPartWithTooFewMealsIsNotServedAndASettingWithNoOtherReadsNoData() {
        open(FakeInsights(Made.allAgrees.copy(analyze = Made.allAgrees.analyze.copy(icBlocks = emptyList()))))
        openPage("Carb ratio")
        shows("No data")
        listOf("On pump", "10.0").forEach(::shows)
        listOf("Readings", "Estimate", "Goal").forEach(::hides)
    }

    @Test
    fun aPartMeasuredAsZeroAmongOthersShowsTheirWholeSpan() {
        assertEquals(listOf(0.0, 1.9), settings(Made.oneHalfHourAtZero)[0].span())
        open(FakeInsights(Made.oneHalfHourAtZero))
        shows("0.00 to 1.90")
    }

    @Test
    fun theWholeSettingIsTheMeanOfItsPartsGiveOrTakeTheLeastPreciseOnesMargin() {
        val basal = settings(Made.settingFirst)[0]
        assertEquals("1.49", basal.printed()) // eight half hours at 1.76 and four at 0.9635
        assertEquals(37.7, basal.whole.range!!.margin!!, 0.01) // 0.9635 in 0.7875 to 1.514
        assertEquals(listOf(0.93, 2.06), basal.span()) // 1.4945 less and plus 37.7 %: 0.931 and 2.058
        assertEquals("one part has its own range", listOf(8.6, 10.6), ratio(Made.settingFirst).span())
        assertEquals("the same nights count once", 30, basal.readings)
        // By meals: 30 at 8.3 and 10 at 9.3 are 8.55.
        val one = Made.twoRatios.analyze.icBlocks.let { (a, b) -> listOf(a.copy(currentValues = listOf(8.0), estimate = Estimate(9.3, 9.0, 9.6)), b) }
        assertEquals(8.55, settings(Made.twoRatios.copy(analyze = Analyze(icBlocks = one)))[1].whole.measured.single(), 1e-9)
    }

    @Test
    fun aNightIsOneReadingOfAllItsHalfHours() {
        val nights = settings(Made.settingFirst)[0].whole.sources.single()
        assertEquals("Everyday nights" to 30, nights.name to nights.readings.size)
        val first = nights.readings.first() // eight half hours at 1.50 and four at 0.12
        assertEquals(1.04, first.value, 1e-9)
        assertEquals("Nov 1 from midnight", LocalDateTime.of(2026, 11, 1, 0, 0), first.at)
    }

    @Test
    fun programmedValuesThatDifferAreMeasuredLowToHigh() {
        val ratio = ratio(Made.twoRatios, Made.threeSegments)
        assertEquals("8.3 to 9.8", ratio.printed())
        assertEquals("8.0 to 10.0", ratio.lowToHigh(ratio.whole.programmed))
        // The least precise is 8.3 in 7.3 to 9.3, 12.05 %: 8.3 less that is 7.30, and 9.8 plus it is 10.98.
        assertEquals(listOf(7.3, 11.0), ratio.span())
        assertEquals(40, ratio.readings)
    }

    @Test
    fun noCarbRatioIsSuggestedUntilEachOnThePumpHasAnEstimate() {
        assertEquals(1, ratio(Made.bothSettings).suggestions.size)
        val (night, day) = Made.twoRatios.analyze.icBlocks
        fun of(vararg blocks: IcBlock) = ratio(Made.bothSettings.copy(analyze = Analyze(icBlocks = blocks.toList())), Made.threeSegments)
        val moves = day.copy(recommended = 8.8, assertsMove = true, estimate = Estimate(9.3, 8.6, 10.0))
        assertEquals("10.0 has none", 0, of(moves).suggestions.size)
        assertEquals(listOf(8.8), of(night, moves).suggestions.map { it.suggested })
    }

    @Test
    fun aSnoozedSuggestionLeavesWhatWasMeasured() {
        val insights = FakeInsights(Made.basalSnoozed)
        val tuning = FakeTuning(Made.correctionSuggested)
        open(insights, tuning)
        tuning.snooze(tuning.state.suggestions.single().subject)
        openTuning()
        hides("Suggested")
        shows("38 to 52")
    }

    @Test
    fun onlyTheNightsSegmentsCountForOvernightBasal() {
        val all = settings(null, Made.rounds(Made.threeSegments))
        assertEquals(listOf("1.80", "8.0 to 10.0", "30 to 38"), all.map { it.lowToHigh(it.whole.programmed) })
    }

    @Test
    fun aDaytimeBasalSuggestionSaysBasalAndLeavesTheNightsOwnValueAlone() {
        assertEquals("1.76", settings(Made.daytimeBasal)[0].printed())
        open(FakeInsights(Made.daytimeBasal))
        shows("Basal 2 to 5 PM")
    }

    @Test
    fun aLineOpensTheSettingWithItChosenAndBackReturnsToTuning() {
        open(FakeInsights(Made.severalMoves), FakeTuning(Made.everySource))
        rule.onNodeWithText("4 to 6 AM").performScrollTo().performClick()
        shows("Measured 4 to 6 AM")
        shows("0.89 to 1.15")
        rule.onNodeWithContentDescription("8 readings").assertExists()
        rule.onNodeWithContentDescription("Insights").assertIsSelected()
        // A tap on another chooses it: the card and Readings are its hours.
        rule.onNodeWithText("Basal 2 to 5 PM").performScrollTo().performClick()
        shows("Measured 2 to 5 PM")
        rule.onNodeWithText("Everyday nights").performScrollTo().performClick()
        shows("Nov 5, 2 PM") // the newest of its five
        shows("Nov 1, 2 PM")
        rule.onNodeWithContentDescription("Back").performClick()
        shows("Measured 2 to 5 PM")
        rule.onNodeWithContentDescription("Back").performClick()
        onTuning()
    }

    @Test
    fun aRowOpensItsSettingAndBackReturnsToTuning() {
        open(FakeInsights(Made.settingFirst))
        rule.onNodeWithText("Carb ratio").performClick()
        listOf("On pump", "10.0").forEach(::shows)
        rule.onNodeWithText("Everyday meals").assertExists()
        rule.onNodeWithContentDescription("Back").performClick()
        onTuning()
    }

    @Test
    fun aSettingsPageHasWhatItsRowLeavesOut() {
        open(FakeInsights(Made.settingFirst))
        openPage("Overnight basal")
        listOf("Measured 4 to 7:30 AM", "0.79 to 1.51", "0.96", "1.80 → 1.44", "On pump", "1.80", "Goal", "±10 %").forEach(::shows)
    }

    @Test
    fun oneOfSeveralIsAnsweredAloneAndTheEngineHearsOnlyOfASettingsOnlyOne() {
        val insights = FakeInsights(Made.severalMoves)
        val tuning = FakeTuning(Made.rounds(Made.lockProfile))
        open(insights, tuning)
        rule.onNodeWithText("12 to 2 AM").performScrollTo().performClick()
        rule.onNodeWithText("Snooze").performScrollTo().performClick()
        rule.onNodeWithText("Snoozed until Dec 31").assertExists()
        shows("Measured 4 to 6 AM") // the next is chosen
        rule.onNodeWithText("Undo").performClick()
        shows("12 to 2 AM")
        rule.onAllNodesWithText("Done").onLast().performScrollTo().performClick()
        val night = "setting:basal_rate:0:0.85 lower"
        assertEquals(listOf("snooze $night", "restore $night", "done setting:basal_rate:840:1.1 lower"), tuning.writes)
        assertEquals(emptyList<String>(), insights.writes)
    }

    @Test
    fun aRangeAndAnEstimateThatIsOneTooStandSideBySide() {
        open(FakeInsights(Made.twoRatesAgree), FakeTuning(Made.everySource.copy(programmed = Made.twoRates)))
        for ((setting, figures) in listOf("Overnight basal" to ("0.64 to 1.27" to "0.84 to 1.02"), "Carb ratio" to ("6.7 to 11.7" to "8.3 to 9.8"))) {
            openPage(setting)
            fun at(text: String) = rule.onNodeWithText(text, substring = true).getUnclippedBoundsInRoot()
            val (range, estimate) = at(figures.first) to at(figures.second)
            assertEquals(setting, range.top, estimate.top)
            assertTrue(setting, estimate.left - range.right >= 11.dp)
            assertEquals(setting, at("Estimate").right.value, estimate.right.value, 1f)
            rule.onNodeWithContentDescription("Back").performClick()
        }
    }

    @Test
    fun aSpanOverTwoProgrammedRatesIsASuggestionForEach() {
        val profile = listOf(ProfileSegment(0, 800, 10_000, 36), ProfileSegment(120, 950, 10_000, 36))
        val basal = settings(Made.twoRatesInOneSpan, Made.rounds(profile))[0]
        assertEquals(listOf("12 to 2 AM 0.8 0.88", "2 to 4 AM 0.95 1.04"), basal.suggestions.map { "${it.hours} ${it.current} ${it.suggested}" })
        assertEquals(listOf(listOf(0.8), listOf(0.95)), basal.suggestions.map { basal.of(it).programmed })
        assertEquals("the engine has one answer for both", listOf(null, null), basal.suggestions.map { it.engine })
    }

    @Test
    fun aSpanWhoseSuggestedValueChangesIsASuggestionForEach() {
        val moved = Made.settingFirst.copy(analyze = Made.settingFirst.analyze.copy(basal = Made.settingFirst.analyze.basal.map { if (it.slot >= 12) it.copy(recommended = 1.62) else it }))
        assertEquals(listOf("4 to 6 AM 1.44", "6 to 7:30 AM 1.62"), settings(moved)[0].suggestions.map { "${it.hours} ${it.suggested}" })
    }

    @Test
    fun whatHeSaidOfOneOfSeveralHoldsWhenItsValueMovesALittle() {
        val tuning = FakeTuning(Made.rounds(Made.lockProfile))
        val (first, second, third) = settings(Made.severalMoves, tuning.state)[0].suggestions
        tuning.snooze(first.subject)
        tuning.done(third.subject)
        val next = settings(Made.severalMovesNextDay, tuning.state)[0].suggestions
        assertEquals(listOf(second.subject), next.map { it.subject })
        assertEquals(second.suggested + 0.002, next.single().suggested, 1e-9)
    }

    @Test
    fun nothingIsSuggestedFromAnAnswerOlderThanThePumpsValue() {
        val before = settings(Made.severalMoves, Made.rounds(Made.lockProfile))[0]
        assertEquals(3, before.suggestions.size)
        // He programmed the first: midnight to 2 AM is now 0.76. The saved answer still says 0.85.
        val changed = listOf(ProfileSegment(0, 760, 10_000, 36), ProfileSegment(120, 850, 10_000, 36)) + Made.lockProfile.drop(1)
        val basal = settings(Made.severalMoves, Made.rounds(changed))[0]
        assertEquals(listOf("4 to 6 AM", "2 to 5 PM"), basal.suggestions.map { it.hours })
        assertEquals("On pump is the profile's", "0.76 to 0.85", basal.lowToHigh(basal.whole.programmed))
        assertEquals("and so is a suggestion's", listOf(0.76), basal.of(before.suggestions.first()).programmed)
        val ratio = settings(Made.bothSettings, Made.rounds(Made.oneSegment.map { it.copy(carbRatioThousandths = 9_000) }))[1]
        assertTrue(ratio.suggestions.isEmpty())
    }

    @Test
    fun aSettingsOnlySuggestionFromHistoryIsTheEnginesToKeep() {
        val insights = FakeInsights(Made.settingFirst)
        val tuning = FakeTuning()
        open(insights, tuning)
        openPage("Overnight basal")
        rule.onNodeWithText("Snooze").performClick()
        rule.onNodeWithText("Undo").performClick()
        rule.onNodeWithText("Done").performClick()
        assertEquals(listOf("snooze", "restore", "done").map { "$it setting:basal_rate" }, insights.writes)
        assertEquals(emptyList<String>(), tuning.writes)
    }

    @Test
    fun oneSnoozedOnThePhoneIsRestoredThereOnceItIsTheOnlyOne() {
        val insights = FakeInsights(Made.settingFirst)
        val tuning = FakeTuning()
        val only = settings(Made.settingFirst)[0].suggestions.single().subject
        tuning.snooze(only)
        assertTrue(settings(Made.settingFirst, tuning.state)[0].suggestions.isEmpty())
        open(insights, tuning)
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Snoozed"))
        rule.onNodeWithText("Snoozed").performClick()
        rule.onNodeWithText("Restore").performClick()
        assertEquals(listOf("snooze $only", "restore $only"), tuning.writes)
        assertEquals(emptyList<String>(), insights.writes)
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
        rule.onAllNodesWithText("Done").onLast().performScrollTo().performClick()
        val (night, evening) = Made.correctionTwice.suggestions.map { it.subject }
        assertEquals(listOf("snooze $night", "restore $night", "done $evening"), tuning.writes)
        assertEquals(emptyList<String>(), insights.writes)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun snoozingASettingIsAnActionForAScreenReaderAndEachTabHasItsOwnSnoozed() {
        val insights = FakeInsights(Made.withLists)
        val tuning = FakeTuning(Made.correctionSuggested)
        open(insights, tuning)
        rule.onNode(hasAnyDescendant(hasText("37 mg/dL/U", substring = true)) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
            .performCustomAccessibilityActionWithLabel("Snooze")
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Snoozed"))
        rule.onNodeWithText("Snoozed").performClick()
        rule.onNodeWithText("Correction factor").assertExists() // for the whole day: no hours
        rule.onNodeWithText("Lows after meals").assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").performClick()
        onTuning()
        rule.onNodeWithText("Patterns").performClick()
        rule.onNodeWithText("Previous").assertDoesNotExist()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Snoozed"))
        rule.onNodeWithText("Snoozed").performClick()
        rule.onNodeWithText("Lows after meals").assertExists()
        rule.onNodeWithText("Correction factor").assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Patterns").assertIsSelected()
    }

    @Test
    fun aSourceIsARowThatOpensItsReadingsNewestFirst() {
        open(FakeInsights(Made.patternFirst), FakeTuning(Made.everySource))
        openPage("Correction factor")
        listOf("Carb-rise tests", "Overnight corrections", "After-test corrections").forEach { rule.onNodeWithText(it).assertExists() }
        rule.onNodeWithText("Rescue carbs").performScrollTo().performClick()
        shows("Not counted")
        shows("15 g · 58 → 148")
        val tops = listOf("Dec 20, 2:14 AM", "Dec 17, 5:15 AM", "Dec 5, 5:19 PM").map { rule.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Carb-rise tests").performScrollTo().performClick()
        hides("Not counted")
        shows("15 g · Rise 75 mg/dL")
    }

    @Test
    fun readingsThatAreNotCountedAreNeitherMeasuredNorDots() {
        val factor = settings(null, Made.onlyRescues)[2]
        assertEquals(emptyList<Double>(), factor.whole.dots)
        assertEquals("13 readings less the 6 not counted", 8, settings(null, Made.everySource)[2].whole.dots.size)
        open(FakeInsights(Made.patternFirst), FakeTuning(Made.onlyRescues))
        openPage("Correction factor")
        listOf("No data", "On pump", "34", "Not counted").forEach(::shows)
    }

    @Test
    fun startTestAndFastCarbsAreThereWithTheTest() {
        var opened = 0
        val tuning = FakeTuning()
        open(FakeInsights(Made.patternFirst), tuning, RoundStart(enabled = true) { opened++ })
        hides("Start test") // only on the setting's page
        openPage("Correction factor")
        rule.onNodeWithText("Start test").performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, opened)
        rule.onNodeWithText("15 g").performScrollTo().assertIsSelected()
        rule.onNodeWithText("20 g").performClick().assertIsSelected()
        assertEquals(listOf("fast carbs 20"), tuning.writes)
    }

    @Test
    fun theStartPanelOpensOnTheFastCarbsHeKeeps() {
        val rounds = FakeRounds()
        val panels = RoundPanels.of(rounds)
        val tuning = FakeTuning(Made.rounds().copy(fastCarbs = 20))
        rule.setContent { HarmonicApp(insights = FakeInsights(), tuning = tuning, carbRiseTest = RoundStart(true, panels::openStart), rounds = rounds) }
        rule.onNodeWithContentDescription("Insights").performClick()
        openTuning()
        openPage("Correction factor")
        rule.onNodeWithText("Start test").performScrollTo().performClick()
        rule.onAllNodesWithText("20 g").onLast().assertIsSelected()
    }

    @Test
    fun startIsDarkWhileARoundRuns() {
        open(FakeInsights(Made.patternFirst), start = RoundStart(enabled = false) {})
        openPage("Correction factor")
        rule.onNodeWithText("Start test").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun withNoTestToStartAPageHasNoTests() {
        open(FakeInsights(Made.patternFirst))
        for (setting in listOf("Overnight basal", "Carb ratio", "Correction factor")) {
            rule.onNodeWithText(setting).performScrollTo().performClick()
            listOf("Tests", "Start test", "Fast carbs", "Ask to test at bedtime").forEach { rule.onNodeWithText(it).assertDoesNotExist() }
            rule.onNodeWithContentDescription("Back").performClick()
        }
    }

    @Test
    fun tuningStandsBeforeTheEnginesFirstAnswersAndPatternsHasTheRingAlone() {
        open(FakeInsights(null).also { it.updating = true }, FakeTuning(Made.correctionSuggested))
        rule.onNodeWithText("Processing data").assertExists()
        rule.onNodeWithText("Done").assertExists()
        rule.onNodeWithText("Patterns").performClick()
        rule.onNodeWithText("Processing data").assertExists()
        rule.onNodeWithText("Done").assertDoesNotExist()
    }

    @Test
    fun everyDoneCanBeReachedBeforeTheEnginesFirstAnswers() {
        val state = Made.correctionTwice
        val many = List(8) { i -> state.suggestions[0].copy(subject = "$i", startMin = i * 180, endMin = i * 180 + 180) }
        val tuning = FakeTuning(state.copy(suggestions = many))
        open(FakeInsights(null), tuning)
        rule.onAllNodesWithText("Done").onLast().performScrollTo().performClick()
        assertEquals(listOf("done 7"), tuning.writes)
    }

    @Test
    fun theBandSaysItsReadings() {
        open(FakeInsights(Made.sixNights.first), FakeTuning(Made.sixNights.second))
        openPage("Overnight basal")
        rule.onNodeWithContentDescription("6 readings").assertExists()
        listOf("0.69 to 1.17", "0.93", "0.85", "±10 %").forEach(::shows)
    }

    @Test
    fun aRangeOnThePumpAndReadingsFarOutsideAreAllThere() {
        open(FakeInsights(Made.thirtyNights.first), FakeTuning(Made.thirtyNights.second))
        openPage("Overnight basal")
        rule.onNodeWithContentDescription("30 readings").assertExists()
        listOf("0.78 to 1.08", "0.80 to 0.95").forEach(::shows)
    }

    /** A fact is one stop for a screen reader, its label then its value. */
    private fun fact(label: String, value: String) =
        rule.onNode(hasText(label) and hasText(value)).performScrollTo().assertExists()

    @Test
    fun whatANightTestIsStandsWithItsSwitchOffAndOn() {
        val night = FakeOvernight()
        rule.setContent { HarmonicApp(insights = FakeInsights(Made.settingFirst), tuning = FakeTuning(Made.rounds().copy(lastTests = Made.lastTests)), overnight = night, askAtBedtime = true) }
        rule.onNodeWithContentDescription("Insights").performClick()
        openTuning()
        openPage("Overnight basal")
        val switch = rule.onNodeWithText("Ask to test at bedtime")
        repeat(2) { time ->
            switch.performScrollTo().run { if (time == 0) assertIsOff() else assertIsOn() }
            fact("When", "Within 1 h of bedtime")
            fact("Needs", "Glucose 70 to 180, 4 h since carbs")
            fact("Control-IQ", "Off overnight")
            fact("For ±10 %", "About 12 nights")
            fact("Last test", "Dec 14, 0.92 U/h")
            hides("Start test")
            if (time == 0) switch.performScrollTo().performClick()
        }
    }

    @Test
    fun eachTestByDayHasItsStartItsGramsAndWhatItIs() {
        rule.setContent {
            HarmonicApp(
                insights = FakeInsights(Made.settingFirst), tuning = FakeTuning(Made.rounds().copy(lastTests = Made.lastTests)), rounds = FakeRounds(), overnight = FakeOvernight(),
                carbRatio = FakeCarbRatio(), carbRiseTest = RoundStart(true) {}, startsCarbRatio = true,
            )
        }
        rule.onNodeWithContentDescription("Insights").performClick()
        openTuning()
        openPage("Carb ratio")
        rule.onNodeWithText("Start test").performScrollTo().assertIsEnabled()
        fact("Asks", "Turn Control-IQ off, bolus, eat 20 g")
        fact("Takes", "About 3 h 30 min")
        fact("Last test", "Dec 9, spoiled")
        hides("For ±10 %")
        rule.onNodeWithText("15 g").performScrollTo().performClick()
        fact("Asks", "Turn Control-IQ off, bolus, eat 15 g")
        rule.onNodeWithContentDescription("Back").performClick()
        openPage("Correction factor")
        rule.onNodeWithText("Start test").performScrollTo().assertIsEnabled()
        fact("Asks", "Turn Control-IQ off, eat 15 g")
        fact("Takes", "About 2 h")
        fact("For ±10 %", "About 12 tests")
        fact("Last test", "None")
    }
}
