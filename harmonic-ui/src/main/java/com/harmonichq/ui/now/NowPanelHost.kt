package com.harmonichq.ui.now

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.noAutofill
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.Quote
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicPanel
import com.harmonichq.ui.components.HarmonicSwitch
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType
import kotlinx.coroutines.delay

/** What other carbs do too while a tuning round runs, and a bolus but for one it asks for, on their buttons and beside their panels' titles. */
internal const val ENDS_ROUND = "Ends round"

/** The dark ink on a coloured result circle. */
private val OnMark = Color(0xFF1A120C)
/** Ink on the teal Log button. */
private val OnMeal = Color(0xFF071C1C)

/**
 * Bolus, Log carbs and the list of what is asked and under way, sliding up over everything. What Control-IQ is stands beside Bolus while a round waits for it to be turned on. Put it last in the [Box] that holds the
 * tabs, so the panel covers them too.
 */
@Composable
internal fun BoxScope.NowPanelHost(panels: NowPanels, link: NowLink, onForecast: () -> Unit) {
    // The step leaving keeps drawing while the panel slides away.
    var shown by remember { mutableStateOf<Step?>(null) }
    val step = panels.step
    if (step != null) shown = step
    // Sent to pump, Bolus canceled and Logged close by themselves once seen; the others wait for him.
    LaunchedEffect(step) {
        if (step is Step.Answered && step.answer.outcome in NowPanels.CLOSES) {
            delay(NowPanels.CLOSE_AFTER_MS)
            panels.closeAnswered(step)
        }
    }
    val kinds by remember(panels) { derivedStateOf { panels.model.card.map { it::class } } }
    LaunchedEffect(kinds) { panels.settle(kinds) }
    val round = panels.model.round?.round
    val kind = if (shown == Step.Recap) panels.recapKind else panels.kind
    HarmonicPanel(
        visible = step != null,
        title = when (shown) {
            Step.Enter, Step.Compare, Step.Recap -> kind.word
            Step.Log -> "Log carbs"
            else -> null
        },
        onClose = panels::close,
        onBack = if (shown == Step.Recap || shown == Step.Compare) panels::back else null,
        onScrim = { if (panels.step === Step.Queue) panels.close() },
        spokenTitle = if (shown == Step.Queue) "Actions" else null,
        warning = round?.warning?.takeIf { !round.running && (shown == Step.Enter || shown == Step.Compare) },
        note = ENDS_ROUND.takeIf { round != null && if (shown == Step.Log || kind == Kind.PreBolus) round.running else round.bolusEnds },
    ) {
        when (val s = shown) {
            Step.Enter -> Enter(panels, link)
            Step.Compare -> Compare(panels)
            Step.Recap -> Recap(panels)
            Step.Log -> LogCarbs(panels)
            Step.Queue -> Queue(panels, link, onForecast)
            is Step.Working -> Working(s)
            is Step.Answered -> Answered(s, panels)
            null -> {}
        }
    }
}

/** Everything asked of him and under way, the most urgent first, each in full as in Now's slot, the bolus with its own Cancel bolus, and the Undo bar while one stands. */
@Composable
private fun Queue(panels: NowPanels, link: NowLink, onForecast: () -> Unit) {
    val model = panels.model
    val undoes = model.undoes(panels)
    val cancels = model.offer == Offer.CancelBolus || model.offer == Offer.Canceling
    // Any that comes or goes, Cancel bolus and the bar can move the others.
    val settled = settled(Triple(model.card.map { it::class }, cancels, undoes))
    Column(settled.watches, verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
        for (part in model.card) {
            Column(Modifier.fillMaxWidth().background(HarmonicColors.Rail, RoundedCornerShape(16.dp))) {
                FullPart(part, model, link, panels, onForecast = { panels.close(); onForecast() }, settled = settled)
                if (part is Part.GoingOut && cancels) {
                    CancelBolus(model, panels, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp).fillMaxWidth())
                }
            }
        }
        if (undoes) UndoBar(model, panels)
    }
}

/**
 * Bolus, first step: the Pre-bolus switch, unless one is pending; Carbs and Blood sugar side by
 * side, or for a pre-bolus Blood sugar and Target; the Correction switch, but not for a pre-bolus
 * (#165); then Next.
 */
