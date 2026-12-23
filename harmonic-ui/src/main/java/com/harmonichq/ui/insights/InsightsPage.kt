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
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.remember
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
import com.harmonichq.ui.components.HarmonicButton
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
 * suggestions wait there and [reports], the rounds' reports he has not answered, while Patterns is on screen.
 *
 * Patterns has them in the engine's order, the first open. Tapping one opens it in its place and closes the one open; the
 * open card's chevron closes it. Tuning has the change being watched, which calls [onWatched]; the three settings with their
 * bands and suggestions ([TuningSection]), whose rows open a setting's page, with a suggestion chosen, by [onSetting]; then
 * Previous, which calls [onPrevious]. Done on a setting's suggestion says that it was programmed into the pump.
 *
 * Swiping a pattern or a suggestion left snoozes it, and a bar above the tab bar reads "Snoozed until" its date with Undo.
 * Each tab ends with its own Snoozed, which calls [onSnoozed]. What is done to a suggestion goes to whose it is, [tuning] or [link].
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
    reports: Int,
    onSettings: () -> Unit,
    onWatched: () -> Unit,
    onSetting: (Setting, SettingSuggestion?) -> Unit,
    onPrevious: () -> Unit,
    onSnoozed: () -> Unit,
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
    val snoozedHere = snoozed.on(tab)
    val working = model == null && link.updating
    WithUndo(link, tuning, snoozed) { snooze ->
        Column(Modifier.fillMaxSize()) {
            TopBar("Insights", onSettings, updating = model != null && link.updating)
            Box(Modifier.padding(horizontal = 20.dp)) {
                val waiting = settings.sumOf { it.suggestions.size } + reports
                TabSwitch(
                    InsightsTab.entries.map { it.title }, tab.ordinal,
                    if (waiting > 0) mapOf(InsightsTab.Tuning.ordinal to Badge.Count(waiting)) else emptyMap(),
                ) { onTab(InsightsTab.entries[it]) }
            }
            if (tab == InsightsTab.Patterns && working) {
                Working(above = 48.dp)
                return@Column
            }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), places.getValue(tab)) {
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
                            SnoozeSwipe(onSnooze = { snooze(p) }) {
                                if (p.subject == open) PatternCard(p) { closed = true } else PatternRow(p) { opened = p.subject; closed = false }
                            }
                        }
                    }
                    InsightsTab.Tuning -> {
                        model?.watched?.let { w ->
                            item(key = "watched") { WatchedCard(w, onWatched, Modifier.padding(top = 8.dp, bottom = 4.dp)) }
                        }
                        item(key = "tuning") { TuningSection(settings, onSetting, snooze, onDone = { done(it, link, tuning) }) }
                        if (working) item(key = "working") { Working(Modifier.padding(top = 68.dp)) }
                    }
                }
                val previous = model?.previous.orEmpty().takeIf { tab == InsightsTab.Tuning }.orEmpty()
                if (previous.isNotEmpty() || snoozedHere.isNotEmpty()) item(key = "lists") {
                    HarmonicCard(Modifier.padding(top = 20.dp, bottom = 20.dp)) {
                        if (previous.isNotEmpty()) CardRow("Previous", onPrevious, value = "${previous.size}")
                        if (snoozedHere.isNotEmpty()) CardRow("Snoozed", onSnoozed, value = "${snoozedHere.size}", divider = previous.isNotEmpty())
                    }
                }
            }
        }
    }
}

/** Those set aside from [tab]: the settings' suggestions from Tuning, the rest from Patterns. */
private fun List<SnoozedSuggestion>.on(tab: InsightsTab) = filter { (it.suggestion is SettingSuggestion) == (tab == InsightsTab.Tuning) }

/**
 * [content] under the bar that says until when a suggestion was snoozed, with Undo, for a while after [content] snoozes one
 * by what it is given. [snoozed] is every suggestion set aside.
 */
