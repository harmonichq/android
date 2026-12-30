package com.harmonichq.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicIcons
import com.harmonichq.ui.theme.HarmonicType

/** The tabs, in the bottom bar's order, by their first names; he sees [title] (#431). Now is the start destination. */
enum class Tab(val title: String, val icon: ImageVector) {
    Now("Home", HarmonicIcons.Home),
    Day("Glucose", HarmonicIcons.Glucose),
    /** Only on the bar once SparkyFitness is connected. */
    Food("Food", HarmonicIcons.Meal),
    Insights("Insights", HarmonicIcons.Insights),
    Overview("Trends", HarmonicIcons.Trends),
}

private fun tabs(food: Boolean) = if (food) Tab.entries else Tab.entries - Tab.Food

/**
 * A tab's top bar: its title on the left and the gear that opens Settings on the right, with
 * [UpdatingMark] beside the gear while [updating].
 */
@Composable
fun TopBar(title: String, onSettings: () -> Unit, updating: Boolean = false) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(56.dp)
            .padding(start = 20.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = HarmonicType.Title, modifier = Modifier.weight(1f))
        if (updating) UpdatingMark()
        Gear(onSettings)
    }
}

/** What the gear carries on every tab: [Badge.Alert] while the pump needs him, whose page is in Settings (#431). */
val LocalGearBadge = compositionLocalOf<Badge?> { null }

/** The gear that opens Settings, with [LocalGearBadge]. */
@Composable
internal fun Gear(onSettings: () -> Unit) {
    val badge = LocalGearBadge.current
    IconButton(onClick = onSettings, modifier = Modifier.size(48.dp)) {
        Box {
            Icon(HarmonicIcons.Settings, contentDescription = describe("Settings", badge), tint = HarmonicColors.Meta)
            if (badge != null) BadgeDot(badge, Modifier.align(Alignment.TopStart).offset(x = 13.dp, y = (-8).dp))
        }
    }
}

/** The top bar of a page opened from a tab, such as Settings: Back, then its title (alone where there is no way back), with [UpdatingMark] at its end while [updating]. A long title stays on [oneLine], smaller where it has to be. */
@Composable
fun BackTopBar(title: String, onBack: (() -> Unit)?, updating: Boolean = false, detail: String? = null, oneLine: Boolean = false) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(56.dp)
            .padding(start = if (onBack != null) 4.dp else 20.dp, end = if (oneLine) 20.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
            Icon(HarmonicIcons.Back, contentDescription = "Back", tint = HarmonicColors.Ink)
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                title, style = HarmonicType.Title, modifier = Modifier.alignByBaseline(), maxLines = if (oneLine) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
                autoSize = if (oneLine) TextAutoSize.StepBased(minFontSize = 20.sp, maxFontSize = 22.sp, stepSize = 2.sp) else null,
            )
            if (detail != null) Text(detail, style = HarmonicType.Body.copy(color = HarmonicColors.Meta), modifier = Modifier.alignByBaseline(), maxLines = 1)
        }
        if (updating) UpdatingMark(Modifier.padding(end = 12.dp))
    }
}

/**
 * The bottom bar: equal tabs, the selected one's icon on a blue-grey pill. Food is there only with [food].
 * A tab can carry a [Badge]. The bar's colour runs down behind the system navigation bar.
 * Below the labels it keeps 20 dp, or the system navigation bar's height when that is more:
 * the 20 dp is room for the gesture handle, so it is never added on top of the buttons' bar.
 */
@Composable
fun BottomBar(selected: Tab, onSelect: (Tab) -> Unit, badges: Map<Tab, Badge> = emptyMap(), food: Boolean = false) {
    Column(Modifier.background(HarmonicColors.Surface)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(60.dp)
                .selectableGroup(),
        ) {
            tabs(food).forEach { tab ->
                val on = tab == selected
                val badge = badges[tab]
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .selectable(selected = on, onClick = { onSelect(tab) }, role = Role.Tab)
                        .semantics { contentDescription = describe(tab.title, badge) }
                        .padding(top = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        Modifier
                            .width(56.dp)
                            .height(30.dp)
                            .background(if (on) HarmonicColors.NavIndicator else HarmonicColors.Surface, RoundedCornerShape(15.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        TabIcon(tab, on, badge, badgeAt = DpOffset(31.dp, (-3).dp))
                    }
                    Text(tab.title, style = HarmonicType.Tab.copy(color = if (on) HarmonicColors.Ink else HarmonicColors.Meta))
                }
            }
        }
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars.union(WindowInsets(bottom = 20.dp))))
    }
}

/**
 * The bottom bar's wide-window form: Material's navigation rail down the left edge, with the
 * same tabs, icons, badges and colours. The shell uses it from 600 dp wide.
 */
@Composable
fun NavRail(selected: Tab, onSelect: (Tab) -> Unit, badges: Map<Tab, Badge> = emptyMap(), food: Boolean = false) {
    NavigationRail(containerColor = HarmonicColors.Surface, contentColor = HarmonicColors.Meta) {
        Spacer(Modifier.weight(1f))
        tabs(food).forEach { tab ->
            val on = tab == selected
            val badge = badges[tab]
            NavigationRailItem(
                selected = on,
                onClick = { onSelect(tab) },
                icon = { Box { TabIcon(tab, on, badge, badgeAt = DpOffset(15.dp, (-6).dp)) } },
                label = { Text(tab.title, style = HarmonicType.Tab.copy(color = Color.Unspecified)) },
                modifier = Modifier.semantics { contentDescription = describe(tab.title, badge) },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = HarmonicColors.Primary,
                    selectedTextColor = HarmonicColors.Ink,
                    indicatorColor = HarmonicColors.NavIndicator,
                    unselectedIconColor = HarmonicColors.Meta,
                    unselectedTextColor = HarmonicColors.Meta,
                ),
            )
        }
        Spacer(Modifier.weight(1f))
    }
}

/**
 * A tab's icon with its badge. The pictures put the badge's right edge 8 dp in from the 56 x 30 dp
 * pill's and 3 dp above it; [badgeAt] places it from the top left of whatever box holds the icon.
 */
@Composable
private fun BoxScope.TabIcon(tab: Tab, on: Boolean, badge: Badge?, badgeAt: DpOffset) {
    Icon(tab.icon, contentDescription = null, tint = if (on) HarmonicColors.Primary else HarmonicColors.Meta)
    if (badge != null) BadgeDot(badge, Modifier.align(Alignment.TopStart).offset(x = badgeAt.x, y = badgeAt.y))
}

/** What TalkBack says for a tab or the gear, so a badge is never colour alone. */
internal fun describe(title: String, badge: Badge?) = when (badge) {
    null -> title
    Badge.Alert -> "$title, needs attention"
    is Badge.Count -> "$title, ${badge.count} waiting"
}
