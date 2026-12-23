package com.harmonichq.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType

/** A few choices side by side at a row's end, with the [chosen] one raised; none while it is null. */
@Composable
fun Segments(words: List<String>, chosen: Int?, onChoose: (Int) -> Unit) {
    Row(Modifier.background(HarmonicColors.Rail, RoundedCornerShape(12.dp)).padding(3.dp).selectableGroup()) {
        words.forEachIndexed { i, word ->
            val on = i == chosen
            Box(
                Modifier.clip(RoundedCornerShape(9.dp)).background(if (on) HarmonicColors.Rule else Color.Transparent)
                    .selectable(selected = on, onClick = { onChoose(i) }, role = Role.RadioButton)
                    .heightIn(min = 42.dp).widthIn(min = 58.dp).padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(word, style = HarmonicType.Secondary.copy(fontWeight = FontWeight.Medium, color = if (on) HarmonicColors.Ink else HarmonicColors.Meta))
            }
        }
    }
}

/**
 * A page's own tabs across its top, such as Overview's 14, 30 and 90 days, changed by a tap. A tab can carry how
 * many things wait on it, by its place in [waiting]: grey, and blue on the [chosen] one. Drawn 40 dp tall as the pictures draw it, and taller for large text;
 * each tab takes touches over 48 dp, the 4 dp above and below it falling in the space the pictures leave there.
 */
@Composable
fun TabSwitch(words: List<String>, chosen: Int, waiting: Map<Int, Badge.Count> = emptyMap(), onChoose: (Int) -> Unit) {
    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.matchParentSize().padding(vertical = 4.dp).background(HarmonicColors.Surface, RoundedCornerShape(12.dp)))
        Row(Modifier.padding(horizontal = 3.dp).selectableGroup()) {
            words.forEachIndexed { i, word ->
                val on = i == chosen
                val badge = waiting[i]
                Row(
                    Modifier.weight(1f).selectable(selected = on, onClick = { onChoose(i) }, role = Role.Tab)
                        .then(if (badge != null) Modifier.semantics { contentDescription = describe(word, badge) } else Modifier)
                        .padding(vertical = 7.dp).background(if (on) HarmonicColors.Rule else Color.Transparent, RoundedCornerShape(9.dp)).heightIn(min = 34.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        word, maxLines = 1,
                        style = HarmonicType.Body.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (on) HarmonicColors.Ink else HarmonicColors.Meta),
                    )
                    // The dot keeps its size, so its count keeps it too: large text would be cut.
                    if (badge != null) CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density)) { BadgeDot(badge, on = on) }
                }
            }
        }
    }
}
