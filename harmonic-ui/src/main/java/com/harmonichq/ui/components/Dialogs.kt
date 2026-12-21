package com.harmonichq.ui.components

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType

/**
 * Asks before an act that cannot be undone: [title], then Cancel and [confirm] as text buttons in
 * Primary, in a Rail dialog with 28 dp corners over a scrim. [confirm] calls [onConfirm]; Cancel and
 * Back call [onDismiss].
 */
@Composable
fun ConfirmDialog(title: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { DialogButton(confirm, onConfirm) },
        dismissButton = { DialogButton("Cancel", onDismiss) },
        title = { Text(title, style = HarmonicType.Title) },
        shape = RoundedCornerShape(28.dp),
        containerColor = HarmonicColors.Rail,
    )
}

@Composable
private fun DialogButton(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.height(48.dp)) {
        Text(text, style = HarmonicType.Secondary.copy(color = HarmonicColors.Primary, fontWeight = FontWeight.SemiBold))
    }
}
