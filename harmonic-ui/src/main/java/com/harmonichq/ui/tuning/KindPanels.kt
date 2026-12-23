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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.ConfirmDialog
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicPanel
import com.harmonichq.ui.components.Segments
import com.harmonichq.ui.insights.Better
import com.harmonichq.ui.insights.DayChart
import com.harmonichq.ui.insights.Rounded
import com.harmonichq.ui.insights.Scale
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

/**
 * The panels of one kind of round, over its link: which is up, his answer in it, and the End round question. A kind adds its
 * own rows. One of each lasts as long as the process, so turning the phone, or any activity made again, finds them as they were.
 */
@Stable
abstract class KindPanels<R : SlotReport> internal constructor(override val name: String) : RoundOnNow {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    internal enum class Panel { Start, Report }

    abstract override val report: R?
    internal abstract val check: StartCheck?
    /** Nothing of any round stands in the way of a Start. */
    internal abstract val canStart: Boolean

    /** Looks again at what stands in the way, into [check]. */
    internal abstract suspend fun look()
    internal abstract suspend fun begin(): Boolean
    internal abstract fun end()
    /** Done on the report, with [ate] his answer, null when it had no question. */
    internal abstract fun save(ate: Boolean?)

    internal var panel by mutableStateOf<Panel?>(null)
        private set
    override val up: Boolean get() = panel != null

    /** The report's question about carbs, No or Yes; null until he says. */
    internal var ate by mutableStateOf<Boolean?>(null)
    /** Whether the report has the row for Control-IQ: not when it was on as the report opened. */
    internal var turnOn by mutableStateOf(false)
        private set
    /** X on the round asks first. */
    internal var ending by mutableStateOf(false)
    /** Start was tapped, and the round looks things up. */
    internal var starting by mutableStateOf(false)
        private set
    /** A round has started, and Now is not open yet. */
    internal var started by mutableStateOf(false)
    /** Its report is answered, and nothing is left of it on Now. */
    internal var over by mutableStateOf(false)

    override fun openStart() { panel = Panel.Start }

    override fun openReport() {
        ate = null
        turnOn = round != null
        panel = Panel.Report
    }

    override fun askToEnd() { ending = true }

    /** Start. It runs to its end on the main thread, never cut off with the screen. */
    internal fun start() {
        starting = true
        scope.launch {
            try {
                if (begin()) { close(); started = true }
            } finally {
                starting = false
            }
        }
    }

    internal fun close() { panel = null }
}

/** The [start] panel and the [report], sliding up over everything, and the End round question. [onStarted] opens Now, and [onOver] is called once its report is answered with nothing left of it there. */
@Composable
internal fun <R : SlotReport> BoxScope.KindPanelHost(
    panels: KindPanels<R>, onStarted: () -> Unit, onOver: () -> Unit, start: @Composable ColumnScope.() -> Unit, report: @Composable ColumnScope.(R) -> Unit,
) {
    // A round that ends by itself takes the question with it.
    val running = panels.round?.running == true
    LaunchedEffect(panels.started) { if (panels.started) { panels.started = false; onStarted() } }
    LaunchedEffect(panels.over) { if (panels.over) { panels.over = false; onOver() } }
    LaunchedEffect(running) { if (!running) panels.ending = false }
    if (panels.ending && running) ConfirmDialog("End round", confirm = "End", onConfirm = { panels.ending = false; panels.end() }, onDismiss = { panels.ending = false })
    // The panel leaving keeps drawing while it slides away.
    var shown by remember { mutableStateOf<KindPanels.Panel?>(null) }
    if (panels.panel != null) shown = panels.panel
    var last by remember { mutableStateOf<R?>(null) }
    panels.report?.takeIf { it.ready }?.let { last = it }
    HarmonicPanel(visible = panels.up, title = panels.name, onClose = panels::close) {
        // Large text can be taller than the screen.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            when (shown) {
                KindPanels.Panel.Start -> start()
                KindPanels.Panel.Report -> last?.let { report(it) }
                null -> {}
            }
        }
    }
}

/** The start panel: the kind's own [rows], then On board or what stands in the way, a [last] row of the kind's own, and Start. */
@Composable
internal fun ColumnScope.StartContent(panels: KindPanels<*>, pump: PumpLink, last: @Composable () -> Unit = {}, rows: @Composable ColumnScope.() -> Unit) {
    val open = panels.panel == KindPanels.Panel.Start
    LaunchedEffect(open, panels) {
        if (!open) return@LaunchedEffect
        pump.refresh(profile = false)
        while (true) {
            panels.look()
            delay(CHECK_EVERY_MS)
        }
    }
    rows()
    val check = panels.check
    val inTheWay = check?.inTheWay
    if (inTheWay != null) Fact(inTheWay.label, inTheWay.value, HarmonicColors.Amber)
    else Fact("On board", check?.onBoard?.let(::onBoardText).orEmpty())
    last()
    HarmonicButton(
        "Start",
        onClick = panels::start,
        enabled = !panels.starting && panels.canStart && check?.onBoard != null && inTheWay == null,
        modifier = Modifier.padding(top = 16.dp).fillMaxWidth(),
    )
}

