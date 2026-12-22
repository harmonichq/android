package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.CurrentBolus
import com.harmonichq.bolus.Outcome
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.ForecastNow
import com.harmonichq.ui.now.NOW_MS
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.apart
import com.harmonichq.ui.now.bend
import com.harmonichq.ui.now.carbsNeeded
import com.harmonichq.ui.now.climb
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.day
import com.harmonichq.ui.now.dip
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.now.needingCarbs
import com.harmonichq.ui.now.noBolus
import com.harmonichq.ui.now.pending
import com.harmonichq.ui.now.quiet
import com.harmonichq.ui.now.rise
import com.harmonichq.ui.now.suggested
import com.harmonichq.ui.now.suggesting
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.settings.FakeSuggestions
import com.harmonichq.ui.settings.SuggestionSettings
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The Forecast on Now (#166, #177) in every state docs/design/oref0-on-now.md locks, drawn by the app
 * itself: its row, its page, its line and Settings → Suggestions. Every value is made up but the three real cycles'.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class ForecastOnNowPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val low = inRange().copy(readings = day(96, Trend.FORTY_FIVE_DOWN), forecast = needingCarbs())
    private val dose = inRange().copy(readings = day(188), forecast = suggesting())
    private val failed = ForecastNow.NoAnswer(NOW_MS - 3 * 60_000L, NOW_MS - 3 * 60_000L, "Could not read the pump's history")
    /** The basal of the lock's pictures: 0.30 U is half an hour of it. */
    private val on = connected().copy(basal = 0.60)
    private val off = connected().copy(connected = false, onBoard = null, lastBolus = null, basal = null)

    // The row on Now.
    @Test fun now_noBolus() = picture(inRange())
    @Test fun now_working() = picture(inRange().copy(forecast = ForecastNow.Working))
    @Test fun now_paused_pumpNotConnected() = picture(inRange(), connected = false)
    @Test fun now_paused_oldReading() = picture(inRange().copy(readings = day(142, lastAgoMin = 14)))
    @Test fun now_paused_noReading() = picture(inRange().copy(readings = day(142, lastAgoMin = 52)))
    @Test fun now_paused_bolusRunning() = picture(running)
    @Test fun now_noAnswer() = picture(inRange().copy(forecast = failed))
    @Test fun now_suggested() = picture(dose.copy(suggestion = suggested()))
    /** Dismissed, or Boluses off in Settings: the amount, with no button. */
    @Test fun now_suggestedDismissed() = picture(dose)
    @Test fun now_bolusesOff() = picture(dose)
    @Test fun now_carbsNeeded() = picture(low.copy(carbsNeeded = carbsNeeded()))
    /** Dismissed, or Carbs off in Settings. */
    @Test fun now_carbsNeededDismissed() = picture(low)
    @Test fun now_carbsOff() = picture(low)
    @Test fun now_preBolusPending() = picture(inRange().copy(preBolus = pending()))

    // The forecast, with Forecast on chart on.
    @Test fun forecast_3h() = picture(inRange().copy(forecastOnChart = true))
    @Test fun forecast_6h() = picture(inRange().copy(forecastOnChart = true)) { rule.onNodeWithText("6h").performClick() }
    @Test fun forecast_12h() = picture(inRange().copy(forecastOnChart = true)) { rule.onNodeWithText("12h").performClick() }
    @Test fun forecast_24h() = picture(inRange().copy(forecastOnChart = true)) { rule.onNodeWithText("24h").performClick() }
    // The pump's own two forecasts and Lowest, on three real cycles (#205).
    @Test fun forecast_3h_quiet() = picture(quiet.now())
    @Test fun forecast_3h_dip() = picture(dip.now())
    @Test fun forecast_3h_climb() = picture(climb.now())
    @Test fun forecast_6h_climb() = picture(climb.now()) { rule.onNodeWithText("6h").performClick() }
    /** The pump's are not there yet: Harmonic's line alone. */
    @Test fun forecast_3h_climb_noPumps() = picture(climb.now(pumps = false))
    @Test fun forecast_3h_lowestUnder40() = picture(inRange().copy(readings = day(72, Trend.FORTY_FIVE_DOWN), forecast = needingCarbs().copy(bloodSugar = 72, lowest = 36, lowestInMinutes = 100, line = bend(72, 36, at = 20, 37)), forecastOnChart = true))
    /** Lowest by the pump's 30-minute dot: a line points there too. */
    @Test fun forecast_3h_lowestByPumpsDot() = picture(inRange().copy(readings = day(128, Trend.FLAT), forecast = noBolus().copy(bloodSugar = 128, lowest = 124, lowestInMinutes = 35, line = bend(128, 124, at = 7, 129), pumps = ForecastNow.Pumps(in15 = 126, in30 = 125)), forecastOnChart = true))
    /** Harmonic's lowest is far under the pump's line, before its 30-minute dot: the line points to the pump's line, never to empty space. */
    @Test fun forecast_3h_lowestApart() = picture(apart())
    /** Low and rising: the label keeps clear of the times too. */
    @Test fun forecast_3h_lowestFirst_low() = picture(inRange().copy(readings = day(58), forecast = noBolus().copy(bloodSugar = 58, lowest = 60, lowestInMinutes = 5, line = rise(58, 84)), forecastOnChart = true))
    /** On, with no answer: today's chart. */
    @Test fun forecast_noAnswer() = picture(inRange().copy(forecast = failed, forecastOnChart = true))
    @Test fun forecast_suggested() = picture(dose.copy(suggestion = suggested(), forecastOnChart = true))

    // The page behind the row and the cards.
    @Test fun page_noBolus() = page(inRange())
    @Test fun page_suggested() = page(dose)
    @Test fun page_carbsNeeded() = page(low)
    @Test fun page_sleep() = page(inRange().copy(forecast = noBolus().copy(quiet = true)))
    @Test fun page_paused() = page(inRange(), connected = false)
    @Test fun page_paused_bolusNotAnswered() = page(running.copy(bolus = running.bolus!!.copy(outcome = Outcome.NO_ANSWER, running = false)))
    @Test fun page_working() = page(inRange().copy(forecast = ForecastNow.Working))
    @Test fun page_noAnswer() = page(inRange().copy(forecast = failed))
    /** No short reason fits. */
    @Test fun page_noShortReason() = page(dose.copy(forecast = suggesting().copy(suggested = 0)))

    // Settings → Suggestions.
    @Test fun settings_bothOn() = settings(SuggestionSettings(boluses = true, carbs = true))
    @Test fun settings_bolusesOnly() = settings(SuggestionSettings(boluses = true))
    @Test fun settings_carbsOnly_forecastOn() = settings(SuggestionSettings(carbs = true, forecast = true))
    @Test fun settings_bothOff() = settings(SuggestionSettings())

    private val running get() = inRange().copy(bolus = CurrentBolus("b1", 450, 45, Outcome.SENT, running = true))

    private fun page(state: NowState, connected: Boolean = true) = picture(state, connected) {
        rule.onNodeWithText("Forecast").performClick()
        rule.mainClock.advanceTimeBy(1_000)
    }

    private fun settings(s: SuggestionSettings) = picture(inRange(), suggestions = FakeSuggestions(s)) {
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Suggestions").performClick()
        rule.mainClock.advanceTimeBy(1_000)
    }

    /** The clock is stopped for the turning ring. */
    private fun picture(
        state: NowState,
        connected: Boolean = true,
        suggestions: FakeSuggestions? = null,
        then: () -> Unit = {},
    ) {
        rule.mainClock.autoAdvance = false
        rule.setContent { HarmonicApp(pump = FakePump(if (connected) on else off), now = FakeNow(state), suggestions = suggestions) }
        rule.mainClock.advanceTimeBy(500)
        then()
        rule.mainClock.advanceTimeBy(500)
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.contains('_') }.methodName
        val path = "src/test/snapshots/roborazzi/ForecastOnNowPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path)
    }
}
