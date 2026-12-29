package com.harmonichq.ui.now

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.sp
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.ui.pump.DeliveredBolus
import com.harmonichq.ui.theme.CardPalette
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType
import com.harmonichq.ui.theme.Inter
import kotlin.math.abs

/** The line's colour above 180, in range, and under 70, as Now draws it. */
private val LineHigh = HarmonicColors.GlucoseHigh
private val LineInRange = HarmonicColors.InRangeLine
private val LineLow = HarmonicColors.GlucoseLow
internal val TargetLine = CardPalette.Now.targetLine
private val Fill = Color(0xFF7F9BBF)

/** A break in the line, and in basal's: readings, or the pump's records, further apart than this are not joined. */
const val GAP_MS = 15 * 60_000L

/**
 * Glucose over the last [hours] to [NowState.nowMs]: the target lines at 70 and 180, the line
 * coloured by range over a soft fill, the delivery track under it, and four times. The latest reading
 * ends the line in a ringed dot. Once it is old, the line stops at a solid dot and a dotted trail runs
 * on to a hollow ring at now; once it counts as no reading, the line just stops at its dot.
 *
 * With Forecast on chart on, the 3 and 6 hour charts run [AHEAD_MS] past now, and their one line
 * ([NowModel.onChart]) starts at the reading (#177). As far as the pump forecasts, 30 minutes, it is solid
 * and blue with dots at 15 and 30: the model's copy of the pump's two forecasts (#209). From there it goes
 * on dashed and fainter. A ring, or a line pointing there from its value, marks Lowest. Off, and at 12 and
 * 24 hours, Lowest stands at the right edge, its ring on the chart's own scale. [NowModel.ahead] says what
 * takes its place when there is none; a tap on any of them opens the Forecast page, [onForecast].
 *
 * The track (#238): the boluses as dots, those close together as one pill (#245), the latest with its amount or
 * total, over the basal rate as a stepped line, with the rate now at its end.
 */
@Composable
internal fun GlucoseChart(model: NowModel, hours: Int, onForecast: () -> Unit, modifier: Modifier = Modifier) {
    val text = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val word = (model.ahead as? Ahead.None)?.let { text.measure(it.word, WordStyle).size.width } ?: 0
        val plot = Plot(model, hours, Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()), LocalDensity.current.density, word, (model.ahead as? Ahead.Lowest)?.let { text.measure(lowestWords(it.mgdl), LowestStyle).size.width } ?: 0)
        val says = chartDescription(hours) + if (plot.forecast.isEmpty()) "" else ", $PUMPS and $HARMONICS" + (model.ahead as? Ahead.Lowest)?.let { ", ${lowestText(it.mgdl)}" }.orEmpty()
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = says }) {
            glucose(plot, text)
            track(plot, text)
        }
        val track = listOfNotNull(
            plot.marks.lastOrNull()?.let {
                val amount = "${NowModel.thousandths(it.sumOf(DeliveredBolus::milliunits))} U"
                val ago = "${NowModel.ago(model.state.nowMs - it.last().timeMs)} ago"
                if (it.size == 1) "Bolus $amount $ago" else "${it.size} boluses $amount, last $ago"
            },
            plot.basalNow?.let { "Basal $it U/h" },
        )
        if (track.isNotEmpty()) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(TRACK).semantics { contentDescription = track.joinToString(", ") })
        model.ahead?.let { AheadLabel(it, plot, onForecast) }
    }
}

/** The track's height with the times under it. */
private val TRACK = 72.dp

/** The word where Lowest would be. */
private val WordStyle = HarmonicType.Body.copy(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = HarmonicColors.Amber)

/** Lowest's words, and "Forecast". */
private val LowestStyle = HarmonicType.Label.copy(lineHeight = 16.sp)

/** Lowest beside its mark on the forecast. */
private fun lowestWords(mgdl: Int) = buildAnnotatedString {
    append("Lowest ")
    withStyle(SpanStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = lowestColor(mgdl))) { append(mgdlText(mgdl)) }
}

