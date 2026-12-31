package com.harmonichq.ui.now

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.TopBar
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.ui.tuning.OfferPart
import com.harmonichq.ui.tuning.ReportPart
import com.harmonichq.ui.tuning.RoundPart
import com.harmonichq.ui.tuning.TEST_TONIGHT
import com.harmonichq.ui.tuning.color
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.math.roundToInt

/** The chart's hours. */
private val HOURS = listOf(3, 6, 12, 24)

/**
 * Now (docs/design/now.md): the reading with its arrow and age, and beside it what is on board; the chart,
 * with Lowest, the boluses and basal on it, and its hours; the slot, while there is something for it; then Bolus and Log
 * carbs side by side. Insulin on board, the last bolus, the basal rate and the connection are [pump]'s, as
 * Devices reads them. [panels] opens Bolus and Log carbs over it, and over the tabs. The reading and
 * "Pump not connected" each open Devices, [onDevices]. Lowest, and the card's "Low in" and "needed",
 * open the Forecast page, [onForecast] (#166). A tuning round's report slides up by itself.
 */
@Composable
internal fun NowPage(link: NowLink, pump: PumpLink, panels: NowPanels, onSettings: () -> Unit, onDevices: () -> Unit, onForecast: () -> Unit) {
    // While the app is in front, as Devices reads; not in the background. The clock and the
    // bolus in progress each second, the pump's values each minute.
    KeepNowCurrent(link)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(pump, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // And as soon as the pump connects: until then there is nothing to read (#309).
            snapshotFlow { pump.status.connected }.collectLatest {
                while (true) {
                    pump.refresh(profile = false)
                    delay(60_000)
                }
            }
        }
    }
    // The clock moves each second; the page is built again only when something it draws changes.
    val model by remember(panels) { derivedStateOf(NowModel.Drawn) { panels.model } }
    val reportDue = model.reportDue?.takeIf { panels.step == null && panels.rounds.none { it.up } }
    LaunchedEffect(reportDue) { if (reportDue != null) { reportDue.openReport(); reportDue.reportShown() } }
    var hours by rememberSaveable { mutableIntStateOf(3) }
    var apart by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopBar(Tab.Now.title, onSettings)
        Column(Modifier.weight(1f).padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Reading(model, onDevices, Modifier.weight(1f, fill = false))
                if (model.pump.connected) OnBoard(model, apart) { apart = !apart } else NotConnected(onDevices)
            }
            GlucoseChart(model, hours, onForecast, Modifier.padding(top = 6.dp).fillMaxWidth().weight(1f))
            HoursPicker(hours) { hours = it }
            Slot(model, link, panels, onForecast)
        }
        Actions(model, panels)
    }
}

/**
 * The slot between the chart's hours and the buttons (docs/design/now.md): there only while something is asked,
 * under way or can be undone, and as tall as what is in it. The chart has the rest; its height moves to the new one,
 * and the buttons never move. One thing stands in full, and is all there is of the slot. With more, the most urgent
 * does, or the one he swapped to, over a line for the next; an Undo bar takes the line's row while it stands, and
 * alone is all there is of the slot.
 */
@Composable
private fun Slot(model: NowModel, link: NowLink, panels: NowPanels, onForecast: () -> Unit) {
    val card = panels.inPlace(model.card)
    val undoes = model.undoes(panels)
    // From the bottom, so that what comes stands still while the chart gives it room.
    Box(Modifier.fillMaxWidth().animateContentSize(alignment = Alignment.BottomStart)) {
        if (card.isNotEmpty() || undoes) Column(
            Modifier
                .padding(top = CARD_GAP).fillMaxWidth()
                .then(if (card.isNotEmpty()) Modifier.background(HarmonicColors.Surface, RoundedCornerShape(16.dp)) else Modifier),
        ) {
            if (card.isNotEmpty()) {
                // Alone it stands a row lower than over a line or a bar.
                val settled = settled(card.first().read to (undoes || card.size > 1))
                Box(settled.watches.fillMaxWidth()) { FullPart(card.first(), model, link, panels, onForecast, settled) }
            }
            // A report's full form is its panel, which its line opens.
            val report = (card.lastOrNull() as? Part.Report)?.takeIf { card.size == 2 }
            if (undoes) UndoBar(model, panels)
            else if (card.size > 1) NextLine(card, model, turns = report?.report?.ready == false, up = report == null) { if (report != null) report.of.openReport() else panels.tapLine(card) }
        }
    }
}

/** What he reads before he taps it: its amount, where a tap acts on it, or else what it is. X on Carbs needed hides it until well over its grams. */
internal val Part.read: Any get() = when (this) {
    is Part.Suggested -> this::class to suggestion.hundredths
    is Part.Carbs -> this::class to carbs.grams
    else -> this::class
}

/**
 * Whether [what] stands, and where, has been so for [SETTLES_MS]: a finger on its way to what was there before, the chart
 * included, does not tap what came. Deliver sends at once, and an X takes Carbs needed and its notification away.
 */
