package com.harmonichq.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import com.harmonichq.glucose.Glucose
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.ui.notification.ChartKey
import com.harmonichq.ui.notification.StatusCharts
import com.harmonichq.ui.notification.StatusGlance
import com.jwoglom.controlx2.R
import timber.log.Timber

/**
 * Harmonic's standing notification, the one its background service runs under: the reading as
 * Now shows it beside a sparkline of the last 3 hours, and, expanded, On board or "Pump not
 * connected" over the 3 hours as a chart. Android's own header shows the reading's age. The card
 * is Android's, light or dark with the phone's theme, and both views' colours and charts follow it.
 *
 * It must never buzz the phone or a watch. It has its own channel, named Harmonic, of default
 * importance so it sits near the top and shows on the lock screen, with no sound, vibration,
 * lights or badge. It is set to alert once, so posting it again under the same id updates it in
 * place, and to stay on this phone. Alerts meant for the watch belong on channels of their own.
 * The chart and sparkline are drawn again only when what they show changes; readings come from [feed].
 */
class StatusNotification(
    private val context: Context,
    private val feed: GlucoseFeed = Glucose.feed(context),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    /** What the notification would show now, with [onBoard] in units and the pump's connection. */
    fun glance(onBoard: Double?, pumpConnected: Boolean): StatusGlance {
        val now = clock()
        return StatusGlance(feed.since(StatusGlance.since(now)), onBoard, pumpConnected, now)
    }

    /** The notification for [glance]. Opening it runs [open]. */
    fun build(glance: StatusGlance, open: PendingIntent?): Notification {
        channel()
        val whenMs = glance.whenMs
        return NotificationCompat.Builder(context, CHANNEL)
            .setContentTitle(glance.title)
            .setContentText(glance.text)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(glance.collapsed(context, charts(glance)))
            .setCustomBigContentView(glance.expanded(context, charts(glance)))
            .apply { if (whenMs != null) setWhen(whenMs).setShowWhen(true) else setShowWhen(false) }
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setDeleteIntent(dismissed)
            .setSmallIcon(IconCompat.createWithResource(context, R.drawable.harmonic_mark))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setLocalOnly(true)
            .setOngoing(true)
            .setGroup(StandsAlone.group(ID))
            .build()
    }

    /** Call it each time the service has posted [notification]: it keeps Android from folding it with a suggestion. */
    fun posted(notification: Notification) = StandsAlone.summary(context, ID, CHANNEL, notification.contentIntent)

    /** Call it when the service ends, which takes its notification away. */
    fun ended() = StandsAlone.cancelSummary(context, ID)

    // The last charts and sparklines drawn, both themes', and what they show: reused while that is unchanged, so
    // an On board or connection change, or the theme changing, posts without drawing them.
    private var charts: StatusCharts? = null
    private var chartKey: ChartKey? = null

    private fun charts(glance: StatusGlance): StatusCharts {
        charts?.takeIf { glance.chartKey == chartKey }?.let { return it }
        val started = SystemClock.elapsedRealtime()
        val drawn = glance.charts(context)
        Timber.i(
            "Standing notification chart drawn: %d ms, %d bytes",
            SystemClock.elapsedRealtime() - started, drawn.all.sumOf { it.allocationByteCount },
        )
        // Shared once, so each post that reuses them does not copy their pixels again.
        val kept = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            StatusCharts(drawn.light.asShared(), drawn.dark.asShared(), drawn.smallLight.asShared(), drawn.smallDark.asShared())
        } else {
            drawn
        }
        charts = kept
        chartKey = glance.chartKey
        return kept
    }

    /** Calls [repost] each time Harmonic's notifications are allowed again; the returned function stops it. */
    fun onAllowed(repost: () -> Unit): () -> Unit {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == ALLOWED || !intent.getBooleanExtra(NotificationManager.EXTRA_BLOCKED_STATE, true)) repost()
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED).apply { addAction(ALLOWED) }, ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        return { context.unregisterReceiver(receiver) }
    }

    /**
     * Calls [repost] each time he swipes the notification away (or clears all), so it comes back at
     * once: Android sends its delete intent only for a dismissal, not for the app's own updates or
     * cancel. The returned function stops it.
     */
    fun onDismissed(repost: () -> Unit): () -> Unit {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = repost()
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(DISMISSED), ContextCompat.RECEIVER_NOT_EXPORTED)
        return { context.unregisterReceiver(receiver) }
    }

    // Sent only to this app, and no one can change it.
    private val dismissed by lazy {
        PendingIntent.getBroadcast(context, 0, Intent(DISMISSED).setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE)
    }

    /**
     * Calls [update] each time the screen turns on, so a reading that turned old or missing while it
     * was off shows as soon as it is on; the returned function stops it.
     */
    fun onScreenOn(update: () -> Unit): () -> Unit {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = update()
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_SCREEN_ON), ContextCompat.RECEIVER_NOT_EXPORTED)
        return { context.unregisterReceiver(receiver) }
    }

    // Set up on the first build only: each call is a trip to the system, and the service builds often.
    private var channelMade = false

    private fun channel() {
        if (channelMade) return
        manager.deleteNotificationChannel(CONTROLX2_CHANNEL)
        manager.deleteNotificationChannel(LOW_CHANNEL)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Harmonic", NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
                setShowBadge(false)
            },
        )
        channelMade = true
    }

    companion object {
        /** The id the service posts it under, so each post replaces the last. */
        const val ID = 1
        const val CHANNEL = "harmonic-standing"
        private const val CONTROLX2_CHANNEL = "ControlX2 Background Notification"
        /** The low-importance channel it was on before the chart (#137). */
        private const val LOW_CHANNEL = "harmonic-status"
        private const val DISMISSED = "com.harmonichq.android.STANDING_NOTIFICATION_DISMISSED"
        private const val ALLOWED = "com.harmonichq.android.NOTIFICATIONS_ALLOWED"

        /** Call it when notifications are allowed in Android's prompt, which Android tells no running service of (#309). */
        fun nowAllowed(context: Context) = context.sendBroadcast(Intent(ALLOWED).setPackage(context.packageName))
    }
}
