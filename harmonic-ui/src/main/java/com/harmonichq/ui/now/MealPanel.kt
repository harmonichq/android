package com.harmonichq.ui.now

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Meal
import com.harmonichq.meals.Mealtime
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.noAutofill
import com.harmonichq.ui.meals.LocalBarcodeScanner
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType
import kotlinx.coroutines.delay

private const val MEAL = "Meal"

/** The line under Carbs that opens Meal; none until SparkyFitness is set up. */
@Composable
internal fun MealLine(panels: NowPanels) {
    if (!panels.meal.offered) return
    Row(
        Modifier.padding(top = 4.dp).fillMaxWidth().height(48.dp).clickable(role = Role.Button, onClick = panels::openMeal),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(MEAL, style = HarmonicType.Body, modifier = Modifier.weight(1f))
        Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(20.dp))
    }
}

/** What is on show is a meal SparkyFitness has. */
internal val MealEntry.isSaved get() = saved != null && asking == null
internal val MealEntry.goesBack get() = !saving && !isSaved

/** The title of a row's panel, by the row; the meal's own is [MealHeading]. */
internal val MealEntry.rowTitle: String? get() = when (val s = stage) {
    MealEntry.Stage.Table -> null
    is MealEntry.Stage.Fix -> rows.find { it.id == s.id }?.name.orEmpty()
    is MealEntry.Stage.New -> s.name.ifEmpty { ENTER_FIGURES }
}

/** The meal's name, which a tap changes, and the mealtime it goes in, which is a menu. Both stand still once it is being saved. */
@Composable
internal fun RowScope.MealHeading(panels: NowPanels) {
    val entry = panels.meal
    val saved = entry.saved
    if (saved != null && entry.isSaved) {
        Icon(NowIcons.Check, contentDescription = null, tint = HarmonicColors.Ink, modifier = Modifier.padding(end = 8.dp).size(22.dp))
        Text("Saved in SparkyFitness", style = HarmonicType.PanelTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        // Alone, Done is the button below.
        if (entry.offers(saved) || entry.mayOffer(saved)) {
            Box(Modifier.fillMaxHeight().clickable(role = Role.Button, onClick = panels::mealSeen).padding(start = 12.dp), contentAlignment = Alignment.Center) {
                Text("Done", style = HarmonicType.Button.copy(color = HarmonicColors.Primary), maxLines = 1)
            }
        }
        return
    }
    val stands = entry.attempt != null
    val name = entry.name
    var naming by remember { mutableStateOf(false) }
    Box(Modifier.weight(1f).padding(end = 10.dp)) {
        when {
            naming && !stands && name != null -> NameField(name, entry::rename, HarmonicType.PanelTitle, Modifier.fillMaxWidth(), selected = true) { naming = false }
            stands || name == null -> Text(name ?: MEAL, style = HarmonicType.PanelTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            else -> Row(Modifier.fillMaxHeight().clickable(onClickLabel = "Change name", role = Role.Button) { naming = true }, verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = HarmonicType.PanelTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Icon(HarmonicIcons.Pencil, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.padding(start = 8.dp).size(15.dp))
            }
        }
    }
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxHeight().clickable(enabled = !stands, onClickLabel = "Change", role = Role.DropdownList) { open = true }, verticalAlignment = Alignment.CenterVertically) {
            Text(entry.mealtime.name, style = HarmonicType.Secondary)
            if (!stands) Icon(HarmonicIcons.Down, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.padding(start = 4.dp).size(16.dp))
        }
        DropdownMenu(open && !stands, onDismissRequest = { open = false }, containerColor = HarmonicColors.Rail) {
            Mealtime.entries.forEach { DropdownMenuItem({ Text(it.name, style = HarmonicType.Body) }, onClick = { entry.pick(it); open = false }) }
        }
    }
}

