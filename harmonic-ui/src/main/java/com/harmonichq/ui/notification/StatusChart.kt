package com.harmonichq.ui.notification

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.util.TypedValue
import androidx.compose.ui.graphics.toArgb
import com.harmonichq.ui.R
import com.harmonichq.ui.now.Level
import com.harmonichq.ui.now.NowModel
import com.harmonichq.ui.now.chartRange
import com.harmonichq.ui.now.chartValue
import com.harmonichq.ui.now.rangeColor
import com.harmonichq.ui.theme.CardPalette
import kotlin.math.roundToInt

/**
 * The notification's chart: the last [hours] to now as dots coloured by range, between the 70 and
 * 180 lines, with four times along the bottom. The newest reading is Now's ring; once it is old, a
 * solid dot and a dotted trail to a hollow ring at now, as Now draws it. Drawn on a bitmap of
 * [WIDTH_DP] × [HEIGHT_DP] at the context's density, for a notification's RemoteViews, in [palette]'s
 * colours on a transparent ground, so the card's own colour shows through.
 */
internal class StatusChart(private val model: NowModel, private val hours: Int, private val palette: CardPalette) {
    fun draw(context: Context): Bitmap {
        val metrics = context.resources.displayMetrics
        val dp = metrics.density
        val w = WIDTH_DP * dp
        val h = HEIGHT_DP * dp
        val bitmap = Bitmap.createBitmap((WIDTH_DP * dp).roundToInt(), (HEIGHT_DP * dp).roundToInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val state = model.state
        val end = state.nowMs
        val start = end - hours * 3_600_000L
        val x1 = w - 34 * dp
        val y0 = 8 * dp
        val y1 = h - 22 * dp
        val (lo, hi) = chartRange(state.readings, start, end)
        fun x(t: Long) = x1 * (t - start) / (end - start).toFloat()
        fun y(g: Number) = y1 - (g.toFloat() - lo) / (hi - lo) * (y1 - y0)

        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = context.resources.getFont(R.font.inter_regular)
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, metrics)
            color = palette.meta.toArgb()
            fontFeatureSettings = "tnum"
        }
        fun dotted(color: Int, width: Float, gap: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = width * dp
            strokeCap = Paint.Cap.ROUND
            pathEffect = DashPathEffect(floatArrayOf(0.01f, gap * dp), 0f)
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

        // The 70 and 180 lines and their numbers.
        val target = dotted(palette.targetLine.toArgb(), 1.5f, 5f)
        label.textAlign = Paint.Align.RIGHT
        for (g in listOf(180, 70)) {
            canvas.drawLine(0f, y(g), x1 + 4 * dp, y(g), target)
            canvas.drawText(g.toString(), w, y(g) + 4 * dp, label)
        }

        // A dot per reading, none joined, so a gap draws nothing.
        val latest = model.latest
        for (r in state.readings) {
            if (r === latest || r.timeMs !in start..end) continue
            fill.color = rangeColor(r, palette).toArgb()
            canvas.drawCircle(x(r.timeMs), y(chartValue(r)), 2.6f * dp, fill)
        }

        // The newest reading, and with an old one, the trail to now.
        if (latest != null && latest.timeMs >= start) {
            val px = x(latest.timeMs)
            val py = y(chartValue(latest))
            val c = rangeColor(latest, palette)
            if (model.level == Level.Old || model.level == Level.None) {
                fill.color = c.toArgb()
                canvas.drawCircle(px, py, 4 * dp, fill)
                if (px + 10 * dp < x1 - 8 * dp) {
                    canvas.drawLine(px + 10 * dp, py, x1 - 8 * dp, py, dotted(palette.meta.toArgb(), 2.2f, 6f))
                }
                ring.color = palette.meta.toArgb()
                ring.strokeWidth = 2 * dp
                canvas.drawCircle(x1, py, 4 * dp, ring)
            } else {
                fill.color = c.copy(alpha = 0.28f).toArgb()
                canvas.drawCircle(px, py, 7.5f * dp, fill)
                fill.color = android.graphics.Color.WHITE
                canvas.drawCircle(px, py, 4 * dp, fill)
                ring.color = c.toArgb()
                ring.strokeWidth = 2.4f * dp
                canvas.drawCircle(px, py, 4 * dp, ring)
            }
        }

        // Four times, the last at now.
        for (i in 0..3) {
            val t = start + (end - start) * i / 3
            label.textAlign = if (i == 0) Paint.Align.LEFT else Paint.Align.CENTER
            canvas.drawText(NowModel.at(t, state), if (i == 0) 0f else x(t), h - 5 * dp, label)
        }
        return bitmap
    }

    companion object {
        /** The expanded view's content width on a 360 dp phone, and the chart's height. */
        const val WIDTH_DP = 304
        const val HEIGHT_DP = 116
    }
}
