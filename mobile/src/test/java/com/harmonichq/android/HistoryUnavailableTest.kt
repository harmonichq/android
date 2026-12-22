package com.harmonichq.android

import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.BolusOwner
import com.harmonichq.bolus.HarmonicBolus
import com.harmonichq.bolus.Outcome
import com.harmonichq.data.HarmonicData
import com.harmonichq.history.BadHistory
import com.harmonichq.history.HistoryFile
import com.harmonichq.history.HistoryFile.State
import com.harmonichq.history.HistoryFile.Why
import com.harmonichq.suggestions.Comparison
import com.jwoglom.controlx2.CommService
import com.jwoglom.controlx2.DataStore
import com.jwoglom.controlx2.MainActivity
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.dataStore
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import com.jwoglom.controlx2.messaging.MessageBusFactory
import com.jwoglom.controlx2.shared.InitiateConfirmedBolusSerializer
import com.jwoglom.controlx2.shared.MessagePaths
import com.jwoglom.controlx2.shared.PumpMessageSerializer
import com.jwoglom.controlx2.testutil.RecordingMessageBus
import com.jwoglom.pumpx2.pump.PumpState
import com.jwoglom.pumpx2.pump.bluetooth.TandemBluetoothHandler
import com.jwoglom.pumpx2.pump.bluetooth.TandemPump
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQIOBResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusV2Response
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLogStreamResponse
import com.jwoglom.pumpx2.shared.L
import com.welie.blessed.BluetoothPeripheral
import com.welie.blessed.ConnectionState
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import java.lang.reflect.Modifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The app, its pump service and a bolus while pump history cannot be used (#179): the service itself,
 * joined to a pump that exists only in this test. Every value is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class HistoryUnavailableTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val bad = BadHistory(context)
    private val bus = RecordingMessageBus()
    private val prefs: SharedPreferences = context.getSharedPreferences("WearX2", Context.MODE_PRIVATE)
    private val repo get() = HistoryLogRepo(HistoryLogDatabase.getDatabase(context).historyLogDao())

    /** What would have ended the process. */
    private val crashes = CopyOnWriteArrayList<Throwable>()
    private val handlerBefore = Thread.getDefaultUncaughtExceptionHandler()

    /** Where PumpX2 logs to: the service sends it to Timber for the whole process. */
    private val pumpX2LogBefore = L::class.java.fields.filterNot { Modifier.isFinal(it.modifiers) }.associateWith { it.get(null) }

    /** What the service logged, for a failed bolus check to say why. */
    private val logged = CopyOnWriteArrayList<String>()
    private val logTree = object : timber.log.Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            if (priority >= android.util.Log.INFO) logged += "${Thread.currentThread().name}: $message${t?.let { " ($it)" } ?: ""}"
        }
    }

    /** Who owns the bolus in flight, and the service's last lines. */
    private fun why() = "bolus in flight: ${BolusOwner.process.who()}; logged: ${logged.takeLast(12)}"

    private var controller: ServiceController<CommService>? = null
    private val service get() = controller!!.get()
    private var pump: TandemPump? = null
    private val peripheral = mockk<BluetoothPeripheral>(relaxed = true)

    @Before
    fun setUp() {
        newProcess()
        dataStore = DataStore()
        MessageBusFactory.setInstanceForTesting(bus)
        Prefs(context).setCurrentPumpSid(BadHistory.SID)
        prefs.edit().putBoolean("tos-accepted", true).putBoolean("service-enabled", true).commit()
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        Thread.setDefaultUncaughtExceptionHandler { _, e -> crashes += e }
        timber.log.Timber.plant(logTree)

        mockkStatic(TandemBluetoothHandler::class)
        every { TandemBluetoothHandler.getInstance(any(), any(), any()) } answers { pump = secondArg(); mockk(relaxed = true) }
        every { peripheral.name } returns "tslim X2 ***12345"
        every { peripheral.state } returns ConnectionState.CONNECTED
    }

    @After
    fun tearDown() {
        runCatching { controller?.destroy() }
        timber.log.Timber.uproot(logTree)
        Thread.setDefaultUncaughtExceptionHandler(handlerBefore)
        pumpX2LogBefore.forEach { (field, value) -> field.set(null, value) }
        MessageBusFactory.setInstanceForTesting(null)
        unmockkAll()
        prefs.edit().clear().commit()
        PumpState.resetState(context)
        // The process's one bolus in flight, held until a time on a clock the next test starts again.
        BolusOwner::class.java.getDeclaredField("controlX2Until").apply { isAccessible = true }.setLong(BolusOwner.process, Long.MIN_VALUE)
        HarmonicSuggestions.useForTesting(HarmonicSuggestions.Sources())
        // The process's glucose readings and pump clock.
        com.harmonichq.glucose.Glucose::class.java.getDeclaredField("store").apply { isAccessible = true }.set(com.harmonichq.glucose.Glucose, null)
        HarmonicData::class.java.getDeclaredField("pumpClock").apply { isAccessible = true }.set(HarmonicData, null)
        newProcess()
    }

    private fun newProcess() {
        BadHistory.newProcess()
        ControlX2Now::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        ControlX2PumpLink::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        stored(false)
    }

    /** Whether the last sync wrote the pump's history to the engine's store: the engine cannot load here. */
    private fun stored(yes: Boolean) =
        HarmonicData::class.java.getDeclaredField("pumpHistoryStoredAt").apply { isAccessible = true }
            .set(HarmonicData, if (yes) HistoryFile.failedWrites else null)

    private fun settle(ms: Long = 1_500) = repeat((ms / 50).toInt()) { Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle() }

    /** The service, connected as the pump connects it, with the pump's answer about its history. */
    private fun connect() {
        controller = Robolectric.buildService(CommService::class.java).create().startCommand(0, 0)
        settle()
        pump!!.onPumpConnected(peripheral)
        pump!!.onReceiveMessage(peripheral, HistoryLogStatusResponse(10, 1, 10))
        settle()
    }

    /** The service's own thread, where it handles what it sends on to the pump. */
    private val pumpThread get() = CommService::class.java.getDeclaredField("serviceLooper").apply { isAccessible = true }.get(service) as Looper

    /** [refused] is for a message the service refuses before its own thread sees it. */
    private fun send(path: String, data: ByteArray, refused: Boolean = false) {
        service.handleMessageReceived(path, data, "test-node")
        if (!refused) {
            // Until the service's thread has handled it, however slow the machine: a fixed wait was too short on GitHub (#195).
            val handled = java.util.concurrent.CountDownLatch(1)
            android.os.Handler(pumpThread).post { handled.countDown() }
            assertTrue("the service's thread never handled $path", handled.await(30, java.util.concurrent.TimeUnit.SECONDS))
        }
        settle(500)
    }

    // What the app and the service do

    private fun assertTheAppOpens() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        settle()
        assertEquals(emptyList<Throwable>(), crashes)
        assertTrue(bus.hasMessage(MessagePaths.TO_SERVER_IS_PUMP_CONNECTED))
        activity.pause().stop().destroy()
    }

    /** The service connects and stays, passes the pump's live answers on, and stores the history the pump sends. */
    private fun assertTheServiceConnects() {
        connect()
        assertEquals(emptyList<Throwable>(), crashes)
        assertTrue(service.isPumpReadyForHistoryFetch())
        bus.clear()
        pump!!.onReceiveMessage(peripheral, ControlIQIOBResponse(1_500, 3600, 1_500, 0, 0))
        pump!!.onReceiveMessage(peripheral, historyRecord(9))
        settle()
        assertTrue(bus.hasMessage(MessagePaths.FROM_PUMP_RECEIVE_MESSAGE))
        assertEquals(9L, runBlocking { repo.getLatest(BadHistory.SID).first() }?.seqId)
        assertEquals(emptyList<Throwable>(), crashes)
    }

    private fun historyRecord(seqId: Int) = HistoryLogStreamResponse(1, 1, listOf(
        ByteBuffer.allocate(26).order(ByteOrder.LITTLE_ENDIAN).putShort(280).putInt(1_000).putInt(seqId).array(),
    ))

    @Test fun theAppOpensWithANewerVersionsHistory() { bad.newer(); assertTheAppOpens() }
    @Test fun theAppOpensWhenHistoryFailsToUpgrade() { bad.failsToUpgrade(); assertTheAppOpens() }
    @Test fun theAppOpensWhenHistoryCannotBeOpened() { bad.cannotOpen(); assertTheAppOpens() }
    @Test fun theAppOpensWithADamagedHistory() { bad.damagedPage(); assertTheAppOpens() }
    @Test fun theServiceConnectsWithANewerVersionsHistory() { bad.newer(); assertTheServiceConnects() }
    @Test fun theServiceConnectsWhenHistoryFailsToUpgrade() { bad.failsToUpgrade(); assertTheServiceConnects() }
    @Test fun theServiceConnectsWhenHistoryCannotBeOpened() { bad.cannotOpen(); assertTheServiceConnects() }
    @Test fun theServiceConnectsWithADamagedHistory() { bad.damagedPage(); assertTheServiceConnects() }

    @Test
    fun aRecordThatCannotBeWrittenDoesNotEndTheService() {
        connect()
        bad.diskFull(HistoryLogDatabase.getDatabase(context), true)
        repeat(200) { pump!!.onReceiveMessage(peripheral, historyRecord(100 + it)) }
        settle()
        assertEquals(State.Unavailable(Why.CANNOT_WRITE), HistoryFile.state.value)
        assertEquals(emptyList<Throwable>(), crashes)
        assertTrue(service.isPumpReadyForHistoryFetch())
    }

    // Each check in front of a bolus, in the running service

    private fun connectWithoutHistory() {
        bad.newer()
        prefs.edit().putBoolean("insulin-delivery-actions", true).commit()
        // A made-up pairing, so that a bolus let through really is signed and written.
        PumpState.setJpakeDerivedSecret(context, "01".repeat(32))
        PumpState.setJpakeServerNonce(context, "02".repeat(8))
        PumpState.setPumpTimeSinceReset(1_000)
        connect()
        assertEquals(State.Unavailable(Why.NEWER_VERSION), HistoryFile.state.value)
        settle(1_000)
        bus.clear()
        clearMocks(peripheral, answers = false)
        logged.clear()
    }

    private val bolus = InitiateBolusRequest(1000, 1, 0, 0, 0, 0, 0, 0)

    /** Every write asks for a response; a bolus is written to the pump's control characteristic. */
    private fun assertBolusesWritten(some: Boolean) {
        val control = com.jwoglom.pumpx2.pump.messages.bluetooth.CharacteristicUUID.CONTROL_CHARACTERISTICS
        if (some) verify(atLeast = 1) { peripheral.writeCharacteristic(any(), control, any(), any()) }
        else verify(exactly = 0) { peripheral.writeCharacteristic(any(), control, any(), any()) }
    }

    @Test
    fun aBolusStillWaitsForItsConfirmation() {
        connectWithoutHistory()
        prefs.edit().putLong("bolus-confirmation-insulin-threshold", 0).commit()
        send(MessagePaths.TO_SERVER_BOLUS_REQUEST_PHONE, PumpMessageSerializer.toBytes(bolus))
        assertNotNull(why(), prefs.getString("initiateBolusRequest", null))
        assertNotNull(why(), prefs.getString("initiateBolusSecret", null))
        assertBolusesWritten(false)
    }

    private fun sendSigned(signedWith: String, refused: Boolean = false) {
        prefs.edit().putString("initiateBolusSecret", "0102030405").commit()
        send(MessagePaths.TO_SERVER_INITIATE_CONFIRMED_BOLUS, InitiateConfirmedBolusSerializer.toBytes(signedWith, bolus), refused)
    }

    @Test
    fun aSignedBolusReachesThePump() {
        connectWithoutHistory()
        sendSigned("0102030405")
        assertFalse(bus.hasMessage(MessagePaths.TO_CLIENT_BLOCKED_BOLUS_SIGNATURE))
        assertFalse(bus.hasMessage(MessagePaths.TO_CLIENT_BOLUS_NOT_ENABLED))
        assertBolusesWritten(true)
    }

    @Test
    fun aBadlySignedBolusIsStillBlocked() {
        connectWithoutHistory()
        sendSigned("0504030201")
        assertTrue(why(), bus.hasMessage(MessagePaths.TO_CLIENT_BLOCKED_BOLUS_SIGNATURE))
        assertBolusesWritten(false)
    }

    @Test
    fun aBolusIsStillBlockedWithInsulinDeliveryActionsOff() {
        connectWithoutHistory()
        prefs.edit().putBoolean("insulin-delivery-actions", false).commit()
        sendSigned("0102030405")
        assertTrue(why(), bus.hasMessage(MessagePaths.TO_CLIENT_BOLUS_NOT_ENABLED))
        assertBolusesWritten(false)
    }

    @Test
    fun aSecondBolusIsStillRefusedWhileOneIsInFlight() {
        connectWithoutHistory()
        // An earlier test's bolus holds the one place in flight for its five minutes.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(5))
        clearMocks(peripheral, answers = false)
        val requests = HarmonicBolus.requests(context)!!
        val now = Instant.now().epochSecond
        val first = Thread { runBlocking { requests.bolus("first-179", now, 5, 0) } }.apply { start() }
        val until = System.currentTimeMillis() + 5_000
        while (BolusOwner.process.who() != BolusOwner.Who.HARMONIC) { assertTrue(System.currentTimeMillis() < until); Thread.sleep(10) }

        assertEquals(Outcome.NOT_SENT, runBlocking { requests.bolus("second-179", now, 5, 0) }.outcome)
        sendSigned("0102030405", refused = true)
        assertBolusesWritten(false)

        com.harmonichq.bolus.ControlX2PumpLink.detach()
        first.join(10_000)
    }

    // The suggestions

    private val zone: ZoneId = ZoneId.systemDefault()
    private fun wall(at: Instant) = LocalDateTime.ofInstant(at, zone).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

    /** A store the rules can work from: a day of high, level glucose and one bolus three hours ago. */
    private fun store() {
        val now = Instant.now()
        val file = HarmonicData.storeFile(context)
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("create table bolus_events (seq_num integer, t text, insulin real, carbs real, requested_insulin real)")
            db.execSQL("create table basal_events (seq_num integer, t text, duration_mins real, basal_rate real, profile_basal_rate real)")
            db.execSQL("create table carb_entries (t text, grams real)")
            db.execSQL("create table profile_settings (captured_at text, segments_json text, dia_min real, idp integer, active_idp integer)")
            db.execSQL("insert into bolus_events values (5, ?, 2.0, 0, 2.0)", arrayOf(wall(now - Duration.ofHours(3))))
            db.execSQL("insert into profile_settings values (?, '[[0, 1.0, 50, 10, 120]]', 300, 1, 1)", arrayOf(wall(now - Duration.ofDays(1))))
        }
        // Measured all along since before the oldest record the rules count, so each can be dated.
        for (min in 780L downTo 0 step 10) (now - Duration.ofMinutes(min)).let { HarmonicData.pumpClockRead(context, pumpTime(it), it) }
        com.harmonichq.glucose.Glucose.fromPump(context, (0..140).map { com.harmonichq.glucose.GlucoseReading((now - Duration.ofMinutes(5L * it)).toEpochMilli(), 200, null) })
    }

    /** What the pump's clock reads. */
    private fun pumpTime(at: Instant) = LocalDateTime.ofInstant(at, zone).toEpochSecond(ZoneOffset.UTC) - 1199145600L

    /** The pump's own record of the store's bolus, which dates it. */
    @Suppress("DEPRECATION")
    private fun bolusRecord() = pumpTime(Instant.now() - Duration.ofHours(3)).let {
        HistoryLogItem(5, BadHistory.SID, 20, com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog(it, 5, 3, 77, 2f, 2f, 2f).cargo, it, LocalDateTime.now())
    }

    /** What the rules answer the Bolus panel, with the pump giving its time and its On board and saying it has given no bolus. */
    private fun ask() = runBlocking {
        val answer = async(Dispatchers.Default) { HarmonicSuggestions.compare(context, 0) }
        repeat(4) { delay(100); HarmonicData.pumpClockRead(context, pumpTime(Instant.now()), Instant.now()); HarmonicSuggestions.onPumpMessage(LastBolusStatusV2Response(0, 0, 0, 0, 0, 0, 0, 0, 0)); HarmonicSuggestions.onPumpMessage(ControlIQIOBResponse(0, 0, 0, 0, 1)) }
        answer.await()
    }

    @Suppress("DEPRECATION")
    private fun record(seqId: Long, size: Int) = HistoryLogItem(seqId, BadHistory.SID, 20, ByteArray(size), 1000, LocalDateTime.now())

    @Test
    fun theRulesAnswerFromHistoryOnlyWhileItIsAvailable() {
        store()
        bad.good()
        com.harmonichq.bolus.ControlX2PumpLink.attach(context, { true }, {}, {}) { BadHistory.SID }
        try {
            Prefs(context).setCurrentPumpSid(BadHistory.SID)
            runBlocking { repo.insert(bolusRecord()) }
            BadHistory.fetched()
            stored(true)
            HarmonicSuggestions.useForTesting(HarmonicSuggestions.Sources())
            assertEquals(200.0, (ask() as Comparison.Answer).figures.bloodSugar, 0.1)

            stored(false)
            assertEquals(Comparison.Failed("Could not read the pump's history"), ask())

            // A record that could not be stored, then could: refused until a sync after it.
            stored(true)
            val db = HistoryLogDatabase.getDatabase(context)
            bad.diskFull(db, true)
            assertThrows(SQLiteException::class.java) { runBlocking { repo.insert(record(1, 200_000)) } }
            assertEquals(Comparison.Failed("Could not read the pump's history"), ask())
            bad.diskFull(db, false)
            runBlocking { repo.insert(record(1, 26)) }
            BadHistory.fetched()
            assertEquals(State.Open(), HistoryFile.state.value)
            assertEquals(Comparison.Failed("Could not read the pump's history"), ask())
            stored(true)
            assertTrue(ask() is Comparison.Answer)

            BadHistory.newProcess()
            bad.file.delete()
            bad.newer()
            runBlocking { repo.getCount(BadHistory.SID).first() }
            stored(true)
            assertEquals(Comparison.Failed("Could not read the pump's history"), ask())
        } finally {
            com.harmonichq.bolus.ControlX2PumpLink.detach()
        }
    }

    // The notice

    private val notices = shadowOf(context.getSystemService(NotificationManager::class.java))
    private fun notice() = notices.allNotifications.filter { it.channelId == "harmonic-history" }
        .map { it.extras.getCharSequence("android.title").toString() }

    private fun startAndRead() {
        controller = Robolectric.buildService(CommService::class.java).create()
        runBlocking { repo.getCount(BadHistory.SID).first() }
        settle(500)
    }

    private fun stopService() {
        controller!!.destroy()
        controller = null
        newProcess()
    }

    @Test
    fun itSaysOnceThatHistoryIsUnavailableAndTakesItBackWhenItOpens() {
        bad.newer()
        startAndRead()
        assertEquals(listOf("Pump history is unavailable"), notice())
        assertEquals("in the shade, with no sound or vibration", NotificationManager.IMPORTANCE_LOW, context.getSystemService(NotificationManager::class.java).getNotificationChannel("harmonic-history").importance)

        // Swiped away; the next start fails the same way and does not say it again.
        context.getSystemService(NotificationManager::class.java).cancelAll()
        stopService()
        startAndRead()
        assertEquals(emptyList<String>(), notice())

        stopService()
        bad.file.delete()
        bad.good()
        startAndRead()
        stopService()
        bad.file.delete()
        bad.newer()
        startAndRead()
        assertEquals("a failure after it worked is a new one", listOf("Pump history is unavailable"), notice())

        stopService()
        bad.file.delete()
        bad.good()
        startAndRead()
        assertEquals(emptyList<String>(), notice())
    }

    /** The file opens at each start while the disk is full, so only a fetch that stores every record ends it. */
    @Test
    fun itSaysAFullDiskOnceAcrossRestartsUntilEveryRecordIsStored() {
        fun failToStore(seqId: Long) {
            bad.diskFull(HistoryLogDatabase.getDatabase(context), true)
            assertThrows(SQLiteException::class.java) { runBlocking { repo.insert(record(seqId, 200_000)) } }
            settle(300)
        }
        startAndRead()
        failToStore(1)
        assertEquals(listOf("Pump history is unavailable"), notice())

        context.getSystemService(NotificationManager::class.java).cancelAll()
        stopService()
        startAndRead()
        failToStore(1)
        assertEquals(emptyList<String>(), notice())

        bad.diskFull(HistoryLogDatabase.getDatabase(context), false)
        runBlocking { repo.insert(record(1, 26)) }
        BadHistory.fetched()
        settle(300)
        failToStore(2)
        assertEquals("a failure after it worked is a new one", listOf("Pump history is unavailable"), notice())

        bad.diskFull(HistoryLogDatabase.getDatabase(context), false)
        runBlocking { repo.insert(record(2, 26)) }
        BadHistory.fetched()
        settle(300)
        assertEquals("taken away while the app runs", emptyList<String>(), notice())
    }

    @Test
    fun itSaysOnceThatADamagedHistoryWasStartedAgain() {
        bad.notADatabase()
        startAndRead()
        assertEquals(listOf("Pump history was damaged"), notice())
        assertTrue(notices.allNotifications.single { it.channelId == "harmonic-history" }.extras.getCharSequence("android.text").toString().endsWith("Suggested boluses are off until history is back."))
        runBlocking { repo.insert(record(1, 26)) }
        settle(300)
        assertEquals("a stored record does not take it away", listOf("Pump history was damaged"), notice())

        stopService()
        startAndRead()
        assertEquals(emptyList<String>(), notice())
    }

    @Test
    fun itSaysThatHistoryWasDamagedOnceNotificationsAreOn() {
        val app = shadowOf(context as android.app.Application)
        app.denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        bad.notADatabase()
        startAndRead()
        assertEquals(emptyList<String>(), notice())

        stopService()
        app.grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        startAndRead()
        assertEquals(listOf("Pump history was damaged"), notice())
    }
}
