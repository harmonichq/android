package com.harmonichq.ui.now

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.TopBar
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.harmonichq.ui.pump.PumpLink
import kotlinx.coroutines.delay

/** The chart's hours. */
private val HOURS = listOf(3, 6, 12, 24)

/**
 * Now: the reading with its arrow and age, the chart, insulin on board, the last bolus and
 * the basal rate, the card or the Forecast row, then Bolus and Log carbs side by side. On board, the last bolus, the basal
 * rate and the connection are [pump]'s, as the Devices tab reads them. [panels] opens Bolus and
 * Log carbs over it, and over the tabs. The reading and "Pump not connected" each open the Devices
 * tab, [onDevices]. The Forecast row, and the card's "Low in" and "needed", open the Forecast page, [onForecast] (#166).
 */
@Composable
internal fun NowPage(link: NowLink, pump: PumpLink, panels: NowPanels, onSettings: () -> Unit, onDevices: () -> Unit, onForecast: () -> Unit) {
    // While the app is in front, as the Devices tab reads; not in the background. The clock and the
    // bolus in progress each second, the pump's values each minute.
    KeepNowCurrent(link)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(pump, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                pump.refresh(profile = false)
                delay(60_000)
            }
        }
    }
    // The clock moves each second; the page is built again only when something it draws changes.
    val model by remember(link, pump) { derivedStateOf(NowModel.Drawn) { NowModel(link.state, pump.status) } }
    var hours by rememberSaveable { mutableIntStateOf(3) }
    Column(Modifier.fillMaxSize()) {
        TopBar("Now", onSettings)
        Box(Modifier.weight(1f)) {
            Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                Reading(model, onDevices)
                GlucoseChart(model, hours, Modifier.padding(top = 8.dp).fillMaxWidth().weight(1f))
                HoursPicker(hours) { hours = it }
                if (model.pump.connected) InsulinRow(model) else NotConnected(onDevices)
                if (model.card.isEmpty()) ForecastRow(model.forecast, onForecast) else NowCard(model, link, panels, onForecast)
            }
            panels.ended?.let { Ended(it, panels, Modifier.align(Alignment.BottomCenter)) }
        }
        Actions(model, panels)
    }
}

/**
 * The one card on Now, there only while something is asked of him or under way (docs/design/now.md):
 * [NowModel.card]'s parts, a divider between them. Deliver goes dark where Bolus would.
 */
@Composable
private fun NowCard(model: NowModel, link: NowLink, panels: NowPanels, onForecast: () -> Unit) {
    Column(Modifier.padding(top = CARD_GAP).fillMaxWidth().background(HarmonicColors.Surface, RoundedCornerShape(16.dp))) {
        model.card.forEachIndexed { i, part ->
            if (i > 0) HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
            when (part) {
                is Part.Carbs -> {
                    val c = part.carbs
                    CardPart("Carbs needed", c.grams.toString(), "g", lowest = c.lowest, close = "Dismiss", onClose = { link.dismiss(c) }) {
                        Box(Modifier.weight(1f)) { if (c.lowInMinutes != null) LowTag(c.lowInMinutes, onForecast) }
                        CardButton("Log", ButtonKind.MealTinted, enabled = true) { panels.openLog(c) }
                    }
                }
                is Part.Suggested -> {
                    val s = part.suggestion
                    CardPart("Suggested bolus", NowModel.hundredths(s.hundredths), "U", lowest = s.lowest, close = "Dismiss", onClose = { link.dismiss(s) }) {
                        Box(Modifier.weight(1f)) { if (s.stillNeeded != null) Needed(s.stillNeeded, onForecast) }
                        CardButton("Deliver", ButtonKind.Tinted, model.deliverable) { panels.deliver(s) }
                    }
                }
                is Part.Pending -> {
                    val p = part.preBolus
                    CardPart("Pre-bolus", NowModel.hundredths(p.hundredths), "U", close = "End pre-bolus", onClose = { panels.endPreBolus(p) }) {
                        Spacer(Modifier.weight(1f))
                        Text(
                            buildAnnotatedString {
                                append("Sent ")
                                withStyle(Strong.copy(fontSize = 15.sp)) { append("${model.preBolusMinutes} min") }
                                append(" ago")
                            },
                            style = HarmonicType.Secondary.copy(fontSize = 13.sp),
                        )
                    }
                }
                is Part.GoingOut -> GoingOut(part)
            }
        }
    }
}

