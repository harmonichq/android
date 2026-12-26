package com.harmonichq.ui.insights

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.Inter

/** The dotted target lines at 70 and 180. */
private val Target = Color(0xFF7EC476).copy(alpha = 0.6f)
/** Typical, and the Trial's Before: a warm grey band under a light line. */
internal val TypicalLine = HarmonicColors.Meta
internal val BeforeLine = HarmonicColors.InkBody
private fun label(size: Int = 12, color: Color = HarmonicColors.Meta, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Inter, fontSize = size.sp, color = color, fontWeight = weight, fontFeatureSettings = "tnum")

/** The pattern's line colour: the glucose colour it went wrong in. */
internal fun lineOf(tone: Tone) = if (tone == Tone.High) HarmonicColors.GlucoseHigh else HarmonicColors.GlucoseLow

/** A smooth line through [p], as the pictures draw it (Catmull-Rom as cubic Béziers). */
private fun Path.smooth(p: List<Offset>, start: Boolean = true) {
    if (p.isEmpty()) return
    if (start) moveTo(p[0].x, p[0].y) else lineTo(p[0].x, p[0].y)
    for (i in 0 until p.size - 1) {
        val a = p[maxOf(i - 1, 0)]
        val b = p[i]
        val c = p[i + 1]
        val e = p[minOf(i + 2, p.size - 1)]
        cubicTo(b.x + (c.x - a.x) / 6, b.y + (c.y - a.y) / 6, c.x - (e.x - b.x) / 6, c.y - (e.y - b.y) / 6, c.x, c.y)
    }
}

/** One served bin: its minute, median and 25–75 band. */
private class Bin(val t: Float, val median: Float, val p25: Float, val p75: Float)

/** A median line with its 25–75 band behind it. */
private fun DrawScope.cohort(bins: List<Bin>, x: (Float) -> Float, y: (Float) -> Float, line: Color, band: Color, bandAlpha: Float) {
    if (bins.isEmpty()) return
    val area = Path().apply {
        smooth(bins.map { Offset(x(it.t), y(it.p75)) })
        smooth(bins.map { Offset(x(it.t), y(it.p25)) }.reversed(), start = false)
        close()
    }
    drawPath(area, band.copy(alpha = bandAlpha))
    drawPath(Path().apply { smooth(bins.map { Offset(x(it.t), y(it.median)) }) }, line, style = Stroke(3 * density, cap = StrokeCap.Round))
}

/** The two target lines across the plot, with their numbers at the right edge. */
private fun DrawScope.targets(text: TextMeasurer, x1: Float, y: (Float) -> Float) {
    val dp = density
    for (g in listOf(180f, 70f)) {
        drawLine(Target, Offset(0f, y(g)), Offset(x1 + 4 * dp, y(g)), 1.5f * dp, StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(0.01f, 6 * dp)))
        val t = text.measure("${g.toInt()}", label())
        drawText(t, topLeft = Offset(size.width - t.size.width, y(g) - t.size.height / 2))
    }
}

/** Text centred on [x] (or from it, or ending at it) with its baseline about [baseline]. */
private fun DrawScope.textAt(text: TextMeasurer, s: String, x: Float, baseline: Float, style: TextStyle, anchor: Int = 0) {
    val t = text.measure(s, style)
    val left = when (anchor) { -1 -> x; 1 -> x - t.size.width; else -> x - t.size.width / 2 }
    drawText(t, topLeft = Offset(left.coerceIn(0f, size.width - t.size.width), baseline - t.size.height * 0.8f))
}

/** The glucose range a chart spans: [low] to [high] at least (as its picture draws it), wider when its bands go further. */
private fun domain(lows: List<Double>, highs: List<Double>, low: Double, high: Double): Pair<Float, Float> =
    minOf(low, (lows.minOrNull() ?: low) - 5).toFloat() to maxOf(high, (highs.maxOrNull() ?: high) + 5).toFloat()

/** What a pattern's episodes are lined up at, as the chart names minute 0. */
private fun anchorName(anchor: String) = when (anchor) {
    "correction" -> "Correction"
    "nadir" -> "Low"
    else -> "Meal"
}

/** An open pattern's chart: its median and band against Typical's, from the start of each episode, by the hour. Its scale has room for [others] too. */
@Composable
internal fun PatternChart(traces: Traces, tone: Tone, modifier: Modifier = Modifier, others: List<TraceBin> = emptyList()) {
    val text = rememberTextMeasurer()
    Canvas(modifier) {
        val dp = density
        val x1 = size.width - 28 * dp
        val y0 = 6 * dp
        val y1 = size.height - 26 * dp
        val (w0, w1) = traces.windowMin
        val all = traces.pattern + traces.typical + others
        val (lo, hi) = domain(all.map { it.p25 }, all.map { it.p75 }, 55.0, 260.0)
        val x = { m: Float -> 2 * dp + (x1 - 2 * dp) * (m - w0) / (w1 - w0) }
        val y = { g: Float -> y1 - (g - lo) / (hi - lo) * (y1 - y0) }
        targets(text, x1, y)
        fun draw(bins: List<TraceBin>, line: Color) =
            cohort(bins.map { Bin(it.minute.toFloat(), it.median.toFloat(), it.p25.toFloat(), it.p75.toFloat()) }, x, y, line, line, 0.2f)
        draw(traces.typical, TypicalLine)
        draw(traces.pattern, lineOf(tone))
        var m = 0
        while (m <= w1) {
            textAt(text, if (m == 0) anchorName(traces.anchor) else "${m / 60}h", x(m.toFloat()), size.height - 6 * dp, label())
            m += 60
        }
    }
}

/** The watched change's glucose across its block: Before's median and band against After's, by the hour. */
@Composable
internal fun ChangeChart(c: Comparison, startMin: Int, minutes: Int, modifier: Modifier = Modifier) {
    val text = rememberTextMeasurer()
    Canvas(modifier) {
        val dp = density
        val x1 = size.width - 28 * dp
        val y0 = 6 * dp
        val y1 = size.height - 26 * dp
        val all = c.before.bins + c.after.bins
        val (lo, hi) = domain(all.map { it.p25 }, all.map { it.p75 }, 60.0, 200.0)
        val x = { t: Float -> 2 * dp + (x1 - 2 * dp) * t / minutes }
        val y = { g: Float -> y1 - (g - lo) / (hi - lo) * (y1 - y0) }
        targets(text, x1, y)
        fun draw(bins: List<ArmBin>, line: Color, band: Color) =
            cohort(bins.map { Bin(it.t.toFloat(), it.median.toFloat(), it.p25.toFloat(), it.p75.toFloat()) }, x, y, line, band, 0.18f)
        draw(c.before.bins, BeforeLine, TypicalLine)
        draw(c.after.bins, HarmonicColors.Primary, HarmonicColors.Primary)
        var t = (60 - startMin % 60) % 60
        while (t <= minutes) {
            val (time, half) = clock(startMin + t)
            textAt(text, "$time $half", x(t.toFloat()), size.height - 6 * dp, label(), anchor = if (t == 0) -1 else 0)
            t += 60
        }
    }
}
