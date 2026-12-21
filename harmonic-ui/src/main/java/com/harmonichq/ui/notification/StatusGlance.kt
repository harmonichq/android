package com.harmonichq.ui.notification

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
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
import com.harmonichq.ui.theme.HarmonicColors
import java.time.ZoneId

/**
 * What the standing notification shows, by Now's rules: the reading's number and arrow in Now's
 * colours, On board or "Pump not connected", the reading's time for Android's age, and, expanded,
 * the last [HOURS] hours as dots between the 70 and 180 lines. [readings] are the feed's since
 * [since]; [onBoard] is in units, null before the pump has given one.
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

    /** The number and arrow in Now's colours, or with no reading, Now's amber "No reading". */
    val title: CharSequence = if (none || latest == null) {
        colored(model.ageText, HarmonicColors.Amber)
    } else {
        SpannableStringBuilder().apply {
            append(colored(NowModel.numberOf(latest), model.numberColor))
            if (arrow != null) append(" ").append(colored(arrow, model.arrowColor))
        }
    }

    /** "On board 2.45 U", amber "Pump not connected", or nothing before the pump has given On board. */
    val text: CharSequence? = when {
        !pumpConnected -> colored(PUMP_NOT_CONNECTED, HarmonicColors.Amber)
        onBoardText == null -> null
        else -> SpannableStringBuilder("$ON_BOARD ").apply {
            val from = length
            append("$onBoardText $UNITS")
            setSpan(StyleSpan(Typeface.BOLD), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** The newest reading's time, for Android's age; null with no reading. */
    val whenMs: Long? = if (none) null else latest?.timeMs

    /** The card's colour, Now's Surface, as ARGB. */
    val color: Int = HarmonicColors.Surface.toArgb()

    /** What the chart's picture depends on: when it changes, the chart is drawn again. */
    val chartKey: ChartKey = ChartKey(latest?.timeMs, model.level.name)

    /** What the notification shows: when it changes, the notification is posted again. */
    val key: StatusKey = StatusKey(latest?.timeMs, model.level.name, onBoardText, pumpConnected)

    /** The chart, at the context's density, ending now. */
    fun chart(context: Context): Bitmap = StatusChart(model, HOURS).draw(context)

    /** The expanded view: the number row over [chart]. */
    fun expanded(context: Context, chart: Bitmap): RemoteViews = RemoteViews(context.packageName, R.layout.status_expanded).apply {
        setInt(R.id.status_root, "setBackgroundColor", color)
        setViewVisibility(R.id.status_number, if (none) View.GONE else View.VISIBLE)
        setViewVisibility(R.id.status_none, if (none) View.VISIBLE else View.GONE)
        if (!none) {
            setTextViewText(R.id.status_number, title)
            setTextColor(R.id.status_number, model.numberColor.toArgb())
        } else {
            setInt(R.id.status_dash_1, "setColorFilter", HarmonicColors.Amber.toArgb())
            setInt(R.id.status_dash_2, "setColorFilter", HarmonicColors.Amber.toArgb())
            setTextViewText(R.id.status_no_reading, model.ageText)
            setTextColor(R.id.status_no_reading, HarmonicColors.Amber.toArgb())
        }

        setViewVisibility(R.id.status_not_connected, if (pumpConnected) View.GONE else View.VISIBLE)
        setViewVisibility(R.id.status_on_board, if (pumpConnected && onBoardText != null) View.VISIBLE else View.GONE)
        setTextViewText(R.id.status_not_connected, PUMP_NOT_CONNECTED)
        setTextColor(R.id.status_not_connected, HarmonicColors.Amber.toArgb())
        setTextViewText(R.id.status_on_board_label, ON_BOARD)
        setTextColor(R.id.status_on_board_label, HarmonicColors.Meta.toArgb())
        setTextViewText(R.id.status_on_board_value, onBoardText.orEmpty())
        setTextColor(R.id.status_on_board_value, HarmonicColors.Ink.toArgb())
        setTextViewText(R.id.status_on_board_units, " $UNITS")
        setTextColor(R.id.status_on_board_units, HarmonicColors.Meta.toArgb())

        setImageViewBitmap(R.id.status_chart, chart)
        setContentDescription(R.id.status_chart, chartDescription(HOURS))
    }

    companion object {
        /** The chart's span. */
        const val HOURS = 3

        /** The first reading time the chart uses, for [nowMs]: [HOURS] back, and a gap before that for its y range. */
        fun since(nowMs: Long): Long = nowMs - HOURS * 3_600_000L - GAP_MS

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

        private fun colored(s: String, c: Color): CharSequence =
            SpannableStringBuilder(s).apply { setSpan(ForegroundColorSpan(c.toArgb()), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }
}

/** What [StatusGlance.chart] draws from: the newest reading's time and its level. */
data class ChartKey(val newestMs: Long?, val level: String)

/** What the notification shows: the newest reading's time and level, On board as shown, and the pump's connection. */
data class StatusKey(val newestMs: Long?, val level: String, val onBoard: String?, val connected: Boolean)
