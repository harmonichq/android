package com.harmonichq.ui.food

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harmonichq.meals.Figures
import com.harmonichq.meals.Meal
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.fraction
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicPanel
import com.harmonichq.ui.components.TimeDialog
import com.harmonichq.ui.day.DayAnswer
import com.harmonichq.ui.day.DayLink
import com.harmonichq.ui.day.DayText
import com.harmonichq.ui.now.Busy
import com.harmonichq.ui.now.EntryRow
import com.harmonichq.ui.now.MealtimeMenu
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.NowPanels
import com.harmonichq.ui.now.Other
import com.harmonichq.ui.now.RULED
import com.harmonichq.ui.now.RULED_BOX
import com.harmonichq.ui.now.RuledName
import com.harmonichq.ui.now.Warning
import com.harmonichq.ui.now.fieldEdge
import com.harmonichq.ui.now.settled
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/**
 * The panel of a food or a saved meal he opened on Food (docs/design/food.md, `fd4`, `fd5`, `fd12`, `fd24`), and over it the calendar and the clock for
 * another day and time. Put it last in the [Box] that holds the tabs, so it covers them too.
 */
@Composable
internal fun BoxScope.FoodPanelHost(panels: NowPanels, now: NowLink, days: DayLink) {
    val change = panels.foodChange
    // The one leaving keeps drawing while the panel slides away.
    var shown by remember { mutableStateOf<Opened?>(null) }
    change.opened?.let { shown = it }
    val o = shown
    var picking by remember(o) { mutableStateOf<Picking?>(null) }
    var harmonic by remember(o) { mutableStateOf<DayAnswer?>(null) }
    LaunchedEffect(change.opened) { change.opened?.let { harmonic = days.current(it.day) } }
    HarmonicPanel(
        visible = change.opened != null,
        title = o?.run { correction?.food?.name },
        onClose = change::close,
        onBack = if (o?.part == true && o.doing == null) ({ change.back(o) }) else null,
        heading = if (o != null && o.correction == null) ({
            Text(o.row.name, style = HarmonicType.PanelTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 10.dp))
            Text("${whole(Figures.sum(o.foods.map { it.figures }).calories)} calories", style = HarmonicType.Secondary)
        }) else null,
    ) { if (o != null) key(o) { Opened(o, change, panels.meal.mealtimes, now.today, o.stillHas(harmonic), panels::eatAgain) { picking = it } } }
    if (o == null || change.opened !== o) return
    FoodCalendar(picking == Picking.Day, o.to ?: o.day, now.today, panels.food, onClose = { picking = null }) { o.pick(it) }
    if (picking == Picking.Time) TimeDialog(
        "Time", o.time ?: o.row.time ?: LocalTime.ofInstant(Instant.ofEpochMilli(now.state.nowMs), now.state.zone), allowed = { true },
        onPick = { o.pick(it); picking = null }, onDismiss = { picking = null },
    )
}

private enum class Picking { Day, Time }

/**
 * The grams Harmonic has for the meal while they are not what the panel comes to (#443). It must have them once, as exactly the meal's carbs, from its time to
 * 2 hours after: anything else may be another meal's. Nothing is said when those hours run into the next day, which is not read.
 */
private fun Opened.stillHas(harmonic: DayAnswer?): Int? {
    val had = row.figures.carbs?.roundToInt() ?: return null
    val from = day.atTime(row.time ?: return null).truncatedTo(ChronoUnit.MINUTES)
    if (harmonic == null || had == 0 || carbs?.roundToInt() == had) return null
    if (from.plusHours(2).toLocalDate() != day) return null
    val logged = harmonic.carbEntries.map { it.t to it.grams } + harmonic.timeline.boluses.map { it.t to it.carbs }
    return had.takeIf { logged.count { (t, grams) -> grams?.roundToInt() == had && t in from..from.plusHours(2) } == 1 }
}

