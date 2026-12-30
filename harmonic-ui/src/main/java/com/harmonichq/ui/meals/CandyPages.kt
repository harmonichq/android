package com.harmonichq.ui.meals

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.unit.dp
import com.harmonichq.meals.Candy
import com.harmonichq.meals.Found
import com.harmonichq.meals.Ingredient.Companion.number
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.CardRow
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.now.EntryRow
import com.harmonichq.ui.now.FoodBox
import com.harmonichq.ui.now.FoodMatches
import com.harmonichq.ui.now.Heading
import com.harmonichq.ui.now.NameRow
import com.harmonichq.ui.now.OfferedRow
import com.harmonichq.ui.now.Under
import com.harmonichq.ui.theme.HarmonicColors

/** What one of it has, as every list and Log carbs say it. */
internal val Candy.each get() = "${number(carbs)} g carbs each"

/** Candy, in Settings (#427): what he counts on Log carbs, the default first, and Add candy. */
@Composable
internal fun CandyPage(meals: MealLink, onCandy: (Candy) -> Unit, onAdd: () -> Unit, onBack: () -> Unit) = Page("Candy", onBack) {
    val candies = meals.candies
    if (candies.isNotEmpty()) HarmonicCard(Modifier.padding(top = 4.dp)) {
        candies.forEachIndexed { i, it -> CardRow(it.name, onClick = { onCandy(it) }, value = if (i == 0) "Default" else null, divider = i > 0, under = it.each) }
    }
    HarmonicButton("Add candy", onClick = onAdd, kind = ButtonKind.Secondary, modifier = Modifier.fillMaxWidth().padding(top = if (candies.isEmpty()) 4.dp else 12.dp, bottom = 20.dp))
}

/** Add candy: he types its name, then takes a food of his in SparkyFitness or enters the carbs of a new one. Add is dark until every figure is there. */
@Composable
internal fun AddCandyPage(meals: MealLink, onAdded: () -> Unit, onBack: () -> Unit) {
    var words by remember { mutableStateOf("") }
    // Which food it is, once he has said; the food is null for a new one.
    var chosen by remember { mutableStateOf<Chosen?>(null) }
    BackHandler(enabled = chosen != null) { chosen = null }
    val add = { candy: Candy -> meals.keep(candy); onAdded() }
    val at = chosen
    if (at != null) return Page("Add candy", { chosen = null }) { Figures(at.food, words.trim(), add) }
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Add candy", onBack)
        Column(Modifier.imePadding().padding(horizontal = 20.dp)) {
            FoodBox(words, { words = it }, label = "Name")
            FoodMatches(meals, words, "In SparkyFitness", { true }, { chosen = Chosen(it) }, Modifier.weight(1f)) {
                Column {
                    Heading("New")
                    OfferedRow("“${words.trim()}”", "Enter its carbs") { chosen = Chosen(null) }
                }
            }
        }
    }
}

private class Chosen(val food: Found?)

/** The name and figures of a candy that is [food], or a new one [called] so. */
@Composable
private fun ColumnScope.Figures(food: Found?, called: String, onAdd: (Candy) -> Unit) {
    var name by remember { mutableStateOf(food?.name ?: called) }
    var pieces by remember { mutableStateOf(if (food == null) "1" else food.pieces?.let(::number).orEmpty()) }
    var carbs by remember { mutableStateOf(food?.carbs?.let(::number).orEmpty()) }
    val under = food?.let { "In ${it.serving}" }
    val candy = run {
        val (n, c) = (pieces.toDoubleOrNull() ?: return@run null) to (carbs.toDoubleOrNull() ?: return@run null)
        if (n <= 0 || c <= 0 || name.isBlank()) null
        else food?.candy(name.trim(), n, c) ?: Candy(name.trim(), c / n, c / n * Candy.CALORIES_PER_GRAM)
    }
    val (first, second) = remember { FocusRequester() to FocusRequester() }
    LaunchedEffect(Unit) { if (pieces.isEmpty()) first.requestFocus() else if (carbs.isEmpty()) second.requestFocus() }
    HarmonicCard(Modifier.padding(top = 4.dp)) {
        Line(divider = false) { NameRow(name, { name = it }, HarmonicColors.Primary, Modifier) }
        Line { EntryRow("Pieces", pieces, { pieces = it }, "", under = under, modifier = Modifier.focusRequester(first), decimals = true) }
        Line { EntryRow("Carbs", carbs, { carbs = it }, "g", under = under, modifier = Modifier.focusRequester(second), decimals = true) }
    }
    if (candy != null) Text("${number(candy.carbs)} g carbs, ${number(candy.calories)} calories each", style = Under, modifier = Modifier.padding(top = 10.dp))
    HarmonicButton("Add", onClick = { candy?.let(onAdd) }, enabled = candy != null, modifier = Modifier.fillMaxWidth().padding(top = if (candy == null) 40.dp else 16.dp, bottom = 20.dp))
}

/** A candy of his: its name and figures, which he can type over and Save; Make default, and Remove. The food in SparkyFitness stays as it is. */
@Composable
internal fun OneCandyPage(meals: MealLink, id: String, onBack: () -> Unit) {
    val candy = remember { meals.candies.find { it.id == id } } ?: return
    var name by remember { mutableStateOf(candy.name) }
    var carbs by remember { mutableStateOf(number(candy.carbs)) }
    var calories by remember { mutableStateOf(number(candy.calories)) }
    // A figure he has not touched keeps all of its decimals.
    fun typed(text: String, was: Double) = if (text == number(was)) was else text.toDoubleOrNull()
    val changed = run {
        val (c, k) = (typed(carbs, candy.carbs) ?: return@run null) to (typed(calories, candy.calories) ?: return@run null)
        candy.copy(name = name.trim(), carbs = c, calories = k).takeIf { it != candy && it.name.isNotEmpty() && c > 0 }
    }
    val then = { act: Unit -> act.also { onBack() } }
    Page(candy.name, onBack) {
        HarmonicCard(Modifier.padding(top = 4.dp)) {
            Line(divider = false) { NameRow(name, { name = it }, HarmonicColors.Primary, Modifier) }
            Line { EntryRow("Carbs each", carbs, { carbs = it }, "g", decimals = true) }
            Line { EntryRow("Calories each", calories, { calories = it }, "", decimals = true) }
        }
        val button = Modifier.fillMaxWidth().padding(top = 12.dp)
        HarmonicButton("Save", onClick = { changed?.let { then(meals.keep(it)) } }, enabled = changed != null, modifier = button)
        if (meals.candies.firstOrNull()?.id != id) HarmonicButton("Make default", onClick = { then(meals.makeDefault(candy)) }, kind = ButtonKind.Secondary, modifier = button)
        HarmonicButton("Remove", onClick = { then(meals.remove(candy)) }, kind = ButtonKind.Secondary, modifier = button.padding(bottom = 20.dp))
    }
}

/** One line of a card that he types in. */
@Composable
private fun Line(divider: Boolean = true, content: @Composable () -> Unit) {
    if (divider) HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = 1.dp, color = HarmonicColors.Rule)
    Box(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 16.dp, end = 14.dp, bottom = 4.dp), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun Page(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        BackTopBar(title, onBack)
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), content = content)
    }
}