private val LabelStyle = TextStyle(fontFamily = Inter, fontSize = 12.sp, color = HarmonicColors.Meta, fontFeatureSettings = "tnum")

/** Where everything on the chart sits, in pixels: [size] at [dp] pixels to the dp, with room at the right edge for a word [wordWidth] wide. Lowest's own words are [lowestWidth] wide. */
private class Plot(val model: NowModel, hours: Int, val size: Size, val dp: Float, wordWidth: Int, lowestWidth: Int) {
    private val state = model.state
    val now = state.nowMs
    val start = now - hours * 3_600_000L

    /** Whether the chart runs on past now. An answer with no line has nothing to draw there. */
    val runsOn = state.forecastOnChart && hours <= 6 && (model.forecast !is ForecastNow.Answer || model.onChart != null)
    val end = if (runsOn) now + AHEAD_MS else now
    val forecast = model.onChart?.takeIf { runsOn }?.points().orEmpty()
    val dotTimes = model.onChart?.let { listOf(it.readingMs + 3 * STEP_MS, it.readingMs + 6 * STEP_MS) }.orEmpty()
    private val lowest = (model.ahead as? Ahead.Lowest)?.mgdl
    /** Where the drawn forecast has its lowest. */
    val lowestPoint = model.onChart?.takeIf { runsOn }?.lowestPoint()

    val x1 = size.width - if (runsOn) 34 * dp else maxOf(72 * dp, wordWidth + 28 * dp)
    val xNow = x(now)

    /** The track: its boluses' row, and the foot of basal's. */
    val bolusY = size.height - 57 * dp
    val basalFoot = size.height - 22 * dp
    /** The words under the plot end above this. */
    private val trackTop = bolusY - 9 * dp

    private val range = chartRange(state.readings, start, now)
    private val ahead = forecast.map { it.second.toFloat() } + listOfNotNull(lowest?.toFloat())
    private val lo = minOf(range.first, (ahead.minOrNull() ?: Float.MAX_VALUE) - 10)
    private val hi = maxOf(range.second, (ahead.maxOrNull() ?: 0f) + 10)
    private val y0 = 14 * dp

    /** Where the plot must end for [room] under [g], before the track begins. */
    private fun endFor(g: Number, room: Float): Float {
        val up = (g.toFloat() - lo) / (hi - lo)
        return (trackTop - room - up * y0) / (1 - up)
    }

    /** The foot of the plot: over the track, and higher where a low Lowest needs the room for its words. */
    var y1 = minOf(
        size.height - 76 * dp,
        when {
            lowest == null -> Float.MAX_VALUE
            runsOn -> endFor(lowest, 24 * dp)
            lowest < NowModel.LOW_UNDER -> minOf(endFor(lowest, 8 * dp), endFor(NowModel.LOW_UNDER, EDGE_WORDS * dp + 11 * dp))
            else -> Float.MAX_VALUE
        },
    )
        private set

    /** Whether a dot is in the way of Lowest's ring: a line points there from its words instead, as a map names a place too small for its name. */
    val pointed = lowestPoint?.let { (t, g) ->
        val at = Offset(x(t), y(g))
        val inTheWay = forecast.any { it.first in dotTimes && (at - Offset(x(it.first), y(it.second))).getDistance() < 10 * dp } ||
            model.latest?.let { (at - Offset(x(it.timeMs), y(chartValue(it)))).getDistance() < 16 * dp } == true
        if (inTheWay) y1 = minOf(y1, endFor(g, 32 * dp))
        inTheWay
    } ?: false

    fun x(t: Long) = x1 * (t - start) / (end - start).toFloat()
    fun y(g: Number) = y1 - (g.toFloat() - lo) / (hi - lo) * (y1 - y0)
    fun placed(points: List<Pair<Long, Double>>) = points.map { (t, g) -> Offset(x(t), y(g)) }

