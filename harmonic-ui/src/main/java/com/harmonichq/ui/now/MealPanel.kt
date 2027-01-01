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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.food.CaloriesLeft
import com.harmonichq.meals.Ingredient
import com.harmonichq.meals.Looked
import com.harmonichq.meals.Macros
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import com.harmonichq.meals.Product
import com.harmonichq.meals.Recipe
import com.harmonichq.meals.Source
import com.harmonichq.meals.amount
import com.harmonichq.meals.counted
import com.harmonichq.meals.fraction
import com.harmonichq.meals.one
import com.harmonichq.meals.several
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.MacroFigures
import com.harmonichq.ui.components.MacroTotal
import com.harmonichq.ui.components.PillButton
import com.harmonichq.ui.components.TimeDialog
import com.harmonichq.ui.components.noAutofill
import com.harmonichq.ui.components.SwipeAway
import com.harmonichq.ui.meals.LocalBarcodeScanner
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt
import java.net.URI

private const val MEAL = "Meal"

/** The line under Carbs that opens Meal; none until SparkyFitness is set up. */
@Composable
internal fun MealLine(panels: NowPanels) {
    if (panels.meal.offered) PanelLine(MEAL, panels::openMeal)
}

/** A line of a panel that opens another. */
@Composable
internal fun PanelLine(words: String, onClick: () -> Unit) {
    Row(
        Modifier.padding(top = 4.dp).fillMaxWidth().height(48.dp).clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(words, style = HarmonicType.Body, modifier = Modifier.weight(1f))
        Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(20.dp))
    }
}

/** What is on show is a meal SparkyFitness has. */
internal val MealEntry.isSaved get() = saved != null && asking == null
internal val MealEntry.goesBack get() = !saving && !isSaved

/** The title of all but the meal itself, which has [MealHeading]. */
internal val MealEntry.title: String? get() = if (isSaved) "Saved" else when (val s = stage) {
    MealEntry.Stage.Table -> null
    MealEntry.Stage.Cooked -> COOKED
    MealEntry.Stage.Name -> "Meal name"
    is MealEntry.Stage.HowMuch -> s.what.name
    is MealEntry.Stage.Parts -> row(s.id)?.title.orEmpty()
    is MealEntry.Stage.Fix -> row(s.id)?.title.orEmpty()
    is MealEntry.Stage.Which -> row(s.id)?.which?.question.orEmpty()
    is MealEntry.Stage.New -> s.name.ifEmpty { ENTER_NUMBERS }
}

/** Its name, or the words that wait for one, to stand alone. */
internal val MealEntry.Row.title get() = name.replaceFirstChar(Char::uppercase)

/** The meal and the lists reach up to the screen's title; the others are as tall as what they ask. */
internal val MealEntry.isTall get() = !isSaved && (stage == MealEntry.Stage.Table || stage == MealEntry.Stage.Cooked)

/** What it has no figures for. */
private val Looked.Which.question get() = if (bySize) "Which size?" else "Which one?"

private val MealEntry.Row.needs get() = if (which != null) "a choice" else when (failure) {
    MealFailure.NoAmount -> "an amount"
    MealFailure.NoCalories -> "calories"
    MealFailure.NoProtein -> "protein"
    MealFailure.NoFat -> "fat"
    else -> "carbs"
}

/** The meal's name, which a tap changes, and the mealtime it goes in, which is a menu. Both stand still once it is being saved. */
@Composable
internal fun RowScope.MealHeading(panels: NowPanels) {
    val entry = panels.meal
    val stands = entry.attempt != null
    val name = entry.name
    Box(Modifier.weight(1f).padding(end = 10.dp)) {
        when {
            entry.adding || stands || name == null -> Text(if (entry.adding) (if (entry.rows.isEmpty() || entry.editing != null) MEAL else "Add to meal") else name ?: MEAL, style = HarmonicType.PanelTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            else -> Row(Modifier.fillMaxHeight().clickable(onClickLabel = "Change name", role = Role.Button, onClick = entry::startNaming), verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = HarmonicType.PanelTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Icon(HarmonicIcons.Pencil, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.padding(start = 8.dp).size(15.dp))
            }
        }
    }
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxHeight().clickable(enabled = !stands, onClickLabel = "Change", role = Role.DropdownList) { open = true }, verticalAlignment = Alignment.CenterVertically) {
            Text(entry.mealtime.words, style = HarmonicType.Secondary)
            if (!stands) Icon(HarmonicIcons.Down, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.padding(start = 4.dp).size(16.dp))
        }
        MealtimeMenu(open && !stands, entry.mealtimes, onClose = { open = false }, onPick = entry::pick)
    }
}

/** The mealtimes he can pick from, under what he tapped. */
@Composable
internal fun MealtimeMenu(open: Boolean, mealtimes: List<Mealtime>, onClose: () -> Unit, onPick: (Mealtime) -> Unit) =
    DropdownMenu(open, onDismissRequest = onClose, containerColor = HarmonicColors.Rail) {
        mealtimes.forEach { DropdownMenuItem({ Text(it.words, style = HarmonicType.Body) }, onClick = { onPick(it); onClose() }) }
    }

/** A name he types on one line, all of it selected as it opens if [selected]; the keyboard's Done is [onDone]. */
@Composable
private fun NameField(name: String, onName: (String) -> Unit, accent: Color, modifier: Modifier, selected: Boolean = false, onDone: (() -> Unit)? = null) {
    var field by remember { mutableStateOf(TextFieldValue(name, if (selected) TextRange(0, name.length) else TextRange(name.length))) }
    BasicTextField(
        value = field,
        onValueChange = { field = it; onName(it.text) },
        singleLine = true,
        textStyle = HarmonicType.Body,
        cursorBrush = SolidColor(accent),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = if (onDone != null) KeyboardActions(onDone = { onDone() }) else KeyboardActions.Default,
        modifier = modifier.noAutofill().semantics { contentDescription = "Name" },
    )
}

