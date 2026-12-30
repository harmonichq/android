package com.harmonichq.ui.food

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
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
            Column(Modifier.padding(horizontal = 20.dp)) {
                if (read.failure != null) NotReached(read, today, panels, again)
                TopCard(read.food, past = day < today, old = read.failure != null, panels.food.opened) { panels.food.opened = !panels.food.opened }
            }
            Spacer(Modifier.height(11.dp))
            HorizontalDivider(thickness = 1.dp, color = if (scroll.value > 0) HarmonicColors.Rule else HarmonicColors.Canvas)
            Column(Modifier.weight(1f).verticalScroll(scroll).padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
                if (read.food.meals.isNotEmpty()) HarmonicCard {
                    read.food.meals.forEachIndexed { i, meal ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 16.dp, end = 14.dp), thickness = 1.dp, color = HarmonicColors.Rule)
                        Eaten(meal, panels.foodChange.left(meal), opens = { panels.foodChange.opens(day, it) }, open = open == meal.name, onTap = { onOpen(meal.name.takeIf { open != it }) }) { panels.foodChange.open(day, meal, it) }
                    }
                }
            }
        } else if (read.failure == null || read.reading) {
            Working(Modifier.weight(1f))
        } else {
            Column(Modifier.weight(1f).fillMaxWidth().padding(bottom = 48.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(read.failure.words, style = Amber, modifier = Modifier.padding(bottom = 8.dp))
                TryAgain(enabled = true, again)
            }
        }
        Deleted(panels.foodChange, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = if (day == today) 0.dp else 14.dp))
        if (day == today) HarmonicButton("Meal", onClick = panels::openMealOnNow, icon = HarmonicIcons.Meal, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 14.dp).fillMaxWidth())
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