@Composable
internal fun settled(what: Any): Settled {
    val settled = remember { Settled() }
    DisposableEffect(what) { settled.restart(); onDispose {} }
    LaunchedEffect(what) { delay(SETTLES_MS); settled.stood = true }
    return settled
}

/** Asked at a tap, so nothing is drawn again for it. A tap counts from when its finger lands on what [watches], not from when it lifts. */
internal class Settled {
    var stood = false
    private var down = false
    private var landedBefore = false

    /** What stands is new. A finger already down is on its way to what was there before, however long it holds. */
    fun restart() {
        stood = false
        landedBefore = down
    }

    /** It reaches as far above a card as its X does. */
    val watches: Modifier = Modifier.layout { measurable, constraints ->
        val above = CARD_GAP.roundToPx()
        val placeable = measurable.measure(constraints.offset(vertical = above))
        layout(placeable.width, placeable.height - above) { placeable.place(0, -above) }
    }.pointerInput(this) {
        awaitPointerEventScope {
            while (true) {
                // Any finger, also one that joins another; until all are up and what they tapped has asked.
                val landing = awaitPointerEvent(PointerEventPass.Initial)
                down = true
                if (landing.changes.any { it.changedToDownIgnoreConsumed() } && !stood) landedBefore = true
                if (awaitPointerEvent(PointerEventPass.Final).changes.none { it.pressed }) {
                    down = false
                    landedBefore = false
                }
            }
        }
    }.padding(top = CARD_GAP)

    operator fun invoke() = stood && !landedBefore
}

private const val SETTLES_MS = 500L

/** The slot holds one thing in full over one line. */
private val FULL = 92.dp
private val LINE = 48.dp

/** One thing in full, with its own button and X, in the slot or the list. A round's X asks first. What opens a panel closes the list. Deliver goes dark where Bolus would. What cannot be taken back by a tap, Deliver, a round's Done and the X of Carbs needed, a suggestion and the offer, takes none until it has [settled]. */
@Composable
internal fun FullPart(
    part: Part, model: NowModel, link: NowLink, panels: NowPanels, onForecast: () -> Unit, settled: Settled,
) = Box(Modifier.fillMaxWidth().height(FULL)) {
    when (part) {
        is Part.Carbs -> {
            val c = part.carbs
            FigurePart("Carbs needed", c.grams.toString(), "g", close = "Dismiss", onClose = { if (settled()) link.dismiss(c) }) {
                Box(Modifier.weight(1f).padding(end = 8.dp)) { if (c.lowInMinutes != null) LowTag(c.lowInMinutes, onForecast) }
                LogButton(c, panels)
            }
        }
        is Part.Suggested -> {
            val s = part.suggestion
            FigurePart("Suggested bolus", NowModel.hundredths(s.hundredths), "U", close = "Dismiss", onClose = { if (settled()) link.dismiss(s) }) {
                Box(Modifier.weight(1f)) { if (s.stillNeeded != null) Needed(s.stillNeeded, onForecast) }
                DeliverButton(s, model.deliverable, panels, settled)
            }
        }
        is Part.Pending -> {
            val p = part.preBolus
            FigurePart("Pre-bolus", NowModel.hundredths(p.hundredths), "U", close = "End pre-bolus", onClose = { panels.endPreBolus(p) }) {
                Spacer(Modifier.weight(1f))
                Text(
                    sentAgo(model.preBolusMinutes, Strong.copy(fontSize = 15.sp)),
                    style = HarmonicType.Secondary.copy(fontSize = 13.sp),
                )
            }
        }
        is Part.GoingOut -> GoingOut(part)
        is Part.Extended -> ExtendedPart(part.bolus, model, stops = model.pump.connected) { if (settled()) panels.stop(part.bolus) }
        is Part.Offered -> OfferPart(part.of.name, part.of.offerNote, onStart = { panels.close(); part.of.openStart() }, onDismiss = { if (settled()) part.of.dismissOffer() })
        is Part.Round -> RoundPart(part.of.name, part.round, part.carbsAsked, onDone = { if (settled()) panels.roundDone(part.of) }, onEnd = part.of::askToEnd)
        is Part.Report -> ReportPart(part.of.name, part.report) { panels.close(); part.of.openReport() }
    }
}

/** A line's words: what it is, its figure, unless it has none, and how it stands; red with the warning mark when [low]. */
private class Line(val name: String, val figure: String?, val stands: AnnotatedString, val low: Boolean = false)

