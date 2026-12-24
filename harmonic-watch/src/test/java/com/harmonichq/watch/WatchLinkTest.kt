package com.harmonichq.watch

import com.harmonichq.bolus.BolusQuotes
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.Quote
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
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
import kotlin.concurrent.thread

/**
 * The phone side of the watch's messages, through a fake transport, the real
 * bolus layer over a fake pump, and made-up readings. Messages are the maps
 * Connect IQ carries, as the watch builds and reads them.
 */
@RunWith(RobolectricTestRunner::class)
class WatchLinkTest {
    @get:Rule val tmp = TemporaryFolder()

    private val pump = FakePump()
    private val sent = java.util.Collections.synchronizedList(mutableListOf<Map<String, Any>>())
    private val asked = mutableListOf<Pair<Int, Int?>>()
    private val nowMs = System.currentTimeMillis()
    private val readings = listOf(
        GlucoseReading(nowMs - 10 * 60_000, 128, Trend.FLAT),
        GlucoseReading(nowMs - 5 * 60_000, null, null, Bound.BELOW),
        GlucoseReading(nowMs - 3 * 60_000, 142, Trend.FORTY_FIVE_UP),
    )
    private val feed = object : GlucoseFeed {
        override fun latest() = readings.last()
        override fun since(sinceMs: Long) = readings.filter { it.timeMs >= sinceMs }
        override val changes = MutableStateFlow<GlucoseReading?>(readings.last())
    }
    private val quotes = BolusQuotes { carbs, bloodSugar ->
        asked += carbs to bloodSugar
        Quote.of(carbs, bloodSugar, total = carbs / 8.0, fromCarbs = carbs / 8.0, fromBloodSugar = 0.0, carbRatio = 8_000, target = 110, correctionFactor = 50)
    }
    private lateinit var requests: BolusRequests
    private lateinit var link: WatchLink

    @Before fun setUp() {
        requests = BolusRequests.open(tmp.newFolder(), pump)
        pump.phone = requests
        link = WatchLink({ sent += it }, { requests }, quotes, feed, pump)
    }

    private fun nowS() = System.currentTimeMillis() / 1000
    private fun request(type: String, id: String, vararg fields: Pair<String, Any>, sentAt: Long = nowS()) =
        hashMapOf<Any, Any>("v" to 2, "type" to type, "id" to id, "sentAt" to sentAt.toInt()).apply { putAll(fields) }
    private fun handle(m: Any?) = runBlocking { link.handle(m) }
    private fun last(type: String) = synchronized(sent) { sent.last { it["type"] == type } }
    @Suppress("UNCHECKED_CAST")
    private fun bolusInState() = last("state")["bolus"] as Map<String, Any>?

    @Test fun `refresh sends the state, insulin in thousandths`() {
        handle(request("refresh", "r1"))
        val s = last("state")
        assertEquals(2, s["v"])
        assertTrue(s["now"] as Int >= (nowMs / 1000).toInt())
        assertEquals(
            listOf(
                listOf((readings[0].timeMs / 1000).toInt(), 128),
                listOf((readings[1].timeMs / 1000).toInt(), 40),
                listOf((readings[2].timeMs / 1000).toInt(), 142),
            ),
            s["readings"],
        )
        assertEquals("fortyFiveUp", s["trend"])
        assertEquals(2415, s["iob"])
        assertEquals(listOf(listOf(1_800_000_000, 3215)), s["boluses"])
        assertEquals(true, s["pump"])
        assertFalse(s.containsKey("bolus"))
        assertEquals(1, pump.asked)
    }

    @Test fun `a quote answers with the calculator's units for the carbs asked about, in hundredths`() {
        // 45 g at 1 U per 8 g, 5.625 U: 5.62 U.
        handle(request("quote", "q1", "carbs" to 45))
        val made = mapOf("forCarbs" to 562, "correction" to 0, "reading" to 142, "readingAt" to (readings[2].timeMs / 1000).toInt(), "off" to mapOf("units" to 562))
        assertEquals(mapOf("v" to 2, "type" to "quote", "id" to "q1", "units" to 562, "carbs" to 45) + made, last("quote"))
        assertEquals(listOf(45 to 142), asked)
    }

    @Test fun `a bolus in hundredths is sent with no tap, then the state follows it until the pump shows none running`() {
        handle(request("bolus", "b1", "units" to 267, "carbs" to 30))
        assertEquals(mapOf("v" to 2, "type" to "result", "id" to "b1", "outcome" to "sent", "carbs" to 30), last("result"))
        assertEquals(2670L, pump.boluses.single().totalVolume)
        assertEquals(mapOf("id" to "b1", "units" to 267, "carbs" to 30, "outcome" to "sent", "running" to true), bolusInState())

        pump.finish()
        handle(request("check", "c1", "bolusId" to "b1"))
        assertEquals(mapOf("v" to 2, "type" to "result", "id" to "c1", "outcome" to "sent", "delivered" to 2670, "carbs" to 30), last("result"))
        assertNull(bolusInState())
    }

