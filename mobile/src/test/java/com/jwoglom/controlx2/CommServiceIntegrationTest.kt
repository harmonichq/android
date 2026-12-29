package com.jwoglom.controlx2

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jwoglom.controlx2.messaging.MessageBusFactory
import com.jwoglom.controlx2.shared.InitiateConfirmedBolusSerializer
import com.jwoglom.controlx2.shared.MessagePaths
import com.jwoglom.controlx2.shared.PumpMessageSerializer
import com.jwoglom.controlx2.shared.messaging.MessageBusSender
import com.jwoglom.controlx2.testutil.RecordingMessageBus
import com.jwoglom.pumpx2.pump.messages.models.InsulinUnit
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ApiVersionRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQIOBRequest
import com.jwoglom.pumpx2.shared.Hex
import androidx.compose.ui.graphics.toArgb
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import com.jwoglom.pumpx2.pump.PumpState
import org.robolectric.shadows.ShadowToast
import com.jwoglom.pumpx2.pump.TandemError
import com.jwoglom.pumpx2.pump.bluetooth.TandemBluetoothHandler
import com.jwoglom.pumpx2.pump.bluetooth.TandemPump
import com.jwoglom.pumpx2.pump.bluetooth.TandemPumpFinder
import com.jwoglom.pumpx2.pump.messages.Packetize
import com.jwoglom.pumpx2.pump.messages.bluetooth.Characteristic
import com.jwoglom.pumpx2.pump.messages.helpers.Bytes
import com.jwoglom.pumpx2.pump.messages.request.control.HistoryLogEraseRequest
import com.jwoglom.pumpx2.pump.messages.request.control.RemoteBgEntryRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ApiVersionResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQIOBResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBatteryV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentEGVGuiDataResponse
import com.welie.blessed.BluetoothPeripheral
import com.welie.blessed.ConnectionState
import com.welie.blessed.HciStatus
import java.time.Instant

