package com.harmonichq.data

import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class GlucoseSyncTest {
    private val minute = 60_000L
    private val stored = mutableListOf<GlucoseReading>()
    private var nowMs = 0L
    private val written = mutableListOf<String>()
    private val sync = GlucoseSync()

    private fun reading(atMin: Long, mgdl: Int = 120, arrivedMin: Long = atMin) =
        GlucoseReading(atMin * minute, mgdl, Trend.FLAT, arrivedMs = arrivedMin * minute)

    private fun pass(throughMs: Long) = sync.pass(
        throughMs,
        since = { from -> stored.filter { it.timeMs in from..nowMs }.sortedBy { it.timeMs } },
        wallClock = { "t${it / minute}" },
        write = { written += it },
    )

    private fun rows(json: String) = JSONArray(json).let { a ->
        (0 until a.length()).map { a.getJSONObject(it).let { r -> r.getString("t") to r.getInt("mgdl") } }
    }

    @Test
    fun theFirstPassWritesTheLastHalfHour() {
        stored += listOf(reading(100), reading(105), reading(110))
        nowMs = 111 * minute
        assertEquals(110 * minute, pass(110 * minute))
        assertEquals(1, written.size)
        assertEquals(listOf("t100" to 120, "t105" to 120, "t110" to 120), rows(written.last()))
    }

    @Test
    fun aPassWithNothingNewWritesNothing() {
        stored += listOf(reading(100), reading(105))
        nowMs = 106 * minute
        val through = pass(0)
        nowMs = 111 * minute
        assertEquals(through, pass(through))
        assertEquals(1, written.size)
    }

    @Test
    fun aNewReadingWritesTheWindowAgain() {
        stored += listOf(reading(100), reading(105))
        nowMs = 106 * minute
        val through = pass(0)
        stored += reading(110)
        nowMs = 111 * minute
        assertEquals(110 * minute, pass(through))
        assertEquals(listOf("t100" to 120, "t105" to 120, "t110" to 120), rows(written.last()))
    }

    @Test
    fun aReadingFilledInBehindTheNewestIsWritten() {
        stored += listOf(reading(100), reading(110))
        nowMs = 111 * minute
        val through = pass(0)
        // Share sends the missed 105 later, behind the newest reading.
        stored += reading(105, mgdl = 130, arrivedMin = 114)
        nowMs = 116 * minute
        assertEquals(through, pass(through))
        assertEquals(2, written.size)
        assertEquals(listOf("t100" to 120, "t105" to 130, "t110" to 120), rows(written.last()))
    }

    @Test
    fun aReadingAheadOfThePhonesClockIsWrittenOnceTheClockReachesIt() {
        // Dexcom's clock runs a little ahead: 110 is stored at 109.5 but served only from 110.
        stored += listOf(reading(105, arrivedMin = 109), reading(110, arrivedMin = 109))
        nowMs = 109 * minute + 30_000
        val through = pass(0)
        nowMs = 111 * minute
        assertEquals(110 * minute, pass(through))
        assertEquals(2, written.size)
    }

    @Test
    fun afterForgetTheNextPassWritesAgain() {
        stored += listOf(reading(100), reading(105))
        nowMs = 106 * minute
        val through = pass(0)
        sync.forget()
        pass(through)
        assertEquals(2, written.size)
    }

    @Test
    fun aFailedWriteIsTriedAgain() {
        stored += reading(100)
        nowMs = 101 * minute
        var fail = true
        val failing = { json: String -> if (fail) throw IllegalStateException("engine") else written += json }
        runCatching { sync.pass(0, { from -> stored.filter { it.timeMs >= from } }, { "t${it / minute}" }, failing) }
        fail = false
        sync.pass(0, { from -> stored.filter { it.timeMs >= from } }, { "t${it / minute}" }, failing)
        assertEquals(1, written.size)
    }
}
