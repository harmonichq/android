package com.harmonichq.watch

import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.BolusQuotes
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.Later
import com.harmonichq.bolus.LoggedCarbs
import com.harmonichq.bolus.PreBolusBook
import com.harmonichq.bolus.PreBoluses
import com.harmonichq.bolus.Quote
import com.harmonichq.bolus.WaitingPreBolus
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

/**
 * What Harmonic suggests, on the watch (#316, garmin `docs/system-spec.md`): shown in the state, and acted on
 * only while it stands. The bolus layer is the real one over a fake pump; every reading and dose is made up.
 */
@RunWith(RobolectricTestRunner::class)
class WatchAdviceTest {
    @get:Rule val tmp = TemporaryFolder()

    private val pump = FakePump()
    private val sent = java.util.Collections.synchronizedList(mutableListOf<Map<String, Any>>())
    private val nowMs = System.currentTimeMillis()
    private val readMs = nowMs - 2 * 60_000
    private var reading = GlucoseReading(readMs, 160, Trend.FLAT)
    private val feed = object : GlucoseFeed {
        override fun latest() = reading
        override fun since(sinceMs: Long) = listOf(reading)
        override val changes = MutableStateFlow<GlucoseReading?>(null)
    }

    /** 1 U per 10 g, 1 U per 50 mg/dL either side of 110, with 0.40 U on board. */
    private val quotes = BolusQuotes { carbs, bg ->
        val correction = bg?.let { (it - 110) / 50.0 } ?: 0.0
        val onBoard = if (bg == null) 0.0 else 0.4
        Quote.of(carbs, bg, total = carbs / 10.0 + correction - onBoard, fromCarbs = carbs / 10.0, fromBloodSugar = correction, carbRatio = 10_000, target = 110, correctionFactor = 50)
    }

    private val advice = FakeAdvice { requests }

    private var waiting: WaitingPreBolus? = null
    private val book = object : PreBolusBook {
        override fun waiting(nowMs: Long) = waiting
        override fun find(id: String) = waiting?.takeIf { it.id == id }
        override fun started(id: String, t: Long, hundredths: Int, target: Int, belowTarget: Int) {}
        override fun finished(preBolusId: String, t: Long, hundredths: Int, carbs: Int, preBolusLine: Int) {}
        override fun ended(id: String, t: Long) {}
        override fun undone(id: String, t: Long) {}
    }

    private lateinit var requests: BolusRequests
    private lateinit var link: WatchLink

    @Before fun setUp() {
        requests = BolusRequests.open(tmp.newFolder(), pump)
        pump.phone = requests
        link = WatchLink({ sent += it }, { requests }, quotes, feed, pump, PreBoluses(book, target = { 80 }), advice = advice)
    }

    private val at = (readMs / 1000).toInt()
    private fun suggested(id: String = "s1") = WatchSuggestion(id, "run1", 30, 64, 142, 110, readMs, quiet = false)
    private fun needed(id: String = "n1") = WatchCarbsNeeded(id, "run2", 5, 20, 58, readMs)
    private fun handle(type: String, id: String, vararg fields: Pair<String, Any>, sentAt: Long = System.currentTimeMillis() / 1000) =
        runBlocking { link.handle(hashMapOf<Any, Any>("v" to 2, "type" to type, "id" to id, "sentAt" to sentAt.toInt()).apply { putAll(fields) }) }
    private fun last(type: String) = synchronized(sent) { sent.last { it["type"] == type } }
    private fun gone(id: String, outcome: String) = mapOf("v" to 2, "type" to "result", "id" to id, "outcome" to outcome, "gone" to true)

    @Test fun `the state shows what Harmonic works out`() {
        advice.forecast = WatchForecast(readMs, listOf(158, 150, 142, 145), 142, readMs + 15 * 60_000)
        advice.carbsOnBoard = WatchCarbsOnBoard(12, readMs)
        advice.suggestion = suggested()
        handle("refresh", "r1")
        val s = last("state")
        assertEquals(2, s["features"])
        assertEquals(mapOf("at" to at, "line" to listOf(158, 150, 142, 145), "lowest" to 142, "lowestAt" to at + 900), s["forecast"])
        assertEquals(mapOf("grams" to 12, "at" to at), s["carbsOnBoard"])
        assertEquals(mapOf("id" to "s1", "run" to "run1", "units" to 30, "needed" to 64, "lowest" to 142, "target" to 110, "at" to at, "quiet" to false), s["suggestion"])
        assertFalse(s.containsKey("carbsNeeded"))

        advice.carbsNeeded = needed()
        handle("refresh", "r2")
        assertEquals(mapOf("id" to "n1", "run" to "run2", "grams" to 5, "lowIn" to 20, "lowest" to 58, "at" to at), last("state")["carbsNeeded"])
        assertFalse("Carbs needed comes first, as on Now", last("state").containsKey("suggestion"))
    }

