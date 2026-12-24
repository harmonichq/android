package com.harmonichq.watch

import com.harmonichq.bolus.LoggedCarbs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Puts carbs logged on the watch in Harmonic's carb log (#316), where the phone's own Log carbs go. The
 * bolus layer keeps every one ([logged]) and has answered the watch by then, as the carb log can be busy
 * for longer than the watch waits. Each copy hands over all of them, those from before #316 included, and
 * [log] takes each once: one it could not take is tried again at the next entry and at the next start.
 */
internal class WatchCarbLog(private val scope: CoroutineScope, private val logged: () -> List<LoggedCarbs>, private val log: suspend (List<LoggedCarbs>) -> Unit) {
    fun copy(): Job = scope.launch {
        try {
            logged().takeIf { it.isNotEmpty() }?.let { log(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "WatchCarbLog: carbs from the watch are not in the carb log yet")
        }
    }
}
