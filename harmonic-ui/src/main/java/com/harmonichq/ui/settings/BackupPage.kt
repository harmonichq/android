package com.harmonichq.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.harmonichq.ui.components.AmberWords
import com.harmonichq.ui.components.BackTopBar
import com.harmonichq.ui.components.ButtonKind
import com.harmonichq.ui.components.CardRow
import com.harmonichq.ui.components.CardSwitchRow
import com.harmonichq.ui.components.ConfirmDialog
import com.harmonichq.ui.components.HarmonicButton
import com.harmonichq.ui.components.HarmonicCard
import com.harmonichq.ui.components.Working
import com.harmonichq.ui.theme.HarmonicColors
import com.harmonichq.ui.theme.HarmonicType
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Backup, opened from Settings (docs/design/backup.md). Before he has chosen a folder: what is copied and what is not, and Choose
 * folder. After: Every day, the folder and the last backup, Back up now, and the copies in the folder, each with Restore, which
 * asks first. [onFolder] opens Android's folder picker. While a copy is put back the page has no way out. Days are told against [today].
 */
@Composable
fun BackupPage(backup: BackupLink, today: LocalDate, onFolder: () -> Unit, onBack: () -> Unit) {
    val state = backup.state
    DisposableEffect(backup) {
        backup.look()
        onDispose { backup.left() }
    }
    if (state.restoring) {
        BackHandler {}
        Column(Modifier.fillMaxSize()) {
            BackTopBar("Backup", onBack = null)
            Working(words = "Restoring")
        }
        return
    }
    var asked by remember { mutableStateOf<BackupCopy?>(null) }
    Column(Modifier.fillMaxSize()) {
        BackTopBar("Backup", onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.trouble != null) AmberWords(state.trouble.words)
            else if (state.restored != null) Words("Restored ${state.restored.told()}.")
            if (state.folder == null) {
                Words("Every day, Harmonic saves your history and settings to a folder in your Google Drive and keeps the last 7 copies. To restore one, choose the folder that holds your copies.")
                Words("Passwords, keys and the pump's pairing are left out, so on a new phone you pair and sign in again. The copies are not encrypted: anyone who can open the folder can read them.")
                HarmonicButton("Choose folder", onClick = onFolder, modifier = Modifier.fillMaxWidth())
                return@Column
            }
            HarmonicCard {
                CardSwitchRow("Every day", checked = state.everyDay, onCheckedChange = backup::turnEveryDay)
                CardRow("Folder", onClick = onFolder, value = state.folder, divider = true)
                CardRow("Last backup", onClick = null, value = state.last?.told(today) ?: "None yet", divider = true)
            }
            HarmonicButton(if (state.backingUp) "Backing up" else "Back up now", onClick = backup::backUp, kind = ButtonKind.Secondary, enabled = !state.backingUp, modifier = Modifier.fillMaxWidth())
            if (!state.copies.isNullOrEmpty()) {
                Text("Backups", style = HarmonicType.Body.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(top = 8.dp))
                HarmonicCard {
                    state.copies.forEachIndexed { i, copy ->
                        CardRow(
                            copy.at.told(today),
                            onClick = { asked = copy }.takeIf { !state.backingUp },
                            deed = "Restore",
                            divider = i > 0,
                        )
                    }
                }
            }
        }
    }
    asked?.let { copy ->
        ConfirmDialog(
            "Restore this backup?",
            confirm = "Restore",
            onConfirm = { asked = null; backup.restore(copy) },
            onDismiss = { asked = null },
            words = listOf(
                "The history and settings on this phone go back to ${copy.at.told()}. A copy of what is here now is saved to the folder first, and carbs you entered since then are only in that copy.",
                "Harmonic then restarts and gets newer records from the pump. No bolus is suggested until it has them.",
            ),
        )
    }
}

@Composable
internal fun Words(text: String) = Text(text, style = HarmonicType.Secondary.copy(color = HarmonicColors.InkBody))

/** What Settings' Backup row says: "Off", the time of today's backup or the day of an older one; amber while the newest try failed. */
internal fun BackupState.settingsState(today: LocalDate): ServiceState = when {
    failed -> ServiceState.Stopped(last?.let { "Last ${it.short(today)}" } ?: "Not backed up")
    !everyDay -> ServiceState.Working("Off")
    else -> ServiceState.Working(last?.short(today) ?: "None yet")
}

private val Clock = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
private val Day = DateTimeFormatter.ofPattern("MMM d", Locale.US)

internal fun LocalDateTime.short(today: LocalDate) = (if (toLocalDate() == today) Clock else Day).format(this)

/** "Today, 2:05 AM", or "Dec 16, 2:05 AM"; always the day where [today] is not given. */
internal fun LocalDateTime.told(today: LocalDate? = null) = "${if (toLocalDate() == today) "Today" else Day.format(this)}, ${Clock.format(this)}"