    /** The left of Lowest's words where a line points from them, 14 dp right of the place, or less where the chart ends. */
    val pointedLeft = lowestPoint?.let { (t, _) -> minOf(x(t) + 14 * dp, size.width - lowestWidth - CHEVRON * dp) } ?: 0f

    /**
     * The line from Lowest's words towards [at], where the forecast has it. It stops short of the forecast's line and of
     * any dot in its way, so that it covers neither; there is none where that leaves nothing of it.
     */
    fun pointer(at: Offset): Pair<Offset, Offset>? {
        // Beside the words, or over them where they reach well back under the place.
        val beside = pointedLeft - 4 * dp
        val from = if (beside > at.x - 8 * dp) Offset(beside, at.y + POINTED * dp) else Offset(at.x, at.y + (POINTED - 11) * dp)
        val dots = placed(forecast.filter { it.first in dotTimes }).map { it to DOT } +
            listOfNotNull(model.latest?.let { Offset(x(it.timeMs), y(chartValue(it))) to HALO })
        return (0 until STEPS).map { at + (from - at) * (it / STEPS.toFloat()) }
            .firstOrNull { p -> p.y >= at.y + 4 * dp && dots.all { (dot, r) -> (p - dot).getDistance() >= (r + 2.5f) * dp } }
            ?.let { from to it }
    }

    /**
     * The boluses' marks, oldest first: each bolus alone, or with its neighbours where their dots would run
     * together at these hours.
     */
    val marks: List<List<DeliveredBolus>> =
        model.boluses.filter { it.timeMs >= start }
            .fold(mutableListOf<MutableList<DeliveredBolus>>()) { marks, b ->
                marks.apply { if (isNotEmpty() && x(b.timeMs) - x(last().last().timeMs) < TOGETHER * dp) last().add(b) else add(mutableListOf(b)) }
            }

    /** The rate the pump runs now, known only while it is connected. */
    val basalNow: String? = model.pump.basal?.takeIf { model.pump.connected }?.let { NowModel.decimal(it, 2) }

    /**
     * Basal from the chart's start to now, or to when the pump was last heard: each stretch it is known for, the
     * last step of one its end. It goes on from the pump's latest record only while that is within [GAP_MS].
     */
    val basal: List<List<BasalStep>> = run {
        val heard = if (model.pump.connected) now else minOf(now, model.pump.asOf?.toEpochMilli() ?: start)
        val latest = state.basal.lastOrNull()?.timeMs ?: start
        val until = if (heard - latest > GAP_MS) latest else heard
        val steps = state.basal.filter { it.timeMs < until }
        val drawn = steps.dropLastWhile { it.timeMs > start }.takeLast(1).map { it.copy(timeMs = start) } + steps.filter { it.timeMs > start }
        val stretches = mutableListOf<MutableList<BasalStep>>()
        if (until > start) (drawn + BasalStep(until, null)).zipWithNext { a, b ->
            if (a.unitsPerHour == null) return@zipWithNext
            if (stretches.lastOrNull()?.last() != a) stretches.add(mutableListOf(a))
            stretches.last().add(if (b.unitsPerHour == null) a.copy(timeMs = b.timeMs) else b)
        }
        stretches
    }

    /** Whether Lowest's word stands under its value, at the right edge: a low one, or one with 180 close above it. */
    val wordUnder = lowest != null && (lowest < NowModel.LOW_UNDER || y(lowest) - y(180) < 48 * dp)

    /** The middle of the words at the right edge, by [g] and clear of the target lines' numbers. */
    fun edgeWords(g: Int): Float {
        val middle = y(g) + (if (g == lowest) (if (wordUnder) 8 else -8) else -3) * dp
        val half = EDGE_WORDS * dp / 2
        val number = 6 * dp
        return listOf(0f to y(180) - number, y(180) + number to y(70) - number, y(70) + number to trackTop)
            .filter { (top, foot) -> foot - top >= 2 * half }
            .map { (top, foot) -> middle.coerceIn(top + half, foot - half) }
            .minByOrNull { abs(it - middle) } ?: middle
    }

