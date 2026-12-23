package com.harmonichq.ui.overview

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.components.TabSwitch
import com.harmonichq.ui.components.TopBar
import com.harmonichq.ui.components.Working
import com.harmonichq.ui.components.WorkingMark
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType

/**
 * Overview: the 14, 30 and 90 day numbers. Nothing to act on.
 *
 * In range leads with its bar, Below 70 and Above 180 under it, each over the two ranges that add
 * up to it; then Mean, GMI and CV; the glucose profile; Basal estimate; Climb by meal size; Insulin
 * summary; Bolus review. Every number is the engine's, printed as it serves it.
 *
 * Before the engine's first answer the window switch sits over [Working] while the engine works
 * ([OverviewLink.updating]), and over three empty cards otherwise; over older answers the title bar
 * shows [UpdatingMark]. A figure the
 * engine does not serve prints "–", with no ▲ or ▼; a card with nothing in it says "No data"
 * under its title, and Basal estimate shows [WorkingMark] in its
 * chart's place until its first answer. The first three are the website's, carried over.
 *
 * Switching windows shows that window's last answer at once; [OverviewLink.refresh] runs when the
 * page opens and each time the app returns to it, and each window's numbers change only when its
 * new answer lands.
 */
@Composable
fun OverviewPage(overview: OverviewLink, onSettings: () -> Unit, scroll: ScrollState = rememberScrollState()) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(overview, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { overview.refresh() }
    }
    var window by rememberSaveable { mutableStateOf(Window.Days14) }
    val answer = overview.answer(window)
    val working = answer == null && overview.updating
    Column(Modifier.fillMaxSize()) {
        TopBar("Overview", onSettings, updating = answer != null && overview.updating)
        Column(
            Modifier
                .fillMaxSize()
                .then(if (working) Modifier else Modifier.verticalScroll(scroll))
                .padding(start = 20.dp, end = 20.dp, bottom = if (working) 0.dp else 20.dp),
        ) {
            TabSwitch(Window.entries.map { "${it.days} days" }, window.ordinal) { window = Window.entries[it] }
            if (answer != null) {
                val m = OverviewNumbers(answer)
                Spacer(Modifier.height(8.dp))
                InRangeCard(m)
                Spacer(Modifier.height(12.dp))
                MetricsCard(m)
                Spacer(Modifier.height(12.dp))
                ProfileCard(answer.timeOfDay)
                Spacer(Modifier.height(12.dp))
                BasalCard(answer.basal)
                Spacer(Modifier.height(12.dp))
                MealSizeCard(answer.mealSize)
                Spacer(Modifier.height(12.dp))
                InsulinSummaryCard(answer.insulin)
                Spacer(Modifier.height(12.dp))
                BolusReviewCard(answer.insulin)
            } else if (working) {
                Working(above = 48.dp)
            } else {
                // Before the first answer: the shapes of the first three cards, nothing in them.
                listOf(233.dp, 87.dp, 230.dp).forEachIndexed { i, h ->
                    Spacer(Modifier.height(if (i == 0) 8.dp else 12.dp))
                    HarmonicCard { Spacer(Modifier.height(h)) }
                }
            }
        }
    }
}

// --- In range ------------------------------------------------------------------------------

@Composable
private fun InRangeCard(m: OverviewNumbers) {
    HarmonicCard {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("In range", style = text(15), modifier = Modifier.weight(1f).alignByBaseline())
                m.span?.let { Text(it, style = text(13), modifier = Modifier.alignByBaseline()) }
            }
            Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    withUnit(m.inRange.value, " %", 20.sp),
                    style = text(44, HarmonicColors.Ink, FontWeight.SemiBold).copy(letterSpacing = (-0.02).em, lineHeight = 50.sp),
                    modifier = Modifier.alignByBaseline(),
                )
                m.inRange.change?.let { Change(it, Modifier.alignByBaseline()) }
            }
            if (m.hasReadings) RangeBar(m.bands, Modifier.padding(top = 10.dp, bottom = 12.dp)) else NoData(Modifier.padding(top = 6.dp, bottom = 12.dp))
            Row(Modifier.height(IntrinsicSize.Min)) {
                Side("Below 70", m.below70, m.bands.low, m.bands.veryLow, Modifier.weight(1f).padding(end = 14.dp))
                Box(Modifier.width(1.dp).fillMaxHeight().background(HarmonicColors.Rule))
                Side("Above 180", m.above180, m.bands.high, m.bands.veryHigh, Modifier.weight(1f).padding(start = 14.dp))
            }
        }
    }
}

