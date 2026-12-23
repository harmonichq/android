package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.components.Badge
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.insights.FakeInsights
import com.harmonichq.ui.insights.FakeTuning
import com.harmonichq.ui.insights.Guidance
import com.harmonichq.ui.insights.InsightsAnswers
import com.harmonichq.ui.insights.Made
import com.harmonichq.ui.insights.RoundStart
import com.harmonichq.ui.insights.TuningState
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.tuning.FakeOvernight
import com.harmonichq.ui.tuning.FakeCarbRatio
import com.harmonichq.ui.tuning.toPage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/**
 * Insights in every state the design lists, at the design's 360 x 780 dp, dark, each the size of
 * one phone in `mockups/now/`. Every number in them is made up.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class InsightsPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** Patterns, the first open, with nothing waiting on Tuning. */
    @Test fun insights_patternOpen() = insights(Made.patternFirst)
    /** The same with text at twice its size: both tabs' words and the count are whole. */
    @Test fun insights_patternsLargeText() { RuntimeEnvironment.setFontScale(2f); insights(Made.severalMoves, tuning = Made.everySource) }
    /** The Tuning tab's count while Patterns is on screen. */
    @Test fun insights_patternsTuningWaits() = insights(Made.severalMoves, tuning = Made.everySource)
    /** Patterns ends with its own Snoozed. */
    @Test fun insights_patternsEnd() = insights(Made.withLists) { end() }
    /** No patterns: None. */
    @Test fun insights_noPatterns() = insights(Made.settingFirst.copy(guidance = Guidance(Made.settingFirst.guidance.candidates.filter { it.kind != "pattern" })))

    /** Tuning: a line for each suggestion under its setting's band. */
    @Test fun insights_severalSuggested() = tuning(Made.severalMoves, Made.everySource)
    /** A daytime basal suggestion is under Overnight basal by name, whose own band is the night's. */
    @Test fun insights_daytimeBasal() = tuning(Made.daytimeBasal, Made.rounds())
    /** A setting's suggestion held part way over the Snooze reveal. */
    @Test fun insights_settingSwiping() = tuning(Made.settingFirst, Made.rounds()) {
        rule.onNodeWithText("4 to 7:30 AM").performTouchInput { down(centerRight - Offset(20f, 0f)); moveBy(Offset(-300f, 0f)) }
    }

    /** Tuning whole: the watched change over the settings. */
    @Test fun insights_tuning() = tuning(Made.patternFirst, Made.rounds())
    /** Each part of the day has its own carb ratio: a line at the lowest and at the highest. */
    @Test fun insights_tuningTwoRatios() = tuning(Made.twoRatios, Made.rounds(Made.threeSegments))
    /** No readings: the dotted line and No data. */
    @Test fun insights_tuningNoReadings() = tuning(null, Made.noRounds)
    /** The pump's settings are not known: no line, and nothing suggested. */
    @Test fun insights_tuningPumpUnknown() = tuning(Made.bothSettings, Made.rounds(emptyList()))
    /** Text at twice its size: no value is split or cut. */
    @Test fun insights_tuningLargeText() { RuntimeEnvironment.setFontScale(2f); tuning(Made.settingFirst, Made.rounds()) }

    /** A setting's page: one suggestion in its first card, a row for each source, and the test. */
    @Test fun insights_correctionFactor() = setting("Correction factor", Made.patternFirst, Made.everySource)
    /** The same page down to its end. */
    @Test fun insights_correctionFactorEnd() = setting("Correction factor", Made.patternFirst, Made.everySource) { rule.onNodeWithText("Fast carbs").performScrollTo() }
    /** Before any test: No data, and what was kept is not counted. */
    @Test fun insights_correctionFactorNoTests() = setting("Correction factor", Made.patternFirst, Made.onlyRescues)
    /** A range wholly past the edge: a sliver of the band, the estimate and the goal at the edge, and the readings past it faint there. */
    @Test fun insights_correctionFactorPastEdge() = setting("Correction factor", Made.patternFirst, Made.pastTheEdge)
    /** Above 15 readings the dots are small. */
    @Test fun insights_carbRatio() = setting("Carb ratio", Made.severalMoves, Made.everySource)
    /** Several suggestions: the first is chosen, and what is measured is its hours. */
    @Test fun insights_overnightBasalSeveral() = setting("Overnight basal", Made.severalMoves, Made.everySource)
    /** Another chosen. */
    @Test fun insights_overnightBasalChosen() = setting("Overnight basal", Made.severalMoves, Made.everySource) { rule.onNodeWithText("4 to 6 AM").performClick() }
    /** A lower basal on lows alone: No data over its suggestion, and Lows under Readings. */
    @Test fun insights_overnightBasalLows() = setting("Overnight basal", Made.lowerForLows, Made.rounds())
    /** A snooze on a setting's page has its Undo there. */
    @Test fun insights_overnightBasalSnoozed() = setting("Overnight basal", Made.settingFirst, Made.rounds()) {
        rule.onNodeWithText("Snooze").performClick()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1_000)
    }
    /** Several values on the pump: the range and the estimate both run from one figure to another, and stand side by side. */
    @Test fun insights_overnightBasalTwoRates() = setting("Overnight basal", Made.twoRatesAgree, twoRates)
    @Test fun insights_carbRatioTwoRatios() = setting("Carb ratio", Made.twoRatesAgree, twoRates)
    @Test fun insights_correctionFactorTwoFactors() = setting("Correction factor", Made.twoRatesAgree, twoRates.copy(programmed = Made.twoRates.mapIndexed { i, s -> s.copy(correction = 44 + i * 2) }, suggestions = emptyList()))
    @Test fun insights_tuningTwoRates() = tuning(Made.twoRatesAgree, twoRates)
    @Test fun insights_overnightBasalTwoRatesLarge() { RuntimeEnvironment.setFontScale(1.6f); setting("Overnight basal", Made.twoRatesAgree, twoRates) }
    @Test fun insights_carbRatioTwoRatiosLarge() { RuntimeEnvironment.setFontScale(1.6f); setting("Carb ratio", Made.twoRatesAgree, twoRates) }
    @Test fun insights_correctionFactorLarge() { RuntimeEnvironment.setFontScale(1.6f); setting("Correction factor", Made.twoRatesAgree, twoRates) }
    @Test fun insights_tuningTwoRatesLarge() { RuntimeEnvironment.setFontScale(1.6f); tuning(Made.twoRatesAgree, twoRates) }
    private val twoRates = Made.everySource.copy(programmed = Made.twoRates)

    /** Six readings and one rate on the pump; thirty, some far outside, and two rates. */
    @Test fun insights_bandSix() = setting("Overnight basal", Made.sixNights.first, Made.sixNights.second)
    @Test fun insights_bandThirty() = setting("Overnight basal", Made.thirtyNights.first, Made.thirtyNights.second)
    @Test fun insights_bandThirtyLargeText() { RuntimeEnvironment.setFontScale(2f); setting("Overnight basal", Made.thirtyNights.first, Made.thirtyNights.second) }
    /** What each test is, whole at both sizes of text. */
    @Test @Config(qualifiers = "w360dp-h1100dp-night-xhdpi") fun insights_testsNight() = tests("Overnight basal")
    @Test @Config(qualifiers = "w360dp-h1100dp-night-xhdpi") fun insights_testsRatio() = tests("Carb ratio")
    @Test @Config(qualifiers = "w360dp-h1100dp-night-xhdpi") fun insights_testsFactor() = tests("Correction factor")
    @Test @Config(qualifiers = "w360dp-h2000dp-night-xhdpi") fun insights_testsNightLargeText() { RuntimeEnvironment.setFontScale(2f); tests("Overnight basal") }
    @Test @Config(qualifiers = "w360dp-h2000dp-night-xhdpi") fun insights_testsRatioLargeText() { RuntimeEnvironment.setFontScale(2f); tests("Carb ratio") }
    /** A setting's page with text at twice its size. */
    @Test fun insights_settingLargeText() { RuntimeEnvironment.setFontScale(2f); setting("Correction factor", Made.patternFirst, Made.everySource) }
    /** A source's readings, not counted. */
    @Test fun insights_sourceNotCounted() = source("Rescue carbs", "Correction factor", Made.patternFirst)
    /** A counted source's. */
    @Test fun insights_sourceNights() = source("Everyday nights", "Overnight basal", Made.severalMoves)

    /** u2-open, right: the change being watched, while the engine does not yet accept End. */
    @Test fun insights_watchedChange() = insights(Made.patternFirst, watched = true)
    /** The watched change once the engine accepts End: End Trial at its foot. */
    @Test fun insights_watchedChangeCanEnd() = insights(Made.matured, watched = true)
    /** Before the engine's first answers, while it works: the ring and its words. */
    @Test fun insights_noAnswersYet() = insights(null, updating = true)
    /** The same on Tuning: the settings over the ring. */
    @Test fun insights_tuningNoAnswersYet() = insights(null, updating = true) { toTuning() }
    /** No answers and nothing being worked out: No data. */
    @Test fun insights_empty() = insights(null)
    /** Older answers while newer ones are worked out: "Updating" beside the gear. */
    @Test fun insights_updating() = insights(Made.patternFirst, updating = true)
    /** Tuning ends with Previous and its own Snoozed. */
    @Test fun insights_listEnd() = insights(Made.withLists, tuning = Made.correctionSuggested.run { copy(snoozes = mapOf(suggestions[0].subject to LocalDate.of(2026, 12, 31))) }) { toTuning(); end() }
    /** u3-more, second: every earlier Trial and its result. */
    @Test fun insights_previous() = insights(Made.withLists) { toTuning(); end("Previous"); rule.onNodeWithText("Previous").performClick() }
    /** u3-more, third: a snoozed suggestion with Until and Restore. */
    @Test fun insights_snoozed() = insights(Made.withLists) { end(); rule.onNodeWithText("Snoozed").performClick() }
    /** u3-more, fourth: a row held part way over the Snooze reveal. */
    @Test fun insights_swiping() = insights(Made.withLists) {
        end()
        rule.onNodeWithText("Highs after treating lows").performTouchInput { down(centerRight - Offset(20f, 0f)); moveBy(Offset(-300f, 0f)) }
    }
    /** u3-more, fifth: after the swipe, the bar with Undo. */
    @Test fun insights_snoozedBar() = insights(Made.withLists) {
        end()
        rule.onNodeWithText("Highs after treating lows").performTouchInput { swipeLeft() }
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1_000)
    }

    /** To the list's end. */
    private fun end(last: String = "Snoozed") = rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(last))

    private fun toTuning() = rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()

    private fun tuning(answers: InsightsAnswers?, state: TuningState, then: () -> Unit = {}) = insights(answers, tuning = state) { toTuning(); then() }

    private fun setting(name: String, answers: InsightsAnswers?, state: TuningState, then: () -> Unit = {}) =
        insights(answers, tuning = state, start = RoundStart(enabled = true) {}) {
            toTuning()
            rule.onNodeWithText(name).performScrollTo().performClick()
            then()
        }

    private fun tests(name: String) {
        rule.setContent {
            HarmonicApp(
                insights = FakeInsights(Made.settingFirst), tuning = FakeTuning(Made.rounds().copy(lastTests = Made.lastTests)), overnight = FakeOvernight(), askAtBedtime = true,
                carbRatio = FakeCarbRatio(), carbRiseTest = RoundStart(true) {}, startsCarbRatio = true,
            )
        }
        rule.toPage(name)
        take()
    }

    private fun source(name: String, setting: String, answers: InsightsAnswers?) =
        setting(setting, answers, Made.everySource) { rule.onNodeWithText(name).performScrollTo().performClick() }

    private fun insights(
        answers: InsightsAnswers?, watched: Boolean = false, updating: Boolean = false, tuning: TuningState = Made.rounds(), start: RoundStart? = null, then: () -> Unit = {},
    ) {
        rule.setContent {
            HarmonicApp(badges = mapOf(Tab.Day to Badge.Count(1)), insights = FakeInsights(answers).also { it.updating = updating }, tuning = FakeTuning(tuning), carbRiseTest = start)
        }
        rule.onNodeWithContentDescription("Insights").performClick()
        if (watched) toTuning()
        if (watched) rule.onNodeWithContentDescription("Watched change").performClick()
        then()
        take()
    }

    private fun take() {
        if (rule.mainClock.autoAdvance) rule.waitForIdle()
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.startsWith("insights_") }.methodName
        val path = "src/test/snapshots/roborazzi/InsightsPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path)
    }
}
