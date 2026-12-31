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
import com.harmonichq.ui.now.bend
import com.harmonichq.ui.now.carbsNeeded
import com.harmonichq.ui.now.climb
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.day
import com.harmonichq.ui.now.dip
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.now.lastRead
import com.harmonichq.ui.now.needingCarbs
import com.harmonichq.ui.now.noBolus
import com.harmonichq.ui.now.pending
import com.harmonichq.ui.now.quiet
import com.harmonichq.ui.now.rise
import com.harmonichq.ui.now.suggested
import com.harmonichq.ui.now.suggesting
import com.harmonichq.ui.now.LockedNow
import com.harmonichq.ui.now.opensForecast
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
import java.time.LocalTime

/**
 * The Forecast on Now (#166, #177) in every state docs/design/oref0-on-now.md locks, drawn by the app
 * itself: Lowest, its page, its line and Settings → Suggestions. Every value is made up but the three real cycles'.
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
    private val off = LockedNow.notConnectedPump
    private val nine = LocalTime.of(9, 0)

    // Lowest on Now, or the word in its place, with the forecast off the chart.
    @Test fun now_noBolus() = picture(inRange())
    @Test fun now_working() = picture(inRange().copy(forecast = ForecastNow.Working))
    @Test fun now_paused_pumpNotConnected() = picture(inRange(), connected = false)
    @Test fun now_paused_oldReading() = picture(lastRead(14))
    @Test fun now_paused_noReading() = picture(lastRead(52))
    @Test fun now_bolusRunning() = picture(running)
    @Test fun now_noAnswer() = picture(inRange().copy(forecast = failed))
    @Test fun now_suggested() = picture(dose.copy(suggestion = suggested()))
    /** Dismissed, or Boluses off in Settings: no card. */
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
    // The forecast's two parts and Lowest, on three real cycles (#205).
    @Test fun forecast_3h_quiet() = picture(quiet.now())
    @Test fun forecast_3h_dip() = picture(dip.now())
    @Test fun forecast_3h_climb() = picture(climb.now())
    @Test fun forecast_6h_climb() = picture(climb.now()) { rule.onNodeWithText("6h").performClick() }
    @Test fun forecast_3h_lowestUnder40() = picture(inRange().copy(readings = day(72, Trend.FORTY_FIVE_DOWN), forecast = needingCarbs().copy(bloodSugar = 72, lowest = 36, lowestInMinutes = 100, line = bend(72, 36, at = 20, 37)), forecastOnChart = true))
    /** Lowest by the pump's 30-minute dot: a line points there too. */
    @Test fun forecast_3h_lowestByPumpsDot() = picture(inRange().copy(readings = day(128, Trend.FLAT), forecast = noBolus().copy(bloodSugar = 128, lowest = 124, lowestInMinutes = 35, line = bend(128, 124, at = 7, 129)), forecastOnChart = true))
    /** Low and rising: the label keeps clear of the times too. */
    @Test fun forecast_3h_lowestFirst_low() = picture(inRange().copy(readings = day(58), forecast = noBolus().copy(bloodSugar = 58, lowest = 60, lowestInMinutes = 5, line = rise(58, 84)), forecastOnChart = true))
    // Lowest beside the reading and the two blue dots, and a gentle slope (#421).
    private val betweenDots = inRange().copy(readings = day(122, Trend.FLAT), forecast = noBolus().copy(bloodSugar = 122, lowest = 118, lowestInMinutes = 25, line = bend(122, 118, at = 5, 127)), forecastOnChart = true)
    @Test fun forecast_3h_lowestBetweenDots() = picture(betweenDots)
    @Test fun forecast_6h_lowestBetweenDots() = picture(betweenDots) { rule.onNodeWithText("6h").performClick() }
    @Test @Config(fontScale = 1.3f) fun forecast_3h_lowestBetweenDots_large() = picture(betweenDots)
    /** The words stop at the chart's edge, and the line still meets them. */
    @Test @Config(fontScale = 1.3f) fun forecast_6h_lowestByPumpsDot_large() = picture(betweenDots.copy(forecast = noBolus().copy(bloodSugar = 122, lowest = 118, lowestInMinutes = 35, line = bend(122, 118, at = 7, 127)))) { rule.onNodeWithText("6h").performClick() }
    @Test fun forecast_3h_lowestOnPumpsDot() = picture(inRange().copy(readings = day(128, Trend.FLAT), forecast = noBolus().copy(bloodSugar = 128, lowest = 124, lowestInMinutes = 30, line = bend(128, 124, at = 6, 131)), forecastOnChart = true))
    @Test fun forecast_3h_flat() = picture(inRange().copy(readings = day(120, Trend.FLAT), forecast = noBolus().copy(bloodSugar = 120, lowest = 120, lowestInMinutes = 5, line = bend(120, 120, at = 12, 120)), forecastOnChart = true))
    /** On, with no answer. */
    @Test fun forecast_noAnswer() = picture(inRange().copy(forecast = failed, forecastOnChart = true))
    @Test fun forecast_suggested() = picture(dose.copy(suggestion = suggested(), forecastOnChart = true))

    // The page behind Lowest and the cards.
    @Test fun page_noBolus() = page(inRange())
    /** With Deliver and Log: up on Now, or dismissed (#366). */
    @Test fun page_suggested() = page(dose.copy(currentSuggestion = suggested()))
    /** Some of it is basal missed while the pump was stopped (#378). */
    @Test fun page_suggested_missedBasal() = page(dose.copy(readings = day(148), forecast = suggesting().copy(suggested = 40, lowest = 122, lowestInMinutes = 95, stillNeeded = 114, missedBasal = 64, bolusInsulinActing = 5, bloodSugar = 148, carbsOnBoard = 0, line = bend(148, 122, at = 19, 126)), currentSuggestion = suggested(40)))
    /** An extended bolus runs (#324). */
    @Test fun page_suggested_extendedToCome() = page(dose.copy(readings = day(212), forecast = suggesting().copy(suggested = 15, lowest = 208, lowestInMinutes = 120, stillNeeded = 30, bolusInsulinActing = 120, extendedToCome = 120, bloodSugar = 212, correctionFactor = 40, carbsOnBoard = 22, line = bend(212, 236, at = 9, 208)), currentSuggestion = suggested(15)))
    @Test fun page_carbsNeeded() = page(low.copy(currentCarbs = carbsNeeded()))
    /** The widest amount beside Deliver, dark with insulin delivery off. */
    @Test fun page_suggested_deliveryOff() = page(dose.copy(forecast = suggesting().copy(suggested = 1250), currentSuggestion = suggested(1250), bolusAllowed = false))
    /** Boluses, or Carbs, off in Settings; Log also goes once carbs are logged. */
    @Test fun page_suggested_bolusesOff() = page(dose)
    @Test fun page_carbsNeeded_carbsOff() = page(low)
    /** A suggested bolus while Mute bolus notifications holds (#377). */
    @Test fun page_muted() = page(dose.copy(forecast = suggesting().copy(mutedUntil = nine), currentSuggestion = suggested()))
    @Test fun page_paused() = page(inRange(), connected = false)
    /** The page is open when the bolus turns out to have no answer. */
    @Test fun page_paused_bolusNotAnswered() = picture(inRange()) { link ->
        openPage()
        link.state = running.copy(bolus = running.bolus!!.copy(outcome = Outcome.NO_ANSWER, running = false))
    }
    @Test fun page_working() = page(inRange().copy(forecast = ForecastNow.Working))
    @Test fun page_noAnswer() = page(inRange().copy(forecast = failed))
    /** Nothing needed, from a reading it could not use (#251). */
    @Test fun page_notChecked() = page(inRange().copy(forecast = noBolus().copy(checked = false)))
    /** No short reason fits. */
    @Test fun page_noShortReason() = page(dose.copy(forecast = suggesting().copy(suggested = 0)))

    /** Control-IQ's Exercise holds a bolus back (#376): the figures of the amount stay. */
    @Test fun page_exercise() = page(dose.copy(forecast = suggesting().copy(suggested = 0, exercise = true)))

    // Settings → Suggestions.
    @Test fun settings_bothOn() = settings(SuggestionSettings(boluses = true, carbs = true))
    @Test fun settings_bolusesOnly() = settings(SuggestionSettings(boluses = true))
    @Test fun settings_carbsOnly_forecastOn() = settings(SuggestionSettings(carbs = true, forecast = true))
    @Test fun settings_bothOff() = settings(SuggestionSettings())
    @Test fun settings_muteOn() = settings(muted)
    // Its Mute page (#377), and Android's time picker over it.
    private val muted = SuggestionSettings(boluses = true, carbs = true, mute = true, muteEnd = nine)
    @Test fun settings_mute() = mute(muted)
    @Test fun settings_muteOff() = mute(muted.copy(mute = false))
    @Test fun settings_muteStart() = mute(muted, "Start")
    @Test fun settings_muteEnd() = mute(muted, "End")

    private val running get() = inRange().copy(bolus = CurrentBolus("b1", 450, 45, Outcome.SENT, running = true))

    private fun page(state: NowState, connected: Boolean = true) = picture(state, connected) { openPage() }

    private fun openPage() {
        rule.onNode(opensForecast).performClick()
        rule.mainClock.advanceTimeBy(1_000)
    }

    private fun mute(s: SuggestionSettings, open: String? = null) = settings(s, screen = open != null) {
        listOfNotNull("Mute", open).forEach { rule.onNodeWithText(it).performClick(); rule.mainClock.advanceTimeBy(1_000) }
    }

    private fun settings(s: SuggestionSettings, screen: Boolean = false, then: () -> Unit = {}) = picture(inRange(), suggestions = FakeSuggestions(s), screen = screen) {
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Suggestions").performClick()
        rule.mainClock.advanceTimeBy(1_000)
        then()
    }

    /** The clock is stopped for the turning ring. */
    private fun picture(
        state: NowState,
        connected: Boolean = true,
        suggestions: FakeSuggestions? = null,
        /** With a dialog over it. */
        screen: Boolean = false,
        then: (FakeNow) -> Unit = {},
    ) {
        rule.mainClock.autoAdvance = false
        val link = FakeNow(state)
        rule.setContent { HarmonicApp(pump = FakePump(if (connected) on else off), now = link, suggestions = suggestions) }
        rule.mainClock.advanceTimeBy(500)
        then(link)
        rule.mainClock.advanceTimeBy(500)
        // A dialog's window is drawn only once the clock runs.
        if (screen) { rule.mainClock.autoAdvance = true; rule.waitForIdle() }
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.contains('_') }.methodName
        val path = "src/test/snapshots/roborazzi/ForecastOnNowPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path, screen = screen)
    }
}
