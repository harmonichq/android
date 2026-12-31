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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assert
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.swipeDown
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
import com.harmonichq.ui.meals.FakeMeals
import com.harmonichq.ui.meals.MealAccount
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.theme.HarmonicColors
import kotlinx.coroutines.CompletableDeferred
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.TextLayoutResult
import com.harmonichq.ui.tuning.CarbRatioNow
import com.harmonichq.ui.tuning.CarbRatioState
import com.harmonichq.ui.tuning.FakeCarbRatio
import com.harmonichq.ui.tuning.correctionBolus
import com.harmonichq.ui.tuning.correctionMorning
import com.harmonichq.ui.tuning.correctionOff
import com.harmonichq.ui.tuning.correctionOffer
import com.harmonichq.ui.tuning.correctionOn
import com.harmonichq.ui.tuning.countedCorrection
import com.harmonichq.ui.tuning.CorrectionState
import com.harmonichq.ui.tuning.FakeCorrection
import com.harmonichq.ui.tuning.LowAlert
import com.harmonichq.ui.tuning.FakeOvernight
import com.harmonichq.ui.tuning.FakeRounds
import com.harmonichq.ui.tuning.OvernightState
import com.harmonichq.ui.tuning.RoundState
import com.harmonichq.ui.tuning.RoundStep
import com.harmonichq.ui.tuning.controlIqOff
import com.harmonichq.ui.tuning.controlIqOn
import com.harmonichq.ui.tuning.counted
import com.harmonichq.ui.tuning.eat
import com.harmonichq.ui.tuning.flat
import com.harmonichq.ui.tuning.level
import com.harmonichq.ui.tuning.countedNight
import com.harmonichq.ui.tuning.morning
import com.harmonichq.ui.tuning.nightOff
import com.harmonichq.ui.tuning.nightOn
import com.harmonichq.ui.tuning.countedRatio
import com.harmonichq.ui.tuning.ratioBolus
import com.harmonichq.ui.tuning.ratioEat
import com.harmonichq.ui.tuning.ratioFlat
import com.harmonichq.ui.tuning.ratioLevel
import com.harmonichq.ui.tuning.ratioOff
import com.harmonichq.ui.tuning.ratioOn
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
    private val rounds = FakeRounds(RoundState())
    private val night = FakeOvernight(OvernightState())
    private val ratio = FakeCarbRatio(CarbRatioState())
    private val correction = FakeCorrection(CorrectionState())

    private fun open(state: NowState = inRange(), pumpStatus: PumpStatus = connected(), fontScale: Float = 1f): FakeNow {
        val link = FakeNow(state)
        pump = FakePump(pumpStatus)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) { HarmonicApp(pump = pump, now = link, rounds = rounds, overnight = night, carbRatio = ratio, correction = correction) }
        }
        return link
    }

    /** What came has stood its half second, and takes taps. */
    private fun stood() = rule.mainClock.advanceTimeBy(600)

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

    /** The app learns the pump is connected just after Now opens, and until then a read is not sent (#309). */
    @Test
    fun asSoonAsThePumpConnectsItsValuesAreRead() {
        open(pumpStatus = connected().copy(connected = false))
        rule.waitForIdle()
        val asked = pump.refreshes
        pump.status = connected()
        rule.waitForIdle()
        assertEquals(asked + 1, pump.refreshes)
        // Not again until the minute is up, whatever else of the pump's changes.
        pump.status = connected().copy(insulinLeft = 100)
        rule.waitForIdle()
        assertEquals(asked + 1, pump.refreshes)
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

    @Test
    fun loggedCarbsAreDrawnOnBoardWithoutANewReading() {
        val state = inRange().copy(carbsOnBoard = CarbsOnBoard(5, NOW_MS - 60_000L))
        val link = open(state)
        rule.onNodeWithText("5 g").assertIsDisplayed()
        link.state = state.copy(carbsOnBoard = CarbsOnBoard(17, NOW_MS - 60_000L))
        rule.waitForIdle()
        rule.onNodeWithText("17 g").assertIsDisplayed()
        rule.onNodeWithText("5 g").assertDoesNotExist()
    }

    private fun split(bolus: Double, basal: Double, agoMin: Int = 3, newestId: Int? = 40, newestAgoMin: Int? = 40) =
        InsulinOnBoard(bolus, basal, NOW_MS - agoMin * 60_000L, newestId, newestAgoMin?.let { NOW_MS - it * 60_000L })

    private val onBoard = hasText("On board") and hasClickAction()
    private fun tapOnBoard() { rule.onNode(onBoard).performClick(); rule.waitForIdle() }

    /** A tap, and the clock held with the figures half way. */
    private fun tapOnBoardHalfway() {
        rule.mainClock.autoAdvance = false
        tapOnBoard()
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(130)
        rule.waitForIdle()
    }

    /** On board's button: the [state] it says it is in, and what it says a tap does. */
    private fun assertOnBoard(state: String, tap: String) {
        val config = rule.onNode(onBoard).assertIsDisplayed().fetchSemanticsNode().config
        assertEquals(state, config.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(tap, config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals(Role.Button, config.getOrNull(SemanticsProperties.Role))
        // Its figures are rows of their own, not part of the button's words.
        assertEquals("On board", config.getOrNull(SemanticsProperties.Text)?.joinToString())
    }

    private fun assertTotal() {
        rule.onNodeWithText("2.45 U").assertIsDisplayed()
        rule.onNodeWithText("2.87 bolus").assertDoesNotExist()
        rule.onNodeWithText("\u22120.42 basal").assertDoesNotExist()
        assertOnBoard("Total", "Show bolus and basal")
    }

    private fun assertApart() {
        rule.onNodeWithText("2.87 bolus").assertIsDisplayed()
        rule.onNodeWithText("\u22120.42 basal").assertIsDisplayed()
        rule.onNodeWithText("2.45 U").assertDoesNotExist()
        assertOnBoard("Bolus and basal", "Show total")
    }

    @Test
    fun aTapOnOnBoardShowsBolusAndBasalAndAnotherTheTotal() {
        open(LockedNow.quiet)
        assertTotal()
        tapOnBoard()
        assertApart()
        tapOnBoard()
        assertTotal()
    }

    /** Carbs make room for basal; the chart, and Lowest on it, stay where they are. */
    @Test
    fun carbsSlideDownAsOnBoardOpensAndTheChartStays() {
        open(LockedNow.quiet)
        val chart = SemanticsMatcher("opens Forecast") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Forecast" }
        val closed = top("12 g")
        val lowest = top(chart)
        tapOnBoardHalfway()
        val halfway = top("12 g")
        // On the way a screen reader has only what it is on its way to.
        assertApart()
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        val opened = top("12 g")
        assertTrue("$closed, $halfway, $opened", closed < halfway && halfway < opened)
        assertEquals("the chart", lowest, top(chart), 0f)
        tapOnBoard()
        assertEquals(closed, top("12 g"), 0f)
        assertEquals("the chart", lowest, top(chart), 0f)
    }

    /** Connor: "no top should transition while bottom slides/fades in", and "top should not go empty at all". */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theTopFigureStaysAtFullStrengthWhileBasalComesUnderIt() {
        open(LockedNow.quiet)
        val top = rule.onNodeWithText("2.45 U").fetchSemanticsNode().boundsInWindow
        val dp = rule.density.density
        // The digits' own columns, right of the drop: the total's place, and under it basal's.
        val digits = (top.left + 24 * dp).roundToInt()..(top.left + 68 * dp).roundToInt()
        fun Bitmap.brightness(ys: IntRange) = ys.flatMap { y -> digits.map { x -> Color(getPixel(x, y)).green } }
        fun Bitmap.lit(ys: IntRange) = brightness(ys).count { it > 0.85f * HarmonicColors.Ink.green }
        val figure = top.top.roundToInt() until top.bottom.roundToInt()
        val under = top.bottom.roundToInt() + 1..(top.bottom + 6 * dp).roundToInt()
        val closed = drawn().lit(figure)
        rule.mainClock.autoAdvance = false
        for (tap in listOf("opening", "closing")) {
            rule.onNode(onBoard).performClick()
            val frames = List(24) {
                rule.waitForIdle()
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                drawn().run { lit(figure) to brightness(under).max() }
            }
            val least = frames.minOf { it.first }
            assertTrue("$tap: $least lit of $closed in ${frames.map { it.first }}", least > 0.6 * closed)
            // Basal is part way in while the top figure is part way over: neither waits for the other.
            val ends = setOf(frames.first().first, frames.last().first)
            assertTrue("$tap: $frames", frames.any { (lit, basal) -> lit !in ends && basal in 0.3f..0.8f })
        }
    }

    @Test
    fun aSecondTapOnTheWayTurnsOnBoardRound() {
        open(LockedNow.quiet)
        val closed = top("12 g")
        tapOnBoardHalfway()
        assertTrue(top("12 g") > closed)
        rule.onNode(onBoard).performClick()
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertTotal()
        assertEquals(closed, top("12 g"), 0f)
    }

    @Test
    fun onBoardStaysOpenAcrossTabs() {
        open(LockedNow.quiet)
        tapOnBoard()
        rule.onNodeWithText("Trends").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("On board").assertDoesNotExist()
        rule.onNodeWithText("Home").performClick()
        rule.waitForIdle()
        assertApart()
    }

    /** Nothing to open: no button. Open when the two went, it opens again by itself with them. */
    @Test
    fun onBoardTakesNoTapWhileItCannotBeToldApart() {
        val link = open(LockedNow.quiet)
        tapOnBoard()
        link.state = LockedNow.quiet.copy(insulinOnBoard = null)
        rule.waitForIdle()
        rule.onNodeWithText("2.45 U").assertIsDisplayed()
        rule.onNodeWithText("bolus", substring = true).assertDoesNotExist()
        rule.onNodeWithText("On board").assertIsDisplayed().assertHasNoClickAction()
        link.state = LockedNow.quiet
        rule.waitForIdle()
        assertApart()
    }

    @Test
    fun onBoardOpensAndClosesWhileABolusGoesOut() {
        rule.mainClock.autoAdvance = false
        open(LockedNow.bolusGoingOut)
        rule.mainClock.advanceTimeBy(700)
        rule.onNodeWithText("Delivering").assertIsDisplayed()
        assertTotal()
        rule.onNode(onBoard).performClick()
        rule.mainClock.advanceTimeBy(500)
        assertApart()
        rule.onNode(onBoard).performClick()
        rule.mainClock.advanceTimeBy(500)
        assertTotal()
    }

    /** Now with On board open. */
    private fun openApart(): FakeNow = open(LockedNow.quiet).also { tapOnBoard() }

    /** The pump at [pump], told apart as [split]: what an open On board reads, insulin only. */
    private fun assertInsulin(link: FakeNow, pumpAt: PumpStatus, split: InsulinOnBoard?, vararg rows: String) {
        link.state = link.state.copy(insulinOnBoard = split)
        pump.status = pumpAt
        rule.waitForIdle()
        for (row in rows) rule.onNodeWithText(row).assertIsDisplayed()
        val figure = pumpAt.onBoard?.let { "${NowModel.decimal(it, 2)} U" }
        if (rows.size == 2 && figure != null) rule.onNodeWithText(figure).assertDoesNotExist()
        if (rows.size == 1) {
            rule.onNodeWithText("bolus", substring = true).assertDoesNotExist()
            rule.onNodeWithText("basal", substring = true).assertDoesNotExist()
        }
    }

    @Test
    fun onBoardIsToldApartAsBolusAndBasalThatAddUpToThePumps() {
        val link = openApart()
        assertInsulin(link, connected(2.95), split(3.37, -0.42), "3.37 bolus", "\u22120.42 basal")
        assertInsulin(link, connected(3.65), split(3.37, 0.28), "3.37 bolus", "+0.28 basal")
        assertInsulin(link, connected(3.37), split(3.37, 0.0), "3.37 bolus", "0.00 basal")
        assertInsulin(link, connected(3.0), split(3.37, -0.42), "3.37 bolus", "\u22120.37 basal")
    }

    /** The pump never shows less than 0: basal is then Harmonic's own, and never leaves more than the pump shows. */
    @Test
    fun whileThePumpShowsNoneBasalCanBeFurtherUnderZeroThanBolusIsOver() {
        val link = openApart()
        assertInsulin(link, connected(0.0), split(0.2, -0.45), "0.20 bolus", "\u22120.45 basal")
        assertInsulin(link, connected(0.0), split(0.2, -0.05), "0.20 bolus", "\u22120.20 basal")
        assertInsulin(link, connected(0.0), split(0.0, 0.1), "0.00 bolus", "0.00 basal")
    }

    /** The pump's status can have its last bolus before the split does. */
    @Test
    fun aLastBolusThatTheSplitDidNotCountJoinsBolus() {
        val link = openApart()
        fun last(agoMin: Int, onBoard: Double) = connected(onBoard).copy(lastBolus = delivered(agoMin, 1_000))
        assertInsulin(link, last(1, 3.95), split(3.37, -0.42), "4.37 bolus", "\u22120.42 basal")
        assertInsulin(link, last(5, 3.95), split(3.37, -0.42), "4.37 bolus", "\u22120.42 basal")
        assertInsulin(link, last(1, 1.0), split(0.0, 0.0, newestId = null, newestAgoMin = null), "1.00 bolus", "0.00 basal")
        // Counted: by its number, or with no number read, by its time.
        assertInsulin(link, last(5, 2.95), split(3.37, -0.42, newestId = 5, newestAgoMin = 5), "3.37 bolus", "\u22120.42 basal")
        assertInsulin(link, last(5, 2.95), split(3.37, -0.42, newestId = null, newestAgoMin = 5), "3.37 bolus", "\u22120.42 basal")
        // From hours ago, with none left to count.
        assertInsulin(link, last(400, 0.0), split(0.0, 0.0, newestId = null, newestAgoMin = null), "0.00 bolus", "0.00 basal")
    }

    @Test
    fun onBoardIsThePumpsOneFigureWhileItCannotBeToldApart() {
        val link = openApart()
        assertInsulin(link, connected(2.95), null, "2.95 U")
        assertInsulin(link, connected(2.95), split(3.37, -0.42, agoMin = 10), "3.37 bolus", "\u22120.42 basal")
        assertInsulin(link, connected(2.95), split(3.37, -0.42, agoMin = 11), "2.95 U")
        // Dated ahead of the phone's clock, which has been set back since: how old it is cannot be said.
        assertInsulin(link, connected(2.95), split(3.37, -0.42, agoMin = -1), "3.37 bolus", "\u22120.42 basal")
        assertInsulin(link, connected(2.95), split(3.37, -0.42, agoMin = -2), "2.95 U")
        assertInsulin(link, connected(3.45), split(3.37, -0.42), "3.37 bolus", "+0.08 basal")
        assertInsulin(link, connected(3.46), split(3.37, -0.42), "3.46 U")
        assertInsulin(link, connected(2.44), split(3.37, -0.42), "2.44 U")
        // The clock alone turns it old.
        assertInsulin(link, connected(2.95), split(3.37, -0.42, agoMin = 10), "3.37 bolus", "\u22120.42 basal")
        link.at(NOW_MS + 1)
        rule.waitForIdle()
        rule.onNodeWithText("2.95 U").assertIsDisplayed()
        link.at(NOW_MS)
        assertInsulin(link, connected(onBoard = null), split(3.37, -0.42), "\u2013")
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
    fun tappingPumpNotConnectedOpensDevices() {
        open(pumpStatus = connected().copy(connected = false))
        rule.onNodeWithText("Pump not connected").performClick()
        rule.onNodeWithText("Current source").assertExists()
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

    /** Meal (#419) is the third button only while SparkyFitness is set up and the other two are Bolus and Log carbs, with nothing over them. */
    @Test
    fun mealStandsBesideBolusAndLogCarbsAlone() {
        val meals = FakeMeals(MealAccount.NotConnected())
        val now = FakeNow(inRange())
        rule.setContent { HarmonicApp(pump = FakePump(connected()), now = now, carbRatio = ratio, meals = meals) }
        fun stands() = rule.onAllNodes(hasText("Meal") and hasClickAction()).fetchSemanticsNodes().size == 1
        fun given(state: NowState, round: CarbRatioNow? = null): Boolean {
            rule.runOnIdle { now.state = state; ratio.state = CarbRatioState(round = round) }
            return stands()
        }
        assertTrue("SparkyFitness is not set up", !stands())
        rule.runOnIdle { meals.account = MealAccount.Connected("food.example.com") }
        assertTrue(stands())
        val left = { words: String -> rule.onNode(hasText(words) and hasClickAction()).getBoundsInRoot().left }
        assertTrue("between the two", left("Bolus") < left("Meal") && left("Meal") < left("Log carbs"))
        assertTrue("while one is sent, Bolus is dark but there", given(inRange().copy(bolus = CurrentBolus("b7", 670, 45, Outcome.SENDING, running = false))))
        assertTrue("with insulin actions off", given(inRange().copy(bolusAllowed = false)))
        assertTrue("Cancel bolus", !given(inRange().copy(bolus = CurrentBolus("b7", 670, 45, Outcome.SENT, running = true))))
        assertTrue("canceling", !given(inRange().copy(bolus = CurrentBolus("b7", 670, 45, Outcome.CANCELING, running = true))))
        assertTrue("Check again", !given(inRange().copy(bolus = CurrentBolus("b7", 670, 45, Outcome.NO_ANSWER, running = false))))
        assertTrue("Finish", !given(inRange().copy(preBolus = PreBolus("p1", inRange().nowMs, 300, 80, 88))))
        assertTrue("a round that a bolus ends", !given(inRange(), ratioLevel()))
        assertTrue("and one at its last step", !given(inRange(), ratioOn()))
        assertTrue(given(inRange()))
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
        val drawn = drawn()
        return (within.left.roundToInt() until within.right.roundToInt()).map { Color(drawn.getPixel(it, y.roundToInt())) }
    }

    private fun drawn(): Bitmap {
        val window = rule.activity.window.decorView
        val drawn = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { window.draw(Canvas(drawn)) }
        return drawn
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
        stood()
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
        stood()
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
        stood()
        rule.onNodeWithContentDescription("Dismiss").performClick()
        rule.waitForIdle()
        assertEquals(listOf("dismiss carbs n1"), link.sent)
        rule.onNodeWithText("Carbs needed").assertDoesNotExist()
    }

    /** Log opens Log carbs with its grams in; the link takes Carbs needed away once they are logged. */
    @Test
    fun logOnCarbsNeededFillsInItsGrams() {
        val link = open(inRange().copy(carbsNeeded = carbsNeeded()))
        link.answer = { _, id -> Answer(id, Outcome.LOGGED) }
        rule.onNodeWithText("Log").performClick()
        field("Carbs").assert(hasText("15", substring = true))
        rule.onAllNodesWithText("Log").onLast().performClick()
        rule.waitForIdle()
        assertEquals(listOf("log 15 c1"), link.sent)
        rule.onNodeWithText("Carbs needed").assertDoesNotExist()
    }

    @Test
    fun carbsNeededTakesTheSuggestedCardsPlace() {
        open(inRange().copy(carbsNeeded = carbsNeeded(), suggestion = suggested()))
        rule.onNodeWithText("Carbs needed").assertIsDisplayed()
        rule.onNodeWithText("Suggested bolus").assertDoesNotExist()
        rule.onNodeWithText("Deliver").assertDoesNotExist()
    }

    // --- The slot ---

    private val delivering = CurrentBolus("b7", 670, 45, Outcome.SENT, running = true)
    private fun three() = inRange().copy(carbsNeeded = carbsNeeded(), preBolus = pending(), bolus = delivering)

    private fun bounds(words: String) = rule.onNodeWithText(words).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    private fun top(words: String) = bounds(words).top
    private fun top(node: SemanticsMatcher) = rule.onNode(node).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
    private fun tap(words: String) = tap(hasText(words))
    private fun tap(node: SemanticsMatcher) {
        rule.onNode(node).performClick()
        rule.waitForIdle()
    }

    /** The slot's line for [name], with its [figure]. */
    private fun line(name: String, figure: String) = hasText("$name ·") and hasText(figure) and hasClickAction()

    /** Where the chart, its hours and both buttons are. */
    private fun places() = listOf(
        rule.onNodeWithContentDescription("Glucose, 3 hours", substring = true), rule.onNodeWithText("3h"), rule.onNodeWithText("24h"), button("Log carbs"),
        rule.onNode(!inTheList and hasClickAction() and (hasText("Bolus") or hasText("Finish") or hasText("Cancel bolus") or hasText("Check again") or hasText("Sending"))),
    ).map { it.fetchSemanticsNode().boundsInRoot }

    /** One thing is as tall as another, a row under it takes its own height from the chart, and the buttons stay. */
    @Test
    fun onlyARowMoreOrLessMovesTheChart() {
        val link = open(inRange().copy(suggestion = suggested()))
        val alone = places()
        fun assertStands(name: String, over: Boolean) = assertChartTaller(name, alone, if (over) -row else 0.dp)
        // Of a round, its offer and its report, what joins what is told elsewhere: here, that there is no third height.
        fun assertStandsEitherWay(name: String) = assertStands(name, over = places().first() != alone.first())
        val noAnswer = CurrentBolus("b7", 670, 45, Outcome.NO_ANSWER, running = false)
        for ((name, state) in listOf(
            "a suggestion" to inRange().copy(suggestion = suggested()),
            "Carbs needed" to inRange().copy(carbsNeeded = carbsNeeded()),
            "a pre-bolus" to inRange().copy(preBolus = pending()),
            "a bolus going out" to inRange().copy(bolus = delivering),
            "one with no answer" to inRange().copy(bolus = noAnswer),
        )) {
            link.state = state
            rule.waitForIdle()
            assertStands(name, over = false)
        }
        for ((name, state) in listOf(
            "Carbs needed and a pre-bolus" to inRange().copy(carbsNeeded = carbsNeeded(), preBolus = pending()),
            "a suggestion and a pre-bolus" to inRange().copy(suggestion = suggested(), preBolus = pending()),
            "Carbs needed and a bolus" to inRange().copy(carbsNeeded = carbsNeeded(), bolus = delivering),
            "a pre-bolus and its bolus" to inRange().copy(preBolus = pending(), bolus = delivering),
            "three" to three(),
        )) {
            link.state = state
            rule.waitForIdle()
            assertStands(name, over = true)
        }
        val back = eat().copy(risen = true, notLogged = true, notificationsOff = true)
        for ((name, round) in listOf(
            "step 1" to controlIqOff(), "step 2" to flat(), "back at step 2" to flat().copy(canLog = true), "not today" to flat().copy(notToday = true),
            "step 3" to eat(), "step 3 with all it can say" to back, "step 4" to level(), "Undo" to level().copy(undo = true), "step 5" to controlIqOn(),
        )) for ((under, state) in listOf(
            "alone" to inRange(), "beside a suggestion" to inRange().copy(suggestion = suggested()), "with carbs asked" to inRange().copy(forecast = needingCarbs()),
            "under Carbs needed" to inRange().copy(carbsNeeded = carbsNeeded()), "under a pre-bolus" to inRange().copy(preBolus = pending()), "with three" to three(),
        )) {
            rounds.state = RoundState(round = round, report = counted().takeIf { round.step == RoundStep.ControlIqOn })
            link.state = state
            rule.waitForIdle()
            assertStandsEitherWay("a round's $name, $under")
        }
        rounds.state = RoundState(report = counted())
        link.state = inRange()
        rule.waitForIdle()
        rule.onNodeWithText("Check report").assertIsDisplayed()
        assertStands("a report left", over = false)
        rounds.state = RoundState()
        for ((name, tonight) in listOf(
            "the offer" to OvernightState(offered = true), "the night's step 1" to OvernightState(round = nightOff()), "step 2" to OvernightState(round = morning()),
            "step 2 with all it can say" to OvernightState(round = morning().copy(notificationsOff = true)), "step 3" to OvernightState(round = nightOn()),
            "step 3 and its report" to OvernightState(round = nightOn().copy(notificationsOff = true), report = countedNight()), "the night's report left" to OvernightState(report = countedNight()),
        )) for ((under, state) in listOf(
            "alone" to inRange(), "beside a suggestion" to inRange().copy(suggestion = suggested()), "with carbs asked" to inRange().copy(forecast = needingCarbs()),
            "under Carbs needed" to inRange().copy(carbsNeeded = carbsNeeded()), "with three" to three(),
        )) {
            night.state = tonight
            link.state = state
            rule.waitForIdle()
            assertStandsEitherWay("$name, $under")
        }
        night.state = OvernightState()
        for ((name, round) in listOf(
            "step 1" to ratioOff(), "step 2" to ratioFlat(), "not today" to ratioFlat().copy(notToday = true, notificationsOff = true), "step 3" to ratioBolus(), "step 3, bolus in" to ratioEat(),
            "step 4 with all it can say" to ratioLevel().copy(notificationsOff = true), "step 5 and its report" to ratioOn().copy(notificationsOff = true), "its report left" to null,
        )) for ((under, state) in listOf(
            "alone" to inRange(), "beside a suggestion" to inRange().copy(suggestion = suggested()), "with carbs asked" to inRange().copy(forecast = needingCarbs()),
            "under Carbs needed" to inRange().copy(carbsNeeded = carbsNeeded()), "with three" to three(),
        )) {
            ratio.state = CarbRatioState(round = round, report = countedRatio().takeIf { round?.running != true })
            link.state = state
            rule.waitForIdle()
            assertStandsEitherWay("the carb ratio round's $name, $under")
        }
        ratio.state = CarbRatioState()
        for ((name, tonight) in listOf(
            "offer" to correctionOffer(), "offer without the low alert" to correctionOffer(LowAlert.Off), "step 1" to CorrectionState(round = correctionBolus()), "step 2" to CorrectionState(round = correctionOff()),
            "step 3 with all it can say" to CorrectionState(round = correctionMorning().copy(notificationsOff = true)), "step 4" to CorrectionState(round = correctionOn()),
            "step 4 and its report" to CorrectionState(round = correctionOn().copy(notificationsOff = true), report = countedCorrection()), "report left" to CorrectionState(report = countedCorrection()),
        )) for ((under, state) in listOf(
            "alone" to inRange(), "beside a suggestion" to inRange().copy(suggestion = suggested()), "with carbs asked" to inRange().copy(forecast = needingCarbs()),
            "under Carbs needed" to inRange().copy(carbsNeeded = carbsNeeded()), "with three" to three(),
        )) {
            correction.state = tonight
            link.state = state
            rule.waitForIdle()
            assertStandsEitherWay("the overnight correction's $name, $under")
        }
        correction.state = CorrectionState()
        link.state = inRange()
        rule.waitForIdle()
        link.state = three()
        rule.waitForIdle()
        tap("2 more")
        rule.onNode(theList).assertIsDisplayed()
        assertStands("the list open", over = true)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertStands("the list closed", over = true)
        link.state = inRange().copy(carbsNeeded = carbsNeeded(), preBolus = pending())
        rule.waitForIdle()
        tap(line("Pre-bolus", "3.08 U"))
        rule.onNodeWithContentDescription("End pre-bolus").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Pre-bolus ended").assertIsDisplayed()
        assertStands("the ended bar", over = true)
    }

    /** The room one thing takes, with the gap over it, and what a line or a bar under it adds. */
    private val slotRoom = 104.dp
    private val row = 48.dp

    /** Asserts that nothing over the chart and neither button moved from [held], and that the chart is [taller]. */
    private fun assertChartTaller(name: String, held: List<Rect>, taller: Dp) {
        val px = with(rule.density) { taller.toPx() }
        val now = places()
        assertEquals("$name: the chart", held[0].copy(bottom = held[0].bottom + px), now[0])
        assertEquals("$name: its hours", held.subList(1, 3).map { it.translate(0f, px) }, now.subList(1, 3))
        assertEquals("$name: the buttons", held.drop(3), now.drop(3))
    }

    /** Nothing asked and nothing under way: no slot and nothing in its place, whatever the forecast says. The chart has the room. */
    @Test
    fun withNothingAskedTheChartHasTheSlotsRoom() {
        val link = open(inRange().copy(suggestion = suggested()))
        val held = places()
        for ((name, state) in listOf(
            "an answer" to inRange(), "no answer" to inRange().copy(forecast = ForecastNow.NoAnswer(NOW_MS, NOW_MS, "made up")),
            "no answer yet" to inRange().copy(forecast = ForecastNow.Working), "paused" to inRange().copy(forecast = ForecastNow.Paused(ForecastNow.Cause.OldReading)),
            "no reading" to lastRead(52),
        )) {
            link.state = state
            rule.waitForIdle()
            assertChartTaller(name, held, slotRoom)
            rule.onNodeWithText("Nothing needed").assertDoesNotExist()
            link.state = inRange().copy(suggestion = suggested())
            rule.waitForIdle()
            assertEquals("a suggestion after $name", held, places())
        }
    }

    /** An Undo bar with nothing else asked is all there is of the slot. */
    @Test
    fun anUndoBarAloneTakesOnlyItsOwnRow() {
        val link = open(inRange().copy(preBolus = pending()))
        val held = places()
        rule.onNodeWithContentDescription("End pre-bolus").performClick()
        link.state = inRange()
        rule.waitForIdle()
        val bar = rule.onNodeWithText("Pre-bolus ended").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center.y
        assertChartTaller("the bar alone", held, slotRoom - (row + 12.dp))
        link.state = inRange().copy(suggestion = suggested())
        rule.waitForIdle()
        rule.onNodeWithText("Undo").assertIsDisplayed()
        assertChartTaller("the bar under a suggestion", held, -row)
        assertEquals("the bar stays", bar, rule.onNodeWithText("Pre-bolus ended").fetchSemanticsNode().boundsInRoot.center.y)
        link.state = inRange()
        rule.mainClock.advanceTimeBy(NowPanels.UNDO_FOR_MS + 1_000)
        rule.waitForIdle()
        rule.onNodeWithText("Undo").assertDoesNotExist()
        assertChartTaller("the bar gone", held, slotRoom)
    }

    /** The chart goes to its new height by way of those between, both ways, and the buttons stay. */
    @Test
    fun theChartMovesToItsNewHeight() {
        val link = open()
        val tall = places()
        rule.mainClock.autoAdvance = false
        fun turnsTo(state: NowState): List<List<Rect>> {
            rule.runOnUiThread { link.state = state }
            Snapshot.sendApplyNotifications()
            return List(60) { rule.mainClock.advanceTimeByFrame(); places() }
        }
        for ((name, state) in listOf("comes" to inRange().copy(suggestion = suggested()), "goes" to inRange())) {
            val frames = turnsTo(state)
            assertTrue("the slot $name: ${frames.map { it[0].height }}", frames.map { it[0].height }.distinct().size > 5)
            assertEquals("the slot $name: the buttons", setOf(tall.drop(3)), frames.map { it.drop(3) }.toSet())
        }
        assertEquals(tall, places())
    }

    /** Changes what stands, then lands a finger on [target] 420 ms later, inside its half second, and lifts it at 520 ms, outside. */
    private fun landsEarly(target: SemanticsMatcher, at: TouchInjectionScope.() -> Offset = { center }, change: () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread(change)
        Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeBy(420)
        rule.onNode(target).performTouchInput { down(at()) }
        rule.mainClock.advanceTimeBy(100)
        rule.onNode(target).performTouchInput { up() }
        rule.mainClock.advanceTimeBy(100)
    }

    /** As [landsEarly], at a place on the screen: what had stood there has moved. */
    private fun landsEarlyAt(place: Offset, change: () -> Unit) {
        change()
        rule.mainClock.advanceTimeBy(420)
        rule.onRoot().performTouchInput { down(place) }
        rule.mainClock.advanceTimeBy(100)
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(100)
    }

    /** Now, or the round, the offer and the report beside it, change with the clock held. */
    private fun changes(change: () -> Unit) {
        rule.runOnUiThread(change)
        Snapshot.sendApplyNotifications()
    }

    private fun touches(target: SemanticsMatcher) = rule.onNode(target).fetchSemanticsNode().touchBoundsInRoot

    /** Then a tap of its own does what it says. */
    private fun taps(target: SemanticsMatcher) {
        rule.onNode(target).performClick()
        rule.mainClock.advanceTimeBy(100)
    }

    private val deliver = hasText("Deliver") and hasClickAction()
    private val dismiss = hasContentDescription("Dismiss") and hasClickAction()

    /** Deliver sends at once, and comes over the tall chart's hours: 24h was there. */
    @Test
    fun aTapMeantForTheChartNeverDelivers() {
        val link = open()
        rule.mainClock.autoAdvance = false
        val hours = touches(hasText("24h")).center
        landsEarlyAt(hours) { changes { link.state = inRange().copy(suggestion = suggested()) } }
        assertTrue("Deliver is there now", touches(deliver).contains(hours))
        assertEquals(emptyList<String>(), link.sent)
        taps(deliver)
        assertEquals(1, link.sent.size)
    }

    /** A low Lowest on the tall chart is under the X that comes, which takes the prompt and its notification away. */
    @Test
    fun aTapMeantForLowestNeverDismisses() {
        val low = inRange().copy(forecast = needingCarbs())
        val link = open(low)
        fun goesTo(state: NowState) {
            rule.runOnUiThread { link.state = state }
            Snapshot.sendApplyNotifications()
            rule.mainClock.advanceTimeBy(1_000)
        }
        for ((name, state) in listOf("Carbs needed" to low.copy(carbsNeeded = carbsNeeded()), "Carbs needed over a pre-bolus" to low.copy(carbsNeeded = carbsNeeded(), preBolus = pending()), "a suggestion" to low.copy(suggestion = suggested()))) {
            val lowest = rule.onNode(opensForecast).fetchSemanticsNode().touchBoundsInRoot
            landsEarly(dismiss) { link.state = state }
            assertTrue("$name: Lowest is under its X", lowest.overlaps(rule.onNode(dismiss).fetchSemanticsNode().touchBoundsInRoot))
            assertEquals(name, emptyList<String>(), link.sent)
            goesTo(low)
            rule.onNode(dismiss).assertDoesNotExist()
            // The X's top edge, over its card.
            landsEarly(dismiss, at = { Offset(centerX, 1f) }) { link.state = state }
            assertEquals("$name, by its top edge", emptyList<String>(), link.sent)
            goesTo(low)
            rule.onNode(dismiss).assertDoesNotExist()
        }
        goesTo(low.copy(carbsNeeded = carbsNeeded()))
        taps(dismiss)
        assertEquals(listOf("dismiss carbs n1"), link.sent)
    }

    /** Whatever stood there before a suggestion: Log, or a finished round's Check report. */
    @Test
    fun aTapMeantForWhatStoodThereNeverDelivers() {
        val link = open(inRange().copy(carbsNeeded = carbsNeeded()))
        landsEarly(deliver) { link.state = inRange().copy(suggestion = suggested()) }
        assertEquals("after Log", emptyList<String>(), link.sent)
        rounds.state = RoundState(report = counted())
        link.state = inRange()
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Check report").assertIsDisplayed()
        landsEarly(deliver) { link.state = inRange().copy(suggestion = suggested()) }
        assertEquals("after a report", emptyList<String>(), link.sent)
        taps(deliver)
        assertEquals(1, link.sent.size)
    }

    /** A card alone stands a row lower than one with a line under it: its X is where Deliver goes when the offer joins. */
    @Test
    fun aTapMeantForItsXNeverDelivers() {
        val link = open(inRange().copy(suggestion = suggested()))
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1_000)
        val x = touches(dismiss).center
        landsEarlyAt(x) { changes { night.state = OvernightState(offered = true) } }
        assertEquals(emptyList<String>(), link.sent)
        assertTrue("Deliver is there now", touches(deliver).contains(x))
        taps(deliver)
        assertEquals(1, link.sent.size)
    }

    /** And the X comes where Log was when the Undo bar under it ends. */
    @Test
    fun aTapMeantForLogNeverDismisses() {
        val link = open(inRange().copy(carbsNeeded = carbsNeeded(), preBolus = pending()))
        tap(line("Pre-bolus", "3.08 U"))
        tap(hasContentDescription("End pre-bolus"))
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Pre-bolus ended").assertIsDisplayed()
        val log = touches(hasText("Log") and hasClickAction()).center
        landsEarlyAt(log) { rule.mainClock.advanceTimeUntil(NowPanels.UNDO_FOR_MS) { rule.onAllNodesWithText("Pre-bolus ended").fetchSemanticsNodes().isEmpty() } }
        assertTrue("the X is there now", touches(dismiss).contains(log))
        assertEquals(listOf("end p1"), link.sent)
        rule.onNodeWithText("Carbs needed").assertIsDisplayed()
        taps(dismiss)
        assertEquals(listOf("end p1", "dismiss carbs n1"), link.sent)
    }

    /** Deliver itself comes where Undo was when the bar under it ends. */
    @Test
    fun aTapMeantForUndoNeverDelivers() {
        val link = open(inRange().copy(preBolus = pending()))
        tap(hasContentDescription("End pre-bolus"))
        rule.mainClock.autoAdvance = false
        changes { link.state = inRange().copy(suggestion = suggested()) }
        rule.mainClock.advanceTimeBy(1_000)
        val undo = touches(hasText("Undo") and hasClickAction()).center
        landsEarlyAt(undo) { rule.mainClock.advanceTimeUntil(NowPanels.UNDO_FOR_MS) { rule.onAllNodesWithText("Undo").fetchSemanticsNodes().isEmpty() } }
        assertTrue("Deliver is there now", touches(deliver).contains(undo))
        assertEquals(listOf("end p1"), link.sent)
        taps(deliver)
        assertEquals(2, link.sent.size)
    }

    /** One finger rests on the card while it changes: a second that lands early sends nothing either. */
    @Test
    fun aSecondFingerThatLandsEarlyNeverDelivers() {
        val link = open(inRange().copy(carbsNeeded = carbsNeeded()))
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1_000)
        val resting = rule.onNodeWithText("Carbs needed").fetchSemanticsNode().boundsInRoot.center
        rule.onRoot().performTouchInput { down(1, resting) }
        changes { link.state = inRange().copy(suggestion = suggested()) }
        rule.mainClock.advanceTimeBy(420)
        val at = touches(deliver).center
        rule.onRoot().performTouchInput { down(2, at) }
        rule.mainClock.advanceTimeBy(100)
        rule.onRoot().performTouchInput { up(2) }
        rule.mainClock.advanceTimeBy(100)
        assertEquals(emptyList<String>(), link.sent)
        rule.onRoot().performTouchInput { up(1) }
        taps(deliver)
        assertEquals(1, link.sent.size)
    }

    /** Nor a round's Done, when what stood over it in the list goes. */
    @Test
    fun aRoundsDoneTakesNoTapAtOnceInTheList() {
        rounds.state = RoundState(round = eat().copy(risen = true))
        val link = open(inRange().copy(carbsNeeded = carbsNeeded(), preBolus = pending()))
        tap("2 more")
        val done = hasText("Done") and inTheList
        landsEarly(done) { link.state = inRange().copy(preBolus = pending()) }
        assertEquals(emptyList<String>(), rounds.asked)
        taps(done)
        assertEquals(listOf("done"), rounds.asked)
    }

    @Test
    fun theOffersXTakesNoTapAtOnceInTheList() {
        rounds.state = RoundState(report = counted())
        night.state = OvernightState(offered = true)
        val link = open(inRange().copy(suggestion = suggested()))
        tap("2 more")
        val x = dismiss and inTheList
        landsEarly(x) { link.state = inRange() }
        assertEquals(emptyList<String>(), night.asked)
        taps(x)
        assertEquals(listOf("dismiss"), night.asked)
    }

    /** Cancel bolus going moves what stands over it in the list. */
    @Test
    fun whatMovesInTheListTakesNoTapAtOnce() {
        val link = open(three())
        tap("2 more")
        rule.onNode(hasText("Cancel bolus") and inTheList).assertIsDisplayed()
        val before = touches(dismiss and inTheList)
        landsEarly(dismiss and inTheList) { link.state = three().copy(bolus = CurrentBolus("b7", 670, 45, Outcome.NO_ANSWER, running = false)) }
        assertTrue("it moved: $before", touches(dismiss and inTheList) != before)
        assertEquals(emptyList<String>(), link.sent)
        taps(dismiss and inTheList)
        assertEquals(listOf("dismiss carbs n1"), link.sent)
    }

    /** In the open list too, where what comes moves the others. */
    @Test
    fun aSuggestionThatJoinsTheListTakesNoTapAtOnce() {
        rounds.state = RoundState(report = counted())
        night.state = OvernightState(offered = true)
        val link = open(inRange().copy(suggestion = suggested()))
        tap("2 more")
        rule.onNode(theList).assertIsDisplayed()
        link.state = inRange()
        rule.waitForIdle()
        rule.onNode(deliver).assertDoesNotExist()
        rule.onNode(theList).assertIsDisplayed()
        landsEarly(deliver and inTheList) { link.state = inRange().copy(suggestion = suggested()) }
        assertEquals(emptyList<String>(), link.sent)
        taps(deliver and inTheList)
        assertEquals(1, link.sent.size)
    }

    /** The list slides down under a quick tap when he closes it: its Deliver, and the X on Carbs needed, take nothing. */
    @Test
    fun aListThatClosesTakesNoTap() {
        rounds.state = RoundState(report = counted())
        night.state = OvernightState(offered = true)
        val link = open(inRange().copy(suggestion = suggested()))
        for ((name, target) in listOf("Deliver" to deliver, "the X on Carbs needed" to dismiss)) {
            tap("2 more")
            rule.mainClock.autoAdvance = false
            rule.mainClock.advanceTimeBy(1_000)
            val stood = touches(target and inTheList)
            changes { rule.activity.onBackPressedDispatcher.onBackPressed() }
            rule.mainClock.advanceTimeBy(100)
            val sliding = touches(target and inTheList)
            assertTrue("$name slides", sliding.top > stood.top)
            // Without a move, which would cancel it: the button has slid on.
            rule.onRoot().performTouchInput { down(sliding.center) }
            rule.mainClock.advanceTimeBy(48)
            rule.onRoot().performTouchInput { up() }
            rule.mainClock.advanceTimeBy(1_000)
            rule.onNode(theList).assertDoesNotExist()
            assertEquals(name, emptyList<String>(), link.sent)
            rule.mainClock.autoAdvance = true
            rounds.state = RoundState()
            night.state = OvernightState()
            link.state = three()
            rule.waitForIdle()
        }
    }

    /** A finger that landed early and holds while the amount changes sends nothing when it lifts, however long it held. */
    @Test
    fun anEarlyFingerThatHoldsNeverDelivers() {
        val link = open()
        rule.mainClock.autoAdvance = false
        changes { link.state = inRange().copy(suggestion = suggested()) }
        rule.mainClock.advanceTimeBy(420)
        val at = touches(deliver).center
        rule.onRoot().performTouchInput { down(at) }
        changes { link.state = inRange().copy(suggestion = suggested(90)) }
        rule.mainClock.advanceTimeBy(2_000)
        assertTrue("still on Deliver", touches(deliver).contains(at))
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(100)
        assertEquals(emptyList<String>(), link.sent)
        taps(deliver)
        assertEquals(1, link.sent.size)
    }

    /** He never sends an amount he did not read: one that changes under his finger, or just before it lands. */
    @Test
    fun aChangedAmountPausesDeliver() {
        rounds.state = RoundState(report = counted())
        night.state = OvernightState(offered = true)
        val link = open(inRange().copy(suggestion = suggested()))
        fun amount(hundredths: Int) { link.state = inRange().copy(suggestion = suggested(hundredths)) }
        for ((name, target) in listOf("in the slot" to (deliver and !inTheList), "in the list" to (deliver and inTheList))) {
            rule.mainClock.advanceTimeBy(1_000)
            landsEarly(target) { amount(90) }
            assertEquals(name, emptyList<String>(), link.sent)
            rule.mainClock.advanceTimeBy(1_000)
            rule.onNode(target).performTouchInput { down(center) }
            changes { amount(30) }
            rule.mainClock.advanceTimeBy(1_000)
            rule.onNode(target).performTouchInput { up() }
            rule.mainClock.advanceTimeBy(100)
            assertEquals("$name, under his finger", emptyList<String>(), link.sent)
            rule.mainClock.autoAdvance = true
            if (name == "in the slot") tap("2 more")
        }
        rule.mainClock.autoAdvance = false
        taps(deliver and inTheList)
        assertEquals(1, link.sent.size)
    }

    /** X hides Carbs needed until well over the grams it had: a figure he did not read is not dismissed either. */
    @Test
    fun aChangedFigurePausesTheXOnCarbsNeeded() {
        val link = open(inRange().copy(carbsNeeded = carbsNeeded()))
        rule.mainClock.advanceTimeBy(1_000)
        landsEarly(dismiss) { link.state = inRange().copy(carbsNeeded = carbsNeeded(40)) }
        assertEquals(emptyList<String>(), link.sent)
        taps(dismiss)
        assertEquals(listOf("dismiss carbs n1"), link.sent)
    }

    @Test
    fun carbsNeededStandsOverABolusGoingOut() {
        open(inRange().copy(carbsNeeded = carbsNeeded(), bolus = delivering))
        assertTrue(top("Carbs needed") < top("Delivering"))
        rule.onNodeWithText("Log").assertIsDisplayed()
        rule.onNode(line("Bolus", "6.70 U")).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        moving.assertDoesNotExist()
        rule.onNodeWithText("Cancel bolus").assertIsEnabled()
    }

    @Test
    fun aPreBolusStandsOverItsOwnBolusGoingOut() {
        open(inRange().copy(preBolus = pending(sentMinAgo = 0), bolus = CurrentBolus("p1", 308, 0, Outcome.SENT, running = true)))
        assertTrue(top("Sent 0 min ago") < top("Delivering"))
        rule.onNodeWithText("Cancel bolus").assertIsEnabled()
    }

    /** The bolus's own word stands on its line, as on its card. */
    @Test
    fun aBolusOnTheLineSaysWhatItIsDoing() {
        val link = open()
        for ((outcome, word) in listOf(Outcome.SENDING to "Sending", Outcome.CANCELING to "Canceling", Outcome.NO_ANSWER to "No answer")) {
            link.state = inRange().copy(carbsNeeded = carbsNeeded(), bolus = CurrentBolus("b7", 670, 45, outcome, running = false))
            rule.waitForIdle()
            rule.onNode(line("Bolus", "6.70 U") and hasText(word)).assertIsDisplayed()
        }
    }

    /** Of two, a tap on the line puts the other in the full place, and sends nothing. Carbs needed keeps its grams and how soon. */
    @Test
    fun aTapOnTheLineSwapsTheTwo() {
        val link = open(inRange().copy(carbsNeeded = carbsNeeded(), preBolus = pending()))
        assertTrue(top("Carbs needed") < top(line("Pre-bolus", "3.08 U")))
        rule.onNode(line("Pre-bolus", "3.08 U") and hasText("Sent 15 min ago")).assertHeightIsAtLeast(48.dp)
        tap(line("Pre-bolus", "3.08 U"))
        assertTrue(top("Pre-bolus") < top(line("Carbs needed", "15 g")))
        rule.onNode(line("Carbs needed", "15 g") and hasText("Low in 25 min")).assertIsDisplayed()
        rule.onNode(theList).assertDoesNotExist()
        tap(line("Carbs needed", "15 g"))
        rule.onNodeWithText("Log").assertIsDisplayed()
        assertEquals(emptyList<String>(), link.sent)
    }

    /** Asserts [words] are on screen, with nothing of them cut off. */
    private fun assertWhole(words: String) {
        val node = rule.onNodeWithText(words, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
        val layout = mutableListOf<TextLayoutResult>().also { node.config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()
        val last = layout.lineCount - 1
        val whole = !layout.isLineEllipsized(last) && layout.getLineEnd(last) == layout.layoutInput.text.length &&
            (0..last).all { layout.getLineRight(it) - layout.getLineLeft(it) <= layout.size.width + 1 } && layout.getLineBottom(last) <= layout.size.height + 1
        assertTrue("$words cut short: ${layout.size}, ${layout.getLineRight(last) - layout.getLineLeft(last)} x ${layout.getLineBottom(last)}", whole)
        assertEquals("$words clipped", node.size.height.toFloat(), node.boundsInRoot.height, 0.5f)
    }

    /** At the phone's larger text size the line's name gives way, never its figure or how it stands; and what stands in full, and its button, is whole. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun largeTextNeverCutsAFigureOrAButton() {
        val link = open(inRange().copy(carbsNeeded = carbsNeeded(), preBolus = pending()), fontScale = 1.3f)
        for (words in listOf("15 g", "Low in 25 min", "Log", "3.08 U", "Sent 15 min ago")) assertWhole(words)
        rule.onNodeWithText("Log").assertHeightIsAtLeast(48.dp)
        tap(line("Pre-bolus", "3.08 U"))
        for (words in listOf("15 g", "Low in 25 min", "3.08 U", "Sent 15 min ago")) assertWhole(words)
        link.state = inRange().copy(carbsNeeded = carbsNeeded(120), bolus = delivering.copy(hundredths = 2_500))
        rule.waitForIdle()
        for (words in listOf("120 g", "Low in 25 min", "Log", "25.00 U", "Delivering", "Cancel bolus", "Log carbs")) assertWhole(words)
        link.state = inRange().copy(suggestion = suggested())
        rule.waitForIdle()
        for (words in listOf("0.30 U", "of 0.90 U", "needed", "Deliver")) assertWhole(words)
        rule.onNodeWithText("Deliver").assertHeightIsAtLeast(48.dp)
    }

    /** His swap stands over the next reading's Carbs needed, and ends when another thing comes or one goes. */
    @Test
    fun aSwapEndsWhenSomethingComesOrGoes() {
        val link = open(inRange().copy(preBolus = pending(), bolus = delivering))
        tap("Delivering")
        assertTrue(top("Delivering") < top(line("Pre-bolus", "3.08 U")))
        link.state = link.state.copy(carbsNeeded = carbsNeeded())
        rule.waitForIdle()
        rule.onNodeWithText("Log").assertIsDisplayed()
        link.state = link.state.copy(carbsNeeded = null)
        rule.waitForIdle()
        assertTrue("by urgency again", top("Pre-bolus") < top("Delivering"))

        link.state = inRange().copy(carbsNeeded = carbsNeeded(), preBolus = pending())
        rule.waitForIdle()
        tap(line("Pre-bolus", "3.08 U"))
        link.state = link.state.copy(carbsNeeded = carbsNeeded(20).copy(id = "n2"))
        rule.waitForIdle()
        assertTrue(top("Pre-bolus") < top(line("Carbs needed", "20 g")))
    }

    /** Undo can bring a pre-bolus back after Carbs needed came: it never hides it. */
    @Test
    fun aPreBolusNeverHidesCarbsNeeded() {
        val link = open(inRange().copy(carbsNeeded = carbsNeeded(), preBolus = pending()))
        assertTrue(top("Carbs needed") < top(line("Pre-bolus", "3.08 U")))
        tap(line("Pre-bolus", "3.08 U"))
        rule.onNodeWithContentDescription("End pre-bolus").performClick()
        rule.waitForIdle()
        assertEquals(listOf("end p1"), link.sent)
        rule.onNodeWithText("Carbs needed").assertIsDisplayed()
    }

    /** Both of these are his to see and tap for as long as "Pre-bolus ended" stands. */
    @Test
    fun theEndedBarNeverCoversCarbsNeeded() {
        open(inRange().copy(carbsNeeded = carbsNeeded(), preBolus = pending()))
        tap(line("Pre-bolus", "3.08 U"))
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

    // --- The list, with three or more ---

    /** Named for a screen reader only: no title shows. */
    private val theList = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Actions")
    private val inTheList = hasAnyAncestor(theList)
    private fun listed(words: String) = rule.onNode(hasText(words) and inTheList)

    @Test
    fun threeThingsCountTheRestAndOpenTheListInOrder() {
        val link = open(three())
        rule.onNodeWithText("Log").assertIsDisplayed()
        rule.onNode(line("Pre-bolus", "3.08 U") and hasText("2 more")).assertHeightIsAtLeast(48.dp)
        rule.onNodeWithText("Cancel bolus").assertIsEnabled()
        tap("2 more")
        rule.onNode(theList).assertIsDisplayed()
        rule.onNodeWithText("Actions").assertDoesNotExist()
        val tops = listOf("Carbs needed", "Sent 15 min ago", "Delivering").map { listed(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
        assertEquals("opening it sends nothing", emptyList<String>(), link.sent)
        // The dimmed screen above it.
        rule.onRoot().performTouchInput { click(Offset(centerX, 40f)) }
        rule.waitForIdle()
        rule.onNode(theList).assertDoesNotExist()
        assertEquals("nor does closing it", emptyList<String>(), link.sent)
    }

    @Test
    fun aSwipeDownClosesTheList() {
        val link = open(three())
        tap("2 more")
        rule.onNode(theList).performTouchInput { swipeDown(startY = 10f, endY = 610f) }
        rule.waitForIdle()
        rule.onNode(theList).assertDoesNotExist()
        assertEquals(emptyList<String>(), link.sent)
    }

    /** Each acts on its own thing; one that goes leaves the list, one that comes joins it in order, and with one left it closes. */
    @Test
    fun theListsButtonsActOnTheirOwnAndItClosesWithOneLeft() {
        val link = open(three())
        tap("2 more")
        stood()
        rule.onNode(hasContentDescription("Dismiss") and inTheList).performClick()
        rule.waitForIdle()
        assertEquals(listOf("dismiss carbs n1"), link.sent)
        listed("Carbs needed").assertDoesNotExist()
        listed("Delivering").assertIsDisplayed()
        link.state = link.state.copy(carbsNeeded = carbsNeeded(20))
        rule.waitForIdle()
        assertTrue(listed("20 g").fetchSemanticsNode().boundsInRoot.top < listed("Sent 15 min ago").fetchSemanticsNode().boundsInRoot.top)
        rule.onNode(hasContentDescription("End pre-bolus") and inTheList).performClick()
        rule.waitForIdle()
        assertEquals(listOf("dismiss carbs n1", "end p1"), link.sent)
        listed("Undo").assertIsDisplayed()
        link.state = link.state.copy(carbsNeeded = null)
        rule.waitForIdle()
        rule.onNode(theList).assertDoesNotExist()
        rule.onNodeWithText("Delivering").assertIsDisplayed()
    }

    /** One tap with the list open, as below: the list covers that one. */
    @Test
    fun cancelInTheListCancelsTheBolusOnce() {
        val link = open(three())
        tap("2 more")
        tap(hasText("Cancel bolus") and inTheList)
        assertEquals(listOf("cancel b7"), link.sent)
        rule.onNode(theList).assertDoesNotExist()
    }

    /** Only while there is one to cancel; dark while that is under way. */
    @Test
    fun cancelInTheListStandsAsBelow() {
        val link = open(three())
        tap("2 more")
        val cancel = rule.onNode(hasText("Cancel bolus") and inTheList)
        cancel.assertIsEnabled().assertHeightIsAtLeast(48.dp)
        link.state = link.state.copy(bolus = delivering.copy(outcome = Outcome.CANCELING))
        rule.waitForIdle()
        cancel.assertIsNotEnabled()
        for (outcome in listOf(Outcome.SENDING, Outcome.NO_ANSWER)) {
            link.state = link.state.copy(bolus = delivering.copy(outcome = outcome, running = false))
            rule.waitForIdle()
            cancel.assertDoesNotExist()
        }
        assertEquals(emptyList<String>(), link.sent)
    }

    @Test
    fun logInTheListOpensLogCarbsWithItsGrams() {
        val link = open(three())
        tap("2 more")
        listed("Log").performClick()
        rule.waitForIdle()
        field("Carbs").assert(hasText("15", substring = true))
        assertEquals(emptyList<String>(), link.sent)
    }

    @Test
    fun lowInOnTheListOpensTheForecast() {
        open(three())
        tap("2 more")
        listed("Low in 25 min").performClick()
        rule.waitForIdle()
        rule.onNode(theList).assertDoesNotExist()
        rule.onNodeWithText("Log carbs").assertDoesNotExist()
    }

    // --- An extended bolus's later part (#324) ---

    /** Once the card has stood long enough for a tap to be his. */
    private fun tapStop() {
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Stop").performClick()
        rule.waitForIdle()
    }

    @Test
    fun stopEndsAnExtendedBolusAndSaysWhatWentIn() {
        val link = open(inRange().copy(extended = toCome()))
        rule.onNodeWithText("Extended bolus").assertIsDisplayed()
        rule.onNodeWithText("1.20 U").assertIsDisplayed()
        rule.onNodeWithText("to come, until 4:40 PM").assertIsDisplayed()
        button("Bolus").assertIsEnabled()
        link.answer = { _, id -> Answer(id, Outcome.CANCELED, deliveredMilliunits = 3_300) }
        tapStop()
        assertEquals(listOf("stop 77"), link.sent)
        rule.onNodeWithText("Bolus stopped").assertIsDisplayed()
        rule.onNodeWithText("3.30 U of 4.50 U delivered").assertIsDisplayed()
        rule.onNodeWithText("Extended bolus").assertDoesNotExist()
    }

    /** Try again is the stop again, never a cancel of the last bolus he sent. */
    @Test
    fun aStopWithNoAnswerIsTriedAgain() {
        val link = open(inRange().copy(extended = toCome()))
        link.answer = { _, id -> Answer(id, Outcome.CANCEL_NO_ANSWER) }
        tapStop()
        rule.onNodeWithText("Bolus may still be running").assertIsDisplayed()
        rule.onNodeWithText("Try again").performClick()
        rule.waitForIdle()
        assertEquals(listOf("stop 77", "stop 77"), link.sent)
    }

    @Test
    fun withThePumpNotConnectedAnExtendedBolusHasNoStop() {
        open(inRange().copy(extended = toCome()), LockedNow.notConnectedPump)
        rule.onNodeWithText("to come, until 4:40 PM").assertExists()
        rule.onNodeWithText("Stop").assertDoesNotExist()
    }
}

private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.assertCountEquals(n: Int) {
    assertEquals(n, fetchSemanticsNodes().size)
}