    @Test fun `with nothing worked out the state has none of it`() {
        handle("refresh", "r1")
        assertTrue(listOf("forecast", "carbsOnBoard", "suggestion", "carbsNeeded").none(last("state")::containsKey))
    }

    /** #399: down to that one's own target. */
    @Test fun `while a pre-bolus waits the forecast and the suggestion are there, and it can be delivered`() {
        advice.forecast = WatchForecast(readMs, listOf(158), 158, readMs)
        advice.suggestion = suggested().copy(target = 80)
        waiting = WaitingPreBolus("p1", nowMs, 100, 80, 60)
        assertTrue(link.askedChanged())
        handle("refresh", "r1")
        val state = last("state")
        assertEquals(80, (state["suggestion"] as Map<*, *>)["target"])
        assertTrue(listOf("forecast", "preBolus").all(state::containsKey))
        handle("deliver", "d1", "suggestionId" to "s1", "units" to 30)
        assertEquals("sent", last("result")["outcome"])
        assertEquals(300L, pump.boluses.single().totalVolume)
    }

    @Test fun `an extended bolus is written down with its later part`() {
        handle("quote", "q1", "carbs" to 24)
        handle("bolus", "b1", "units" to 300, "carbs" to 24, "later" to 150, "minutes" to 90)
        assertEquals(Later(150, 90), advice.boluses.single().later)
    }

    @Test fun `a bolus from the watch's panel is written down once with the quote it came from`() {
        fun bolus(id: String, units: Int, carbs: Int = 24) {
            repeat(2) { handle("bolus", id, "units" to units, "carbs" to carbs) }
            pump.finish()
            handle("check", "c$id", "bolusId" to id)
        }
        bolus("b0", 300)
        assertTrue("nothing was worked out for it", advice.boluses.isEmpty())
        handle("quote", "q1", "carbs" to 24)
        val (units, off) = last("quote").let { it["units"] as Int to (it["off"] as Map<*, *>)["units"] as Int }
        bolus("b1", units); bolus("b2", off); bolus("b3", units + 50); bolus("b4", units, carbs = 30)
        assertEquals(listOf(Triple(units, units, true), Triple(off, off, false), Triple(units + 50, units, true)),
            advice.boluses.map { Triple(it.hundredths, it.offered, it.correction) })
        assertEquals(setOf(24 to off), advice.boluses.map { it.quote.carbs to it.quote.forCarbs }.toSet())
        assertEquals(listOf("b1", "b2", "b3"), advice.boluses.map { it.answer.id })
        assertEquals(setOf(WatchBolusKind.BOLUS), advice.boluses.map { it.kind }.toSet())

        handle("quote", "q2", "carbs" to 0, "kind" to "preBolus")
        val start = last("quote")
        handle("bolus", "p1", "units" to start["units"]!!, "carbs" to 0, "kind" to "preBolus", "target" to start["target"]!!, "belowTarget" to start["belowTarget"]!!)
        assertEquals(WatchBolusKind.PRE_BOLUS to start["units"], advice.boluses.last().let { it.kind to it.offered })
        pump.finish()
        handle("check", "cp1", "bolusId" to "p1")

        // Its Finish, with Correction off.
        waiting = WaitingPreBolus("p1", nowMs, start["units"] as Int, 80, start["belowTarget"] as Int)
        handle("quote", "q3", "carbs" to 24)
        val finish = last("quote")["off"] as Map<*, *>
        handle("bolus", "f1", "units" to finish["units"]!!, "carbs" to 24, "kind" to "finish", "preBolusId" to "p1", "preBolus" to finish["preBolus"]!!)
        assertEquals(listOf<Any?>(WatchBolusKind.FINISH, finish["units"], false), advice.boluses.last().run { listOf(kind, offered, correction) })
    }

    @Test fun `Deliver sends the suggestion once, however often it is asked`() {
        advice.suggestion = suggested()
        repeat(2) {
            handle("deliver", "d1", "suggestionId" to "s1", "units" to 30)
            assertEquals(mapOf("v" to 2, "type" to "result", "id" to "d1", "outcome" to "sent", "carbs" to 0), last("result"))
        }
        assertEquals(300L, pump.boluses.single().totalVolume)
        assertEquals("d1", (last("state")["bolus"] as Map<*, *>)["id"])
    }

    @Test fun `Deliver sends the dose he set on the watch`() {
        advice.suggestion = suggested()
        handle("deliver", "d1", "suggestionId" to "s1", "units" to 40)
        assertEquals(400L, pump.boluses.single().totalVolume)
    }

