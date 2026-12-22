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
import com.harmonichq.ui.now.Forecast
import com.harmonichq.ui.now.NOW_MS
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.Oref0Now
import com.harmonichq.ui.now.carbsNeeded
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.curve
import com.harmonichq.ui.now.day
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.now.needingCarbs
import com.harmonichq.ui.now.noBolus
import com.harmonichq.ui.now.pending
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
 * oref0 on Now (#166) in every state docs/design/oref0-on-now.md pictures, drawn by the app itself:
 * its row, its page, its forecast and Settings → Suggestions. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class OrefOnNowPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val low = inRange().copy(readings = day(96, Trend.FORTY_FIVE_DOWN), oref0 = needingCarbs())
    private val dose = inRange().copy(oref0 = suggesting())
    private val failed = Oref0Now.NoAnswer(NOW_MS - 3 * 60_000L, NOW_MS - 3 * 60_000L, "Could not read the pump's history")
    private val off = connected().copy(connected = false, onBoard = null, lastBolus = null, basal = null)

    // The row on Now.
    @Test fun now_noBolus() = picture(inRange())
    @Test fun now_working() = picture(inRange().copy(oref0 = Oref0Now.Working))
    @Test fun now_paused_pumpNotConnected() = picture(inRange(), connected = false)
    @Test fun now_paused_oldReading() = picture(inRange().copy(readings = day(142, lastAgoMin = 14)))
    @Test fun now_paused_noReading() = picture(inRange().copy(readings = day(142, lastAgoMin = 52)))
    @Test fun now_paused_bolusRunning() = picture(running)
    @Test fun now_noAnswer() = picture(inRange().copy(oref0 = failed))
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
    @Test fun forecast_insulinOnly() =
        picture(inRange().copy(forecastOnChart = true, oref0 = noBolus().copy(headingTo = 104, carbsOnBoard = 0, forecast = Forecast(insulinOnly = curve(142, 104)))))
    @Test fun forecast_suggested() = picture(dose.copy(suggestion = suggested(), forecastOnChart = true))

    // The page behind the row and the cards.
    @Test fun page_noBolus() = page(inRange())
    @Test fun page_suggested() = page(dose)
    @Test fun page_carbsNeeded() = page(low)
    @Test fun page_sleep() = page(inRange().copy(oref0 = noBolus().copy(quiet = true)))
    @Test fun page_paused() = page(inRange(), connected = false)
    @Test fun page_working() = page(inRange().copy(oref0 = Oref0Now.Working))
    @Test fun page_noAnswer() = page(inRange().copy(oref0 = failed))
    /** No short reason fits: oref0's own text stands alone. */
    @Test fun page_noShortReason() = page(
        inRange().copy(
            oref0 = noBolus().copy(
                headingTo = 168, stillNeeded = 34,
                text = "COB: 12, Dev: 40, BGI: -1.2, ISF: 34, CR: 10, minPredBG 122, minGuardBG 118, IOBpredBG 120, COBpredBG 168, UAMpredBG 160; " +
                    "maxDelta 31 > 20% of BG 142: SMB disabled; Eventual BG 168 >= 110, insulinReq 0.34. ",
            ),
        ),
    )

    // Settings → Suggestions.
    @Test fun settings_bothOn() = settings(SuggestionSettings(boluses = true, carbs = true))
    @Test fun settings_carbsOnly_forecastOn() = settings(SuggestionSettings(carbs = true, forecast = true))
    @Test fun settings_bothOff() = settings(SuggestionSettings())

    private val running get() = inRange().copy(bolus = CurrentBolus("b1", 450, 45, Outcome.SENT, running = true))

    private fun page(state: NowState, connected: Boolean = true) = picture(state, connected, words = true) {
        rule.onNodeWithText("oref0").performClick()
        rule.mainClock.advanceTimeBy(1_000)
    }

    private fun settings(s: SuggestionSettings) = picture(inRange(), suggestions = FakeSuggestions(s)) {
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Suggestions").performClick()
        rule.mainClock.advanceTimeBy(1_000)
    }

    /** [words]: oref0's own text is shown as it wrote it, sentences included. The clock is stopped for the turning ring. */
    private fun picture(
        state: NowState,
        connected: Boolean = true,
        words: Boolean = false,
        suggestions: FakeSuggestions? = null,
        then: () -> Unit = {},
    ) {
        rule.mainClock.autoAdvance = false
        rule.setContent { HarmonicApp(pump = FakePump(if (connected) connected() else off), now = FakeNow(state), suggestions = suggestions) }
        rule.mainClock.advanceTimeBy(500)
        then()
        rule.mainClock.advanceTimeBy(500)
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.contains('_') }.methodName
        val path = "src/test/snapshots/roborazzi/OrefOnNowPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path, definitions = words)
    }
}
