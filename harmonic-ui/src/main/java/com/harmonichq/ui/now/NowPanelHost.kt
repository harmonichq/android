package com.harmonichq.ui.now

import com.harmonichq.ui.meals.each
import com.harmonichq.meals.Ingredient
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.text.style.TextOverflow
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
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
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
            Step.Find -> FIND_A_FOOD
            Step.Meal -> panels.meal.title
            else -> null
        },
        onClose = panels::close,
        onBack = if (shown == Step.Recap || shown == Step.Compare || shown == Step.Find || shown == Step.Meal && panels.meal.goesBack) panels::back else null,
        onScrim = { if (panels.step === Step.Queue) panels.close() },
        spokenTitle = if (shown == Step.Queue) "Actions" else null,
        warning = round?.warning?.takeIf { !round.running && (shown == Step.Enter || shown == Step.Compare) },
        heading = if (shown == Step.Meal && panels.meal.title == null) ({ MealHeading(panels) }) else null,
        tall = shown == Step.Find || shown == Step.Meal && panels.meal.isTall,
        note = ENDS_ROUND.takeIf { round != null && shown != Step.Meal && if (shown == Step.Log || shown == Step.Find || kind == Kind.PreBolus) round.running else round.bolusEnds },
    ) {
        when (val s = shown) {
            Step.Enter -> Enter(panels, link)
            Step.Compare -> Compare(panels)
            Step.Recap -> Recap(panels)
            Step.Log -> LogCarbs(panels)
            Step.Find -> FindFood(panels)
            Step.Meal -> MealPanel(panels)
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
    // Any that comes or goes, Cancel bolus and the bar can move the others, and all slide away as the list closes.
    val settled = settled(listOf(model.card.map { it.read }, cancels, undoes, panels.step === Step.Queue))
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
 * Bolus, first step: the Pre-bolus switch, unless one is pending; Carbs, with Meal under it (#419), or for a pre-bolus Target,
 * and Blood sugar, a line each; the Correction switch, but not for a pre-bolus (#165); then Next.
 */
@Composable
private fun ColumnScope.Enter(panels: NowPanels, link: NowLink) {
    val (carbs, bloodSugar) = panels.asked
    val finishing = panels.finishing
    LaunchedEffect(carbs, bloodSugar, finishing) {
        delay(150)
        panels.quoted(link.quote(carbs, bloodSugar), finishing)
    }
    // The reading as it stands now: its age moves on, and at 30 minutes it is no reading.
    val reading = panels.model
    val focus = remember { FocusRequester() }
    val pre = panels.kind == Kind.PreBolus
    // Carbs takes the keys, or Target once the switch is on.
    LaunchedEffect(pre) { focus.requestFocus() }
    if (panels.finishing == null) {
        SwitchRow(Kind.PreBolus.word, pre, panels::switchPreBolus)
    }
    // Target takes the place of Carbs, and Blood sugar stays where it is.
    if (pre) EntryRow("Target", panels.target, { panels.target = it }, null, Modifier.focusRequester(focus))
    else {
        EntryRow("Carbs", panels.carbs, { panels.carbs = it }, "g", Modifier.focusRequester(focus), under = panels.meal.behind(panels.carbs)?.name)
        MealLine(panels)
    }
    EntryRow(
        "Blood sugar", panels.bloodSugar, panels::typeBloodSugar, null,
        empty = if (reading.bloodSugar == null) "No reading" else null,
        age = if (!panels.bloodSugarTyped && reading.level == Level.Old) NowModel.ago(reading.state.nowMs - reading.latest!!.timeMs) + " ago" else null,
    )
    if (!pre) {
        val on = panels.correction
        SwitchRow(
            "Correction", on, panels::switchCorrection,
            enabled = panels.correctable, amount = panels.correctionEffect?.takeIf { on }?.let(::signed),
        )
        NotTakenOff(panels.notTakenOff, Modifier.padding(bottom = 4.dp))
    }
    HarmonicButton("Next", onClick = panels::next, enabled = panels.offersNext, modifier = Modifier.padding(top = if (pre) 12.dp else 6.dp, bottom = 16.dp).fillMaxWidth())
}

/** [text] on one line: with large text it gets smaller rather than break or lose its end (#292). */
@Composable
private fun OneLine(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    val smallest = with(LocalDensity.current) { 10.dp.toSp() }
    Text(text, style = style, modifier = modifier, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = smallest, maxFontSize = style.fontSize))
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
        OneLine(name, HarmonicType.Body, Modifier.weight(1f).padding(end = 8.dp))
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
        OneLine(
            "Below ${NowModel.LOW_UNDER}, ${NowModel.hundredths(hundredths)} U not taken off",
            HarmonicType.Secondary.copy(fontWeight = FontWeight.Medium, color = HarmonicColors.GlucoseLow),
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
    val table = addsUp(panels, q, h)
    val dose = @Composable {
        Row(Modifier.padding(top = 12.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AmountField(panels.recapKind.word, panels.doseText, panels::typeDose, "U", HarmonicColors.Primary, Modifier.weight(AMOUNT).focusRequester(focus), insulin = true)
            HarmonicButton("Next", onClick = panels::next, enabled = panels.comparesNext, modifier = Modifier.weight(1f - AMOUNT))
        }
    }
    if (LocalDensity.current.fontScale > 1f) {
        FittedAddsUp(table, dose)
    } else {
        AddsUp(table, null)
        dose()
    }
}

/**
 * How a dose adds up, for the pump and for Harmonic (#243): the units for the carbs, plus the
 * correction, are the dose. Under each correction, what it comes from. With Correction off (#165) the
 * pump's reads "off", in red below 70. A pre-bolus is all correction, the pump's down to its own Target.
 * A Finish takes off its pre-bolus's Below target and that of the suggestions since (#399); Harmonic's correction takes off what is acting of it.
 */
private fun addsUp(panels: NowPanels, q: Quote, h: HarmonicAnswer?): AddsUp {
    val waiting = h == null
    val a = h?.takeIf { it.error == null }
    val off = panels.recapCorrectionOff
    val pre = panels.recapKind == Kind.PreBolus
    // What the pump's units aim at: Below target adds nothing for a Target above the pump's own.
    val pumpTarget = if (pre) minOf(panels.recapTarget, q.target) else q.target
    val pumpTook = if (off) 0 else q.forBloodSugar + q.onBoard + if (pre) panels.recapBelowTarget else 0
    // One target stands under Correction; two that differ, as a pre-bolus's do, stand each in its own column.
    val oneTarget = !pre && (a?.target == null || a.target == q.target)
    val carbs = if (pre) null else AddsUpRow("Carbs", "${q.carbs} g", DosePart(signed(q.forCarbs, plus = false)), waiting, a?.forCarbs?.let { DosePart(signed(it, plus = false)) })
    val correction = AddsUpRow(
        "Correction", "target ${q.target}".takeIf { oneTarget },
        DosePart(
            signed(pumpTook),
            when {
                off -> listOf(OFF)
                q.bloodSugar == null -> listOf("no blood sugar")
                else -> listOfNotNull(
                    if (panels.recapBloodSugarNow) "${panels.recapBloodSugar} now" else "blood sugar ${panels.recapBloodSugar}",
                    "target $pumpTarget".takeIf { !oneTarget },
                    "less ${NowModel.hundredths(-q.onBoard)} on board".takeIf { q.onBoard < 0 },
                )
            },
            warning = off && (q.bloodSugar ?: NowModel.LOW_UNDER) < NowModel.LOW_UNDER,
        ),
        waiting,
        a?.correction?.let { DosePart(signed(it), harmonicsReasons(a, "target ${a.target}".takeIf { !oneTarget })) },
    )
    // What came off: less than the lines where the dose stops at zero.
    val cameOff = q.forCarbs + pumpTook - panels.calculated
    val ofPreBolus = minOf(cameOff, panels.recapPreBolusLine)
    val preBolus = if (panels.recapKind != Kind.Finish) null else
        AddsUpRow("Pre-bolus", BELOW_TARGET, DosePart(signed(-ofPreBolus)), waiting = false, harmonic = null)
    val suggested = if (panels.recapKind != Kind.Finish || cameOff <= ofPreBolus) null else
        AddsUpRow("Suggested", BELOW_TARGET, DosePart(signed(ofPreBolus - cameOff)), waiting = false, harmonic = null)
    val insulin = AddsUpRow("Insulin", null, DosePart(NowModel.hundredths(panels.calculated)), waiting, a?.required?.let { DosePart(NowModel.hundredths(it)) })
    return AddsUp(listOfNotNull(carbs, correction, preBolus, suggested), insulin, h?.error)
}

/** What Harmonic's correction comes from: the forecast's lowest point, its own [target] if it needs saying, and the bolus insulin acting that earlier carbs do not need, with all of a Finish's pre-bolus. */
private fun harmonicsReasons(a: HarmonicAnswer, target: String?) = listOfNotNull(
    a.lowest?.let { "${mgdlText(it)} at lowest" },
    target,
    a.uncovered?.takeIf { it > 0 }?.let { "less ${NowModel.hundredths(it)} acting" },
)

/** The two value columns of [AddsUp]: "less 2.40 on board" fits the pump's on one line. */
private val PumpPart = 112.dp
private val HarmonicPart = 104.dp

/** One part of a dose: its signed units, and [under] them what it comes from, red when it is a [warning]. */
private class DosePart(val units: String, val under: List<String> = emptyList(), val warning: Boolean = false)

/** One row of [AddsUp]: the part over its [input], the pump's, and Harmonic's, none while it is [waiting]. */
private class AddsUpRow(val name: String, val input: String?, val pump: DosePart, val waiting: Boolean, val harmonic: DosePart?) {
    /** Grams stand beside the name where the small lines are left out: they are an amount, not a reason. */
    val beside get() = input?.takeIf { it.endsWith(" g") }
}

/** How a dose adds up: its [parts], the [insulin] they come to, and why Harmonic has none. */
private class AddsUp(val parts: List<AddsUpRow>, val insulin: AddsUpRow, val error: String?) {
    val rows get() = parts + insulin
}

/**
 * How [AddsUp] is drawn when it does not fit as it is (#292): its text [size] of what it would be, the names'
 * column [names] wide with the two value columns sharing the rest, and the small lines only if [lines].
 */
private data class Fit(val lines: Boolean, val size: Float, val names: Dp)

private fun TextStyle.at(size: Float) = copy(fontSize = fontSize * size)

/** The table, as designed or by [fit], and Harmonic's error under it. */
@Composable
private fun AddsUp(table: AddsUp, fit: Fit?, modifier: Modifier = Modifier) {
    val size = fit?.size ?: 1f
    val head = @Composable { word: String -> Text(word, style = HarmonicType.Label.at(size), textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth()) }
    Column(modifier) {
        Columns(fit, Modifier.padding(top = 4.dp), {}, { head("Pump") }, { head("Harmonic") })
        table.parts.forEach { PartRow(it, fit) }
        HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Meta)
        PartRow(table.insulin, fit)
        table.error?.let { e ->
            Text(
                e,
                style = HarmonicType.Secondary.copy(fontSize = 14.sp * size, color = HarmonicColors.Amber),
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth().padding(top = if (fit?.lines == false) 2.dp else 6.dp),
            )
        }
    }
}

/**
 * [table] over [dose] at large text (#292), so that the dose and Next always stand above the keyboard and every name,
 * head, amount and unit is whole. The table stays as designed while it fits. Else its text takes the largest size that
 * fits across, and the small lines are left out while there is no room for them, which is until the keyboard closes.
 * Only then do the text and its rows get smaller to fit the height. Nothing scrolls (Connor, 2026-12-23).
 */
@Composable
private fun FittedAddsUp(table: AddsUp, dose: @Composable () -> Unit) {
    val text = rememberTextMeasurer()
    val statusBar = WindowInsets.statusBars
    SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val doseRow = subcompose("dose", dose).map { it.measure(loose) }
        val doseHeight = doseRow.maxOf { it.height }
        val room = (constraints.maxHeight - statusBar.getTop(this) - doseHeight).coerceAtLeast(0)

        fun wide(words: AnnotatedString, style: TextStyle) = text.measure(words, style, maxLines = 1, softWrap = false).size.width
        fun names(size: Float, lines: Boolean) = table.rows.maxOf { row ->
            wide(AnnotatedString(row.name), HarmonicType.Body.at(size)) +
                (row.beside?.takeIf { !lines }?.let { wide(AnnotatedString(it), HarmonicType.Label.at(size)) + BESIDE.roundToPx() } ?: 0)
        }
        fun values(size: Float) = maxOf(
            wide(AnnotatedString("Harmonic"), HarmonicType.Label.at(size)),
            table.rows.flatMap { listOfNotNull(it.pump, it.harmonic) }.maxOf { wide(units(it.units, "U", Amount.fontSize * size), Amount.at(size)) },
        )
        val wholeAsDesigned = names(1f, true) <= constraints.maxWidth - (PumpPart + HarmonicPart).roundToPx() && values(1f) <= (HarmonicPart - 2.dp).roundToPx()

        // Tried where nothing sees or reads it; what is chosen is then drawn once.
        fun fits(fit: Fit?) = subcompose(fit ?: "designed") { AddsUp(table, fit, Modifier.clearAndSetSemantics {}) }.maxOf { it.measure(loose.copy(maxHeight = Constraints.Infinity)).height } <= room
        fun fit(lines: Boolean, step: Int) = Fit(lines, step * STEP, (names(step * STEP, lines) + 1).toDp())
        fun widest(lines: Boolean) = (LARGEST downTo SMALLEST).firstOrNull { step ->
            names(step * STEP, lines) + 1 + 2 * (values(step * STEP) + GAP.roundToPx()) <= constraints.maxWidth
        } ?: SMALLEST
        val fit = if (wholeAsDesigned && fits(null)) null else {
            fit(lines = true, widest(lines = true)).takeIf(::fits)
                ?: (widest(lines = false) downTo SMALLEST).firstNotNullOfOrNull { step -> fit(lines = false, step).takeIf(::fits) }
                ?: fit(lines = false, SMALLEST)
        }
        val shown = subcompose("table") { AddsUp(table, fit) }.map { it.measure(loose.copy(maxHeight = room)) }
        val height = shown.maxOf { it.height }
        layout(constraints.maxWidth, height + doseHeight) {
            shown.forEach { it.place(0, 0) }
            doseRow.forEach { it.place(0, height) }
        }
    }
}

/** The steps [FittedAddsUp] sizes its text by, as a share of what it would be, and the most and fewest of them. */
private const val STEP = 0.02f
private const val LARGEST = 50
private const val SMALLEST = 20
/** Between a name and its grams, and before each value column, in a [Fit]. */
private val BESIDE = 6.dp
private val GAP = 8.dp

/** A name and its two values, in the design's columns or by [fit]. */
@Composable
private fun Columns(fit: Fit?, modifier: Modifier, name: @Composable () -> Unit, pump: @Composable () -> Unit, harmonic: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth()) {
        Box(if (fit == null) Modifier.weight(1f) else Modifier.width(fit.names)) { name() }
        Box(if (fit == null) Modifier.width(PumpPart) else Modifier.weight(1f).padding(start = GAP), Alignment.TopEnd) { pump() }
        Box(if (fit == null) Modifier.width(HarmonicPart) else Modifier.weight(1f).padding(start = GAP), Alignment.TopEnd) { harmonic() }
    }
}

/** One row of [AddsUp], with a turning ring for Harmonic's while it works. */
@Composable
private fun PartRow(row: AddsUpRow, fit: Fit?) {
    val lines = fit?.lines != false
    val size = fit?.size ?: 1f
    Columns(
        fit, Modifier.heightIn(min = if (lines) 44.dp else 36.dp * size).padding(vertical = if (lines) 8.dp else 4.dp * size),
        name = {
            if (lines) Column {
                Text(row.name, style = HarmonicType.Body.at(size), maxLines = 1)
                if (row.input != null) Text(row.input, style = HarmonicType.Label.at(size))
            } else Row {
                Text(row.name, style = HarmonicType.Body.at(size), maxLines = 1, modifier = Modifier.alignByBaseline())
                row.beside?.let { Text(it, style = HarmonicType.Label.at(size), maxLines = 1, modifier = Modifier.padding(start = BESIDE).alignByBaseline()) }
            }
        },
        pump = { PartCell(row.pump, lines, size, Modifier.padding(start = if (fit == null) 2.dp else 0.dp)) },
        harmonic = {
            if (row.waiting) {
                Box(Modifier.height(24.dp * size), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(16.dp * size), color = HarmonicColors.Meta, trackColor = HarmonicColors.Rule, strokeWidth = 2.dp)
                }
            } else if (row.harmonic != null) {
                PartCell(row.harmonic, lines, size, Modifier.padding(start = if (fit == null) 2.dp else 0.dp))
            }
        },
    )
}

/** Without its small [lines] a part still says that Correction is off. */
@Composable
private fun PartCell(p: DosePart, lines: Boolean, size: Float, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.End) {
        Text(units(p.units, "U", Amount.fontSize * size), style = Amount.at(size), maxLines = 1)
        val style = if (p.warning) HarmonicType.Label.copy(fontWeight = FontWeight.SemiBold, color = HarmonicColors.GlucoseLow) else HarmonicType.Label
        p.under.filter { lines || it == OFF }.forEach { Text(it, style = style.at(size), textAlign = TextAlign.End) }
    }
}