/** Each kind has its own. */
private fun Part.line(model: NowModel): Line = when (this) {
    is Part.Carbs -> Line("Carbs needed", "${carbs.grams} g", AnnotatedString(carbs.lowInMinutes?.let(::lowIn).orEmpty()), low = true)
    is Part.Pending -> Line("Pre-bolus", "${NowModel.hundredths(preBolus.hundredths)} U", sentAgo(model.preBolusMinutes))
    is Part.GoingOut -> Line("Bolus", "${NowModel.hundredths(hundredths)} U", AnnotatedString(going.word, SpanStyle(color = going.color)))
    is Part.Extended -> Line(EXTENDED_BOLUS, "${NowModel.thousandths(bolus.toComeMilliunits)} U", AnnotatedString("until ${NowModel.at12(bolus.untilMs, model.state)}"))
    is Part.Suggested -> Line("Suggested bolus", "${NowModel.hundredths(suggestion.hundredths)} U", AnnotatedString(""))
    is Part.Offered -> Line(of.name, TEST_TONIGHT, AnnotatedString(""))
    is Part.Round -> (round.notes.firstOrNull { it.warns } ?: round.brief).let { stands ->
        val words = stands?.let { if (it.warns) AnnotatedString(it.words, SpanStyle(color = it.tone.color)) else AnnotatedString(it.words) } ?: AnnotatedString("")
        if (round.along == null) Line(round.says, null, words) else Line(of.name, "Step ${round.number}", words)
    }
    is Part.Report -> Line(of.name, if (report.answered || !report.ready) "Report" else "Check report", AnnotatedString(if (report.ready) report.word else ""))
}

/**
 * The next most urgent of [card], in one line under a divider. Of two it says how the other stands, and a tap
 * swaps them, its chevron [up]; of more it counts those not in full, and a tap opens the list. While it [turns], a ring, it takes no tap.
 */
@Composable
private fun NextLine(card: List<Part>, model: NowModel, turns: Boolean, up: Boolean, onTap: () -> Unit) {
    val line = card[1].line(model)
    val more = card.size > 2
    val words = HarmonicType.Secondary.copy(fontSize = 14.sp, color = if (line.low) HarmonicColors.GlucoseLow else HarmonicColors.Meta)
    val figure = SpanStyle(color = if (line.low) HarmonicColors.GlucoseLow else HarmonicColors.Ink, fontWeight = if (line.low) FontWeight.SemiBold else FontWeight.Medium)
    Box(Modifier.fillMaxWidth().height(LINE).clip(RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)).clickable(enabled = !turns, role = Role.Button, onClick = onTap)) {
        HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
        Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (line.low) Icon(HarmonicIcons.Warn, contentDescription = null, tint = HarmonicColors.GlucoseLow, modifier = Modifier.padding(end = 5.dp).size(14.dp))
            // With large text the name is cut short, never the figure or how it stands.
            Row(Modifier.weight(1f)) {
                Text(
                    if (line.figure == null) line.name else "${line.name} ·", style = if (line.figure == null) words.merge(figure) else words,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                if (line.figure != null) Text(line.figure, style = words.merge(figure), maxLines = 1, modifier = Modifier.padding(start = 4.dp, end = 8.dp))
            }
            Text(
                if (more) buildAnnotatedString {
                    withStyle(figure) { append("${card.size - 1}") }
                    append(" more")
                } else line.stands,
                style = words, maxLines = 1, modifier = Modifier.padding(end = 8.dp),
            )
            if (turns) Ring(16.dp) else Box(if (more || !up) Modifier else Modifier.rotate(-90f)) { Chevron(16.dp) }
        }
    }
}

/** "Sent 18 min ago", its minutes the brighter. */
private fun sentAgo(minutes: Long, strong: SpanStyle = Strong) = buildAnnotatedString {
    append("Sent ")
    withStyle(strong) { append("$minutes min") }
    append(" ago")
}

private fun lowIn(minutes: Int) = "Low in $minutes min"

private val Going.color get() = if (this == Going.NoAnswer) HarmonicColors.Amber else HarmonicColors.Ink

/** The room above the slot, and between the list's cards. An X's target reaches up into it, clear of the button below the X. */
internal val CARD_GAP = 12.dp

/** The figure inside a card's small words. */
private val Strong = SpanStyle(color = HarmonicColors.Ink, fontWeight = FontWeight.SemiBold)

/** One thing in full that a figure leads, and what stands beside that, [beside]. */
@Composable
private fun FigurePart(label: String, amount: String, unit: String, close: String, onClose: () -> Unit, beside: @Composable RowScope.() -> Unit) =
    CardPart({ CardLabel(label) }, close, onClose) {
        Row(Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Amount(amount, unit, 28, 15, Modifier.padding(end = 10.dp), gap = 28)
            beside()
        }
    }

/** One thing in full: its [label] over its [content]; an X in the corner, read out as [close], unless that is null. */
@Composable
internal fun CardPart(label: @Composable () -> Unit, close: String?, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
            label()
            content()
        }
        // 48 dp that ends where the button begins, so neither can be tapped for the other.
        if (close != null) Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset(y = -CARD_GAP)
                .size(48.dp)
                .clickable(role = Role.Button, onClick = onClose),
        ) {
            Icon(
                HarmonicIcons.Close, contentDescription = close, tint = HarmonicColors.Meta,
                modifier = Modifier.align(Alignment.Center).offset(y = CARD_GAP - 4.dp).size(18.dp),
            )
        }
    }
}

