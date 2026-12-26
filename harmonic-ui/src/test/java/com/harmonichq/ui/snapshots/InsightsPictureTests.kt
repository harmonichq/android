package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.components.Badge
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.day.FakeDay
import com.harmonichq.ui.day.counted
import com.harmonichq.ui.day.dayState
import com.harmonichq.ui.insights.FakeInsights
import com.harmonichq.ui.insights.FakeTuning
import com.harmonichq.ui.insights.Guidance
import com.harmonichq.ui.insights.InsightsAnswers
import com.harmonichq.ui.insights.LastTest
import com.harmonichq.ui.insights.Made
import com.harmonichq.ui.insights.RoundStart
import com.harmonichq.ui.insights.Setting
import com.harmonichq.ui.insights.TuningState
import com.harmonichq.ui.pump.ProfileSegment
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.tuning.CarbRatioState
import com.harmonichq.ui.tuning.FakeCarbRatio
import com.harmonichq.ui.tuning.FakeCorrection
import com.harmonichq.ui.tuning.FakeOvernight
import com.harmonichq.ui.tuning.StartCheck
import com.harmonichq.ui.tuning.ratioOn
import com.harmonichq.ui.tuning.toPage
import java.io.File
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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
    /** Its key names only the line that is drawn (#310). */
    @Test fun insights_patternNoLine() = insights(Made.tooFewForALine)
    /** The same with text at twice its size: both tabs' words and the count are whole. */
    @Test fun insights_patternsLargeText() { RuntimeEnvironment.setFontScale(2f); insights(Made.severalMoves, tuning = Made.everySource) }
    /** The Tuning tab's count while Patterns is on screen. */
    @Test fun insights_patternsTuningWaits() = insights(Made.severalMoves, tuning = Made.everySource)
    /** Patterns ends with its own Snoozed. */
    @Test fun insights_patternsEnd() = insights(Made.withLists) { end() }
    /** No patterns: None. */
    @Test fun insights_noPatterns() = insights(Made.settingFirst.copy(guidance = Guidance(Made.settingFirst.guidance.candidates.filter { it.kind != "pattern" })))

    /** `docs/design/pattern-details.md`: a pattern's page on All, from the first cause's row, and on the second cause. */
    @Test fun insights_pattern() = pattern(Made.patternFirst, "Carb undercount") { rule.onNodeWithText("All").performClick() }
    @Test fun insights_patternOneCause() = pattern(Made.patternFirst, "Late bolus")
    @Test fun insights_patternCorrections() = pattern(Made.correctionsFirst, "Correction stacking") { rule.onNodeWithText("All").performClick() }
    /** Two meals, so no line; then the habit that is listed by itself, on its card and its page. */
    @Test fun insights_patternFew() = pattern(Made.tooFewForALine, "Carb undercount")
    @Test fun insights_missedMealOpen() = insights(Made.missedMeal)
    @Test fun insights_missedMeal() = pattern(Made.missedMeal, "Events")
    /** The same page with text at twice its size, which cuts no count. */
    @Test fun insights_patternLargeText() { RuntimeEnvironment.setFontScale(2f); pattern(Made.patternFirst, "Late bolus") }
    /** An event's day, and its opened chart. */
    @Test fun insights_eventDay() = eventDay()
    @Test fun insights_eventDayChart() = eventDay { rule.onNodeWithContentDescription("Open the chart").performClick() }

    private fun eventDay(then: () -> Unit = {}) = pattern(Made.patternFirst, "Late bolus") { rule.onNodeWithText("May 25, 1:12 PM", substring = true).performClick(); then() }

    private fun pattern(answers: InsightsAnswers, row: String, then: () -> Unit = {}) = insights(answers) {
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasAnyDescendant(hasText(row)))
        rule.onNodeWithText(row).performScrollTo().performClick()
        then()
    }

    /** Tuning: each setting's day in short, with what waits on it. */
    @Test fun insights_tuning() = tuning(Made.day, Made.dayTested)
    /** A change being watched, one set aside, and nothing measured. */
    @Test fun insights_tuningWatched() = tuning(Made.patternFirst, Made.noRounds)
    @Test fun insights_tuningSnoozed() = tuning(Made.daySnoozed, Made.dayRounds)
    /** The pump's values are not known: nothing is suggested. */
    @Test fun insights_tuningPumpUnknown() = tuning(Made.day, Made.dayTested.copy(programmed = emptyList()))

    /** Three values, on the one with a suggestion; then the one past midnight, in two pieces. */
    @Test fun insights_carbRatio() = setting("Carb ratio", Made.day, Made.dayRounds)
    @Test fun insights_carbRatioPastMidnight() = setting("Carb ratio", Made.day, Made.dayRounds) { choose(0) }
    /** One value all day. */
    @Test fun insights_carbRatioOneValue() = setting("Carb ratio", Made.bothSettings, Made.rounds())
    /** Set aside, with Show. */
    @Test fun insights_carbRatioSnoozed() = setting("Carb ratio", Made.daySnoozed, Made.dayRounds)
    /** Many times of day: the chosen one's value alone, between arrows. */
    @Test fun insights_basal() = setting("Basal", Made.day, Made.dayRounds)
    @Test fun insights_basalByDay() = setting("Basal", Made.day, Made.dayRounds) { choose(3) }
    /** A lower basal on lows alone: nothing measured, and its lows. */
    @Test fun insights_basalLows() = setting("Basal", Made.lowerForLows, Made.rounds())
    /** Just snoozed: Undo, and the hours still chosen. */
    @Test fun insights_basalSnoozedBar() = setting("Basal", Made.settingFirst, Made.rounds()) {
        rule.onNodeWithText("Snooze").performScrollTo().performClick()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1_000)
    }
    /** One value all day, with a change being watched in part of it, and earlier ones. */
    @Test fun insights_basalChanges() = setting("Basal", Made.withLists, Made.rounds()) { rule.onNodeWithText("Changes").performScrollTo() }
    /** Its ratio test is running, on Now: there is no Start. */
    @Test fun insights_carbRatioTestOnNow() = setting("Carb ratio", Made.day, Made.dayRounds, onNow = true) { choose(2) }
    /** The change being watched at its hours. */
    @Test fun insights_basalWatched() = setting("Basal", Made.withLists, Made.rounds(listOf(0 to 1_800, 120 to 1_000, 300 to 1_800).map { (start, rate) -> ProfileSegment(start, rate, 10_000, 34) }))
    @Test fun insights_correctionFactor() = setting("Correction factor", Made.day, Made.dayTested)
    @Test fun insights_correctionFactorNoTests() = setting("Correction factor", Made.day, Made.noRounds)
    @Test fun insights_factorReadings() = setting("Correction factor", Made.day, Made.dayTested) { rule.onNodeWithText("Readings").performScrollTo().performClick() }
    @Test fun insights_factorReadingsLeftOut() = setting("Correction factor", Made.day, Made.leftOut) { rule.onNodeWithText("Readings").performScrollTo().performClick() }
    @Test fun insights_carbRiseTest() = setting("Correction factor", Made.day, Made.dayTested) { rule.onNodeWithText("Carb-rise test").performScrollTo().performClick() }
    @Test fun insights_meals() = setting("Carb ratio", Made.day, Made.dayRounds) { rule.onNodeWithText("Meals").performScrollTo().performClick() }
    /** Before the engine's first answers, what the pump has is there. */
    @Test fun insights_carbRatioNoAnswersYet() = setting("Carb ratio", null, Made.dayRounds, updating = true)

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

    /** What could not be saved: the card as it was, and the words under it. */
    @Test fun insights_patternNotSaved() = insights(Made.withLists, saves = false) {
        end()
        rule.onNodeWithText("Highs after treating lows").performTouchInput { swipeLeft() }
    }
    @Test fun insights_undoNotSaved() = insights(Made.withLists) { link ->
        end()
        rule.onNodeWithText("Highs after treating lows").performTouchInput { swipeLeft() }
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1_000)
        link.saves = false
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1_000)
    }
    @Test fun insights_restoreNotSaved() = insights(Made.withLists, saves = false) { end(); rule.onNodeWithText("Snoozed").performClick(); rule.onNodeWithText("Restore").performClick() }
    @Test fun insights_doneNotSaved() = setting("Basal", Made.settingFirst, Made.rounds(), saves = false) { rule.onNodeWithText("Done").performScrollTo().performClick() }
    @Test fun insights_showNotSaved() = setting("Carb ratio", Made.daySnoozed, Made.dayRounds, saves = false) { rule.onNodeWithText("Show").performScrollTo().performClick() }
    @Test fun insights_endNotSaved() = insights(Made.matured, watched = true, saves = false) { rule.onNodeWithText("End Trial").performScrollTo().performClick() }

    /** To the list's end. */
    private fun end(last: String = "Snoozed") = rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(last))

    private fun toTuning() = rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()

    private fun tuning(answers: InsightsAnswers?, state: TuningState, then: () -> Unit = {}) = insights(answers, tuning = state) { toTuning(); then() }

    /** The app as it is wired, on [name]'s page. */
    private fun setting(name: String, answers: InsightsAnswers?, state: TuningState, updating: Boolean = false, onNow: Boolean = false, saves: Boolean = true, then: () -> Unit = {}) {
        rule.setContent {
            HarmonicApp(
                insights = FakeInsights(answers).also { it.updating = updating; it.saves = saves }, tuning = FakeTuning(state.copy(lastTests = Made.lastTests + listOfNotNull(state.sources.firstOrNull { it.name == "Carb-rise tests" }?.readings?.last()?.let { Setting.CorrectionFactor to LastTest(it.at!!.toLocalDate(), it.value) }))), overnight = FakeOvernight(), askAtBedtime = true,
                carbRatio = FakeCarbRatio(if (onNow) CarbRatioState(round = ratioOn()) else CarbRatioState(check = StartCheck(0.0, null))), carbRiseTest = RoundStart(true) {}, startsCarbRatio = true, correction = FakeCorrection(),
            )
        }
        rule.toPage(name)
        then()
        take()
    }

    private fun choose(stretch: Int) = rule.onNodeWithContentDescription("Time of day").performSemanticsAction(SemanticsActions.SetProgress) { it(stretch.toFloat()) }

    private fun insights(
        answers: InsightsAnswers?, watched: Boolean = false, updating: Boolean = false, tuning: TuningState = Made.rounds(), saves: Boolean = true, then: (FakeInsights) -> Unit = {},
    ) {
        val link = FakeInsights(answers).also { it.updating = updating; it.saves = saves }
        rule.setContent {
            HarmonicApp(badges = mapOf(Tab.Day to Badge.Count(1)), insights = link, day = FakeDay(dayState(prompts = emptyList(), day = counted())), tuning = FakeTuning(tuning))
        }
        rule.onNodeWithContentDescription("Insights").performClick()
        if (watched) toTuning()
        if (watched) rule.onNodeWithText("Basal").performClick()
        if (watched) rule.onNodeWithContentDescription("Watched change").performScrollTo().performClick()
        then(link)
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
