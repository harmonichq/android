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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.CardRow
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.components.SignInForm
import com.harmonichq.ui.settings.ServiceState

/** SparkyFitness, opened from Settings: the server's address and API key, then Connect; once connected, the server and Disconnect. */
@Composable
fun SparkyFitnessPage(meals: MealLink, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        BackTopBar("SparkyFitness", onBack)
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            when (val account = meals.account) {
                is MealAccount.Connected -> {
                    HarmonicCard(Modifier.padding(top = 4.dp)) { CardRow("Server", onClick = null, value = account.server) }
                    HarmonicButton("Disconnect", onClick = meals::disconnect, kind = ButtonKind.Secondary, modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 20.dp))
                }
                is MealAccount.NotConnected -> SignInForm(
                    nameLabel = "Server address",
                    name = account.address,
                    refused = account.refused,
                    signingIn = meals.connecting,
                    onSignIn = meals::connect,
                    secretLabel = "API key",
                    action = "Connect",
                    nameKeyboard = KeyboardType.Uri,
                    keepsSecret = true,
                )
            }
        }
    }
}

/** What Settings' SparkyFitness row says; amber with the page's words when the last try did not go through. */
internal val MealAccount.settingsState: ServiceState get() = when (this) {
    is MealAccount.Connected -> ServiceState.Working("Connected")
    is MealAccount.NotConnected -> if (refused != null) ServiceState.Stopped(refused) else ServiceState.Working("Not set up")
}
