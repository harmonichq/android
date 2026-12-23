package com.harmonichq.ui.tuning

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicPanel
import com.harmonichq.ui.components.Segments
import com.harmonichq.ui.insights.Better
import com.harmonichq.ui.insights.Estimate
import com.harmonichq.ui.insights.InsightsLink
import com.harmonichq.ui.insights.InsightsModel
import com.harmonichq.ui.insights.ReportBand
import com.harmonichq.ui.insights.TuningLink
import com.harmonichq.ui.insights.format
import com.harmonichq.ui.insights.withNight
import com.harmonichq.ui.now.Figure
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.NowModel
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Which of the overnight basal round's panels is up: the start panel or the report. */
@Stable
class OvernightPanels {
    internal enum class Panel { Start, Report }

    internal var up by mutableStateOf<Panel?>(null)
        private set
    /** Carbs eaten, No or Yes; null until he says. */
    internal var carbsEaten by mutableStateOf<Boolean?>(null)
    /** Whether the report has the row for Control-IQ: not when it was on as the report opened. */
    internal var turnOn by mutableStateOf(false)
        private set

    /** The start panel. Start on the offer, and on its notification, calls this: nothing else can start a round. */
    fun openStart() { up = Panel.Start }

    internal fun openReport(state: OvernightState) {
        carbsEaten = null
        turnOn = state.round != null
        up = Panel.Report
    }

    internal fun close() { up = null }
}

/** The start panel and the report, sliding up over everything. [onStarted] opens Now. */
@Composable
internal fun BoxScope.OvernightPanelHost(panels: OvernightPanels, link: OvernightLink, insights: InsightsLink, tuning: TuningLink, now: NowLink, pump: PumpLink, onStarted: () -> Unit) {
    // The panel leaving keeps drawing while it slides away.
    var shown by remember { mutableStateOf<OvernightPanels.Panel?>(null) }
    if (panels.up != null) shown = panels.up
    var report by remember { mutableStateOf<OvernightReport?>(null) }
    link.state.report?.takeIf { it.ready }?.let { report = it }
    HarmonicPanel(visible = panels.up != null, title = OVERNIGHT_BASAL, onClose = panels::close) {
        // Large text can be taller than the screen.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            when (shown) {
                OvernightPanels.Panel.Start -> StartNight(panels, link, pump, onStarted)
                OvernightPanels.Panel.Report -> report?.let { NightReport(it, panels, link, insights, tuning, now) }
                null -> {}
            }
        }
    }
}

@Composable
private fun ColumnScope.StartNight(panels: OvernightPanels, link: OvernightLink, pump: PumpLink, onStarted: () -> Unit) {
    val scope = rememberCoroutineScope()
    var starting by remember { mutableStateOf(false) }
    val open = panels.up == OvernightPanels.Panel.Start
    LaunchedEffect(open, link) {
        if (!open) return@LaunchedEffect
        pump.refresh(profile = false)
        while (true) {
            link.check()
            delay(CHECK_EVERY_MS)
        }
    }
    val check = link.state.check
    Line("Measures", divider = false) { Value(OVERNIGHT_BASAL) }
    Line("Control-IQ") { Value("Off overnight") }
    Line("Ends on") { Value("Bolus, carbs, Control-IQ on") }
    val inTheWay = check?.inTheWay
    if (inTheWay != null) Line(inTheWay.label, HarmonicColors.Amber) { Value(inTheWay.value, HarmonicColors.Amber) }
    else Line("On board") { Value(check?.onBoard?.let(::onBoardText).orEmpty()) }
    HarmonicButton(
        "Start",
        onClick = {
            starting = true
            scope.launch {
                try {
                    if (link.start()) { panels.close(); onStarted() }
                } finally {
                    starting = false
                }
            }
        },
        enabled = !starting && link.state.startable && check?.onBoard != null && inTheWay == null,
        modifier = Modifier.padding(top = 16.dp).fillMaxWidth(),
    )
}

