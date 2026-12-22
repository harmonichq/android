package com.harmonichq.oref

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.Instant

/** The newest reading and its changes, worked by hand on made-up readings, and against what oref0's own file gave. */
class GlucoseStatusTest {
    private val now = Instant.parse("2026-03-10T22:00:00Z")

    /** Readings given as seconds before now, and mg/dL. */
    private fun readings(vararg r: Pair<Int, Double>) = r.map { (ago, mgdl) -> Glucose(now.minusSeconds(ago.toLong()), mgdl) }

    private fun five(vararg newestFirst: Double) = readings(*newestFirst.mapIndexed { i, v -> i * 300 to v }.toTypedArray())

    private fun status(glucose: Double, delta: Double, short: Double, long: Double, secondsAgo: Long = 0) =
        GlucoseStatus(glucose, delta, short, long, now.minusSeconds(secondsAgo))

    private val steady = five(*DoubleArray(10) { 150.0 })
    /** 2 mg/dL a reading, then 5 and 8. */
    private val rising = five(173.0, 165.0, 160.0, 158.0, 156.0, 154.0, 152.0, 150.0, 148.0)
    private val gap = readings(0 to 180.0, 1200 to 160.0, 1500 to 155.0)
    private val minuteApart = readings(0 to 182.0, 60 to 180.0, 360 to 170.0)

    @Test
    fun steadyGlucoseHasNoChange() = assertEquals(status(150.0, 0.0, 0.0, 0.0), GlucoseStatus.of(steady))

    @Test
    fun aRiseIsAveragedOverEachWindow() {
        // Per five minutes since each older reading. 5, 10, 15 minutes: 8, 13/2, 15/3.
        // 20 to 40 minutes: 17/4, 19/5, 21/6, 23/7, 25/8.
        val long = Math.round((17 / 4.0 + 19 / 5.0 + 21 / 6.0 + 23 / 7.0 + 25 / 8.0) / 5 * 100) / 100.0
        assertEquals(status(173.0, 8.0, 6.5, long), GlucoseStatus.of(rising))
    }

    /** Nothing 5 to 15 minutes before: those changes are 0, not the change across the gap. */
    @Test
    fun aGapLeavesItsWindowsAtZero() = assertEquals(status(180.0, 0.0, 0.0, 5.0), GlucoseStatus.of(gap))

    /** The mean of 182 and 180, taken half a minute ago; 5.5 minutes before that rounds to 6. */
    @Test
    fun twoReadingsAMinuteApartAreAveraged() =
        assertEquals(status(181.0, 9.17, 9.17, 0.0, secondsAgo = 30), GlucoseStatus.of(minuteApart))

    @Test
    fun fewerThanThreeReadings() {
        assertNull(GlucoseStatus.of(emptyList()))
        assertEquals(status(150.0, 0.0, 0.0, 0.0), GlucoseStatus.of(five(150.0)))
        assertEquals(status(150.0, -4.0, -4.0, 0.0), GlucoseStatus.of(five(150.0, 154.0)))
    }

    /** The windows are of whole minutes, rounded: 2 is averaged, 3 to 7 is the 5-minute change, up to 17 short, 18 to 42 long. */
    @Test
    fun theWindowsEdges() {
        fun at(seconds: Int) = GlucoseStatus.of(readings(0 to 200.0, seconds to 190.0))!!.let { s -> listOf(s.delta, s.shortAvgDelta, s.longAvgDelta).map { it != 0.0 } }
        assertEquals(listOf(false, false, false), at(149))
        assertEquals(listOf(true, true, false), at(150))
        assertEquals(listOf(true, true, false), at(449))
        assertEquals(listOf(false, true, false), at(450))
        assertEquals(listOf(false, true, false), at(1049))
        assertEquals(listOf(false, false, true), at(1050))
        assertEquals(listOf(false, false, true), at(2549))
        assertEquals(listOf(false, false, false), at(2550))
    }

    /** An older sensor-error value says nothing about the change; the newest is given as it is. */
    @Test
    fun anOlderThirtyEightIsSkipped() {
        assertEquals(status(150.0, 0.0, 2.0, 0.0), GlucoseStatus.of(five(150.0, 38.0, 146.0)))
        assertEquals(38.0, GlucoseStatus.of(five(38.0, 150.0))!!.glucose, 0.0)
    }

    /** Each is what oref0 v0.7.1's `glucose-get-last.js` gave, called by itself: in oref0's whole run its meal step can change the newest reading first. */
    @Test
    fun itIsWhatOref0sOwnFileSays() = runBlocking {
        val wobbling = (0 until 60).map { Glucose(now.minusSeconds(it * 290L + it * 13 % 40), 160.0 + it * 7 % 23) }
        val runtime = Oref0Runtime.start()
        for ((readings, theirs) in listOf(
            steady to status(150.0, 0.0, 0.0, 0.0),
            rising to status(173.0, 8.0, 6.5, 3.59),
            gap to status(180.0, 0.0, 0.0, 5.0),
            minuteApart to status(181.0, 9.17, 9.17, 0.0, secondsAgo = 30),
            five(150.0) to status(150.0, 0.0, 0.0, 0.0),
            five(150.0, 154.0) to status(150.0, -4.0, -4.0, 0.0),
            five(38.0, 150.0) to status(38.0, -112.0, -112.0, 0.0),
            five(150.0, 38.0, 146.0) to status(150.0, 0.0, 2.0, 0.0),
            wobbling to status(160.0, -7.0, -7.0, -1.71),
            rising.reversed() to status(173.0, 8.0, 6.5, 3.59),
        )) {
            val list = readings.sortedByDescending { it.time }.joinToString(",", "[", "]") { "{date:${it.time.toEpochMilli()},glucose:${it.mgdl}}" }
            val live = Json.parse(runtime.eval("JSON.stringify(__require('harmonic-oref/main.js', '../oref0/lib/glucose-get-last')($list))"))
            fun v(name: String) = live.get(name).asDouble
            assertEquals(theirs, GlucoseStatus(v("glucose"), v("delta"), v("short_avgdelta"), v("long_avgdelta"), Instant.ofEpochMilli(v("date").toLong())))
            val ours = GlucoseStatus.of(readings)!!
            assertEquals(theirs.glucose, ours.glucose, 0.01)
            assertEquals(theirs.delta, ours.delta, 0.01)
            assertEquals(theirs.shortAvgDelta, ours.shortAvgDelta, 0.01)
            assertEquals(theirs.longAvgDelta, ours.longAvgDelta, 0.01)
            assertEquals(theirs.time.toEpochMilli().toDouble(), ours.time.toEpochMilli().toDouble(), 1.0)
        }
        runtime.close()
    }
}
