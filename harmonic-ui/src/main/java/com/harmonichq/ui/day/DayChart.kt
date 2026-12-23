package com.harmonichq.ui.day

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.harmonichq.ui.now.banded
import com.harmonichq.ui.now.smooth
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.Inter
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/** Readings further apart than this, in minutes, break the line: a sensor gap. */
private const val GAP_MIN = 10
/** Dp: the least between two hours' words. */
private const val HOURS_APART = 6
/** U/h: the least each side of the basal scale reaches, and the room above the largest bar. */
private const val BASAL_FLOOR = 0.3
private const val BASAL_HEADROOM = 1.15

/**
 * One day, midnight to midnight, as `mockups/now/d1-day.png` draws it: sleep washed faintly
 * behind with its moon, the dotted 70 and 180 lines, the glucose line broken at sensor gaps over
 * its fill, a Pattern glyph over each moment the engine counted, the day's boluses and logged
 * carbs beneath the line, food over insulin and each at its own time, and basal as its difference from the pump profile's dashed line, a
 * suspend hatched down by the whole programmed rate. No scale numbers on basal. Today's line
 * stops at its last reading and the rest stays empty.
 *
 * A day the phone's clock changed on runs in the order it was lived ([DayAxis]), so it is longer or
 * shorter than 24 hours, with a thin line where the clock moved and by how much beside it.
 */
