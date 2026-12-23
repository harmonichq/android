package com.harmonichq.ui.snapshots

import android.content.res.Configuration
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.notification.StatusGlance
import com.harmonichq.ui.notification.asShade
import com.harmonichq.ui.now.NOW_MS
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.ZoneId
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * The standing notification's expanded content in each state the design lists, 304 dp wide at the
 * Samsung S22's density, each beside its frame in `mockups/now/nc1-*.png`, in the dark theme and
 * (`_light`) the light one. Each is drawn on the card colour Android 17's shade gives a notification
 * in that theme, as sampled on the emulator, since the card is Android's own. The readings are the
 * frames' own made-up series (mockups/notification.py): 37 readings 5 minutes apart.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-420dpi")
class NotificationPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun notification_usual() = picture(series(USUAL, Trend.FORTY_FIVE_UP))
    @Test fun notification_low() = picture(series(LOWS, Trend.FORTY_FIVE_DOWN), onBoard = 0.62)
    @Test fun notification_high() = picture(series(HIGHS, Trend.FORTY_FIVE_UP), onBoard = 3.10)
    @Test fun notification_under40() = picture(series(UNDER, Trend.SINGLE_DOWN), onBoard = 0.40)
    @Test fun notification_over400() = picture(series(OVER, Trend.SINGLE_UP), onBoard = 4.85)
    @Test fun notification_old() = picture(series(USUAL, Trend.FORTY_FIVE_UP, agoMin = 20))
    @Test fun notification_none() = picture(series(USUAL, Trend.FORTY_FIVE_UP, agoMin = 40))
    @Test fun notification_pumpNotConnected() = picture(series(USUAL, Trend.FORTY_FIVE_UP), connected = false)
    @Test fun notification_gap() = picture(series(USUAL.mapIndexed { i, v -> if (i in 10..18) null else v }, Trend.FLAT))
    @Test fun notification_few() = picture(series(List(N) { i -> listOf(131, 128, 126).getOrNull(i - 34) }, Trend.FORTY_FIVE_DOWN))
    @Test fun notification_never() = picture(emptyList())


    @Test @Config(qualifiers = "+notnight") fun notification_usual_light() = picture(series(USUAL, Trend.FORTY_FIVE_UP))
    @Test @Config(qualifiers = "+notnight") fun notification_low_light() = picture(series(LOWS, Trend.FORTY_FIVE_DOWN), onBoard = 0.62)
    @Test @Config(qualifiers = "+notnight") fun notification_high_light() = picture(series(HIGHS, Trend.FORTY_FIVE_UP), onBoard = 3.10)
    @Test @Config(qualifiers = "+notnight") fun notification_under40_light() = picture(series(UNDER, Trend.SINGLE_DOWN), onBoard = 0.40)
    @Test @Config(qualifiers = "+notnight") fun notification_over400_light() = picture(series(OVER, Trend.SINGLE_UP), onBoard = 4.85)
    @Test @Config(qualifiers = "+notnight") fun notification_old_light() = picture(series(USUAL, Trend.FORTY_FIVE_UP, agoMin = 20))
    @Test @Config(qualifiers = "+notnight") fun notification_none_light() = picture(series(USUAL, Trend.FORTY_FIVE_UP, agoMin = 40))
    @Test @Config(qualifiers = "+notnight") fun notification_pumpNotConnected_light() = picture(series(USUAL, Trend.FORTY_FIVE_UP), connected = false)
    @Test @Config(qualifiers = "+notnight") fun notification_gap_light() = picture(series(USUAL.mapIndexed { i, v -> if (i in 10..18) null else v }, Trend.FLAT))
    @Test @Config(qualifiers = "+notnight") fun notification_few_light() = picture(series(List(N) { i -> listOf(131, 128, 126).getOrNull(i - 34) }, Trend.FORTY_FIVE_DOWN))
    @Test @Config(qualifiers = "+notnight") fun notification_never_light() = picture(emptyList())

    // Collapsed, in each theme.
    @Test fun notification_collapsed_usual() = picture(series(USUAL, Trend.FORTY_FIVE_UP), collapsed = true)
    @Test fun notification_collapsed_low() = picture(series(LOWS, Trend.FORTY_FIVE_DOWN), onBoard = 0.62, collapsed = true)
    @Test fun notification_collapsed_high() = picture(series(HIGHS, Trend.FORTY_FIVE_UP), onBoard = 3.10, collapsed = true)
    @Test fun notification_collapsed_old() = picture(series(USUAL, Trend.FORTY_FIVE_UP, agoMin = 20), collapsed = true)
    @Test fun notification_collapsed_none() = picture(series(USUAL, Trend.FORTY_FIVE_UP, agoMin = 40), collapsed = true)
    @Test fun notification_collapsed_pumpNotConnected() = picture(series(USUAL, Trend.FORTY_FIVE_UP), connected = false, collapsed = true)
    @Test @Config(qualifiers = "+notnight") fun notification_collapsed_usual_light() = picture(series(USUAL, Trend.FORTY_FIVE_UP), collapsed = true)
    @Test @Config(qualifiers = "+notnight") fun notification_collapsed_low_light() = picture(series(LOWS, Trend.FORTY_FIVE_DOWN), onBoard = 0.62, collapsed = true)
    @Test @Config(qualifiers = "+notnight") fun notification_collapsed_high_light() = picture(series(HIGHS, Trend.FORTY_FIVE_UP), onBoard = 3.10, collapsed = true)
    @Test @Config(qualifiers = "+notnight") fun notification_collapsed_old_light() = picture(series(USUAL, Trend.FORTY_FIVE_UP, agoMin = 20), collapsed = true)
    @Test @Config(qualifiers = "+notnight") fun notification_collapsed_none_light() = picture(series(USUAL, Trend.FORTY_FIVE_UP, agoMin = 40), collapsed = true)
    @Test @Config(qualifiers = "+notnight") fun notification_collapsed_pumpNotConnected_light() = picture(series(USUAL, Trend.FORTY_FIVE_UP), connected = false, collapsed = true)

    /** Expanded in 304 dp, or [collapsed] in the 212 dp a collapsed custom view gets on a 360 dp phone. */
    private fun picture(readings: List<GlucoseReading>, onBoard: Double? = 2.45, connected: Boolean = true, collapsed: Boolean = false) {
        val glance = StatusGlance(readings.filter { it.timeMs >= StatusGlance.since(NOW_MS) }, onBoard, connected, NOW_MS, ZoneId.of("UTC"))
        rule.setContent {
            AndroidView(
                factory = { context ->
                    val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                    FrameLayout(context).apply {
                        setBackgroundColor(if (night) DARK_CARD else LIGHT_CARD)
                        val views = if (collapsed) glance.collapsed(context, glance.charts(context)) else glance.expanded(context, glance.charts(context))
                        addView(views.apply(context.asShade(), this))
                    }
                },
                modifier = Modifier.width(if (collapsed) 212.dp else 304.dp),
            )
        }
        rule.waitForIdle()
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.startsWith("notification_") }.methodName
        val path = "src/test/snapshots/roborazzi/NotificationPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path)
    }

    private companion object {
        const val N = 37

        /** A notification's card in Android 17's dark and light shade, sampled on the emulator. */
        const val DARK_CARD = 0xFF151721.toInt()
        const val LIGHT_CARD = 0xFFDADBE5.toInt()
        fun shape(f: (Double) -> Double) = List(N) { i -> f(i.toDouble()).roundToInt() }
        fun sig(x: Double) = 1 / (1 + exp(-x))
        val USUAL = shape { i -> 118 + 70 * exp(-((i - 12) / 6).let { it * it }) - 14 * exp(-((i - 27) / 5).let { it * it }) + 26 * sig((i - 33) / 1.6) }
        val LOWS = shape { i -> 150 - 96 * sig((i - 24) / 4.5) }
        val HIGHS = shape { i -> 150 + 100 * sig((i - 20) / 4) }
        val UNDER = shape { i -> 120 - 90 * sig((i - 26) / 3.5) }
        val OVER = shape { i -> 190 + 230 * sig((i - 22) / 4) }

        /** [values] 5 minutes apart, the last [agoMin] minutes before now with [trend]; a null is a missing reading. */
        fun series(values: List<Int?>, trend: Trend, agoMin: Int = 0): List<GlucoseReading> = values.mapIndexedNotNull { i, v ->
            v ?: return@mapIndexedNotNull null
            val t = NOW_MS - agoMin * 60_000L - (values.size - 1 - i) * 5 * 60_000L
            val r = if (i == values.size - 1) trend else Trend.FLAT
            when {
                v < 40 -> GlucoseReading(t, null, r, Bound.BELOW)
                v > 400 -> GlucoseReading(t, null, r, Bound.ABOVE)
                else -> GlucoseReading(t, v, r)
            }
        }
    }
}
