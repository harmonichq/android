package com.harmonichq.ui.overview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.now.smooth
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.Inter
import kotlin.math.ceil
import kotlin.math.floor

private val Label = TextStyle(fontFamily = Inter, fontSize = 12.sp, color = HarmonicColors.Meta, fontFeatureSettings = "tnum")
private val RowLabel = Label.copy(fontSize = 13.sp, color = HarmonicColors.Ink)
private val Target = HarmonicColors.GlucoseInRange.copy(alpha = 0.6f)
private val Blue = HarmonicColors.Primary


private val Clock = listOf("12 AM", "6 AM", "12 PM", "6 PM", "12 AM")

/** Text right-aligned to the chart's edge, centred on [y]'s baseline as the pictures place it. */
private fun DrawScope.rightLabel(text: TextMeasurer, s: String, y: Float) {
    val m = text.measure(s, Label)
    drawText(m, topLeft = Offset(size.width - m.size.width, y + 4 * density - m.firstBaseline))
}

/** The day's times along the bottom: the first from the left edge, the rest centred on their place. */
private fun DrawScope.clock(text: TextMeasurer, x1: Float, baseline: Float) {
    Clock.forEachIndexed { i, s ->
        val m = text.measure(s, Label)
        val x = x1 * i / (Clock.size - 1)
        drawText(m, topLeft = Offset(if (i == 0) 0f else x - m.size.width / 2f, baseline - m.firstBaseline))
    }
}

/**
 * The glucose profile: each supported bin's 10th to 90th percentiles, then 25th to 75th, filled in
 * the colour of the range they fall in, and the median as a line. A run of unsupported bins breaks
 * the line and the bands. The target lines at 70 and 180, the times along the bottom; no key.
 */
@Composable
internal fun GlucoseProfileChart(t: TimeOfDay, modifier: Modifier) {
    val text = rememberTextMeasurer()
    Canvas(modifier.semantics { contentDescription = "Glucose profile" }) {
        val dp = density
        val x1 = size.width - 28 * dp
        val y0 = 8 * dp
        val y1 = size.height - 30 * dp
        val pooled = t.pooled
        val shown = pooled?.bins.orEmpty().filter { it.supported }
        val lo = minOf(50.0, (shown.minOfOrNull { it.p10 } ?: 50.0) - 5).toFloat()
        val hi = maxOf(260.0, (shown.maxOfOrNull { it.p90 } ?: 260.0) + 5).toFloat()
        fun y(g: Number) = y1 - (g.toFloat() - lo) / (hi - lo) * (y1 - y0)

        if (pooled != null) {
            fun x(minute: Int) = x1 * (minute + pooled.binMinutes / 2f) / 1440f
            val high = y(t.targetHigh)
            val low = y(t.targetLow)
            for (run in runs(pooled.bins)) {
                if (run.size < 2) continue
                fun band(top: (ProfileBin) -> Double, bottom: (ProfileBin) -> Double) =
                    smooth(run.reversed().map { Offset(x(it.minute), y(bottom(it))) }, smooth(run.map { Offset(x(it.minute), y(top(it))) }), join = true).apply { close() }
                ranged(band({ it.p90 }, { it.p10 }), high, low, 0.25f)
                ranged(band({ it.p75 }, { it.p25 }), high, low, 0.4f)
            }
            for (run in runs(pooled.bins)) {
                if (run.size < 2) continue
                drawPath(smooth(run.map { Offset(x(it.minute), y(it.median)) }), HarmonicColors.Ink, style = Stroke(3 * dp, cap = StrokeCap.Round))
            }
        }
        for (g in listOf(t.targetHigh, t.targetLow)) {
            drawLine(
                Target, Offset(0f, y(g)), Offset(x1 + 4 * dp, y(g)), strokeWidth = 1.5f * dp,
                cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.01f, 6 * dp)),
            )
            rightLabel(text, g.toString(), y(g))
        }
        clock(text, x1, size.height - 6 * dp)
    }
}

/** Runs of supported bins, in the day's order. */
private fun runs(bins: List<ProfileBin>): List<List<ProfileBin>> {
    val out = mutableListOf<MutableList<ProfileBin>>()
    var open = false
    for (b in bins) {
        if (!b.supported) { open = false; continue }
        if (!open) { out.add(mutableListOf()); open = true }
        out.last().add(b)
    }
    return out
}

/** Fills [path] yellow above [high], green between, red under [low]. */
private fun DrawScope.ranged(path: Path, high: Float, low: Float, alpha: Float) {
    clipRect(top = 0f, bottom = high) { drawPath(path, HarmonicColors.GlucoseHigh, alpha = alpha) }
    clipRect(top = high, bottom = low) { drawPath(path, HarmonicColors.GlucoseInRange, alpha = alpha) }
    clipRect(top = low, bottom = size.height) { drawPath(path, HarmonicColors.GlucoseLow, alpha = alpha) }
}

