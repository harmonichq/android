package com.harmonichq.ui.insights

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.HarmonicSwitch
import com.harmonichq.ui.components.PillButton
import com.harmonichq.ui.components.WorkingMark
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType
import com.harmonichq.ui.tuning.CARB_RISE_TEST
import com.harmonichq.ui.tuning.OVERNIGHT_CORRECTION

private const val NO_DATA = "No data"
private const val EVERYDAY = "Everyday"
private const val LOWS = "Lows"

/** The tests a setting has, by what its page calls them. */
enum class Test(val title: String, val setting: Setting) {
    Night("Overnight test", Setting.Basal),
    Ratio("Ratio test", Setting.CarbRatio),
    CarbRise(CARB_RISE_TEST, Setting.CorrectionFactor),
    NightCorrection(OVERNIGHT_CORRECTION, Setting.CorrectionFactor),
}

/** What a test's row does: [start] opens its panel, or [switch] asks for it at bedtime. While it runs, [onNow] opens Now instead. */
class TestControl(val start: RoundStart? = null, val switch: BedtimeSwitch? = null, val onNow: (() -> Unit)? = null)

/** Where a setting's page leads. A time of day is named by a minute of it. */
class TuningPages(
    val test: (Test) -> Unit = {}, val readings: (Setting, Int) -> Unit = { _, _ -> }, val lows: (Int) -> Unit = {}, val factorReadings: () -> Unit = {}, val change: (String) -> Unit = {},
)

// --- Pieces -------------------------------------------------------------------

/** The words over and under a figure. */
internal val Small = HarmonicType.Secondary.copy(fontSize = 13.sp)
private val Semibold = HarmonicType.Secondary.copy(color = HarmonicColors.Ink, fontWeight = FontWeight.SemiBold)
private val Big = HarmonicType.Body.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
private val Side = Modifier.padding(horizontal = 20.dp)

@Composable
private fun Line() = HorizontalDivider(Side, thickness = 1.dp, color = HarmonicColors.Rule)

@Composable
private fun Next(modifier: Modifier = Modifier) = Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = modifier.size(16.dp))

/** A page of rows, edge to edge, under Back and its [title]. */
@Composable
internal fun RowsPage(title: String, onBack: () -> Unit, detail: String? = null, updating: Boolean = false, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize()) {
    BackTopBar(title, onBack, updating, detail)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 20.dp), content = content)
}

/** A row of the page, tapped anywhere with [onClick], over the line that begins it. */
@Composable
private fun Line(onClick: (() -> Unit)? = null, least: Int = 56, content: @Composable RowScope.() -> Unit) {
    Line()
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).heightIn(min = least.dp).padding(horizontal = 20.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically, content = content,
    )
}

@Composable
private fun Heading(words: String) = Text(words, style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold), modifier = Side.padding(top = 20.dp, bottom = 4.dp))

/** A value with its [unit] after it in grey. */
private fun withUnit(value: String, unit: String) = buildAnnotatedString {
    append(value)
    withStyle(SpanStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, color = HarmonicColors.Meta)) { append(" $unit") }
}

/** "8.0 → 7.2", the old value in grey. */
private fun arrowed(setting: Setting, from: Double, to: Double) = buildAnnotatedString {
    withStyle(SpanStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, color = HarmonicColors.Meta)) { append("${setting.print(from)} → ") }
    append(setting.print(to))
}

// --- The Tuning tab -----------------------------------------------------------

/** What waits on a setting, the first that applies: its suggestions, the change being watched, one set aside, or nothing measured at all. */
private fun SettingTuning.waits(): Pair<String, Color>? {
    val asked = suggestions
    val watched = watched
    return when {
        asked.size > 1 -> "${asked.size} suggested" to HarmonicColors.Primary
        asked.size == 1 -> asked.single().let { setting.print(it.current, it.suggested) } to HarmonicColors.Primary
        watched != null -> "Day ${watched.daysElapsed} of ${watched.daysRequired}" to HarmonicColors.Amber
        snoozed.isNotEmpty() -> "Snoozed" to HarmonicColors.Meta
        stretches.all { it.measured == null } -> NO_DATA to HarmonicColors.Meta
        else -> null
    }
}

/**
 * The settings on Insights' Tuning tab, each with what the pump has, its day in short, and what waits; a tap opens its page. Nothing is done here. While [working] on the
 * engine's first answers, what it measures is not known yet.
 */
