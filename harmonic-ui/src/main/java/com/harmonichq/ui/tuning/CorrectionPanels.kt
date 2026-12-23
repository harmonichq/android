package com.harmonichq.ui.tuning

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.harmonichq.ui.insights.CARB_RISE_TESTS
import com.harmonichq.ui.insights.CORRECTION_FACTOR
import com.harmonichq.ui.insights.TuningLink
import com.harmonichq.ui.insights.format
import com.harmonichq.ui.insights.withFactor
import com.harmonichq.ui.now.Figure
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType

/** The overnight correction round's panels, and the round and its bedtime offer on Now. Start on the offer, and on its notification, opens the start panel: nothing else can start a round. */
@Stable
class CorrectionPanels private constructor(private val link: CorrectionLink) : KindPanels<CorrectionReport>(OVERNIGHT_CORRECTION) {
    override val round get() = link.state.round
    override val report get() = link.state.report
    override val offered get() = link.state.offered
    override val offerNote get() = lowAlert.let { RoundNote(link.state.offerLowAlert, if (it is LowAlert.On) RoundNote.Tone.Plain else RoundNote.Tone.Amber) }
    override val check get() = link.state.check
    override val canStart get() = link.state.canStart
    internal val lowAlert get() = link.state.lowAlert

    override suspend fun look() = link.check()
    override suspend fun begin() = link.start()
    override fun end() = link.end()
    override fun save(ate: Boolean?) = link.save(ate)
    override fun dismissOffer() = link.dismissOffer()
    override fun reportShown() = link.reportShown()

    companion object {
        private var instance: CorrectionPanels? = null

        /** The process's panels for [link]. Main thread only. */
        fun of(link: CorrectionLink): CorrectionPanels = instance?.takeIf { it.link === link } ?: CorrectionPanels(link).also { instance = it }
    }
}

/** The round's panels, over everything. [onStarted] opens Now, and [onOver] is called once its report is answered. */
@Composable
internal fun BoxScope.CorrectionPanelHost(panels: CorrectionPanels, tuning: TuningLink, now: NowLink, pump: PumpLink, onStarted: () -> Unit, onOver: () -> Unit) = KindPanelHost(
    panels, onStarted, onOver,
    start = {
        StartContent(panels, pump, last = { LowAlertRow(panels.lowAlert) }) {
            Fact("Measures", CORRECTION_FACTOR, divider = false)
            Fact("Correction", "Pump’s calculator")
            Fact("Control-IQ", "Off overnight")
            Fact("Ends on", "Second bolus, carbs, Control-IQ on")
        }
    },
    report = { NightReport(it, panels, tuning, now) },
)

@Composable
private fun LowAlertRow(alert: LowAlert) {
    if (alert is LowAlert.On) return Fact("Low alert", alert.words)
    Labeled("Low alert", color = HarmonicColors.Amber) {
        Icon(HarmonicIcons.Warning, contentDescription = null, tint = HarmonicColors.Amber, modifier = Modifier.padding(end = 6.dp).size(18.dp))
        Text(alert.words, style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium, color = HarmonicColors.Amber))
    }
}

@Composable
private fun ColumnScope.NightReport(r: CorrectionReport, panels: CorrectionPanels, tuning: TuningLink, now: NowLink) {
    val spoiled = r.spoiled ?: SpoiledCorrection("Carbs eaten", null).takeIf { panels.ate == true && !r.answered }
    val counted = spoiled == null && (r.answered || panels.ate == false)
    ReportStart(spoiled?.let { Why(it.reason, it.at, CorrectionStep.Morning.count) }, counted, now) {
        r.measured?.let { m ->
            val tests = tuning.state.sources.firstOrNull { it.name == CARB_RISE_TESTS }?.value
            Figure("Drop", format(m.drop, 0), "mg/dL", Modifier)
            Figure("This night", format(m.night.value, 0), "mg/dL/U", Modifier)
            Figure(CARB_RISE_TESTS, tests ?: "No data", if (tests == null) "" else "mg/dL/U", Modifier)
        }
    }
    Known(CORRECTION_FACTOR, withFactor(tuning.state, if (r.measured != null) r.measured.before else tuning.state.correctionFactor, r.measured?.after, r.measured?.night), counted)
    ReportEnd(r, panels, "Carbs eaten")
}
