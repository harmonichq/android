package com.harmonichq.ui.insights

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/** A measured value's line, and a test's ring. */
internal val EstimateLine = Color(0xFFC3D9F8)
/** The pump's value, no brighter than the rest (Connor, 2026-12-23). */
internal val PumpLine = Color(0xFFB8AFA2)
/** An everyday reading. */
internal val ReadingDot = Color(0xFF8A8278)
/** The bar over a time of day that is not the one chosen. */
private val Bar = HarmonicColors.Handle

/**
 * What a setting's drawings all go by, whatever is chosen: from [lo] to [hi], with the values at [ticks] written beside it. Every range, pump's value and suggestion is in it, and
 * the readings but for those far from the rest, which are not drawn (Connor, 2026-12-23): beyond 1.5 times the middle half's spread, by their logs.
 */
internal class Scale(val lo: Double, val hi: Double) {
    private val step = 10.0.pow(floor(log10((hi - lo) / 6))).let { unit -> listOf(1, 2, 4, 5, 10, 20).map { it * unit }.first { floor(hi / it + EVEN) - ceil(lo / it - EVEN) < 6 } }
    private val decimals = ceil(-log10(step) - EVEN).toInt().coerceAtLeast(0)
    val ticks: List<Pair<Double, String>> = (ceil(lo / step - EVEN).roundToInt()..floor(hi / step + EVEN).roundToInt()).map { (it * step).let { v -> v to format(v, decimals) } }

    /** How far down [v] stands, from 0 at the top; one past an end is at it. */
    fun down(v: Double) = ((hi - v.coerceIn(lo, hi)) / (hi - lo)).toFloat()
    operator fun contains(v: Double) = v in lo..hi

    companion object {
        private const val EVEN = 1e-6

        fun of(s: SettingTuning, vararg also: SettingTuning): Scale? {
            val all = listOf(s) + also
            val stretches = all.flatMap { it.stretches }
            val lines = stretches.flatMap { listOfNotNull(it.programmed, it.suggestion?.suggested) + listOfNotNull(it.measured, it.possible).flatMap { e -> listOf(e.lo, e.value, e.hi) } }
            val near = near((stretches.flatMap { it.readings } + all.flatMap { it.tests }).map { it.value })
            val shown = (lines + near).ifEmpty { return null }
            val room = ((shown.max() - shown.min()) * 0.04).coerceAtLeast(shown.max() * 0.05).coerceAtLeast(0.05)
            return Scale((shown.min() - room).coerceAtLeast(0.0), shown.max() + room)
        }

        private fun near(values: List<Double>): List<Double> {
            val sorted = values.filter { it > 0 }.sorted()
            if (sorted.size < 4) return sorted
            fun at(share: Double) = ln(sorted[((sorted.size - 1) * share).roundToInt()])
            val (low, high) = at(0.25) to at(0.75)
            val reach = 1.5 * (high - low)
            return sorted.filter { ln(it) in low - reach..high + reach }
        }
    }
}

private val EDGE = 20.dp
private val LABELS = 40.dp
private val PLOT_TOP = 44.dp
private val UNDER = 28.dp

/** Where the minutes of the day stand across, with [EDGE] either side and the scale's own [LABELS] at the right. */
private class Across(private val scope: DrawScope, labels: Dp) {
    private val left = with(scope) { EDGE.toPx() }
    private val wide = with(scope) { size.width - EDGE.toPx() * 2 - labels.toPx() }
    fun at(minute: Float) = left + wide * minute / DAY
    fun at(minute: Int) = at(minute.toFloat())

    /** [hours] with a gap at each end that is not midnight, a thin one between half hours. */
    fun span(hours: Hours): Pair<Float, Float> {
        val gap = with(scope) { (if (hours.until - hours.from <= 30) 0.75.dp else 2.dp).toPx() }
        return at(hours.from) + (if (hours.from > 0) gap else 0f) to at(hours.until) - (if (hours.until < DAY) gap else 0f)
    }
}

