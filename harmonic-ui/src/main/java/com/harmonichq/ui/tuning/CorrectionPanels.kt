package com.harmonichq.ui.tuning

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import com.harmonichq.ui.insights.CARB_RISE_TESTS
import com.harmonichq.ui.insights.TuningLink
import com.harmonichq.ui.insights.format
import com.harmonichq.ui.insights.withFactor
import com.harmonichq.ui.now.Figure
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.NowModel
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons

/** Which of the overnight correction round's panels is up: the start panel or the report. */
@Stable
class CorrectionPanels {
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

    internal fun openReport(state: CorrectionState) {
        carbsEaten = null
        turnOn = state.round != null
        up = Panel.Report
    }

    internal fun close() { up = null }
}

/** The start panel and the report, sliding up over everything. [onStarted] opens Now. */
@Composable
internal fun BoxScope.CorrectionPanelHost(panels: CorrectionPanels, link: CorrectionLink, tuning: TuningLink, now: NowLink, pump: PumpLink, onStarted: () -> Unit) {
    // The panel leaving keeps drawing while it slides away.
    var shown by remember { mutableStateOf<CorrectionPanels.Panel?>(null) }
    if (panels.up != null) shown = panels.up
    var report by remember { mutableStateOf<CorrectionReport?>(null) }
    link.state.report?.takeIf { it.ready }?.let { report = it }
    HarmonicPanel(visible = panels.up != null, title = OVERNIGHT_CORRECTION, onClose = panels::close) {
        // Large text can be taller than the screen.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            when (shown) {
                CorrectionPanels.Panel.Start -> StartCorrection(panels, link, pump, onStarted)
                CorrectionPanels.Panel.Report -> report?.let { NightReport(it, panels, link, tuning, now) }
                null -> {}
            }
        }
    }
}

@Composable
private fun ColumnScope.StartCorrection(panels: CorrectionPanels, link: CorrectionLink, pump: PumpLink, onStarted: () -> Unit) {
    Line("Measures", divider = false) { Value("Correction factor") }
    Line("Correction") { Value("Pump’s calculator") }
    Line("Control-IQ") { Value("Off overnight") }
    Line("Ends on") { Value("Second bolus, carbs, Control-IQ on") }
    val lowAlert = link.state.lowAlert
    StartButton(
        panels.up == CorrectionPanels.Panel.Start, link.state.check, link.state.startable && lowAlert is LowAlert.On, pump, link::check, link::start,
        last = {
            if (lowAlert is LowAlert.On) Line("Low alert") { Value(lowAlert.words) }
            else Line("Low alert", HarmonicColors.Amber) {
                Icon(HarmonicIcons.Warning, contentDescription = null, tint = HarmonicColors.Amber, modifier = Modifier.padding(end = 6.dp).size(18.dp))
                Value(lowAlert.words, HarmonicColors.Amber)
            }
        },
    ) { panels.close(); onStarted() }
}

/** The report [r], all but the panel it is in. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.NightReport(r: CorrectionReport, panels: CorrectionPanels, link: CorrectionLink, tuning: TuningLink, now: NowLink) {
    val spoiled = r.spoiled ?: SpoiledCorrection("Carbs eaten", null).takeIf { panels.carbsEaten == true && !r.answered }
    val counted = spoiled == null && (r.answered || panels.carbsEaten == false)
    if (spoiled != null) {
        VerdictWord("Spoiled", HarmonicColors.Amber)
        Line("Reason", divider = false) { Value(listOfNotNull(spoiled.reason, spoiled.at?.let { NowModel.at12(it, now.state) }).joinToString(" ")) }
        Line("Step") { Value(CorrectionStep.Morning.count) }
    } else {
        if (counted) VerdictWord("Counted", Better)
        r.measured?.let { m ->
            val tests = tuning.state.sources.firstOrNull { it.name == CARB_RISE_TESTS }?.value
            FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Figure("Drop", format(m.drop, 0), "mg/dL", Modifier)
                Figure("This night", format(m.night.value, 0), "mg/dL/U", Modifier)
                Figure(CARB_RISE_TESTS, tests ?: "No data", if (tests == null) "" else "mg/dL/U", Modifier)
            }
        }
    }
    BeforeAndAfter(withFactor(tuning.state, if (r.measured != null) r.measured.before else tuning.state.correctionFactor), r.measured?.takeIf { counted }?.let { withFactor(tuning.state, it.after) })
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