@Composable
private fun ColumnScope.Enter(panels: NowPanels, link: NowLink) {
    val (carbs, bloodSugar) = panels.asked
    LaunchedEffect(carbs, bloodSugar) {
        delay(150)
        panels.quoted(link.quote(carbs, bloodSugar))
    }
    // The reading as it stands now: its age moves on, and at 30 minutes it is no reading.
    val reading = panels.model
    val focus = remember { FocusRequester() }
    val pre = panels.kind == Kind.PreBolus
    // Carbs takes the keys, or Target once the switch is on.
    LaunchedEffect(pre) { focus.requestFocus() }
    // An old reading's age goes beside it, and its box widens to hold both, as in the design.
    val old = !panels.bloodSugarTyped && reading.level == Level.Old
    if (panels.finishing == null) {
        SwitchRow(Kind.PreBolus.word, pre, panels::switchPreBolus)
    }
    Row(Modifier.padding(top = if (panels.finishing == null) 6.dp else 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!pre) NumberBox("Carbs", panels.carbs, { panels.carbs = it }, "g", HarmonicColors.Primary, Modifier.weight(1f).focusRequester(focus))
        NumberBox(
            "Blood sugar", panels.bloodSugar, panels::typeBloodSugar, null, HarmonicColors.Primary, Modifier.weight(if (old) 1.25f else 1f),
            empty = if (reading.bloodSugar == null) "No reading" else null,
            after = if (old) {
                { Age(NowModel.ago(reading.state.nowMs - reading.latest!!.timeMs) + " ago") }
            } else null,
        )
        if (pre) NumberBox("Target", panels.target, { panels.target = it }, null, HarmonicColors.Primary, Modifier.weight(1f).focusRequester(focus))
    }
    if (!pre) {
        val on = panels.correction
        SwitchRow(
            "Correction", on, panels::switchCorrection, Modifier.padding(top = 6.dp),
            enabled = panels.correctable, amount = panels.correctionEffect?.takeIf { on }?.let(::signed),
        )
        NotTakenOff(panels.notTakenOff, Modifier.padding(bottom = 4.dp))
    }
    HarmonicButton("Next", onClick = panels::next, enabled = panels.offersNext, modifier = Modifier.padding(top = if (pre) 12.dp else 6.dp, bottom = 16.dp).fillMaxWidth())
}

/** A switch with its name, and [amount] units beside it; dimmed and taking no tap unless [enabled]. */
@Composable
private fun SwitchRow(name: String, on: Boolean, onSwitch: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, amount: String? = null) {
    Row(
        modifier
            .padding(top = 4.dp)
            .fillMaxWidth()
            .height(48.dp)
            .toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = onSwitch)
            .alpha(if (enabled) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, style = HarmonicType.Body, modifier = Modifier.weight(1f))
        if (amount != null) {
            Text(units(amount, "U", 23.5.sp), style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(end = 14.dp))
        }
        HarmonicSwitch(on)
    }
}

/** Below 70 with Correction off: how much more he gets than with it on, in red with its icon; nothing for none. */
@Composable
private fun NotTakenOff(hundredths: Int, modifier: Modifier) {
    if (hundredths <= 0) return
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(HarmonicIcons.Warn, contentDescription = null, tint = HarmonicColors.GlucoseLow, modifier = Modifier.size(20.dp))
        Text(
            "Below ${NowModel.LOW_UNDER}, ${NowModel.hundredths(hundredths)} U not taken off",
            style = HarmonicType.Secondary.copy(fontWeight = FontWeight.Medium, color = HarmonicColors.GlucoseLow),
        )
    }
}

/**
 * Bolus, second step (#123): the pump beside Harmonic, as the first step's Next left them;
 * Harmonic's cells turn while it works, and its error goes under the table. Then the dose, which he
 * can type over, and Next. Nothing of Harmonic's is ever the dose.
 */
