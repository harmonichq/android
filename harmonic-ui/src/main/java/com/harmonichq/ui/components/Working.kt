package com.harmonichq.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType

/*
 * The mark Overview, Day and Insights show while the engine works out their answers
 * (`mockups/now/w1-working.png`, locked 2026-12-17): [Working] in place of a page, or
 * of a day swiped to, with no answers yet; [WorkingMark] in place of one chart with none; and
 * [UpdatingMark] in the title bar over older ones.
 */

/**
 * A page's content while its first answers are worked out: the ring and "Processing data", the
 * same on every page, with no sentence under them. [above] is what the page draws over it under
 * the title bar, such as Overview's window switch, so the ring sits at the same height on every page. [words] are Backup's, "Restoring".
 */
@Composable
fun Working(modifier: Modifier = Modifier, above: Dp = 0.dp, words: String = PROCESSING) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column {
            WorkingMark(words = words)
            // The block sits a little above the middle, as drawn.
            Spacer(Modifier.height(80.dp + above))
        }
    }
}

private const val PROCESSING = "Processing data"

/** The ring over "Processing data", alone: in the place of one chart still being worked out. */
@Composable
fun WorkingMark(modifier: Modifier = Modifier, words: String = PROCESSING) {
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Ring(32.dp, ringWidth = 3.33.dp)
        Text(words, style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold))
    }
}

/** A small turning ring and "Updating", beside Settings while newer answers are worked out. */
@Composable
fun UpdatingMark(modifier: Modifier = Modifier) {
    Row(modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Ring(14.dp, ringWidth = 1.75.dp)
        Text("Updating", style = HarmonicType.Label.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium))
    }
}

/** A quarter arc turning once a second over its track; it starts from twelve o'clock. */
@Composable
private fun Ring(size: Dp, ringWidth: Dp) {
    val turn by rememberInfiniteTransition(label = "working").animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1_000, easing = LinearEasing), RepeatMode.Restart),
        label = "turn",
    )
    Canvas(Modifier.size(size)) {
        val w = ringWidth.toPx()
        val inset = size.toPx() * 3 / 24
        val arc = Stroke(width = w, cap = StrokeCap.Round)
        val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
        val box = androidx.compose.ui.geometry.Size(this.size.width - 2 * inset, this.size.height - 2 * inset)
        drawArc(HarmonicColors.Surface, 0f, 360f, useCenter = false, topLeft = topLeft, size = box, style = arc)
        rotate(turn) { drawArc(HarmonicColors.Primary, -90f, 90f, useCenter = false, topLeft = topLeft, size = box, style = arc) }
    }
}
