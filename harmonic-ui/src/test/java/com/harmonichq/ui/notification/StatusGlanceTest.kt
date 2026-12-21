package com.harmonichq.ui.notification

import android.content.Context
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
import com.harmonichq.ui.theme.HarmonicColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneId
import kotlin.math.roundToInt

/** The standing notification's words, colours, age, keys and views, by Now's rules. Every reading here is made up. */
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

    /** The colour of [cs] at the start of [part]. */
    private fun colorOf(cs: CharSequence, part: String): Int {
        val at = cs.indexOf(part)
        assertTrue("$part in $cs", at >= 0)
        val spans = (cs as Spanned).getSpans(at, at + part.length, ForegroundColorSpan::class.java)
        return spans.single().foregroundColor
    }

    private fun assertColor(expected: Color, actual: Int) = assertEquals(expected.toArgb(), actual)

    @Test fun `in range, its number is plain and its arrow green, with On board`() {
        val g = glance(day(140, Trend.FORTY_FIVE_UP))
        assertEquals("140 ↗", g.title.toString())
        assertColor(HarmonicColors.Ink, colorOf(g.title, "140"))
        assertColor(HarmonicColors.InRangeLine, colorOf(g.title, "↗"))
        assertEquals("On board 2.45 U", g.text.toString())
        assertEquals(NOW_MS - 3 * 60_000L, g.whenMs)
    }

    @Test fun `a low reading's number and arrow are in GlucoseLow`() {
        val g = glance(one(62))
        assertColor(HarmonicColors.GlucoseLow, colorOf(g.title, "62"))
        assertColor(HarmonicColors.GlucoseLow, colorOf(g.title, "→"))
    }

    @Test fun `a high reading's number and arrow are in GlucoseHigh`() {
        val g = glance(one(250))
        assertColor(HarmonicColors.GlucoseHigh, colorOf(g.title, "250"))
        assertColor(HarmonicColors.GlucoseHigh, colorOf(g.title, "→"))
    }

    @Test fun `Dexcom's LOW reads under 40 in GlucoseLow`() {
        val g = glance(one(null, bound = Bound.BELOW))
        assertColor(HarmonicColors.GlucoseLow, colorOf(g.title, "<40"))
    }

    @Test fun `Dexcom's HIGH reads over 400 in GlucoseHigh`() {
        val g = glance(one(null, bound = Bound.ABOVE))
        assertColor(HarmonicColors.GlucoseHigh, colorOf(g.title, ">400"))
    }

    @Test fun `a reading 20 minutes old is in Meta, with its time for the age`() {
        val g = glance(one(140, agoMs = 20 * 60_000L))
        assertColor(HarmonicColors.Meta, colorOf(g.title, "140"))
        assertColor(HarmonicColors.Meta, colorOf(g.title, "→"))
        assertEquals(NOW_MS - 20 * 60_000L, g.whenMs)
    }

    @Test fun `a reading 40 minutes old is No reading in amber, with no age`() {
        val g = glance(one(140, agoMs = 40 * 60_000L))
        assertEquals("No reading", g.title.toString())
        assertColor(HarmonicColors.Amber, colorOf(g.title, "No reading"))
        assertNull(g.whenMs)
    }

    @Test fun `no readings at all is No reading in amber, with no age`() {
        val g = glance(emptyList())
        assertEquals("No reading", g.title.toString())
        assertColor(HarmonicColors.Amber, colorOf(g.title, "No reading"))
        assertNull(g.whenMs)
    }

    @Test fun `with no trend there is no arrow`() {
        assertEquals("140", glance(one(140, trend = null)).title.toString())
    }

    @Test fun `with the pump not connected it says so in amber, and the reading still shows`() {
        val g = glance(day(140, Trend.FORTY_FIVE_UP), connected = false)
        assertEquals("Pump not connected", g.text.toString())
        assertColor(HarmonicColors.Amber, colorOf(g.text!!, "Pump not connected"))
        assertEquals(glance(day(140, Trend.FORTY_FIVE_UP)).title.toString(), g.title.toString())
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

    @Test fun `the chart is 304 by 116 dp at the phone's density`() {
        val chart = glance().chart(context)
        assertEquals((304 * 2.625).roundToInt(), chart.width)
        assertEquals((116 * 2.625).roundToInt(), chart.height)
    }

    private fun applied(g: StatusGlance): View {
        val parent = FrameLayout(context)
        val v = g.expanded(context, g.chart(context)).apply(context, parent)
        parent.addView(v)
        val dp = context.resources.displayMetrics.density
        parent.measure(
            View.MeasureSpec.makeMeasureSpec((304 * dp).roundToInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        parent.layout(0, 0, parent.measuredWidth, parent.measuredHeight)
        return v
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
        assertEquals(listOf("140 ↗", "On board", "2.45", " U"), v.shownWords())
    }

    @Test fun `expanded, with no reading, shows No reading under the dashes`() {
        val v = applied(glance(emptyList()))
        assertEquals(listOf("No reading", "On board", "2.45", " U"), v.shownWords())
        assertEquals(View.VISIBLE, v.findViewById<View>(R.id.status_dash_1).visibility)
    }

    @Test fun `expanded, with the pump not connected, says so in On board's place`() {
        val v = applied(glance(connected = false))
        assertEquals(listOf("140 ↗", "Pump not connected"), v.shownWords())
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
