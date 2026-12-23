package com.harmonichq.ui.tuning

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.ConfirmDialog
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicPanel
import com.harmonichq.ui.components.Segments
import com.harmonichq.ui.insights.ReportBand
import com.harmonichq.ui.insights.Better
import com.harmonichq.ui.insights.CORRECTION_FACTOR
import com.harmonichq.ui.insights.Estimate
import com.harmonichq.ui.insights.Measurement
import com.harmonichq.ui.now.Figure
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.NowModel
import com.harmonichq.ui.pump.PumpLink
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Which of the round's panels is up: the start panel or the report. */
@Stable
class RoundPanels private constructor(private val link: RoundLink) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    internal enum class Panel { Start, Report }

    internal var up by mutableStateOf<Panel?>(null)
        private set
    internal var grams by mutableIntStateOf(FAST_CARBS.first())
    /** Other carbs eaten, No or Yes; null until he says. */
    internal var otherCarbs by mutableStateOf<Boolean?>(null)
    /** Whether the report has the row for Control-IQ: not when it was on as the report opened. */
    internal var turnOn by mutableStateOf(false)
        private set

    /** The start panel, with the default grams each time. Every Start of a carb-rise test calls this. */
    fun openStart() {
        grams = FAST_CARBS.first()
        up = Panel.Start
    }

    internal fun openReport(state: RoundState) {
        otherCarbs = null
        turnOn = state.round != null
        up = Panel.Report
    }

    /** X on the round asks first. */
    internal var ending by mutableStateOf(false)

    /** Start was tapped, and the test looks things up. */
    internal var starting by mutableStateOf(false)
        private set
    /** A test has started, and Now is not open yet. */
    internal var started by mutableStateOf(false)

    /** Start. It runs to its end on the main thread, never cut off with the screen. */
    internal fun start() {
        starting = true
        scope.launch {
            try {
                if (link.start(grams)) { close(); started = true }
            } finally {
                starting = false
            }
        }
    }

    internal fun close() { up = null }

    companion object {
        private var instance: RoundPanels? = null

        /** The process's panels for [link]: turning the phone, or any activity made again, finds them as they were. Main thread only. */
        fun of(link: RoundLink): RoundPanels = instance?.takeIf { it.link === link } ?: RoundPanels(link).also { instance = it }
    }
}

/** The start panel and the report, sliding up over everything, and the End round question. [onStarted] opens Now. The report's band is against the [programmed] correction factors. */
@Composable
internal fun BoxScope.RoundPanelHost(panels: RoundPanels, link: RoundLink, now: NowLink, pump: PumpLink, programmed: List<Double>, onStarted: () -> Unit) {
    // A round that ends by itself takes the question with it.
    val running = link.state.round?.running == true
    LaunchedEffect(panels.started) { if (panels.started) { panels.started = false; onStarted() } }
    LaunchedEffect(running) { if (!running) panels.ending = false }
    if (panels.ending && running) ConfirmDialog("End round", confirm = "End", onConfirm = { panels.ending = false; link.end() }, onDismiss = { panels.ending = false })
    // The panel leaving keeps drawing while it slides away.
    var shown by remember { mutableStateOf<RoundPanels.Panel?>(null) }
    if (panels.up != null) shown = panels.up
    var report by remember { mutableStateOf<RoundReport?>(null) }
    link.state.report?.takeIf { it.ready }?.let { report = it }
    HarmonicPanel(visible = panels.up != null, title = CARB_RISE_TEST, onClose = panels::close) {
        // Large text can be taller than the screen.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            when (shown) {
                RoundPanels.Panel.Start -> StartPanel(panels, link, pump)
                RoundPanels.Panel.Report -> report?.let { ReportContent(it, panels, link, now, programmed) }
                null -> {}
            }
        }
    }
}

@Composable
private fun ColumnScope.StartPanel(panels: RoundPanels, link: RoundLink, pump: PumpLink) {
    val open = panels.up == RoundPanels.Panel.Start
    LaunchedEffect(open, link) {
        if (!open) return@LaunchedEffect
        pump.refresh(profile = false)
        while (true) {
            link.check()
            delay(CHECK_EVERY_MS)
        }
    }
    val check = link.state.check
    Fact("Measures", "Correction factor", divider = false)
    Fact("Takes", "About 2 h")
    Labeled("Fast carbs") {
        Segments(FAST_CARBS.map { "$it g" }, FAST_CARBS.indexOf(panels.grams)) { panels.grams = FAST_CARBS[it] }
    }
    Fact("Control-IQ", "Off until the end")
    Fact("Ends on", "Bolus, other carbs, Control-IQ on")
    val inTheWay = check?.inTheWay
    if (inTheWay != null) Fact(inTheWay.label, inTheWay.value, HarmonicColors.Amber)
    else Fact("On board", check?.onBoard?.let(::onBoardText).orEmpty())
    HarmonicButton(
        "Start",
        onClick = panels::start,
        enabled = !panels.starting && link.state.canStart && check?.onBoard != null && inTheWay == null,
        modifier = Modifier.padding(top = 16.dp).fillMaxWidth(),
    )
}