/**
 * One setting's day, midnight to midnight, [plot] tall (docs/design/tuning-by-time.md). Each of the pump's values once, over a bar for every piece of the day that has it; under it what is possible and what
 * was measured, the pump's own line and, for the [chosen] stretch, the suggestion. Everyday readings are dots behind it all and tests rings in front. [before], a
 * range for each stretch, is dashed. A tap or a drag across [onChoose]s; with many short stretches there are arrows too, and only the chosen one's value. Basal's dots are the chosen one's alone.
 */
@Composable
internal fun DayChart(
    s: SettingTuning, chosen: Int, scale: Scale, modifier: Modifier = Modifier, plot: Dp = 270.dp, rings: List<TuningReading> = s.tests, before: List<Estimate?> = emptyList(), onChoose: ((Int) -> Unit)? = null,
) {
    val texts = rememberTextMeasurer()
    val many = s.stretches.size > 3
    val choose by rememberUpdatedState(onChoose)
    val stretches by rememberUpdatedState(s.stretches)
    val now = s.stretches[chosen]
    /** The stretch nearest [x], of a chart [wide] across. */
    fun Density.pick(x: Float, wide: Int) {
        val minute = (x - EDGE.toPx()) / (wide - EDGE.toPx() * 2 - LABELS.toPx()) * DAY
        fun away(h: Hours) = if (minute < h.from) h.from - minute else (minute - h.until).coerceAtLeast(0f)
        choose?.invoke(stretches.indices.minBy { i -> stretches[i].hours.minOf(::away) })
    }
    val steps = if (onChoose == null || s.stretches.size < 2) Modifier
    else Modifier.pointerInput(Unit) { detectTapGestures { pick(it.x, size.width) } }.pointerInput(Unit) {
        detectHorizontalDragGestures { change, _ -> pick(change.position.x, size.width) }
    }.semantics {
        progressBarRangeInfo = ProgressBarRangeInfo(chosen.toFloat(), 0f..(s.stretches.size - 1).toFloat(), s.stretches.size - 2)
        setProgress { to -> choose?.invoke(to.roundToInt().coerceIn(stretches.indices)); true }
    }
    Box(modifier.fillMaxWidth().height(PLOT_TOP + plot + UNDER)) {
        Canvas(
            Modifier.fillMaxWidth().height(PLOT_TOP + plot + UNDER).then(steps).semantics {
                contentDescription = "Time of day"
                stateDescription = listOfNotNull(now.hours.words ?: "All day", now.programmed?.let { "${s.setting.print(it)} ${s.setting.units}" } ?: "On pump unknown", now.suggestion?.let { "Suggested ${s.setting.print(it.suggested)}" }).joinToString(", ")
            },
        ) { Drawing(this, s, chosen, scale, texts, plot.toPx(), many, rings, before).draw() }
        if (onChoose != null && many) {
            Arrow("Earlier", Modifier.align(Alignment.TopStart).offset(0.dp, (-9).dp).rotate(180f)) { onChoose((chosen - 1).mod(s.stretches.size)) }
            Arrow("Later", Modifier.align(Alignment.TopEnd).offset(0.dp, (-9).dp)) { onChoose((chosen + 1) % s.stretches.size) }
        }
    }
}

@Composable
private fun Arrow(words: String, modifier: Modifier, onClick: () -> Unit) = IconButton(onClick, modifier.size(48.dp)) {
    Icon(HarmonicIcons.Next, contentDescription = words, tint = HarmonicColors.Ink, modifier = Modifier.size(20.dp))
}

private val Hour = HarmonicType.Label
private val Value = HarmonicType.Body.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
private val Pill = HarmonicType.Label.copy(fontWeight = FontWeight.SemiBold, color = HarmonicColors.OnPrimary)

