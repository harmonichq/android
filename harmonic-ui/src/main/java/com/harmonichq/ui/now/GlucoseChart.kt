package com.harmonichq.ui.now

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.ui.theme.CardPalette
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.Inter

/** The line's colour above 180, in range, and under 70, as Now draws it. */
private val LineHigh = HarmonicColors.GlucoseHigh
private val LineInRange = HarmonicColors.InRangeLine
private val LineLow = HarmonicColors.GlucoseLow
internal val TargetLine = CardPalette.Now.targetLine
private val Fill = Color(0xFF7F9BBF)

/** A break in the line: readings further apart than this are not joined. */
internal const val GAP_MS = 15 * 60_000L

/**
 * Glucose over the last [hours] to [NowState.nowMs]: the target lines at 70 and 180, the line
 * coloured by range over a soft fill, the pump's boluses as dots along the bottom, and four times.
 * The latest reading ends the line in a ringed dot. Once it is old, the line stops at a solid dot
 * and a dotted trail runs on to a hollow ring at now.
 *
 * With a forecast ([NowModel.onChart]), the 3 and 6 hour charts run [AHEAD_MS] past now, whose time
 * brightens, and its one dashed line starts at the reading, named above the plot (#177). With the pump's
 * own forecasts too ([NowModel.pumpsOnChart]), a solid blue line runs from the reading to their dots, 15
 * and 30 minutes on, and Harmonic's goes on from there, fainter; both are named (#205). A ring, or a
 * line pointing there from its value, marks the Forecast row's Lowest when Harmonic's forecast has it, on the line drawn there ([lowestPoint]).
 */