@Composable
private fun CardLabel(text: String) = Text(text, style = HarmonicType.Secondary.copy(fontSize = 13.sp, lineHeight = 16.sp), maxLines = 1)

/** A card's button: shaped like the screen's others, and tinted, so Bolus stays the one filled button. */
@Composable
internal fun CardButton(text: String, kind: ButtonKind, enabled: Boolean, onClick: () -> Unit) = Button(
    onClick = onClick,
    enabled = enabled,
    modifier = Modifier.height(48.dp),
    shape = RoundedCornerShape(12.dp),
    colors = ButtonDefaults.buttonColors(
        containerColor = kind.container,
        contentColor = kind.content,
        disabledContainerColor = HarmonicColors.Rail,
        disabledContentColor = HarmonicColors.Meta,
    ),
    contentPadding = PaddingValues(horizontal = 22.dp),
) { Text(text, style = HarmonicType.Button.copy(fontSize = 16.sp), maxLines = 1) }

/** Log on Carbs needed: Log carbs with its grams in. */
@Composable
internal fun LogButton(carbs: CarbsNeeded, panels: NowPanels) = CardButton("Log", ButtonKind.Log, enabled = true) { panels.openLog(carbs) }

/** Deliver on a suggestion, dark unless [deliverable], taking no tap until it has [settled]. [alsoDismissed] on the Forecast page. */
@Composable
internal fun DeliverButton(suggestion: Suggestion, deliverable: Boolean, panels: NowPanels, settled: Settled, alsoDismissed: Boolean = false) =
    CardButton("Deliver", ButtonKind.Deliver, deliverable) { if (settled()) panels.deliver(suggestion, alsoDismissed) }

/** How soon he is low, a red tag with a warning mark. It opens the Forecast page. */
@Composable
private fun LowTag(minutes: Int, onForecast: () -> Unit) {
    Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clickable(role = Role.Button, onClick = onForecast), contentAlignment = Alignment.Center) {
        Row(
            Modifier.background(HarmonicColors.GlucoseLow.copy(alpha = 0.15f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(HarmonicIcons.Warn, contentDescription = null, tint = HarmonicColors.GlucoseLow, modifier = Modifier.size(13.dp))
            Text(
                lowIn(minutes),
                style = HarmonicType.Secondary.copy(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = HarmonicColors.GlucoseLow),
                modifier = Modifier.padding(start = 5.dp).weight(1f, fill = false),
            )
            Chevron(12.dp, HarmonicColors.GlucoseLow)
        }
    }
}

/** What the suggestion is part of, "of 0.90 U needed". It opens the Forecast page. */
@Composable
private fun Needed(hundredths: Int, onForecast: () -> Unit) {
    val small = HarmonicType.Secondary.copy(fontSize = 13.sp, lineHeight = 16.sp)
    Column(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clickable(role = Role.Button, onClick = onForecast), verticalArrangement = Arrangement.Center) {
        Text(
            buildAnnotatedString {
                append("of ")
                withStyle(Strong.copy(fontWeight = FontWeight.Normal)) { append("${NowModel.hundredths(hundredths)} U") }
            },
            style = small,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("needed", style = small)
            Chevron(12.dp)
        }
    }
}

/**
 * The bolus going out: its dose and what it is doing. While it is delivering, a bar that moves without
 * filling: the pump does not report how much is in until it is done.
 */
@Composable
private fun GoingOut(part: Part.GoingOut) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
        CardLabel("Bolus")
        Row(Modifier.padding(top = 2.dp).fillMaxWidth().heightIn(min = 38.dp), verticalAlignment = Alignment.CenterVertically) {
            Amount(NowModel.hundredths(part.hundredths), "U", 28, 15, gap = 28)
            Spacer(Modifier.weight(1f))
            Text(
                part.going.word,
                style = HarmonicType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = part.going.color),
            )
        }
        if (part.going == Going.Delivering) {
            Gliding(Modifier.padding(top = 6.dp).fillMaxWidth().height(8.dp))
        }
    }
}

private const val EXTENDED_BOLUS = "Extended bolus"

