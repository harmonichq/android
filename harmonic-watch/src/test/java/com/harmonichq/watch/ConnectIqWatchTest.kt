package com.harmonichq.watch

import android.app.Application
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import com.harmonichq.bolus.BolusQuotes
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.Quote
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager
import timber.log.Timber

/** The watch link's running: what it survives, and how it finds Garmin Connect again. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ConnectIqWatchTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Garmin Connect, as the link sees it, with one watch unless told otherwise. */
    private class FakeGarmin : GarminConnect {
        var starts = 0
        var listens = 0
        var watches = 1
        var ready: () -> Unit = {}
        var gone: (String) -> Unit = {}
        var heard: (List<Any?>) -> Unit = {}
        val sent = mutableListOf<Map<String, Any>>()
        /** The types whose next send throws, as Connect IQ's sendMessage may. */
        val throwsOnce = mutableSetOf<String>()
        /** How many of the next sends do not reach the watch. */
        var fails = 0

        override fun start(ready: () -> Unit, gone: (String) -> Unit) {
            starts++
            this.ready = ready
            this.gone = gone
        }
        /** The SDK tells the listener it shut down when Harmonic itself shut it down, too (ConnectIQ.shutdown). */
        override fun stop() = gone("shut down")
        /** The next listen throws, as Connect IQ's knownDevices may. */
        var deafOnce = false
        override fun listen(heard: (List<Any?>) -> Unit): Int {
            listens++
            if (deafOnce) { deafOnce = false; throw IllegalStateException("Garmin Connect refused") }
            this.heard = heard
            return watches
        }
        /** It takes messages and says nothing more of them, as a stuck Garmin Connect does. */
        var silent = false
        /** A watch is connected now. */
        var connected = true
        val silenced = mutableListOf<Map<String, Any>>()
        var status: (Boolean) -> Unit = {}
        override fun send(message: Map<String, Any>, status: (delivered: Boolean) -> Unit): Boolean {
            this.status = status
            if (!connected) return false
            if (silent) { silenced += message; return true }
            if (fails > 0) { fails--; status(false); return true }
            if (throwsOnce.remove(message["type"])) throw IllegalStateException("Garmin Connect refused ${message["type"]}")
            sent += message
            status(true)
            return true
        }
        var opens = 0
        /** The watch app is open already. */
        var running = false
        override fun open(running: () -> Unit) {
            opens++
            if (this.running) running()
        }
    }

    private val garmin = FakeGarmin()
    private val pump = FakePump()
    /** What the feed holds; the link reads them into each state. */
    private val readings = mutableListOf<GlucoseReading>()
    /** How many times a state read the day's readings. */
    private var reads = 0
    private val feed = object : GlucoseFeed {
        override fun latest(): GlucoseReading? = readings.lastOrNull()
        override fun since(sinceMs: Long) = readings.filter { it.timeMs >= sinceMs }.also { reads++ }
        override val changes = MutableStateFlow<GlucoseReading?>(null)
    }
    private val quotes = BolusQuotes { carbs, bloodSugar ->
        Quote.of(carbs, bloodSugar, total = carbs / 10.0, fromCarbs = carbs / 10.0, fromBloodSugar = 0.0, carbRatio = 10_000, target = 110, correctionFactor = 50)
    }

    private val advice = FakeAdvice { error("no bolus here") }

    private val meals = FakeWatchMeals()
    private val recognizer = object : Recognizer {
        override suspend fun words(sound: Sound.Reading): String { while (sound.next().isNotEmpty()) Unit; return "rice" }
    }
    private val power = ApplicationProvider.getApplicationContext<Application>().getSystemService(PowerManager::class.java)
    private fun awake() = ShadowPowerManager.getLatestWakeLock()?.isHeld == true

    private fun TestScope.watch(): ConnectIqWatch {
        val requests = BolusRequests.open(tmp.newFolder(), pump)
        pump.phone = requests
        val startMs = System.currentTimeMillis()
        return ConnectIqWatch(garmin, { requests }, quotes, feed, pump, context = StandardTestDispatcher(testScheduler), clockMs = { startMs + testScheduler.currentTime }, advice = advice, meals = meals, power = power, recognizers = { listOf(recognizer) })
    }

    private fun request(type: String, id: String, vararg fields: Pair<String, Any>) =
        hashMapOf<Any, Any>("v" to 2, "type" to type, "id" to id, "sentAt" to (System.currentTimeMillis() / 1000).toInt()).apply { putAll(fields) }

    private inline fun TestScope.running(block: ConnectIqWatch.() -> Unit) {
        val watch = watch()
        watch.start()
        runCurrent()
        try {
            watch.block()
        } finally {
            watch.stop()
        }
    }

    /** The first piece of a recording whose end never comes. */
    private fun TestScope.speaks() {
        readied()
        OpenDecoders.count = 0
        garmin.heard(listOf(request("sound", "s0", "meal" to "m1", "n" to 0, "sound" to WatchMealsTest.OGG.toList())))
        runCurrent()
        assertEquals(1, OpenDecoders.count)
        assertTrue(awake())
    }

    @Test @Config(shadows = [OpenDecoders::class]) fun `a recording that never ends is let go`() = runTest {
        running {
            speaks()
            advanceTimeBy(150_001)
            assertEquals(0, OpenDecoders.count)
            assertFalse(awake())
        }
    }

    @Test @Config(shadows = [OpenDecoders::class]) fun `the phone may sleep when the link stops while a meal is worked out`() = runTest {
        var working = false
        meals.working = { working = true; awaitCancellation() }
        running {
            speaks()
            garmin.heard(listOf(request("soundEnd", "e0", "meal" to "m1", "pieces" to 1)))
            runCurrent()
            assertTrue(working && awake())
        }
        runCurrent()
        assertFalse(awake())
    }

    @Test @Config(shadows = [OpenDecoders::class]) fun `a recording is let go when the link stops`() = runTest {
        running { speaks() }
        runCurrent()
        assertEquals(0, OpenDecoders.count)
        assertFalse(awake())
    }

    @Test fun `a message that fails leaves the link answering the next one`() = runTest {
        running {
            readied()
            pump.historyFails = true
            garmin.heard(listOf(request("bolus", "b1", "units" to 250, "carbs" to 30)))
            runCurrent()
            assertEquals("sent", garmin.sent.last { it["type"] == "result" }["outcome"])
            assertTrue(garmin.sent.none { it["type"] == "state" })

            pump.historyFails = false
            garmin.heard(listOf(request("quote", "q1", "carbs" to 45)))
            runCurrent()
            assertEquals(450, garmin.sent.last()["units"])
        }
    }

    @Test fun `Open opens the watch app, which is told once what to open on`() = runTest {
        running {
            open(WatchLink.SUGGESTION); runCurrent()
            assertEquals("not before Garmin Connect is ready", 0, garmin.opens)
            readied()
            open(WatchLink.SUGGESTION); runCurrent()
            assertEquals(1, garmin.opens)
            assertTrue("he has yet to say yes on the watch", garmin.sent.isEmpty())
            garmin.heard(listOf(request("refresh", "f1"))); runCurrent()
            assertNull("the data field asked", states().last()["open"])
            garmin.heard(listOf(request("refresh", "r1", "posts" to false))); runCurrent()
            assertEquals("suggestion", states().last()["open"])
            garmin.heard(listOf(request("refresh", "r2", "posts" to false))); runCurrent()
            assertNull(states().last()["open"])

            open(WatchLink.CARBS_NEEDED); runCurrent()
            advanceTimeBy(WatchLink.OPENING_MS)
            garmin.heard(listOf(request("refresh", "r3", "posts" to false))); runCurrent()
            assertNull("opened by hand, later", states().last()["open"])
        }
    }

    @Test fun `what to open on is said again when that state did not reach the watch`() = runTest {
        running {
            readied()
            open(WatchLink.SUGGESTION); runCurrent()
            garmin.fails = 1
            garmin.heard(listOf(request("refresh", "r1", "posts" to false))); runCurrent()
            assertTrue("it did not go", states().isEmpty())
            advanceTimeBy(ConnectIqWatch.RESEND_MS + 1)
            assertEquals("suggestion", states().single()["open"])
            garmin.heard(listOf(request("refresh", "r2", "posts" to false))); runCurrent()
            assertNull(states().last()["open"])
        }
    }

    @Test fun `Open with the watch app open already tells it at once`() = runTest {
        running {
            readied()
            garmin.running = true
            open(WatchLink.CARBS_NEEDED); runCurrent()
            assertEquals("carbsNeeded", states().single()["open"])
        }
    }

    @Test fun `an answer Garmin Connect refuses still has the state sent after it`() = runTest {
        running {
            garmin.ready()
            runCurrent()
            garmin.heard(listOf(request("bolus", "b1", "units" to 25, "carbs" to 0)))
            runCurrent()
            garmin.sent.clear()
            garmin.throwsOnce += "result"
            garmin.heard(listOf(request("cancel", "x1", "bolusId" to "b1")))
            runCurrent()
            // The watch learns how the cancel ended from the state and a check instead.
            assertTrue(garmin.sent.none { it["type"] == "result" })
            assertTrue(garmin.sent.any { it["type"] == "state" })
        }
    }

    private fun states() = garmin.sent.filter { it["type"] == "state" }

    /** Ready, and the state it sends set aside. */
    private fun TestScope.readied() {
        garmin.ready()
        runCurrent()
        garmin.sent.clear()
    }

    /** Ready, heard from, its first state sent and set aside. */
    private fun TestScope.heardFrom() {
        garmin.ready()
        runCurrent()
        garmin.heard(listOf(request("refresh", "r1")))
        runCurrent()
        garmin.sent.clear()
    }

    @Test fun `new insulin on board is sent to the watch at once`() = runTest {
        running {
            heardFrom()
            pump.onBoardMilliunits = 5120
            advanceTimeBy(ConnectIqWatch.CHANGES_EVERY_MS + 1)
            assertEquals(5120, states().single()["iob"])
            advanceTimeBy(ConnectIqWatch.CHANGES_EVERY_MS * 3)
            assertEquals(1, states().size)
        }
    }

    @Test fun `the pump's last bolus, and the pump connecting or not, are sent at once`() = runTest {
        running {
            heardFrom()
            pump.lastBolus = PastBolus(1_800_000_100L, 2500)
            advanceTimeBy(ConnectIqWatch.CHANGES_EVERY_MS + 1)
            assertEquals(1, states().size)
            pump.connected = false
            advanceTimeBy(ConnectIqWatch.CHANGES_EVERY_MS + 1)
            assertEquals(false, states().last()["pump"])
            pump.connected = true
            advanceTimeBy(ConnectIqWatch.CHANGES_EVERY_MS + 1)
            assertEquals(true, states().last()["pump"])
        }
    }

    // The watch app's own notification is posted from it, so it goes to a closed watch app too (#316).
    @Test fun `a suggested bolus and Carbs needed are sent as they come and go, to a watch app that has not spoken`() = runTest {
        running {
            readied()
            val sentNow = { advanceTimeBy(ConnectIqWatch.CHANGES_EVERY_MS + 1); states().also { garmin.sent.clear() } }
            advice.suggestion = WatchSuggestion("s1", "run1", 30, 64, 142, 110, System.currentTimeMillis(), quiet = false)
            assertTrue(sentNow().single().containsKey("suggestion"))
            advice.suggestion = null
            advice.carbsNeeded = WatchCarbsNeeded("n1", "run2", 5, 20, 58, System.currentTimeMillis())
            assertTrue(sentNow().single().run { containsKey("carbsNeeded") && !containsKey("suggestion") })
            advice.carbsNeeded = null
            assertTrue(!sentNow().single().containsKey("carbsNeeded"))
            assertEquals(0, sentNow().size)
        }
    }

    // Connor's watch stayed on "No reading" after the phone's service started: the state sent
    // before Garmin Connect was ready was dropped, and the pump connecting went to no watch
    // app that had not spoken in this run.
    @Test fun `the state goes to the watch as soon as Garmin Connect is ready, before the watch speaks`() = runTest {
        running {
            garmin.ready()
            runCurrent()
            assertEquals(1, states().size)
        }
    }

    @Test fun `the pump connecting or not is sent to a watch app that has not spoken in 15 minutes`() = runTest {
        running {
            garmin.ready()
            runCurrent()
            advanceTimeBy(ConnectIqWatch.AWAKE_MS + ConnectIqWatch.STATE_EVERY_MS)
            garmin.sent.clear()

            pump.connected = false
            advanceTimeBy(ConnectIqWatch.CHANGES_EVERY_MS + 1)
            assertEquals(false, states().single()["pump"])

            pump.connected = true
            advanceTimeBy(ConnectIqWatch.CHANGES_EVERY_MS + 1)
            assertEquals(listOf(false, true), states().map { it["pump"] })
        }
    }

    @Test fun `other changes are not sent to a watch app that has not spoken in 15 minutes`() = runTest {
        running {
            garmin.ready()
            runCurrent()
            advanceTimeBy(ConnectIqWatch.AWAKE_MS + ConnectIqWatch.STATE_EVERY_MS)
            garmin.sent.clear()

            pump.onBoardMilliunits = 5120
            advanceTimeBy(ConnectIqWatch.CHANGES_EVERY_MS * 3)
            assertTrue(states().isEmpty())
        }
    }

    @Test fun `a bolus from the watch ending is sent at once`() = runTest {
        running {
            heardFrom()
            garmin.heard(listOf(request("bolus", "b1", "units" to 250, "carbs" to 0)))
            runCurrent()
            assertTrue(states().last().containsKey("bolus"))
            pump.finish()
            pump.phone.onPumpMessage(CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0))
            advanceTimeBy(ConnectIqWatch.CHANGES_EVERY_MS + 1)
            assertTrue(!states().last().containsKey("bolus"))
        }
    }

    /** #324: the pump's history has the later part some seconds after the part now is in. */
    @Test fun `the state goes out often until it has the later part, and then as before`() = runTest {
        running {
            heardFrom()
            garmin.heard(listOf(request("bolus", "b1", "units" to 450, "carbs" to 0, "later" to 225, "minutes" to 120)))
            runCurrent()
            pump.finish()
            pump.phone.onPumpMessage(CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0))
            advanceTimeBy(ConnectIqWatch.CHANGES_EVERY_MS + 1)
            fun sentIn(ms: Long): Int { val before = states().size; advanceTimeBy(ms); return states().size - before }
            assertEquals(3, sentIn(3 * ConnectIqWatch.BOLUS_EVERY_MS))
            pump.extended = WatchExtended(200, 450, 2_250, 2_250, System.currentTimeMillis() + 7_200_000)
            sentIn(ConnectIqWatch.BOLUS_EVERY_MS)
            assertTrue(states().last().containsKey("extended"))
            assertEquals(0, sentIn(3 * ConnectIqWatch.BOLUS_EVERY_MS))
        }
    }

    @Test fun `a later part the history never tells of does not keep the state going out often`() = runTest {
        running {
            heardFrom()
            garmin.heard(listOf(request("bolus", "b1", "units" to 450, "carbs" to 0, "later" to 225, "minutes" to 480)))
            runCurrent()
            pump.finish()
            pump.phone.onPumpMessage(CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0))
            advanceTimeBy(15 * 60_000L)
            garmin.heard(listOf(request("refresh", "r2")))
            runCurrent()
            val before = states().size
            advanceTimeBy(5 * 60_000L)
            assertTrue("once a minute, not every 10 seconds", states().size - before in 4..6)
        }
    }

    @Test fun `the pump is asked for insulin on board during a bolus too`() = runTest {
        running {
            heardFrom()
            garmin.heard(listOf(request("bolus", "b1", "units" to 250, "carbs" to 0)))
            runCurrent()
            val before = pump.asked
            advanceTimeBy(ConnectIqWatch.BOLUS_EVERY_MS + 1)
            assertEquals(before + 1, pump.asked)
        }
    }

    @Test fun `a state that does not reach the watch is sent again 5 seconds later, once`() = runTest {
        running {
            readied()
            garmin.fails = 2
            garmin.heard(listOf(request("refresh", "r1")))
            runCurrent()
            assertEquals(0, states().size)
            advanceTimeBy(ConnectIqWatch.RESEND_MS + 1)
            // The resend failed too: no third try before the minute's state.
            assertEquals(0, states().size)
            advanceTimeBy(ConnectIqWatch.RESEND_MS * 2)
            assertEquals(0, states().size)
            advanceTimeBy(ConnectIqWatch.STATE_EVERY_MS)
            assertEquals(1, states().size)
        }
    }

    @Test fun `the state keeps being sent after a send fails`() = runTest {
        running {
            readied()
            pump.historyFails = true
            garmin.heard(listOf(request("refresh", "r1")))
            advanceTimeBy(ConnectIqWatch.STATE_EVERY_MS + 1)
            assertTrue(garmin.sent.none { it["type"] == "state" })

            pump.historyFails = false
            advanceTimeBy(ConnectIqWatch.STATE_EVERY_MS + 1)
            assertTrue(garmin.sent.any { it["type"] == "state" })
        }
    }

    @Test fun `a history that cannot be read is not read again every second`() = runTest {
        running {
            readied()
            pump.historyFails = true
            pump.connected = !pump.connected
            advanceTimeBy(ConnectIqWatch.STATE_EVERY_MS)
            assertTrue("read ${pump.historyReads} times", pump.historyReads in 1..2)
        }
    }

    @Test fun `each new reading is sent, even long after the watch last spoke`() = runTest {
        running {
            readied()
            advanceTimeBy(ConnectIqWatch.AWAKE_MS + ConnectIqWatch.STATE_EVERY_MS)
            assertTrue("nothing on the minute without the watch", garmin.sent.none { it["type"] == "state" })

            feed.changes.value = GlucoseReading(System.currentTimeMillis(), 120, Trend.FLAT)
            runCurrent()
            assertEquals(1, garmin.sent.count { it["type"] == "state" })

            advanceTimeBy(ConnectIqWatch.STATE_EVERY_MS * 3)
            assertEquals("still nothing on the minute", 1, garmin.sent.count { it["type"] == "state" })
        }
    }

    @Test fun `a new reading that does not reach a closed watch app is sent again 5 seconds later`() = runTest {
        running {
            readied()
            advanceTimeBy(ConnectIqWatch.AWAKE_MS + ConnectIqWatch.STATE_EVERY_MS)

            garmin.fails = 1
            feed.changes.value = GlucoseReading(System.currentTimeMillis(), 120, Trend.FLAT)
            runCurrent()
            assertTrue(garmin.sent.none { it["type"] == "state" })

            advanceTimeBy(ConnectIqWatch.RESEND_MS + 1)
            assertEquals(1, garmin.sent.count { it["type"] == "state" })
        }
    }

    @Test fun `Garmin Connect lost is tried again, waiting twice as long each time`() = runTest {
        running {
            garmin.gone("shut down")
            garmin.gone("not available")
            advanceTimeBy(ConnectIqWatch.RETRY_FIRST_MS + 1)
            assertEquals(2, garmin.starts)

            garmin.gone("not available")
            advanceTimeBy(ConnectIqWatch.RETRY_FIRST_MS + 1)
            assertEquals(2, garmin.starts)
            advanceTimeBy(ConnectIqWatch.RETRY_FIRST_MS)
            assertEquals(3, garmin.starts)

            // Ready again: it listens again, and the next loss waits the first wait.
            garmin.ready()
            runCurrent()
            assertEquals(1, garmin.listens)
            garmin.gone("shut down")
            advanceTimeBy(ConnectIqWatch.RETRY_FIRST_MS + 1)
            assertEquals(4, garmin.starts)
        }
    }

    @Test fun `once Garmin Connect is back, the link stays up`() = runTest {
        running {
            readied()
            garmin.gone("shut down")
            advanceTimeBy(ConnectIqWatch.RETRY_FIRST_MS + 1)
            assertEquals(2, garmin.starts)
            garmin.ready()
            advanceTimeBy(ConnectIqWatch.RETRY_MAX_MS * 2)
            assertEquals(2, garmin.starts)
            garmin.sent.clear()
            garmin.heard(listOf(request("refresh", "r1"))); runCurrent()
            assertEquals(1, states().size)
        }
    }

    @Test fun `a listen that fails after a reconnect is tried again within the minute`() = runTest {
        running {
            readied()
            garmin.gone("shut down")
            // Android finds it again by itself before the retry, which connects anew.
            garmin.ready()
            advanceTimeBy(ConnectIqWatch.RETRY_FIRST_MS + 1)
            assertEquals(2, garmin.starts)
            garmin.deafOnce = true
            garmin.ready(); runCurrent()
            val listens = garmin.listens
            advanceTimeBy(ConnectIqWatch.STATE_EVERY_MS)
            assertEquals(listens + 1, garmin.listens)
        }
    }

    @Test fun `a send Garmin Connect says nothing of has the link made again, waiting twice as long each time`() = runTest {
        running {
            garmin.silent = true
            garmin.ready(); runCurrent()
            assertEquals(1, garmin.silenced.size)
            advanceTimeBy(ConnectIqWatch.STATUS_MS)
            assertEquals("still time to answer", 1, garmin.starts)
            var wait = ConnectIqWatch.RETRY_FIRST_MS
            for (starts in 2..5) {
                advanceTimeBy(wait - 1)
                assertEquals(starts - 1, garmin.starts)
                advanceTimeBy(2)
                assertEquals(starts, garmin.starts)
                garmin.ready(); runCurrent()
                assertEquals("the state goes out again", starts, garmin.silenced.size)
                advanceTimeBy(ConnectIqWatch.STATUS_MS)
                wait *= 2
            }

            // Garmin Connect lost for real is another one when it is back: the first wait again.
            garmin.gone("shut down")
            advanceTimeBy(ConnectIqWatch.RETRY_FIRST_MS + 1)
            assertEquals(6, garmin.starts)
            garmin.silent = false
            garmin.ready(); runCurrent()
            assertEquals(1, states().size)
            advanceTimeBy(ConnectIqWatch.RETRY_MAX_MS * 2)
            assertEquals(6, garmin.starts)
        }
    }

    @Test fun `a status that comes late keeps the link`() = runTest {
        running {
            garmin.silent = true
            garmin.ready(); runCurrent()
            advanceTimeBy(ConnectIqWatch.STATUS_MS + 1)
            garmin.status(false)
            advanceTimeBy(ConnectIqWatch.RETRY_FIRST_MS - 1)
            garmin.silent = false
            advanceTimeBy(ConnectIqWatch.RETRY_MAX_MS)
            assertEquals(1, garmin.starts)
        }
    }

    @Test fun `with no watch connected, the link is not made again`() = runTest {
        running {
            garmin.silent = true
            garmin.ready(); runCurrent()
            // The watch goes out of reach, which drops the status of what was on its way.
            garmin.connected = false
            feed.changes.value = GlucoseReading(System.currentTimeMillis(), 120, Trend.FLAT)
            advanceTimeBy(ConnectIqWatch.RETRY_MAX_MS)
            assertEquals(1, garmin.starts)
        }
    }

    @Test fun `an answer Garmin Connect says nothing of is not sent again, only the state`() = runTest {
        running {
            readied()
            garmin.silent = true
            garmin.heard(listOf(request("bolus", "b1", "units" to 250, "carbs" to 30))); runCurrent()
            assertEquals(1, garmin.silenced.count { it["type"] == "result" })
            assertEquals(1, pump.boluses.size)
            advanceTimeBy(ConnectIqWatch.STATUS_MS + ConnectIqWatch.RETRY_FIRST_MS + 1)
            assertEquals(2, garmin.starts)
            garmin.silenced.clear()
            garmin.ready(); runCurrent()
            assertTrue(garmin.silenced.isNotEmpty())
            assertTrue(garmin.silenced.all { it["type"] == "state" })
            assertEquals("nor is the bolus", 1, pump.boluses.size)
        }
    }

    @Test fun `stopping the link is not Garmin Connect lost`() = runTest {
        val lines = logged {
            running { readied() }
            advanceTimeBy(ConnectIqWatch.RETRY_MAX_MS)
        }
        assertTrue(lines.toString(), lines.none { "trying again" in it })
        assertEquals(1, garmin.starts)
    }

    @Test fun `Garmin Connect that never answers is tried again`() = runTest {
        running {
            advanceTimeBy(ConnectIqWatch.ANSWER_MS + ConnectIqWatch.RETRY_FIRST_MS + 1)
            assertEquals(2, garmin.starts)
            garmin.ready()
            advanceTimeBy(ConnectIqWatch.RETRY_MAX_MS * 2)
            assertEquals("it answered", 2, garmin.starts)
        }
    }

    @Test fun `with no watch known, Garmin Connect is asked again each minute`() = runTest {
        running {
            garmin.watches = 0
            garmin.ready()
            runCurrent()
            assertEquals(1, garmin.listens)

            garmin.watches = 1
            advanceTimeBy(ConnectIqWatch.STATE_EVERY_MS + 1)
            assertEquals(2, garmin.listens)
            advanceTimeBy(ConnectIqWatch.STATE_EVERY_MS * 3)
            assertEquals(2, garmin.listens)

            garmin.heard(listOf(request("refresh", "r1")))
            runCurrent()
            assertTrue(garmin.sent.any { it["type"] == "state" })
        }
    }

    /** The messages the link logs while [block] runs. */
    private inline fun logged(block: () -> Unit): List<String> {
        val lines = mutableListOf<String>()
        val tree = object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { lines += message }
        }
        Timber.plant(tree)
        try { block() } finally { Timber.uproot(tree) }
        return lines
    }

    @Test fun `each state sent is logged with how many readings it carries and the newest one's age, never a glucose value`() = runTest {
        val lines = logged {
            running {
                garmin.ready()
                runCurrent()
                val reading = GlucoseReading(System.currentTimeMillis() - 3 * 60_000L, 187, Trend.FLAT)
                readings += reading
                feed.changes.value = reading
                runCurrent()
            }
        }
        assertTrue(lines.toString(), lines.any { it.startsWith("ConnectIqWatch: sending state") && "1 reading, newest 3 min old" in it })
        assertTrue(lines.toString(), lines.none { "187" in it })
    }

    @Test fun `a state dropped because Garmin Connect is not ready is logged`() = runTest {
        val lines = logged {
            running {
                feed.changes.value = GlucoseReading(System.currentTimeMillis(), 120, Trend.FLAT)
                runCurrent()
            }
        }
        assertTrue(garmin.sent.isEmpty())
        assertTrue(lines.toString(), lines.any { it.startsWith("ConnectIqWatch: state") && "not sent: Garmin Connect not ready" in it })
    }

    @Test fun `a state Garmin Connect is not ready for is not built, and goes once it is ready`() = runTest {
        running {
            feed.changes.value = GlucoseReading(System.currentTimeMillis(), 120, Trend.FLAT)
            runCurrent()
            advanceTimeBy(ConnectIqWatch.STATE_EVERY_MS)
            assertEquals(0, reads)

            garmin.ready()
            runCurrent()
            assertEquals(1, states().size)
            assertEquals(1, reads)
        }
    }

    @Test fun `each message from the watch and each listen are logged`() = runTest {
        val lines = logged {
            running {
                garmin.ready()
                runCurrent()
                garmin.heard(listOf(request("refresh", "r1")))
                runCurrent()
            }
        }
        assertTrue(lines.toString(), lines.any { it == "ConnectIqWatch: listening to 1 watch" })
        assertTrue(lines.toString(), lines.any { it == "ConnectIqWatch: heard refresh r1" })
    }
}