/** What the start panel shows is looked at again this often: glucose, the pump and what he ate can change while it is open. */
private const val CHECK_EVERY_MS = 5_000L

/** The report [r], all but the panel it is in. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.ReportContent(r: RoundReport, panels: RoundPanels, link: RoundLink, now: NowLink, programmed: List<Double>) {
    val spoiled = r.spoiled ?: Spoiled("Other carbs", null, RoundStep.Level).takeIf { panels.otherCarbs == true && !r.answered }
    val counted = spoiled == null && (r.answered || panels.otherCarbs == false)
    if (spoiled != null) {
        Verdict("Spoiled", HarmonicColors.Amber)
        Fact("Reason", listOfNotNull(spoiled.reason, spoiled.at?.let { NowModel.at12(it, now.state) }).joinToString(", "), divider = false)
        Fact("Step", spoiled.step.count)
    } else {
        if (counted) Verdict("Counted", Better)
        r.measured?.let { m ->
            FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Figure("Rise", "${m.rise}", "mg/dL", Modifier)
                Figure("Per gram", NowModel.decimal(m.perGram, 1), "mg/dL", Modifier)
                Figure("This test", "${m.correctionFactor}", "mg/dL/U", Modifier)
            }
        }
    }
    Known(r.before, r.after.takeIf { counted }, programmed)
    if (r.spoiled == null && !r.answered) {
        Labeled("Other carbs eaten", divider = false) {
            Segments(listOf("No", "Yes"), panels.otherCarbs?.let { if (it) 1 else 0 }) { panels.otherCarbs = it == 1 }
        }
    }
    if (panels.turnOn) {
        Rule()
        // Once the pump says on, the round has left Now.
        val controlIq = link.state.round?.controlIq ?: ControlIq.On
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(RoundNow.TURN_ON, style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold))
                Text("On pump", style = HarmonicType.Secondary.copy(fontSize = 13.sp))
            }
            Text("$controlIq", style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium, color = if (controlIq == ControlIq.On) HarmonicColors.Meta else HarmonicColors.Amber))
        }
    }
    HarmonicButton(
        "Done",
        onClick = { if (!r.answered) link.save(panels.otherCarbs.takeIf { r.spoiled == null }); panels.close() },
        enabled = r.answered || r.spoiled != null || panels.otherCarbs != null,
        modifier = Modifier.padding(top = 14.dp).fillMaxWidth(),
    )
}

@Composable
private fun Verdict(word: String, color: Color) =
    Text(word, style = HarmonicType.Title.copy(fontSize = 28.sp, color = color), modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))

/** The correction factor's band [before] this test, and once it counts [after] it, over the old range's outline; and the ± of each. */
@Composable
private fun Known(before: Estimate?, after: Estimate?, programmed: List<Double>) {
    fun plusMinus(e: Estimate?) = e?.margin?.let { "±${it.roundToInt()} %" }
    fun measured(e: Estimate?) = Measurement(null, listOfNotNull(e?.value), e, programmed, emptyList())
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(CORRECTION_FACTOR, style = HarmonicType.Body.copy(fontSize = 15.sp), modifier = Modifier.weight(1f))
        Text(listOfNotNull(plusMinus(before), plusMinus(after)).distinct().joinToString(" → ").ifEmpty { "No data" }, style = HarmonicType.Secondary)
    }
    ReportBand(measured(before), after?.let(::measured), Modifier.padding(top = 8.dp, bottom = 6.dp))
}

/** A row of the panel: what it is, and its value on the right. A long one takes a second line. */
@Composable
private fun Fact(label: String, value: String, color: Color? = null, divider: Boolean = true) = Labeled(label, divider, color) {
    Text(
        value, style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium, color = color ?: HarmonicColors.Ink), textAlign = TextAlign.End,
        modifier = Modifier.widthIn(max = 210.dp),
    )
}

@Composable
private fun Labeled(label: String, divider: Boolean = true, color: Color? = null, value: @Composable RowScope.() -> Unit) {
    if (divider) Rule()
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = HarmonicType.Secondary.copy(color = color ?: HarmonicColors.Meta), modifier = Modifier.weight(1f).padding(end = 12.dp))
        value()
    }
}

@Composable
private fun Rule() = HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