    @Test fun `Deliver on one that was replaced or is over sends nothing, and says it is gone`() {
        advice.suggestion = suggested("s2")
        handle("deliver", "d1", "suggestionId" to "s1", "units" to 30)
        assertEquals(gone("d1", "notSent"), last("result"))
        // The same request again, even once its suggestion is back.
        advice.suggestion = suggested("s1")
        handle("deliver", "d1", "suggestionId" to "s1", "units" to 30)
        assertEquals(gone("d1", "notSent"), last("result"))
        advice.suggestion = null
        handle("deliver", "d2", "suggestionId" to "s1", "units" to 30)
        assertEquals(gone("d2", "notSent"), last("result"))
        assertTrue(pump.boluses.isEmpty())
    }

    @Test fun `a late Deliver sends nothing`() {
        advice.suggestion = suggested()
        handle("deliver", "d1", "suggestionId" to "s1", "units" to 30, sentAt = System.currentTimeMillis() / 1000 - 61)
        assertEquals("notSent", last("result")["outcome"])
        assertTrue(pump.boluses.isEmpty())
    }

    @Test fun `Carbs needed is logged once, at the grams he set, while it stands`() {
        advice.carbsNeeded = needed()
        val sentAt = System.currentTimeMillis() / 1000
        repeat(2) {
            handle("logNeeded", "k1", "carbsNeededId" to "n1", "grams" to 8, sentAt = sentAt)
            assertEquals(mapOf("v" to 2, "type" to "result", "id" to "k1", "outcome" to "logged"), last("result"))
        }
        assertEquals(listOf(LoggedCarbs("k1", sentAt, 8)), advice.logged)

        advice.carbsNeeded = needed("n2")
        handle("logNeeded", "k2", "carbsNeededId" to "n1", "grams" to 5)
        assertEquals(gone("k2", "notLogged"), last("result"))
        handle("logNeeded", "k3", "carbsNeededId" to "n2", "grams" to 5, sentAt = sentAt - 61)
        assertEquals("notLogged", last("result")["outcome"])
        assertEquals(1, advice.logged.size)
    }

    @Test fun `Log carbs from the watch goes to the carb log once`() {
        repeat(2) { handle("carbs", "k1", "grams" to 20) }
        assertEquals(listOf("k1" to 20), advice.logged.map { it.id to it.grams })
    }

    @Test fun `his candies are in the state, the default first, and nothing is when there are none`() {
        handle("refresh", "h1")
        assertFalse(last("state").containsKey("candies"))
        advice.candies = listOf(WatchCandy("sk", "Skittles", 900), WatchCandy("st", "Starburst", 4000))
        handle("refresh", "h2")
        assertEquals(listOf(listOf("sk", "Skittles", 900), listOf("st", "Starburst", 4000)), last("state")["candies"])
    }

    @Test fun `a count of candy is logged once as the grams the watch showed`() {
        repeat(2) { handle("carbs", "k1", "grams" to 11, "candy" to "sk", "count" to 12) }
        handle("carbs", "k2", "grams" to 20)
        assertEquals(listOf("k1" to 11, "k2" to 20), advice.logged.map { it.id to it.grams })
        assertEquals(listOf("sk" to 12, null to null), advice.had)
    }

    @Test fun `Dismiss takes it out of the state`() {
        advice.carbsNeeded = needed()
        handle("dismiss", "x1", "carbsNeededId" to "n1")
        assertFalse(last("state").containsKey("carbsNeeded"))
        advice.suggestion = suggested()
        handle("dismiss", "x2", "suggestionId" to "s0")
        assertTrue("another's id dismisses nothing", last("state").containsKey("suggestion"))
        handle("dismiss", "x3", "suggestionId" to "s1")
        assertFalse(last("state").containsKey("suggestion"))
        advice.suggestion = suggested("s2")
        handle("dismiss", "x4", "suggestionId" to "s1", "run" to "run1")
        assertFalse("a new reading as he taps does not undo it", last("state").containsKey("suggestion"))
    }

    @Test fun `a suggestion that comes or goes is told to a closed watch app`() {
        runBlocking { link.sendState() }
        assertFalse(link.askedChanged())
        advice.suggestion = suggested()
        assertTrue(link.askedChanged())
        runBlocking { link.sendState() }
        assertFalse(link.askedChanged())
        advice.suggestion = null
        assertTrue(link.askedChanged())
    }

    @Test fun `only a watch app that says so posts its own notifications`() {
        handle("refresh", "r1")
        assertEquals("an older watch app and the data field say nothing", emptyList<String>(), advice.said)
        handle("refresh", "r2", "posts" to true)
        handle("posted", "o1", "run" to "run1")
        handle("refresh", "r3", "posts" to false)
        assertEquals(listOf("posts true", "posted run1", "posts false"), advice.said)
    }

