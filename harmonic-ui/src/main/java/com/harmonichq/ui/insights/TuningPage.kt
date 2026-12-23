package com.harmonichq.ui.insights

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.components.HarmonicSwitch
import com.harmonichq.ui.components.PillButton
import com.harmonichq.ui.components.Segments
import com.harmonichq.ui.components.Working
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType
import com.harmonichq.ui.tuning.CARB_RATIO
import com.harmonichq.ui.tuning.CARB_RISE_TEST
import com.harmonichq.ui.tuning.FAST_CARBS

// --- Pieces -------------------------------------------------------------------

private const val NO_DATA = "No data"
private const val START_TEST = "Start test"

/** "0.67 to 1.15". */
private fun SettingTuning.printed(range: Estimate) = "${format(range.lo, decimals)} to ${format(range.hi, decimals)}"

/** A figure with its unit after it in grey: "0.67 to 1.15 U/h". */
@Composable
private fun Figure(value: String, unit: String?, size: TextUnit, modifier: Modifier = Modifier) = Text(
    buildAnnotatedString {
        append(value)
        if (unit != null) withStyle(SpanStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, color = HarmonicColors.Meta)) { append(" $unit") }
    },
    modifier, style = HarmonicType.Body.copy(fontSize = size, fontWeight = FontWeight.SemiBold),
)

@Composable
private fun NoData(size: TextUnit, modifier: Modifier = Modifier) =
    Text(NO_DATA, modifier, style = HarmonicType.Body.copy(fontSize = size, fontWeight = FontWeight.Medium, color = HarmonicColors.Meta))

/** What [s] asks for, "0.85 → 0.76", under its [heading]. */
@Composable
private fun Move(s: SettingSuggestion, heading: String?, unit: String?, blue: Boolean = false) = Column {
    if (heading != null) Text(heading, style = Small.copy(color = if (blue) HarmonicColors.Primary else HarmonicColors.Meta))
    Figure("${format(s.current, s.decimals)} → ${format(s.suggested, s.decimals)}", unit, 20.sp)
}

@Composable
private fun Rule() = HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)

@Composable
private fun Next(modifier: Modifier = Modifier) = Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = modifier.size(18.dp))

private val CardTitle = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold)

/** Two things at a row's two ends, on one [middle] line where they differ in height, the second under the first where large text leaves no room beside it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Ends(modifier: Modifier = Modifier, middle: Boolean = false, content: @Composable FlowRowScope.() -> Unit) = FlowRow(
    modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, content = content,
    itemVerticalAlignment = if (middle) Alignment.CenterVertically else Alignment.Top,
)

/** A page of cards under Back and its [title], with the engine's working marks as Insights has them. */
@Composable
private fun CardsPage(title: String, insights: InsightsLink, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize()) {
    BackTopBar(title, onBack, updating = insights.answers != null && insights.updating)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        content()
        if (insights.answers == null && insights.updating) Working(Modifier.padding(top = 68.dp))
    }
}

// --- Insights -----------------------------------------------------------------

/**
 * Tuning on Insights, laid out as Patterns under it: its title, which opens the Tuning page, then a row for each setting
 * with its range and band, which opens the setting's page. Under them a line for each suggestion, which opens that page with it chosen.
 */
@Composable
internal fun TuningSection(
    settings: List<SettingTuning>,
    onPage: () -> Unit,
    onSetting: (Setting, SettingSuggestion?) -> Unit,
    onSnooze: (SettingSuggestion) -> Unit,
    onDone: (SettingSuggestion) -> Unit,
) = Column {
    SectionHeader("Tuning", onPage)
    settings.forEach { s ->
        SectionRow({ onSetting(s.setting, null) }) {
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Ends(Modifier.weight(1f), middle = true) {
                    Text(s.setting.title, style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium))
                    Text(s.whole.range?.let(s::printed) ?: NO_DATA, style = HarmonicType.Secondary)
                }
                Next()
            }
            Band(s.whole, 24.dp, Modifier.padding(top = 6.dp, bottom = 10.dp))
            s.suggestions.forEach { line ->
                key(line.subject) {
                    SnoozeSwipe(onSnooze = { onSnooze(line) }) {
                        Ends(Modifier.clickable { onSetting(s.setting, line) }.padding(bottom = 6.dp), middle = true) {
                            Move(line, s.heading(line), s.units)
                            PillButton("Done", { onDone(line) })
                        }
                    }
                }
            }
        }
    }
}

