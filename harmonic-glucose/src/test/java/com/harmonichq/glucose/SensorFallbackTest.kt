package com.harmonichq.glucose

import android.app.AlarmManager
import android.content.Context
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.harmonichq.g7.FakeG7
import com.harmonichq.g7.FakeG7.Served
import com.harmonichq.g7.G7Keys
import com.harmonichq.g7.G7SensorState
import com.harmonichq.g7.keks.util.Log
import com.harmonichq.glucose.sensor.FakeSensorAlarm
import com.harmonichq.glucose.sensor.FakeSensorRadio
import com.harmonichq.glucose.sensor.FakeSensorRadio.Sensor
import com.harmonichq.glucose.sensor.PairResult
import com.harmonichq.glucose.sensor.PairingStage
import com.harmonichq.glucose.sensor.SensorDirect
import com.harmonichq.glucose.sensor.SensorState
import com.harmonichq.glucose.sensor.SensorStore
import com.harmonichq.glucose.share.LoginStore
import com.harmonichq.glucose.share.ShareClient
import com.harmonichq.glucose.share.ShareFeed
import com.harmonichq.glucose.share.ShareServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowPowerManager
import timber.log.Timber
import java.io.File
import java.time.Duration
import javax.crypto.KeyGenerator

/**
 * The paired sensor read when the pump's reading is late or no pump is connected, and Share asked only
 * when no sensor can be asked or its last read missed (ADR 124; docs/g7-direct.md, "When the phone reads
 * the sensor"), through [Glucose], a real [SensorDirect] on a fake radio, and the wake-up alarm. Every
 * address, code, key, account and glucose value here is made up. Times are literals from the 6a order's
 * settled items, as T plus minutes and seconds, where T is the sensor's pairing reading.
 */
