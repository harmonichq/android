package com.harmonichq.ui.insights

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.CardRow
import com.harmonichq.ui.components.HarmonicCard
import kotlinx.coroutines.delay
import java.time.LocalDate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.harmonichq.ui.components.Badge
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.Failed
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.NOT_SAVED
import com.harmonichq.ui.components.TabSwitch
import com.harmonichq.ui.components.TopBar
import com.harmonichq.ui.components.Working
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType

/** A change for the better, and for the worse. */
internal val Better = Color(0xFF7FB78A)
private val Worse = Color(0xFFE07A70)

private val Down = HarmonicIcons.line("M6 9l6 6 6-6", width = 2f)
/** Snooze: the website's alarm clock. */
private val Snooze = HarmonicIcons.line("M19 13a7 7 0 1 1-14 0 7 7 0 0 1 14 0zM12 9.5V13l2.5 1.5M5 4.5L3 6.5M19 4.5l2 2", width = 2f)
private val OnAmber = Color(0xFF1F1608)
/** The snooze bar, a step above the surface. */
private val BarColor = Color(0xFF3A342F)

/** Insights' own tabs. */
enum class InsightsTab(val title: String) { Patterns("Patterns"), Tuning("Tuning") }

/**
 * Insights, in two tabs under its title, [tab] on screen and [onTab] called by a tap on the other. Tuning carries how many
 * suggestions, and changes he can end, wait there, while Patterns is on screen.
 *
 * Patterns has them in the engine's order, the first open. Tapping one opens it in its place and closes the one open; the
 * open card's chevron closes it. Swiping one left snoozes it, and a bar above the tab bar reads "Snoozed until" its date with Undo.
 * The open card ends in a row for each cause, which opens the pattern's page on it by [onPattern].
 * Patterns ends with those snoozed, which calls [onSnoozed].
 *
 * Tuning has the three settings ([TuningSection]), each of which opens its page by [onSetting].
 *
 * It reads [link]'s last answers and asks for new ones each time it comes to the front; the last
 * answers stay on screen until new ones land. Tuning stands before there are any.
 */
@Composable
fun InsightsPage(
    link: InsightsLink,
    tuning: TuningLink,
    tab: InsightsTab,
    onTab: (InsightsTab) -> Unit,
    onSettings: () -> Unit,
    onSetting: (Setting) -> Unit,
    onSnoozed: () -> Unit,
    onPattern: (subject: String, cause: String?) -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(link, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { link.refresh() }
    }
    val model = link.answers?.let(InsightsModel::of)
    val settings = tuning(model, tuning.state)
    // The pattern open, the first when he has opened nothing, or none once he closed it.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var closed by rememberSaveable { mutableStateOf(false) }
    // Each tab keeps its place.
    val places = InsightsTab.entries.associateWith { key(it) { rememberLazyListState() } }
    val snoozed = snoozed(model, tuning.state)
    val patternsSnoozed = snoozed.filter { it.suggestion is PatternSuggestion }
    val working = model == null && link.updating
    WithUndo(link, tuning, snoozed) { snooze ->
        Column(Modifier.fillMaxSize()) {
            TopBar("Insights", onSettings, updating = model != null && link.updating)
            Box(Modifier.padding(horizontal = 20.dp)) {
                val waiting = settings.sumOf { it.suggestions.size } + if (model?.watched?.canEnd == true) 1 else 0
                TabSwitch(
                    InsightsTab.entries.map { it.title }, tab.ordinal,
                    if (waiting > 0) mapOf(InsightsTab.Tuning.ordinal to Badge.Count(waiting)) else emptyMap(),
                ) { onTab(InsightsTab.entries[it]) }
            }
            if (tab == InsightsTab.Patterns && working) {
                Working(above = 48.dp)
                return@Column
            }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = if (tab == InsightsTab.Patterns) 20.dp else 0.dp), places.getValue(tab)) {
                when (tab) {
                    InsightsTab.Patterns -> {
                        val patterns = model?.patterns.orEmpty()
                        val shown = patterns.map { it.subject }
                        val open = when {
                            closed -> null
                            opened in shown -> opened
                            else -> shown.firstOrNull()
                        }
                        if (patterns.isEmpty()) item(key = "none") {
                            Text(if (model == null) "No data" else "None", style = HarmonicType.Secondary, modifier = Modifier.padding(top = 16.dp))
                        }
                        items(patterns, key = { it.subject }) { p ->
                            Column {
                                // One whose snooze was not saved is not swiped any more.
                                key(link.unsaved[p.subject]) {
                                    SnoozeSwipe(onSnooze = { snooze(p) }) {
                                        if (p.subject == open) PatternCard(p, onCause = { onPattern(p.subject, it) }) { closed = true } else PatternRow(p) { opened = p.subject; closed = false }
                                    }
                                }
                                NotSaved(link, p, Modifier.padding(bottom = 12.dp))
                            }
                        }
                    }
                    InsightsTab.Tuning -> item(key = "tuning") { TuningSection(settings, working, onSetting) }
                }
                if (tab == InsightsTab.Patterns && patternsSnoozed.isNotEmpty()) item(key = "lists") {
                    HarmonicCard(Modifier.padding(top = 20.dp, bottom = 20.dp)) { CardRow("Snoozed", onSnoozed, value = "${patternsSnoozed.size}") }
                }
            }
        }
    }
}

