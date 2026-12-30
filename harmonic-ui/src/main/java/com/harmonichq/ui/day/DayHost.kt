package com.harmonichq.ui.day

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.ConfirmDialog
import com.harmonichq.ui.components.Failed
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicPanel
import com.harmonichq.ui.components.NOT_SAVED
import com.harmonichq.ui.components.noAutofill
import com.harmonichq.ui.now.AMOUNT
import com.harmonichq.ui.now.AmountField
import com.harmonichq.ui.now.banded
import com.harmonichq.ui.now.smooth
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType
import com.harmonichq.ui.theme.Inter
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.launch

/**
 * Day's date picker, its Lows and Rises panel and the panel for logged carbs. Put it last in the [Box]
 * that fills the screen, so they cover the tab bar.
 */
@Composable
fun BoxScope.DayHost(screen: DayScreen, link: DayLink) {
    val state = link.state
    DayPicker(screen.picking, screen.shown, state.today, link, onClose = { screen.picking = false }) { screen.picked = it }
    val scope = rememberCoroutineScope()
    val asking = screen.asking
    // The panel keeps what it showed while it slides away.
    val last = remember { arrayOfNulls<Asking>(1) }
    if (asking != null) last[0] = asking
    HarmonicPanel(visible = asking != null, title = null, onClose = { screen.asking = null }) {
        last[0]?.let { Question(it, link.state.targetRange, onAnswer = { a -> scope.launch { answer(screen, link, it, a) } }) }
    }
    val changing = screen.changing
    val lastChanging = remember { arrayOfNulls<Changing>(1) }
    if (changing != null) lastChanging[0] = changing
    HarmonicPanel(
        visible = changing != null, title = "Carbs", note = lastChanging[0]?.let { c -> listOfNotNull(DayText.dateTime(c.entry.t), c.was.takeIf { it.isNotEmpty() }?.let { "$it g" }).joinToString(" · ") },
        onClose = { screen.changing = null },
    ) {
        lastChanging[0]?.let { LoggedCarbs(it, link, onDone = { if (screen.changing === it) screen.changing = null }) }
    }
}

/** Carbs logged on the phone: the grams beside Change, as Log carbs has them, and Remove beneath, which asks first. */
@Composable
private fun ColumnScope.LoggedCarbs(changing: Changing, link: DayLink, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    LaunchedEffect(changing) { runCatching { focus.requestFocus() } }
    fun write(failed: String, write: suspend () -> Boolean) {
        changing.writing = true
        changing.failed = null
        scope.launch {
            if (write()) onDone() else changing.failed = failed
            changing.writing = false
        }
    }
    val grams = changing.grams.toIntOrNull() ?: 0
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AmountField("Carbs", changing.grams, { changing.grams = it }, "g", HarmonicColors.Meal, Modifier.weight(AMOUNT).focusRequester(focus))
        HarmonicButton(
            "Change", onClick = { write("Couldn't change") { link.changeCarbs(changing.entry, grams) } }, kind = ButtonKind.Meal,
            enabled = grams > 0 && changing.grams != changing.was && !changing.writing, modifier = Modifier.weight(1f - AMOUNT),
        )
    }
    // Its line is kept while it is empty, so that nothing moves under the finger.
    Failed(changing.failed.orEmpty())
    TextButton(onClick = { changing.confirming = true }, enabled = !changing.writing, modifier = Modifier.padding(top = 8.dp).fillMaxWidth().height(48.dp)) {
        Text("Remove", style = HarmonicType.Body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = HarmonicColors.GlucoseLow))
    }
    if (changing.confirming) ConfirmDialog(
        if (changing.was.isEmpty()) "Remove carbs" else "Remove ${changing.was} g carbs", confirm = "Remove",
        onConfirm = { changing.confirming = false; write("Couldn't remove") { link.removeCarbs(changing.entry) } },
        onDismiss = { changing.confirming = false },
    )
}

/** The question stays, with what he typed, until its answer is saved. */
private suspend fun answer(screen: DayScreen, link: DayLink, asking: Asking, answer: PromptAnswer) {
    if (asking.writing) return
    asking.writing = true
    asking.failed = null
    val saved = link.answer(asking.prompt, answer)
    asking.writing = false
    if (!saved) {
        asking.failed = NOT_SAVED
    } else if (asking.index + 1 >= asking.prompts.size) {
        if (screen.asking === asking) screen.asking = null
    } else {
        asking.index += 1
        asking.yes = false
        asking.grams = ""
    }
}