    @Test fun `a quote says what the dose is made of, and the dose with Correction off`() {
        // 45 g is 4.50 U; 160 adds 1.00 U, less 0.40 U on board.
        handle("quote", "q1", "carbs" to 45)
        assertEquals(
            mapOf("v" to 2, "type" to "quote", "id" to "q1", "units" to 510, "carbs" to 45, "forCarbs" to 450, "correction" to 60, "reading" to 160, "readingAt" to at, "off" to mapOf("units" to 450)),
            last("quote"),
        )
    }

    @Test fun `below 70 the quote says how much Correction off leaves on`() {
        // 60 takes 1.00 U off, and on board 0.40 U.
        reading = GlucoseReading(readMs, 60, Trend.FLAT)
        handle("quote", "q1", "carbs" to 45)
        assertEquals(310, last("quote")["units"])
        assertEquals(-140, last("quote")["correction"])
        assertEquals(mapOf("units" to 450, "notTakenOff" to 140), last("quote")["off"])
        handle("quote", "q2", "carbs" to 0)
        assertEquals("nothing left on, nothing to warn of", mapOf("units" to 0), last("quote")["off"])
    }

    @Test fun `Dexcom's LOW is worked out as 40, as on the phone`() {
        reading = GlucoseReading(readMs, null, null, Bound.BELOW)
        handle("quote", "q1", "carbs" to 45)
        assertEquals(40, last("quote")["reading"])
        assertEquals(270, last("quote")["units"])
    }

    @Test fun `with no reading the quote is for the carbs alone, with no correction to turn off`() {
        reading = GlucoseReading(nowMs - 31 * 60_000, 160, Trend.FLAT)
        handle("quote", "q1", "carbs" to 45)
        assertEquals(mapOf("v" to 2, "type" to "quote", "id" to "q1", "units" to 450, "carbs" to 45, "forCarbs" to 450), last("quote"))
    }

    @Test fun `a Finish takes its pre-bolus off with Correction on or off`() {
        waiting = WaitingPreBolus("p1", nowMs, 100, 80, 60)
        handle("quote", "q1", "carbs" to 45)
        assertEquals(450, last("quote")["units"])
        assertEquals(60, last("quote")["preBolus"])
        assertEquals(mapOf("units" to 390, "preBolus" to 60), last("quote")["off"])
    }

    @Test fun `a typed dose over the pump's largest is not sent`() {
        handle("bolus", "b1", "units" to 2_501, "carbs" to 0)
        assertEquals("notSent", last("result")["outcome"])
        assertTrue(pump.boluses.isEmpty())
        handle("bolus", "b2", "units" to 2_500, "carbs" to 0)
        assertEquals("sent", last("result")["outcome"])
    }

    @Test fun `with the bolus layer off nothing is sent or logged, and it may be tried again`() {
        link = WatchLink({ sent += it }, { null }, quotes, feed, pump, advice = advice)
        advice.suggestion = suggested()
        handle("deliver", "d1", "suggestionId" to "s1", "units" to 30)
        assertEquals("notSent", last("result")["outcome"])
        assertNull(last("result")["gone"])
    }
}

/** What the phone suggests, as each test sets it; what it is told goes in [logged] and [said]. */
internal class FakeAdvice(private val requests: () -> BolusRequests) : WatchAdvice {
    override var forecast: WatchForecast? = null
    override var carbsOnBoard: WatchCarbsOnBoard? = null
    override var suggestion: WatchSuggestion? = null
    override var carbsNeeded: WatchCarbsNeeded? = null
    val logged = mutableListOf<LoggedCarbs>()
    val said = mutableListOf<String>()
    override fun look() {}
    override suspend fun deliver(id: String, sentAt: Long, suggestionId: String, hundredths: Int): Answer? {
        suggestion = null
        return requests().bolus(id, sentAt, hundredths, 0)
    }
    override suspend fun dismissSuggestion(id: String, run: String?) { if (suggestion?.run { this.id == id || this.run == run } == true) suggestion = null }
    override suspend fun dismissCarbs(id: String, run: String?) { if (carbsNeeded?.run { this.id == id || this.run == run } == true) carbsNeeded = null }
    val boluses = mutableListOf<WatchBolus>()
    override fun sent(bolus: WatchBolus) { boluses += bolus }
    override var candies = emptyList<WatchCandy>()
    val had = mutableListOf<Pair<String?, Int?>>()
    /** Whether each is to go in his food diary. */
    val diary = mutableListOf<Boolean>()
    override suspend fun logged(carbs: LoggedCarbs, candy: String?, count: Int?, inDiary: Boolean) { logged += carbs; had += candy to count; diary += !inDiary }
    override fun posts(on: Boolean) { said += "posts $on" }
    override fun posted(run: String) { said += "posted $run" }
}
