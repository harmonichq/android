package com.harmonichq.ui.dexcom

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
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.CardRow
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.components.SignInForm
import com.harmonichq.ui.pump.ago
import com.harmonichq.ui.settings.ServiceState
import com.harmonichq.ui.theme.HarmonicColors
import java.time.Duration
import java.time.Instant

/**
 * Dexcom Share, opened from Settings. Signed out: Username and Password, then Sign in. Signed in: the
 * account and the last reading's age, then Sign out. A refused sign-in puts its amber words over
 * the boxes ("Wrong password", "Account locked", "Sign-in refused"), keeps the username, and
 * empties and highlights the password. A reading's age is told from [now].
 */
@Composable
fun DexcomPage(dexcom: DexcomLink, now: Instant, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Dexcom Share", onBack)
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            when (val account = dexcom.account) {
                is DexcomAccount.SignedIn -> {
                    val reading = lastReading(account, now)
                    HarmonicCard(Modifier.padding(top = 4.dp)) {
                        CardRow("Account", onClick = null, value = account.username)
                        CardRow("Last reading", onClick = null, value = reading.text, valueColor = reading.color, divider = true)
                    }
                    HarmonicButton(
                        "Sign out",
                        onClick = dexcom::signOut,
                        kind = ButtonKind.Secondary,
                        modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 20.dp),
                    )
                }
                else -> SignInForm(
                    nameLabel = "Username",
                    name = account.username,
                    refused = (account as? DexcomAccount.Refused)?.words,
                    signingIn = dexcom.signingIn,
                    onSignIn = dexcom::signIn,
                )
            }
        }
    }
}

private class Shown(val text: String, val color: androidx.compose.ui.graphics.Color)

/** The last reading's age, amber once readings have stopped coming; or amber "No reading" when there is none yet. */
private fun lastReading(account: DexcomAccount.SignedIn, now: Instant) = account.lastReading
    ?.let { Shown(ago(Duration.between(it, now).coerceAtLeast(Duration.ZERO)), if (account.readingsStopped) HarmonicColors.Amber else HarmonicColors.Meta) }
    ?: Shown("No reading", HarmonicColors.Amber)

/**
 * What Settings' Dexcom Share row says: the last reading's age, "None yet" while signed in with no
 * reading yet and readings not stopped, or "Not signed in"; amber, with the page's words, when Dexcom
 * refused the sign-in or readings have stopped coming.
 */
internal fun DexcomAccount.settingsState(now: Instant): ServiceState = when (this) {
    is DexcomAccount.SignedOut -> ServiceState.Working("Not signed in")
    is DexcomAccount.Refused -> ServiceState.Stopped(words)
    is DexcomAccount.SignedIn -> if (lastReading == null && !readingsStopped) {
        ServiceState.Working("None yet")
    } else {
        lastReading(this, now).let {
            if (lastReading == null || readingsStopped) ServiceState.Stopped(it.text) else ServiceState.Working(it.text)
        }
    }
}