/**
 * [content] under the bar that says until when a suggestion was snoozed, with Undo, for a while after [content] snoozes one
 * by what it is given. [snoozed] is every suggestion set aside.
 */
@Composable
internal fun WithUndo(link: InsightsLink, tuning: TuningLink, snoozed: List<SnoozedSuggestion>, content: @Composable ((Suggestion) -> Unit) -> Unit) {
    var just by remember { mutableStateOf<Just?>(null) }
    // An Undo can take longer to fail than the bar stays, and the bar is then what says so.
    LaunchedEffect(just, link.isSaving) {
        if (just != null && !link.isSaving) {
            delay(BAR_MS)
            just = null
        }
    }
    Box(Modifier.fillMaxSize()) {
        content { s ->
            s.engineSubject?.let(link::snooze) ?: tuning.snooze(s.subject)
            just = Just(s.subject)
        }
        snoozed.firstOrNull { it.suggestion.subject == just?.subject }?.let {
            val s = it.suggestion
            SnoozedBar(
                it.until, failed = s.subject in link.unsaved,
                // A pattern snoozed is not on the page, so an Undo that was not saved is told of in the bar itself.
                onUndo = { restore(s, link, tuning); just = if (s is PatternSuggestion) Just(s.subject) else null }, Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/** What the bar is for. Each is its own, so the bar's time starts again with it. */
private class Just(val subject: String)

/** Under [s], when what he decided about it could not be saved. */
@Composable
internal fun NotSaved(link: InsightsLink, s: Suggestion, modifier: Modifier = Modifier) {
    if (s.engineSubject in link.unsaved) Failed(NOT_SAVED, modifier)
}

/** What the engine knows a suggestion by, when an answer to it is the engine's to keep. */
private val Suggestion.engineSubject get() = if (this is SettingSuggestion) engine else subject

/** Whoever keeps the snooze takes it back: one the phone keeps can since have become the setting's only suggestion. */
internal fun restore(s: Suggestion, link: InsightsLink, tuning: TuningLink) =
    if (s.subject in tuning.state.snoozes) tuning.restore(s.subject) else link.restore(s.engineSubject ?: s.subject)

internal fun done(s: SettingSuggestion, link: InsightsLink, tuning: TuningLink) = s.engine?.let(link::done) ?: tuning.done(s.subject)

/** How long the snooze bar stays. */
private const val BAR_MS = 6_000L

/** The amber reveal a suggestion slides left over; a screen reader offers Snooze as an action. */
@Composable
private fun SnoozeSwipe(onSnooze: () -> Unit, content: @Composable () -> Unit) {
    // Not saved as the list does it: a suggestion that comes back would be swiped still.
    val positional = SwipeToDismissBoxDefaults.positionalThreshold
    val density = LocalDensity.current
    val state = remember {
        SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, density, { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) onSnooze()
            value == SwipeToDismissBoxValue.EndToStart
        }, positional)
    }
    SwipeToDismissBox(
        state,
        enableDismissFromStartToEnd = false,
        modifier = Modifier.semantics { customActions = listOf(CustomAccessibilityAction("Snooze") { onSnooze(); true }) },
        backgroundContent = {
            Row(
                Modifier.fillMaxSize().background(HarmonicColors.Amber).padding(end = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Snooze, contentDescription = null, tint = OnAmber, modifier = Modifier.size(22.dp))
                Text("Snooze", style = HarmonicType.Secondary.copy(color = OnAmber, fontWeight = FontWeight.SemiBold))
            }
        },
    ) { Box(Modifier.background(HarmonicColors.Canvas)) { content() } }
}

/** "Snoozed until Dec 31" with Undo, above the tab bar; that Undo could not be saved, once it [failed]. */
@Composable
private fun SnoozedBar(until: LocalDate, failed: Boolean, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.padding(horizontal = 12.dp, vertical = 12.dp).fillMaxWidth().height(52.dp)
            .clip(RoundedCornerShape(12.dp)).background(BarColor).padding(start = 16.dp, end = 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (failed) NOT_SAVED else "Snoozed until ${day(until)}", style = HarmonicType.Secondary.copy(color = if (failed) HarmonicColors.Amber else HarmonicColors.Ink), modifier = Modifier.weight(1f))
        TextButton(onClick = onUndo) { Text("Undo", style = HarmonicType.Secondary.copy(color = HarmonicColors.Primary, fontWeight = FontWeight.SemiBold)) }
    }
}

// --- Pieces -------------------------------------------------------------------

/** The chevron at a card's or row's right: down on a closed row, up on an open card. */
@Composable
private fun Chevron(up: Boolean, onClick: (() -> Unit)? = null) {
    val icon = @Composable {
        Icon(Down, contentDescription = if (up) "Close" else null, tint = HarmonicColors.Meta, modifier = Modifier.size(18.dp).rotate(if (up) 180f else 0f))
    }
    if (onClick != null) IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) { icon() } else icon()
}