// --- Tuning -------------------------------------------------------------------

/**
 * The Tuning page: a card for each setting, with its range against the pump's value and the first of what is
 * suggested. [starts] has Start test for each setting that has one.
 */
@Composable
fun TuningPage(insights: InsightsLink, tuning: TuningLink, starts: Map<Setting, RoundStart>, onSetting: (Setting) -> Unit, onBack: () -> Unit) {
    val settings = tuning(insights.answers?.let(InsightsModel::of), tuning.state)
    CardsPage("Tuning", insights, onBack) {
        settings.forEach { SettingCard(it, starts[it.setting]) { onSetting(it.setting) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingCard(s: SettingTuning, start: RoundStart?, onClick: () -> Unit) {
    HarmonicCard {
        Column(Modifier.clickable(onClick = onClick).padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 14.dp)) {
            Row(Modifier.heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Ends(Modifier.weight(1f), middle = true) {
                    Text(s.setting.title, style = CardTitle)
                    if (start != null) PillButton(START_TEST, start.open, enabled = start.enabled)
                }
                Next()
            }
            Ends {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Measured", style = Small, modifier = Modifier.alignByBaseline())
                    val range = s.whole.range
                    if (range == null) NoData(20.sp, Modifier.alignByBaseline()) else Figure(s.printed(range), s.units, 20.sp, Modifier.alignByBaseline())
                }
                s.evidence?.let { Text(it, style = Small, modifier = Modifier.align(Alignment.Bottom).padding(bottom = 3.dp)) }
            }
            Band(s.whole, 34.dp, Modifier.padding(top = 8.dp))
            OnPump(s, s.whole, Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp))
            s.suggestions.firstOrNull()?.let { first ->
                Column(Modifier.padding(top = 8.dp)) { Rule() }
                Ends(Modifier.padding(top = 8.dp), middle = true) {
                    Text("Suggested", style = HarmonicType.Secondary.copy(color = HarmonicColors.Primary))
                    val hours = s.suggestedHours
                    val (value, after) = if (hours == null) format(first.suggested, s.decimals) to s.units else hours to (s.suggestions.size - 1).takeIf { it > 0 }?.let { "+$it" }
                    Text(
                        buildAnnotatedString {
                            append(value)
                            if (after != null) withStyle(SpanStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, color = HarmonicColors.Meta)) { append(" $after") }
                        },
                        style = HarmonicType.Body.copy(fontSize = if (hours == null) 20.sp else 17.sp, fontWeight = FontWeight.SemiBold, color = HarmonicColors.Primary),
                    )
                }
            }
        }
    }
}

// --- A setting ----------------------------------------------------------------

/**
 * One setting: what was measured with every reading in it, what is suggested, where the readings came from, and its
 * test. With several suggestions, [first] is chosen to begin with, or else the first of them, and what is
 * measured is that one's hours. [starts] has Start test for each setting that has one. [bedtime] is Overnight basal's Ask to test at bedtime and [correction] Correction factor's, not there without it. [onSource] opens a source's readings, for the suggestion chosen.
 */
@Composable
fun SettingPage(
    setting: Setting, first: String?, insights: InsightsLink, tuning: TuningLink, starts: Map<Setting, RoundStart>, bedtime: BedtimeSwitch?,
    onSource: (Source, SettingSuggestion?) -> Unit, onBack: () -> Unit, correction: BedtimeSwitch? = null,
) {
    val model = insights.answers?.let(InsightsModel::of)
    val s = tuning(model, tuning.state).first { it.setting == setting }
    var subject by rememberSaveable { mutableStateOf(first) }
    val chosen = s.chosen(subject)
    val shown = s.of(chosen)
    WithUndo(insights, tuning, snoozed(model, tuning.state)) { snooze ->
        val onDone = { it: SettingSuggestion -> done(it, insights, tuning) }
        CardsPage(setting.title, insights, onBack) {
            HarmonicCard {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    MeasuredFigures(s, shown)
                    BandPlot(s, shown, Modifier.padding(top = 10.dp))
                    if (chosen != null && s.suggestions.size == 1) {
                        Column(Modifier.padding(top = 10.dp)) { Rule() }
                        Ends(Modifier.padding(top = 4.dp), middle = true) {
                            Move(chosen, "Suggested", null, blue = true)
                            Answers({ snooze(chosen) }, { onDone(chosen) })
                        }
                    }
                }
            }
            if (s.suggestions.size > 1) SuggestedCard(s, chosen, { subject = it.subject }, snooze, onDone)
            if (shown.sources.isNotEmpty()) ReadingsCard(s, shown.sources) { onSource(it, chosen) }
            starts[setting]?.let { TestsCard(setting, it, tuning, correction.takeIf { setting == Setting.CorrectionFactor }) }
            if (setting == Setting.OvernightBasal && bedtime != null) BedtimeCard(bedtime)
        }
    }
}

