package com.harmonichq.android

import android.content.Context
import android.content.SharedPreferences
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Which of a suggestion's two notifications reaches his wrist (#316,
 * docs/adr/adr-316-one-alert-on-the-wrist.md): the watch app's own, or the phone's, which Garmin
 * Connect copies there. The phone's is kept off the watch only while the watch app has said that it
 * posts its own, and for each run only if it says within [WAIT_MS] that it did. Without that the phone's
 * goes to the watch after all ([copy] posts it again, alerting). So he is never left with neither; a lost
 * message can give him both.
 *
 * Call it on the main thread.
 */
internal class WristAlerts(
    private val prefs: SharedPreferences,
    /** Posts the phone's notification for this run again, if it is still live: alerting, or silently to take it off the watch. */
    private val copy: (run: String, alert: Boolean) -> Unit,
) {
    private enum class Place { Waiting, OnWatch, Copied }

    private val places = object : LinkedHashMap<String, Place>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Place>?) = size > 20
    }
    private val waits = mutableMapOf<String, Job>()

    /** The watch app has said it posts its own notifications. */
    private var posts: Boolean
        get() = prefs.getBoolean(POSTS, false)
        set(on) = prefs.edit { putBoolean(POSTS, on) }

    /** Whether [run]'s notification on the phone is kept off the watch, waiting in [scope] for the watch app's own if it has not come. */
    fun keepOff(context: Context, run: String, scope: CoroutineScope?): Boolean {
        val place = places.getOrPut(run) { if (posts) Place.Waiting else Place.Copied }
        if (place == Place.Waiting && waits[run]?.isActive != true) scope?.let { waits[run] = it.launch { await(context, run) } }
        return place != Place.Copied
    }

    private suspend fun await(context: Context, run: String) {
        // A sleeping phone would neither send the watch the suggestion nor end the wait.
        context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "harmonic:wrist").acquire(WAIT_MS + 5_000)
        delay(WAIT_MS)
        waits.remove(run)
        if (places[run] == Place.Waiting) copied(run)
    }

    private fun copied(run: String) {
        Timber.w("WristAlerts: no word from the watch app of its own notification: the phone's goes to the watch")
        places[run] = Place.Copied
        copy(run, true)
    }

    /** The watch app says whether it posts its own notifications. */
    fun posts(on: Boolean) {
        posts = on
        if (!on) places.filterValues { it == Place.Waiting }.keys.toList().forEach { waits.remove(it)?.cancel(); copied(it) }
    }

    /** The watch app has posted its own for [run]. */
    fun posted(run: String) {
        waits.remove(run)?.cancel()
        if (places.put(run, Place.OnWatch) == Place.Copied) copy(run, false)
    }

    companion object {
        const val WAIT_MS = 30_000L
        private const val POSTS = "watchPosts"
    }
}

/**
 * Keeps a notification off the watch when [keepOff]. Garmin Connect 5.31.1 (DefaultGlobalHandler.checkFlags)
 * sends one that is local only, but not one that is local only and ongoing, whatever its priority.
 */
internal fun NotificationCompat.Builder.keepOffWatch(keepOff: Boolean) = setLocalOnly(keepOff).setOngoing(keepOff)