/** An extended bolus's later part (#324): what is still to come of it, until when, and Stop, one tap, while it [stops]. */
@Composable
private fun ExtendedPart(bolus: RunningExtended, model: NowModel, stops: Boolean, onStop: () -> Unit) = Box {
    FigureRow(EXTENDED_BOLUS, NowModel.thousandths(bolus.toComeMilliunits)) {
        Text("to come, until ${NowModel.at12(bolus.untilMs, model.state)}", style = HarmonicType.Secondary.copy(fontSize = 15.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (stops) Box(
        Modifier.align(Alignment.TopEnd).offset(y = -CARD_GAP / 2).height(48.dp).clickable(role = Role.Button, onClick = onStop).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text("Stop", style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold, color = HarmonicColors.GlucoseLow), maxLines = 1) }
}

/** An amount in units under its [label], with [beside] on its baseline side. */
@Composable
private fun FigureRow(label: String, amount: String, beside: @Composable () -> Unit) = Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
    CardLabel(label)
    Row(Modifier.padding(top = 2.dp).fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Amount(amount, "U", 28, 15, Modifier.padding(end = 8.dp), gap = 28)
        beside()
    }
}

/**
 * A segment a third of its track long, gliding right at one speed without a break: what leaves at the
 * right edge enters at the left in the same frame.
 */
@Composable
private fun Gliding(modifier: Modifier) {
    val at by rememberInfiniteTransition(label = "gliding").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_500, easing = LinearEasing), RepeatMode.Restart),
        label = "at",
    )
    Box(
        modifier.progressSemantics().clip(RoundedCornerShape(4.dp)).background(HarmonicColors.Rule).drawBehind {
            val segment = Size(size.width / 3, size.height)
            for (left in listOf(at * size.width, (at - 1) * size.width)) {
                drawRoundRect(HarmonicColors.Primary, Offset(left, 0f), segment, CornerRadius(size.height / 2))
            }
        },
    )
}

/** Whether an Undo bar takes the line's row. */
internal fun NowModel.undoes(panels: NowPanels) = panels.ended != null || logged != null

/** What he did last that Undo takes back: X on a pre-bolus, "Pre-bolus ended", or Done on a round, "15 g logged". */
@Composable
internal fun UndoBar(model: NowModel, panels: NowPanels) {
    val p = panels.ended
    if (p != null) UndoBar(
        "Pre-bolus ended", p,
        // Undo brings back the same pre-bolus, its 30 minutes still counted from when it was sent: none once they are up.
        onUndo = if (panels.model.state.nowMs - p.sentMs < PreBolus.LAPSES_AFTER_MS) panels::undoEnd else null,
        onOver = { panels.closeEnded(p) },
    ) else model.logged?.let { (words, round) -> UndoBar(words, round, round::undo, round::undoOver) }
}

/** [words] and Undo, for [NowPanels.UNDO_FOR_MS] from when the bar for [what] is first drawn. */
@Composable
internal fun UndoBar(words: String, what: Any, onUndo: (() -> Unit)?, onOver: () -> Unit) {
    LaunchedEffect(what) {
        delay(NowPanels.UNDO_FOR_MS)
        onOver()
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(LINE)
            .background(EndedBar, RoundedCornerShape(16.dp))
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(words, style = HarmonicType.Body.copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (onUndo != null) {
            TextButton(onClick = onUndo, modifier = Modifier.height(48.dp)) {
                Text("Undo", style = HarmonicType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = HarmonicColors.Primary))
            }
        }
    }
}

/** That bar, as `mockups/prebolus.py` draws it. */
private val EndedBar = Color(0xFF3A3430)

/**
 * The number and its arrow, or two amber dashes; then its age, or "No reading" and for how long. The whole of it is
 * one button opening [onDevices], its screen-reader action "Devices", drawn as before until pressed or focused.
 */
@Composable
private fun Reading(model: NowModel, onDevices: () -> Unit, modifier: Modifier) {
    Column(
        modifier.clickable(interactionSource = null, indication = BlockIndication, onClickLabel = "Devices", role = Role.Button, onClick = onDevices),
    ) { ReadingContent(model) }
}

@Composable
private fun ReadingContent(model: NowModel) {
    Row(Modifier.height(76.dp), verticalAlignment = Alignment.CenterVertically) {
        if (model.level == Level.None || model.number == null) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(2) { Box(Modifier.size(46.dp, 9.dp).background(HarmonicColors.Amber, RoundedCornerShape(5.dp))) }
            }
        } else {
            Text(
                model.number,
                style = HarmonicType.Title.copy(
                    // Dexcom's HIGH, ">400", leaves its arrow room beside On board.
                    fontSize = if (model.number.length > 3) 60.sp else 76.sp, lineHeight = 76.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.03).em,
                    color = model.numberColor, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
                ),
                // The font is taller than its 76 line, as in the design: centre it rather than clip.
                modifier = Modifier.wrapContentHeight(unbounded = true),
            )
            val turn = NowModel.arrowDegrees(model.latest?.trend)
            if (turn != null) {
                Spacer(Modifier.width(12.dp))
                Icon(NowIcons.Arrow, contentDescription = null, tint = model.arrowColor, modifier = Modifier.size(40.dp).rotate(turn + 45f))
            }
        }
    }
    val late = model.level == Level.Old || model.level == Level.None
    Text(
        if (model.level == Level.None) listOfNotNull(model.ageText, model.ageMinutes?.let { "$it min" }).joinToString(" · ") else model.ageText,
        style = HarmonicType.Secondary.copy(color = if (late) HarmonicColors.Amber else HarmonicColors.Meta),
        modifier = Modifier.padding(top = 4.dp),
    )
}