// --- The date picker ----------------------------------------------------------------------

private const val CELL = 48
private const val LINE = 76
/** A week's row: its dates and line, with room for the picked day's highlight 4 dp above and below. */
private const val WEEK = 4 + 20 + LINE + 4
/** The same of [DotPicker], and how many of its rows are in view. */
private const val DOTS = 48
private const val DOT_ROWS = 6
/** The weeks of a picker of every day: ten years, asked for a year at a time. */
private const val EVERY = 520
private const val YEAR = 52

/**
 * The weeks (`mockups/now/d7-views.png`, A): Monday to Sunday, the newest week at the bottom and
 * older ones above, one glucose line running on from day to day, dates the only numbers. A tap
 * on a day with readings opens it; the dim screen behind, Back or the title closes it.
 */
@Composable
internal fun BoxScope.DayPicker(open: Boolean, shown: LocalDate?, today: LocalDate, link: DayLink, onClose: () -> Unit, onPick: (LocalDate) -> Unit) {
    LaunchedEffect(open) {
        if (!open) return@LaunchedEffect
        val to = YearMonth.from(today)
        var m = YearMonth.from(shown ?: today)
        while (m <= to) {
            link.month(m)
            m = m.plusMonths(1)
        }
    }
    Dropped(open, onClose) { Weeks(link.state, shown, today, onMonth = link::month, onPick = { onPick(it); onClose() }) }
}

/** A day's dot in [DotPicker], and what a screen reader [says] for it. */
internal class DayDot(val says: String, val color: Color)

/**
 * Every day of ten years up to [today] (`mockups/now/fd26-calendar.png`), in the weeks of [DayPicker], each with its [dot]. Any opens with a tap, with or
 * without one. [onDays] is asked for the days from one to another as they come into view, a year of them at a time and once each time it opens.
 */
@Composable
internal fun BoxScope.DotPicker(
    open: Boolean, shown: LocalDate, today: LocalDate, dot: (LocalDate) -> DayDot?, onDays: (LocalDate, LocalDate) -> Unit, onClose: () -> Unit, onPick: (LocalDate) -> Unit,
) = Dropped(open, onClose) {
    val weeks = remember(today) { newestFirst(today).take(EVERY).toList() }
    val list = weeksAt(weeks, shown)
    val oldest by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index } }
    val newest by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.firstOrNull()?.index } }
    val asked = remember { mutableSetOf<Int>() }
    LaunchedEffect(oldest, newest) {
        for (year in (newest ?: return@LaunchedEffect) / YEAR..(oldest ?: return@LaunchedEffect) / YEAR) if (asked.add(year))
            onDays(weeks[minOf((year + 1) * YEAR, EVERY) - 1], minOf(today, weeks[year * YEAR].plusDays(6)))
    }
    WeekList(weeks, list, DOT_ROWS, DOTS) { monday ->
        Week(monday, shown, DOTS, opens = { it <= today }, onPick = { onPick(it); onClose() }, dot)
    }
}

@Composable
private fun BoxScope.Dropped(open: Boolean, onClose: () -> Unit, weeks: @Composable () -> Unit) {
    BackHandler(enabled = open, onBack = onClose)
    Box(Modifier.fillMaxSize().statusBarsPadding().padding(top = 56.dp)) {
        AnimatedVisibility(open, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(HarmonicColors.Scrim)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
            )
        }
        AnimatedVisibility(open, enter = expandVertically(expandFrom = Alignment.Top), exit = shrinkVertically(shrinkTowards = Alignment.Top)) { weeks() }
    }
}

/** The Mondays from the week of [today] back. */
private fun newestFirst(today: LocalDate) = generateSequence(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))) { it.minusWeeks(1) }

/** Opens on the week of [shown]. */
@Composable
private fun weeksAt(weeks: List<LocalDate>, shown: LocalDate?) =
    rememberLazyListState(remember { weeks.indexOfFirst { shown != null && !shown.isBefore(it) && shown.isBefore(it.plusWeeks(1)) }.coerceAtLeast(0) })

