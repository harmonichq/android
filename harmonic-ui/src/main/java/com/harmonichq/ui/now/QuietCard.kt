package com.harmonichq.ui.now

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType

/** One column of the quiet and no-answer cards. With no [figure] it is not known: a dash stands for it, with no [detail]. */
private sealed class Why(val label: String, val detail: String?) {
    class Known(label: String, val figure: String?, val unit: String, detail: String?) : Why(label, detail.takeIf { figure != null })
    /** What stops the forecast: words in the figure's place. */
    class Stops(label: String, val words: String, detail: String?) : Why(label, detail)

    val said get() = when (this) {
        is Known -> if (figure == null) "$label not known" else listOfNotNull("$label $figure $unit", detail).joinToString(", ")
        is Stops -> listOfNotNull("$label $words", detail).joinToString(", ")
    }
}

private fun lastBolus(model: NowModel) =
    Why.Known("Last bolus", model.boluses.lastOrNull()?.let { NowModel.thousandths(it.milliunits) }, "U", model.lastBolusAgo)

/**
 * The slot while nothing is needed (docs/design/now.md): that, and why, in three columns. Each figure is one the
 * rest of Now shows: the chart's Lowest, the header's On board and the latest bolus. Without [why], while
 * "Pre-bolus ended" takes the room, only the line that says so stands.
 */
@Composable
internal fun QuietCard(model: NowModel, why: Boolean) {
    val reasons = listOf(
        Why.Known("Forecast low", (model.ahead as? Ahead.Lowest)?.let { mgdlText(it.mgdl) }, "mg/dL", model.lowestIn),
        Why.Known("Needed", "0", "U", model.onBoard?.let { "$it U on board" }),
        lastBolus(model),
    )
    ReasonsCard(HarmonicIcons.Tick, HarmonicColors.InRangeLine, "Nothing needed", reasons, why)
}

/**
 * The slot while the forecast has no answer (docs/design/now.md): the chart's word for that, what stops it, and the
 * latest reading and bolus, each with its age. It gives no forecast figure and nothing needed: neither is known.
 * [why] is as for [QuietCard].
 */
@Composable
internal fun NoAnswerCard(model: NowModel, none: NoAnswer, why: Boolean) = ReasonsCard(
    HarmonicIcons.Dash, HarmonicColors.Amber, none.word,
    listOf(
        Why.Stops(none.thing, none.stands, none.lasting),
        Why.Known("Reading", model.bloodSugarText, "mg/dL", model.ageText),
        lastBolus(model),
    ),
    why,
)

/** [title] after its [mark], over its [reasons] while [why]. A screen reader has them all either way. */
@Composable
private fun ReasonsCard(mark: ImageVector, tint: Color, title: String, reasons: List<Why>, why: Boolean) {
    val says = (listOf(title) + reasons.map { it.said }).joinToString(". ")
    Column(Modifier.fillMaxSize().semantics(mergeDescendants = true) { contentDescription = says }.padding(top = 14.dp)) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(mark, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            CardLabel(title)
        }
        if (why) Columns(Modifier.padding(top = 14.dp), gives = reasons.indexOfFirst { it is Why.Stops }) { reasons.forEachIndexed { i, it -> WhyColumn(it, divided = i > 0) } }
    }
}

@Composable
private fun WhyColumn(reason: Why, divided: Boolean) = Column(
    Modifier
        .drawBehind { if (divided) drawLine(HarmonicColors.Rule, Offset.Zero, Offset(0f, size.height), 1.dp.toPx()) }
        .padding(start = if (divided) 12.dp else 16.dp, end = 6.dp),
) {
    val small = HarmonicType.Label.copy(lineHeight = 15.sp)
    Text(reason.label, style = small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    // Its narrowest is its whole width, so the words over and under it give way first.
    val place = Modifier.padding(top = 2.dp, bottom = 5.dp)
    val whole = place.width(IntrinsicSize.Max)
    when (reason) {
        is Why.Known -> if (reason.figure != null) Amount(reason.figure, reason.unit, 22, 12, whole, gap = 22) else Amount("–", "", 22, 12, whole, HarmonicColors.Meta)
        // As high as a figure. Where the figures leave too little width, as with large text, two lines and then smaller.
        is Why.Stops -> Box(place.heightIn(min = with(LocalDensity.current) { 27.sp.toDp() }), contentAlignment = Alignment.CenterStart) {
            Text(
                reason.words, style = HarmonicType.Body.copy(fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, color = HarmonicColors.Amber),
                maxLines = 2, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 14.sp, stepSize = 0.5.sp),
            )
        }
    }
    // Empty where there is none, so the columns are of one height.
    Text(reason.detail.orEmpty(), style = small, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/**
 * Columns of one width with a divider between them. One whose words need more takes it from the others; where they
 * do not all fit, as with large text, one takes more only for its figure, and the one that [gives], if any, has what is left.
 */
@Composable
private fun Columns(modifier: Modifier, gives: Int, content: @Composable () -> Unit) = Layout(content, modifier) { columns, room ->
    val total = room.maxWidth
    val wanted = columns.map { it.maxIntrinsicWidth(Constraints.Infinity) }
    val least = if (wanted.sum() <= total) wanted else columns.mapIndexed { i, column -> if (i == gives) 0 else column.minIntrinsicWidth(Constraints.Infinity) }
    val widths = IntArray(columns.size)
    var left = total
    columns.indices.sortedByDescending { least[it] }.forEachIndexed { taken, i ->
        widths[i] = maxOf(least[i], left / (columns.size - taken)).coerceAtMost(left)
        left -= widths[i]
    }
    val placed = columns.mapIndexed { i, column -> column.measure(Constraints.fixedWidth(widths[i])) }
    layout(total, placed.maxOf { it.height }) {
        placed.foldIndexed(0) { i, x, column -> column.place(x, 0); x + widths[i] }
    }
}
