package com.harmonichq.ui.food

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.harmonichq.meals.DayFood
import com.harmonichq.meals.DiaryFood
import com.harmonichq.meals.DiaryMeal
import com.harmonichq.meals.DiaryRow
import com.harmonichq.meals.Figures
import com.harmonichq.meals.split
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.components.MacroFigures
import com.harmonichq.ui.components.MacroTotal
import com.harmonichq.ui.components.Working
import com.harmonichq.ui.day.DateBar
import com.harmonichq.ui.day.DayDot
import com.harmonichq.ui.day.DaySwipe
import com.harmonichq.ui.day.DayText
import com.harmonichq.ui.day.DotPicker
import com.harmonichq.ui.meals.MealLink
import com.harmonichq.ui.now.KeepNowCurrent
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.NowPanels
import com.harmonichq.ui.now.UndoBar
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

/** Where he is on Food: the day he [picked], none for today, and which meal is [open]. */
@Stable
class FoodScreen {
    internal var picked by mutableStateOf<LocalDate?>(null)
        private set
    internal var picking by mutableStateOf(false)
    internal var open by mutableStateOf<String?>(null)

    internal fun shown(today: LocalDate) = picked?.takeIf { it < today } ?: today

    internal fun show(day: LocalDate, today: LocalDate) {
        picked = day.takeIf { it < today }
        open = null
    }

    /** His tap on Food's tab, from another or on it: a day he opened before is not what he comes for. */
    internal fun toToday() {
        if (picked != null) open = null
        picked = null
    }
}

/** The day it is by Now's clock. */
internal val NowLink.today: LocalDate get() = Instant.ofEpochMilli(state.nowMs).atZone(state.zone).toLocalDate()

/**
 * Food (docs/design/food.md): what he ate in a day, and the calories left of it. The top card stays while the meals scroll. A tap on the title picks a day
 * and a swipe steps to the next, as on Glucose. Each time it comes on screen it asks SparkyFitness again, and when his diary there took something from him.
 */
@Composable
internal fun FoodPage(screen: FoodScreen, now: NowLink, meals: MealLink, connected: Boolean, panels: NowPanels, onSettings: () -> Unit) {
    KeepNowCurrent(now)
    // The clock moves each second; the page is built again only when the day is another.
    val today by remember(now) { derivedStateOf { now.today } }
    val day = screen.shown(today)
    LifecycleStartEffect(day, connected, meals.written) {
        if (connected) panels.food.read(day)
        onStopOrDispose {}
    }
    // The usual swipe is to the day before.
    val there = panels.food[day].food
    LaunchedEffect(day, there) { if (there != null) panels.food.ready(day.minusDays(1)) }
    Column(Modifier.fillMaxSize()) {
        DateBar(day, open = screen.picking, onDate = { screen.picking = !screen.picking }, onSettings = onSettings)
        if (connected) DaySwipe(day.minusDays(1), day.plusDays(1).takeIf { it <= today }, onStep = { screen.show(it, today) }, modifier = Modifier.weight(1f)) { side, modifier ->
            val shown = day.plusDays(side.toLong())
            // A meal he opened is the day's on screen, not one of the same name beside it.
            key(shown) { FoodBody(panels.food[shown], shown, today, panels, screen.open.takeIf { side == 0 }, onOpen = { screen.open = it }, modifier) }
        }
    }
}

/** Food's date picker. Put it last in the [Box] that fills the screen, so it covers the tab bar. */
@Composable
internal fun BoxScope.FoodPicker(screen: FoodScreen, now: NowLink, food: FoodDays) {
    val today by remember(now) { derivedStateOf { now.today } }
    FoodCalendar(screen.picking, screen.shown(today), today, food, onClose = { screen.picking = false }) { screen.show(it, today) }
}

/** Every day up to [today], with a dot where he logged something, in amber when Food has that day's figure in amber. */
@Composable
internal fun BoxScope.FoodCalendar(open: Boolean, shown: LocalDate, today: LocalDate, food: FoodDays, onClose: () -> Unit, onPick: (LocalDate) -> Unit) =
    DotPicker(
        open, shown, today, dot = { day -> food.logged(day)?.lead(past = day < today)?.over?.let { over -> if (over) DayDot("Over", HarmonicColors.Amber) else DayDot("Food logged", HarmonicColors.Meta) } },
        onDays = food::readCalendar, onClose, onPick,
    )

