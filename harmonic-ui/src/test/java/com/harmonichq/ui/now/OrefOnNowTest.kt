package com.harmonichq.ui.now

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.CurrentBolus
import com.harmonichq.bolus.Outcome
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.settings.FakeSuggestions
import com.harmonichq.ui.settings.SuggestionSettings
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** oref0's row, page and forecast on Now (#166), against docs/design/oref0-on-now.md. Every value is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class OrefOnNowTest {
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
    private fun show(s: NowState) {
        link.state = s
        rule.mainClock.advanceTimeBy(1_000)
    }

    private fun shown(text: String) = rule.onNodeWithText(text).assertIsDisplayed()
    private fun none(text: String) = assertEquals("\"$text\"", 0, rule.onAllNodesWithText(text).fetchSemanticsNodes().size)
    private fun openPage() { rule.onNodeWithText("oref0").performClick(); rule.waitForIdle() }

    @Test
    fun theRowGivesTheAnswerAndOpensThePage() {
        open()
        shown("No bolus"); shown("128 mg/dL"); shown("Carbs on board"); shown("12 g")
        openPage()
        shown("2:27 PM, 3 min ago"); shown("Nothing needed"); shown("0.00 U")
        shown("142 mg/dL"); shown("2.31 U"); shown("110 mg/dL"); shown("1 U per 10 g"); shown("1 U per 34")
        shown("oref0's own text, advice only")
        rule.onNodeWithText(noBolus().text).performScrollTo().assertIsDisplayed()
        none("Notifications")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        shown("No bolus"); shown("Carbs on board")
    }

    /** Dismissed, or its switch off: the amount stands on the row with no button. */
    @Test
    fun aDismissedSuggestionsAmountStaysOnTheRow() {
        open(inRange().copy(oref0 = suggesting(), suggestion = suggested()))
        shown("Suggested"); shown("Deliver"); none("oref0")
        rule.onNodeWithContentDescription("Dismiss").performClick()
        shown("oref0"); shown("0.30 U"); shown("172 mg/dL")
        none("Deliver"); none("Suggested")
    }

    @Test
    fun dismissedCarbsStayOnTheRow() {
        open(inRange().copy(oref0 = needingCarbs(), carbsNeeded = carbsNeeded()))
        shown("Carbs needed"); shown("Log")
        rule.onNodeWithContentDescription("Dismiss").performClick()
        shown("15 g carbs")
        none("Log"); none("Carbs needed")
    }

    @Test
    fun theCardsFiguresOpenThePage() {
        open(inRange().copy(oref0 = suggesting(), suggestion = suggested()))
        rule.onNodeWithText("Still needed").performClick()
        rule.waitForIdle()
        shown("Suggested 0.30 U"); shown("Heading above target"); shown("0.62 U")
        none("Deliver")
        assertEquals(emptyList<String>(), link.sent)
    }

    @Test
    fun carbsNeededsPageGivesLowIn() {
        open(inRange().copy(oref0 = needingCarbs(), carbsNeeded = carbsNeeded()))
        rule.onNodeWithText("Low in").performClick()
        rule.waitForIdle()
        shown("Carbs needed 15 g"); shown("Heading low"); shown("25 min")
        none("Still needed"); none("Log")
    }

    private val running = CurrentBolus("b1", 450, 45, Outcome.SENT, running = true)

    /** Each thing that stops oref0 pauses the row and names itself on the page, with nothing after it. */
    @Test
    fun whatStopsOref0IsNamedOnThePage() {
        open()
        openPage()
        for ((state, cause) in listOf(
            inRange().copy(readings = day(142, lastAgoMin = 14)) to "Old reading",
            inRange().copy(readings = day(142, lastAgoMin = 52)) to "No reading",
            inRange().copy(readings = emptyList()) to "No reading",
            inRange().copy(bolus = running) to "Bolus running",
            inRange().copy(bolus = running.copy(outcome = Outcome.SENDING, running = false)) to "Bolus running",
            inRange().copy(bolus = running.copy(outcome = Outcome.NO_ANSWER, running = false)) to "Bolus not answered",
            inRange().copy(oref0 = Oref0Now.Paused(Oref0Now.Cause.BolusRunning)) to "Bolus running",
            inRange().copy(preBolus = pending()) to "Pre-bolus",
        )) {
            show(state)
            shown("Paused"); shown(cause)
            none("Heading to"); none("Used by oref0"); none("oref0's own text, advice only")
        }
        show(inRange())
        pump.status = connected().copy(connected = false)
        rule.waitForIdle()
        shown("Paused"); shown("Pump not connected"); none("Used by oref0")
    }

    @Test
    fun noAnswerGivesWhy() {
        open(inRange().copy(oref0 = Oref0Now.NoAnswer(NOW_MS, NOW_MS, "Could not read the pump's history")))
        shown("No answer")
        openPage()
        shown("No answer"); shown("Could not read the pump's history"); shown("2:30 PM, 0 min ago")
        none("Used by oref0")
    }

    /** The lock's short reasons, the first that fits. */
    @Test
    fun theShortReasonIsTheFirstThatFits() {
        val base = noBolus().copy(headingTo = 150, stillNeeded = 40)
        val reasons = listOf("Heading low", "Heading below target", "Heading above target", "Max on board reached", "Bolus just given", "Nothing needed")
        open()
        openPage()
        for ((answer, reason) in listOf(
            needingCarbs() to "Heading low",
            base.copy(headingTo = 109, stillNeeded = 0) to "Heading below target",
            base.copy(suggested = 5, maxOnBoardReached = true) to "Heading above target",
            base.copy(maxOnBoardReached = true, bolusJustGiven = true) to "Max on board reached",
            base.copy(bolusJustGiven = true, stillNeeded = 0) to "Bolus just given",
            base.copy(stillNeeded = 0) to "Nothing needed",
            base to null,
        )) {
            show(inRange().copy(oref0 = answer))
            for (r in reasons) if (r == reason) shown(r) else none(r)
        }
    }

    @Test
    fun stillNeededIsNeverUnderZero() {
        open(inRange().copy(oref0 = noBolus().copy(headingTo = 90, stillNeeded = -59)))
        openPage()
        shown("0.00 U")
    }

    @Test
    fun inSleepThePageSaysItsNotificationsAreOff() {
        open(inRange().copy(oref0 = noBolus().copy(quiet = true)))
        openPage()
        shown("Notifications"); shown("Off for Sleep")
    }

    /** Ten minutes after the reading it used, an answer is off Now and off its page, with its forecast. */
    @Test
    fun anAnswerNeverStandsOnAnOldReading() {
        rule.mainClock.autoAdvance = false
        val ten = 10 * 60_000L
        val answer = noBolus().copy(readingMs = NOW_MS - ten)
        open(inRange().copy(oref0 = answer, forecastOnChart = true))
        rule.mainClock.advanceTimeBy(500)
        shown("No bolus")
        rule.onNodeWithContentDescription("Glucose, 3 hours, forecast").assertIsDisplayed()
        show(link.state.copy(nowMs = NOW_MS + 1))
        none("No bolus"); none("128 mg/dL")
        rule.onNodeWithContentDescription("Glucose, 3 hours").assertIsDisplayed()
        show(link.state.copy(nowMs = NOW_MS))
        rule.onNodeWithText("oref0").performClick()
        rule.mainClock.advanceTimeBy(1_000)
        shown("Used by oref0")
        show(link.state.copy(nowMs = NOW_MS + 1))
        none("Used by oref0"); none("Nothing needed")
    }

    /** Nor does a card: with an old reading or no pump, its Deliver and its amount are gone. */
    @Test
    fun noCardStandsOnAnOldReadingOrWithoutThePump() {
        val live = inRange().copy(oref0 = suggesting(), suggestion = suggested())
        open(live)
        shown("Deliver")
        show(live.copy(readings = day(142, lastAgoMin = 11)))
        shown("Paused"); none("Deliver"); none("0.30 U")
        show(live.copy(readings = day(142, lastAgoMin = 11), carbsNeeded = carbsNeeded()))
        shown("Paused"); none("Log")
        show(live.copy(bolus = running))
        shown("Paused"); none("Deliver")
        show(live)
        pump.status = connected().copy(connected = false)
        rule.waitForIdle()
        shown("Paused"); none("Deliver"); none("0.30 U")
    }

    /** A bolus starting leaves Carbs needed, as before #166. */
    @Test
    fun aBolusRunningLeavesCarbsNeeded() {
        open(inRange().copy(oref0 = needingCarbs(), carbsNeeded = carbsNeeded(), bolus = running))
        shown("Carbs needed"); shown("Log")
    }

    @Test
    fun aPendingPreBolusTakesTheRowsPlace() {
        open(inRange().copy(oref0 = suggesting(), suggestion = suggested(), preBolus = pending()))
        shown("Finish")
        none("oref0"); none("Deliver")
    }

    /** oref0 cannot dose: in every state, a tap on the row and the whole page behind it send nothing. */
    @Test
    fun theRowAndThePageSendNothing() {
        rule.mainClock.autoAdvance = false
        open()
        rule.mainClock.advanceTimeBy(500)
        for (o in listOf(noBolus(), suggesting(), needingCarbs(), Oref0Now.Working, Oref0Now.Paused(Oref0Now.Cause.BolusRunning), Oref0Now.NoAnswer(NOW_MS, NOW_MS, "made up"))) {
            show(inRange().copy(oref0 = o))
            none("Deliver")
            rule.onNodeWithText("oref0").performClick()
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
        for ((h, says) in listOf(3 to ", forecast", 6 to ", forecast", 12 to "", 24 to "")) {
            rule.onNodeWithText("${h}h").performClick()
            rule.onNodeWithContentDescription("Glucose, $h hours$says").assertIsDisplayed()
        }
        rule.onNodeWithText("3h").performClick()
        show(inRange().copy(forecastOnChart = true, oref0 = noBolus().copy(forecast = Forecast())))
        rule.onNodeWithContentDescription("Glucose, 3 hours").assertIsDisplayed()
        show(inRange().copy(forecastOnChart = true, bolus = running))
        rule.onNodeWithContentDescription("Glucose, 3 hours").assertIsDisplayed()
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
                val o = link.state.oref0
                link.state = link.state.copy(nowMs = NOW_MS + s * 1_000L, oref0 = if (o is Oref0Now.Answer) o.copy(forecast = o.forecast.copy()) else o)
                rule.waitForIdle()
            }
        }
        for (s in listOf(
            inRange(),
            inRange().copy(forecastOnChart = true),
            inRange().copy(oref0 = suggesting(), suggestion = suggested()),
            inRange().copy(oref0 = needingCarbs(), carbsNeeded = carbsNeeded()),
            inRange().copy(oref0 = Oref0Now.NoAnswer(NOW_MS, NOW_MS, "made up")),
            inRange().copy(oref0 = Oref0Now.Paused(Oref0Now.Cause.BolusRunning)),
        )) {
            link.state = s
            assertEquals("${s.oref0::class.simpleName}", 0L, seconds())
        }
        link.state = inRange()
        openPage()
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
}
