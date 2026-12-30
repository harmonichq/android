package com.harmonichq.ui.meals

import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.meals.MealFailure
import com.harmonichq.meals.Mealtime
import androidx.compose.runtime.LaunchedEffect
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

/** SparkyFitness, opened from Settings: the server's address and API key, then Connect; once connected, the server, where his low treatments go, what is not sent yet (#427), and Disconnect. */
@Composable
fun SparkyFitnessPage(meals: MealLink, onBack: () -> Unit) {
    val connected = meals.account is MealAccount.Connected
    LaunchedEffect(connected) { if (connected) meals.lookForLows() }
    Column(Modifier.fillMaxSize()) {
        BackTopBar("SparkyFitness", onBack)
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            when (val account = meals.account) {
                is MealAccount.Connected -> {
                    HarmonicCard(Modifier.padding(top = 4.dp)) {
                        CardRow("Server", onClick = null, value = account.server)
                        // Nothing is said of them until SparkyFitness has answered.
                        val none = meals.hasLows == false
                        if (meals.hasLows != null) CardRow(
                            "Low treatments", onClick = null, value = if (none) "Not found" else Mealtime.BloodSugar.words, valueColor = if (none) HarmonicColors.Amber else HarmonicColors.Meta,
                            divider = true, under = if (none) "Add Blood sugar there" else null, underColor = HarmonicColors.Amber,
                        )
                        val waiting = meals.waiting
                        // Under "Not found" its reason is said already.
                        if (waiting.count > 0) CardRow(
                            "Not sent yet", onClick = null, value = "${waiting.count}", divider = true,
                            under = waiting.failure?.takeIf { it != MealFailure.NoLows }?.words, underColor = HarmonicColors.Amber,
                        )
                    }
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

/** What Settings' SparkyFitness row says; amber with the page's words when the last try did not go through, and while something is not sent. */
internal val MealLink.settingsState: ServiceState get() = when (val account = account) {
    is MealAccount.Connected -> if (waiting.count > 0) ServiceState.Stopped("${waiting.count} not sent") else ServiceState.Working("Connected")
    is MealAccount.NotConnected -> if (account.refused != null) ServiceState.Stopped(account.refused) else ServiceState.Working("Not set up")
}
