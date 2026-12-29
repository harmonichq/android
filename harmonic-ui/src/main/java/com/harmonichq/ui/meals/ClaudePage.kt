package com.harmonichq.ui.meals

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.CardRow
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.components.SignInForm
import com.harmonichq.ui.settings.ServiceState

/** Claude, opened from Settings: the API key, then Connect; once connected, Disconnect. */
@Composable
fun ClaudePage(claude: ClaudeLink, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Claude", onBack)
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            when (val account = claude.account) {
                ClaudeAccount.Connected -> {
                    HarmonicCard(Modifier.padding(top = 4.dp)) { CardRow("API key", onClick = null, value = "Connected") }
                    HarmonicButton("Disconnect", onClick = claude::disconnect, kind = ButtonKind.Secondary, modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 20.dp))
                }
                is ClaudeAccount.NotConnected -> SignInForm(
                    nameLabel = null,
                    name = "",
                    refused = account.refused,
                    signingIn = claude.connecting,
                    onSignIn = { _, key -> claude.connect(key) },
                    secretLabel = "API key",
                    action = "Connect",
                    keepsSecret = true,
                )
            }
        }
    }
}

/** What Settings' Claude row says; amber with the page's words when the last try did not go through. */
internal val ClaudeAccount.settingsState: ServiceState get() = when (this) {
    ClaudeAccount.Connected -> ServiceState.Working("Connected")
    is ClaudeAccount.NotConnected -> if (refused != null) ServiceState.Stopped(refused) else ServiceState.Working("Not set up")
}