/** A name he types on one line, all of it selected as it opens if [selected]; [onLeft] once he is done with it. */
@Composable
private fun NameField(name: String, onName: (String) -> Unit, style: TextStyle, modifier: Modifier, selected: Boolean = false, onLeft: () -> Unit = {}) {
    var field by remember { mutableStateOf(TextFieldValue(name, if (selected) TextRange(0, name.length) else TextRange(name.length))) }
    val focus = remember { FocusRequester() }
    var had by remember { mutableStateOf(false) }
    if (selected) LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        value = field,
        onValueChange = { field = it; onName(it.text) },
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(HarmonicColors.Primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = if (selected) KeyboardActions(onDone = { onLeft() }) else KeyboardActions.Default,
        modifier = modifier.noAutofill().focusRequester(focus).onFocusChanged { if (it.isFocused) had = true else if (had) onLeft() }.semantics { contentDescription = "Name" },
    )
}

/** Meal (docs/design/meal.md): one box to add foods to, and one table of them he approves; or one row's figures. */
@Composable
internal fun ColumnScope.MealPanel(panels: NowPanels) {
    val entry = panels.meal
    val kind = if (panels.mealIsLogged) ButtonKind.Meal else ButtonKind.Primary
    // Each stage has its button where the one before had its own, so a tap meant for that one does nothing here.
    // So has each row of the list: they move when more are found, or when a line says why they were not.
    val settled = settled(listOf(entry.stage, entry.adding, entry.rows, entry.attempt, entry.asking, entry.offers, entry.pastFailure, entry.scannerNotReady, entry.waiting, entry.reopened, entry.saved, entry.saved?.let(entry::offers)))
    entry.saved?.takeIf { entry.isSaved }?.let { return Saved(panels, it, kind, settled) }
    Column(settled.watches.weight(1f)) {
        when (val s = entry.stage) {
            MealEntry.Stage.Table -> Table(panels, kind, settled)
            is MealEntry.Stage.Fix -> entry.rows.find { it.id == s.id }?.let { RowPanel(entry, it, it.name, kind, settled) }
            is MealEntry.Stage.New -> RowPanel(entry, null, s.name, kind, settled)
        }
    }
}

@Composable
private fun ColumnScope.Table(panels: NowPanels, kind: ButtonKind, settled: Settled) {
    val entry = panels.meal
    val stands = entry.attempt != null
    if (!stands) {
        AddFood(entry, kind, settled)
        entry.reopened?.let { Started(NowModel.at(it, panels.model.state)) { if (settled()) entry.startOver() } }
    }
    val listed = !stands && (entry.adding || entry.rows.isEmpty())
    if (listed) {
        entry.pastFailure?.let { Failed(it.words, entry::read) }
        LazyColumn(Modifier.padding(top = 6.dp).weight(1f)) {
            items(entry.waiting) { OfferedRow(it.meal, "${it.mealtime.name} ${NowModel.at(it.at, panels.model.state)} · Saved, carbs not used") { if (settled()) entry.show(it) } }
            items(entry.offers) { OfferedRow(it.meal, it.under) { if (settled()) entry.add(it) } }
        }
    } else Rows(entry)
    when {
        // Nothing to save, and he is not typing.
        listed && !entry.adding -> Unit
        listed -> Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HarmonicButton(ENTER_FIGURES, onClick = { if (settled()) entry.enterFigures() }, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
            // While the list has what he typed, that is the likelier tap, and it costs no estimate.
            if (entry.words.isNotBlank()) HarmonicButton("Add", onClick = { if (settled()) entry.add() }, kind = if (entry.offers.isEmpty()) kind else ButtonKind.Secondary, modifier = Modifier.weight(1f))
        }
        else -> Save(panels, kind, settled)
    }
}