/** Day n of N, over its bar: amber while the change is watched. */
@Composable
internal fun Days(w: WatchedChange, size: TextUnit) =
    Text("Day ${w.daysElapsed} of ${w.daysRequired}", style = HarmonicType.Body.copy(fontSize = size, fontWeight = FontWeight.Medium, color = HarmonicColors.Amber))

@Composable
internal fun Progress(w: WatchedChange, modifier: Modifier = Modifier) {
    val done = if (w.daysRequired > 0) (w.daysElapsed.toFloat() / w.daysRequired).coerceIn(0f, 1f) else 1f
    Box(modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(HarmonicColors.Rule)) {
        Box(Modifier.fillMaxWidth(done).height(4.dp).clip(RoundedCornerShape(2.dp)).background(HarmonicColors.Amber))
    }
}

/** The surface card an open pattern sits in. */
@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(HarmonicColors.Surface)) { content() }
}

/** ▲ or ▼ with the amount, green the better way and red the worse; plain when it did not move. */
@Composable
private fun ChangeText(c: Change, size: TextUnit, weight: FontWeight = FontWeight.Medium) {
    val color = when (c.favorable) { true -> Better; false -> Worse; null -> HarmonicColors.Meta }
    val arrow = when (c.up) { true -> "▲ "; false -> "▼ "; null -> "" }
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontSize = size * 0.6f)) { append(arrow) }
            append(format(c.amount, c.decimals))
        },
        style = HarmonicType.Body.copy(fontSize = size, fontWeight = weight, color = color),
    )
}

// --- The list -----------------------------------------------------------------

/** One row of a section, tapped anywhere, with the line that ends it. */
@Composable
private fun SectionRow(onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.clickable(onClick = onClick)) {
    content()
    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
}

/** A closed pattern: its title and count, its level against Typical, and the chevron. */
@Composable
private fun PatternRow(s: PatternSuggestion, onClick: () -> Unit) {
    SectionRow(onClick) {
        Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.title, style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium), maxLines = 1)
                s.count?.let { Text("${it.count} of ${it.denominator} ${it.noun}", style = HarmonicType.Label.copy(fontSize = 13.sp), modifier = Modifier.padding(top = 2.dp)) }
            }
            s.impact?.let { i ->
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(end = 8.dp)) {
                    Text(i.label, style = HarmonicType.Label.copy(fontSize = 13.sp))
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(format(i.own, 0), style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold))
                        ChangeText(i.change, 15.sp)
                    }
                }
            }
            Chevron(up = false)
        }
    }
}