@Composable
private fun ColumnScope.Compare(panels: NowPanels) {
    val q = panels.recap ?: return
    val h = panels.harmonic
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    if (panels.recapKind == Kind.Bolus) AddsUp(panels, q, h) else SideBySide(panels, q, h)
    h?.error?.let { e ->
        Text(
            e,
            style = HarmonicType.Secondary.copy(fontSize = 14.sp, color = HarmonicColors.Amber),
            textAlign = TextAlign.End,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
    }
    Row(Modifier.padding(top = 12.dp, bottom = 16.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        NumberBox(panels.recapKind.word, panels.doseText, panels::typeDose, "U", HarmonicColors.Primary, Modifier.weight(1.2f).focusRequester(focus), insulin = true)
        HarmonicButton("Next", onClick = panels::next, enabled = panels.comparesNext, modifier = Modifier.weight(1f).fillMaxHeight())
    }
}

/**
 * How a bolus adds up, for the pump and for Harmonic (#243): the units for the carbs, plus the
 * correction, are the dose. Under each correction, what it comes from. With Correction off (#165) the
 * pump's reads "off", in red below 70.
 */
@Composable
private fun AddsUp(panels: NowPanels, q: Quote, h: HarmonicAnswer?) {
    val waiting = h == null
    val a = h?.takeIf { it.error == null }
    val off = panels.recapCorrectionOff
    val pumpTook = if (off) 0 else q.forBloodSugar + q.onBoard
    // One target stands under Correction; two that differ stand each in its own column.
    val oneTarget = a?.target == null || a.target == q.target
    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Spacer(Modifier.weight(1f))
        Text("Pump", style = HarmonicType.Label, textAlign = TextAlign.End, modifier = Modifier.width(PumpPart))
        Text("Harmonic", style = HarmonicType.Label, textAlign = TextAlign.End, modifier = Modifier.width(HarmonicPart))
    }
    PartRow("Carbs", "${q.carbs} g", DosePart(signed(q.forCarbs, plus = false)), waiting, a?.forCarbs?.let { DosePart(signed(it, plus = false)) })
    PartRow(
        "Correction", "target ${q.target}".takeIf { oneTarget },
        DosePart(
            signed(pumpTook),
            when {
                off -> listOf("off")
                q.bloodSugar == null -> listOf("no blood sugar")
                else -> listOfNotNull(
                    if (panels.recapBloodSugarNow) "${panels.recapBloodSugar} now" else "blood sugar ${panels.recapBloodSugar}",
                    "target ${q.target}".takeIf { !oneTarget },
                    "less ${NowModel.hundredths(-q.onBoard)} on board".takeIf { q.onBoard < 0 },
                )
            },
            warning = off && (q.bloodSugar ?: NowModel.LOW_UNDER) < NowModel.LOW_UNDER,
        ),
        waiting,
        a?.stillNeeded?.let { DosePart(signed(it), harmonicsReasons(a, "target ${a.target}".takeIf { !oneTarget })) },
    )
    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Meta)
    PartRow("Insulin", null, DosePart(NowModel.hundredths(panels.calculated)), waiting, a?.required?.let { DosePart(NowModel.hundredths(it)) })
}

/** What Harmonic's correction comes from: the forecast's lowest point, its own [target] if it needs saying, and the bolus insulin acting. */
private fun harmonicsReasons(a: HarmonicAnswer, target: String?): List<String> {
    val acting = a.bolusInsulinActing?.takeIf { it > 0 }?.let { "${NowModel.hundredths(it)} acting" }
    return listOfNotNull(
        a.lowest?.let { "${mgdlText(it)} at lowest" },
        target,
        when {
            a.stillNeeded != 0 -> acting?.let { "less $it" }
            // It covers all that the lowest point calls for, so it is not a sum he can follow to 0.00.
            a.lowest != null && a.target != null && a.lowest > a.target -> acting
            else -> null
        },
    )
}

/** The two value columns of [AddsUp]: "less 2.40 on board" fits the pump's on one line. */
private val PumpPart = 112.dp
private val HarmonicPart = 104.dp

/** One part of a dose: its signed units, and [under] them what it comes from, red when it is a [warning]. */
private class DosePart(val units: String, val under: List<String> = emptyList(), val warning: Boolean = false)

