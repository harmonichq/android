package com.harmonichq.ui.snapshots.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.BottomBar
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.CardRow
import com.harmonichq.ui.components.CardSwitchRow
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.components.TopBar
import com.harmonichq.ui.now.GlucoseChart
import com.harmonichq.ui.now.Level
import com.harmonichq.ui.now.NowIcons
import com.harmonichq.ui.now.NowModel
import com.harmonichq.ui.now.TargetLine
import com.harmonichq.ui.now.banded
import com.harmonichq.ui.now.chartRange
import com.harmonichq.ui.now.chartValue
import com.harmonichq.ui.now.rangeColor
import com.harmonichq.ui.now.smooth
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType
import com.harmonichq.ui.theme.Inter

/*
 * DESIGN ONLY, issue #166 (docs/design/oref0-on-now.md). Throwaway drawings of oref0's row on Now,
 * its page and its forecast lines: they take no taps, ask oref0 nothing and are never in the app.
 * Now's own parts are copied from NowPage.kt at its sizes. Delete this file and its pictures when
 * #166 is built.
 */

/** What stands under On board, Bolus and Basal. */
internal sealed interface Under {
    /** oref0's answer: "oref0 No bolus", or, dismissed or with its switch off, "oref0 0.30 U". */
    data class Answer(val label: String, val value: String, val unit: String?, val headingTo: Int, val carbs: Int, val toLabel: String = "Heading to") : Under
    data object Working : Under
    data object Paused : Under
    data object NoAnswer : Under
    /** A live card, as shipped, its figures gaining the chevron to oref0's page. */
    data class Card(val title: String, val amount: String, val unit: String, val action: String, val kind: ButtonKind, val figures: List<Triple<String, String, String>>) : Under
}

/** oref0's curves, one value per 5 minutes from now. */
internal class Forecast(val insulin: List<Int>, val carbs: List<Int>?, val rise: List<Int>?, /** #177: Harmonic's own, one line in place of the three. */ val own: Boolean = false)

/** Now as #166 has it. With [forecast], the chart runs two hours past now. */
@Composable
internal fun NowDrawing(model: NowModel, under: Under, forecast: Forecast? = null, hours: Int = 3) {
    Column(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) {
        Column(Modifier.weight(1f)) {
            TopBar("Now", onSettings = {})
            Column(Modifier.weight(1f).padding(horizontal = 20.dp)) {
                ReadingCopy(model)
                val chart = Modifier.padding(top = 8.dp).fillMaxWidth().weight(1f)
                if (forecast == null) GlucoseChart(model, hours, chart) else ForecastChart(model, hours, forecast, chart)
                HoursCopy(hours)
                if (model.pump.connected) InsulinCopy(model) else NotConnectedCopy()
                if (under is Under.Card) CardCopy(under) else OrefRow(under)
            }
            Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HarmonicButton("Bolus", onClick = {}, icon = HarmonicIcons.Drop, enabled = model.deliverable, modifier = Modifier.weight(1f))
                HarmonicButton("Log carbs", onClick = {}, kind = ButtonKind.Secondary, icon = HarmonicIcons.Carbs, iconTint = HarmonicColors.Meal, modifier = Modifier.weight(1f))
            }
        }
        BottomBar(Tab.Now, onSelect = {})
    }
}

