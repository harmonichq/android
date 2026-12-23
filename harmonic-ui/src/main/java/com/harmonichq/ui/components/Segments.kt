package com.harmonichq.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
