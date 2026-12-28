package com.harmonichq.watch

import com.harmonichq.bolus.BolusQuotes
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.PreBolusBook
import com.harmonichq.bolus.PreBoluses
import com.harmonichq.bolus.Quote
import com.harmonichq.bolus.SuggestedBolus
import com.harmonichq.bolus.WaitingPreBolus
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

/**
 * Pre-bolus from the watch (harmonichq/android#103, garmin `docs/system-spec.md`): the phone's
 * messages through a fake transport, the real bolus layer over a fake pump, the real pre-bolus
 * keeper over a book kept in memory, and a calculator that corrects at 1 U per 50 over 110.
 * Every reading and dose is made up.
 */
@RunWith(RobolectricTestRunner::class)
class WatchPreBolusTest {
    @get:Rule val tmp = TemporaryFolder()

    private val pump = FakePump()
    private val sent = java.util.Collections.synchronizedList(mutableListOf<Map<String, Any>>())
    private var nowMs = System.currentTimeMillis()
    private val reading = GlucoseReading(nowMs - 3 * 60_000, 142, Trend.FLAT)
    private val feed = object : GlucoseFeed {
        override fun latest() = reading
        override fun since(sinceMs: Long) = listOf(reading)
        override val changes = MutableStateFlow<GlucoseReading?>(reading)
    }

    /** 1 U per 8 g, and 1 U per 50 mg/dL over 110: 142 is 0.64 U. */
    private val quotes = BolusQuotes { carbs, bg ->
        val correction = ((bg ?: 110) - 110) / 50.0
        Quote.of(carbs, bg, total = carbs / 8.0 + correction, fromCarbs = carbs / 8.0, fromBloodSugar = correction, carbRatio = 8_000, target = 110, correctionFactor = 50)
    }

    /** The pre-bolus record, in memory, as the phone's file keeps it. */
    private val book = object : PreBolusBook {
        val lines = mutableListOf<String>()
        var open: WaitingPreBolus? = null
        override fun waiting(nowMs: Long) = open?.takeIf { nowMs - it.sentMs < 30 * 60_000L }
        override fun find(id: String) = (open ?: ended)?.takeIf { it.id == id }
        override fun started(id: String, t: Long, hundredths: Int, target: Int, belowTarget: Int) {
            lines += "start $id $hundredths $target $belowTarget"
            open = WaitingPreBolus(id, t, hundredths, target, belowTarget)
        }
        override fun finished(preBolusId: String, t: Long, hundredths: Int, carbs: Int, preBolusLine: Int) {
            lines += "finish $preBolusId $hundredths $carbs $preBolusLine"
            if (open?.id == preBolusId) open = null
        }
        var ended: WaitingPreBolus? = null
        override fun ended(id: String, t: Long) {
            lines += "end $id"
            ended = open
            open = null
        }
        override fun undone(id: String, t: Long) {
            lines += "undo $id"
            if (ended?.id == id) open = ended
        }
    }

    private lateinit var requests: BolusRequests
    private lateinit var preBoluses: PreBoluses
    private lateinit var link: WatchLink

    @Before fun setUp() {
        requests = BolusRequests.open(tmp.newFolder(), pump)
        pump.phone = requests
        preBoluses = PreBoluses(book, target = { 80 }, clockMs = { nowMs })
        openLink()
    }

    /** Again: the app started again, with only what is written down. */
    private fun openLink() {
        link = WatchLink({ sent += it }, { requests }, quotes, feed, pump, preBoluses, clockMs = { nowMs })
    }

    private fun nowS() = nowMs / 1000
    private fun request(type: String, id: String, vararg fields: Pair<String, Any>) =
        hashMapOf<Any, Any>("v" to 2, "type" to type, "id" to id, "sentAt" to nowS().toInt()).apply { putAll(fields) }
    private fun handle(m: Any?) = runBlocking { link.handle(m) }
    private fun last(type: String) = synchronized(sent) { sent.last { it["type"] == type } }
    @Suppress("UNCHECKED_CAST")
    private fun preBolusInState() = last("state")["preBolus"] as Map<String, Any>?

    /** 0.64 U to bring 142 to 110, and (110 − 80) at 1 U per 50, 0.60 U, below it: 1.24 U. */
    private fun start() {
        handle(request("bolus", "p1", "units" to 124, "carbs" to 0, "kind" to "preBolus", "target" to 80, "belowTarget" to 60))
    }

    @Test fun `a pre-bolus quote is the panel's dose, with the target and Below target`() {
        handle(request("quote", "q1", "carbs" to 0, "kind" to "preBolus"))
        assertEquals(
            mapOf("v" to 2, "type" to "quote", "id" to "q1", "units" to 124, "carbs" to 0, "kind" to "preBolus", "target" to 80, "belowTarget" to 60,
                "forCarbs" to 0, "correction" to 64, "reading" to 142, "readingAt" to (reading.timeMs / 1000).toInt()),
            last("quote"),
        )
    }

