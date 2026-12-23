package com.harmonichq.ui.tuning

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.harmonichq.ui.insights.Estimate
import com.harmonichq.ui.insights.ReportBand
import com.harmonichq.ui.insights.format
import com.harmonichq.ui.insights.SettingTuning
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// What the panels of the overnight basal round and the carb ratio round have in common, and the overnight correction round's.

/**
 * A start panel's last row and its Start: On board, or what stands in the way by [check]. While the panel is [open], [look] looks at that again every few
 * seconds: glucose, the pump and what he ate can change meanwhile. [start] starts the round, and [onStarted] follows when it did. [last] is a row of the kind's own under that.
 */
@Composable
internal fun ColumnScope.StartButton(open: Boolean, check: StartCheck?, startable: Boolean, pump: PumpLink, look: suspend () -> Unit, start: suspend () -> Boolean, last: @Composable () -> Unit = {}, onStarted: () -> Unit) {
    val scope = rememberCoroutineScope()
    var starting by remember { mutableStateOf(false) }
    LaunchedEffect(open) {
        if (!open) return@LaunchedEffect
        pump.refresh(profile = false)
        while (true) {
            look()
            delay(CHECK_EVERY_MS)
        }
    }
    val inTheWay = check?.inTheWay
    if (inTheWay != null) Line(inTheWay.label, HarmonicColors.Amber) { Value(inTheWay.value, HarmonicColors.Amber) }
    else Line("On board") { Value(check?.onBoard?.let(::onBoardText).orEmpty()) }
    last()
    HarmonicButton(
        "Start",
        onClick = {
            starting = true
            scope.launch {
                try {
                    if (start()) onStarted()
                } finally {
                    starting = false
                }
            }
        },
        enabled = !starting && startable && check?.onBoard != null && inTheWay == null,
        modifier = Modifier.padding(top = 16.dp).fillMaxWidth(),
    )
}

/** What the start panel shows is looked at again this often. */
private const val CHECK_EVERY_MS = 5_000L

/** A report's row that asks him to turn Control-IQ on, with what the pump says it is. */
@Composable
internal fun TurnOnRow(controlIq: ControlIq) {
    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(RoundNow.TURN_ON, style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold))
            Text("On pump", style = HarmonicType.Secondary.copy(fontSize = 13.sp))
        }
        Value("$controlIq", if (controlIq == ControlIq.On) HarmonicColors.Meta else HarmonicColors.Amber)
    }
}

/** A setting's range [before] a round and, once it counts, [after] it: "±26 % → ±22 %" and its band. */
@Composable
internal fun BeforeAndAfter(before: SettingTuning, after: SettingTuning?) {
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(before.setting.title, style = HarmonicType.Body.copy(fontSize = 15.sp), modifier = Modifier.weight(1f))
        Text(margins(before.whole.range, after?.whole?.range), style = HarmonicType.Secondary)
    }
    ReportBand(before.whole, after?.whole, Modifier.padding(top = 6.dp, bottom = 8.dp))
}

/** "±26 % → ±22 %", or "No data". */
private fun margins(before: Estimate?, after: Estimate?) =
    listOf(before, after).mapNotNull { e -> e?.margin?.let { "±${format(it, 0)} %" } }.distinct().joinToString(" → ").ifEmpty { "No data" }

@Composable
internal fun VerdictWord(word: String, color: Color) = Text(word, style = HarmonicType.Title.copy(fontSize = 28.sp, color = color), modifier = Modifier.padding(top = 4.dp))

/** A row of a panel: what it is, and what stands on the right. */
@Composable
internal fun Line(label: String, color: Color = HarmonicColors.Meta, divider: Boolean = true, end: @Composable RowScope.() -> Unit) {
    if (divider) HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = HarmonicType.Secondary.copy(color = color), modifier = Modifier.weight(1f).padding(end = 12.dp))
        end()
    }
}

/** A row's value. A long one takes a second line. */
@Composable
internal fun Value(words: String, color: Color = HarmonicColors.Ink) =
    Text(words, style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium, color = color), textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 180.dp))