/** The suggestion a page shows: the one with [subject] or, once that has gone, the first. */
private fun SettingTuning.chosen(subject: String?) = suggestions.firstOrNull { it.subject == subject } ?: suggestions.firstOrNull()

@Composable
private fun MeasuredFigures(s: SettingTuning, m: Measurement) = Ends {
    Column {
        Text(listOfNotNull("Measured", m.hours).joinToString(" "), style = Small)
        if (m.range == null) NoData(22.sp) else Figure(s.printed(m.range), s.units, 22.sp)
    }
    if (m.range != null) Column(horizontalAlignment = Alignment.End) {
        Text("Estimate", style = Small)
        Figure(s.lowToHigh(m.measured).orEmpty(), m.range.margin?.let { "±${format(it, 0)} %" }, 22.sp)
    }
}

/** Snooze, and Done as the screen's filled button. */
@Composable
private fun Answers(onSnooze: () -> Unit, onDone: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    TextButton(onClick = onSnooze) { Text("Snooze", style = HarmonicType.Button.copy(fontSize = 15.sp, color = HarmonicColors.Primary)) }
    PillButton("Done", onDone, kind = ButtonKind.Primary)
}

@Composable
private fun SuggestedCard(s: SettingTuning, chosen: SettingSuggestion?, onChoose: (SettingSuggestion) -> Unit, onSnooze: (SettingSuggestion) -> Unit, onDone: (SettingSuggestion) -> Unit) {
    HarmonicCard {
        CardHeader("Suggested", Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp)) { Text(s.units, style = Small) }
        s.suggestions.forEachIndexed { i, line ->
            val on = line == chosen
            Column(Modifier.selectable(selected = on, onClick = { onChoose(line) }).background(if (on) HarmonicColors.Rule else HarmonicColors.Surface).padding(horizontal = 16.dp)) {
                if (i > 0 && !on && s.suggestions[i - 1] != chosen) Rule()
                Row(Modifier.heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
                    Ends(middle = true) {
                        Move(line, s.heading(line), null)
                        if (on) Answers({ onSnooze(line) }, { onDone(line) }) else PillButton("Done", { onDone(line) })
                    }
                }
            }
        }
        Box(Modifier.padding(bottom = 8.dp))
    }
}

@Composable
private fun CardHeader(title: String, modifier: Modifier = Modifier, end: @Composable RowScope.() -> Unit = {}) =
    Row(modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        Ends(middle = true) {
            Text(title, style = CardTitle)
            Row(verticalAlignment = Alignment.CenterVertically, content = end)
        }
    }

private val CountColumn = Modifier.widthIn(min = 44.dp)
private val ValueColumn = Modifier.widthIn(min = 62.dp)

/** A row for each source, which opens its readings. */
@Composable
private fun ReadingsCard(s: SettingTuning, sources: List<Source>, onSource: (Source) -> Unit) {
    HarmonicCard {
        CardHeader("Readings", Modifier.padding(start = 16.dp, end = 36.dp, top = 14.dp, bottom = 4.dp)) {
            Text("Count", style = Small.copy(textAlign = TextAlign.End), modifier = CountColumn)
            Text(s.units, style = Small.copy(textAlign = TextAlign.End), modifier = ValueColumn.padding(start = 4.dp))
        }
        sources.forEach { source ->
            val ink = if (source.counted) HarmonicColors.Ink else HarmonicColors.Meta
            Column(Modifier.clickable { onSource(source) }.padding(start = 16.dp, end = 16.dp)) {
                Rule()
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(source.name, style = HarmonicType.Secondary.copy(color = ink))
                        if (!source.counted) Text("Not counted", style = Small)
                    }
                    Text("${source.readings.size}", style = HarmonicType.Secondary.copy(textAlign = TextAlign.End), modifier = CountColumn)
                    Text(source.value.orEmpty(), style = HarmonicType.Secondary.copy(color = ink, fontWeight = FontWeight.Medium, textAlign = TextAlign.End), modifier = ValueColumn)
                    Next(Modifier.padding(start = 2.dp))
                }
            }
        }
        Box(Modifier.padding(bottom = 4.dp))
    }
}