    companion object {
        /** The radius of a dot at 15 and at 30 minutes, and of the latest reading's with its halo, dp. */
        const val DOT = 4
        const val HALO = 10
        /** How far under its point the middle of Lowest's words is when a line points there, dp. */
        const val POINTED = 24
        /** The chevron after Lowest's words, with the space before it, dp. */
        const val CHEVRON = 14
        /** How finely the line pointing at Lowest is cut short. */
        private const val STEPS = 48
        /** The height of the two lines at the right edge, dp. */
        private const val EDGE_WORDS = 32
        /** Boluses with their dots' middles nearer than this, dp, are one mark. */
        private const val TOGETHER = 12
    }
}

private fun DrawScope.glucose(plot: Plot, text: TextMeasurer) = with(plot) {
    val state = model.state
    // Target lines and their numbers.
    for (g in listOf(180, 70)) {
        drawLine(
            TargetLine, Offset(0f, y(g)), Offset(x1 + 6 * dp, y(g)), strokeWidth = 1.5f * dp,
            cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.01f, 6 * dp)),
        )
        val m = text.measure(g.toString(), LabelStyle)
        drawText(m, topLeft = Offset(size.width - m.size.width, y(g) + 4 * dp - m.firstBaseline))
    }

    // The line, broken where readings stop, over its fill.
    val runs = mutableListOf<MutableList<Offset>>()
    var last: GlucoseReading? = null
    for (r in state.readings.filter { it.timeMs in (start - GAP_MS)..now }) {
        if (last == null || r.timeMs - last.timeMs > GAP_MS) runs.add(mutableListOf())
        runs.last().add(Offset(x(r.timeMs), y(chartValue(r))))
        last = r
    }
    val foot = y1 + 4 * dp
    clipRect(right = x1 + 1) {
        val top = runs.flatten().minOfOrNull { it.y } ?: foot
        for (run in runs) {
            val path = smooth(run)
            val fill = Path().apply {
                addPath(path)
                lineTo(run.last().x, foot)
                lineTo(run.first().x, foot)
                close()
            }
            drawPath(fill, Brush.verticalGradient(listOf(Fill.copy(alpha = 0.34f), Fill.copy(alpha = 0f)), startY = top, endY = foot))
            banded(path, y(180), y(70), 3.5f * dp)
        }
    }

    // The forecast: as far as the pump's own goes, then on from there.
    if (forecast.isNotEmpty()) {
        // One curve in two parts, so that it does not bend where they meet.
        val line = placed(forecast)
        val joint = forecast.indexOfFirst { it.first == dotTimes.last() }.let { if (it < 0) line.lastIndex else it }
        clipRect(right = x1) { drawPath(smooth(line, from = joint), HarmonicColors.Ink.copy(alpha = 0.55f), style = forecastStroke(dp)) }
        drawPath(smooth(line, to = joint), HarmonicColors.Primary, style = Stroke(2.5f * dp, cap = StrokeCap.Round))
        placed(forecast.filter { it.first in dotTimes }).forEach { drawCircle(HarmonicColors.Primary, Plot.DOT * dp, it) }
    }

    // Lowest's mark; its words are [AheadLabel]'s. The reading's dot is drawn over it.
    val drawn = lowestPoint
    val lowest = model.ahead as? Ahead.Lowest
    if (drawn != null && lowest != null) {
        val at = Offset(x(drawn.first), y(drawn.second))
        if (pointed) {
            pointer(at)?.let { (from, to) -> drawLine(lowestColor(lowest.mgdl), from, to, strokeWidth = 1.5f * dp, cap = StrokeCap.Round) }
        } else {
            drawCircle(HarmonicColors.Canvas, 5 * dp, at)
            drawCircle(lowestColor(lowest.mgdl), 5 * dp, at, style = Stroke(2 * dp))
        }
    } else if (lowest != null) {
        drawCircle(lowestColor(lowest.mgdl), 4.5f * dp, Offset(x1 + 15 * dp, y(lowest.mgdl)), style = Stroke(2 * dp))
    }

    // The end of the line: the latest reading, and with an old one, the trail to now.
    val latest = model.latest
    if (latest != null && latest.timeMs >= start) {
        val p = Offset(x(latest.timeMs), y(chartValue(latest)))
        val c = rangeColor(latest)
        if (model.level == Level.Old) {
            drawCircle(c, 5.5f * dp, p)
            if (p.x + 12 * dp < xNow - 10 * dp) {
                drawLine(
                    HarmonicColors.Meta, Offset(p.x + 12 * dp, p.y), Offset(xNow - 10 * dp, p.y), strokeWidth = 3 * dp,
                    cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.01f, 8 * dp)),
                )
            }
            drawCircle(HarmonicColors.Meta, 5.5f * dp, Offset(xNow, p.y), style = Stroke(2.5f * dp))
        } else {
            drawCircle(c.copy(alpha = 0.28f), Plot.HALO * dp, p)
            drawCircle(Color.White, 5.5f * dp, p)
            drawCircle(c, 5.5f * dp, p, style = Stroke(3 * dp))
        }
    }

    // Four times; now is the brighter one, the last unless the chart runs on.
    val times = if (runsOn) listOf(start, (start + now) / 2, now, end) else (0..3).map { start + (now - start) * it / 3 }
    for ((i, t) in times.withIndex()) {
        val m = text.measure(NowModel.at(t, state), if (t == now) LabelStyle.copy(color = HarmonicColors.Ink) else LabelStyle)
        val left = when (i) {
            0 -> 0f
            times.lastIndex -> x1 - m.size.width
            else -> x(t) - m.size.width / 2f
        }
        drawText(m, topLeft = Offset(left, size.height - 6 * dp - m.firstBaseline))
    }
}