@RunWith(RobolectricTestRunner::class)
class SensorFallbackTest {
    @get:Rule val dir = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val looper = shadowOf(Looper.getMainLooper())
    private val keys = G7Keys.fromClassPath(FakeG7.MADE_UP_KEYS)!!
    private val sensorKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val loginKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val loginFile = File(context.noBackupFilesDir, "sensor-fallback-login.bin")
    private val wakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "harmonic:g7-test")
    private val radio = FakeSensorRadio()
    private val sec = 1_000L
    private val min = 60_000L
    private val hour = 60 * min

    private lateinit var server: FakeShareServer
    private lateinit var store: ReadingStore
    private lateinit var share: ShareFeed
    private lateinit var direct: SensorDirect

    /** The sensor's pairing reading: the sensor reads at T + 5k min. */
    private var T = 0L

    /** Every Timber line, with the phone's time it was logged. */
    private val lines = mutableListOf<Pair<Long, String>>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            lines += now() to message
        }
    }

    /** When an ask reached Share's fake server. */
    private val shareAsks = mutableListOf<Long>()

    /** When the fake pump was asked, and whether it answers connected at a time. */
    private val pumpAsks = mutableListOf<Long>()
    private var connectedAt: (Long) -> Boolean = { true }

    /** Answering connected, the fake pump hands its current reading to [Glucose.fromPump] 5 s later. */
    private var sendsReading = false

    /** The phone's clock: a made-up date, moving with the looper's. */
    private fun now() = BASE + SystemClock.uptimeMillis()

    /** T plus [m] minutes and [s] seconds. */
    private fun at(m: Int, s: Int = 0) = T + m * min + s * sec

    @Before fun setUp() {
        context.deleteDatabase(DB)
        context.deleteDatabase(OTHER_DB)
        loginFile.delete()
        server = FakeShareServer(clock = ::now).start()
        Glucose.worker = java.util.concurrent.Executor { it.run() }
        Glucose.forgetter = java.util.concurrent.Executor { it.run() }
        Timber.plant(tree)
        direct = newDirect()
        useStore(ReadingStore(context, DB, ::now))
    }

    @After fun tearDown() {
        server.stop()
        Log.sink = null
        Timber.uprootAll()
        Glucose.useForTesting(null, null)
    }

    private fun sensorStore() = SensorStore(File(dir.root, SensorStore.FILE_NAME)) { sensorKey }

    /** A SensorDirect as the app builds one, over the test's sensor store: a new one is a restart. */
    private fun newDirect(keys: G7Keys? = this.keys) =
        SensorDirect(keys, sensorStore(), radio, wakeLock, FakeSensorAlarm(), { Glucose.fromSensor(context, it) }, { Glucose.feed(context).since(it) }, ::now)

    /** Points Glucose at [store], a Share feed on the fake server and [direct], forgetting the rest, as after a restart. */
    private fun useStore(store: ReadingStore) {
        this.store = store
        share = ShareFeed(store, LoginStore(loginFile) { loginKey }, ShareClient(server.baseUrl), ::now)
        Glucose.useForTesting(share, store, { direct }, ::now)
    }

    private fun signIn() = Glucose.signIn(context, ShareServer.US, server.username, server.password)

    private fun usePump() = Glucose.usePump(context) {
        val t = now()
        pumpAsks += t
        connectedAt(t).also { connected ->
            if (connected && sendsReading) radio.handler.postDelayed({ Glucose.fromPump(context, listOf(reading(current(t)))) }, 5 * sec)
        }
    }

    private fun reading(at: Long) = GlucoseReading(at, MGDL, Trend.FLAT, arrivedMs = now())

    /** The sensor's latest reading time at [t]. */
    private fun current(t: Long) = T + Math.floorDiv(t - T, 5 * min) * 5 * min

    /** Every 5 min from [from], before [until]. */
    private fun grid(from: Long, until: Long) = generateSequence(from) { it + 5 * min }.takeWhile { it < until }.toList()

    private fun served(secondsSinceStart: Long, age: Int, state: G7SensorState = G7SensorState.Ok) =
        Served(secondsSinceStart = secondsSinceStart, ageSeconds = age, mgdl = MGDL, rate = -12, state = state)

    /** Pairs the made-up sensor; its pairing reading, kept as the sensor's, sets T. */
    private fun pair(address: String = ADDRESS, code: String = CODE) {
        radio.sensors += Sensor(address, "DXCMAA", FakeG7(code, reading = served(SINCE_START, 4)))
        direct.pair(code)
        looper.idleFor(Duration.ofSeconds(30))
        assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
        radio.sensors.clear()
        T = sensorStore().load()!!.lastReadingAtMs!!
        assertEquals(T, store.latest(ReadingStore.Source.SENSOR)!!.timeMs)
    }

    /**
     * The paired sensor in reach from each of [times] for 45 s, advertising at that time. While in reach
     * its entry in the radio is replaced once a second with one whose reading's age is the whole seconds
     * since that time, so a link opened then serves a reading timed at it (FakeG7's reading is fixed when
     * it is built; SensorDirect times a reading as its arrival less its age). Every swap is posted now,
     * before anything else for its time, so it runs before a scan's found callback in the same second.
     */
    private fun inReach(times: List<Long>, state: G7SensorState = G7SensorState.Ok) {
        val paired = sensorStore().load()!!
        val gone = Runnable { radio.sensors.removeAll { it.address == paired.address } }
        for (e in times) {
            for (s in 0 until 45) radio.handler.postAtTime({
                gone.run()
                val g7 = FakeG7(
                    paired.code, bonded = 1, sharedKey = paired.sharedKey,
                    reading = served(SINCE_START + (e - T) / sec, s, state),
                )
                val sensor = Sensor(paired.address, "DXCMAA", g7)
                radio.sensors += sensor
                if (s == 0) radio.advertise(sensor)
            }, e - BASE + s * sec)
            radio.handler.postAtTime(gone, e - BASE + 45 * sec)
        }
    }

    private fun nextAlarmAt(): Long? = alarms.peekNextScheduledAlarm()?.triggerAtMs

    /** Moves the looper to the phone's time [t]. */
    private fun advanceTo(t: Long) = looper.idleFor(Duration.ofMillis(t - now()))

    /**
     * Runs to the phone's time [t], letting each planned alarm fire when it comes, and nothing else: the
     * looper's work in between runs, and an alarm planned again on the way is the one followed.
     */
    private fun runUntil(t: Long) {
        while (true) {
            looper.idle()
            val e = SystemClock.elapsedRealtime()
            val alarm = nextAlarmAt()
            if (alarm != null && alarm <= e) {
                val reads = server.readCalls
                Glucose.pollNow(context)
                if (server.readCalls > reads) shareAsks += now()
                continue
            }
            if (e >= t - BASE) return
            val task = looper.nextScheduledTaskTime.toMillis().takeIf { it > e } ?: Long.MAX_VALUE
            looper.idleFor(Duration.ofMillis(minOf(alarm ?: Long.MAX_VALUE, task, t - BASE) - e))
        }
    }

    /** When the sensor was asked: Glucose's "asked the sensor" lines. */
    private fun calls() = lines.filter { it.second.startsWith("Glucose: asked the sensor") }.map { it.first }

    private fun scanStarts() = radio.scanStarts.map { it + BASE }

    /** Each scan, from its start to its stop, by the phone's clock. */
    private fun scans() = radio.scanStarts.zip(radio.scanStops).map { (s, e) -> (s + BASE) to (e + BASE) }

    /** How long the radio scanned between [from] and [until]. */
    private fun scanned(from: Long, until: Long) =
        scans().sumOf { (s, e) -> maxOf(0L, minOf(e, until) - maxOf(s, from)) }

    /** The most the radio scanned in any 60 minutes from [from] to [until]. */
    private fun mostScannedInAnHour(from: Long, until: Long): Long {
        val starts = (scans().flatMap { (s, e) -> listOf(s, e - hour) } + from).filter { it in from..(until - hour) }
        return starts.maxOf { scanned(it, it + hour) }
    }

    /**
     * Whole seconds after T: the fake's served readings, and the calls placed from them, are timed to the
     * second (FakeSensorRadio's READY_AFTER_MS adds 200 ms).
     */
    private fun seconds(t: Long) = Math.floorDiv(t - T, sec)

    /** The times of the readings kept after T. */
    private fun keptAfterT() = Glucose.feed(context).since(T + 1).map { it.timeMs }

    // The pump on time, and late

    @Test fun askingTheSensor_keepsThePhoneAwake_untilItsThreadHasStartedTheRead() {
        pair()
        connectedAt = { false }
        usePump()
        fun started() = lines.any { it.second.startsWith("G7 fetch:") }
        // The sensor's work waits on the looper, which stands still from the ask on: its thread has not run yet.
        while (calls().isEmpty()) {
            assertTrue(now() < at(15))
            looper.idleFor(Duration.ofMillis(maxOf(0L, nextAlarmAt()!! - SystemClock.elapsedRealtime())))
            Glucose.pollNow(context)
        }
        val lock = ShadowPowerManager.getLatestWakeLock()
        assertFalse(started())
        assertFalse(wakeLock.isHeld)
        assertTrue("nothing keeps the phone awake for the read", lock.isHeld)
        looper.idle()
        assertTrue(started())
        assertFalse(lock.isHeld)
    }

    @Test fun pumpOnTime_neverAsksTheSensor() {
        pair()
        inReach(grid(at(5), at(125)))
        val calls = radio.calls
        Glucose.usePump(context) {
            pumpAsks += now()
            Glucose.fromPump(context, listOf(reading(current(now()))))
            true
        }
        runUntil(at(120))
        assertEquals(23, pumpAsks.size)
        assertEquals(calls, radio.calls)
        assertEquals(emptyList<Long>(), calls())
    }

    @Test fun pumpLate_asksTheSensor_notShare() {
        pair()
        inReach(grid(at(5), at(15)))
        signIn()
        advanceTo(at(1))
        usePump()
        val scans = radio.scanStarts.size
        runUntil(at(12))
        // Settled 1: 7 min 20 s after the newest reading, as Share was asked before; 4c's window scans from 15 s before T + 10 min.
        assertEquals(listOf(at(7, 20)), calls())
        assertEquals(at(9, 45), scanStarts()[scans])
        assertEquals(seconds(at(10)), seconds(store.latest(ReadingStore.Source.SENSOR)!!.timeMs))
        assertEquals(emptyList<Long>(), shareAsks)
    }

    @Test fun sensorReading_isKept_andTheNextAskWaitsForItsDue() {
        pair()
        inReach(grid(at(5), at(25)))
        signIn()
        advanceTo(at(1))
        usePump()
        runUntil(at(17, 21))
        // Settled 1: the T + 10 min reading moves the next ask to 7 min 20 s after it.
        assertEquals(listOf(at(7, 20), at(17, 20)).map(::seconds), calls().map(::seconds))
        assertEquals(listOf(seconds(at(10))), keptAfterT().map(::seconds))
    }

    // No pump connected: each reading as it happens

    @Test fun pumpNotConnected_readsEachReadingAsItHappens() {
        pair()
        inReach(grid(at(5), at(75)))
        connectedAt = { false }
        advanceTo(at(1))
        usePump()
        val scans = radio.scanStarts.size
        runUntil(at(70))
        // The pump is asked first at newest + 5 min 20 s; settled 2: the first call at once, inside the T + 5 window,
        // then 30 s before each expected reading.
        assertEquals(at(5, 20), pumpAsks.first())
        val calls = calls()
        assertEquals(listOf(at(5, 20), at(9, 30), at(14, 30)).map(::seconds), calls.take(3).map(::seconds))
        assertEquals(listOf(at(5, 20), at(9, 45), at(14, 45)).map(::seconds), scanStarts().drop(scans).take(3).map(::seconds))
        assertEquals(listOf(at(5), at(10), at(15)).map(::seconds), keptAfterT().take(3).map(::seconds))
        // Settled 9: the pump is asked at each call.
        assertTrue(pumpAsks.containsAll(calls))
        // Settled 2 and 6: 12 calls an hour, each scanning at most one 4c window.
        val hourOfCalls = calls.filter { it >= at(9, 30) && it < at(69, 30) }
        assertEquals(12, hourOfCalls.size)
        for (c in hourOfCalls) assertTrue("${seconds(c)}", scanned(c, c + 5 * min) <= 60 * sec)
    }

    @Test fun pumpNotConnected_learnedOutsideAWindow_waitsForTheNext() {
        pair()
        inReach(grid(at(5), at(15)))
        useStore(ReadingStore(context, OTHER_DB, ::now).apply { addAll(listOf(reading(T)), ReadingStore.Source.PUMP) })
        connectedAt = { it < at(5, 50) }
        advanceTo(at(1))
        usePump()
        runUntil(at(10))
        assertEquals(listOf(at(5, 20), at(5, 50)), pumpAsks.take(2))
        // Settled 2: W = T from the pump's reading; T + 5 min 50 s is past the T + 5 window, so the call is 30 s before T + 10.
        assertEquals(at(9, 30), calls().first())
    }

    @Test fun pumpNotConnected_nothingKept_asksAtOnce() {
        pair()
        useStore(ReadingStore(context, OTHER_DB, ::now))
        connectedAt = { false }
        advanceTo(at(1))
        usePump()
        // Settled 2: with no reading to estimate from, at once.
        assertEquals(listOf(at(1)), pumpAsks)
        assertEquals(listOf(at(1)), calls())
    }

    @Test fun pumpNotConnected_sensorReading_thenPumpReturns_fetchesStop() {
        pair()
        inReach(grid(at(5), at(90)))
        connectedAt = { it >= at(20) }
        sendsReading = true
        advanceTo(at(1))
        usePump()
        runUntil(at(24, 30))
        val scans = radio.scanStarts.size
        val connects = radio.connects.size
        runUntil(at(84, 30))
        assertEquals(listOf(at(5, 20), at(9, 30), at(14, 30), at(19, 30)).map(::seconds), calls().map(::seconds))
        // Settled 9: the pump asked at the call's time answers connected, so no call is made; its readings end the mode.
        assertTrue(seconds(at(24, 30)) in pumpAsks.map(::seconds))
        assertTrue(seconds(at(25, 20)) in pumpAsks.map(::seconds))
        assertEquals(scans, radio.scanStarts.size)
        assertEquals(connects, radio.connects.size)
        assertEquals(at(80), store.latest(ReadingStore.Source.PUMP)!!.timeMs)
        assertEquals(at(80), store.latest()!!.timeMs)
    }

    // A miss, and Share covering

    @Test fun sensorMiss_thenShareOnTheLateSchedule_untilASensorSuccess() {
        pair()
        inReach(grid(at(40), at(80)))
        signIn()
        advanceTo(at(1))
        usePump()
        runUntil(at(80))
        assertEquals(listOf(at(7, 20), at(35, 20)), calls().take(2))
        // SensorDirect 532, 547: the search ends FETCH_SEARCH_MS after the call.
        assertEquals(at(18, 20), lines.first { it.second == "G7 fetch ended: NOT_FOUND" }.first)
        // Settled 4 and 5: the miss counted at the next planned ask, and Share asked from then on its own schedule.
        assertEquals(at(19, 20), shareAsks.first())
        assertTrue(shareAsks.count { it < at(35, 20) } > 1)
        // Settled 5: 13 min + 15 min after the first call.
        assertEquals(seconds(at(40)), seconds(Glucose.feed(context).since(at(39)).first().timeMs))
        assertEquals(emptyList<Long>(), shareAsks.filter { it in at(40)..at(70) })
    }

    // Share as before while no sensor can be asked

    /** The pump's reading at T, with no sensor read: T is now. */
    private fun pumpReadingNow() {
        T = now()
        Glucose.fromPump(context, listOf(reading(T)))
    }

    /** Share signed in and the pump connected and late: Share's first ask is at T + 7 min 20 s, as before. */
    private fun assertShareAskedAsBefore() {
        signIn()
        advanceTo(at(1))
        usePump()
        runUntil(at(10))
        assertEquals(at(7, 20), shareAsks.first())
    }

    @Test fun noSensorPaired_asksShare() {
        pumpReadingNow()
        assertShareAskedAsBefore()
        assertEquals(0, radio.calls)
    }

    @Test fun noKeys_asksShare_noRadioCall() {
        direct = newDirect(keys = null)
        pumpReadingNow()
        assertShareAskedAsBefore()
        assertEquals(0, radio.calls)
    }

    @Test fun bluetoothOff_asksShare_noRadioCall() {
        pair()
        radio.setAdapter(false)
        looper.idle()
        val calls = radio.calls
        assertShareAskedAsBefore()
        assertEquals(calls, radio.calls)
    }

    @Test fun bluetoothNotAllowed_asksShare_noRadioCall() {
        pair()
        radio.allowed = false
        direct.recheckPermission()
        looper.idle()
        val calls = radio.calls
        assertShareAskedAsBefore()
        assertEquals(calls, radio.calls)
    }

    @Test fun pairingRunning_asksShare_notTheSensor() {
        pair()
        signIn()
        advanceTo(at(1))
        usePump()
        runUntil(at(7))
        val connects = radio.connects.size
        direct.pair(OTHER_CODE) // no sensor nearby has it: it searches for 11 min
        runUntil(at(10))
        assertEquals(PairingStage.LOOKING, direct.pairing.value?.stage)
        assertEquals(at(7, 20), shareAsks.first())
        assertEquals(emptyList<Long>(), calls())
        assertTrue(lines.none { it.second.startsWith("G7 fetch") })
        assertEquals(connects, radio.connects.size)
    }

    @Test fun sensorLinkCannotBeBuilt_asksShare() {
        pumpReadingNow()
        Glucose.useForTesting(share, store, { throw IllegalStateException("made-up: no Bluetooth adapter") }, ::now)
        signIn()
        advanceTo(at(1))
        usePump()
        runUntil(at(20))
        assertEquals(at(7, 20), shareAsks.first())
        assertTrue(shareAsks.size > 1)
        assertTrue(nextAlarmAt()!! > SystemClock.elapsedRealtime())
        assertEquals(
            listOf("Glucose: no sensor link (IllegalStateException)"),
            lines.map { it.second }.filter { it.startsWith("Glucose: no sensor link") },
        )
    }

    @Test fun bluetoothOffDuringARead_sharesMeanwhile_thenAsksTheSensorAgain() {
        pair()
        signIn()
        advanceTo(at(1))
        usePump()
        runUntil(at(8))
        assertEquals(listOf(at(7, 20)), calls())
        radio.setAdapter(false) // the read ends, storing nothing
        runUntil(at(9))
        // Settled 4: no sensor can be asked, so Share is, at the next planned ask.
        assertEquals(listOf(at(8, 20)), shareAsks)
        radio.setAdapter(true)
        runUntil(at(10))
        // The stopped read counts as no miss: the first decision after Bluetooth is back, T + 9 min 20 s, asks the sensor.
        assertEquals(listOf(at(7, 20), at(9, 20)), calls())
    }

    @Test fun bluetoothOffDuringAReadAfterAMiss_keepsTheBackOffAndShare() {
        pair()
        signIn()
        advanceTo(at(1))
        usePump()
        runUntil(at(36))
        // Settled 5: the T + 7 min 20 s call missed (NOT_FOUND at T + 18 min 20 s), so Share covers from T + 19 min 20 s
        // and the second call is 13 + 15 min after the first.
        assertEquals(listOf(at(7, 20), at(35, 20)), calls())
        assertEquals(at(19, 20), shareAsks.first())
        radio.setAdapter(false) // the second read ends, storing nothing; the ask at T + 40 min 20 s sees it off
        runUntil(at(41))
        radio.setAdapter(true)
        runUntil(at(70))
        // A read cut short is neither a miss nor a success: one miss still counted, so the next call is
        // T + 35 min 20 s + 13 min + 15 min, and Share stays on its own schedule throughout.
        assertEquals(listOf(at(7, 20), at(35, 20), at(63, 20)), calls())
        assertEquals("Glucose: asked the sensor (misses 1)", lines.single { it.first == at(63, 20) && it.second.startsWith("Glucose: asked the sensor") }.second)
        assertTrue(shareAsks.zipWithNext().all { (a, b) -> b - a <= ShareFeed.SLOWEST_MS })
        assertTrue(shareAsks.last() >= at(65))
    }

    // The spacing after misses

    /** Asserts the scanning limits of settled 6 from the first call [first] to 4 h after it. */
    private fun assertScanningLimits(calls: List<Long>, first: Long) {
        assertTrue(scanned(calls[0], calls[1]) <= 3 * min)
        for ((c, next) in calls.zipWithNext().drop(1)) assertTrue(scanned(c, next) <= 11 * min)
        assertTrue(scanned(calls.last(), first + 4 * hour) <= 11 * min)
        assertTrue(mostScannedInAnHour(first, first + 4 * hour) <= 22 * min)
    }

    @Test fun unreachableSensor_backsOff_pumpConnectedLate() {
        pair()
        advanceTo(at(1))
        usePump()
        val first = at(7, 20)
        runUntil(first + 4 * hour)
        // Settled 5 and 6: 13 min plus 0, 15, 30 and 60 min of rest after the last call.
        assertEquals(listOf(0, 28, 71, 144, 217).map { first + it * min }, calls())
        assertScanningLimits(calls(), first)
    }

    @Test fun unreachableSensor_backsOff_pumpNotConnected() {
        pair()
        connectedAt = { false }
        advanceTo(at(1))
        usePump()
        val first = at(5, 20)
        runUntil(first + 4 * hour)
        // Settled 2, 5 and 6: each allowed time snapped to 30 s before the next expected reading.
        assertEquals(listOf(at(5, 20), at(34, 30), at(79, 30), at(154, 30), at(229, 30)), calls())
        assertScanningLimits(calls(), first)
    }

    @Test fun endedSensor_backsOffLikeAMiss() {
        pair()
        inReach(grid(at(5), at(255)), G7SensorState.Ended)
        advanceTo(at(1))
        usePump()
        val first = at(7, 20)
        runUntil(first + 4 * hour)
        assertEquals(listOf(0, 28, 71, 144, 217).map { first + it * min }, calls())
    }

    @Test fun warmingUp_isNotAMiss() {
        pair()
        inReach(grid(at(5), at(25)), G7SensorState.WarmingUp)
        signIn()
        advanceTo(at(1))
        usePump()
        runUntil(at(21))
        // Settled 5: no miss, so no rest: 13 min after the first call.
        assertEquals(listOf(at(7, 20), at(20, 20)), calls())
        assertEquals(emptyList<Long>(), shareAsks)
    }

    @Test fun noStoredKey_shareCovers_andCallsBackOffWithNoRadio() {
        pair()
        signIn()
        radio.bonds.remove(ADDRESS)
        val checks = radio.bondChecks.size
        val scans = radio.scanStarts.size
        val connects = radio.connects.size
        advanceTo(at(1))
        usePump()
        runUntil(at(7, 20))
        looper.idle()
        // SensorDirect 522–524: one bond check, no scan, the key cleared.
        assertEquals(checks + 1, radio.bondChecks.size)
        assertEquals(scans, radio.scanStarts.size)
        assertEquals(SensorState.COULD_NOT_CONNECT, direct.state.value)
        assertNull(sensorStore().load()!!.sharedKey)
        runUntil(at(230))
        // Settled 10: Share covers from the next planned ask, and stays on its schedule.
        assertEquals(at(8, 20), shareAsks.first())
        assertTrue(shareAsks.zipWithNext().all { (a, b) -> b - a <= ShareFeed.SLOWEST_MS })
        assertTrue(shareAsks.last() >= at(225))
        assertEquals(listOf(at(7, 20), at(35, 20), at(78, 20), at(151, 20), at(224, 20)), calls())
        // SensorDirect 516: no key, no radio call.
        assertEquals(checks + 1, radio.bondChecks.size)
        assertEquals(scans, radio.scanStarts.size)
        assertEquals(connects, radio.connects.size)
    }

    @Test fun restartWithAStoredMiss_sharesAtOnce_thenWaits15Min() {
        pair()
        signIn()
        direct.fetch() // the sensor is not in reach
        looper.idleFor(Duration.ofMinutes(12))
        assertEquals(SensorState.NOT_FOUND, direct.state.value)
        T += 15 * min
        advanceTo(T)
        Glucose.fromPump(context, listOf(reading(T)))
        direct = newDirect()
        useStore(ReadingStore(context, DB, ::now))
        advanceTo(at(1))
        usePump()
        runUntil(at(17))
        // Settled 5: a stored miss counts one at the first decision, T + 1 min: Share covers, and the call waits 15 min.
        assertEquals(at(7, 20), shareAsks.first())
        assertEquals(at(16), calls().first())
    }

    @Test fun pairingANewSensor_endsTheBackOff() {
        pair()
        signIn()
        advanceTo(at(1))
        usePump()
        runUntil(at(95))
        assertEquals(listOf(at(7, 20), at(35, 20), at(78, 20)), calls())
        radio.sensors += Sensor(OTHER_ADDRESS, "DXCMBB", FakeG7(OTHER_CODE, reading = served(SINCE_START, 4)))
        direct.pair(OTHER_CODE)
        looper.idleFor(Duration.ofSeconds(30))
        assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
        radio.sensors.clear()
        val p = sensorStore().load()!!.lastReadingAtMs!!
        val shares = shareAsks.size
        runUntil(p + 18 * min)
        // Settled 5: the new pairing's reading is a success: the next late reading gets a call at once, not 73 min later.
        assertEquals(p + 7 * min + 20 * sec, calls()[3])
        assertEquals(shares, shareAsks.size)
    }

    @Test fun pumpBack_noMoreFetches() {
        pair()
        connectedAt = { false }
        advanceTo(at(1))
        usePump()
        runUntil(at(48)) // the second fetch, at T + 34 min 30 s, is counted a miss by T + 47 min 30 s
        assertEquals(listOf(at(5, 20), at(34, 30)), calls())
        connectedAt = { true }
        for (k in 10..21) radio.handler.postAtTime({ Glucose.fromPump(context, listOf(reading(at(5 * k)))) }, at(5 * k, 10) - BASE)
        val scans = radio.scanStarts.size
        runUntil(at(108))
        assertEquals(2, calls().size)
        assertEquals(scans, radio.scanStarts.size)
    }

    @Test fun fetchesNeverOverlap() {
        pair()
        advanceTo(at(1))
        usePump()
        val scans = radio.scanStarts.size
        runUntil(at(18, 20))
        // The pump's late schedule asks every 60 s, then every 2 min, through the whole fetch.
        assertTrue(lines.count { it.second.startsWith("Glucose: asked the pump") && it.first in at(7, 21)..at(18, 19) } >= 8)
        assertEquals(listOf(at(7, 20)), calls())
        assertEquals(1, lines.count { it.second.startsWith("G7 fetch: scanning") })
        assertEquals(listOf(at(9, 45), at(14, 45)), scanStarts().drop(scans))
    }

    @Test fun logs_nameNoReadingCodeOrAddress() {
        Glucose.useTimberForG7Log()
        pair()
        inReach(grid(at(5), at(35)))
        connectedAt = { false }
        signIn()
        advanceTo(at(1))
        usePump()
        runUntil(at(30))
        assertTrue(keptAfterT().size >= 5)
        val value = Regex("\\b$MGDL\\b")
        val leaks = lines.map { it.second }.filter { CODE in it || ADDRESS in it || value.containsMatchIn(it) }
        assertEquals(emptyList<String>(), leaks)
    }

    @Test fun aPumpCopyReplacingTheSensorsReadingLeavesItsTimeAtThatReading() {
        pair()
        store.addAll(listOf(reading(T)), ReadingStore.Source.PUMP)
        assertNull(store.latest(ReadingStore.Source.SENSOR))
        assertEquals(T, direct.lastReadingAtMs.value)
    }

    private companion object {
        const val DB = "sensor-fallback-test.db"
        const val OTHER_DB = "sensor-fallback-test-2.db"
        const val BASE = 1_800_000_000_000L
        const val CODE = "8395"
        const val OTHER_CODE = "6172"
        const val ADDRESS = "F0:0D:00:00:00:0A"
        const val OTHER_ADDRESS = "F0:0D:00:00:00:0B"
        const val MGDL = 263

        /** The sensor's own seconds since its start at T: three days. */
        const val SINCE_START = 259_200L
    }
}
