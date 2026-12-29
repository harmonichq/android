package com.harmonichq.ui.now

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Macros
import com.harmonichq.meals.Meal
import com.harmonichq.meals.MealFailure
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.noAutofill
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType
import kotlinx.coroutines.delay

internal const val DESCRIBE_MEAL = "Describe meal"

/** The line under Carbs that opens Describe meal; none until SparkyFitness is set up. */
@Composable
internal fun DescribeMeal(panels: NowPanels) {
    if (!panels.meal.offered) return
    Row(
        Modifier.padding(top = 4.dp).fillMaxWidth().height(48.dp).clickable(role = Role.Button, onClick = panels::describeMeal),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(DESCRIBE_MEAL, style = HarmonicType.Body, modifier = Modifier.weight(1f))
        Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(20.dp))
    }
}

/** The panel's title at each stage. */
internal val MealEntry.title: String get() = when (val s = stage) {
    MealEntry.Stage.Words -> DESCRIBE_MEAL
    MealEntry.Stage.Approve -> meal?.name.orEmpty()
    is MealEntry.Stage.Fix -> meal?.ingredients?.getOrNull(s.index)?.name.orEmpty()
}

/** Describe meal (docs/design/describe-meal.md): his words or a meal he has eaten before, then the pop-up with every figure he approves, or one ingredient's figures. */
@Composable
internal fun MealPanel(panels: NowPanels) {
    val entry = panels.meal
    val kind = if (panels.mealIsLogged) ButtonKind.Meal else ButtonKind.Primary
    val meal = entry.meal
    // Each stage has its button where the one before had its own, so a tap meant for that one does nothing here.
    // So has each past meal: the rows move when more are found, or when a line says why they were not.
    val offers = if (entry.stage == MealEntry.Stage.Words) entry.offers else emptyList()
    val settled = settled(listOf(entry.stage, entry.busy, entry.attempt, offers, entry.failure, entry.pastFailure))
    Column(settled.watches) {
        when (val s = entry.stage) {
            MealEntry.Stage.Words -> Words(entry, offers, kind, settled)
            MealEntry.Stage.Approve -> if (meal != null) Approve(panels, meal, kind, settled)
            is MealEntry.Stage.Fix -> meal?.ingredients?.getOrNull(s.index)?.let { Fix(entry, s.index, it, alone = meal.ingredients.size == 1, kind) }
        }
    }
}

@Composable
private fun ColumnScope.Words(entry: MealEntry, offers: List<MealEntry.Offered>, kind: ButtonKind, settled: Settled) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    BasicTextField(
        value = entry.words,
        onValueChange = entry::type,
        readOnly = entry.busy,
        textStyle = HarmonicType.Body.copy(lineHeight = 23.sp, color = if (entry.busy) HarmonicColors.Meta else HarmonicColors.Ink),
        cursorBrush = SolidColor(kind.container),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.padding(top = 12.dp).fillMaxWidth().noAutofill().focusRequester(focus).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = "Meal" },
        decorationBox = { inner ->
            val on = focused && !entry.busy
            Box(
                Modifier.fillMaxWidth().background(HarmonicColors.Rail, shape).border(if (on) 2.dp else 1.dp, if (on) kind.container else HarmonicColors.Handle, shape)
                    .heightIn(min = 72.dp, max = 204.dp).padding(horizontal = 14.dp, vertical = 12.dp),
            ) { inner() }
        },
    )
    // As he stops typing: a key takes 100 calls a minute.
    LaunchedEffect(entry.words) {
        delay(400)
        entry.search()
    }
    if (offers.isNotEmpty()) Column(Modifier.padding(top = 4.dp).weight(1f, fill = false).heightIn(max = 248.dp).verticalScroll(rememberScrollState())) {
        offers.forEach { OfferedRow(it, !entry.busy) { if (settled()) entry.pick(it) } }
    }
    (entry.failure ?: entry.pastFailure)?.let { Failed(it.words) }
    if (entry.busy) Busy(if (entry.estimating) "Estimating" else "Checking", kind)
    else HarmonicButton(if (entry.failure == null) "Estimate" else "Try again", onClick = { if (settled()) entry.go() }, kind = kind, enabled = entry.canGo, modifier = Modifier.padding(top = 14.dp).fillMaxWidth())
    Spacer(Modifier.height(16.dp))
}