@Composable
internal fun WithUndo(link: InsightsLink, tuning: TuningLink, snoozed: List<SnoozedSuggestion>, content: @Composable ((Suggestion) -> Unit) -> Unit) {
    var just by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(just) {
        if (just != null) {
            delay(BAR_MS)
            just = null
        }
    }
    Box(Modifier.fillMaxSize()) {
        content { s ->
            s.engineSubject?.let(link::snooze) ?: tuning.snooze(s.subject)
            just = s.subject
        }
        snoozed.firstOrNull { it.suggestion.subject == just }?.let {
            SnoozedBar(it.until, onUndo = { restore(it.suggestion, link, tuning); just = null }, Modifier.align(Alignment.BottomCenter))
        }
    }
}

/** What the engine knows a suggestion by, when an answer to it is the engine's to keep. */
private val Suggestion.engineSubject get() = if (this is SettingSuggestion) engine else subject

/** Whoever keeps the snooze takes it back: one the phone keeps can since have become the setting's only suggestion. */
private fun restore(s: Suggestion, link: InsightsLink, tuning: TuningLink) =
    if (s.subject in tuning.state.snoozes) tuning.restore(s.subject) else link.restore(s.engineSubject ?: s.subject)

internal fun done(s: SettingSuggestion, link: InsightsLink, tuning: TuningLink) = s.engine?.let(link::done) ?: tuning.done(s.subject)

/** How long the snooze bar stays. */
private const val BAR_MS = 6_000L

/** The amber reveal a suggestion slides left over; a screen reader offers Snooze as an action. */
@Composable
internal fun SnoozeSwipe(onSnooze: () -> Unit, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        if (value == SwipeToDismissBoxValue.EndToStart) onSnooze()
        value == SwipeToDismissBoxValue.EndToStart
    })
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

/** "Snoozed until Dec 31" with Undo, above the tab bar. */
@Composable
private fun SnoozedBar(until: LocalDate, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.padding(horizontal = 12.dp, vertical = 12.dp).fillMaxWidth().height(52.dp)
            .clip(RoundedCornerShape(12.dp)).background(BarColor).padding(start = 16.dp, end = 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Snoozed until ${day(until)}", style = HarmonicType.Secondary.copy(color = HarmonicColors.Ink), modifier = Modifier.weight(1f))
        TextButton(onClick = onUndo) { Text("Undo", style = HarmonicType.Secondary.copy(color = HarmonicColors.Primary, fontWeight = FontWeight.SemiBold)) }
    }
}

// --- Pieces -------------------------------------------------------------------

/** "Basal" in ink, then its block in meta: a setting's name as every Insights title prints it. */
private fun named(title: String, startMin: Int?, endMin: Int?) = named(title, if (startMin != null && endMin != null) block(startMin, endMin) else null)

private fun named(title: String, hours: String?) = buildAnnotatedString {
    append(title)
    if (hours != null) withStyle(SpanStyle(color = HarmonicColors.Meta, fontWeight = FontWeight.Normal)) { append(" $hours") }
}

/** "1.80 → 1.44 U/h": the old value and the arrow in meta, the new one in ink. */
@Composable
private fun Arrowed(before: Double, after: Double, decimals: Int, units: String, size: TextUnit, unitSize: TextUnit = 17.sp) {
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = HarmonicColors.Meta, fontWeight = FontWeight.Normal)) { append(format(before, decimals)) }
            withStyle(SpanStyle(color = HarmonicColors.Meta, fontWeight = FontWeight.Normal, fontSize = size * 0.65f)) { append("  →  ") }
            append(format(after, decimals))
            withStyle(SpanStyle(color = HarmonicColors.Meta, fontWeight = FontWeight.Normal, fontSize = unitSize)) { append(" $units") }
        },
        style = HarmonicType.Body.copy(fontSize = size, fontWeight = FontWeight.SemiBold),
    )
}

/** The chevron at a card's or row's right: down on a closed row, up on an open card. */
@Composable
private fun Chevron(up: Boolean, onClick: (() -> Unit)? = null) {
    val icon = @Composable {
        Icon(Down, contentDescription = if (up) "Close" else null, tint = HarmonicColors.Meta, modifier = Modifier.size(18.dp).rotate(if (up) 180f else 0f))
    }
    if (onClick != null) IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) { icon() } else icon()
}

