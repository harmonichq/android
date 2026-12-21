package com.harmonichq.ui.notification

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.ui.R
import com.harmonichq.ui.now.GAP_MS
import com.harmonichq.ui.now.Level
import com.harmonichq.ui.now.NowModel
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.chartDescription
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.theme.CardPalette
import kotlin.math.roundToInt
import java.time.ZoneId

/**
 * What the standing notification shows, by Now's rules: the reading's number and arrow, On board or
 * "Pump not connected", the reading's time for Android's age, and the last [HOURS] hours as dots
 * between the 70 and 180 lines: a sparkline collapsed, the chart expanded. The card is Android's own, light or dark with the phone's
 * theme; both views' words and charts take [CardPalette.Light] or [CardPalette.Dark] to
 * match. [readings] are the feed's since [since]; [onBoard] is in units, null before the pump has
 * given one.
 */
class StatusGlance(
    readings: List<GlucoseReading>,
    onBoard: Double?,
    private val pumpConnected: Boolean,
    private val nowMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    private val model = NowModel(NowState(nowMs = nowMs, zone = zone, readings = readings), PumpStatus(connected = pumpConnected, onBoard = onBoard))
    private val latest = model.latest
    private val none = model.level == Level.None
    private val onBoardText = onBoard?.let { NowModel.decimal(it, 2) }
    private val arrow = arrowGlyph(NowModel.arrowDegrees(latest?.trend))

    // Android draws a standard template's title and text in its own colours (on Android 17 it drops
    // every span), so the collapsed line carries no colour of its own.
    /** The number and arrow, or with no reading, "No reading". */
    val title: CharSequence = if (none || latest == null) model.ageText else NowModel.numberOf(latest) + (arrow?.let { " $it" } ?: "")

    /** "On board 2.45 U", "Pump not connected", or nothing before the pump has given On board. */
    val text: CharSequence? = when {
        !pumpConnected -> PUMP_NOT_CONNECTED
        onBoardText == null -> null
        else -> SpannableStringBuilder("$ON_BOARD ").apply {
            val from = length
            append("$onBoardText $UNITS")
            setSpan(StyleSpan(Typeface.BOLD), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** The newest reading's time, for Android's age; null with no reading. */
    val whenMs: Long? = if (none) null else latest?.timeMs

    /** What the chart's picture depends on: when it changes, the chart is drawn again. */
    val chartKey: ChartKey = ChartKey(latest?.timeMs, model.level.name)

    /** What the notification shows: when it changes, the notification is posted again. */
    val key: StatusKey = StatusKey(latest?.timeMs, model.level.name, onBoardText, pumpConnected)

    /** The chart and the collapsed card's sparkline, each in both themes' colours, at the context's density, ending now. */
    fun charts(context: Context): StatusCharts = StatusCharts(
        light = StatusChart(model, HOURS, CardPalette.Light).draw(context),
        dark = StatusChart(model, HOURS, CardPalette.Dark).draw(context),
        smallLight = StatusChart(model, HOURS, CardPalette.Light, StatusChart.Shape.Small).draw(context),
        smallDark = StatusChart(model, HOURS, CardPalette.Dark, StatusChart.Shape.Small).draw(context),
    )

    /**
     * The collapsed card: the number and arrow, or dashes over "No reading", with "Pump not
     * connected" under them when it is, beside the sparkline. Its colours follow the theme as
     * [expanded]'s do.
     */
    fun collapsed(context: Context, charts: StatusCharts): RemoteViews = RemoteViews(context.packageName, R.layout.status_collapsed).apply {
        reading(context)
        // Android gives the row 48 dp whatever the phone's font size. Above the usual size the
        // number and the warning under it cannot both fit, so the warning yields (expanded still
        // shows it), and the number grows only so far.
        val fontScale = context.resources.configuration.fontScale
        if (fontScale > 1f) setViewVisibility(R.id.status_not_connected_row, View.GONE)
        val numberDp = minOf(24 * fontScale, MAX_COLLAPSED_NUMBER_DP)
        setTextViewTextSize(R.id.status_number, TypedValue.COMPLEX_UNIT_DIP, numberDp)
        setTextViewTextSize(R.id.status_arrow, TypedValue.COMPLEX_UNIT_DIP, numberDp)
        chart(context, charts.smallLight, charts.smallDark)
    }

    /**
     * The expanded view: the number row over the chart, on Android's card. From Android 12 each
     * colour and the chart carry both themes, and Android picks by the theme the card is drawn in;
     * before that they are picked by [context]'s theme now, so a theme change needs a new post.
     */
    fun expanded(context: Context, charts: StatusCharts): RemoteViews = RemoteViews(context.packageName, R.layout.status_expanded).apply {
        reading(context)
        // The number and the warning beside it share one row: above the usual font size each grows
        // only so far, so the whole number still shows.
        val fontScale = context.resources.configuration.fontScale
        val numberDp = minOf(34 * fontScale, MAX_EXPANDED_NUMBER_DP)
        setTextViewTextSize(R.id.status_number, TypedValue.COMPLEX_UNIT_DIP, numberDp)
        setTextViewTextSize(R.id.status_arrow, TypedValue.COMPLEX_UNIT_DIP, numberDp)
        setTextViewTextSize(R.id.status_not_connected, TypedValue.COMPLEX_UNIT_DIP, minOf(14 * fontScale, MAX_EXPANDED_WARNING_DP))
        setViewVisibility(R.id.status_on_board, if (pumpConnected && onBoardText != null) View.VISIBLE else View.GONE)
        setTextViewText(R.id.status_on_board_label, ON_BOARD)
        color(context, R.id.status_on_board_label, "setTextColor") { it.meta }
        setTextViewText(R.id.status_on_board_value, onBoardText.orEmpty())
        color(context, R.id.status_on_board_value, "setTextColor") { it.ink }
        setTextViewText(R.id.status_on_board_units, " $UNITS")
        color(context, R.id.status_on_board_units, "setTextColor") { it.meta }
        chart(context, charts.light, charts.dark)
    }

    private fun night(context: Context) =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    /** Sets [id]'s colour by [method]: both themes' from Android 12, before that [context]'s theme's. */
    private fun RemoteViews.color(context: Context, id: Int, method: String, of: (CardPalette) -> Color) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setColorInt(id, method, of(CardPalette.Light).toArgb(), of(CardPalette.Dark).toArgb())
        else setInt(id, method, of(if (night(context)) CardPalette.Dark else CardPalette.Light).toArgb())

    /** The chart, [light] or [dark] by the card's theme as [color] picks. */
    private fun RemoteViews.chart(context: Context, light: Bitmap, dark: Bitmap) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            setIcon(R.id.status_chart, "setImageIcon", Icon.createWithBitmap(light), Icon.createWithBitmap(dark))
        } else {
            setImageViewBitmap(R.id.status_chart, if (night(context)) dark else light)
        }
        setContentDescription(R.id.status_chart, chartDescription(HOURS))
    }

    /** What both views show alike: the number and arrow or No reading, and "Pump not connected". */
    private fun RemoteViews.reading(context: Context) {
        fun color(id: Int, method: String, of: (CardPalette) -> Color) = color(context, id, method, of)
        setViewVisibility(R.id.status_reading, if (none) View.GONE else View.VISIBLE)
        setViewVisibility(R.id.status_none, if (none) View.VISIBLE else View.GONE)
        if (!none && latest != null) {
            setTextViewText(R.id.status_number, NowModel.numberOf(latest))
            setViewVisibility(R.id.status_arrow, if (arrow == null) View.GONE else View.VISIBLE)
            setTextViewText(R.id.status_arrow, " ${arrow.orEmpty()}")
            // As Dexcom draws them: high and low on a filled chip, the same in both themes; in range
            // plain ink and Old grey, each the card's theme's.
            val chip = when (model.level) {
                Level.High -> CardPalette.HighChip to CardPalette.OnHighChip
                Level.Low -> CardPalette.LowChip to CardPalette.OnLowChip
                else -> null
            }
            // Cleared first: SystemUI applies an update onto the views it shows, so an earlier
            // reading's chip would otherwise stay.
            setInt(R.id.status_reading, "setBackgroundResource", 0)
            val dp = context.resources.displayMetrics.density
            if (chip != null) {
                // From Android 12 the rounded chip, tinted; before that a plain one of the same colour.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setInt(R.id.status_reading, "setBackgroundResource", R.drawable.status_chip)
                    setColorStateList(R.id.status_reading, "setBackgroundTintList", ColorStateList.valueOf(chip.first.toArgb()))
                } else {
                    setInt(R.id.status_reading, "setBackgroundColor", chip.first.toArgb())
                }
                // Sideways only: the chip must not make the number taller, or the collapsed row's
                // 48 dp cuts off "Pump not connected" under it.
                setViewPadding(R.id.status_reading, (8 * dp).roundToInt(), 0, (8 * dp).roundToInt(), 0)
                setTextColor(R.id.status_number, chip.second.toArgb())
                setTextColor(R.id.status_arrow, chip.second.toArgb())
            } else {
                setViewPadding(R.id.status_reading, 0, 0, 0, 0)
                color(R.id.status_number, "setTextColor") { if (model.level == Level.InRange) it.ink else it.meta }
                color(R.id.status_arrow, "setTextColor") { if (model.level == Level.InRange) it.ink else it.meta }
            }
        } else {
            color(R.id.status_dash_1, "setColorFilter") { it.ink }
            color(R.id.status_dash_2, "setColorFilter") { it.ink }
            setTextViewText(R.id.status_no_reading, model.ageText)
            color(R.id.status_no_reading, "setTextColor") { it.ink }
            setInt(R.id.status_no_reading_dot, "setColorFilter", CardPalette.Warning.toArgb())
        }
        setInt(R.id.status_not_connected_dot, "setColorFilter", CardPalette.Warning.toArgb())

        setViewVisibility(R.id.status_not_connected_row, if (pumpConnected) View.GONE else View.VISIBLE)
        setTextViewText(R.id.status_not_connected, PUMP_NOT_CONNECTED)
        color(R.id.status_not_connected, "setTextColor") { it.ink }
    }

    companion object {
        /** The chart's span. */
        const val HOURS = 3

        /** The first reading time the chart uses, for [nowMs]: [HOURS] back, and a gap before that for its y range. */
        fun since(nowMs: Long): Long = nowMs - HOURS * 3_600_000L - GAP_MS

        /** The collapsed number's largest size: its arrow glyph, a third taller, still fits 48 dp. */
        private const val MAX_COLLAPSED_NUMBER_DP = 32f

        /** The expanded number's and warning's largest sizes, which still fit side by side in 291 dp. */
        private const val MAX_EXPANDED_NUMBER_DP = 44f
        private const val MAX_EXPANDED_WARNING_DP = 18f

        private const val ON_BOARD = "On board"
        private const val UNITS = "U"
        private const val PUMP_NOT_CONNECTED = "Pump not connected"

        /** Now's arrow as a text glyph, by its turn: a standard template's title holds only text. */
        private fun arrowGlyph(degrees: Float?): String? = when (degrees) {
            -90f -> "↑"
            -45f -> "↗"
            0f -> "→"
            45f -> "↘"
            90f -> "↓"
            else -> null
        }
    }
}

/** The expanded chart and the collapsed sparkline, each drawn for a light card and for a dark one. */
class StatusCharts(val light: Bitmap, val dark: Bitmap, val smallLight: Bitmap, val smallDark: Bitmap) {
    /** Every bitmap, for their bytes. */
    val all: List<Bitmap> get() = listOf(light, dark, smallLight, smallDark)
}

/** What [StatusGlance.charts] draws from: the newest reading's time and its level. */
data class ChartKey(val newestMs: Long?, val level: String)

/** What the notification shows: the newest reading's time and level, On board as shown, and the pump's connection. */
data class StatusKey(val newestMs: Long?, val level: String, val onBoard: String?, val connected: Boolean)