/** Meal (docs/design/meal.md): a box for what he eats over what he may have again; the meal it makes, whose carbs he approves; or a panel for one thing of it. */
@Composable
internal fun ColumnScope.MealPanel(panels: NowPanels) {
    val entry = panels.meal
    val kind = if (panels.mealIsLogged) ButtonKind.Meal else ButtonKind.Primary
    // Each stage has its button where the one before had its own, so a tap meant for that one does nothing here.
    // So has each row of the lists: they move when more are found, or when a line says why they were not.
    val settled = settled(listOf(entry.stage, entry.adding, entry.removed, if (entry.stage is MealEntry.Stage.Parts) entry.rows.map { it.id } else entry.rows, entry.attempt, entry.asking, entry.unfinished, entry.waiting, entry.cooked, entry.again, entry.matches, entry.pastFailure, entry.recipesFailure, entry.scannerNotReady, entry.saved, entry.saved?.let(entry::offers), entry.unsaved?.let(entry::offers), panels.left == null))
    entry.saved?.takeIf { entry.isSaved }?.let { return Saved(panels, it, kind, settled) }
    Column(settled.watches.weight(1f, fill = entry.isTall)) {
        val opening = entry.attempt == null && (entry.adding || entry.rows.isEmpty())
        if (entry.stage == MealEntry.Stage.Table) Row(verticalAlignment = Alignment.CenterVertically) {
            val day = entry.day
            val over = Modifier.weight(1f).padding(bottom = if (opening) 4.dp else 0.dp)
            if (day != null) Text("For ${entry.said(day)}", style = HarmonicType.Secondary, modifier = over)
            else panels.left.let { if (it != null) CaloriesLeft(it, over) else Spacer(Modifier.weight(1f)) }
            if (!opening) Ate(panels)
        }
        when (val s = entry.stage) {
            MealEntry.Stage.Table -> if (opening) Opening(panels, kind, settled) else Table(panels, kind, settled)
            MealEntry.Stage.Cooked -> LazyColumn(Modifier.weight(1f)) { items(entry.cooked) { OfferedRow(it.name, it.under) { if (settled()) entry.add(it) } } }
            MealEntry.Stage.Name -> MealName(entry, kind, settled)
            is MealEntry.Stage.HowMuch -> key(s.what, s.row) { HowMuch(entry, s, kind, settled) }
            is MealEntry.Stage.Parts -> entry.row(s.id)?.let { Ingredients(entry, it, s.typing, kind, settled) }
            is MealEntry.Stage.Fix -> entry.row(s.id)?.let { RowPanel(entry, it, it.name, kind, settled, s.asks) }
            is MealEntry.Stage.Which -> entry.row(s.id)?.let { WhichOne(entry, it, it.which ?: return@let, settled) }
            is MealEntry.Stage.New -> RowPanel(entry, null, s.name, kind, settled)
        }
    }
}

/** The box, and under it what he may have again, or what matches his words. A second box for the same meal has nothing under it until he types. */
@Composable
private fun ColumnScope.Opening(panels: NowPanels, kind: ButtonKind, settled: Settled) {
    val entry = panels.meal
    Words(entry, kind, settled)
    val typing = entry.words.isNotBlank()
    if (!typing && entry.rows.isNotEmpty()) return Spacer(Modifier.weight(1f))
    OverRemoved(entry) { LazyColumn(Modifier.fillMaxSize()) {
        fun part(title: String, rows: List<MealEntry.Offered>) {
            if (rows.isEmpty()) return
            item { Heading(title) }
            items(rows) { OfferedRow(it.name, it.under) { if (settled()) entry.add(it) } }
        }
        setOfNotNull(entry.recipesFailure, entry.pastFailure).forEach { why -> item { Failed(why.words, entry::read) } }
        if (typing) return@LazyColumn part("Matches", entry.matches)
        entry.unfinished?.let { (name, at, day) ->
            item { Heading("Not finished") }
            item { OfferedRow(name, (if (day != null) "For ${entry.said(day)}, started " else "Started ") + NowModel.at(at, panels.model.state), onClear = { if (settled()) entry.startOver() }) { if (settled()) entry.resume() } }
        }
        if (entry.waiting.isNotEmpty()) item { Heading("Saved, carbs not used") }
        items(entry.waiting) { OfferedRow(it.meal.name, "Saved ${NowModel.at(it.savedMs, panels.model.state)}") { if (settled()) entry.show(it) } }
        part(COOKED, entry.cooked.take(COOKED_SHOWN))
        val more = entry.cooked.size - COOKED_SHOWN
        if (more > 0) item {
            Row(Modifier.fillMaxWidth().height(48.dp).clickable(role = Role.Button) { if (settled()) entry.showCooked() }, verticalAlignment = Alignment.CenterVertically) {
                Text("$more more", style = HarmonicType.Secondary, modifier = Modifier.weight(1f))
                Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(16.dp))
            }
        }
        part(if (entry.mealtime == Mealtime.BloodSugar) "Had before" else "${entry.mealtime.words} again", entry.again)
    } }
}

/** [list], and at its foot the food he swiped off the meal, with Undo, until its time is up. */
@Composable
private fun ColumnScope.OverRemoved(entry: MealEntry, list: @Composable () -> Unit) = Box(Modifier.weight(1f)) {
    list()
    entry.removed?.let { Box(Modifier.align(Alignment.BottomCenter)) { UndoBar("${it.row.title} removed", it, entry::undoRemoved, entry::removedOver) } }
}

/** What stands over a part of the lists, and over what a panel asks. */
@Composable
internal fun Heading(text: String) = Text(text, style = Under.copy(fontWeight = FontWeight.Medium), modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))