/** The new row: oref0's answer, where glucose is heading and the carbs still absorbing; it opens oref0's page. */
@Composable
private fun OrefRow(u: Under) {
    Row(
        Modifier.padding(top = 12.dp).fillMaxWidth().background(HarmonicColors.Surface, RoundedCornerShape(16.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (u) {
            is Under.Answer -> {
                Figure(u.label, u.value, u.unit, Modifier.weight(0.95f))
                Figure(u.toLabel, "${u.headingTo}", "mg/dL", Modifier.weight(1f))
                Figure("Carbs on board", "${u.carbs}", "g", Modifier.weight(1.05f))
            }
            Under.Working -> Column(Modifier.weight(1f)) {
                Text("oref0", style = HarmonicType.Label)
                Box(Modifier.padding(top = 2.dp).height(21.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator({ 0.3f }, Modifier.size(16.dp), color = HarmonicColors.Meta, trackColor = HarmonicColors.Rule, strokeWidth = 2.dp)
                }
            }
            Under.Paused -> Figure("oref0", "Paused", null, Modifier.weight(1f), HarmonicColors.Meta)
            Under.NoAnswer -> Figure("oref0", "No answer", null, Modifier.weight(1f), HarmonicColors.Amber)
            is Under.Card -> {}
        }
        Chevron()
    }
}

@Composable
private fun Chevron() = Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(18.dp))

@Composable
private fun Figure(label: String, value: String, unit: String?, modifier: Modifier, color: Color = HarmonicColors.Ink) {
    Column(modifier) {
        Text(label, style = HarmonicType.Label, maxLines = 1)
        Text(amount(value, unit, 13), style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold, color = color), modifier = Modifier.padding(top = 2.dp), maxLines = 1)
    }
}

private fun amount(value: String, unit: String?, size: Int) = buildAnnotatedString {
    append(value)
    if (unit != null) withStyle(SpanStyle(fontSize = size.sp, fontWeight = FontWeight.Normal, color = HarmonicColors.Meta)) { append(" $unit") }
}

/** Now's chart with oref0's curves after the reading: each its own colour and dash, named above the plot, never filled. */
@Composable
private fun ForecastChart(model: NowModel, hours: Int, f: Forecast, modifier: Modifier) {
    val text = rememberTextMeasurer()
    val label = TextStyle(fontFamily = Inter, fontSize = 12.sp, color = HarmonicColors.Meta, fontFeatureSettings = "tnum")
    val s = model.state
    val start = s.nowMs - hours * 3_600_000L
    val end = s.nowMs + 2 * 3_600_000L
    Canvas(modifier) {
        val dp = density
        val x1 = size.width - 34 * dp
        val y0 = 26 * dp
        val y1 = size.height - 44 * dp
        val curves = listOfNotNull(
            if (f.own) Triple("Forecast", f.insulin, HarmonicColors.InkBody) else Triple("Insulin only", f.insulin, HarmonicColors.Primary),
            f.carbs?.let { Triple("With carbs", it, HarmonicColors.Meal) },
            f.rise?.let { Triple("On trend", it, HarmonicColors.InkBody) },
        )
        val (lo0, hi0) = chartRange(s.readings, start, s.nowMs)
        val lo = minOf(lo0, curves.minOf { it.second.min() } - 10f)
        val hi = maxOf(hi0, curves.maxOf { it.second.max() } + 10f)
        fun x(t: Long) = x1 * (t - start) / (end - start).toFloat()
        fun y(g: Number) = y1 - (g.toFloat() - lo) / (hi - lo) * (y1 - y0)
        for (g in listOf(180, 70)) {
            drawLine(TargetLine, Offset(0f, y(g)), Offset(x1 + 6 * dp, y(g)), 1.5f * dp, StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(0.01f, 6 * dp)))
            val m = text.measure("$g", label)
            drawText(m, topLeft = Offset(size.width - m.size.width, y(g) + 4 * dp - m.firstBaseline))
        }
        val run = s.readings.filter { it.timeMs in start..s.nowMs }.map { Offset(x(it.timeMs), y(chartValue(it))) }
        val path = smooth(run)
        val fill = Path().apply { addPath(path); lineTo(run.last().x, y1 + 8 * dp); lineTo(run.first().x, y1 + 8 * dp); close() }
        val blue = Color(0xFF7F9BBF)
        drawPath(fill, Brush.verticalGradient(listOf(blue.copy(alpha = 0.34f), blue.copy(alpha = 0f)), startY = run.minOf { it.y }, endY = y1 + 8 * dp))
        banded(path, y(180), y(70), 3.5f * dp)
        // The forecasts, then their names in a row above the plot, each with a piece of its line.
        val dashes = mapOf("Insulin only" to floatArrayOf(0.01f, 5 * dp), "With carbs" to floatArrayOf(9 * dp, 6 * dp), "On trend" to floatArrayOf(4 * dp, 5 * dp), "Forecast" to floatArrayOf(4 * dp, 5 * dp))
        fun line(name: String) = Stroke((if (name == "Insulin only") 3f else 2f) * dp, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(dashes.getValue(name)))
        clipRect(right = x1) {
            for ((name, v, c) in curves) {
                drawPath(smooth(listOf(run.last()) + v.mapIndexed { i, g -> Offset(x(s.nowMs + (i + 1) * 300_000L), y(g)) }), c, style = line(name))
            }
        }
        var right = x1 + 6 * dp
        for ((name, _, c) in curves.reversed()) {
            val m = text.measure(name, label.copy(color = HarmonicColors.InkBody))
            drawText(m, topLeft = Offset(right - m.size.width, 0f))
            val from = right - m.size.width - 24 * dp
            drawPath(Path().apply { moveTo(from, m.size.height / 2f); lineTo(from + 18 * dp, m.size.height / 2f) }, c, style = line(name))
            right = from - 12 * dp
        }
        val latest = model.latest!!
        val p = Offset(x(latest.timeMs), y(chartValue(latest)))
        val c = rangeColor(latest)
        drawCircle(c.copy(alpha = 0.28f), 10 * dp, p); drawCircle(Color.White, 5.5f * dp, p); drawCircle(c, 5.5f * dp, p, style = Stroke(3 * dp))
        for (t in s.bolusTimesMs) if (t in start..end) drawCircle(HarmonicColors.Primary, 5 * dp, Offset(x(t), y1 + 10 * dp))
        for ((i, t) in listOf(start, (start + s.nowMs) / 2, s.nowMs, end).withIndex()) {
            val m = text.measure(NowModel.at(t, s), label.copy(color = if (i == 2) HarmonicColors.Ink else HarmonicColors.Meta))
            drawText(m, topLeft = Offset(if (i == 0) 0f else x(t) - m.size.width / 2f, size.height - 6 * dp - m.firstBaseline))
        }
    }
}

