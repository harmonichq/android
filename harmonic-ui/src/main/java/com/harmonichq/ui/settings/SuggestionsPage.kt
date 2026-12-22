package com.harmonichq.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.CardSwitchRow
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType
import java.math.BigDecimal

/**
 * oref0's suggestions as Settings sees them: whether suggested [boluses] and [carbs] needed each show a
 * card and a notification (off until he turns them on), the most insulin on board oref0 may suggest up
 * to ([maxOnBoardHundredths], its max_iob), the largest one suggestion may be, in minutes of basal
 * ([largestMinutes]), and whether Now's chart draws oref0's [forecast].
 */
data class SuggestionSettings(
    val boluses: Boolean = false,
    val carbs: Boolean = false,
    val maxOnBoardHundredths: Int = 1_000,
    val largestMinutes: Int = 30,
    val forecast: Boolean = false,
) {
    /** What Settings' row reads. */
    internal val words: String get() = when {
        boluses && carbs -> "Boluses and carbs"
        boluses -> "Boluses"
        carbs -> "Carbs"
        else -> "Off"
    }
}

/** Settings' link to oref0's suggestions. [settings] is read during composition: back it with Compose state. */
interface SuggestionsLink {
    val settings: SuggestionSettings
    fun turnBoluses(on: Boolean)
    fun turnCarbs(on: Boolean)
    fun turnForecast(on: Boolean)
}

/**
 * Settings → Suggestions (#166): Boluses and Carbs, a switch each; Max on board and Largest; then
 * Forecast on chart. Nothing dims: oref0's row on Now uses both limits whatever the switches say.
 * No setting here delivers without a tap.
 */
@Composable
fun SuggestionsPage(link: SuggestionsLink, onBack: () -> Unit) {
    val s = link.settings
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Suggestions", onBack)
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HarmonicCard {
                CardSwitchRow("Boluses", s.boluses, link::turnBoluses)
                CardSwitchRow("Carbs", s.carbs, link::turnCarbs, divider = true)
            }
            HarmonicCard {
                Value("Max on board", BigDecimal(s.maxOnBoardHundredths).movePointLeft(2).setScale(2).toPlainString(), "U")
                HorizontalDivider(Modifier.padding(start = 16.dp, end = 14.dp), thickness = 1.dp, color = HarmonicColors.Rule)
                Value("Largest", s.largestMinutes.toString(), "min of basal")
            }
            HarmonicCard { CardSwitchRow("Forecast on chart", s.forecast, link::turnForecast) }
        }
    }
}

/** A row that shows a setting: its name, and its value with the unit after it. */
@Composable
private fun Value(name: String, value: String, unit: String) {
    Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 16.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = HarmonicType.Body, modifier = Modifier.weight(1f))
        Text(
            buildAnnotatedString {
                append(value)
                withStyle(SpanStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal, color = HarmonicColors.Meta)) { append(" $unit") }
            },
            style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold),
        )
    }
}
