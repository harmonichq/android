package com.harmonichq.ui.day

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.components.TopBar
import com.harmonichq.ui.components.Working
import com.harmonichq.ui.components.UpdatingMark
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType
import java.time.LocalDate
import java.time.LocalDateTime
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.launch

/**
 * What Day holds on screen besides the engine's answers: the day he picked, whether the date
 * picker is open, and the Lows or Rises he is answering. One per shell, so the picker and the
 * panel can cover the tab bar.
 */
@Stable
class DayScreen {
    /** The day he picked; null opens the latest day with readings. */
    var picked by mutableStateOf<LocalDate?>(null)
    /** The day on screen: the one he picked once it is answered, until then the one before. */
    var shown by mutableStateOf<LocalDate?>(null)
        internal set
    var picking by mutableStateOf(false)
    internal var asking by mutableStateOf<Asking?>(null)
    /** The logged carbs he is changing or removing. */
    internal var changing by mutableStateOf<Changing?>(null)
    /** The day a swipe stepped to: named, with [Working] for its body, while its answer is worked out. */
    internal var stepped by mutableStateOf<LocalDate?>(null)
    /** The event that Insights opened its day on. */
    internal var mark: EventMark? = null
        private set

    /** Opens the Lows ("low") or Rises ("missed-meal") panel on the first unanswered one. */
    internal fun ask(detector: String, prompts: List<Prompt>) {
        val open = prompts.open(detector)
        if (open.isNotEmpty()) asking = Asking(detector, open)
    }

    companion object {
        /** On the day of [mark], named from the start. */
        fun on(mark: EventMark) = DayScreen().also {
            it.mark = mark
            it.picked = mark.t.toLocalDate()
            it.stepped = it.picked
            it.shown = it.picked
        }

        /** Keeps the event, and opens on its day again. */
        val Saver = listSaver<DayScreen, String>(
            save = { screen -> screen.mark?.let { listOf("${it.t}", "${it.told}") + it.causes }.orEmpty() },
            restore = { if (it.isEmpty()) DayScreen() else on(EventMark(LocalDateTime.parse(it[0]), LocalDateTime.parse(it[1]), it.drop(2))) },
        )
    }
}

/**
 * The questions of one kind as they stood when the panel opened, so "1 of 2" counts through the
 * same list while his answers take each one away.
 */
@Stable
internal class Asking(val detector: String, val prompts: List<Prompt>) {
    var index by mutableIntStateOf(0)
    var yes by mutableStateOf(false)
    var grams by mutableStateOf("")
    var writing by mutableStateOf(false)
    /** What could not be done, or null. */
    var failed by mutableStateOf<String?>(null)
    val prompt: Prompt get() = prompts[index]
}

/** The panel for one logged carb [entry]: the grams he types, whether Remove is being confirmed, and what became of it. */
@Stable
internal class Changing(val entry: CarbEntry) {
    val was = entry.grams?.let(DayText::whole).orEmpty()
    var grams by mutableStateOf(was)
    var confirming by mutableStateOf(false)
    var writing by mutableStateOf(false)
    /** What could not be done, or null. */
    var failed by mutableStateOf<String?>(null)
}

/**
 * Day: one day's glucose, insulin and carbs, and the Lows and Rises still to answer
 * (`mockups/now/d1-day.png`, right). The title opens the date picker; the chart's corner button
 * opens it full screen with [onChart]. It keeps the day it shows on screen while the next one is
 * answered. Before any answer it shows [Working] while the engine works, and is the bare tab
 * otherwise; over older answers the title bar shows [UpdatingMark] ([DayLink.updating]). A
 * horizontal swipe on the body steps to the previous or next day with data ([DaySwipe]).
 *
 * Opened from Insights it has [onBack] in place of the gear, no questions, and the event it was opened on marked.
 */
