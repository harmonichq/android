package com.harmonichq.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.harmonichq.ui.theme.HarmonicType

/**
 * [content], on [ground], swiped left, or with [bothWays] right too, does [action], which stands on the [reveal] it slides over; a screen
 * reader offers it as an action.
 */
@Composable
internal fun SwipeAway(action: String, reveal: Color, ink: Color, ground: Color, icon: ImageVector? = null, bothWays: Boolean = false, enabled: Boolean = true, onSwiped: () -> Unit, content: @Composable () -> Unit) {
    // Not saved as the list does it: a row that comes back would be swiped still.
    val positional = SwipeToDismissBoxDefaults.positionalThreshold
    val density = LocalDensity.current
    // The state outlives a change to the row.
    val swiped by rememberUpdatedState(onSwiped)
    val state = remember {
        SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, density, { value ->
            (value != SwipeToDismissBoxValue.Settled).also { if (it) swiped() }
        }, positional)
    }
    SwipeToDismissBox(
        state,
        enableDismissFromStartToEnd = bothWays,
        gesturesEnabled = enabled,
        modifier = if (enabled) Modifier.semantics { customActions = listOf(CustomAccessibilityAction(action) { onSwiped(); true }) } else Modifier,
        backgroundContent = {
            Row(
                Modifier.fillMaxSize().background(reveal).padding(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, if (state.dismissDirection == SwipeToDismissBoxValue.StartToEnd) Alignment.Start else Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
                Text(action, style = HarmonicType.Secondary.copy(color = ink, fontWeight = FontWeight.SemiBold))
            }
        },
    ) { Box(Modifier.background(ground)) { content() } }
}