/** The figure over the day's bar; a tap opens what they are made of in the same card. With figures that are [old] the numbers are gray. */
@Composable
private fun TopCard(food: DayFood, past: Boolean, old: Boolean, open: Boolean, onTap: () -> Unit) {
    val lead = food.lead(past)
    val ink = if (old) HarmonicColors.Meta else HarmonicColors.Ink
    HarmonicCard {
        Column(Modifier.opens(open, onTap).fillMaxWidth().animateContentSize().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
            Row {
                Text(whole(lead.calories), style = Large.copy(color = if (lead.over && !old) HarmonicColors.Amber else ink), modifier = Modifier.alignByBaseline(), maxLines = 1)
                Text(
                    lead.words, style = HarmonicType.Body.copy(color = HarmonicColors.Meta), modifier = Modifier.padding(start = 10.dp).alignByBaseline(), maxLines = 1,
                    // "calories over the burn" after four digits is the one that does not fit.
                    autoSize = TextAutoSize.StepBased(minFontSize = 13.sp, maxFontSize = 17.sp, stepSize = 1.sp),
                )
            }
            DayBar(food, past)
            if (open) {
                Row(Modifier.padding(top = 7.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    for ((n, words) in listOf(food.eaten to "eaten", food.goal to "goal", food.burn?.calories to if (past) "burned" else "est. burn"))
                        Text(numbered(n?.let(::whole) ?: NONE, " $words", ink), style = Small)
                }
            }
            Row(Modifier.padding(top = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = if (open) Alignment.Bottom else Alignment.CenterVertically) {
                val figures = food.figures
                if (open) {
                    Dial("Protein", figures.protein, food.goals.protein, HarmonicColors.Protein, ink, over = false)
                    Dial("Carbs", figures.carbs, food.goals.carbs, HarmonicColors.Carbs, ink)
                    Dial("Fat", figures.fat, food.goals.fat, HarmonicColors.Fat, ink)
                } else for ((name, color) in listOf("Protein" to HarmonicColors.Protein, "Carbs" to HarmonicColors.Carbs, "Fat" to HarmonicColors.Fat)) {
                    Row(Modifier.clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically) { Dot(color); Text(name, style = Small) }
                }
                Turn(open)
            }
        }
    }
}

/** The day to its burn: what he ate, by what its calories are from, and past the goal in amber; what is left up to the goal's line; and the deficit, hatched. */
@Composable
private fun DayBar(food: DayFood, past: Boolean) = Canvas(Modifier.padding(top = 4.dp).fillMaxWidth().height(18.dp)) {
    val goal = food.goal.coerceAtLeast(0)
    val burn = food.burn?.calories ?: 0
    val end = maxOf(burn, goal, food.eaten, 1).toFloat()
    fun x(calories: Int) = size.width * calories / end
    val all = Path().apply { addRoundRect(RoundRect(size.toRect(), CornerRadius(size.height / 2))) }
    clipPath(all) {
        drawRect(HarmonicColors.Canvas)
        val leftOf = if (past && food.burn != null) 0 else goal
        drawRect(HarmonicColors.Rule, size = Size(x(leftOf), size.height))
        val from = if (past) food.eaten else goal
        if (burn > from && !(past && food.nothing)) clipRect(left = x(from)) { hatch() }
        val within = minOf(food.eaten, goal).toFloat()
        val split = food.figures.parts().map { (part, color) -> part * within to color }
        if (food.eaten > 0) parts(split + ((food.eaten - goal).coerceAtLeast(0).toFloat() to HarmonicColors.Amber), x(food.eaten), size.height / 2)
    }
    val line = 2.dp.toPx()
    drawRect(HarmonicColors.Ink, Offset((x(goal) - line / 2).coerceIn(0f, size.width - line), -3.dp.toPx()), Size(line, size.height + 6.dp.toPx()))
}

private fun DrawScope.hatch() {
    val step = 8.5.dp.toPx()
    var x = 0f
    while (x < size.width + size.height) {
        drawLine(HarmonicColors.Handle, Offset(x, 0f), Offset(x - size.height, size.height), strokeWidth = 1.5.dp.toPx())
        x += step
    }
}

/** What the calories are from, in parts of 1, each with its color; the plain one with no grams of any. */
private fun Figures.parts(): List<Pair<Float, Color>> =
    split()?.let { (p, c, f) -> listOf(p.toFloat() to HarmonicColors.Protein, c.toFloat() to HarmonicColors.Carbs, f.toFloat() to HarmonicColors.Fat) } ?: listOf(1f to HarmonicColors.Handle)

/** [all] beside each other over [width] with round ends, each as wide as its number, but never too thin to see. */
private fun DrawScope.parts(all: List<Pair<Float, Color>>, width: Float, round: Float) {
    val drawn = all.filter { it.first > 0 }
    val gap = 2.dp.toPx()
    val least = 3.dp.toPx()
    val share = (width - gap * (drawn.size - 1) - least * drawn.size).coerceAtLeast(0f) / drawn.sumOf { it.first.toDouble() }.toFloat()
    val ends = Path().apply { addRoundRect(RoundRect(Size(width, size.height).toRect(), CornerRadius(round))) }
    clipPath(ends) {
        var x = 0f
        for ((n, color) in drawn) {
            val wide = least + n * share
            drawRect(color, Offset(x, 0f), Size(wide, size.height))
            x += wide + gap
        }
    }
}

/** The grams he had of [goal], round a ring; what is past it is amber where that is [over]. */
@Composable
private fun Dial(name: String, grams: Double?, goal: Double?, color: Color, ink: Color, over: Boolean = true) {
    val had = grams?.let(::whole) ?: NONE
    val of = goal?.let(::whole) ?: NONE
    Column(Modifier.clearAndSetSemantics { contentDescription = "$name, $had of $of grams" }, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val wide = 6.dp.toPx()
                fun ring(part: Double, color: Color) = drawArc(
                    color, -90f, 360f * part.coerceAtMost(1.0).toFloat(), useCenter = false, Offset(wide / 2, wide / 2), Size(size.width - wide, size.height - wide), style = Stroke(wide, cap = StrokeCap.Round),
                )
                ring(1.0, color.copy(alpha = 0.2f))
                val part = if (grams != null && goal != null && goal > 0) grams / goal else 0.0
                if (part > 0) ring(part, color)
                if (part > 1 && over) ring(part - 1, HarmonicColors.Amber)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(had, style = HarmonicType.Body.copy(fontSize = 18.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = ink))
                Text("of $of", style = HarmonicType.Label.copy(lineHeight = 14.sp))
            }
        }
        Text("$name, g", style = Small, modifier = Modifier.padding(top = 4.dp))
    }
}