@Composable
internal fun TuningSection(settings: List<SettingTuning>, working: Boolean, onSetting: (Setting) -> Unit) = Column {
    settings.forEach { s ->
        val waiting = working && s.setting != Setting.CorrectionFactor
        Column(Modifier.clickable { onSetting(s.setting) }.padding(top = 18.dp, bottom = 12.dp)) {
            Row(Side.padding(bottom = 8.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(s.setting.title, style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold))
                    val onPump = s.onPump
                    if (onPump != null) Text("$onPump ${s.setting.units}", style = Small) else OnPumpUnknown()
                }
                Row(Modifier.height(22.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!waiting) s.waits()?.let { (words, color) -> Text(words, style = Semibold.copy(color = color, fontWeight = if (color == HarmonicColors.Meta) FontWeight.Normal else FontWeight.SemiBold)) }
                    Next()
                }
            }
            if (!waiting && (s.onPump != null || s.stretches.any { it.measured != null })) DayRow(s, Scale.of(s), 96.dp)
        }
    }
    if (working) WorkingMark(Modifier.fillMaxWidth().padding(top = 40.dp)) else HourAxis()
}

@Composable
private fun OnPumpUnknown() = Text(
    buildAnnotatedString {
        append("On pump ")
        withStyle(SpanStyle(color = HarmonicColors.Ink, fontWeight = FontWeight.SemiBold)) { append("Unknown") }
    },
    style = Small,
)

// --- A setting ----------------------------------------------------------------

/**
 * One setting's page: its day, what was measured for the time of day chosen on it, and what waits there, then its tests, as [tests] has them, and the hours' earlier changes.
 * It opens on the first time of day with something to do, and stays on the one he chose or answered.
 */
@Composable
fun SettingPage(setting: Setting, insights: InsightsLink, tuning: TuningLink, tests: Map<Test, TestControl>, pages: TuningPages, onBack: () -> Unit) {
    val model = insights.answers?.let(InsightsModel::of)
    val s = tuning(model, tuning.state).first { it.setting == setting }
    var minute by rememberSaveable { mutableStateOf<Int?>(null) }
    val chosen = minute?.let { at -> s.stretches.indexOfFirst { at in it } } ?: s.first
    val p = s.stretches[chosen]
    val here = p.hours.first().from
    val working = model == null && insights.updating && setting != Setting.CorrectionFactor
    WithUndo(insights, tuning, snoozed(model, tuning.state)) { snooze ->
        RowsPage(setting.title, onBack, updating = model != null && insights.updating) {
            val nothing = s.stretches.all { it.measured == null && it.readings.isEmpty() && it.suggestion == null }
            when {
                working -> {
                    Legend(s, p)
                    Scale.of(s)?.let { scale -> Box(Modifier.height(40.dp).clipToBounds()) { DayChart(s, chosen, scale, rings = emptyList()) } }
                    WorkingMark(Modifier.fillMaxWidth().padding(top = 110.dp, bottom = 110.dp))
                }
                nothing -> {
                    NeverMeasured(s)
                    if (setting == Setting.CorrectionFactor && tuning.state.sources.any { it.readings.isNotEmpty() }) Line(onClick = pages.factorReadings) {
                        Text("Readings", style = HarmonicType.Secondary.copy(color = HarmonicColors.Ink), modifier = Modifier.weight(1f))
                        Next()
                    }
                }
                else -> {
                    Legend(s, p)
                    Scale.of(s)?.let { scale -> DayChart(s, chosen, scale) { minute = s.stretches[it].hours.first().from } }
                    Figures(s, p, tuning.state, pages, here)
                }
            }
            p.suggestion?.let { asked ->
                Suggested(asked, { minute = here; snooze(asked) }, { minute = here; done(asked, insights, tuning) }, onLows = { pages.lows(here) }) { NotSaved(insights, asked, Modifier.padding(bottom = 12.dp)) }
            }
            p.watched?.let { Watched(it) { pages.change(it.trialId) } }
            p.snoozed?.let { aside ->
                Snoozed(aside) { minute = here; restore(aside, insights, tuning) }
                NotSaved(insights, aside, Modifier.padding(bottom = 12.dp))
            }
            if (setting == Setting.CorrectionFactor) tuning.state.strongerWaits.forEach { (from, to) ->
                Line {
                    Column {
                        Text(listOfNotNull("Stronger factor", hours(from, to)).joinToString(" "), style = HarmonicType.Secondary.copy(color = HarmonicColors.Ink))
                        Text("Only with overnight corrections", style = HarmonicType.Label)
                    }
                }
            }
            Test.entries.filter { it.setting == setting && (it != Test.Night || p.atNight || nothing) }.forEach { test ->
                tests[test]?.let { control ->
                    Line()
                    TestRow(test, control, test.title, under(test, control, s, p, tuning.state)) { pages.test(test) }
                }
            }
            Line()
            if (p.changes.isNotEmpty()) {
                Heading("Changes")
                p.changes.forEachIndexed { i, change -> Earlier(change, first = i == 0) }
                Line()
            }
        }
    }
}

