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
 * [shape]'s size at the context's density, for a notification's RemoteViews, in [palette]'s
 * colours on a transparent ground, so the card's own colour shows through. The collapsed card's
 * sparkline is [Shape.Small]: the same dots and lines, smaller, with no numbers or times.
 */
internal class StatusChart(
    private val model: NowModel,
    private val hours: Int,
    private val palette: CardPalette,
    private val shape: Shape = Shape.Big,
) {
    /** A chart's size in dp, its dots' and rings' sizes, and whether it carries numbers and times. */
    class Shape(val widthDp: Int, val heightDp: Int, val labels: Boolean, val dot: Float, val newest: Float, val ringStroke: Float, val halo: Float) {
        companion object {
            /** The expanded view's chart: its content width on a 360 dp phone, and 116 dp tall. */
            val Big = Shape(widthDp = 304, heightDp = 116, labels = true, dot = 2.6f, newest = 4f, ringStroke = 2.4f, halo = 7.5f)

            /** The collapsed card's sparkline, within the 48 dp Android gives a collapsed custom view. */
            val Small = Shape(widthDp = 140, heightDp = 40, labels = false, dot = 1.7f, newest = 2.8f, ringStroke = 1.6f, halo = 5f)
        }
    }

    fun draw(context: Context): Bitmap {
        val metrics = context.resources.displayMetrics
        val dp = metrics.density
        val w = shape.widthDp * dp
        val h = shape.heightDp * dp
        val bitmap = Bitmap.createBitmap(w.roundToInt(), h.roundToInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val state = model.state
        val end = state.nowMs
        val start = end - hours * 3_600_000L
        val x1 = if (shape.labels) w - 34 * dp else w - (shape.halo + 1) * dp
        val y0 = if (shape.labels) 8 * dp else (shape.halo + 1) * dp
        val y1 = if (shape.labels) h - 22 * dp else h - (shape.halo + 1) * dp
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
        val target = if (shape.labels) dotted(palette.targetLine.toArgb(), 1.5f, 5f) else dotted(palette.targetLine.toArgb(), 1.2f, 3.5f)
        label.textAlign = Paint.Align.RIGHT
        for (g in listOf(180, 70)) {
            canvas.drawLine(0f, y(g), if (shape.labels) x1 + 4 * dp else w, y(g), target)
            if (shape.labels) canvas.drawText(g.toString(), w, y(g) + 4 * dp, label)
        }

        // A dot per reading, none joined, so a gap draws nothing.
        val latest = model.latest
        for (r in state.readings) {
            if (r === latest || r.timeMs !in start..end) continue
            fill.color = rangeColor(r, palette).toArgb()
            canvas.drawCircle(x(r.timeMs), y(chartValue(r)), shape.dot * dp, fill)
            if (palette.highOutline != null && NowModel.rangeOf(r) == Level.High) {
                ring.color = palette.highOutline.toArgb()
                ring.strokeWidth = 0.5f * dp
                canvas.drawCircle(x(r.timeMs), y(chartValue(r)), shape.dot * dp, ring)
            }
        }

        // The newest reading, and with an old one, the trail to now.
        if (latest != null && latest.timeMs >= start) {
            val px = x(latest.timeMs)
            val py = y(chartValue(latest))
            val c = rangeColor(latest, palette)
            if (model.level == Level.Old || model.level == Level.None) {
                val n = shape.newest
                fill.color = c.toArgb()
                canvas.drawCircle(px, py, n * dp, fill)
                if (px + 2.5f * n * dp < x1 - 2 * n * dp) {
                    val trail = if (shape.labels) dotted(palette.meta.toArgb(), 2.2f, 6f) else dotted(palette.meta.toArgb(), 1.6f, 4f)
                    canvas.drawLine(px + 2.5f * n * dp, py, x1 - 2 * n * dp, py, trail)
                }
                ring.color = palette.meta.toArgb()
                ring.strokeWidth = n / 2 * dp
                canvas.drawCircle(x1, py, n * dp, ring)
            } else {
                fill.color = c.copy(alpha = 0.28f).toArgb()
                canvas.drawCircle(px, py, shape.halo * dp, fill)
                fill.color = android.graphics.Color.WHITE
                canvas.drawCircle(px, py, shape.newest * dp, fill)
                ring.color = c.toArgb()
                ring.strokeWidth = shape.ringStroke * dp
                canvas.drawCircle(px, py, shape.newest * dp, ring)
            }
        }

        // Four times, the last at now.
        if (shape.labels) for (i in 0..3) {
            val t = start + (end - start) * i / 3
            label.textAlign = if (i == 0) Paint.Align.LEFT else Paint.Align.CENTER
            canvas.drawText(NowModel.at(t, state), if (i == 0) 0f else x(t), h - 5 * dp, label)
        }
        return bitmap
    }
}
