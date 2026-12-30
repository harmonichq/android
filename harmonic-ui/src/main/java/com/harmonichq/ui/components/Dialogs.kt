package com.harmonichq.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType
import java.time.LocalTime

/**
 * Asks before an act that cannot be undone: [title], then Cancel and [confirm] as text buttons in
 * Primary, in a Rail dialog with 28 dp corners over a scrim. [confirm] calls [onConfirm]; Cancel and
 * Back call [onDismiss]. [words] stand under the title, a paragraph each.
 */
@Composable
fun ConfirmDialog(title: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, words: List<String> = emptyList()) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { DialogButton(confirm, onConfirm) },
        dismissButton = { DialogButton("Cancel", onDismiss) },
        title = { Text(title, style = HarmonicType.Title) },
        text = words.takeIf { it.isNotEmpty() }?.let {
            {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    it.forEach { Text(it, style = HarmonicType.Secondary.copy(color = HarmonicColors.InkBody)) }
                }
            }
        },
        shape = Corners,
        containerColor = HarmonicColors.Rail,
    )
}

/**
 * Asks for a time of day, [title]'s, from [time]: Android's own time picker in [ConfirmDialog]'s dress. OK calls
 * [onPick] and is dark for a time that is not [allowed]; Cancel and Back call [onDismiss].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(title: String, time: LocalTime, allowed: (LocalTime) -> Boolean, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    val state = rememberTimePickerState(time.hour, time.minute, is24Hour = false)
    val picked = LocalTime.of(state.hour, state.minute)
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { DialogButton("OK", { onPick(picked) }, enabled = allowed(picked)) },
        dismissButton = { DialogButton("Cancel", onDismiss) },
        title = { Text(title, style = HarmonicType.Title) },
        text = {
            // Not all of its colors can be given: the rest come from the theme.
            val theme = MaterialTheme.colorScheme.copy(surfaceContainerHighest = HarmonicColors.Surface, surfaceContainerLowest = HarmonicColors.Surface, onSurface = HarmonicColors.Ink, onSurfaceVariant = HarmonicColors.Meta)
            val digits = MaterialTheme.typography.displayLarge.copy(fontFamily = HarmonicType.Title.fontFamily, fontFeatureSettings = "tnum")
            MaterialTheme(colorScheme = theme, typography = MaterialTheme.typography.copy(displayLarge = digits)) {
                TimePicker(
                    state,
                    colors = TimePickerDefaults.colors(
                        clockDialColor = HarmonicColors.Surface,
                        clockDialSelectedContentColor = HarmonicColors.OnPrimary,
                        selectorColor = HarmonicColors.Primary,
                        periodSelectorBorderColor = HarmonicColors.Handle,
                        periodSelectorSelectedContainerColor = HarmonicColors.NavIndicator,
                        periodSelectorSelectedContentColor = HarmonicColors.Ink,
                        timeSelectorSelectedContainerColor = HarmonicColors.NavIndicator,
                        timeSelectorSelectedContentColor = HarmonicColors.Ink,
                    ),
                )
            }
        },
        shape = Corners,
        containerColor = HarmonicColors.Rail,
    )
}

private val Corners = RoundedCornerShape(28.dp)

@Composable
private fun DialogButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    TextButton(onClick = onClick, modifier = Modifier.height(48.dp), enabled = enabled) {
        Text(text, style = HarmonicType.Secondary.copy(color = if (enabled) HarmonicColors.Primary else HarmonicColors.Meta, fontWeight = FontWeight.SemiBold))
    }
}
