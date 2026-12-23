package com.harmonichq.ui.tuning

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.now.CardButton
import com.harmonichq.ui.now.CardPart
import com.harmonichq.ui.now.Chevron
import com.harmonichq.ui.now.Ring
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType

/**
 * The running round [name] in full, in Now's slot or its list (docs/design/now.md): its step with how one that
 * waits stands, what to do, a bar for how far along that is, and Done where he answers. A step done on the pump, or by a bolus, says so and has no
 * button. [carbsAsked] is the grams needed while their own part is not up. X asks by [onEnd].
 */
@Composable
internal fun RoundPart(name: String, r: SlotRound, carbsAsked: Int?, onDone: () -> Unit, onEnd: () -> Unit) = CardPart(
    label = { Label(name, " · Step ${r.count}", r.stands, clearOfX = r.running) },
    close = "End round".takeIf { r.running },
    onClose = onEnd,
) {
    val notes = listOfNotNull(carbsAsked?.let { RoundNote("Carbs needed $it g") }) + r.notes
    val done = r.hasDone
    // Done stands as every card's button does, clear of the X.
    Row(Modifier.padding(top = if (done) 8.dp else 4.dp).fillMaxWidth().height(if (done) 48.dp else 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
            Says(r.says, Modifier.weight(1f, fill = false))
            r.along?.let { (at, of) ->
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(HarmonicColors.Rule)) {
                    Box(Modifier.fillMaxWidth((at.toFloat() / of).coerceAtMost(1f)).fillMaxHeight().background(HarmonicColors.Ink))
                }
            }
            if (notes.isNotEmpty()) Notes(notes)
        }
        if (r.onPump || r.byBolus) Row(
            Modifier.padding(start = 8.dp).border(1.dp, HarmonicColors.Rule, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (r.byBolus) Icon(HarmonicIcons.Drop, contentDescription = null, tint = HarmonicColors.Primary, modifier = Modifier.padding(end = 4.dp).size(12.dp))
            Text(if (r.byBolus) "Bolus" else "On pump", style = HarmonicType.Label, maxLines = 1)
        }
        if (done) Box(Modifier.padding(start = 8.dp)) { CardButton("Done", ButtonKind.Log, enabled = !r.logging, onClick = onDone) }
    }
}

/** The report of the round [name] in full: a tap opens its panel by [onOpen] once it is ready, and a ring turns until then. */
@Composable
internal fun ReportPart(name: String, report: SlotReport, onOpen: () -> Unit) = Box(
    Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)).then(if (report.ready) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier),
) {
    CardPart(label = { Label(name) }, close = null, onClose = {}) {
        Row(Modifier.padding(top = 8.dp).fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Says(if (report.answered) "Report" else "Check report") }
            if (report.ready) {
                Text(report.word, style = HarmonicType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium), maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp))
                Chevron(18.dp)
            } else Ring(16.dp)
        }
    }
}

/** The bedtime offer of the round [name] in full, with [note] under it. Start opens its panel by [onStart], and X ends the offer for tonight. */
@Composable
internal fun OfferPart(name: String, note: RoundNote?, onStart: () -> Unit, onDismiss: () -> Unit) = CardPart(label = { Label(name, clearOfX = true) }, close = "Dismiss", onClose = onDismiss) {
    Row(Modifier.padding(top = 8.dp).fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Says(TEST_TONIGHT, Modifier.weight(1f, fill = false))
            if (note != null) Notes(listOf(note))
        }
        CardButton("Start", ButtonKind.Deliver, enabled = true, onClick = onStart)
    }
}

internal const val TEST_TONIGHT = "Test tonight"

/** The round's [name], its [step] and how that [stands]. With large text the name is cut short, never what follows it. */
@Composable
private fun Label(name: String, step: String = "", stands: RoundNote? = null, clearOfX: Boolean = false) = Row(Modifier.fillMaxWidth().padding(end = if (clearOfX) 26.dp else 0.dp)) {
    val small = HarmonicType.Secondary.copy(fontSize = 13.sp, lineHeight = 16.sp)
    Text(name, style = small, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
    Text(
        buildAnnotatedString {
            append(step)
            if (stands != null) {
                append(" · ")
                withStyle(SpanStyle(color = stands.tone.color)) { append(stands.words) }
            }
        },
        style = small, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = small.fontSize, stepSize = 0.5.sp),
    )
}

/** What to do, on one line whatever the text size: it grows with that only as far as there is room. */
@Composable
private fun Says(words: String, modifier: Modifier = Modifier) = Text(
    words, modifier = modifier, style = HarmonicType.Title.copy(fontSize = 20.sp, lineHeight = 1.25.em), maxLines = 1,
    autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 20.sp, stepSize = 0.5.sp),
)

/** Short states under what to do. They grow with large text only so far, to leave it room. */
@Composable
private fun Notes(notes: List<RoundNote>) = Text(
    buildAnnotatedString {
        notes.forEachIndexed { i, (words, tone) ->
            if (i > 0) append(" · ")
            withStyle(SpanStyle(color = tone.color)) { append(words) }
        }
    },
    style = HarmonicType.Secondary.copy(fontSize = with(LocalDensity.current) { minOf(13.sp.toPx(), 17.dp.toPx()).toSp() }, lineHeight = 1.23.em), maxLines = 1, overflow = TextOverflow.Ellipsis,
)

internal val RoundNote.Tone.color: Color get() = when (this) {
    RoundNote.Tone.Plain -> HarmonicColors.Meta
    RoundNote.Tone.Strong -> HarmonicColors.Ink
    RoundNote.Tone.Amber -> HarmonicColors.Amber
    RoundNote.Tone.Red -> HarmonicColors.GlucoseLow
}