@Composable
private fun ColumnScope.Opened(o: Opened, change: FoodChange, mealtimes: List<Mealtime>, today: LocalDate, stillHas: Int?, onAgain: (Meal, LocalDate, String) -> Unit, onPicking: (Picking) -> Unit) {
    // Delete asks nothing first, so a tap meant for what was here before does nothing.
    val settled = settled(listOf(o, o.correction, o.doing, o.failed))
    val correction = o.correction
    Column(settled.watches.weight(1f, fill = false)) {
        if (stillHas != null) Text("Harmonic still has $stillHas g", style = HarmonicType.Secondary, modifier = Modifier.padding(bottom = 6.dp))
        Column(Modifier.padding(top = 4.dp).weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            if (correction != null) {
                // What he typed while it is saved would be lost.
                fun typed(keep: (String) -> Unit): (String) -> Unit = { if (o.doing == null) keep(it) }
                EntryRow("Amount", correction.amount, typed(correction::type), correction.food.unit, digits = 4, decimals = true, ruled = true)
                Rule()
                if (!o.part) When(o, mealtimes, today, onPicking)
                for (figure in Correction.FIGURES.keys) {
                    val calories = figure == Correction.CALORIES
                    EntryRow(figure, correction[figure], typed { correction[figure] = it }, if (calories) "" else "g", digits = if (calories) 4 else 3, ruled = true)
                    Rule()
                }
                correction.fiber?.let {
                    Row(Modifier.fillMaxWidth().height(44.dp).padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Fiber", style = RuledName, modifier = Modifier.weight(1f))
                        Text("${whole(it)} g", style = HarmonicType.Body.copy(color = HarmonicColors.Meta))
                    }
                    Rule()
                }
            } else {
                o.foods.forEachIndexed { i, food ->
                    FoodRow(food.name, food.had, food.figures, height = 55.dp, enabled = o.opens) { if (settled()) o.open(o.row.foods[i]) }
                    Rule()
                }
                Share(o)
                When(o, mealtimes, today, onPicking)
            }
        }
        o.failed?.let { Text(it.words, style = Warning, modifier = Modifier.padding(top = 10.dp)) }
        o.doing?.let { return@Column Busy(it, ButtonKind.Primary, Modifier.padding(top = 16.dp).fillMaxWidth()) }
        val again = o.again
        if (again != null) HarmonicButton("Eat again", onClick = { if (settled()) onAgain(again, o.day, o.row.id) }, kind = ButtonKind.Secondary, modifier = Modifier.padding(top = 16.dp).fillMaxWidth())
        val under = Modifier.padding(top = if (again != null) 12.dp else 16.dp)
        Row(under, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HarmonicButton("Delete", onClick = { if (settled()) change.delete(o) }, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
            if (correction != null || o.differs) HarmonicButton("Save", onClick = { if (settled()) change.save(o) }, enabled = o.saves, modifier = Modifier.weight(1f))
            else HarmonicButton("Done", onClick = { if (settled()) change.close() }, modifier = Modifier.weight(1f))
        }
    }
}

/** How much of the saved meal he had, a menu; Other is typed beneath it. */
@Composable
private fun Share(o: Opened) {
    var open by remember { mutableStateOf(false) }
    fun words(share: Double) = if (share == 1.0) "All" else fraction(share)
    PickRow("Amount", if (o.other != null) "Other" else words(o.share ?: 1.0), o.doing == null, { open = true }) {
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = HarmonicColors.Rail) {
            for (share in Opened.SHARES) DropdownMenuItem({ Text(words(share), style = HarmonicType.Body) }, onClick = { o.pick(share); open = false })
            DropdownMenuItem({ Text("Other", style = HarmonicType.Body) }, onClick = { o.type(""); open = false })
        }
    }
    val typed = o.other
    if (typed != null) Box(Modifier.padding(vertical = 8.dp)) { Other(typed, o::type, null, ButtonKind.Primary) }
    Rule()
}

/** The mealtime, day and time it is under. */
@Composable
private fun When(o: Opened, mealtimes: List<Mealtime>, today: LocalDate, onPicking: (Picking) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val enabled = o.doing == null
    PickRow("Meal", o.mealtime?.words ?: o.meal.name, enabled, { open = true }) { MealtimeMenu(open, mealtimes, onClose = { open = false }, o::pick) }
    Rule()
    val day = o.to ?: o.day
    PickRow("Day", if (day == today) "Today" else DayText.date(day), enabled, { onPicking(Picking.Day) })
    Rule()
    PickRow("Time", (o.time ?: o.row.time)?.let { DayText.time(day.atTime(it)) } ?: "–", enabled, { onPicking(Picking.Time) })
    Rule()
}

/** A row whose box opens something to pick from. The whole row takes the tap. */
@Composable
private fun PickRow(name: String, value: String, enabled: Boolean, onOpen: () -> Unit, menu: @Composable () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().clickable(enabled, onClickLabel = "Change", role = Role.DropdownList, onClick = onOpen).heightIn(min = RULED), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = RuledName, modifier = Modifier.weight(1f))
        Box {
            Row(
                Modifier.fieldEdge(false, HarmonicColors.Primary, 12.dp).width(RULED_BOX).heightIn(min = 42.dp).padding(start = 14.dp, end = 12.dp),
                horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(value, style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Icon(HarmonicIcons.Down, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.padding(start = 6.dp).size(16.dp))
            }
            menu()
        }
    }

@Composable
private fun Rule() = HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