private val Amount = HarmonicType.Body.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
private const val OFF = "off"
private const val BELOW_TARGET = "below target"

/**
 * Bolus, second step: carbs plus correction minus on board, the dose, Deliver. A pre-bolus has no
 * carbs and adds Below target; a Finish takes off its Pre-bolus line, and a Suggested one where suggestions went below target since. A dose he typed adds
 * Adjusted, so the lines still add up to it. With Correction off (#165), Blood sugar and On board
 * are 0.00 U and say what was not used, with the red line above Deliver below 70.
 */
@Composable
private fun ColumnScope.Recap(panels: NowPanels) {
    val q = panels.recap ?: return
    val kind = panels.recapKind
    // With the largest text and every line there, the lines scroll, so that Deliver stays on screen.
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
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
            Line("Pre-bolus", "${NowModel.at12(p.sentMs, panels.model.state)}, $BELOW_TARGET", signed(-panels.recapPreBolusLine))
            if (panels.recapSuggestedLine > 0) Line("Suggested", BELOW_TARGET, signed(-panels.recapSuggestedLine))
        }
        if (panels.recapAdjusted != 0) Line("Adjusted", null, signed(panels.recapAdjusted))
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(kind.word, style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f), maxLines = 1, softWrap = false)
        Text(units(panels.dose, 27.sp), style = Amount.copy(fontSize = 22.sp), maxLines = 1)
    }
    if (kind == Kind.Bolus) Extended(panels)
    NotTakenOff(panels.recapNotTakenOff, Modifier.padding(bottom = 12.dp))
    HarmonicButton("Deliver", onClick = panels::deliver, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(16.dp))
}