/** The room above the card. An X's target reaches up into it, clear of the button below the X. */
private val CARD_GAP = 12.dp

/** The figure inside a card's small words. */
private val Strong = SpanStyle(color = HarmonicColors.Ink, fontWeight = FontWeight.SemiBold)

/**
 * One part of the card: its label, with [lowest] beside it, over its leading figure and what stands beside
 * that, [beside]; an X in the corner, read out as [close].
 */
@Composable
private fun CardPart(label: String, amount: String, unit: String, close: String, onClose: () -> Unit, lowest: Int? = null, beside: @Composable RowScope.() -> Unit) {
    Box {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp)) {
            Row(Modifier.padding(end = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CardLabel(label)
                if (lowest != null) {
                    Text(
                        buildAnnotatedString {
                            append("Lowest ")
                            withStyle(Strong) { append(mgdlText(lowest)) }
                            append(" mg/dL")
                        },
                        style = HarmonicType.Secondary.copy(fontSize = 13.sp, lineHeight = 16.sp),
                        maxLines = 1,
                    )
                }
            }
            Row(Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Amount(amount, unit, 28, 15, Modifier.padding(end = 10.dp))
                beside()
            }
        }
        // 48 dp that ends where the button begins, so neither can be tapped for the other.
        Box(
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
private fun CardButton(text: String, kind: ButtonKind, enabled: Boolean, onClick: () -> Unit) = Button(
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
                "Low in $minutes min",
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
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp)) {
        CardLabel("Bolus")
        Row(Modifier.padding(top = 4.dp).fillMaxWidth().heightIn(min = 38.dp), verticalAlignment = Alignment.CenterVertically) {
            Amount(NowModel.hundredths(part.hundredths), "U", 28, 15)
            Spacer(Modifier.weight(1f))
            Text(
                part.going.word,
                style = HarmonicType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (part.going == Going.NoAnswer) HarmonicColors.Amber else HarmonicColors.Ink),
            )
        }
        if (part.going == Going.Delivering) {
            LinearProgressIndicator(Modifier.padding(top = 6.dp).fillMaxWidth().height(8.dp), color = HarmonicColors.Primary, trackColor = HarmonicColors.Rule)
        }
    }
}

/** X left this bar above the buttons: "Pre-bolus ended" and Undo, for [NowPanels.UNDO_FOR_MS]. */
@Composable
private fun Ended(p: PreBolus, panels: NowPanels, modifier: Modifier) {
    LaunchedEffect(p) {
        delay(NowPanels.UNDO_FOR_MS)
        panels.closeEnded(p)
    }
    Row(
        modifier
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .fillMaxWidth()
            .height(52.dp)
            .background(EndedBar, RoundedCornerShape(12.dp))
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Pre-bolus ended", style = HarmonicType.Body.copy(fontSize = 15.sp), modifier = Modifier.weight(1f))
        // Undo brings back the same pre-bolus, its 30 minutes still counted from when it was sent: none once they are up.
        if (panels.model.state.nowMs - p.sentMs < PreBolus.LAPSES_AFTER_MS) {
            TextButton(onClick = panels::undoEnd, modifier = Modifier.height(48.dp)) {
                Text("Undo", style = HarmonicType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = HarmonicColors.Primary))
            }
        }
    }
}

/** The "Pre-bolus ended" bar, as `mockups/prebolus.py` draws it. */
private val EndedBar = Color(0xFF3A3430)

/**
 * The number and its arrow, or two amber dashes; then its age, or "No reading". The whole of it is
 * one button opening [onDevices], its screen-reader action "Devices", drawn as before until pressed or focused.
 */
