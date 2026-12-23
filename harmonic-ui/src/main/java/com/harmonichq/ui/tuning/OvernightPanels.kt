package com.harmonichq.ui.tuning

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import com.harmonichq.ui.insights.InsightsLink
import com.harmonichq.ui.insights.InsightsModel
import com.harmonichq.ui.insights.Setting
import com.harmonichq.ui.insights.TuningLink
import com.harmonichq.ui.insights.format
import com.harmonichq.ui.insights.withNight
import com.harmonichq.ui.now.Figure
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.pump.PumpLink
import kotlin.math.roundToInt

/** The overnight basal round's panels, and the round and its bedtime offer on Now. Start on the offer, and on its notification, opens the start panel: nothing else can start a round. */
@Stable
class OvernightPanels private constructor(private val link: OvernightLink) : KindPanels<OvernightReport>(OVERNIGHT_BASAL) {
    override val round get() = link.state.round
    override val report get() = link.state.report
    override val offered get() = link.state.offered
    override val check get() = link.state.check
    override val canStart get() = link.state.canStart

    override suspend fun look() = link.check()
    override suspend fun begin() = link.start()
    override fun end() = link.end()
    override fun save(ate: Boolean?) = link.save(ate)
    override fun dismissOffer() = link.dismissOffer()
    override fun reportShown() = link.reportShown()

    companion object {
        private var instance: OvernightPanels? = null

        /** The process's panels for [link]. Main thread only. */
        fun of(link: OvernightLink): OvernightPanels = instance?.takeIf { it.link === link } ?: OvernightPanels(link).also { instance = it }
    }
}

/** The round's panels, over everything. [onStarted] opens Now, and [onOver] is called once its report is answered. */
@Composable
internal fun BoxScope.OvernightPanelHost(panels: OvernightPanels, insights: InsightsLink, tuning: TuningLink, now: NowLink, pump: PumpLink, onStarted: () -> Unit, onOver: () -> Unit) = KindPanelHost(
    panels, onStarted, onOver,
    start = {
        StartContent(panels, pump) {
            Fact("Measures", OVERNIGHT_BASAL, divider = false)
            Fact("Control-IQ", "Off overnight")
            Fact("Ends on", "Bolus, carbs, Control-IQ on")
        }
    },
    report = { NightReport(it, panels, insights, tuning, now) },
)

@Composable
private fun ColumnScope.NightReport(r: OvernightReport, panels: OvernightPanels, insights: InsightsLink, tuning: TuningLink, now: NowLink) {
    val spoiled = r.spoiled ?: SpoiledNight("Carbs eaten", null).takeIf { panels.ate == true && !r.answered }
    val counted = spoiled == null && (r.answered || panels.ate == false)
    ReportStart(spoiled?.let { Why(it.reason, it.at, it.step.count) }, counted, now) {
        r.measured?.let { m ->
            Figure("Drift", signed(m.night.drift!!.roundToInt()), "mg/dL", Modifier)
            Figure("Over", "${m.hours}", "h", Modifier)
            Figure("This night", format(m.night.value, 2), "U/h", Modifier)
        }
    }
    Known(Setting.Basal.title, withNight(insights.answers?.let(InsightsModel::of), tuning.state, r.measured?.night), counted)
    ReportEnd(r, panels, "Carbs eaten")
}
