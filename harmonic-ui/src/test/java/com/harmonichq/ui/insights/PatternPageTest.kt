package com.harmonichq.ui.insights

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.day.DAY_BODY
import com.harmonichq.ui.day.DayAnswer
import com.harmonichq.ui.day.DayState
import com.harmonichq.ui.day.FakeDay
import com.harmonichq.ui.day.Finding
import com.harmonichq.ui.day.Lever
import com.harmonichq.ui.day.SUNDAY
import com.harmonichq.ui.day.counted
import com.harmonichq.ui.day.dayState
import com.harmonichq.ui.day.saturday
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** From a pattern to its causes, its events and their days, and back (`docs/design/pattern-details.md`). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class PatternPageTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val tabs = mutableListOf<Tab?>()

    private fun open(answers: InsightsAnswers, day: FakeDay = FakeDay(dayState(day = counted()))): FakeInsights {
        val link = FakeInsights(answers)
        rule.setContent { HarmonicApp(insights = link, tuning = FakeTuning(), day = day, onTab = tabs::add) }
        rule.onNodeWithContentDescription("Insights").performClick()
        return link
    }

    private fun row(text: String) {
        to(text)
        rule.onNodeWithText(text).performScrollTo().performClick()
    }

    private fun to(text: String) = rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true) or hasAnyDescendant(hasText(text, substring = true)))
    private fun tap(text: String) = rule.onNodeWithText(text, substring = true).performClick()
    private fun back() = rule.onNodeWithContentDescription("Back").performClick()

    @Test
    fun aCauseOpensItsOwnEventsAndLineAndAllHasEveryOne() {
        open(Made.patternFirst)
        row("Late bolus")
        rule.onNode(hasText("Late bolus") and hasText("19")).assertIsSelected()
        rule.onNodeWithText("Peak 218").assertExists()
        rule.onNodeWithText("May 24, 8:05 AM · 30 g", substring = true).assertExists()
        rule.onNodeWithText("May 24, 7:18 PM", substring = true).assertDoesNotExist()
        tap("All")
        rule.onNodeWithText("43 of 137 meals", substring = true).assertIsSelected()
        rule.onNodeWithText("Peak 231").assertExists()
        rule.onNodeWithText("May 24, 7:18 PM", substring = true).assertExists()
    }

    @Test
    fun withOneCauseThereIsNothingToChooseAndTheCountStandsThere() {
        open(Made.tooFewForALine)
        row("Carb undercount")
        rule.onNodeWithText("2 of 9 meals").assertExists()
        rule.onNodeWithText("All").assertDoesNotExist()
        rule.onNodeWithText("Pattern").assertDoesNotExist()
        rule.onNodeWithText("Peak", substring = true).assertDoesNotExist()
    }

    @Test
    fun missedMealsOpenByTheirEventsWithNoCauseToEach() {
        open(Made.missedMeal)
        row("Events")
        rule.onNodeWithText("4 of 19 highs").assertExists()
        rule.onNodeWithText("Peak 260").assertExists()
        rule.onNodeWithText("May 23, 3:20 PM", substring = true).assertExists()
        rule.onAllNodes(hasText("Missed / unannounced meal")).assertCountEquals(1)
    }

    @Test
    fun anEventOfNoCauseIsCalledUnexplained() {
        val behind = Made.patternFirst.behind.mapValues { (_, b) -> b.copy(events = b.events.mapIndexed { i, e -> if (i == 0) e.copy(causes = emptyList()) else e }) }
        open(Made.patternFirst.copy(behind = behind))
        row("Late bolus")
        tap("All")
        rule.onNode(hasText("May 25, 1:12 PM", substring = true) and hasText("unexplained")).assertExists()
    }

    @Test
    fun anEventOpensItsDayWithItMarkedAndBackGoesOneStepAtATime() {
        val day = FakeDay(dayState(day = counted()))
        open(Made.patternFirst, day)
        row("Late bolus")
        tap("May 25, 1:12 PM")
        rule.onNodeWithText("Sun, May 25").assertExists()
        rule.onNodeWithContentDescription("Insights").assertIsSelected()
        assertEquals("the engine works for Day while a day is on screen", Tab.Day, tabs.last())
        rule.onNodeWithContentDescription("1:12 PM marked", substring = true).assertExists()
        rule.onNode(isSelected() and hasAnyDescendant(hasText("Carb undercount"))).assertExists()
        // The gear and Day's questions are the Day tab's.
        rule.onNodeWithContentDescription("Settings").assertDoesNotExist()
        rule.onNodeWithText("Lows").assertDoesNotExist()
        rule.onNodeWithContentDescription("Open the chart").performClick()
        rule.onNodeWithContentDescription("1:12 PM marked", substring = true).assertExists()
        rule.onNodeWithContentDescription("Close").performClick()
        back()
        rule.onNode(hasText("Late bolus") and hasText("19")).assertIsSelected()
        back()
        rule.onNodeWithText("Patterns").assertIsSelected()
    }

    @Test
    fun theDayTabKeepsItsOwnDayAndTheMarkStaysOnItsOwn() {
        val yesterday = SUNDAY.minusDays(1)
        val day = FakeDay(dayState(day = saturday()).let { it.copy(days = it.days + (SUNDAY to counted())) })
        open(Made.patternFirst, day)
        row("Late bolus")
        tap("May 24, 8:05 AM")
        rule.onNodeWithText("Sat, May 24").assertExists()
        rule.onNodeWithContentDescription("8:05 AM marked", substring = true).assertExists()
        // Day tells of nothing at that time, so no row is filled.
        rule.onNode(isSelected() and hasAnyDescendant(hasText("Meal"))).assertDoesNotExist()
        rule.onNodeWithTag(DAY_BODY).performTouchInput { swipeLeft(startX = width * 0.9f, endX = width * 0.2f) }
        rule.onNodeWithText("Sun, May 25").assertExists()
        rule.onNodeWithContentDescription("marked", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Glucose, 1 waiting").performClick()
        rule.onNodeWithText("Sun, May 25").assertExists()
        rule.onNodeWithContentDescription("marked", substring = true).assertDoesNotExist()
        assertEquals(listOf<LocalDate>(yesterday, SUNDAY), day.opened.distinct())
    }

    @Test
    fun aDayNotWorkedOutYetIsNamedAndThenThere() {
        val day = FakeDay(DayState(today = SUNDAY, latest = SUNDAY)).also { it.updating = true; it.later[SUNDAY] = counted() }
        open(Made.patternFirst, day)
        row("Late bolus")
        tap("May 25, 1:12 PM")
        rule.onNodeWithText("Sun, May 25").assertExists()
        rule.onNodeWithText("Processing data").assertExists()
        rule.runOnUiThread { day.answerLater(SUNDAY) }
        rule.onNodeWithContentDescription("1:12 PM marked", substring = true).assertExists()
    }

    /** Day tells of a missed meal where it is highest, and the row there is the event's. */
    @Test
    fun theRowIsWhereDayTellsOfTheCause() {
        val told: DayAnswer = saturday().copy(date = LocalDate.of(2025, 5, 23), findings = listOf(Finding(LocalDate.of(2025, 5, 23).atTime(15, 55), "high", 281.0, listOf(Lever("missed_meal", "Missed / unannounced meal")))))
        open(Made.missedMeal, FakeDay(dayState(day = told)))
        row("Events")
        tap("May 23, 3:20 PM")
        rule.onNodeWithContentDescription("3:20 PM marked", substring = true).assertExists()
        rule.onNode(isSelected() and hasAnyDescendant(hasText("Missed / unannounced meal"))).assertExists()
    }

    @Test
    fun whereNewerAnswersNoLongerHaveThePatternItGoesBack() {
        val link = open(Made.patternFirst)
        row("Late bolus")
        rule.runOnUiThread { link.answers = Made.patternFirst.copy(guidance = Guidance(emptyList())) }
        rule.onNodeWithText("Patterns").assertIsSelected()
        rule.onNodeWithText("None").assertExists()
    }

    @Test
    fun theCauseIsKeptWhenAndroidRestoresTheAppAndSoIsTheEvent() {
        val saved = StateRestorationTester(rule)
        saved.setContent { HarmonicApp(insights = FakeInsights(Made.patternFirst), tuning = FakeTuning(), day = FakeDay(dayState(day = counted()))) }
        rule.onNodeWithContentDescription("Insights").performClick()
        row("Late bolus")
        rule.onNode(hasText("Carb undercount") and hasText("31")).performClick()
        saved.emulateSavedInstanceStateRestore()
        rule.onNode(hasText("Carb undercount") and hasText("31")).assertIsSelected()
        tap("May 25, 1:12 PM")
        saved.emulateSavedInstanceStateRestore()
        rule.onNodeWithContentDescription("1:12 PM marked", substring = true).assertExists()
    }

    /** Restored with the chart open, nothing under it has asked for the day yet. */
    @Test
    fun theOpenedChartIsRestoredWithItsDay() {
        val saved = StateRestorationTester(rule)
        var day = FakeDay(dayState(day = counted()))
        saved.setContent { HarmonicApp(insights = FakeInsights(Made.patternFirst), tuning = FakeTuning(), day = day) }
        rule.onNodeWithContentDescription("Insights").performClick()
        row("Late bolus")
        tap("May 25, 1:12 PM")
        rule.onNodeWithContentDescription("Open the chart").performClick()
        rule.waitForIdle()
        day = FakeDay(DayState(today = SUNDAY, latest = SUNDAY)).also { it.later[SUNDAY] = counted() }
        saved.emulateSavedInstanceStateRestore()
        rule.runOnUiThread { day.answerLater(SUNDAY) }
        rule.onNodeWithContentDescription("Close").assertExists()
        rule.onNodeWithContentDescription("1:12 PM marked", substring = true).assertExists()
        assertEquals(listOf(SUNDAY), day.opened)
    }

    /** The pattern goes while an event's day slides over its page: the day stays, and Back from it leaves the page too. */
    @Test
    fun aPatternThatGoesUnderAnEventsDayLeavesTheDayOpen() {
        val link = open(Made.patternFirst)
        row("Late bolus")
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        tap("May 25, 1:12 PM")
        rule.mainClock.advanceTimeBy(48)
        rule.runOnUiThread { link.answers = Made.patternFirst.copy(guidance = Guidance(emptyList())) }
        rule.mainClock.advanceTimeBy(48)
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText("Sun, May 25").assertExists()
        back()
        rule.onNodeWithText("Patterns").assertIsSelected()
        rule.onNodeWithText("None").assertExists()
    }
}