@Composable
private fun Reading(model: NowModel, onDevices: () -> Unit) {
    Column(
        Modifier.clickable(interactionSource = null, indication = ReadingIndication, onClickLabel = "Devices", role = Role.Button, onClick = onDevices),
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
                    fontSize = 76.sp, lineHeight = 76.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.03).em,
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
        model.ageText,
        style = HarmonicType.Secondary.copy(color = if (late) HarmonicColors.Amber else HarmonicColors.Meta),
        modifier = Modifier.padding(top = 4.dp),
    )
}

/**
 * Now's reading as a button (gs2-now): a light tint behind it while pressed and a Primary outline while
 * focused, each drawn just outside it, so the reading itself never moves.
 */
private object ReadingIndication : IndicationNodeFactory {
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

/** 3h, 6h, 12h and 24h. */
@Composable
private fun HoursPicker(hours: Int, onPick: (Int) -> Unit) {
    Row(
        Modifier
            .padding(top = 10.dp)
            .fillMaxWidth()
            .background(HarmonicColors.Surface, RoundedCornerShape(12.dp))
            .padding(3.dp)
            .selectableGroup(),
    ) {
        for (h in HOURS) {
            val on = h == hours
            Box(
                Modifier
                    .weight(1f)
                    .height(34.dp)
                    .background(if (on) HarmonicColors.Rule else Color.Transparent, RoundedCornerShape(9.dp))
                    .selectable(selected = on, onClick = { onPick(h) }, role = Role.Tab),
                contentAlignment = Alignment.Center,
            ) {
                Text("${h}h", style = HarmonicType.Secondary.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (on) HarmonicColors.Ink else HarmonicColors.Meta))
            }
        }
    }
}

