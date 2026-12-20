package com.harmonichq.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseReading
import com.jwoglom.controlx2.R
import com.jwoglom.controlx2.shared.util.shortTime
import java.time.Instant

/**
 * Harmonic's standing notification, the one its background service runs under:
 * the pump's status and the newest reading.
 *
 * It must never buzz the phone or a watch. It has its own channel, named Harmonic,
 * with no sound, vibration or badge. It is set to alert once, so posting it again
 * under the same id updates it in place, and to stay on this phone. Alerts meant
 * for the watch belong on channels of their own.
 */
class StatusNotification(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    /**
     * The notification: [pump] as its title, then the newest [reading] and the
     * pump's [details]. Opening it runs [open].
     */
    fun build(pump: String, details: String, reading: GlucoseReading?, open: PendingIntent?): Notification {
        channel()
        val text = listOf(reading(reading), details).filter { it.isNotBlank() }.joinToString("\n")
        return NotificationCompat.Builder(context, CHANNEL)
            .setContentTitle(pump)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setSmallIcon(IconCompat.createWithResource(context, R.drawable.pump_notif_1d))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setLocalOnly(true)
            .setShowWhen(false)
            .setOngoing(true)
            .build()
    }

    /** Calls [repost] each time Harmonic's notifications are allowed again; the returned function stops it. */
    fun onAllowed(repost: () -> Unit): () -> Unit {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!intent.getBooleanExtra(NotificationManager.EXTRA_BLOCKED_STATE, true)) repost()
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        return { context.unregisterReceiver(receiver) }
    }

    // Set up on the first build only: each call is a trip to the system, and the service builds often.
    private var channelMade = false

    private fun channel() {
        if (channelMade) return
        manager.deleteNotificationChannel(CONTROLX2_CHANNEL)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Harmonic", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
                setShowBadge(false)
            },
        )
        channelMade = true
    }

    private fun reading(r: GlucoseReading?): String {
        r ?: return "No reading"
        val value = r.mgdl?.let { "$it mg/dL" } ?: if (r.bound == Bound.BELOW) "LOW" else "HIGH"
        return "$value at ${shortTime(Instant.ofEpochMilli(r.timeMs))}"
    }

    companion object {
        /** The id the service posts it under, so each post replaces the last. */
        const val ID = 1
        const val CHANNEL = "harmonic-status"
        private const val CONTROLX2_CHANNEL = "ControlX2 Background Notification"
    }
}
