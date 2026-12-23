package com.harmonichq.ui.now

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType

/** One column of the quiet card. With no [figure] it is not known: a dash stands for it, with no [detail]. */
private class Why(val label: String, val figure: String?, val unit: String, val detail: String?) {
    val said get() = if (figure == null) "$label not known" else listOfNotNull("$label $figure $unit", detail).joinToString(", ")
}

/**
 * The slot while nothing is needed (docs/design/now.md): that, and why, in three columns. Each figure is one the
 * rest of Now shows: the chart's Lowest, the header's On board and the track's latest bolus. Without [why], while
 * "Pre-bolus ended" takes the room, only the line that says so stands.
 */
@Composable
internal fun QuietCard(model: NowModel, why: Boolean) {
    val last = model.boluses.lastOrNull()
    val reasons = listOf(
        Why("Forecast low", (model.ahead as? Ahead.Lowest)?.let { mgdlText(it.mgdl) }, "mg/dL", model.lowestIn),
        Why("Needed", model.onBoard?.let { "0" }, "U", "${model.onBoard} U on board"),
        Why("Last bolus", last?.let { NowModel.thousandths(it.milliunits) }, "U", model.lastBolusAgo),
    )
    val says = (listOf("Nothing needed") + reasons.map { it.said }).joinToString(". ")
    Column(Modifier.fillMaxSize().semantics(mergeDescendants = true) { contentDescription = says }.padding(top = 14.dp)) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(HarmonicIcons.Tick, contentDescription = null, tint = HarmonicColors.InRangeLine, modifier = Modifier.size(16.dp))
            CardLabel("Nothing needed")
        }
        if (why) Columns(Modifier.padding(top = 14.dp)) { reasons.forEachIndexed { i, it -> WhyColumn(it, divided = i > 0) } }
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
    val whole = Modifier.padding(top = 2.dp, bottom = 5.dp).width(IntrinsicSize.Max)
    if (reason.figure != null) Amount(reason.figure, reason.unit, 22, 12, whole, gap = 22) else Amount("–", "", 22, 12, whole, HarmonicColors.Meta)
    // Empty where there is none, so the columns are of one height.
    Text(reason.detail?.takeIf { reason.figure != null }.orEmpty(), style = small, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/**
 * Columns of one width with a divider between them. One whose words need more takes it from the others; where they
 * do not all fit, as with large text, one takes more only for its figure.
 */
@Composable
private fun Columns(modifier: Modifier, content: @Composable () -> Unit) = Layout(content, modifier) { columns, room ->
    val total = room.maxWidth
    val wanted = columns.map { it.maxIntrinsicWidth(Constraints.Infinity) }
    val least = if (wanted.sum() <= total) wanted else columns.map { it.minIntrinsicWidth(Constraints.Infinity) }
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
