package com.harmonichq.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.harmonichq.ui.components.AmberWords
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.CardRow
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.theme.HarmonicColors
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The copy of his records on his own server (#438). [server] is its name, null before he has scanned its code. [last] is when it was last
 * up to date, and [late] that it has not been for a day. [trouble] is what went wrong, in the page's words, and [ended] that this phone's key is no longer good,
 * so that only a new code helps.
 */
data class RecordsState(
    val server: String? = null,
    val last: LocalDateTime? = null,
    val late: Boolean = false,
    val connecting: Boolean = false,
    val syncing: Boolean = false,
    val trouble: String? = null,
    val ended: Boolean = false,
)

/** His records server: found by the code it shows, and forgotten when he asks. */
interface RecordsLink {
    val state: RecordsState

    /** Opens the scanner for the server's code, tries what it says, and keeps it if the server answers. */
    fun scan()

    /** Sends what is new now. */
    fun sync()

    /** Forgets the server and its key. The server keeps what it has. */
    fun disconnect()
}

/** Records server, opened from Settings (docs/design/records-page.md): what is sent and Scan code; once connected, the server, the last sync, Sync now and Disconnect. Days are told against [today]. */
@Composable
fun RecordsPage(records: RecordsLink, today: LocalDate, onBack: () -> Unit) {
    val state = records.state
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Records server", onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.trouble != null) AmberWords(state.trouble)
            val scan = @Composable { HarmonicButton(if (state.connecting) "Connecting" else "Scan code", onClick = records::scan, enabled = !state.connecting, modifier = Modifier.fillMaxWidth()) }
            if (state.server == null) {
                Words("Keeps an up-to-date copy of your history, carbs and settings on your own server.")
                Words("Run \"records pair\" on the server, then scan the code.")
                scan()
                return@Column
            }
            HarmonicCard {
                CardRow("Server", onClick = null, value = state.server)
                CardRow("Last sync", onClick = null, value = state.last?.told(today) ?: "None yet", valueColor = if (state.late) HarmonicColors.Amber else HarmonicColors.Meta, divider = true)
            }
            if (state.ended) scan()
            else HarmonicButton(if (state.syncing) "Syncing" else "Sync now", onClick = records::sync, kind = ButtonKind.Secondary, enabled = !state.syncing, modifier = Modifier.fillMaxWidth())
            HarmonicButton("Disconnect", onClick = records::disconnect, kind = ButtonKind.Secondary, enabled = !state.connecting, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** What Settings' Records server row says: the last sync, amber when it is over a day ago. */
internal fun RecordsState.settingsState(today: LocalDate): ServiceState = when {
    server == null -> ServiceState.Working("Not set up")
    ended -> ServiceState.Stopped("Not connected")
    late -> ServiceState.Stopped(last?.let { "Last ${it.short(today)}" } ?: "Nothing sent")
    else -> ServiceState.Working(last?.short(today) ?: "Connected")
}