/** The five ranges side by side, each as wide as its share and never under 4 dp. */
@Composable
private fun RangeBar(b: Bands, modifier: Modifier) {
    val parts = listOf(b.veryLow, b.low, b.inRange, b.high, b.veryHigh)
    BoxWithConstraints(modifier.fillMaxWidth().height(12.dp)) {
        val widths = shares(parts.map { it.percent ?: 0.0 }, maxWidth - 2.dp * (parts.size - 1), 4.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            parts.forEachIndexed { i, p ->
                Box(Modifier.width(widths[i]).fillMaxHeight().background(p.color, RoundedCornerShape(3.dp)))
            }
        }
    }
}

/** Splits [total] by [values], giving each at least [min] and the rest in proportion, as the pictures' bar does. */
private fun shares(values: List<Double>, total: Dp, min: Dp): List<Dp> {
    val small = BooleanArray(values.size)
    while (true) {
        val fixed = min * small.count { it }
        val rest = values.filterIndexed { i, _ -> !small[i] }.sum()
        val widths = values.mapIndexed { i, v -> if (small[i] || rest <= 0) min else (total - fixed) * (v / rest).toFloat() }
        val under = widths.indices.firstOrNull { !small[it] && widths[it] < min } ?: return widths
        small[under] = true
    }
}