    @Test fun `a cancel reports what the pump delivered, in thousandths`() {
        handle(request("bolus", "b1", "units" to 250, "carbs" to 0))
        handle(request("cancel", "x1", "bolusId" to "b1"))
        assertEquals(mapOf("v" to 2, "type" to "result", "id" to "x1", "outcome" to "canceled", "delivered" to 1215, "carbs" to 0), last("result"))
        assertNull(bolusInState())
    }

    @Test fun `while a cancel waits on the pump, the state says canceling, then a check finds it canceled`() {
        handle(request("bolus", "b1", "units" to 250, "carbs" to 0))
        pump.holdCancelReply = true
        val cancel = thread { handle(request("cancel", "x1", "bolusId" to "b1")) }
        val until = System.currentTimeMillis() + 5_000
        while (!pump.cancelReplyHeld && System.currentTimeMillis() < until) Thread.sleep(10)
        assertEquals(Outcome.CANCELING, requests.current()?.outcome)
        runBlocking { link.sendState() }
        assertEquals(mapOf("id" to "b1", "units" to 250, "carbs" to 0, "outcome" to "canceling", "running" to true), bolusInState())

        // The cancel's answer may never reach the watch: its state stops naming the bolus, so it checks.
        pump.replyToCancel()
        cancel.join()
        assertNull(bolusInState())
        handle(request("check", "c1", "bolusId" to "b1"))
        assertEquals(mapOf("v" to 2, "type" to "result", "id" to "c1", "outcome" to "canceled", "delivered" to 1215, "carbs" to 0), last("result"))
    }

    @Test fun `the same id again answers what it answered and sends nothing more`() {
        handle(request("bolus", "b1", "units" to 250, "carbs" to 30))
        val first = last("result")
        handle(request("bolus", "b1", "units" to 250, "carbs" to 30))
        assertEquals(first, last("result"))
        assertEquals(1, pump.boluses.size)
    }

    @Test fun `a request more than 60 seconds late is not acted on`() {
        handle(request("bolus", "b1", "units" to 250, "carbs" to 30, sentAt = nowS() - 61))
        assertEquals("notSent", last("result")["outcome"])
        handle(request("carbs", "k1", "grams" to 20, sentAt = nowS() - 61))
        assertEquals(mapOf("v" to 2, "type" to "result", "id" to "k1", "outcome" to "notLogged"), last("result"))
        assertTrue(pump.boluses.isEmpty())
        assertTrue(requests.loggedCarbs().isEmpty())
    }

    @Test fun `carbs are logged`() {
        handle(request("carbs", "k1", "grams" to 20))
        assertEquals(mapOf("v" to 2, "type" to "result", "id" to "k1", "outcome" to "logged"), last("result"))
        assertEquals(20, requests.loggedCarbs().single().grams)
    }

    @Test fun `a bolus under the pump's smallest is not sent`() {
        handle(request("bolus", "b1", "units" to 4, "carbs" to 0))
        assertEquals("notSent", last("result")["outcome"])
        assertTrue(pump.boluses.isEmpty())
    }

    @Test fun `with the pump not connected a bolus is not sent and the state says so`() {
        pump.connected = false
        handle(request("bolus", "b1", "units" to 250, "carbs" to 30))
        assertEquals("notSent", last("result")["outcome"])
        val s = last("state")
        assertEquals(false, s["pump"])
        assertFalse(s.containsKey("iob"))
        assertFalse(s.containsKey("bolus"))
    }

    @Test fun `with no bolus layer, requests answer as not done`() {
        link = WatchLink({ sent += it }, { null }, quotes, feed, pump)
        handle(request("bolus", "b1", "units" to 250, "carbs" to 30))
        assertEquals("notSent", last("result")["outcome"])
        handle(request("cancel", "x1", "bolusId" to "b1"))
        assertEquals("cancelNoAnswer", last("result")["outcome"])
        handle(request("check", "c1", "bolusId" to "b1"))
        assertEquals("noAnswer", last("result")["outcome"])
        handle(request("carbs", "k1", "grams" to 20))
        assertEquals("notLogged", last("result")["outcome"])
    }

    @Test fun `malformed messages are ignored`() {
        handle(null)
        handle("refresh")
        handle(request("refresh", "r1").apply { put("v", 1) })
        handle(request("bolus", "b0", "units" to 25, "carbs" to 30).apply { put("v", 1) })
        handle(request("refresh", "r1").apply { put("v", 3) })
        handle(request("bolus", "b1", "units" to "25", "carbs" to 30))
        handle(request("bolus", "b2", "carbs" to 30))
        handle(request("dance", "d1"))
        assertTrue(sent.isEmpty())
        assertTrue(pump.boluses.isEmpty())
    }

    @Test fun `numbers the watch sends as Long are read`() {
        handle(request("quote", "q1", "carbs" to 45L))
        assertEquals(562, last("quote")["units"])
    }
}