/**
 * Now's reading (gs2-now) and On board as buttons: a light tint behind each while pressed and a Primary outline while
 * focused, drawn just outside it, so the figures themselves never move.
 */
private object BlockIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = Node(interactionSource)
    override fun equals(other: Any?) = other === this
    override fun hashCode() = javaClass.hashCode()

    private val Pressed = HarmonicColors.Ink.copy(alpha = 0.08f)

    private class Node(private val source: InteractionSource) : Modifier.Node(), DrawModifierNode {
        private var pressed = false
        private var focused = false

        override fun onAttach() {
            coroutineScope.launch {
                var presses = 0
                var focuses = 0
                source.interactions.collect { i ->
                    when (i) {
                        is PressInteraction.Press -> presses++
                        is PressInteraction.Release, is PressInteraction.Cancel -> presses--
                        is FocusInteraction.Focus -> focuses++
                        is FocusInteraction.Unfocus -> focuses--
                    }
                    pressed = presses > 0
                    focused = focuses > 0
                    invalidateDraw()
                }
            }
        }

        override fun ContentDrawScope.draw() {
            val out = Offset(10.dp.toPx(), 6.dp.toPx())
            val box = Size(size.width + 2 * out.x, size.height + 2 * out.y)
            val corner = CornerRadius(12.dp.toPx())
            if (pressed) drawRoundRect(Pressed, -out, box, corner)
            drawContent()
            if (focused) drawRoundRect(HarmonicColors.Primary, -out, box, corner, style = Stroke(2.dp.toPx()))
        }
    }
}

/**
 * Insulin and carbs on board, beside the reading: the pump's figure and Harmonic's carbs. While the figure can be told apart, the
 * whole block is one button, [onTap]: [apart], the figure rolls over to bolus while basal slides out from under it and
 * carbs move down to make room, all at once.
 */
@Composable
private fun OnBoard(model: NowModel, apart: Boolean, onTap: () -> Unit) {
    val insulin = model.insulin
    val slide = animateFloatAsState(if (apart) 1f else 0f, tween(APART_MS), label = "apart")
    val tap = if (insulin == null) Modifier else Modifier
        .clickable(interactionSource = null, indication = BlockIndication, onClickLabel = if (apart) "Show total" else "Show bolus and basal", role = Role.Button, onClick = onTap)
        .semantics { stateDescription = if (apart) "Bolus and basal" else "Total" }
    // Closed it keeps the room it needs open, so the chart under it stays where it is.
    val room = if (insulin == null) Modifier else Modifier.heightIn(min = 100.dp).wrapContentHeight(Alignment.Top)
    Column(room.padding(top = 2.dp).width(112.dp).then(tap)) {
        Text("On board", style = HarmonicType.Label.copy(lineHeight = 14.sp), modifier = Modifier.height(18.dp), maxLines = 1)
        if (insulin == null) Held(HarmonicIcons.Drop, "Insulin", HarmonicColors.Primary, model.onBoard, "U")
        else {
            // Both are there only on the way from one to the other: what they share stands, and the rest rolls. A screen reader has the one it is on its way to.
            val total by remember { derivedStateOf { slide.value < 1f } }
            val parts by remember { derivedStateOf { slide.value > 0f } }
            val figure = NowModel.hundredths(insulin.bolus)
            val shared = figure.commonPrefixWith(model.onBoard.orEmpty()).length
            Held(HarmonicIcons.Drop, "Insulin", HarmonicColors.Primary) {
                Box {
                    if (total || !apart) Rolling(model.onBoard.orEmpty(), "U", shared, spoken = !apart) { slide.value }
                    // Its word is long: a row too wide for the block draws past it, whole.
                    if (parts || apart) Rolling(figure, "bolus", shared, spoken = apart, Modifier.wrapContentWidth(Alignment.Start, unbounded = true)) { slide.value - 1 }
                }
            }
            if (parts || apart) HeldBasal(insulin.basal, spoken = apart) { slide.value }
        }
        Held(HarmonicIcons.Carbs, "Carbs", HarmonicColors.Meal, model.carbsOnBoard?.toString(), "g")
    }
}

/** How long On board takes to open or close. */
private const val APART_MS = 300

/** One line of On board: its mark, read out as [name], and its figure; a dash while that is not known. */
@Composable
private fun Held(mark: ImageVector, name: String, tint: Color, value: String?, unit: String) = Held(mark, name, tint) {
    if (value != null) Amount(value, unit, 20, 13, gap = 20) else Amount("–", "", 20, 13, color = HarmonicColors.Meta)
}