@Composable
private fun Key(color: Color, name: String, count: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.width(14.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Text(
            buildAnnotatedString {
                append(name)
                if (count != null) withStyle(SpanStyle(color = HarmonicColors.Meta)) { append(" $count") }
            },
            style = HarmonicType.Label.copy(fontSize = 13.sp, color = HarmonicColors.InkBody),
        )
    }
}

/** An open pattern: its count of its denominator, its level, its chart against Typical, and a row for each cause, or for its events where the pattern is a habit of its own. */
@Composable
private fun PatternCard(p: PatternSuggestion, onCause: (String?) -> Unit, onClose: () -> Unit) {
    val causes = p.behind?.causes.orEmpty()
    Card(Modifier.padding(top = 4.dp, bottom = 4.dp)) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = if (causes.isEmpty()) 14.dp else 0.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.title, style = HarmonicType.PanelTitle, modifier = Modifier.weight(1f))
                Chevron(up = true, onClick = onClose)
            }
            Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.Bottom) {
                p.count?.let { Counted(it) }
                Spacer(Modifier.weight(1f))
                p.impact?.let { Level(it) }
            }
            p.traces?.let { AgainstTypical(p.title, it, p.tone, Modifier.padding(top = 10.dp, end = 12.dp)) }
            if (causes.isNotEmpty()) Spacer(Modifier.height(10.dp))
            for (cause in causes) {
                val habit = p.subject.startsWith("habit:")
                HorizontalDivider(Modifier.padding(end = 12.dp), thickness = 1.dp, color = HarmonicColors.Rule)
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onCause(cause.key.takeIf { causes.size > 1 }) }.heightIn(min = 48.dp).padding(end = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (habit) "Events" else cause.title, style = HarmonicType.Body.copy(fontSize = 15.sp), modifier = Modifier.weight(1f))
                    Text("${cause.count}", style = HarmonicType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(horizontal = 10.dp))
                    Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** "43 of 137 meals", the count large. */
@Composable
internal fun Counted(count: CountSentence) = Text(
    buildAnnotatedString {
        withStyle(SpanStyle(fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = HarmonicColors.Ink)) { append("${count.count}") }
        append(" of ${count.denominator} ${count.noun}")
    },
    style = HarmonicType.Secondary,
)

/** "Peak 231". */
@Composable
internal fun Level(i: Impact) = Text(
    buildAnnotatedString {
        append("${i.label} ")
        withStyle(SpanStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = HarmonicColors.Ink)) { append(format(i.own, 0)) }
    },
    style = HarmonicType.Secondary,
)

/** The chart of the pattern [title] against Typical, over its key, which calls its line [name]. */
@Composable
internal fun AgainstTypical(title: String, traces: Traces, tone: Tone, modifier: Modifier = Modifier, name: String = "Pattern", others: List<TraceBin> = emptyList()) = Column(modifier) {
    PatternChart(traces, tone, Modifier.fillMaxWidth().height(150.dp).semantics { contentDescription = "$title, against Typical" }, others)
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        // From too few examples the engine gives no line.
        if (traces.pattern.isNotEmpty()) Key(lineOf(tone), name)
        Key(TypicalLine, "Typical")
    }
}

// --- A change -----------------------------------------------------------------

/**
 * The change [trialId]: its setting and hours, old → new, Day n of N, the hours' glucose before and after, and In range, Below 70, Above 180
 * and Mean. End Trial shows once the engine accepts it and calls [onEnd]. Then its verdict is here, and stays under Changes on the setting's page.
 */