/** [setting]'s test by day: [start], and the grams its start panel opens on; and [bedtime], for the one it has at night. */
@Composable
private fun TestsCard(setting: Setting, start: RoundStart, tuning: TuningLink, bedtime: BedtimeSwitch?) {
    val ratio = setting == Setting.CarbRatio
    HarmonicCard {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp)) {
            CardHeader("Tests", Modifier.padding(bottom = 4.dp))
            Rule()
            TestRow(if (ratio) CARB_RATIO else CARB_RISE_TEST, if (ratio) "3 h 30 min" else "2 h") { PillButton(START_TEST, start.open, enabled = start.enabled) }
            Rule()
            TestRow("Fast carbs", null) {
                val grams = if (ratio) tuning.state.ratioCarbs else tuning.state.fastCarbs
                Segments(FAST_CARBS.map { "$it g" }, FAST_CARBS.indexOf(grams)) { FAST_CARBS[it].let(if (ratio) tuning::ratioCarbs else tuning::fastCarbs) }
            }
            if (bedtime != null) {
                Rule()
                BedtimeRow(bedtime)
            }
        }
    }
}

/** A setting's test that starts at bedtime alone: whether the app asks then. */
@Composable
private fun BedtimeCard(bedtime: BedtimeSwitch) {
    HarmonicCard {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp)) {
            CardHeader("Tests", Modifier.padding(bottom = 4.dp))
            Rule()
            BedtimeRow(bedtime)
        }
    }
}

@Composable
private fun BedtimeRow(bedtime: BedtimeSwitch) = TestRow(
    "Ask to test at bedtime", bedtime.under.joinToString("\n").ifEmpty { null }, Modifier.toggleable(bedtime.on, enabled = bedtime.enabled, role = Role.Switch, onValueChange = bedtime.onChange),
) { Box(Modifier.alpha(if (bedtime.enabled) 1f else 0.45f)) { HarmonicSwitch(bedtime.on) } }

@Composable
private fun TestRow(name: String, under: String?, modifier: Modifier = Modifier, end: @Composable () -> Unit) =
    Row(modifier.heightIn(min = 52.dp).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Ends(middle = true) {
            Column {
                Text(name, style = HarmonicType.Secondary.copy(color = HarmonicColors.Ink))
                if (under != null) Text(under, style = Small)
            }
            end()
        }
    }

// --- A source -----------------------------------------------------------------

/** A source's readings, newest first: when each was, what it was made of, and its value. Nothing on it can be changed. */
@Composable
fun SourcePage(setting: Setting, name: String, subject: String?, insights: InsightsLink, tuning: TuningLink, onBack: () -> Unit) {
    val s = tuning(insights.answers?.let(InsightsModel::of), tuning.state).first { it.setting == setting }
    val source = s.of(s.chosen(subject)).sources.firstOrNull { it.name == name }
    CardsPage(name, insights, onBack) {
        if (source != null) HarmonicCard {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 28.dp).padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (source.counted) "" else "Not counted", style = CardTitle.copy(color = HarmonicColors.Meta), modifier = Modifier.weight(1f))
                    Text(source.units ?: s.units, style = Small)
                }
                source.readings.sortedByDescending { it.at }.forEach { r ->
                    Rule()
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            r.at?.let { Text("${day(it.toLocalDate())}, ${time(it.hour * 60 + it.minute)}", style = HarmonicType.Secondary.copy(color = HarmonicColors.Ink)) }
                            r.made?.let { Text(it, style = Small) }
                        }
                        Text(format(r.value, source.decimals ?: s.decimals), style = HarmonicType.Secondary.copy(color = HarmonicColors.Ink, fontWeight = FontWeight.Medium))
                    }
                }
            }
        }
    }
}
