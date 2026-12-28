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
import com.harmonichq.ui.components.CardRow
import com.harmonichq.ui.components.CardSwitchRow
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.now.NowModel
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType
import java.math.BigDecimal
import java.time.LocalTime

/**
 * The suggestions as Settings sees them: whether suggested [boluses] and [carbs] needed each show a
 * card and a notification (off until he turns them on), the most insulin on board a suggestion may go up
 * to ([maxOnBoardHundredths]), the largest one suggestion may be, in minutes of basal
 * ([largestMinutes]), and whether Now's chart draws the [forecast]. With [mute] on, those of [muteBoluses] and
 * [muteCarbs] show on Now with no notification from [muteStart] to [muteEnd], by the phone's clock (#377).
 */
data class SuggestionSettings(
    val boluses: Boolean = false,
    val carbs: Boolean = false,
    val maxOnBoardHundredths: Int = 1_000,
    val largestMinutes: Int = 30,
    val forecast: Boolean = false,
    val mute: Boolean = false,
    val muteStart: LocalTime = LocalTime.of(23, 0),
    val muteEnd: LocalTime = LocalTime.of(7, 0),
    val muteBoluses: Boolean = true,
    val muteCarbs: Boolean = false,
) {
    /** Whether [at] is a muted time: from Start up to End, which can be the next morning. */
    fun mutedAt(at: LocalTime): Boolean = mute && if (muteStart < muteEnd) at >= muteStart && at < muteEnd else at >= muteStart || at < muteEnd

    /** Mute turned [on] or off. Turned on, it has something to mute: suggested boluses, if he had chosen neither. */
    fun turningMute(on: Boolean): SuggestionSettings = copy(mute = on, muteBoluses = muteBoluses || on && !muteCarbs)

    /** These two chosen, [boluses] and [carbs]. With neither, Mute is off. */
    fun muting(boluses: Boolean = muteBoluses, carbs: Boolean = muteCarbs): SuggestionSettings =
        copy(mute = mute && (boluses || carbs), muteBoluses = boluses, muteCarbs = carbs)

    /** What Settings' row reads. */
    internal val words: String get() = when {
        boluses && carbs -> "Boluses and carbs"
        boluses -> "Boluses"
        carbs -> "Carbs"
        else -> "Off"
    }
}

/** Settings' link to the suggestions. [settings] is read during composition: back it with Compose state. */
interface SuggestionsLink {
    val settings: SuggestionSettings
    fun turnBoluses(on: Boolean)
    fun turnCarbs(on: Boolean)
    fun turnForecast(on: Boolean)
    /** By [SuggestionSettings.turningMute]. */
    fun turnMute(on: Boolean)
    /** By [SuggestionSettings.muting]. */
    fun turnMuteBoluses(on: Boolean)
    fun turnMuteCarbs(on: Boolean)
    fun muteFrom(start: LocalTime)
    fun muteUntil(end: LocalTime)
}

/**
 * Settings → Suggestions (#166): Boluses and Carbs, a switch each; Max on board and Largest; Mute, which
 * opens [onMute]; then Forecast on chart. Nothing dims: the Forecast row on Now uses both limits whatever the switches say.
 * No setting here delivers without a tap.
 */
@Composable
fun SuggestionsPage(link: SuggestionsLink, onMute: () -> Unit, onBack: () -> Unit) {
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
            HarmonicCard {
                CardRow("Mute", onMute, value = if (s.mute) "${NowModel.at12(s.muteStart)} to ${NowModel.at12(s.muteEnd)}" else "Off")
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
