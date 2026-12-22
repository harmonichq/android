package com.harmonichq.ui.tuning

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.ConfirmDialog
import com.harmonichq.ui.insights.Better
import com.harmonichq.ui.now.Ring
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType

/**
 * The running round, for Now: its step, what to do, how far along a step that takes time is, and Done where he
 * answers. A step done on the pump says so and has no button. [carbsNeeded] is the grams asked for while their card is not
 * up. At step 5 it has the report, which a tap opens by [onReport].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoundCard(r: RoundNow, report: RoundReport?, carbsNeeded: Int?, link: RoundLink, onReport: () -> Unit) {
    var ending by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .background(HarmonicColors.Surface, RoundedCornerShape(16.dp))
            .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 14.dp),
    ) {
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$CARB_RISE_TEST · Step ${r.step.count}", style = HarmonicType.Secondary.copy(fontSize = 13.sp), modifier = Modifier.weight(1f))
            if (r.step == RoundStep.ControlIqOff || r.step == RoundStep.ControlIqOn) Text(
                "On pump", style = HarmonicType.Label,
                modifier = Modifier.padding(end = 8.dp).background(HarmonicColors.Rail, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
            )
            if (r.step != RoundStep.ControlIqOn) IconButton(onClick = { ending = true }, modifier = Modifier.size(48.dp)) {
                Icon(HarmonicIcons.Close, contentDescription = "End round", tint = HarmonicColors.Meta, modifier = Modifier.size(22.dp))
            }
        }
        Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(r.says, style = HarmonicType.Title, modifier = Modifier.weight(1f))
            if (r.canLog || r.logging) Button(
                onClick = link::done,
                enabled = !r.logging,
                modifier = Modifier.heightIn(min = 48.dp),
                shape = RoundedCornerShape(24.dp),
                colors = ButtonDefaults.buttonColors(ButtonKind.MealTinted.container, ButtonKind.MealTinted.content, HarmonicColors.Rail, HarmonicColors.Meta),
                contentPadding = PaddingValues(horizontal = 20.dp),
            ) { Text("Done", style = HarmonicType.Button, maxLines = 1) }
        }
        Column(Modifier.padding(end = 8.dp)) {
            r.minutes?.let { (at, of) ->
                Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(HarmonicColors.Rule)) {
                    Box(Modifier.fillMaxWidth((at.toFloat() / of).coerceAtMost(1f)).fillMaxHeight().background(Better))
                }
            }
            val minutes = r.minutes?.let { (at, of) -> if (at < of) "$at of $of min" else "$at min" }
            when {
                r.notificationsOff -> State(InTheWay.NotificationsOff.label, HarmonicColors.Amber)
                r.notToday -> State("Not today", HarmonicColors.Amber)
                minutes != null -> FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    State(minutes)
                    r.rise?.let { State("Rise $it mg/dL") }
                }
            }
            if (r.notLogged) State("Not logged", HarmonicColors.GlucoseLow)
            if (carbsNeeded != null) State("Carbs needed $carbsNeeded g")
            if (r.step == RoundStep.ControlIqOn && report != null) Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (report.ready) Modifier.clickable(role = Role.Button, onClick = onReport) else Modifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Report", style = HarmonicType.Secondary, modifier = Modifier.weight(1f))
                if (report.ready) {
                    Text(report.word, style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium))
                    Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.padding(start = 6.dp).size(18.dp))
                } else Ring(16.dp)
            }
        }
    }
    if (ending) ConfirmDialog("End round", confirm = "End", onConfirm = { ending = false; link.end() }, onDismiss = { ending = false })
}

/** One short line under what to do. */
@Composable
private fun State(words: String, color: Color = HarmonicColors.Meta) =
    Text(words, style = HarmonicType.Secondary.copy(color = color), modifier = Modifier.padding(top = 6.dp))
