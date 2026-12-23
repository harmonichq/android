package com.harmonichq.android

import android.app.Notification
import android.app.NotificationManager
import android.service.notification.StatusBarNotification

private val StatusBarNotification.isSummary get() = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0

/** The numbers of the app's notifications Android 16 counts for folding: of default importance or above, and in no group or a group without a summary (GroupHelper in its source). It folds from two. */
internal fun NotificationManager.countedForFolding(): List<Int> {
    val groups = activeNotifications.filter { it.isSummary }.map { it.notification.group }
    return activeNotifications.filter {
        !it.isSummary && it.notification.group !in groups && getNotificationChannel(it.notification.channelId).importance >= NotificationManager.IMPORTANCE_DEFAULT
    }.map { it.id }
}

/** The numbers of the summaries, each of which Android shows as an empty line once its notification is gone. */
internal fun NotificationManager.summaries(): List<Int> = activeNotifications.filter { it.isSummary }.map { it.id }.sorted()

/** The numbers of the notifications that are no summary. */
internal fun NotificationManager.shown(): List<Int> = activeNotifications.filterNot { it.isSummary }.map { it.id }.sorted()

/** What keeps a summary quiet and off the watch: Garmin Connect forwards an ongoing one only at high priority or above. */
internal fun NotificationManager.summariesStayOffTheWatch(): Boolean = activeNotifications.filter { it.isSummary }.all {
    val n = it.notification
    n.flags and Notification.FLAG_ONGOING_EVENT != 0 && n.flags and Notification.FLAG_LOCAL_ONLY != 0 && n.priority < Notification.PRIORITY_HIGH &&
        n.groupAlertBehavior == Notification.GROUP_ALERT_CHILDREN
}