private class Drawing(
    private val scope: DrawScope, private val s: SettingTuning, private val chosen: Int, private val scale: Scale, private val texts: TextMeasurer, private val tall: Float, private val many: Boolean,
    private val rings: List<TuningReading>, private val before: List<Estimate?>,
) {
    private val x = Across(scope, LABELS)
    private val top = with(scope) { PLOT_TOP.toPx() }
    private fun y(v: Double) = top + scale.down(v) * tall

    fun draw() = with(scope) {
        val small = tall < 150.dp.toPx()
        scale.ticks.filterIndexed { i, _ -> !small || i % 2 == 0 }.forEach { (v, words) ->
            drawLine(HarmonicColors.Rule.copy(alpha = 0.6f), Offset(EDGE.toPx(), y(v)), Offset(x.at(DAY), y(v)), 1.dp.toPx())
            words(words, Hour, size.width - EDGE.toPx(), y(v), 1f)
        }
        s.stretches.forEachIndexed { i, stretch -> if (s.setting != Setting.Basal || i == chosen) dots(stretch, i == chosen) }
        s.stretches.forEachIndexed(::stretch)
        rings.forEach { r -> across(r)?.let { ring(Offset(it, y(r.value)), if (s.stretches[chosen].let { p -> if (s.setting == Setting.Basal) p.atNight else r.minute!! in p }) 1f else 0.65f) } }
        s.stretches[chosen].suggestion?.let(::pill)
        hours()
    }

    /** Where a test is across the day: at its time, and an overnight one midway from there to its end at 6 AM. */
    private fun across(test: TuningReading) = test.minute?.let { x.at(if (s.setting == Setting.Basal && it < NIGHT_ENDS) (it + NIGHT_ENDS) / 2 else it) }

    /** A meal is at its time. A night is one reading of all the stretch's half hours, so the nights stand side by side across it, or they would be in one place. */
    private fun dots(stretch: Stretch, on: Boolean) = with(scope) {
        val all = stretch.hours.sumOf { it.until - it.from }
        fun side(i: Int): Float {
            val along = ((i * 0.618f) % 1 * 0.9f + 0.05f) * all
            val first = stretch.hours.first()
            val length = first.until - first.from
            return if (along < length) first.from + along else stretch.hours.last().from + along - length
        }
        stretch.readings.filter { it.value in scale }.forEachIndexed { i, r ->
            val at = if (s.setting == Setting.Basal) side(i) else r.minute?.toFloat() ?: return@forEachIndexed
            drawCircle(ReadingDot.copy(alpha = if (on) 0.75f else 0.45f), 2.5.dp.toPx(), Offset(x.at(at), y(r.value)))
        }
    }

    private fun stretch(i: Int, p: Stretch) = with(scope) {
        val on = i == chosen
        val a = if (on) 1f else 0.65f
        p.hours.forEach { h ->
            val (from, to) = x.span(h)
            fun line(v: Double, color: Color, width: Dp, dashes: PathEffect? = null) = drawLine(color, Offset(from, y(v)), Offset(to, y(v)), width.toPx(), pathEffect = dashes)
            fun box(e: Estimate) = (minOf(y(e.hi), y(e.value) - 1.dp.toPx())) to maxOf(y(e.lo), y(e.value) + 1.dp.toPx())
            p.possible?.let { e ->
                val (up, down) = box(e)
                piece(h, up, down, 4.dp, HarmonicColors.Primary.copy(alpha = 0.18f * a))
                if (on) piece(h, up, down, 4.dp, HarmonicColors.Primary.copy(alpha = 0.45f), Stroke(1.dp.toPx()))
            }
            p.measured?.let { e ->
                val (up, down) = box(e)
                piece(h, up, down, 3.dp, HarmonicColors.Primary.copy(alpha = 0.34f * a))
                piece(h, up, down, 3.dp, HarmonicColors.Primary.copy(alpha = 0.8f * a), Stroke(1.dp.toPx()))
                line(e.value, EstimateLine.copy(alpha = a), 2.dp)
            }
            before.getOrNull(i)?.let { e -> box(e).let { (up, down) -> piece(h, up, down, 4.dp, HarmonicColors.Meta.copy(alpha = 0.8f * a), Stroke(1.dp.toPx(), pathEffect = dashes(3.dp))) } }
            p.programmed?.let { v ->
                line(v, HarmonicColors.Canvas.copy(alpha = 0.6f * a), 4.dp)
                line(v, PumpLine.copy(alpha = a), 2.dp)
            }
            if (on) p.suggestion?.let { line(it.suggested, HarmonicColors.Primary, 2.dp, dashes(4.dp)) }
            if (s.stretches.size > 1) piece(h, 30.dp.toPx(), 33.dp.toPx(), 1.5.dp, if (on) HarmonicColors.Primary else Bar.copy(alpha = a))
        }
        val (from, to) = p.hours.maxBy { it.until - it.from }.let { x.at(it.from) to x.at(it.until) }
        val middle = ((from + to) / 2).coerceIn((if (many) 72 else 40).dp.toPx(), size.width - (if (many) 92 else 60).dp.toPx())
        val shown = p.programmed?.takeIf { on || !many }?.let { words(s.setting.print(it), Value.copy(color = if (on) HarmonicColors.Ink else HarmonicColors.Meta), middle, 15.dp.toPx(), 0.5f) }
        if (!on && p.suggestion != null) {
            if (many) drawCircle(HarmonicColors.Primary, 3.dp.toPx(), Offset((from + to) / 2, 25.dp.toPx()))
            else drawCircle(HarmonicColors.Primary, 3.dp.toPx(), Offset((shown?.right ?: middle) + 8.dp.toPx(), 15.dp.toPx()))
        }
    }

    private fun dashes(length: Dp) = with(scope) { PathEffect.dashPathEffect(floatArrayOf(length.toPx(), length.toPx())) }

    /** From [up] to [down] over [hours], its corners round but at midnight, where the day goes on. */
    private fun piece(hours: Hours, up: Float, down: Float, corner: Dp, color: Color, stroke: Stroke? = null) = with(scope) { drawPiece(x.span(hours), hours, up, down, corner, color, stroke) }

    private fun ring(at: Offset, alpha: Float) = with(scope) {
        drawCircle(HarmonicColors.Canvas, 4.dp.toPx(), at)
        drawCircle(EstimateLine.copy(alpha = alpha), 4.dp.toPx(), at, style = Stroke(2.dp.toPx()))
    }

    /** The suggested value on its line, clear of the rings where there is room; left off a stretch it would not fit. */
    private fun pill(suggestion: SettingSuggestion) = with(scope) {
        val widest = s.stretches[chosen].hours.maxBy { it.until - it.from }
        val (from, to) = x.span(widest)
        if (to - from < 56.dp.toPx()) return@with
        val words = texts.measure(s.setting.print(suggestion.suggested), Pill)
        val (wide, high) = maxOf(32.dp.toPx(), words.size.width + 12.dp.toPx()) to 18.dp.toPx()
        val line = y(suggestion.suggested)
        val middle = (from + to) / 2
        val clear = listOf(0, -40, 40, -80, 80, -120, 120).map { middle + it.dp.toPx() }.filter { it - wide / 2 > from && it + wide / 2 < to }
            .firstOrNull { at -> rings.none { r -> (across(r) ?: return@none false).let { abs(it - at) } < wide / 2 + 6.dp.toPx() && abs(y(r.value) - line) < 14.dp.toPx() } } ?: middle
        drawRoundRect(HarmonicColors.Primary, Offset(clear - wide / 2, line - high / 2), Size(wide, high), CornerRadius(high / 2))
        drawText(words, topLeft = Offset(clear - words.size.width / 2f, line - words.size.height / 2f))
    }

    /** The chosen stretch's own hours first, then midnight, noon, 6 AM and 6 PM where they fit. */
    private fun hours() = with(scope) {
        val line = top + tall + 16.dp.toPx()
        val taken = mutableListOf<Rect>()
        val own = s.stretches[chosen].hours.flatMap { listOf(it.from, it.until) }.filter { it in 1 until DAY }.distinct().sorted()
        val style = if (many) Hour.copy(color = HarmonicColors.Ink) else Hour
        fun put(words: String, at: Float, side: Float, style: TextStyle = Hour, always: Boolean = false) {
            val wide = texts.measure(words, style).size.width
            val left = at - wide * side
            val apart = 5.dp.toPx()
            if (always || taken.none { left < it.right + apart && left + wide > it.left - apart }) taken += words(words, style, at, line, side)
        }
        if (own.size == 2 && x.at(own[1]) - x.at(own[0]) < 48.dp.toPx()) {
            val words = block(own[0], own[1])
            // Between two pieces of the chosen one, they are another's hours.
            val style = if (s.stretches[chosen].hours.size == 1) Hour.copy(color = HarmonicColors.Ink) else Hour
            val half = texts.measure(words, style).size.width / 2f
            put(words, ((x.at(own[0]) + x.at(own[1])) / 2).coerceAtLeast(EDGE.toPx() + half), 0.5f, style, always = true)
        } else own.forEach { put(time(it), x.at(it), 0.5f, style, always = true) }
        put("12 AM", EDGE.toPx(), 0f)
        put("12 AM", x.at(DAY), 1f)
        listOf(720, 360, 1080).forEach { put(time(it), x.at(it), 0.5f) }
    }

    /** [words] on the middle line [y], with [side] of them left of [x]; where they stand. */
    private fun words(words: String, style: TextStyle, x: Float, y: Float, side: Float): Rect = with(scope) {
        val text = texts.measure(words, style)
        val at = Offset(x - text.size.width * side, y - text.size.height / 2f)
        drawText(text, topLeft = at)
        Rect(at, Size(text.size.width.toFloat(), text.size.height.toFloat()))
    }
}

