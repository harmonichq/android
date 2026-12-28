package com.harmonichq.android

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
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
    // It deletes Harmonic's store and readings and changes night mode and the lock screen, so it refuses any
    // device but an emulator, before anything is granted or touched.
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(OnlyOnAnEmulator()).around(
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
        forgetReadings()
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

    /**
     * The readings are kept apart from the store; a run's readings would otherwise outlive it and drop
     * the next run's as repeats. The service can have them open already, so they are taken out through
     * the store it has open: with their file deleted under it, it could keep no more (#150).
     */
    private fun forgetReadings() {
        val open = Glucose.feed(context)
        val clear = open.javaClass.methods.single { it.name == "clear" }
        clear.parameterTypes.single().enumConstants!!.forEach { source -> clear.invoke(open, source) }
        assertNull("a reading left from an earlier run", open.latest())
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
            // The emulator ships with its keyguard off; the plain swipe one is turned on for the lock pictures only.
            sh("locksettings set-disabled false")
            try {
                bothThemes("never", last)
                // The store drops a reading within 2.5 minutes of one it holds, so each state's newest
                // reading is at least 3 minutes newer than the last state's: high and low add only
                // their newest reading to usual's history.
                for ((state, values, agoMin) in listOf(
                    Triple("none", 140, 40),
                    Triple("old", 140, 20),
                    Triple("usual", 140, 9),
                    Triple("high", 250, 6),
                    Triple("low", 60, 3),
                )) {
                    val kept = SystemClock.elapsedRealtime()
                    Glucose.fromPump(context, readings(values, agoMin))
                    last = waitForPost(last)
                    Log.i(TAG, "$state: reading kept to posted ${SystemClock.elapsedRealtime() - kept} ms")
                    last = bothThemes(state, last)
                }
            } finally {
                sh("locksettings set-disabled true")
                sh("cmd uimode night yes")
            }
            Glucose.fromPump(context, readings(140, 0))
            waitForPost(last)

            measure()
            swipeAway()
        }
    }

    /** 37 made-up readings 5 minutes apart, rising gently to about [to], the last [agoMin] minutes ago. */
    private fun readings(to: Int, agoMin: Int): List<GlucoseReading> {
        val end = System.currentTimeMillis() - agoMin * 60_000L
        return (0..36).map { i ->
            GlucoseReading(end - (36 - i) * 5 * 60_000L, (to - 12 + 12 * sin((i - 28) / 5.0)).roundToInt(), if (i == 36) Trend.FORTY_FIVE_UP else Trend.FLAT)
        }
    }

    /** The standing notification as posted now. The summary [StandsAlone] posts beside it has the same id, and a tag. */
    private fun standing(): StatusBarNotification? =
        manager.activeNotifications.firstOrNull { it.id == StatusNotification.ID && it.tag == null }

    /** The service's notification, once it has been posted again after [after]. */
    private fun waitForPost(after: StatusBarNotification?): StatusBarNotification {
        val until = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < until) {
            val sbn = standing()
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

    /**
     * [state] in the shade and on the lock screen in the dark theme, then the light one. From
     * Android 12 the notification carries both themes, so a theme switch alone posts nothing:
     * [posted], the post showing, is still the one showing after each switch.
     */
    private fun bothThemes(state: String, posted: StatusBarNotification): StatusBarNotification {
        for (theme in listOf("dark", "light")) {
            sh("cmd uimode night ${if (theme == "dark") "yes" else "no"}")
            Thread.sleep(1_500)
            val now = standing()!!
            Log.i(TAG, "$state-$theme: after the theme switch, posted again: ${now.postTime != posted.postTime}")
            assertEquals("a theme switch posted it again", posted.postTime, now.postTime)
            shade("$state-$theme")
            sh("input keyevent KEYCODE_SLEEP")
            Thread.sleep(2_000)
            sh("input keyevent KEYCODE_WAKEUP")
            Thread.sleep(2_500)
            screencap("$state-$theme-lock")
            sh("wm dismiss-keyguard")
            Thread.sleep(1_000)
        }
        sh("cmd uimode night yes")
        Thread.sleep(1_000)
        return standing()!!
    }

    /**
     * Opens the shade and pictures the card as it shows, then collapsed or expanded by a tap on its
     * expander. A slow emulator can take a tap as something else (#150), so one that was not seen to change
     * the card is tried again on the shade opened afresh.
     */
    private fun shade(state: String) {
        val dp = context.resources.displayMetrics.density
        for (tap in 1..TRIES) {
            openShade()
            val row = stillCard() ?: throw AssertionError(NEVER_STILL)
            screencap("$state-${row.shown}")
            Log.i(TAG, "$state: the card showed ${row.shown}, ${(row.bounds.height() / dp).roundToInt()} dp tall, ${(row.bounds.top / dp).roundToInt()} dp from the top, at ${row.bounds.toShortString()} px; ${row.content()}")
            sh("input tap ${row.expander.centerX()} ${row.expander.centerY()}")
            val moved = waitUntil(TAP_MS) { row()?.let { it.expanded != row.expanded } == true }
            val after = stillCard()
            Log.i(TAG, "$state: after a tap on the expander, " + if (after == null) "no still card" else "the card is ${after.shown}, ${(after.bounds.height() / dp).roundToInt()} dp tall, at ${after.bounds.toShortString()} px; ${after.content()}")
            if (after == null && (moved || tap == TRIES)) throw AssertionError(NEVER_STILL)
            val changed = after != null && after.expanded != row.expanded
            screencap(if (changed) "$state-${after.shown}" else "$state-tap-$tap-ignored")
            collapseShade()
            if (changed) return
            Log.i(TAG, "$state: tap $tap was not seen to change the card")
        }
        throw AssertionError("the expander did not change the card")
    }

    /**
     * Harmonic's card in the shade: where it is, where its expander is, whether it is expanded,
     * and where Harmonic's own views inside it are, by id.
     */
    private class Row(val bounds: Rect, val expander: Rect, val expanded: Boolean, val views: Map<String, Rect>) {
        val shown = if (expanded) "expanded" else "collapsed"
    }

    /** Harmonic's own views' sizes in dp, and any cut off by the content it sits in. */
    private fun Row.content(): String {
        val dp = context.resources.displayMetrics.density
        val root = views["status_root"] ?: return "no status_root node"
        val clipped = views.filter { (id, r) -> id != "status_root" && !r.isEmpty && !root.contains(r) }.keys
        return views.entries.joinToString { (id, r) -> "$id ${(r.width() / dp).roundToInt()}x${(r.height() / dp).roundToInt()} dp" } +
            if (clipped.isEmpty()) "; nothing outside status_root" else "; outside status_root: $clipped"
    }

    /**
     * Harmonic's card, read from the shade's windows through this test's UiAutomation: SystemUI's
     * notification row holding Harmonic's own views (a custom collapsed view has no app name in
     * it), and Android's expand button in it, which says "Collapse" while the card is expanded.
     */
    private fun row(): Row? {
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        }
        val ours = "${context.packageName}:id/"
        repeat(6) {
            for (window in automation.windows) {
                val root = window.root ?: continue
                for (row in root.findAccessibilityNodeInfosByViewId("com.android.systemui:id/expandableNotificationRow")) {
                    val inside = mutableListOf<AccessibilityNodeInfo>()
                    fun walk(n: AccessibilityNodeInfo) {
                        inside += n
                        for (i in 0 until n.childCount) n.getChild(i)?.let(::walk)
                    }
                    walk(row)
                    if (inside.none { it.viewIdResourceName?.startsWith(ours) == true }) continue
                    val button = inside.firstOrNull { it.viewIdResourceName == "android:id/expand_button" } ?: continue
                    val views = inside.filter { it.viewIdResourceName?.startsWith(ours) == true }
                        .associate { it.viewIdResourceName!!.substringAfter(":id/") to Rect().also(it::getBoundsInScreen) }
                    return Row(Rect().also(row::getBoundsInScreen), Rect().also(button::getBoundsInScreen), button.contentDescription?.toString() == "Collapse", views)
                }
            }
            Thread.sleep(400)
        }
        Log.i(TAG, "no Harmonic row in windows: ${automation.windows.map { "${it.title} (${it.root?.packageName})" }}")
        return null
    }

    /** Harmonic's card once two reads in a row find it the same, or null if none do in time or [until] is so first. */
    private fun stillCard(until: () -> Boolean = { false }): Row? {
        var last: Row? = null
        var still: Row? = null
        waitUntil(STILL_MS, every = 300) {
            val now = row()
            if (now != null && now.bounds == last?.bounds && now.expanded == last?.expanded) still = now
            last = now
            still != null || until()
        }
        return still
    }

    /** Asks [done] until it is so, for up to [ms]; returns whether it was. */
    private fun waitUntil(ms: Long, every: Long = 50, done: () -> Boolean): Boolean {
        val end = SystemClock.elapsedRealtime() + ms
        while (!done()) {
            if (SystemClock.elapsedRealtime() >= end) return false
            Thread.sleep(every)
        }
        return true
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
        val before = standing()!!
        val built = StatusNotification(context).build(StatusNotification(context).glance(null, false), null)
        val started = SystemClock.elapsedRealtime()
        manager.notify(StatusNotification.ID, built)
        waitForPost(before)
        Log.i(TAG, "notify to active ${SystemClock.elapsedRealtime() - started} ms")
    }

    /**
     * It cannot be dismissed: swiped away, it is posted again at once. A slow emulator can take a swipe
     * as something else (#150), so one that left the same post showing is tried again on the shade
     * opened afresh. Once the card has gone it is never swiped again: the app has to bring it back.
     */
    private fun swipeAway() {
        openShade()
        var card = stillCard() ?: throw AssertionError(NEVER_STILL)
        val before = standing()!!
        var gone: Long? = null
        var back: StatusBarNotification? = null
        // Whether the swipe has taken the card away, back again or not.
        fun dismissed(): Boolean {
            val now = standing()
            if (now == null) gone = gone ?: SystemClock.elapsedRealtime() else if (now.postTime != before.postTime) back = now
            return gone != null || back != null
        }
        var swipes = 0
        var swiped = 0L
        while (true) {
            swipes++
            swiped = SystemClock.elapsedRealtime()
            sh("input swipe ${card.bounds.left + 60} ${card.bounds.centerY()} ${card.bounds.right - 40} ${card.bounds.centerY()} 200")
            if (waitUntil(SWIPE_MS, done = ::dismissed)) break
            screencap("usual-swipe-$swipes-ignored")
            Log.i(TAG, "swipe $swipes did not dismiss the card")
            // Still watched: a card that goes late has to be back in time too.
            collapseShade(until = ::dismissed)
            if (dismissed()) break
            if (swipes == TRIES) throw AssertionError("the swipe did not dismiss the card")
            openShade(until = ::dismissed)
            val again = stillCard(until = ::dismissed)
            if (dismissed()) break
            card = again ?: throw AssertionError(NEVER_STILL)
        }
        gone?.let { at -> waitUntil(at + BACK_MS - SystemClock.elapsedRealtime()) { dismissed(); back != null } }
        Log.i(TAG, "after a sideways swipe, posted again: ${back != null}" + (back?.let { ", ${SystemClock.elapsedRealtime() - swiped} ms after swipe $swipes began" } ?: ""))
        Thread.sleep(1_000)
        screencap("usual-swiped")
        sh("cmd statusbar collapse")
        assertNotNull("not posted again within ${BACK_MS / 1000} s of going", back)
    }

    /** Opens the shade, again if the first ask is lost, until the card shows or [until] is so. */
    private fun openShade(until: () -> Boolean = { false }) {
        repeat(4) {
            sh("cmd statusbar expand-notifications")
            if (waitUntil(1_500, done = until) || row() != null) return
        }
    }

    private fun collapseShade(until: () -> Boolean = { false }) {
        sh("cmd statusbar collapse")
        waitUntil(800, done = until)
    }

    private fun screencap(name: String) = sh("screencap -p /data/local/tmp/status-$name.png")

    private fun sh(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText() }

    private companion object {
        const val TAG = "StatusMeasure"

        /** How often a tap or a swipe that did nothing is made in all. */
        const val TRIES = 3
        const val TAP_MS = 5_000L
        const val SWIPE_MS = 10_000L
        const val STILL_MS = 30_000L
        /** How long the app has to post the notification again once it has gone. */
        const val BACK_MS = 5_000L
        const val NEVER_STILL = "Harmonic's card in the shade never settled"
    }
}