/** The Extended switch (#324), and once it is on, the part given now and the part given later. */
@Composable
private fun Extended(panels: NowPanels) {
    val on = panels.extended
    SwitchRow("Extended", on, panels::switchExtended, Modifier.padding(bottom = 8.dp), enabled = panels.extendable)
    if (!on) return
    StepRow("Now", panels.partNow, "${panels.shareNow} %", panels.nextShare(false) != null, panels.nextShare(true) != null, panels::stepShare)
    StepRow("Later", panels.partLater, "over ${time(panels.laterMinutes)}", panels.nextLater(false) != null, panels.nextLater(true) != null, panels::stepLater)
    Spacer(Modifier.height(8.dp))
}

/** "30 min", "2 h", "2 h 30 min". */
private fun time(minutes: Int) = listOfNotNull((minutes / 60).takeIf { it > 0 }?.let { "$it h" }, (minutes % 60).takeIf { it > 0 }?.let { "$it min" }).joinToString(" ")

/** One part of an extended bolus: its units over [under], between − and +, each dim where there is no [less] or [more]. */
@Composable
private fun StepRow(name: String, hundredths: Int, under: String, less: Boolean, more: Boolean, step: (up: Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        OneLine(name, HarmonicType.Body, Modifier.weight(1f).padding(end = 8.dp))
        StepButton("−", "Less ${name.lowercase()}", less) { step(false) }
        Column(Modifier.width(148.dp).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            OneLine(units(hundredths), HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold))
            OneLine(under, Under)
        }
        StepButton("+", "More ${name.lowercase()}", more) { step(true) }
    }
}