@Composable
private fun Held(mark: ImageVector, name: String, tint: Color, figure: @Composable () -> Unit) {
    Row(Modifier.height(28.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(mark, contentDescription = name, tint = tint, modifier = Modifier.size(16.dp))
        figure()
    }
}

/**
 * One of two figures in one place, which give way to each other as a counter does, at full strength: its first [shared] characters
 * stand still, and the rest rolls down by [rolled] of its height: 0 is in place, 1 out of sight below and -1 above. The one coming
 * from above draws what they share. The rest rolls as one, so no third figure is ever made of the two. Not [spoken], a screen reader passes it by.
 */
@Composable
private fun Rolling(value: String, unit: String, shared: Int, spoken: Boolean, modifier: Modifier = Modifier, rolled: () -> Float) {
    var laid by remember { mutableStateOf<TextLayoutResult?>(null) }
    val roll = Modifier.drawWithContent {
        val text = laid
        if (rolled() == 0f || text == null) return@drawWithContent drawContent()
        val split = text.getHorizontalPosition(shared, usePrimaryDirection = true)
        // Just over the digits and just under them, so that one follows close on the other.
        val em = 20.sp.toPx()
        val top = text.firstBaseline - 0.78f * em
        val bottom = text.firstBaseline + 0.04f * em
        if (rolled() < 0f && rolled() > -1f) clipRect(right = split) { this@drawWithContent.drawContent() }
        clipRect(split, top, size.width, bottom) { translate(top = rolled() * (bottom - top)) { this@drawWithContent.drawContent() } }
    }
    Amount(value, unit, 20, 13, modifier.then(roll).then(if (spoken) Modifier else Modifier.clearAndSetSemantics {}), gap = 20) { laid = it }
}

/**
 * Basal on board, in [hundredths], under the bolus line: its digits stand under the digits there and its sign hangs to their left.
 * At 0 of [slide] it takes no room, hidden behind the bolus line, and at 1 it stands in full under it. On the way it shows only under that line.
 */
@Composable
private fun HeldBasal(hundredths: Int, spoken: Boolean, slide: () -> Float) {
    val sign = if (hundredths < 0) "\u2212" else if (hundredths > 0) "+" else ""
    val figure = NowModel.hundredths(abs(hundredths))
    Box(
        Modifier
            .drawWithContent { clipRect(-size.width, 0f, 2 * size.width, 2 * 24.dp.toPx()) { this@drawWithContent.drawContent() } }
            .layout { measurable, constraints ->
                val row = measurable.measure(constraints)
                val room = (row.height * slide()).roundToInt()
                layout(row.width, room) { row.place(0, room - row.height) }
            }
            // Not cut to its row as it fades: its words can draw past it.
            .graphicsLayer { alpha = slide(); compositingStrategy = CompositingStrategy.ModulateAlpha }
            .height(24.dp).padding(start = 24.dp).wrapContentHeight(Alignment.Top, unbounded = true)
            // A row of its own to a screen reader, as the others are, and not part of the button's words.
            .semantics(mergeDescendants = spoken) {}
            .clearAndSetSemantics { if (spoken) text = AnnotatedString("$sign$figure basal") },
    ) {
        Box(Modifier.width(0.dp).wrapContentWidth(Alignment.End, unbounded = true)) { Amount(sign, "", 20, 13) }
        Amount(figure, "basal", 20, 13, Modifier.wrapContentWidth(Alignment.Start, unbounded = true), gap = 20)
    }
}

/** In On board's place while the pump is not connected; a tap opens Devices to connect it. */
@Composable
private fun NotConnected(onDevices: () -> Unit) {
    Row(
        Modifier.padding(top = 14.dp).heightIn(min = 52.dp).clickable(role = Role.Button, onClick = onDevices),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            "Pump not connected",
            style = HarmonicType.Body.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = HarmonicColors.Amber),
            modifier = Modifier.width(84.dp),
        )
        Chevron(20.dp, HarmonicColors.Amber)
    }
}

