package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.now.ForecastNow
import com.harmonichq.ui.now.GlucoseChart
import com.harmonichq.ui.now.NOW_MS
import com.harmonichq.ui.now.NowModel
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.connected
import com.harmonichq.ui.now.inRange
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Now's chart alone at a fixed size, drawing no forecast: with Forecast on chart off, and on with no
 * answer, where now stays at 60 % of the width (docs/design/now.md). Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class ChartPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun switchOff() = chart("chart_noForecast", inRange())
    @Test fun switchOnWithNoAnswer() = chart("chart_noAnswer", inRange().copy(forecastOnChart = true, forecast = ForecastNow.NoAnswer(NOW_MS, NOW_MS, "made up")))

    private fun chart(name: String, state: NowState) {
        rule.setContent {
            HarmonicTheme {
                Box(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) { GlucoseChart(NowModel(state, connected()), 3, {}, Modifier.size(320.dp, 280.dp)) }
            }
        }
        val path = "src/test/snapshots/roborazzi/ChartPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path)
    }
}