/** Day n of N with its bar, amber while the change is watched. */
@Composable
private fun Days(w: WatchedChange, size: TextUnit) =
    Text("Day ${w.daysElapsed} of ${w.daysRequired}", style = HarmonicType.Body.copy(fontSize = size, fontWeight = FontWeight.Medium, color = HarmonicColors.Amber))

@Composable
private fun Progress(w: WatchedChange, modifier: Modifier = Modifier) {
    val done = if (w.daysRequired > 0) (w.daysElapsed.toFloat() / w.daysRequired).coerceIn(0f, 1f) else 1f
    Box(modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(HarmonicColors.Rule)) {
        Box(Modifier.fillMaxWidth(done).height(4.dp).clip(RoundedCornerShape(2.dp)).background(HarmonicColors.Amber))
    }
}

/** The surface card every open item and the watched change sit in. */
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

@Composable
private fun WatchedCard(w: WatchedChange, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Card(modifier.clickable(onClick = onClick).semantics { contentDescription = "Watched change" }) {
        Column(Modifier.padding(start = 16.dp, end = 14.dp, top = 13.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(named(w.title, w.startMin, w.endMin), style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium), modifier = Modifier.weight(1f))
                Days(w, 13.sp)
                Spacer(Modifier.width(8.dp))
                Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.height(4.dp))
            Arrowed(w.before, w.after, w.decimals, w.units, 22.sp, 15.sp)
            Progress(w, Modifier.padding(top = 10.dp))
        }
    }
}

/** One row of a section, tapped anywhere, with the line that ends it. */
@Composable
internal fun SectionRow(onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.clickable(onClick = onClick)) {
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

/** An open pattern: its count of its denominator, its level, and its chart against Typical. */
@Composable
private fun PatternCard(p: PatternSuggestion, onClose: () -> Unit) {
    Card(Modifier.padding(top = 4.dp, bottom = 4.dp)) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.title, style = HarmonicType.PanelTitle, modifier = Modifier.weight(1f))
                Chevron(up = true, onClick = onClose)
            }
            Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.Bottom) {
                p.count?.let {
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = HarmonicColors.Ink)) { append("${it.count}") }
                            append(" of ${it.denominator} ${it.noun}")
                        },
                        style = HarmonicType.Secondary,
                    )
                }
                Spacer(Modifier.weight(1f))
                p.impact?.let { i ->
                    Text(
                        buildAnnotatedString {
                            append("${i.label} ")
                            withStyle(SpanStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = HarmonicColors.Ink)) { append(format(i.own, 0)) }
                        },
                        style = HarmonicType.Secondary,
                    )
                }
            }
            p.traces?.let {
                PatternChart(it, p.tone, Modifier.padding(top = 10.dp, end = 12.dp).fillMaxWidth().height(150.dp).semantics { contentDescription = "${p.title}, against Typical" })
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Key(lineOf(p.tone), "Pattern")
                    Key(TypicalLine, "Typical")
                }
            }
        }
    }
}

// --- The watched change -------------------------------------------------------

/**
 * The change being watched: its setting and block, old → new, Day n of N, the block's glucose
 * before and after, and In range, Below 70, Above 180 and Mean. End Trial shows once the engine
 * accepts it and calls [onEnd]. With nothing watched it shows its Back alone.
 */
