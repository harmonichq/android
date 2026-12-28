package com.harmonichq.data

import com.harmonichq.data.PreBolusRecord.Line
import com.harmonichq.ui.day.Bolus
import com.harmonichq.ui.day.DayAnswer
import com.harmonichq.ui.day.Timeline
import com.harmonichq.clock.PumpClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Which pre-bolus is pending, when it lapses, and how Day names it. Made-up times and doses. */
class PreBolusRecordTest {
    private val zone = ZoneId.of("America/Phoenix")
    private val clock = PumpClock.unmeasured(zone)
    private val sent = LocalDateTime.of(2026, 5, 25, 12, 54).atZone(zone).toInstant().toEpochMilli()
    private val min = 60_000L
    private val start = Line("start", "p1", sent, 308, 80, 88)

    @Test fun aStartIsPendingForThirtyMinutes() {
        assertEquals("p1", PreBolusRecord.pending(listOf(start), sent + 29 * min)?.id)
        assertNull(PreBolusRecord.pending(listOf(start), sent + 30 * min))
    }

    @Test fun itLapsesOnceAtThirtyMinutes() {
        assertEquals(emptyList<Line>(), PreBolusRecord.lapsed(listOf(start), sent + 29 * min))
        val lapsed = PreBolusRecord.lapsed(listOf(start), sent + 45 * min)
        assertEquals(listOf(Line("lapsed", "p1", sent + 30 * min)), lapsed)
        assertEquals(emptyList<Line>(), PreBolusRecord.lapsed(listOf(start) + lapsed, sent + 50 * min))
    }

    @Test fun xEndsItAndUndoBringsItBack() {
        val ended = listOf(start, Line("ended", "p1", sent + 5 * min))
        assertNull(PreBolusRecord.pending(ended, sent + 6 * min))
        assertEquals(emptyList<Line>(), PreBolusRecord.lapsed(ended, sent + 45 * min))
        assertEquals("p1", PreBolusRecord.pending(ended + Line("undone", "p1", sent + 5 * min), sent + 6 * min)?.id)
    }

    @Test fun finishEndsIt() {
        assertNull(PreBolusRecord.pending(listOf(start, Line("finish", "p1", sent + 18 * min, 362, 45, 88, minutes = 18)), sent + 19 * min))
    }

    @Test fun aLineSurvivesTheFile() {
        val finish = Line("finish", "p1", sent + 18 * min, 362, carbs = 45, preBolusLine = 88, minutes = 18)
        val suggested = Line("suggested", "p1", sent + 7 * min, 30, belowTarget = 18, bolusId = "b2")
        assertEquals(suggested, PreBolusRecord.parse(org.json.JSONObject(PreBolusRecord.json(suggested).toString())))
        assertEquals("and leaves the pre-bolus pending", "p1", PreBolusRecord.pending(listOf(start, suggested), sent + 8 * min)?.id)
        assertEquals(listOf(start, finish), listOf(start, finish).map { PreBolusRecord.parse(org.json.JSONObject(PreBolusRecord.json(it).toString())) })
    }

    @Test fun dayMarksThePreBolusWithTheMinutesToItsMeal() {
        val day = DayAnswer(
            LocalDate.of(2026, 5, 25),
            Timeline(emptyList(), listOf(
                Bolus(LocalDateTime.of(2026, 5, 25, 12, 55), 3.08, null, 212.0, false),
                Bolus(LocalDateTime.of(2026, 5, 25, 13, 12), 3.62, 45.0, 96.0, false),
                Bolus(LocalDateTime.of(2026, 5, 25, 15, 0), 3.08, null, null, false),
            ), emptyList(), emptyList(), emptyList(), null),
            emptyList(), emptyList(),
        )
        val finished = listOf(start, Line("finish", "p1", sent + 18 * min, 362, carbs = 45, preBolusLine = 88, minutes = 18))
        assertEquals(listOf(true to 18, false to null, false to null), PreBolusRecord.mark(day, finished, clock, Instant.ofEpochMilli(sent + 3_600_000)).timeline.boluses.map { it.preBolus to it.minutes })
        assertEquals(true to null, PreBolusRecord.mark(day, listOf(start), clock, Instant.ofEpochMilli(sent + 3_600_000)).timeline.boluses.first().let { it.preBolus to it.minutes })
    }

    /** The phone asked a pump on UTC-7 for its time every five minutes, changing zone at [change] (#181). */
    private fun moved(change: Instant, to: ZoneId): PumpClock {
        val pump = { at: Instant -> at.epochSecond - 7 * 3600 - 1199145600L }
        fun PumpClock.ask(minutes: LongProgression) = minutes.fold(this) { c, m -> change.plusSeconds(60 * m).let { c.measured(pump(it), it) } }
        return PumpClock.decode(to, clock.ask(-600L..-2 step 5).encode()).ask(3L..63 step 5)
    }

    /** F24, as for a suggestion. */
    @Test fun aPreBolusKeepsItsNameAfterAMove() {
        val day = DayAnswer(
            LocalDate.of(2026, 5, 25),
            Timeline(emptyList(), listOf(Bolus(LocalDateTime.of(2026, 5, 25, 12, 55), 3.08, null, 212.0, false)), emptyList(), emptyList(), emptyList(), null),
            emptyList(), emptyList(),
        )
        val change = Instant.ofEpochMilli(sent + 30 * min)
        for (to in listOf("America/New_York", "Pacific/Honolulu"))
            assertEquals(to, true, PreBolusRecord.mark(day, listOf(start), moved(change, ZoneId.of(to)), change.plusSeconds(3700)).timeline.boluses.single().preBolus)
    }
}