/**
 * Integration tests for CommService covering all major behaviors:
 * - Message routing
 * - Response caching
 * - Bolus security
 * - Data forwarding to wear
 * - Pump connection lifecycle
 * - PumpFinder mode
 * - Service lifecycle
 *
 * These tests serve as a safety net before decomposing CommService (Phase 0).
 * They test behavior (message in → message out) rather than implementation details.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class CommServiceIntegrationTest {

    private lateinit var context: Context
    private lateinit var messageBus: RecordingMessageBus
    private lateinit var serviceController: ServiceController<CommService>
    private lateinit var service: CommService
    private lateinit var prefs: SharedPreferences

    // Captured pump reference from TandemBluetoothHandler.getInstance() —
    // this is the Pump inner class instance, typed as TandemPump.
    private var capturedPump: TandemPump? = null
    private val mockPeripheral: BluetoothPeripheral = mockk(relaxed = true)
    private val mockBtHandler: TandemBluetoothHandler = mockk(relaxed = true)

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()

        // Prefs class stores everything in "WearX2" SharedPreferences
        prefs = context.getSharedPreferences("WearX2", Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("tos-accepted", true)
            .putBoolean("service-enabled", true)
            .putBoolean("pumpfinder-service-enabled", false)
            .commit()

        // Create and inject test MessageBus
        messageBus = RecordingMessageBus()
        MessageBusFactory.setInstanceForTesting(messageBus)

        // Mock TandemBluetoothHandler — capture the TandemPump callback
        mockkStatic(TandemBluetoothHandler::class)
        every { TandemBluetoothHandler.getInstance(any(), any(), any()) } answers {
            capturedPump = secondArg<TandemPump>()
            mockBtHandler
        }

        // Mock peripheral name for extractPumpSid()
        every { mockPeripheral.name } returns "tslim X2 ***12345"
        every { mockPeripheral.state } returns ConnectionState.CONNECTED

        // Mock TandemPumpFinder constructor to prevent BT scanning
        mockkConstructor(TandemPumpFinder::class)
        every { anyConstructed<TandemPumpFinder>().startScan() } returns Unit
        every { anyConstructed<TandemPumpFinder>().stop() } returns Unit

        // Build the service via Robolectric
        serviceController = Robolectric.buildService(CommService::class.java)

        // Harmonic (#137): Glucose keeps its reading store for the process, which Robolectric keeps across
        // tests, so one test's made-up readings would show in the next. Forget it, as a new app start does;
        // its test hook is internal to harmonic-glucose.
        com.harmonichq.glucose.Glucose::class.java.getDeclaredField("store").apply { isAccessible = true }.set(null, null)
    }

    @After
    fun teardown() {
        try {
            serviceController.destroy()
        } catch (_: Exception) {}
        MessageBusFactory.setInstanceForTesting(null)
        unmockkAll()
        prefs.edit().clear().commit()
    }

    // --- Helpers ---

    /**
     * Create and start the service in normal (pump comm) mode.
     */
    private fun startServiceNormal() {
        prefs.edit().putBoolean("pumpfinder-service-enabled", false).commit()
        serviceController.create()
        service = serviceController.get()
        // Process pending looper messages
        shadowOf(Looper.getMainLooper()).idle()
        messageBus.clear() // Clear setup messages
    }

    /**
     * Create and start the service in PumpFinder mode.
     */
    private fun startServicePumpFinder() {
        prefs.edit().putBoolean("pumpfinder-service-enabled", true).commit()
        serviceController.create()
        service = serviceController.get()
        shadowOf(Looper.getMainLooper()).idle()
        messageBus.clear()
    }

    /**
     * Send a message to the service as if it came from outside.
     */
    private fun sendMessage(path: String, data: String = "") {
        service.handleMessageReceived(path, data.toByteArray(), "test-node")
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun sendMessage(path: String, data: ByteArray) {
        service.handleMessageReceived(path, data, "test-node")
        shadowOf(Looper.getMainLooper()).idle()
    }

    /**
     * Start service in normal mode, trigger INIT_PUMP_COMM via onStartCommand,
     * and simulate a connected pump using the @VisibleForTesting bridge method.
     * This calls initializeConnection() which sets up real state (session, SID,
     * isConnected) without Thread.sleep loops or external dependencies
     * (NightscoutSyncWorker, HistoryLogFetcher, etc).
     */
    private fun startServiceAndConnectPump() {
        startServiceNormal()
        serviceController.startCommand(0, 0)
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(500) // Let handler thread process INIT_PUMP_COMM
        shadowOf(Looper.getMainLooper()).idle()

        // At this point, INIT_PUMP_COMM has created the Pump and called startScan()
        // Our mock captured the pump reference via getInstance()
        assertNotNull("Pump should have been captured via TandemBluetoothHandler.getInstance()", capturedPump)

        // Use the @VisibleForTesting method to set up connected state
        service.simulateConnectedPump(mockPeripheral)

        messageBus.clear()
    }

    /**
     * Access the lastResponseMessage cache on CommService via pumpCommState.
     */
    @Suppress("UNCHECKED_CAST")
    private fun getLastResponseMessageCache(): MutableMap<Pair<Characteristic, Byte>, Pair<com.jwoglom.pumpx2.pump.messages.Message, Instant>> {
        return service.pumpCommState.lastResponseMessage
    }

    /**
     * Populate the response cache with a message, as if it had been received from the pump.
     */
    private fun populateCache(message: com.jwoglom.pumpx2.pump.messages.Message, age: Instant = Instant.now()) {
        val cache = getLastResponseMessageCache()
        cache[Pair(message.characteristic, message.opCode())] = Pair(message, age)
    }

    // =========================================================================
    // Service Lifecycle
    // =========================================================================

    @Test
    fun service_onCreate_normalMode_createsPumpCommHandler() {
        startServiceNormal()
        // Service should have registered a message listener on the bus
        // and be in normal comm mode. Verify by checking it responds to
        // service status request with comm-started (not pump-finder-started)
        sendMessage(MessagePaths.TO_SERVER_REQUEST_SERVICE_STATUS)
        assertTrue(
            "Expected /to-server/comm-started",
            messageBus.hasMessage(MessagePaths.TO_SERVER_COMM_STARTED)
        )
        assertFalse(
            "Should NOT send pump-finder-started in normal mode",
            messageBus.hasMessage(MessagePaths.TO_SERVER_PUMP_FINDER_STARTED)
        )
    }

    @Test
    fun service_onCreate_pumpFinderMode_createsPumpFinderHandler() {
        startServicePumpFinder()
        sendMessage(MessagePaths.TO_SERVER_REQUEST_SERVICE_STATUS)
        assertTrue(
            "Expected /to-server/pump-finder-started",
            messageBus.hasMessage(MessagePaths.TO_SERVER_PUMP_FINDER_STARTED)
        )
        assertFalse(
            "Should NOT send comm-started in pump-finder mode",
            messageBus.hasMessage(MessagePaths.TO_SERVER_COMM_STARTED)
        )
    }

    @Test
    fun service_onCreate_tosNotAccepted_shortCircuits() {
        prefs.edit().putBoolean("tos-accepted", false).commit()
        serviceController.create()
        service = serviceController.get()
        shadowOf(Looper.getMainLooper()).idle()
        // When TOS is not accepted, service should not set up handlers.
        // Sending a message should not crash (handlers are null).
        // And no status messages should have been sent.
        val statusMessages = messageBus.messagesForPath(MessagePaths.TO_SERVER_COMM_STARTED) +
            messageBus.messagesForPath(MessagePaths.TO_SERVER_PUMP_FINDER_STARTED)
        assertTrue("No status messages expected when TOS not accepted", statusMessages.isEmpty())
    }

    @Test
    fun service_onCreate_serviceDisabled_shortCircuits() {
        prefs.edit().putBoolean("service-enabled", false).commit()
        serviceController.create()
        service = serviceController.get()
        shadowOf(Looper.getMainLooper()).idle()
        val statusMessages = messageBus.messagesForPath(MessagePaths.TO_SERVER_COMM_STARTED) +
            messageBus.messagesForPath(MessagePaths.TO_SERVER_PUMP_FINDER_STARTED)
        assertTrue("No status messages expected when service disabled", statusMessages.isEmpty())
    }

    @Test
    fun service_onStartCommand_alreadyRunning_noop() {
        startServiceNormal()
        serviceController.startCommand(0, 0)
        shadowOf(Looper.getMainLooper()).idle()
        // Second start should be ignored (no duplicate init)
        serviceController.startCommand(0, 0)
        shadowOf(Looper.getMainLooper()).idle()
        // Service should still function normally
        sendMessage(MessagePaths.TO_SERVER_REQUEST_SERVICE_STATUS)
        assertTrue(messageBus.hasMessage(MessagePaths.TO_SERVER_COMM_STARTED))
    }

    // Harmonic (#159): a pop-up here covered the tab bar at each start.
    @Test
    fun service_onStartCommand_showsNoPopUp() {
        startServiceNormal()
        serviceController.startCommand(0, 0)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, ShadowToast.shownToastCount())
    }

    // Harmonic (#309): ControlX2 told its own server about the phone and the pump half a minute after each start.
    @Test
    fun service_contactsNoServerOfControlX2s() {
        startServiceNormal()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(2))
        assertFalse("ControlX2's update check is still here", runCatching { Class.forName("com.jwoglom.controlx2.util.AppVersionCheckKt") }.isSuccess)
        assertFalse("Volley, which only that check used, is still here", runCatching { Class.forName("com.android.volley.toolbox.Volley") }.isSuccess)
    }

    // Harmonic (#309): the pairing code is never logged.
    @Test
    fun pairingCode_isNotLogged() {
        val logged = java.util.concurrent.CopyOnWriteArrayList<String>()
        val tree = object : timber.log.Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { logged.add(message) }
        }
        startServiceNormal()
        timber.log.Timber.plant(tree)
        try {
            sendMessage(MessagePaths.TO_SERVER_SET_PAIRING_CODE, "000111")
        } finally {
            timber.log.Timber.uproot(tree)
        }
        assertTrue(logged.toString(), logged.any { MessagePaths.TO_SERVER_SET_PAIRING_CODE in it })
        assertFalse(logged.toString(), logged.any { "000111" in it })
    }

    // Harmonic: swiping the app away from recents must not end the service,
    // or Dexcom readings, the pump link and the watch stop until it is reopened.
    @Test
    fun service_onTaskRemoved_keepsRunningInForeground() {
        mockkStatic("com.jwoglom.controlx2.shared.util.AppReloadKt")
        every { com.jwoglom.controlx2.shared.util.triggerAppReload(any(), any()) } returns Unit
        startServiceNormal()
        serviceController.startCommand(0, 0)
        shadowOf(Looper.getMainLooper()).idle()

        service.onTaskRemoved(null)
        shadowOf(Looper.getMainLooper()).idle()

        io.mockk.verify(exactly = 0) { com.jwoglom.controlx2.shared.util.triggerAppReload(any(), any()) }
        assertFalse("Service stopped itself", shadowOf(service).isStoppedBySelf)
        assertFalse("Service left the foreground", shadowOf(service).isForegroundStopped)
        assertNotNull(shadowOf(service).lastForegroundNotification)
        sendMessage(MessagePaths.TO_SERVER_REQUEST_SERVICE_STATUS)
        assertTrue(messageBus.hasMessage(MessagePaths.TO_SERVER_COMM_STARTED))
    }

    // Harmonic: Android 12+ refuses a foreground start from the background, as when the
    // system restarts the service after killing it. That must not crash the app.
    @Test
    @Config(shadows = [com.jwoglom.controlx2.testutil.RefusingForegroundService::class])
    fun service_foregroundStartRefused_stopsWithoutCrashing() {
        startServiceNormal()

        serviceController.startCommand(0, 0)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("Service did not stop itself", shadowOf(service).isStoppedBySelf)
    }

    // =========================================================================
    // Message Routing
    // =========================================================================

    @Test
    fun routing_serviceStatusAcknowledged_stopsPolling() {
        startServiceNormal()
        // After acknowledgment, requesting status should still respond,
        // but the periodic sender should stop (we verify no duplicate sends)
        sendMessage(MessagePaths.TO_SERVER_SERVICE_STATUS_ACKNOWLEDGED)
        messageBus.clear()
        // Now advance time — no periodic status should be sent
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(5))
        assertFalse(
            "No periodic comm-started after acknowledgment",
            messageBus.hasMessage(MessagePaths.TO_SERVER_COMM_STARTED)
        )
    }

    // Harmonic: started with no screen (after a reboot or an update), nothing acknowledges;
    // the service stops announcing itself after about 30 s instead of every 2 s for ever.
    @Test
    fun routing_serviceStatusUnacknowledged_stopsAfterFifteenSends() {
        serviceController.create()
        service = serviceController.get()
        // 80 s in 2 s steps. The service's own thread runs as the clock moves, but can miss a
        // step and wait 2 s of real time, so each step leaves it a quarter second.
        repeat(40) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
            Thread.sleep(250)
        }
        assertEquals(15, messageBus.messagesForPath(MessagePaths.TO_SERVER_COMM_STARTED).size)
    }

    // Harmonic: posting the standing notification again when nothing on it changed only costs battery.
    @Test
    fun notification_unchanged_isNotPostedAgain() {
        startServiceNormal()
        service.updateNotification("Connected to pump")
        val posted = shadowOf(service).lastForegroundNotification
        assertNotNull(posted)
        service.updateNotification()
        assertSame("Reposted with nothing changed", posted, shadowOf(service).lastForegroundNotification)
        service.updateNotification("Disconnected from pump")
        assertSame("The pump's status text is no longer shown", posted, shadowOf(service).lastForegroundNotification)
        service.sendWearCommMessage(MessagePaths.FROM_PUMP_PUMP_CONNECTED, "made-up pump".toByteArray())
        assertNotSame("Not posted when the pump connected", posted, shadowOf(service).lastForegroundNotification)
    }

    // Harmonic (#137): the notification cannot be dismissed, so a swiped card is posted again at once.
    @Test
    fun notification_swipedAway_isPostedAgainAtOnce_eachTime() {
        keepReading(3)
        startServiceNormal()
        val posted = shadowOf(service).lastForegroundNotification
        assertNotNull(posted)
        posted.deleteIntent.send()
        shadowOf(Looper.getMainLooper()).idle()
        val again = shadowOf(service).lastForegroundNotification
        assertNotSame("Not posted again after a swipe", posted, again)
        assertEquals(posted.extras.getCharSequence(android.app.Notification.EXTRA_TITLE).toString(), again.extras.getCharSequence(android.app.Notification.EXTRA_TITLE).toString())
        assertEquals(posted.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString(), again.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString())
        again.deleteIntent.send()
        shadowOf(Looper.getMainLooper()).idle()
        assertNotSame("Not posted again after a second swipe", again, shadowOf(service).lastForegroundNotification)
    }

    // Harmonic (#309): Android 16 folds it with a suggestion unless its group has a summary, which goes when it does.
    @Test
    @Config(sdk = [36])
    fun notification_hasItsOwnGroupUntilTheServiceEnds() {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        fun summaries() = manager.activeNotifications.map { it.notification }.filter { it.flags and android.app.Notification.FLAG_GROUP_SUMMARY != 0 }
        keepReading(3)
        startServiceNormal()
        val posted = shadowOf(service).lastForegroundNotification
        assertNotNull(posted.group)
        assertEquals(listOf(posted.group), summaries().map { it.group })
        assertTrue("Garmin Connect would send it to the watch", summaries().single().priority < android.app.Notification.PRIORITY_HIGH)
        posted.deleteIntent.send()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Not posted again after a swipe", 1, summaries().size)
        serviceController.destroy()
        assertEquals(0, summaries().size)
        // The pump's thread can still report.
        service.updateNotificationWithPumpData(ControlIQIOBResponse(1450, 0, 0, 0, 0))
        assertEquals("A summary with no notification", 0, summaries().size)
    }

    // Harmonic (#137): made-up readings, kept as the pump's, [agoMin] minutes before the phone's clock.
    private fun keepReading(agoMin: Int, mgdl: Int = 140) {
        val t = System.currentTimeMillis() - agoMin * 60_000L
        com.harmonichq.glucose.Glucose.fromPump(context, listOf(com.harmonichq.glucose.GlucoseReading(t, mgdl, com.harmonichq.glucose.Trend.FLAT)))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun tint(color: androidx.compose.ui.graphics.Color) =
        android.graphics.PorterDuffColorFilter(color.toArgb(), android.graphics.PorterDuff.Mode.SRC_ATOP)

    // The posted notification's number, expanded on a dark card, as Android would show it.
    private fun postedNumberTint(): android.graphics.ColorFilter? {
        val config = android.content.res.Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        val shade = context.createConfigurationContext(config)
        val expanded = shadowOf(service).lastForegroundNotification.bigContentView.apply(shade, android.widget.FrameLayout(shade))
        return expanded.findViewById<android.widget.ImageView>(com.harmonichq.ui.R.id.status_number).colorFilter
    }

    @Test
    fun notification_newReadingWithTheSameNumber_isPostedAgain() {
        keepReading(5)
        startServiceNormal()
        val posted = shadowOf(service).lastForegroundNotification
        assertNotNull(posted)
        keepReading(0)
        assertNotSame("Not posted for a new reading", posted, shadowOf(service).lastForegroundNotification)
    }

    @Test
    fun notification_onBoardHundredths_isPostedAgain_battery_isNot() {
        startServiceNormal()
        service.updateNotificationWithPumpData(ControlIQIOBResponse(1450, 0, 0, 0, 0))
        val posted = shadowOf(service).lastForegroundNotification
        service.updateNotificationWithPumpData(ControlIQIOBResponse(1460, 0, 0, 0, 0))
        val onBoardChanged = shadowOf(service).lastForegroundNotification
        assertNotSame("Not posted when On board changed", posted, onBoardChanged)
        service.updateNotificationWithPumpData(CurrentBatteryV2Response(0, 66, 0, 0, 0, 0, 0))
        assertSame("Posted when only the battery changed", onBoardChanged, shadowOf(service).lastForegroundNotification)
    }

    @Test
    fun notification_pumpNotConnectedAfterConnected_saysSo() {
        startServiceNormal()
        service.sendWearCommMessage(MessagePaths.FROM_PUMP_PUMP_CONNECTED, "made-up pump".toByteArray())
        service.sendWearCommMessage(MessagePaths.FROM_PUMP_PUMP_NOT_CONNECTED, "not_connected".toByteArray())
        assertEquals(
            "Pump not connected",
            shadowOf(service).lastForegroundNotification.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString(),
        )
    }

    /**
     * Keeps a made-up reading a few seconds short of turning old, and returns when it does by the
     * phone's clock. Robolectric's looper clock does not move the phone's clock (System.currentTimeMillis),
     * so the reading ages in real time; the looper clock then stands for the time with the screen off.
     */
    private fun keepReadingAboutToTurnOld(): Long {
        val t = System.currentTimeMillis() - OLD_AFTER_MS + 8_000L
        com.harmonichq.glucose.Glucose.fromPump(context, listOf(com.harmonichq.glucose.GlucoseReading(t, 140, com.harmonichq.glucose.Trend.FLAT)))
        shadowOf(Looper.getMainLooper()).idle()
        return t + OLD_AFTER_MS + 1_000L
    }

    // A reading turns old after 10 minutes, as on Now: NowModel.OLD_AFTER_MS in harmonic-ui, which is internal to that module.
    private val OLD_AFTER_MS = 10 * 60_000L

    private fun waitUntil(ms: Long) = Thread.sleep(maxOf(0L, ms - System.currentTimeMillis()))

    // The collapsed card sizes its number and hides its warning by the phone's font size when it
    // is built, so a new font size posts it again; from Android 12 a theme change alone does not.
    @Test
    fun notification_fontSizeChange_postsItAgain_themeChangeDoesNot() {
        startServiceNormal()
        val first = shadowOf(service).lastForegroundNotification
        RuntimeEnvironment.setQualifiers("+night")
        service.onConfigurationChanged(service.resources.configuration)
        shadowOf(Looper.getMainLooper()).idle()
        assertSame("posted again for a theme change", first, shadowOf(service).lastForegroundNotification)
        RuntimeEnvironment.setFontScale(1.3f)
        service.onConfigurationChanged(service.resources.configuration)
        shadowOf(Looper.getMainLooper()).idle()
        assertNotSame("not posted again for a new font size", first, shadowOf(service).lastForegroundNotification)
    }

    @Test
    fun notification_readingTurnsOld_showsByTheNextRefresh() {
        val old = keepReadingAboutToTurnOld()
        startServiceNormal()
        val inRange = shadowOf(service).lastForegroundNotification
        assertEquals(tint(com.harmonichq.ui.theme.CardPalette.Dark.ink), postedNumberTint())
        waitUntil(old)
        // The 5-minute refresh, in 10 s steps. The service's own thread runs as the clock moves, but
        // can miss a step, so each step leaves it a little real time.
        repeat(24) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(10))
            Thread.sleep(50)
        }
        assertSame("Posted before the refresh", inRange, shadowOf(service).lastForegroundNotification)
        repeat(12) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(10))
            Thread.sleep(50)
        }
        assertEquals(tint(com.harmonichq.ui.theme.CardPalette.Dark.meta), postedNumberTint())
    }

    @Test
    fun notification_readingTurnsOld_showsWhenTheScreenTurnsOn() {
        val old = keepReadingAboutToTurnOld()
        startServiceNormal()
        val inRange = shadowOf(service).lastForegroundNotification
        assertEquals(tint(com.harmonichq.ui.theme.CardPalette.Dark.ink), postedNumberTint())
        waitUntil(old)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(2))
        assertSame("Posted with no event to look again", inRange, shadowOf(service).lastForegroundNotification)
        context.sendBroadcast(android.content.Intent(android.content.Intent.ACTION_SCREEN_ON))
        shadowOf(Looper.getMainLooper()).idle()
        val oldPosted = shadowOf(service).lastForegroundNotification
        assertNotSame("Not posted when the screen turned on", inRange, oldPosted)
        assertEquals(tint(com.harmonichq.ui.theme.CardPalette.Dark.meta), postedNumberTint())
        context.sendBroadcast(android.content.Intent(android.content.Intent.ACTION_SCREEN_ON))
        shadowOf(Looper.getMainLooper()).idle()
        assertSame("Posted again with nothing changed", oldPosted, shadowOf(service).lastForegroundNotification)
    }

    @Test
    fun notification_unchanged_isPostedAgainWhenNotificationsAreAllowedAgain() {
        startServiceNormal()
        service.updateNotification("Connected to pump")
        val posted = shadowOf(service).lastForegroundNotification
        context.sendBroadcast(
            android.content.Intent(android.app.NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED)
                .putExtra(android.app.NotificationManager.EXTRA_BLOCKED_STATE, false)
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertNotSame("Not posted again when allowed", posted, shadowOf(service).lastForegroundNotification)
    }

    // Harmonic: pump messages are logged under L:Messages already; the service does not log each payload again.
    @Test
    fun sendWearCommMessage_doesNotLogPumpPayloads() {
        startServiceNormal()
        val logged = java.util.concurrent.CopyOnWriteArrayList<String>()
        val tree = object : timber.log.Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { logged.add(message) }
        }
        timber.log.Timber.plant(tree)
        try {
            service.sendWearCommMessage(MessagePaths.FROM_PUMP_RECEIVE_MESSAGE, "pump-payload".toByteArray())
            service.sendWearCommMessage(MessagePaths.TO_SERVER_COMM_STARTED, "".toByteArray())
        } finally {
            timber.log.Timber.uproot(tree)
        }
        assertTrue(messageBus.hasMessage(MessagePaths.FROM_PUMP_RECEIVE_MESSAGE))
        assertFalse(logged.toString(), logged.any { it.contains("pump-payload") })
        assertTrue(logged.toString(), logged.any { it.contains(MessagePaths.TO_SERVER_COMM_STARTED) })
    }


    // =========================================================================
    // Bolus Security
    // =========================================================================

    @Test
    fun bolus_bolusCommandOnNormalPath_rejected() {
        startServiceNormal()
        // InitiateBolusRequest on the normal SEND_PUMP_COMMAND path should be blocked
        val bolusRequest = InitiateBolusRequest(1000, 1, 0, 0, 0, 0, 0, 0)
        val msgBytes = PumpMessageSerializer.toBytes(bolusRequest)
        sendMessage(MessagePaths.TO_PUMP_COMMAND, msgBytes)
        shadowOf(Looper.getMainLooper()).idle()
        // The bolus should be blocked (logged as "SEND_PUMP_COMMAND blocked bolus command")
        // It should NOT be forwarded to the pump
        // We verify it doesn't crash and doesn't send a bolus confirmation
        assertFalse(
            "Bolus should not be confirmed via normal command path",
            messageBus.hasMessage(MessagePaths.TO_CLIENT_BOLUS_BLOCKED_SIGNATURE)
        )
    }

    @Test
    fun bolus_confirmRequest_phone_createsConfirmation() {
        startServiceNormal()
        // Enable insulin delivery
        prefs.edit().putBoolean("insulin-delivery-actions", true).commit()
        // Set threshold high so notification is created
        prefs.edit().putLong("bolus-confirmation-insulin-threshold", 0).commit()

        val bolusRequest = InitiateBolusRequest(1000, 1, 0, 0, 0, 0, 0, 0)
        val msgBytes = PumpMessageSerializer.toBytes(bolusRequest)
        sendMessage(MessagePaths.TO_SERVER_BOLUS_REQUEST_PHONE, msgBytes)
        shadowOf(Looper.getMainLooper()).idle()

        // Should set up bolus prefs
        assertNotNull(
            "initiateBolusRequest should be stored",
            prefs.getString("initiateBolusRequest", null)
        )
        assertNotNull(
            "initiateBolusSecret should be stored",
            prefs.getString("initiateBolusSecret", null)
        )
        assertEquals("phone", prefs.getString("initiateBolusSource", null))
    }

    @Test
    fun bolus_confirmRequest_wear_createsConfirmation() {
        startServiceNormal()
        prefs.edit().putBoolean("insulin-delivery-actions", true).commit()
        prefs.edit().putLong("bolus-confirmation-insulin-threshold", 0).commit()

        val bolusRequest = InitiateBolusRequest(1000, 1, 0, 0, 0, 0, 0, 0)
        val msgBytes = PumpMessageSerializer.toBytes(bolusRequest)
        sendMessage(MessagePaths.TO_SERVER_BOLUS_REQUEST_WEAR, msgBytes)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("wear", prefs.getString("initiateBolusSource", null))
        // Should also broadcast threshold and auto-approve timeout to wear
        assertTrue(messageBus.hasMessage(MessagePaths.TO_CLIENT_BOLUS_MIN_NOTIFY_THRESHOLD))
        assertTrue(messageBus.hasMessage(MessagePaths.TO_CLIENT_WEAR_AUTO_APPROVE_TIMEOUT))
    }

    @Test
    fun bolus_initiateConfirmedBolus_validSignature_forwardedToHandler() {
        startServiceNormal()
        prefs.edit().putBoolean("insulin-delivery-actions", true).commit()

        // Set up the secret in prefs (mimicking the confirmBolusRequest flow)
        val secret = Hex.encodeHexString(Bytes.getSecureRandom10Bytes())
        prefs.edit().putString("initiateBolusSecret", secret).commit()

        // Create a signed bolus message
        val bolusRequest = InitiateBolusRequest(1000, 1, 0, 0, 0, 0, 0, 0)
        val signedBytes = InitiateConfirmedBolusSerializer.toBytes(secret, bolusRequest)

        sendMessage(MessagePaths.TO_SERVER_INITIATE_CONFIRMED_BOLUS, signedBytes)
        shadowOf(Looper.getMainLooper()).idle()

        // Should NOT send blocked-bolus-signature since signature is valid
        assertFalse(
            "Valid signature should not be blocked",
            messageBus.hasMessage(MessagePaths.TO_CLIENT_BLOCKED_BOLUS_SIGNATURE)
        )
    }

    @Test
    fun bolus_initiateConfirmedBolus_invalidSignature_blocked() {
        startServiceNormal()

        // Set up a different secret than what we sign with
        prefs.edit().putString("initiateBolusSecret", "correct-secret").commit()

        // Sign with wrong secret
        val bolusRequest = InitiateBolusRequest(1000, 1, 0, 0, 0, 0, 0, 0)
        val signedBytes = InitiateConfirmedBolusSerializer.toBytes("wrong-secret", bolusRequest)

        sendMessage(MessagePaths.TO_SERVER_INITIATE_CONFIRMED_BOLUS, signedBytes)
        shadowOf(Looper.getMainLooper()).idle()

        // Should send blocked-bolus-signature
        assertTrue(
            "Invalid signature should be blocked",
            messageBus.hasMessage(MessagePaths.TO_CLIENT_BLOCKED_BOLUS_SIGNATURE)
        )
    }

    @Test
    fun bolus_cancel_clearsBolusPrefs() {
        startServiceNormal()

        // Set up bolus prefs
        prefs.edit()
            .putString("initiateBolusRequest", "test-hex")
            .putString("initiateBolusSecret", "secret")
            .putLong("initiateBolusTime", System.currentTimeMillis())
            .commit()

        sendMessage(MessagePaths.TO_SERVER_BOLUS_CANCEL)

        // initiateBolusRequest and initiateBolusTime should be cleared
        assertNull(prefs.getString("initiateBolusRequest", null))
        assertEquals(0L, prefs.getLong("initiateBolusTime", 0L))
    }

    // =========================================================================
    // Data Forwarding to Wear
    // =========================================================================

    @Test
    fun sendWearCommMessage_sendsViaMessageBus() {
        startServiceNormal()
        service.sendWearCommMessage("/test/path", "test-data".toByteArray())
        assertTrue(messageBus.hasMessage("/test/path"))
        assertEquals(
            MessageBusSender.COMM_SERVICE,
            messageBus.lastMessage("/test/path")?.sender
        )
    }

    @Test
    fun sendWearCommMessage_preservesData() {
        startServiceNormal()
        val data = "hello-world"
        service.sendWearCommMessage("/test/data-check", data.toByteArray())
        val msg = messageBus.lastMessage("/test/data-check")
        assertNotNull(msg)
        assertEquals(data, msg!!.dataString)
    }

    // =========================================================================
    // Pump Connection Lifecycle
    // =========================================================================

    @Test
    fun lifecycle_isPumpConnected_whenNotConnected_sendsPumpNotConnected() {
        startServiceNormal()
        sendMessage(MessagePaths.TO_SERVER_IS_PUMP_CONNECTED)

        // Need to process the Handler message
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(100) // Allow handler thread to process
        shadowOf(Looper.getMainLooper()).idle()

        // Since pump was never initialized in test, should get not-connected
        assertTrue(
            "Expected pump-not-connected when pump handler not initialized",
            messageBus.hasMessage(MessagePaths.FROM_PUMP_PUMP_NOT_CONNECTED)
        )
    }

    @Test
    fun lifecycle_pumpReadyForHistoryFetch_whenNoSession_returnsFalse() {
        startServiceNormal()
        assertFalse(
            "No active session, should return false",
            service.isPumpReadyForHistoryFetch()
        )
    }

    @Test
    fun lifecycle_getPumpSession_whenNoSession_returnsNull() {
        startServiceNormal()
        assertNull(
            "No active session, should return null",
            service.getPumpSession()
        )
    }

    // PumpX2 reconnects by itself after a disconnect or a failed connection, but after a third drop
    // before the pump answers its sign-on it only reports an error (#127), so the service has to start
    // the next attempt.

    private fun startServiceAndLosePump() {
        startServiceAndConnectPump()
        capturedPump!!.onPumpDisconnected(mockPeripheral, HciStatus.CONNECTION_TIMEOUT)
        clearAttempts()
    }

    /**
     * The pump links again but drops before it signs on, and PumpX2 pauses without reporting the
     * disconnect, so the service still holds the old link.
     */
    private fun pauseBeforeSignOn(bondState: String = "BONDED") {
        every { mockPeripheral.state } returns ConnectionState.CONNECTED
        Packetize.txId.increment() // so the service leaves signing on to another app, and sends the mock nothing
        try {
            capturedPump!!.onInitialPumpConnection(mockPeripheral)
        } finally {
            Packetize.txId.reset()
        }
        every { mockPeripheral.state } returns ConnectionState.DISCONNECTED
        capturedPump!!.onPumpCriticalError(mockPeripheral, TandemError.PAIRING_PROMPT_NOT_ACCEPTED_YET.withExtra("retryAttempt=3, bondState=$bondState"))
        Thread.sleep(50)
    }

    private fun clearAttempts() = io.mockk.clearMocks(mockBtHandler, answers = false)

    private fun assertAttempts(count: Int) = verify(exactly = count) { mockBtHandler.startScan() }

    /** Moves the clock in 1 s steps, leaving the service's own thread a little real time in each. */
    private fun pass(seconds: Int) = repeat(seconds) {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        Thread.sleep(20)
    }

    @Test
    fun reconnect_eachTimeAPairedPumpDropsBeforeSignOn_triesAgain_waitingLongerUpToAMinute() {
        startServiceAndLosePump()
        for (wait in listOf(2, 4, 8, 16, 32, 60, 60)) {
            pauseBeforeSignOn()
            pass(wait - 1)
            assertAttempts(0)
            pass(2)
            assertAttempts(1)
            clearAttempts()
        }
    }

    @Test
    fun reconnect_onceConnected_dropsThePendingAttempt_andStartsOverFromAShortWait() {
        startServiceAndLosePump()
        repeat(3) { pauseBeforeSignOn(); pass(10) }
        pauseBeforeSignOn()
        service.simulateConnectedPump(mockPeripheral)
        clearAttempts()
        pass(70)
        assertAttempts(0)

        capturedPump!!.onPumpDisconnected(mockPeripheral, HciStatus.CONNECTION_TIMEOUT)
        pauseBeforeSignOn()
        pass(3)
        assertAttempts(1)
    }

    @Test
    fun reconnect_afterAFailedConnection_leavesTheRetryToPumpX2() {
        startServiceAndLosePump()
        for (status in listOf(HciStatus.UNKNOWN_STATUS_CODE, HciStatus.AUTHENTICATION_FAILURE)) {
            capturedPump!!.onPumpCriticalError(mockPeripheral, TandemError.BT_CONNECTION_FAILED.withExtra("status: $status"))
            pass(70)
            assertAttempts(0)
        }
    }

    @Test
    fun reconnect_ifTheLinkIsUpAgainWhenTheWaitEnds_leavesItAlone() {
        startServiceAndLosePump()
        pauseBeforeSignOn()
        every { mockPeripheral.state } returns ConnectionState.CONNECTED
        pass(70)
        assertAttempts(0)
    }

    @Test
    fun reconnect_whenThePairingPromptWasMissed_waitsForTheUser_thenTriesWhenTheAppOpens() {
        startServiceAndLosePump()
        pauseBeforeSignOn("NONE")
        pass(70)
        assertAttempts(0)
        sendMessage(MessagePaths.TO_SERVER_IS_PUMP_CONNECTED, "onResume")
        Thread.sleep(100)
        assertAttempts(1)
    }

    @Test
    fun reconnect_openingTheApp_triesAtOnce() {
        startServiceAndLosePump()
        every { mockPeripheral.state } returns ConnectionState.DISCONNECTED
        sendMessage(MessagePaths.TO_SERVER_IS_PUMP_CONNECTED, "onResume")
        Thread.sleep(100)
        assertAttempts(1)
    }

    @Test
    fun reconnect_openingTheAppWhileConnected_leavesTheConnectionAlone() {
        startServiceAndConnectPump()
        clearAttempts()
        sendMessage(MessagePaths.TO_SERVER_IS_PUMP_CONNECTED, "onResume")
        Thread.sleep(100)
        assertAttempts(0)
    }

    @Test
    fun reconnect_afterTheConnectionIsStopped_neverTries() {
        startServiceAndLosePump()
        pauseBeforeSignOn()
        sendMessage(MessagePaths.TO_SERVER_STOP_COMM, "invalid_pairing_code")
        Thread.sleep(100)
        sendMessage(MessagePaths.TO_SERVER_IS_PUMP_CONNECTED, "onResume")
        pauseBeforeSignOn()
        pass(70)
        assertAttempts(0)
    }

    @Test
    fun reconnect_afterTheServiceEnds_neverTries() {
        startServiceAndLosePump()
        pauseBeforeSignOn()
        serviceController.destroy()
        Thread.sleep(100)
        pass(70)
        assertAttempts(0)
    }

    // Harmonic (#240): PumpX2 1.9.5 has a request that erases the pump's history log, and nothing may send it

    /** Every write to the pump whose first packet is a message with this opcode. */
    private fun assertWritten(opCode: Byte, atLeast: Int) = verify(atLeast = atLeast, atMost = if (atLeast == 0) 0 else Int.MAX_VALUE) {
        mockPeripheral.writeCharacteristic(any(), any(), match { it.size > 2 && it[2] == opCode }, any())
    }

    @Test
    fun thePumpsHistoryIsNeverErased_howeverItIsAskedFor() {
        prefs.edit().putBoolean("insulin-delivery-actions", true).commit()
        // A made-up pairing, so that a signed message let through really is written.
        PumpState.setJpakeDerivedSecret(context, "01".repeat(32))
        PumpState.setJpakeServerNonce(context, "02".repeat(8))
        PumpState.setPumpTimeSinceReset(1_000)
        try {
            startServiceAndConnectPump()
            val erase = HistoryLogEraseRequest()
            // Another signed message to the same characteristic does go out.
            val allowed = RemoteBgEntryRequest(120, false, false, 1_000, 1)
            val asks = { message: com.jwoglom.pumpx2.pump.messages.Message ->
                val one = PumpMessageSerializer.toBytes(message)
                // POST /api/comm/messages puts any of these on the bus.
                listOf(MessagePaths.TO_PUMP_COMMAND, MessagePaths.TO_PUMP_COMMANDS, MessagePaths.TO_PUMP_DEBUG_COMMANDS,
                    MessagePaths.TO_PUMP_COMMANDS_BUST_CACHE, MessagePaths.TO_PUMP_CACHED_COMMANDS).forEach { path ->
                    sendMessage(path, one)
                }
                service.httpDebugApiService!!.sendPumpMessagesCallback!!(one) // POST /api/pump/messages
                kotlinx.coroutines.runBlocking { service.getPumpSession()!!.sendCommand(message) }
                pass(5)
            }
            asks(erase)
            assertWritten(erase.opCode(), 0)
            asks(allowed)
            assertWritten(allowed.opCode(), 7)
            assertWritten(erase.opCode(), 0)
        } finally {
            PumpState.resetState(context)
        }
    }

    /** Raw writes would go round that block, and round the bolus confirmation. As ControlX2 has it, none is ever made. */
    @Test
    fun aRawWriteNeverReachesThePump() {
        prefs.edit().putBoolean("insulin-delivery-actions", true).commit()
        startServiceAndConnectPump()
        val control = com.jwoglom.pumpx2.pump.messages.bluetooth.CharacteristicUUID.CONTROL_CHARACTERISTICS
        sendMessage(MessagePaths.TO_PUMP_DEBUG_WRITE_BT_CHARACTERISTIC, """{"characteristicUuid":"$control","valuesHex":["0001ea0100"]}""")
        pass(5)
        verify(exactly = 0) { mockPeripheral.writeCharacteristic(any(), control, any(), any()) }
    }

    // Harmonic (#219): Control-IQ's state with no activity alive

    @Test
    fun controlIq_isAskedAtTheRefreshAndOnConnecting_andKnownUntilThePumpIsLost() {
        // The process's own, which Robolectric keeps across tests.
        com.harmonichq.android.ControlIqWatch::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        val watch = com.harmonichq.android.ControlIqWatch.of(context)
        startServiceAndConnectPump()
        val asks = com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQInfoV2Request().opCode()
        fun asked(times: Int) = verify(exactly = times, timeout = if (times > 0) 30_000 else 0) { mockPeripheral.writeCharacteristic(any(), any(), match { it.size > 2 && it[2] == asks }, any()) }
        asked(0)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(301))
        asked(1)

        capturedPump!!.onReceiveMessage(mockPeripheral, com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV2Response(false, 150, 1, 40, 0, 0, 0, 0, 0, 0, 0, 0))
        assertEquals(com.harmonichq.android.ControlIqWatch.State.OFF, watch.status().state)
        assertEquals(false, watch.recorded().last().on)

        capturedPump!!.onPumpDisconnected(mockPeripheral, HciStatus.CONNECTION_TIMEOUT)
        assertEquals(com.harmonichq.android.ControlIqWatch.State.UNKNOWN, watch.status().state)

        // Back at once: the answer from before does not count, from the moment it connects, and the pump is asked for another.
        service.simulateConnectedPump(mockPeripheral)
        assertTrue(service.isPumpReadyForHistoryFetch())
        assertEquals(com.harmonichq.android.ControlIqWatch.State.UNKNOWN, watch.status().state)
        capturedPump!!.onPumpDisconnected(mockPeripheral, HciStatus.CONNECTION_TIMEOUT)
        capturedPump!!.onPumpConnected(mockPeripheral)
        assertEquals(com.harmonichq.android.ControlIqWatch.State.UNKNOWN, watch.status().state)
        asked(2)
    }

    // Harmonic (#379): the home screen says that insulin is stopped

    @Test
    fun aStoppedPump_isAskedForItsHomeScreen() {
        startServiceAndConnectPump()
        val asks = com.jwoglom.pumpx2.pump.messages.request.currentStatus.HomeScreenMirrorRequest().opCode()
        verify(exactly = 0) { mockPeripheral.writeCharacteristic(any(), any(), match { it.size > 2 && it[2] == asks }, any()) }
        capturedPump!!.onReceiveQualifyingEvent(mockPeripheral, mutableSetOf(com.jwoglom.pumpx2.pump.messages.response.qualifyingEvent.QualifyingEvent.PUMP_SUSPEND))
        verify(atLeast = 1, timeout = 5_000) { mockPeripheral.writeCharacteristic(any(), any(), match { it.size > 2 && it[2] == asks }, any()) }
    }

    // Harmonic (#220): what ends a tuning round, with no activity alive

    @Test
    fun tuningRound_endsAtABolusThePumpDelivers() {
        // The process's own, which Robolectric keeps across tests.
        listOf(com.harmonichq.android.ControlIqWatch::class.java, com.harmonichq.android.TuningRounds::class.java)
            .forEach { it.getDeclaredField("instance").apply { isAccessible = true }.set(null, null) }
        val rounds = com.harmonichq.android.TuningRounds.of(context)
        startServiceAndConnectPump()
        capturedPump!!.onReceiveMessage(mockPeripheral, com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV2Response(false, 150, 1, 40, 0, 0, 0, 0, 0, 0, 0, 0))
        kotlinx.coroutines.runBlocking { rounds.start(com.harmonichq.android.RoundKind.OVERNIGHT_BASAL) }
        assertNotNull(rounds.record.value.running)

        capturedPump!!.onReceiveMessage(mockPeripheral, com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse(1, 7, 1L, 1_000L, 1, 1))
        awaitNoRoundRuns(rounds)
        assertEquals(com.harmonichq.android.EndedBy.BOLUS, rounds.record.value.rounds.single().ending?.by)
    }

    @Test
    fun tuningRound_endedWhileTheAppWasAway_endsAsTheServiceStarts() {
        listOf(com.harmonichq.android.ControlIqWatch::class.java, com.harmonichq.android.TuningRounds::class.java)
            .forEach { it.getDeclaredField("instance").apply { isAccessible = true }.set(null, null) }
        val start = Instant.now().minusSeconds(3600).toEpochMilli()
        com.harmonichq.android.TuningRounds.file(context).apply { parentFile!!.mkdirs() }
            .writeText("{\"kind\":\"started\",\"id\":\"r\",\"round\":\"OVERNIGHT_BASAL\",\"t\":$start}\n")
        com.harmonichq.android.ControlIqWatch.file(context).apply { parentFile!!.mkdirs() }
            .writeText("{\"t\":${start - 1000},\"on\":false}\n{\"t\":${start + 60_000},\"on\":true}\n")
        startServiceNormal()
        val rounds = com.harmonichq.android.TuningRounds.of(context)
        val ended = com.harmonichq.android.Ending(com.harmonichq.android.EndedBy.CONTROL_IQ_ON, Instant.ofEpochMilli(start + 60_000))
        awaitNoRoundRuns(rounds)
        assertEquals(ended, rounds.record.value.rounds.single().ending)
    }

    private fun awaitNoRoundRuns(rounds: com.harmonichq.android.TuningRounds) = repeat(100) {
        if (rounds.record.value.running == null) return@repeat
        Thread.sleep(50)
        shadowOf(Looper.getMainLooper()).idle()
    }

    // =========================================================================
    // PumpFinder Mode
    // =========================================================================

    @Test
    fun pumpFinder_stopPumpFinder_withInitComm_transitionsToNormalMode() {
        startServicePumpFinder()
        serviceController.startCommand(0, 0)
        shadowOf(Looper.getMainLooper()).idle()
        messageBus.clear()

        // Transition to normal comm mode
        sendMessage(MessagePaths.TO_SERVER_STOP_PUMP_FINDER, "init_comm")
        shadowOf(Looper.getMainLooper()).idle()

        // Should send comm-started
        assertTrue(
            "Expected comm-started after transition",
            messageBus.hasMessage(MessagePaths.TO_SERVER_COMM_STARTED)
        )

        // pumpfinder-service-enabled pref should be false now
        assertFalse(prefs.getBoolean("pumpfinder-service-enabled", true))
    }

    @Test
    fun pumpFinder_stopPumpFinder_withoutInitComm_stopsOnly() {
        startServicePumpFinder()
        serviceController.startCommand(0, 0)
        shadowOf(Looper.getMainLooper()).idle()
        messageBus.clear()

        // Stop without transitioning
        sendMessage(MessagePaths.TO_SERVER_STOP_PUMP_FINDER, "")
        shadowOf(Looper.getMainLooper()).idle()

        // Should NOT send comm-started (just stopped finder)
        assertFalse(messageBus.hasMessage(MessagePaths.TO_SERVER_COMM_STARTED))
    }

    @Test
    fun bolus_confirmRequest_belowThreshold_autoApproves() {
        startServiceNormal()
        prefs.edit().putBoolean("insulin-delivery-actions", true).commit()
        // Set threshold above the bolus amount (1u = 1000 milliunits)
        // Threshold in prefs is stored via InsulinUnit.from1To1000
        val thresholdMilliunits = InsulinUnit.from1To1000(5.0) // 5 units threshold
        prefs.edit().putLong("bolus-confirmation-insulin-threshold", thresholdMilliunits.toLong()).commit()

        // Request a small bolus (0.5u = 500 milliunits) - below 5u threshold
        val bolusRequest = InitiateBolusRequest(500, 1, 0, 0, 0, 0, 0, 0)
        val msgBytes = PumpMessageSerializer.toBytes(bolusRequest)
        sendMessage(MessagePaths.TO_SERVER_BOLUS_REQUEST_PHONE, msgBytes)
        shadowOf(Looper.getMainLooper()).idle()

        // Bolus prefs should still be set (for the auto-approve flow)
        assertNotNull(prefs.getString("initiateBolusSecret", null))
    }

    // =========================================================================
    // Connected Pump — Lifecycle
    // =========================================================================

    @Test
    fun connectedPump_isPumpReadyForHistoryFetch_returnsTrue() {
        startServiceAndConnectPump()
        assertTrue(
            "isPumpReadyForHistoryFetch should be true when session is active",
            service.isPumpReadyForHistoryFetch()
        )
    }

    @Test
    fun connectedPump_getPumpSession_returnsNonNull() {
        startServiceAndConnectPump()
        assertNotNull(
            "getPumpSession should return active session",
            service.getPumpSession()
        )
    }

    @Test
    fun connectedPump_isPumpConnected_sendsPumpConnected() {
        startServiceAndConnectPump()
        sendMessage(MessagePaths.TO_SERVER_IS_PUMP_CONNECTED)
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(
            "Expected /from-pump/pump-connected when pump is connected",
            messageBus.hasMessage(MessagePaths.FROM_PUMP_PUMP_CONNECTED)
        )
    }

    // =========================================================================
    // Connected Pump — Response Caching
    // =========================================================================

    @Test
    fun connectedPump_cachedCommands_freshHit_returnsCachedResponse() {
        startServiceAndConnectPump()

        // Populate cache with a fresh ApiVersionResponse
        val response = ApiVersionResponse(2, 5)
        populateCache(response, Instant.now())

        // Send cached-commands request for ApiVersionRequest
        val requests = listOf(ApiVersionRequest())
        val bulkBytes = PumpMessageSerializer.toBulkBytes(requests)
        sendMessage(MessagePaths.TO_PUMP_CACHED_COMMANDS, bulkBytes)
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        // Should return cached response via /from-pump/receive-cached-message
        assertTrue(
            "Expected cached response via /from-pump/receive-cached-message",
            messageBus.hasMessage(MessagePaths.FROM_PUMP_RECEIVE_CACHED_MESSAGE)
        )
    }

    @Test
    fun connectedPump_cachedCommands_expiredHit_sendsNewCommand() {
        startServiceAndConnectPump()

        // Populate cache with an expired response (older than 30s)
        val response = ApiVersionResponse(2, 5)
        populateCache(response, Instant.now().minusSeconds(60))

        // Send cached-commands request
        val requests = listOf(ApiVersionRequest())
        val bulkBytes = PumpMessageSerializer.toBulkBytes(requests)
        sendMessage(MessagePaths.TO_PUMP_CACHED_COMMANDS, bulkBytes)
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        // Should NOT return cached response (it's expired)
        assertFalse(
            "Expired cache should not return /from-pump/receive-cached-message",
            messageBus.hasMessage(MessagePaths.FROM_PUMP_RECEIVE_CACHED_MESSAGE)
        )
        // The command should have been forwarded to the pump (via pump.command)
        // We can't directly verify this without the pump mock, but we verify no crash
    }

    @Test
    fun connectedPump_cachedCommands_miss_doesNotReturnCached() {
        startServiceAndConnectPump()

        // Don't populate cache — it's empty

        val requests = listOf(ApiVersionRequest())
        val bulkBytes = PumpMessageSerializer.toBulkBytes(requests)
        sendMessage(MessagePaths.TO_PUMP_CACHED_COMMANDS, bulkBytes)
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        // No cached response should be sent
        assertFalse(
            "Cache miss should not return /from-pump/receive-cached-message",
            messageBus.hasMessage(MessagePaths.FROM_PUMP_RECEIVE_CACHED_MESSAGE)
        )
    }

    @Test
    fun connectedPump_bustCache_removesCacheEntry() {
        startServiceAndConnectPump()

        // Populate cache
        val response = ApiVersionResponse(2, 5)
        populateCache(response, Instant.now())

        // Verify cache is populated
        val cache = getLastResponseMessageCache()
        val key = Pair(response.characteristic, response.opCode())
        assertTrue("Cache should contain the response", cache.containsKey(key))

        // Send bust-cache command
        val requests = listOf(ApiVersionRequest())
        val bulkBytes = PumpMessageSerializer.toBulkBytes(requests)
        sendMessage(MessagePaths.TO_PUMP_COMMANDS_BUST_CACHE, bulkBytes)
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        // Cache entry should have been removed
        assertFalse(
            "bust-cache should remove the cache entry",
            cache.containsKey(key)
        )
    }

    @Test
    fun connectedPump_debugMessageCache_returnsPopulatedCache() {
        startServiceAndConnectPump()

        // Populate cache with a response
        val response = ApiVersionResponse(2, 5)
        populateCache(response, Instant.now())

        sendMessage(MessagePaths.TO_PUMP_DEBUG_MESSAGE_CACHE)
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        // Should respond with debug-message-cache containing data
        assertTrue(
            "Expected /from-pump/debug-message-cache with populated cache",
            messageBus.hasMessage(MessagePaths.FROM_PUMP_DEBUG_MESSAGE_CACHE)
        )
        val msg = messageBus.lastMessage(MessagePaths.FROM_PUMP_DEBUG_MESSAGE_CACHE)
        assertNotNull(msg)
        assertTrue("Cache data should be non-empty", msg!!.data.isNotEmpty())
    }

    // =========================================================================
    // Connected Pump — Message Forwarding to Wear
    // =========================================================================

    @Test
    fun connectedPump_onReceiveMessage_forwardsViaFromPump() {
        startServiceAndConnectPump()

        // Trigger onReceiveMessage directly on the captured pump
        val response = ApiVersionResponse(2, 5)
        capturedPump!!.onReceiveMessage(mockPeripheral, response)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(
            "All responses should be forwarded via /from-pump/receive-message",
            messageBus.hasMessage(MessagePaths.FROM_PUMP_RECEIVE_MESSAGE)
        )
    }

    @Test
    fun connectedPump_onReceiveMessage_batteryResponse_forwardedToWear() {
        startServiceAndConnectPump()

        val response = CurrentBatteryV2Response(0, 66, 0, 0, 0, 0, 0)
        capturedPump!!.onReceiveMessage(mockPeripheral, response)
        shadowOf(Looper.getMainLooper()).idle()

        // Battery responses should be forwarded to wear via /to-client/service-receive-message
        assertTrue(
            "Battery response should be forwarded to wear",
            messageBus.hasMessage(MessagePaths.TO_CLIENT_SERVICE_RECEIVE_MESSAGE)
        )
    }

    @Test
    fun connectedPump_onReceiveMessage_iobResponse_forwardedToWear() {
        startServiceAndConnectPump()

        val response = ControlIQIOBResponse(1450, 0, 0, 0, 0)
        capturedPump!!.onReceiveMessage(mockPeripheral, response)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(
            "IOB response should be forwarded to wear",
            messageBus.hasMessage(MessagePaths.TO_CLIENT_SERVICE_RECEIVE_MESSAGE)
        )
    }

    @Test
    fun connectedPump_onReceiveMessage_cgmResponse_forwardedToWear() {
        startServiceAndConnectPump()

        val response = CurrentEGVGuiDataResponse(1710000000, 123, 1, 2)
        capturedPump!!.onReceiveMessage(mockPeripheral, response)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(
            "CGM response should be forwarded to wear",
            messageBus.hasMessage(MessagePaths.TO_CLIENT_SERVICE_RECEIVE_MESSAGE)
        )
    }

    // Harmonic (#408): a made-up reading six minutes old, so that the pump is due to be asked for the next.
    @Test
    fun connectedPump_onReceiveMessage_repeatedCgmResponse_letsThePhoneSleep() {
        startServiceAndConnectPump()
        // The pump's clock is right, and was measured an hour ago: a reading from before that is not kept.
        val zone = com.harmonichq.data.HarmonicData.pumpClock(context).zone
        fun pumpTime(at: Instant) = java.time.LocalDateTime.ofInstant(at, zone).toEpochSecond(java.time.ZoneOffset.UTC) - 1199145600L
        val measured = Instant.now().minusSeconds(3600)
        com.harmonichq.data.HarmonicData.pumpClockRead(context, pumpTime(measured), measured)
        try {
            val response = CurrentEGVGuiDataResponse(pumpTime(Instant.now().minusSeconds(360)), 123, 1, 2)
            capturedPump!!.onReceiveMessage(mockPeripheral, response)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("The first answer is kept", 123, com.harmonichq.glucose.Glucose.feed(context).latest()?.mgdl)

            // The lock is taken just before the pump is asked. The field is internal to harmonic-glucose.
            val hold = com.harmonichq.glucose.Glucose::class.java.getDeclaredField("pumpHold").apply { isAccessible = true }
            val asked = java.util.concurrent.CompletableFuture<android.os.PowerManager.WakeLock>()
            com.harmonichq.glucose.Glucose.usePump(context) { asked.complete(hold.get(null) as android.os.PowerManager.WakeLock); true }
            com.harmonichq.glucose.PollReceiver().onReceive(context, android.content.Intent())
            val lock = asked.get(10, java.util.concurrent.TimeUnit.SECONDS)
            assertTrue("Awake for the pump's answer", lock.isHeld)

            capturedPump!!.onReceiveMessage(mockPeripheral, ApiVersionResponse(2, 5))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Another message is not the answer", lock.isHeld)

            capturedPump!!.onReceiveMessage(mockPeripheral, response)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse("The answer repeats the reading kept", lock.isHeld)
        } finally {
            // Kept for the process, as the reading store is (setup).
            com.harmonichq.data.HarmonicData::class.java.getDeclaredField("pumpClock").apply { isAccessible = true }.set(null, null)
        }
    }

    @Test
    fun connectedPump_onReceiveMessage_otherResponse_notForwardedToWear() {
        startServiceAndConnectPump()

        // ApiVersionResponse is NOT one of the three types forwarded to wear
        val response = ApiVersionResponse(2, 5)
        capturedPump!!.onReceiveMessage(mockPeripheral, response)
        shadowOf(Looper.getMainLooper()).idle()

        // Should be forwarded via /from-pump/receive-message but NOT /to-client/service-receive-message
        assertTrue(
            "Response should go to /from-pump/receive-message",
            messageBus.hasMessage(MessagePaths.FROM_PUMP_RECEIVE_MESSAGE)
        )
        assertFalse(
            "Non-battery/IOB/CGM response should NOT go to /to-client/service-receive-message",
            messageBus.hasMessage(MessagePaths.TO_CLIENT_SERVICE_RECEIVE_MESSAGE)
        )
    }

    @Test
    fun connectedPump_onReceiveMessage_populatesCache() {
        startServiceAndConnectPump()

        val cache = getLastResponseMessageCache()
        assertTrue("Cache should be empty initially", cache.isEmpty())

        val response = ApiVersionResponse(2, 5)
        capturedPump!!.onReceiveMessage(mockPeripheral, response)
        shadowOf(Looper.getMainLooper()).idle()

        val key = Pair(response.characteristic, response.opCode())
        assertTrue(
            "onReceiveMessage should populate the response cache",
            cache.containsKey(key)
        )
    }

    // =========================================================================
    // Harmonic (#7): a Harmonic bolus in flight beside ControlX2
    // =========================================================================

    /**
     * Starts a Harmonic bolus and waits until it is asking the pump for its
     * current bolus status, the first thing it asks. Returns the thread
     * running it; [finishHarmonicBolus] ends it.
     */
    private fun startHarmonicBolus(): Thread {
        // ControlX2's own bolus tests above leave its claim on the process's owner record; let it lapse.
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(5))
        prefs.edit().putBoolean("insulin-delivery-actions", true).commit()
        val requests = com.harmonichq.bolus.HarmonicBolus.requests(context)!!
        val bolus = Thread {
            kotlinx.coroutines.runBlocking {
                requests.bolus("hb-${System.nanoTime()}", Instant.now().epochSecond, 5, 0)
            }
        }
        bolus.start()
        val until = System.currentTimeMillis() + 5_000
        while (com.harmonichq.bolus.BolusOwner.process.who() != com.harmonichq.bolus.BolusOwner.Who.HARMONIC) {
            assertTrue("Harmonic should own the bolus in flight", System.currentTimeMillis() < until)
            Thread.sleep(10)
        }
        Thread.sleep(300)
        return bolus
    }

    /** Ends the Harmonic bolus by dropping its link: every question it asks then has no answer. */
    private fun finishHarmonicBolus(bolus: Thread) {
        com.harmonichq.bolus.ControlX2PumpLink.detach()
        bolus.join(5_000)
    }

    @Test
    fun harmonicBolus_itsReplyIsNeitherCachedNorForwarded() {
        startServiceAndConnectPump()
        val bolus = startHarmonicBolus()
        messageBus.clear()

        val reply = com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0)
        capturedPump!!.onReceiveMessage(mockPeripheral, reply)
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(getLastResponseMessageCache().containsKey(Pair(reply.characteristic, reply.opCode())))
        assertFalse(messageBus.hasMessage(MessagePaths.FROM_PUMP_RECEIVE_MESSAGE))
        finishHarmonicBolus(bolus)
    }

    @Test
    fun harmonicBolus_controlX2sOwnStatusStillReachesItsNotification() {
        startServiceAndConnectPump()
        val bolus = startHarmonicBolus()
        // Harmonic's own status read is answered; it now waits for the last-bolus report.
        capturedPump!!.onReceiveMessage(mockPeripheral,
            com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0))
        Thread.sleep(100)
        messageBus.clear()

        capturedPump!!.onReceiveMessage(mockPeripheral,
            com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse(1, 777, 0, 1000, 0, 0))
        shadowOf(Looper.getMainLooper()).idle()

        val statusUpdates = shadowOf(context as android.app.Application).broadcastIntents
            .filter { it.getStringExtra("action") == "STATUS_UPDATE" }
        assertEquals(1, statusUpdates.size)
        assertTrue(messageBus.hasMessage(MessagePaths.FROM_PUMP_RECEIVE_MESSAGE))
        finishHarmonicBolus(bolus)
    }

    // =========================================================================
    // Connected Pump — Bolus with Connection
    // =========================================================================

    @Test
    fun connectedPump_bolus_validSignature_sentToPump() {
        startServiceAndConnectPump()
        prefs.edit().putBoolean("insulin-delivery-actions", true).commit()

        val secret = Hex.encodeHexString(Bytes.getSecureRandom10Bytes())
        prefs.edit().putString("initiateBolusSecret", secret).commit()

        val bolusRequest = InitiateBolusRequest(1000, 1, 0, 0, 0, 0, 0, 0)
        val signedBytes = InitiateConfirmedBolusSerializer.toBytes(secret, bolusRequest)

        sendMessage(MessagePaths.TO_SERVER_INITIATE_CONFIRMED_BOLUS, signedBytes)
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        // Valid signature should NOT be blocked
        assertFalse(
            "Valid signature should not be blocked",
            messageBus.hasMessage(MessagePaths.TO_CLIENT_BLOCKED_BOLUS_SIGNATURE)
        )
        // Should NOT send bolus-not-enabled since insulin-delivery-actions is true
        assertFalse(
            "Insulin delivery is enabled, should not send bolus-not-enabled",
            messageBus.hasMessage(MessagePaths.TO_CLIENT_BOLUS_NOT_ENABLED)
        )
    }

    @Test
    fun connectedPump_bolus_insulinDeliveryDisabled_blocked() {
        startServiceAndConnectPump()
        // Explicitly disable insulin delivery
        prefs.edit().putBoolean("insulin-delivery-actions", false).commit()

        val secret = Hex.encodeHexString(Bytes.getSecureRandom10Bytes())
        prefs.edit().putString("initiateBolusSecret", secret).commit()

        val bolusRequest = InitiateBolusRequest(1000, 1, 0, 0, 0, 0, 0, 0)
        val signedBytes = InitiateConfirmedBolusSerializer.toBytes(secret, bolusRequest)

        sendMessage(MessagePaths.TO_SERVER_INITIATE_CONFIRMED_BOLUS, signedBytes)
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        // Signature is valid, but insulin delivery is disabled — should be blocked
        assertFalse(
            "Signature is valid, should not block for signature",
            messageBus.hasMessage(MessagePaths.TO_CLIENT_BLOCKED_BOLUS_SIGNATURE)
        )
        assertTrue(
            "Insulin delivery disabled should send /to-client/bolus-not-enabled",
            messageBus.hasMessage(MessagePaths.TO_CLIENT_BOLUS_NOT_ENABLED)
        )
    }

    @Test
    fun connectedPump_command_routedToPump() {
        startServiceAndConnectPump()

        // Send a non-bolus command to the connected pump
        val request = ApiVersionRequest()
        val msgBytes = PumpMessageSerializer.toBytes(request)
        sendMessage(MessagePaths.TO_PUMP_COMMAND, msgBytes)
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        // Should not send pump-not-connected (pump IS connected)
        assertFalse(
            "Connected pump should not send pump-not-connected",
            messageBus.hasMessage(MessagePaths.FROM_PUMP_PUMP_NOT_CONNECTED)
        )
    }

    @Test
    fun connectedPump_bulkCommands_routedToPump() {
        startServiceAndConnectPump()

        val requests = listOf(ApiVersionRequest(), ControlIQIOBRequest())
        val bulkBytes = PumpMessageSerializer.toBulkBytes(requests)
        sendMessage(MessagePaths.TO_PUMP_COMMANDS, bulkBytes)
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(
            "Connected pump should not send pump-not-connected for bulk commands",
            messageBus.hasMessage(MessagePaths.FROM_PUMP_PUMP_NOT_CONNECTED)
        )
    }
}