/** What the start panel shows is looked at again this often: glucose, the pump and what he ate can change while it is open. */
private const val CHECK_EVERY_MS = 5_000L

/** The report [r], all but the panel it is in. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.NightReport(r: OvernightReport, panels: OvernightPanels, link: OvernightLink, insights: InsightsLink, tuning: TuningLink, now: NowLink) {
    val spoiled = r.spoiled ?: SpoiledNight("Carbs eaten", null).takeIf { panels.carbsEaten == true && !r.answered }
    val counted = spoiled == null && (r.answered || panels.carbsEaten == false)
    if (spoiled != null) {
        Verdict("Spoiled", HarmonicColors.Amber)
        Line("Reason", divider = false) { Value(listOfNotNull(spoiled.reason, spoiled.at?.let { NowModel.at12(it, now.state) }).joinToString(" ")) }
        Line("Step") { Value(spoiled.step.count) }
    } else {
        if (counted) Verdict("Counted", Better)
        r.measured?.let { m ->
            FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Figure("Drift", signed(m.night.drift!!.roundToInt()), "mg/dL", Modifier)
                Figure("Over", "${m.hours}", "h", Modifier)
                Figure("This night", format(m.night.value, 2), "U/h", Modifier)
            }
        }
    }
    val (before, after) = withNight(insights.answers?.let(InsightsModel::of), tuning.state, r.measured?.night)
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(OVERNIGHT_BASAL, style = HarmonicType.Body.copy(fontSize = 15.sp), modifier = Modifier.weight(1f))
        Text(margins(before.whole.range, after.whole.range.takeIf { counted }), style = HarmonicType.Secondary)
    }
    ReportBand(before.whole, after.whole.takeIf { counted }, Modifier.padding(top = 6.dp, bottom = 8.dp))
    if (r.spoiled == null && !r.answered) {
        Line("Carbs eaten", divider = false) {
            Segments(listOf("No", "Yes"), panels.carbsEaten?.let { if (it) 1 else 0 } ?: -1) { panels.carbsEaten = it == 1 }
        }
    }
    if (panels.turnOn) {
        HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
        // Once the pump says on, the round has left Now.
        val controlIq = link.state.round?.controlIq ?: ControlIq.On
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(RoundNow.TURN_ON, style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold))
                Text("On pump", style = HarmonicType.Secondary.copy(fontSize = 13.sp))
            }
            Value("$controlIq", if (controlIq == ControlIq.On) HarmonicColors.Meta else HarmonicColors.Amber)
        }
    }
    HarmonicButton(
        "Done",
        onClick = { if (!r.answered) link.save(panels.carbsEaten.takeIf { r.spoiled == null }); panels.close() },
        enabled = r.answered || r.spoiled != null || panels.carbsEaten != null,
        modifier = Modifier.padding(top = 14.dp).fillMaxWidth(),
    )
}

/** "±26 % → ±22 %", [before] the night and, once it counts, [after] it. */
private fun margins(before: Estimate?, after: Estimate?) =
    listOf(before, after).mapNotNull { e -> e?.margin?.let { "±${format(it, 0)} %" } }.distinct().joinToString(" → ").ifEmpty { "No data" }

@Composable
private fun Verdict(word: String, color: Color) = Text(word, style = HarmonicType.Title.copy(fontSize = 28.sp, color = color), modifier = Modifier.padding(top = 4.dp))

/** A row of a panel: what it is, and what stands on the right. */
@Composable
private fun Line(label: String, color: Color = HarmonicColors.Meta, divider: Boolean = true, end: @Composable RowScope.() -> Unit) {
    if (divider) HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = HarmonicType.Secondary.copy(color = color), modifier = Modifier.weight(1f).padding(end = 12.dp))
        end()
    }
}

/** A row's value. A long one takes a second line. */
@Composable
private fun Value(words: String, color: Color = HarmonicColors.Ink) =
    Text(words, style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium, color = color), textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 180.dp))
