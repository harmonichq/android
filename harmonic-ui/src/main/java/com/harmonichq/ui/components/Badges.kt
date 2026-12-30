package com.harmonichq.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType

/** What a tab's badge says. */
sealed interface Badge {
    /** Things waiting for him on that tab, such as unanswered Lows and Rises on Glucose. Grey. */
    data class Count(val count: Int) : Badge
    /** Something needs him: a pump alert, or a pump that is not connected. A red "!", on the gear. */
    data object Alert : Badge
}

/** A 17 dp badge, drawn over a tab's icon or the gear. */
@Composable
fun BadgeDot(badge: Badge, modifier: Modifier = Modifier, on: Boolean = false) {
    val alert = badge == Badge.Alert
    val text = if (badge is Badge.Count) badge.count.toString() else "!"
    val fill = if (alert) HarmonicColors.GlucoseLow else if (on) HarmonicColors.Primary else HarmonicColors.Rule
    val ink = if (alert) HarmonicColors.OnLow else if (on) HarmonicColors.OnPrimary else HarmonicColors.Ink
    val weight = if (alert) FontWeight.Bold else FontWeight.SemiBold
    Box(
        modifier
            .height(17.dp)
            .defaultMinSize(minWidth = 17.dp)
            .background(fill, RoundedCornerShape(9.dp))
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = HarmonicType.Label.copy(color = ink, fontWeight = weight, fontSize = 12.sp, lineHeight = 17.sp),
            textAlign = TextAlign.Center,
        )
    }
}
