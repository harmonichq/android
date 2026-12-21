package com.harmonichq.clock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class PumpClockTest {
    private val denver = ZoneId.of("America/Denver")
    private val unmeasured = PumpClock.unmeasured(denver)

    /** A time on the pump's wall clock, as the pump gives it: seconds since 2008. */
    private fun pump(wall: String) = LocalDateTime.parse(wall).toEpochSecond(ZoneOffset.UTC) - 1199145600L

    /** The phone's instant for a wall-clock time in Denver. */
    private fun phone(wall: String) = LocalDateTime.parse(wall).atZone(denver).toInstant()

    @Test
    fun anUnmeasuredClockTakesThePumpsTimesAsGiven() {
        assertEquals(phone("2026-12-01T08:00:00"), unmeasured.instant(pump("2026-12-01T08:00:00")))
        assertNull(unmeasured.measuredAt)
    }

    @Test
    fun aTimeIsCoveredFromTheFirstMeasurementOn() {
        val clock = unmeasured.measured(pump("2026-12-17T17:10:00"), phone("2026-12-17T17:12:30"))
        assertFalse(unmeasured.covers(pump("2026-12-17T17:10:00")))
        assertFalse(clock.covers(pump("2026-12-17T17:09:59")))
        assertTrue(clock.covers(pump("2026-12-17T17:10:00")))
        assertTrue(clock.covers(pump("2026-12-18T09:00:00")))
    }

    @Test
    fun theRepeatedHourIsTheFirstOneAndTheSkippedHourCountsOnAsOnTheWebsite() {
        // Clocks go back on 1 November 2026: 01:30 comes first in daylight time (UTC-6).
        assertEquals(Instant.parse("2026-11-01T07:30:00Z"), unmeasured.instant(pump("2026-11-01T01:30:00")))
        // Clocks go forward on 8 March 2026: 02:30 does not exist, and counts on from standard time (UTC-7).
        assertEquals(Instant.parse("2026-03-08T09:30:00Z"), unmeasured.instant(pump("2026-03-08T02:30:00")))
    }

    /** Issue #86: on 17 December the pump ran 2.5 minutes slow, and dated a 17:19 bolus 17:17. */
    @Test
    fun aPumpRunningSlowHasItsTimesMovedOntoThePhonesClock() {
        val clock = unmeasured.measured(pump("2026-12-17T17:10:00"), phone("2026-12-17T17:12:30"))
        assertEquals(phone("2026-12-17T17:19:30"), clock.instant(pump("2026-12-17T17:17:00")))
        assertEquals(pump("2026-12-17T17:19:30"), clock.onPhoneClock(pump("2026-12-17T17:17:00")))
        assertEquals(phone("2026-12-17T17:12:30"), clock.measuredAt)
    }

    @Test
    fun aPumpRunningFastIsMovedBack() {
        val clock = unmeasured.measured(pump("2026-12-17T17:12:30"), phone("2026-12-17T17:10:00"))
        assertEquals(phone("2026-12-17T17:17:00"), clock.instant(pump("2026-12-17T17:19:30")))
    }

    @Test
    fun timesBeforeTheFirstMeasurementStayAsThePumpGaveThem() {
        val clock = unmeasured.measured(pump("2026-12-17T17:10:00"), phone("2026-12-17T17:12:30"))
        assertEquals(phone("2026-12-17T17:09:59"), clock.instant(pump("2026-12-17T17:09:59")))
    }

    /**
     * The store writes the last day again at every sync, and keeps readings by their time: a
     * reading moved differently the second time would be stored twice. A later measurement
     * moves only what the pump dates after it.
     */
    @Test
    fun aLaterMeasurementNeverMovesATimeBeforeIt() {
        val first = unmeasured.measured(pump("2026-12-17T17:10:00"), phone("2026-12-17T17:12:30"))
        val reading = pump("2026-12-17T20:00:00")
        val written = first.onPhoneClock(reading)
        val later = first.measured(pump("2026-12-18T09:00:00"), phone("2026-12-18T09:03:00"))
        assertEquals(written, later.onPhoneClock(reading))
        assertEquals(pump("2026-12-18T10:03:00"), later.onPhoneClock(pump("2026-12-18T10:00:00")))
    }

    /** Bluetooth's delay and the pump's whole seconds wobble every measurement by a second or two. */
    @Test
    fun aMeasurementWithinTheToleranceChangesNoTime() {
        val first = unmeasured.measured(pump("2026-12-17T17:10:00"), phone("2026-12-17T17:12:30"))
        val wobbled = first.measured(pump("2026-12-17T17:15:00"), phone("2026-12-17T17:17:32"))
        assertEquals(first.onPhoneClock(pump("2026-12-17T17:20:00")), wobbled.onPhoneClock(pump("2026-12-17T17:20:00")))
        assertEquals(phone("2026-12-17T17:17:32"), wobbled.measuredAt)
    }

    /** Connor sets the pump's clock back: what the pump dates after the new time follows the new measurement. */
    @Test
    fun aClockSetBackFollowsTheNewMeasurement() {
        val slow = unmeasured.measured(pump("2026-12-17T17:10:00"), phone("2026-12-17T17:12:30"))
        val drifted = slow.measured(pump("2026-12-17T18:00:00"), phone("2026-12-17T18:05:00"))
        val reset = drifted.measured(pump("2026-12-17T17:58:00"), phone("2026-12-17T17:58:00"))
        assertEquals(phone("2026-12-17T18:30:00"), reset.instant(pump("2026-12-17T18:30:00")))
        assertEquals(phone("2026-12-17T17:32:30"), reset.instant(pump("2026-12-17T17:30:00")))
    }

    @Test
    fun aClockReadBackIsTheSameClock() {
        val clock = unmeasured.measured(pump("2026-12-17T17:10:00"), phone("2026-12-17T17:12:30"))
            .measured(pump("2026-12-18T09:00:00"), phone("2026-12-18T09:03:00"))
        val read = PumpClock.decode(denver, clock.encode())
        assertEquals(clock.encode(), read.encode())
        assertEquals(clock.measuredAt, read.measuredAt)
        assertEquals(clock.instant(pump("2026-12-17T20:00:00")), read.instant(pump("2026-12-17T20:00:00")))
    }

    @Test
    fun anUnreadableClockIsUnmeasured() {
        assertNull(PumpClock.decode(denver, "not a clock").measuredAt)
        assertNull(PumpClock.decode(denver, null).measuredAt)
    }
}