/** What the grey line is, which is the pump's, and the unit of everything on the page. */
@Composable
private fun Legend(s: SettingTuning, p: Stretch) = Row(Side.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    if (p.programmed == null) OnPumpUnknown()
    else {
        Canvas(Modifier.padding(end = 6.dp).size(14.dp, 2.dp)) { drawRect(PumpLine) }
        Text("On pump", style = Small)
    }
    Spacer(Modifier.weight(1f))
    Text(s.setting.units, style = Small)
}

@Composable
private fun NeverMeasured(s: SettingTuning) = Column(Side.padding(top = 12.dp, bottom = 24.dp)) {
    Text("On pump", style = Small)
    Text(s.onPump?.let { withUnit(it, s.setting.units) } ?: buildAnnotatedString { append("Unknown") }, style = Big.copy(fontSize = 48.sp, lineHeight = 56.sp))
    Text("Measured", style = Small, modifier = Modifier.padding(top = 24.dp))
    Text(NO_DATA, style = Big)
}

private fun range(setting: Setting, e: Estimate) = "${setting.print(e.lo)} to ${setting.print(e.hi)}"

/** The figures of the time of day chosen. Each has what it is drawn as, and opens what it is made of. */
@Composable
private fun Figures(s: SettingTuning, p: Stretch, state: TuningState, pages: TuningPages, here: Int) = Row(Side.padding(top = 10.dp, bottom = 14.dp)) {
    val setting = s.setting
    p.measured?.let { Figure(Modifier.width(118.dp), "Measured", range(setting, it), "Estimate ${setting.print(it.value)}", { range(0.34f, 0.8f, line = true) }) }
    val second = Modifier.width(if (p.measured == null) 140.dp else if (setting == Setting.Basal) 120.dp else 128.dp)
    when (setting) {
        Setting.CarbRatio -> {
            val tests = state.of(CARB_RISE_TESTS)?.takeIf { it.counted }?.readings?.size ?: 0
            p.possible?.let { Figure(second, "Possible", range(setting, it), "${if (tests == 0) "No" else "$tests"} carb-rise test${if (tests > 1) "s" else ""}", { range(0.18f, 0.45f, line = false) }) { pages.test(Test.CarbRise) } }
            Figure(Modifier, "Meals", "${p.readings.size}", null, { dot() }) { pages.readings(setting, here) }
        }
        Setting.Basal -> {
            if (p.atNight) Figure(second, "Overnight tests", "${s.tests.size}", null, { ring() }) { pages.test(Test.Night) }
            Figure(Modifier, "Readings", "${p.readings.size}", null, { dot() }) { pages.readings(setting, here) }
        }
        Setting.CorrectionFactor -> Figure(Modifier, "Readings", "${s.tests.size}", null, { ring() }, pages.factorReadings)
    }
}

@Composable
private fun Figure(modifier: Modifier, name: String, value: String, under: String?, drawn: DrawScope.() -> Unit, onClick: (() -> Unit)? = null) =
    Column(modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).heightIn(min = 48.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(14.dp, 12.dp), drawn)
            Text(name, style = Small, maxLines = 1)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(value, style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
            if (under == null && onClick != null) Next()
        }
        if (under != null) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(under, style = HarmonicType.Label, maxLines = 1)
            if (onClick != null) Next(Modifier.size(14.dp))
        }
    }

private fun DrawScope.range(fill: Float, edge: Float, line: Boolean) {
    val corner = CornerRadius(2.5.dp.toPx())
    drawRoundRect(HarmonicColors.Primary.copy(alpha = fill), cornerRadius = corner)
    val half = 0.5.dp.toPx()
    drawRoundRect(HarmonicColors.Primary.copy(alpha = edge), Offset(half, half), Size(size.width - 2 * half, size.height - 2 * half), corner, Stroke(1.dp.toPx()))
    if (line) drawLine(EstimateLine, Offset(0f, center.y), Offset(size.width, center.y), 2.dp.toPx())
}

