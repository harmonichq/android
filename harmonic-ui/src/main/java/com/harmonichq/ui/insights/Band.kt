package com.harmonichq.ui.insights

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType
import kotlin.math.abs
import kotlin.math.pow

/**
 * The band (docs/design/tuning-rounds.md): the measured range in blue, more solid the tighter it is, against
 * the pump's value, a white line in the middle with 60 % either way. Where the pump has several, their middle is the
 * centre, with a line at the lowest and at the highest. While the pump's value is not known the estimate is the centre, with no line.
 */
private class Scale(m: Measurement) {
    val lines = if (m.programmed.isEmpty()) emptyList() else listOf(m.programmed.min(), m.programmed.max()).distinct()
    private val centre = if (lines.isEmpty()) m.range?.value ?: 1.0 else lines.average()

    /** How far across [v] stands, from 0 to 1 at the edges. */
    fun at(v: Double) = if (centre > 0) (0.5 + (v / centre - 1) / REACH / 2).toFloat() else 0.5f

    private companion object {
        const val REACH = 0.6
    }
}

/** The band alone, [height] tall with its line, as Insights draws it. */
@Composable
internal fun Band(m: Measurement, height: Dp, modifier: Modifier = Modifier) {
    val scale = Scale(m)
    Canvas(modifier.fillMaxWidth().height(height)) {
        val inset = if (height < 30.dp) 5.dp else 6.dp
        band(m.range, scale, inset, height - inset * 2)
        scale.lines.forEach { pump(scale.at(it), 0.dp, height) }
    }
}

/** The band of a round's report: [after] it, with what it was [before] as a dashed outline, or [before] alone while the round does not count. */
@Composable
internal fun ReportBand(before: Measurement, after: Measurement?, modifier: Modifier = Modifier) {
    val scale = Scale(after ?: before)
    Canvas(modifier.fillMaxWidth().height(34.dp)) {
        band((after ?: before).range, scale, 6.dp, 22.dp)
        before.range?.takeIf { after != null }?.let { was ->
            val from = (scale.at(was.lo) * size.width).coerceIn(0f, size.width)
            val to = (scale.at(was.hi) * size.width).coerceIn(from, size.width)
            val dashes = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
            drawRoundRect(HarmonicColors.Meta, Offset(from, 4.dp.toPx()), Size(to - from, 26.dp.toPx()), CornerRadius(7.dp.toPx()), Stroke(1.5.dp.toPx(), pathEffect = dashes))
        }
        scale.lines.forEach { pump(scale.at(it), 1.5.dp, 31.dp) }
    }
}

/** The band over a setting's page: every reading a dot, a blue line at the estimate, and how wide a well-measured band is. */
@Composable
internal fun BandPlot(s: SettingTuning, m: Measurement, modifier: Modifier = Modifier) {
    val scale = Scale(m)
    Column(modifier.fillMaxWidth()) {
        OnPump(s, m, Modifier.padding(bottom = 4.dp))
        val range = m.range
        if (range == null) {
            Canvas(Modifier.fillMaxWidth().height(42.dp)) {
                track(21.dp.toPx())
                scale.lines.forEach { pump(scale.at(it), 0.dp, 42.dp) }
            }
            return@Column
        }
        val from = scale.at(range.value * 0.9).coerceIn(0f, 1f)
        val to = scale.at(range.value * 1.1).coerceIn(0f, 1f)
        Canvas(Modifier.fillMaxWidth().height(72.dp).semantics { contentDescription = "${m.dots.size} readings" }) {
            band(range, scale, 10.dp, 44.dp)
            drawRect(HarmonicColors.Primary, Offset((scale.at(range.value) * size.width - 1.dp.toPx()).coerceIn(0f, size.width - 2.dp.toPx()), 6.dp.toPx()), Size(2.dp.toPx(), 52.dp.toPx()))
            scale.lines.forEach { pump(scale.at(it), 0.dp, 62.dp) }
            dots(m.dots, range, scale)
            val line = 1.5.dp.toPx()
            val foot = 70.dp.toPx()
            listOf(from, to).forEach { drawLine(HarmonicColors.Meta, Offset(it * size.width, 64.dp.toPx()), Offset(it * size.width, foot), line) }
            drawLine(HarmonicColors.Meta, Offset(from * size.width - line / 2, foot), Offset(to * size.width + line / 2, foot), line)
        }
        Text("Goal ±10 %", style = Small, modifier = Modifier.padding(top = 2.dp).centredAt((from + to) / 2))
    }
}

/** "On pump 0.85". */
@Composable
internal fun OnPump(s: SettingTuning, m: Measurement, modifier: Modifier = Modifier) = Text(
    buildAnnotatedString {
        append("On pump ")
        withStyle(SpanStyle(color = HarmonicColors.Ink, fontWeight = FontWeight.SemiBold)) { append(s.lowToHigh(m.programmed) ?: "Unknown") }
    },
    style = Small, modifier = modifier,
)