@Composable
private fun Weeks(state: DayState, shown: LocalDate?, today: LocalDate, onMonth: (YearMonth) -> Unit, onPick: (LocalDate) -> Unit) {
    val served = remember(state.navigator) { state.navigator.values.flatMap { it.days }.associateBy { it.iso } }
    val weeks = remember(served, today) {
        newestFirst(today).takeWhile { monday -> (0L..6L).all { monday.plusDays(it).let { d -> d > today || d in served } } }.toList()
    }
    val list = weeksAt(weeks, shown)
    // Near the oldest week, read the month before it.
    val oldest by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index } }
    LaunchedEffect(oldest, weeks.size) {
        val at = oldest ?: return@LaunchedEffect
        if (at >= weeks.size - 2) {
            val before = YearMonth.from((weeks.lastOrNull() ?: today).minusDays(1))
            if (state.first == null || before >= state.first) onMonth(before)
        }
    }
    WeekList(weeks, list, 4, WEEK) { monday -> GlucoseWeek(monday, served, shown, state.targetRange, onPick) }
}

/** [weeks] under the names of the days, [rows] of them in view, each a [row] of [height]. */
@Composable
private fun WeekList(weeks: List<LocalDate>, list: LazyListState, rows: Int, height: Int, row: @Composable (LocalDate) -> Unit) {
    val shape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(30.dp, shape)
            .background(HarmonicColors.Surface, shape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .padding(start = 12.dp, end = 12.dp, bottom = 14.dp),
    ) {
        Row(Modifier.padding(top = 12.dp, bottom = 10.dp)) {
            for (d in listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")) {
                Text(d, style = HarmonicType.Label, textAlign = TextAlign.Center, modifier = Modifier.width(CELL.dp))
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(HarmonicColors.Rule))
        LazyColumn(
            Modifier.padding(top = 6.dp).height((rows * height + (rows - 1) * 8 + 4).dp),
            state = list,
            reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(weeks, key = { it.toString() }) { monday -> row(monday) }
        }
    }
}

/** The dates of a week over [height], the picked day's marked, each day with its [dot]. */
@Composable
private fun Week(monday: LocalDate, shown: LocalDate?, height: Int, opens: (LocalDate) -> Boolean, onPick: (LocalDate) -> Unit, dot: (LocalDate) -> DayDot? = { null }) = Row {
    for (d in (0L..6L).map { monday.plusDays(it) }) {
        val on = d == shown
        val mark = dot(d)
        Column(
            Modifier
                .width(CELL.dp)
                .height(height.dp)
                .background(if (on) DayColors.Picked else Color.Transparent, RoundedCornerShape(12.dp))
                .then(if (opens(d)) Modifier.clickable(role = Role.Button, onClickLabel = "Open") { onPick(d) } else Modifier)
                .semantics { contentDescription = DayText.date(d); selected = on; if (mark != null) stateDescription = mark.says },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                DayText.pickerDate(d),
                style = HarmonicType.Body.copy(
                    fontSize = 13.sp,
                    color = if (on) HarmonicColors.Ink else HarmonicColors.Meta,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                ),
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(20.dp).wrapContentHeight(Alignment.CenterVertically),
            )
            if (mark != null) Box(Modifier.padding(top = 5.dp).size(6.dp).background(mark.color, CircleShape))
        }
    }
}

@Composable
private fun GlucoseWeek(monday: LocalDate, served: Map<LocalDate, NavigatorDay>, shown: LocalDate?, range: TargetRange, onPick: (LocalDate) -> Unit) {
    val days = (0L..6L).map { monday.plusDays(it) }
    Box {
        Week(monday, shown, WEEK, opens = { served[it]?.hasData == true }, onPick)
        Canvas(Modifier.padding(top = 24.dp).width((7 * CELL).dp).height(LINE.dp)) {
            val h = size.height
            fun y(g: Double) = (2 * density + (290 - g.coerceIn(45.0, 290.0)) / 245 * (h - 4 * density)).toFloat()
            drawRect(HarmonicColors.InRangeLine.copy(alpha = 0.1f), Offset(0f, y(range.high.toDouble())), androidx.compose.ui.geometry.Size(size.width, y(range.low.toDouble()) - y(range.high.toDouble())))
            val cell = CELL * density
            val path = Path()
            var joined = false
            days.forEachIndexed { i, d ->
                val day = served[d]?.takeIf { it.hasData && it.curve.isNotEmpty() }
                if (day == null) {
                    joined = false
                    return@forEachIndexed
                }
                for (p in day.curve) {
                    val o = Offset(((i + p.x) * cell).toFloat(), y(p.bg))
                    if (joined) path.lineTo(o.x, o.y) else path.moveTo(o.x, o.y)
                    joined = true
                }
            }
            zoned(path, ::y, range, 1.8f * density)
        }
    }
}