private fun units(hundredths: Int) = "${NowModel.hundredths(hundredths)} U"

@Composable
private fun StepButton(sign: String, spoken: String, enabled: Boolean, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).alpha(if (enabled) 1f else 0.45f).background(HarmonicColors.Rail, CircleShape).border(1.dp, HarmonicColors.Rule, CircleShape)
        .clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = spoken },
    contentAlignment = Alignment.Center,
) {
    val size = with(LocalDensity.current) { 24.dp.toSp() }
    Text(sign, style = HarmonicType.Body.copy(fontSize = size), modifier = Modifier.clearAndSetSemantics {})
}

/**
 * Log carbs: how many of a candy, or the carbs, and Log; then what one has, his candies, a food he looked up and Grams (#427), Find a food,
 * and Meal (#419). Without SparkyFitness there are only the carbs and Log.
 */
@Composable
private fun ColumnScope.LogCarbs(panels: NowPanels) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val (candy, found, had) = Triple(panels.counted, panels.found, panels.had)
    val offered = panels.meal.offered
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AmountField(candy?.name ?: "Carbs", panels.grams, { panels.grams = it }, if (candy == null) "g" else "", HarmonicColors.Meal, Modifier.weight(AMOUNT).focusRequester(focus), counts = candy != null)
        HarmonicButton(
            if (offered && had != null) "Log ${had.grams} g" else "Log", onClick = panels::log, kind = ButtonKind.Meal, enabled = had != null,
            modifier = if (offered) Modifier.width(112.dp) else Modifier.weight(1f - AMOUNT),
        )
    }
    // With many candies these scroll, and the number and Log stay.
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        if (candy != null) OneLine(if (candy == found) "${Ingredient.portion(candy.size, candy.unit)}, ${candy.each}" else candy.each, Under, Modifier.padding(top = 8.dp))
        else panels.meal.behind(panels.grams)?.let { OneLine(it.name, Under, Modifier.padding(top = 8.dp)) }
        val counts = listOfNotNull(found) + panels.meals.candies
        if (counts.isNotEmpty()) FlowRow(Modifier.padding(top = 10.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            (counts + null).forEach {
                Choice(it?.name ?: "Grams", it == candy, ButtonKind.Meal, Modifier.selectable(it == candy, role = Role.RadioButton) { panels.count(it) }.padding(horizontal = 16.dp))
            }
        }
        if (offered) PanelLine(FIND_A_FOOD, panels::openFind)
        MealLine(panels)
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
                s.had?.let { Small(it, HarmonicColors.Meta) }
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
                Big(if (s.stops != null) "Bolus stopped" else "Bolus canceled", 28.sp)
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
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(name, style = HarmonicType.Body)
            if (how != null) Text(how, style = HarmonicType.Secondary.copy(fontSize = 14.sp), modifier = Modifier.padding(top = 2.dp))
        }
        Text(
            units(amount, "U", 22.sp),
            style = Amount.copy(color = if (quiet) HarmonicColors.Meta else HarmonicColors.Ink),
        )
    }
    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
}