/** On board, the last bolus and the basal rate. */
@Composable
private fun InsulinRow(model: NowModel) {
    val s = model.pump
    val cells = listOfNotNull(
        Cell("On board", s.onBoard?.let { NowModel.decimal(it, 2) }.orEmpty(), "U"),
        model.bolusCell,
        Cell("Basal", s.basal?.let { NowModel.decimal(it, 2) }.orEmpty(), "U/h"),
    )
    Row(
        Modifier
            .padding(top = 14.dp)
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .background(HarmonicColors.Surface, RoundedCornerShape(16.dp)),
    ) {
        cells.forEachIndexed { i, c ->
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(HarmonicColors.Rule))
            // As in the design, a cell is never narrower than its words: the bolus's fits them.
            val width = if (c === model.bolusCell) Modifier.width(IntrinsicSize.Max) else Modifier.weight(1f)
            Column(width.padding(12.dp)) {
                Text(c.label, style = HarmonicType.Label, maxLines = 1)
                Text(
                    buildAnnotatedString {
                        append(c.value)
                        // Before the pump has reported a value, its unit does not stand alone.
                        if (c.value.isNotEmpty()) {
                            withStyle(SpanStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, color = HarmonicColors.Meta)) { append(" ${c.unit}") }
                        }
                    },
                    style = HarmonicType.Body.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.padding(top = 3.dp),
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * The Forecast row (#166, #177), where the card stands while it has a part: what is suggested, Lowest and
 * Carbs on board; "Paused"; "No answer"; or a turning ring while the first answer is worked
 * out. It opens the Forecast page, and has no button.
 */
@Composable
private fun ForecastRow(o: ForecastNow, onForecast: () -> Unit) {
    Row(
        Modifier
            .padding(top = 12.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(HarmonicColors.Surface)
            .clickable(role = Role.Button, onClick = onForecast)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (o) {
            is ForecastNow.Answer -> {
                val (value, unit) = when {
                    o.carbsNeeded > 0 -> o.carbsNeeded.toString() to "g carbs"
                    o.suggested > 0 -> NowModel.hundredths(o.suggested) to "U"
                    else -> "No bolus" to ""
                }
                Figure("Forecast", value, unit, Modifier.weight(0.95f))
                Figure("Lowest", o.lowest?.let(::mgdlText), "mg/dL", Modifier.weight(1f))
                Figure("Carbs on board", o.carbsOnBoard?.toString(), "g", Modifier.weight(1.05f))
            }
            is ForecastNow.Paused -> Figure("Forecast", "Paused", "", Modifier.weight(1f), HarmonicColors.Meta)
            is ForecastNow.NoAnswer -> Figure("Forecast", "No answer", "", Modifier.weight(1f), HarmonicColors.Amber)
            ForecastNow.Working -> Column(Modifier.weight(1f)) {
                Text("Forecast", style = HarmonicType.Label)
                Box(Modifier.padding(top = 2.dp).height(21.dp), contentAlignment = Alignment.Center) { Ring(16.dp) }
            }
        }
        Chevron()
    }
}

/** An answer being worked out, turning. It costs processor time while it turns: only for a first answer. */
@Composable
internal fun Ring(size: Dp) =
    CircularProgressIndicator(Modifier.size(size), color = HarmonicColors.Meta, trackColor = HarmonicColors.Rule, strokeWidth = 2.dp)

@Composable
private fun Chevron(size: Dp = 18.dp, tint: Color = HarmonicColors.Meta) = Icon(HarmonicIcons.Next, contentDescription = null, tint = tint, modifier = Modifier.size(size))

/** One figure: its label over its value, with its [unit] unless it is empty; nothing when there is none. */
@Composable
internal fun Figure(label: String, value: String?, unit: String, modifier: Modifier, color: Color = HarmonicColors.Ink) {
    Column(modifier) {
        Text(label, style = HarmonicType.Label, maxLines = 1)
        if (value != null) Amount(value, unit, 17, 13, Modifier.padding(top = 2.dp), color)
    }
}

/** A number with its unit after it, smaller and grey; no unit when it is empty. */
@Composable
internal fun Amount(value: String, unit: String, size: Int, unitSize: Int, modifier: Modifier = Modifier, color: Color = HarmonicColors.Ink) {
    Text(
        buildAnnotatedString {
            append(value)
            if (unit.isNotEmpty()) withStyle(SpanStyle(fontSize = unitSize.sp, fontWeight = FontWeight.Normal, color = HarmonicColors.Meta)) { append(" $unit") }
        },
        style = HarmonicType.Body.copy(fontSize = size.sp, fontWeight = FontWeight.SemiBold, color = color),
        modifier = modifier,
        maxLines = 1,
    )
}

/** In the insulin row's place while the pump is not connected; a tap opens the Devices tab to connect it. */
@Composable
private fun NotConnected(onDevices: () -> Unit) {
    Row(
        Modifier
            .padding(top = 14.dp)
            .fillMaxWidth()
            .height(66.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(HarmonicColors.Surface)
            .clickable(role = Role.Button, onClick = onDevices)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(NowIcons.Unlink, contentDescription = null, tint = HarmonicColors.Amber, modifier = Modifier.size(22.dp))
        Text("Pump not connected", style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium, color = HarmonicColors.Amber))
    }
}

/**
 * Bolus and Log carbs. Bolus becomes Cancel bolus while a bolus runs and Check again while one
 * has no answer. It is dark and cannot be tapped with the pump not connected, with ControlX2's
 * insulin delivery actions off, or while a bolus is still being sent; Cancel bolus is dark while
 * one is being canceled.
 */
@Composable
private fun Actions(model: NowModel, panels: NowPanels) {
    val s = model.state
    Row(
        Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val wide = Modifier.weight(1f)
        when (model.offer) {
            Offer.Bolus, Offer.Sending -> HarmonicButton(
                if (s.preBolus != null) "Finish" else "Bolus", onClick = panels::openBolus, icon = HarmonicIcons.Drop,
                enabled = model.offer == Offer.Bolus && model.pump.connected && s.bolusAllowed, modifier = wide,
            )
            Offer.CancelBolus, Offer.Canceling -> HarmonicButton(
                "Cancel bolus", onClick = { panels.cancel(s.bolus!!) }, kind = ButtonKind.Stop, icon = HarmonicIcons.Close,
                enabled = model.offer == Offer.CancelBolus, modifier = wide,
            )
            Offer.CheckAgain ->
                HarmonicButton("Check again", onClick = { panels.check(s.bolus!!) }, modifier = wide)
        }
        HarmonicButton(
            "Log carbs", onClick = panels::openLog, kind = ButtonKind.Secondary,
            icon = HarmonicIcons.Carbs, iconTint = HarmonicColors.Meal, modifier = wide,
        )
    }
}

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