/** One row of [AddsUp]: the part over its [input], the pump's, and Harmonic's, or a turning ring while it works. */
@Composable
private fun PartRow(name: String, input: String?, pump: DosePart, waiting: Boolean, harmonic: DosePart?) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(vertical = 8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(name, style = HarmonicType.Body, maxLines = 1)
            if (input != null) Text(input, style = HarmonicType.Label)
        }
        PartCell(pump, Modifier.width(PumpPart))
        if (waiting) {
            Box(Modifier.width(HarmonicPart).height(24.dp), contentAlignment = Alignment.CenterEnd) {
                CircularProgressIndicator(Modifier.size(16.dp), color = HarmonicColors.Meta, trackColor = HarmonicColors.Rule, strokeWidth = 2.dp)
            }
        } else if (harmonic != null) {
            PartCell(harmonic, Modifier.width(HarmonicPart))
        } else {
            Spacer(Modifier.width(HarmonicPart))
        }
    }
}

@Composable
private fun PartCell(p: DosePart, modifier: Modifier) {
    Column(modifier.padding(start = 2.dp), horizontalAlignment = Alignment.End) {
        Text(units(p.units, "U", 18.sp), style = HarmonicType.Body.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
        val style = if (p.warning) HarmonicType.Label.copy(fontWeight = FontWeight.SemiBold, color = HarmonicColors.GlucoseLow) else HarmonicType.Label
        p.under.forEach { Text(it, style = style, textAlign = TextAlign.End) }
    }
}

/**
 * The four rows of a pre-bolus and a Finish, whose doses have parts [AddsUp] does not show yet (#243).
 * With Correction off, the pump's Blood sugar and On board read "not used", in red below 70 (#165).
 */
@Composable
private fun SideBySide(panels: NowPanels, q: Quote, h: HarmonicAnswer?) {
    val waiting = h == null
    val answered = h?.takeIf { it.error == null }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp)) {
        Spacer(Modifier.weight(1f))
        Text("Pump", style = HarmonicType.Label, textAlign = TextAlign.End, modifier = Modifier.width(CompareColumn))
        Text("Harmonic", style = HarmonicType.Label, textAlign = TextAlign.End, modifier = Modifier.width(CompareColumn))
    }
    val target = if (panels.recapKind == Kind.PreBolus) panels.recapTarget else q.target
    val notUsed = "not used".takeIf { panels.recapCorrectionOff }
    val low = notUsed != null && (q.bloodSugar ?: NowModel.LOW_UNDER) < NowModel.LOW_UNDER
    CompareRow("Blood sugar", Figure(panels.recapBloodSugar.orEmpty(), null, notUsed ?: "target $target", low), waiting,
        answered?.let { a -> Figure(a.bloodSugar?.toString().orEmpty(), null, a.lowest?.let { "heading to ${mgdlText(it)}" }) })
    CompareRow("On board", Figure(panels.recapOnBoard?.let { NowModel.decimal(it, 2) }.orEmpty(), "U", notUsed, low), waiting,
        answered?.let { a -> Figure(a.bolusInsulinActing?.let(NowModel::hundredths).orEmpty(), "U") })
    CompareRow("Carbs", Figure(q.carbs.toString(), "g"), waiting,
        answered?.let { a -> Figure(a.carbsOnBoard?.toString().orEmpty(), "g", "on board") })
    CompareRow("Insulin", Figure(NowModel.hundredths(panels.calculated), "U"), waiting,
        answered?.let { a -> Figure(a.required?.let(NowModel::hundredths).orEmpty(), "U", "required") }, rule = false)
}

/** The compare table's two value columns. */
private val CompareColumn = 104.dp

/** One value in the compare table: its number, its unit quieter, and a word under it, red when it is a [warning]. */
private class Figure(val number: String, val unit: String?, val under: String? = null, val warning: Boolean = false)

/** One row of the compare table: what, the pump's figure, and Harmonic's, or a turning ring while it works. */
@Composable
private fun CompareRow(name: String, pump: Figure, waiting: Boolean, harmonic: Figure?, rule: Boolean = true) {
    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = HarmonicType.Body, modifier = Modifier.weight(1f), maxLines = 1)
        FigureCell(pump)
        if (waiting) {
            Box(Modifier.width(CompareColumn), contentAlignment = Alignment.CenterEnd) {
                CircularProgressIndicator(Modifier.size(16.dp), color = HarmonicColors.Meta, trackColor = HarmonicColors.Rule, strokeWidth = 2.dp)
            }
        } else if (harmonic != null) {
            FigureCell(harmonic)
        } else {
            Spacer(Modifier.width(CompareColumn))
        }
    }
    if (rule) HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
}