/** A number he types, and its unit's size beside it. */
private val Typed = HarmonicType.Body.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold)

/** A line between two rules: its height, its field's width and its name. */
internal val RULED = 53.dp
internal val RULED_BOX = 144.dp
internal val RuledName = HarmonicType.Body.copy(color = HarmonicColors.Meta)

/** What stands under a line's name, or under its field. */
internal val Under = HarmonicType.Secondary.copy(fontSize = 14.sp)

/** How much of its row an [AmountField] takes beside its button. */
internal const val AMOUNT = 0.7f

/**
 * One number of the first step: its name, with an old reading's [age] in amber or [under] in grey under it, and the number in a
 * field at the right. All of the line takes the tap. When it is [empty], [empty]'s words stand in the
 * number's place, in amber, until he types. A [ruled] one stands between lines, its name gray and its field as wide as those above and under it.
 */
@Composable
internal fun EntryRow(
    name: String, value: String, onValue: (String) -> Unit, unit: String?, modifier: Modifier = Modifier,
    empty: String? = null, age: String? = null, under: String? = null, digits: Int = 3, accent: Color = HarmonicColors.Primary, decimals: Boolean = false, ruled: Boolean = false, selected: Boolean = false,
) {
    NumberField(value, onValue, accent, modifier.padding(top = if (ruled) 0.dp else 4.dp).fillMaxWidth(), decimals, digits, selected = selected) { focused, field ->
        Row(Modifier.fillMaxWidth().heightIn(min = if (ruled) RULED else 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                OneLine(name, if (ruled) RuledName else HarmonicType.Body)
                if (age != null) OneLine(age, Under.copy(fontWeight = FontWeight.Medium, color = HarmonicColors.Amber))
                if (under != null) OneLine(under, Under)
            }
            Row(
                Modifier.fieldEdge(focused, accent, 12.dp).then(if (ruled) Modifier.width(RULED_BOX) else Modifier.widthIn(min = 92.dp)).heightIn(min = 42.dp).padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically,
            ) {
                val none = empty.takeIf { value.isEmpty() && !focused }
                Number(if (none == null) unit else "", field, oneLine = ruled) {
                    if (none != null) Text(none, style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium, color = HarmonicColors.Amber), maxLines = 1)
                }
            }
        }
    }
}