/**
 * The basal estimate across the day's 48 slots: the programmed rate a dashed step (Current), each
 * slot's estimate a tick (Estimate) over its range (Range), and ▲ or ▼ above a slot the engine
 * stages a raise or a lower for. Scale lines every 0.5 U/h.
 */
@Composable
internal fun BasalChart(slots: List<BasalSlot>, modifier: Modifier) {
    val text = rememberTextMeasurer()
    Canvas(modifier.semantics { contentDescription = "Basal estimate" }) {
        val dp = density
        val x1 = size.width - 30 * dp
        val y1 = size.height - 22 * dp
        val y0 = 6 * dp
        val values = slots.flatMap { listOfNotNull(it.current, it.estimate?.lo, it.estimate?.hi) }
        val first = floor((values.minOrNull() ?: 0.5) / 0.5) * 0.5
        val bottom = first - 0.1
        val top = bottom + ceil(((values.maxOrNull() ?: 1.5) + 0.1 - first) / 0.5) * 0.5
        fun y(v: Double) = (y1 - (v - bottom) / (top - bottom) * (y1 - y0)).toFloat()
        val step = x1 / 48
        fun x(slot: Int) = step * slot

        var tick = first
        while (tick < top) {
            drawLine(HarmonicColors.Rule, Offset(0f, y(tick)), Offset(x1, y(tick)), strokeWidth = 1 * dp)
            rightLabel(text, String.format(java.util.Locale.US, "%.1f", tick), y(tick))
            tick += 0.5
        }
        for (s in slots) {
            val e = s.estimate ?: continue
            drawRoundRect(
                Blue.copy(alpha = 0.24f), Offset(x(s.slot) + 0.6f * dp, y(e.hi)),
                Size(step - 1.2f * dp, y(e.lo) - y(e.hi)), CornerRadius(1 * dp),
            )
        }
        if (slots.isNotEmpty()) {
            val current = Path().apply {
                var reached = -1
                for (s in slots) {
                    // It breaks where half hours have no rate set.
                    if (s.slot == reached) lineTo(x(s.slot), y(s.current)) else moveTo(x(s.slot), y(s.current))
                    reached = s.slot + 1
                    lineTo(x(s.slot + 1), y(s.current))
                }
            }
            drawPath(current, HarmonicColors.Meta, style = Stroke(1.2f * dp, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3 * dp, 3 * dp))))
        }
        for (s in slots) {
            val e = s.estimate ?: continue
            drawLine(Blue, Offset(x(s.slot) + 0.5f * dp, y(e.value)), Offset(x(s.slot + 1) - 0.5f * dp, y(e.value)), strokeWidth = 2.2f * dp)
        }
        for (s in slots) {
            if (!s.assertsMove || (s.direction != "raise" && s.direction != "lower")) continue
            val base = minOf(y(s.estimate?.hi ?: s.current), y(s.current)) - 3 * dp
            triangle(Offset(x(s.slot) + step / 2 - 4 * dp, base - 7 * dp), Size(8 * dp, 7 * dp), s.direction == "raise", Blue)
        }
        clock(text, x1, size.height - 5 * dp)
    }
}

/**
 * Climb by meal size's shared mg/dL axis: a tick every [step] from [first] to [last], covering 0 and
 * every line's median and 25th and 75th percentile.
 */
internal class MealAxis(val first: Double, val last: Double, val step: Double) {
    val ticks: List<Double> get() = (0..Math.round((last - first) / step).toInt()).map { first + it * step }

    companion object {
        fun of(meals: MealSize): MealAxis {
            val lines = meals.sizes.flatMap { listOf(it.climb, it.at3h) }
            val values = lines.flatMap { listOfNotNull(it.median, it.p25, it.p75) } + 0.0
            val lo = values.min()
            val hi = values.max()
            // At most four steps, so the ticks stay readable on a phone; MealSizeAxis leaves out a label that would touch its neighbour.
            val step = listOf(10.0, 20.0, 25.0, 50.0, 100.0, 200.0).first { ceil(hi / it) - floor(lo / it) <= 4 || it == 200.0 }
            val first = floor(lo / step) * step
            return MealAxis(first, maxOf(ceil(hi / step) * step, first + step), step)
        }
    }
}

/** The room either side of the plot, so a dot or a cap at an end never clips. */
private const val MealPad = 4

private fun DrawScope.mealX(axis: MealAxis, v: Double): Float {
    val pad = MealPad * density
    return (pad + (size.width - 2 * pad) * (v - axis.first) / (axis.last - axis.first)).toFloat()
}

