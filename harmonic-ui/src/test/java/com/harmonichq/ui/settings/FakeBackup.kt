package com.harmonichq.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.LocalDateTime

/** Made-up backups: it keeps what the page asked for in [asked] and changes only the switch. */
class FakeBackup(state: BackupState = BackupState()) : BackupLink {
    override var state by mutableStateOf(state)
    val asked = mutableListOf<String>()

    override fun look() { asked += "look" }
    override fun left() { asked += "left" }
    override fun choose(uri: String) { asked += uri }
    override fun turnEveryDay(on: Boolean) { state = state.copy(everyDay = on) }
    override fun backUp() { asked += "back up" }
    override fun restore(copy: BackupCopy) { asked += "restore ${copy.name}" }

    companion object {
        /** Seven copies of late nights before [last], the newest first. */
        fun inUse(last: LocalDateTime) = BackupState(folder = "Harmonic", everyDay = true, last = last, copies = (0L..6L).map { BackupCopy("$it", last.minusDays(it)) })
    }
}
