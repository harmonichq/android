package com.harmonichq.ui.now

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.CardRow
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType

/**
 * The Forecast page (#166, #177, docs/design/oref0-on-now.md), opened from Lowest on Now's chart or a card's
 * figures: the answer and a short reason, and what it used. Paused and
 * No answer give their cause, and nothing follows. An answer that found nothing needed from a reading it could not
 * use, or without carbs, is No answer too ([ForecastNow.Answer.checked]). While the amount it states is
 * current, dismissed or not, Deliver or Log stands with it, and does what the one on Now does (#366).
 */
@Composable
internal fun ForecastPage(link: NowLink, panels: NowPanels, onBack: () -> Unit) {
    KeepNowCurrent(link)
    // The clock moves each second; the page is built again only when something it shows changes.
    val shown by remember(panels) { derivedStateOf { shownOn(panels.model) } }
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Forecast", onBack)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Said(shown, panels)
            val a = shown.answer ?: return@Column
            if (a.mutedUntil != null) HarmonicCard { CardRow("Notification", onClick = null, value = "Muted until ${NowModel.at12(a.mutedUntil)}") }
            Used(a, shown.bloodSugar)
        }
    }
}

/** What the page shows: [title] with its [unit], null while the first answer is worked out; when it [ran]; [why]; the [bloodSugar] it used, "<40" for Dexcom's LOW; and what it [offers] a button for, Deliver dark unless [deliverable]. */
private data class Shown(
    val title: String?, val unit: String, val color: Color, val why: String?, val ran: String?, val answer: ForecastNow.Answer?, val bloodSugar: String? = null,
    val offers: Part? = null, val deliverable: Boolean = false,
)

private fun shownOn(model: NowModel): Shown {
    fun ran(s: ForecastNow.Said) = "${NowModel.at12(s.ranMs, model.state)}, ${maxOf(0L, (model.state.nowMs - s.ranMs) / 60_000)} min ago"
    return when (val o = model.forecast) {
        ForecastNow.Working -> Shown(null, "", HarmonicColors.Ink, null, null, null)
        is ForecastNow.Paused -> Shown("Paused", "", HarmonicColors.Meta, o.cause.words, null, null)
        is ForecastNow.NoAnswer -> Shown("No answer", "", HarmonicColors.Amber, o.why, ran(o), null)
        is ForecastNow.Answer -> if (!o.checked && o.suggested == 0 && o.carbsNeeded == 0 && o.stillNeeded == 0) Shown("No answer", "", HarmonicColors.Amber, null, ran(o), null) else {
            val (title, unit) = when {
                o.carbsNeeded > 0 -> "Carbs needed ${o.carbsNeeded}" to "g"
                o.suggested > 0 -> "Suggested ${NowModel.hundredths(o.suggested)}" to "U"
                else -> "No bolus" to ""
            }
            val read = model.state.readings.lastOrNull { it.timeMs == o.readingMs }?.takeIf { it.mgdl == null }?.let(NowModel::numberOf)
            Shown(title, unit, HarmonicColors.Ink, o.reason?.words, ran(o), o, read ?: o.bloodSugar?.toString(), model.onPage, model.deliverable)
        }
    }
}

/** The answer, with Deliver or Log under its amount. The card has watched for a finger before either is there. */
@Composable
private fun Said(s: Shown, panels: NowPanels) {
    val settled = settled(s.offers?.read to s.why)
    Box(settled.watches) { Said(s, panels, settled) }
}

@Composable
private fun Said(s: Shown, panels: NowPanels, settled: Settled) = HarmonicCard {
    Column(Modifier.padding(16.dp)) {
        if (s.ran != null) Text(s.ran, style = HarmonicType.Secondary.copy(fontSize = 13.sp), modifier = Modifier.padding(bottom = 2.dp))
        if (s.title == null) Ring(22.dp) else Amount(s.title, s.unit, 22, 15, color = s.color)
        // Under the amount, which with Deliver beside it would lose its unit from 10 U.
        if (s.why != null || s.offers != null) Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(s.why.orEmpty(), style = HarmonicType.Body.copy(fontSize = 15.sp, color = HarmonicColors.InkBody), modifier = Modifier.weight(1f))
            when (val o = s.offers) {
                is Part.Suggested -> DeliverButton(o.suggestion, s.deliverable, panels, settled, alsoDismissed = true)
                is Part.Carbs -> LogButton(o.carbs, panels)
                else -> {}
            }
        }
        val a = s.answer ?: return@Column
        HorizontalDivider(Modifier.padding(top = 12.dp), thickness = 1.dp, color = HarmonicColors.Rule)
        Row(Modifier.padding(top = 12.dp)) {
            Figure("Lowest in the next 2 h", a.lowest?.let(::mgdlText), "mg/dL", Modifier.weight(1f))
            if (a.carbsNeeded > 0) {
                Figure("Low in", a.lowInMinutes?.toString(), "min", Modifier.weight(1f))
            } else {
                Figure("Still needed", a.stillNeeded?.let(NowModel::hundredths), "U", Modifier.weight(1f))
            }
        }
    }
}

/** What the answer was worked out from. Bolus insulin acting is not Now's On board, which also counts basal. */
@Composable
private fun Used(a: ForecastNow.Answer, bloodSugar: String?) = HarmonicCard {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("Used", style = HarmonicType.Secondary.copy(fontSize = 13.sp), modifier = Modifier.padding(top = 4.dp))
        UsedRow("Blood sugar", bloodSugar, "mg/dL")
        UsedRow("Lowest forecast", a.lowest?.let(::mgdlText), "mg/dL")
        UsedRow("Target", a.target?.toString(), "mg/dL")
        UsedRow("Correction factor", a.correctionFactor?.let { "1 U per $it" }, "")
        UsedRow("Bolus insulin acting", a.bolusInsulinActing?.let(NowModel::hundredths), "U")
        if (a.extendedToCome != null) UsedRow("Extended bolus to come", NowModel.hundredths(a.extendedToCome), "U")
        if (a.missedBasal != null) UsedRow("Missed basal", NowModel.hundredths(a.missedBasal), "U")
        UsedRow("Carbs on board", a.carbsOnBoard?.toString(), "g")
    }
}

@Composable
private fun UsedRow(name: String, value: String?, unit: String) {
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = HarmonicType.Body.copy(fontSize = 15.sp), modifier = Modifier.weight(1f))
        if (value != null) Amount(value, unit, 15, 13)
    }
}
