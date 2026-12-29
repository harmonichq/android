package com.harmonichq.glucose.sensor

import android.content.Context
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.harmonichq.g7.FakeG7
import com.harmonichq.g7.G7Characteristic
import com.harmonichq.g7.G7Keys
import com.harmonichq.g7.keks.util.Log
import com.harmonichq.glucose.Glucose
import com.harmonichq.glucose.sensor.FakeSensorRadio.Bond
import com.harmonichq.glucose.sensor.FakeSensorRadio.Sensor
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import timber.log.Timber
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.time.Duration
import java.util.Base64
import java.util.zip.GZIPInputStream
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

// Every address, name, code and key here is made up, and every sensor is a FakeG7 on a fake radio.
@RunWith(RobolectricTestRunner::class)
class PairSensorTest {
    @get:Rule val dir = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val looper = shadowOf(Looper.getMainLooper())
    private val keys = G7Keys.fromClassPath(FakeG7.MADE_UP_KEYS)!!
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val file get() = File(dir.root, SensorStore.FILE_NAME)
    private val wakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "harmonic:g7-test")
    private val radio = FakeSensorRadio()
    private val min = 60_000L

    /** The phone's clock: a made-up date, moving with the looper's. */
    private fun now() = 1_800_000_000_000L + SystemClock.uptimeMillis()

    private val code = "8395"
    private val otherCode = "6172"
    private val a = "F0:0D:00:00:00:0A"
    private val b = "F0:0D:00:00:00:0B"

    private fun direct(keys: G7Keys? = this.keys) = SensorDirect(keys, store(), radio, wakeLock, FakeSensorAlarm(), {}, { emptyList() }, ::now)
    private fun store() = SensorStore(file) { key }
    private fun stored() = store().load()

    private fun idle() = looper.idle()
    private fun idleFor(ms: Long) = looper.idleFor(Duration.ofMillis(ms))

    private fun g7(sensorCode: String = code, authenticated: Int = 1, bonded: Int = 0, refuseCertificate: Int? = null) =
        FakeG7(sensorCode, authenticated = authenticated, bonded = bonded, refuseCertificate = refuseCertificate)

    private val scope = CoroutineScope(Dispatchers.Unconfined)

    /** Collects every stage and end the pairing passes through, in order: unconfined, each change is seen as it is set. */
    private fun SensorDirect.record(): List<Pairing?> {
        val seen = ArrayList<Pairing?>()
        scope.launch { pairing.collect { seen += it } }
        return seen
    }

    /** [SensorDirect.lastReadingAtMs] as each PAIRED result is published. */
    private fun SensorDirect.lastReadingAtPaired(): List<Long?> {
        val seen = ArrayList<Long?>()
        scope.launch { pairing.collect { if (it?.result == PairResult.PAIRED) seen += lastReadingAtMs.value } }
        return seen
    }

    /** The stored record is [expected], field by field. */
    private fun assertStored(expected: PairedSensor) {
        val now = stored()!!
        assertEquals(expected.address, now.address)
        assertEquals(expected.code, now.code)
        assertArrayEquals(expected.sharedKey, now.sharedKey)
        assertEquals(expected.lastReadingAtMs, now.lastReadingAtMs)
    }

    /** Pairs sensor [address] with [sensorCode] and waits for the end. */
    private fun pairOne(direct: SensorDirect, address: String = a, sensorCode: String = code): Sensor {
        val sensor = Sensor(address, "DXCMAA", g7(sensorCode))
        radio.sensors.clear()
        radio.sensors += sensor
        direct.pair(sensorCode)
        idleFor(30_000)
        assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
        return sensor
    }

    @After fun tearDown() {
        scope.cancel()
        Log.sink = null
        Timber.uprootAll()
        Glucose.useForTesting(null, null)
    }

    @Test fun `a build with no keys reads NO_KEYS and pair makes no radio call`() {
        val direct = direct(keys = null)
        assertEquals(SensorState.NO_KEYS, direct.state.value)
        radio.sensors += Sensor(a, "DXCMAA", g7())
        direct.pair(code)
        idleFor(20 * min)
        assertEquals(0, radio.calls)
        assertNull(direct.pairing.value)
    }

    @Test fun `forgetSensor in a build with no keys clears the store and makes no radio call`() {
        store().save(PairedSensor(a, code, ByteArray(16) { it.toByte() }, null))
        val direct = direct(keys = null)
        direct.forgetSensor()
        idle()
        assertNull(stored())
        assertEquals(0, radio.calls)
        assertEquals(SensorState.NO_KEYS, direct.state.value)
    }

    @Test fun `keys and nothing stored read OFF`() {
        assertEquals(SensorState.OFF, direct().state.value)
    }

    @Test fun `pairing one sensor goes looking, checking code, waiting for approval, then paired`() {
        val direct = direct()
        val sensor = Sensor(a, "DXCMAA", g7())
        radio.sensors += sensor
        val seen = direct.record()
        val atPaired = direct.lastReadingAtPaired()
        var openAtReading: List<String>? = null
        var heldAtReading: Boolean? = null
        radio.afterReading = { openAtReading = radio.openLinks; heldAtReading = wakeLock.isHeld }
        val startedAt = now()
        direct.pair(code)
        idleFor(30_000)

        assertEquals(
            listOf(null, PairingStage.LOOKING, PairingStage.CHECKING_CODE, PairingStage.WAITING_FOR_APPROVAL, null),
            seen.map { it?.stage },
        )
        assertTrue(seen.drop(1).all { it!!.startedAtMs == startedAt })
        assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
        assertEquals(SensorState.PAIRED, direct.state.value)

        val stored = stored()!!
        assertEquals(a, stored.address)
        assertEquals(code, stored.code)
        assertArrayEquals(sensor.g7.sharedKey, stored.sharedKey)

        // The fake throws on a Control write before Control is on; it was turned on once, for this link.
        assertEquals(listOf(a to G7Characteristic.Control), radio.turnedOn)

        // The link stayed open for the reading and closed as it arrived, not 10 s later; the reading's time is its arrival less its age.
        assertEquals(emptyList<String>(), openAtReading)
        assertEquals(false, heldAtReading)
        val arrived = radio.readingDeliveredAt!!
        assertEquals(1_800_000_000_000L + arrived - 4_000L, stored.lastReadingAtMs)
        assertEquals(listOf<Long?>(null), atPaired)
        assertEquals(stored.lastReadingAtMs, direct.lastReadingAtMs.value)
        assertEquals(listOf(a), radio.disconnects)
        assertTrue(radio.openLinks.isEmpty())

        assertFalse(radio.scanning)
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `a sensor that signs on and sends no reading is paired, and the link closes 10 s after sign-on`() {
        val direct = direct()
        radio.sensors += Sensor(a, "DXCMAA", g7(), servesReading = false)
        direct.pair(code)
        idleFor(FakeSensorRadio.ADVERTISES_AFTER_MS + FakeSensorRadio.READY_AFTER_MS + FakeSensorRadio.APPROVED_AFTER_MS)
        assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
        assertEquals(listOf(a), radio.openLinks)
        assertTrue(wakeLock.isHeld)

        idleFor(SensorDirect.READING_WAIT_MS - 1)
        assertEquals(listOf(a), radio.openLinks)
        idleFor(1)
        assertTrue(radio.openLinks.isEmpty())
        // The window's wake lock is released; the one read of a window closed with no reading holds it now.
        assertEquals(listOf(a), radio.bondChecks)
        assertTrue(wakeLock.isHeld)
        assertNull(stored()!!.lastReadingAtMs)
        assertNull(direct.lastReadingAtMs.value)
    }

    // A sensor answering authenticated and bonded to a first sign-on holds a bond this app did not make
    // (on the first real runs, a bond the phone already held): its bond is removed and it is paired afresh at its next appearance.

    @Test fun `a sensor bonded by another app is not paired, its bond is removed, and at its next appearance it pairs`() {
        val direct = direct()
        val seen = direct.record()
        radio.bonds += a
        radio.sensors += Sensor(a, "DXCMAA", g7(bonded = 1))
        direct.pair(code)
        idleFor(3_000)

        assertNull(stored())
        assertNull(direct.pairing.value?.result)
        assertEquals(PairingStage.LOOKING, direct.pairing.value?.stage)
        assertEquals(listOf(a), radio.removedBonds)
        assertFalse(a in radio.bonds)
        assertTrue(radio.openLinks.isEmpty())
        assertTrue(radio.turnedOn.isEmpty())

        radio.sensors.clear()
        idleFor(4 * min)
        val fresh = Sensor(a, "DXCMAA", g7())
        radio.sensors += fresh
        radio.advertise(fresh)
        idleFor(30_000)

        assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
        assertArrayEquals(fresh.g7.sharedKey, stored()!!.sharedKey)
        assertNotNull(stored()!!.lastReadingAtMs)
        assertEquals(listOf(a), radio.bondRequests)
        assertEquals(listOf(a), radio.removedBonds)
        assertEquals(
            listOf(
                PairingStage.LOOKING, PairingStage.CHECKING_CODE, PairingStage.LOOKING,
                PairingStage.CHECKING_CODE, PairingStage.WAITING_FOR_APPROVAL,
            ),
            seen.mapNotNull { it?.stage },
        )
    }

    @Test fun `a sensor that answers bonded again after its bond was removed ends Couldn't pair, and no other bond is touched`() {
        val direct = direct()
        pairOne(direct, address = b)
        assertTrue(b in radio.bonds)
        radio.sensors.clear()
        radio.sensors += Sensor(a, "DXCMAA", g7(bonded = 1))
        direct.pair(code)
        idleFor(30_000)

        assertEquals(PairResult.COULD_NOT_PAIR, direct.pairing.value?.result)
        assertEquals(listOf(a), radio.removedBonds)
        assertEquals(2, radio.connects.count { it == a })
        assertEquals(b, stored()!!.address)
        assertTrue(b in radio.bonds)
    }

    @Test fun `a bond that cannot be removed ends Couldn't pair`() {
        val direct = direct()
        radio.removeBondFails = true
        radio.bonds += a
        radio.sensors += Sensor(a, "DXCMAA", g7(bonded = 1))
        direct.pair(code)
        idleFor(30_000)

        assertEquals(PairResult.COULD_NOT_PAIR, direct.pairing.value?.result)
        assertNull(stored())
        assertTrue(a in radio.bonds)
        assertEquals(1, radio.connects.size)
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `a bond this pairing asked for, made as the link dropped, is this app's at the sensor's next appearance`() {
        val direct = direct()
        radio.sensors += Sensor(a, "DXCMAA", g7(), bond = Bond.NEVER)
        direct.pair(code)
        idleFor(3_000)
        assertEquals(PairingStage.WAITING_FOR_APPROVAL, direct.pairing.value?.stage)
        // Android finishes the bond as the sensor drops the link, before the session hears of it.
        radio.bonds += a
        radio.drop(a)
        radio.sensors.clear()
        idleFor(min)

        val back = Sensor(a, "DXCMAA", g7(bonded = 1))
        radio.sensors += back
        radio.advertise(back)
        idleFor(30_000)

        assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
        assertEquals(a, stored()!!.address)
        assertNotNull(stored()!!.lastReadingAtMs)
        assertTrue(radio.removedBonds.isEmpty())
        assertTrue(a in radio.bonds)
        assertEquals(listOf(a), radio.bondRequests)
    }

    // After a pairing whose reading window closes with no reading, the sensor is read once. A fetch's
    // first radio call is its bond check, the only one SensorDirect makes: bondChecks counts fetches.

    /** Pairs a sensor that signs on and sends no reading; it then goes away. Returns at PAIRED, the window open. */
    private fun pairSilent(direct: SensorDirect): Sensor {
        val sensor = Sensor(a, "DXCMAA", g7(), servesReading = false)
        radio.sensors += sensor
        direct.pair(code)
        idleFor(FakeSensorRadio.ADVERTISES_AFTER_MS + FakeSensorRadio.READY_AFTER_MS + FakeSensorRadio.APPROVED_AFTER_MS)
        assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
        assertEquals(listOf(a), radio.openLinks)
        radio.sensors.clear()
        return sensor
    }

    @Test fun `a window closed with no reading starts one fetch, which reads the sensor at its next appearance`() {
        val lines = ArrayList<String>()
        Timber.plant(object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { lines += message }
        })
        val direct = direct()
        pairSilent(direct)
        idleFor(SensorDirect.READING_WAIT_MS)
        assertTrue(radio.openLinks.isEmpty())
        assertEquals(listOf(a), radio.bondChecks)
        assertTrue(radio.scanning)
        assertTrue(wakeLock.isHeld)

        idleFor(5 * min)
        val back = Sensor(a, "DXCMAA", FakeG7(code, bonded = 1, sharedKey = stored()!!.sharedKey))
        radio.sensors += back
        radio.advertise(back)
        idleFor(30_000)

        val arrived = radio.readingDeliveredAt!!
        assertEquals(1_800_000_000_000L + arrived - 4_000L, stored()!!.lastReadingAtMs)
        assertEquals(stored()!!.lastReadingAtMs, direct.lastReadingAtMs.value)
        assertEquals(listOf(a), radio.bondChecks)
        assertEquals(1, lines.count { it == "G7 pairing: no reading in the window, reading the sensor once" })
        assertTrue(lines.contains("G7 sign-on: with the saved key"))
        assertTrue(radio.openLinks.isEmpty())
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `the sensor dropping the link in the window with no reading starts one fetch`() {
        val lines = ArrayList<String>()
        Timber.plant(object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { lines += message }
        })
        val direct = direct()
        pairSilent(direct)
        radio.drop(a)
        idleFor(SensorDirect.READING_WAIT_MS + min)
        assertEquals(listOf(a), radio.bondChecks)
        assertEquals(1, lines.count { it == "G7 pairing: no reading in the window, reading the sensor once" })
        assertTrue(wakeLock.isHeld)
    }

    @Test fun `a window that delivers the reading starts no fetch`() {
        val direct = direct()
        pairOne(direct)
        assertNotNull(stored()!!.lastReadingAtMs)
        val starts = radio.scanStarts.size
        idleFor(15 * min)
        assertTrue(radio.bondChecks.isEmpty())
        assertEquals(starts, radio.scanStarts.size)
    }

    @Test fun `a pairing ended any other way starts no fetch`() {
        val declined = direct()
        radio.sensors += Sensor(a, "DXCMAA", g7(), bond = Bond.DECLINE)
        declined.pair(code)
        idleFor(30_000)
        assertEquals(PairResult.COULD_NOT_PAIR, declined.pairing.value?.result)
        radio.sensors.clear()
        idleFor(15 * min)
        assertTrue(radio.bondChecks.isEmpty())

        val stopped = direct()
        pairSilent(stopped)
        stopped.stopPairing()
        idleFor(15 * min)
        assertTrue(radio.bondChecks.isEmpty())
    }

    @Test fun `a new pairing started in the window prevents the read`() {
        val direct = direct()
        pairSilent(direct)
        direct.pair(otherCode)
        idleFor(15 * min)
        assertEquals(PairResult.NOT_FOUND, direct.pairing.value?.result)
        assertTrue(radio.bondChecks.isEmpty())
    }

    @Test fun `a sensor advertising no name is paired`() {
        val direct = direct()
        radio.sensors += Sensor(a, null, g7())
        direct.pair(code)
        idleFor(30_000)
        assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
        assertEquals(a, stored()!!.address)
    }

    @Test fun `a sensor that refuses the code is skipped and the right one nearby is paired`() {
        val direct = direct()
        val wrong = Sensor(a, "DXCMAA", g7(otherCode))
        val right = Sensor(b, "DXCMBB", g7())
        radio.sensors += listOf(wrong, right)
        direct.pair(code)
        idleFor(FakeSensorRadio.ADVERTISES_AFTER_MS + FakeSensorRadio.READY_AFTER_MS)
        // Refused: the link SensorDirect closed is reported back, and only one scan follows.
        assertEquals(listOf(a), radio.disconnects)
        assertEquals(1, radio.scanStarts.size)
        idleFor(SensorDirect.SCAN_GAP_MS)
        assertEquals(2, radio.scanStarts.size)
        idleFor(30_000)

        assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
        assertEquals(listOf(a, b), radio.connects)
        assertEquals(2, radio.scanStarts.size)
        assertEquals(b, stored()!!.address)
    }

    @Test fun `a sensor that never answers the challenge ends COULD_NOT_PAIR 15 s after ready`() {
        val direct = direct()
        radio.sensors += Sensor(a, "DXCMAA", g7(), answers = false)
        direct.pair(code)
        idleFor(FakeSensorRadio.ADVERTISES_AFTER_MS + FakeSensorRadio.READY_AFTER_MS)
        assertEquals(PairingStage.CHECKING_CODE, direct.pairing.value?.stage)
        idleFor(SensorDirect.SIGN_ON_WAIT_MS - 1)
        assertEquals(PairingStage.CHECKING_CODE, direct.pairing.value?.stage)
        idleFor(1)
        assertEquals(PairResult.COULD_NOT_PAIR, direct.pairing.value?.result)
        assertTrue(radio.openLinks.isEmpty())
        assertNull(stored())
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `only refusing sensors until 11 min end WRONG_CODE, with the scan stopped at the deadline`() {
        val direct = direct()
        pairOne(direct)
        val earlier = stored()!!
        radio.sensors.clear()
        radio.sensors += Sensor(b, "DXCMBB", g7(otherCode))
        val start = SystemClock.uptimeMillis()
        direct.pair(code)
        idleFor(SensorDirect.PAIR_SEARCH_MS - 1)
        assertEquals(PairingStage.LOOKING, direct.pairing.value?.stage)
        assertTrue(radio.scanning)
        idleFor(1)

        assertEquals(PairResult.WRONG_CODE, direct.pairing.value?.result)
        assertFalse(radio.scanning)
        assertEquals(start + SensorDirect.PAIR_SEARCH_MS, radio.scanStops.last())
        assertFalse(wakeLock.isHeld)
        val starts = radio.scanStarts.size
        idleFor(10 * min)
        assertEquals(starts, radio.scanStarts.size)
        assertStored(earlier)
    }

    @Test fun `a sensor still checking the code at the deadline ends then, its link closed`() {
        val direct = direct()
        direct.pair(code)
        idleFor(SensorDirect.PAIR_SEARCH_MS - 5_000)
        val late = Sensor(a, "DXCMAA", g7(), answers = false)
        radio.sensors += late
        radio.advertise(late)
        idleFor(1_000)
        assertEquals(PairingStage.CHECKING_CODE, direct.pairing.value?.stage)
        idleFor(4_000)
        assertNotNull(direct.pairing.value?.result)
        assertTrue(radio.openLinks.isEmpty())
        assertEquals(listOf(a), radio.disconnects)
    }

    @Test fun `nothing found in 11 min ends NOT_FOUND with the scan stopped`() {
        val direct = direct()
        direct.pair(code)
        idleFor(SensorDirect.PAIR_SEARCH_MS)
        assertEquals(PairResult.NOT_FOUND, direct.pairing.value?.result)
        assertFalse(radio.scanning)
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `a link that drops a second after connecting, again and again, starts no two scans under 10 s apart`() {
        val direct = direct()
        radio.sensors += Sensor(a, "DXCMAA", g7(), dropsAfterMs = 1_000)
        direct.pair(code)
        idleFor(3 * min)
        assertTrue(radio.scanStarts.size > 3)
        assertTrue(radio.scanStarts.zipWithNext().all { (x, y) -> y - x >= SensorDirect.SCAN_GAP_MS })
        assertEquals(PairingStage.LOOKING, direct.pairing.value?.stage)
    }

    @Test fun `a scan that fails to start is tried again 30 s later`() {
        val direct = direct()
        radio.scansToFail = 1
        direct.pair(code)
        idle()
        assertEquals(1, radio.scanStarts.size)
        idleFor(SensorDirect.SCAN_RETRY_MS - 1)
        assertEquals(1, radio.scanStarts.size)
        idleFor(1)
        assertEquals(2, radio.scanStarts.size)
        assertEquals(SensorDirect.SCAN_RETRY_MS, radio.scanStarts[1] - radio.scanStarts[0])
    }

    @Test fun `every scan start failing until the deadline ends COULD_NOT_PAIR, not NOT_FOUND`() {
        val direct = direct()
        radio.scansToFail = Int.MAX_VALUE
        direct.pair(code)
        idleFor(SensorDirect.PAIR_SEARCH_MS)
        assertEquals(PairResult.COULD_NOT_PAIR, direct.pairing.value?.result)
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `a declined bond ends COULD_NOT_PAIR`() {
        val direct = direct()
        radio.sensors += Sensor(a, "DXCMAA", g7(), bond = Bond.DECLINE)
        direct.pair(code)
        idleFor(30_000)
        assertEquals(PairResult.COULD_NOT_PAIR, direct.pairing.value?.result)
        assertNull(stored())
        assertTrue(radio.openLinks.isEmpty())
    }

    @Test fun `a bond not answered within 60 s ends COULD_NOT_PAIR`() {
        val direct = direct()
        radio.sensors += Sensor(a, "DXCMAA", g7(), bond = Bond.NEVER)
        direct.pair(code)
        idleFor(FakeSensorRadio.ADVERTISES_AFTER_MS + FakeSensorRadio.READY_AFTER_MS)
        assertEquals(PairingStage.WAITING_FOR_APPROVAL, direct.pairing.value?.stage)
        idleFor(SensorDirect.BOND_WAIT_MS - 1)
        assertEquals(PairingStage.WAITING_FOR_APPROVAL, direct.pairing.value?.stage)
        idleFor(1)
        assertEquals(PairResult.COULD_NOT_PAIR, direct.pairing.value?.result)
        assertNull(stored())
        assertTrue(radio.openLinks.isEmpty())
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `a refused certificate ends COULD_NOT_PAIR`() {
        val direct = direct()
        radio.sensors += Sensor(a, "DXCMAA", g7(refuseCertificate = 1))
        direct.pair(code)
        idleFor(30_000)
        assertEquals(PairResult.COULD_NOT_PAIR, direct.pairing.value?.result)
        assertNull(stored())
        assertTrue(radio.bondRequests.isEmpty())
    }

    @Test fun `re-pairing the stored sensor when it rejects the bond keeps its bond and its record`() {
        val direct = direct()
        pairOne(direct)
        val earlier = stored()!!
        radio.sensors.clear()
        radio.sensors += Sensor(a, "DXCMAA", g7(authenticated = 0, bonded = 0))
        direct.pair(code)
        idleFor(30_000)
        assertEquals(PairResult.COULD_NOT_PAIR, direct.pairing.value?.result)
        assertTrue(radio.removedBonds.isEmpty())
        assertStored(earlier)
    }

    @Test fun `a pairing that cannot be saved ends COULD_NOT_PAIR and the first sensor still loads`() {
        val direct = direct()
        val first = pairOne(direct)
        // The store's temporary file's name is taken by a folder, so the new record cannot be written.
        File(dir.root, SensorStore.FILE_NAME + ".tmp").mkdir()
        File(dir.root, SensorStore.FILE_NAME + ".tmp/x").writeText("x")
        radio.sensors.clear()
        radio.sensors += Sensor(b, "DXCMBB", g7(otherCode))
        direct.pair(otherCode)
        idleFor(30_000)
        assertEquals(PairResult.COULD_NOT_PAIR, direct.pairing.value?.result)
        val stored = stored()!!
        assertEquals(a, stored.address)
        assertEquals(code, stored.code)
        assertArrayEquals(first.g7.sharedKey, stored.sharedKey)
        assertTrue(radio.removedBonds.isEmpty())
    }

    @Test fun `the link dropping in the reading window releases the wake lock at once`() {
        val direct = direct()
        radio.sensors += Sensor(a, "DXCMAA", g7(), servesReading = false)
        direct.pair(code)
        idleFor(FakeSensorRadio.ADVERTISES_AFTER_MS + FakeSensorRadio.READY_AFTER_MS + FakeSensorRadio.APPROVED_AFTER_MS)
        assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
        assertTrue(wakeLock.isHeld)
        radio.drop(a)
        assertFalse(wakeLock.isHeld)
        idleFor(min)
        // The only radio work after it is the one read of a window closed with no reading.
        assertEquals(listOf(a), radio.bondChecks)
        assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
    }

    @Test fun `stopPairing in the reading window closes the link and the sensor stays paired`() {
        val direct = direct()
        radio.sensors += Sensor(a, "DXCMAA", g7(), servesReading = false)
        direct.pair(code)
        idleFor(FakeSensorRadio.ADVERTISES_AFTER_MS + FakeSensorRadio.READY_AFTER_MS + FakeSensorRadio.APPROVED_AFTER_MS)
        val paired = stored()!!
        direct.stopPairing()
        idle()
        assertTrue(radio.openLinks.isEmpty())
        assertFalse(wakeLock.isHeld)
        assertNull(direct.pairing.value)
        assertEquals(SensorState.PAIRED, direct.state.value)
        assertStored(paired)
    }

    @Test fun `Bluetooth off at pair ends BLUETOOTH_OFF, and turning it on starts looking again`() {
        val direct = direct()
        radio.enabled = false
        direct.pair(code)
        idle()
        val held = direct.pairing.value!!
        assertEquals(PairResult.BLUETOOTH_OFF, held.result)
        assertEquals(0, radio.calls)

        idleFor(min)
        radio.setAdapter(true)
        idle()
        val again = direct.pairing.value!!
        assertEquals(PairingStage.LOOKING, again.stage)
        assertEquals(held.startedAtMs + min, again.startedAtMs)
        assertEquals(1, radio.scanStarts.size)
    }

    @Test fun `Bluetooth turned off while looking ends BLUETOOTH_OFF with the scan stopped`() {
        val direct = direct()
        direct.pair(code)
        idleFor(5_000)
        assertTrue(radio.scanning)
        radio.setAdapter(false)
        idle()
        assertEquals(PairResult.BLUETOOTH_OFF, direct.pairing.value?.result)
        assertFalse(radio.scanning)
        assertFalse(wakeLock.isHeld)
    }

    @Test fun `no permission ends NO_PERMISSION, and only recheckPermission starts again once granted`() {
        val direct = direct()
        radio.allowed = false
        direct.pair(code)
        idle()
        val held = direct.pairing.value!!
        assertEquals(PairResult.NO_PERMISSION, held.result)

        direct.recheckPermission()
        idle()
        assertEquals(held, direct.pairing.value)

        radio.allowed = true
        idleFor(60 * min)
        assertEquals(0, radio.calls)
        assertEquals(held, direct.pairing.value)

        direct.recheckPermission()
        idle()
        val again = direct.pairing.value!!
        assertEquals(PairingStage.LOOKING, again.stage)
        assertEquals(held.startedAtMs + 60 * min, again.startedAtMs)
        assertEquals(1, radio.scanStarts.size)
    }

    @Test fun `stopPairing while looking stops the scan and keeps the earlier sensor`() {
        val direct = direct()
        pairOne(direct)
        val earlier = stored()!!
        radio.sensors.clear()
        direct.pair(otherCode)
        idleFor(5_000)
        direct.stopPairing()
        idle()
        assertNull(direct.pairing.value)
        assertFalse(radio.scanning)
        assertFalse(wakeLock.isHeld)
        assertStored(earlier)
        assertEquals(SensorState.PAIRED, direct.state.value)
    }

    @Test fun `stopPairing while waiting for approval closes the link and keeps the earlier sensor`() {
        val direct = direct()
        pairOne(direct)
        val earlier = stored()!!
        radio.sensors.clear()
        radio.sensors += Sensor(b, "DXCMBB", g7(otherCode), bond = Bond.NEVER)
        direct.pair(otherCode)
        idleFor(5_000)
        assertEquals(PairingStage.WAITING_FOR_APPROVAL, direct.pairing.value?.stage)
        direct.stopPairing()
        idle()
        assertNull(direct.pairing.value)
        assertFalse(radio.scanning)
        assertTrue(radio.openLinks.isEmpty())
        assertFalse(wakeLock.isHeld)
        assertStored(earlier)
        assertTrue(radio.removedBonds.isEmpty())
    }

    @Test fun `pairing a second sensor replaces the first and removes its bond`() {
        val direct = direct()
        pairOne(direct, a, code)
        val first = direct.lastReadingAtMs.value!!
        idleFor(60_000)
        val atPaired = direct.lastReadingAtPaired()
        pairOne(direct, b, otherCode)
        assertEquals(listOf<Long?>(null), atPaired.drop(1))
        assertNotEquals(first, direct.lastReadingAtMs.value)
        assertEquals(stored()!!.lastReadingAtMs, direct.lastReadingAtMs.value)
        assertEquals(b, stored()!!.address)
        assertEquals(otherCode, stored()!!.code)
        assertEquals(listOf(a), radio.removedBonds)
    }

    @Test fun `a failed second pairing keeps the first stored and its bond`() {
        val direct = direct()
        pairOne(direct)
        val earlier = stored()!!
        radio.sensors.clear()
        radio.sensors += Sensor(b, "DXCMBB", g7(otherCode), bond = Bond.DECLINE)
        direct.pair(otherCode)
        idleFor(30_000)
        assertEquals(PairResult.COULD_NOT_PAIR, direct.pairing.value?.result)
        assertStored(earlier)
        assertTrue(radio.removedBonds.isEmpty())
    }

    @Test fun `forgetSensor removes the bond, empties the store and reads OFF`() {
        val direct = direct()
        pairOne(direct)
        direct.forgetSensor()
        idle()
        assertEquals(listOf(a), radio.removedBonds)
        assertNull(stored())
        assertNull(direct.lastReadingAtMs.value)
        assertEquals(SensorState.OFF, direct.state.value)
    }

    @Test fun `forgetSensor with permission withheld makes no radio call, empties the store and reads OFF`() {
        val direct = direct()
        pairOne(direct)
        radio.allowed = false
        val calls = radio.calls
        direct.forgetSensor()
        idle()
        assertEquals(calls, radio.calls)
        assertNull(stored())
        assertEquals(SensorState.OFF, direct.state.value)
    }

    @Test fun `a new SensorDirect over the same store reads PAIRED and no pairing`() {
        pairOne(direct())
        val restarted = direct()
        assertEquals(stored()!!.lastReadingAtMs!!, restarted.lastReadingAtMs.value)
        assertEquals(SensorState.PAIRED, restarted.state.value)
        assertNull(restarted.pairing.value)
    }

    @Test fun `a paired sensor reads NO_PERMISSION when withdrawn and BLUETOOTH_OFF with the adapter off`() {
        val direct = direct()
        pairOne(direct)
        radio.allowed = false
        direct.recheckPermission()
        idle()
        assertEquals(SensorState.NO_PERMISSION, direct.state.value)
        radio.allowed = true
        radio.setAdapter(false)
        idle()
        assertEquals(SensorState.BLUETOOTH_OFF, direct.state.value)
    }

    @Test fun `no log line and no byte of the store names the code, an address, the shared key or a key value`() {
        val lines = ArrayList<String>()
        Timber.plant(object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                lines += "$tag $message ${t?.message ?: ""}"
            }
        })
        Glucose.useTimberForG7Log()
        val direct = direct()
        val wrong = Sensor(a, "DXCMAA", g7(otherCode))
        val right = Sensor(b, "DXCMBB", g7())
        radio.sensors += listOf(wrong, right)
        direct.pair(code)
        idleFor(min)
        assertEquals(PairResult.PAIRED, direct.pairing.value?.result)
        assertTrue(lines.any { it.startsWith("G7Session") })

        val sharedKey = right.g7.sharedKey!!
        val secrets = listOf(code, a, b, hex(sharedKey), Base64.getEncoder().encodeToString(sharedKey)) +
            madeUpKeyValues().flatMap { listOf(hex(it), Base64.getEncoder().encodeToString(it)) }
        for (line in lines) for (secret in secrets) assertFalse("a log line names a secret: $line", line.contains(secret, ignoreCase = true))

        val sealed = String(file.readBytes(), Charsets.ISO_8859_1)
        for (secret in listOf(code, a, b, String(sharedKey, Charsets.ISO_8859_1), Base64.getEncoder().encodeToString(sharedKey))) {
            assertFalse(sealed.contains(secret))
        }
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    // The made-up file's three values, read as FakeG7 reads them: xdp2:, Base64 of gzip, then counted entries.
    private fun madeUpKeyValues(): List<ByteArray> {
        val text = FakeG7::class.java.getResourceAsStream(FakeG7.MADE_UP_KEYS)!!.use { it.readBytes() }.toString(Charsets.UTF_8).trim()
        val raw = GZIPInputStream(ByteArrayInputStream(Base64.getDecoder().decode(text.removePrefix("xdp2:")))).use { it.readBytes() }
        val buffer = ByteBuffer.wrap(raw)
        val values = (0 until buffer.short).associate {
            String(ByteArray(buffer.short.toInt()).also { k -> buffer.get(k) }) to ByteArray(buffer.short.toInt()).also { v -> buffer.get(v) }
        }
        return listOf("b__keks_p1", "b__keks_p2", "b__keks_p3").map { values.getValue(it) }
    }
}