    @Test fun `a pre-bolus the pump takes waits in the state, and the state goes out at once`() {
        start()
        assertEquals("sent", last("result")["outcome"])
        assertEquals(1240L, pump.boluses.single().totalVolume)
        assertEquals(listOf("start p1 124 80 60"), book.lines)
        assertEquals(mapOf("id" to "p1", "sentAt" to nowS().toInt(), "units" to 124), preBolusInState())
    }

    @Test fun `a carbs quote while one waits is a Finish, the pre-bolus taken off`() {
        start()
        // 40 g is 5.00 U and 142 adds 0.64 U: 5.64 U, less the 0.60 U below target.
        handle(request("quote", "q2", "carbs" to 40))
        assertEquals(
            mapOf("v" to 2, "type" to "quote", "id" to "q2", "units" to 504, "carbs" to 40, "kind" to "finish", "preBolusId" to "p1", "preBolus" to 60,
                "forCarbs" to 500, "correction" to 64, "reading" to 142, "readingAt" to (reading.timeMs / 1000).toInt(), "off" to mapOf("units" to 440, "preBolus" to 60)),
            last("quote"),
        )
    }

    /** The watch has one row for it, and the dose is the phone's. */
    @Test fun `a Finish takes off what suggestions put below target too`() {
        start()
        book.open = book.open!!.copy(suggested = mapOf("s1" to SuggestedBolus(20)))
        handle(request("quote", "q2", "carbs" to 40))
        assertEquals(listOf(484, 80, mapOf("units" to 420, "preBolus" to 80)), listOf("units", "preBolus", "off").map(last("quote")::get))
    }

    /** One delivered from the phone meanwhile. `gone`: the watch offers no Try again. */
    @Test fun `a Finish quoted before a suggestion is not sent`() {
        start()
        pump.finish()
        handle(request("check", "c1", "bolusId" to "p1"))
        handle(request("quote", "q2", "carbs" to 40))
        book.open = book.open!!.copy(suggested = mapOf("s1" to SuggestedBolus(20)))
        val finish = request("bolus", "f1", "units" to 504, "carbs" to 40, "kind" to "finish", "preBolusId" to "p1", "preBolus" to 60)
        handle(finish)
        assertEquals(listOf("notSent", true), listOf("outcome", "gone").map(last("result")::get))
        handle(request("quote", "q3", "carbs" to 40))
        handle(finish)
        assertEquals("nor when the same request comes again", "notSent", last("result")["outcome"])
        assertEquals(1, pump.boluses.size)
        handle(request("bolus", "f2", "units" to 484, "carbs" to 40, "kind" to "finish", "preBolusId" to "p1", "preBolus" to 80))
        assertEquals("sent", last("result")["outcome"])
        assertEquals("finish p1 484 40 80", book.lines.last())
    }

    /** 5.04 U for 40 g, 0.60 U taken off, as the watch was told before [between]. */
    private fun quotedThen(between: () -> Unit) {
        start()
        pump.finish()
        handle(request("check", "c1", "bolusId" to "p1"))
        handle(request("quote", "q2", "carbs" to 40))
        assertEquals(504, last("quote")["units"])
        between()
    }
    /** Sent now by the bolus layer's own clock, which [nowMs] can be ahead of. */
    private fun finish(id: String, units: Int, line: Int): List<Any?> {
        handle(request("bolus", id, "sentAt" to (System.currentTimeMillis() / 1000).toInt(), "units" to units, "carbs" to 40, "kind" to "finish", "preBolusId" to "p1", "preBolus" to line))
        return listOf("outcome", "gone").map(last("result")::get)
    }

    @Test fun `a Finish quoted before a suggestion is not sent once the 30 minutes ran out either`() {
        quotedThen {
            nowMs += 30 * 60_000L
            book.open = book.open!!.copy(suggested = mapOf("s1" to SuggestedBolus(20)))
        }
        assertNull(preBoluses.waiting())
        assertEquals(listOf("notSent", true), finish("f1", 504, 60))
        assertEquals(1, pump.boluses.size)
    }

    @Test fun `nor once the app started again, until it is quoted anew`() {
        quotedThen {
            book.open = book.open!!.copy(suggested = mapOf("s1" to SuggestedBolus(20)))
            openLink()
        }
        assertEquals(listOf("notSent", true), finish("f1", 504, 60))
        assertEquals(1, pump.boluses.size)
        handle(request("quote", "q3", "carbs" to 40))
        assertEquals(484, last("quote")["units"])
        assertEquals(listOf("sent", null), finish("f2", 484, 80))
    }

    @Test fun `nor once both`() {
        quotedThen {
            nowMs += 30 * 60_000L
            book.open = book.open!!.copy(suggested = mapOf("s1" to SuggestedBolus(20)))
            openLink()
        }
        assertEquals(listOf("notSent", true), finish("f1", 504, 60))
        assertEquals(1, pump.boluses.size)
    }

