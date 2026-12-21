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
    private fun applied(g: StatusGlance, night: Boolean = true): View = shown(g.expanded(context, g.charts(context)), night, widthDp = 304)

    /**
     * The collapsed view as Android shows it, [night] as [applied]: in 212 dp, the content width a
     * decorated custom view gets collapsed on a 360 dp phone (the card less Android's 72 dp start
     * and its expander), and the 48 dp Android gives it.
     */
    private fun collapsed(g: StatusGlance, night: Boolean = true): View = shown(g.collapsed(context, g.charts(context)), night, widthDp = 212, heightDp = 48)

    private fun shown(views: android.widget.RemoteViews, night: Boolean, widthDp: Int, heightDp: Int? = null): View {
        val config = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        }
        val shade = context.createConfigurationContext(config)
        val parent = FrameLayout(shade)
        val v = views.apply(shade, parent)
        parent.addView(v)
        val dp = context.resources.displayMetrics.density
        parent.measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * dp).roundToInt(), View.MeasureSpec.EXACTLY),
            heightDp?.let { View.MeasureSpec.makeMeasureSpec((it * dp).roundToInt(), View.MeasureSpec.AT_MOST) }
                ?: View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        parent.layout(0, 0, parent.measuredWidth, parent.measuredHeight)
        return v
    }

    private fun View.color(id: Int) = findViewById<TextView>(id).currentTextColor

    /** The colour of the chip behind the number and arrow, or null with none. */
    private fun View.chip(): Int? =
        (findViewById<View>(R.id.status_reading).background as? android.graphics.drawable.GradientDrawable)?.color?.defaultColor

    /** The number and arrow in [text], on a chip of [chip] or on none. */
    private fun assertNumber(v: View, chip: Color?, text: Color) {
        assertEquals(chip?.toArgb(), v.chip())
        assertColor(text, v.color(R.id.status_number))
        assertColor(text, v.color(R.id.status_arrow))
    }

    @Test fun `in range, the number and arrow are plain ink in each theme, with On board`() {
        val g = glance(day(140, Trend.FORTY_FIVE_UP))
        assertEquals("140 ↗", g.title.toString())
        assertEquals("On board 2.45 U", g.text.toString())
        assertEquals(NOW_MS - 3 * 60_000L, g.whenMs)
        for ((night, p) in listOf(false to CardPalette.Light, true to CardPalette.Dark)) {
            val v = applied(g, night)
            assertNumber(v, chip = null, text = p.ink)
            assertColor(p.meta, v.color(R.id.status_on_board_label))
            assertColor(p.ink, v.color(R.id.status_on_board_value))
            assertColor(p.meta, v.color(R.id.status_on_board_units))
        }
    }

    @Test fun `a low reading's number and arrow are white on Dexcom's red chip in each theme`() {
        for (night in listOf(false, true)) {
            assertNumber(applied(glance(one(62)), night), chip = CardPalette.LowChip, text = CardPalette.OnLowChip)
        }
    }

    @Test fun `a high reading's number and arrow are black on Dexcom's yellow chip in each theme`() {
        for (night in listOf(false, true)) {
            assertNumber(applied(glance(one(250)), night), chip = CardPalette.HighChip, text = CardPalette.OnHighChip)
        }
    }

    @Test fun `Dexcom's LOW reads under 40 on the low chip, and HIGH over 400 on the high chip`() {
        assertEquals("<40 →", glance(one(null, bound = Bound.BELOW)).title.toString())
        assertEquals(">400 →", glance(one(null, bound = Bound.ABOVE)).title.toString())
        assertNumber(applied(glance(one(null, bound = Bound.BELOW)), night = false), chip = CardPalette.LowChip, text = CardPalette.OnLowChip)
        assertNumber(applied(glance(one(null, bound = Bound.ABOVE)), night = false), chip = CardPalette.HighChip, text = CardPalette.OnHighChip)
    }

    @Test fun `a reading 20 minutes old is in each theme's Meta, with its time for the age`() {
        val g = glance(one(140, agoMs = 20 * 60_000L))
        assertEquals(NOW_MS - 20 * 60_000L, g.whenMs)
        for ((night, p) in listOf(false to CardPalette.Light, true to CardPalette.Dark)) {
            assertNumber(applied(g, night), chip = null, text = p.meta)
        }
    }

    @Test fun `a reading 40 minutes old is No reading in each theme's ink, with no age`() {
        val g = glance(one(140, agoMs = 40 * 60_000L))
        assertEquals("No reading", g.title.toString())
        assertNull(g.whenMs)
        for ((night, p) in listOf(false to CardPalette.Light, true to CardPalette.Dark)) {
            assertColor(p.ink, applied(g, night).color(R.id.status_no_reading))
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

    @Test fun `with the pump not connected it says so in each theme's ink, and the reading still shows`() {
        val g = glance(day(140, Trend.FORTY_FIVE_UP), connected = false)
        assertEquals("Pump not connected", g.text.toString())
        assertEquals(glance(day(140, Trend.FORTY_FIVE_UP)).title.toString(), g.title.toString())
        for ((night, p) in listOf(false to CardPalette.Light, true to CardPalette.Dark)) {
            assertColor(p.ink, applied(g, night).color(R.id.status_not_connected))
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

    @Test fun `the collapsed sparklines are 140 by 40 dp at the phone's density`() {
        val charts = glance().charts(context)
        for (chart in listOf(charts.smallLight, charts.smallDark)) {
            assertEquals((140 * 2.625).roundToInt(), chart.width)
            assertEquals((40 * 2.625).roundToInt(), chart.height)
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE) // so the sparklines are really drawn and can differ
    @Test fun `collapsed, a light card shows the light sparkline and a dark card the dark one`() {
        val g = glance(day(140, Trend.FORTY_FIVE_UP))
        val charts = g.charts(context)
        assertTrue("light card", collapsed(g, night = false).chart().sameAs(charts.smallLight))
        assertTrue("dark card", collapsed(g, night = true).chart().sameAs(charts.smallDark))
        assertTrue("the two sparklines differ", !charts.smallLight.sameAs(charts.smallDark))
    }

    @Test fun `collapsed, in range, shows the number and arrow in each theme's ink, and no On board`() {
        val g = glance(day(140, Trend.FORTY_FIVE_UP))
        for ((night, palette) in listOf(false to CardPalette.Light, true to CardPalette.Dark)) {
            val v = collapsed(g, night)
            assertEquals(listOf("140", " ↗"), v.shownWords())
            assertNumber(v, chip = null, text = palette.ink)
            assertEquals("Glucose, 3 hours", v.findViewById<ImageView>(R.id.status_chart).contentDescription)
        }
    }

    @Test fun `collapsed, a high reading is on the yellow chip and a low one on the red, in each theme`() {
        for (night in listOf(false, true)) {
            assertNumber(collapsed(glance(one(250)), night), chip = CardPalette.HighChip, text = CardPalette.OnHighChip)
            assertNumber(collapsed(glance(one(60)), night), chip = CardPalette.LowChip, text = CardPalette.OnLowChip)
        }
    }

    @Test fun `collapsed, a reading 20 minutes old is in each theme's Meta`() {
        for ((night, palette) in listOf(false to CardPalette.Light, true to CardPalette.Dark)) {
            val v = collapsed(glance(one(140, agoMs = 20 * 60_000L)), night)
            assertEquals("140", v.shownWords().first())
            assertNumber(v, chip = null, text = palette.meta)
        }
    }

    @Test fun `collapsed, with no reading, shows dashes over No reading in each theme's ink`() {
        for ((night, palette) in listOf(false to CardPalette.Light, true to CardPalette.Dark)) {
            val v = collapsed(glance(one(140, agoMs = 40 * 60_000L)), night)
            assertEquals(listOf("No reading"), v.shownWords())
            assertEquals(View.VISIBLE, v.findViewById<View>(R.id.status_dash_1).visibility)
            assertColor(palette.ink, v.color(R.id.status_no_reading))
        }
    }

    @Test fun `collapsed, with the pump not connected, says so under the number in each theme's ink`() {
        for ((night, palette) in listOf(false to CardPalette.Light, true to CardPalette.Dark)) {
            val v = collapsed(glance(connected = false), night)
            assertEquals(listOf("140", " ↗", "Pump not connected"), v.shownWords())
            assertColor(palette.ink, v.color(R.id.status_not_connected))
        }
    }

    @Test fun `collapsed, nothing is cut off in Android's 48 dp, even with no reading and the pump not connected`() {
        val dp = context.resources.displayMetrics.density
        for (g in listOf(glance(), glance(connected = false), glance(one(250), connected = false), glance(one(140, agoMs = 40 * 60_000L), connected = false))) {
            val v = collapsed(g) as android.view.ViewGroup
            assertTrue("${v.measuredHeight / dp} dp", v.measuredHeight <= (48 * dp).roundToInt())
            for (i in 0 until v.childCount) {
                val child = v.getChildAt(i)
                child.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                assertTrue("child $i wants ${child.measuredHeight / dp} dp", child.measuredHeight <= (48 * dp).roundToInt())
            }
        }
    }
}