/** An amount beside the button that takes it, as tall as the button: its name, the number and its unit. One that [counts] is of two digits and a decimal, for half a bar. */
@Composable
internal fun AmountField(name: String, value: String, onValue: (String) -> Unit, unit: String, accent: Color, modifier: Modifier, insulin: Boolean = false, counts: Boolean = false) {
    NumberField(value, onValue, accent, modifier, insulin || counts, if (insulin || counts) 2 else 3, if (counts) 1 else 2) { focused, field ->
        Row(
            Modifier.fillMaxWidth().fieldEdge(focused, accent, 16.dp).heightIn(min = 56.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OneLine(name, HarmonicType.Secondary, Modifier.weight(1f).padding(end = 8.dp))
            Number(unit, field)
        }
    }
}

/**
 * The number he types, and its [unit] on the same baseline. With no unit its room is left, so that the
 * first step's numbers end at one edge. [over] stands in the number's place.
 */
@Composable
private fun Number(unit: String?, field: @Composable () -> Unit, oneLine: Boolean = false, over: @Composable () -> Unit = {}) {
    Row {
        Box(Modifier.width(IntrinsicSize.Max).alignByBaseline()) {
            field()
            over()
        }
        if (unit != "") Text(
            unit ?: "g", style = HarmonicType.Secondary.copy(color = if (unit == null) Color.Transparent else HarmonicColors.Meta),
            modifier = Modifier.padding(start = 4.dp).alignByBaseline().then(if (unit == null) Modifier.clearAndSetSemantics {} else Modifier),
            maxLines = if (oneLine) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A field's ground and its edge: [accent] while it has the keys, else thin and grey. */
internal fun Modifier.fieldEdge(focused: Boolean, accent: Color, corner: Dp) = RoundedCornerShape(corner).let {
    background(HarmonicColors.Rail, it).border(if (focused) 2.dp else 1.dp, if (focused) accent else HarmonicColors.Handle, it)
}

/**
 * A field for a whole number of up to [digits] digits, or with [decimals] and up to [places] after the point, on the decimal
 * keyboard. [look] draws everything around the number, and is told whether it has focus.
 */
@Composable
private fun NumberField(value: String, onValue: (String) -> Unit, accent: Color, modifier: Modifier, decimals: Boolean = false, digits: Int = 3, places: Int = 2, selected: Boolean = false, look: @Composable (Boolean, @Composable () -> Unit) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    // A value filled in for him (a reading, the pre-bolus target) puts the caret after it, as in the design. One he is likely to type over is [selected].
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(if (selected) 0 else value.length, value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    BasicTextField(
        value = field,
        onValueChange = { t ->
            val v = if (decimals) decimal(t.text, digits, places) else t.text.filter(Char::isDigit).take(digits)
            // A tap on the name, left of the number, would put the caret before it, and what he types with it.
            val before = t.text == field.text && t.selection == TextRange.Zero
            field = if (v == t.text && !before) t else TextFieldValue(v, TextRange(v.length))
            onValue(v)
        },
        modifier = modifier.noAutofill().onFocusChanged { focused = it.isFocused },
        textStyle = Typed,
        cursorBrush = SolidColor(accent),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimals) KeyboardType.Decimal else KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        decorationBox = { look(focused, it) },
    )
}

/** An amount as typed, kept to [digits] before the point and [places] after it; a comma is the point. */
private fun decimal(text: String, digits: Int, places: Int): String {
    val t = text.replace(',', '.').filter { it.isDigit() || it == '.' }
    val whole = t.substringBefore('.').take(digits)
    return if ('.' in t) whole + "." + t.substringAfter('.').filter(Char::isDigit).take(places) else whole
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
