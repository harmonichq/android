package com.harmonichq.android

import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.NewestReadings
import com.harmonichq.glucose.Trend
import com.harmonichq.glucose.sensor.Pairing
import com.harmonichq.glucose.sensor.PairingStage
import com.harmonichq.glucose.sensor.SensorState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import timber.log.Timber
import java.util.concurrent.Executors

/**
 * Glucose's link over fake sources: no sensor, phone or pump is reached, and every reading, code and
 * address is made up. The io dispatcher is one named thread, so the test can tell where work ran.
 */
class GlucoseSourcesLinkTest {
    private val ioThread = "glucose-io"
    private val executor = Executors.newSingleThreadExecutor { Thread(it, ioThread) }
    private val io = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private val state = MutableStateFlow(SensorState.OFF)
    private val pairing = MutableStateFlow<Pairing?>(null)
    private val lastReadingAt = MutableStateFlow<Long?>(null)
    private val changes = MutableStateFlow<GlucoseReading?>(null)
    private var stored = NewestReadings(null, null, null)
    private var installed = true
    private var newestReads = 0
    private var installedReads = 0
    private val calls = mutableListOf<String>()
    private var loadThread: String? = null
    private var loads = 0

    /** Holds the sensor's load until the test lets it go, so the link can be seen before it. */
    private val loadGate = java.util.concurrent.CountDownLatch(1)

    private fun handle() = SensorHandle(
        state = state,
        pairing = pairing,
        lastReadingAtMs = lastReadingAt,
        pair = { calls += "pair $it" },
        stopPairing = { calls += "stop" },
        forgetSensor = { calls += "forget" },
        recheck = { calls += "recheck" },
    )

    private fun link(load: () -> SensorHandle = ::handle, gate: Boolean = false) = GlucoseSourcesLink(
        newest = { newestReads++; stored },
        changes = changes,
        loadSensor = {
            loadThread = Thread.currentThread().name
            loads++
            if (gate) loadGate.await()
            load()
        },
        dexcomInstalled = { installedReads++; installed },
        scope = scope,
        io = io,
    )

    /** Lets everything queued on the io thread, and what it queues in turn, finish. */
    private fun settle() = repeat(4) { runBlocking { withContext(io) {} } }

    /** Made up. */
    private fun reading(timeMs: Long) = GlucoseReading(timeMs, 142, Trend.FLAT)

    @After
    fun stop() {
        loadGate.countDown()
        scope.cancel()
        executor.shutdownNow()
    }

    @Test
    fun theSensorLoadsOnTheIoThreadNotTheCallers() {
        link()
        settle()
        // Coroutine debugging adds " @coroutine#n" to the thread's name.
        assertTrue(loadThread.toString(), loadThread!!.startsWith(ioThread))
        assertNotEquals(Thread.currentThread().name, loadThread)
        assertEquals(1, loads)
    }

    @Test
    fun beforeTheSensorLoadsThereIsNoStateAndTheCallsAreDropped() {
        lastReadingAt.value = 1_700_000_000_000L
        // The load is held on the io thread, so nothing of the sensor can have arrived.
        val link = link(gate = true)
        assertNull(link.sensor)
        assertNull(link.pairing)
        assertNull(link.sensorLastReadingAtMs)
        link.pair("4172")
        link.stopPairing()
        link.forgetSensor()
        link.refresh()
        assertTrue(calls.isEmpty())
        loadGate.countDown()
        settle()
        assertEquals(SensorState.OFF, link.sensor)
        assertEquals(1_700_000_000_000L, link.sensorLastReadingAtMs)
        assertTrue("dropped calls are not replayed", calls.isEmpty())
    }

    @Test
    fun stateAndPairingAndTheLastReadingTimeFollowTheSensor() {
        val link = link()
        settle()
        state.value = SensorState.PAIRED
        pairing.value = Pairing(1_000L, PairingStage.LOOKING, null)
        lastReadingAt.value = 2_000L
        settle()
        assertEquals(SensorState.PAIRED, link.sensor)
        assertEquals(Pairing(1_000L, PairingStage.LOOKING, null), link.pairing)
        assertEquals(2_000L, link.sensorLastReadingAtMs)
    }

    @Test
    fun theCallsAreForwardedOnceLoaded() {
        val link = link()
        settle()
        link.pair("4172")
        link.stopPairing()
        link.forgetSensor()
        assertEquals(listOf("pair 4172", "stop", "forget"), calls)
    }

    @Test
    fun newestIsReadAtStartOnEachChangeAndOnRefresh() {
        stored = NewestReadings(reading(1L), null, reading(1L))
        val link = link()
        settle()
        assertEquals(stored, link.newest)
        val atStart = newestReads

        stored = NewestReadings(reading(2L), null, reading(2L))
        changes.value = reading(2L)
        settle()
        assertEquals(stored, link.newest)
        assertEquals(atStart + 1, newestReads)

        stored = NewestReadings(reading(3L), null, reading(3L))
        link.refresh()
        settle()
        assertEquals(stored, link.newest)
    }

    @Test
    fun refreshRechecksTheSensorAndLooksForTheDexcomAppAgain() {
        val link = link()
        settle()
        assertTrue(link.dexcomAppInstalled)
        installed = false
        val before = installedReads
        link.refresh()
        settle()
        assertEquals(listOf("recheck"), calls)
        assertEquals(before + 1, installedReads)
        assertFalse(link.dexcomAppInstalled)
    }

    @Test
    fun aSensorThatFailsToLoadLeavesNoneAndDropsTheCalls() {
        val link = link(load = { throw IllegalStateException("no adapter") })
        settle()
        assertNull(link.sensor)
        link.pair("4172")
        link.refresh()
        settle()
        assertTrue(calls.isEmpty())
        assertNull(link.sensor)
        assertEquals("no retry", 1, loads)
    }

    @Test
    fun neitherTheCodeNorTheAddressIsLogged() {
        val lines = mutableListOf<String>()
        val tree = object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                lines += listOfNotNull(tag, message, t?.toString()).joinToString(" ")
            }
        }
        Timber.plant(tree)
        try {
            // Made up: no real sensor's address.
            val link = link(load = { throw IllegalStateException("AA:BB:CC:DD:EE:01") })
            settle()
            link.pair("4172")
            settle()
            assertTrue(lines.toString(), lines.none { "4172" in it || "AA:BB:CC:DD:EE:01" in it })
            assertTrue(lines.toString(), lines.any { "IllegalStateException" in it })
        } finally {
            Timber.uproot(tree)
        }
    }
}