@Composable
private fun FoodBody(read: FoodDays.Day, day: LocalDate, today: LocalDate, panels: NowPanels, open: String?, onOpen: (String?) -> Unit, modifier: Modifier) {
    val again = { panels.food.read(day) }
    Column(modifier.fillMaxSize()) {
        if (read.food != null) {
            val scroll = rememberScrollState()
            val scrolled by remember(scroll) { derivedStateOf { scroll.value > 0 } }
            val small = scrolled && !panels.food.opened
            var full by remember { mutableIntStateOf(0) }
            Column(Modifier.padding(horizontal = 20.dp)) {
                if (read.failure != null) NotReached(read, today, panels, again)
                Box(if (small) Modifier else Modifier.onSizeChanged { full = it.height }) {
                    TopCard(read.food, past = day < today, old = read.failure != null, panels.food.opened, small) { panels.food.opened = !panels.food.opened }
                }
            }
            Spacer(Modifier.height(11.dp))
            HorizontalDivider(thickness = 1.dp, color = if (scrolled) HarmonicColors.Rule else HarmonicColors.Canvas)
            Column(Modifier.weight(1f).verticalScroll(scroll).padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
                if (read.food.meals.isNotEmpty()) HarmonicCard {
                    read.food.meals.forEachIndexed { i, meal ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 16.dp, end = 14.dp), thickness = 1.dp, color = HarmonicColors.Rule)
                        Eaten(meal, panels.foodChange.left(meal), opens = { panels.foodChange.opens(day, it) }, open = open == meal.name, onTap = { onOpen(meal.name.takeIf { open != it }) }) { panels.foodChange.open(day, meal, it) }
                    }
                }
                // The room the small card gives: without it a short day would no longer scroll, and the card would grow again under his finger.
                if (small) Spacer(Modifier.height(with(LocalDensity.current) { full.toDp() }))
            }
        } else if (read.failure == null || read.reading) {
            Working(Modifier.weight(1f))
        } else {
            Column(Modifier.weight(1f).fillMaxWidth().padding(bottom = 48.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(read.failure.words, style = Amber, modifier = Modifier.padding(bottom = 8.dp))
                TryAgain(enabled = true, again)
            }
        }
        Deleted(panels.foodChange, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp))
        HarmonicButton("Meal", onClick = { panels.openMealOnNow(day.takeIf { it < today }) }, icon = HarmonicIcons.Meal, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 14.dp).fillMaxWidth())
    }
}

/** What he deleted last, with Undo, and why one before it did not go through. */
@Composable
private fun Deleted(change: FoodChange, modifier: Modifier) {
    val deleted = change.deleted
    val failed = change.failed
    // [FoodChange] ends the first one itself, whether or not it is on screen.
    if (deleted != null) Box(modifier) { UndoBar("${deleted.name} deleted", deleted, change::undo, onOver = {}) }
    else if (failed != null) Box(modifier) { UndoBar(failed.words, failed, onUndo = null, onOver = { change.failed = null }) }
}

/** Over figures from before: why there are no newer ones, and when these are from. */
@Composable
private fun NotReached(read: FoodDays.Day, today: LocalDate, panels: NowPanels, again: () -> Unit) {
    val at = Instant.ofEpochMilli(read.at).atZone(panels.model.state.zone).toLocalDateTime()
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(read.failure!!.words, style = Amber)
            Text("As of ${if (at.toLocalDate() == today) DayText.time(at) else DayText.dateTime(at)}", style = Small)
        }
        TryAgain(enabled = !read.reading, again)
    }
}

