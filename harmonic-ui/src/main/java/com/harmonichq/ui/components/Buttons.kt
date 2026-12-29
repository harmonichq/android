package com.harmonichq.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    /** An action that must not outshine the screen's primary one: Start on a setting's page. Blue on dark blue. */
    Tinted(HarmonicColors.NavIndicator, HarmonicColors.Primary),
    /** On Now's card, a suggestion's Deliver. Blue on a deeper blue. */
    Deliver(HarmonicColors.DeliverTint, HarmonicColors.Primary),
    /** On Now's card, Carbs needed's Log and a round's Done. Teal on a deeper teal. */
    Log(HarmonicColors.LogTint, HarmonicColors.Meal),
    /** Stopping something under way: a cancel tried again. Red. */
    Stop(HarmonicColors.GlucoseLow, HarmonicColors.OnLow),
    /** Cancel bolus on Now, where Bolus is the one filled button. Red on dark red. */
    StopTinted(HarmonicColors.GlucoseLow.copy(alpha = 0.15f), HarmonicColors.GlucoseLow),
}

/**
 * Harmonic's button: 56 dp tall, 16 dp corners, Inter 17 semibold, an optional
 * 22 dp icon before the words. A [small] one has its words at 16 and its icon at 20 dp, for three in a row. A [note] is a small second line for what the job also does. A disabled button goes dark and cannot be tapped.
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
    note: String? = null,
    small: Boolean = false,
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(56.dp),
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = kind.container,
            contentColor = kind.content,
            disabledContainerColor = HarmonicColors.Rail,
            disabledContentColor = HarmonicColors.Meta,
        ),
        contentPadding = PaddingValues(horizontal = if (small) 4.dp else 8.dp),
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (enabled) iconTint ?: kind.content else HarmonicColors.Meta,
                modifier = Modifier.size(if (small) 20.dp else 22.dp),
            )
            Spacer(Modifier.width(if (small) 6.dp else 8.dp))
        }
        // With large text two words take two lines rather than lose the second.
        if (small) Text(text, style = HarmonicType.Button.copy(fontSize = 16.sp), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 16.sp))
        else if (note == null) Text(text, style = HarmonicType.Button, maxLines = 2)
        else Column {
            Text(text, style = HarmonicType.Button, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = HarmonicType.Button.fontSize))
            Text(note, style = HarmonicType.Label.copy(color = Color.Unspecified, lineHeight = 14.sp), maxLines = 1)
        }
    }
}

/**
 * A button beside the line it acts on: a pill as wide as its words, drawn 36 dp tall, or 40 dp when it is the
 * screen's filled one, and touched over 48 dp. A disabled one goes dark and cannot be tapped.
 */
@Composable
fun PillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, kind: ButtonKind = ButtonKind.Tinted, enabled: Boolean = true) {
    val touches = remember { MutableInteractionSource() }
    val filled = kind == ButtonKind.Primary
    val shape = RoundedCornerShape(50)
    Box(
        modifier.heightIn(min = 48.dp).clickable(touches, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.heightIn(min = if (filled) 40.dp else 36.dp).clip(shape).background(if (enabled) kind.container else HarmonicColors.Rail)
                .indication(touches, ripple()).padding(horizontal = if (filled) 20.dp else 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, style = HarmonicType.Button.copy(fontSize = 15.sp, color = if (enabled) kind.content else HarmonicColors.Meta), maxLines = 1)
        }
    }
}