/** What oref0's page shows. [why] is one of the fixed short reasons; [words] is oref0's own text. */
internal class PageDrawing(
    val answer: String?,
    val unit: String? = null,
    val why: String?,
    val ran: String? = null,
    val tone: Color = HarmonicColors.Ink,
    val whyTone: Color = HarmonicColors.InkBody,
    val figures: List<Triple<String, String, String>> = emptyList(),
    val used: List<Triple<String, String, String?>> = emptyList(),
    val words: String? = null,
    val sleep: Boolean = false,
    val title: String = "oref0",
    val usedTitle: String = "Used by oref0",
    /** #177: oref0's carbs on board, in one card with its text. */
    val fromOref0: String? = null,
)

/** oref0's page, opened from its row: read only. */
@Composable
internal fun OrefPageDrawing(p: PageDrawing) {
    Column(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) {
        BackTopBar(p.title, onBack = {})
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HarmonicCard {
                Column(Modifier.padding(16.dp)) {
                    if (p.ran != null) Text(p.ran, style = HarmonicType.Secondary.copy(fontSize = 13.sp), modifier = Modifier.padding(bottom = 2.dp))
                    if (p.answer == null) {
                        CircularProgressIndicator({ 0.3f }, Modifier.size(22.dp), color = HarmonicColors.Meta, trackColor = HarmonicColors.Rule, strokeWidth = 2.dp)
                    } else Text(amount(p.answer, p.unit, 15), style = HarmonicType.Body.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = p.tone))
                    if (p.why != null) Text(p.why, style = HarmonicType.Body.copy(fontSize = 15.sp, color = p.whyTone), modifier = Modifier.padding(top = 4.dp))
                    if (p.figures.isNotEmpty()) {
                        HorizontalDivider(Modifier.padding(top = 12.dp), thickness = 1.dp, color = HarmonicColors.Rule)
                        Row(Modifier.padding(top = 12.dp)) { for ((l, v, u) in p.figures) Figure(l, v, u, Modifier.weight(1f)) }
                    }
                }
            }
            if (p.sleep) HarmonicCard { CardRow("Notifications", onClick = null, value = "Off for Sleep") }
            if (p.used.isNotEmpty()) HarmonicCard {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(p.usedTitle, style = HarmonicType.Secondary.copy(fontSize = 13.sp), modifier = Modifier.padding(top = 4.dp))
                    for ((name, value, unit) in p.used) {
                        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(name, style = HarmonicType.Body.copy(fontSize = 15.sp), modifier = Modifier.weight(1f))
                            Text(amount(value, unit, 13), style = HarmonicType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
                        }
                    }
                }
            }
            if (p.words != null) HarmonicCard {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    if (p.fromOref0 != null) {
                        Text("From oref0", style = HarmonicType.Secondary.copy(fontSize = 13.sp))
                        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Carbs on board", style = HarmonicType.Body.copy(fontSize = 15.sp), modifier = Modifier.weight(1f))
                            Text(amount(p.fromOref0, "g", 13), style = HarmonicType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
                        }
                        HorizontalDivider(Modifier.padding(top = 4.dp, bottom = 12.dp), thickness = 1.dp, color = HarmonicColors.Rule)
                    }
                    Text("oref0's own text, advice only", style = HarmonicType.Secondary.copy(fontSize = 13.sp))
                    Text(p.words, style = HarmonicType.Secondary.copy(fontSize = 14.sp, lineHeight = 20.sp, color = HarmonicColors.InkBody), modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
    }
}

/**
 * Settings → Suggestions, copied from SuggestedBolusesPage.kt: a switch each for boluses and carbs,
 * and Forecast on chart. Nothing dims: oref0's row uses the two limits whatever the switches say.
 */
@Composable
internal fun SuggestionsDrawing(boluses: Boolean, carbs: Boolean, forecast: Boolean = false) {
    Column(Modifier.fillMaxSize().background(HarmonicColors.Canvas)) {
        BackTopBar("Suggestions", onBack = {})
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HarmonicCard {
                CardSwitchRow("Boluses", boluses, {})
                CardSwitchRow("Carbs", carbs, {}, divider = true)
            }
            HarmonicCard {
                SettingCopy("Max on board", "10.00", "U")
                HorizontalDivider(Modifier.padding(start = 16.dp, end = 14.dp), thickness = 1.dp, color = HarmonicColors.Rule)
                SettingCopy("Largest", "30", "min of basal")
            }
            HarmonicCard { CardSwitchRow("Forecast on chart", forecast, {}) }
        }
    }
}

