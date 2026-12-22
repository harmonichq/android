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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material3.IconButton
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
 * the basal rate, then Bolus and Log carbs side by side. On board, the last bolus, the basal
 * rate and the connection are [pump]'s, as the Devices tab reads them. [panels] opens Bolus and
 * Log carbs over it, and over the tabs. The reading and "Pump not connected" each open the Devices
 * tab, [onDevices]. The Forecast row, and the cards' figures, open the Forecast page, [onForecast] (#166).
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
                when (val u = model.under) {
                    is Under.Pending -> PreBolusCard(u.preBolus, model, panels)
                    is Under.Carbs -> CarbsCard(u.carbs, link, panels, onForecast)
                    is Under.Suggested -> SuggestionCard(u.suggestion, model.deliverable, link, panels, onForecast)
                    is Under.Row -> ForecastRow(u.forecast, onForecast)
                }
            }
            panels.ended?.let { Ended(it, panels, Modifier.align(Alignment.BottomCenter)) }
        }
        Actions(model, panels)
    }
}

/**
 * The pending pre-bolus (#54), where the Suggested card sits and in its type: "Pre-bolus · 3.08 U ·
 * 2:15 PM" over the minutes since it was sent, and X, which ends it.
 */
@Composable
private fun PreBolusCard(p: PreBolus, model: NowModel, panels: NowPanels) {
    Row(
        Modifier
            .padding(top = 12.dp)
            .fillMaxWidth()
            .height(72.dp)
            .background(HarmonicColors.NavIndicator, RoundedCornerShape(16.dp))
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "Pre-bolus · ${NowModel.hundredths(p.hundredths)} U · ${NowModel.at12(p.sentMs, model.state)}",
                style = HarmonicType.Secondary.copy(fontSize = 13.sp, color = HarmonicColors.Primary),
            )
            Amount(model.preBolusMinutes.toString(), "min", 22, 15, Modifier.padding(top = 2.dp))
        }
        IconButton(onClick = { panels.endPreBolus(p) }, modifier = Modifier.size(48.dp)) {
            Icon(HarmonicIcons.Close, contentDescription = "End pre-bolus", tint = HarmonicColors.Primary, modifier = Modifier.size(22.dp))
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

/** On board, the last bolus or the bolus in progress, and the basal rate. */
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
                Text(c.label, style = HarmonicType.Label.copy(color = c.labelColor), maxLines = 1)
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
 * The suggested bolus, under the insulin row while one is live: "Suggested" over its units,
 * Dismiss (an X) and Deliver, tinted so Bolus stays the screen's one filled button; under them
 * Lowest and Still needed. Deliver goes dark where Bolus would.
 */
@Composable
private fun SuggestionCard(s: Suggestion, deliverable: Boolean, link: NowLink, panels: NowPanels, onForecast: () -> Unit) = AdviceCard(
    title = "Suggested", amount = NowModel.hundredths(s.hundredths), unit = "U",
    onDismiss = { link.dismiss(s) }, action = "Deliver", kind = ButtonKind.Tinted, enabled = deliverable, onAction = { panels.deliver(s) }, onForecast = onForecast,
) {
    Figure("Lowest", s.lowest?.toString(), "mg/dL", Modifier.weight(1f))
    Figure("Still needed", s.stillNeeded?.let(NowModel::hundredths), "U", Modifier.weight(1f))
}

/**
 * Carbs needed, in the Suggested card's place and shape: "Carbs needed" over oref0's grams,
 * Dismiss and Log, teal, which opens Log carbs with the grams in; under them Heading to and Low in.
 */
@Composable
private fun CarbsCard(c: CarbsNeeded, link: NowLink, panels: NowPanels, onForecast: () -> Unit) = AdviceCard(
    title = "Carbs needed", amount = c.grams.toString(), unit = "g",
    onDismiss = { link.dismiss(c) }, action = "Log", kind = ButtonKind.MealTinted, enabled = true, onAction = { panels.openLog(c) }, onForecast = onForecast,
) {
    Figure("Heading to", c.headingTo?.toString(), "mg/dL", Modifier.weight(1f))
    Figure("Low in", c.lowInMinutes?.toString(), "min", Modifier.weight(1f))
}

/**
 * The Forecast row (#166, #177), where a card stands while one is live: what is suggested, Lowest and
 * oref0's Carbs on board; "Paused"; "No answer"; or a turning ring while the first answer is worked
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
                Figure("Lowest", o.lowest?.toString(), "mg/dL", Modifier.weight(1f))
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
private fun Chevron() = Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(18.dp))

/**
 * A live card under the insulin row: its title over the amount, Dismiss (an X) and its action; its
 * figures beneath, which open the Forecast page.
 */
@Composable
private fun AdviceCard(
    title: String,
    amount: String,
    unit: String,
    onDismiss: () -> Unit,
    action: String,
    kind: ButtonKind,
    enabled: Boolean,
    onAction: () -> Unit,
    onForecast: () -> Unit,
    figures: @Composable RowScope.() -> Unit,
) {
    Column(
        Modifier
            .padding(top = 12.dp)
            .fillMaxWidth()
            .background(HarmonicColors.Surface, RoundedCornerShape(16.dp))
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = HarmonicType.Secondary.copy(fontSize = 13.sp))
                Amount(amount, unit, 22, 15, Modifier.padding(top = 2.dp))
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                Icon(HarmonicIcons.Close, contentDescription = "Dismiss", tint = HarmonicColors.Meta, modifier = Modifier.size(22.dp))
            }
            Button(
                onClick = onAction,
                enabled = enabled,
                modifier = Modifier.height(48.dp),
                shape = RoundedCornerShape(24.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = kind.container,
                    contentColor = kind.content,
                    disabledContainerColor = HarmonicColors.Rail,
                    disabledContentColor = HarmonicColors.Meta,
                ),
                contentPadding = PaddingValues(horizontal = 20.dp),
            ) { Text(action, style = HarmonicType.Button, maxLines = 1) }
        }
        HorizontalDivider(Modifier.padding(top = 10.dp, end = 8.dp), thickness = 1.dp, color = HarmonicColors.Rule)
        Row(
            Modifier.clickable(role = Role.Button, onClick = onForecast).padding(top = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            figures()
            Chevron()
        }
    }
}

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
