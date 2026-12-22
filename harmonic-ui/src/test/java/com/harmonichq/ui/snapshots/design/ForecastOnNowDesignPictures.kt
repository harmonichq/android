package com.harmonichq.ui.snapshots.design

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.CurrentBolus
import com.harmonichq.bolus.Outcome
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

/** DESIGN ONLY, issue #177: Now with Harmonic's own forecast named in place of oref0's. Every value is made up. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class ForecastOnNowDesignPictures {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val high = inRange().copy(readings = day(188))
    private val row = Under.Answer("Forecast", "No bolus", null, 104, 12, toLabel = "Lowest")

    @Test fun now_noBolus() = save("now_noBolus") { NowDrawing(NowModel(inRange(), connected()), row) }

    // Still needed is made up as (lowest - target) / correction factor: (164 - 110) / 34.
    @Test fun now_suggested() = save("now_suggested") {
        NowDrawing(
            NowModel(high, connected()),
            Under.Card("Suggested", "0.30", "U", "Deliver", ButtonKind.Tinted, listOf(Triple("Lowest", "164", "mg/dL"), Triple("Still needed", "1.59", "U"))),
        )
    }

    @Test fun page_suggested() = save("page_suggested") {
        OrefPageDrawing(
            PageDrawing(
                "Suggested 0.30", "U", "Heading above target", "2:27 PM, 3 min ago",
                figures = listOf(Triple("Lowest in the next 2 h", "164", "mg/dL"), Triple("Still needed", "1.59", "U")),
                used = listOf(
                    Triple("Blood sugar", "188", "mg/dL"), Triple("Lowest forecast", "164", "mg/dL"), Triple("Target", "110", "mg/dL"),
                    Triple("Correction factor", "1 U per 34", null), Triple("On board", "2.45", "U"),
                ),
                words = "COB: 12, Dev: 21, BGI: -1.8, ISF: 34, CR: 10, minPredBG 171, minGuardBG 166, IOBpredBG 168, COBpredBG 212, UAMpredBG 194; " +
                    "Eventual BG 212 >= 110, insulinReq 1.79. Microbolusing 0.3U. ",
                title = "Forecast", usedTitle = "Used", fromOref0 = "12",
            ),
        )
    }

    @Test fun forecast_3h() = save("forecast_3h") {
        val line = (1..24).map { (142 - 38 * (1 - Math.pow(1 - it / 24.0, 1.6))).toInt() }
        NowDrawing(NowModel(inRange(), connected()), row, Forecast(line, null, null, own = true))
    }

    private fun save(name: String, content: @Composable () -> Unit) {
        rule.setContent { HarmonicTheme(content) }
        rule.waitForIdle()
        val path = "src/test/snapshots/roborazzi/ForecastOnNowDesign/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path, definitions = name.startsWith("page"))
    }
}
