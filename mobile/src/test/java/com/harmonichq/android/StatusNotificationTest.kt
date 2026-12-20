package com.harmonichq.android

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Harmonic's standing notification: on its own silent channel, alerting once, and
 * showing the pump's status and the newest reading. Every reading here is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class StatusNotificationTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val status = StatusNotification(app)

    private fun built(reading: GlucoseReading? = null) = status.build("Connected to pump", "", reading, null)

    @Test fun `it is on its own channel, named Harmonic, with no sound, vibration or badge`() {
        val n = built()
        assertEquals(StatusNotification.CHANNEL, n.channelId)
        val channel = manager.getNotificationChannel(StatusNotification.CHANNEL)
        assertEquals("Harmonic", channel.name)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertNull(channel.sound)
        assertFalse(channel.shouldVibrate())
        assertFalse(channel.canShowBadge())
    }

    @Test fun `ControlX2's channel is removed`() {
        manager.createNotificationChannel(NotificationChannel("ControlX2 Background Notification", "Endless Service notifications channel", NotificationManager.IMPORTANCE_NONE))
        built()
        assertNull(manager.getNotificationChannel("ControlX2 Background Notification"))
    }

    // Each channel call is a trip to the system, so the removal and the set-up happen on the first build only.
    @Test fun `ControlX2's channel is removed on the first build only`() {
        built()
        manager.createNotificationChannel(NotificationChannel("ControlX2 Background Notification", "Endless Service notifications channel", NotificationManager.IMPORTANCE_NONE))
        built()
        assertNotNull(manager.getNotificationChannel("ControlX2 Background Notification"))
    }

    @Test fun `it alerts once, stays on this phone, and never takes the screen`() {
        val n = built()
        assertTrue("alert once", n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertTrue("local only", n.flags and Notification.FLAG_LOCAL_ONLY != 0)
        assertTrue("ongoing", n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertNull(n.fullScreenIntent)
        assertNull(n.sound)
        assertNull(n.vibrate)
        assertEquals(Notification.CATEGORY_SERVICE, n.category)
    }

    // Garmin Connect 5.31.1 (DefaultGlobalHandler.checkFlags) forwards a foreground-service or ongoing
    // notification to the watch only at PRIORITY_HIGH or above. ControlX2's was PRIORITY_MAX.
    @Test fun `it is below the priority Garmin Connect forwards to the watch`() {
        assertTrue(built().priority < Notification.PRIORITY_HIGH)
    }

    @Test fun `it shows the pump's status and the newest reading`() {
        val n = built(GlucoseReading(1_800_000_000_000L, 123, Trend.FLAT))
        assertEquals("Connected to pump", n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertTrue(n.extras.getCharSequence(Notification.EXTRA_TEXT).toString().startsWith("123 mg/dL at "))
    }

    @Test fun `a reading with no number shows Dexcom's LOW or HIGH`() {
        val n = built(GlucoseReading(1_800_000_000_000L, null, null, Bound.BELOW))
        assertTrue(n.extras.getCharSequence(Notification.EXTRA_TEXT).toString().startsWith("LOW at "))
    }

    @Test fun `with no reading it says so`() {
        assertTrue(built().extras.getCharSequence(Notification.EXTRA_TEXT).toString().startsWith("No reading"))
    }

    @Test fun `it is posted again as soon as Harmonic's notifications are allowed again`() {
        var reposts = 0
        val stop = status.onAllowed { reposts++ }
        app.sendBroadcast(Intent(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED).putExtra(NotificationManager.EXTRA_BLOCKED_STATE, true))
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("not when blocked", 0, reposts)
        app.sendBroadcast(Intent(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED).putExtra(NotificationManager.EXTRA_BLOCKED_STATE, false))
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(1, reposts)
        stop()
    }
}
