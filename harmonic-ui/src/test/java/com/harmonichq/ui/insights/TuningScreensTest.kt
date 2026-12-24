package com.harmonichq.ui.insights

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.tuning.FakeCarbRatio
import com.harmonichq.ui.tuning.FakeOvernight
import com.harmonichq.ui.tuning.FakeRounds
import com.harmonichq.ui.tuning.RoundPanels
import com.harmonichq.ui.tuning.atBedtime
import com.harmonichq.ui.tuning.start
import com.harmonichq.ui.tuning.toPage
import com.harmonichq.ui.tuning.toTuning
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Insights' Tuning tab and its settings' pages, driven through the shell as he would use them (docs/design/tuning-by-time.md). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class TuningScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun open(insights: FakeInsights, tuning: FakeTuning = FakeTuning(), start: RoundStart? = null) {
        rule.setContent { HarmonicApp(insights = insights, tuning = tuning, carbRiseTest = start) }
        rule.toTuning()
    }

    /** Somewhere on screen, alone or in a row read as one. */
    private fun shows(text: String) = rule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).onFirst().assertExists()
    private fun hides(text: String) = rule.onNodeWithText(text, substring = true, useUnmergedTree = true).assertDoesNotExist()
    private fun tap(text: String) = rule.onNodeWithText(text).performScrollTo().performClick()
    private fun back() = rule.onNodeWithContentDescription("Back").performClick()

    /** What the chart says is chosen. */
    private fun chosen(says: String) = rule.onNode(hasStateDescription(says)).assertExists()
    /** A tap on the chart at [hour]. */
    private fun choose(hour: Double) = rule.onNodeWithContentDescription("Time of day").performTouchInput { click(Offset((20 + hour.toFloat() * 12.5f) * density, 150 * density)) }

    @Test
    fun eachSettingSaysWhatThePumpHasAndWhatWaits() {
        open(FakeInsights(Made.day), FakeTuning(Made.dayTested))
        listOf("0.70 to 0.95 U/h", "0.85 → 0.93", "8.0 to 12.0 g/U", "8.0 → 7.2", "36 mg/dL/U", "36 → 39").forEach(::shows)
        listOf("Done", "Snooze", "Start").forEach(::hides)
    }

    @Test
    fun severalSuggestedAreCountedAndSnoozedOrUnmeasuredSaysSo() {
        open(FakeInsights(Made.severalMoves), FakeTuning(Made.noRounds.copy(programmed = Made.lockProfile)))
        shows("3 suggested")
        shows("No data") // the correction factor
        hides("Snoozed")
    }

    @Test
    fun aSnoozedOneSaysSoOnTheTab() {
        open(FakeInsights(Made.daySnoozed), FakeTuning(Made.dayRounds))
        shows("Snoozed")
        hides("8.0 → 7.2")
    }

    @Test
    fun aRowOpensItsSettingOnItsSuggestionAndBackReturnsToTuning() {
        open(FakeInsights(Made.day), FakeTuning(Made.dayRounds))
        tap("Carb ratio")
        chosen("6:30 to 11 AM, 8.0 g/U, Suggested 7.2")
        listOf("On pump", "Measured", "Possible", "No carb-rise test", "Meals", "44", "Suggested", "8.0 → 7.2", "Lows after meals", "11 of 90 days").forEach(::shows)
        back()
        rule.onNodeWithText("Tuning").assertIsSelected()
        shows("Correction factor")
    }

    @Test
    fun aTapADragOrAScreenReaderChoosesATimeOfDay() {
        open(FakeInsights(Made.day), FakeTuning(Made.dayRounds))
        tap("Carb ratio")
        choose(23.5)
        chosen("10 PM to 6:30 AM, 12.0 g/U") // the one past midnight, by its evening
        hides("Suggested")
        choose(2.0)
        chosen("10 PM to 6:30 AM, 12.0 g/U")
        rule.onNodeWithContentDescription("Time of day").performTouchInput { swipe(Offset(60 * density, 150 * density), Offset(240 * density, 150 * density)) }
        chosen("11 AM to 10 PM, 10.0 g/U")
        rule.onNodeWithContentDescription("Time of day").performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        chosen("6:30 to 11 AM, 8.0 g/U, Suggested 7.2")
    }

    @Test
    fun withManyTimesOfDayArrowsStepThroughThemAndRoundTheDay() {
        open(FakeInsights(Made.day), FakeTuning(Made.dayRounds))
        tap("Basal")
        chosen("3 to 6:30 AM, 0.85 U/h, Suggested 0.93")
        rule.onNodeWithContentDescription("Earlier").performClick()
        chosen("10 PM to 3 AM, 0.70 U/h")
        rule.onNodeWithContentDescription("Earlier").performClick()
        chosen("5 to 10 PM, 0.90 U/h")
        rule.onNodeWithContentDescription("Later").performClick()
        chosen("10 PM to 3 AM, 0.70 U/h")
        back()
        tap("Carb ratio")
        rule.onNodeWithContentDescription("Later").assertDoesNotExist()
    }

    @Test
    fun snoozeAndDoneStayAtTheHoursAndShowBringsOneBack() {
        val insights = FakeInsights(Made.severalMoves)
        val tuning = FakeTuning(Made.rounds(Made.lockProfile))
        open(insights, tuning)
        tap("Basal")
        chosen("12 to 2 AM, 0.85 U/h, Suggested 0.76")
        tap("Snooze")
        rule.onNodeWithText("Snoozed until Dec 31").assertExists()
        chosen("12 to 2 AM, 0.85 U/h")
        tap("Show")
        chosen("12 to 2 AM, 0.85 U/h, Suggested 0.76")
        tap("Snooze")
        rule.onNodeWithText("Undo").performClick()
        choose(15.0)
        chosen("2 to 5 PM, 1.10 U/h, Suggested 0.99")
        tap("Done")
        chosen("2 to 5 PM, 1.10 U/h")
        val night = "setting:basal_rate:0:0.85 lower"
        assertEquals(listOf("snooze $night", "restore $night", "snooze $night", "restore $night", "done setting:basal_rate:840:1.1 lower"), tuning.writes)
        assertEquals("the engine has one answer for a setting", emptyList<String>(), insights.writes)
    }

    @Test
    fun aSettingsOnlySuggestionFromHistoryIsTheEnginesToKeep() {
        val insights = FakeInsights(Made.settingFirst)
        val tuning = FakeTuning()
        open(insights, tuning)
        tap("Basal")
        tap("Snooze"); rule.onNodeWithText("Undo").performClick(); tap("Done")
        assertEquals(listOf("snooze", "restore", "done").map { "$it setting:basal_rate" }, insights.writes)
        assertEquals(emptyList<String>(), tuning.writes)
    }

    @Test
    fun aSuggestionWhoseAnswerCouldNotBeSavedStaysAndSaysSo() {
        val insights = FakeInsights(Made.settingFirst).also { it.saves = false }
        open(insights, FakeTuning())
        tap("Basal")
        for (answer in listOf("Snooze", "Done")) {
            tap(answer)
            shows("Couldn't save")
            hides("Undo")
            rule.onNodeWithText(answer).assertExists()
        }
        insights.saves = true
        tap("Snooze")
        hides("Couldn't save")
        insights.saves = false
        for (answer in listOf("Undo", "Show")) {
            rule.onNodeWithText(answer).performClick()
            rule.onNodeWithText("Couldn't save").assertExists()
            rule.onNodeWithText("Undo").assertDoesNotExist()
            rule.onNodeWithText("Show").assertExists()
        }
    }

    @Test
    fun theCorrectionFactorsGoToTheRoundsNotTheEngine() {
        val insights = FakeInsights(Made.patternFirst)
        val tuning = FakeTuning(Made.correctionAtNight)
        open(insights, tuning)
        tap("Correction factor")
        chosen("6 PM to 7:30 AM, 30 mg/dL/U, Suggested 33")
        tap("Done")
        assertEquals(listOf("done ${Made.correctionAtNight.suggestions.single().subject}"), tuning.writes)
        assertEquals(emptyList<String>(), insights.writes)
    }

    @Test
    fun aLowerBasalForRecurringLowsHasNoDataAndItsLowsOpen() {
        open(FakeInsights(Made.lowerForLows))
        tap("Basal")
        chosen("4 to 7:30 AM, 1.80 U/h, Suggested 1.44")
        hides("Measured")
        shows("2 nights")
        tap("Lows")
        listOf("Nov 9, 4:50 AM", "mg/dL").forEach(::shows)
        back()
        chosen("4 to 7:30 AM, 1.80 U/h, Suggested 1.44")
    }

    @Test
    fun aFigureOpensWhatItIsMadeOfNewestFirstAndBackKeepsTheHours() {
        open(FakeInsights(Made.severalMoves), FakeTuning(Made.rounds(Made.lockProfile)))
        tap("Basal")
        choose(15.0)
        tap("Readings")
        shows("Everyday basal")
        val tops = listOf("Nov 5, 2 PM", "Nov 1, 2 PM").map { rule.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
        back()
        chosen("2 to 5 PM, 1.10 U/h, Suggested 0.99")
    }

    @Test
    fun everyKindOfTheCorrectionFactorsReadingsIsListedAndOpens() {
        open(FakeInsights(Made.patternFirst), FakeTuning(Made.everySource))
        tap("Correction factor")
        tap("Readings")
        listOf("Carb-rise tests", "Overnight corrections", "After-test corrections").forEach(::shows)
        hides("Not counted")
        tap("After-test corrections")
        shows("186 → 121")
        back()
        tap("Carb-rise tests")
        shows("15 g · Rise 75 mg/dL")
        back(); back(); back()
        rule.onNodeWithText("Tuning").assertIsSelected()
    }

    @Test
    fun aFactorNeverMeasuredSaysThePumpsAndNoData() {
        open(FakeInsights(Made.patternFirst), FakeTuning(Made.noRounds))
        tap("Correction factor")
        listOf("On pump", "34", "No data").forEach(::shows)
        rule.onNodeWithContentDescription("Time of day").assertDoesNotExist()
        hides("Readings")
    }

    @Test
    fun correctionsThatDisagreeWithTheTestsAreListedAsNotCounted() {
        open(FakeInsights(Made.patternFirst), FakeTuning(Made.leftOut))
        tap("Correction factor")
        tap("Readings")
        shows("Not counted")
        tap("After-test corrections")
        shows("186 → 121")
    }

    @Test
    fun whileThePumpsValuesAreNotKnownItSaysUnknown() {
        open(FakeInsights(Made.bothSettings), FakeTuning(Made.rounds(emptyList())))
        for (setting in listOf("Basal", "Carb ratio", "Correction factor")) {
            tap(setting)
            shows("Unknown"); hides("Done")
            back()
        }
    }

    @Test
    fun aTestsPageHasItsStartItsFactsAndItsReadings() {
        rule.setContent {
            HarmonicApp(
                insights = FakeInsights(Made.settingFirst), tuning = FakeTuning(Made.everySource.copy(lastTests = Made.lastTests, ratioTests = Made.ratioTests(9.1, 8.8))), rounds = FakeRounds(), overnight = FakeOvernight(),
                carbRatio = FakeCarbRatio(), carbRiseTest = RoundStart(true) {}, startsCarbRatio = true,
            )
        }
        rule.toPage("Carb ratio")
        rule.start("ratio test").assertIsEnabled()
        tap("Ratio test")
        listOf("Dec 9, spoiled", "Turn Control-IQ off, bolus, eat 20 g", "About 3 h 30 min", "Dec 4, 2:40 PM", "20 g · 118 → 131").forEach(::shows)
        rule.start("ratio test").assertIsEnabled()
        back(); back()
        tap("Correction factor")
        tap("Carb-rise test")
        listOf("Turn Control-IQ off, eat 15 g", "About 2 h", "About 12 tests", "15 g · Rise 75 mg/dL").forEach(::shows)
        rule.start().assertIsEnabled()
    }

    @Test
    fun anOvernightTestIsAskedForFromItsRowOrItsPageAtNightAlone() {
        val night = FakeOvernight()
        rule.setContent { HarmonicApp(insights = FakeInsights(Made.severalMoves), tuning = FakeTuning(Made.rounds(Made.lockProfile).copy(lastTests = Made.lastTests)), overnight = night, askAtBedtime = true) }
        rule.toPage("Basal")
        rule.atBedtime().assertIsOff().performClick()
        rule.atBedtime().assertIsOn()
        tap("Overnight test")
        listOf("Within 1 h of bedtime", "Glucose 70 to 180, 4 h since carbs", "Off overnight", "About 12 nights", "Dec 14, 0.92 U/h").forEach(::shows)
        rule.atBedtime().performClick()
        assertEquals(listOf("ask true", "ask false"), night.asked)
        back()
        choose(15.0)
        rule.onNodeWithText("Overnight test").assertDoesNotExist()
    }

    @Test
    fun startIsThereWithTheTestAndDarkWhileAnotherRuns() {
        open(FakeInsights(Made.patternFirst), start = RoundStart(enabled = false) {})
        tap("Correction factor")
        rule.start().assertIsNotEnabled()
        back()
        tap("Carb ratio")
        hides("Ratio test")
    }

    @Test
    fun theStartPanelOpensOnTheFastCarbsHeKeepsAndKeepsWhatHePicks() {
        val rounds = FakeRounds()
        val panels = RoundPanels.of(rounds)
        val tuning = FakeTuning(Made.rounds().copy(fastCarbs = 20))
        rule.setContent { HarmonicApp(insights = FakeInsights(), tuning = tuning, carbRiseTest = RoundStart(true, panels::openStart), rounds = rounds) }
        rule.toPage()
        rule.start().performClick()
        rule.onNodeWithText("20 g").assertIsSelected()
        rule.onNodeWithText("15 g").performClick()
        assertEquals(listOf("fast carbs 15"), tuning.writes)
    }

    @Test
    fun beforeTheEnginesFirstAnswersTheCorrectionFactorStandsAndTheRestIsWorkedOut() {
        open(FakeInsights(null).also { it.updating = true }, FakeTuning(Made.correctionSuggested))
        shows("Processing data")
        shows("34 → 37")
        hides("No data")
        tap("Carb ratio")
        listOf("On pump", "Processing data").forEach(::shows)
        hides("No data")
    }
}