@Composable
fun WatchedChangePage(link: InsightsLink, onBack: () -> Unit, onEnd: (String) -> Unit) {
    val w = link.answers?.let(InsightsModel::of)?.watched
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(HarmonicIcons.Back, contentDescription = "Back", tint = HarmonicColors.Ink)
            }
            if (w != null) Text(named(w.title, w.startMin, w.endMin), style = HarmonicType.Title)
        }
        if (w == null) return@Column
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.Bottom) {
                    Box(Modifier.weight(1f)) { Arrowed(w.before, w.after, w.decimals, w.units, 28.sp) }
                    Days(w, 15.sp)
                }
                Progress(w, Modifier.padding(top = 12.dp))
            }
            w.comparison?.let { c ->
                if (w.startMin != null && w.endMin != null) item {
                    Card(Modifier.padding(top = 16.dp)) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                            Text("Glucose", style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium), modifier = Modifier.padding(bottom = 8.dp))
                            val minutes = ((w.endMin - w.startMin) + 1440) % 1440
                            ChangeChart(c, w.startMin, if (minutes == 0) 1440 else minutes, Modifier.fillMaxWidth().height(158.dp).semantics { contentDescription = "Glucose, before and after" })
                            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                Key(BeforeLine, "Before", "${c.before.episodes} nights")
                                Key(HarmonicColors.Primary, "After", "${c.after.episodes} nights")
                            }
                        }
                    }
                }
            }
            if (w.rows.isNotEmpty()) item {
                Card(Modifier.padding(top = 12.dp)) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 2.dp)) {
                        w.rows.forEachIndexed { i, row ->
                            if (i > 0) HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
                            MetricLine(row)
                        }
                    }
                }
            }
            if (w.canEnd) item {
                HarmonicButton("End Trial", { onEnd(w.trialId) }, Modifier.fillMaxWidth().padding(top = 12.dp), kind = ButtonKind.Secondary)
            }
        }
    }
}

@Composable
private fun MetricLine(row: MetricRow) {
    val meta = HarmonicType.Secondary
    Row(Modifier.fillMaxWidth().height(46.dp), verticalAlignment = Alignment.CenterVertically) {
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

// --- Previous and Snoozed -----------------------------------------------------

/** Every earlier Trial, newest first: setting and block, old → new and the date, and its result. */
@Composable
fun PreviousPage(link: InsightsLink, onBack: () -> Unit) {
    val rows = link.answers?.let(InsightsModel::of)?.previous.orEmpty()
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Previous", onBack)
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            items(rows, key = { it.id }) { p ->
                Column {
                    Row(Modifier.fillMaxWidth().height(68.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(named(p.title, p.startMin, p.endMin), style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium), maxLines = 1)
                            Text(
                                "${format(p.before, p.decimals)} → ${format(p.after, p.decimals)} ${p.units} · ${day(p.date)}",
                                style = HarmonicType.Label.copy(fontSize = 13.sp), modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                        p.result?.let {
                            val color = when (it) { Result.Better -> Better; Result.Worse -> Worse; Result.Unclear -> HarmonicColors.Meta }
                            Text(it.word, style = HarmonicType.Secondary.copy(color = color, fontWeight = FontWeight.Medium))
                        }
                    }
                    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
                }
            }
        }
    }
}

/** Each suggestion snoozed from [tab], with its Until date and Restore. Back once nothing is left. */
@Composable
fun SnoozedPage(link: InsightsLink, tuning: TuningLink, tab: InsightsTab, onBack: () -> Unit) {
    val model = link.answers?.let(InsightsModel::of)
    val rows = snoozed(model, tuning.state).on(tab)
    val none = model != null && rows.isEmpty()
    LaunchedEffect(none) { if (none) onBack() }
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Snoozed", onBack)
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            items(rows, key = { it.suggestion.subject }) { s ->
                Column {
                    Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            val t = s.suggestion
                            Text(named(t.title, (t as? SettingSuggestion)?.hours), style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium), maxLines = 1)
                            Text("Until ${day(s.until)}", style = HarmonicType.Label.copy(fontSize = 13.sp), modifier = Modifier.padding(top = 2.dp))
                        }
                        TextButton(onClick = { restore(s.suggestion, link, tuning) }, modifier = Modifier.height(48.dp)) {
                            Text("Restore", style = HarmonicType.Secondary.copy(color = HarmonicColors.Primary, fontWeight = FontWeight.SemiBold))
                        }
                    }
                    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
                }
            }
        }
    }
}
