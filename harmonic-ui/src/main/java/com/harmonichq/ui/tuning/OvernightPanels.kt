package com.harmonichq.ui.tuning

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicPanel
import com.harmonichq.ui.components.Segments
import com.harmonichq.ui.insights.Better
import com.harmonichq.ui.insights.InsightsLink
import com.harmonichq.ui.insights.InsightsModel
import com.harmonichq.ui.insights.TuningLink
import com.harmonichq.ui.insights.format
import com.harmonichq.ui.insights.withNight
import com.harmonichq.ui.now.Figure
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.NowModel
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.ui.theme.HarmonicColors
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
    Line("Measures", divider = false) { Value(OVERNIGHT_BASAL) }
    Line("Control-IQ") { Value("Off overnight") }
    Line("Ends on") { Value("Bolus, carbs, Control-IQ on") }
    StartButton(panels.up == OvernightPanels.Panel.Start, link.state.check, link.state.startable, pump, link::check, link::start) { panels.close(); onStarted() }
}

/** The report [r], all but the panel it is in. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.NightReport(r: OvernightReport, panels: OvernightPanels, link: OvernightLink, insights: InsightsLink, tuning: TuningLink, now: NowLink) {
    val spoiled = r.spoiled ?: SpoiledNight("Carbs eaten", null).takeIf { panels.carbsEaten == true && !r.answered }
    val counted = spoiled == null && (r.answered || panels.carbsEaten == false)
    if (spoiled != null) {
        VerdictWord("Spoiled", HarmonicColors.Amber)
        Line("Reason", divider = false) { Value(listOfNotNull(spoiled.reason, spoiled.at?.let { NowModel.at12(it, now.state) }).joinToString(" ")) }
        Line("Step") { Value(spoiled.step.count) }
    } else {
        if (counted) VerdictWord("Counted", Better)
        r.measured?.let { m ->
            FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Figure("Drift", signed(m.night.drift!!.roundToInt()), "mg/dL", Modifier)
                Figure("Over", "${m.hours}", "h", Modifier)
                Figure("This night", format(m.night.value, 2), "U/h", Modifier)
            }
        }
    }
    val (before, after) = withNight(insights.answers?.let(InsightsModel::of), tuning.state, r.measured?.night)
    BeforeAndAfter(before, after.takeIf { counted })
    if (r.spoiled == null && !r.answered) {
        Line("Carbs eaten", divider = false) {
            Segments(listOf("No", "Yes"), panels.carbsEaten?.let { if (it) 1 else 0 } ?: -1) { panels.carbsEaten = it == 1 }
        }
    }
    if (panels.turnOn) {
        // Once the pump says on, the round has left Now.
        TurnOnRow(link.state.round?.controlIq ?: ControlIq.On)
    }
    HarmonicButton(
        "Done",
        onClick = { if (!r.answered) link.save(panels.carbsEaten.takeIf { r.spoiled == null }); panels.close() },
        enabled = r.answered || r.spoiled != null || panels.carbsEaten != null,
        modifier = Modifier.padding(top = 14.dp).fillMaxWidth(),
    )
}
