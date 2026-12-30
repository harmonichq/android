package com.harmonichq.ui.settings

import java.time.LocalDateTime

/** One copy in his folder, the file called [name], made [at] this time by the clock of the phone that made it. */
data class BackupCopy(val name: String, val at: LocalDateTime)

/** What went wrong, in the page's words. */
enum class BackupTrouble(val words: String) {
    NOT_BACKED_UP("Couldn't back up"),
    NO_FOLDER("Couldn't reach the folder"),
    NOT_RESTORED("Couldn't restore. Nothing on this phone changed."),
    NEWER("Update Harmonic to restore this one."),
}

/**
 * His backups (#452). [folder] is the name of the one he chose, null before he has. [last] is when this phone last made a copy
 * there, and [failed] that the newest try did not. [copies] are those in the folder, newest first; null while it was not read.
 * [restored] is when the copy this app started from was made, until he leaves the page.
 */
data class BackupState(
    val folder: String? = null,
    val everyDay: Boolean = false,
    val last: LocalDateTime? = null,
    val failed: Boolean = false,
    val copies: List<BackupCopy>? = null,
    val backingUp: Boolean = false,
    val restoring: Boolean = false,
    val trouble: BackupTrouble? = null,
    val restored: LocalDateTime? = null,
)

/** Copies of the history and settings in a folder he chooses, made every day or when he asks, and put back when he asks. */
interface BackupLink {
    val state: BackupState

    /** Reads the folder again, as the page opens. */
    fun look()

    /** He left the page: what it said of a restore is not said again. */
    fun left()

    /** He chose the folder at [uri] in Android's picker. */
    fun choose(uri: String)
    fun turnEveryDay(on: Boolean)
    fun backUp()

    /** Puts [copy] in the place of what is on the phone, and restarts the app. */
    fun restore(copy: BackupCopy)
}
