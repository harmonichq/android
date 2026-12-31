package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.day.DAY_BODY
import com.harmonichq.ui.day.DayState
import com.harmonichq.ui.day.FakeDay
import com.harmonichq.ui.day.LOW_SAT
import com.harmonichq.ui.day.LOW_WED
import com.harmonichq.ui.day.RISE_THU
import com.harmonichq.ui.day.SUNDAY
import com.harmonichq.ui.day.bunched
import com.harmonichq.ui.day.counted
import com.harmonichq.ui.day.extended
import com.harmonichq.ui.day.dayState
import com.harmonichq.ui.day.sunday
import com.harmonichq.ui.day.travelled
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.Made
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalTime

/**
 * Day, its opened chart, the date picker and the Lows and Rises panel in every state the design
 * lists, at the design's 360 x 780 dp, dark, each the size of one phone in `mockups/now/`. Every
 * reading, dose and date in them is made up.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class DayPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** `d1-day.png`, right: one low to answer. */
    @Test fun day_lows() = day(dayState())
    /** Today, at 2:30 PM: the line stops at the last reading and the rest of the chart is empty. */
    /** A delivered suggestion at 10:20 AM, named "Suggested" in the list, as in sg4-final. */
    @Test fun day_suggested() = day(dayState(day = sunday(suggested = true))) { rule.onAllNodesWithText("Suggested")[1].performScrollTo() }
    /** The same day's Insulin card: the suggestion's 0.30 U counted as Suggested, apart from Correction (#78). */
    @Test fun day_suggestedInsulin() = day(dayState(day = sunday(suggested = true))) { rule.onAllNodesWithText("Suggested")[0].performScrollTo() }
    /** The pump's records do not say the profile's rate: Basal and Control-IQ print no figure and share one plain piece of the bar (#297). */
    @Test fun day_profileUnknown() = day(dayState(prompts = emptyList(), day = sunday().let { d -> d.copy(timeline = d.timeline.copy(insulinTotals = d.timeline.insulinTotals?.copy(basalProgrammed = null))) }))
    /** A suspend from before midnight to 1 AM with no profile rate in the pump's records: drawn from the day's start, as the card counts it (#297). */
    @Test fun day_suspendedOverMidnight() = day(dayState(prompts = emptyList(), day = sunday().let { d ->
        d.copy(profileRateBefore = 0.85, timeline = d.timeline.copy(basal = d.timeline.basal.mapIndexed { i, b -> if (i < 3) b.copy(basalRate = 0.0, profileBasalRate = null) else b }))
    }))
    /** A pre-bolus 18 minutes before the 1:12 PM meal, its own row with the minutes, as in pb7-final. */
    @Test fun day_preBolus() = day(dayState(day = sunday(preBolus = 18))) { rule.onNodeWithText("Pre-bolus").performScrollTo() }
    /** #324: finished, stopped early and counted by Insights, with a part the phone does not have, and still running. */
    @Test fun day_extended() = day(dayState(day = extended())) { rule.onNodeWithText("Extended, 2 h").performScrollTo(); rule.onNodeWithText("Extended, so far").performScrollTo() }
    @Test fun day_today() = day(dayState(day = sunday(until = LocalTime.of(14, 27))))
    /** w1-working.png, right: the day shown is older than the store, "Updating" beside the gear. */
    @Test fun day_updating() = day(dayState(day = sunday(until = LocalTime.of(14, 27)))) { it.updating = true }
    /** Before the engine's first answers, while it works: the ring and its words under the title. */
    @Test fun day_waiting() = day(DayState(today = SUNDAY)) { it.updating = true }
    /** Swiped to a day that is not worked out yet: its name at once, the ring and its words for its body (#153). */
    @Test fun day_swipedWaiting() = day(dayState()) {
        rule.onNodeWithTag(DAY_BODY).performTouchInput { swipeRight(startX = width * 0.2f, endX = width * 0.9f) }
        it.updating = true
    }
    /** Every question answered: no Lows row and no count on the tab. */
    @Test fun day_answered() = day(dayState(prompts = listOf(LOW_SAT.copy(answer = "no"))))
    /** A low and a rise to answer: both rows, and the tab counts both. */
    @Test fun day_lowsAndRises() = day(dayState(prompts = listOf(LOW_SAT, RISE_THU)))
    /** Lower down: logged carbs and a site change in the day's list. */
    @Test fun day_logged() = day(dayState(day = sunday(logged = true))) {
        rule.onNodeWithText("Carbs").performScrollTo()
    }

    /** A meal's causes are under its name, one to a line (#367). */
    @Test fun day_twoCauses() = day(dayState(prompts = emptyList(), day = counted())) { rule.onNodeWithText("Late bolus").performScrollTo() }

    /** Five boluses from 3:22 to 3:34 PM stand at 3:30, and Control-IQ's own are grey (#310). */
    @Test fun day_bunched() = day(dayState(prompts = emptyList(), day = bunched()))
    /** Its list: Control-IQ's by name, and logged carbs that open. */
    @Test fun day_bunchedList() = day(dayState(prompts = emptyList(), day = bunched())) { rule.onNodeWithText("Site change").performScrollTo(); rule.onNodeWithText("50 g").performScrollTo() }
    @Test fun chart_bunched() = day(dayState(prompts = emptyList(), day = bunched())) { rule.onNodeWithContentDescription("Open the chart").performClick() }
    /** The panel a logged entry opens (#310). */
    @Test fun carbs_open() = carbs {}
    @Test fun carbs_changed() = carbs {
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.onNode(hasSetTextAction()).performTextInput("5")
    }
    @Test fun carbs_notChanged() = carbs {
        it.writes = false
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.onNode(hasSetTextAction()).performTextInput("5")
        rule.onNodeWithText("Change").performClick()
    }

    @Test fun carbs_remove() = carbs(screen = true) { rule.onNodeWithText("Remove").performClick() }

    private fun carbs(screen: Boolean = false, act: (FakeDay) -> Unit) = day(dayState(prompts = emptyList(), day = bunched()), screen) {
        rule.onNodeWithText("50 g").performScrollTo().performClick()
        rule.waitForIdle()
        act(it)
    }

    /** `d2-full.png`, right. */
    @Test fun chart_open() = day(dayState()) { rule.onNodeWithContentDescription("Open the chart").performClick() }
    /** The opened chart's key with logged carbs, a site change and suspends. */
    @Test fun chart_logged() = day(dayState(day = sunday(logged = true))) { rule.onNodeWithContentDescription("Open the chart").performClick() }

    /** d9-moved.png: a day the clock moved on, in the order it was lived (#181). */
    @Test fun chart_movedWest() = moved(14.0, -3.0)
    @Test fun chart_movedEast() = moved(14.0, 3.0)
    /** Late in the evening: the words go left of the line, inside the chart. */
    @Test fun chart_movedLate() = moved(22.5, -9.0)
    /** One hour, twice: the hours' words nearest. */
    @Test fun chart_savingEnds() = moved(2.0, -1.0)
    /** The longest words. */
    @Test fun chart_movedByHalfAnHourToo() = moved(12.5, -5.5)
    /** The same day on its page. */
    @Test fun day_movedWest() = day(dayState(day = travelled(14.0, -3.0)))

    private fun moved(at: Double, hours: Double) = day(dayState(day = travelled(at, hours))) {
        rule.onNodeWithContentDescription("Open the chart").performClick()
    }

    /** `d3-lows.png`, left. */
    @Test fun lows_question() = day(dayState(prompts = listOf(LOW_SAT, LOW_WED))) { rule.onNodeWithText("Lows").performClick() }
    /** `d3-lows.png`, right. */
    @Test fun lows_yes() = day(dayState(prompts = listOf(LOW_SAT, LOW_WED))) {
        rule.onNodeWithText("Lows").performClick()
        rule.onNodeWithText("Yes").performClick()
        rule.onNodeWithContentDescription("Carbs, grams").performTextInput("15")
    }
    /** The second low after answering the first. */
    @Test fun lows_second() = day(dayState(prompts = listOf(LOW_SAT, LOW_WED))) {
        rule.onNodeWithText("Lows").performClick()
        rule.onNodeWithText("No").performClick()
    }
    /** An answer that could not be saved: the question stays, with what he typed. */
    @Test fun lows_notSaved() = day(dayState(prompts = listOf(LOW_SAT, LOW_WED))) {
        it.writes = false
        rule.onNodeWithText("Lows").performClick()
        rule.onNodeWithText("No").performClick()
    }
    @Test fun lows_carbsNotSaved() = day(dayState(prompts = listOf(LOW_SAT, LOW_WED))) {
        it.writes = false
        rule.onNodeWithText("Lows").performClick()
        rule.onNodeWithText("Yes").performClick()
        rule.onNodeWithContentDescription("Carbs, grams").performTextInput("15")
        rule.onNodeWithText("Next").performClick()
    }
    /** A rise: no False low. */
    @Test fun rises_question() = day(dayState(prompts = listOf(LOW_SAT, RISE_THU))) { rule.onNodeWithText("Rises").performClick() }

    /** `d7-views.png`, A. */
    @Test fun picker_weeks() = day(dayState()) { rule.onNodeWithText("Sun, May 25").performClick() }

    private fun day(state: DayState, screen: Boolean = false, act: (FakeDay) -> Unit = {}) {
        val link = FakeDay(state)
        rule.setContent { HarmonicApp(pump = FakePump(Made.connected), day = link) }
        rule.onNodeWithText(Tab.Day.title).performClick()
        rule.waitForIdle()
        act(link)
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.contains('_') }.methodName
        val path = "src/test/snapshots/roborazzi/DayPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path, screen = screen)
    }
}
