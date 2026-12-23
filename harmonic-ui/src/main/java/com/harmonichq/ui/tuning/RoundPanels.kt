package com.harmonichq.ui.tuning

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.harmonichq.ui.components.Segments
import com.harmonichq.ui.insights.CORRECTION_FACTOR
import com.harmonichq.ui.insights.TuningLink
import com.harmonichq.ui.insights.TuningReading
import com.harmonichq.ui.insights.withFactor
import com.harmonichq.ui.now.Figure
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.NowModel
import com.harmonichq.ui.pump.PumpLink

/** The carb-rise test's panels, and the test on Now. */
@Stable
class RoundPanels private constructor(private val link: RoundLink) : KindPanels<RoundReport>(CARB_RISE_TEST) {
    override val round get() = link.state.round
    override val report get() = link.state.report
    override val logged get() = round?.takeIf { it.undo }?.let { "${it.grams} g logged" }
    override val check get() = link.state.check
    override val canStart get() = link.state.canStart

    internal var grams by mutableIntStateOf(FAST_CARBS.first())

    /** The start panel, with the default grams each time. Every Start of a carb-rise test calls this. */
    override fun openStart() {
        grams = FAST_CARBS.first()
        super.openStart()
    }

    override suspend fun look() = link.check()
    override suspend fun begin() = link.start(grams)
    override fun end() = link.end()
    override fun save(ate: Boolean?) = link.save(ate)
    override fun reportShown() = link.reportShown()
    override fun done() = link.done()
    override fun undo() = link.undo()
    override fun undoOver() = link.undoOver()

    companion object {
        private var instance: RoundPanels? = null

        /** The process's panels for [link]. Main thread only. */
        fun of(link: RoundLink): RoundPanels = instance?.takeIf { it.link === link } ?: RoundPanels(link).also { instance = it }
    }
}

/** The test's panels, over everything. [onStarted] opens Now, and [onOver] is called once its report is answered. */
@Composable
internal fun BoxScope.RoundPanelHost(panels: RoundPanels, now: NowLink, pump: PumpLink, tuning: TuningLink, onStarted: () -> Unit, onOver: () -> Unit) = KindPanelHost(
    panels, onStarted, onOver,
    start = {
        StartContent(panels, pump) {
            Fact("Measures", "Correction factor", divider = false)
            Fact("Takes", "About 2 h")
            Labeled("Fast carbs") {
                Segments(FAST_CARBS.map { "$it g" }, FAST_CARBS.indexOf(panels.grams)) { panels.grams = FAST_CARBS[it]; tuning.fastCarbs(FAST_CARBS[it]) }
            }
            Fact("Control-IQ", "Off until the end")
            Fact("Ends on", "Bolus, other carbs, Control-IQ on")
        }
    },
    report = { ReportContent(it, panels, now, tuning) },
)

/** The report [r], all but the panel it is in. */
@Composable
internal fun ColumnScope.ReportContent(r: RoundReport, panels: RoundPanels, now: NowLink, tuning: TuningLink) {
    val spoiled = r.spoiled ?: Spoiled("Other carbs", null, RoundStep.Level).takeIf { panels.ate == true && !r.answered }
    val counted = spoiled == null && (r.answered || panels.ate == false)
    ReportStart(spoiled?.let { Why(it.reason, it.at, it.step.count) }, counted, now) {
        r.measured?.let { m ->
            Figure("Rise", "${m.rise}", "mg/dL", Modifier)
            Figure("Per gram", NowModel.decimal(m.perGram, 1), "mg/dL", Modifier)
            Figure("This test", "${m.correctionFactor}", "mg/dL/U", Modifier)
        }
    }
    Known(CORRECTION_FACTOR, withFactor(tuning.state, r.before, r.after, r.measured?.let { TuningReading(it.at, it.correctionFactor.toDouble()) }), counted)
    ReportEnd(r, panels, "Other carbs eaten")
}
