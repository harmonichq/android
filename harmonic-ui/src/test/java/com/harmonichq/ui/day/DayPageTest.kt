package com.harmonichq.ui.day

import com.harmonichq.ui.assertNoAutofillFields
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.Made
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.tuning.CARB_RISE_TEST
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class DayPageTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun open(state: DayState): FakeDay {
        val link = FakeDay(state)
        rule.setContent { HarmonicApp(pump = FakePump(Made.connected), day = link) }
        rule.onNodeWithText(Tab.Day.title).performClick()
        rule.waitForIdle()
        return link
    }

    @Test fun opensOnTheLatestDayWithReadings() {
        val link = open(dayState())
        rule.onNodeWithText("Sun, May 25").assertExists()
        assertEquals(listOf(SUNDAY), link.opened)
    }

    @Test fun keepsTheDayOnScreenUntilThePickedOneIsAnswered() {
        val link = open(dayState())
        link.later[SUNDAY.minusDays(1)] = saturday()
        rule.onNodeWithText("Sun, May 25").performClick()
        rule.onNodeWithContentDescription("Sat, May 24").performClick()
        rule.waitForIdle()
        assertEquals(SUNDAY.minusDays(1), link.opened.last())
        rule.onNodeWithText("Sun, May 25").assertExists()
        rule.onNodeWithText("62.4", substring = true).assertExists()

        link.answerLater(SUNDAY.minusDays(1))
        rule.waitForIdle()
        rule.onNodeWithText("Sat, May 24").assertExists()
        rule.onNodeWithText("49.3", substring = true).assertExists()
    }

    @Test fun theTabCountsEveryQuestionLeft() {
        open(dayState(prompts = listOf(LOW_SAT, LOW_WED, RISE_THU)))
        rule.onNodeWithContentDescription("Glucose, 3 waiting").assertExists()
        rule.onNodeWithContentDescription("Lows, 2").assertExists()
        rule.onNodeWithContentDescription("Rises, 1").assertExists()
    }

    @Test fun answersOneLowAtATimeThenCloses() {
        val link = open(dayState(prompts = listOf(LOW_SAT, LOW_WED)))
        rule.onNodeWithText("Lows").performClick()
        rule.onNodeWithText("1 of 2").assertExists()
        rule.onNodeWithText("No").performClick()
        rule.onNodeWithText("2 of 2").assertExists()
        rule.onNodeWithText("Wed, May 21, 3:10 AM").assertExists()

        rule.onNodeWithText("Yes").performClick()
        rule.onNodeWithText("Next").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Carbs, grams").performTextInput("15")
        rule.onNodeWithText("Next").assertIsEnabled().performClick()
        rule.waitForIdle()

        assertEquals(listOf(LOW_SAT to PromptAnswer.No, LOW_WED to PromptAnswer.Carbs(15)), link.answers)
        rule.onNodeWithText("2 of 2").assertDoesNotExist()
        rule.onNodeWithText("Lows").assertDoesNotExist()
        rule.onNodeWithContentDescription("Glucose").assertExists()
    }

    @Test fun aRiseHasNoFalseLow() {
        val link = open(dayState(prompts = listOf(RISE_THU)))
        rule.onNodeWithText("Rises").performClick()
        rule.onNodeWithText("False low").assertDoesNotExist()
        rule.onNodeWithText("Not sure").performClick()
        assertEquals(listOf(RISE_THU to PromptAnswer.NotSure), link.answers)
    }

    @Test fun theChartOpensFullScreenAndCloses() {
        open(dayState())
        rule.onNodeWithContentDescription("Open the chart").performClick()
        rule.onNodeWithText("Late bolus").assertExists()
        rule.onNodeWithText("Pump profile").assertExists()
        rule.onNodeWithContentDescription("Close").performClick()
        rule.onNodeWithText("Insulin").assertExists()
    }

    @Test fun aDayTheClockMovedOnListsItsDosesInTheOrderLived() {
        // The 1:12 PM meal came before the move at 2 PM, and the one at 2:50 PM is at 11:50 AM by the new clock.
        val events = travelled(14.0, -3.0).events()
        assertEquals(listOf("6:55 AM", "8:20 AM", "10:20 AM", "1:10 PM", "1:12 PM", "11:50 AM", "1:20 PM", "3:35 PM", "6:20 PM"), events.map { DayText.time(it.t) })
        open(dayState(day = travelled(14.0, -3.0)))
        rule.onNodeWithContentDescription("Glucose, insulin and carbs, Sun, May 25, Clock back 3 h").assertExists()
    }

    @Test fun theDayDoesNotRunOnAcrossAnHourOfTheNext() {
        // 10 PM became 1 AM, and an hour later 2 AM became 11 PM.
        val midnight = SUNDAY.atStartOfDay()
        fun axis(vararg stretches: Stretch) = DayAxis(sunday().let { it.copy(timeline = it.timeline.copy(stretches = stretches.toList())) })
        val crossed = axis(Stretch(midnight, midnight.plusHours(22), null, 180), Stretch(midnight.plusHours(23), midnight.plusDays(1), -180, null))
        assertEquals(false, crossed.runsOn(0))
        assertEquals(listOf(180, -180), crossed.moves.map { it.second })
        val moved = axis(Stretch(midnight, midnight.plusHours(14), null, -180), Stretch(midnight.plusHours(11), midnight.plusDays(1), -180, null))
        assertEquals(true, moved.runsOn(0))
        assertEquals(listOf(-180), moved.moves.map { it.second })
        assertEquals(27 * 3600L, moved.length)
        // 11 AM to 2 PM was lived twice: a time in it is the later one, as in the analysis.
        assertEquals(15 * 3600L, moved.at(midnight.plusHours(12)))
        assertEquals(10 * 3600L, moved.at(midnight.plusHours(10)))
        assertEquals(null, crossed.at(midnight.plusMinutes(22 * 60 + 30)))
    }

    @Test fun aMovesWordsStayInsideTheChartAndClearOfTheLine() {
        val chart = Rect(0f, 8f, 280f, 250f)
        // A line that fills the middle of the chart, with room above it.
        val line = listOf((0..288).map { Offset(chart.width * it / 288, 130f + 60 * kotlin.math.sin(it / 20f)) })
        for (width in listOf(80f, 125f, 170f)) for (x in 0..280 step 5) {
            val words = Rect(clearSpot(x.toFloat(), Size(width, 16f), chart, line, emptyList(), 4f), Size(width, 16f))
            assertTrue("$words", words.left >= chart.left && words.right <= chart.right && words.top >= chart.top && words.bottom <= chart.bottom)
            assertTrue("$words covers the line", line[0].none { words.contains(it) })
        }
        // Two moves close together: neither one's words cover the other's.
        val first = Rect(clearSpot(250f, Size(125f, 16f), chart, line, emptyList(), 4f), Size(125f, 16f))
        val second = Rect(clearSpot(262f, Size(125f, 16f), chart, line, listOf(first), 4f), Size(125f, 16f))
        assertTrue("$first $second", !first.overlaps(second))
    }

    @Test fun aRoundsCarbsAreItsOwn() {
        val day = sunday(logged = true)
        open(dayState(day = day.copy(carbEntries = day.carbEntries.map { it.copy(note = CarbEntry.ROUND_NOTE + "r1") })))
        rule.onNodeWithText("Carb-rise test").performScrollTo().assertIsDisplayed()
    }

    @Test fun aPreBolusIsItsOwnRowWithTheMinutesToItsMeal() {
        open(dayState(day = sunday(preBolus = 18)))
        rule.onNodeWithText("Pre-bolus").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("18 min").assertIsDisplayed()
    }

    @Test fun aPreBolusWithNoMealShowsNoMinutes() {
        open(dayState(day = sunday(preBolus = -1)))
        rule.onNodeWithText("Pre-bolus").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("18 min").assertDoesNotExist()
    }

    @Test fun theInsulinCardCountsSuggestedBolusesApartFromCorrection() {
        open(dayState(day = sunday(suggested = true)))
        rule.onNodeWithText("3.90").assertIsDisplayed()
        rule.onAllNodesWithText("Suggested").assertCountEquals(2)
        rule.onNodeWithText("0.30").assertIsDisplayed()
    }

    @Test fun aDayWithNoSuggestedBolusHasNoSuggestedPart() {
        open(dayState())
        rule.onNodeWithText("4.20").assertIsDisplayed()
        rule.onNodeWithText("Suggested").assertDoesNotExist()
    }

    /** The Insulin card's printed figures for a day of [totals]: Set basal, Meal, Correction, Control-IQ and the total, in that order. */
    private fun card(totals: InsulinTotals, vararg printed: String) {
        val day = sunday()
        open(dayState(day = day.copy(timeline = day.timeline.copy(insulinTotals = totals, boluses = emptyList()))))
        val left = { text: String -> rule.onAllNodesWithText(text).fetchSemanticsNodes().map { it.boundsInRoot.left } }
        listOf("Set basal", "Meal", "Correction", "Control-IQ").zip(printed.toList()).forEach { (name, units) ->
            // A figure starts at its label's square, a little left of the label's words.
            val label = left(name).single()
            assertTrue("$units under $name", left(units).any { label - it in 0f..with(rule.density) { 16.dp.toPx() } })
        }
        rule.onNodeWithText(printed.last()).assertExists()
    }

    @Test fun basalIsTheProfilesAndWhatWasGivenAboveItIsControlIqs() =
        card(InsulinTotals(29.4, 22.1, 4.2, 6.8, 62.5, 20.4), "20.40", "22.10", "4.20", "15.80", "62.50 U")

    @Test fun whatWasHeldBackComesOffControlIqsBoluses() =
        card(InsulinTotals(18.0, 22.1, 4.2, 6.8, 51.1, 20.4), "20.40", "22.10", "4.20", "4.40", "51.10 U")

    @Test fun moreHeldBackThanGivenIsANegativeNumber() =
        card(InsulinTotals(15.329, 28.75, 5.33, 0.0, 49.409, 17.742), "17.74", "28.75", "5.33", "−2.41", "49.41 U")

    @Test fun aDaySuspendedThroughoutHasNoBasalDrawn() =
        card(InsulinTotals(0.0, 5.0, 0.0, 0.0, 5.0, 20.4), "20.40", "5.00", "0.00", "−20.40", "5.00 U")

    @Test fun withTheProfilesRateUnknownNeitherBasalNorControlIqIsGiven() =
        card(InsulinTotals(29.4, 22.1, 4.2, 6.8, 62.5, null), "–", "22.10", "4.20", "–", "62.50 U")

    @Test fun thePartsAsPrintedAddUpToTheTotalAsPrinted() {
        // Each rounded by itself reads 10.00, 1.00, 1.00 and 3.00, one hundredth short of 15.01.
        card(InsulinTotals(13.0032, 1.0034, 1.0034, 0.0, 15.01, 10.0), "10.00", "1.01", "1.00", "3.00", "15.01 U")
    }

    @Test fun controlIqOffAllDayIsZeroAndNotMinusZero() =
        // A sum of the same deliveries in floating point: a hair under the profile's.
        card(InsulinTotals(14.399999999999988, 5.0, 0.0, 0.0, 19.399999999999988, 14.4), "14.40", "5.00", "0.00", "0.00", "19.40 U")

    private fun drag(from: Float, to: Float) = rule.onNodeWithTag(DAY_BODY).performTouchInput {
        swipe(Offset(width * from, centerY), Offset(width * to, centerY), durationMillis = 400)
    }

    @Test fun aSwipeRightStepsToThePreviousDay() {
        val link = open(dayState())
        link.later[SUNDAY.minusDays(1)] = saturday()
        drag(from = 0.2f, to = 0.9f)
        rule.waitForIdle()
        rule.onNodeWithText("Sat, May 24").assertExists()
        assertEquals(SUNDAY.minusDays(1), link.opened.last())
        rule.onNodeWithText("Processing data").assertIsDisplayed()
        link.answerLater(SUNDAY.minusDays(1))
        rule.waitForIdle()
        rule.onNodeWithText("Processing data").assertDoesNotExist()
        rule.onNodeWithText("49.30", substring = true).assertExists()
    }

    @Test fun aSwipeLeftStepsToTheNextDay() {
        val link = open(dayState().let { it.copy(days = it.days + (SUNDAY.minusDays(1) to saturday())) })
        rule.onNodeWithText("Sun, May 25").performClick()
        rule.onNodeWithContentDescription("Sat, May 24").performClick()
        rule.onNodeWithText("Sat, May 24").assertExists()
        drag(from = 0.8f, to = 0.1f)
        rule.waitForIdle()
        rule.onNodeWithText("Sun, May 25").assertExists()
    }

    /** A day's boluses, counting the times Day reads them through: once each time it builds that day. */
    private class Read(private val boluses: List<Bolus>) : AbstractList<Bolus>() {
        var times = 0
        override val size get() = boluses.size
        override fun get(index: Int) = boluses[index].also { if (index == 0) times++ }
    }

    /** The answered days, counting the times Day looks one up: at least once each time it builds the swipe. */
    private class LookedUp(private val days: Map<LocalDate, DayAnswer>) : Map<LocalDate, DayAnswer> by days {
        var times = 0
        override fun get(key: LocalDate) = days[key].also { times++ }
    }

    private fun DayAnswer.counted(read: Read) = copy(timeline = timeline.copy(boluses = read))

    @Test fun aSwipeMovesBothDaysWithoutBuildingThemAgain() {
        val sunday = Read(sunday().timeline.boluses)
        val saturday = Read(saturday().timeline.boluses)
        val days = LookedUp(mapOf(SUNDAY to sunday().counted(sunday), SUNDAY.minusDays(1) to saturday().counted(saturday)))
        open(dayState().copy(days = days))
        val body = rule.onNodeWithTag(DAY_BODY)
        body.performTouchInput { down(Offset(width * 0.2f, centerY)); moveBy(Offset(width * 0.1f, 0f)) }
        val left = rule.onNodeWithText("49.30", substring = true).getBoundsInRoot().left
        val built = Triple(days.times, sunday.times, saturday.times)
        repeat(5) {
            body.performTouchInput { moveBy(Offset(width * 0.05f, 0f)) }
            rule.waitForIdle()
        }
        assertTrue(rule.onNodeWithText("49.30", substring = true).getBoundsInRoot().left > left + 80.dp)
        assertEquals(built, Triple(days.times, sunday.times, saturday.times))
        body.performTouchInput { cancel() }
    }

    @Test fun aNewAnswerElsewhereLeavesTheDaysListAsItWas() {
        val sunday = Read(sunday().timeline.boluses)
        val link = open(dayState(day = sunday().counted(sunday)))
        val built = sunday.times
        link.state = link.state.copy(prompts = listOf(LOW_SAT, LOW_WED))
        rule.onNodeWithContentDescription("Lows, 2").assertExists()
        assertEquals(built, sunday.times)
    }

    @Test fun theLatestDayResistsASwipeLeft() {
        val link = open(dayState())
        drag(from = 0.8f, to = 0.1f)
        rule.waitForIdle()
        rule.onNodeWithText("Sun, May 25").assertExists()
        assertEquals(listOf(SUNDAY), link.opened)
    }

    @Test fun aShortSwipeEasesBackAndOpensNothing() {
        val link = open(dayState())
        drag(from = 0.4f, to = 0.6f)
        rule.waitForIdle()
        rule.onNodeWithText("Sun, May 25").assertExists()
        assertEquals(listOf(SUNDAY), link.opened)
    }

    @Test fun aPressAtTheScreenEdgeIsTheSystems() {
        open(dayState())
        drag(from = 0.0f, to = 0.9f)
        rule.waitForIdle()
        rule.onNodeWithText("Sun, May 25").assertExists()
    }

    @Test fun aVerticalDragScrollsAndNeverSteps() {
        open(dayState())
        rule.onNodeWithTag(DAY_BODY).performTouchInput { swipe(Offset(width * 0.5f, height * 0.8f), Offset(width * 0.9f, height * 0.1f), durationMillis = 400) }
        rule.waitForIdle()
        rule.onNodeWithText("Sun, May 25").assertExists()
    }

    @Test fun theGramsBoxIsNotAutofilled() {
        open(dayState(prompts = listOf(LOW_SAT)))
        rule.onNodeWithText("Lows").performClick()
        rule.onNodeWithText("Yes").performClick()
        rule.assertNoAutofillFields()
    }

    @Test fun beforeAnyAnswerDayIsTheBareTab() {
        open(DayState(today = SUNDAY))
        rule.onNodeWithContentDescription("Settings").assertExists()
        rule.onNodeWithText("Insulin").assertDoesNotExist()
        rule.onNodeWithContentDescription("Open the chart").assertDoesNotExist()
    }

    /** Day with [bunched]'s mistyped 50 g open in its panel. */
    private fun openCarbs(): FakeDay {
        val link = open(dayState(prompts = emptyList(), day = bunched()))
        rule.onNodeWithText("50 g").performScrollTo().performClick()
        rule.onNodeWithText("Sun, May 25, 11:40 AM · 50 g").assertExists()
        return link
    }
    private fun type(grams: String) {
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.onNode(hasSetTextAction()).performTextInput(grams)
    }
    private fun FakeDay.logged() = state.days.getValue(SUNDAY).carbEntries.map { it.grams }

    @Test fun loggedCarbsAreChanged() {
        val link = openCarbs()
        rule.onNodeWithText("Change").assertIsNotEnabled()
        for (none in listOf("", "0")) { type(none); rule.onNodeWithText("Change").assertIsNotEnabled() }
        type("5")
        rule.onNodeWithText("Change").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf(5.0, 15.0), link.logged())
        rule.onNodeWithText("Change").assertDoesNotExist()
        rule.onNodeWithText("5 g").assertExists()
    }

    @Test fun loggedCarbsAreRemovedOnceItIsConfirmed() {
        val link = openCarbs()
        rule.onNodeWithText("Remove").performClick()
        rule.onNodeWithText("Remove 50 g carbs").assertExists()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(listOf(50.0, 15.0), link.logged())
        rule.onNodeWithText("Remove").performClick()
        rule.onNode(hasText("Remove") and hasAnyAncestor(isDialog())).performClick()
        rule.waitForIdle()
        assertEquals(listOf(15.0), link.logged())
        rule.onNodeWithText("Change").assertDoesNotExist()
        rule.onNodeWithText("50 g").assertDoesNotExist()
    }

    @Test fun carbsThatCouldNotBeWrittenSaySoAndCanBeTriedAgain() {
        val link = openCarbs()
        link.writes = false
        type("5")
        val change = rule.onNodeWithText("Change").getBoundsInRoot()
        rule.onNodeWithText("Change").performClick()
        rule.onNodeWithText("Couldn't change").assertExists()
        assertEquals("nothing moves", change, rule.onNodeWithText("Change").getBoundsInRoot())
        assertEquals(listOf(50.0, 15.0), link.logged())
        link.writes = true
        rule.onNodeWithText("Change").performClick()
        rule.waitForIdle()
        assertEquals(listOf(5.0, 15.0), link.logged())
    }

    @Test fun aQuestionWhoseAnswerCouldNotBeSavedStaysAndSaysSo() {
        val link = open(dayState(prompts = listOf(LOW_SAT, LOW_WED)))
        link.writes = false
        rule.onNodeWithText("Lows").performClick()
        val no = rule.onNodeWithText("No").getBoundsInRoot()
        for (answer in listOf("No", "False low", "Not sure")) {
            rule.onNodeWithText(answer).performClick()
            rule.onNodeWithText("Couldn't save").assertExists()
            rule.onNodeWithText("1 of 2").assertExists()
        }
        assertEquals("nothing moves", no, rule.onNodeWithText("No").getBoundsInRoot())
        rule.onNodeWithText("Yes").performClick()
        rule.onNodeWithContentDescription("Carbs, grams").performTextInput("15")
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Couldn't save").assertExists()
        assertEquals(emptyList<Any>(), link.answers)
        link.writes = true
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("2 of 2").assertExists()
        rule.onNodeWithText("Couldn't save").assertDoesNotExist()
        assertEquals(listOf(LOW_SAT to PromptAnswer.Carbs(15)), link.answers)
    }

    @Test fun carbsOfABolusOrARoundDoNotOpen() {
        open(dayState(prompts = emptyList(), day = bunched()))
        for (row in listOf("13 g", CARB_RISE_TEST)) {
            rule.onNodeWithText(row).performScrollTo().performClick()
            rule.onNodeWithText("Remove").assertDoesNotExist()
        }
    }

    @Test fun whatControlIqGaveByItselfIsNamedControlIq() {
        val controlIq = bunched().events().filterIsInstance<DayEvent.Correction>().filter { it.name == "Control-IQ" }
        assertEquals(listOf(SUNDAY.atTime(4, 10), SUNDAY.atTime(16, 20)), controlIq.map { it.t })
    }

    /** 12 dp an hour, as the chart has it on a phone. */
    private fun food(events: List<DayEvent>) = food(events, { (it.t.hour * 60 + it.t.minute) / 5f }, glyph = 16f, together = 6f, right = 288f).map { Triple(it.carbs, it.x, it.count) }

    @Test fun foodStandsAtItsOwnTimeHoweverCloseTheNextIs() {
        fun meal(hour: Int, minute: Int) = DayEvent.Meal(SUNDAY.atTime(hour, minute), 1.0, 10.0, emptyList())
        fun carbs(hour: Int, minute: Int) = DayEvent.Carbs(CarbEntry(1, SUNDAY.atTime(hour, minute), 10.0, "exact", "manual"))
        assertEquals(listOf(Triple(false, 144f, 1), Triple(true, 150f, 1), Triple(false, 156f, 1)), food(listOf(meal(12, 0), carbs(12, 30), meal(13, 0))))
        // Two of a kind within half an hour are one, midway; the next is not drawn in with them.
        assertEquals(listOf(Triple(false, 146f, 2), Triple(false, 151f, 1)), food(listOf(meal(12, 0), meal(12, 20), meal(12, 35))))
    }

    @Test fun aCountStandsOnItsGlyphWhenNeitherSideIsFree() {
        fun sides(vararg marks: Pair<Float, Int>) = countSides(marks.map { (x, n) -> FoodMark(false, x, n) }, glyph = 16f, right = 288f) { 7f }
        assertEquals(listOf(-1), sides(100f to 2))
        assertEquals(listOf(1), sides(10f to 2)) // the chart's edge is in the way
        assertEquals(listOf(0, 0, 0), sides(132f to 1, 146f to 2, 162f to 1))
        assertEquals(listOf(0, 1, 1), sides(90f to 1, 100f to 2, 126f to 2)) // the first count fills the gap
    }

    @Test fun insulinAloneHasABarOfItsOwnColorAndFoodHasNone() {
        val bars = bunched().events().filter { it.alone != null }
        assertEquals(bunched().timeline.boluses.count { (it.carbs ?: 0.0) == 0.0 }, bars.size)
        assertEquals(HarmonicColors.Meta, barTint(bars.first { it.t == SUNDAY.atTime(4, 10) }))
        assertEquals(HarmonicColors.Ink, barTint(bars.first { it.t == SUNDAY.atTime(15, 22) }))
        assertEquals(HarmonicColors.Primary, barTint(DayEvent.Correction(SUNDAY.atTime(9, 0), 0.3, emptyList(), suggested = true)))
    }

    /** #324: how long a later part took, and no time for one stopped before it began. */
    @Test fun anExtendedBolusSaysHowLongItsLaterPartTook() {
        val day = extended().let { d -> d.copy(timeline = d.timeline.copy(boluses = d.timeline.boluses.map { if (it.laterMinutes == 120) it.copy(laterMinutes = 90) else if (it.laterMinutes == 45) it.copy(laterMinutes = 0) else it })) }
        open(dayState(day = day))
        for (words in listOf("Extended, 1 h 30 min", "Extended", "Extended, part missing", "Extended, so far")) rule.onNodeWithText(words).performScrollTo().assertExists()
        rule.onNodeWithText("0 min", substring = true).assertDoesNotExist()
    }
}