@Composable
private fun FigureCell(f: Figure) {
    Column(Modifier.width(CompareColumn), horizontalAlignment = Alignment.End) {
        Text(
            if (f.unit == null || f.number.isEmpty()) buildAnnotatedString { append(f.number) } else units(f.number, f.unit, 18.sp),
            style = HarmonicType.Body.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
        )
        if (f.under != null) {
            val style = if (f.warning) HarmonicType.Label.copy(fontWeight = FontWeight.SemiBold, color = HarmonicColors.GlucoseLow) else HarmonicType.Label
            Text(f.under, style = style, maxLines = 1)
        }
    }
}

/**
 * Bolus, second step: carbs plus correction minus on board, the dose, Deliver. A pre-bolus has no
 * carbs and adds Below target; a Finish takes off its Pre-bolus line. A dose he typed adds
 * Adjusted, so the lines still add up to it. With Correction off (#165), Blood sugar and On board
 * are 0.00 U and say what was not used, with the red line above Deliver below 70.
 */
@Composable
private fun ColumnScope.Recap(panels: NowPanels) {
    val q = panels.recap ?: return
    val kind = panels.recapKind
    if (kind != Kind.PreBolus) Line("Carbs", "${q.carbs} g, 1 U per ${grams(q.carbRatio)} g", signed(q.forCarbs, plus = false))
    val bg = q.bloodSugar
    if (bg != null && panels.recapCorrectionOff) {
        Line("Blood sugar", "${panels.recapBloodSugar}, target ${q.target}, ${signed(q.forBloodSugar)} U not used", signed(0), quiet = true)
        Line("On board", "${signed(q.onBoard)} U not used", signed(0), quiet = true)
    } else if (bg != null) {
        Line("Blood sugar", "${panels.recapBloodSugar}, target ${q.target}, 1 U per ${q.correctionFactor}", signed(q.forBloodSugar))
        if (kind == Kind.PreBolus) {
            Line("Below target", "${minOf(bg, q.target)} to ${panels.recapTarget}, 1 U per ${q.correctionFactor}", signed(panels.recapBelowTarget))
        }
        Line("On board", null, signed(q.onBoard))
    }
    panels.finishing?.takeIf { kind == Kind.Finish }?.let { p ->
        Line("Pre-bolus", "${NowModel.at12(p.sentMs, panels.model.state)}, below target", signed(-panels.recapPreBolusLine))
    }
    if (panels.recapAdjusted != 0) Line("Adjusted", null, signed(panels.recapAdjusted))
    Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(kind.word, style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f), maxLines = 1, softWrap = false)
        Text(units(panels.dose, 44.sp), style = hero(44.sp), maxLines = 1)
    }
    NotTakenOff(panels.recapNotTakenOff, Modifier.padding(bottom = 12.dp))
    HarmonicButton("Deliver", onClick = panels::deliver, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(16.dp))
}

/** Log carbs: the carbs, and Log. */
@Composable
private fun ColumnScope.LogCarbs(panels: NowPanels) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(Modifier.padding(top = 12.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        NumberBox("Carbs", panels.grams, { panels.grams = it }, "g", HarmonicColors.Meal, Modifier.weight(1.2f).focusRequester(focus))
        HarmonicButton(
            "Log", onClick = panels::log, kind = ButtonKind.Meal, enabled = (panels.grams.toIntOrNull() ?: 0) > 0,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
    }
}

/** While the pump is asked: a turning ring around the drop or the carbs, the amount, and the word. */
@Composable
private fun ColumnScope.Working(s: Step.Working) {
    Result { Waiting(s.wait, s.amount) }
}

@Composable
private fun ColumnScope.Waiting(wait: Wait, amount: String) {
    val color = when (wait) {
        Wait.Canceling -> HarmonicColors.GlucoseLow
        Wait.Logging -> HarmonicColors.Meal
        else -> HarmonicColors.Primary
    }
    Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(64.dp), color = color, trackColor = HarmonicColors.Rule, strokeWidth = 5.dp)
        Icon(if (wait == Wait.Logging) HarmonicIcons.Carbs else HarmonicIcons.Drop, contentDescription = null, tint = color, modifier = Modifier.size(28.dp))
    }
    Big(amount)
    Small(wait.word, HarmonicColors.Meta)
}