/** The box, with the barcode mark in it. It has the keys only once he taps it. */
@Composable
private fun AddFood(entry: MealEntry, kind: ButtonKind, settled: Settled) {
    val focus = LocalFocusManager.current
    val scanner = LocalBarcodeScanner.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(entry.adding) { if (!entry.adding && focused) focus.clearFocus() }
    BasicTextField(
        value = entry.words,
        onValueChange = entry::type,
        textStyle = HarmonicType.Body.copy(lineHeight = 23.sp),
        cursorBrush = SolidColor(kind.container),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.padding(top = 10.dp).fillMaxWidth().noAutofill().onFocusChanged { focused = it.isFocused; if (it.isFocused) entry.enterBox() }.semantics { contentDescription = ADD_FOOD },
        decorationBox = { inner ->
            Row(
                Modifier.fillMaxWidth().fieldEdge(entry.adding, kind.container, 16.dp)
                    .heightIn(min = 56.dp, max = 118.dp).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (!entry.adding && entry.words.isEmpty()) Text(ADD_FOOD, style = HarmonicType.Body.copy(color = HarmonicColors.Meta))
                    inner()
                }
                Box(Modifier.size(48.dp).clickable(role = Role.Button) { if (settled()) entry.scan(scanner) }, contentAlignment = Alignment.Center) {
                    Icon(HarmonicIcons.Scan, contentDescription = "Barcode", tint = HarmonicColors.Ink, modifier = Modifier.size(24.dp))
                }
            }
        },
    )
    if (entry.scannerNotReady) Text(SCANNER_NOT_READY, style = Warning, modifier = Modifier.padding(top = 10.dp))
    // As he stops typing: a key takes 100 calls a minute.
    LaunchedEffect(entry.words) {
        delay(400)
        entry.search()
    }
}

/** A meal he left before Save, begun at [time]; Clear starts another. */
@Composable
private fun Started(time: String, onClear: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Started $time", style = HarmonicType.Secondary, modifier = Modifier.weight(1f))
        Box(Modifier.fillMaxHeight().clickable(role = Role.Button, onClick = onClear).padding(start = 12.dp), contentAlignment = Alignment.CenterEnd) {
            Text("Clear", style = HarmonicType.Secondary.copy(color = HarmonicColors.Primary, fontWeight = FontWeight.SemiBold))
        }
    }
}

/** A meal he has eaten, or a food of his: its name, when or how much, and its carbs. */
@Composable
private fun OfferedRow(meal: Meal, under: String, onTap: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onTap).heightIn(min = 53.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(meal.name, style = Figure.copy(lineHeight = 19.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(under, style = HarmonicType.Label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        Row {
            Text("${meal.total.carbs}", style = Figure.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.alignByBaseline())
            Text(" g carbs", style = HarmonicType.Label, modifier = Modifier.alignByBaseline())
        }
    }
    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
}

/** The columns' widths: calories, carbs, protein and fat. A name has the rest. */
private val Columns = listOf(50.dp, 44.dp, 48.dp, 34.dp)

/** The meal's figures over its foods', whose columns add up to it. The foods scroll; the total stays. */
@Composable
private fun ColumnScope.Rows(entry: MealEntry) {
    // Closer under Started, which has its own room.
    Row(Modifier.padding(top = if (entry.reopened == null) 10.dp else 0.dp).fillMaxWidth()) {
        Spacer(Modifier.weight(1f))
        MACROS.forEachIndexed { i, name -> Text(name, style = HarmonicType.Label.copy(color = if (i == CARBS) HarmonicColors.Ink else HarmonicColors.Meta), textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(Columns[i])) }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 11.dp)) {
        Text("Total", style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f).alignByBaseline())
        Figures(entry.meal?.total?.all?.map(Int::toString) ?: List(MACROS.size) { "–" }, HarmonicType.Body)
    }
    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Meta)
    val list = rememberLazyListState()
    LazyColumn(Modifier.weight(1f).fadesDown { list.canScrollForward }, list) {
        items(entry.rows, key = { it.id }) { FoodRow(it, entry.attempt == null) { entry.fix(it.id) } }
    }
}