@Composable
fun DayPage(link: DayLink, screen: DayScreen, onSettings: () -> Unit, onChart: () -> Unit, onBack: (() -> Unit)? = null) {
    val state = link.state
    val wanted = screen.picked ?: state.latest
    LaunchedEffect(wanted) { wanted?.let(link::open) }
    val onScreen = wanted?.takeIf { it in state.days } ?: screen.shown?.takeIf { it in state.days }
    SideEffect { screen.shown = onScreen }
    // A swiped-to day is named at once, its body [Working] until answered.
    val date = screen.stepped?.takeIf { it == wanted } ?: onScreen
    val day = date?.let(state.days::get)
    if (date == null) {
        Column(Modifier.fillMaxSize()) {
            TopBar("Day", onSettings)
            if (link.updating) Working()
        }
        return
    }
    val days = remember(state.navigator, state.latest) { state.withData() }
    val previous = days.lastOrNull { it < date }
    val next = days.firstOrNull { it > date }
    LaunchedEffect(date, state.navigator.keys) {
        // The step crosses months through the navigator: read the month that holds the next day.
        val month = YearMonth.from(date)
        val first = state.first
        val last = state.latest?.let(YearMonth::from)
        when {
            month !in state.navigator -> link.month(month)
            previous == null && first != null && month > first && month.minusMonths(1) !in state.navigator -> link.month(month.minusMonths(1))
            next == null && last != null && month < last && month.plusMonths(1) !in state.navigator -> link.month(month.plusMonths(1))
        }
    }
    Column(Modifier.fillMaxSize()) {
        DateBar(date, open = screen.picking, onDate = { screen.picking = !screen.picking }, onSettings = onSettings, updating = link.updating, onBack = onBack)
        DaySwipe(
            previous, next,
            onStep = { screen.stepped = it; screen.picked = it },
            modifier = Modifier.weight(1f),
        ) { shown, modifier ->
            DayBody(if (shown == 0) day else state.days[if (shown < 0) previous else next], state, screen, onChart, questions = onBack == null, modifier)
        }
    }
}

/** Day's body for [day]: the chart, the questions, the Insulin card and the day's list; [Working] while it is null, still being worked out. */
@Composable
private fun DayBody(day: DayAnswer?, state: DayState, screen: DayScreen, onChart: () -> Unit, questions: Boolean, modifier: Modifier) {
    if (day == null) {
        Working(modifier)
        return
    }
    val mark = screen.mark?.takeIf { it.t.toLocalDate() == day.date }
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Box(Modifier.padding(top = 4.dp)) {
            DayChart(day, state.targetRange, Modifier.fillMaxWidth().height(278.dp), mark)
            IconButton(onClick = onChart, modifier = Modifier.align(Alignment.TopEnd).offset(x = 14.dp, y = (-16).dp).size(48.dp)) {
                Icon(DayIcons.Grow, contentDescription = "Open the chart", tint = HarmonicColors.Meta, modifier = Modifier.size(18.dp))
            }
        }
        if (questions) Questions(state.prompts, onOpen = { screen.ask(it, state.prompts) })
        day.timeline.insulinTotals?.let { InsulinCard(it) }
        Spacer(Modifier.height(8.dp))
        val events = remember(day) { day.events() }
        val marked = mark?.row(events)
        events.forEach { EventRow(it, marked = it === marked, onCarbs = { entry -> screen.changing = Changing(entry) }) }
        Spacer(Modifier.height(16.dp))
    }
}

/** The days with data the navigator has served, up to the latest with readings. */
private fun DayState.withData(): List<LocalDate> =
    navigator.values.flatMap { it.days }.filter { it.hasData && (latest == null || it.iso <= latest) }.map { it.iso }.distinct().sorted()

/** The swipe's test tag: Day's body under the title. */
internal const val DAY_BODY = "Day body"

/**
 * Day's body, following a horizontal swipe to [previous] (finger moving right) or [next] (left),
 * the day it would step to drawn beside it ([content]'s first argument: -1, 0 for this day, 1).
 * A press becomes a swipe once it has moved 10 dp and more across than down; one that moves down
 * first, or starts at a screen edge, is never one. The body follows the finger one to one, and
 * against resistance where no day with data lies that way. A release past half the width, or a
 * flick faster than 500 dp/s, steps; anything else, a cancel included, eases back.
 */