/** A meal he has eaten, or a food of his: its name, when or how much, and its carbs. */
@Composable
private fun OfferedRow(offered: MealEntry.Offered, on: Boolean, onPick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = on, role = Role.Button, onClick = onPick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(offered.meal.name, style = Figure.copy(lineHeight = 19.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(offered.under, style = HarmonicType.Label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        Text("${offered.meal.total.carbs}", style = Figure.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.alignByBaseline())
        Text(" g carbs", style = HarmonicType.Label, modifier = Modifier.alignByBaseline())
    }
    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
}

/** The columns' widths: calories, carbs, protein and fat. A name has the rest. */
private val Columns = listOf(50.dp, 44.dp, 48.dp, 34.dp)

/** The meal's figures over its ingredients', whose columns add up to it. The ingredients scroll; the meal and the button stay. */
@Composable
private fun ColumnScope.Approve(panels: NowPanels, meal: Meal, kind: ButtonKind, settled: Settled) {
    val entry = panels.meal
    Row(Modifier.padding(top = 4.dp).fillMaxWidth()) {
        Spacer(Modifier.weight(1f))
        MACROS.forEachIndexed { i, name -> Text(name, style = HarmonicType.Label.copy(color = if (i == CARBS) HarmonicColors.Ink else HarmonicColors.Meta), textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(Columns[i])) }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 11.dp)) {
        Text("Meal", style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f).alignByBaseline())
        Figures(meal.total, HarmonicType.Body)
    }
    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Meta)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        meal.ingredients.forEachIndexed { i, it -> IngredientRow(it, entry.fixable) { entry.fix(i) } }
    }
    val attempt = entry.attempt
    val saved = attempt?.saved == true
    val failed = attempt?.failed
    // One he left says when he ate it, and that it leaves Carbs alone.
    val left = attempt?.left == true
    val whenLeft = if (attempt != null && left) " · ${NowModel.at12(attempt.at, panels.model.state)}" else ""
    if (saved) Text(if (left) "Meal saved$whenLeft · Carbs unchanged" else "Meal saved", style = HarmonicType.Secondary, modifier = Modifier.padding(top = 10.dp))
    if (failed != null) Failed("Meal not saved$whenLeft · ${failed.words}")
    if (!panels.mealFits) Failed("Carbs over ${MealEntry.MAX_GRAMS} g")
    val grams = meal.total.carbs
    val use = if (panels.mealAdds) "add $grams g" else "use $grams g"
    if (entry.saving) Busy("Saving", kind)
    else HarmonicButton(
        when {
            failed != null -> if (left) "Try again, save only" else "Try again, $use"
            saved && left -> "Done"
            saved -> use.replaceFirstChar(Char::uppercase)
            else -> "Save, $use"
        },
        onClick = { if (settled()) if (saved && left) entry.seen() else panels.approveMeal() }, kind = kind, enabled = panels.mealFits, modifier = Modifier.padding(top = 14.dp).fillMaxWidth(),
    )
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun IngredientRow(i: Ingredient, fixable: Boolean, onFix: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = fixable, onClickLabel = "Change", role = Role.Button, onClick = onFix).padding(vertical = 10.dp)) {
        Column(Modifier.weight(1f).padding(end = 4.dp).alignByBaseline()) {
            Text(i.name, style = Figure.copy(lineHeight = 19.sp))
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (i.portion.isNotBlank()) Text(if (i.unsure) "${i.portion} ·" else i.portion, style = HarmonicType.Label, modifier = Modifier.weight(1f, fill = false))
                if (i.unsure) Text("Unsure", style = HarmonicType.Label.copy(color = HarmonicColors.Amber, fontWeight = FontWeight.Medium), maxLines = 1)
                if (fixable) Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(12.dp))
            }
        }
        Figures(i.macros, Figure)
    }
    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
}

private val Figure = HarmonicType.Body.copy(fontSize = 15.sp)
private val MACROS = listOf("Calories", "Carbs", "Protein", "Fat")
private const val CARBS = 1
private val Macros.all get() = listOf(calories, carbs, protein, fat)

