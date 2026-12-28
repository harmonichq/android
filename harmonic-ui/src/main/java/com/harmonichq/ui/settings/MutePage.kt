package com.harmonichq.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.CardRow
import com.harmonichq.ui.components.CardSwitchRow
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.components.TimeDialog
import com.harmonichq.ui.now.NowModel

/**
 * Settings → Suggestions → Mute (#377): the switch, with Start and End, then which notifications are muted between
 * them. Off, the switch stands alone. Start and End are never the same time.
 */
@Composable
fun MutePage(link: SuggestionsLink, onBack: () -> Unit) {
    val s = link.settings
    var picking by rememberSaveable { mutableStateOf<Picking?>(null) }
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Mute", onBack)
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HarmonicCard {
                CardSwitchRow("Mute", s.mute, link::turnMute)
                if (s.mute) {
                    CardRow("Start", { picking = Picking.START }, value = NowModel.at12(s.muteStart), divider = true)
                    CardRow("End", { picking = Picking.END }, value = NowModel.at12(s.muteEnd), divider = true)
                }
            }
            if (s.mute) HarmonicCard {
                CardSwitchRow("Mute bolus notifications", s.muteBoluses, link::turnMuteBoluses)
                CardSwitchRow("Mute carb notifications", s.muteCarbs, link::turnMuteCarbs, divider = true)
            }
        }
    }
    val done = { picking = null }
    when (picking) {
        Picking.START -> TimeDialog("Start", s.muteStart, allowed = { it != s.muteEnd }, onPick = { link.muteFrom(it); done() }, onDismiss = done)
        Picking.END -> TimeDialog("End", s.muteEnd, allowed = { it != s.muteStart }, onPick = { link.muteUntil(it); done() }, onDismiss = done)
        null -> {}
    }
}

private enum class Picking { START, END }