/** The box he types in. Out of it, it says what it is for and has the scanner; in it, it is larger, with Enter numbers and Add. */
@Composable
private fun Words(entry: MealEntry, kind: ButtonKind, settled: Settled) {
    val focus = LocalFocusManager.current
    val scanner = LocalBarcodeScanner.current
    val keys = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    // Words that were there before he came have the caret after them.
    var field by remember { mutableStateOf(TextFieldValue(entry.words, TextRange(entry.words.length))) }
    if (field.text != entry.words) field = TextFieldValue(entry.words, TextRange(entry.words.length))
    LaunchedEffect(entry.adding) { if (entry.adding && !focused) keys.requestFocus() else if (!entry.adding && focused) focus.clearFocus() }
    BasicTextField(
        value = field,
        onValueChange = { field = it; entry.type(it.text) },
        textStyle = HarmonicType.Body.copy(lineHeight = 23.sp),
        cursorBrush = SolidColor(kind.container),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.padding(top = 6.dp).fillMaxWidth().noAutofill().focusRequester(keys).onFocusChanged { focused = it.isFocused; if (it.isFocused) entry.enterBox() }.semantics { contentDescription = TYPE },
        decorationBox = { inner ->
            val edge = Modifier.fillMaxWidth().fieldEdge(entry.adding, kind.container, 20.dp)
            if (entry.adding) Column(edge) {
                Box(Modifier.padding(start = 15.dp, end = 15.dp, top = 15.dp).fillMaxWidth().heightIn(min = 69.dp, max = 115.dp)) { inner() }
                Row(Modifier.padding(start = 2.dp, end = 11.dp, top = 6.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    ScanMark { if (settled()) entry.scan(scanner) }
                    Box(Modifier.height(48.dp).clickable(role = Role.Button) { if (settled()) entry.enterNumbers() }.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                        Text(ENTER_NUMBERS, style = HarmonicType.Secondary.copy(fontWeight = FontWeight.Medium), maxLines = 1)
                    }
                    Spacer(Modifier.weight(1f))
                    // While the list has what he typed, that is the likelier tap, and it costs no estimate.
                    val add = { if (settled()) entry.add() }
                    if (entry.words.isBlank() && entry.editing != null) PillButton("Remove", onClick = add, kind = kind)
                    else if (entry.matches.isEmpty()) PillButton("Add", onClick = add, kind = kind, enabled = entry.words.isNotBlank())
                    // As large as the filled one, so that it stays under his finger.
                    else Box(Modifier.height(48.dp).clickable(role = Role.Button, onClick = add), contentAlignment = Alignment.Center) {
                        Box(Modifier.height(40.dp).background(HarmonicColors.Surface, RoundedCornerShape(50)).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                            Text("Add", style = HarmonicType.Button.copy(fontSize = 15.sp, color = HarmonicColors.Ink), maxLines = 1)
                        }
                    }
                }
            } else Row(edge.padding(start = 15.dp, end = 4.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (entry.words.isEmpty()) {
                        Text(TYPE, style = HarmonicType.Body)
                        Text("“Same lunch as yesterday,\nno tomatoes”", style = Under.copy(lineHeight = 20.sp), modifier = Modifier.padding(top = 2.dp))
                    }
                    Box(if (entry.words.isEmpty()) Modifier.size(0.dp) else Modifier) { inner() }
                }
                ScanMark { if (settled()) entry.scan(scanner) }
            }
        },
    )
    NotReady(entry)
    // As he stops typing: a key takes 100 calls a minute.
    LaunchedEffect(entry.words) {
        delay(400)
        entry.search()
    }
}

@Composable
private fun ScanMark(onTap: () -> Unit) {
    Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = onTap), contentAlignment = Alignment.Center) {
        Icon(HarmonicIcons.Scan, contentDescription = "Barcode", tint = HarmonicColors.Ink, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun NotReady(entry: MealEntry) {
    if (entry.scannerNotReady) Text(SCANNER_NOT_READY, style = Warning, modifier = Modifier.padding(top = 10.dp))
}

/** The meal as a table: its total, the sentences and the foods they gave, each with the same four figures, and Save. The foods scroll; the total and Save stay. */
@Composable
private fun ColumnScope.Table(panels: NowPanels, kind: ButtonKind, settled: Settled) {
    val entry = panels.meal
    val stands = entry.attempt != null
    val scanner = LocalBarcodeScanner.current
    val lacking = entry.lacking
    MacroTotal(entry.meal?.total?.all)
    if (lacking != null && !lacking.awaited) Text(if (lacking.waiting) "Waiting for ${lacking.name.within()}" else "${lacking.title} needs ${lacking.needs}", style = Under, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
    val list = rememberLazyListState()
    HorizontalDivider(Modifier.padding(top = 12.dp), thickness = 1.dp, color = HarmonicColors.Rule)
    OverRemoved(entry) { LazyColumn(Modifier.fillMaxSize().fadesDown { list.canScrollForward }, list) {
        val sentences = entry.sentences
        items(sentences, key = { "sentence ${it.id}" }) { said ->
            Row(Modifier.heightIn(min = 48.dp)) {
                Text("“${said.text}”", style = Under.copy(lineHeight = 19.sp), maxLines = if (sentences.size == 1) 3 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).alignByBaseline().padding(vertical = 12.dp))
                if (!stands) Box(Modifier.alignByBaseline().height(48.dp).clickable(role = Role.Button) { if (settled()) entry.edit(said) }.padding(start = 12.dp), contentAlignment = Alignment.Center) {
                    Text("Edit", style = Under.copy(color = HarmonicColors.Ink, fontWeight = FontWeight.Medium))
                }
            }
            HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
            entry.work(said).forEach { work ->
                Row(Modifier.fillMaxWidth().height(if (work.under == null) 48.dp else 62.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Working(work.words, HarmonicType.Secondary, kind.container, work.under) }
                HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
            }
        }
        items(entry.listed, key = { it.id }) { row ->
            // One still looked up has Remove on its panel: its answer would find it gone, and Undo bring it back with none to come.
            SwipeAway("Remove", HarmonicColors.Rule, HarmonicColors.Ink, HarmonicColors.Surface, bothWays = true, enabled = !stands && !row.waiting, onSwiped = { entry.swipeOff(row) }) {
                Column { FoodRow(row, !stands, { entry.fix(row.id) }) { MacroFigures(row.food?.macros?.all) } }
            }
        }
        // Each name on one line.
        if (entry.leftOut.isNotEmpty()) item { Text("Left out: ${entry.leftOut.joinToString(", ") { it.within().replace(' ', '\u00a0') }}", style = Under.copy(lineHeight = 20.sp), modifier = Modifier.padding(vertical = 10.dp)) }
    } }
    if (!stands) {
        NotReady(entry)
        Row(
            Modifier.padding(top = 10.dp).fillMaxWidth().height(48.dp).fieldEdge(false, kind.container, 24.dp).clickable(role = Role.Button) { if (settled()) entry.enterBox() }.padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Words he has not added stay in sight.
            Text(entry.words.ifBlank { "Type anything else" }, style = if (entry.words.isBlank()) HarmonicType.Secondary else HarmonicType.Body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            ScanMark { if (settled()) entry.scan(scanner) }
        }
    }
    Save(panels, kind, settled)
}

/** Carbs large, with the other three under them, or a dash while they are not known. */
@Composable
private fun Total(total: Macros?, modifier: Modifier = Modifier) = Column(modifier) {
    Row {
        Text(total?.carbs?.toString() ?: "–", style = Large, modifier = Modifier.alignByBaseline())
        Text("g carbs", style = HarmonicType.Body, modifier = Modifier.padding(start = 6.dp).alignByBaseline())
    }
    Text(total?.run { "$calories calories · $protein g protein · $fat g fat" }.orEmpty(), style = Under, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
}

/** When he ate it, at the end of the line over the table. A tap opens the clock; it stands still once the meal is being saved. */
@Composable
private fun Ate(panels: NowPanels) {
    val entry = panels.meal
    val stands = entry.attempt != null
    var picking by remember { mutableStateOf(false) }
    Row(
        Modifier.height(44.dp).clickable(enabled = !stands, onClickLabel = "Change", role = Role.Button) { picking = true }.padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Eaten ${entry.ate?.let { NowModel.at(it, panels.model.state) } ?: "now"}", style = HarmonicType.Secondary, maxLines = 1)
        if (!stands) Icon(HarmonicIcons.Down, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.padding(start = 4.dp).size(16.dp))
    }
    if (picking) TimeDialog("Eaten at", entry.clock, allowed = entry::canEat, onPick = { entry.eat(it); picking = false }, onDismiss = { picking = false })
}

/** What an estimated [food] is made of, each to change or remove, and how much of it he has; the food and its carbs follow. */
@Composable
private fun ColumnScope.Ingredients(entry: MealEntry, food: MealEntry.Row, typing: Boolean, kind: ButtonKind, settled: Settled) {
    val another = food.share !in MealEntry.PARTS
    var typed by remember(typing) { mutableStateOf(if (another) fraction(food.share) else "") }
    // What he types is his only at Done.
    val share = if (!typing || another && typed == fraction(food.share)) food.share else amount(typed)
    val some = share?.let(food::had)
    Total(some?.food?.macros)
    HorizontalDivider(Modifier.padding(top = 12.dp), thickness = 1.dp, color = HarmonicColors.Rule)
    LazyColumn(Modifier.weight(1f, fill = false)) { items((some ?: food).parts, key = { it.id }) { FoodRow(it, true, { if (settled()) entry.fixPart(it.id) }) { Carbs(it.food) } } }
    Heading("How much of it?")
    if (typing) Other(typed, { typed = it }, share?.let { "${fraction(it)} of it" }, kind)
    else Choices(Modifier.selectableGroup()) {
        MealEntry.PARTS.forEach { s -> Choice(if (s == 1.0) "All" else fraction(s), food.share == s, kind, Modifier.selectable(food.share == s, role = Role.RadioButton) { if (settled()) entry.share(s) }) }
        Choice(if (another) fraction(food.share) else "Other", another, kind, Modifier.clickable(role = Role.Button) { if (settled()) entry.typeCount() })
    }
    Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HarmonicButton("Remove", onClick = { if (settled()) entry.remove(food.id) }, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
        HarmonicButton("Done", onClick = { if (settled() && share != null) { entry.share(share); entry.seenParts() } }, kind = kind, enabled = share != null, modifier = Modifier.weight(1f))
    }
}

/** The meal's own name, to change. With none it is made from the foods again. */
@Composable
private fun MealName(entry: MealEntry, kind: ButtonKind, settled: Settled) {
    val had = entry.name.orEmpty()
    var name by remember { mutableStateOf(had) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // A name he leaves alone goes on following the foods.
    val done = { if (name == had) entry.back(here = { true }) {} else entry.rename(name) }
    Box(Modifier.padding(top = 6.dp).fillMaxWidth().fieldEdge(true, kind.container, 20.dp).heightIn(min = 52.dp).padding(horizontal = 15.dp), contentAlignment = Alignment.CenterStart) {
        NameField(name, { name = it }, kind.container, Modifier.fillMaxWidth().focusRequester(focus), selected = true, onDone = done)
    }
    HarmonicButton("Done", onClick = { if (settled()) done() }, kind = kind, modifier = Modifier.padding(top = 14.dp).fillMaxWidth())
}

/** How much he has of a recipe or a product, with nothing chosen for him; Add is dark until he has, and for more than there is. */
@Composable
private fun HowMuch(entry: MealEntry, s: MealEntry.Stage.HowMuch, kind: ButtonKind, settled: Settled) {
    val what = s.what
    val had = remember { entry.rows.find { it.id == s.row }?.count }
    var picked by remember { mutableStateOf(had.takeIf { it in s.choices }) }
    val before = remember { if (s.typing && had != null) fraction(had) else "" }
    var typed by remember { mutableStateOf(before) }
    val count = if (!s.typing) picked else if (had != null && typed == before) had else amount(typed)
    val some = count?.let(what::of)
    Text(when (what) {
        is Recipe -> "Cooked ${entry.cookedOn(what)}" + if (what.servings == 1.0) "" else ", makes ${counted(what.servings, what.counts)}"
        is Product -> "Scanned" + what.of(1.0)?.let { ", ${it.macros.carbs} g carbs ${what.each}" }.orEmpty()
    }, style = Under)
    Total(some?.macros, Modifier.padding(top = 14.dp))
    Heading(if (what.counts == Ingredient.RECIPE) "How much of the whole recipe?" else "How many ${several(what.counts)}?")
    if (s.typing) Other(typed, { typed = it }, some?.portion, kind)
    else Choices(Modifier.selectableGroup()) {
        s.choices.forEach { c ->
            Choice(if (what.counts == Ingredient.RECIPE && c == 1.0) "All" else fraction(c), picked == c, kind, Modifier.selectable(picked == c, role = Role.RadioButton) { if (settled()) picked = c })
        }
        Choice("Other", false, kind, Modifier.clickable(role = Role.Button) { if (settled()) entry.typeCount() })
    }
    Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!s.adds) HarmonicButton("Remove", onClick = { if (settled()) entry.remove(s.row) }, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
        HarmonicButton(if (s.adds) "Add" else "Done", onClick = { if (settled() && count != null) entry.have(count) }, kind = kind, enabled = some != null, modifier = Modifier.weight(1f))
    }
}

/** One of what a label counts: "a slice", or of a product in g or ml "a serving of 40 g". */
private val Product.each get() = one(counts).let { (if (it.first().lowercaseChar() in "aeio") "an " else "a ") + it } + if (counts != unit) " of ${Ingredient.portion(serving!!, unit)}" else ""

/** The dishes of a restaurant that his words fit, each with its calories and carbs for what he has. None is chosen for him, and a tap on one takes it. */
@Composable
private fun ColumnScope.WhichOne(entry: MealEntry, row: MealEntry.Row, which: Looked.Which, settled: Settled) {
    Text("“${row.title}”, ${row.brand}", style = Under, maxLines = 2, overflow = TextOverflow.Ellipsis)
    val figure = HarmonicType.Body.copy(fontSize = 15.sp, textAlign = TextAlign.End)
    Row(Modifier.padding(top = 14.dp, bottom = 6.dp)) {
        val head = HarmonicType.Label.copy(fontSize = 12.sp, lineHeight = 16.sp)
        val from = when (val dish = which.dishes.first()) {
            is Looked.There -> "From ${dish.database}"
            is Looked.Saved -> "Saved foods"
            is Looked.Web -> "Web estimates"
        }
        Text(from, style = head, modifier = Modifier.weight(1f))
        Text("Cal", style = head.copy(textAlign = TextAlign.End), modifier = Modifier.width(48.dp))
        Text("Carbs", style = head.copy(textAlign = TextAlign.End), modifier = Modifier.width(56.dp))
    }
    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        which.dishes.forEach { dish ->
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { if (settled()) entry.choose(dish) }.heightIn(min = 61.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(top = 8.dp, bottom = 8.dp, end = 12.dp)) {
                    Text(dish.food.name, style = HarmonicType.Body.copy(lineHeight = 22.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    // An amount stays on one line.
                    Text(listOf(dish.about, dish.food.portion.replace(' ', '\u00a0')).filter(String::isNotBlank).joinToString(". "), style = Small)
                }
                Text(String.format(Locale.US, "%,d", dish.food.macros.calories), style = figure, modifier = Modifier.width(48.dp))
                Text("${dish.food.macros.carbs} g", style = figure, modifier = Modifier.width(56.dp))
            }
            HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
        }
    }
    HarmonicButton("None of these", onClick = { if (settled()) entry.chooseNone() }, kind = ButtonKind.Secondary, modifier = Modifier.padding(top = 20.dp).fillMaxWidth())
}

/** One line of choices, each as wide as its words and an equal part of the room that is left, so that all have the same space beside them. */
@Composable
private fun Choices(modifier: Modifier, choices: @Composable () -> Unit) = Layout(choices, modifier.fillMaxWidth()) { them, room ->
    val gap = 6.dp.roundToPx()
    val words = them.map { it.maxIntrinsicWidth(room.maxHeight) }
    val left = room.maxWidth - words.sum() - gap * (them.size - 1)
    val placed = them.mapIndexed { i, it -> it.measure(Constraints.fixedWidth((words[i] + left * (i + 1) / them.size - left * i / them.size).coerceAtLeast(0))) }
    layout(room.maxWidth, placed.maxOf { it.height }) {
        placed.fold(0) { x, it -> it.placeRelative(x, 0); x + it.width + gap }
    }
}

@Composable
internal fun Choice(text: String, on: Boolean, kind: ButtonKind, modifier: Modifier) {
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.height(48.dp).clip(shape).background(if (on) kind.container else HarmonicColors.Rail).then(modifier).fillMaxHeight(), contentAlignment = Alignment.Center) {
        Text(text, style = HarmonicType.Button.copy(fontSize = 16.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = if (on) kind.content else HarmonicColors.Ink), maxLines = 1, softWrap = false)
    }
}

/** An amount he types, and at its end how it was [read]. The phone's number keys with a space, for 1 1/2. */
@Composable
internal fun Other(typed: String, onType: (String) -> Unit, read: String?, kind: ButtonKind) {
    val focus = remember { FocusRequester() }
    var field by remember { mutableStateOf(TextFieldValue(typed, TextRange(typed.length))) }
    if (field.text != typed) field = TextFieldValue(typed, TextRange(typed.length))
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        value = field,
        onValueChange = { field = it; onType(it.text) },
        singleLine = true,
        textStyle = HarmonicType.Body,
        cursorBrush = SolidColor(kind.container),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth().noAutofill().focusRequester(focus).semantics { contentDescription = "Other" },
        decorationBox = { inner ->
            Row(Modifier.fillMaxWidth().fieldEdge(true, kind.container, 20.dp).heightIn(min = 52.dp).padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { inner() }
                if (read != null) Text(read, style = Under, maxLines = 1)
            }
        },
    )
}

/** Something he can add, or a meal he can go back to: its name, and what to know it by. No carbs: he picks by what it is. */
@Composable
internal fun OfferedRow(name: String, under: String, onClear: (() -> Unit)? = null, onTap: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onTap).heightIn(min = 61.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(name, style = HarmonicType.Body.copy(lineHeight = 22.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(under, style = Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onClear != null) Box(Modifier.height(48.dp).clickable(role = Role.Button, onClick = onClear).padding(start = 16.dp), contentAlignment = Alignment.Center) { Text("Clear", style = HarmonicType.Secondary) }
    }
    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
}

/** The last of it fades out, a row cut or not, while there is [more] below. */
private fun Modifier.fadesDown(more: () -> Boolean) = graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
    drawContent()
    if (more()) drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - 72.dp.toPx()), blendMode = BlendMode.DstIn)
}

/** One food of the meal: its amount and where that is from, or why it has no figures; and its [figures]. */
@Composable
private fun FoodRow(row: MealEntry.Row, fixable: Boolean, onFix: () -> Unit, figures: @Composable () -> Unit) {
    val food = row.food
    Row(Modifier.fillMaxWidth().clickable(enabled = fixable, onClickLabel = "Change", role = Role.Button, onClick = onFix).heightIn(min = 61.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(top = 8.dp, bottom = 8.dp, end = 12.dp)) {
            Text(row.title, style = HarmonicType.Body.copy(lineHeight = 22.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (food != null) Text(buildAnnotatedString {
                append(row.under.removeSuffix(row.unsureWord))
                if (food.unsure) withStyle(SpanStyle(HarmonicColors.Amber, fontWeight = FontWeight.Medium)) { append(row.unsureWord) }
            }, style = Small)
            else if (row.waiting) Text(LOOKING_UP, style = Small)
            else if (row.which != null) Text(row.under.replace("? ", "?\n"), style = Small.copy(color = HarmonicColors.Amber))
            else Text(if (row.estimable && row.failure == MealFailure.NotFound) "Not found. Tap to fix" else row.failure?.words.orEmpty(), style = Small.copy(color = HarmonicColors.Amber))
        }
        figures()
    }
    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
}

/** An ingredient's carbs, or a dash. */
@Composable
private fun Carbs(of: Ingredient?) = Row {
    Text(of?.macros?.carbs?.toString() ?: "–", style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.alignByBaseline())
    Text("g", style = Small, modifier = Modifier.padding(start = 3.dp).alignByBaseline())
}

/** The line under its name, here and on the watch (#430): its amount and where its figures are from, or why it has none. */
internal val MealEntry.Row.under: String get() = food?.let { f ->
    listOfNotNull(amount.ifBlank { null }, source(f)?.takeIf { !f.unsure }).joinToString(", ").replaceFirstChar(Char::uppercase) + unsureWord
} ?: which?.run { question + if (bySize) "" else " ${dishes.size} dishes fit" } ?: failure?.words.orEmpty()

private val MealEntry.Row.amount get() = listOfNotNull(if (share == 1.0) null else "${fraction(share)} of it", if (parts.size > 1) "${parts.size} ingredients" else food?.portion?.ifBlank { null }).joinToString(", ")

private val MealEntry.Row.unsureWord get() = if (food?.unsure != true) "" else if (amount.isBlank()) "Unsure" else ", unsure"

/** Where the figures of [food] are from, after its amount. */
private fun MealEntry.Row.source(food: Ingredient) = when (from) {
    null -> null
    MealEntry.From.Estimated -> "estimated"
    MealEntry.From.Scanned -> "scanned"
    MealEntry.From.SavedFood -> if (food.estimated) "saved estimate" else "saved food"
    is MealEntry.From.Database -> "from ${from.name}"
    is MealEntry.From.Web -> "web estimate"
    is MealEntry.From.Eaten -> {
        // Of what he had then.
        val by = food.amount / (then ?: food.amount)
        val part = fraction(by)
        when {
            part == "1" -> if (from.day == "today") "as earlier today" else "as ${from.day}"
            '.' in part || part == "0" -> (100 * by).roundToInt().let { if (it < 1) "under 1%" else "$it%" } + " of ${from.day}’s"
            by > 1 -> "$part times ${from.day}’s"
            else -> "$part of ${from.day}’s"
        }
    }
    is MealEntry.From.Cooked -> "cooked ${from.day}"
}

/** Save, with what it puts in Carbs, as Carbs stands now; dark while a row has no figures. */
@Composable
private fun Save(panels: NowPanels, kind: ButtonKind, settled: Settled) {
    val entry = panels.meal
    val carbs = panels.mealCarbs
    val failed = entry.attempt?.failed
    val grams = entry.meal?.total?.carbs
    val why = failed ?: MealFailure.NoLows.takeIf { entry.noLows }
    if (why != null && entry.asking == null) Text("Meal not saved · ${why.words}", style = Warning, modifier = Modifier.padding(top = 10.dp))
    if (grams != null && entry.attempt == null && entry.total(carbs) == null) Text("Carbs over ${MealEntry.MAX_GRAMS} g", style = Warning, modifier = Modifier.padding(top = 10.dp))
    val button = Modifier.padding(top = 10.dp).fillMaxWidth()
    when (entry.asking) {
        MealEntry.Asking.Saving -> Busy("Saving", kind, button)
        MealEntry.Asking.Looking -> Busy("Looking in your diary", kind, button)
        null -> {
            HarmonicButton(
                when {
                    failed != null -> "Try again"
                    grams == null || panels.mealIsOnNow || entry.day != null || entry.spent -> "Save"
                    else -> "Save, ${entry.using(grams, carbs).lowercase()}"
                },
                onClick = { if (settled()) panels.approveMeal() }, kind = kind, enabled = entry.saves(carbs), modifier = button,
            )
            entry.unsaved?.let { meal ->
                val offers = entry.offers(meal)
                if (panels.mealIsOnNow) Row(button, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HarmonicButton("Bolus", onClick = { if (settled()) panels.openWithMeal(log = false) }, kind = ButtonKind.Secondary, icon = HarmonicIcons.Drop, enabled = offers && panels.model.deliverable, modifier = Modifier.weight(1f))
                    LogCarbs(panels, offers, settled, Modifier.weight(1f))
                } else HarmonicButton(entry.using(meal.grams, carbs), onClick = { if (settled()) panels.useMeal() }, kind = ButtonKind.Secondary, enabled = offers && entry.total(meal, carbs) != null, modifier = button)
            }
        }
    }
}

@Composable
private fun LogCarbs(panels: NowPanels, offers: Boolean, settled: Settled, modifier: Modifier) =
    HarmonicButton("Log carbs", onClick = { if (settled()) panels.openWithMeal(log = true) }, kind = ButtonKind.Secondary, icon = HarmonicIcons.Carbs, iconTint = HarmonicColors.Meal, enabled = offers, modifier = modifier)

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
    val mayUse = offers || entry.mayOffer(saved)
    Column(settled.watches) {
        Text("${saved.meal.name} · ${saved.mealtime.words}${if (saved.past) " ${entry.said(saved.day)}" else ""}", style = Under)
        if (mayUse) Row(Modifier.padding(top = 14.dp)) {
            Text("${saved.grams}", style = Large, modifier = Modifier.alignByBaseline())
            Text("g carbs", style = HarmonicType.Body, modifier = Modifier.padding(start = 6.dp).alignByBaseline())
        }
        val first = Modifier.padding(top = 20.dp).fillMaxWidth()
        val done = @Composable { modifier: Modifier, k: ButtonKind -> HarmonicButton("Done", onClick = { if (settled()) panels.mealSeen() }, kind = k, modifier = modifier) }
        if (!mayUse) done(first, kind)
        else if (panels.mealIsOnNow) {
            HarmonicButton("Bolus", onClick = { if (settled()) panels.openWithMeal(log = false) }, icon = HarmonicIcons.Drop, enabled = offers && panels.model.deliverable, modifier = first)
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LogCarbs(panels, offers, settled, Modifier.weight(1f))
                done(Modifier.weight(1f), ButtonKind.Secondary)
            }
        } else {
            val fits = entry.total(saved, panels.mealCarbs) != null
            if (!fits) Text("Carbs over ${MealEntry.MAX_GRAMS} g", style = Warning, modifier = Modifier.padding(top = 10.dp))
            HarmonicButton(entry.using(saved.grams, panels.mealCarbs), onClick = { if (settled()) panels.useMeal() }, kind = kind, enabled = offers && fits, modifier = first)
            done(Modifier.padding(top = 10.dp).fillMaxWidth(), ButtonKind.Secondary)
        }
    }
}

/** The carbs, on Meal, How much and Saved. */
private val Large = HarmonicType.Title.copy(fontSize = 40.sp, lineHeight = 44.sp)
/** What stands under a row's name. */
private val Small = HarmonicType.Label.copy(fontSize = 13.sp, lineHeight = 18.sp)
internal val Warning = HarmonicType.Secondary.copy(color = HarmonicColors.Amber, fontWeight = FontWeight.Medium)
private const val TYPE = "Type what you’re eating"
private const val COOKED = "Cooked this week"
/** How many of them stand on the page as it opens. */
private const val COOKED_SHOWN = 2
private const val ENTER_NUMBERS = "Enter numbers"
private const val SCANNER_NOT_READY = "Scanner not ready"
private const val LOOKING_UP = "Looking up barcode…"
private val MACROS = listOf("Calories", "Carbs", "Protein", "Fat")
/** The carbs come first on a food's panel too: they go into the dose. */
private val CARBS_FIRST = listOf(1, 0, 2, 3)
private val Macros.all get() = listOf(calories, carbs, protein, fat)

/**
 * One food's name, its amount, which its figures go with, and its four figures, to correct; Remove, for a [row] he has. With no figures yet
 * all are empty, under why. A product has those that are listed, once it has an amount. One still working can only be removed.
 */
@Composable
private fun ColumnScope.RowPanel(entry: MealEntry, row: MealEntry.Row?, title: String, kind: ButtonKind, settled: Settled, asks: Boolean = false) {
    val buttons = Modifier.padding(top = 12.dp)
    if (row?.waiting == true) {
        Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) { Working(LOOKING_UP, HarmonicType.Secondary, kind.container) }
        HarmonicButton("Remove", onClick = { if (settled()) entry.remove(row.id) }, kind = ButtonKind.Secondary, modifier = buttons.fillMaxWidth())
        return
    }
    if (row?.estimable == true) {
        if (row.again) Failed(row.failure!!.words) { entry.retry(row.id) }
        else Text(buildAnnotatedString {
            val nothing = row.failure == MealFailure.NothingFound
            withStyle(SpanStyle(HarmonicColors.Amber, fontWeight = FontWeight.Medium)) { append(if (nothing) "${MealFailure.NothingFound.words}." else "Not found in your meals or recipes.") }
            append(if (nothing) " Fill in the numbers, or get a rough estimate with no sources." else " Fill in the numbers, or have it estimated.")
        }, style = Under.copy(lineHeight = 20.sp))
        HarmonicButton("Estimate", onClick = { if (settled()) entry.estimate() }, kind = kind, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp).fillMaxWidth())
    } else row?.failure?.let { if (row.again) Failed(it.words) { entry.retry(row.id) } else Text(it.words, style = Warning, modifier = Modifier.padding(top = 4.dp)) }
    val given = row?.food
    // One with something not listed. Its basis has 0 for that, which is never drawn: the field is empty until he fills it in.
    val product = row?.product?.takeIf { given == null }
    val unlisted = product?.figures?.map { it == null } ?: List(MACROS.size) { false }
    val called = if (row?.unnamed == true) "" else title
    val food = given ?: product?.run { basis.scaled(serving ?: per) } ?: Ingredient(called, "", 0.0, Macros.ZERO)
    // Of a past meal in an amount that cannot be worked out: how much it was then, for him to go by.
    if (product != null && row.from is MealEntry.From.Eaten) Text("${food.portion}, ${row.source(food)}", style = Under)
    if (given != null) {
        // Amount says it when it is one.
        val portion = food.portion.takeIf { it.isNotBlank() && it != Ingredient.portion(food.amount, food.unit, food.weighs) }
        // Amount says how much of it there is, and nothing else says whose it is.
        val whose = food.brand.takeIf { row?.from.let { it == MealEntry.From.SavedFood || it is MealEntry.From.Database } }
        // Of one from the web the sources say the rest.
        val from = if (row?.from is MealEntry.From.Web) food.brand.orEmpty()
        else listOfNotNull(whose ?: portion, row?.source(food)).joinToString(", ").ifEmpty { null }?.let { it.replaceFirstChar(Char::uppercase) + "." }.orEmpty()
        if (from.isNotEmpty()) Text(from, style = Under)
    }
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
    // Where he starts: the name if there is none, a figure that is not listed, else the amount. One he has just added starts on its amount.
    val first = if (called.isEmpty()) -2 else if (had.isEmpty() || asks) -1 else CARBS_FIRST.find { unlisted[it] }
    fun Modifier.starts(at: Int) = if (first == at) focusRequester(focus) else this
    LaunchedEffect(Unit) { if (row?.estimable != true) focus.requestFocus() }
    // They scroll, so that the buttons stay over the keyboard.
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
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
        }, food.unit, Modifier.starts(-1).onFocusChanged { if (!it.hasFocus) stands(amount.toDoubleOrNull()?.takeIf { much -> much > 0 }) }, digits = 4, accent = kind.container, decimals = true, selected = asks)
        for (i in CARBS_FIRST) {
            EntryRow(MACROS[i], typed[i], { v ->
                if (v != typed[i]) {
                    if (product != null) fixed = if (amount.isEmpty()) fixed + i else fixed - i
                    typed = typed.toMutableList().also { it[i] = v }
                }
            }, if (i == 0) null else "g", Modifier.starts(i), digits = if (i == 0) 4 else 3, accent = kind.container)
        }
        // It says nothing of a figure of his own.
        (row?.from as? MealEntry.From.Web)?.takeIf { typed == now().macros.all.map(Int::toString) && corrected.estimated }?.let { Sources(it.sources) }
    }
    val figures = typed.map { it.toIntOrNull() }
    val much = amount.toDoubleOrNull() ?: 0.0
    val measured = much > 0 || food.amount <= 0 && amount.isEmpty()
    Row(buttons, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (row != null) HarmonicButton("Remove", onClick = { if (settled()) entry.remove(row.id) }, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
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

/** The pages an estimate went by. */
@Composable
private fun Sources(sources: List<Source>) {
    if (sources.isEmpty()) return
    val browser = LocalUriHandler.current
    Heading("Sources")
    sources.forEach { source ->
        HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
        // A phone with no browser opens nothing.
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { runCatching { browser.openUri(source.address) } }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(top = 6.dp, bottom = 6.dp, end = 12.dp)) {
                Text(source.title, style = HarmonicType.Body.copy(fontSize = 15.sp, lineHeight = 20.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf(source.gave, URI(source.address).host.removePrefix("www.")).filter(String::isNotEmpty).joinToString(" · "), style = Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(HarmonicIcons.Away, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(16.dp))
        }
    }
}

/** The food's name, on a line like the figures' but with room for words. */
@Composable
internal fun NameRow(name: String, onName: (String) -> Unit, accent: Color, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    Row(Modifier.padding(top = 4.dp).fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Name", style = HarmonicType.Body, modifier = Modifier.weight(1f))
        Box(Modifier.width(212.dp).heightIn(min = 42.dp).fieldEdge(focused, accent, 12.dp).padding(horizontal = 14.dp, vertical = 4.dp), contentAlignment = Alignment.CenterStart) {
            NameField(name, onName, accent, modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused })
        }
    }
}

/** Why there is nothing, and Try again. */
@Composable
internal fun Failed(words: String, onAgain: () -> Unit) {
    Row(Modifier.padding(top = 4.dp).fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(words, style = Warning, modifier = Modifier.weight(1f))
        Box(Modifier.height(48.dp).clickable(role = Role.Button, onClick = onAgain).padding(start = 12.dp), contentAlignment = Alignment.CenterEnd) {
            Text("Try again", style = HarmonicType.Secondary.copy(color = HarmonicColors.Primary, fontWeight = FontWeight.SemiBold))
        }
    }
}

/** A turning ring and what it waits for, with what to know about that [under] it. */
@Composable
private fun Working(word: String, style: TextStyle, color: Color, under: String? = null) {
    CircularProgressIndicator(Modifier.padding(end = 4.dp).size(16.dp), color = color, trackColor = HarmonicColors.Rule, strokeWidth = 2.5.dp)
    Column {
        Text(word, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (under != null) Text(under, style = Small)
    }
}

/** In the button's place while SparkyFitness works. */
@Composable
internal fun Busy(word: String, kind: ButtonKind, modifier: Modifier) {
    Row(
        modifier.height(56.dp).background(HarmonicColors.Rail, RoundedCornerShape(16.dp)),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) { Working(word, HarmonicType.Button.copy(color = HarmonicColors.Meta), kind.container) }
}