/** The words round a band and over its figures. */
internal val Small = HarmonicType.Secondary.copy(fontSize = 13.sp)

/** Puts the middle of what it is on [fraction] of the width across, or as near as fits. */
private fun Modifier.centredAt(fraction: Float) = layout { measurable, constraints ->
    val it = measurable.measure(constraints.copy(minWidth = 0))
    val x = (fraction * constraints.maxWidth - it.width / 2f).toInt()
    layout(constraints.maxWidth, it.height) { it.place(x.coerceIn(0, (constraints.maxWidth - it.width).coerceAtLeast(0)), 0) }
}

private fun DrawScope.track(y: Float) {
    var x = 4.dp.toPx()
    while (x < size.width) {
        drawCircle(HarmonicColors.Meta.copy(alpha = 0.6f), 1.dp.toPx(), Offset(x, y))
        x += 8.dp.toPx()
    }
}

/** The dotted line, and over it the [range], cut at the edges, where one wholly past them still shows: more solid the tighter its ± is. */
private fun DrawScope.band(range: Estimate?, scale: Scale, top: Dp, height: Dp) {
    track((top + height / 2).toPx())
    if (range == null) return
    val least = 6.dp.toPx()
    val from = (scale.at(range.lo) * size.width).coerceIn(0f, size.width - least)
    val to = (scale.at(range.hi) * size.width).coerceIn(from + least, size.width)
    val solid = range.margin?.let { ((10 / it).pow(1.35) * 0.85).coerceIn(0.3, 0.75) } ?: 0.3
    for (color in listOf(HarmonicColors.Surface, HarmonicColors.Primary.copy(alpha = solid.toFloat()))) {
        drawRoundRect(color, Offset(from, top.toPx()), Size(to - from, height.toPx()), CornerRadius(6.dp.toPx()))
    }
}

/** The pump's value: a white line with the card's colour round it. */
private fun DrawScope.pump(at: Float, top: Dp, height: Dp) {
    for ((color, out) in listOf(HarmonicColors.Surface to 1.5.dp, HarmonicColors.Ink to 0.dp)) {
        val w = (3.dp + out * 2).toPx()
        drawRoundRect(color, Offset(at * size.width - w / 2, (top - out).toPx()), Size(w, (height + out * 2).toPx()), CornerRadius(w / 2))
    }
}

/**
 * Each reading at its value, greyer outside the [range] and never across the band's ends. Above 15 they are small. One that would touch another is on it, in a
 * stack that stays under the band's middle; once that is full, the next stands beside it. One past the scale is at its edge.
 */
private fun DrawScope.dots(values: List<Double>, range: Estimate, scale: Scale) {
    val small = values.size > 15
    val r = (if (small) 2.5.dp else 4.dp).toPx()
    val rise = (if (small) 6.dp else 8.dp).toPx()
    val high = if (small) 3 else 2
    val (left, right) = r to size.width - r
    val (from, to) = listOf(range.lo, range.hi).map { (scale.at(it) * size.width).coerceIn(left, right) }

    fun stand(those: List<Double>, start: Float, end: Float, color: Color) {
        if (those.isEmpty()) return
        // Too many for the room stand closer together rather than leave it.
        val apart = minOf(r * 2 + 1.dp.toPx(), (end - start) / ((those.size + high - 1) / high))
        val placed = mutableListOf<Pair<Float, Int>>()
        val middle = those.sorted()[those.size / 2]
        for (v in those.sortedBy { abs(it - middle) }) {
            val at = (scale.at(v) * size.width).coerceIn(start, end)
            fun free(x: Float) = (0 until high).firstOrNull { level -> placed.none { it.second == level && abs(it.first - x) < apart } }
            val beside = generateSequence(0f) { it + 1f }.takeWhile { it <= end - start }.flatMap { sequenceOf(at + it, at - it) }.filter { it in start..end }
            val x = beside.firstOrNull { free(it) != null } ?: at
            placed += x to (free(x) ?: 0)
        }
        placed.forEach { (x, level) -> drawCircle(color, r, Offset(x, 48.dp.toPx() - r - rise * level)) }
    }
    stand(values.filter { it < range.lo }, left, (from - r).coerceAtLeast(left), DotOut)
    stand(values.filter { it > range.hi }, (to + r).coerceAtMost(right), right, DotOut)
    stand(values.filter { it in range.lo..range.hi }, minOf(from + r, right), (to - r).coerceIn(minOf(from + r, right), right), HarmonicColors.Ink)
}

/** A dot outside the range. */
private val DotOut = Color(0xFF7D746A)