/** The space either side of a panel's rows. */
private val PANEL_EDGE = 20.dp

/** What the start panel shows is looked at again this often: glucose, the pump and what he ate can change while it is open. */
private const val CHECK_EVERY_MS = 5_000L

/** How the round went: Spoiled with [spoiled]'s rows, or its [figures] under Counted once it is [counted]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReportStart(spoiled: Why?, counted: Boolean, now: NowLink, figures: @Composable () -> Unit) {
    if (spoiled != null) {
        Verdict("Spoiled", HarmonicColors.Amber)
        Fact("Reason", listOfNotNull(spoiled.reason, spoiled.at?.let { NowModel.at12(it, now.state) }).joinToString(", "), divider = false)
        Fact("Step", spoiled.step)
    } else {
        if (counted) Verdict("Counted", Better)
        FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp)) { figures() }
    }
}

/** Why a round does not count, [at] when (epoch ms), and the [step] it was at, "4 of 5". */
internal class Why(val reason: String, val at: Long?, val step: String)

@Composable
private fun Verdict(word: String, color: Color) =
    Text(word, style = HarmonicType.Title.copy(fontSize = 28.sp, color = color), modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))

/**
 * The [setting]'s day before this round, and once it is [counted] with it, over the old ranges' outlines, and the ± of each.
 * Of its readings only this round's is there, and the time of day it was taken is the one chosen.
 */
@Composable
internal fun Known(setting: String, rounded: Rounded, counted: Boolean) {
    fun plusMinus(margin: Double?) = margin?.let { "±${it.roundToInt()} %" }
    val shown = if (counted) rounded.after else rounded.before
    val own = listOfNotNull(rounded.reading.takeIf { counted })
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(setting, style = HarmonicType.Body.copy(fontSize = 15.sp), modifier = Modifier.weight(1f))
        Text(listOfNotNull(plusMinus(rounded.beforeMargin), plusMinus(rounded.afterMargin.takeIf { counted })).distinct().joinToString(" → ").ifEmpty { "No data" }, style = HarmonicType.Secondary)
    }
    // The day needs none of its suggestions here, and runs to the panel's edges.
    val day = shown.copy(stretches = shown.stretches.map { it.copy(suggestion = null, readings = emptyList()) }, tests = own)
    if (day.stretches.all { it.measured == null }) return
    val chosen = rounded.reading?.minute?.let { at -> day.stretches.indexOfFirst { at in it } }?.takeIf { it >= 0 } ?: 0
    val before = if (counted) rounded.before.stretches else emptyList()
    val scale = Scale.of(day, *(if (counted) arrayOf(rounded.before.copy(stretches = before.map { it.copy(suggestion = null, readings = emptyList()) }, tests = emptyList())) else emptyArray())) ?: return
    DayChart(day, chosen, scale, Modifier.padding(top = 6.dp).layout { child, room ->
        val out = PANEL_EDGE.roundToPx()
        val placed = child.measure(room.copy(minWidth = room.maxWidth + 2 * out, maxWidth = room.maxWidth + 2 * out))
        layout(room.maxWidth, placed.height) { placed.place(-out, 0) }
    }, plot = 120.dp, before = before.map { it.measured })
}

/** The end of the report [r]: the [question] about carbs, for one that is not spoiled or answered; Turn Control-IQ on; and Done. */
@Composable
internal fun <R : SlotReport> ReportEnd(r: R, panels: KindPanels<R>, question: String) {
    if (r.spoiled == null && !r.answered) {
        Labeled(question, divider = false) {
            Segments(listOf("No", "Yes"), panels.ate?.let { if (it) 1 else 0 }) { panels.ate = it == 1 }
        }
    }
    if (panels.turnOn) {
        Rule()
        // Once the pump says on, the round has left Now.
        val controlIq = panels.round?.controlIq ?: ControlIq.On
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
        onClick = {
            if (!r.answered) panels.save(panels.ate.takeIf { r.spoiled == null })
            // While Now still asks for Control-IQ, he stays there.
            panels.over = panels.round == null
            panels.close()
        },
        enabled = r.answered || r.spoiled != null || panels.ate != null,
        modifier = Modifier.padding(top = 14.dp).fillMaxWidth(),
    )
}

/** A row of the panel: what it is, and its value on the right. A long one takes a second line. */
@Composable
internal fun Fact(label: String, value: String, color: Color? = null, divider: Boolean = true) = Labeled(label, divider, color) {
    Text(
        value, style = HarmonicType.Body.copy(fontWeight = FontWeight.Medium, color = color ?: HarmonicColors.Ink, lineBreak = LineBreak.Heading), textAlign = TextAlign.End,
        modifier = Modifier.widthIn(max = 210.dp),
    )
}

@Composable
internal fun Labeled(label: String, divider: Boolean = true, color: Color? = null, value: @Composable RowScope.() -> Unit) {
    if (divider) Rule()
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = HarmonicType.Secondary.copy(color = color ?: HarmonicColors.Meta), modifier = Modifier.weight(1f).padding(end = 12.dp))
        value()
    }
}

@Composable
private fun Rule() = HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
