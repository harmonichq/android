package com.harmonichq.ui.insights

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType

/** How tightly a value is pinned, never how good it is: full at ±10 %, empty with no readings. */
@Composable
private fun PrecisionBar(range: Estimate?, height: Dp) {
    val shape = RoundedCornerShape(height / 2)
    Box(Modifier.fillMaxWidth().height(height).clip(shape).background(HarmonicColors.Rule)) {
        Box(Modifier.fillMaxWidth(barFill(range?.margin)).height(height).background(Better))
    }
}

/** "±20 %", or nothing for a value that has none. */
private val Estimate.precision get() = margin?.let { "±${format(it, 0)} %" }

private const val NO_DATA = "No data"

/**
 * Tuning on Insights: each setting's ± and bar, with a line under it for each suggestion. A tap on a
 * line opens it in its place ([open], by its subject) with its evidence; a tap anywhere else opens the page.
 */
@Composable
internal fun TuningCard(
    settings: List<SettingTuning>,
    open: String?,
    onOpen: (String?) -> Unit,
    onPage: () -> Unit,
    onSnooze: (String) -> Unit,
    onDone: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    HarmonicCard(modifier) {
        Column(Modifier.clickable(onClick = onPage).padding(top = 13.dp, bottom = 16.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Tuning", style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium), modifier = Modifier.weight(1f))
                Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.size(18.dp))
            }
            settings.forEach { s ->
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                    Row(Modifier.padding(bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(s.name, style = HarmonicType.Secondary.copy(color = HarmonicColors.InkBody), modifier = Modifier.weight(1f))
                        Text(if (s.range == null) NO_DATA else s.range.precision.orEmpty(), style = HarmonicType.Secondary.copy(fontSize = 14.sp))
                    }
                    PrecisionBar(s.range, 6.dp)
                }
                s.suggestions.forEach { line ->
                    key(line.subject) {
                        SnoozeSwipe(onSnooze = { onSnooze(line.subject) }, behind = HarmonicColors.Surface) {
                            SuggestionLine(line, s.heading(line), open == line.subject, { onOpen(line.subject) }, { onOpen(null) }, { onDone(line.subject) })
                        }
                    }
                }
            }
        }
    }
}

/** A setting's suggestion: its hours over old → new, and Done; [open], its evidence under them and the filled Done. */
@Composable
private fun SuggestionLine(s: SettingSuggestion, heading: String?, open: Boolean, onOpen: () -> Unit, onClose: () -> Unit, onDone: () -> Unit) {
    Column((if (open) Modifier else Modifier.clickable(onClick = onOpen)).fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
        Row(Modifier.padding(start = 16.dp, end = if (open) 4.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (heading != null) Text(heading, style = HarmonicType.Label.copy(fontSize = 13.sp))
                Arrowed(s.current, s.suggested, s.decimals, s.units, 20.sp, 13.sp)
            }
            if (open) Chevron(up = true, onClick = onClose) else HarmonicButton("Done", onDone, kind = ButtonKind.Tinted, small = true)
        }
        if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)) {
            if (s.estimate != null) EstimatePlot(s, s.estimate, Modifier.padding(top = 10.dp).fillMaxWidth().height(92.dp).semantics { contentDescription = "${s.countLabel}, against the estimate" })
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                if (s.estimate != null) {
                    Cell("Estimate", format(s.estimate.value, s.decimals))
                    Cell("Range", s.estimate.range(s.decimals))
                }
                Cell(s.countLabel, "${s.count}")
            }
            HarmonicButton("Done", onDone, Modifier.fillMaxWidth())
        }
    }
}

private fun Estimate.range(decimals: Int) = "${format(lo, decimals)} to ${format(hi, decimals)}"

/**
 * The Tuning page: a card for each setting, with what was measured beside what is programmed, how
 * tightly, and from what. [carbRiseTest] is Start on Correction factor, and is not there without it.
 */
@Composable
fun TuningPage(insights: InsightsLink, tuning: TuningLink, carbRiseTest: RoundStart?, onBack: () -> Unit) {
    val settings = tuning(insights.answers?.let(InsightsModel::of), tuning.state)
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Tuning", onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            settings.forEach { SettingCard(it, start = carbRiseTest.takeIf { _ -> it.name == CORRECTION_FACTOR }) }
        }
    }
}

/** Two things at a row's two ends, the second under the first where large text leaves no room beside it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Ends(modifier: Modifier = Modifier, content: @Composable FlowRowScope.() -> Unit) =
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, content = content)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingCard(s: SettingTuning, start: RoundStart?) {
    HarmonicCard {
        Column(Modifier.padding(start = 16.dp, end = 14.dp, top = 13.dp, bottom = 14.dp)) {
            Ends {
                Text(s.name, style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium), modifier = Modifier.align(Alignment.CenterVertically))
                when {
                    s.suggestions.isNotEmpty() -> Text(listOfNotNull("Suggested", s.suggested).joinToString(" "), style = HarmonicType.Secondary.copy(color = HarmonicColors.Ink, fontWeight = FontWeight.SemiBold))
                    s.looksRight -> Text("Looks right", style = HarmonicType.Secondary)
                }
            }
            Ends(Modifier.padding(top = 4.dp, bottom = 10.dp)) {
                Text(
                    buildAnnotatedString {
                        val measured = s.measuredText ?: return@buildAnnotatedString append(NO_DATA)
                        withStyle(SpanStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = HarmonicColors.Ink)) { append(measured) }
                        withStyle(SpanStyle(fontSize = 13.sp)) { append(" ${s.units}") }
                    },
                    style = HarmonicType.Secondary,
                )
                s.programmedText?.let { Text("Programmed $it", style = HarmonicType.Secondary, modifier = Modifier.align(Alignment.Bottom)) }
            }
            PrecisionBar(s.range, 8.dp)
            if (s.range != null) Ends(Modifier.padding(top = 6.dp)) {
                Text(s.range.range(s.decimals), style = HarmonicType.Secondary.copy(fontSize = 13.sp))
                Text(listOfNotNull(s.range.precision, s.evidence).joinToString(" · "), style = HarmonicType.Secondary.copy(fontSize = 13.sp))
            }
            if (start != null) HarmonicButton("Start", start.open, Modifier.align(Alignment.End).padding(top = 8.dp), kind = ButtonKind.Tinted, enabled = start.enabled, small = true)
        }
    }
}