@Composable
internal fun DayChart(day: DayAnswer, range: TargetRange, modifier: Modifier = Modifier) {
    val text = rememberTextMeasurer()
    val label = TextStyle(fontFamily = Inter, fontSize = 12.sp, color = HarmonicColors.Meta, fontFeatureSettings = "tnum")
    val moon = rememberVectorPainter(DayIcons.Moon)
    val icons = mapOf(
        Mark.Meal to rememberVectorPainter(HarmonicIcons.Drop),
        Mark.Correction to rememberVectorPainter(DayIcons.Correction),
        Mark.Carbs to rememberVectorPainter(HarmonicIcons.Carbs),
        Mark.Pattern to rememberVectorPainter(DayIcons.Pattern),
    )
    val axis = DayAxis(day)
    val events = day.events()
    val description = (listOf("Glucose, insulin and carbs, ${DayText.date(day.date)}") + axis.moves.map { DayText.clockMoved(it.second) }).joinToString(", ")
    Canvas(modifier.semantics { contentDescription = description }) {
        val dp = density
        val x1 = size.width - 34 * dp
        val y0 = 8 * dp
        val y1 = size.height - 118 * dp
        val base = y1 + 70 * dp
        fun x(at: Long) = x1 * at.coerceIn(0, axis.length) / axis.length.toFloat()
        fun x(e: DayEvent) = x(axis.at(e.t, e.stretch))

        val cgm = day.timeline.cgm
        val lo = minOf(50.0, floor(((cgm.minOfOrNull { it.bg } ?: 50.0) - 10) / 10) * 10).toFloat()
        val hi = maxOf(220.0, ceil(((cgm.maxOfOrNull { it.bg } ?: 220.0) + 10) / 10) * 10).toFloat()
        fun y(g: Number) = y1 - (g.toFloat() - lo) / (hi - lo) * (y1 - y0)

        // Sleep, behind everything.
        val moons = mutableListOf<Rect>()
        for (w in day.timeline.sleepWindows.flatMap(axis::spans)) {
            val a = x(w.first)
            val b = x(w.last)
            if (b <= a) continue
            drawRoundRect(Color.White.copy(alpha = 0.035f), Offset(a, 0f), Size(b - a, y1 + 92 * dp), CornerRadius(8 * dp))
            if (b - a >= 27 * dp) {
                icon(moon, HarmonicColors.Meta, Offset(a + 6 * dp, 6 * dp), 15 * dp)
                moons += Rect(Offset(a + 6 * dp, 6 * dp), Size(15 * dp, 15 * dp))
            }
        }

        // The target range's two edges and their numbers.
        for (g in listOf(range.high, range.low)) {
            drawLine(
                DayColors.Target, Offset(0f, y(g)), Offset(x1 + 6 * dp, y(g)), strokeWidth = 1.5f * dp,
                cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.01f, 6 * dp)),
            )
            val m = text.measure(g.toString(), label)
            drawText(m, topLeft = Offset(size.width - m.size.width, y(g) + 4 * dp - m.firstBaseline))
        }

        // The line, broken at sensor gaps, over its fill.
        val runs = mutableListOf<MutableList<Offset>>()
        var last: Cgm? = null
        for (r in cgm) {
            val at = axis.at(r.t, r.stretch)
            val apart = last == null || (at - axis.at(last.t, last.stretch)) / 60 > GAP_MIN || (last.stretch until r.stretch).any { !axis.runsOn(it) }
            if (apart) runs.add(mutableListOf())
            runs.last().add(Offset(x(at), y(r.bg)))
            last = r
        }
        for (run in runs) {
            val path = smooth(run)
            val top = run.minOf { it.y }
            val fill = Path().apply {
                addPath(path)
                lineTo(run.last().x, y1 + 4 * dp)
                lineTo(run.first().x, y1 + 4 * dp)
                close()
            }
            drawPath(fill, Brush.verticalGradient(listOf(DayColors.Fill.copy(alpha = 0.34f), DayColors.Fill.copy(alpha = 0f)), startY = top, endY = y1 + 4 * dp))
            if (run.size == 1) drawCircle(HarmonicColors.InRangeLine, 1.5f * dp, run[0]) else banded(path, y(range.high), y(range.low), 3 * dp)
        }

        // A Pattern glyph over each moment the engine counted, then the day's boluses and carbs, each at its own time.
        val glyph = 16 * dp
        for (e in events) {
            val counted = e is DayEvent.Pattern || (e is DayEvent.Meal && e.habits.isNotEmpty()) || (e is DayEvent.Correction && e.habits.isNotEmpty())
            if (counted) icon(icons.getValue(Mark.Pattern), HarmonicColors.Ink, Offset(clampX(x(e), glyph, x1) - glyph / 2, y1 - 10 * dp), glyph)
        }
        val marks = marks(events, ::x, glyph, TOGETHER * dp, x1)
        for (m in marks) {
            val at = Offset(m.x, y1 + (if (m.kind.food) 16 else 32) * dp)
            // Food that falls on the one before it stands in front, with an edge around it. Insulin's outlines cross, so each still reads as a drop.
            if (m.kind.food && marks.any { it.kind.food && it.x < m.x && it.x > m.x - glyph }) drawCircle(HarmonicColors.Canvas, glyph / 2 + 1 * dp, at)
            icon(icons.getValue(m.kind.mark), m.kind.tint, at - Offset(glyph / 2, glyph / 2), glyph)
        }
        // How many a mark stands for, on its left, or on its right where another mark is in the way.
        for (m in marks) if (m.count > 1) {
            val n = text.measure("${m.count}", label)
            val left = m.x - glyph / 2 - n.size.width
            val clear = left >= 0 && marks.none { it.kind.food == m.kind.food && it.x < m.x && it.x + glyph / 2 > left }
            drawText(n, topLeft = Offset(if (clear) left else m.x + glyph / 2, y1 + (if (m.kind.food) 20 else 36) * dp - n.firstBaseline))
        }

        basal(day.timeline.basal, day.profileRateBefore, axis, ::x, base)
        drawLine(HarmonicColors.Meta, Offset(0f, base), Offset(x1, base), strokeWidth = 1 * dp, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3 * dp, 3 * dp)))
        val b = text.measure("Basal", label)
        drawText(b, topLeft = Offset(size.width - b.size.width, base + 4 * dp - b.firstBaseline))

        // The hours. Where a clock change brings two too close, the earlier stays, and the day's two ends before any.
        val hours = axis.hours.map { (at, words) ->
            val m = text.measure(words, label)
            val left = if (at == 0L) 0f else maxOf(0f, x(at) - m.size.width / 2f)
            m to Rect(Offset(left, size.height - 8 * dp - m.firstBaseline), m.size.toSize())
        }
        val shown = mutableListOf<Rect>()
        for ((m, at) in if (axis.moves.isEmpty()) hours else listOfNotNull(hours.firstOrNull(), hours.lastOrNull()) + hours) {
            if (axis.moves.isNotEmpty() && shown.any { it.left - HOURS_APART * dp < at.right && at.left < it.right + HOURS_APART * dp }) continue
            shown += at
            drawText(m, topLeft = at.topLeft)
        }

        // Where the clock moved, its words where they cover neither the line nor each other.
        val taken = moons.toMutableList()
        for ((at, _) in axis.moves) {
            drawLine(HarmonicColors.Meta, Offset(x(at), y0), Offset(x(at), y1), strokeWidth = 1 * dp)
            taken += Rect(x(at), y0, x(at), y1)
        }
        for ((at, minutes) in axis.moves) {
            val m = text.measure(DayText.clockMoved(minutes), label)
            val spot = clearSpot(x(at), m.size.toSize(), Rect(0f, y0, x1, y1), runs, taken, 4 * dp)
            taken += Rect(spot, m.size.toSize())
            drawText(m, topLeft = spot)
        }
    }
}

