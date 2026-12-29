package com.harmonichq.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The title's row: 32 dp, or with large text as tall as the title, whose bottom was cut (#292). */
@Composable
private fun titleHeight() = with(LocalDensity.current) { max(32.dp, HarmonicType.PanelTitle.fontSize.toDp() * 1.25f) }

/** Starts [x] from where it stands and still ends there. */
private fun Modifier.from(x: Dp) = layout { measurable, constraints ->
    val wide = constraints.maxWidth - x.roundToPx()
    val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
    layout(constraints.maxWidth, placeable.height) { placeable.place(x.roundToPx(), 0) }
}

/**
 * The panel that slides up over a screen, as Bolus and Log carbs use it.
 *
 * A tap on the dimmed screen behind it is [onScrim], nothing unless given. Swiping it down or Back closes it,
 * and so does the "Close" accessibility action, so closing never needs a gesture alone.
 * Put it last in a [Box] that fills the screen. [title] names the job, and [note] beside it what the job also does; a result has neither. [spokenTitle] is one a
 * screen reader says and the panel does not show.
 * With [onBack], a Back arrow before the title returns to the step before. The panel rises
 * above the keyboard. [heading] stands in the title's place, for one that can be changed. A [tall] panel
 * reaches up to the screen's title, whatever it holds.
 */
@Composable
fun BoxScope.HarmonicPanel(
    visible: Boolean,
    title: String?,
    onClose: () -> Unit,
    onBack: (() -> Unit)? = null,
    onScrim: () -> Unit = {},
    spokenTitle: String? = null,
    warning: String? = null,
    note: String? = null,
    heading: (@Composable RowScope.() -> Unit)? = null,
    tall: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(enabled = visible, onBack = onClose)
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(HarmonicColors.Scrim)
                // Swallows taps, so the screen behind cannot be used.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onScrim),
        )
    }
    AnimatedVisibility(
        visible,
        modifier = Modifier.align(Alignment.BottomCenter),
        enter = slideInVertically { it },
        exit = slideOutVertically { it },
    ) {
        val drag = remember { Animatable(0f) }
        val scope = rememberCoroutineScope()
        val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        Column(
            Modifier
                .then(if (tall) Modifier.statusBarsPadding().padding(top = 44.dp).fillMaxHeight() else Modifier)
                .fillMaxWidth()
                .offset { IntOffset(0, drag.value.roundToInt()) }
                .shadow(30.dp, shape)
                .background(HarmonicColors.Surface, shape)
                .draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta -> scope.launch { drag.snapTo((drag.value + delta).coerceAtLeast(0f)) } },
                    onDragStopped = { velocity ->
                        if (drag.value > 120f || velocity > 1500f) onClose() else drag.animateTo(0f)
                    },
                )
                .semantics {
                    customActions = listOf(CustomAccessibilityAction("Close") { onClose(); true })
                    if (spokenTitle != null) paneTitle = spokenTitle
                }
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
        ) {
            Box(
                Modifier
                    .padding(top = 12.dp, bottom = 10.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .background(HarmonicColors.Handle, RoundedCornerShape(2.dp))
                    .align(Alignment.CenterHorizontally),
            )
            Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 18.dp).then(if (tall) Modifier.weight(1f) else Modifier)) {
                if (title != null || heading != null) {
                    Row(Modifier.height(titleHeight()), verticalAlignment = Alignment.CenterVertically) {
                        if (onBack != null) {
                            IconButton(onClick = onBack, modifier = Modifier.offset(x = (-14).dp).size(48.dp)) {
                                Icon(HarmonicIcons.Back, contentDescription = "Back", tint = HarmonicColors.Ink, modifier = Modifier.size(22.dp))
                            }
                        }
                        val from = Modifier.offset(x = if (onBack != null) (-20).dp else 0.dp)
                        if (heading != null) Row(Modifier.weight(1f).fillMaxHeight().from(if (onBack != null) (-20).dp else 0.dp), verticalAlignment = Alignment.CenterVertically, content = heading)
                        else if (title != null) Text(title, style = HarmonicType.PanelTitle, modifier = from, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (note != null) Text(note, style = HarmonicType.Secondary, modifier = from.padding(start = 10.dp))
                        if (warning != null) Text(
                            warning, style = HarmonicType.Secondary.copy(fontWeight = FontWeight.Medium, color = HarmonicColors.Amber, textAlign = TextAlign.End),
                            modifier = Modifier.weight(1f), maxLines = 1,
                        )
                    }
                }
                content()
            }
        }
    }
}
