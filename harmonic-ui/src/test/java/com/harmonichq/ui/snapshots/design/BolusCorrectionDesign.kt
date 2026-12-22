package com.harmonichq.ui.snapshots.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.harmonichq.bolus.Quote
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicSwitch
import com.harmonichq.ui.now.NowModel
import com.harmonichq.ui.now.Oref0Answer
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType

/*
 * DESIGN ONLY, issue #165 (docs/design/bolus-correction.md). Throwaway drawings of the Bolus panel
 * with a Correction switch: they take no taps, ask no pump and are never in the app. Delete this
 * file and its pictures when #165 is built into NowPanelHost.kt, whose sizes these copy.
 */

/**
 * One drawn moment of the panel. [on] is the calculator's whole answer, with its correction; with
 * [correction] off, the dose is its carbs alone. [typed] and [preBolusLine] are hundredths.
 */
internal class CorrectionDrawing(
    val on: Quote,
    val correction: Boolean,
    val pumpOnBoard: Int = 80,
    val typed: Int? = null,
    val preBolusLine: Int? = null,
    val oref0: Oref0Answer? = null,
) {
    val job = if (preBolusLine != null) "Finish" else "Bolus"
    /** What the correction does to the dose: the blood sugar's part less the on board taken off. */
    val effect = on.forBloodSugar + on.onBoard
    val offered = (if (correction) on.hundredths else on.forCarbs) - (preBolusLine ?: 0)
    val dose = typed ?: offered
    /** Below 70 with Correction off, and something not taken off. */
    val warns = !correction && (on.bloodSugar ?: 100) < 70 && effect < 0
}

/** Entry: the Pre-bolus switch, the two boxes, then Correction, and the red line below 70. */
@Composable
internal fun ColumnScope.EntryDrawing(d: CorrectionDrawing) {
    if (d.preBolusLine == null) SwitchRow("Pre-bolus", false) else Spacer(Modifier.height(6.dp))
    Boxes(Triple("Carbs", d.on.carbs.toString(), "g"), Triple("Blood sugar", d.on.bloodSugar?.toString() ?: "", null))
    val none = d.on.bloodSugar == null
    SwitchRow(
        "Correction", d.correction && !none,
        Modifier.padding(top = 6.dp).alpha(if (none) 0.45f else 1f),
        amount = if (d.correction && !none) signed(d.effect) else null,
    )
    if (d.warns) Below70(d.effect, Modifier.padding(bottom = 4.dp))
    HarmonicButton("Next", onClick = {}, modifier = Modifier.padding(top = 6.dp, bottom = 16.dp).fillMaxWidth())
}

/** Entry with Pre-bolus on: as shipped, with no Correction switch. */
@Composable
internal fun ColumnScope.PreBolusEntryDrawing() {
    SwitchRow("Pre-bolus", true)
    Boxes(Triple("Target", "80", null), Triple("Blood sugar", "212", null), swap = true)
    HarmonicButton("Next", onClick = {}, modifier = Modifier.padding(top = 12.dp, bottom = 16.dp).fillMaxWidth())
}

/** Compare: with Correction off, the pump's Blood sugar and On board stand over "not used", red below 70. */
@Composable
internal fun ColumnScope.CompareDrawing(d: CorrectionDrawing) {
    val o = d.oref0!!
    val unused = if (d.correction) null else "not used"
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp)) {
        Spacer(Modifier.weight(1f))
        for (head in listOf("Pump", "oref0")) Text(head, style = HarmonicType.Label, textAlign = TextAlign.End, modifier = Modifier.width(104.dp))
    }
    TableRow("Blood sugar", Triple(d.on.bloodSugar.toString(), null, unused ?: "target ${d.on.target}"), Triple("${o.bg}", null, "heading to ${o.headingTo}"), low = d.warns)
    TableRow("On board", Triple(units(d.pumpOnBoard), "U", unused), Triple(units(o.onBoard!!), "U", null), low = d.warns)
    TableRow("Carbs", Triple("${d.on.carbs}", "g", null), Triple("${o.carbsOnBoard}", "g", "on board"))
    TableRow("Insulin", Triple(units(d.offered), "U", null), Triple(units(o.required!!), "U", "required"), rule = false)
    Row(Modifier.padding(top = 12.dp, bottom = 16.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Field(d.job, units(d.dose), "U", true, Modifier.weight(1.2f))
        HarmonicButton("Next", onClick = {}, modifier = Modifier.weight(1f).fillMaxHeight())
    }
}

