package com.harmonichq.watch

import android.content.Context
import com.harmonichq.bolus.LoggedCarbs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * Puts carbs logged on the watch in Harmonic's carb log (#316), where the phone's own Log carbs go. The
 * bolus layer has answered the watch by then, as the carb log can be busy for longer than the watch
 * waits. Each entry is kept until [log] has taken it, and tried again at the next one and at the next start.
 */
internal class WatchCarbLog(context: Context, private val scope: CoroutineScope, private val log: suspend (LoggedCarbs) -> Unit) {
    private val kept = context.getSharedPreferences("harmonic-watch-carbs", Context.MODE_PRIVATE)
    private val copying = Mutex()

    fun add(carbs: LoggedCarbs) {
        kept.edit().putString(carbs.id, "${carbs.time} ${carbs.grams}").commit()
        copy()
    }

    fun copy(): Job = scope.launch {
        copying.withLock {
            for ((id, value) in kept.all) try {
                val (time, grams) = (value as String).split(' ')
                log(LoggedCarbs(id, time.toLong(), grams.toInt()))
                kept.edit().remove(id).commit()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "WatchCarbLog: carbs from the watch are not in the carb log yet")
            }
        }
    }
}
