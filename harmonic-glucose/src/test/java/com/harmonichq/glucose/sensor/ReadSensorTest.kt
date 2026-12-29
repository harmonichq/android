package com.harmonichq.glucose.sensor

import android.app.AlarmManager
import android.content.Context
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import com.harmonichq.g7.FakeG7
import com.harmonichq.g7.FakeG7.Served
import com.harmonichq.g7.G7Characteristic
import com.harmonichq.g7.G7Keys
import com.harmonichq.g7.G7SensorState
import com.harmonichq.g7.keks.util.Log
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.Glucose
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.ReadingStore
import com.harmonichq.glucose.Trend
import com.harmonichq.glucose.sensor.FakeSensorRadio.Sensor
import com.harmonichq.secrets.SealedFile
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowSystemClock
import timber.log.Timber
import java.io.File
import java.time.Duration
import java.util.Base64
import javax.crypto.KeyGenerator

/**
 * Reading the paired G7 when asked: [SensorDirect.fetch], with what it stores read back through
 * [Glucose.feed]. Every address, code, key and glucose value here is made up, and every sensor is a
 * FakeG7 on a fake radio.
 */
@RunWith(RobolectricTestRunner::class)
class ReadSensorTest {
    @get:Rule val dir = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val looper = shadowOf(Looper.getMainLooper())
    private val keys = G7Keys.fromClassPath(FakeG7.MADE_UP_KEYS)!!
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val file get() = File(dir.root, SensorStore.FILE_NAME)
    private val wakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "harmonic:g7-test")
    private val radio = FakeSensorRadio()
    private val alarm = FakeSensorAlarm()
    private val sec = 1_000L
    private val min = 60_000L
    private val hour = 60 * min

    /** The phone's clock: a made-up date, moving with the looper's. */
    private fun now() = BASE + SystemClock.elapsedRealtime()

    private val code = "8395"
    private val otherCode = "6172"
    private val a = "F0:0D:00:00:00:0A"
    private val b = "F0:0D:00:00:00:0B"

    /** The sensor's own seconds since start in the reading it serves: three days. */
    private val sinceStart = 259_200L
    private val age = 4

    private fun served(mgdl: Int = 187, state: G7SensorState = G7SensorState.Ok, secondsSinceStart: Long = sinceStart) =
        Served(secondsSinceStart = secondsSinceStart, ageSeconds = age, mgdl = mgdl, rate = -12, state = state)

    private val feed get() = Glucose.feed(context)

    @Before fun setUp() {
        context.deleteDatabase(DB)
        Glucose.useForTesting(null, ReadingStore(context, DB, ::now), clock = ::now)
    }

    @After fun tearDown() {
        Log.sink = null
        Timber.uprootAll()
        Glucose.useForTesting(null, null)
    }

    private fun direct(keys: G7Keys? = this.keys, readingsSince: (Long) -> List<GlucoseReading> = feed::since) =
        SensorDirect(keys, store(), radio, wakeLock, alarm, { Glucose.fromSensor(context, it) }, readingsSince, ::now)

    private fun store() = SensorStore(file) { key }
    private fun stored() = store().load()

    private fun idle() = looper.idle()
    private fun idleFor(ms: Long) = looper.idleFor(Duration.ofMillis(ms))
    private fun uptime() = SystemClock.elapsedRealtime()

    /**
     * Pairs sensor a and waits for the end; the sensor then goes away. [reading] null: the sensor
     * sends no reading after sign-on, so none is stored and lastReadingAtMs stays unset.
     */
    private fun pair(direct: SensorDirect, reading: Served? = null): Sensor {
        val sensor = Sensor(a, "DXCMAA", FakeG7(code, reading = reading ?: served()), servesReading = reading != null)
        radio.sensors.clear()
        radio.sensors += sensor
        direct.pair(code)
        if (reading == null) {
            // A window closed with no reading starts a fetch; these tests start their own, so the window is
            // closed by stopPairing, which starts none, while it is open.
            idleFor(5 * sec)
            assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
            direct.stopPairing()
            idleFor(25 * sec)
        } else {
            idleFor(30 * sec)
            assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
        }
        assertTrue(radio.openLinks.isEmpty())
        radio.sensors.clear()
        return sensor
    }

    /** The paired sensor, nearby again: bonded, signing on with the key its pairing shared. */
    private fun nearby(
        reading: Served = served(),
        backfill: List<Served> = emptyList(),
        backfillAnswerAt: Int = backfill.size,
        authenticated: Int = 1,
        bonded: Int = 1,
        answers: Boolean = true,
        servesReading: Boolean = true,
    ): Sensor {
        val g7 = FakeG7(
            code, authenticated = authenticated, bonded = bonded, sharedKey = stored()!!.sharedKey,
            reading = reading, backfill = backfill, backfillAnswerAt = backfillAnswerAt,
        )
        val sensor = Sensor(a, "DXCMAA", g7, answers = answers, servesReading = servesReading)
        radio.sensors.clear()
        radio.sensors += sensor
        return sensor
    }

    /** A sensor paired with no pairing reading, so a fetch scans at once and finds it a second later. */
    private fun pairedNoWake(): SensorDirect = direct().also { pair(it) }

    /** When a fetch called now, with no wake known and the sensor nearby, gets its reading: the phone's time. */
    private fun arrivalOfFetchNow() = now() + FakeSensorRadio.ADVERTISES_AFTER_MS + FakeSensorRadio.READY_AFTER_MS + SensorDirect.DATA_STEP_DELAY_MS

    /** The reading held at [timeMs], or null. */
    private fun heldAt(timeMs: Long) = feed.since(0).firstOrNull { it.timeMs == timeMs }

    /**
     * The reading held at [timeMs] is the sensor's: a sensor copy 30 s earlier is dropped, so it is not
     * Share's, and a pump copy 60 s earlier replaces it, so it is not the pump's (ReadingStore's rank).
     */
    private fun assertSensorCopy(timeMs: Long) {
        val held = heldAt(timeMs)!!
        Glucose.fromSensor(context, listOf(GlucoseReading(timeMs - 30 * sec, 99, Trend.FLAT)))
        assertEquals(held, heldAt(timeMs))
        Glucose.fromPump(context, listOf(GlucoseReading(timeMs - 60 * sec, 98, Trend.FLAT)))
        assertNull(heldAt(timeMs))
        assertEquals(98, heldAt(timeMs - 60 * sec)?.mgdl)
    }

    /** Stores pump readings at [times]. */
    private fun pumpAt(times: List<Long>) = Glucose.fromPump(context, times.map { GlucoseReading(it, 120, Trend.FLAT) })

    /** Every 5 min back from [from], until 24 h before the fetch's reading. */
    private fun everyFiveMinBack(from: Long, r: Long) = generateSequence(from) { it - 5 * min }.takeWhile { it > r - 24 * hour }.toList()

    private fun scanned(fromStart: Int) =
        radio.scanStarts.drop(fromStart).zip(radio.scanStops.drop(fromStart)).sumOf { (s, e) -> e - s }

    // When nothing is read

    @Test fun `fetch in a build with no keys makes no radio call and reads NO_KEYS`() {
        val direct = direct(keys = null)
        direct.fetch()
        idleFor(20 * min)
        assertEquals(0, radio.calls)
        assertEquals(SensorState.NO_KEYS, direct.state.value)
    }

    @Test fun `fetch with nothing paired makes no radio call and reads OFF`() {
        val direct = direct()
        direct.fetch()
        idleFor(20 * min)
        assertEquals(0, radio.calls)
        assertEquals(SensorState.OFF, direct.state.value)
    }

    @Test fun `fetch without permission makes no radio call and reads NO_PERMISSION`() {
        val direct = pairedNoWake()
        nearby()
        radio.allowed = false
        val calls = radio.calls
        direct.fetch()
        idleFor(20 * min)
        assertEquals(calls, radio.calls)
        assertEquals(SensorState.NO_PERMISSION, direct.state.value)
    }

    @Test fun `fetch with Bluetooth off makes no radio call and reads BLUETOOTH_OFF`() {
        val direct = pairedNoWake()
        nearby()
        radio.enabled = false
        val calls = radio.calls
        direct.fetch()
        idleFor(20 * min)
        assertEquals(calls, radio.calls)
        assertEquals(SensorState.BLUETOOTH_OFF, direct.state.value)
    }

    @Test fun `fetch with no stored key reads COULD_NOT_CONNECT and makes no radio call`() {
        pair(direct())
        store().save(stored()!!.copy(sharedKey = null))
        val direct = direct()
        nearby()
        val calls = radio.calls
        direct.fetch()
        idleFor(20 * min)
        assertEquals(calls, radio.calls)
        assertEquals(SensorState.COULD_NOT_CONNECT, direct.state.value)
        assertTrue(feed.since(0).isEmpty())
    }

    // A reading

    @Test fun `a fetch stores the reading as the sensor's, timed now less its age, with its arrow, and hangs up`() {
        val direct = pairedNoWake()
        val sensor = nearby()
        val arrival = arrivalOfFetchNow()
        direct.fetch()
        idleFor(min)

        assertEquals(arrival - BASE, radio.readingDeliveredAt)
        val r = arrival - age * sec
        val held = heldAt(r)!!
        assertEquals(187, held.mgdl)
        assertEquals(Bound.NONE, held.bound)
        // -12 tenths of mg/dL a minute: over -2 and up to -1 mg/dL a minute.
        assertEquals(Trend.FORTY_FIVE_DOWN, held.trend)
        assertEquals(arrival, held.arrivedMs)
        assertEquals(r, stored()!!.lastReadingAtMs)
        assertEquals(stored()!!.lastReadingAtMs, direct.lastReadingAtMs.value)
        assertEquals(SensorState.PAIRED, direct.state.value)

        // Hung up: the sensor was told, the link closed, nothing left running.
        assertEquals(0x09.toByte(), sensor.g7.written.last().second[0])
        assertTrue(radio.openLinks.isEmpty())
        assertFalse(radio.scanning)
        assertFalse(wakeLock.isHeld)
        assertTrue(looper.isIdle)
        assertEquals(Duration.ZERO, looper.nextScheduledTaskTime)
        assertNull(shadowOf(context.getSystemService(AlarmManager::class.java)).peekNextScheduledAlarm())

        assertSensorCopy(r)
    }

    @Test fun `a reading of 39 is stored LOW with no number`() {
        val direct = pairedNoWake()
        nearby(served(mgdl = 39))
        val r = arrivalOfFetchNow() - age * sec
        direct.fetch()
        idleFor(min)
        val held = heldAt(r)!!
        assertEquals(Bound.BELOW, held.bound)
        assertNull(held.mgdl)
    }

    @Test fun `a reading of 401 is stored HIGH with no number`() {
        val direct = pairedNoWake()
        nearby(served(mgdl = 401))
        val r = arrivalOfFetchNow() - age * sec
        direct.fetch()
        idleFor(min)
        val held = heldAt(r)!!
        assertEquals(Bound.ABOVE, held.bound)
        assertNull(held.mgdl)
    }

    @Test fun `a reading of 0 is not stored and its time is`() {
        val direct = pairedNoWake()
        nearby(served(mgdl = 0))
        val r = arrivalOfFetchNow() - age * sec
        direct.fetch()
        idleFor(min)
        assertTrue(feed.since(0).isEmpty())
        assertEquals(r, stored()!!.lastReadingAtMs)
        assertEquals(stored()!!.lastReadingAtMs, direct.lastReadingAtMs.value)
    }

    @Test fun `while a fetch searches the state reads PAIRED, even after one ended NOT_FOUND, and the condition is set at the end`() {
        val direct = pairedNoWake()
        direct.fetch()
        idleFor(11 * min)
        assertEquals(SensorState.NOT_FOUND, direct.state.value)

        direct.fetch()
        idle()
        assertEquals(SensorState.PAIRED, direct.state.value)
        idleFor(11 * min - 1)
        assertEquals(SensorState.PAIRED, direct.state.value)
        idleFor(1)
        assertEquals(SensorState.NOT_FOUND, direct.state.value)
        assertEquals(SensorState.NOT_FOUND, stored()!!.condition)
    }

    // The sensor's state

    @Test fun `a warming up sensor stores nothing and reads WARMING_UP`() {
        val direct = pairedNoWake()
        nearby(served(state = G7SensorState.WarmingUp))
        direct.fetch()
        idleFor(min)
        assertTrue(feed.since(0).isEmpty())
        assertEquals(SensorState.WARMING_UP, direct.state.value)
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `an ended sensor stores nothing and reads ENDED`() = assertEnded(G7SensorState.Ended)

    @Test fun `SensorFailed11 reads ENDED`() = assertEnded(G7SensorState.SensorFailed11)

    @Test fun `SensorFailedStart2 reads ENDED`() = assertEnded(G7SensorState.SensorFailedStart2)

    private fun assertEnded(state: G7SensorState) {
        val direct = pairedNoWake()
        nearby(served(state = state))
        direct.fetch()
        idleFor(min)
        assertTrue(feed.since(0).none { it.mgdl == 187 })
        assertEquals(SensorState.ENDED, direct.state.value)
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `TransmitterProblem stores nothing and clears the condition`() = assertCleared(G7SensorState.TransmitterProblem)

    @Test fun `Errors stores nothing and clears the condition`() = assertCleared(G7SensorState.Errors)

    private fun assertCleared(state: G7SensorState) {
        val direct = pairedNoWake()
        nearby(served(state = G7SensorState.WarmingUp))
        direct.fetch()
        idleFor(min)
        assertEquals(SensorState.WARMING_UP, direct.state.value)

        nearby(served(state = state))
        direct.fetch()
        idleFor(12 * min)
        assertTrue(feed.since(0).isEmpty())
        assertNull(stored()!!.condition)
        assertEquals(SensorState.PAIRED, direct.state.value)
    }

    @Test fun `a later usable reading clears WARMING_UP`() = assertClearedBy(G7SensorState.WarmingUp, SensorState.WARMING_UP)

    @Test fun `a later usable reading clears ENDED`() = assertClearedBy(G7SensorState.Ended, SensorState.ENDED)

    private fun assertClearedBy(first: G7SensorState, condition: SensorState) {
        val direct = pairedNoWake()
        nearby(served(state = first))
        direct.fetch()
        idleFor(min)
        assertEquals(condition, direct.state.value)

        nearby(served(mgdl = 140))
        direct.fetch()
        idleFor(12 * min)
        assertEquals(SensorState.PAIRED, direct.state.value)
        assertNull(stored()!!.condition)
        assertEquals(140, feed.latest()?.mgdl)
    }

    @Test fun `a stored condition this build does not know loads as none, with the sensor still paired`() {
        val json = JSONObject().put("address", a).put("code", code)
            .put("sharedKey", Base64.getEncoder().encodeToString(ByteArray(16) { it.toByte() }))
            .put("lastReadingAtMs", BASE).put("condition", "A_LATER_CONDITION")
        SealedFile(file) { key }.write(json.toString().toByteArray(Charsets.UTF_8))
        val loaded = stored()!!
        assertEquals(a, loaded.address)
        assertEquals(code, loaded.code)
        assertArrayEquals(ByteArray(16) { it.toByte() }, loaded.sharedKey)
        assertEquals(BASE, loaded.lastReadingAtMs)
        assertNull(loaded.condition)
        assertEquals(SensorState.PAIRED, direct().state.value)
    }

    @Test fun `a new SensorDirect over the same store reads the stored condition`() {
        val direct = pairedNoWake()
        nearby(served(state = G7SensorState.WarmingUp))
        direct.fetch()
        idleFor(min)
        assertEquals(SensorState.WARMING_UP, direct().state.value)
    }

    // Another sensor, the key and the bond

    @Test fun `a sensor at the paired address that answers not authenticated reads COULD_NOT_CONNECT and stores nothing`() {
        val direct = pairedNoWake()
        nearby(authenticated = 0, bonded = 1)
        direct.fetch()
        idleFor(min)
        assertEquals(SensorState.COULD_NOT_CONNECT, direct.state.value)
        assertTrue(feed.since(0).isEmpty())
        assertNull(stored()!!.lastReadingAtMs)
        assertTrue(radio.openLinks.isEmpty())
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `a ForgetSharedKey during a fetch clears the stored key, and the next fetch reads COULD_NOT_CONNECT with no radio call`() {
        val direct = pairedNoWake()
        nearby(authenticated = 1, bonded = 3)
        direct.fetch()
        idleFor(12 * min)
        assertNull(stored()!!.sharedKey)
        assertFalse(wakeLock.isHeld)

        val calls = radio.calls
        direct.fetch()
        idleFor(12 * min)
        assertEquals(calls, radio.calls)
        assertEquals(SensorState.COULD_NOT_CONNECT, direct.state.value)
    }

    @Test fun `a bond lost before the fetch reads COULD_NOT_CONNECT with no scan, and the key is cleared`() {
        val direct = pairedNoWake()
        nearby()
        radio.bonds.clear()
        val starts = radio.scanStarts.size
        direct.fetch()
        idleFor(12 * min)
        assertEquals(starts, radio.scanStarts.size)
        assertEquals(SensorState.COULD_NOT_CONNECT, direct.state.value)
        assertNull(stored()!!.sharedKey)
        assertTrue(feed.since(0).isEmpty())
    }

    @Test fun `a bond lost during the fetch reads COULD_NOT_CONNECT at once, and the key is cleared`() {
        val direct = pairedNoWake()
        nearby(answers = false)
        direct.fetch()
        idleFor(2 * sec)
        assertEquals(listOf(a), radio.openLinks)
        radio.loseBond(a)
        idle()
        assertEquals(SensorState.COULD_NOT_CONNECT, direct.state.value)
        assertNull(stored()!!.sharedKey)
        assertTrue(radio.openLinks.isEmpty())
        assertFalse(radio.scanning)
        assertFalse(wakeLock.isHeld)
        assertTrue(feed.since(0).isEmpty())
    }

    @Test fun `a sensor asking for a new bond is disconnected, reads COULD_NOT_CONNECT, and no bond is requested`() {
        val direct = pairedNoWake()
        nearby(authenticated = 1, bonded = 0)
        val requests = radio.bondRequests.size
        direct.fetch()
        idleFor(min)
        assertEquals(requests, radio.bondRequests.size)
        assertEquals(a, radio.disconnects.last())
        assertTrue(radio.openLinks.isEmpty())
        assertEquals(SensorState.COULD_NOT_CONNECT, direct.state.value)
        assertTrue(feed.since(0).isEmpty())
        assertFalse(wakeLock.isHeld)
    }

    // Links and ends

    @Test fun `a sensor that signs on and sends no reading is hung up 10 s after sign-on, the search goes on, and the deadline reads COULD_NOT_CONNECT`() {
        val direct = pairedNoWake()
        nearby(servesReading = false)
        val c = uptime()
        direct.fetch()
        val signedOn = c + FakeSensorRadio.ADVERTISES_AFTER_MS + FakeSensorRadio.READY_AFTER_MS
        idleFor(signedOn - uptime())
        assertTrue(radio.turnedOn.contains(a to G7Characteristic.Control))
        val starts = radio.scanStarts.size
        idleFor(10 * sec - 1)
        assertEquals(listOf(a), radio.openLinks)
        idleFor(1)
        assertTrue(radio.openLinks.isEmpty())
        assertEquals(starts + 1, radio.scanStarts.size)
        assertEquals(signedOn + 10 * sec, radio.scanStarts.last())

        idleFor(12 * min)
        assertEquals(SensorState.COULD_NOT_CONNECT, direct.state.value)
        assertFalse(radio.scanning)
        assertTrue(radio.openLinks.isEmpty())
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `pair during a fetch ends it, stores nothing more, and the pairing starts`() {
        val direct = pairedNoWake()
        direct.fetch()
        idleFor(5 * sec)
        assertTrue(radio.scanning)
        radio.sensors += Sensor(b, "DXCMBB", FakeG7(otherCode), servesReading = false)
        direct.pair(otherCode)
        idle()
        assertEquals(PairingStage.LOOKING, direct.pairing.value?.stage)
        assertNull(stored()!!.condition)
        idleFor(30 * sec)
        assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
        assertEquals(b, stored()!!.address)
        assertTrue(feed.since(0).isEmpty())
    }

    @Test fun `forgetSensor during a fetch ends it, empties the store and reads OFF`() {
        val direct = pairedNoWake()
        direct.fetch()
        idleFor(5 * sec)
        direct.forgetSensor()
        idle()
        assertNull(stored())
        assertEquals(SensorState.OFF, direct.state.value)
        assertFalse(radio.scanning)
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `Bluetooth turned off during a fetch ends it and reads BLUETOOTH_OFF`() {
        val direct = pairedNoWake()
        direct.fetch()
        idleFor(5 * sec)
        radio.setAdapter(false)
        idle()
        assertEquals(SensorState.BLUETOOTH_OFF, direct.state.value)
        assertNull(stored()!!.condition)
        assertFalse(radio.scanning)
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `a link still open at the deadline is not cut by it, and its reading is stored`() {
        val direct = pairedNoWake()
        val c = uptime()
        direct.fetch()
        idleFor(11 * min - 100)
        val sensor = nearby()
        radio.advertise(sensor)
        idle()
        assertEquals(listOf(a), radio.openLinks)
        idleFor(100)
        assertEquals(c + 11 * min, uptime())
        assertEquals(listOf(a), radio.openLinks)
        idleFor(min)
        assertEquals(187, feed.latest()?.mgdl)
        assertEquals(SensorState.PAIRED, direct.state.value)
        assertFalse(wakeLock.isHeld)
    }

    // When to scan

    @Test fun fetch_noLastReadingTime_scansAtOnceUntilTheDeadline() {
        val direct = pairedNoWake()
        val from = radio.scanStarts.size
        val c = uptime()
        direct.fetch()
        idle()
        assertEquals(listOf(c), radio.scanStarts.drop(from))
        idleFor(11 * min - 1)
        assertTrue(radio.scanning)
        assertEquals(listOf(c), radio.scanStarts.drop(from))
        idleFor(1)
        assertFalse(radio.scanning)
        assertEquals(listOf(c + 11 * min), radio.scanStops.drop(from))
        assertEquals(SensorState.NOT_FOUND, direct.state.value)
        assertEquals(11 * min, scanned(from))
        assertFalse(wakeLock.isHeld)
    }

    @Test fun fetch_lastReadingTime25hOld_scansAtOnce() {
        val direct = direct()
        pair(direct, reading = served())
        val t = stored()!!.lastReadingAtMs!!
        idleFor(t + 25 * hour - now())
        val from = radio.scanStarts.size
        val c = uptime()
        direct.fetch()
        idle()
        assertEquals(listOf(c), radio.scanStarts.drop(from))
        idleFor(11 * min)
        assertEquals(11 * min, scanned(from))
    }

    /** Pairs with a reading, then waits until [sinceReading] after it; returns the fetch's call time on the looper's clock. */
    private fun pairedWithWake(direct: SensorDirect, sinceReading: Long): Long {
        pair(direct, reading = served())
        val t = stored()!!.lastReadingAtMs!!
        idleFor(t + sinceReading - now())
        return uptime()
    }

    @Test fun fetch_knownWake_waitsThenScansInWindows() {
        val direct = direct()
        val c = pairedWithWake(direct, 2 * min)
        val from = radio.scanStarts.size
        direct.fetch()
        idleFor(2 * min + 45 * sec - 1)
        assertFalse(radio.scanning)
        assertEquals(from, radio.scanStarts.size)
        idleFor(1)
        assertTrue(radio.scanning)
        idleFor(min - 1)
        assertTrue(radio.scanning)
        idleFor(1)
        assertFalse(radio.scanning)
        idleFor(4 * min - 1)
        assertFalse(radio.scanning)
        idleFor(1)
        assertTrue(radio.scanning)
        idleFor(min)
        assertFalse(radio.scanning)
        idleFor(11 * min - (8 * min + 45 * sec) - 1)
        assertEquals(SensorState.PAIRED, direct.state.value)
        idleFor(1)

        assertEquals(listOf(c + 2 * min + 45 * sec, c + 7 * min + 45 * sec), radio.scanStarts.drop(from))
        assertEquals(listOf(c + 3 * min + 45 * sec, c + 8 * min + 45 * sec), radio.scanStops.drop(from))
        assertEquals(SensorState.NOT_FOUND, direct.state.value)
        assertEquals(2 * min, scanned(from))
        assertFalse(wakeLock.isHeld)
    }

    @Test fun fetch_knownWake_windowStillOpen_scansNow() {
        val direct = direct()
        val c = pairedWithWake(direct, 5 * min + 30 * sec)
        val from = radio.scanStarts.size
        direct.fetch()
        idle()
        assertTrue(radio.scanning)
        idleFor(15 * sec - 1)
        assertTrue(radio.scanning)
        idleFor(1)
        assertFalse(radio.scanning)
        idleFor(4 * min)
        assertEquals(listOf(c, c + 4 * min + 15 * sec), radio.scanStarts.drop(from))
        assertEquals(listOf(c + 15 * sec), radio.scanStops.drop(from))
    }

    @Test fun fetch_knownWake_foundInFirstWindow_readsAndStops() {
        val direct = direct()
        val c = pairedWithWake(direct, 2 * min)
        val from = radio.scanStarts.size
        val connects = radio.connects.size
        direct.fetch()
        idleFor(3 * min + 10 * sec)
        assertTrue(radio.scanning)
        val arrival = now() + FakeSensorRadio.READY_AFTER_MS + SensorDirect.DATA_STEP_DELAY_MS
        radio.advertise(nearby())
        idleFor(11 * min)

        assertEquals(connects + 1, radio.connects.size)
        assertEquals(187, heldAt(arrival - age * sec)?.mgdl)
        assertEquals(listOf(c + 2 * min + 45 * sec), radio.scanStarts.drop(from))
        assertEquals(SensorState.PAIRED, direct.state.value)
        assertFalse(wakeLock.isHeld)
    }

    @Test fun fetch_oldSensorRows_neverSetTheWindow() {
        val direct = pairedNoWake()
        Glucose.fromSensor(context, listOf(GlucoseReading(now() - 2 * min, 130, Trend.FLAT), GlucoseReading(now() - 7 * min, 128, Trend.FLAT)))
        val from = radio.scanStarts.size
        val c = uptime()
        direct.fetch()
        idle()
        assertEquals(listOf(c), radio.scanStarts.drop(from))
        assertTrue(radio.scanning)
    }

    /** A fetch around a known wake that ends NOT_FOUND. */
    private fun missed(direct: SensorDirect) {
        pairedWithWake(direct, 2 * min)
        direct.fetch()
        idleFor(11 * min)
        assertEquals(SensorState.NOT_FOUND, direct.state.value)
    }

    @Test fun fetch_afterAMiss_scansContinuously() {
        val direct = direct()
        missed(direct)
        val from = radio.scanStarts.size
        val c = uptime()
        direct.fetch()
        idleFor(11 * min - 1)
        assertTrue(radio.scanning)
        assertEquals(listOf(c), radio.scanStarts.drop(from))
        idleFor(1)
        assertEquals(11 * min, scanned(from))
    }

    @Test fun fetch_afterAHit_windowsAgain() {
        val direct = direct()
        missed(direct)
        nearby()
        val arrival = arrivalOfFetchNow()
        direct.fetch()
        idleFor(30 * sec)
        val r = arrival - age * sec
        assertFalse(wakeLock.isHeld)
        assertEquals(187, heldAt(r)?.mgdl)
        assertEquals(r, stored()!!.lastReadingAtMs)
        assertEquals(SensorState.PAIRED, direct.state.value)

        // A minute after the reading: the next window opens 4 min 45 s after the reading.
        idleFor(r + min - now())
        radio.sensors.clear()
        val from = radio.scanStarts.size
        val c = uptime()
        direct.fetch()
        idleFor(3 * min + 45 * sec - 1)
        assertEquals(from, radio.scanStarts.size)
        idleFor(1)
        assertEquals(listOf(c + 3 * min + 45 * sec), radio.scanStarts.drop(from))
    }

    // The phone sleeps while a fetch waits

    @Test fun `the lock is held only while a window is open`() {
        val direct = direct()
        pairedWithWake(direct, 2 * min)
        direct.fetch()
        idle()
        assertFalse(wakeLock.isHeld)
        idleFor(2 * min + 45 * sec - 1)
        assertFalse(wakeLock.isHeld)
        idleFor(1)
        assertTrue(radio.scanning)
        assertTrue(wakeLock.isHeld)
        idleFor(min - 1)
        assertTrue(wakeLock.isHeld)
        idleFor(1)
        assertFalse(wakeLock.isHeld)
        idleFor(4 * min)
        assertTrue(radio.scanning)
        assertTrue(wakeLock.isHeld)
        idleFor(min)
        assertFalse(wakeLock.isHeld)
        assertEquals(SensorState.PAIRED, direct.state.value)
    }

    @Test fun `the lock is held from the window until the link has ended`() {
        val direct = direct()
        pairedWithWake(direct, 2 * min)
        direct.fetch()
        idleFor(2 * min + 50 * sec)
        radio.advertise(nearby())
        assertEquals(listOf(a), radio.openLinks)
        assertTrue(wakeLock.isHeld)
        idleFor(min)
        assertTrue(radio.openLinks.isEmpty())
        assertEquals(187, feed.latest()?.mgdl)
        assertFalse(wakeLock.isHeld)
    }

    /** The phone sleeps until its alarm, which then fires: the looper's clock stands still meanwhile. */
    private fun sleepToAlarm() {
        assertFalse("asleep with the lock held", wakeLock.isHeld)
        ShadowSystemClock.simulateDeepSleep(Duration.ofMillis(alarm.at!! - SystemClock.elapsedRealtime()))
        alarm.fire()
        assertTrue("awake without the lock", wakeLock.isHeld)
        idle()
    }

    @Test fun `asleep through each wait, the scans and the end come at the same times`() {
        alarm.byHand = true
        val direct = direct()
        val c = pairedWithWake(direct, 2 * min)
        val from = radio.scanStarts.size
        direct.fetch()
        idle()
        sleepToAlarm()
        idleFor(min)
        sleepToAlarm()
        idleFor(min)
        assertEquals(c + 11 * min, alarm.at)
        sleepToAlarm()
        assertEquals(listOf(c + 2 * min + 45 * sec, c + 7 * min + 45 * sec), radio.scanStarts.drop(from))
        assertEquals(listOf(c + 3 * min + 45 * sec, c + 8 * min + 45 * sec), radio.scanStops.drop(from))
        assertEquals(SensorState.NOT_FOUND, direct.state.value)
        assertFalse(wakeLock.isHeld)
        assertNull(alarm.at)
    }

    @Test fun `a deadline that falls in a window ends the search on time after a sleep`() {
        alarm.byHand = true
        val direct = direct()
        val c = pairedWithWake(direct, 4 * min) // windows from c + 45 s, 5 min 45 s and 10 min 45 s
        direct.fetch()
        idle()
        repeat(3) {
            sleepToAlarm()
            if (it < 2) idleFor(min)
        }
        idleFor(15 * sec)
        assertEquals(c + 11 * min, radio.scanStops.last())
        assertEquals(SensorState.NOT_FOUND, direct.state.value)
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `an alarm that comes late, inside the window, scans for the rest of it`() {
        alarm.byHand = true
        val direct = direct()
        val c = pairedWithWake(direct, 2 * min)
        val from = radio.scanStarts.size
        direct.fetch()
        idle()
        ShadowSystemClock.simulateDeepSleep(Duration.ofMillis(3 * min))
        alarm.fire()
        idleFor(45 * sec)
        assertEquals(listOf(c + 3 * min), radio.scanStarts.drop(from))
        assertEquals(listOf(c + 3 * min + 45 * sec), radio.scanStops.drop(from))
    }

    @Test fun `with no alarm allowed the lock is held through the wait and the scans are the same`() {
        alarm.allowed = false
        val direct = direct()
        val c = pairedWithWake(direct, 2 * min)
        val from = radio.scanStarts.size
        direct.fetch()
        idleFor(2 * min + 45 * sec - 1)
        assertTrue(wakeLock.isHeld)
        idleFor(min + 1)
        assertTrue(wakeLock.isHeld)
        idleFor(11 * min - (3 * min + 45 * sec))
        assertEquals(listOf(c + 2 * min + 45 * sec, c + 7 * min + 45 * sec), radio.scanStarts.drop(from))
        assertEquals(SensorState.NOT_FOUND, direct.state.value)
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `a wait under 10 s keeps the lock and sets no alarm`() {
        val direct = direct()
        val c = pairedWithWake(direct, 4 * min + 36 * sec)
        val from = radio.scanStarts.size
        direct.fetch()
        idle()
        assertTrue(wakeLock.isHeld)
        assertNull(alarm.at)
        idleFor(9 * sec)
        assertEquals(listOf(c + 9 * sec), radio.scanStarts.drop(from))
    }

    @Test fun `a deadline under 10 s away keeps the lock and sets no alarm`() {
        val direct = direct()
        // Windows close at c + 58 s, 5 min 58 s and 10 min 58 s; the search ends at 11 min.
        val c = pairedWithWake(direct, 4 * min + 47 * sec)
        direct.fetch()
        idleFor(10 * min + 58 * sec)
        assertFalse(radio.scanning)
        assertNull(alarm.at)
        assertTrue(wakeLock.isHeld)
        idleFor(2 * sec)
        assertEquals(c + 11 * min, uptime())
        assertEquals(SensorState.NOT_FOUND, direct.state.value)
        assertFalse(wakeLock.isHeld)
    }

    /** [stop] during the wait cancels the alarm and leaves no lock. */
    private fun assertWaitEnds(stop: (SensorDirect) -> Unit) {
        val direct = direct()
        pairedWithWake(direct, 2 * min)
        direct.fetch()
        idle()
        assertNotNull(alarm.at)
        stop(direct)
        idle()
        assertNull(alarm.at)
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `Bluetooth off during the wait cancels the alarm`() = assertWaitEnds { radio.setAdapter(false) }

    @Test fun `Forget sensor during the wait cancels the alarm`() = assertWaitEnds { it.forgetSensor() }

    @Test fun `a pairing during the wait cancels the alarm and holds its own lock`() {
        val direct = direct()
        pairedWithWake(direct, 2 * min)
        direct.fetch()
        idle()
        direct.pair(otherCode)
        idle()
        assertNull(alarm.at)
        assertTrue(wakeLock.isHeld)
    }

    @Test fun `an alarm already on its way when the fetch ends leaves no lock, and leaves a pairing's`() {
        alarm.byHand = true
        val direct = direct()
        pairedWithWake(direct, 2 * min)
        direct.fetch()
        idle()
        val onItsWay = alarm.due!!
        direct.forgetSensor()
        idle()
        onItsWay()
        assertTrue(wakeLock.isHeld)
        idle()
        assertFalse(wakeLock.isHeld)

        pairedWithWake(direct, 2 * min)
        direct.fetch()
        idle()
        direct.pair(otherCode)
        alarm.fire()
        idle()
        assertEquals(PairingStage.LOOKING, direct.pairing.value?.stage)
        assertTrue(wakeLock.isHeld)
    }

    @Test fun `after an alarm that never came, the next fetch past the deadline starts a new search`() {
        alarm.byHand = true
        val direct = direct()
        pairedWithWake(direct, 2 * min)
        direct.fetch()
        idle()
        ShadowSystemClock.simulateDeepSleep(Duration.ofMillis(13 * min))
        val from = radio.scanStarts.size
        val c = uptime()
        direct.fetch()
        idle()
        assertEquals(listOf(c), radio.scanStarts.drop(from))
        assertTrue(wakeLock.isHeld)
        assertEquals(SensorState.PAIRED, direct.state.value)
    }

    @Test fun `the app's own alarm wakes the phone at the window, and is not set when Android could hold it back`() {
        val manager = shadowOf(context.getSystemService(AlarmManager::class.java))
        val power = shadowOf(context.getSystemService(PowerManager::class.java))
        val real = ExactSensorAlarm(context)
        val at = SystemClock.elapsedRealtime() + min
        var fired = 0

        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        power.setIgnoringBatteryOptimizations(context.packageName, false)
        assertFalse(real.set(at) { fired++ })
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        power.setIgnoringBatteryOptimizations(context.packageName, true)
        assertFalse(real.set(at) { fired++ })
        assertNull(manager.peekNextScheduledAlarm())

        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        assertTrue(real.set(at) { fired++ })
        val alarm = manager.peekNextScheduledAlarm()!!
        assertEquals(at, alarm.triggerAtMs)
        assertEquals(AlarmManager.ELAPSED_REALTIME_WAKEUP, alarm.type)
        alarm.operation!!.send()
        idle()
        assertEquals(1, fired)

        assertTrue(real.set(at) { fired++ })
        val late = manager.peekNextScheduledAlarm()!!.operation!!
        real.cancel()
        assertNull(manager.peekNextScheduledAlarm())
        late.send()
        idle()
        assertEquals(1, fired)
    }

    // One scan and one link

    @Test fun `a fetch while a pairing runs does nothing`() {
        val direct = pairedNoWake()
        direct.pair(otherCode)
        idleFor(5 * sec)
        assertEquals(PairingStage.LOOKING, direct.pairing.value?.stage)
        val starts = radio.scanStarts.size
        val checks = radio.bondChecks.size
        direct.fetch()
        idleFor(min)
        assertEquals(starts, radio.scanStarts.size)
        assertEquals(checks, radio.bondChecks.size)
        assertEquals(PairingStage.LOOKING, direct.pairing.value?.stage)
    }

    @Test fun `a fetch in a pairing's reading window makes no radio call`() {
        val direct = direct()
        radio.sensors += Sensor(a, "DXCMAA", FakeG7(code), servesReading = false)
        direct.pair(code)
        idleFor(FakeSensorRadio.ADVERTISES_AFTER_MS + FakeSensorRadio.READY_AFTER_MS + FakeSensorRadio.APPROVED_AFTER_MS)
        assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
        assertEquals(listOf(a), radio.openLinks)
        val calls = radio.calls
        direct.fetch()
        idle()
        assertEquals(calls, radio.calls)
    }

    @Test fun `two fetch calls make one scan`() {
        val direct = pairedNoWake()
        val from = radio.scanStarts.size
        val checks = radio.bondChecks.size
        direct.fetch()
        direct.fetch()
        idleFor(min)
        direct.fetch()
        idleFor(min)
        // A fetch's first radio call is its bond check: one, so the later calls joined the first.
        assertEquals(1, radio.bondChecks.size - checks)
        assertEquals(1, radio.scanStarts.size - from)
    }

    // Backfill. R is the fetch's reading's time; readings every 5 min unless a gap is named.

    /** A fetch about to be called now: its reading's time, its session start, and the sensor's seconds for a phone time. */
    private inner class Expected(secondsSinceStart: Long = sinceStart) {
        val arrival = arrivalOfFetchNow()
        val r = arrival - age * sec
        val sessionStart = arrival - secondsSinceStart * sec
        fun toSensor(t: Long) = (t - sessionStart) / sec
    }

    /** Fetches now with [sensor] nearby and waits for the end; returns the backfill asked for. */
    private fun fetchAndBackfill(direct: SensorDirect, sensor: Sensor): Pair<Long, Long>? {
        direct.fetch()
        idleFor(min)
        assertFalse(wakeLock.isHeld)
        assertTrue(radio.openLinks.isEmpty())
        return sensor.g7.backfillRequested
    }

    @Test fun `a store that cannot be read keeps the reading, asks for no backfill, and logs the failure by kind`() {
        val lines = ArrayList<String>()
        Timber.plant(object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                lines += "$tag $message ${t?.message ?: ""}"
            }
        })
        pair(direct())
        val direct = direct(readingsSince = { throw SQLiteException("made-up failure") })
        val sensor = nearby()
        val r = arrivalOfFetchNow() - age * sec
        assertNull(fetchAndBackfill(direct, sensor))
        assertFalse(radio.turnedOn.contains(a to G7Characteristic.Backfill))
        assertEquals(187, heldAt(r)?.mgdl)
        assertEquals(0x09.toByte(), sensor.g7.written.last().second[0])
        assertEquals(SensorState.PAIRED, direct.state.value)
        assertEquals(r, stored()!!.lastReadingAtMs)
        assertTrue(lines.toString(), lines.any { "SQLiteException" in it })
        assertTrue(lines.none { "made-up failure" in it || Regex("\\b187\\b").containsMatchIn(it) })
    }

    @Test fun backfill_noGap_finishesWithoutARequest() {
        val direct = pairedNoWake()
        val sensor = nearby()
        val e = Expected()
        pumpAt(everyFiveMinBack(e.r - 5 * min, e.r))
        assertNull(fetchAndBackfill(direct, sensor))
        assertFalse(radio.turnedOn.contains(a to G7Characteristic.Backfill))
    }

    @Test fun backfill_oneGap_asksFromTheReadingBeforeItMinus5Min() {
        val direct = pairedNoWake()
        val sensor = nearby()
        val e = Expected()
        pumpAt(everyFiveMinBack(e.r - 45 * min, e.r))
        assertEquals(e.toSensor(e.r - 50 * min) to e.toSensor(e.r), fetchAndBackfill(direct, sensor))
        assertEquals(sinceStart - age - 50 * 60 to sinceStart - age, sensor.g7.backfillRequested)
    }

    @Test fun backfill_leadingGap_asksFromTheLowerBound() {
        val direct = pairedNoWake()
        val sensor = nearby()
        val e = Expected()
        pumpAt((1..24).map { e.r - it * 5 * min })
        val lower = e.arrival - 24 * hour
        assertEquals(e.toSensor(lower - 5 * min) to e.toSensor(e.r), fetchAndBackfill(direct, sensor))
        assertEquals(sinceStart - 86_400 - 300 to sinceStart - age, sensor.g7.backfillRequested)
    }

    @Test fun backfill_emptyStore_asksFrom24hAgo() {
        val direct = pairedNoWake()
        val sensor = nearby()
        val e = Expected()
        assertEquals(e.toSensor(e.arrival - 24 * hour - 5 * min) to e.toSensor(e.r), fetchAndBackfill(direct, sensor))
    }

    @Test fun backfill_emptyStore_youngSession_asksFromSessionStartPlus5Min() {
        val direct = pairedNoWake()
        val sensor = nearby(served(secondsSinceStart = 2 * 3600))
        val e = Expected(secondsSinceStart = 2 * 3600)
        assertEquals(300L to e.toSensor(e.r), fetchAndBackfill(direct, sensor))
        assertEquals(300L to 7_200L - age, sensor.g7.backfillRequested)
    }

    @Test fun backfill_youngSession_nothingToAsk() {
        val direct = pairedNoWake()
        val sensor = nearby(served(secondsSinceStart = 4 * 60))
        assertNull(fetchAndBackfill(direct, sensor))
        assertEquals(187, feed.latest()?.mgdl)
    }

    @Test fun backfill_twoGaps_asksFromTheEarlier() {
        val direct = pairedNoWake()
        val sensor = nearby()
        val e = Expected()
        // Gaps after R−300 (to R−250) and after R−60 (to R−5).
        val minutesBack = (1..287).map { it * 5 }.filter { it !in 10..55 && it !in 255..295 }
        pumpAt(minutesBack.map { e.r - it * min })
        assertEquals(e.toSensor(e.r - 305 * min) to e.toSensor(e.r), fetchAndBackfill(direct, sensor))
    }

    /** Readings every 5 min back from R−5, but one step of [step] after R−50. */
    private fun oneLongStep(e: Expected, step: Long): Long {
        val newer = (1..10).map { e.r - it * 5 * min }
        val opens = e.r - 50 * min - step
        pumpAt(newer + everyFiveMinBack(opens, e.r))
        return opens
    }

    @Test fun backfill_gapOf7Min_isNoGap() {
        val direct = pairedNoWake()
        val sensor = nearby()
        oneLongStep(Expected(), 7 * min)
        assertNull(fetchAndBackfill(direct, sensor))
    }

    @Test fun backfill_gapOf7MinAnd1s_isAGap() {
        val direct = pairedNoWake()
        val sensor = nearby()
        val e = Expected()
        val opens = oneLongStep(e, 7 * min + 1 * sec)
        assertEquals(e.toSensor(opens - 5 * min) to e.toSensor(e.r), fetchAndBackfill(direct, sensor))
        assertEquals(sinceStart - age - (62 * 60 + 1) to sinceStart - age, sensor.g7.backfillRequested)
    }

    @Test fun backfill_pumpReadingsCloseTheGap() {
        val direct = pairedNoWake()
        val sensor = nearby()
        val e = Expected()
        Glucose.fromSensor(context, everyFiveMinBack(e.r - 45 * min, e.r).map { GlucoseReading(it, 120, Trend.FLAT) })
        pumpAt((1..8).map { e.r - it * 5 * min })
        assertNull(fetchAndBackfill(direct, sensor))
    }

    @Test fun backfill_keptReading_considersBackfill() {
        val direct = pairedNoWake()
        val sensor = nearby()
        val e = Expected()
        pumpAt(everyFiveMinBack(e.r - 45 * min, e.r))
        assertEquals(e.toSensor(e.r - 50 * min) to e.toSensor(e.r), fetchAndBackfill(direct, sensor))
        assertEquals(187, heldAt(e.r)?.mgdl)
    }

    @Test fun backfill_endedReading_considersBackfill() {
        val direct = pairedNoWake()
        val sensor = nearby(served(state = G7SensorState.Ended))
        val e = Expected()
        pumpAt(everyFiveMinBack(e.r - 45 * min, e.r))
        assertEquals(e.toSensor(e.r - 50 * min) to e.toSensor(e.r), fetchAndBackfill(direct, sensor))
        assertNull(heldAt(e.r))
        assertEquals(SensorState.ENDED, direct.state.value)
    }

    @Test fun backfill_warmingUpReading_asksNothing() {
        val direct = pairedNoWake()
        val sensor = nearby(served(state = G7SensorState.WarmingUp))
        val e = Expected()
        pumpAt(everyFiveMinBack(e.r - 45 * min, e.r))
        assertNull(fetchAndBackfill(direct, sensor))
        assertFalse(radio.turnedOn.contains(a to G7Characteristic.Backfill))
    }

    @Test fun backfill_turnsOnBackfillBeforeTheRequest() {
        val direct = pairedNoWake()
        val sensor = nearby()
        // The fake fails the fetch's handling if the request is written before Backfill is on.
        assertNotNull(fetchAndBackfill(direct, sensor))
        assertEquals(listOf(a to G7Characteristic.Control, a to G7Characteristic.Backfill), radio.turnedOn.takeLast(2))
    }

    @Test fun backfill_records_timedFromSessionStart_andFiltered() {
        val direct = pairedNoWake()
        val records = listOf(
            Served(sinceStart - 1_200, mgdl = 150, rate = 0, state = G7SensorState.Ok),
            Served(sinceStart - 900, mgdl = 0, rate = 0, state = G7SensorState.Ok),
            Served(sinceStart - 600, mgdl = 155, rate = 0, state = G7SensorState.ExcessNoise),
            Served(sinceStart - 86_460, mgdl = 160, rate = 0, state = G7SensorState.Ok),
            Served(sinceStart - 300, mgdl = 39, rate = 25, state = G7SensorState.NeedsCalibration),
        )
        val sensor = nearby(backfill = records)
        val e = Expected()
        assertNotNull(fetchAndBackfill(direct, sensor))
        val held = feed.since(0)
        // The records come with the session's finish, once the stream has been quiet 500 ms.
        val finished = e.arrival + 500L
        assertEquals(
            listOf(
                GlucoseReading(e.sessionStart + (sinceStart - 1_200) * sec, 150, Trend.FLAT, Bound.NONE, finished),
                GlucoseReading(e.sessionStart + (sinceStart - 300) * sec, null, Trend.SINGLE_UP, Bound.BELOW, finished),
                GlucoseReading(e.r, 187, Trend.FORTY_FIVE_DOWN, Bound.NONE, e.arrival),
            ),
            held,
        )
        assertEquals(e.arrival - 1_200 * sec, held[0].timeMs)
        // The sensor's last reading time is the current reading's, never a backfill record's.
        assertEquals(e.r, direct.lastReadingAtMs.value)
        assertSensorCopy(held[0].timeMs)
    }

    @Test fun backfill_quiet500ms_endsWhen59ComesFirst() {
        val direct = pairedNoWake()
        val records = listOf(Served(sinceStart - 600, mgdl = 150, rate = 0, state = G7SensorState.Ok), Served(sinceStart - 300, mgdl = 151, rate = 0, state = G7SensorState.Ok))
        val sensor = nearby(backfill = records, backfillAnswerAt = 0)
        val e = Expected()
        direct.fetch()
        idleFor(e.arrival - now())
        assertNotNull(sensor.g7.backfillRequested)
        assertEquals(listOf(a), radio.openLinks)
        idleFor(500L - 1)
        assertEquals(listOf(a), radio.openLinks)
        assertEquals(1, feed.since(0).size)
        idleFor(1)
        assertTrue(radio.openLinks.isEmpty())
        assertEquals(listOf(150, 151, 187), feed.since(0).map { it.mgdl })
        assertFalse(wakeLock.isHeld)
    }

    @Test fun backfill_nothingIn15s_ends() {
        val direct = pairedNoWake()
        val sensor = nearby()
        val e = Expected()
        direct.fetch()
        idleFor(e.arrival - now())
        assertNotNull(sensor.g7.backfillRequested)
        idleFor(15 * sec - 1)
        assertEquals(listOf(a), radio.openLinks)
        idleFor(1)
        assertTrue(radio.openLinks.isEmpty())
        assertEquals(0x09.toByte(), sensor.g7.written.last().second[0])
        assertEquals(listOf(187), feed.since(0).map { it.mgdl })
        assertFalse(wakeLock.isHeld)
    }

    @Test fun backfill_streamThatKeepsComing_endsAt15s() {
        val direct = pairedNoWake()
        val sensor = nearby()
        radio.backfillEveryMs = 400
        val e = Expected()
        direct.fetch()
        idleFor(e.arrival - now())
        assertNotNull(sensor.g7.backfillRequested)
        idleFor(15 * sec - 1)
        assertEquals(listOf(a), radio.openLinks)
        idleFor(1)
        assertTrue(radio.openLinks.isEmpty())
        assertFalse(wakeLock.isHeld)
    }

    // The pairing's reading

    @Test fun `a successful pairing stores its reading as the sensor's, sets lastReadingAtMs, and asks for no backfill`() {
        val direct = direct()
        val sensor = pair(direct, reading = served(mgdl = 176))
        val r = BASE + radio.readingDeliveredAt!! - age * sec
        assertEquals(176, heldAt(r)?.mgdl)
        assertEquals(Trend.FORTY_FIVE_DOWN, heldAt(r)?.trend)
        assertEquals(r, stored()!!.lastReadingAtMs)
        assertEquals(r, direct.lastReadingAtMs.value)
        assertNull(stored()!!.condition)
        assertNull(sensor.g7.backfillRequested)
        assertFalse(radio.turnedOn.contains(a to G7Characteristic.Backfill))
        assertSensorCopy(r)
    }

    @Test fun `a pairing whose reading says warming up stores nothing and reads WARMING_UP`() {
        val direct = direct()
        pair(direct, reading = served(state = G7SensorState.WarmingUp))
        assertTrue(feed.since(0).isEmpty())
        assertEquals(SensorState.WARMING_UP, direct.state.value)
    }

    // Logs

    @Test fun `no log line from a fetch names the code, the address, the shared key or a glucose value`() {
        val lines = ArrayList<String>()
        Timber.plant(object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                lines += "$tag $message ${t?.message ?: ""}"
            }
        })
        Glucose.useTimberForG7Log()
        val direct = pairedNoWake()
        lines.clear()
        val records = listOf(Served(sinceStart - 600, mgdl = 163, rate = 0, state = G7SensorState.Ok))
        nearby(backfill = records)
        direct.fetch()
        idleFor(min)
        assertEquals(listOf(163, 187), feed.since(0).map { it.mgdl })
        assertTrue(lines.isNotEmpty())

        val sharedKey = stored()!!.sharedKey!!
        val secrets = listOf(code, a, hex(sharedKey), Base64.getEncoder().encodeToString(sharedKey))
        for (line in lines) {
            for (secret in secrets) assertFalse("a log line names a secret: $line", line.contains(secret, ignoreCase = true))
            for (value in listOf("163", "187")) assertFalse("a log line names a glucose value: $line", Regex("\\b$value\\b").containsMatchIn(line))
        }
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private companion object {
        const val BASE = 1_800_000_000_000L
        const val DB = "read-sensor-test.db"
    }
}