/** Recap: the same lines; what Correction off left out is named under its line, whose amount is 0.00. */
@Composable
internal fun ColumnScope.RecapDrawing(d: CorrectionDrawing) {
    val q = d.on
    Line("Carbs", "${q.carbs} g, 1 U per 10 g", units(q.forCarbs))
    if (q.bloodSugar != null) {
        if (d.correction) {
            Line("Blood sugar", "${q.bloodSugar}, target ${q.target}, 1 U per ${q.correctionFactor}", signed(q.forBloodSugar))
            Line("On board", null, signed(q.onBoard))
        } else {
            Line("Blood sugar", "${q.bloodSugar}, target ${q.target}, ${signed(q.forBloodSugar)} U not used", "0.00", quiet = true)
            Line("On board", "${signed(q.onBoard)} U not used", "0.00", quiet = true)
        }
    }
    d.preBolusLine?.let { Line("Pre-bolus", "2:15 PM, below target", signed(-it)) }
    if (d.dose != d.offered) Line("Adjusted", null, signed(d.dose - d.offered))
    Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(d.job, style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
        Text(amount(units(d.dose), "U", 44.sp), style = hero(44.sp), maxLines = 1)
    }
    if (d.warns) Below70(d.effect, Modifier.padding(bottom = 12.dp))
    HarmonicButton("Deliver", onClick = {}, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun SwitchRow(name: String, on: Boolean, modifier: Modifier = Modifier, amount: String? = null) {
    Row(modifier.padding(top = 4.dp).fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = HarmonicType.Body, modifier = Modifier.weight(1f))
        if (amount != null) {
            Text(amount(amount, "U", 17.sp), style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(end = 14.dp))
        }
        HarmonicSwitch(on)
    }
}

/** The red line, with its icon so colour is not the only signal. */
@Composable
private fun Below70(effect: Int, modifier: Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(HarmonicIcons.Warn, contentDescription = null, tint = HarmonicColors.GlucoseLow, modifier = Modifier.size(20.dp))
        Text("Below 70, ${units(-effect)} U not taken off", style = HarmonicType.Secondary.copy(fontWeight = FontWeight.Medium, color = HarmonicColors.GlucoseLow))
    }
}

/** The first box has the keys; [swap] draws it on the right, as a pre-bolus's Target is. */
@Composable
private fun Boxes(first: Triple<String, String, String?>, second: Triple<String, String, String?>, swap: Boolean = false) {
    val boxes = listOf(first to true, second to false).let { if (swap) it.reversed() else it }
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for ((b, focused) in boxes) Field(b.first, b.second, b.third, focused, Modifier.weight(1f))
    }
}

@Composable
private fun Field(label: String, value: String, unit: String?, focused: Boolean, modifier: Modifier) {
    Column(
        modifier
            .background(HarmonicColors.Rail, RoundedCornerShape(16.dp))
            .border(2.dp, if (focused) HarmonicColors.Primary else Color.Transparent, RoundedCornerShape(16.dp))
            .padding(start = 16.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Text(label, style = HarmonicType.Secondary)
        Row(Modifier.height(48.dp).padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            if (value.isEmpty() && !focused) {
                Text("No reading", style = HarmonicType.Body.copy(fontSize = 20.sp, fontWeight = FontWeight.Medium, color = HarmonicColors.Amber), maxLines = 1)
            } else {
                Text(value, style = hero(36.sp), maxLines = 1)
            }
            if (focused) Box(Modifier.width(2.dp).height(42.dp).background(HarmonicColors.Primary))
            if (unit != null) Text(unit, style = HarmonicType.Secondary.copy(fontSize = 18.sp), modifier = Modifier.padding(start = 6.dp, top = 8.dp))
        }
    }
}

@Composable
private fun TableRow(name: String, pump: Triple<String, String?, String?>, oref0: Triple<String, String?, String?>, rule: Boolean = true, low: Boolean = false) {
    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = HarmonicType.Body, modifier = Modifier.weight(1f), maxLines = 1)
        for ((i, cell) in listOf(pump, oref0).withIndex()) {
            val (number, unit, under) = cell
            Column(Modifier.width(104.dp), horizontalAlignment = Alignment.End) {
                Text(
                    if (unit == null) buildAnnotatedString { append(number) } else amount(number, unit, 18.sp),
                    style = HarmonicType.Body.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), maxLines = 1,
                )
                if (under != null) {
                    val red = low && i == 0
                    Text(under, style = if (red) HarmonicType.Label.copy(fontWeight = FontWeight.SemiBold, color = HarmonicColors.GlucoseLow) else HarmonicType.Label, maxLines = 1)
                }
            }
        }
    }
    if (rule) HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
}

@Composable
private fun Line(name: String, how: String?, value: String, quiet: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = HarmonicType.Body)
            if (how != null) Text(how, style = HarmonicType.Secondary.copy(fontSize = 14.sp), modifier = Modifier.padding(top = 3.dp))
        }
        Text(
            amount(value, "U", 22.sp),
            style = HarmonicType.Body.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = if (quiet) HarmonicColors.Meta else HarmonicColors.Ink),
        )
    }
    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
}

private fun hero(size: TextUnit) =
    HarmonicType.Title.copy(fontSize = size, lineHeight = size * 1.15f, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.03).em)

private fun amount(number: String, unit: String, size: TextUnit) = buildAnnotatedString {
    append(number)
    withStyle(SpanStyle(fontSize = size * (if (size.value > 17f) 0.55f else 0.76f), fontWeight = FontWeight.Normal, color = HarmonicColors.Meta, letterSpacing = 0.sp)) { append(" $unit") }
}

private fun units(hundredths: Int) = NowModel.hundredths(hundredths)

private fun signed(hundredths: Int) = when {
    hundredths < 0 -> "− ${units(-hundredths)}"
    hundredths > 0 -> "+ ${units(hundredths)}"
    else -> units(0)
}