/**
 * What came of a request, in the watch's words, with its one button when it has one. An answer
 * that the bolus is still being sent or canceled says so, as the waiting panel does.
 */
@Composable
private fun ColumnScope.Answered(s: Step.Answered, panels: NowPanels) {
    val a = s.answer
    Result(button = a.outcome !in setOf(Outcome.SENT, Outcome.CANCELED, Outcome.LOGGED, Outcome.SENDING, Outcome.CANCELING)) {
        when (a.outcome) {
            Outcome.SENDING -> Waiting(Wait.Sending, s.amount)
            Outcome.CANCELING -> Waiting(Wait.Canceling, s.amount)
            Outcome.SENT -> {
                Mark(NowIcons.Check, HarmonicColors.Primary)
                Big(s.amount)
                Small("Sent to pump", HarmonicColors.Meta)
            }
            Outcome.LOGGED -> {
                Mark(NowIcons.Check, HarmonicColors.Meal)
                Big(s.amount)
                Small("Logged", HarmonicColors.Meta)
            }
            Outcome.NOT_SENT, Outcome.NOT_LOGGED -> {
                val log = a.outcome == Outcome.NOT_LOGGED
                Mark(NowIcons.Cross, HarmonicColors.GlucoseLow)
                Big(s.amount)
                Small(if (log) "Not logged" else "Not sent", HarmonicColors.GlucoseLow)
                Button("Try again", if (log) ButtonKind.Meal else ButtonKind.Primary, panels::again)
            }
            Outcome.CANCELED -> {
                Mark(NowIcons.Cross, HarmonicColors.GlucoseLow)
                Big("Bolus canceled", 28.sp)
                a.deliveredMilliunits?.let {
                    Small("${NowModel.thousandths(it)} U of ${NowModel.hundredths(s.hundredths)} U delivered", HarmonicColors.Meta)
                }
            }
            Outcome.CANCEL_NO_ANSWER -> {
                Mark(NowIcons.Bang, HarmonicColors.Amber)
                Big("Bolus may still be running", 22.sp)
                Small("No answer from pump", HarmonicColors.Amber)
                Button("Try again", ButtonKind.Stop, panels::again)
            }
            Outcome.NO_ANSWER -> {
                Mark(NowIcons.Ask, HarmonicColors.Amber)
                Big(s.amount)
                Small("No answer from pump", HarmonicColors.Amber)
                Button("Check again", ButtonKind.Primary, panels::again)
            }
        }
    }
}

/** A result's layout: centred, with room below for its button or, without one, to breathe. */
@Composable
private fun Result(button: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 22.dp, bottom = if (button) 16.dp else 38.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/** The circle at the top of a result. */
@Composable
private fun Mark(icon: ImageVector, fill: Color) {
    Box(Modifier.size(64.dp).background(fill, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = OnMark, modifier = Modifier.size(36.dp))
    }
}

/** "6.70 U" large, with its unit quieter; words go in plain. */
@Composable
private fun Big(text: String, size: TextUnit = 48.sp) {
    val unit = text.substringAfterLast(' ', "").takeIf { it == "U" || it == "g" }
    Text(
        if (unit == null) buildAnnotatedString { append(text) } else units(text.dropLast(unit.length + 1), unit, size),
        style = hero(size).copy(letterSpacing = if (unit == null) (-0.01).em else (-0.03).em, textAlign = TextAlign.Center),
        modifier = Modifier.padding(top = 16.dp, start = 8.dp, end = 8.dp),
    )
}

@Composable
private fun Small(text: String, color: Color) {
    Text(text, style = HarmonicType.Body.copy(color = color), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun Button(text: String, kind: ButtonKind, onClick: () -> Unit) {
    HarmonicButton(text, onClick = onClick, kind = kind, modifier = Modifier.padding(top = 24.dp).fillMaxWidth())
}

/** One recap line: what, how, and its units, grey when [quiet]. */
@Composable
private fun Line(name: String, how: String?, amount: String, quiet: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = HarmonicType.Body)
            if (how != null) Text(how, style = HarmonicType.Secondary.copy(fontSize = 14.sp), modifier = Modifier.padding(top = 3.dp))
        }
        Text(
            units(amount, "U", 22.sp),
            style = HarmonicType.Body.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = if (quiet) HarmonicColors.Meta else HarmonicColors.Ink),
        )
    }
    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
}

