package com.harmonichq.ui.now

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.harmonichq.meals.Found
import com.harmonichq.meals.MealException
import com.harmonichq.meals.MealFailure
import com.harmonichq.ui.components.noAutofill
import com.harmonichq.ui.meals.MealLink
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType
import kotlinx.coroutines.delay

internal const val FIND_A_FOOD = "Find a food"

/** Find a food (#427): one of his foods in SparkyFitness, to count by its servings in this entry. One with no carbs listed is not there, since its carbs are not known. */
@Composable
internal fun ColumnScope.FindFood(panels: NowPanels) {
    FoodBox(panels.finding, { panels.finding = it })
    FoodMatches(panels.meals, panels.finding, "Matches", { it.carbs != null }, panels::count, Modifier.weight(1f))
}

/** The box for a food's name, with its [label] in it if any. It has the keys as it opens. */
@Composable
internal fun FoodBox(words: String, onWords: (String) -> Unit, label: String? = null) {
    val keys = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var field by remember { mutableStateOf(TextFieldValue(words, TextRange(words.length))) }
    LaunchedEffect(Unit) { keys.requestFocus() }
    BasicTextField(
        value = field,
        onValueChange = { field = it; onWords(it.text) },
        singleLine = true,
        textStyle = HarmonicType.Body,
        cursorBrush = SolidColor(HarmonicColors.Primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
        modifier = Modifier.padding(top = 4.dp).fillMaxWidth().noAutofill().focusRequester(keys).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label ?: FIND_A_FOOD },
        decorationBox = { inner ->
            Row(Modifier.fillMaxWidth().fieldEdge(focused, HarmonicColors.Primary, 16.dp).heightIn(min = 56.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (label != null) Text(label, style = HarmonicType.Secondary, modifier = Modifier.padding(end = 12.dp))
                Box(Modifier.weight(1f)) { inner() }
            }
        },
    )
}

/** His foods with all of [words] in their name that [fit], under [title], or why there are none; then what [more] adds. They are asked for as he stops typing: a key takes 100 calls a minute. */
@Composable
internal fun FoodMatches(meals: MealLink, words: String, title: String, fit: (Found) -> Boolean, onPick: (Found) -> Unit, modifier: Modifier, more: (@Composable () -> Unit)? = null) {
    var found by remember { mutableStateOf<List<Found>>(emptyList()) }
    var failure by remember { mutableStateOf<MealFailure?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(words, tries) {
        if (words.isBlank()) { found = emptyList(); failure = null; return@LaunchedEffect }
        delay(400)
        try {
            found = meals.search(words).filter(fit).distinctBy { Triple(it.name.lowercase(), it.serving, it.carbs) }
            failure = null
        } catch (e: MealException) {
            found = emptyList()
            failure = e.failure
        }
    }
    LazyColumn(modifier) {
        failure?.let { item { Failed(it.words) { tries++ } } }
        if (found.isNotEmpty()) item { Heading(title) }
        items(found) { OfferedRow(it.name, it.serving) { onPick(it) } }
        if (more != null && words.isNotBlank()) item { more() }
    }
}