@Composable
private fun DaySwipe(
    previous: LocalDate?,
    next: LocalDate?,
    onStep: (LocalDate) -> Unit,
    modifier: Modifier,
    content: @Composable (Int, Modifier) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    var width by remember { mutableIntStateOf(0) }
    val swipe = rememberUpdatedState(previous to next)
    val step = rememberUpdatedState(onStep)
    Box(
        modifier
            .fillMaxWidth()
            .clipToBounds()
            .onSizeChanged { width = it.width }
            .testTag(DAY_BODY)
            .pointerInput(Unit) {
                val slop = 10.dp.toPx()
                val edge = 24.dp.toPx()
                val flick = 500.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (down.position.x < edge || down.position.x > size.width - edge) return@awaitEachGesture
                    val (prev, nxt) = swipe.value
                    val velocity = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                    var dx = 0f
                    var dy = 0f
                    var swiping = false
                    var done = false
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                done = true
                                if (!swiping) return@awaitEachGesture
                                val target = if (dx > 0) prev else nxt
                                val v = velocity.calculateVelocity().x
                                val fast = abs(v) > flick && sign(v) == sign(dx) && abs(dx) >= slop
                                if (target != null && (abs(dx) >= size.width / 2f || fast)) {
                                    scope.launch {
                                        offset.animateTo(sign(dx) * size.width)
                                        step.value(target)
                                        offset.snapTo(0f)
                                    }
                                } else {
                                    scope.launch { offset.animateTo(0f) }
                                }
                                return@awaitEachGesture
                            }
                            if (!swiping && change.isConsumed) return@awaitEachGesture
                            val d = change.positionChange()
                            velocity.addPosition(change.uptimeMillis, change.position)
                            dx += d.x
                            dy += d.y
                            if (!swiping) {
                                if (abs(dx) < slop && abs(dy) < slop) continue
                                if (abs(dy) >= abs(dx)) return@awaitEachGesture
                                swiping = true
                            }
                            change.consume()
                            val target = if (dx > 0) prev else nxt
                            scope.launch { offset.snapTo(if (target != null) dx else dx * 0.3f) }
                        }
                    } finally {
                        if (!done) scope.launch { offset.animateTo(0f) }
                    }
                }
            },
    ) {
        // Only the side showing is read here; the offset is read as the days are placed, so a
        // movement builds neither day again.
        val side by remember { derivedStateOf { sign(offset.value) } }
        if (side > 0 && previous != null) content(-1, Modifier.offset { IntOffset((offset.value - width).roundToInt(), 0) })
        if (side < 0 && next != null) content(1, Modifier.offset { IntOffset((offset.value + width).roundToInt(), 0) })
        content(0, Modifier.offset { IntOffset(offset.value.roundToInt(), 0) })
    }
}

/** The date as Day's title, with its chevron; Settings' gear on the right, or [trailing] in its place, or [onBack] on the left. */
@Composable
internal fun DateBar(
    date: LocalDate,
    open: Boolean?,
    onDate: () -> Unit = {},
    onSettings: () -> Unit = {},
    trailing: (@Composable () -> Unit)? = null,
    updating: Boolean = false,
    onBack: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(56.dp)
            .padding(start = if (onBack != null) 4.dp else 20.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.padding(end = 4.dp).size(48.dp)) {
            Icon(HarmonicIcons.Back, contentDescription = "Back", tint = HarmonicColors.Ink)
        }
        val title = DayText.date(date)
        Row(
            Modifier
                .weight(1f)
                .height(48.dp)
                .then(if (open != null) Modifier.clickable(role = Role.Button, onClickLabel = if (open) "Close the dates" else "Pick a date", onClick = onDate) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(title, style = HarmonicType.Title)
            if (open != null) Icon(if (open) DayIcons.Up else DayIcons.Down, contentDescription = null, tint = HarmonicColors.Primary, modifier = Modifier.size(20.dp))
        }
        if (trailing != null) {
            trailing()
        } else {
            if (updating) UpdatingMark()
            if (onBack == null) IconButton(onClick = onSettings, modifier = Modifier.size(48.dp)) {
                Icon(HarmonicIcons.Settings, contentDescription = "Settings", tint = HarmonicColors.Meta)
            }
        }
    }
}