/**
 * A field for a whole number, or with [insulin] for units in hundredths of a unit on the decimal
 * keyboard: its label, the number large and its unit. [accent] rings it while it has focus. When
 * it is [empty], [empty]'s words stand in the number's place, in amber, until he types; [after]
 * follows the number.
 */
@Composable
private fun NumberBox(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    unit: String?,
    accent: Color,
    modifier: Modifier,
    empty: String? = null,
    after: (@Composable RowScope.() -> Unit)? = null,
    insulin: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    // A value filled in for him (a reading, the pre-bolus target) puts the caret after it, as in the design.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    BasicTextField(
        value = field,
        onValueChange = { t ->
            val v = if (insulin) hundredths(t.text) else t.text.filter(Char::isDigit).take(3)
            field = if (v == t.text) t else TextFieldValue(v, TextRange(v.length))
            onValue(v)
        },
        modifier = modifier.noAutofill().onFocusChanged { focused = it.isFocused },
        textStyle = hero(36.sp),
        cursorBrush = SolidColor(accent),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (insulin) KeyboardType.Decimal else KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        decorationBox = { field ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(HarmonicColors.Rail, RoundedCornerShape(16.dp))
                    .border(2.dp, if (focused) accent else Color.Transparent, RoundedCornerShape(16.dp))
                    .padding(start = 16.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
            ) {
                Text(label, style = HarmonicType.Secondary)
                Row(Modifier.height(48.dp).padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(IntrinsicSize.Max), contentAlignment = Alignment.CenterStart) {
                        field()
                        if (value.isEmpty() && !focused && empty != null) {
                            Text(empty, style = HarmonicType.Body.copy(fontSize = 20.sp, fontWeight = FontWeight.Medium, color = HarmonicColors.Amber), maxLines = 1)
                        }
                    }
                    if (unit != null && (value.isNotEmpty() || focused)) {
                        Text(unit, style = HarmonicType.Secondary.copy(fontSize = 18.sp), modifier = Modifier.padding(start = 6.dp, top = 8.dp))
                    }
                    after?.invoke(this)
                }
            }
        },
    )
}

/** Units as typed, kept to two digits each side of the point; a comma is the point. */
private fun hundredths(text: String): String {
    val t = text.replace(',', '.').filter { it.isDigit() || it == '.' }
    val whole = t.substringBefore('.').take(2)
    return if ('.' in t) whole + "." + t.substringAfter('.').filter(Char::isDigit).take(2) else whole
}

/** An old reading's age beside the blood sugar it filled in. */
@Composable
private fun Age(text: String) {
    Text(
        text,
        style = HarmonicType.Secondary.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, color = HarmonicColors.Amber),
        modifier = Modifier.padding(start = 8.dp, top = 10.dp),
        maxLines = 1,
    )
}

private fun hero(size: TextUnit) =
    HarmonicType.Title.copy(fontSize = size, lineHeight = size * 1.15f, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.03).em)

/** A dose in hundredths, its "U" quieter; nothing while there is none. */
private fun units(hundredths: Int?, size: TextUnit) =
    if (hundredths == null) buildAnnotatedString {} else units(NowModel.hundredths(hundredths), "U", size)

private fun units(number: String, unit: String, size: TextUnit) = buildAnnotatedString {
    append(number)
    withStyle(SpanStyle(fontSize = size * 0.55f, fontWeight = FontWeight.Normal, color = HarmonicColors.Meta, letterSpacing = 0.sp)) {
        append(" $unit")
    }
}

/** A recap line's units: "+ 3.00", "− 0.80", or the carbs' own "4.50". */
private fun signed(hundredths: Int, plus: Boolean = true) = when {
    hundredths < 0 -> "− ${NowModel.hundredths(-hundredths)}"
    plus && hundredths > 0 -> "+ ${NowModel.hundredths(hundredths)}"
    else -> NowModel.hundredths(hundredths)
}

/** A carb ratio, from thousandths of a gram: 10000 is "10", 7500 is "7.5". */
private fun grams(thousandths: Long) = java.math.BigDecimal(thousandths).movePointLeft(3).stripTrailingZeros().toPlainString()
