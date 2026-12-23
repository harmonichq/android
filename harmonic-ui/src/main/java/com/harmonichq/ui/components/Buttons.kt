package com.harmonichq.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType

/** How a button is filled. Its words always name the job. */
enum class ButtonKind(internal val container: Color, internal val content: Color) {
    /** The one most important action on a screen: Bolus, Next, Deliver. Blue. */
    Primary(HarmonicColors.Primary, HarmonicColors.OnPrimary),
    /** An action beside the primary one: Log carbs. */
    Secondary(HarmonicColors.Rail, HarmonicColors.Ink),
    /** Food: the Log button in Log carbs. Teal. */
    Meal(HarmonicColors.Meal, Color(0xFF071C1C)),
    /** An action that must not outshine the screen's primary one: Start on Tuning. Blue on dark blue. */
    Tinted(HarmonicColors.NavIndicator, HarmonicColors.Primary),
    /** Food beside the screen's primary action. Teal on dark teal. */
    MealTinted(HarmonicColors.MealTint, HarmonicColors.Meal),
    /** On Now's card, a suggestion's Deliver. Blue on a deeper blue. */
    Deliver(HarmonicColors.DeliverTint, HarmonicColors.Primary),
    /** On Now's card, Carbs needed's Log. Teal on a deeper teal. */
    Log(HarmonicColors.LogTint, HarmonicColors.Meal),
    /** Stopping something under way: a cancel tried again. Red. */
    Stop(HarmonicColors.GlucoseLow, HarmonicColors.OnLow),
    /** Cancel bolus on Now, where Bolus is the one filled button. Red on dark red. */
    StopTinted(HarmonicColors.GlucoseLow.copy(alpha = 0.15f), HarmonicColors.GlucoseLow),
}

/**
 * Harmonic's button: 56 dp tall, 16 dp corners, Inter 17 semibold, an optional
 * 22 dp icon before the words. A [small] one, beside the line it acts on, is a 48 dp pill as wide
 * as its words. A disabled button goes dark and cannot be tapped.
 */
@Composable
fun HarmonicButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Primary,
    icon: ImageVector? = null,
    iconTint: Color? = null,
    enabled: Boolean = true,
    small: Boolean = false,
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(if (small) 48.dp else 56.dp),
        enabled = enabled,
        shape = RoundedCornerShape(if (small) 24.dp else 16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = kind.container,
            contentColor = kind.content,
            disabledContainerColor = HarmonicColors.Rail,
            disabledContentColor = HarmonicColors.Meta,
        ),
        contentPadding = PaddingValues(horizontal = if (small) 20.dp else 8.dp),
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (enabled) iconTint ?: kind.content else HarmonicColors.Meta,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        // With large text two words take two lines rather than lose the second.
        Text(text, style = HarmonicType.Button, maxLines = if (small) 1 else 2)
    }
}
