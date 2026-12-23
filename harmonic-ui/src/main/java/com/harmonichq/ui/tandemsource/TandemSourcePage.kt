package com.harmonichq.ui.tandemsource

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
import com.harmonichq.ui.components.AmberWords
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.CardRow
import com.harmonichq.ui.components.CardSwitchRow
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.components.SignInForm
import com.harmonichq.ui.settings.ServiceState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Tandem Source, opened from Settings, built as the Dexcom page is. Signed out: Email and Password,
 * then Sign in. Signed in: the account, the Uploads switch and the last upload's time, then Sign
 * out; when the newest upload failed, its amber words sit over the card. A refused sign-in puts
 * its amber words over the boxes, keeps the email, and empties and highlights the password. Times
 * are told against [now] in [zone].
 */
@Composable
fun TandemSourcePage(tandemSource: TandemSourceLink, now: Instant, onBack: () -> Unit, zone: ZoneId = ZoneId.systemDefault()) {
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Tandem Source", onBack)
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            when (val account = tandemSource.account) {
                is TandemSourceAccount.SignedIn -> {
                    account.failure?.let { AmberWords(it.words) }
                    HarmonicCard(Modifier.padding(top = if (account.failure != null) 12.dp else 4.dp)) {
                        CardRow("Account", onClick = null, value = account.email)
                        CardSwitchRow("Uploads", checked = account.uploads, onCheckedChange = tandemSource::setUploads, divider = true)
                        CardRow("Last upload", onClick = null, value = account.lastUpload?.let { at(it, now, zone) } ?: "None yet", divider = true)
                    }
                    HarmonicButton(
                        "Sign out",
                        onClick = tandemSource::signOut,
                        kind = ButtonKind.Secondary,
                        modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 20.dp),
                    )
                }
                else -> SignInForm(
                    nameLabel = "Email",
                    name = account.email,
                    refused = (account as? TandemSourceAccount.Refused)?.words,
                    signingIn = tandemSource.signingIn,
                    onSignIn = tandemSource::signIn,
                )
            }
        }
    }
}

/**
 * What Settings' Tandem Source row says: "Synced" and the last upload's time; "Off"; "No upload yet";
 * or "Not signed in". Amber "Not synced" while the newest upload failed, and amber with the page's
 * words when the sign-in was refused.
 */
internal fun TandemSourceAccount.settingsState(now: Instant, zone: ZoneId = ZoneId.systemDefault()): ServiceState = when (this) {
    is TandemSourceAccount.SignedOut -> ServiceState.Working("Not signed in")
    is TandemSourceAccount.Refused -> ServiceState.Stopped(words)
    is TandemSourceAccount.SignedIn -> when {
        !uploads -> ServiceState.Working("Off")
        failure != null -> ServiceState.Stopped("Not synced")
        lastUpload != null -> ServiceState.Working("Synced ${at(lastUpload, now, zone, short = true)}")
        else -> ServiceState.Working("No upload yet")
    }
}

private val Clock = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
private val Day = DateTimeFormatter.ofPattern("MMM d", Locale.US)

/** Today: "2:05 PM". Another day: "Dec 16, 2:05 PM", or only "Dec 16" when [short]. */
private fun at(time: Instant, now: Instant, zone: ZoneId, short: Boolean = false): String {
    val t = time.atZone(zone)
    return when {
        t.toLocalDate() == now.atZone(zone).toLocalDate() -> Clock.format(t)
        short -> Day.format(t)
        else -> "${Day.format(t)}, ${Clock.format(t)}"
    }
}
