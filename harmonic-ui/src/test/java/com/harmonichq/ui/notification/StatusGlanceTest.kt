package com.harmonichq.ui.notification

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.BitmapDrawable
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.R
import com.harmonichq.ui.now.NOW_MS
import com.harmonichq.ui.now.day
import com.harmonichq.ui.theme.CardPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId
import kotlin.math.roundToInt

/** The standing notification's words, colours in each theme, age, keys and views, by Now's rules. Every reading here is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-420dpi")
class StatusGlanceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun glance(
        readings: List<GlucoseReading> = day(140),
        onBoard: Double? = 2.45,
        connected: Boolean = true,
        nowMs: Long = NOW_MS,
    ) = StatusGlance(readings, onBoard, connected, nowMs, ZoneId.of("UTC"))

    private fun one(mgdl: Int?, agoMs: Long = 3 * 60_000L, trend: Trend? = Trend.FLAT, bound: Bound = Bound.NONE) =
        listOf(GlucoseReading(NOW_MS - agoMs, mgdl, trend, bound))

    private fun assertColor(expected: Color, actual: Int) = assertEquals(expected.toArgb(), actual)

    /** The expanded view as Android shows it on a light card, or on a dark one with [night]. */
    private fun applied(g: StatusGlance, night: Boolean = true): View {
        val config = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        }
        val shade = context.createConfigurationContext(config)
        val parent = FrameLayout(shade)
        val v = g.expanded(context, g.charts(context)).apply(shade, parent)
        parent.addView(v)
        val dp = context.resources.displayMetrics.density
        parent.measure(
            View.MeasureSpec.makeMeasureSpec((304 * dp).roundToInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        parent.layout(0, 0, parent.measuredWidth, parent.measuredHeight)
        return v
    }

    private fun View.color(id: Int) = findViewById<TextView>(id).currentTextColor

    @Test fun `in range, the number is plain and the arrow green in each theme, with On board`() {
        val g = glance(day(140, Trend.FORTY_FIVE_UP))
        assertEquals("140 ↗", g.title.toString())
        assertEquals("On board 2.45 U", g.text.toString())
        assertEquals(NOW_MS - 3 * 60_000L, g.whenMs)
        for ((night, p) in listOf(false to CardPalette.Light, true to CardPalette.Dark)) {
            val v = applied(g, night)
            assertColor(p.ink, v.color(R.id.status_number))
            assertColor(p.inRangeLine, v.color(R.id.status_arrow))
            assertColor(p.meta, v.color(R.id.status_on_board_label))
            assertColor(p.ink, v.color(R.id.status_on_board_value))
            assertColor(p.meta, v.color(R.id.status_on_board_units))
        }
    }

    @Test fun `a low reading's number and arrow are in each theme's low`() {
        for ((night, p) in listOf(false to CardPalette.Light, true to CardPalette.Dark)) {
            val v = applied(glance(one(62)), night)
            assertColor(p.glucoseLow, v.color(R.id.status_number))
            assertColor(p.glucoseLow, v.color(R.id.status_arrow))
        }
    }

    @Test fun `a high reading's number and arrow are in each theme's high`() {
        for ((night, p) in listOf(false to CardPalette.Light, true to CardPalette.Dark)) {
            val v = applied(glance(one(250)), night)
            assertColor(p.glucoseHigh, v.color(R.id.status_number))
            assertColor(p.glucoseHigh, v.color(R.id.status_arrow))
        }
    }

    @Test fun `Dexcom's LOW reads under 40 in low, and HIGH over 400 in high`() {
        assertEquals("<40 →", glance(one(null, bound = Bound.BELOW)).title.toString())
        assertEquals(">400 →", glance(one(null, bound = Bound.ABOVE)).title.toString())
        assertColor(CardPalette.Light.glucoseLow, applied(glance(one(null, bound = Bound.BELOW)), night = false).color(R.id.status_number))
        assertColor(CardPalette.Light.glucoseHigh, applied(glance(one(null, bound = Bound.ABOVE)), night = false).color(R.id.status_number))
    }

    @Test fun `a reading 20 minutes old is in each theme's Meta, with its time for the age`() {
        val g = glance(one(140, agoMs = 20 * 60_000L))
        assertEquals(NOW_MS - 20 * 60_000L, g.whenMs)
        for ((night, p) in listOf(false to CardPalette.Light, true to CardPalette.Dark)) {
            val v = applied(g, night)
            assertColor(p.meta, v.color(R.id.status_number))
            assertColor(p.meta, v.color(R.id.status_arrow))
        }
    }

    @Test fun `a reading 40 minutes old is No reading in each theme's amber, with no age`() {
        val g = glance(one(140, agoMs = 40 * 60_000L))
        assertEquals("No reading", g.title.toString())
        assertNull(g.whenMs)
        for ((night, p) in listOf(false to CardPalette.Light, true to CardPalette.Dark)) {
            assertColor(p.amber, applied(g, night).color(R.id.status_no_reading))
        }
    }

    @Test fun `no readings at all is No reading, with no age`() {
        val g = glance(emptyList())
        assertEquals("No reading", g.title.toString())
        assertNull(g.whenMs)
    }

    @Test fun `with no trend there is no arrow`() {
        val g = glance(one(140, trend = null))
        assertEquals("140", g.title.toString())
        assertEquals(View.GONE, applied(g).findViewById<View>(R.id.status_arrow).visibility)
    }

    @Test fun `with the pump not connected it says so in each theme's amber, and the reading still shows`() {
        val g = glance(day(140, Trend.FORTY_FIVE_UP), connected = false)
        assertEquals("Pump not connected", g.text.toString())
        assertEquals(glance(day(140, Trend.FORTY_FIVE_UP)).title.toString(), g.title.toString())
        for ((night, p) in listOf(false to CardPalette.Light, true to CardPalette.Dark)) {
            assertColor(p.amber, applied(g, night).color(R.id.status_not_connected))
        }
    }

    // Android draws the collapsed line in its own colours, and on Android 17 drops every span.
    @Test fun `the collapsed line carries no colour of its own`() {
        for (g in listOf(glance(one(62)), glance(emptyList()), glance(connected = false))) {
            for (cs in listOfNotNull(g.title, g.text)) {
                assertTrue("$cs", cs !is Spanned || cs.getSpans(0, cs.length, ForegroundColorSpan::class.java).isEmpty())
            }
        }
    }

    @Test fun `connected before the pump has given On board, there is no text`() {
        assertNull(glance(onBoard = null).text)
    }

    @Test fun `two glances of the same inputs have the same key`() {
        assertEquals(glance().key, glance().key)
        assertEquals(glance().chartKey, glance().chartKey)
    }

    @Test fun `a new newest reading with the same number changes the key`() {
        val a = glance(one(140, agoMs = 5 * 60_000L))
        val b = glance(one(140, agoMs = 5 * 60_000L) + one(140, agoMs = 0))
        assertNotEquals(a.key, b.key)
        assertNotEquals(a.chartKey, b.chartKey)
    }

    @Test fun `turning old changes the key`() {
        val reading = one(140, agoMs = 0)
        val a = glance(reading, nowMs = NOW_MS + 9 * 60_000L + 59_000L)
        val b = glance(reading, nowMs = NOW_MS + 10 * 60_000L + 1_000L)
        assertNotEquals(a.key, b.key)
        assertNotEquals(a.chartKey, b.chartKey)
    }

    @Test fun `turning No reading changes the key`() {
        val reading = one(140, agoMs = 0)
        val a = glance(reading, nowMs = NOW_MS + 29 * 60_000L + 59_000L)
        val b = glance(reading, nowMs = NOW_MS + 30 * 60_000L + 1_000L)
        assertNotEquals(a.key, b.key)
        assertNotEquals(a.chartKey, b.chartKey)
    }

    @Test fun `On board changes the key only in the hundredths it shows`() {
        assertNotEquals(glance(onBoard = 2.45).key, glance(onBoard = 2.40).key)
        assertEquals(glance(onBoard = 2.451).key, glance(onBoard = 2.449).key)
        assertEquals("the chart does not depend on On board", glance(onBoard = 2.45).chartKey, glance(onBoard = 2.40).chartKey)
    }

    @Test fun `the pump's connection changes the key`() {
        assertNotEquals(glance(connected = true).key, glance(connected = false).key)
    }

    @Test fun `the charts are 304 by 116 dp at the phone's density`() {
        val charts = glance().charts(context)
        for (chart in listOf(charts.light, charts.dark)) {
            assertEquals((304 * 2.625).roundToInt(), chart.width)
            assertEquals((116 * 2.625).roundToInt(), chart.height)
        }
    }

    private fun View.chart() = (findViewById<ImageView>(R.id.status_chart).drawable as BitmapDrawable).bitmap

    @GraphicsMode(GraphicsMode.Mode.NATIVE) // so the charts are really drawn and can differ
    @Test fun `expanded, a light card shows the light chart and a dark card the dark one`() {
        val g = glance(day(140, Trend.FORTY_FIVE_UP))
        val charts = g.charts(context)
        assertTrue("light card", applied(g, night = false).chart().sameAs(charts.light))
        assertTrue("dark card", applied(g, night = true).chart().sameAs(charts.dark))
        assertTrue("the two charts differ", !charts.light.sameAs(charts.dark))
    }

    @Test fun `expanded, it sets no background, so the card is Android's`() {
        assertNull(applied(glance(), night = false).background)
        assertNull(applied(glance(), night = true).background)
    }

    // Before Android 12 a RemoteViews holds one colour per view, so the theme now picks it.
    @Config(sdk = [30])
    @Test fun `before Android 12, the theme it is built in picks the palette`() {
        val g = glance(day(140, Trend.FORTY_FIVE_UP))
        fun builtIn(night: Boolean): View {
            val config = Configuration(context.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
            }
            val themed = context.createConfigurationContext(config)
            return g.expanded(themed, g.charts(themed)).apply(themed, FrameLayout(themed))
        }
        assertColor(CardPalette.Light.ink, builtIn(night = false).color(R.id.status_number))
        assertColor(CardPalette.Dark.ink, builtIn(night = true).color(R.id.status_number))
    }

    /** The words a person sees: the visible TextViews' text. */
    private fun View.shownWords(): List<String> = when {
        visibility != View.VISIBLE -> emptyList()
        this is TextView -> listOf(text.toString())
        this is android.view.ViewGroup -> (0 until childCount).flatMap { getChildAt(it).shownWords() }
        else -> emptyList()
    }

    @Test fun `expanded, in range, shows the number, arrow and On board`() {
        val v = applied(glance(day(140, Trend.FORTY_FIVE_UP)))
        assertEquals(listOf("140", " ↗", "On board", "2.45", " U"), v.shownWords())
    }

    @Test fun `expanded, with no reading, shows No reading under the dashes`() {
        val v = applied(glance(emptyList()))
        assertEquals(listOf("No reading", "On board", "2.45", " U"), v.shownWords())
        assertEquals(View.VISIBLE, v.findViewById<View>(R.id.status_dash_1).visibility)
    }

    @Test fun `expanded, with the pump not connected, says so in On board's place`() {
        val v = applied(glance(connected = false))
        assertEquals(listOf("140", " ↗", "Pump not connected"), v.shownWords())
    }

    @Test fun `expanded, the chart is described as Now's chart is`() {
        val v = applied(glance())
        assertEquals("Glucose, 3 hours", v.findViewById<ImageView>(R.id.status_chart).contentDescription)
    }

    @Test fun `expanded, it fits Android's 256 dp`() {
        val v = applied(glance())
        val dp = context.resources.displayMetrics.density
        assertTrue("${v.measuredHeight / dp} dp", v.measuredHeight / dp <= 256)
    }
}