/** The last of it fades out while there is [more] below. */
private fun Modifier.fadesDown(more: () -> Boolean) = graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
    drawContent()
    if (more()) drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - 28.dp.toPx()), blendMode = BlendMode.DstIn)
}

@Composable
private fun FoodRow(row: MealEntry.Row, fixable: Boolean, onFix: () -> Unit) {
    val food = row.food
    Column(Modifier.fillMaxWidth().clickable(enabled = fixable, onClickLabel = "Change", role = Role.Button, onClick = onFix).padding(vertical = 10.dp)) {
        Row {
            Text(row.name, style = Figure.copy(lineHeight = 19.sp), modifier = Modifier.weight(1f).padding(end = 4.dp).alignByBaseline())
            if (food != null) Figures(food.macros.all.map(Int::toString), Figure)
        }
        Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            when {
                row.waiting -> Working(row.work, HarmonicType.Label, HarmonicColors.Primary)
                food == null -> Text(row.failure?.words.orEmpty(), style = Warned)
                else -> {
                    val from = if (food.unsure) "" else row.from
                    Text(listOf(food.portion, from).filter(String::isNotBlank).joinToString(" · ") + if (food.unsure && food.portion.isNotBlank()) " ·" else "", style = HarmonicType.Label, modifier = Modifier.weight(1f, fill = false))
                    if (food.unsure) Text("Unsure", style = Warned, maxLines = 1)
                }
            }
            if (fixable && !row.waiting) Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(12.dp))
        }
    }
    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
}

/** Save, with what it puts in Carbs, as Carbs stands now; dark while a row has no figures. */
@Composable
private fun Save(panels: NowPanels, kind: ButtonKind, settled: Settled) {
    val entry = panels.meal
    val carbs = panels.mealCarbs
    val failed = entry.attempt?.failed
    val grams = entry.meal?.total?.carbs
    if (failed != null && entry.asking == null) Text("Meal not saved · ${failed.words}", style = Warning, modifier = Modifier.padding(top = 10.dp))
    if (grams != null && entry.attempt == null && entry.total(carbs) == null) Text("Carbs over ${MealEntry.MAX_GRAMS} g", style = Warning, modifier = Modifier.padding(top = 10.dp))
    val button = Modifier.padding(top = 12.dp, bottom = 16.dp).fillMaxWidth()
    when (entry.asking) {
        MealEntry.Asking.Saving -> Busy("Saving", kind, button)
        MealEntry.Asking.Looking -> Busy("Looking in your diary", kind, button)
        null -> {
            HarmonicButton(
                when {
                    failed != null -> "Try again"
                    grams == null || panels.mealIsOnNow -> "Save"
                    else -> "Save, ${entry.using(grams, carbs).lowercase()}"
                },
                onClick = { if (settled()) panels.approveMeal() }, kind = kind, enabled = entry.saves(carbs), modifier = button,
            )
        }
    }
}

/** What a button that puts [grams] in Carbs says, as Carbs stands now: on top of other meals', or in place of a number he typed. */
private fun MealEntry.using(grams: Int, carbs: String): String {
    val typed = carbs.toIntOrNull()?.takeIf { it > 0 && it != grams }
    return if (behind(carbs) != null) "Add $grams g" else if (typed != null) "Use $grams g, not $typed g" else "Use $grams g"
}