/**
 * One meal size's two lines over the axis's grid lines, a stronger one at 0: Climb in ink above At 3 h
 * in blue. Each is its median as a dot on a thin whisker capped at its 25th and 75th percentiles;
 * a line read from fewer than two meals is its dot alone. Every mark is a position, none a length.
 */
@Composable
internal fun MealSizePlot(row: MealSizeRow, axis: MealAxis, modifier: Modifier) {
    Canvas(modifier) {
        val dp = density
        for (t in axis.ticks) {
            val x = mealX(axis, t)
            drawLine(if (t == 0.0) HarmonicColors.Meta else HarmonicColors.Rule, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1 * dp)
        }
        listOf(Triple(row.climb, row.count, HarmonicColors.Ink), Triple(row.at3h, row.at3hCount, Blue)).forEachIndexed { i, (line, n, color) ->
            val y = size.height * (1 + 2 * i) / 4
            if (n >= 2 && line.p25 != null && line.p75 != null) {
                whisker(color, mealX(axis, line.p25), mealX(axis, line.p75), y)
            }
            line.median?.let { drawCircle(color, 3.5f * dp, Offset(mealX(axis, it), y)) }
        }
    }
}

/** The shared axis beneath the sizes: its signed ticks, a label left out where it would touch the last one drawn. */
@Composable
internal fun MealSizeAxis(axis: MealAxis, modifier: Modifier) {
    val text = rememberTextMeasurer()
    Canvas(modifier.semantics { contentDescription = "Climb by meal size" }) {
        var end = Float.NEGATIVE_INFINITY
        axis.ticks.forEachIndexed { i, t ->
            val m = text.measure(signed(t), Label)
            val x = mealX(axis, t)
            val left = when (i) {
                0 -> x - MealPad * density
                axis.ticks.lastIndex -> x - m.size.width + MealPad * density
                else -> x - m.size.width / 2f
            }
            if (left < end + 6 * density) return@forEachIndexed
            drawText(m, topLeft = Offset(left, 0f))
            end = left + m.size.width
        }
    }
}

/** A thin line from [x1] to [x2] at [y], capped at both ends. */
private fun DrawScope.whisker(color: Color, x1: Float, x2: Float, y: Float) {
    val w = 1.5f * density
    val cap = 3 * density
    drawLine(color, Offset(x1, y), Offset(x2, y), strokeWidth = w)
    drawLine(color, Offset(x1, y - cap), Offset(x1, y + cap), strokeWidth = w)
    drawLine(color, Offset(x2, y - cap), Offset(x2, y + cap), strokeWidth = w)
}

private fun DrawScope.triangle(at: Offset, size: Size, up: Boolean, color: Color) {
    val p = Path().apply {
        if (up) {
            moveTo(at.x + size.width / 2, at.y)
            lineTo(at.x + size.width, at.y + size.height)
            lineTo(at.x, at.y + size.height)
        } else {
            moveTo(at.x, at.y)
            lineTo(at.x + size.width, at.y)
            lineTo(at.x + size.width / 2, at.y + size.height)
        }
        close()
    }
    drawPath(p, color)
}

/** ▲ or ▼, filling its box. */
@Composable
internal fun Triangle(up: Boolean, color: Color, modifier: Modifier) {
    Canvas(modifier) { triangle(Offset.Zero, size, up, color) }
}

/** What a key's entry is drawn with. */
internal enum class KeySwatch { Current, Estimate, Range, Suggested, Climb, At3h, Whisker }

/** A key entry's 20 x 10 dp picture. */
@Composable
internal fun KeySwatchIcon(swatch: KeySwatch) {
    Canvas(Modifier.size(20.dp, 10.dp)) {
        val dp = density
        val mid = size.height / 2
        when (swatch) {
            KeySwatch.Current -> drawLine(HarmonicColors.Meta, Offset(0f, mid), Offset(size.width, mid), 1.4f * dp, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3 * dp, 3 * dp)))
            KeySwatch.Estimate -> drawLine(Blue, Offset(0f, mid), Offset(size.width, mid), 2.4f * dp)
            KeySwatch.Range -> drawRoundRect(Blue.copy(alpha = 0.24f), cornerRadius = CornerRadius(2 * dp))
            KeySwatch.Suggested -> {
                triangle(Offset(1 * dp, 1.5f * dp), Size(8 * dp, 7 * dp), up = true, Blue)
                triangle(Offset(11 * dp, 1.5f * dp), Size(8 * dp, 7 * dp), up = false, Blue)
            }
            KeySwatch.Climb -> drawCircle(HarmonicColors.Ink, 3.5f * dp, Offset(10 * dp, mid))
            KeySwatch.At3h -> drawCircle(Blue, 3.5f * dp, Offset(10 * dp, mid))
            KeySwatch.Whisker -> whisker(HarmonicColors.Meta, 2 * dp, 18 * dp, mid)
        }
    }
}
