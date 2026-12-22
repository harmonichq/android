package com.harmonichq.android

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.harmonichq.history.HistoryFile
import com.harmonichq.history.HistoryFile.State
import com.harmonichq.history.HistoryFile.Why
import com.jwoglom.controlx2.R

/**
 * Says once that pump history is unavailable, or that a damaged one was started again (#179). What
 * it said is remembered across restarts, so the same failure is not said at every start. An
 * unavailable history is forgotten, and its notification taken away, when history works again: when
 * it opens, or for a full disk when the pump's records are all stored, since the file opens at every start.
 */
class HistoryNotice(private val context: Context) {
    private val prefs = context.getSharedPreferences("harmonic-history", Context.MODE_PRIVATE)
    private val manager = NotificationManagerCompat.from(context)

    /** The damage notification went up since this service started, so it stays until the next start. */
    private var damageShown = false

    suspend fun follow(): Nothing = HistoryFile.state.collect(::show)

    private fun show(state: State) {
        when (state) {
            State.NotOpened -> {}
            is State.Open -> {
                val damaged = state.damaged?.name
                if (damaged != null && damaged != prefs.getString(DAMAGE_SAID, null) && post(DAMAGED_TITLE, DAMAGED_TEXT)) {
                    prefs.edit().putString(DAMAGE_SAID, damaged).apply()
                    damageShown = true
                }
                if (prefs.getString(SAID, null) == Why.CANNOT_WRITE.name && !state.whole) return
                prefs.edit().remove(SAID).apply()
                if (!damageShown) manager.cancel(ID)
            }
            is State.Unavailable -> {
                if (prefs.getString(SAID, null) == state.why.name) return
                if (post("Pump history is unavailable", "${reason(state.why)} $STILL_WORKS")) {
                    prefs.edit().putString(SAID, state.why.name).apply()
                    damageShown = false
                }
            }
        }
    }

    private fun reason(why: Why) = when (why) {
        Why.NEWER_VERSION -> "It was saved by a newer version of Harmonic. Install that version to get it back."
        Why.CANNOT_OPEN -> "Its file could not be opened, and has been left as it is."
        Why.CANNOT_WRITE -> "It could not be saved. The phone may be out of storage."
    }

    /** False with notifications off: it is said at the first start with them on. */
    private fun post(title: String, text: String): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Pump history", NotificationManager.IMPORTANCE_LOW),
        )
        manager.notify(ID, NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.pump_notif_1d)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setLocalOnly(true)
            .setContentIntent(PendingIntent.getActivity(context, 0, context.packageManager.getLaunchIntentForPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE))
            .build())
        return true
    }

    private companion object {
        const val CHANNEL = "harmonic-history"
        const val ID = 5304 // 5301 to 5303 are the suggestions' own
        const val SAID = "said"
        const val DAMAGE_SAID = "damageSaid"
        const val STILL_WORKS = "The pump connection and boluses still work. Suggested boluses are off until history is back."
        const val DAMAGED_TITLE = "Pump history was damaged"
        const val DAMAGED_TEXT = "The damaged file was kept, and history is being read from the pump again. The pump connection and boluses still work."
    }
}