/** 3h, 6h, 12h and 24h: a slim strip tight under the chart's times. Each is a 48 dp target, which reaches up over the times. */
@Composable
private fun HoursPicker(hours: Int, onPick: (Int) -> Unit) {
    Row(
        Modifier
            .height(36.dp)
            .wrapContentHeight(Alignment.Bottom, unbounded = true)
            .height(48.dp)
            .drawBehind {
                val strip = 30.dp.toPx()
                drawRoundRect(HarmonicColors.Surface, Offset(0f, size.height - strip), Size(size.width, strip), CornerRadius(10.dp.toPx()))
            }
            .padding(horizontal = 3.dp)
            .selectableGroup(),
    ) {
        for (h in HOURS) {
            val on = h == hours
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .selectable(selected = on, onClick = { onPick(h) }, role = Role.Tab)
                    .padding(top = 21.dp, bottom = 3.dp)
                    .background(if (on) HarmonicColors.Rule else Color.Transparent, RoundedCornerShape(7.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text("${h}h", style = HarmonicType.Secondary.copy(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = if (on) HarmonicColors.Ink else HarmonicColors.Meta))
            }
        }
    }
}

/** An answer being worked out, turning. It costs processor time while it turns: only for a first answer. */
@Composable
internal fun Ring(size: Dp) =
    CircularProgressIndicator(Modifier.size(size), color = HarmonicColors.Meta, trackColor = HarmonicColors.Rule, strokeWidth = 2.dp)

@Composable
internal fun Chevron(size: Dp, tint: Color = HarmonicColors.Meta) = Icon(HarmonicIcons.Next, contentDescription = null, tint = tint, modifier = Modifier.size(size))

/** One figure: its label over its value, with its [unit] unless it is empty; nothing when there is none. */
@Composable
internal fun Figure(label: String, value: String?, unit: String, modifier: Modifier, color: Color = HarmonicColors.Ink) {
    Column(modifier) {
        Text(label, style = HarmonicType.Label, maxLines = 1)
        if (value != null) Amount(value, unit, 17, 13, Modifier.padding(top = 2.dp), color)
    }
}

/** A number with its unit after it, smaller and grey, a space of [gap] sp type between them; no unit when it is empty. */
@Composable
internal fun Amount(value: String, unit: String, size: Int, unitSize: Int, modifier: Modifier = Modifier, color: Color = HarmonicColors.Ink, gap: Int = unitSize, onLayout: (TextLayoutResult) -> Unit = {}) {
    Text(
        buildAnnotatedString {
            append(value)
            if (unit.isNotEmpty()) {
                withStyle(SpanStyle(fontSize = gap.sp)) { append(" ") }
                withStyle(SpanStyle(fontSize = unitSize.sp, fontWeight = FontWeight.Normal, color = HarmonicColors.Meta)) { append(unit) }
            }
        },
        style = HarmonicType.Body.copy(fontSize = size.sp, fontWeight = FontWeight.SemiBold, color = color),
        modifier = modifier,
        maxLines = 1,
        onTextLayout = onLayout,
    )
}

/**
 * Bolus and Log carbs, with Meal between them (#419) once SparkyFitness is set up, while nothing else is under way. Bolus becomes Cancel bolus while a bolus runs and Check again while one
 * has no answer. It is dark and cannot be tapped with the pump not connected, with ControlX2's
 * insulin delivery actions off, or while a bolus is still being sent; Cancel bolus is dark while
 * one is being canceled.
 */
@Composable
private fun Actions(model: NowModel, panels: NowPanels) {
    val s = model.state
    val round = model.round?.round
    val three = panels.meal.offered && (model.offer == Offer.Bolus || model.offer == Offer.Sending) && s.preBolus == null && round == null
    Row(
        Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(if (three) 8.dp else 12.dp),
    ) {
        if (three) {
            // As wide as their words need.
            HarmonicButton("Bolus", onClick = panels::openBolus, icon = HarmonicIcons.Drop, enabled = model.deliverable, modifier = Modifier.weight(92f), small = true)
            HarmonicButton("Meal", onClick = { panels.openMealOnNow() }, kind = ButtonKind.Secondary, icon = HarmonicIcons.Meal, modifier = Modifier.weight(86f), small = true)
            HarmonicButton("Log carbs", onClick = panels::openLog, kind = ButtonKind.Secondary, icon = HarmonicIcons.Carbs, iconTint = HarmonicColors.Meal, modifier = Modifier.weight(126f), small = true)
            return@Row
        }
        val wide = Modifier.weight(1f)
        when (model.offer) {
            Offer.Bolus, Offer.Sending -> HarmonicButton(
                if (s.preBolus != null) "Finish" else "Bolus", onClick = panels::openBolus, icon = HarmonicIcons.Drop,
                enabled = model.deliverable, modifier = wide, note = ENDS_ROUND.takeIf { round?.bolusEnds == true },
            )
            Offer.CancelBolus, Offer.Canceling -> CancelBolus(model, panels, wide)
            Offer.CheckAgain ->
                HarmonicButton("Check again", onClick = { panels.check(s.bolus!!) }, modifier = wide)
        }
        HarmonicButton(
            "Log carbs", onClick = panels::openLog, kind = ButtonKind.Secondary,
            icon = HarmonicIcons.Carbs, iconTint = HarmonicColors.Meal, modifier = wide, note = ENDS_ROUND.takeIf { round?.running == true },
        )
    }
}

/** Below, and on the bolus's card in the list, which covers the one below. */
@Composable
internal fun CancelBolus(model: NowModel, panels: NowPanels, modifier: Modifier) = HarmonicButton(
    "Cancel bolus", onClick = { panels.cancel(model.state.bolus!!) }, kind = ButtonKind.StopTinted, icon = HarmonicIcons.Close,
    enabled = model.offer == Offer.CancelBolus, modifier = modifier,
)

/**
 * Moves Now's clock, and reads the bolus in progress again, each second while the app is in front.
 * The app's one clock: every screen that shows an age reads [NowState.nowMs] and runs this.
 */
@Composable
internal fun KeepNowCurrent(link: NowLink) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(link, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                link.refresh()
                delay(1_000)
            }
        }
    }
}