@Composable
private fun SettingCopy(name: String, value: String, unit: String) {
    Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 16.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = HarmonicType.Body, modifier = Modifier.weight(1f))
        Text(amount(value, unit, 15), style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold))
    }
}

// Now's shipped parts, copied so the new row can stand among them.

@Composable
private fun ReadingCopy(model: NowModel) {
    Row(Modifier.height(76.dp), verticalAlignment = Alignment.CenterVertically) {
        if (model.level == Level.None) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(2) { Box(Modifier.size(46.dp, 9.dp).background(HarmonicColors.Amber, RoundedCornerShape(5.dp))) }
        } else Text(
            model.number.orEmpty(),
            style = HarmonicType.Title.copy(fontSize = 76.sp, lineHeight = 76.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.03).em, color = model.numberColor),
            modifier = Modifier.wrapContentHeight(unbounded = true),
        )
        NowModel.arrowDegrees(model.latest?.trend)?.takeIf { model.level != Level.None }?.let {
            Icon(NowIcons.Arrow, contentDescription = null, tint = model.arrowColor, modifier = Modifier.padding(start = 12.dp).size(40.dp).rotate(it + 45f))
        }
    }
    Text(model.ageText, style = HarmonicType.Secondary.copy(color = if (model.level == Level.Old || model.level == Level.None) HarmonicColors.Amber else HarmonicColors.Meta), modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun HoursCopy(hours: Int) {
    Row(Modifier.padding(top = 10.dp).fillMaxWidth().background(HarmonicColors.Surface, RoundedCornerShape(12.dp)).padding(3.dp)) {
        for (h in listOf(3, 6, 12, 24)) {
            val on = h == hours
            Box(Modifier.weight(1f).height(34.dp).background(if (on) HarmonicColors.Rule else Color.Transparent, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
                Text("${h}h", style = HarmonicType.Secondary.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (on) HarmonicColors.Ink else HarmonicColors.Meta))
            }
        }
    }
}

@Composable
private fun InsulinCopy(model: NowModel) {
    val cells = listOfNotNull(
        Triple("On board", NowModel.decimal(model.pump.onBoard!!, 2), "U"),
        model.bolusCell?.let { Triple(it.label, it.value, it.unit) },
        Triple("Basal", NowModel.decimal(model.pump.basal!!, 2), "U/h"),
    )
    Row(Modifier.padding(top = 14.dp).fillMaxWidth().height(IntrinsicSize.Min).background(HarmonicColors.Surface, RoundedCornerShape(16.dp))) {
        cells.forEachIndexed { i, (label, value, unit) ->
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(HarmonicColors.Rule))
            Column((if (i == 1 && cells.size == 3) Modifier.width(IntrinsicSize.Max) else Modifier.weight(1f)).padding(12.dp)) {
                Text(label, style = HarmonicType.Label, maxLines = 1)
                Text(amount(value, unit, 13), style = HarmonicType.Body.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(top = 3.dp), maxLines = 1)
            }
        }
    }
}

@Composable
private fun NotConnectedCopy() {
    Row(
        Modifier.padding(top = 14.dp).fillMaxWidth().height(66.dp).background(HarmonicColors.Surface, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(NowIcons.Unlink, contentDescription = null, tint = HarmonicColors.Amber, modifier = Modifier.size(22.dp))
        Text("Pump not connected", style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium, color = HarmonicColors.Amber))
    }
}

@Composable
private fun CardCopy(c: Under.Card) {
    Column(Modifier.padding(top = 12.dp).fillMaxWidth().background(HarmonicColors.Surface, RoundedCornerShape(16.dp)).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(c.title, style = HarmonicType.Secondary.copy(fontSize = 13.sp))
                Text(amount(c.amount, c.unit, 15), style = HarmonicType.Body.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(top = 2.dp))
            }
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Icon(HarmonicIcons.Close, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(22.dp))
            }
            Box(Modifier.height(48.dp).background(c.kind.container, RoundedCornerShape(24.dp)).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                Text(c.action, style = HarmonicType.Button.copy(color = c.kind.content))
            }
        }
        HorizontalDivider(Modifier.padding(top = 10.dp, end = 8.dp), thickness = 1.dp, color = HarmonicColors.Rule)
        Row(Modifier.padding(top = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            for ((l, v, u) in c.figures) Figure(l, v, u, Modifier.weight(1f))
            Chevron()
        }
    }
}
