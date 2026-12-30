package com.harmonichq.ui.day

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.components.Working
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType

/**
 * Day's chart opened up (`mockups/now/d2-full.png`, right): upright, the chart taller with its
 * key beneath, and the day's list scrolling on its own under them. X or Back closes it.
 */
@Composable
fun DayChartPage(link: DayLink, screen: DayScreen, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    // The app can be restored with the chart open, before the page under it has asked for the day.
    LaunchedEffect(screen.shown) { screen.shown?.let(link::open) }
    val day = screen.shown?.let(link.state.days::get)
    if (day == null) {
        BackTopBar(Tab.Day.title, onClose)
        if (link.updating) Working()
        return
    }
    val events = day.events()
    val mark = screen.mark?.takeIf { it.t.toLocalDate() == day.date }
    val marked = mark?.row(events)
    Column(Modifier.fillMaxSize()) {
        DateBar(day.date, open = null, trailing = {
            IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                Icon(HarmonicIcons.Close, contentDescription = "Close", tint = HarmonicColors.Ink)
            }
        })
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp)) {
            DayChart(day, link.state.targetRange, Modifier.fillMaxWidth().height(376.dp), mark)
            Key(day, events)
        }
        LazyColumn(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(HarmonicColors.Surface, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .padding(start = 20.dp, end = 20.dp, top = 4.dp),
        ) {
            items(events) { EventRow(it, marked = it === marked, onCarbs = { entry -> screen.changing = Changing(entry) }) }
            item { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
        }
    }
}

/** What the chart's marks mean: only those the day has, then Basal and Pump profile always, as on the website. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Key(day: DayAnswer, events: List<DayEvent>) {
    val counted = events.any { it is DayEvent.Pattern || (it is DayEvent.Meal && it.habits.isNotEmpty()) || (it is DayEvent.Correction && it.habits.isNotEmpty()) }
    val suspends = day.timeline.basal.any { it.durationMins != null && (it.basalRate ?: 0.0) == 0.0 }
    FlowRow(
        Modifier.padding(top = 8.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (events.any { it is DayEvent.Meal }) Entry("Meal") { Glyph(HarmonicIcons.Drop, true) }
        val bars = events.filter { it.alone != null }.map(::barTint).toSet()
        for ((name, tint) in listOf("Correction" to HarmonicColors.Ink, "Suggested" to HarmonicColors.Primary, "Control-IQ" to HarmonicColors.Meta)) if (tint in bars) Entry(name) {
            Canvas(Modifier.size(16.dp)) { drawRoundRect(tint, Offset(size.width / 2 - 1 * density, 1 * density), Size(2 * density, 14 * density), CornerRadius(0.5f * density)) }
        }
        if (events.any { it is DayEvent.Carbs }) Entry("Carbs") { Glyph(HarmonicIcons.Carbs, true) }
        if (counted) Entry("Pattern") { Glyph(DayIcons.Pattern, false) }
        Entry("Basal") {
            Canvas(Modifier.size(16.dp)) {
                val u = size.width / 16
                drawRect(HarmonicColors.Meta, Offset(2 * u, 1 * u), Size(5 * u, 7 * u))
                drawRect(DayColors.BasalLow, Offset(9 * u, 8 * u), Size(5 * u, 7 * u))
            }
        }
        Entry("Pump profile") {
            Canvas(Modifier.size(16.dp)) {
                drawLine(HarmonicColors.Meta, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 1.5f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3 * density, 3 * density)))
            }
        }
        if (suspends) Entry("Suspend") {
            Canvas(Modifier.size(16.dp)) {
                val u = size.width / 16
                val at = Offset(4 * u, 1 * u)
                val box = Size(8 * u, 14 * u)
                clipRect(at.x, at.y, at.x + box.width, at.y + box.height) {
                    drawRect(HarmonicColors.Canvas, at, box)
                    var s = -box.height
                    while (s < box.width) {
                        drawLine(HarmonicColors.Ink, Offset(at.x + s, at.y + box.height), Offset(at.x + s + box.height, at.y), strokeWidth = 1.3f * density)
                        s += 4 * u
                    }
                }
                drawRect(HarmonicColors.Ink, at, box, style = Stroke(1 * density))
            }
        }
        if (day.timeline.sleepWindows.isNotEmpty()) Entry("Sleep") { Icon(DayIcons.Moon, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(15.dp)) }
        if (events.any { it is DayEvent.Site }) Entry("Site change") { Glyph(DayIcons.Site, false) }
    }
}

@Composable
private fun Entry(name: String, glyph: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        glyph()
        Text(name, style = HarmonicType.Body.copy(fontSize = 13.sp, color = HarmonicColors.InkBody))
    }
}

@Composable
private fun Glyph(icon: ImageVector, food: Boolean) = Icon(icon, contentDescription = null, tint = if (food) HarmonicColors.Meal else HarmonicColors.Ink, modifier = Modifier.size(16.dp))
