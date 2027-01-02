package com.harmonichq.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.CardRow
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.theme.HarmonicColors

/** What a connected service is doing, as Settings shows it on its row. */
sealed interface ServiceState {
    /** Working, or off by choice: grey. */
    data class Working(val text: String) : ServiceState
    /** It stopped: amber. */
    data class Stopped(val text: String) : ServiceState
}

/**
 * The state of each service Settings lists. A service left null is not wired up yet, and its row is
 * hidden. Dexcom Share's and Tandem Source's rows are read from their links instead.
 */
data class SettingsStatus(
    val watch: ServiceState? = null,
)

/**
 * Settings, opened from the gear over any tab. Devices, in a card of its own, with what it needs of him in amber or
 * nothing ([devices]), opens [onDevices]. Dexcom Share, Watch and Tandem Source with their state,
 * amber when one stops; Backup; Glossary; Send a problem report. Dexcom Share's row, shown when
 * [dexcomShare] is not null, reads Share's newest reading's age, "None yet" or "Not signed in", or an
 * amber refusal, and opens [onDexcomShare]. Watch's row, shown when [SettingsStatus.watch]
 * is not null, opens [onWatch];
 * Tandem Source's, shown when [tandemSource] is not null, opens the Tandem Source page; SparkyFitness', shown when
 * [sparkyFitness] is not null, opens its page (#410); Candy's, shown when [candy] is not null, reads the default and opens his candies (#427); Claude's, shown when [claude] is not null, opens its own (#419); Records server's, shown when [records] is not null, says whether his copy is kept up to date and opens its page (#438); Suggestions',
 * shown when [suggestions] is not null, reads which are on and opens its page; under it,
 * Pre-bolus target, shown when [preBolusTarget] is not null, is typed on its row ([PreBolusTargetRow]).
 * Backup's row, shown when [backup] is not null, reads the last backup and opens its page (#452).
 */
@Composable
fun SettingsPage(
    status: SettingsStatus,
    onBack: () -> Unit,
    devices: ServiceState? = null,
    onDevices: () -> Unit = {},
    onWatch: () -> Unit = {},
    dexcomShare: ServiceState? = null,
    onDexcomShare: () -> Unit = {},
    tandemSource: ServiceState? = null,
    onTandemSource: () -> Unit = {},
    sparkyFitness: ServiceState? = null,
    onSparkyFitness: () -> Unit = {},
    candy: ServiceState? = null,
    onCandy: () -> Unit = {},
    claude: ServiceState? = null,
    onClaude: () -> Unit = {},
    records: ServiceState? = null,
    onRecords: () -> Unit = {},
    suggestions: SuggestionSettings? = null,
    onSuggestions: () -> Unit = {},
    preBolusTarget: PreBolusTargetLink? = null,
    backup: ServiceState? = null,
    onBackup: () -> Unit = {},
    onGlossary: () -> Unit,
    onProblemReport: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Settings", onBack)
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HarmonicCard { Service("Devices", devices, onDevices, divider = false) }
            val services = listOfNotNull(
                dexcomShare?.let { Triple("Dexcom Share", it, onDexcomShare) },
                status.watch?.let { Triple("Watch", it, onWatch) },
                tandemSource?.let { Triple("Tandem Source", it, onTandemSource) },
                sparkyFitness?.let { Triple("SparkyFitness", it, onSparkyFitness) },
                candy?.let { Triple("Candy", it, onCandy) },
                claude?.let { Triple("Claude", it, onClaude) },
                records?.let { Triple("Records server", it, onRecords) },
                suggestions?.let { Triple("Suggestions", ServiceState.Working(it.words), onSuggestions) },
            )
            if (services.isNotEmpty() || preBolusTarget != null) {
                HarmonicCard {
                    services.forEachIndexed { i, (name, state, open) -> Service(name, state, open, divider = i > 0) }
                    if (preBolusTarget != null) PreBolusTargetRow(preBolusTarget, divider = services.isNotEmpty())
                }
            }
            HarmonicCard {
                if (backup != null) Service("Backup", backup, onBackup, divider = false)
                CardRow("Glossary", onClick = onGlossary, divider = backup != null)
                CardRow("Send a problem report", onClick = onProblemReport, divider = true)
            }
        }
    }
}

/**
 * A card row with [state]'s words, grey or amber; none for no [state]. With no [onClick] it opens nothing.
 * [spokenName], when set, is what a screen reader says in place of [name] (see [CardRow]).
 */
@Composable
internal fun Service(name: String, state: ServiceState?, onClick: (() -> Unit)?, divider: Boolean, spokenName: String? = null) = when (state) {
    null -> CardRow(name, onClick = onClick, divider = divider, spokenName = spokenName)
    is ServiceState.Working -> CardRow(name, onClick = onClick, value = state.text, divider = divider, spokenName = spokenName)
    is ServiceState.Stopped -> CardRow(name, onClick = onClick, value = state.text, valueColor = HarmonicColors.Amber, divider = divider, spokenName = spokenName)
}