/**
 * Where words of [size] go beside the upright line at [x], wholly inside [chart]: the highest place,
 * right of it before left, that keeps [apart] from every one of [runs] and from what is [taken]. With
 * none, the place that covers the fewest of the readings.
 */
internal fun clearSpot(x: Float, size: Size, chart: Rect, runs: List<List<Offset>>, taken: List<Rect>, apart: Float): Offset {
    val lefts = listOf(x + apart, x - apart - size.width).filter { it >= chart.left && it + size.width <= chart.right }
        .ifEmpty { listOf((x + apart).coerceIn(chart.left, maxOf(chart.left, chart.right - size.width))) }
    val tops = generateSequence(chart.top) { it + size.height / 2 }.takeWhile { it + size.height <= chart.bottom }.toList().ifEmpty { listOf(chart.top) }
    // Points close enough that no stretch of the line slips between them.
    val line = runs.flatMap { run ->
        run.take(1) + run.zipWithNext().flatMap { (a, b) ->
            val steps = ceil((b - a).getDistance() / apart).toInt().coerceAtLeast(1)
            (1..steps).map { a + (b - a) * (it / steps.toFloat()) }
        }
    }
    fun covered(at: Offset): Int {
        val words = Rect(at, size)
        val near = words.inflate(apart)
        return line.count { near.contains(it) } + taken.count { it.right >= words.left && it.left <= words.right && it.bottom >= words.top && it.top <= words.bottom } * line.size.coerceAtLeast(1)
    }
    return tops.flatMap { top -> lefts.map { Offset(it, top) } }.minBy(::covered)
}

/** What a mark beneath the glucose line stands for: food in the row above, insulin alone in the one below. */
internal enum class MarkKind(val food: Boolean) {
    Meal(true), Carbs(true), Correction(false), ControlIq(false);

    companion object {
        /** The kind of [e], or null for what has no mark there. */
        fun of(e: DayEvent) = when (e) {
            is DayEvent.Meal -> Meal
            is DayEvent.Carbs -> Carbs
            is DayEvent.Correction -> if (e.controlIq) ControlIq else Correction
            is DayEvent.PreBolus -> Correction
            else -> null
        }
    }
}

private val MarkKind.mark get() = when (this) {
    MarkKind.Meal -> Mark.Meal
    MarkKind.Carbs -> Mark.Carbs
    MarkKind.Correction, MarkKind.ControlIq -> Mark.Correction
}

private val MarkKind.tint get() = when (this) {
    MarkKind.Meal, MarkKind.Carbs -> HarmonicColors.Meal
    MarkKind.Correction -> HarmonicColors.Ink
    MarkKind.ControlIq -> HarmonicColors.Meta
}

/** [count] boluses or logged carbs of one [kind], centred on [x]. */
internal class ChartMark(val kind: MarkKind, val x: Float, val count: Int)