private fun DrawScope.dot() = drawCircle(ReadingDot, 2.5.dp.toPx())
private fun DrawScope.ring() = drawCircle(EstimateLine, 4.dp.toPx(), style = Stroke(2.dp.toPx()))

/** What is suggested, with Snooze and Done, [failed] when one was not saved, and under it the lows of its hours, as a fact. */
@Composable
private fun Suggested(s: SettingSuggestion, onSnooze: () -> Unit, onDone: () -> Unit, onLows: () -> Unit, failed: @Composable () -> Unit) {
    Line(least = 60) {
        Column(Modifier.weight(1f)) {
            Text("Suggested", style = Small.copy(color = HarmonicColors.Primary))
            Text(s.setting.print(s.current, s.suggested), style = Big)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Blue("Snooze", onSnooze)
            PillButton("Done", onDone, kind = ButtonKind.Primary)
        }
    }
    failed()
    val lows = s.lows ?: return
    val opens = lows.readings.isNotEmpty()
    Row(
        (if (opens) Modifier.clickable(onClick = onLows) else Modifier).fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp).heightIn(min = if (opens) 36.dp else 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(HarmonicIcons.Warning, contentDescription = "Caution", tint = HarmonicColors.Amber, modifier = Modifier.size(16.dp))
        Text(if (s.setting == Setting.CarbRatio) "Lows after meals" else LOWS, style = HarmonicType.Secondary.copy(color = HarmonicColors.Ink), modifier = Modifier.weight(1f))
        Text(if (lows.of != null) "${lows.count} of ${lows.of} days" else "${lows.count} night${if (lows.count == 1) "" else "s"}", style = HarmonicType.Secondary.copy(color = HarmonicColors.Ink, fontWeight = FontWeight.Medium))
        if (opens) Next()
    }
}

@Composable
private fun Blue(words: String, onClick: () -> Unit, modifier: Modifier = Modifier) = TextButton(onClick, modifier) { Text(words, style = HarmonicType.Button.copy(fontSize = 15.sp, color = HarmonicColors.Primary)) }

@Composable
private fun Watched(w: WatchedChange, onClick: () -> Unit) {
    Line()
    Column(Modifier.clickable(onClick = onClick).semantics { contentDescription = "Watched change" }.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(arrowed(w.setting, w.before, w.after), style = Big, modifier = Modifier.weight(1f))
            Days(w, 15.sp)
            Next()
        }
        Progress(w, Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun Snoozed(s: SettingSuggestion, onShow: () -> Unit) = Line(least = 60) {
    Column(Modifier.weight(1f)) {
        Text("Snoozed", style = Small)
        Text(s.setting.print(s.current, s.suggested), style = Big.copy(color = HarmonicColors.Meta))
    }
    Blue("Show", onShow, Modifier.offset(x = 12.dp)) // Its words end where the rows do.
}

/** An earlier change and what the engine made of it. That is all it keeps, so there is nothing to open. */
@Composable
private fun Earlier(change: PreviousChange, first: Boolean) {
    if (!first) Line()
    Row(Side.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(change.setting.print(change.before, change.after), style = HarmonicType.Secondary.copy(color = HarmonicColors.Ink))
            Text(listOfNotNull(if (change.startMin != null && change.endMin != null) hours(change.startMin, change.endMin) else null, day(change.date)).joinToString(" · "), style = HarmonicType.Label)
        }
        change.result?.let { Verdict(it) }
    }
}

// --- Its tests ----------------------------------------------------------------

private fun TuningState.of(source: String) = sources.firstOrNull { it.name == source }

/** Every reading of a test, whether or not it counts yet. */
private fun TuningState.readings(test: Test) = when (test) {
    Test.Night -> testNights
    Test.Ratio -> ratioTests
    Test.CarbRise -> of(CARB_RISE_TESTS)?.readings
    Test.NightCorrection -> of(OVERNIGHT_CORRECTIONS)?.readings
}.orEmpty()

private fun under(test: Test, control: TestControl, s: SettingTuning, p: Stretch, state: TuningState): String = control.switch?.under ?: when (test) {
    Test.CarbRise -> "${state.readings(test).size.takeIf { it > 0 } ?: "None"} of about 12"
    else -> s.tests(p).size.let { if (it == 0) "None" else "$it test${if (it == 1) "" else "s"}" }
}

/** A test: [name] over [under], and what starts it or asks for it. The name leads on with [onOpen]. */
@Composable
private fun TestRow(test: Test, control: TestControl, name: String, under: String?, onOpen: (() -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier).heightIn(min = 44.dp), verticalArrangement = Arrangement.Center) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = HarmonicType.Secondary.copy(color = HarmonicColors.Ink))
            if (onOpen != null) Next()
        }
        if (under != null) Text(under, style = HarmonicType.Label)
    }
    val switch = control.switch
    when {
        control.onNow != null -> Row(Modifier.clickable(onClick = control.onNow).heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("On Home", style = Semibold.copy(color = HarmonicColors.Primary))
            Next()
        }
        control.start != null -> PillButton("Start", control.start.open, Modifier.semantics { contentDescription = "Start ${test.title.lowercase()}" }, enabled = control.start.enabled)
        switch != null -> Box(
            Modifier.toggleable(switch.on, enabled = switch.enabled, role = Role.Switch, onValueChange = switch.onChange).semantics { contentDescription = "Ask for ${test.title.lowercase()} at bedtime" }
                .heightIn(min = 48.dp).alpha(if (switch.enabled) 1f else 0.45f),
            contentAlignment = Alignment.Center,
        ) { HarmonicSwitch(switch.on) }
    }
}

