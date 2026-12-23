package com.harmonichq.data

import com.harmonichq.ui.day.Bolus
import com.harmonichq.ui.day.DayAnswer
import com.harmonichq.ui.day.InsulinTotals
import com.harmonichq.ui.day.Timeline
import com.harmonichq.clock.PumpClock
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Day names a bolus "Suggested" only when it is the amount of a delivered suggestion, given just after it was sent. Made-up times. */
class SuggestionRecordTest {
    private val zone = ZoneId.of("America/Phoenix")
    private val clock = PumpClock.unmeasured(zone)
    private val sent = LocalDateTime.of(2026, 5, 25, 10, 20).atZone(zone).toInstant().toEpochMilli()

    private fun day(vararg b: Bolus, totals: InsulinTotals? = null) = DayAnswer(LocalDate.of(2026, 5, 25), Timeline(emptyList(), b.toList(), emptyList(), emptyList(), emptyList(), totals), emptyList(), emptyList())

    @Test fun theSuggestionsBolusIsMarked() {
        val day = day(
            Bolus(LocalDateTime.of(2026, 5, 25, 10, 21), 0.30, null, null, false),
            Bolus(LocalDateTime.of(2026, 5, 25, 10, 21), 0.45, null, null, false),
            Bolus(LocalDateTime.of(2026, 5, 25, 10, 40), 0.30, null, null, false),
            Bolus(LocalDateTime.of(2026, 5, 25, 10, 21), 0.30, 20.0, null, false),
        )
        val marked = SuggestionRecord.mark(day, listOf(sent to 30), clock, Instant.ofEpochMilli(sent + 3_600_000)).timeline.boluses.map { it.suggested }
        assertEquals(listOf(true, false, false, false), marked)
    }

    @Test fun theSuggestionsUnitsLeaveCorrectionForSuggested() {
        val day = day(
            Bolus(LocalDateTime.of(2026, 5, 25, 10, 21), 0.30, null, null, false),
            Bolus(LocalDateTime.of(2026, 5, 25, 12, 0), 1.10, null, null, false),
            totals = InsulinTotals(basal = 20.0, meal = 10.0, correction = 1.40, controlIqBolus = 2.0, total = 33.40, basalProgrammed = null),
        )
        val totals = SuggestionRecord.mark(day, listOf(sent to 30), clock, Instant.ofEpochMilli(sent + 3_600_000)).timeline.insulinTotals!!
        assertEquals(1.10, totals.correction, 1e-9)
        assertEquals(0.30, totals.suggested, 1e-9)
        assertEquals(33.40, totals.total, 1e-9)
    }

    /** The phone asked a pump on UTC-7 for its time every five minutes, changing zone at [change] (#181). */
    private fun moved(change: Instant, to: ZoneId): PumpClock {
        val pump = { at: Instant -> at.epochSecond - 7 * 3600 - 1199145600L }
        fun PumpClock.ask(minutes: LongProgression) = minutes.fold(this) { c, m -> change.plusSeconds(60 * m).let { c.measured(pump(it), it) } }
        return PumpClock.decode(to, clock.ask(-600L..-2 step 5).encode()).ask(3L..63 step 5)
    }

    /** F24: the bolus keeps the local time it was stored under, and the phone's zone is another by the time Day is opened. */
    @Test fun aSuggestionKeepsItsNameAfterAMove() {
        val day = day(
            Bolus(LocalDateTime.of(2026, 5, 25, 10, 21), 0.30, null, null, false),
            Bolus(LocalDateTime.of(2026, 5, 25, 11, 21), 0.30, null, null, false),
        )
        val change = Instant.ofEpochMilli(sent).plusSeconds(1800)
        for (to in listOf("America/New_York", "Pacific/Honolulu")) {
            val marked = SuggestionRecord.mark(day, listOf(sent to 30), moved(change, ZoneId.of(to)), change.plusSeconds(3700))
            assertEquals(to, listOf(true, false), marked.timeline.boluses.map { it.suggested })
        }
    }

    /** 10:20 in Phoenix is 13:20 in New York: a bolus he worked out himself, of the same amount and stored at 13:20 before he left, is not the suggestion. */
    @Test fun anotherBolusIsNotNamedSuggestedBecauseOfAMove() {
        val change = Instant.ofEpochMilli(sent).plusSeconds(6 * 3600)
        val day = day(Bolus(LocalDateTime.of(2026, 5, 25, 13, 20, 30), 0.30, null, null, false))
        val marked = SuggestionRecord.mark(day, listOf(sent to 30), moved(change, ZoneId.of("America/New_York")), change.plusSeconds(3700))
        assertEquals(listOf(false), marked.timeline.boluses.map { it.suggested })
    }

    /** Half an hour before each daylight-saving change, seen an hour after it. */
    @Test fun aSuggestionKeepsItsNameAcrossDaylightSaving() {
        val pacific = ZoneId.of("America/Los_Angeles")
        for (at in listOf("2026-11-01T09:00:00Z", "2026-03-08T10:00:00Z")) {
            val change = Instant.parse(at)
            val given = change.minusSeconds(1800)
            val asked = (-600L..60 step 5).fold(PumpClock.unmeasured(pacific)) { c, m -> change.plusSeconds(60 * m).let { c.measured(it.epochSecond - 8 * 3600 - 1199145600L, it) } }
            val day = day(Bolus(LocalDateTime.ofInstant(given, pacific), 0.30, null, null, false))
            assertEquals(at, listOf(true), SuggestionRecord.mark(day, listOf(given.toEpochMilli() to 30), asked, change.plusSeconds(3700)).timeline.boluses.map { it.suggested })
        }
    }

    /** Delivered in the first minutes after the move, stored under the new zone's time or, before the pump was asked again, the old one's. */
    @Test fun aSuggestionDeliveredJustAfterAMoveKeepsItsName() {
        val change = Instant.ofEpochMilli(sent).minusSeconds(60)
        val east = moved(change, ZoneId.of("America/New_York"))
        for (hour in listOf(10, 13)) {
            val day = day(Bolus(LocalDateTime.of(2026, 5, 25, hour, 20, 30), 0.30, null, null, false))
            assertEquals("$hour", listOf(true), SuggestionRecord.mark(day, listOf(sent to 30), east, change.plusSeconds(3700)).timeline.boluses.map { it.suggested })
        }
    }
}
