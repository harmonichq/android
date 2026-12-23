package com.harmonichq.android

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import com.jwoglom.controlx2.R

/**
 * Keeps a notification of Harmonic's on its own (#309). Android 16 and later fold an app's
 * notifications into one line, with no chart and no buttons, once two of them are in no group or in a
 * group without a summary (GroupHelper in Android's source). So each is alone in a group of its own,
 * with a summary: Android shows a group of one as that one, and never the summary.
 *
 * The suggested bolus is the one notification left out, so what the watch gets of it is unchanged; one
 * on its own is not folded. Any other new notification of default importance or above goes through here.
 *
 * A summary is ongoing and of low priority, which Garmin Connect does not send to the watch
 * (StatusNotificationTest). Being ongoing it can outlive its notification, and would then show as an
 * empty line, so whatever takes the notification away also calls [cancel].
 */
internal object StandsAlone {
    fun group(id: Int) = "harmonic-$id"

    fun post(context: Context, id: Int, notification: NotificationCompat.Builder) {
        val n = notification.setGroup(group(id)).build()
        manager(context).notify(id, n)
        summary(context, id, n.channelId, n.contentIntent)
    }

    fun cancel(context: Context, id: Int) {
        cancelSummary(context, id)
        manager(context).cancel(id)
    }

    /** The summary for a notification already posted in [group], as a service's is. */
    fun summary(context: Context, id: Int, channel: String, open: PendingIntent?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return
        manager(context).notify(
            SUMMARY, id,
            NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.harmonic_mark)
                .setGroup(group(id))
                .setGroupSummary(true)
                .setOngoing(true)
                .setLocalOnly(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setShowWhen(false)
                .setContentIntent(open)
                .build(),
        )
    }

    fun cancelSummary(context: Context, id: Int) = manager(context).cancel(SUMMARY, id)

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    /** The tag that tells a summary from the notification with the same number. */
    private const val SUMMARY = "summary"
}
