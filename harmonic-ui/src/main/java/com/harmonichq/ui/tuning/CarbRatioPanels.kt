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
import com.harmonichq.ui.insights.InsightsLink
import com.harmonichq.ui.insights.InsightsModel
import com.harmonichq.ui.insights.TuningLink
import com.harmonichq.ui.insights.format
import com.harmonichq.ui.insights.withRatioTest
import com.harmonichq.ui.now.Figure
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.pump.PumpLink

/** The carb ratio round's panels, and the round on Now. */
@Stable
class CarbRatioPanels private constructor(private val link: CarbRatioLink) : KindPanels<CarbRatioReport>(CARB_RATIO) {
    override val round get() = link.state.round
    override val report get() = link.state.report
    override val check get() = link.state.check
    override val canStart get() = link.state.canStart

    internal var grams by mutableIntStateOf(FAST_CARBS.last())

    /** The start panel, on the [grams] he keeps for it. */
    internal fun openStart(grams: Int) {
        this.grams = grams
        openStart()
    }

    override suspend fun look() = link.check()
    override suspend fun begin() = link.start(grams)
    override fun end() = link.end()
    override fun save(ate: Boolean?) = link.save(ate)
    override fun reportShown() = link.reportShown()
    override fun done() = link.done()

    companion object {
        private var instance: CarbRatioPanels? = null

        /** The process's panels for [link]. Main thread only. */
        fun of(link: CarbRatioLink): CarbRatioPanels = instance?.takeIf { it.link === link } ?: CarbRatioPanels(link).also { instance = it }
    }
}

/** The round's panels, over everything. [onStarted] opens Now, and [onOver] is called once its report is answered. */
@Composable
internal fun BoxScope.CarbRatioPanelHost(panels: CarbRatioPanels, insights: InsightsLink, tuning: TuningLink, now: NowLink, pump: PumpLink, onStarted: () -> Unit, onOver: () -> Unit) = KindPanelHost(
    panels, onStarted, onOver,
    start = {
        StartContent(panels, pump) {
            Fact("Measures", CARB_RATIO, divider = false)
            Fact("Checks", FAST_CARBS_ONLY)
            Fact("Takes", "About 3 h 30 min")
            Labeled("Fast carbs") {
                Segments(FAST_CARBS.map { "$it g" }, FAST_CARBS.indexOf(panels.grams)) { panels.grams = FAST_CARBS[it]; tuning.ratioCarbs(FAST_CARBS[it]) }
            }
            Fact("Control-IQ", "Off until the end")
            Fact("Ends on", "Second bolus, other carbs, Control-IQ on")
        }
    },
    report = { RatioReport(it, panels, insights, tuning, now) },
)

private const val FAST_CARBS_ONLY = "Fast carbs only"

@Composable
private fun ColumnScope.RatioReport(r: CarbRatioReport, panels: CarbRatioPanels, insights: InsightsLink, tuning: TuningLink, now: NowLink) {
    val spoiled = r.spoiled ?: Spoiled("Other carbs", null, RoundStep.Level).takeIf { panels.ate == true && !r.answered }
    val counted = spoiled == null && (r.answered || panels.ate == false)
    ReportStart(spoiled?.let { Why(it.reason, it.at, it.step.count) }, counted, now) {
        r.measured?.let { m ->
            Figure("Before", format(m.from!!, 0), "mg/dL", Modifier)
            Figure("After", format(m.to!!, 0), "mg/dL", Modifier)
            Figure("This test", format(m.value, 1), "g/U", Modifier)
        }
    }
    if (spoiled == null) Fact("Checks", FAST_CARBS_ONLY, divider = false)
    Known(CARB_RATIO, withRatioTest(insights.answers?.let(InsightsModel::of), tuning.state, r.measured), counted)
    ReportEnd(r, panels, "Other carbs eaten")
}
