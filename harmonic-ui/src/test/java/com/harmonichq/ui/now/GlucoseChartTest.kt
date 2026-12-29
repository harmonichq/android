package com.harmonichq.ui.now

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What Now's chart draws, by its pixels. Every value is made up. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class GlucoseChartTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** The line pointing at Lowest stops short of the forecast's own line and dots, wherever it is lowest beside them (#421). */
    @Test
    fun theLineAtLowestCoversNoForecast() {
        val blue = HarmonicColors.Primary.toArgb()
        var state by mutableStateOf(inRange())
        var hours by mutableStateOf(3)
        rule.setContent {
            HarmonicTheme {
                Box(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) { GlucoseChart(NowModel(state, connected()), hours, {}, Modifier.size(320.dp, 280.dp)) }
            }
        }
        fun drawn(s: NowState): List<Int> {
            state = s
            rule.waitForIdle()
            val window = rule.activity.window.decorView
            val drawn = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
            rule.runOnUiThread { window.draw(Canvas(drawn)) }
            return IntArray(drawn.width * drawn.height).also { drawn.getPixels(it, 0, drawn.width, 0, 0, drawn.width, drawn.height) }.toList()
        }
        for (h in listOf(3, 6)) for (step in 1..8) {
            hours = h
            val forecast = noBolus().copy(bloodSugar = 162, lowest = 158, lowestInMinutes = 5 * step, line = bend(162, 158, at = step, 166))
            val with = inRange().copy(readings = day(162, Trend.FLAT), forecastOnChart = true, forecast = forecast)
            val alone = drawn(with.copy(forecast = forecast.copy(lowest = null, lowestInMinutes = null)))
            val pointed = drawn(with)
            assertTrue("the forecast is drawn", alone.count { it == blue } > 200)
            assertEquals("blue covered at ${h}h, lowest in ${5 * step} min", 0, alone.indices.count { alone[it] == blue && pointed[it] != blue })
        }
    }
}
