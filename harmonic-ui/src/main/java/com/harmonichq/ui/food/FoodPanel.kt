package com.harmonichq.ui.food

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.harmonichq.meals.Mealtime
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicPanel
import com.harmonichq.ui.now.Busy
import com.harmonichq.ui.now.EntryRow
import com.harmonichq.ui.now.MealtimeMenu
import com.harmonichq.ui.now.NowPanels
import com.harmonichq.ui.now.RULED
import com.harmonichq.ui.now.RULED_BOX
import com.harmonichq.ui.now.RuledName
import com.harmonichq.ui.now.Warning
import com.harmonichq.ui.now.fieldEdge
import com.harmonichq.ui.now.settled
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType

/**
 * The panel of a food or a saved meal he opened on Food (docs/design/food.md, `fd4`, `fd5`, `fd12`). Put it last in the [Box] that holds the tabs, so it
 * covers them too.
 */
@Composable
internal fun BoxScope.FoodPanelHost(panels: NowPanels) {
    val change = panels.foodChange
    // The one leaving keeps drawing while the panel slides away.
    var shown by remember { mutableStateOf<Opened?>(null) }
    change.opened?.let { shown = it }
    val o = shown
    HarmonicPanel(
        visible = change.opened != null,
        title = o?.run { correction?.food?.name },
        onClose = change::close,
        onBack = if (o?.part == true && o.doing == null) ({ change.back(o) }) else null,
        heading = if (o != null && o.correction == null) ({
            Text(o.row.name, style = HarmonicType.PanelTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 10.dp))
            Text("${whole(o.row.figures.calories)} calories", style = HarmonicType.Secondary)
        }) else null,
    ) { if (o != null) key(o) { Opened(o, change, panels.meal.mealtimes) } }
}

@Composable
private fun ColumnScope.Opened(o: Opened, change: FoodChange, mealtimes: List<Mealtime>) {
    // Delete asks nothing first, so a tap meant for what was here before does nothing.
    val settled = settled(listOf(o, o.correction, o.doing, o.failed))
    val correction = o.correction
    Column(settled.watches.weight(1f, fill = false)) {
        Column(Modifier.padding(top = 4.dp).weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            if (correction != null) {
                // What he typed while it is saved would be lost.
                fun typed(keep: (String) -> Unit): (String) -> Unit = { if (o.doing == null) keep(it) }
                EntryRow("Amount", correction.amount, typed(correction::type), correction.food.unit, digits = 4, decimals = true, ruled = true)
                Rule()
                if (!o.part) MealRow(o, mealtimes) { change.pick(o, it) }
                for (figure in Correction.FIGURES.keys) {
                    val calories = figure == Correction.CALORIES
                    EntryRow(figure, correction[figure], typed { correction[figure] = it }, if (calories) "" else "g", digits = if (calories) 4 else 3, ruled = true)
                    Rule()
                }
            } else {
                o.row.foods.forEach { food ->
                    FoodRow(food.name, food.amount, food.figures, height = 55.dp) { if (settled()) o.open(food) }
                    Rule()
                }
                MealRow(o, mealtimes) { if (settled()) change.pick(o, it) }
            }
        }
        o.failed?.let { Text(it.words, style = Warning, modifier = Modifier.padding(top = 10.dp)) }
        val under = Modifier.padding(top = 16.dp)
        o.doing?.let { return@Column Busy(it, ButtonKind.Primary, under.fillMaxWidth()) }
        Row(under, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HarmonicButton("Delete", onClick = { if (settled()) change.delete(o) }, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
            if (correction != null) HarmonicButton("Save", onClick = { if (settled()) change.save(o) }, enabled = o.saves, modifier = Modifier.weight(1f))
            else HarmonicButton("Done", onClick = { if (settled()) change.close() }, modifier = Modifier.weight(1f))
        }
    }
}

/** The mealtime it is under, which is a menu. The whole row takes the tap. */
@Composable
private fun MealRow(o: Opened, mealtimes: List<Mealtime>, onPick: (Mealtime) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(enabled = o.doing == null, onClickLabel = "Change", role = Role.DropdownList) { open = true }.heightIn(min = RULED), verticalAlignment = Alignment.CenterVertically) {
        Text("Meal", style = RuledName, modifier = Modifier.weight(1f))
        Box {
            Row(
                Modifier.fieldEdge(false, HarmonicColors.Primary, 12.dp).width(RULED_BOX).heightIn(min = 42.dp).padding(start = 14.dp, end = 12.dp),
                horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(o.mealtime?.words ?: o.meal.name, style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Icon(HarmonicIcons.Down, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.padding(start = 6.dp).size(16.dp))
            }
            MealtimeMenu(open, mealtimes, onClose = { open = false }, onPick)
        }
    }
    Rule()
}

@Composable
private fun Rule() = HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
