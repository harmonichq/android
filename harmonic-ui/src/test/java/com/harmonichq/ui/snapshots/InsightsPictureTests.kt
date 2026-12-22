package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.components.Badge
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.insights.FakeInsights
import com.harmonichq.ui.insights.FakeTuning
import com.harmonichq.ui.insights.InsightsAnswers
import com.harmonichq.ui.insights.Made
import com.harmonichq.ui.insights.RoundStart
import com.harmonichq.ui.insights.TuningState
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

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

    /** The watched change, Tuning, then Patterns with the first open. */
    @Test fun insights_patternOpen() = insights(Made.patternFirst)
    /** The lock's Insights: a basal suggestion under its bar, closed; nothing watched, so no card above Tuning. */
    @Test fun insights_settingSuggested() = insights(Made.settingFirst)
    /** The same suggestion opened in its place: its evidence, and the filled Done. */
    @Test fun insights_settingOpen() = insights(Made.settingFirst) { rule.onNodeWithText("4 to 7:30 AM").performClick() }
    /** One for recurring lows has no estimate: opened, only its count and Done. */
    @Test fun insights_recurringLowsOpen() = insights(Made.lowerForLows) { rule.onNodeWithText("4 to 7:30 AM").performClick() }
    /** A daytime basal suggestion is under Overnight basal by name, whose own bar is the night's. */
    @Test fun insights_daytimeBasal() = insights(Made.daytimeBasal)
    /** A correction factor the rounds put outside the pump's, in two of three segments. */
    @Test fun insights_correctionSuggested() = insights(Made.patternFirst, tuning = Made.correctionTwice)
    /** One for the whole day has no hours; opened, its five tests. */
    @Test fun insights_correctionOpen() = insights(Made.patternFirst, tuning = Made.correctionSuggested) { rule.onNodeWithText("37 mg/dL/U", substring = true).performClick() }
    /** A setting's suggestion held part way over the Snooze reveal. */
    @Test fun insights_settingSwiping() = insights(Made.settingFirst) {
        rule.onNodeWithText("4 to 7:30 AM").performTouchInput { down(centerRight - Offset(20f, 0f)); moveBy(Offset(-300f, 0f)) }
    }

    /** The Tuning page: a suggestion, two that look right, and Start. */
    @Test fun insights_tuning() = tuning(Made.settingFirst, Made.rounds())
    /** Two settings suggested from everyday history. */
    @Test fun insights_tuningBothSettings() = tuning(Made.bothSettings, Made.correctionSuggested)
    /** Everyday history agrees with the pump: overnight basal and carb ratio look right. */
    @Test fun insights_tuningLooksRight() = tuning(Made.allAgrees, Made.rounds())
    /** Each part of the day has its own carb ratio, and its own measured one. */
    @Test fun insights_tuningTwoRatios() = tuning(Made.twoRatios, Made.rounds(Made.threeSegments))
    /** A lower basal for recurring lows, at hours with no nights to measure: Suggested over the other hours' figure. */
    @Test fun insights_tuningRecurringLows() = tuning(Made.lowerForLows, Made.rounds())
    /** A carb ratio range that excludes the pump's, with nothing suggested: neither word. */
    @Test fun insights_tuningHeld() = tuning(Made.heldForMeals, Made.rounds())
    /** Segments that differ, and more than one suggestion: no value beside Suggested. */
    @Test fun insights_tuningSegments() = tuning(Made.daytimeBasal, Made.correctionTwice)
    /** No readings: empty bars, No data and Programmed. */
    @Test fun insights_tuningNoReadings() = tuning(null, Made.noRounds)
    /** A round runs, or its report is not answered: Start is dark. */
    @Test fun insights_tuningStartDark() = tuning(Made.patternFirst, Made.rounds(), RoundStart(enabled = false) {})
    /** Before the carb-rise test is in the app there is no Start. */
    @Test fun insights_tuningNoStart() = tuning(Made.patternFirst, Made.rounds(), start = null)
    /** Text at twice its size: no value is split or cut. */
    @Test fun insights_tuningLargeText() { RuntimeEnvironment.setFontScale(2f); tuning(Made.settingFirst, Made.rounds()) }
    /** u2-open, right: the change being watched, while the engine does not yet accept End. */
    @Test fun insights_watchedChange() = insights(Made.patternFirst, watched = true)
    /** The watched change once the engine accepts End: End Trial at its foot. */
    @Test fun insights_watchedChangeCanEnd() = insights(Made.matured, watched = true)
    /** Before the engine's first answers, while it works: Tuning over the ring and its words. */
    @Test fun insights_noAnswersYet() = insights(null, updating = true)
    /** No answers and nothing being worked out: Tuning alone. */
    @Test fun insights_empty() = insights(null)
    /** Older answers while newer ones are worked out: "Updating" beside the gear. */
    @Test fun insights_updating() = insights(Made.patternFirst, updating = true)
    /** u3-more, first: the list ends with Previous and Snoozed. */
    @Test fun insights_listEnd() = insights(Made.withLists) { end() }
    /** u3-more, second: every earlier Trial and its result. */
    @Test fun insights_previous() = insights(Made.withLists) { end(); rule.onNodeWithText("Previous").performClick() }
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
    private fun end() = rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Snoozed"))

    private fun tuning(answers: InsightsAnswers?, state: TuningState, start: RoundStart? = RoundStart(enabled = true) {}) =
        insights(answers, tuning = state, start = start) { rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick() }

    private fun insights(
        answers: InsightsAnswers?, watched: Boolean = false, updating: Boolean = false, tuning: TuningState = Made.rounds(), start: RoundStart? = null, then: () -> Unit = {},
    ) {
        rule.setContent {
            HarmonicApp(badges = mapOf(Tab.Day to Badge.Count(1)), insights = FakeInsights(answers).also { it.updating = updating }, tuning = FakeTuning(tuning), carbRiseTest = start)
        }
        rule.onNodeWithContentDescription("Insights").performClick()
        if (watched) rule.onNodeWithContentDescription("Watched change").performClick()
        then()
        if (rule.mainClock.autoAdvance) rule.waitForIdle()
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.startsWith("insights_") }.methodName
        val path = "src/test/snapshots/roborazzi/InsightsPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path)
    }
}