/** The boluses over the basal rate. */
private fun DrawScope.track(plot: Plot, text: TextMeasurer) = with(plot) {
    fun figure(value: String, unit: String) = text.measure(
        buildAnnotatedString {
            withStyle(SpanStyle(color = HarmonicColors.Ink)) { append(value) }
            append(" $unit")
        },
        LabelStyle,
    )
    fun TextLayoutResult.at(left: Float, middle: Float) = drawText(this, topLeft = Offset(left, middle - size.height / 2f))

    // Its row is 21 dp high for the lock's 1.6 U/h, or for the most in these hours.
    val top = maxOf(1.6, basal.flatten().maxOfOrNull { it.unitsPerHour ?: 0.0 } ?: 0.0)
    for (stretch in basal) {
        fun y(step: BasalStep) = basalFoot - dp - ((step.unitsPerHour ?: 0.0) / top).toFloat() * 21 * dp
        val line = Path().apply {
            moveTo(x(stretch[0].timeMs), y(stretch[0]))
            stretch.zipWithNext { a, b ->
                lineTo(x(b.timeMs), y(a))
                lineTo(x(b.timeMs), y(b))
            }
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(x(stretch.last().timeMs), basalFoot)
            lineTo(x(stretch[0].timeMs), basalFoot)
            close()
        }
        drawPath(fill, HarmonicColors.Primary.copy(alpha = 0.3f))
        drawPath(line, HarmonicColors.Primary, style = Stroke(1.5f * dp, join = StrokeJoin.Round))
    }
    basalNow?.let {
        val name = text.measure("Basal", LabelStyle)
        val rate = figure(it, "U/h")
        fun left(m: TextLayoutResult) = if (runsOn) xNow + 12 * dp else size.width - m.size.width
        name.at(left(name), bolusY)
        drawText(rate, topLeft = Offset(left(rate), basalFoot - dp - rate.firstBaseline))
    }

    val r = 4.5f * dp
    for (mark in marks) {
        val from = x(mark.first().timeMs)
        drawRoundRect(HarmonicColors.Primary, Offset(from - r, bolusY - r), Size(x(mark.last().timeMs) - from + 2 * r, 2 * r), CornerRadius(r))
    }
    marks.lastOrNull()?.let { mark ->
        val m = figure(NowModel.thousandths(mark.sumOf(DeliveredBolus::milliunits)), "U")
        val left = x(mark.first().timeMs) - 10 * dp - m.size.width
        // Left of its mark; where another mark or the chart's edge is in the way, over the row, still ending at its own.
        if (left >= 0 && marks.dropLast(1).none { x(it.last().timeMs) >= left - 5 * dp }) {
            m.at(left, bolusY)
        } else {
            m.at((x(mark.last().timeMs) + r - m.size.width).coerceAtLeast(0f), bolusY - 13 * dp)
        }
    }
}