/** The meal is in his diary: what its carbs are for. Done alone when he may have used them, or that is not known. */
@Composable
private fun Saved(panels: NowPanels, saved: MealEntry.Saved, kind: ButtonKind, settled: Settled) {
    val entry = panels.meal
    val offers = entry.offers(saved)
    Column(settled.watches) {
        Text(saved.meal.name, style = HarmonicType.Body, modifier = Modifier.padding(top = 12.dp))
        Text("${saved.mealtime.name} · ${NowModel.at(saved.at, panels.model.state)}", style = Under, modifier = Modifier.padding(top = 2.dp))
        val buttons = Modifier.padding(top = 20.dp, bottom = 16.dp).fillMaxWidth()
        if (!offers && !entry.mayOffer(saved)) return@Column HarmonicButton("Done", onClick = { if (settled()) panels.mealSeen() }, kind = kind, modifier = buttons)
        Row(Modifier.padding(top = 14.dp)) {
            saved.meal.total.all.forEachIndexed { i, n ->
                Column(Modifier.weight(1f)) {
                    Text("$n", style = HarmonicType.Body.copy(fontSize = 22.sp, lineHeight = 26.sp, fontWeight = if (i == CARBS) FontWeight.SemiBold else FontWeight.Normal), maxLines = 1)
                    Text(MACROS[i], style = HarmonicType.Label.copy(color = if (i == CARBS) HarmonicColors.Ink else HarmonicColors.Meta), maxLines = 1)
                }
            }
        }
        if (panels.mealIsOnNow) Row(buttons, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HarmonicButton("Bolus", onClick = { if (settled()) panels.openWithMeal(log = false) }, icon = HarmonicIcons.Drop, enabled = offers && panels.model.deliverable, modifier = Modifier.weight(1f))
            HarmonicButton("Log carbs", onClick = { if (settled()) panels.openWithMeal(log = true) }, kind = ButtonKind.Secondary, icon = HarmonicIcons.Carbs, iconTint = HarmonicColors.Meal, enabled = offers, modifier = Modifier.weight(1f))
        } else {
            val fits = entry.total(saved, panels.mealCarbs) != null
            if (!fits) Text("Carbs over ${MealEntry.MAX_GRAMS} g", style = Warning, modifier = Modifier.padding(top = 10.dp))
            HarmonicButton(entry.using(saved.grams, panels.mealCarbs), onClick = { if (settled()) panels.useMeal() }, kind = kind, enabled = offers && fits, modifier = buttons)
        }
    }
}

private val Figure = HarmonicType.Body.copy(fontSize = 15.sp)
private val Warned = HarmonicType.Label.copy(color = HarmonicColors.Amber, fontWeight = FontWeight.Medium)
private val Warning = HarmonicType.Secondary.copy(color = HarmonicColors.Amber, fontWeight = FontWeight.Medium)
private const val ADD_FOOD = "Add food"
private const val ENTER_FIGURES = "Enter figures"
private const val SCANNER_NOT_READY = "Scanner not ready"
private val MealEntry.Row.work get() = if (asked != null) "Looking in your diary" else if (barcode.isEmpty()) "Estimating" else "Looking up barcode"
private val MACROS = listOf("Calories", "Carbs", "Protein", "Fat")
private const val CARBS = 1
private val Macros.all get() = listOf(calories, carbs, protein, fat)

/** The four figures in their columns, the carbs heavier: they go into the dose. */
@Composable
private fun RowScope.Figures(figures: List<String>, style: TextStyle) = figures.forEachIndexed { i, n ->
    Text(n, style = if (i == CARBS) style.copy(fontWeight = FontWeight.SemiBold) else style, textAlign = TextAlign.End, maxLines = 1, softWrap = false, modifier = Modifier.width(Columns[i]).alignByBaseline())
}

/**
 * One food's name, its amount, which its figures go with, and its four figures, to correct; Remove, for a [row] he has. With no figures yet
 * all are empty, under why. A product has those that are listed, once it has an amount. One still working can only be removed.
 */
