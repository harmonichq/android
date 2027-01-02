package com.harmonichq.ui.day

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import com.harmonichq.ui.components.Gear
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.components.TopBar
import com.harmonichq.ui.components.Working
import com.harmonichq.ui.components.UpdatingMark
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType
import java.time.LocalDate
import java.time.LocalDateTime
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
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
 * (`mockups/now/dy1-day.png`). The title opens the date picker. It keeps the day it shows on screen while the next one is
 * answered. Before any answer it shows [Working] while the engine works, and is the bare tab
 * otherwise; over older answers the title bar shows [UpdatingMark] ([DayLink.updating]). A
 * horizontal swipe on the body steps to the previous or next day with data ([DaySwipe]).
 *
 * Opened from Insights it has [onBack] in place of the gear, no questions, and the event it was opened on marked.
 */
@Composable
fun DayPage(link: DayLink, screen: DayScreen, onSettings: () -> Unit, onBack: (() -> Unit)? = null) {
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
            TopBar(Tab.Day.title, onSettings)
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
            DayBody(if (shown == 0) day else state.days[if (shown < 0) previous else next], state, screen, questions = onBack == null, modifier)
        }
    }
}

/** Day's body for [day]: the chart, the totals, the line of kinds and the list, which has the questions at its top; [Working] while it is null, still being worked out. */
@Composable
private fun DayBody(day: DayAnswer?, state: DayState, screen: DayScreen, questions: Boolean, modifier: Modifier) {
    if (day == null) {
        Working(modifier)
        return
    }
    val mark = screen.mark?.takeIf { it.t.toLocalDate() == day.date }
    val events = remember(day) { day.events() }
    val table = remember(day) { day.table(events) }
    // The kind or pattern he tapped, on this day alone.
    var tapped by remember(day.date) { mutableStateOf<String?>(null) }
    val only = tapped?.takeIf { one -> events.any { it.isOf(one) } }
    // What the chart points out. It is kept while it fades away.
    var pointed by remember(day.date) { mutableStateOf<String?>(null) }
    val shown = remember(day.date) { Animatable(0f) }
    LaunchedEffect(day.date, only) {
        if (only != null) {
            if (pointed != only) shown.snapTo(0f)
            pointed = only
            shown.animateTo(1f, tween(350))
        } else {
            shown.animateTo(0f, tween(250))
            pointed = null
        }
    }
    val scroll = remember(day.date) { ScrollState(0) }
    val scope = rememberCoroutineScope()
    Column(modifier.fillMaxSize()) {
        DayChart(day, state.targetRange, Modifier.padding(horizontal = 20.dp).padding(top = 4.dp).fillMaxWidth().height(250.dp), mark, pointed) { shown.value }
        Totals(day.glucose, table)
        if (table.rows.isNotEmpty()) Kinds(table, only, onKind = {
            tapped = if (it == only) null else it
            scope.launch { scroll.animateScrollTo(0) }
        })
        HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
        // The list alone scrolls, under all of the above.
        Column(Modifier.testTag(DAY_LIST).weight(1f).verticalScroll(scroll).padding(horizontal = 20.dp)) {
            if (questions) AnimatedVisibility(only == null) { Questions(state.prompts, onOpen = { screen.ask(it, state.prompts) }) }
            val marked = mark?.row(events)
            events.forEach {
                AnimatedVisibility(only == null || it.isOf(only), enter = fadeIn(tween(300)) + expandVertically(tween(300)), exit = fadeOut(tween(200)) + shrinkVertically(tween(300))) {
                    EventRow(it, marked = it === marked, onCarbs = { entry -> screen.changing = Changing(entry) })
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** The days with data the navigator has served, up to the latest with readings. */
private fun DayState.withData(): List<LocalDate> =
    navigator.values.flatMap { it.days }.filter { it.hasData && (latest == null || it.iso <= latest) }.map { it.iso }.distinct().sorted()

/** The swipe's test tag: Day's body under the title. */
internal const val DAY_BODY = "Day body"

/** The test tag of the list, which scrolls by itself. */
internal const val DAY_LIST = "Day list"

/** The test tag of the line of kinds and patterns. */
internal const val DAY_KINDS = "Day kinds"

/**
 * Day's body, following a horizontal swipe to [previous] (finger moving right) or [next] (left),
 * the day it would step to drawn beside it ([content]'s first argument: -1, 0 for this day, 1).
 * A press becomes a swipe once it has moved 10 dp and more across than down; one that moves down
 * first, or starts at a screen edge, is never one. The body follows the finger one to one, and
 * against resistance where no day with data lies that way. A release past half the width, or a
 * flick faster than 500 dp/s, steps; anything else, a cancel included, eases back.
 */
@Composable
internal fun DaySwipe(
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
            if (onBack == null) Gear(onSettings)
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
                    .height(40.dp)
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

/** The day in one line: a bar of how much of it was low, in range and high, its time in range, its carbs and its insulin. */
@Composable
private fun Totals(glucose: GlucoseShares?, table: DayTable) {
    Row(Modifier.padding(horizontal = 20.dp).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (glucose != null) Row(
            Modifier.weight(1f).clearAndSetSemantics { contentDescription = "In range ${DayText.fixed(glucose.inRange, 1)}%, low ${DayText.fixed(glucose.below, 1)}%, high ${DayText.fixed(glucose.above, 1)}%" },
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(3.dp)), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                listOf(glucose.below to HarmonicColors.GlucoseLow, glucose.inRange to HarmonicColors.GlucoseInRange, glucose.above to HarmonicColors.GlucoseHigh).filter { it.first > 0 }.forEach { (share, color) ->
                    Box(Modifier.weight(maxOf(share, 3.0).toFloat()).fillMaxHeight().background(color)) // A short low is still seen.
                }
            }
            Text("${DayText.whole(glucose.inRange)}%", style = Figure, maxLines = 1)
        }
        table.carbs?.let { Total("Carbs", "$it", "g", Modifier) }
        table.insulin?.let { Total("Insulin", DayText.hundredths(it), "U", Modifier) }
    }
}

@Composable
private fun Total(name: String, value: String, unit: String, modifier: Modifier) {
    Row(modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(name, style = HarmonicType.Label, maxLines = 1, modifier = Modifier.alignByBaseline())
        Text(withUnit(value, unit, 13), style = Figure, maxLines = 1, modifier = Modifier.alignByBaseline())
    }
}

/** A figure over the list. */
private val Figure = HarmonicType.Body.copy(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)

/**
 * The day's kinds of event and its patterns in one line that scrolls sideways, each with how many. One is
 * tapped to have only those: the list closes up around them and the chart points them out. [only] is filled, and what it adds
 * up to stands under the line.
 */
@Composable
private fun Kinds(table: DayTable, only: String?, onKind: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        val along = rememberScrollState()
        val scope = rememberCoroutineScope()
        val before = with(LocalDensity.current) { 40.dp.roundToPx() }
        // It scrolls before a press counts as a swipe to another day.
        val touch = LocalViewConfiguration.current
        CompositionLocalProvider(LocalViewConfiguration provides object : ViewConfiguration by touch { override val touchSlop = touch.touchSlop / 3 }) {
            Row(Modifier.testTag(DAY_KINDS).fillMaxWidth().horizontalScroll(along).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                table.rows.forEach { row ->
                    var left by remember { mutableIntStateOf(0) }
                    Kind(row, picked = row.name == only, onKind = {
                        onKind(it)
                        scope.launch { along.animateScrollTo(left - before) } // whole, where the edge cut it
                    }, Modifier.onPlaced { left = it.positionInParent().x.roundToInt() })
                }
            }
        }
        val under = table.rows.firstOrNull { it.name == only }?.let { row ->
            listOfNotNull(row.units?.let { "${DayText.hundredths(it)} U" }, row.grams?.let { "$it g" }, row.under).joinToString(" · ").ifEmpty { null }
        }
        AnimatedVisibility(under != null) { Text(under.orEmpty(), style = HarmonicType.Label, modifier = Modifier.padding(start = 20.dp, top = 4.dp)) }
    }
}

@Composable
private fun Kind(row: DayRow, picked: Boolean, onKind: (String) -> Unit, modifier: Modifier) {
    val fill by animateColorAsState(if (picked) DayColors.Picked else HarmonicColors.Surface, tween(200))
    val quiet = if (picked) HarmonicColors.InkBody else HarmonicColors.Meta
    Row(
        modifier
            .height(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(fill)
            .clickable(role = Role.Button) { onKind(row.name) }
            .semantics(mergeDescendants = true) { selected = picked }
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        when (row.of) {
            DayRow.Of.Insulin -> Swatch(row.name)
            DayRow.Of.Carbs -> Icon(HarmonicIcons.Carbs, contentDescription = null, tint = HarmonicColors.Meal, modifier = Modifier.size(12.dp))
            DayRow.Of.Pattern -> Icon(DayIcons.Pattern, contentDescription = null, tint = HarmonicColors.Ink, modifier = Modifier.size(12.dp))
        }
        Text(row.name, style = HarmonicType.Label.copy(color = HarmonicColors.Ink), maxLines = 1)
        Text("${row.count}", style = HarmonicType.Label.copy(color = quiet))
    }
}

/** The color beside [name]. */
@Composable
private fun Swatch(name: String) {
    val color = when (name) {
        "Meal" -> HarmonicColors.Meal
        "Pre-bolus" -> DayColors.PreBolus
        "Suggested" -> HarmonicColors.Primary
        CONTROL_IQ -> null
        else -> DayColors.Correction
    }
    Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).then(if (color != null) Modifier.background(color) else Modifier)) { if (color == null) Hatch() }
}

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
    val grams = e.food
    val insulin = e.units
    val quiet = if (marked) HarmonicColors.InkBody else HarmonicColors.Meta
    Column(if (marked) Modifier.semantics { selected = true }.drawBehind { drawRoundRect(DayColors.Picked, Offset(-10.dp.toPx(), 0f), Size(size.width + 20.dp.toPx(), size.height), CornerRadius(12.dp.toPx())) } else Modifier) {
        // A pattern's first cause is its name.
        val under = e.under.drop(if (e is DayEvent.Pattern) 1 else 0)
        val entry = (e as? DayEvent.Carbs)?.takeIf { it.changeable }?.entry
        Row(
            Modifier.fillMaxWidth().then(if (entry != null) Modifier.clickable(role = Role.Button, onClickLabel = "Change") { onCarbs(entry) } else Modifier).heightIn(min = 36.dp).padding(vertical = if (under.isEmpty()) 0.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(DayText.time(e.t), style = HarmonicType.Secondary.copy(color = if (marked) HarmonicColors.Ink else HarmonicColors.Meta), modifier = Modifier.width(80.dp), maxLines = 1)
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            Column(Modifier.padding(start = 10.dp).weight(1f)) {
                Text(e.name, style = HarmonicType.Body.copy(fontSize = 15.sp, lineHeight = 19.sp), maxLines = 1)
                under.forEach { Text(it, style = HarmonicType.Label.copy(lineHeight = 15.sp, color = quiet)) }
            }
            if (grams != null) Text("${DayText.whole(grams)} g", style = HarmonicType.Secondary.copy(color = quiet), modifier = Modifier.padding(end = if (entry != null) 8.dp else 16.dp))
            if (entry != null) Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(18.dp))
            if (e is DayEvent.PreBolus && e.minutes != null) Text("${e.minutes} min", style = HarmonicType.Secondary, modifier = Modifier.padding(end = 16.dp))
            if (insulin != null) Text(withUnit(DayText.fixed(insulin, 2), "U", 15, quiet), style = HarmonicType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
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

/** "1.86 U", the [unit] plain and in [quiet]. */
private fun withUnit(number: String, unit: String, size: Int, quiet: Color = HarmonicColors.Meta) = buildAnnotatedString {
    append(number)
    withStyle(SpanStyle(fontWeight = FontWeight.Normal, color = quiet, fontSize = size.sp)) { append(" $unit") }
}
