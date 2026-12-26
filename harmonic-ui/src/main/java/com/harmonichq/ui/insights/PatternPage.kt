package com.harmonichq.ui.insights

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withResumed
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.Working
import com.harmonichq.ui.day.EventMark
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What is behind the pattern [subject] (`docs/design/pattern-details.md`): its causes with All, one of them chosen, that one's
 * chart against Typical, and each of its events, the newest first. It opens on [cause]. An event opens its day by [onEvent].
 *
 * Newer answers replace what is here in its place. Where they no longer have the pattern, [onBack] is called.
 */
@Composable
fun PatternPage(subject: String, cause: String?, link: InsightsLink, onBack: () -> Unit, onEvent: (EventMark) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(link, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { link.refresh() }
    }
    val answers = link.answers
    val p = answers?.let(InsightsModel::of)?.patterns?.firstOrNull { it.subject == subject }
    val behind = p?.behind
    val gone = answers != null && behind == null
    // Once this page is the one on screen: another can be sliding over it, or it out.
    LaunchedEffect(gone, lifecycle) { if (gone) lifecycle.withResumed(onBack) }
    var chosen by rememberSaveable { mutableStateOf(cause) }
    Column(Modifier.fillMaxSize()) {
        BackTopBar(p?.title.orEmpty(), onBack, oneLine = true)
        if (behind == null) {
            if (answers == null) Working()
            return@Column
        }
        val on = behind.causes.firstOrNull { it.key == chosen }
        val (traces, impact) = p.of(on)
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            if (behind.causes.size > 1) item(key = "causes") { Causes(p, behind, on) { chosen = it } }
            item(key = "chart") {
                Row(Modifier.fillMaxWidth().padding(top = if (behind.causes.size > 1) 10.dp else 0.dp), verticalAlignment = Alignment.Bottom) {
                    if (behind.causes.size == 1) p.count?.let { Counted(it) }
                    Spacer(Modifier.weight(1f))
                    impact?.let { Level(it) }
                }
                traces?.let { AgainstTypical(p.title, it, p.tone, Modifier.padding(top = 4.dp), on?.title ?: "Pattern", p.traces!!.pattern + behind.causes.flatMap { one -> one.line.orEmpty() }) }
                Spacer(Modifier.height(6.dp))
            }
            val titles = behind.causes.associate { it.key to it.title }
            items(behind.events.filter { on == null || on.key in it.causes }, key = { "${it.t}" }) { e ->
                EventRow(e, if (subject.startsWith("habit:")) emptyList() else e.causes.mapNotNull(titles::get).ifEmpty { listOf("unexplained") }) {
                    onEvent(EventMark(e.t, e.told, e.causes.mapNotNull(titles::get)))
                }
            }
            item(key = "end") { Spacer(Modifier.height(16.dp)) }
        }
    }
}

/** All of the pattern's events, or those of one cause: [on] is the one chosen, null for All. */
@Composable
private fun Causes(p: PatternSuggestion, behind: Behind, on: PatternCause?, onChoose: (String?) -> Unit) {
    Column(Modifier.fillMaxWidth().background(HarmonicColors.Surface, RoundedCornerShape(12.dp)).padding(3.dp).selectableGroup()) {
        Choice("All", on == null, { onChoose(null) }) {
            append("${behind.events.size}")
            p.count?.let { withStyle(SpanStyle(fontWeight = FontWeight.Normal, color = HarmonicColors.Meta)) { append(" of ${it.denominator} ${it.noun}") } }
        }
        for (cause in behind.causes) Choice(cause.title, on == cause, { onChoose(cause.key) }) { append("${cause.count}") }
    }
}

@Composable
private fun Choice(name: String, on: Boolean, onClick: () -> Unit, count: AnnotatedString.Builder.() -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(if (on) HarmonicColors.Rule else Color.Transparent)
        .selectable(selected = on, role = Role.RadioButton, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 13.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(name, style = HarmonicType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium, color = if (on) HarmonicColors.Ink else HarmonicColors.Meta), modifier = Modifier.weight(1f))
    Text(buildAnnotatedString(count), style = HarmonicType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(start = 8.dp))
}

/** One event: its date and time, a meal's grams, its [causes] one to a line, and glucose at its start → its highest or lowest. */
@Composable
private fun EventRow(e: PatternEvent, causes: List<String>, onClick: () -> Unit) = Column(Modifier.clickable(role = Role.Button, onClick = onClick)) {
    Row(Modifier.fillMaxWidth().heightIn(min = (55 + 16 * maxOf(0, causes.size - 1)).dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                buildAnnotatedString {
                    append(at.format(e.t))
                    e.carbs?.let { withStyle(SpanStyle(color = HarmonicColors.Meta)) { append(" · ${format(it, 0)} g") } }
                },
                style = HarmonicType.Body.copy(fontSize = 15.sp),
            )
            for (cause in causes) Text(cause, style = HarmonicType.Label.copy(lineHeight = 16.sp))
        }
        if (e.from != null && e.to != null) Text("${format(e.from, 0)} →", style = HarmonicType.Label.copy(fontSize = 13.sp))
        e.to?.let {
            val color = if (it > 180) HarmonicColors.GlucoseHigh else if (it < 70) HarmonicColors.GlucoseLow else HarmonicColors.Ink
            Text(format(it, 0), style = HarmonicType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = color, textAlign = TextAlign.End), modifier = Modifier.widthIn(min = 36.dp))
        }
        Icon(HarmonicIcons.Next, contentDescription = null, tint = HarmonicColors.Meta, modifier = Modifier.padding(start = 10.dp).size(16.dp))
    }
    HorizontalDivider(thickness = 1.dp, color = HarmonicColors.Rule)
}

/** "May 25, 12:42 PM". */
private val at = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)