@Composable
private fun ColumnScope.RowPanel(entry: MealEntry, row: MealEntry.Row?, title: String, kind: ButtonKind, settled: Settled) {
    val buttons = Modifier.padding(top = 12.dp, bottom = 16.dp)
    if (row?.waiting == true) {
        Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) { Working(row.work, HarmonicType.Secondary, kind.container) }
        Spacer(Modifier.weight(1f))
        HarmonicButton("Remove", onClick = { if (settled()) entry.remove() }, kind = ButtonKind.Secondary, modifier = buttons.fillMaxWidth())
        return
    }
    row?.failure?.let { if (row.again) Failed(it.words) { entry.retry(row.id) } else Text(it.words, style = Warning, modifier = Modifier.padding(top = 4.dp)) }
    val given = row?.food
    // One with something not listed. Its basis has 0 for that, which is never drawn: the field is empty until he fills it in.
    val product = row?.product?.takeIf { given == null }
    val unlisted = product?.figures?.map { it == null } ?: List(MACROS.size) { false }
    val called = if (row?.unnamed == true) "" else title
    val food = given ?: product?.run { basis.scaled(serving ?: per) } ?: Ingredient(called, "", 0.0, Macros.ZERO)
    // Of a past meal in another amount: how much it was then, for him to go by.
    if (product != null && row.from.isNotEmpty()) Text("${food.portion} · ${row.from}", style = HarmonicType.Secondary)
    // Amount says it when it is one.
    if (food.portion.isNotBlank() && food.portion != Ingredient.portion(food.amount, food.unit, food.weighs)) Text(food.portion, style = HarmonicType.Secondary)
    var name by remember { mutableStateOf(called) }
    val had = remember { if (food.amount > 0 && (product == null || product.serving != null)) Ingredient.number(food.amount) else "" }
    var amount by remember { mutableStateOf(had) }
    // The food with what he corrected, and the last amount he typed that is one.
    var corrected by remember { mutableStateOf(food) }
    var at by remember { mutableStateOf(food.amount) }
    // Worked out at each key: a second one can come before this is drawn again.
    fun now() = if (at == corrected.amount) corrected else corrected.scaled(at)
    var typed by remember {
        mutableStateOf(if (had.isEmpty() && product != null || given == null && product == null) List(MACROS.size) { "" } else food.macros.all.mapIndexed { i, n -> if (unlisted[i]) "" else "$n" })
    }
    // Typed before a product with no amount was given one: they are for the amount he gives, and go with any after it.
    var fixed by remember { mutableStateOf(emptySet<Int>()) }
    // That amount as last added to. A key rubbed out may be a slip on the way to it.
    var meant by remember { mutableStateOf<Double?>(null) }
    /** What he typed before the amount is right for [amount], and scales from there. */
    fun stands(amount: Double?) {
        if (amount == null || fixed.isEmpty()) return
        at = amount
        val before = now()
        val figures = before.macros.all.mapIndexed { i, n -> typed[i].toIntOrNull().takeIf { i in fixed } ?: n }
        corrected = before.with(Macros(figures[0], figures[1], figures[2], figures[3]))
        typed = figures.mapIndexed { i, n -> if (typed[i].isEmpty() && (i in fixed || unlisted[i])) "" else "$n" }
        fixed = fixed.filter { typed[it].isEmpty() }.toSet()
    }
    val focus = remember { FocusRequester() }
    // Where he starts: the name if there is none, a figure that is not listed, else the amount.
    val first = if (called.isEmpty()) -2 else if (had.isEmpty()) -1 else unlisted.indexOf(true)
    fun Modifier.starts(at: Int) = if (first == at) focusRequester(focus) else this
    LaunchedEffect(Unit) { focus.requestFocus() }
    // They scroll, so that the buttons stay over the keyboard.
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        NameRow(name, { name = it }, kind.container, Modifier.starts(-2))
        EntryRow("Amount", amount, { v ->
            // The field also says when only its caret moved, and figures he corrected stand then.
            if (v != amount) {
                val added = v.startsWith(amount)
                // Typed over: another amount. Keys rubbed out are still the first one, since a 5 taken back for 40 is no eightfold.
                val another = !added && !amount.startsWith(v)
                if (another) stands(meant)
                amount = v
                if (added || another) meant = v.toDoubleOrNull()?.takeIf { it > 0 }
                // Figures that came with no amount do not go with one.
                if (food.amount > 0) (if (v == had && v.isNotEmpty()) food.amount else v.toDoubleOrNull())?.takeIf { it > 0 }?.let { to ->
                    // A figure he corrected is right for the amount it stood by, and goes with the new one from there.
                    val before = now()
                    val figures = before.macros.all.mapIndexed { i, had -> typed[i].toIntOrNull().takeIf { i !in fixed } ?: had }
                    if (figures != before.macros.all) corrected = before.with(Macros(figures[0], figures[1], figures[2], figures[3]))
                    at = to
                    typed = now().macros.all.mapIndexed { i, n -> if (i in fixed || unlisted[i] && typed[i].isEmpty()) typed[i] else "$n" }
                }
            }
        }, food.unit, Modifier.starts(-1).onFocusChanged { if (!it.hasFocus) stands(amount.toDoubleOrNull()?.takeIf { much -> much > 0 }) }, digits = 4, accent = kind.container, decimals = true)
        MACROS.forEachIndexed { i, macro ->
            EntryRow(macro, typed[i], { v ->
                if (v != typed[i]) {
                    if (product != null) fixed = if (amount.isEmpty()) fixed + i else fixed - i
                    typed = typed.toMutableList().also { it[i] = v }
                }
            }, if (i == 0) null else "g", Modifier.starts(i), digits = if (i == 0) 4 else 3, accent = kind.container)
        }
    }
    val figures = typed.map { it.toIntOrNull() }
    val much = amount.toDoubleOrNull() ?: 0.0
    val measured = much > 0 || food.amount <= 0 && amount.isEmpty()
    Row(buttons, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (row != null) HarmonicButton("Remove", onClick = { if (settled()) entry.remove() }, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
        HarmonicButton(
            "Done",
            onClick = tapped@{
                if (!settled()) return@tapped
                val his = now().with(Macros(figures[0]!!, figures[1]!!, figures[2]!!, figures[3]!!)).named(name.trim())
                entry.done(if (food.amount <= 0 && much > 0) his.copy(amount = much, portion = Ingredient.portion(much, his.unit)) else his)
            },
            kind = kind, enabled = null !in figures && measured && name.isNotBlank(), modifier = Modifier.weight(1f),
        )
    }
}