/** Lows and Rises still to answer, each a row with its count; none when every one is answered. */
@Composable
private fun Questions(prompts: List<Prompt>, onOpen: (String) -> Unit) {
    val rows = listOf(Prompt.LOW to "Lows", Prompt.RISE to "Rises").map { (d, name) -> Triple(d, name, prompts.open(d).size) }.filter { it.third > 0 }
    if (rows.isEmpty()) return
    HarmonicCard(Modifier.padding(top = 10.dp)) {
        rows.forEachIndexed { i, (detector, name, count) ->
            if (i > 0) HorizontalDivider(Modifier.padding(start = 16.dp, end = 14.dp), thickness = 1.dp, color = HarmonicColors.Rule)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { onOpen(detector) }
                    .height(52.dp)
                    .padding(start = 16.dp, end = 14.dp)
                    .semantics(mergeDescendants = true) { contentDescription = "$name, $count" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Triangle(down = detector == Prompt.LOW)
                Text(name, style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium), modifier = Modifier.padding(start = 10.dp).weight(1f))
                Text(count.toString(), style = HarmonicType.Body.copy(color = HarmonicColors.Meta))
                Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.padding(start = 8.dp).size(18.dp))
            }
        }
    }
}

/** ▼ red for Lows, ▲ yellow for Rises. */
@Composable
private fun Triangle(down: Boolean) {
    Canvas(Modifier.size(width = 12.dp, height = 11.dp)) {
        val p = Path().apply {
            if (down) {
                moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width / 2, size.height)
            } else {
                moveTo(0f, size.height); lineTo(size.width, size.height); lineTo(size.width / 2, 0f)
            }
            close()
        }
        drawPath(p, if (down) HarmonicColors.GlucoseLow else HarmonicColors.GlucoseHigh)
    }
}

/**
 * The day's insulin: the total, a bar of its parts, and each part's units ([InsulinParts]). Suggested
 * only on a day with one. When Control-IQ held back more than it gave, its part is a negative number and
 * has no piece in the bar, and Basal's piece is shorter by it: the bar is the insulin delivered. "Set basal" says its number is not what was delivered. Where the
 * profile's rate is not known, Basal and Control-IQ print "–" and share one plain piece.
 */
@Composable
private fun InsulinCard(t: InsulinTotals) {
    val units = remember(t) { t.parts() }
    val parts = listOfNotNull(
        Part("Set basal", units.basal, DayColors.BasalLow, drawn = units.basalDrawn),
        Part("Meal", units.meal, HarmonicColors.Meal),
        Part("Correction", units.correction, DayColors.Correction),
        Part("Suggested", units.suggested, HarmonicColors.Primary).takeIf { units.suggested > 0 },
        Part("Control-IQ", units.controlIq, null),
    )
    HarmonicCard(Modifier.padding(top = 12.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Text("Insulin", style = HarmonicType.Secondary, modifier = Modifier.weight(1f).padding(bottom = 3.dp))
                Text(units(DayText.hundredths(units.total), 22), style = HarmonicType.Body.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold))
            }
            Row(Modifier.padding(top = 10.dp, bottom = 12.dp).fillMaxWidth().height(12.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (units.undivided > 0) Box(Modifier.weight(units.undivided.toFloat()).height(12.dp).clip(RoundedCornerShape(3.dp)).background(HarmonicColors.Rule))
                parts.filter { it.drawn > 0 }.forEach { p ->
                    Box(Modifier.weight(p.drawn.toFloat()).height(12.dp).clip(RoundedCornerShape(3.dp)).then(if (p.color != null) Modifier.background(p.color) else Modifier)) {
                        if (p.color == null) Hatch()
                    }
                }
            }
            if (parts.size <= 4) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { parts.forEach { PartKey(it) } }
            } else {
                // Five parts do not fit one row at 360 dp: rows of three, in columns.
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    parts.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { PartKey(it, Modifier.weight(1f)) }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PartKey(p: Part, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).then(if (p.color != null) Modifier.background(p.color) else Modifier)) {
                if (p.color == null) Hatch()
            }
            Text(p.name, style = HarmonicType.Label)
        }
        Text(p.units?.let(DayText::hundredths) ?: "–", style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(top = 2.dp))
    }
}

/** [units] in hundredths, null where they are not known; [drawn], how much of the bar is its. */
private class Part(val name: String, val units: Int?, val color: Color?, val drawn: Int = units ?: 0)