@Composable
internal fun GlucoseChart(model: NowModel, hours: Int, modifier: Modifier = Modifier) {
    val text = rememberTextMeasurer()
    val label = TextStyle(fontFamily = Inter, fontSize = 12.sp, color = HarmonicColors.Meta, fontFeatureSettings = "tnum")
    val state = model.state
    val now = state.nowMs
    val start = now - hours * 3_600_000L
    val answer = model.onChart?.takeIf { hours <= 6 }
    val pumps = answer?.let { model.pumpsOnChart?.points(it) }.orEmpty()
    val forecast = answer?.points().orEmpty().let { line -> if (pumps.isEmpty()) line else listOf(pumps.last()) + line.filter { it.first > pumps.last().first } }
    val lowest = answer?.lowestPoint(pumps)
    val end = if (forecast.isEmpty()) now else now + AHEAD_MS
    Canvas(modifier.semantics { contentDescription = chartDescription(hours) + when { forecast.isEmpty() -> ""; pumps.isEmpty() -> ", forecast"; else -> ", $PUMPS and $HARMONICS" } + lowest?.let { ", ${lowestText(it.mgdl)}" }.orEmpty() }) {
        val dp = density
        val x1 = size.width - 34 * dp
        val y0 = (if (forecast.isEmpty()) 14 else 26) * dp
        val y1 = size.height - 44 * dp
        val shown = state.readings.filter { it.timeMs in (start - GAP_MS)..now }
        val range = chartRange(state.readings, start, now)
        val ahead = (pumps + forecast).map { it.second }
        val lo = minOf(range.first, (ahead.minOrNull() ?: Int.MAX_VALUE) - 10f)
        val hi = maxOf(range.second, (ahead.maxOrNull() ?: 0) + 10f)
        fun x(t: Long) = x1 * (t - start) / (end - start).toFloat()
        fun y(g: Number) = y1 - (g.toFloat() - lo) / (hi - lo) * (y1 - y0)

        // Target lines and their numbers.
        for (g in listOf(180, 70)) {
            drawLine(
                TargetLine, Offset(0f, y(g)), Offset(x1 + 6 * dp, y(g)), strokeWidth = 1.5f * dp,
                cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.01f, 6 * dp)),
            )
            val m = text.measure(g.toString(), label)
            drawText(m, topLeft = Offset(size.width - m.size.width, y(g) + 4 * dp - m.firstBaseline))
        }

        // The line, broken where readings stop, over its fill.
        val runs = mutableListOf<MutableList<Offset>>()
        var last: GlucoseReading? = null
        for (r in shown) {
            if (last == null || r.timeMs - last.timeMs > GAP_MS) runs.add(mutableListOf())
            runs.last().add(Offset(x(r.timeMs), y(chartValue(r))))
            last = r
        }
        clipRect(right = x1 + 1) {
            val top = runs.flatten().minOfOrNull { it.y } ?: y0
            for (run in runs) {
                val path = smooth(run)
                val fill = Path().apply {
                    addPath(path)
                    lineTo(run.last().x, y1 + 8 * dp)
                    lineTo(run.first().x, y1 + 8 * dp)
                    close()
                }
                drawPath(fill, Brush.verticalGradient(listOf(Fill.copy(alpha = 0.34f), Fill.copy(alpha = 0f)), startY = top, endY = y1 + 8 * dp))
                banded(path, y(180), y(70), 3.5f * dp)
            }
        }

        // The forecast, and the pump's own ahead of it; then their names above the plot, each with a piece of its line.
        if (forecast.isNotEmpty()) {
            val dashes = if (pumps.isEmpty()) HarmonicColors.InkBody else HarmonicColors.InkBody.copy(alpha = 0.6f)
            clipRect(right = x1) { drawPath(smooth(forecast.map { (t, g) -> Offset(x(t), y(g)) }), dashes, style = forecastStroke(dp)) }
            pumps.zipWithNext { (t, g), (t2, g2) ->
                drawLine(HarmonicColors.Primary, Offset(x(t), y(g)), Offset(x(t2), y(g2)), strokeWidth = 3 * dp, cap = StrokeCap.Round)
            }
            pumps.drop(1).forEach { (t, g) -> drawCircle(HarmonicColors.Primary, 4 * dp, Offset(x(t), y(g))) }

            /** Writes [name] ending at [right], and gives where its piece of line starts. */
            fun name(name: String, right: Float, piece: (from: Offset, to: Offset) -> Unit): Float {
                val m = text.measure(name, label.copy(color = HarmonicColors.InkBody))
                val left = right - m.size.width
                drawText(m, topLeft = Offset(left, 0f))
                piece(Offset(left - 24 * dp, m.size.height / 2f), Offset(left - 6 * dp, m.size.height / 2f))
                return left - 24 * dp
            }
            val left = name(if (pumps.isEmpty()) "Forecast" else HARMONICS, x1 + 6 * dp) { from, to ->
                drawPath(Path().apply { moveTo(from.x, from.y); lineTo(to.x, to.y) }, dashes, style = forecastStroke(dp))
            }
            if (pumps.isNotEmpty()) name(PUMPS, left - 14 * dp) { from, to ->
                drawLine(HarmonicColors.Primary, from, to, strokeWidth = 3 * dp, cap = StrokeCap.Round)
                drawCircle(HarmonicColors.Primary, 4 * dp, (from + to) / 2f)
            }
        }

        // Lowest: a ring on the line drawn when the forecast has it, its value under it. Where a dot is in the ring's way, a line points
        // there from the value instead, as a map names a place too small for its name. The reading's dot is drawn over it.
        lowest?.let { (t, g, drawnAt) ->
            val at = Offset(x(t), y(drawnAt))
            val m = text.measure(lowestText(g), label.copy(color = HarmonicColors.Ink))
            val dots = pumps.drop(1).map { (t, g) -> Offset(x(t), y(g)) }
            val inTheWay = dots.any { (at - it).getDistance() < 10 * dp } || model.latest?.let { (at - Offset(x(it.timeMs), y(chartValue(it)))).getDistance() < 16 * dp } == true
            if (inTheWay) {
                val end = at + Offset(10 * dp, 24 * dp)
                drawLine(HarmonicColors.Ink, at, end, strokeWidth = 1.5f * dp, cap = StrokeCap.Round)
                drawText(m, topLeft = Offset(end.x + 4 * dp, end.y - m.size.height / 2f))
            } else {
                drawCircle(HarmonicColors.Canvas, 5 * dp, at)
                drawCircle(HarmonicColors.Ink, 5 * dp, at, style = Stroke(2 * dp))
                drawText(m, topLeft = Offset((at.x - m.size.width / 2f).coerceAtMost(x1 + 6 * dp - m.size.width), at.y + 7 * dp))
            }
        }

        // The end of the line: the latest reading, and with an old one, the trail to now.
        val latest = model.latest
        if (latest != null && latest.timeMs >= start) {
            val p = Offset(x(latest.timeMs), y(chartValue(latest)))
            val c = rangeColor(latest)
            if (model.level == Level.Old || model.level == Level.None) {
                drawCircle(c, 5.5f * dp, p)
                if (p.x + 12 * dp < x1 - 10 * dp) {
                    drawLine(
                        HarmonicColors.Meta, Offset(p.x + 12 * dp, p.y), Offset(x1 - 10 * dp, p.y), strokeWidth = 3 * dp,
                        cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.01f, 8 * dp)),
                    )
                }
                drawCircle(HarmonicColors.Meta, 5.5f * dp, Offset(x1, p.y), style = Stroke(2.5f * dp))
            } else {
                drawCircle(c.copy(alpha = 0.28f), 10 * dp, p)
                drawCircle(Color.White, 5.5f * dp, p)
                drawCircle(c, 5.5f * dp, p, style = Stroke(3 * dp))
            }
        }

        // The pump's boluses.
        for (t in state.bolusTimesMs) {
            if (t in start..now) drawCircle(HarmonicColors.Primary, 5 * dp, Offset(x(t), y1 + 10 * dp))
        }

        // The pending pre-bolus: a dotted line where it was given, under its name.
        state.preBolus?.sentMs?.takeIf { it in start..now }?.let { t ->
            val x = x(t)
            drawLine(
                HarmonicColors.Primary, Offset(x, 8 * dp), Offset(x, y1), strokeWidth = 2 * dp,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3 * dp, 4 * dp)),
            )
            val m = text.measure("Pre-bolus", label.copy(color = HarmonicColors.Primary))
            val pill = Size(maxOf(70 * dp, m.size.width + 16 * dp), 20 * dp)
            val left = (x - pill.width).coerceAtLeast(0f)
            drawRoundRect(HarmonicColors.NavIndicator, Offset(left, 0f), pill, CornerRadius(10 * dp))
            drawText(m, topLeft = Offset(left + (pill.width - m.size.width) / 2, (pill.height - m.size.height) / 2))
        }

        // Four times, the last at now; with a forecast the third is now, and brighter.
        val times = if (forecast.isEmpty()) (0..3).map { start + (now - start) * it / 3 } else listOf(start, (start + now) / 2, now, end)
        for ((i, t) in times.withIndex()) {
            val m = text.measure(NowModel.at(t, state), if (forecast.isNotEmpty() && i == 2) label.copy(color = HarmonicColors.Ink) else label)
            val left = if (i == 0) 0f else x(t) - m.size.width / 2f
            drawText(m, topLeft = Offset(left, size.height - 6 * dp - m.firstBaseline))
        }
    }
}

