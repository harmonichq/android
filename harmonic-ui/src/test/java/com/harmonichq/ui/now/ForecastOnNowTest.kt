package com.harmonichq.ui.now

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.CurrentBolus
import com.harmonichq.bolus.Outcome
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.settings.FakeSuggestions
import com.harmonichq.ui.settings.SuggestionSettings
import com.harmonichq.ui.shell.HarmonicApp
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalTime

/** Lowest, the Forecast page and the forecast's line on Now (#166, #177, #238), against docs/design/now.md and oref0-on-now.md. Every value is made up but the three [RealCycle]s'. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class ForecastOnNowTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var link: FakeNow
    private lateinit var pump: FakePump
    private val suggestions = FakeSuggestions()

    private fun open(state: NowState = inRange(), pumpStatus: PumpStatus = connected()) {
        link = FakeNow(state)
        pump = FakePump(pumpStatus)
        rule.setContent { HarmonicApp(pump = pump, now = link, suggestions = suggestions) }
    }

    /** Now shows [s]; the clock moves by hand, so a turning ring never holds the test. */
    private fun show(s: NowState, ms: Long = 1_000) {
        link.state = s
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
    }

    private fun shown(text: String) = rule.onNodeWithText(text).assertIsDisplayed()
    private fun none(text: String) = assertEquals("\"$text\"", 0, rule.onAllNodesWithText(text).fetchSemanticsNodes().size)
    private fun openPage() { rule.onNode(opensForecast).performClick(); rule.waitForIdle() }

    /** With the forecast on the chart and off it, and at 12 and 24 hours: Lowest is there, and opens the page. */
    @Test
    fun lowestOpensThePageWhereverItStands() {
        open()
        for (onChart in listOf(false, true)) for (h in listOf(3, 6, 12, 24)) {
            show(inRange().copy(forecastOnChart = onChart))
            rule.onNodeWithText("${h}h").performClick()
            if (onChart && h <= 6) shown("Lowest 104") else { shown("Lowest"); shown("104") }
            rule.onNode(opensForecast).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            openPage()
            shown("Lowest in the next 2 h")
            rule.onNodeWithContentDescription("Back").performClick()
            rule.waitForIdle()
        }
    }

    @Test
    fun thePageGivesTheAnswerAndWhatItUsed() {
        open()
        openPage()
        shown("2:27 PM, 3 min ago"); shown("No bolus"); shown("Nothing needed"); shown("Lowest in the next 2 h"); shown("0.00 U")
        shown("Used"); shown("142 mg/dL"); shown("Lowest forecast"); shown("100 mg/dL"); shown("1 U per 40"); shown("Bolus insulin acting"); shown("0.70 U")
        shown("Carbs on board"); shown("12 g"); none("From oref0")
        assertEquals("Lowest, above and under Used", 2, rule.onAllNodesWithText("104 mg/dL").fetchSemanticsNodes().size)
        none("Notification")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        none("No bolus"); shown("Lowest")
    }

    private val dismissedDose = inRange().copy(forecast = suggesting(), currentSuggestion = suggested())
    private val dismissedCarbs = inRange().copy(forecast = needingCarbs(), currentCarbs = carbsNeeded())
    private fun settle() { rule.mainClock.advanceTimeBy(600); rule.waitForIdle() }

    /** Connor, 2026-12-25: dismissed, it is off Now, and the page still offers Deliver (#366). */
    @Test
    fun aDismissedSuggestionLeavesNoCard() {
        open(inRange().copy(forecast = suggesting(), suggestion = suggested()))
        shown("Suggested bolus"); shown("Deliver"); shown("164")
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithContentDescription("Dismiss").performClick()
        rule.waitForIdle()
        shown("164")
        none("Deliver"); none("Suggested bolus"); none("0.30 U")
        openPage()
        shown("Suggested 0.30 U"); shown("Deliver")
        link.hold = CompletableDeferred()
        settle()
        link.sent.clear()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        shown("Sending")
        assertEquals(listOf("bolus 30 0 b1"), link.sent)
        link.hold!!.complete(Unit)
        rule.waitForIdle()
        shown("Sent to pump"); shown("Bolus running"); none("Deliver")
    }

    /** A finger on its way to what was there before does not send what came. */
    @Test
    fun deliverOnThePageTakesNoTapUntilTheAmountHasStood() {
        open(dismissedDose)
        openPage()
        settle()
        rule.mainClock.autoAdvance = false
        show(dismissedDose.copy(forecast = suggesting().copy(suggested = 40), currentSuggestion = suggested(40).copy(id = "s2")))
        rule.mainClock.advanceTimeBy(600)
        show(dismissedDose.copy(forecast = suggesting().copy(suggested = 50), currentSuggestion = suggested(50).copy(id = "s3")), 200)
        shown("Suggested 0.50 U")
        rule.onNodeWithText("Deliver").performClick()
        assertEquals(emptyList<String>(), link.sent)
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Deliver").performClick()
        rule.mainClock.advanceTimeBy(100)
        assertEquals(listOf("bolus 50 0 b1"), link.sent)
    }

    /** Not sent, and Try again: the same request, which still takes the dismissed one. */
    @Test
    fun aDismissedOneNotSentIsThereToTryAgain() {
        open(dismissedDose)
        link.answer = { _, id -> Answer(id, Outcome.NOT_SENT) }
        openPage()
        settle()
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        shown("Not sent")
        rule.onNodeWithText("Try again").performClick()
        rule.waitForIdle()
        assertEquals(listOf("bolus 30 0 b1", "bolus 30 0 b2"), link.sent)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        shown("Suggested 0.30 U"); shown("Deliver")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        none("Suggested bolus"); none("Deliver")
    }

    /** A new reading as he taps: nothing is sent, and the page has the new amount. */
    @Test
    fun aReplacedOneIsNotSentFromThePage() {
        open(dismissedDose)
        openPage()
        settle()
        link.changedTo = suggested(40).copy(id = "s2")
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(emptyList<String>(), link.sent)
        none("Sending"); none("Sent to pump")
        // What the page states and what a tap would take differ until the answer is there too.
        shown("Suggested 0.30 U"); none("Deliver")
        show(dismissedDose.copy(forecast = suggesting().copy(suggested = 40), currentSuggestion = suggested(40).copy(id = "s2")))
        shown("Suggested 0.40 U"); shown("Deliver")
    }

    /** Dark where Bolus is, and not there at all while the page states no amount he can act on. */
    @Test
    fun thePageOffersNoMoreThanNowWould() {
        open(dismissedDose.copy(bolusAllowed = false))
        openPage()
        settle()
        rule.onNodeWithText("Deliver").assertIsNotEnabled()
        for ((what, state) in listOf(
            "switched off" to inRange().copy(forecast = suggesting()),
            "old" to dismissedDose.copy(readings = day(142, lastAgoMin = 11)),
            "a bolus runs" to dismissedDose.copy(bolus = running),
            "no answer to a bolus" to dismissedDose.copy(bolus = running.copy(outcome = Outcome.NO_ANSWER, running = false)),
            "carbs switched off, or logged" to inRange().copy(forecast = needingCarbs()),
            "carbs asked for first" to dismissedDose.copy(forecast = needingCarbs().copy(suggested = 30)),
        )) {
            show(state)
            rule.onNodeWithText("Forecast").assertIsDisplayed()
            assertEquals(what, 0, rule.onAllNodesWithText("Deliver").fetchSemanticsNodes().size + rule.onAllNodesWithText("Log").fetchSemanticsNodes().size)
        }
        show(dismissedDose)
        shown("Deliver")
        pump.status = connected().copy(connected = false)
        rule.waitForIdle()
        shown("Pump not connected"); none("Deliver")
        assertEquals(emptyList<String>(), link.sent)
    }

    @Test
    fun dismissedCarbsLeaveNoCard() {
        open(inRange().copy(forecast = needingCarbs(), carbsNeeded = carbsNeeded()))
        shown("Carbs needed"); shown("Log")
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithContentDescription("Dismiss").performClick()
        rule.waitForIdle()
        shown("58")
        none("Log"); none("Carbs needed"); none("15 g")
        openPage()
        shown("Carbs needed 15 g")
        link.answer = { _, id -> Answer(id, Outcome.LOGGED) }
        link.sent.clear()
        rule.onNodeWithText("Log").performClick()
        rule.waitForIdle()
        shown("Log carbs")
        assertEquals("nothing until Log there", emptyList<String>(), link.sent)
        rule.onAllNodesWithText("Log").onLast().performClick()
        rule.waitForIdle()
        assertEquals(listOf("log 15 c1"), link.sent)
        shown("Carbs needed 15 g"); none("Log")
    }

    /** With no Lowest to show, one word says why, with its own way to the page. */
    @Test
    fun oneWordStandsWhereThereIsNoLowest() {
        open()
        for (onChart in listOf(false, true)) {
            for ((state, word) in listOf(
                inRange().copy(readings = day(142, lastAgoMin = 14)) to "Paused",
                inRange().copy(readings = day(142, lastAgoMin = 34)) to "No reading",
                inRange().copy(bolus = running) to "Paused",
                inRange().copy(bolus = running.copy(outcome = Outcome.NO_ANSWER, running = false)) to "Paused",
                inRange().copy(forecast = ForecastNow.NoAnswer(NOW_MS, NOW_MS, "made up")) to "No answer",
            )) {
                show(state.copy(forecastOnChart = onChart))
                rule.onNode(opensForecast and hasText("Forecast") and hasText(word)).assertIsDisplayed()
                none("Lowest"); none("Lowest 104")
                turning.assertDoesNotExist()
            }
        }
        show(inRange())
        pump.status = connected().copy(connected = false)
        rule.waitForIdle()
        rule.onNode(opensForecast and hasText("No answer")).assertIsDisplayed()
        none("104")
        openPage()
        shown("Pump not connected")
    }

    /** The ring is only for a first answer being worked out; an answer with no lowest has nothing to say there. */
    @Test
    fun theRingTurnsOnlyForAFirstAnswer() {
        rule.mainClock.autoAdvance = false
        open(inRange().copy(forecast = ForecastNow.Working))
        rule.mainClock.advanceTimeBy(500)
        turning.assertIsDisplayed()
        show(inRange().copy(forecast = noBolus().copy(lowest = null, lowestInMinutes = null, line = null)))
        turning.assertDoesNotExist()
        rule.onNode(opensForecast).assertDoesNotExist()
        show(inRange().copy(forecast = ForecastNow.Working, preBolus = pending()))
        rule.mainClock.advanceTimeBy(500)
        turning.assertIsDisplayed()
    }

    private val turning get() = rule.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate) and hasAnyAncestor(opensForecast))

    @Test
    fun neededOpensThePage() {
        open(inRange().copy(forecast = suggesting(), suggestion = suggested()))
        rule.onNodeWithText("needed").performClick()
        rule.waitForIdle()
        shown("Suggested 0.30 U"); shown("Heading above target"); shown("0.90 U")
        shown("Deliver")
        assertEquals(emptyList<String>(), link.sent)
    }

    /** #378: the figures add up on the page, and Now's card has no new words. */
    @Test
    fun thePageSaysWhatOfTheBolusIsMissedBasal() {
        val offer = suggesting().copy(suggested = 40, stillNeeded = 114, missedBasal = 64)
        open(inRange().copy(forecast = offer, suggestion = suggested(40).copy(stillNeeded = 114), currentSuggestion = suggested(40).copy(stillNeeded = 114)))
        none("Missed basal")
        rule.onNodeWithText("needed").performClick()
        rule.waitForIdle()
        shown("Suggested 0.40 U"); shown("1.14 U"); shown("0.64 U")
        assertEquals("the reason and the row", 2, rule.onAllNodesWithText("Missed basal").fetchSemanticsNodes().size)
        none("Heading above target")
        show(inRange().copy(forecast = suggesting()))
        none("Missed basal"); shown("Heading above target")
    }

    /** #324: only while an extended bolus runs. */
    @Test
    fun thePageSaysWhatAnExtendedBolusIsStillToGive() {
        open(inRange().copy(forecast = suggesting().copy(extendedToCome = 115), suggestion = suggested()))
        none("Extended bolus to come")
        rule.onNodeWithText("needed").performClick()
        rule.waitForIdle()
        shown("Extended bolus to come"); shown("1.15 U")
        show(inRange().copy(forecast = suggesting()))
        none("Extended bolus to come")
    }

    @Test
    fun carbsNeededsPageGivesLowIn() {
        open(inRange().copy(forecast = needingCarbs(), carbsNeeded = carbsNeeded()))
        rule.onNodeWithText("Low in 25 min").performClick()
        rule.waitForIdle()
        shown("Carbs needed 15 g"); shown("Heading low"); shown("Lowest in the next 2 h"); shown("25 min"); none("Heading to")
        none("Still needed"); shown("Log")
    }

    private val running = CurrentBolus("b1", 450, 45, Outcome.SENT, running = true)

    /** Each thing that stops the forecast names itself on the page, with nothing after it. */
    @Test
    fun whatPausesItIsNamedOnThePage() {
        open()
        openPage()
        for ((state, cause) in listOf(
            inRange().copy(readings = day(142, lastAgoMin = 14)) to "Old reading",
            inRange().copy(readings = day(142, lastAgoMin = 52)) to "No reading",
            inRange().copy(readings = emptyList()) to "No reading",
            inRange().copy(bolus = running) to "Bolus running",
            inRange().copy(bolus = running.copy(outcome = Outcome.SENDING, running = false)) to "Bolus running",
            inRange().copy(bolus = running.copy(outcome = Outcome.NO_ANSWER, running = false)) to "Bolus not answered",
            inRange().copy(forecast = ForecastNow.Paused(ForecastNow.Cause.BolusRunning)) to "Bolus running",
        )) {
            show(state)
            shown("Paused"); shown(cause)
            none("Lowest in the next 2 h"); none("Used")
        }
        show(inRange())
        pump.status = connected().copy(connected = false)
        rule.waitForIdle()
        shown("Paused"); shown("Pump not connected"); none("Used")
    }

    @Test
    fun noAnswerGivesWhy() {
        open(inRange().copy(forecast = ForecastNow.NoAnswer(NOW_MS, NOW_MS, "Could not read the pump's history")))
        openPage()
        shown("No answer"); shown("Could not read the pump's history"); shown("2:30 PM, 0 min ago")
        none("Used")
    }

    /** Nothing needed from a reading it could not use, or with carbs not worked out, is No answer (#251), and no figure says otherwise. */
    @Test
    fun nothingNeededIsNeverAGuess() {
        open(inRange().copy(forecast = noBolus().copy(checked = false)))
        openPage()
        // Also where another reason would stand before it.
        for (answer in listOf(noBolus(), noBolus().copy(maxOnBoardReached = true), noBolus().copy(bolusJustGiven = true), noBolus().copy(lowest = 85))) {
            show(inRange().copy(forecast = answer.copy(checked = false)))
            shown("No answer"); shown("2:27 PM, 3 min ago")
            for (w in listOf("Nothing needed", "Max on board reached", "Bolus just given", "Heading below target", "No bolus", "Still needed", "Used")) none(w)
        }
        show(inRange().copy(forecast = suggesting().copy(checked = false)))
        shown("Suggested 0.30 U"); none("No answer")
        show(inRange())
        shown("No bolus"); shown("Nothing needed"); none("No answer")
    }

    /** The lock's short reasons, the first that fits: each case also fits those after it. */
    @Test
    fun theShortReasonIsTheFirstThatFits() {
        val words = listOf("Heading low", "Heading below target", "Heading above target", "Exercise on", "Max on board reached", "Bolus just given", "Nothing needed")
        val all = noBolus().copy(carbsNeeded = 15, lowest = 99, suggested = 5, exercise = true, maxOnBoardReached = true, bolusJustGiven = true, stillNeeded = 0)
        open()
        openPage()
        for ((answer, reason) in listOf(
            all to words[0],
            all.copy(carbsNeeded = 0) to words[1],
            // A jump in the readings: a forecast under target is said before anything else.
            noBolus().copy(lowest = 85, target = 100, stillNeeded = 0) to words[1],
            all.copy(carbsNeeded = 0, lowest = 100) to words[2],
            all.copy(carbsNeeded = 0, lowest = 100, suggested = 0) to words[3],
            all.copy(carbsNeeded = 0, lowest = 100, suggested = 0, exercise = false) to words[4],
            all.copy(carbsNeeded = 0, lowest = 100, suggested = 0, exercise = false, maxOnBoardReached = false) to words[5],
            noBolus() to words[6],
            noBolus().copy(stillNeeded = 4) to null,
            noBolus().copy(lowest = null, stillNeeded = null) to null,
        )) {
            show(inRange().copy(forecast = answer))
            for (w in words) if (w == reason) shown(w) else none(w)
        }
    }

    /** With no forecast yet, its figures are blank and Carbs needed still stands. */
    @Test
    fun missingFiguresAreLeftBlank() {
        open(inRange().copy(carbsNeeded = carbsNeeded(), forecast = needingCarbs().copy(lowest = null, lowestInMinutes = null, stillNeeded = null, bolusInsulinActing = null, line = null), forecastOnChart = true))
        shown("15 g"); none("Lowest")
        rule.onNodeWithContentDescription("Glucose, 3 hours").assertIsDisplayed()
        rule.onNodeWithText("Low in 25 min").performClick()
        rule.waitForIdle()
        shown("Heading low"); shown("Lowest forecast"); shown("Bolus insulin acting"); none("0.70 U")
    }

    /** Whatever is asked for: the answer has a time only while that is muted (#377). */
    @Test
    fun whenMutedThePageSaysUntilWhen() {
        val nine = LocalTime.of(9, 0)
        open(inRange().copy(forecast = suggesting().copy(mutedUntil = nine), currentSuggestion = suggested()))
        openPage()
        shown("Notification"); shown("Muted until 9:00 AM")
        show(inRange().copy(forecast = needingCarbs().copy(mutedUntil = nine)))
        shown("Heading low"); shown("Muted until 9:00 AM")
        show(inRange().copy(forecast = suggesting(), currentSuggestion = suggested()))
        shown("Heading above target"); none("Notification")
    }

    /** The rule works from 40 when Dexcom says LOW; the page says it as Now does. */
    @Test
    fun aLowReadingIsUnder40OnThePage() {
        val low = GlucoseReading(NOW_MS - 3 * 60_000L, null, null, Bound.BELOW)
        open(inRange().copy(readings = day(62).dropLast(1) + low, forecast = noBolus().copy(bloodSugar = 40, lowest = 50)))
        openPage()
        shown("Heading below target"); shown("<40 mg/dL"); none("40 mg/dL")
    }

    /** The page and the chart give one Lowest, "<40" under 40 (#214). */
    @Test
    fun everyLowestAgreesWithTheCharts() {
        for ((lowest, words) in listOf(63 to "63", 40 to "40", 39 to "<40")) {
            val asks = inRange().copy(forecast = needingCarbs().copy(lowest = lowest), forecastOnChart = true, carbsNeeded = carbsNeeded().copy(lowest = lowest))
            fun chart() = rule.onNodeWithContentDescription("Glucose, 3 hours, Pump's forecast and Harmonic's forecast, Lowest $words").assertIsDisplayed()
            if (lowest == 63) open(asks) else show(asks)
            shown("Low in 25 min"); shown("Lowest $words"); chart()
            show(asks.copy(forecastOnChart = false))
            shown("Low in 25 min"); shown(words)
            openPage()
            rule.onAllNodesWithText("$words mg/dL").assertCountEquals(2)
            rule.onNodeWithContentDescription("Back").performClick()
            rule.waitForIdle()
        }
    }

    /** Ten minutes after the reading it used, an answer is off Now and off its page, with its forecast. */
    @Test
    fun anAnswerNeverStandsOnAnOldReading() {
        rule.mainClock.autoAdvance = false
        val ten = 10 * 60_000L
        val answer = noBolus().copy(readingMs = NOW_MS - ten)
        open(inRange().copy(forecast = answer, forecastOnChart = true))
        rule.mainClock.advanceTimeBy(500)
        shown("Lowest 104")
        rule.onNodeWithContentDescription("Glucose, 3 hours, Pump's forecast and Harmonic's forecast, Lowest 104").assertIsDisplayed()
        show(link.state.copy(nowMs = NOW_MS + 1))
        none("Lowest 104"); none("104")
        rule.onNodeWithContentDescription("Glucose, 3 hours").assertIsDisplayed()
        show(link.state.copy(nowMs = NOW_MS))
        rule.onNode(opensForecast).performClick()
        rule.mainClock.advanceTimeBy(1_000)
        shown("Used")
        show(link.state.copy(nowMs = NOW_MS + 1))
        none("Used"); none("Nothing needed")
    }

    /** Nor does a card: with an old reading or no pump, its Deliver and its amount are gone. */
    @Test
    fun noCardStandsOnAnOldReadingOrWithoutThePump() {
        val live = inRange().copy(forecast = suggesting(), suggestion = suggested())
        open(live)
        shown("Deliver")
        show(live.copy(readings = day(142, lastAgoMin = 11)))
        shown("Paused"); none("Deliver"); none("0.30 U")
        show(live.copy(readings = day(142, lastAgoMin = 11), carbsNeeded = carbsNeeded()))
        shown("Paused"); none("Log")
        show(live.copy(bolus = running))
        shown("Delivering"); none("Deliver"); none("0.30 U")
        show(live)
        pump.status = connected().copy(connected = false)
        rule.waitForIdle()
        shown("No answer"); none("Deliver"); none("0.30 U")
    }

    /** A bolus starting leaves Carbs needed, as before #166. */
    @Test
    fun aBolusRunningLeavesCarbsNeeded() {
        open(inRange().copy(forecast = needingCarbs(), carbsNeeded = carbsNeeded(), bolus = running))
        shown("Carbs needed"); shown("Log")
    }

    /** #399: the suggestion in full with the pre-bolus's line under it, which a tap swaps, and the forecast there as ever. */
    @Test
    fun aSuggestionStandsOverAPendingPreBolus() {
        val at80 = suggesting().copy(target = 80)
        open(inRange().copy(forecast = at80, suggestion = suggested(), preBolus = pending()))
        shown("Finish"); shown("Deliver"); shown("164"); none("Paused")
        val line = hasText("Pre-bolus ·") and hasClickAction()
        rule.onNode(line).performClick()
        rule.waitForIdle()
        none("Deliver")
        rule.onNodeWithContentDescription("End pre-bolus").assertIsDisplayed()
        rule.onNode(hasText("Suggested bolus ·") and hasClickAction()).performClick()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Deliver").performClick()
        rule.waitForIdle()
        assertEquals(listOf("bolus 30 0 b1"), link.sent)
    }

    @Test
    fun thePageHasThePreBolusTarget() {
        open(dismissedDose.copy(forecast = suggesting().copy(target = 80), preBolus = pending()))
        openPage()
        rule.onNodeWithText("80 mg/dL").assertExists(); shown("Deliver")
    }

    /** Neither can dose: in every state, a tap on Lowest or its word, and the whole page behind it, send nothing. */
    @Test
    fun lowestAndThePageSendNothing() {
        rule.mainClock.autoAdvance = false
        open()
        rule.mainClock.advanceTimeBy(500)
        for (o in listOf(noBolus(), suggesting(), needingCarbs(), ForecastNow.Working, ForecastNow.Paused(ForecastNow.Cause.BolusRunning), ForecastNow.NoAnswer(NOW_MS, NOW_MS, "made up"))) {
            show(inRange().copy(forecast = o))
            none("Deliver")
            rule.onNode(opensForecast).performClick()
            rule.mainClock.advanceTimeBy(1_000)
            none("Deliver"); none("Bolus"); none("Log")
            rule.onNodeWithContentDescription("Back").performClick()
            rule.mainClock.advanceTimeBy(1_000)
        }
        assertEquals(emptyList<String>(), link.sent)
    }

    /** The 3 and 6 hour charts draw it when it is on and an answer stands; 12h and 24h never do. */
    @Test
    fun theForecastIsDrawnOnlyOn3hAnd6hWithTheSwitchOn() {
        open()
        rule.onNodeWithContentDescription("Glucose, 3 hours").assertIsDisplayed()
        show(inRange().copy(forecastOnChart = true))
        for ((h, says) in listOf(3 to ", Pump's forecast and Harmonic's forecast, Lowest 104", 6 to ", Pump's forecast and Harmonic's forecast, Lowest 104", 12 to "", 24 to "")) {
            rule.onNodeWithText("${h}h").performClick()
            rule.onNodeWithContentDescription("Glucose, $h hours$says").assertIsDisplayed()
        }
        rule.onNodeWithText("3h").performClick()
        show(inRange().copy(forecastOnChart = true, forecast = noBolus().copy(line = null)))
        rule.onNodeWithContentDescription("Glucose, 3 hours").assertIsDisplayed()
        show(inRange().copy(forecastOnChart = true, bolus = running))
        rule.onNodeWithContentDescription("Glucose, 3 hours").assertIsDisplayed()
    }

    /** The pump's part shows as soon as the line does, and stays when a newer reading comes in before the next answer (#209). */
    @Test
    fun thePumpsPartIsDrawnWheneverTheLineIs() {
        val both = dip.now()
        open(both)
        shown("Lowest 132")
        rule.onNodeWithContentDescription("Glucose, 3 hours, Pump's forecast and Harmonic's forecast, Lowest 132").assertIsDisplayed()
        show(both.copy(readings = both.readings + GlucoseReading(NOW_MS - 60_000L, 111, Trend.FLAT)))
        rule.onNodeWithContentDescription("Glucose, 3 hours, Pump's forecast and Harmonic's forecast, Lowest 132").assertIsDisplayed()
    }

    /** Lowest is marked wherever the forecast has it (#205). */
    @Test
    fun theChartMarksLowestWhereTheForecastHasIt() {
        open(climb.now())
        shown("Lowest 108")
        rule.onNodeWithContentDescription("Glucose, 3 hours, Pump's forecast and Harmonic's forecast, Lowest 108").assertIsDisplayed()
        show(inRange().copy(forecastOnChart = true, forecast = noBolus().copy(lowest = 39, line = curve(142, 39))))
        rule.onNodeWithContentDescription("Glucose, 3 hours, Pump's forecast and Harmonic's forecast, Lowest <40").assertIsDisplayed()
        shown("Lowest <40")
        rule.onNodeWithText("12h").performClick()
        rule.onNodeWithContentDescription("Glucose, 12 hours").assertIsDisplayed()
        shown("<40")
    }

    private fun built(act: () -> Unit): Long {
        fun builds() = Recomposer.runningRecomposers.value.sumOf { it.changeCount }
        rule.waitForIdle()
        val before = builds()
        act()
        rule.waitForIdle()
        return builds() - before
    }

    /** The app hands Now the same answer each second: neither Now nor the page is built again for it (#161). */
    @Test
    fun neitherNowNorThePageIsBuiltAgainWhileOnlySecondsPass() {
        open()
        fun seconds() = built {
            for (s in 1..59) {
                val o = link.state.forecast
                link.state = link.state.copy(nowMs = NOW_MS + s * 1_000L, forecast = if (o is ForecastNow.Answer) o.copy(line = o.line?.toList()) else o)
                rule.waitForIdle()
            }
        }
        for (s in listOf(
            inRange(),
            inRange().copy(forecastOnChart = true),
            inRange().copy(forecast = suggesting(), suggestion = suggested()),
            inRange().copy(forecast = needingCarbs(), carbsNeeded = carbsNeeded()),
            inRange().copy(forecast = ForecastNow.NoAnswer(NOW_MS, NOW_MS, "made up")),
            inRange().copy(forecast = ForecastNow.Paused(ForecastNow.Cause.BolusRunning)),
        )) {
            link.state = s
            assertEquals("${s.forecast::class.simpleName}", 0L, seconds())
        }
        link.state = dismissedDose
        openPage()
        assertEquals("with a button", 0L, seconds())
        link.state = inRange()
        rule.waitForIdle()
        assertEquals(0L, seconds())
        assertTrue(built { link.state = link.state.copy(nowMs = NOW_MS + 60_000L) } > 0)
        shown("2:27 PM, 4 min ago")
    }

    @Test
    fun settingsReadsWhichAreOnAndTurnsEach() {
        open()
        fun row(vararg words: String) { for (w in words) shown(w) }
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.waitForIdle()
        row("Suggestions", "Off")
        rule.onNodeWithText("Suggestions").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Boluses").performClick()
        assertEquals(SuggestionSettings(boluses = true), suggestions.settings)
        rule.onNodeWithText("Carbs").performClick()
        rule.onNodeWithText("Forecast on chart").performClick()
        assertEquals(SuggestionSettings(boluses = true, carbs = true, forecast = true), suggestions.settings)
        row("10.00 U", "30 min of basal")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        row("Boluses and carbs")
        suggestions.turnBoluses(false)
        rule.waitForIdle()
        row("Carbs")
        suggestions.turnBoluses(true); suggestions.turnCarbs(false)
        rule.waitForIdle()
        row("Boluses")
    }

    @Test
    fun muteIsSetOnItsPage() {
        fun tap(what: String) { rule.onNodeWithText(what).performClick(); rule.waitForIdle() }
        // The page is named as its switch is.
        fun switch(name: String) = rule.onNode(hasText(name) and isToggleable())
        fun turn(name: String) { switch(name).performClick(); rule.waitForIdle() }
        fun on(name: String) = switch(name).assertIsOn()
        fun off(name: String) = switch(name).assertIsOff()
        open()
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.waitForIdle()
        tap("Suggestions")
        rule.onNode(hasText("Mute") and hasText("Off")).performClick()
        rule.waitForIdle()
        off("Mute"); for (gone in listOf("Start", "End", "Mute bolus notifications", "Mute carb notifications")) none(gone)
        turn("Mute")
        on("Mute"); on("Mute bolus notifications"); off("Mute carb notifications")
        shown("11:00 PM"); shown("7:00 AM")

        // A pick is kept, and Cancel keeps the old one.
        tap("End")
        rule.onNodeWithContentDescription("9 o'clock").performClick()
        rule.waitForIdle()
        tap("Cancel")
        shown("7:00 AM")
        tap("End")
        rule.onNodeWithContentDescription("9 o'clock").performClick()
        rule.waitForIdle()
        tap("OK")
        shown("9:00 AM"); none("OK")
        assertEquals(LocalTime.of(9, 0), suggestions.settings.muteEnd)
        // The two never match.
        tap("Start")
        rule.onNodeWithText("OK").assertIsEnabled()
        rule.onNodeWithContentDescription("9 o'clock").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("OK").assertIsEnabled()
        tap("AM")
        rule.onNodeWithText("OK").assertIsNotEnabled()
        tap("Cancel")
        assertEquals(LocalTime.of(23, 0), suggestions.settings.muteStart)

        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        rule.onNode(hasText("Mute") and hasText("11:00 PM to 9:00 AM")).performClick()
        rule.waitForIdle()
        // With nothing left to mute, Mute is off; turned on, it mutes boluses.
        turn("Mute carb notifications"); turn("Mute bolus notifications")
        on("Mute"); on("Mute carb notifications")
        turn("Mute carb notifications")
        off("Mute"); none("Start")
        turn("Mute")
        on("Mute bolus notifications"); off("Mute carb notifications")
    }
}