/**
 * What a test needs and asks for, in the start panels' words and shorter than they are: a start panel names what ends it and whatever else is in the way.
 * About 12 that agree make ±10 % by ADR 229.
 */
private fun facts(test: Test, state: TuningState): List<Pair<String, String>> = when (test) {
    Test.Night -> listOf("When" to "Within 1 h of bedtime", "Needs" to "Glucose 70 to 180, 4 h since carbs", "Control-IQ" to "Off overnight", "For ±10 %" to "About 12 nights")
    Test.Ratio -> listOf("Needs" to "4 h since carbs", "Asks" to "Turn Control-IQ off, bolus, eat ${state.ratioCarbs} g", "Takes" to "About 3 h 30 min")
    Test.CarbRise -> listOf("Needs" to "4 h since carbs", "Asks" to "Turn Control-IQ off, eat ${state.fastCarbs} g", "Takes" to "About 2 h", "For ±10 %" to "About 12 tests")
    Test.NightCorrection -> listOf("When" to "Within 1 h of bedtime", "Needs" to "2 counted overnight tests", "Control-IQ" to "Off overnight")
}

/** "Dec 14, 0.92 U/h", or "Dec 9, spoiled"; its day alone while its value cannot be worked out. */
private fun last(test: Test, state: TuningState): String {
    // Nothing keeps a spoiled overnight correction, so its latest reading is all there is to go by.
    val last = if (test == Test.NightCorrection) state.readings(test).filter { it.at != null }.maxByOrNull { it.at!! }?.let { LastTest(it.at!!.toLocalDate(), it.value) } else state.lastTests[test.setting]
    return when {
        last == null -> "None"
        last.spoiled -> "${day(last.day)}, spoiled"
        else -> listOfNotNull(day(last.day), last.value?.let { "${test.setting.print(it)} ${test.setting.units}" }).joinToString(", ")
    }
}

/** A test's page: its last result and what starts it, what it takes, and every reading it gave. */
@Composable
fun TestPage(test: Test, tuning: TuningLink, control: TestControl?, onBack: () -> Unit) = RowsPage(test.title, onBack) {
    val state = tuning.state
    val bedtime = control?.switch != null
    val none = control ?: TestControl()
    if (bedtime) TestRow(test, none, "At bedtime", control!!.switch!!.under.takeIf { it != AT_BEDTIME }) else TestRow(test, none, "Last test", last(test, state))
    (facts(test, state) + if (bedtime) listOf("Last test" to last(test, state)) else emptyList()).forEach { (label, value) ->
        Line(least = 48) {
            Text(label, style = Small, modifier = Modifier.width(72.dp))
            Text(value, style = HarmonicType.Secondary.copy(color = HarmonicColors.Ink, textAlign = TextAlign.End, lineBreak = LineBreak.Heading), modifier = Modifier.weight(1f))
        }
    }
    Line()
    val readings = state.readings(test)
    if (readings.isNotEmpty()) {
        Heading("Readings")
        readings.sortedByDescending { it.at }.forEachIndexed { i, r -> Reading(r, first = i == 0, test.setting.units, test.setting::print) }
        Line()
    }
}

// --- Readings -----------------------------------------------------------------