    /** A Finish from before the last quote, late on its way: that quote is not the one it is from. */
    @Test fun `nor when a newer quote came first`() {
        quotedThen { book.open = book.open!!.copy(suggested = mapOf("s1" to SuggestedBolus(20))) }
        nowMs += 10_000
        handle(request("quote", "q3", "carbs" to 40))
        assertEquals(listOf("notSent", true), finish("f1", 504, 60))
        assertEquals(1, pump.boluses.size)
    }

    /** Nothing of it went below target, and it is insulin the dose was worked out without. */
    @Test fun `nor when nothing of the suggestion went below target`() {
        quotedThen { book.open = book.open!!.copy(suggested = mapOf("s1" to SuggestedBolus(0))) }
        assertEquals(listOf("notSent", true), finish("f1", 504, 60))
        assertEquals(1, pump.boluses.size)
    }

    /** The dose was worked out with the pump's insulin on board as it was then. */
    @Test fun `nor when the suggestion was still running as it was quoted`() {
        start()
        pump.finish()
        handle(request("check", "c1", "bolusId" to "p1"))
        book.open = book.open!!.copy(suggested = mapOf("s1" to SuggestedBolus(20, running = true)))
        handle(request("quote", "q2", "carbs" to 40))
        book.open = book.open!!.copy(suggested = mapOf("s1" to SuggestedBolus(20)))
        assertEquals(listOf("notSent", true), finish("f1", 484, 80))
        assertEquals(1, pump.boluses.size)
    }

    /** The pump had not said it had the suggestion; it does as the Finish is about to be sent. */
    @Test fun `nor when the pump says only then that it has the suggestion`() {
        quotedThen {}
        pump.onRead = { book.open = book.open!!.copy(suggested = mapOf("s1" to SuggestedBolus(20))) }
        assertEquals(listOf("notSent", true), finish("f1", 504, 60))
        assertEquals(1, pump.boluses.size)
    }

    @Test fun `with no suggestion since, a Finish is sent after a restart and after the 30 minutes`() {
        quotedThen {
            nowMs += 30 * 60_000L
            openLink()
        }
        assertEquals(listOf("sent", null), finish("f1", 504, 60))
    }

    /** 0.10 U is all there was left to take off, so the lines say less than was put below target. */
    @Test fun `a Finish that took off all the insulin on board left is sent`() {
        start()
        pump.finish()
        handle(request("check", "c1", "bolusId" to "p1"))
        book.open = book.open!!.copy(suggested = mapOf("s1" to SuggestedBolus(20)))
        pump.onBoardMilliunits = 100
        handle(request("quote", "q2", "carbs" to 40))
        val quote = last("quote")
        assertEquals(10, quote["preBolus"])
        assertEquals(listOf("sent", null), finish("f1", quote["units"] as Int, 10))
    }

    @Test fun `the Finish the pump takes ends the pre-bolus`() {
        start()
        pump.finish()
        handle(request("check", "c1", "bolusId" to "p1"))
        handle(request("bolus", "f1", "units" to 504, "carbs" to 40, "kind" to "finish", "preBolusId" to "p1", "preBolus" to 60))
        assertEquals("sent", last("result")["outcome"])
        assertEquals("finish p1 504 40 60", book.lines.last())
        assertNull(preBolusInState())
    }

    @Test fun `the X ends it and Undo brings it back, each with the state and no answer`() {
        start()
        val results = sent.count { it["type"] == "result" }
        handle(request("endPreBolus", "e1", "preBolusId" to "p1"))
        assertNull(preBolusInState())
        handle(request("undoEndPreBolus", "u1", "preBolusId" to "p1"))
        assertEquals("p1", preBolusInState()!!["id"])
        assertEquals(results, sent.count { it["type"] == "result" })
        assertEquals(listOf("start p1 124 80 60", "end p1", "undo p1"), book.lines)
    }

    @Test fun `a pre-bolus started on the phone is a change the watch is sent`() {
        runBlocking { link.sendState() }
        assertFalse(link.changed())
        book.started("p9", nowMs, 124, 80, 60)
        assertTrue(link.changed())
        runBlocking { link.sendState() }
        assertEquals("p9", preBolusInState()!!["id"])
    }

    @Test fun `thirty minutes after it was sent it is gone from the state`() {
        start()
        nowMs += 30 * 60_000L
        assertTrue(link.changed())
        runBlocking { link.sendState() }
        assertNull(preBolusInState())
    }

    @Test fun `with no reading a pre-bolus has no quote`() {
        val stale = object : GlucoseFeed by feed {
            override fun latest() = reading.copy(timeMs = nowMs - 40 * 60_000)
        }
        link = WatchLink({ sent += it }, { requests }, quotes, stale, pump, preBoluses, clockMs = { nowMs })
        handle(request("quote", "q1", "carbs" to 0, "kind" to "preBolus"))
        assertTrue(sent.none { it["type"] == "quote" })
    }
}