@Composable
fun ChangePage(trialId: String, link: InsightsLink, onBack: () -> Unit, onEnd: (String) -> Unit) {
    val model = link.answers?.let(InsightsModel::of)
    val w = model?.watched?.takeIf { it.trialId == trialId }
    val ended = model?.previous?.firstOrNull { it.id == trialId }
    val setting = w?.setting ?: ended?.setting
    val (start, end) = if (w != null) w.startMin to w.endMin else ended?.startMin to ended?.endMin
    RowsPage(setting?.title.orEmpty(), onBack, detail = if (start != null && end != null) hours(start, end) else null) {
        if (setting == null) return@RowsPage
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (before, after) = if (w != null) w.before to w.after else ended!!.before to ended.after
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = HarmonicColors.Meta, fontWeight = FontWeight.Normal, fontSize = 13.sp)) { append("${setting.print(before)} → ") }
                        append(setting.print(after))
                        withStyle(SpanStyle(color = HarmonicColors.Meta, fontWeight = FontWeight.Normal, fontSize = 13.sp)) { append(" ${setting.units}") }
                    },
                    style = HarmonicType.Body.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f),
                )
                if (w != null) Days(w, 15.sp) else ended?.result?.let { Verdict(it) }
            }
            if (w != null) Progress(w, Modifier.padding(top = 12.dp))
        }
        if (w == null) return@RowsPage
        w.comparison?.let { c ->
            if (start != null && end != null) {
                val minutes = ((end - start) + 1440) % 1440
                ChangeChart(c, start, if (minutes == 0) 1440 else minutes, Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(158.dp).semantics { contentDescription = "Glucose, before and after" })
                Row(Modifier.padding(start = 20.dp, top = 6.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Key(BeforeLine, "Before", "${c.before.episodes} nights")
                    Key(HarmonicColors.Primary, "After", "${c.after.episodes} nights")
                }
            }
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            w.rows.forEach { row ->
                HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
                MetricLine(row)
            }
            HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
            if (w.canEnd) HarmonicButton("End Trial", { onEnd(w.trialId) }, Modifier.fillMaxWidth().padding(top = 20.dp), kind = ButtonKind.Tinted)
            if (w.canEnd && w.trialId in link.unsaved) Failed(NOT_SAVED)
        }
    }
}

/** A Trial's result in its colour. */
@Composable
internal fun Verdict(result: Result) {
    val color = when (result) { Result.Better -> Better; Result.Worse -> Worse; Result.Unclear -> HarmonicColors.Meta }
    Text(result.word, style = HarmonicType.Secondary.copy(color = color, fontWeight = FontWeight.Medium))
}

@Composable
private fun MetricLine(row: MetricRow) {
    val meta = HarmonicType.Secondary
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(row.name, style = meta.copy(color = HarmonicColors.Ink), modifier = Modifier.weight(1f))
        Text(format(row.before, row.decimals), style = meta, modifier = Modifier.width(52.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
        Text("→", style = meta, modifier = Modifier.width(30.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(
            buildAnnotatedString {
                append(row.after?.let { format(it, row.decimals) } ?: "")
                if (row.unit == "%" && row.after != null) withStyle(SpanStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, color = HarmonicColors.Meta)) { append(" %") }
            },
            style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.width(62.dp),
        )
        Box(Modifier.width(52.dp), contentAlignment = Alignment.CenterEnd) { row.change?.let { ChangeText(it, 15.sp) } }
    }
}

// --- Snoozed ------------------------------------------------------------------

/** Each pattern snoozed, with its Until date and Restore. Back once nothing is left. */
@Composable
fun SnoozedPage(link: InsightsLink, tuning: TuningLink, onBack: () -> Unit) {
    val model = link.answers?.let(InsightsModel::of)
    val rows = snoozed(model, tuning.state).filter { it.suggestion is PatternSuggestion }
    val none = model != null && rows.isEmpty() && !link.isSaving
    LaunchedEffect(none) { if (none) onBack() }
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Snoozed", onBack)
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            items(rows, key = { it.suggestion.subject }) { s ->
                Column {
                    Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.suggestion.title, style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium), maxLines = 1)
                            Text("Until ${day(s.until)}", style = HarmonicType.Label.copy(fontSize = 13.sp), modifier = Modifier.padding(top = 2.dp))
                        }
                        TextButton(onClick = { restore(s.suggestion, link, tuning) }, modifier = Modifier.height(48.dp)) {
                            Text("Restore", style = HarmonicType.Secondary.copy(color = HarmonicColors.Primary, fontWeight = FontWeight.SemiBold))
                        }
                    }
                    NotSaved(link, s.suggestion, Modifier.padding(bottom = 12.dp))
                    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
                }
            }
        }
    }
}