/** One reading: when it was, what it was made of, and its value. Nothing on it can be changed. */
@Composable
private fun Reading(r: TuningReading, first: Boolean, unit: String, print: (Double) -> String) {
    if (!first) Line()
    Row(Side.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            r.at?.let { Text("${day(it.toLocalDate())}, ${time(r.minute!!)}", style = HarmonicType.Secondary.copy(color = HarmonicColors.Ink)) }
            r.made?.let { Text(it, style = HarmonicType.Label) }
        }
        Text(withUnit(print(r.value), unit), style = Semibold)
    }
}

/** A page of [readings], newest first: there can be hundreds. */
@Composable
private fun ReadingsList(title: String, readings: List<TuningReading>, unit: String, print: (Double) -> String, onBack: () -> Unit) = Column(Modifier.fillMaxSize()) {
    BackTopBar(title, onBack)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 20.dp)) {
        itemsIndexed(readings.sortedByDescending { it.at }) { i, r -> Reading(r, first = i == 0, unit, print) }
        item { Line() }
    }
}

/** The everyday readings behind a setting's figures at [minute] of the day. */
@Composable
fun ReadingsPage(setting: Setting, minute: Int, insights: InsightsLink, tuning: TuningLink, onBack: () -> Unit) {
    val s = tuning(insights.answers?.let(InsightsModel::of), tuning.state).first { it.setting == setting }
    ReadingsList("$EVERYDAY ${if (setting == Setting.Basal) "basal" else "meals"}", s.stretches.firstOrNull { minute in it }?.readings.orEmpty(), setting.units, setting::print, onBack)
}

/** The lows of the basal suggestion at [minute] of the day, a night each. */
@Composable
fun LowsPage(minute: Int, insights: InsightsLink, tuning: TuningLink, onBack: () -> Unit) {
    val s = tuning(insights.answers?.let(InsightsModel::of), tuning.state).first { it.setting == Setting.Basal }
    ReadingsList(LOWS, s.stretches.firstOrNull { minute in it }?.suggestion?.lows?.readings.orEmpty(), "mg/dL", { format(it, 0) }, onBack)
}

/** The correction factor's readings by their kind, those not counted too; [onTest] and [onSource] open one. */
@Composable
fun FactorReadingsPage(tuning: TuningLink, onTest: (Test) -> Unit, onSource: (String) -> Unit, onBack: () -> Unit) = RowsPage("Readings", onBack) {
    @Composable
    fun Row(name: String, count: String, value: String, under: String? = null, color: Color = HarmonicColors.Ink, head: Boolean = false, onClick: (() -> Unit)? = null) {
        val style = if (head) Small else HarmonicType.Secondary.copy(color = color)
        Row(
            Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).heightIn(min = if (head) 36.dp else 56.dp).padding(horizontal = 20.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(name, style = style)
                if (under != null) Text(under, style = HarmonicType.Label)
            }
            Text(count, style = style.copy(textAlign = TextAlign.End, fontWeight = if (head) FontWeight.Normal else FontWeight.SemiBold), modifier = Modifier.width(44.dp))
            Text(value, style = style.copy(textAlign = TextAlign.End, fontWeight = if (head) FontWeight.Normal else FontWeight.SemiBold), modifier = Modifier.width(72.dp))
            Box(Modifier.width(24.dp), contentAlignment = Alignment.CenterEnd) { if (onClick != null) Next() }
        }
        Line()
    }
    Row("", "Count", Setting.CorrectionFactor.units, head = true)
    listOf(CARB_RISE_TESTS, OVERNIGHT_CORRECTIONS, AFTER_TEST_CORRECTIONS).forEach { name ->
        val source = tuning.state.of(name)
        val counted = source?.counted ?: true
        Row(
            name, "${source?.readings?.size ?: 0}", source?.value ?: "–", "Not counted".takeIf { !counted }, if (counted) HarmonicColors.Ink else HarmonicColors.Meta,
            onClick = when {
                source == null -> null
                name == CARB_RISE_TESTS -> ({ onTest(Test.CarbRise) })
                name == OVERNIGHT_CORRECTIONS -> ({ onTest(Test.NightCorrection) })
                else -> ({ onSource(name) })
            },
        )
    }
}

/** One kind of the correction factor's readings, by its [name]. */
@Composable
fun SourcePage(name: String, tuning: TuningLink, onBack: () -> Unit) =
    ReadingsList(name, tuning.state.of(name)?.readings.orEmpty(), Setting.CorrectionFactor.units, Setting.CorrectionFactor::print, onBack)
