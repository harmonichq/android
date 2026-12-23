package com.harmonichq.data

/**
 * When the phone records the pump's settings: every hour, as the website's fetch did, and
 * as soon as the pump's history shows a settings change the last capture predates.
 *
 * [newestChange] is the sequence number of the newest settings-change record in the pump's
 * history, or null if none is stored. [read] reads the settings from the pump and throws when
 * the pump can't be reached; [write] stores them as one capture.
 */
internal class SettingsCapture(
    private val newestChange: suspend () -> Long?,
    private val read: suspend () -> String,
    private val write: (String) -> Unit,
) {
    /** When the last capture was taken, and the newest change record it covers. */
    data class Mark(val atMs: Long, val changeSeq: Long?)

    /** Captures if one is due and returns the new mark; a failed read throws and leaves the mark. */
    suspend fun pass(nowMs: Long, last: Mark): Mark {
        val change = newestChange()
        val changed = change != null && (last.changeSeq == null || change > last.changeSeq)
        if (!changed && nowMs - last.atMs < EVERY_MS) return last
        write(read())
        return Mark(nowMs, change ?: last.changeSeq)
    }

    companion object {
        const val EVERY_MS = 60 * 60 * 1000L

        /**
         * Pump history records written when a profile or sleep schedule changes: a profile
         * segment (68), a profile created, renamed, deleted or activated (69, 57), a profile's
         * bolus settings (70) and a sleep schedule (235). The pump also writes 327 every five
         * minutes, which PumpX2 before 1.9.5 took for a profile list (71); it is no sign of a change.
         */
        val CHANGE_TYPE_IDS = listOf(57, 68, 69, 70, 235)
    }
}