/** The four figures in their columns, the carbs heavier: they go into the dose. */
@Composable
private fun RowScope.Figures(m: Macros, style: TextStyle) = m.all.forEachIndexed { i, n ->
    Text("$n", style = if (i == CARBS) style.copy(fontWeight = FontWeight.SemiBold) else style, textAlign = TextAlign.End, maxLines = 1, softWrap = false, modifier = Modifier.width(Columns[i]).alignByBaseline())
}

/** One ingredient's amount, which its figures go with, and its four figures, to correct, or Remove, unless it is the only one. */
@Composable
private fun ColumnScope.Fix(entry: MealEntry, index: Int, ingredient: Ingredient, alone: Boolean, kind: ButtonKind) {
    // Amount says it when it is one.
    if (ingredient.portion.isNotBlank() && ingredient.portion != Ingredient.portion(ingredient.amount, ingredient.unit)) Text(ingredient.portion, style = HarmonicType.Secondary)
    val had = remember(index) { Ingredient.number(ingredient.amount) }
    var amount by remember(index) { mutableStateOf(had) }
    // The food with what he corrected, and the last amount he typed that is one.
    var corrected by remember(index) { mutableStateOf(ingredient) }
    var at by remember(index) { mutableStateOf(ingredient.amount) }
    // Worked out at each key: a second one can come before this is drawn again.
    fun food() = if (at == corrected.amount) corrected else corrected.scaled(at)
    var typed by remember(index) { mutableStateOf(ingredient.macros.all.map(Int::toString)) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // They scroll, so that the buttons stay over the keyboard.
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        // With no amount there is nothing to go by.
        if (ingredient.amount > 0) EntryRow("Amount", amount, { v ->
            // The field also says when only its caret moved, and figures he corrected stand then.
            if (v != amount) {
                amount = v
                (if (v == had) ingredient.amount else v.toDoubleOrNull())?.takeIf { it > 0 }?.let { to ->
                    // A figure he corrected is right for the amount it stood by, and goes with the new one from there.
                    val before = food()
                    val now = before.macros.all.mapIndexed { i, had -> typed[i].toIntOrNull() ?: had }
                    if (now != before.macros.all) corrected = before.with(Macros(now[0], now[1], now[2], now[3]))
                    at = to
                    typed = food().macros.all.map(Int::toString)
                }
            }
        }, ingredient.unit, digits = 4, accent = kind.container, decimals = true)
        MACROS.forEachIndexed { i, name ->
            EntryRow(
                name, typed[i], { v -> typed = typed.toMutableList().also { it[i] = v } }, if (i == 0) null else "g",
                if (i == CARBS) Modifier.focusRequester(focus) else Modifier, digits = if (i == 0) 4 else 3, accent = kind.container,
            )
        }
    }
    val figures = typed.map { it.toIntOrNull() }
    Row(Modifier.padding(top = 12.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!alone) HarmonicButton("Remove", onClick = { entry.remove(index) }, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
        HarmonicButton("Done", onClick = { entry.fixed(index, food().with(Macros(figures[0]!!, figures[1]!!, figures[2]!!, figures[3]!!))) }, kind = kind, enabled = null !in figures && (ingredient.amount <= 0 || (amount.toDoubleOrNull() ?: 0.0) > 0), modifier = Modifier.weight(1f))
    }
}

@Composable
private fun Failed(words: String) {
    Text(words, style = HarmonicType.Secondary.copy(color = HarmonicColors.Amber, fontWeight = FontWeight.Medium), modifier = Modifier.padding(top = 10.dp))
}

/** In the button's place while SparkyFitness works. */
@Composable
private fun Busy(word: String, kind: ButtonKind) {
    Row(
        Modifier.padding(top = 14.dp).fillMaxWidth().height(56.dp).background(HarmonicColors.Rail, RoundedCornerShape(16.dp)),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(20.dp), color = kind.container, trackColor = HarmonicColors.Rule, strokeWidth = 3.dp)
        Text(word, style = HarmonicType.Button.copy(color = HarmonicColors.Meta))
    }
}
