package com.harmonichq.ui.now

import androidx.compose.foundation.layout.Arrangement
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
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType

/**
 * The Forecast page (#166, #177, docs/design/oref0-on-now.md), opened from its row on Now or a card's
 * figures. Read only: the answer and a short reason, what it used, and oref0's carbs on board. Paused and
 * No answer give their cause, and nothing follows. It sends nothing, and has no button but Back.
 */
@Composable
internal fun ForecastPage(link: NowLink, pump: PumpLink, onBack: () -> Unit) {
    KeepNowCurrent(link)
    // The clock moves each second; the page is built again only when something it shows changes.
    val shown by remember(link, pump) { derivedStateOf { shownOn(NowModel(link.state, pump.status)) } }
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Forecast", onBack)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Said(shown)
            val a = shown.answer ?: return@Column
            if (a.quiet) HarmonicCard { CardRow("Notifications", onClick = null, value = "Off for Sleep") }
            Used(a)
            FromOref0(a)
        }
    }
}

/** What the page shows: [title] with its [unit], null while the first answer is worked out; when it [ran]; and [why]. */
private data class Shown(val title: String?, val unit: String, val color: Color, val why: String?, val ran: String?, val answer: ForecastNow.Answer?)

private fun shownOn(model: NowModel): Shown {
    fun ran(s: ForecastNow.Said) = "${NowModel.at12(s.ranMs, model.state)}, ${maxOf(0L, (model.state.nowMs - s.ranMs) / 60_000)} min ago"
    return when (val o = model.forecast) {
        ForecastNow.Working -> Shown(null, "", HarmonicColors.Ink, null, null, null)
        is ForecastNow.Paused -> Shown("Paused", "", HarmonicColors.Meta, o.cause.words, null, null)
        is ForecastNow.NoAnswer -> Shown("No answer", "", HarmonicColors.Amber, o.why, ran(o), null)
        is ForecastNow.Answer -> {
            val (title, unit) = when {
                o.carbsNeeded > 0 -> "Carbs needed ${o.carbsNeeded}" to "g"
                o.suggested > 0 -> "Suggested ${NowModel.hundredths(o.suggested)}" to "U"
                else -> "No bolus" to ""
            }
            Shown(title, unit, HarmonicColors.Ink, o.reason?.words, ran(o), o)
        }
    }
}

@Composable
private fun Said(s: Shown) = HarmonicCard {
    Column(Modifier.padding(16.dp)) {
        if (s.ran != null) Text(s.ran, style = HarmonicType.Secondary.copy(fontSize = 13.sp), modifier = Modifier.padding(bottom = 2.dp))
        if (s.title == null) Ring(22.dp) else Amount(s.title, s.unit, 22, 15, color = s.color)
        if (s.why != null) Text(s.why, style = HarmonicType.Body.copy(fontSize = 15.sp, color = HarmonicColors.InkBody), modifier = Modifier.padding(top = 4.dp))
        val a = s.answer ?: return@Column
        HorizontalDivider(Modifier.padding(top = 12.dp), thickness = 1.dp, color = HarmonicColors.Rule)
        Row(Modifier.padding(top = 12.dp)) {
            if (a.carbsNeeded > 0) {
                Figure("Heading to", a.headingTo?.toString(), "mg/dL", Modifier.weight(1f))
                Figure("Low in", a.lowInMinutes?.toString(), "min", Modifier.weight(1f))
            } else {
                Figure("Lowest in the next 2 h", a.lowest?.toString(), "mg/dL", Modifier.weight(1f))
                Figure("Still needed", a.stillNeeded?.let(NowModel::hundredths), "U", Modifier.weight(1f))
            }
        }
    }
}

/** What the answer was worked out from. Bolus insulin acting is not Now's On board, which also counts basal. */
@Composable
private fun Used(a: ForecastNow.Answer) = Figures("Used") {
    UsedRow("Blood sugar", a.bloodSugar?.toString(), "mg/dL")
    UsedRow("Lowest forecast", a.lowest?.toString(), "mg/dL")
    UsedRow("Target", a.target?.toString(), "mg/dL")
    UsedRow("Correction factor", a.correctionFactor?.let { "1 U per $it" }, "")
    UsedRow("Bolus insulin acting", a.bolusInsulinActing?.let(NowModel::hundredths), "U")
}

@Composable
private fun FromOref0(a: ForecastNow.Answer) = Figures("From oref0") { UsedRow("Carbs on board", a.carbsOnBoard?.toString(), "g") }

@Composable
private fun Figures(title: String, rows: @Composable () -> Unit) = HarmonicCard {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(title, style = HarmonicType.Secondary.copy(fontSize = 13.sp), modifier = Modifier.padding(top = 4.dp))
        rows()
    }
}

@Composable
private fun UsedRow(name: String, value: String?, unit: String) {
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = HarmonicType.Body.copy(fontSize = 15.sp), modifier = Modifier.weight(1f))
        if (value != null) Amount(value, unit, 15, 13)
    }
}