/** A meal he ate: its calories over what they are from. Open, its grams of each and its foods. The one for lows is no meal, and has its foods alone. */
@Composable
private fun ColumnScope.Eaten(meal: DiaryMeal, rows: List<DiaryRow>, opens: (DiaryRow) -> Boolean, open: Boolean, onTap: () -> Unit, onFood: (DiaryRow) -> Unit) {
    val figures = meal.figures
    val grams = listOf(Triple(figures.protein, "protein", HarmonicColors.Protein), Triple(figures.carbs, "carbs", HarmonicColors.Carbs), Triple(figures.fat, "fat", HarmonicColors.Fat))
    Row(
        Modifier
            .opens(open, onTap)
            .semantics { contentDescription = (listOf(meal.name, "${whole(figures.calories)} calories") + grams.map { (g, name) -> "${whole(g)} grams $name" }).joinToString() }
            .fillMaxWidth().heightIn(min = 62.dp).padding(start = 16.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Row {
                Text(meal.name, style = Name, modifier = Modifier.weight(1f).alignByBaseline())
                Text(whole(figures.calories), style = Name, modifier = Modifier.alignByBaseline())
                Text(" cal", style = Small, modifier = Modifier.alignByBaseline())
            }
            if (!meal.lows) Canvas(Modifier.padding(top = 7.dp).fillMaxWidth().height(8.dp)) { parts(figures.parts(), size.width, size.height / 2) }
        }
        Turn(open)
    }
    if (!open) return
    if (!meal.lows) Row(Modifier.padding(start = 16.dp, end = 14.dp, top = 2.dp, bottom = 8.dp).fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.SpaceBetween) {
        for ((g, name, color) in grams) Row(verticalAlignment = Alignment.CenterVertically) { Dot(color); Text(numbered(whole(g), " g $name", HarmonicColors.Ink), style = Small) }
    }
    Column(Modifier.padding(start = 32.dp, end = 44.dp, bottom = 6.dp)) {
        rows.forEachIndexed { i, row ->
            if (i > 0) HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
            FoodRow(row.name, if (row.saved) row.foods.joinToString { it.name } else row.foods.single().had, row.figures, enabled = opens(row)) { onFood(row) }
        }
    }
}

/** How much he had of it, and its carbs where the entry says. */
internal val DiaryFood.had get() = figures.carbs?.let { "$amount · ${whole(it)} g carbs" } ?: amount

/** A food with how much he had of it, or a meal he saved with its foods. A tap opens it. */
@Composable
internal fun FoodRow(name: String, under: String, figures: Figures, height: Dp = 50.dp, enabled: Boolean = true, onTap: () -> Unit) = Row(Modifier.clickable(enabled, role = Role.Button, onClick = onTap).fillMaxWidth().heightIn(min = height), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) {
        Text(name, style = Name)
        Text(under, style = Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Text(whole(figures.calories), style = Name)
}

@Composable
private fun Dot(color: Color) = Box(Modifier.padding(end = 7.dp).size(8.dp).clip(CircleShape).background(color))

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
private val Amber = HarmonicType.Secondary.copy(color = HarmonicColors.Amber, lineHeight = 19.sp)