/** How near, in dp, ones of a kind stand to be drawn as one with their number: about half an hour. Their outlines could not be told apart. */
private const val TOGETHER = 6

/**
 * The marks of [events] at their own times, however close the next is: only the chart's edges, 0 and
 * [right], move one. Ones of a kind within [together] of the first, one after the other in their row, are one mark, midway.
 */
internal fun marks(events: List<DayEvent>, x: (DayEvent) -> Float, glyph: Float, together: Float, right: Float): List<ChartMark> {
    val groups = mutableListOf<Pair<MarkKind, MutableList<Float>>>()
    for (e in events) {
        val kind = MarkKind.of(e) ?: continue
        val at = x(e)
        val last = groups.lastOrNull { it.first.food == kind.food }?.takeIf { it.first == kind && at - it.second.first() < together }
        if (last != null) last.second += at else groups += kind to mutableListOf(at)
    }
    return groups.map { (kind, xs) -> ChartMark(kind, clampX((xs.first() + xs.last()) / 2, glyph, right), xs.size) }
}

private enum class Mark { Meal, Correction, Carbs, Pattern }

private fun clampX(x: Float, glyph: Float, right: Float) = x.coerceIn(glyph / 2, right - glyph / 2)

private fun DrawScope.icon(painter: VectorPainter, tint: Color, at: Offset, size: Float) =
    translate(at.x, at.y) { with(painter) { draw(Size(size, size), colorFilter = ColorFilter.tint(tint)) } }

/**
 * Basal as the website draws it: each held command's difference from the pump profile, a bar
 * above the dashed line where Control-IQ gave more and a lighter one below where it gave less.
 * A suspend reaches down by the whole programmed rate, hatched. A row with no programmed rate
 * (the pump's suspension sentinel) carries the last one served, [before] at the day's start.
 */
private fun DrawScope.basal(rows: List<Basal>, before: Double?, axis: DayAxis, x: (Long) -> Float, base: Float) {
    val dp = density
    val reach = 22 * dp
    var carried = before
    class Bar(val from: Float, val to: Float, val diff: Double, val suspended: Boolean)
    val bars = rows.mapNotNull { r ->
        r.profileBasalRate?.let { carried = it }
        val minutes = r.durationMins ?: return@mapNotNull null
        val programmed = carried ?: return@mapNotNull null
        val delivered = r.basalRate ?: 0.0
        val suspended = delivered == 0.0
        val at = axis.at(r.t, r.stretch)
        Bar(x(at), x(at + (minutes * 60).toLong()), if (suspended) -programmed else delivered - programmed, suspended)
    }
    val scale = max(BASAL_FLOOR, (bars.maxOfOrNull { abs(it.diff) } ?: 0.0) * BASAL_HEADROOM)
    for (bar in bars) {
        val w = (bar.to - bar.from - 1 * dp).coerceAtLeast(1 * dp)
        val h = (abs(bar.diff) / scale * reach).toFloat()
        if (h < 0.5f * dp) continue
        when {
            bar.suspended -> {
                val w2 = maxOf(w, 6 * dp)
                clipRect(bar.from, base, bar.from + w2, base + h) {
                    drawRect(HarmonicColors.Canvas, Offset(bar.from, base), Size(w2, h))
                    var s = -h
                    while (s < w2) {
                        drawLine(HarmonicColors.Ink, Offset(bar.from + s, base + h), Offset(bar.from + s + h, base), strokeWidth = 1.3f * dp)
                        s += 4 * dp
                    }
                }
                drawRect(HarmonicColors.Ink, Offset(bar.from, base), Size(w2, h), style = Stroke(1 * dp))
            }
            bar.diff > 0 -> drawRoundRect(HarmonicColors.Meta, Offset(bar.from, base - h), Size(w, h), CornerRadius(1 * dp))
            else -> drawRoundRect(DayColors.BasalLow, Offset(bar.from, base), Size(w, h), CornerRadius(1 * dp))
        }
    }
}