private fun DrawScope.drawPiece(span: Pair<Float, Float>, hours: Hours, up: Float, down: Float, corner: Dp, color: Color, stroke: Stroke? = null) {
    val half = (stroke?.width ?: 0f) / 2
    val r = CornerRadius(minOf(corner.toPx(), (down - up) / 2, (span.second - span.first) / 2).coerceAtLeast(0f))
    val left = if (hours.from > 0) r else CornerRadius.Zero
    val right = if (hours.until < DAY) r else CornerRadius.Zero
    val path = Path().apply { addRoundRect(RoundRect(Rect(span.first + half, up + half, span.second - half, down - half), left, right, right, left)) }
    if (stroke == null) drawPath(path, color) else drawPath(path, color, style = stroke)
}

/** The day in short, as Insights lists it: the ranges and the pump's value on [scale], the one the setting's page has. */
@Composable
internal fun DayRow(s: SettingTuning, scale: Scale?, height: Dp, modifier: Modifier = Modifier) = Canvas(modifier.fillMaxWidth().height(height)) {
    if (scale == null) return@Canvas
    val x = Across(this, 0.dp)
    val inset = 2.dp.toPx()
    fun y(v: Double) = inset + scale.down(v) * (size.height - inset * 2)
    for (p in s.stretches) for (h in p.hours) {
        val span = x.span(h)
        fun line(v: Double, color: Color, width: Dp) = drawLine(color, Offset(span.first, y(v)), Offset(span.second, y(v)), width.toPx())
        p.possible?.let { drawPiece(span, h, y(it.hi), y(it.lo), 4.dp, HarmonicColors.Primary.copy(alpha = 0.14f)) }
        p.measured?.let {
            drawPiece(span, h, minOf(y(it.hi), y(it.value) - 1.dp.toPx()), maxOf(y(it.lo), y(it.value) + 1.dp.toPx()), 3.dp, HarmonicColors.Primary.copy(alpha = 0.4f))
            line(it.value, EstimateLine.copy(alpha = 0.8f), 1.5.dp)
        }
        p.programmed?.let {
            line(it, HarmonicColors.Canvas.copy(alpha = 0.6f), 4.dp)
            line(it, PumpLine, 2.dp)
        }
    }
}

/** The day's hours under a [DayRow]. */
@Composable
internal fun HourAxis(modifier: Modifier = Modifier) {
    val texts = rememberTextMeasurer()
    Canvas(modifier.fillMaxWidth().height(24.dp)) {
        val x = Across(this, 0.dp)
        listOf(0 to 0f, 360 to 0.5f, 720 to 0.5f, 1080 to 0.5f, DAY to 1f).forEach { (minute, side) ->
            val words = texts.measure(time(minute), Hour)
            drawText(words, topLeft = Offset(x.at(minute) - words.size.width * side, 4.dp.toPx()))
        }
    }
}
