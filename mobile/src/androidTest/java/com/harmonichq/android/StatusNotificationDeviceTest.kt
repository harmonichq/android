package com.harmonichq.android

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Rect
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.harmonichq.data.HarmonicData
import com.harmonichq.glucose.Glucose
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.jwoglom.controlx2.MainActivity
import com.jwoglom.controlx2.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runners.model.Statement
import org.junit.runner.RunWith
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The standing notification on an emulator's real SystemUI (#137): each reading state posted by
 * the running service, pictured collapsed and expanded in the shade in the dark theme and the
 * light one, and on the lock screen in each, with what it costs logged under [TAG]. Every reading is made up; the emulator
 * has no pump, so every picture reads "Pump not connected".
 *
 * Not for Connor's phone: run it only on the emulator, as #137's work order says.
 */
@RunWith(AndroidJUnit4::class)
class StatusNotificationDeviceTest {
    // It deletes Harmonic's store and changes night mode and the lock screen, so it refuses any
    // device but an emulator, before anything is granted or touched. An emulator's kernel reports
    // its hardware as "ranchu" (API 37's Google Play image: ro.hardware=ranchu), or "goldfish" on old images.
    private val onlyOnAnEmulator = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                assumeTrue("Runs only on an emulator, not on ${Build.HARDWARE}", Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish")
                base.evaluate()
            }
        }
    }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(onlyOnAnEmulator).around(
        GrantPermissionRule.grant(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS,
        ),
    )

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation

    @Before
    fun syntheticStoreOnAPairedPhone() {
        val store = HarmonicData.storeFile(context)
        store.parentFile!!.listFiles()!!.forEach { it.delete() }
        InstrumentationRegistry.getInstrumentation().context.assets.open("harmonic.sqlite").use { from ->
            store.outputStream().use { from.copyTo(it) }
        }
        Prefs(context).apply {
            setTosAccepted(true)
            setPumpSetupComplete(true)
            setAppSetupComplete(true)
            setServiceEnabled(true) // the service posts the notification
        }
    }

    @Test
    fun eachStateInTheShadeAndOnTheLockScreen() {
        sh("cmd uimode night yes")
        ActivityScenario.launch(MainActivity::class.java).use {
            var last = waitForPost(null)
            Log.i(TAG, "density ${context.resources.displayMetrics.density} (${context.resources.displayMetrics.densityDpi} dpi)")
            val channel = manager.getNotificationChannel(StatusNotification.CHANNEL)
            Log.i(TAG, "channel ${channel.id} importance ${channel.importance} lockscreenVisibility ${channel.lockscreenVisibility}")
            sh("input keyevent KEYCODE_HOME")
            bothThemes("never")

            for ((state, agoMin) in listOf("none" to 40, "old" to 20, "usual" to 3)) {
                val kept = SystemClock.elapsedRealtime()
                Glucose.fromPump(context, readings(agoMin))
                last = waitForPost(last)
                Log.i(TAG, "$state: reading kept to posted ${SystemClock.elapsedRealtime() - kept} ms")
                bothThemes(state)
            }

            // The emulator ships with its keyguard off; the plain swipe one is turned on for these pictures only.
            sh("locksettings set-disabled false")
            try {
                for (theme in listOf("dark", "light")) {
                    sh("cmd uimode night ${if (theme == "dark") "yes" else "no"}")
                    Thread.sleep(1_500)
                    sh("input keyevent KEYCODE_SLEEP")
                    Thread.sleep(2_000)
                    sh("input keyevent KEYCODE_WAKEUP")
                    Thread.sleep(2_500)
                    screencap("usual-$theme-lock")
                }
                sh("wm dismiss-keyguard")
                Thread.sleep(1_000)
            } finally {
                sh("locksettings set-disabled true")
                sh("cmd uimode night yes")
            }

            measure()
            swipeAway()
        }
    }

    /** 37 made-up readings 5 minutes apart, rising gently to about 140, the last [agoMin] minutes ago. */
    private fun readings(agoMin: Int): List<GlucoseReading> {
        val end = System.currentTimeMillis() - agoMin * 60_000L
        return (0..36).map { i ->
            GlucoseReading(end - (36 - i) * 5 * 60_000L, (128 + 12 * sin((i - 28) / 5.0)).roundToInt(), if (i == 36) Trend.FORTY_FIVE_UP else Trend.FLAT)
        }
    }

    /** The service's notification, once it has been posted again after [after]. */
    private fun waitForPost(after: StatusBarNotification?): StatusBarNotification {
        val until = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < until) {
            val sbn = manager.activeNotifications.firstOrNull { it.id == StatusNotification.ID }
            if (sbn != null && (after == null || sbn.postTime != after.postTime)) {
                assertEquals(StatusNotification.CHANNEL, sbn.notification.channelId)
                assertFalse("the card is Android's own", sbn.notification.extras.getBoolean(Notification.EXTRA_COLORIZED))
                assertNotNull(sbn.notification.bigContentView)
                return sbn
            }
            Thread.sleep(100)
        }
        throw AssertionError("the standing notification was not posted again")
    }

    /** [state] in the shade in the dark theme, then the light one. */
    private fun bothThemes(state: String) {
        for (theme in listOf("dark", "light")) {
            sh("cmd uimode night ${if (theme == "dark") "yes" else "no"}")
            Thread.sleep(1_500)
            shade("$state-$theme")
        }
        sh("cmd uimode night yes")
        Thread.sleep(1_000)
    }

    /** Opens the shade and pictures the card as it shows, then collapsed or expanded by a tap on its expander. */
    private fun shade(state: String) {
        openShade()
        val row = row() ?: throw AssertionError("no Harmonic card in the shade")
        val first = if (row.expanded) "expanded" else "collapsed"
        screencap("$state-$first")
        val dp = context.resources.displayMetrics.density
        Log.i(TAG, "$state: the card showed $first, ${(row.bounds.height() / dp).roundToInt()} dp tall, ${(row.bounds.top / dp).roundToInt()} dp from the top, at ${row.bounds.toShortString()} px")
        sh("input tap ${row.expander.centerX()} ${row.expander.centerY()}")
        Thread.sleep(1_500)
        val after = row() ?: throw AssertionError("the Harmonic card went from the shade")
        val then = if (after.expanded) "expanded" else "collapsed"
        Log.i(TAG, "$state: after a tap on the expander, the card is $then, ${(after.bounds.height() / dp).roundToInt()} dp tall, at ${after.bounds.toShortString()} px")
        assertTrue("the expander did not change the card", after.expanded != row.expanded)
        screencap("$state-$then")
        sh("cmd statusbar collapse")
        Thread.sleep(800)
    }

    /** Harmonic's card in the shade: where it is, where its expander is, and whether it is expanded. */
    private class Row(val bounds: Rect, val expander: Rect, val expanded: Boolean)

    /**
     * Harmonic's card, read from the shade with `uiautomator dump`, since SystemUI's nodes do not
     * reach this test's own UiAutomation: SystemUI's notification row holding the app name
     * "Harmonic", and Android's expand button in it, which says "Collapse" while the card is expanded.
     */
    private fun row(): Row? {
        repeat(5) {
            sh("uiautomator dump /data/local/tmp/status-ui.xml")
            val xml = sh("cat /data/local/tmp/status-ui.xml")
            if (xml.contains("<hierarchy")) {
                val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(StringReader(xml)))
                val nodes = doc.getElementsByTagName("node")
                for (i in 0 until nodes.length) {
                    val row = nodes.item(i) as Element
                    if (row.getAttribute("resource-id") != "com.android.systemui:id/expandableNotificationRow") continue
                    val inside = row.getElementsByTagName("node").let { list -> (0 until list.length).map { list.item(it) as Element } }
                    if (inside.none { it.getAttribute("resource-id") == "android:id/app_name_text" && it.getAttribute("text") == "Harmonic" }) continue
                    val button = inside.firstOrNull { it.getAttribute("resource-id") == "android:id/expand_button" } ?: continue
                    return Row(bounds(row), bounds(button), button.getAttribute("content-desc") == "Collapse")
                }
            }
            Thread.sleep(500)
        }
        Log.i(TAG, "no Harmonic row in: ${sh("cat /data/local/tmp/status-ui.xml").take(300)}")
        return null
    }

    /** A node's bounds, "[left,top][right,bottom]". */
    private fun bounds(node: Element): Rect {
        val (l, t, r, b) = Regex("""-?\d+""").findAll(node.getAttribute("bounds")).map { it.value.toInt() }.toList()
        return Rect(l, t, r, b)
    }

    private fun measure() {
        val glance = StatusNotification(context).glance(null, false)
        for ((name, at) in listOf("device" to context, "2x" to context.createConfigurationContext(Configuration(context.resources.configuration).apply { densityDpi = 320 }))) {
            val times = (1..20).map {
                val started = System.nanoTime()
                glance.charts(at)
                (System.nanoTime() - started) / 1e6
            }.sorted()
            val charts = glance.charts(at)
            val bitmap = charts.dark
            Log.i(
                TAG,
                "charts at $name (${at.resources.displayMetrics.density}x): ${bitmap.width} x ${bitmap.height} px each, sparklines " +
                    "${charts.smallDark.width} x ${charts.smallDark.height} px each, ${charts.all.sumOf { it.allocationByteCount }} bytes for all four, " +
                    "median draw of all four %.2f ms".format((times[9] + times[10]) / 2),
            )
            if (name == "device") {
                for (dimen in listOf("notification_custom_view_max_image_width", "notification_expanded_custom_view_max_image_height", "notification_custom_view_max_image_height")) {
                    val id = Resources.getSystem().getIdentifier(dimen, "dimen", "android")
                    if (id == 0) {
                        Log.i(TAG, "$dimen absent")
                        continue
                    }
                    val px = Resources.getSystem().getDimensionPixelSize(id)
                    Log.i(TAG, "$dimen $px px")
                    val size = if (dimen.endsWith("width")) bitmap.width else bitmap.height
                    assertTrue("$dimen: $size px over $px px, so it would be scaled", size <= px)
                }
            }
        }
        // Android warns about, and then strips, a notification's custom views over these sizes.
        for (limit in listOf("config_notificationWarnRemoteViewSizeBytes", "config_notificationStripRemoteViewSizeBytes")) {
            val id = Resources.getSystem().getIdentifier(limit, "integer", "android")
            Log.i(TAG, if (id == 0) "$limit absent" else "$limit ${Resources.getSystem().getInteger(id)} bytes")
        }
        val before = manager.activeNotifications.first { it.id == StatusNotification.ID }
        val built = StatusNotification(context).build(StatusNotification(context).glance(null, false), null)
        val started = SystemClock.elapsedRealtime()
        manager.notify(StatusNotification.ID, built)
        waitForPost(before)
        Log.i(TAG, "notify to active ${SystemClock.elapsedRealtime() - started} ms")
    }

    private fun swipeAway() {
        openShade()
        val card = row()?.bounds ?: throw AssertionError("no Harmonic card in the shade")
        val before = manager.activeNotifications.first { it.id == StatusNotification.ID }
        val swiped = SystemClock.elapsedRealtime()
        sh("input swipe ${card.left + 60} ${card.centerY()} ${card.right - 40} ${card.centerY()} 200")
        // It cannot be dismissed: swiped away, it is posted again at once.
        var back: StatusBarNotification? = null
        while (back == null && SystemClock.elapsedRealtime() - swiped < 2_000) {
            back = manager.activeNotifications.firstOrNull { it.id == StatusNotification.ID && it.postTime != before.postTime }
            if (back == null) Thread.sleep(50)
        }
        Log.i(TAG, "after a sideways swipe, posted again: ${back != null}" + (back?.let { ", ${SystemClock.elapsedRealtime() - swiped} ms after the swipe began" } ?: ""))
        Thread.sleep(1_000)
        screencap("usual-swiped")
        sh("cmd statusbar collapse")
        assertNotNull("not posted again within 2 s of a swipe", back)
    }

    /** Opens the shade, again if the first ask is lost, until the card shows. */
    private fun openShade() {
        repeat(4) {
            sh("cmd statusbar expand-notifications")
            Thread.sleep(1_500)
            if (row() != null) return
        }
    }

    private fun screencap(name: String) = sh("screencap -p /data/local/tmp/status-$name.png")

    private fun sh(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText() }

    private companion object {
        const val TAG = "StatusMeasure"
    }
}
