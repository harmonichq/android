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
 * docs/adr/adr-316-one-alert-on-the-wrist.md): the phone's, which Garmin Connect copies there, or the
 * watch app's own, which only a watch app from before harmonichq/garmin#42 posts. The phone's is kept
 * off the watch only while the watch app has said that it posts its own, and for each run only if it
 * says within [WAIT_MS] that it did. Without that the phone's goes to the watch after all ([copy] posts
 * it again). So he is never left with neither; a lost message can give him both.
 *
 * Call it on the main thread.
 */
internal class WristAlerts(
    private val prefs: SharedPreferences,
    /**
     * Posts the phone's notification for this run again in place, if it is still live. It makes no sound on the phone.
     * Garmin Connect alerts on the watch for one it had held back, and takes away one now held back.
     */
    private val copy: (run: String) -> Unit,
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
        copy(run)
    }

    /** The watch app says whether it posts its own notifications. */
    fun posts(on: Boolean) {
        posts = on
        if (!on) places.filterValues { it == Place.Waiting }.keys.toList().forEach { waits.remove(it)?.cancel(); copied(it) }
    }

    /** The watch app has posted its own for [run]. */
    fun posted(run: String) {
        waits.remove(run)?.cancel()
        if (places.put(run, Place.OnWatch) == Place.Copied) copy(run)
    }

    companion object {
        const val WAIT_MS = 30_000L
        private const val POSTS = "watchPosts"
    }
}

/**
 * Makes a notification one that Garmin Connect copies to the watch with these [actions] and no other, or keeps it off
 * when [keepOff]. All from the code of Garmin Connect 5.31.1:
 * - Actions for wearables are read apart from the phone's own (GNCSNotificationParser.parseWearableActions).
 * - An ongoing one gets no Dismiss of Garmin's beside ours (GenericDataMapper).
 * - Ongoing and alert once together, it can change with no new buzz on the watch (mapStatus). Not ongoing, each change buzzes.
 * - Ongoing, it is copied only at high priority, and never when it is local only too (DefaultGlobalHandler.checkFlags).
 */
internal fun NotificationCompat.Builder.onWatch(keepOff: Boolean, vararg actions: NotificationCompat.Action) =
    setOngoing(true).setLocalOnly(keepOff).extend(NotificationCompat.WearableExtender().addActions(actions.toList()))