/** The food's name, on a line like the figures' but with room for words. */
@Composable
private fun NameRow(name: String, onName: (String) -> Unit, accent: Color, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    Row(Modifier.padding(top = 4.dp).fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Name", style = HarmonicType.Body, modifier = Modifier.weight(1f))
        Box(Modifier.width(212.dp).heightIn(min = 42.dp).fieldEdge(focused, accent, 12.dp).padding(horizontal = 14.dp, vertical = 4.dp), contentAlignment = Alignment.CenterStart) {
            NameField(name, onName, HarmonicType.Body, modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused })
        }
    }
}

/** Why there is nothing, and Try again. */
@Composable
private fun Failed(words: String, onAgain: () -> Unit) {
    Row(Modifier.padding(top = 4.dp).fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(words, style = Warning, modifier = Modifier.weight(1f))
        Box(Modifier.height(48.dp).clickable(role = Role.Button, onClick = onAgain).padding(start = 12.dp), contentAlignment = Alignment.CenterEnd) {
            Text("Try again", style = HarmonicType.Secondary.copy(color = HarmonicColors.Primary, fontWeight = FontWeight.SemiBold))
        }
    }
}

/** A turning ring and what it waits for. */
@Composable
private fun Working(word: String, style: TextStyle, color: Color) {
    CircularProgressIndicator(Modifier.padding(end = 4.dp).size(16.dp), color = color, trackColor = HarmonicColors.Rule, strokeWidth = 2.5.dp)
    Text(word, style = style)
}

/** In the button's place while SparkyFitness works. */
@Composable
private fun Busy(word: String, kind: ButtonKind, modifier: Modifier) {
    Row(
        modifier.height(56.dp).background(HarmonicColors.Rail, RoundedCornerShape(16.dp)),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) { Working(word, HarmonicType.Button.copy(color = HarmonicColors.Meta), kind.container) }
}
