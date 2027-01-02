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
import androidx.compose.ui.text.font.FontWeight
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
import kotlin.math.sqrt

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
 * carbs beneath the line, food over insulin and each at its own time, insulin alone as bars, and basal as its difference from the pump profile's dashed line, a
 * suspend hatched down by the whole programmed rate. No scale numbers on basal. Today's line
 * stops at its last reading and the rest stays empty.
 *
 * A day the phone's clock changed on runs in the order it was lived ([DayAxis]), so it is longer or
 * shorter than 24 hours, with a thin line where the clock moved and by how much beside it.
 *
 * [mark] is a moment of this day to point out: a line with its time, and a ring on the glucose line.
 * With [only], a kind of event or a pattern, its marks grow, each has a dot on the glucose line, and the others fade: all by [shown], from 0 to 1.
 */
@Composable
internal fun DayChart(day: DayAnswer, range: TargetRange, modifier: Modifier = Modifier, mark: EventMark? = null, only: String? = null, shown: () -> Float = { 1f }) {
    val text = rememberTextMeasurer()
    val label = TextStyle(fontFamily = Inter, fontSize = 12.sp, color = HarmonicColors.Meta, fontFeatureSettings = "tnum")
    val moon = rememberVectorPainter(DayIcons.Moon)
    val icons = mapOf(
        Mark.Meal to rememberVectorPainter(HarmonicIcons.Drop),
        Mark.Carbs to rememberVectorPainter(HarmonicIcons.Carbs),
        Mark.Pattern to rememberVectorPainter(DayIcons.Pattern),
    )
    val axis = DayAxis(day)
    val events = day.events()
    val description = (listOf("Glucose, insulin and carbs, ${DayText.date(day.date)}") + axis.moves.map { DayText.clockMoved(it.second) } + listOfNotNull(mark?.let { "${DayText.time(it.t)} marked" })).joinToString(", ")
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
        val marked = mark?.let { one -> (one.row(events)?.takeIf { it.t == one.t }?.let { axis.at(it.t, it.stretch) } ?: axis.at(one.t))?.let(::x) }
        if (marked != null) drawLine(HarmonicColors.Ink.copy(alpha = 0.55f), Offset(marked, y0), Offset(marked, y1 - 12 * dp), strokeWidth = 1 * dp)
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

        // The mark's ring, with no reading near it none.
        val ring = marked?.let { at -> heightAt(at, runs, x1 * GAP_MIN * 60 / axis.length)?.let { Offset(at, it) } }
        if (ring != null) {
            drawCircle(HarmonicColors.Canvas, 5.5f * dp, ring)
            drawCircle(HarmonicColors.Ink, 5.5f * dp, ring, style = Stroke(2.5f * dp))
        }

        // A Pattern glyph over each moment the engine counted, then the day's boluses and carbs, each at its own time.
        fun marks(events: List<DayEvent>, alpha: Float, grown: Float) {
        val glyph = 16 * dp * grown
        for (e in events) {
            val counted = e is DayEvent.Pattern || (e is DayEvent.Meal && e.habits.isNotEmpty()) || (e is DayEvent.Correction && e.habits.isNotEmpty())
            if (counted) icon(icons.getValue(Mark.Pattern), HarmonicColors.Ink, Offset(clampX(x(e), glyph, x1) - glyph / 2, y1 - 2 * dp - glyph / 2), glyph, alpha)
        }
        // Food: a glyph each. One that falls on another stands in front with an edge around it, logged
        // carbs before meals: a drop is still told by its half, and the carbs' glyph is not.
        val food = food(events, ::x, glyph, TOGETHER * dp, x1)
        val row = y1 + 16 * dp
        val drawn = mutableListOf<FoodMark>()
        for (m in food.sortedBy { it.carbs }) {
            if (drawn.any { abs(m.x - it.x) < glyph }) drawCircle(HarmonicColors.Canvas, glyph / 2 + 1 * dp, Offset(m.x, row), alpha = alpha)
            icon(icons.getValue(if (m.carbs) Mark.Carbs else Mark.Meal), HarmonicColors.Meal, Offset(m.x - glyph / 2, row - glyph / 2), glyph, alpha)
            drawn += m
        }
        // How many a glyph stands for, on whichever side is free, the left first, else on the glyph itself.
        val sides = countSides(food, glyph, x1) { text.measure("$it", label).size.width.toFloat() }
        for ((m, side) in food.zip(sides)) if (m.count > 1) {
            val n = text.measure("${m.count}", if (side == 0) label.copy(color = if (m.carbs) HarmonicColors.Ink else HarmonicColors.Canvas) else label)
            if (side == 0 && m.carbs) drawCircle(HarmonicColors.Canvas, 5 * dp, Offset(m.x, row), alpha = alpha)
            drawText(n, topLeft = Offset(m.x + side * (glyph + n.size.width) / 2 - n.size.width / 2f, row + 4 * dp - n.firstBaseline), alpha = alpha)
        }
        // Insulin without food: a bar each, taller for more, in the colors by the kinds' names.
        for (e in events) {
            val units = e.alone ?: continue
            val h = (3 + 13 * sqrt((units / TALLEST).coerceAtMost(1.0)).toFloat()) * dp * grown
            val wide = BAR * dp * grown
            val at = clampX(x(e), wide, x1)
            drawRoundRect(barTint(e), Offset(at - wide / 2, y1 + 44 * dp - h), Size(wide, h), CornerRadius(0.5f * dp), alpha = alpha)
        }
        }
        val to = if (only == null) 0f else shown()
        marks(events, 1f - 0.85f * to, 1f)
        if (to > 0f) {
            val picked = events.filter { it.isOf(only!!) }
            marks(picked, to, 1f + 0.3f * to)
            var lined = Float.NEGATIVE_INFINITY
            for (e in picked) heightAt(x(e), runs, x1 * GAP_MIN * 60 / axis.length)?.let { at ->
                // One line for those that stand together.
                if (x(e) - lined >= TOGETHER * dp) {
                    lined = x(e)
                    drawLine(HarmonicColors.Ink, Offset(x(e), at), Offset(x(e), at + (y1 - 12 * dp - at) * to), strokeWidth = 1 * dp, alpha = 0.35f * to)
                }
                drawCircle(HarmonicColors.Canvas, 6 * dp * to, Offset(x(e), at))
                drawCircle(HarmonicColors.Ink, 4 * dp * to, Offset(x(e), at))
            }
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
        if (marked != null) {
            val m = text.measure(DayText.time(mark.t), label.copy(color = HarmonicColors.Ink, fontWeight = FontWeight.Medium))
            taken += Rect(marked, y0, marked, y1)
            val spot = clearSpot(marked, m.size.toSize(), Rect(0f, y0, x1, y1), runs, taken, 5 * dp)
            taken += Rect(spot, m.size.toSize())
            drawText(m, topLeft = spot)
        }
        for ((at, minutes) in axis.moves) {
            val m = text.measure(DayText.clockMoved(minutes), label)
            val spot = clearSpot(x(at), m.size.toSize(), Rect(0f, y0, x1, y1), runs, taken, 4 * dp)
            taken += Rect(spot, m.size.toSize())
            drawText(m, topLeft = spot)
        }
    }
}

