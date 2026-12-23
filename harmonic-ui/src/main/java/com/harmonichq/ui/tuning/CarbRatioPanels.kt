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
import androidx.compose.runtime.mutableIntStateOf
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
import com.harmonichq.ui.insights.withRatioTest
import com.harmonichq.ui.now.Figure
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.NowModel
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.ui.theme.HarmonicColors

/** Which of the carb ratio round's panels is up: the start panel or the report. */
@Stable
class CarbRatioPanels {
    internal enum class Panel { Start, Report }

    internal var up by mutableStateOf<Panel?>(null)
        private set
    internal var grams by mutableIntStateOf(FAST_CARBS.last())
    /** Other carbs eaten, No or Yes; null until he says. */
    internal var otherCarbs by mutableStateOf<Boolean?>(null)
    /** Whether the report has the row for Control-IQ: not when it was on as the report opened. */
    internal var turnOn by mutableStateOf(false)
        private set

    /** The start panel, on the [grams] he keeps for it. */
    internal fun openStart(grams: Int) {
        this.grams = grams
        up = Panel.Start
    }

    internal fun openReport(state: CarbRatioState) {
        otherCarbs = null
        turnOn = state.round != null
        up = Panel.Report
    }

    internal fun close() { up = null }
}

/** The start panel and the report, sliding up over everything. [onStarted] opens Now. */
@Composable
internal fun BoxScope.CarbRatioPanelHost(panels: CarbRatioPanels, link: CarbRatioLink, insights: InsightsLink, tuning: TuningLink, now: NowLink, pump: PumpLink, onStarted: () -> Unit) {
    // The panel leaving keeps drawing while it slides away.
    var shown by remember { mutableStateOf<CarbRatioPanels.Panel?>(null) }
    if (panels.up != null) shown = panels.up
    var report by remember { mutableStateOf<CarbRatioReport?>(null) }
    link.state.report?.takeIf { it.ready }?.let { report = it }
    HarmonicPanel(visible = panels.up != null, title = CARB_RATIO, onClose = panels::close) {
        // Large text can be taller than the screen.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            when (shown) {
                CarbRatioPanels.Panel.Start -> StartRatio(panels, link, pump, onStarted)
                CarbRatioPanels.Panel.Report -> report?.let { RatioReport(it, panels, link, insights, tuning, now) }
                null -> {}
            }
        }
    }
}

@Composable
private fun ColumnScope.StartRatio(panels: CarbRatioPanels, link: CarbRatioLink, pump: PumpLink, onStarted: () -> Unit) {
    Line("Measures", divider = false) { Value(CARB_RATIO) }
    Line("Checks") { Value(FAST_CARBS_ONLY) }
    Line("Takes") { Value("About 3 h 30 min") }
    Line("Fast carbs") { Segments(FAST_CARBS.map { "$it g" }, FAST_CARBS.indexOf(panels.grams)) { panels.grams = FAST_CARBS[it] } }
    Line("Control-IQ") { Value("Off until the end") }
    Line("Ends on") { Value("Second bolus, other carbs, Control-IQ on") }
    StartButton(panels.up == CarbRatioPanels.Panel.Start, link.state.check, link.state.startable, pump, link::check, { link.start(panels.grams) }) { panels.close(); onStarted() }
}

private const val FAST_CARBS_ONLY = "Fast carbs only"

/** The report [r], all but the panel it is in. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.RatioReport(r: CarbRatioReport, panels: CarbRatioPanels, link: CarbRatioLink, insights: InsightsLink, tuning: TuningLink, now: NowLink) {
    val spoiled = r.spoiled ?: Spoiled("Other carbs", null, RoundStep.Level).takeIf { panels.otherCarbs == true && !r.answered }
    val counted = spoiled == null && (r.answered || panels.otherCarbs == false)
    if (spoiled != null) {
        VerdictWord("Spoiled", HarmonicColors.Amber)
        Line("Reason", divider = false) { Value(listOfNotNull(spoiled.reason, spoiled.at?.let { NowModel.at12(it, now.state) }).joinToString(" ")) }
        Line("Step") { Value(spoiled.step.count) }
    } else {
        if (counted) VerdictWord("Counted", Better)
        r.measured?.let { m ->
            FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Figure("Before", format(m.from!!, 0), "mg/dL", Modifier)
                Figure("After", format(m.to!!, 0), "mg/dL", Modifier)
                Figure("This test", format(m.value, 1), "g/U", Modifier)
            }
        }
        Line("Checks", divider = false) { Value(FAST_CARBS_ONLY) }
    }
    val (before, after) = withRatioTest(insights.answers?.let(InsightsModel::of), tuning.state, r.measured)
    BeforeAndAfter(before, after.takeIf { counted })
    if (r.spoiled == null && !r.answered) {
        Line("Other carbs eaten", divider = false) {
            Segments(listOf("No", "Yes"), panels.otherCarbs?.let { if (it) 1 else 0 } ?: -1) { panels.otherCarbs = it == 1 }
        }
    }
    if (panels.turnOn) {
        // Once the pump says on, the round has left Now.
        TurnOnRow(link.state.round?.controlIq ?: ControlIq.On)
    }
    HarmonicButton(
        "Done",
        onClick = { if (!r.answered) link.save(panels.otherCarbs.takeIf { r.spoiled == null }); panels.close() },
        enabled = r.answered || r.spoiled != null || panels.otherCarbs != null,
        modifier = Modifier.padding(top = 14.dp).fillMaxWidth(),
    )
}
