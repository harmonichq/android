package com.harmonichq.ui.now

import com.harmonichq.ui.assertNoAutofillFields
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assert
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.CurrentBolus
import com.harmonichq.bolus.Outcome
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.theme.HarmonicColors
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class NowPageTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var pump: FakePump

    private fun open(state: NowState = inRange(), pumpStatus: PumpStatus = connected()): FakeNow {
        val link = FakeNow(state)
        pump = FakePump(pumpStatus)
        rule.setContent { HarmonicApp(pump = pump, now = link) }
        return link
    }

    private fun field(label: String) = rule.onNode(hasSetTextAction() and hasText(label, substring = true))

    /** Waits out the quote's pause, so the dose is for what was typed. */
    private fun settle() {
        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()
    }

    /** Next on the first step: the compare step (#123), where the dose is. */
    private fun compare() {
        rule.onNodeWithText("Next").performClick()
        settle()
    }

    // --- The reading ---

    @Test
    fun showsTheReadingItsAgeAndThePumpsValues() {
        val link = open()
        rule.onNodeWithText("142").assertIsDisplayed()
        rule.onNodeWithText("3 min ago").assertIsDisplayed()
        rule.onNodeWithText("On board").assertIsDisplayed()
        rule.onNodeWithText("2.45 U").assertIsDisplayed()
        rule.onNodeWithText("12 g").assertIsDisplayed()
        rule.onNodeWithContentDescription("Bolus 3.15 U 40m ago, Basal 0.85 U/h").assertIsDisplayed()
        assertTrue("Now asks its link to refresh", link.refreshes > 0)
        assertTrue("Now asks the pump for its values", pump.refreshes > 0)
    }

    @Test
    fun nowStopsAskingInTheBackgroundAndAsksAgainOnReturn() {
        val link = open()
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.waitForIdle()
        val asked = link.refreshes to pump.refreshes
        rule.mainClock.advanceTimeBy(120_000)
        assertEquals(asked, link.refreshes to pump.refreshes)

        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
        assertTrue(link.refreshes > asked.first)
        assertTrue(pump.refreshes > asked.second)
    }

    /** How many times the screen is built again while [act] runs. */
    private fun built(act: () -> Unit): Long {
        fun builds() = Recomposer.runningRecomposers.value.sumOf { it.changeCount }
        rule.waitForIdle()
        val before = builds()
        act()
        rule.waitForIdle()
        return builds() - before
    }

    private fun FakeNow.at(ms: Long) {
        state = state.copy(nowMs = ms)
        rule.waitForIdle()
    }

    @Test
    fun nowIsNotBuiltAgainWhileOnlySecondsPass() {
        val link = open(inRange().copy(preBolus = pending()))
        assertEquals(0L, built { for (s in 1..59) link.at(NOW_MS + s * 1_000L) })
        assertTrue(built { link.at(NOW_MS + 60_000L) } > 0)
        rule.onNodeWithText("4 min ago").assertIsDisplayed()
        rule.onNodeWithText("Sent 16 min ago").assertIsDisplayed()
        rule.onNodeWithContentDescription("Bolus 3.15 U 41m ago", substring = true).assertIsDisplayed()
    }

    @Test
    fun anAgeTurnsOverAtItsOwnSecondNotTheClocks() {
        val readings = day(142).map { it.copy(timeMs = it.timeMs - 20_000L) }
        val link = open(inRange().copy(readings = readings))
        rule.onNodeWithText("3 min ago").assertIsDisplayed()
        link.at(NOW_MS + 40_000L)
        rule.onNodeWithText("4 min ago").assertIsDisplayed()
    }

    @Test
    fun aReadingShowsTheSecondItComes() {
        val link = open()
        link.at(NOW_MS + 30_000L)
        val builds = built { link.state = link.state.copy(readings = link.state.readings + GlucoseReading(NOW_MS + 30_000L, 150, Trend.FLAT)) }
        assertTrue(builds > 0)
        rule.onNodeWithText("150").assertIsDisplayed()
        rule.onNodeWithText("0 min ago").assertIsDisplayed()
    }

    @Test
    fun aReadingStampedAheadOfTheClockJoinsTheChartWhenItsTimeComes() {
        val link = open(inRange().copy(readings = day(142) + GlucoseReading(NOW_MS + 10_000L, 150, Trend.FLAT)))
        link.at(NOW_MS + 9_000L)
        assertTrue(built { link.at(NOW_MS + 10_000L) } > 0)
    }

    @Test
    fun aReadingStampedFarAheadShowsFromAMinuteBeforeItsTime() {
        val link = open(inRange().copy(readings = day(142, lastAgoMin = 0) + GlucoseReading(NOW_MS + 70_000L, 150, Trend.FLAT)))
        rule.onNodeWithText("142").assertIsDisplayed()
        link.at(NOW_MS + 10_000L)
        rule.onNodeWithText("150").assertIsDisplayed()
    }

    @Test
    fun aReadingOverTenMinutesOldStillShowsItsNumber() {
        open(inRange().copy(readings = day(142, lastAgoMin = 20)))
        rule.onNodeWithText("142").assertIsDisplayed()
        rule.onNodeWithText("20 min ago").assertIsDisplayed()
    }

    @Test
    fun aReadingOverThirtyMinutesOldIsNoReading() {
        open(inRange().copy(readings = day(142, lastAgoMin = 31)))
        rule.onNodeWithText("No reading · 31 min").assertIsDisplayed()
        rule.onNodeWithText("142").assertDoesNotExist()
    }

    @Test
    fun noReadingsAtAllIsNoReading() {
        open(inRange().copy(readings = emptyList()))
        rule.onNode(opensDevices and hasText("No reading")).assertIsDisplayed()
    }

    @Test
    fun beforeThePumpHasReportedNoUnitStandsAlone() {
        open(inRange().copy(boluses = emptyList(), forecast = ForecastNow.NoAnswer(NOW_MS, NOW_MS, "made up")), connected(onBoard = null).copy(basal = null, lastBolus = null))
        rule.onNodeWithText("On board").assertIsDisplayed()
        rule.onAllNodesWithText("–").assertCountEquals(2)
        rule.onNodeWithContentDescription("Basal", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("U ", substring = true).assertDoesNotExist()
    }

    /** Carbs on board are as old as the reading they were worked out from, and nothing else takes them away: no pre-bolus, and no bolus. */
    @Test
    fun carbsOnBoardStandUntilTheirReadingIsOld() {
        val state = inRange().copy(forecast = ForecastNow.Working, carbsOnBoard = CarbsOnBoard(12, NOW_MS - 10 * 60_000L))
        val link = open(state)
        for (s in listOf(
            state,
            state.copy(preBolus = pending()),
            state.copy(bolus = CurrentBolus("b1", 670, 45, Outcome.SENT, running = true)),
            state.copy(bolus = CurrentBolus("b1", 670, 45, Outcome.NO_ANSWER, running = false)),
        )) {
            link.state = s
            rule.waitForIdle()
            rule.onNodeWithText("12 g").assertIsDisplayed()
            link.at(NOW_MS + 1)
            rule.waitForIdle()
            rule.onNodeWithText("12 g").assertDoesNotExist()
            rule.onNodeWithText("–").assertIsDisplayed()
        }
    }

    /** The track gives the last bolus with its amount while it is inside the chart's hours. */
    @Test
    fun theLastBolusIsOnTheTrackWhileTheChartReachesIt() {
        open(inRange().copy(boluses = emptyList()), connected().copy(lastBolus = delivered(4 * 60 + 48, 3_200)))
        rule.onNodeWithContentDescription("Basal 0.85 U/h").assertIsDisplayed()
        rule.onNodeWithText("6h").performClick()
        rule.onNodeWithContentDescription("Bolus 3.20 U 4h 48m ago, Basal 0.85 U/h").assertIsDisplayed()
    }

    /** Boluses minutes apart are one mark with their total; one on its own stays its own. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun bolusesCloseTogetherAreOneMarkWithTheirTotal() {
        open(inRange().copy(boluses = listOf(delivered(4, 300), delivered(11, 300), delivered(17, 300), delivered(23, 300), delivered(130, 2_100))), connected().copy(lastBolus = delivered(4, 300)))
        rule.onNodeWithContentDescription("4 boluses 1.20 U, last 4m ago, Basal 0.85 U/h").assertIsDisplayed()
        assertEquals(2, bolusMarks())
    }

    /** What is close together depends on the hours: an hour apart is two marks at 3h and one at 24h. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun bolusesFarApartStayTwoWithTheLatestOnesAmount() {
        open(inRange().copy(boluses = listOf(delivered(40, 3_150), delivered(100, 2_100))))
        rule.onNodeWithContentDescription("Bolus 3.15 U 40m ago, Basal 0.85 U/h").assertIsDisplayed()
        assertEquals(2, bolusMarks())
        rule.onNodeWithText("24h").performClick()
        rule.onNodeWithContentDescription("2 boluses 5.25 U, last 40m ago, Basal 0.85 U/h").assertIsDisplayed()
        assertEquals(1, bolusMarks())
    }

    /** The pump says its last bolus before its history has it: it counts, though it is minutes after one the same size. */
    @Test
    fun theLastBolusCountsInTheTotalBeforeTheHistoryHasIt() {
        open(inRange().copy(boluses = listOf(delivered(7, 300))), connected().copy(lastBolus = delivered(4, 300)))
        rule.onNodeWithContentDescription("2 boluses 0.60 U, last 4m ago", substring = true).assertIsDisplayed()
    }

    /** The marks drawn on the track's bolus row, 15 dp down it: runs of their blue. */
    private fun bolusMarks(): Int {
        val track = rule.onNodeWithContentDescription("Basal 0.85 U/h", substring = true).fetchSemanticsNode().boundsInWindow
        val blue = row(track, track.top + 15 * rule.density.density).map { it == HarmonicColors.Primary }
        return blue.zipWithNext().count { (a, b) -> !a && b }
    }

    /** The strip is slim; what he taps is not. */
    @Test
    fun eachOfTheHoursIsA48dpTarget() {
        open()
        for (h in listOf("3h", "6h", "12h", "24h")) rule.onNodeWithText(h).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        rule.onNodeWithText("24h").performTouchInput { click(Offset(centerX, 1f)) }
        rule.onNodeWithText("24h").assertIsSelected()
    }

    // --- The pump and Bolus ---

    @Test
    fun withThePumpNotConnectedBolusCannotBeTappedButLogCarbsCan() {
        open(pumpStatus = connected().copy(connected = false))
        rule.onNodeWithText("Pump not connected").assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        rule.onNodeWithText("On board").assertDoesNotExist()
        rule.onNodeWithText("2.45 U").assertDoesNotExist()
        rule.onNodeWithText("12 g").assertDoesNotExist()
        rule.onNodeWithContentDescription("Basal", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Bolus").assertIsNotEnabled()
        rule.onNodeWithText("Log carbs").assertIsEnabled()
    }

    @Test
    fun tappingPumpNotConnectedOpensTheDevicesTab() {
        open(pumpStatus = connected().copy(connected = false))
        rule.onNodeWithText("Pump not connected").performClick()
        rule.onNodeWithContentDescription("Devices, needs attention").assertIsSelected()
    }

    /** The reading is one 48 dp target or larger, with a reading and with No reading (the lock's must-survive target). */
    @Test
    fun theReadingIsAtLeast48dpTallAndWide() {
        val link = open()
        for (state in listOf(inRange(), inRange().copy(readings = day(142, lastAgoMin = 52)))) {
            link.state = state
            rule.onNode(opensDevices).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
        rule.onNodeWithText("No reading · 52 min").assertExists()
    }

    private val opensDevices = SemanticsMatcher("opens Devices") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Devices" }

    @Test
    fun withInsulinDeliveryActionsOffBolusIsDarkAndCannotBeTapped() {
        open(inRange().copy(bolusAllowed = false))
        rule.onNodeWithText("Bolus").assertIsNotEnabled()
        rule.onNodeWithText("Log carbs").assertIsEnabled()
    }

    @Test
    fun aBolusStillBeingSentShowsSendingNeverNoAnswer() {
        open(inRange().copy(bolus = CurrentBolus("b7", 670, 45, Outcome.SENDING, running = false)))
        rule.onNodeWithText("Sending").assertIsDisplayed()
        rule.onNodeWithText("No answer").assertDoesNotExist()
        rule.onNodeWithText("Check again").assertDoesNotExist()
        button("Bolus").assertIsNotEnabled()
        rule.onNodeWithText("6.70 U").assertIsDisplayed()
        moving.assertDoesNotExist()
    }

    @Test
    fun aBolusBeingCanceledShowsCancelingNeverDelivering() {
        open(inRange().copy(bolus = CurrentBolus("b7", 670, 45, Outcome.CANCELING, running = true)))
        rule.onNodeWithText("Canceling").assertIsDisplayed()
        rule.onNodeWithText("Delivering").assertDoesNotExist()
        moving.assertDoesNotExist()
        rule.onNodeWithText("Cancel bolus").assertIsNotEnabled()
    }

    @Test
    fun aRunningBolusOffersCancelBolusWhichCancelsIt() {
        val link = open(inRange().copy(bolus = CurrentBolus("b7", 670, 45, Outcome.SENT, running = true)))
        link.answer = { _, id -> Answer(id, Outcome.CANCELED, deliveredMilliunits = 1_215) }
        rule.onNodeWithText("Delivering").assertIsDisplayed()
        moving.assertIsDisplayed()
        rule.onNodeWithText("6.70 U").assertIsDisplayed()
        rule.onNodeWithText("Cancel bolus").performClick()
        rule.waitForIdle()
        assertEquals(listOf("cancel b7"), link.sent)
        rule.onNodeWithText("Bolus canceled").assertIsDisplayed()
        rule.onNodeWithText("1.22 U of 6.70 U delivered").assertIsDisplayed()
        rule.mainClock.advanceTimeBy(3_000)
        rule.onNodeWithText("Bolus canceled").assertDoesNotExist()
    }

    @Test
    fun anUnansweredBolusOffersCheckAgainWhichOnlyAsks() {
        val link = open(inRange().copy(bolus = CurrentBolus("b7", 670, 45, Outcome.NO_ANSWER, running = false)))
        rule.onNodeWithText("No answer").assertIsDisplayed()
        button("Bolus").assertDoesNotExist()
        moving.assertDoesNotExist()
        rule.onNodeWithText("Check again").performClick()
        rule.waitForIdle()
        assertEquals(listOf("check b7"), link.sent)
    }

    @Test
    fun aCancelWithNoAnswerTriesTheCancelAgain() {
        val link = open(inRange().copy(bolus = CurrentBolus("b7", 670, 45, Outcome.SENT, running = true)))
        link.answer = { _, id -> Answer(id, Outcome.CANCEL_NO_ANSWER, running = true) }
        rule.onNodeWithText("Cancel bolus").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Bolus may still be running").assertIsDisplayed()
        rule.onNodeWithText("No answer from pump").assertIsDisplayed()
        rule.onNodeWithText("Try again").performClick()
        rule.waitForIdle()
        assertEquals(listOf("cancel b7", "cancel b7"), link.sent)
    }

    /** Each frame of more than a whole loop moves the bar's one segment on by the same distance, off the right edge and in at the left. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theBarOfADeliveringBolusNeverStops() {
        rule.mainClock.autoAdvance = false
        open(inRange().copy(bolus = CurrentBolus("b7", 670, 45, Outcome.SENT, running = true)))
        rule.mainClock.advanceTimeBy(700)
        val width = barPixels().size
        val fronts = List(110) {
            rule.mainClock.advanceTimeByFrame()
            val lit = barPixels()
            assertEquals("a third of the track is lit", width / 3f, lit.count { it }.toFloat(), 2f)
            // One segment, counting the right edge as joined to the left.
            lit.indices.single { lit[it] && !lit[(it + 1) % width] }
        }
        val steps = fronts.zipWithNext { from, to -> (to - from + width) % width }
        assertTrue("moves on at every frame: $steps", steps.all { it in 1..width / 20 })
        assertTrue("at one speed: $steps", steps.max() - steps.min() <= 2)
        assertTrue("through a whole loop", steps.sum() > width)
        assertTrue("enters at the left", fronts.zipWithNext().any { (from, to) -> to < from })
    }

    /** Along the middle of the bar as drawn, which pixels the segment covers. */
    private fun barPixels(): List<Boolean> {
        val bar = moving.fetchSemanticsNode().boundsInWindow
        // Its rounded ends are blended with the track: a pixel is the segment's when it is nearer its blue.
        val between = (HarmonicColors.Primary.blue + HarmonicColors.Rule.blue) / 2
        return row(bar, bar.center.y).map { it.blue > between }
    }

    /** The pixels drawn across [within] at [y]. */
    private fun row(within: Rect, y: Float): List<Color> {
        val window = rule.activity.window.decorView
        val drawn = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { window.draw(Canvas(drawn)) }
        return (within.left.roundToInt() until within.right.roundToInt()).map { Color(drawn.getPixel(it, y.roundToInt())) }
    }

    /** After a cancel with no answer the pump may or may not still be delivering: the card does not say it is. */
    @Test
    fun aCancelWithNoAnswerIsNotShownAsDelivering() {
        open(inRange().copy(bolus = CurrentBolus("b7", 670, 45, Outcome.CANCEL_NO_ANSWER, running = true)))
        rule.onNodeWithText("No answer").assertIsDisplayed()
        rule.onNodeWithText("Delivering").assertDoesNotExist()
        moving.assertDoesNotExist()
        rule.onNodeWithText("Cancel bolus").assertIsEnabled()
    }

    /** Without the pump, what the bolus is doing is not known; Cancel bolus stays. */
    @Test
    fun aBolusIsNotShownAsDeliveringWithoutThePump() {
        open(inRange().copy(bolus = CurrentBolus("b7", 670, 45, Outcome.SENT, running = true)), connected().copy(connected = false))
        rule.onNodeWithText("Pump not connected").assertIsDisplayed()
        rule.onNodeWithText("Delivering").assertDoesNotExist()
        rule.onNodeWithText("Cancel bolus").assertIsEnabled()
    }

    /** The bolus card takes nothing from the track, which keeps the last bolus. */
    @Test
    fun theLastBolusStaysOnTheTrackWhileOneGoesOut() {
        open(inRange().copy(bolus = CurrentBolus("b7", 670, 45, Outcome.SENT, running = true)))
        rule.onNodeWithContentDescription("Bolus 3.15 U 40m ago", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Dismiss").assertDoesNotExist()
    }

    private fun button(words: String) = rule.onNode(hasText(words) and hasClickAction())

    /** The bar that moves without filling. */
    private val moving get() = rule.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))

    // --- Bolus ---

    @Test
    fun aBolusQuotesTheCarbsAndTheReadingThenDeliversTheCalculatorsDose() {
        val link = open(inRange().copy(readings = day(212)))
        rule.onNodeWithText("Bolus").performClick()
        field("Blood sugar").assertExists()
        rule.onAllNodesWithText("212").assertCountEquals(2)
        field("Carbs").performTextInput("45")
        settle()
        assertEquals(45 to 212, link.quotes.last())
        compare()
        field("Bolus").assert(hasText("6.70"))
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("45 g, 1 U per 10 g").assertIsDisplayed()
        rule.onNodeWithText("4.50 U").assertIsDisplayed()
        rule.onNodeWithText("212, target 110, 1 U per 34").assertIsDisplayed()
        rule.onNodeWithText("+ 3.00 U").assertIsDisplayed()
        rule.onNodeWithText("− 0.80 U").assertIsDisplayed()
        // Nothing typed: no Adjusted line, and the calculator's dose is sent.
        rule.onNodeWithText("Adjusted").assertDoesNotExist()
        rule.onNodeWithText("6.70 U").assertIsDisplayed()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("bolus 670 45 b1"), link.sent)
        rule.onNodeWithText("Sent to pump").assertIsDisplayed()
        rule.mainClock.advanceTimeBy(3_000)
        rule.onNodeWithText("Sent to pump").assertDoesNotExist()
        rule.onNodeWithText("Cancel bolus").assertIsDisplayed()
        rule.onNodeWithText("Delivering").assertIsDisplayed()
    }

    @Test
    fun anAmountTypedWithNoCarbsAndNothingCalculatedIsDelivered() {
        // No carbs at 100, under the pump's target: the calculator's dose is 0.00 U.
        val link = open(inRange().copy(readings = day(100)))
        rule.onNodeWithText("Bolus").performClick()
        settle()
        compare()
        field("Bolus").assert(hasText("0.00"))
        rule.onNodeWithText("Next").assertIsNotEnabled()
        field("Bolus").performTextClearance()
        field("Bolus").performTextInput("1.50")
        rule.onNodeWithText("Next").assertIsEnabled()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Adjusted").assertIsDisplayed()
        rule.onNodeWithText("+ 1.50 U").assertIsDisplayed()
        rule.onNodeWithText("1.50 U").assertIsDisplayed()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("bolus 150 0 b1"), link.sent)
    }

    @Test
    fun theRecapsAdjustedLineIsTheTypedLessTheCalculatedSoTheLinesAddUp() {
        val link = open(inRange().copy(readings = day(212)))
        rule.onNodeWithText("Bolus").performClick()
        field("Carbs").performTextInput("45")
        settle()
        compare()
        field("Bolus").assert(hasText("6.70"))
        field("Bolus").performTextClearance()
        field("Bolus").performTextInput("6")
        rule.onNodeWithText("Next").performClick()
        // 4.50 + 3.00 − 0.80 − 0.70 = 6.00.
        rule.onNodeWithText("4.50 U").assertIsDisplayed()
        rule.onNodeWithText("+ 3.00 U").assertIsDisplayed()
        rule.onNodeWithText("− 0.80 U").assertIsDisplayed()
        rule.onNodeWithText("Adjusted").assertIsDisplayed()
        rule.onNodeWithText("− 0.70 U").assertIsDisplayed()
        rule.onNodeWithText("6.00 U").assertIsDisplayed()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("bolus 600 45 b1"), link.sent)
    }

    @Test
    fun aTypedAmountStaysWhenTheCarbsChange() {
        val link = open(inRange().copy(readings = day(212)))
        rule.onNodeWithText("Bolus").performClick()
        field("Carbs").performTextInput("45")
        settle()
        compare()
        field("Bolus").performTextClearance()
        field("Bolus").performTextInput("7.25")
        rule.onNodeWithContentDescription("Back").performClick()
        field("Carbs").performTextInput("0")
        settle()
        assertEquals(450 to 212, link.quotes.last())
        compare()
        field("Bolus").assert(hasText("7.25"))
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("bolus 725 450 b1"), link.sent)
    }

    @Test
    fun anAmountTypedUnderThePumpsSmallestOffersNoNext() {
        open(inRange().copy(readings = day(212)))
        rule.onNodeWithText("Bolus").performClick()
        settle()
        compare()
        field("Bolus").performTextClearance()
        field("Bolus").performTextInput("0.04")
        rule.onNodeWithText("Next").assertIsNotEnabled()
        field("Bolus").performTextInput("5")
        field("Bolus").assert(hasText("0.04"))
        field("Bolus").performTextClearance()
        field("Bolus").performTextInput("0.05")
        rule.onNodeWithText("Next").assertIsEnabled()
    }

    @Test
    fun theAmountBoxTakesOnlyHundredthsOfAUnit() {
        open(inRange().copy(readings = day(212)))
        rule.onNodeWithText("Bolus").performClick()
        settle()
        compare()
        field("Bolus").performTextClearance()
        field("Bolus").performTextInput("1.234")
        field("Bolus").assert(hasText("1.23"))
    }

    @Test
    fun aDoseUnderThePumpsSmallestOffersNoNext() {
        // No carbs at 138: 0.02 U, which the pump would not take.
        open(inRange().copy(readings = day(138)))
        rule.onNodeWithText("Bolus").performClick()
        settle()
        compare()
        field("Bolus").assert(hasText("0.02"))
        rule.onNodeWithText("Next").assertIsNotEnabled()
    }

    @Test
    fun deliverWhileSendingSendsOnce() {
        val link = open()
        link.hold = kotlinx.coroutines.CompletableDeferred()
        rule.onNodeWithText("Bolus").performClick()
        field("Carbs").performTextInput("30")
        settle()
        compare()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Deliver").performClick()
        rule.onNodeWithText("Sending").assertIsDisplayed()
        rule.onNodeWithText("Deliver").assertDoesNotExist()
        assertEquals(1, link.sent.size)
        link.hold!!.complete(Unit)
    }

    @Test
    fun aDoubleTapOnDeliverSendsOnceAndShowsWhatCameOfThatBolus() {
        val link = open()
        link.hold = CompletableDeferred()
        // A second bolus while the first is being sent is refused, as the bolus layer refuses it.
        link.answer = { _, id -> if (id == "b1") Answer(id, Outcome.SENT, running = true) else Answer(id, Outcome.NOT_SENT) }
        rule.onNodeWithText("Bolus").performClick()
        field("Carbs").performTextInput("45")
        settle()
        compare()
        rule.onNodeWithText("Next").performClick()
        val deliver = rule.onNodeWithText("Deliver").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        // Both taps land before the panel redraws.
        rule.runOnUiThread {
            deliver()
            deliver()
        }
        link.hold!!.complete(Unit)
        rule.waitForIdle()
        assertEquals(listOf("bolus 464 45 b1"), link.sent)
        rule.onNodeWithText("Sent to pump").assertIsDisplayed()
        rule.onNodeWithText("Not sent").assertDoesNotExist()
    }

    @Test
    fun turningThePhoneWhileSendingStillShowsSendingThenWhatCameOfIt() {
        val link = FakeNow(inRange())
        link.hold = CompletableDeferred()
        pump = FakePump(connected())
        var shown by mutableStateOf(true)
        rule.setContent { if (shown) HarmonicApp(pump = pump, now = link) }
        rule.onNodeWithText("Bolus").performClick()
        field("Carbs").performTextInput("45")
        settle()
        compare()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Deliver").performClick()
        rule.onNodeWithText("Sending").assertIsDisplayed()

        // Now reads the bolus as the bolus layer stores it while it is sent; then the activity is
        // made again, as turning the phone does, and everything it remembered goes.
        link.state = link.state.copy(bolus = CurrentBolus("b1", 46, 45, Outcome.SENDING, running = false))
        shown = false
        rule.waitForIdle()
        shown = true
        rule.waitForIdle()

        assertTrue(rule.onAllNodesWithText("Sending").fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithText("No answer").assertDoesNotExist()
        rule.onNodeWithText("No answer from pump").assertDoesNotExist()
        link.hold!!.complete(Unit)
        rule.waitForIdle()
        rule.onNodeWithText("Sent to pump").assertIsDisplayed()
    }

    @Test
    fun backFromTheRecapKeepsWhatWasTyped() {
        open()
        rule.onNodeWithText("Bolus").performClick()
        field("Carbs").performTextInput("45")
        settle()
        compare()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        field("Carbs").assert(hasText("45"))
    }

    @Test
    fun anOldReadingIsFilledInWithItsAge() {
        open(inRange().copy(readings = day(212, lastAgoMin = 20)))
        rule.onNodeWithText("Bolus").performClick()
        field("Blood sugar").assert(hasText("212"))
        rule.onNodeWithText("20m ago").assertIsDisplayed()
    }

    @Test
    fun withNoReadingTheDoseIsForTheCarbsAloneUntilOneIsTyped() {
        val link = open(inRange().copy(readings = day(212, lastAgoMin = 40)))
        rule.onNodeWithText("Bolus").performClick()
        rule.onAllNodesWithText("No reading").assertCountEquals(2)
        field("Carbs").performTextInput("45")
        settle()
        assertEquals(45 to null, link.quotes.last())
        compare()
        field("Bolus").assert(hasText("4.50"))
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Blood sugar").assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").performClick()
        settle()
        rule.onNodeWithContentDescription("Back").performClick()
        field("Blood sugar").performTextInput("212")
        settle()
        assertEquals(45 to 212, link.quotes.last())
        compare()
        field("Bolus").assert(hasText("6.70"))
    }

    @Test
    fun theReadingsAgeKeepsUpWhileThePanelIsOpen() {
        val link = open(inRange().copy(readings = day(212, lastAgoMin = 9)))
        rule.onNodeWithText("Bolus").performClick()
        field("Blood sugar").assert(hasText("212"))
        rule.onNodeWithText("9m ago").assertDoesNotExist()

        link.state = link.state.copy(nowMs = NOW_MS + 2 * 60_000L)
        rule.waitForIdle()

        field("Blood sugar").assert(hasText("212"))
        rule.onNodeWithText("11m ago").assertIsDisplayed()
    }

    @Test
    fun aReadingThatTurnsThirtyMinutesOldWhileThePanelIsOpenLeavesTheDose() {
        val link = open(inRange().copy(readings = day(212, lastAgoMin = 25)))
        rule.onNodeWithText("Bolus").performClick()
        field("Carbs").performTextInput("45")
        settle()
        assertEquals(45 to 212, link.quotes.last())

        link.state = link.state.copy(nowMs = NOW_MS + 6 * 60_000L)
        rule.waitForIdle()
        settle()

        assertEquals(45 to null, link.quotes.last())
        rule.onAllNodesWithText("No reading").assertCountEquals(2)
        compare()
        field("Bolus").assert(hasText("4.50"))
    }

    @Test
    fun dexcomsLowFillsInUnder40AndIsWorkedOutAt40() {
        val link = open(inRange().copy(readings = day(62).dropLast(1) + GlucoseReading(NOW_MS - 3 * 60_000L, null, null, Bound.BELOW)))
        rule.onNodeWithText("Bolus").performClick()
        field("Blood sugar").assert(hasText("<40"))
        field("Carbs").performTextInput("45")
        settle()
        assertEquals(45 to 40, link.quotes.last())
        compare()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("<40, target 110, 1 U per 34").assertIsDisplayed()
    }

    @Test
    fun dexcomsHighFillsInOver400AndIsWorkedOutAt400() {
        val link = open(inRange().copy(readings = day(380).dropLast(1) + GlucoseReading(NOW_MS - 3 * 60_000L, null, null, Bound.ABOVE)))
        rule.onNodeWithText("Bolus").performClick()
        field("Blood sugar").assert(hasText(">400"))
        field("Carbs").performTextInput("45")
        settle()
        assertEquals(45 to 400, link.quotes.last())
    }

    @Test
    fun aBolusNotSentIsTriedAgainAsANewBolus() {
        val link = open()
        link.answer = { _, id -> Answer(id, Outcome.NOT_SENT) }
        rule.onNodeWithText("Bolus").performClick()
        field("Carbs").performTextInput("45")
        settle()
        compare()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Not sent").assertIsDisplayed()
        link.answer = { _, id -> Answer(id, Outcome.SENT, running = true) }
        rule.onNodeWithText("Try again").performClick()
        rule.waitForIdle()
        assertEquals(listOf("bolus 464 45 b1", "bolus 464 45 b2"), link.sent)
        rule.onNodeWithText("Sent to pump").assertIsDisplayed()
    }

    @Test
    fun aBolusWithNoAnswerChecksTheSameBolusAgain() {
        val link = open()
        link.answer = { _, id -> Answer(id, Outcome.NO_ANSWER) }
        rule.onNodeWithText("Bolus").performClick()
        field("Carbs").performTextInput("45")
        settle()
        compare()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("No answer from pump").assertIsDisplayed()
        rule.onAllNodesWithText("Check again").onLast().performClick()
        rule.waitForIdle()
        assertEquals(listOf("bolus 464 45 b1", "check b1"), link.sent)
    }

    @Test
    fun typingKeepsTheDoseAndNextSteadyUntilTheNewQuoteComes() {
        val link = open()
        rule.onNodeWithText("Bolus").performClick()
        field("Carbs").performTextInput("4")
        settle()

        rule.mainClock.autoAdvance = false
        field("Carbs").performTextInput("5")
        rule.mainClock.advanceTimeByFrame()
        // The quote for 45 g is still to come: Next does not darken.
        assertEquals(4 to 142, link.quotes.last())
        rule.onNodeWithText("Next").assertIsEnabled()

        // Next tapped now goes on once the quote for 45 g comes, never with the one for 4 g.
        rule.onNodeWithText("Next").performClick()
        rule.mainClock.autoAdvance = true
        settle()
        assertEquals(45 to 142, link.quotes.last())
        field("Bolus").assert(hasText("4.64"))
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("45 g, 1 U per 10 g").assertIsDisplayed()
        rule.onNodeWithText("4.64 U").assertIsDisplayed()
    }

    @Test
    fun nothingToDoseOffersNoNext() {
        open(inRange().copy(readings = day(100)))
        rule.onNodeWithText("Bolus").performClick()
        field("Carbs").performTextInput("45")
        settle()
        compare()
        rule.onNodeWithText("Next").assertIsEnabled()
        rule.onNodeWithContentDescription("Back").performClick()
        field("Carbs").performTextClearance()
        settle()
        // Nothing to dose: the first step's Next still goes on (#123); the compare step's does not.
        rule.onNodeWithText("Next").assertIsEnabled()
        compare()
        rule.onNodeWithText("Next").assertIsNotEnabled()
    }

    // --- Log carbs ---

    @Test
    fun logCarbsLogsThemAndCloses() {
        val link = open(pumpStatus = connected().copy(connected = false))
        link.answer = { _, id -> Answer(id, Outcome.LOGGED) }
        rule.onNodeWithText("Log carbs").performClick()
        field("Carbs").performTextInput("20")
        rule.onNodeWithText("Log").performClick()
        rule.waitForIdle()
        assertEquals(listOf("log 20 c1"), link.sent)
        rule.onNodeWithText("Logged").assertIsDisplayed()
        rule.mainClock.advanceTimeBy(3_000)
        rule.onNodeWithText("Logged").assertDoesNotExist()
    }

    @Test
    fun logCarbsIsNotAutofilled() {
        open()
        rule.onNodeWithText("Log carbs").performClick()
        rule.assertNoAutofillFields()
    }

    @Test
    fun carbsNotLoggedAreTriedAgain() {
        val link = open()
        link.answer = { _, id -> Answer(id, Outcome.NOT_LOGGED) }
        rule.onNodeWithText("Log carbs").performClick()
        field("Carbs").performTextInput("20")
        rule.onNodeWithText("Log").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Not logged").assertIsDisplayed()
        rule.onNodeWithText("Try again").performClick()
        rule.waitForIdle()
        assertEquals(listOf("log 20 c1", "log 20 c2"), link.sent)
    }

    // --- A suggested bolus ---

    @Test
    fun aSuggestionShowsWhatItIsPartOf() {
        open(inRange().copy(suggestion = suggested()))
        rule.onNodeWithText("Suggested bolus").assertIsDisplayed()
        rule.onNodeWithText("0.30 U").assertIsDisplayed()
        rule.onNode(hasText("of 0.90 U") and hasText("needed")).assertIsDisplayed()
    }

    /** Every target on the card is 48 dp, and the X's ends above the button: a tap at its lowest edge never delivers. */
    @Test
    fun theXAndDeliverAreApartAndLargeEnough() {
        val link = open(inRange().copy(suggestion = suggested()))
        val x = rule.onNodeWithContentDescription("Dismiss").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        val deliver = rule.onNodeWithText("Deliver").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        rule.onNodeWithText("needed").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        assertTrue(x.fetchSemanticsNode().boundsInRoot.bottom <= deliver.fetchSemanticsNode().boundsInRoot.top)
        x.performTouchInput { click(Offset(centerX, bottom - 1)) }
        rule.waitForIdle()
        assertEquals(listOf("dismiss s1"), link.sent)
    }

    /** The part of the X above the card's edge is his to tap too. */
    @Test
    fun theXCanBeTappedAtItsTop() {
        val link = open(inRange().copy(carbsNeeded = carbsNeeded()))
        rule.onNodeWithText("Low in 25 min").assertHeightIsAtLeast(48.dp)
        rule.onNodeWithText("Log").assertHeightIsAtLeast(48.dp)
        rule.onNodeWithContentDescription("Dismiss").performTouchInput { click(Offset(centerX, 1f)) }
        rule.waitForIdle()
        assertEquals(listOf("dismiss carbs n1"), link.sent)
    }

    // --- Carbs needed ---

    @Test
    fun carbsNeededShowsItsGramsAndLowIn() {
        open(inRange().copy(carbsNeeded = carbsNeeded()))
        rule.onNodeWithText("Carbs needed").assertIsDisplayed()
        rule.onNode(hasText("15 g")).assertIsDisplayed()
        rule.onNodeWithText("Low in 25 min").assertIsDisplayed()
    }

    @Test
    fun dismissHidesCarbsNeeded() {
        val link = open(inRange().copy(carbsNeeded = carbsNeeded()))
        rule.onNodeWithContentDescription("Dismiss").performClick()
        rule.waitForIdle()
        assertEquals(listOf("dismiss carbs n1"), link.sent)
        rule.onNodeWithText("Carbs needed").assertDoesNotExist()
    }

    /** Log opens Log carbs with its grams in; once they are logged, Carbs needed is dismissed. */
    @Test
    fun logOnCarbsNeededFillsInItsGrams() {
        val link = open(inRange().copy(carbsNeeded = carbsNeeded()))
        link.answer = { _, id -> Answer(id, Outcome.LOGGED) }
        rule.onNodeWithText("Log").performClick()
        field("Carbs").assert(hasText("15", substring = true))
        rule.onAllNodesWithText("Log").onLast().performClick()
        rule.waitForIdle()
        assertEquals(listOf("log 15 c1", "dismiss carbs n1"), link.sent)
        rule.onNodeWithText("Carbs needed").assertDoesNotExist()
    }

    @Test
    fun carbsNeededTakesTheSuggestedCardsPlace() {
        open(inRange().copy(carbsNeeded = carbsNeeded(), suggestion = suggested()))
        rule.onNodeWithText("Carbs needed").assertIsDisplayed()
        rule.onNodeWithText("Suggested bolus").assertDoesNotExist()
        rule.onNodeWithText("Deliver").assertDoesNotExist()
    }

    // --- Two at once ---

    private fun top(words: String) = rule.onNodeWithText(words).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top

    @Test
    fun carbsNeededStandsOverABolusGoingOut() {
        open(inRange().copy(carbsNeeded = carbsNeeded(), bolus = CurrentBolus("b7", 670, 45, Outcome.SENT, running = true)))
        assertTrue(top("Carbs needed") < top("Delivering"))
        rule.onNodeWithText("Log").assertIsDisplayed()
        rule.onNodeWithText("6.70 U").assertIsDisplayed()
        rule.onNodeWithText("Cancel bolus").assertIsEnabled()
    }

    @Test
    fun aPreBolusStandsOverItsOwnBolusGoingOut() {
        open(inRange().copy(preBolus = pending(sentMinAgo = 0), bolus = CurrentBolus("p1", 308, 0, Outcome.SENT, running = true)))
        assertTrue(top("Sent 0 min ago") < top("Delivering"))
        rule.onNodeWithText("Cancel bolus").assertIsEnabled()
    }

    /** Undo can bring a pre-bolus back after Carbs needed came: it never hides it. */
    @Test
    fun aPreBolusNeverHidesCarbsNeeded() {
        val link = open(inRange().copy(carbsNeeded = carbsNeeded(), preBolus = pending()))
        assertTrue(top("Carbs needed") < top("Pre-bolus"))
        rule.onNodeWithContentDescription("End pre-bolus").performClick()
        rule.waitForIdle()
        assertEquals(listOf("end p1"), link.sent)
        rule.onNodeWithText("Carbs needed").assertIsDisplayed()
    }

    private fun bounds(words: String) = rule.onNodeWithText(words).assertIsDisplayed().fetchSemanticsNode().boundsInRoot

    /** Both of these are his to see and tap for as long as "Pre-bolus ended" stands. */
    @Test
    fun theEndedBarNeverCoversCarbsNeeded() {
        open(inRange().copy(carbsNeeded = carbsNeeded(), preBolus = pending()))
        rule.onNodeWithContentDescription("End pre-bolus").performClick()
        rule.waitForIdle()
        val bar = bounds("Pre-bolus ended")
        for (words in listOf("15 g", "Low in 25 min", "Log")) assertTrue(words, bounds(words).bottom <= bar.top)
    }

    /** A suggestion that starts while the bar stands is drawn clear of it, and no tap on the bar reaches Deliver. */
    @Test
    fun aTapOnTheEndedBarNeverDelivers() {
        val link = open(inRange().copy(preBolus = pending()))
        rule.onNodeWithContentDescription("End pre-bolus").performClick()
        link.state = link.state.copy(suggestion = suggested())
        rule.waitForIdle()
        val bar = bounds("Pre-bolus ended")
        for (words in listOf("0.30 U", "Deliver")) assertTrue(words, bounds(words).bottom <= bar.top)
        // Along the bar up to Undo, whose own target is wider than its word.
        val undo = bounds("Undo").center.x - 60
        for (x in listOf(bar.left + 1, (bar.left + undo) / 2, undo)) {
            rule.onRoot().performTouchInput { click(Offset(x, bar.center.y)) }
            rule.waitForIdle()
        }
        assertEquals(listOf("end p1"), link.sent)
    }

    /** Three parts: Carbs needed is whole and first, Cancel bolus is on the screen, and the rest is reached by scrolling the card. */
    @Test
    fun threePartsScrollInTheCardWithCarbsNeededInSight() {
        val link = open(inRange().copy(preBolus = pending(sentMinAgo = 0), bolus = CurrentBolus("p1", 308, 0, Outcome.SENT, running = true)))
        rule.onNodeWithText("Delivering").performScrollTo()
        link.state = link.state.copy(carbsNeeded = carbsNeeded())
        rule.waitForIdle()
        for (words in listOf("15 g", "Low in 25 min", "Log", "Sent 0 min ago", "Cancel bolus")) bounds(words)
        rule.onNodeWithContentDescription("Glucose, 3 hours").assertHeightIsAtLeast(160.dp)
        rule.onNodeWithText("Delivering").performScrollTo().assertIsDisplayed()
    }
}

private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.assertCountEquals(n: Int) {
    assertEquals(n, fetchSemanticsNodes().size)
}