/** Strokes [path] orange over 250, yellow over the range, green in it and red under it. */
private fun DrawScope.zoned(path: Path, y: (Double) -> Float, range: TargetRange, width: Float) {
    val stroke = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
    clipRect(top = -width, bottom = y(250.0)) { drawPath(path, HarmonicColors.GlucoseVeryHigh, style = stroke) }
    clipRect(top = y(250.0), bottom = y(range.high.toDouble())) { drawPath(path, HarmonicColors.GlucoseHigh, style = stroke) }
    clipRect(top = y(range.high.toDouble()), bottom = y(range.low.toDouble())) { drawPath(path, HarmonicColors.InRangeLine, style = stroke) }
    clipRect(top = y(range.low.toDouble()), bottom = size.height + width) { drawPath(path, HarmonicColors.GlucoseLow, style = stroke) }
}

// --- The Lows and Rises panel ------------------------------------------------------------------

/**
 * One question at a time (`mockups/now/d3-lows.png`): its date and time, its reading, a small
 * chart around it, and Carbs with Yes, No and, for a low, False low. Not sure sits beneath; Yes
 * puts the grams and Next in its place.
 */
@Composable
private fun ColumnScope.Question(asking: Asking, range: TargetRange, onAnswer: (PromptAnswer) -> Unit) {
    val p = asking.prompt
    val low = p.detector == Prompt.LOW
    Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (low) "Lows" else "Rises", style = HarmonicType.PanelTitle, modifier = Modifier.weight(1f))
        Text("${asking.index + 1} of ${asking.prompts.size}", style = HarmonicType.Secondary)
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Bottom) {
        Text(DayText.dateTime(p.keyT), style = HarmonicType.Secondary, modifier = Modifier.weight(1f).padding(bottom = 4.dp))
        Text(DayText.whole(p.keyBg), style = HarmonicType.Title.copy(fontSize = 28.sp, color = levelColor(p.keyBg, range)))
    }
    PromptChart(p, range, Modifier.padding(top = 12.dp).fillMaxWidth().height(118.dp))
    Text("Carbs", style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(top = 14.dp, bottom = 10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Choice("Yes", asking.yes, Modifier.weight(1f)) { asking.yes = true }
        Choice("No", false, Modifier.weight(1f)) { onAnswer(PromptAnswer.No) }
        if (low) Choice("False low", false, Modifier.weight(1f)) { onAnswer(PromptAnswer.FalseLow) }
    }
    if (asking.yes) {
        val grams = asking.grams.toIntOrNull() ?: 0
        Row(Modifier.padding(top = 12.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Grams(asking.grams, { asking.grams = it }, Modifier.weight(1f))
            HarmonicButton(
                "Next", onClick = { onAnswer(PromptAnswer.Carbs(grams)) }, enabled = grams > 0,
                modifier = Modifier.weight(1f).fillMaxHeight(), kind = ButtonKind.Primary,
            )
        }
    }
    // Its line is kept while it is empty, so that nothing moves under the finger.
    Failed(asking.failed.orEmpty())
    if (!asking.yes) {
        TextButton(onClick = { onAnswer(PromptAnswer.NotSure) }, modifier = Modifier.padding(top = 8.dp).fillMaxWidth().height(48.dp)) {
            Text("Not sure", style = HarmonicType.Body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = HarmonicColors.Primary))
        }
    }
}

/** A reading's colour: red under the range, yellow over it, plain in it. */
private fun levelColor(bg: Double, range: TargetRange) = when {
    bg < range.low -> HarmonicColors.GlucoseLow
    bg > range.high -> HarmonicColors.GlucoseHigh
    else -> HarmonicColors.Ink
}