/** Control-IQ's stripes: light and dark, slanting up to the right. */
@Composable
private fun Hatch() {
    Canvas(Modifier.fillMaxSize()) {
        drawRect(HarmonicColors.Rule)
        val step = 5 * density
        var x = -size.height
        while (x < size.width + size.height) {
            drawLine(DayColors.Correction, Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = 2 * density)
            x += step
        }
    }
}

/** One row of the day's list: the time, the glyph, what it was over its causes, the grams and the units, filled where it is [marked]. Carbs logged on the phone open with [onCarbs]. */
@Composable
internal fun EventRow(e: DayEvent, marked: Boolean = false, onCarbs: (CarbEntry) -> Unit) {
    val (icon, tint) = glyph(e)
    val grams = when (e) {
        is DayEvent.Meal -> e.carbs
        is DayEvent.Carbs -> e.grams
        else -> null
    }
    val insulin = when (e) {
        is DayEvent.Meal -> e.insulin
        is DayEvent.Correction -> e.insulin
        is DayEvent.PreBolus -> e.insulin
        else -> null
    }
    val quiet = if (marked) HarmonicColors.InkBody else HarmonicColors.Meta
    Column(if (marked) Modifier.semantics { selected = true }.drawBehind { drawRoundRect(DayColors.Picked, Offset(-10.dp.toPx(), 0f), Size(size.width + 20.dp.toPx(), size.height), CornerRadius(12.dp.toPx())) } else Modifier) {
        // A pattern's first cause is its name.
        val under = e.causes.drop(if (e is DayEvent.Pattern) 1 else 0)
        val entry = (e as? DayEvent.Carbs)?.takeIf { it.changeable }?.entry
        Row(
            Modifier.fillMaxWidth().then(if (entry != null) Modifier.clickable(role = Role.Button, onClickLabel = "Change") { onCarbs(entry) } else Modifier).heightIn(min = (48 + 16 * maxOf(0, under.size - 1)).dp).padding(vertical = if (under.isEmpty()) 0.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(DayText.time(e.t), style = HarmonicType.Secondary.copy(color = if (marked) HarmonicColors.Ink else HarmonicColors.Meta), modifier = Modifier.width(80.dp), maxLines = 1)
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            Column(Modifier.padding(start = 10.dp).weight(1f)) {
                Text(e.name, style = HarmonicType.Body.copy(fontSize = 15.sp), maxLines = 1)
                under.forEach { Text(it, style = HarmonicType.Label.copy(lineHeight = 16.sp, color = quiet)) }
            }
            if (grams != null) Text("${DayText.whole(grams)} g", style = HarmonicType.Secondary.copy(color = quiet), modifier = Modifier.padding(end = if (entry != null) 8.dp else 16.dp))
            if (entry != null) Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(18.dp))
            if (e is DayEvent.PreBolus && e.minutes != null) Text("${e.minutes} min", style = HarmonicType.Secondary, modifier = Modifier.padding(end = 16.dp))
            if (insulin != null) Text(units(DayText.fixed(insulin, 2), 15, quiet), style = HarmonicType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
        }
        HorizontalDivider(thickness = 1.dp, color = if (marked) Color.Transparent else HarmonicColors.Rule)
    }
}

internal fun glyph(e: DayEvent): Pair<ImageVector, Color> = when (e) {
    is DayEvent.Meal -> HarmonicIcons.Drop to HarmonicColors.Meal
    is DayEvent.Correction -> DayIcons.Correction to if (e.suggested) HarmonicColors.Primary else if (e.controlIq) HarmonicColors.Meta else HarmonicColors.Ink
    is DayEvent.PreBolus -> DayIcons.Clock to HarmonicColors.Primary
    is DayEvent.Carbs -> HarmonicIcons.Carbs to HarmonicColors.Meal
    is DayEvent.Site -> DayIcons.Site to HarmonicColors.Ink
    is DayEvent.Pattern -> DayIcons.Pattern to HarmonicColors.Ink
}

/** "1.86 U", the unit plain and in [quiet]. */
private fun units(number: String, size: Int, quiet: Color = HarmonicColors.Meta) = buildAnnotatedString {
    append(number)
    withStyle(SpanStyle(fontWeight = FontWeight.Normal, color = quiet, fontSize = if (size >= 22) 15.sp else size.sp)) { append(" U") }
}
