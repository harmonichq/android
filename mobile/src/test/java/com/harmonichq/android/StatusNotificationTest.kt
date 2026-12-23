package com.harmonichq.android

import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.PendingIntent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.widget.FrameLayout
import android.widget.ImageView
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import timber.log.Timber
import java.time.Duration

/**
 * Harmonic's standing notification: on its own silent channel, alerting once, and showing the
 * reading as Now does with On board and a chart. Every reading here is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class StatusNotificationTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val now = 1_800_000_000_000L
    private val feed = FakeFeed()
    private val status = StatusNotification(app, feed) { now }

    /** Made-up readings, kept in memory. */
    private class FakeFeed : GlucoseFeed {
        var readings: List<GlucoseReading> = emptyList()
        override fun latest() = readings.lastOrNull()
        override fun since(sinceMs: Long) = readings.filter { it.timeMs >= sinceMs }
        override val changes: StateFlow<GlucoseReading?> = MutableStateFlow(null)
    }

    private fun reading(agoMin: Int, mgdl: Int = 140) = GlucoseReading(now - agoMin * 60_000L, mgdl, Trend.FLAT)

    private fun built(onBoard: Double? = 2.45, connected: Boolean = true) = status.build(status.glance(onBoard, connected), null)

    private val logged = mutableListOf<String>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { logged.add(message) }
    }

    @Test fun `it is on its own channel, named Harmonic, of default importance with no sound, vibration, lights or badge`() {
        val n = built()
        assertEquals("harmonic-standing", n.channelId)
        val channel = manager.getNotificationChannel("harmonic-standing")
        assertEquals("Harmonic", channel.name)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
        assertNull(channel.sound)
        assertFalse(channel.shouldVibrate())
        assertFalse(channel.shouldShowLights())
        assertFalse(channel.canShowBadge())
    }

    @Test fun `ControlX2's channel and the old low channel are removed`() {
        manager.createNotificationChannel(NotificationChannel("ControlX2 Background Notification", "Endless Service notifications channel", NotificationManager.IMPORTANCE_NONE))
        manager.createNotificationChannel(NotificationChannel("harmonic-status", "Harmonic", NotificationManager.IMPORTANCE_LOW))
        built()
        assertNull(manager.getNotificationChannel("ControlX2 Background Notification"))
        assertNull(manager.getNotificationChannel("harmonic-status"))
    }

    // Each channel call is a trip to the system, so the removals and the set-up happen on the first build only.
    @Test fun `the old channels are removed on the first build only`() {
        built()
        manager.createNotificationChannel(NotificationChannel("ControlX2 Background Notification", "Endless Service notifications channel", NotificationManager.IMPORTANCE_NONE))
        manager.createNotificationChannel(NotificationChannel("harmonic-status", "Harmonic", NotificationManager.IMPORTANCE_LOW))
        built()
        assertNotNull(manager.getNotificationChannel("ControlX2 Background Notification"))
        assertNotNull(manager.getNotificationChannel("harmonic-status"))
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

    @Test fun `it shows on the lock screen`() {
        assertEquals(Notification.VISIBILITY_PUBLIC, built().visibility)
    }

    @Test fun `tapping it opens what it was given`() {
        val open = PendingIntent.getActivity(app, 0, Intent(Intent.ACTION_MAIN), PendingIntent.FLAG_IMMUTABLE)
        assertSame(open, status.build(status.glance(2.45, true), open).contentIntent)
    }

    @Test fun `its card is Android's own, not coloured by the app`() {
        val n = built()
        assertFalse(n.extras.getBoolean(Notification.EXTRA_COLORIZED))
        assertEquals(Notification.COLOR_DEFAULT, n.color)
    }

    /** [n] expanded on a card drawn in the light theme, or the dark one with [night]. */
    private fun expandedChart(n: Notification, night: Boolean): Bitmap {
        val config = Configuration(app.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        }
        val shade = app.createConfigurationContext(config)
        val v = n.bigContentView.apply(shade, FrameLayout(shade))
        return (v.findViewById<ImageView>(com.harmonichq.ui.R.id.status_chart).drawable as BitmapDrawable).bitmap
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE) // so the charts are really drawn and can differ
    @Test fun `when the phone's theme changes with nothing else new, each card shows its own theme's chart`() {
        feed.readings = listOf(reading(8), reading(3))
        val glance = status.glance(2.45, true)
        val charts = glance.charts(app)
        RuntimeEnvironment.setQualifiers("+notnight")
        val inLight = built()
        RuntimeEnvironment.setQualifiers("+night")
        val inDark = built()
        assertFalse("the two charts differ", charts.light.sameAs(charts.dark))
        for (n in listOf(inLight, inDark)) {
            assertTrue("light card", expandedChart(n, night = false).sameAs(charts.light))
            assertTrue("dark card", expandedChart(n, night = true).sameAs(charts.dark))
        }
    }

    @Test fun `collapsed and expanded are both its own views, in Android's decorated card`() {
        feed.readings = listOf(reading(3))
        val n = built()
        assertEquals("android.app.Notification\$DecoratedCustomViewStyle", n.extras.getString(Notification.EXTRA_TEMPLATE))
        assertNotNull(n.bigContentView)
        assertNotNull(n.contentView)
    }

    /** [n] collapsed on a card drawn in the light theme, or the dark one with [night]. */
    private fun collapsedChart(n: Notification, night: Boolean): Bitmap {
        val config = Configuration(app.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        }
        val shade = app.createConfigurationContext(config)
        val v = n.contentView.apply(shade, FrameLayout(shade))
        return (v.findViewById<ImageView>(com.harmonichq.ui.R.id.status_chart).drawable as BitmapDrawable).bitmap
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE) // so the sparklines are really drawn and can differ
    @Test fun `collapsed, each card shows its own theme's sparkline`() {
        feed.readings = listOf(reading(8), reading(3))
        val charts = status.glance(2.45, true).charts(app)
        val n = built()
        assertTrue("light card", collapsedChart(n, night = false).sameAs(charts.smallLight))
        assertTrue("dark card", collapsedChart(n, night = true).sameAs(charts.smallDark))
    }

    @Test fun `Android's age counts from the reading's time`() {
        feed.readings = listOf(reading(3))
        val n = built()
        assertEquals(now - 3 * 60_000L, n.`when`)
        assertTrue(n.extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
    }

    @Test fun `with no reading there is no age`() {
        assertFalse(built().extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
    }

    @Test fun `its title and text are its glance's`() {
        feed.readings = listOf(reading(3))
        val glance = status.glance(2.45, true)
        val n = status.build(glance, null)
        assertEquals(glance.title.toString(), n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(glance.text.toString(), n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE) // so a new reading's sparkline really differs
    @Test fun `the chart and sparkline are drawn again only for a new reading, not for On board`() {
        Timber.plant(tree)
        try {
            feed.readings = listOf(reading(8))
            val first = built(onBoard = 2.45)
            val second = built(onBoard = 2.40)
            assertEquals(logged.toString(), 1, logged.count { it.startsWith("Standing notification chart drawn: ") })
            // The sparkline is the one drawn with the chart, not drawn again.
            assertTrue(collapsedChart(second, night = true).sameAs(collapsedChart(first, night = true)))
            feed.readings = listOf(reading(8), reading(3))
            val third = built(onBoard = 2.40)
            assertEquals(logged.toString(), 2, logged.count { it.startsWith("Standing notification chart drawn: ") })
            assertTrue(collapsedChart(third, night = true).sameAs(status.glance(2.40, true).charts(app).smallDark))
        } finally {
            Timber.uproot(tree)
        }
    }

    @Test fun `it sets no alarm or timer of its own`() {
        feed.readings = listOf(reading(3))
        built()
        built(onBoard = 1.0)
        assertTrue(shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.isEmpty())
        assertEquals(Duration.ZERO, shadowOf(Looper.getMainLooper()).nextScheduledTaskTime)
    }

    @Test fun `it looks again each time the screen turns on, until stopped`() {
        var looks = 0
        val stop = status.onScreenOn { looks++ }
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, looks)
        stop()
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, looks)
    }

    @Test fun `swiped away, it calls back, until stopped`() {
        var reposts = 0
        val stop = status.onDismissed { reposts++ }
        val dismissed = built().deleteIntent
        assertNotNull("No delete intent", dismissed)
        dismissed.send()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, reposts)
        stop()
        dismissed.send()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, reposts)
    }

    @Test fun `it is posted again as soon as Harmonic's notifications are allowed again`() {
        var reposts = 0
        val stop = status.onAllowed { reposts++ }
        app.sendBroadcast(Intent(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED).putExtra(NotificationManager.EXTRA_BLOCKED_STATE, true))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("not when blocked", 0, reposts)
        app.sendBroadcast(Intent(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED).putExtra(NotificationManager.EXTRA_BLOCKED_STATE, false))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, reposts)
        // Android sends nothing when its own prompt is answered (#309).
        StatusNotification.nowAllowed(app)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, reposts)
        stop()
    }
}
