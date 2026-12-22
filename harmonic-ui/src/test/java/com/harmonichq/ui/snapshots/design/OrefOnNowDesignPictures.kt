package com.harmonichq.ui.snapshots.design

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.CurrentBolus
import com.harmonichq.bolus.Outcome
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.now.FakeNow
import com.harmonichq.ui.now.NowModel
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.day
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.now.pending
import com.harmonichq.ui.pump.FakePump
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.shell.HarmonicApp
import com.harmonichq.ui.snapshots.picture
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * DESIGN ONLY, issue #166: the pictures docs/design/oref0-on-now.md is locked against. Every number
 * and forecast is made up. No behaviour of the app is tested here. Delete with [NowDrawing] when
 * #166 is built.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class OrefOnNowDesignPictures {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val low = inRange().copy(readings = day(96, Trend.FORTY_FIVE_DOWN))
    private val off = connected().copy(connected = false, onBoard = null, lastBolus = null, basal = null)

    // The row on Now.
    @Test fun now_noBolus() = now(Under.Answer("oref0", "No bolus", null, 128, 12))
    @Test fun now_working() = now(Under.Working)
    @Test fun now_paused_pumpNotConnected() = now(Under.Paused, pump = off)
    @Test fun now_paused_oldReading() = now(Under.Paused, inRange().copy(readings = day(142, lastAgoMin = 14)))
    @Test fun now_paused_noReading() = now(Under.Paused, inRange().copy(readings = day(142, lastAgoMin = 52)))
    @Test fun now_paused_bolusRunning() = now(Under.Paused, inRange().copy(bolus = CurrentBolus("b1", 450, 45, Outcome.SENT, running = true)))
    @Test fun now_noAnswer() = now(Under.NoAnswer)
    /** Awake or in Control-IQ's Sleep alike: only the notification differs. */
    @Test fun now_suggested() = now(suggested)
    @Test fun now_suggestedDismissed() = now(Under.Answer("oref0", "0.30", "U", 172, 12))
    @Test fun now_carbsNeeded() = now(carbs, low)
    @Test fun now_carbsNeededDismissed() = now(Under.Answer("oref0", "15", "g carbs", 62, 0), low)

    /** Boluses off in Settings: oref0 would suggest 0.30 U, and the row says so with no button. */
    @Test fun now_bolusesOff() = now(Under.Answer("oref0", "0.30", "U", 172, 12))
    /** Carbs off in Settings, the same way. */
    @Test fun now_carbsOff() = now(Under.Answer("oref0", "15", "g carbs", 62, 0), low)

    // Unchanged by #166, so drawn by the app itself.
    @Test fun now_preBolusPending() = app(inRange().copy(preBolus = pending()))

    // The forecast lines, with Forecast on chart turned on.
    @Test fun forecast_3h() = now(Under.Answer("oref0", "No bolus", null, 128, 12), forecast = lines)
    @Test fun forecast_6h() = now(Under.Answer("oref0", "No bolus", null, 128, 12), forecast = lines, hours = 6)
    /** 12h and 24h draw no forecast. */
    @Test fun forecast_12h() = now(Under.Answer("oref0", "No bolus", null, 128, 12), hours = 12)
    @Test fun forecast_insulinOnly() = now(Under.Answer("oref0", "No bolus", null, 104, 0), forecast = Forecast(curve(142, 104), null, null))
    @Test fun forecast_suggested() = now(suggested, forecast = Forecast(curve(142, 150), curve(142, 186, 14), curve(142, 168, 8)))

    // The page behind the row.
    @Test fun page_noBolus() = page(answer())
    @Test fun page_suggested() = page(
        PageDrawing(
            "Suggested 0.30", "U", "Heading above target", RAN, figures = figures("172", "0.62"), used = used(),
            words = "COB: 12, Dev: 21, BGI: -1.8, ISF: 34, CR: 10, minPredBG 131, minGuardBG 124, IOBpredBG 128, COBpredBG 172, UAMpredBG 154; " +
                "Eventual BG 172 >= 110, insulinReq 0.62. Microbolusing 0.3U. ",
        ),
    )
    @Test fun page_carbsNeeded() = page(
        PageDrawing(
            "Carbs needed 15", "g", "Heading low", RAN, figures = listOf(Triple("Heading to", "62", "mg/dL"), Triple("Low in", "25", "min")), used = used("96", "2.31", "0"),
            words = "COB: 0, Dev: -12, BGI: -4.1, ISF: 34, CR: 10, minPredBG 58, minGuardBG 55, IOBpredBG 62; " +
                "15 add'l carbs req w/in 25m; Eventual BG 62 < 110, setting 60m zero temp. ",
        ),
    )
    @Test fun page_sleep() = page(answer(sleep = true))
    @Test fun page_paused() = page(PageDrawing("Paused", why = "Pump not connected", tone = HarmonicColors.Meta))
    @Test fun page_working() = page(PageDrawing(null, why = null))
    @Test fun page_noAnswer() = page(PageDrawing("No answer", why = "Could not read the pump's history", ran = RAN, tone = HarmonicColors.Amber))
    /** No fixed reason fits: oref0's own text stands alone. */
    @Test fun page_noShortReason() = page(
        PageDrawing(
            "No bolus", why = null, ran = RAN, figures = figures("168", "0.34"), used = used(),
            words = "COB: 12, Dev: 40, BGI: -1.2, ISF: 34, CR: 10, minPredBG 122, minGuardBG 118, IOBpredBG 120, COBpredBG 168, UAMpredBG 160; " +
                "maxDelta 31 > 20% of BG 142: SMB disabled; Eventual BG 168 >= 110, insulinReq 0.34. ",
        ),
    )

    // Settings → Suggestions.
    @Test fun settings_bothOn() = save { SuggestionsDrawing(boluses = true, carbs = true) }
    @Test fun settings_carbsOnly_forecastOn() = save { SuggestionsDrawing(boluses = false, carbs = true, forecast = true) }
    @Test fun settings_bothOff() = save { SuggestionsDrawing(boluses = false, carbs = false) }

    private fun answer(sleep: Boolean = false) = PageDrawing(
        "No bolus", why = "Nothing needed", ran = RAN, figures = figures("128", "0.00"), used = used(), sleep = sleep,
        words = "COB: 12, Dev: 8, BGI: -1.2, ISF: 34, CR: 10, minPredBG 110, minGuardBG 98, IOBpredBG 96, COBpredBG 128, UAMpredBG 112; " +
            "Eventual BG 128 >= 110, insulinReq 0. temp 0.85 >~ req 0.85U/hr. ",
    )

    private fun figures(to: String, needed: String) = listOf(Triple("Heading to", to, "mg/dL"), Triple("Still needed", needed, "U"))

    private fun used(bg: String = "142", onBoard: String = "2.31", carbs: String = "12") = listOf(
        Triple("Blood sugar", bg, "mg/dL"), Triple("On board", onBoard, "U"), Triple("Carbs on board", carbs, "g"),
        Triple("Target", "110", "mg/dL"), Triple("Carb ratio", "1 U per 10 g", null), Triple("Correction factor", "1 U per 34", null),
    )

    private val suggested = Under.Card("Suggested", "0.30", "U", "Deliver", ButtonKind.Tinted, figures("172", "0.62"))
    private val carbs = Under.Card("Carbs needed", "15", "g", "Log", ButtonKind.MealTinted, listOf(Triple("Heading to", "62", "mg/dL"), Triple("Low in", "25", "min")))
    private val lines = Forecast(insulin = curve(142, 96), carbs = curve(142, 134, 22), rise = curve(142, 114, 10))

    /** Two made-up hours from [from] to [to], rising by [bump] on the way. */
    private fun curve(from: Int, to: Int, bump: Int = 0) = (1..24).map { i ->
        val t = i / 24.0
        (from + (to - from) * (1 - Math.pow(1 - t, 1.6)) + bump * Math.sin(Math.PI * t)).toInt()
    }

    private fun now(under: Under, state: NowState = inRange(), pump: PumpStatus = connected(), forecast: Forecast? = null, hours: Int = 3) =
        save { NowDrawing(NowModel(state, pump), under, forecast, hours) }

    private fun page(p: PageDrawing) = save(words = true) { OrefPageDrawing(p) }

    private fun app(state: NowState) = save { HarmonicApp(pump = FakePump(connected()), now = FakeNow(state)) }

    /** [words]: oref0's own text is shown as it wrote it, sentences included. */
    private fun save(words: Boolean = false, content: @Composable () -> Unit) {
        rule.setContent { HarmonicTheme(content) }
        rule.waitForIdle()
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.contains('_') }.methodName
        val path = "src/test/snapshots/roborazzi/OrefOnNowDesign/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path, definitions = words)
    }

    private companion object {
        const val RAN = "2:27 PM, 3 min ago"
    }
}