/** Lowest's words, or what stands in their place, with the chevron that says it opens the Forecast page. */
@Composable
private fun AheadLabel(ahead: Ahead, plot: Plot, onForecast: () -> Unit) {
    val dp = plot.dp
    val drawn = plot.lowestPoint
    val place: (IntSize) -> Offset = { box ->
        if (ahead is Ahead.Lowest && drawn != null) {
            val at = Offset(plot.x(drawn.first), plot.y(drawn.second))
            val left = if (plot.pointed) plot.pointedLeft else maxOf(at.x - box.width / 2f, plot.xNow + 4 * dp)
            Offset(left.coerceAtMost(plot.size.width - box.width), at.y + (if (plot.pointed) Plot.POINTED else 16) * dp - box.height / 2f)
        } else {
            val middle = when {
                ahead is Ahead.Lowest -> plot.edgeWords(ahead.mgdl)
                plot.runsOn -> plot.y(120) - 3 * dp
                else -> plot.edgeWords(120)
            }
            Offset(if (plot.runsOn) plot.xNow + 14 * dp else plot.size.width - box.width, middle - box.height / 2f)
        }
    }
    Box(
        Modifier
            .layout { label, room ->
                val placed = label.measure(Constraints())
                layout(room.maxWidth, room.maxHeight) { placed.place(place(IntSize(placed.width, placed.height)).round()) }
            }
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(onClickLabel = "Forecast", role = Role.Button, onClick = onForecast),
        contentAlignment = if (plot.runsOn) Alignment.CenterStart else Alignment.CenterEnd,
    ) {
        val word = LowestStyle
        if (ahead is Ahead.Lowest) {
            val color = lowestColor(ahead.mgdl)
            if (drawn != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(lowestWords(ahead.mgdl), style = LowestStyle, maxLines = 1)
                    Chevron(12.dp)
                }
            } else {
                val name = @Composable { Text("Lowest", style = word, maxLines = 1) }
                Column(horizontalAlignment = Alignment.End) {
                    if (!plot.wordUnder) name()
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(mgdlText(ahead.mgdl), style = HarmonicType.Body.copy(fontSize = 15.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, color = color), maxLines = 1)
                        Chevron(12.dp)
                    }
                    if (plot.wordUnder) name()
                }
            }
        } else {
            Column(horizontalAlignment = if (plot.runsOn) Alignment.Start else Alignment.End) {
                Text("Forecast", style = word, maxLines = 1)
                if (ahead is Ahead.None) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(ahead.word, style = WordStyle, maxLines = 1)
                        Chevron(12.dp)
                    }
                } else {
                    Box(Modifier.padding(top = 2.dp)) { Ring(16.dp) }
                }
            }
        }
    }
}

/** Lowest is red under the low threshold, and named either way. */
private fun lowestColor(mgdl: Int) = if (mgdl < NowModel.LOW_UNDER) HarmonicColors.GlucoseLow else HarmonicColors.Ink

/** How far past now the chart runs with a forecast. */
private const val AHEAD_MS = 2 * 3_600_000L
/** The forecast gives a value every five minutes. */
private const val STEP_MS = 5 * 60_000L