@Composable
private fun Side(name: String, figure: Figure, upper: Band, lower: Band, modifier: Modifier) {
    Column(modifier) {
        Text(name, style = text(13))
        Row(Modifier.padding(top = 2.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(withUnit(figure.value, " %", 13.sp), style = text(22, HarmonicColors.Ink, FontWeight.SemiBold), modifier = Modifier.alignByBaseline())
            figure.change?.let { Change(it, Modifier.alignByBaseline()) }
        }
        BandRow(upper)
        BandRow(lower)
    }
}

@Composable
private fun BandRow(band: Band) {
    Row(Modifier.height(24.dp), verticalAlignment = Alignment.CenterVertically) {
        Swatch(band.color)
        Spacer(Modifier.width(6.dp))
        Text(band.name, style = text(13), modifier = Modifier.weight(1f))
        Text(withUnit(band.printed, " %", 13.sp, FontWeight.Normal), style = text(13, HarmonicColors.Ink, FontWeight.Medium))
    }
}

@Composable
private fun Swatch(color: Color) = Box(Modifier.size(8.dp).background(color, RoundedCornerShape(2.dp)))

// --- Mean, GMI and CV -----------------------------------------------------------------------------

@Composable
private fun MetricsCard(m: OverviewNumbers) {
    HarmonicCard {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Metric("Mean", m.mean, "")
            Metric("GMI", m.gmi, " %")
            Metric("CV", m.cv, " %")
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Metric(name: String, figure: Figure, unit: String) {
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(name, style = text(12))
        Text(withUnit(figure.value, unit, 13.sp), style = text(20, HarmonicColors.Ink, FontWeight.SemiBold), modifier = Modifier.padding(top = 3.dp, bottom = 2.dp))
        figure.change?.let { Change(it) }
    }
}

/** ▲ or ▼ and the amount, green the good way and red the bad way; no triangle when it prints as no change. */
@Composable
private fun Change(change: Change, modifier: Modifier = Modifier) {
    val color = when (change.good) {
        true -> Good
        false -> Bad
        null -> HarmonicColors.Meta
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        change.up?.let {
            Triangle(it, color, Modifier.size(9.dp, 8.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(change.amount, style = text(13, color, FontWeight.Medium))
    }
}

// --- Glucose profile ------------------------------------------------------------------------

@Composable
private fun ProfileCard(t: TimeOfDay) {
    HarmonicCard {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text("Glucose profile", style = text(17, HarmonicColors.Ink, FontWeight.Medium), modifier = Modifier.padding(bottom = 8.dp))
            if (t.pooled?.bins.orEmpty().any { it.supported }) GlucoseProfileChart(t, Modifier.fillMaxWidth().height(170.dp)) else NoData()
        }
    }
}

// --- Lower cards ------------------------------------------------------------------------------

/** A lower card: the title, an optional unit on its right, then [content]. */
@Composable
private fun LowerCard(title: String, sub: String = "", unit: String? = null, content: @Composable () -> Unit) {
    HarmonicCard {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 14.dp)) {
            Row {
                Text(
                    buildAnnotatedString {
                        append(title)
                        withStyle(SpanStyle(fontWeight = FontWeight.Normal, color = HarmonicColors.Meta)) { append(sub) }
                    },
                    style = text(17, HarmonicColors.Ink, FontWeight.SemiBold).copy(lineHeight = 24.sp),
                    modifier = Modifier.weight(1f).alignByBaseline(),
                )
                unit?.let { Text(it, style = text(12), modifier = Modifier.alignByBaseline()) }
            }
            content()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Key(vararg entries: Pair<String, KeySwatch>) {
    FlowRow(
        Modifier.padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        entries.forEach { (name, swatch) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                KeySwatchIcon(swatch)
                Text(name, style = text(12))
            }
        }
    }
}

@Composable
private fun BasalCard(slots: List<BasalSlot>?) {
    LowerCard("Basal", " estimate", unit = "U/h") {
        if (slots?.none { it.estimate != null } == true) return@LowerCard NoData()
        val chart = Modifier.padding(top = 4.dp).fillMaxWidth().height(146.dp)
        if (slots != null) BasalChart(slots, chart) else Box(chart, contentAlignment = Alignment.Center) { WorkingMark() }
        Key("Current" to KeySwatch.Current, "Estimate" to KeySwatch.Estimate, "Range" to KeySwatch.Range, "Suggested" to KeySwatch.Suggested)
    }
}

/**
 * Climb by meal size (website ADR 602): each size is its bounds over its meal count, then Climb and
 * At 3 h as two dot-and-whisker lines on one shared axis, then their signed medians in one column.
 * Where At 3 h was read from fewer than the size's meals, "n of N meals" follows beneath it.
 */
@Composable
private fun MealSizeCard(meals: MealSize) {
    LowerCard("Climb by meal size", unit = "mg/dL") {
        if (meals.sizes.all { it.count == 0 }) return@LowerCard NoData()
        val axis = remember(meals) { MealAxis.of(meals) }
        meals.sizes.forEach { row ->
            Row(Modifier.padding(top = 8.dp)) {
                Column(Modifier.width(MealLabelWidth)) {
                    Text(sizeName(row), style = text(16, HarmonicColors.Ink).copy(lineHeight = 19.sp))
                    Text(meals(row.count), style = text(12).copy(lineHeight = 14.sp))
                }
                MealSizePlot(row, axis, Modifier.weight(1f).height(MealLineHeight * 2))
                Column(Modifier.width(MealValueWidth), horizontalAlignment = Alignment.End) {
                    MealValue(signed(row.climb.median), FontWeight.SemiBold)
                    MealValue(signed(row.at3h.median), FontWeight.Normal)
                }
            }
            if (row.at3hCount < row.count) {
                Text(
                    "${row.at3hCount} of ${meals(row.count)}", style = text(12).copy(lineHeight = 14.sp),
                    textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Row(Modifier.padding(top = 4.dp)) {
            Spacer(Modifier.width(MealLabelWidth))
            MealSizeAxis(axis, Modifier.weight(1f).height(16.dp))
            Spacer(Modifier.width(MealValueWidth))
        }
        Key("Climb" to KeySwatch.Climb, "At ${meals.horizonHours} h" to KeySwatch.At3h, "25–75%" to KeySwatch.Whisker)
    }
}

private val MealLabelWidth = 72.dp
private val MealValueWidth = 52.dp
/** One of a size's two lines: the plot's and its value's height. */
private val MealLineHeight = 22.dp

@Composable
private fun MealValue(value: String, weight: FontWeight) =
    Box(Modifier.height(MealLineHeight), contentAlignment = Alignment.CenterEnd) {
        Text(value, style = text(16, HarmonicColors.Ink, weight))
    }

@Composable
private fun InsulinSummaryCard(i: Insulin) {
    LowerCard("Insulin summary") {
        if (i.deliveryDays == 0) return@LowerCard NoData()
        Headline("Average daily insulin", units(i.dailyDose), "U")
        Line("Basal", i.basal.share, units(i.basal.units), "U")
        Line("Bolus", i.bolus.share, units(i.bolus.units), "U")
        Rule()
        Headline("Average daily boluses", count(i.boluses.count))
        Line("Manual", i.boluses.manual.share, count(i.boluses.manual.count))
        Line("Control-IQ", i.boluses.controlIq.share, count(i.boluses.controlIq.count))
        Rule()
        Headline("Average daily carbs", whole(i.carbsGrams), "g")
    }
}

@Composable
private fun BolusReviewCard(i: Insulin) {
    LowerCard("Bolus review", " daily average") {
        if (i.deliveryDays == 0) return@LowerCard NoData()
        Subhead("Type")
        Line("Food", i.byType.food.share, units(i.byType.food.units), "U")
        Line("Correction", i.byType.correction.share, units(i.byType.correction.units), "U")
        Line("Override", i.byType.override.share, units(i.byType.override.units), "U")
        Line("Control-IQ", i.byType.controlIq.share, units(i.byType.controlIq.units), "U")
        Rule()
        Subhead("Delivery method")
        Line("Standard", i.byMethod.standard.share, units(i.byMethod.standard.units), "U")
        Line("Extended", i.byMethod.extended.share, units(i.byMethod.extended.units), "U")
        Line("Quick", i.byMethod.quick.share, units(i.byMethod.quick.units), "U")
        Line("Control-IQ", i.byMethod.controlIq.share, units(i.byMethod.controlIq.units), "U")
    }
}

@Composable
private fun Headline(name: String, value: String, unit: String = "") {
    Row(Modifier.height(36.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = text(15, HarmonicColors.Ink, FontWeight.SemiBold), modifier = Modifier.weight(1f).alignByBaseline())
        Text(withUnit(value, if (unit.isEmpty()) "" else " $unit", 13.sp), style = text(22, HarmonicColors.Ink, FontWeight.SemiBold), modifier = Modifier.alignByBaseline())
    }
}

@Composable
private fun Subhead(name: String) = Box(Modifier.height(26.dp), contentAlignment = Alignment.CenterStart) {
    Text(name, style = text(15, HarmonicColors.Ink, FontWeight.SemiBold))
}

@Composable
private fun Line(name: String, share: Double?, value: String, unit: String = "") {
    Row(Modifier.height(25.5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = text(15, HarmonicColors.InkBody), modifier = Modifier.weight(1f).alignByBaseline())
        Text(percent(share), style = text(15), textAlign = TextAlign.End, modifier = Modifier.width(48.dp).alignByBaseline())
        Text(
            withUnit(value, if (unit.isEmpty()) "" else " $unit", 12.sp),
            style = text(15, HarmonicColors.Ink),
            textAlign = TextAlign.End,
            modifier = Modifier.width(74.dp).alignByBaseline(),
        )
    }
}

/** A card with nothing in it, in the place of its chart or table. */
@Composable
private fun NoData(modifier: Modifier = Modifier.padding(top = 8.dp)) = Text("No data", style = text(15), modifier = modifier)

@Composable
private fun Rule() = HorizontalDivider(Modifier.padding(vertical = 7.dp), thickness = 1.dp, color = HarmonicColors.Rule)

// --- Type ------------------------------------------------------------------------------------

private fun text(size: Int, color: Color = HarmonicColors.Meta, weight: FontWeight = FontWeight.Normal) =
    HarmonicType.Body.copy(fontSize = size.sp, color = color, fontWeight = weight)

/** [value] followed by [unit], the unit smaller and in the label colour; a missing figure's "–" stands alone. */
private fun withUnit(value: String, unit: String, size: TextUnit, weight: FontWeight = FontWeight.Normal): AnnotatedString =
    buildAnnotatedString {
        append(value)
        if (value != NONE) withStyle(SpanStyle(fontSize = size, fontWeight = weight, color = HarmonicColors.Meta, letterSpacing = 0.sp)) { append(unit) }
    }

/** A change for the better and for the worse, as the website colours them. */
internal val Good = Color(0xFF7FB78A)
internal val Bad = Color(0xFFE07A70)