/** How far past now the chart runs with a forecast. */
private const val AHEAD_MS = 2 * 3_600_000L
/** The forecast gives a value every five minutes. */
private const val STEP_MS = 5 * 60_000L

/** The forecast's line in time: from the reading it used, a value every [STEP_MS]. */
private fun ForecastNow.Answer.points(): List<Pair<Long, Int>> =
    listOfNotNull(bloodSugar?.let { readingMs to it }) + line.orEmpty().mapIndexed { i, g -> readingMs + (i + 1) * STEP_MS to g }

/** The Forecast row's Lowest, [mgdl], when Harmonic's forecast has it, and [drawnAt], the height of the line drawn then. */
internal data class LowestPoint(val timeMs: Long, val mgdl: Int, val drawnAt: Float)

/** Up to the pump's 30-minute dot only the line through [pumps], its forecasts' points, is drawn, so Lowest is marked on that. */
internal fun ForecastNow.Answer.lowestPoint(pumps: List<Pair<Long, Int>>): LowestPoint? {
    val t = readingMs + (lowestInMinutes ?: return null) * 60_000L
    val g = lowest ?: return null
    if (pumps.isEmpty() || t > pumps.last().first) return LowestPoint(t, g, g.toFloat())
    val (from, to) = pumps.zipWithNext().first { (_, to) -> t <= to.first }
    val part = ((t - from.first) / (to.first - from.first).toFloat()).coerceAtLeast(0f)
    return LowestPoint(t, g, from.second + (to.second - from.second) * part)
}

private fun lowestText(mgdl: Int) = "Lowest ${mgdlText(mgdl)}"

/** The pump's own two in time, from the reading [answer] used. */
internal fun ForecastNow.Pumps.points(answer: ForecastNow.Answer): List<Pair<Long, Int>> =
    listOfNotNull(answer.bloodSugar?.let { answer.readingMs to it }, answer.readingMs + 3 * STEP_MS to in15, answer.readingMs + 6 * STEP_MS to in30)

/** The two forecasts' names on the chart. */
private const val PUMPS = "Pump's forecast"
private const val HARMONICS = "Harmonic's forecast"

/** How the forecast's line is drawn, never filled. */
private fun forecastStroke(dp: Float) =
    Stroke(2 * dp, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4 * dp, 5 * dp)))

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

/** The line through [p], smoothed as the pictures smooth it; appended to [path] with a line to its start when [join]. */
internal fun smooth(p: List<Offset>, path: Path = Path(), join: Boolean = false) = path.apply {
    if (join) lineTo(p[0].x, p[0].y) else moveTo(p[0].x, p[0].y)
    for (i in 0 until p.size - 1) {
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