/** The forecast's line in time: from the reading it used, a value every [STEP_MS]. */
private fun ForecastNow.Answer.points(): List<Pair<Long, Double>> =
    listOfNotNull(bloodSugar?.let { readingMs to it.toDouble() }) + line.orEmpty().mapIndexed { i, g -> readingMs + (i + 1) * STEP_MS to g }

/** Where the forecast has its [ForecastNow.Answer.lowest], the figure Now's words give, on its line. */
private fun ForecastNow.Answer.lowestPoint(): Pair<Long, Double>? =
    lowest?.let { g -> lowestInMinutes?.let { m -> (readingMs + m * 60_000L).let { t -> t to (points().firstOrNull { it.first == t }?.second ?: g.toDouble()) } } }

private fun lowestText(mgdl: Int) = "Lowest ${mgdlText(mgdl)}"

/** The names of the forecast's two parts, for a screen reader. */
private const val PUMPS = "Pump's forecast"
private const val HARMONICS = "Harmonic's forecast"

/** How the forecast's line is drawn, never filled. It starts under the 30-minute dot, and its first whole dash at that dot's edge. */
private fun forecastStroke(dp: Float) =
    Stroke(2 * dp, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5 * dp, 5 * dp), phase = (10 - Plot.DOT) * dp))

/** Where a reading sits on the chart; Dexcom's bounds sit at 40 and 400. */
internal fun chartValue(r: GlucoseReading) = r.mgdl ?: if (r.bound == Bound.BELOW) 40 else 400

/**
 * The chart's y range for the hours [startMs] to [endMs]: 50 to 220, widened to the lowest reading
 * −10 and the highest +10 over [readings] from a gap before [startMs].
 */
internal fun chartRange(readings: List<GlucoseReading>, startMs: Long, endMs: Long): Pair<Float, Float> {
    val values = readings.filter { it.timeMs in (startMs - GAP_MS)..endMs }.map { chartValue(it) }
    val lo = minOf(50, (values.minOrNull() ?: 50) - 10).toFloat()
    val hi = maxOf(220, (values.maxOrNull() ?: 220) + 10).toFloat()
    return lo to hi
}

/** A reading's colour on the chart, by its range, in [palette]'s colours (Now's by default). */
internal fun rangeColor(r: GlucoseReading, palette: CardPalette = CardPalette.Now): Color = when (NowModel.rangeOf(r)) {
    Level.Low -> palette.glucoseLow
    Level.High -> palette.glucoseHigh
    else -> palette.inRangeLine
}

/** What a screen reader says for the chart. */
internal fun chartDescription(hours: Int) = "Glucose, $hours hours"

/**
 * The line through [p], smoothed as the pictures smooth it; appended to [path] with a line to its start when [join].
 * Only its part between the points [from] and [to], bent as the whole line is.
 */
internal fun smooth(p: List<Offset>, path: Path = Path(), join: Boolean = false, from: Int = 0, to: Int = p.lastIndex) = path.apply {
    if (join) lineTo(p[from].x, p[from].y) else moveTo(p[from].x, p[from].y)
    for (i in from until to) {
        val a = p[maxOf(i - 1, 0)]
        val b = p[i]
        val c = p[i + 1]
        val e = p[minOf(i + 2, p.size - 1)]
        cubicTo(b.x + (c.x - a.x) / 6, b.y + (c.y - a.y) / 6, c.x - (e.x - b.x) / 6, c.y - (e.y - b.y) / 6, c.x, c.y)
    }
}

/** Strokes [path] yellow above [high], green between, red under [low]. */
internal fun DrawScope.banded(path: Path, high: Float, low: Float, width: Float) {
    val stroke = Stroke(width, cap = StrokeCap.Round)
    clipRect(top = -width, bottom = high) { drawPath(path, LineHigh, style = stroke) }
    clipRect(top = high, bottom = low) { drawPath(path, LineInRange, style = stroke) }
    clipRect(top = low, bottom = size.height + width) { drawPath(path, LineLow, style = stroke) }
}