@Composable
private fun TryAgain(enabled: Boolean, onClick: () -> Unit) = Box(Modifier.height(48.dp).clickable(enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
    Text("Try again", style = HarmonicType.Secondary.copy(color = if (enabled) HarmonicColors.Primary else HarmonicColors.Meta, fontWeight = FontWeight.SemiBold))
}

/** The day's one figure, and the words after it. */
private class Lead(val calories: Int, val words: String, val over: Boolean = false)

/** What is left of today; of a day that is [past], what he burned and did not eat, or only what he ate where that cannot be told. Nothing in the diary is no fast. */
private fun DayFood.lead(past: Boolean): Lead {
    val deficit = burn?.deficit
    return when {
        !past -> left(left)
        deficit == null || nothing -> Lead(eaten, "calories eaten")
        deficit < 0 -> Lead(-deficit, "calories over the burn", over = true)
        else -> Lead(deficit, "calorie deficit")
    }
}

private fun left(calories: Int) = if (calories < 0) Lead(-calories, "calories over", over = true) else Lead(calories, "calories left")

private val DayFood.nothing get() = eaten == 0 && meals.isEmpty()

/** What is [left] of today, over Meal; in amber when he is over. */
@Composable
internal fun CaloriesLeft(left: Int, modifier: Modifier = Modifier) {
    val lead = left(left)
    val color = if (lead.over) HarmonicColors.Amber else null
    Text(numbered(whole(lead.calories), " ${lead.words}", color ?: HarmonicColors.Ink), style = HarmonicType.Secondary.copy(color = color ?: HarmonicColors.Meta), modifier = modifier)
}

/**
 * The figure over the day's bar, and one line of both once the meals are scrolled ([small]); a tap opens what they are made of in the same card. With figures
 * that are [old] the numbers are gray.
 */
@Composable
private fun TopCard(food: DayFood, past: Boolean, old: Boolean, open: Boolean, small: Boolean, onTap: () -> Unit) {
    val lead = food.lead(past)
    val ink = if (old) HarmonicColors.Meta else HarmonicColors.Ink
    val color = if (lead.over && !old) HarmonicColors.Amber else ink
    HarmonicCard {
        Box(Modifier.opens(open, onTap).fillMaxWidth().animateContentSize()) {
            if (small) Row(Modifier.height(48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(whole(lead.calories), style = HarmonicType.Title.copy(color = color))
                Text(lead.words.substringAfter(' '), style = Small, modifier = Modifier.padding(start = 8.dp, end = 14.dp))
                DayBar(food, past, Modifier.weight(1f).height(10.dp), words = false)
            } else Column(Modifier.padding(start = 16.dp, end = 14.dp, top = 8.dp, bottom = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f)) {
                        Text(whole(lead.calories), style = Large.copy(color = color), modifier = Modifier.alignByBaseline(), maxLines = 1)
                        Text(
                            lead.words, style = HarmonicType.Body.copy(color = HarmonicColors.Meta), modifier = Modifier.padding(start = 10.dp).alignByBaseline(), maxLines = 1,
                            // "calories over the burn" after four digits is the one that does not fit.
                            autoSize = TextAutoSize.StepBased(minFontSize = 13.sp, maxFontSize = 17.sp, stepSize = 1.sp),
                        )
                    }
                    Turn(open)
                }
                if (open) Row(Modifier.padding(top = 4.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    for ((n, words) in listOf(food.eaten to "eaten", food.goal to "goal", food.burn?.calories to if (past) "burned" else "est. burn"))
                        Column { Text(n?.let(::whole) ?: NONE, style = Name.copy(color = ink, fontWeight = FontWeight.SemiBold)); Text(words, style = Small) }
                }
                DayBar(food, past, Modifier.padding(top = 6.dp, end = 2.dp).fillMaxWidth().height(42.dp), words = true)
                if (open) Column(Modifier.padding(top = 14.dp, end = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (macro in food.figures.macros()) Goal(macro, food.goals.macros().first { it.name == macro.name }.grams, ink)
                }
            }
        }
    }
}

/**
 * The day to its burn: what he ate, by what its calories are from, and past the goal in amber; what is left up to the goal's line; and the deficit, hatched.
 * With [words], each part of what he ate that has the room says its grams and its name.
 */
@Composable
private fun DayBar(food: DayFood, past: Boolean, modifier: Modifier, words: Boolean) {
    val measurer = rememberTextMeasurer()
    val macros = food.figures.macros()
    // The drawn words are not read out, nor is a part too narrow for them.
    Canvas(modifier.semantics { contentDescription = macros.joinToString { "${whole(it.grams)} grams ${it.name.lowercase()}" } }) {
        val goal = food.goal.coerceAtLeast(0)
        val burn = food.burn?.calories ?: 0
        val end = maxOf(burn, goal, food.eaten, 1).toFloat()
        val round = minOf(size.height / 2, 12.dp.toPx())
        fun x(calories: Int) = size.width * calories / end
        val all = Path().apply { addRoundRect(RoundRect(size.toRect(), CornerRadius(round))) }
        clipPath(all) {
            drawRect(HarmonicColors.Canvas)
            val leftOf = if (past && food.burn != null) 0 else goal
            drawRect(HarmonicColors.Rule, size = Size(x(leftOf), size.height))
            val from = if (past) food.eaten else goal
            if (burn > from && !(past && food.nothing)) clipRect(left = x(from)) { hatch() }
            val within = minOf(food.eaten, goal).toFloat()
            val split = food.figures.split()?.toList()?.map { it.toFloat() }
            val eaten = if (split != null) macros.mapIndexed { i, macro -> Triple(split[i] * within, macro.color, macro) } else listOf(Triple(within, HarmonicColors.Handle, null))
            if (food.eaten > 0) parts(eaten + Triple((food.eaten - goal).coerceAtLeast(0).toFloat(), HarmonicColors.Amber, null), x(food.eaten), round) { macro, left, wide ->
                val said = measurer.measure(buildAnnotatedString {
                    withStyle(SpanStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold)) { append("${whole(macro.grams)}\u00a0g") }
                    append("\n${macro.name}")
                }, InBar)
                if (words && said.size.width + 14.dp.toPx() <= wide) drawText(said, topLeft = Offset(left + 8.dp.toPx(), (size.height - said.size.height) / 2))
            }
        }
        val line = 2.dp.toPx()
        drawRect(HarmonicColors.Ink, Offset((x(goal) - line / 2).coerceIn(0f, size.width - line), -3.dp.toPx()), Size(line, size.height + 6.dp.toPx()))
    }
}

private fun DrawScope.hatch() {
    val step = 8.5.dp.toPx()
    var x = 0f
    while (x < size.width + size.height) {
        drawLine(HarmonicColors.Handle, Offset(x, 0f), Offset(x - size.height, size.height), strokeWidth = 1.5.dp.toPx())
        x += step
    }
}

/** One of the three that calories are from: its grams, where known, and its color. */
private class Macro(val name: String, val grams: Double?, val color: Color)

/** In the order of [split]. */
private fun Figures.macros() = listOf(Macro("Protein", protein, HarmonicColors.Protein), Macro("Carbs", carbs, HarmonicColors.Carbs), Macro("Fat", fat, HarmonicColors.Fat))

/** [all] beside each other over [width] with round ends, each as wide as its number, but never too thin to see. [inside] has the left and the width of each that has a macro. */
private fun DrawScope.parts(all: List<Triple<Float, Color, Macro?>>, width: Float, round: Float, inside: DrawScope.(Macro, Float, Float) -> Unit) {
    val drawn = all.filter { it.first > 0 }
    val gap = 2.dp.toPx()
    val least = 3.dp.toPx()
    val share = (width - gap * (drawn.size - 1) - least * drawn.size).coerceAtLeast(0f) / drawn.sumOf { it.first.toDouble() }.toFloat()
    val ends = Path().apply { addRoundRect(RoundRect(Size(width, size.height).toRect(), CornerRadius(round))) }
    clipPath(ends) {
        var x = 0f
        for ((n, color, macro) in drawn) {
            val wide = least + n * share
            drawRect(color, Offset(x, 0f), Size(wide, size.height))
            if (macro != null) inside(macro, x, wide)
            x += wide + gap
        }
    }
}

/** The grams he had of [macro] against his [goal], as a line; carbs and fat past it are amber there, and protein is not. */
@Composable
private fun Goal(macro: Macro, goal: Double?, ink: Color) {
    val had = whole(macro.grams)
    val of = whole(goal)
    Row(Modifier.clearAndSetSemantics { contentDescription = "${macro.name}, $had of $of grams" }, verticalAlignment = Alignment.CenterVertically) {
        Text(macro.name, style = Small, modifier = Modifier.width(58.dp))
        Canvas(Modifier.weight(1f).height(8.dp)) {
            fun line(part: Double, color: Color, from: Double = 0.0) = drawRect(color, Offset(size.width * from.toFloat(), 0f), Size(size.width * (part - from).toFloat(), size.height))
            clipPath(Path().apply { addRoundRect(RoundRect(size.toRect(), CornerRadius(size.height / 2))) }) {
                line(1.0, HarmonicColors.Rule)
                val part = if (macro.grams != null && goal != null && goal > 0) macro.grams / goal else 0.0
                line(part.coerceAtMost(1.0), macro.color)
                if (part > 1 && macro.name != "Protein") line(1.0, HarmonicColors.Amber, from = 1 / part)
            }
        }
        Text(numbered(had, " of $of g", ink), style = Small, textAlign = TextAlign.End, maxLines = 1, softWrap = false, modifier = Modifier.width(94.dp))
    }
}

/** A meal he ate: its calories over what they are from. Open, a table of its foods in their place. The one for lows is no meal, and has no bar. */
@Composable
private fun ColumnScope.Eaten(meal: DiaryMeal, rows: List<DiaryRow>, opens: (DiaryRow) -> Boolean, open: Boolean, onTap: () -> Unit, onFood: (DiaryRow) -> Unit) {
    val figures = meal.figures
    val macros = figures.macros()
    Row(
        Modifier
            .opens(open, onTap)
            .semantics { contentDescription = (listOf(meal.name, "${whole(figures.calories)} calories") + macros.map { "${whole(it.grams)} grams ${it.name.lowercase()}" }).joinToString() }
            .fillMaxWidth().heightIn(min = if (open) 48.dp else 62.dp).padding(start = 16.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Row {
                Text(meal.name, style = Name, modifier = Modifier.weight(1f).alignByBaseline())
                if (!open) {
                    Text(whole(figures.calories), style = Name, modifier = Modifier.alignByBaseline())
                    Text(" cal", style = Small, modifier = Modifier.alignByBaseline())
                }
            }
            if (!open && !meal.lows) Canvas(Modifier.padding(top = 7.dp).fillMaxWidth().height(8.dp)) {
                val split = figures.split()?.toList()
                parts(if (split != null) macros.mapIndexed { i, it -> Triple(split[i].toFloat(), it.color, null) } else listOf(Triple(1f, HarmonicColors.Handle, null)), size.width, size.height / 2) { _, _, _ -> }
            }
        }
        Turn(open)
    }
    if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp)) {
        MacroTotal(figures.columns)
        Spacer(Modifier.height(8.dp))
        for (row in rows) {
            HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
            Row(Modifier.clickable(opens(row), role = Role.Button) { onFood(row) }.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 6.dp)) {
                    Text(row.name, style = Name.copy(fontSize = 16.sp, lineHeight = 20.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(if (row.saved) row.foods.joinToString { it.name } else row.foods.single().amount, style = Small.copy(fontSize = 13.sp, lineHeight = 17.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                MacroFigures(row.figures.columns)
            }
        }
    }
}

/** As the table of a meal's foods has them. */
private val Figures.columns get() = listOf(calories, carbs, protein, fat).map { it?.roundToInt() }

/** How much he had of it, and its carbs where the entry says. */
internal val DiaryFood.had get() = figures.carbs?.let { "$amount · ${whole(it)} g carbs" } ?: amount

/** A food of a saved meal in its panel, with how much he had of it. A tap opens it. */
@Composable
internal fun FoodRow(name: String, under: String, figures: Figures, enabled: Boolean, onTap: () -> Unit) = Row(Modifier.clickable(enabled, role = Role.Button, onClick = onTap).fillMaxWidth().heightIn(min = 55.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) {
        Text(name, style = Name)
        Text(under, style = Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Text(whole(figures.calories), style = Name)
}

@Composable
private fun Turn(open: Boolean) = Icon(HarmonicIcons.Down, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(18.dp).rotate(if (open) 180f else 0f))

/** A tap opens it in place or closes it, and a screen reader says which it is. */
private fun Modifier.opens(open: Boolean, onTap: () -> Unit) = clickable(role = Role.Button, onClick = onTap).semantics {
    if (open) collapse { onTap(); true } else expand { onTap(); true }
}

private fun numbered(number: String, words: String, color: Color): AnnotatedString = buildAnnotatedString {
    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = color)) { append(number) }
    append(words)
}

private const val NONE = "–"
private fun whole(n: Int) = String.format(Locale.US, "%,d", n)
internal fun whole(n: Double?) = n?.let { whole(it.roundToInt()) } ?: NONE

private val Large = HarmonicType.Title.copy(fontSize = 44.sp, letterSpacing = (-0.02).em)
private val Name = HarmonicType.Body.copy(lineHeight = 22.sp)
private val Small = HarmonicType.Secondary.copy(fontSize = 14.sp, lineHeight = 18.sp)
/** What stands in the day's bar. */
private val InBar = HarmonicType.Label.copy(lineHeight = 16.sp, color = HarmonicColors.Canvas)
private val Amber = HarmonicType.Secondary.copy(color = HarmonicColors.Amber, lineHeight = 19.sp)