/** How high the line that [runs] draw is at [x], or its nearest point no more than [near] away. */
private fun heightAt(x: Float, runs: List<List<Offset>>, near: Float): Float? {
    for (run in runs) for ((a, b) in run.zipWithNext()) if (x >= a.x && x <= b.x) return if (b.x == a.x) a.y else a.y + (b.y - a.y) * (x - a.x) / (b.x - a.x)
    return runs.flatten().minByOrNull { abs(it.x - x) }?.takeIf { abs(it.x - x) <= near }?.y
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

/** [count] meals, or logged carbs with [carbs], centred on [x]. */
internal class FoodMark(val carbs: Boolean, val x: Float, val count: Int)

/** How near, in dp, ones of a kind stand to be drawn as one with their number: about half an hour. */
private const val TOGETHER = 6

/**
 * The food of [events] at its own times, however close the next is: only the chart's edges, 0 and
 * [right], move one. Ones of a kind within [together] of the first, one after the other, are one mark, midway.
 */
internal fun food(events: List<DayEvent>, x: (DayEvent) -> Float, glyph: Float, together: Float, right: Float): List<FoodMark> {
    val groups = mutableListOf<Pair<Boolean, MutableList<Float>>>()
    for (e in events) {
        if (e !is DayEvent.Meal && e !is DayEvent.Carbs) continue
        val carbs = e is DayEvent.Carbs
        val at = x(e)
        val last = groups.lastOrNull()?.takeIf { it.first == carbs && at - it.second.first() < together }
        if (last != null) last.second += at else groups += carbs to mutableListOf(at)
    }
    return groups.map { (carbs, xs) -> FoodMark(carbs, clampX((xs.first() + xs.last()) / 2, glyph, right), xs.size) }
}

/**
 * Where the count of each of [food] goes: -1 left of its glyph, 1 right of it, or 0 on it when a
 * neighbour's glyph or count is in the way on both sides. [width] is a count's.
 */
internal fun countSides(food: List<FoodMark>, glyph: Float, right: Float, width: (Int) -> Float): List<Int> {
    var taken = 0f // up to where the row is filled
    return food.mapIndexed { i, m ->
        val start = m.x - glyph / 2
        val end = m.x + glyph / 2
        val w = width(m.count)
        val side = when {
            m.count == 1 -> 0
            start - w >= taken -> -1
            end + w <= (food.getOrNull(i + 1)?.let { it.x - glyph / 2 } ?: right) -> 1
            else -> 0
        }
        taken = maxOf(taken, if (side == 1) end + w else end)
        side
    }
}

/** A bar's width in dp, and the units that make the tallest. Heights follow the square root, so that a small dose still shows. */
private const val BAR = 2f
private const val TALLEST = 4.0

/** The units of a bolus without food, which has a bar on the chart; null for all else. */
internal val DayEvent.alone: Double? get() = when (this) {
    is DayEvent.Correction -> insulin
    is DayEvent.PreBolus -> insulin
    else -> null
}

/** Its bar's color: blue for Suggested, grey for Control-IQ's own, and light for his others. */
internal fun barTint(e: DayEvent) = when {
    e is DayEvent.Correction && e.suggested -> HarmonicColors.Primary
    e is DayEvent.Correction && e.controlIq -> HarmonicColors.Meta
    else -> HarmonicColors.Ink
}

private enum class Mark { Meal, Carbs, Pattern }

private fun clampX(x: Float, glyph: Float, right: Float) = x.coerceIn(glyph / 2, right - glyph / 2)

private fun DrawScope.icon(painter: VectorPainter, tint: Color, at: Offset, size: Float, alpha: Float = 1f) =
    translate(at.x, at.y) { with(painter) { draw(Size(size, size), alpha = alpha, colorFilter = ColorFilter.tint(tint)) } }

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