/** One answer: dark, or blue once chosen. */
@Composable
private fun Choice(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.height(52.dp).semantics { selected = on },
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (on) HarmonicColors.Primary else HarmonicColors.Rule,
            contentColor = if (on) HarmonicColors.OnPrimary else HarmonicColors.Ink,
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp),
    ) {
        Text(text, style = HarmonicType.Button.copy(fontSize = 16.sp), maxLines = 1)
    }
}

/** The grams he ate, ringed in teal while he types. */
@Composable
private fun Grams(value: String, onValue: (String) -> Unit, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    BasicTextField(
        value = value,
        onValueChange = { t -> onValue(t.filter(Char::isDigit).take(3)) },
        modifier = modifier.focusRequester(focus).noAutofill().semantics { contentDescription = "Carbs, grams" },
        textStyle = HarmonicType.Title.copy(fontSize = 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.6).sp),
        cursorBrush = SolidColor(HarmonicColors.Meal),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        decorationBox = { field ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(HarmonicColors.Rail, RoundedCornerShape(16.dp))
                    .border(2.dp, HarmonicColors.Meal, RoundedCornerShape(16.dp))
                    .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 12.dp)
                    .height(40.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Box(Modifier.width(IntrinsicSize.Max)) { field() }
                Text("g", style = HarmonicType.Secondary.copy(fontSize = 18.sp), modifier = Modifier.padding(start = 6.dp, bottom = 4.dp))
            }
        },
    )
}

/**
 * The readings around the question, as the engine serves them: the range's edge it is read
 * against (a low's 70, a rise's 180) dotted, and the reading ringed. Three times beneath: the
 * first, the reading's and the last.
 */
@Composable
private fun PromptChart(p: Prompt, range: TargetRange, modifier: Modifier) {
    val text = rememberTextMeasurer()
    val label = TextStyle(fontFamily = Inter, fontSize = 12.sp, color = HarmonicColors.Meta, fontFeatureSettings = "tnum")
    val edge = if (p.detector == Prompt.LOW) range.low else range.high
    Canvas(modifier) {
        val dp = density
        if (p.cgm.isEmpty()) return@Canvas
        val first = p.cgm.first().t
        val last = p.cgm.last().t
        val span = ChronoUnit.SECONDS.between(first, last).coerceAtLeast(1).toFloat()
        val right = size.width - 34 * dp
        val y1 = size.height - 24 * dp
        val lo = minOf(p.cgm.minOf { it.bg }, edge.toDouble()) - 12
        val hi = maxOf(p.cgm.maxOf { it.bg }, edge.toDouble()) + 10
        fun x(t: java.time.LocalDateTime) = 2 * dp + (right - 2 * dp) * ChronoUnit.SECONDS.between(first, t) / span
        fun y(g: Double) = (y1 - (g - lo) / (hi - lo) * (y1 - 6 * dp)).toFloat()

        drawLine(
            DayColors.Target, Offset(0f, y(edge.toDouble())), Offset(size.width - 28 * dp, y(edge.toDouble())), strokeWidth = 1.5f * dp,
            cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.01f, 6 * dp)),
        )
        val m = text.measure(edge.toString(), label)
        drawText(m, topLeft = Offset(size.width - m.size.width, y(edge.toDouble()) + 4 * dp - m.firstBaseline))
        val path = smooth(p.cgm.map { Offset(x(it.t), y(it.bg)) })
        banded(path, y(range.high.toDouble()), y(range.low.toDouble()), 3 * dp)
        val key = Offset(x(p.keyT), y(p.keyBg))
        drawCircle(HarmonicColors.Surface, 5.5f * dp, key)
        drawCircle(levelColor(p.keyBg, range).takeIf { it != HarmonicColors.Ink } ?: HarmonicColors.InRangeLine, 5.5f * dp, key, style = Stroke(3 * dp))

        for ((t, at) in listOf(first to 0, p.keyT to 1, last to 2)) {
            val w = text.measure(DayText.time(t), label)
            val left = when (at) {
                0 -> 0f
                1 -> x(t) - w.size.width / 2f
                else -> right - w.size.width
            }
            drawText(w, topLeft = Offset(left, size.height - 4 * dp - w.firstBaseline))
        }
    }
}
