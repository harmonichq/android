package com.harmonichq.android

import com.harmonichq.clock.PumpClock
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentEGVGuiDataResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentEGVGuiDataResponse.EGVStatus
import com.jwoglom.pumpx2.pump.messages.response.historyLog.DexcomG6CGMHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.DexcomG7CGMHistoryLog
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** The pump's readings as Harmonic's. Every reading and time is made up; no pump is reached. */
class PumpGlucoseTest {
    private val zone = ZoneOffset.UTC
    /** A pump time, seconds since 2008, and the phone's instant it would be had the pump kept the phone's time. */
    private val pumpNow = 600_000_000L
    private fun asGiven(pumpTimeSec: Long) = LocalDateTime.ofEpochSecond(pumpTimeSec + 1199145600L, 0, zone).toInstant(zone)

    /** The pump's clock was measured 2.5 minutes slow two days before [pumpNow]; a drift moves the times from its measurement on. */
    private val slow = Duration.ofSeconds(150)
    private val now = asGiven(pumpNow) + slow
    private val clock = (pumpNow - 2 * 24 * 3600L).let { PumpClock.unmeasured(zone).measured(it, asGiven(it) + slow) }

    private fun current(timeSec: Long, value: Int, status: EGVStatus, rate: Int = -1) =
        PumpGlucose.readings(CurrentEGVGuiDataResponse(timeSec, value, status.id(), rate), clock, now)

    private fun g7(timeSec: Long, status: Int, value: Int, rate: Int = 25) =
        PumpGlucose.readings(DexcomG7CGMHistoryLog(timeSec, 1L, status, 0, rate, 0, -60, value, timeSec.toInt(), 0, 1), clock, now)

    private fun g6(timeSec: Long, status: Int, value: Int, rate: Int = -25) =
        PumpGlucose.readings(DexcomG6CGMHistoryLog(timeSec, 1L, status, 0, rate, 0, -60, value, timeSec, 0, 1), clock, now)

    /** A reading at [timeSec] on the pump's clock, moved onto the phone's. */
    private fun at(timeSec: Long) = (asGiven(timeSec) + slow).toEpochMilli()

    @Test
    fun aValidCurrentReadingIsMovedOntoThePhonesClockWithItsArrow() {
        assertEquals(
            listOf(GlucoseReading(at(pumpNow - 60), 123, Trend.FLAT, Bound.NONE, now.toEpochMilli())),
            current(pumpNow - 60, 123, EGVStatus.VALID, rate = -1),
        )
    }

    @Test
    fun lowAndHighCurrentReadingsHaveNoNumberButKeepTheirArrow() {
        assertEquals(listOf(GlucoseReading(at(pumpNow), null, Trend.DOUBLE_DOWN, Bound.BELOW, now.toEpochMilli())),
            current(pumpNow, 39, EGVStatus.LOW, rate = -40))
        assertEquals(listOf(GlucoseReading(at(pumpNow), null, Trend.SINGLE_UP, Bound.ABOVE, now.toEpochMilli())),
            current(pumpNow, 401, EGVStatus.HIGH, rate = 30))
    }

    @Test
    fun anInvalidOrUnavailableCurrentReadingOrOneWithNoTimeGivesNothing() {
        assertEquals(emptyList<GlucoseReading>(), current(pumpNow, 123, EGVStatus.INVALID))
        assertEquals(emptyList<GlucoseReading>(), current(pumpNow, 123, EGVStatus.UNAVAILABLE))
        assertEquals(emptyList<GlucoseReading>(), current(0, 123, EGVStatus.VALID))
    }

    @Test
    fun aValueOutsideTheSensorsRangeIsLowOrHighAsShareHasIt() {
        assertEquals(Bound.BELOW, current(pumpNow, 39, EGVStatus.VALID).single().bound)
        assertEquals(Bound.NONE, current(pumpNow, 40, EGVStatus.VALID).single().bound)
        assertEquals(Bound.NONE, current(pumpNow, 400, EGVStatus.VALID).single().bound)
        assertEquals(Bound.ABOVE, g7(pumpNow, 0, 401).single().bound)
        assertEquals(null, g6(pumpNow, 0, 39).single().mgdl)
    }

    @Test
    fun aG7HistoryReadingByItsStatus() {
        assertEquals(listOf(GlucoseReading(at(pumpNow - 300), 142, Trend.SINGLE_UP, Bound.NONE, now.toEpochMilli())),
            g7(pumpNow - 300, 0, 142, rate = 25))
        assertEquals(Bound.ABOVE, g7(pumpNow, 1, 401).single().bound)
        assertEquals(Bound.BELOW, g7(pumpNow, 2, 39).single().bound)
        for (status in listOf(3, 6, 7)) assertEquals("status $status", emptyList<GlucoseReading>(), g7(pumpNow, status, 142))
        assertEquals(emptyList<GlucoseReading>(), g7(0, 0, 142))
    }

    @Test
    fun aG6HistoryReadingByItsStatus() {
        assertEquals(listOf(GlucoseReading(at(pumpNow - 300), 97, Trend.SINGLE_DOWN, Bound.NONE, now.toEpochMilli())),
            g6(pumpNow - 300, 0, 97, rate = -25))
        assertEquals(Bound.ABOVE, g6(pumpNow, 1, 401).single().bound)
        assertEquals(Bound.BELOW, g6(pumpNow, 2, 39).single().bound)
        for (status in listOf(3, 6, 7)) assertEquals("status $status", emptyList<GlucoseReading>(), g6(pumpNow, status, 97))
        assertEquals(emptyList<GlucoseReading>(), g6(0, 0, 97))
    }

    @Test
    fun nothingIsTakenWhileThePumpsClockHasNeverBeenMeasured() {
        val unmeasured = PumpClock.unmeasured(zone)
        assertEquals(emptyList<GlucoseReading>(),
            PumpGlucose.readings(CurrentEGVGuiDataResponse(pumpNow, 123, EGVStatus.VALID.id(), 0), unmeasured, now))
        assertEquals(emptyList<GlucoseReading>(),
            PumpGlucose.readings(DexcomG7CGMHistoryLog(pumpNow, 1L, 0, 0, 0, 0, -60, 123, pumpNow.toInt(), 0, 1), unmeasured, now))
    }

    @Test
    fun aNumberOfZeroOrBelowIsDroppedAsSharesAre() {
        assertEquals(emptyList<GlucoseReading>(), current(pumpNow, 0, EGVStatus.VALID))
        assertEquals(emptyList<GlucoseReading>(), current(pumpNow, -5, EGVStatus.VALID))
        assertEquals(emptyList<GlucoseReading>(), g7(pumpNow, 0, 0))
        assertEquals(emptyList<GlucoseReading>(), g6(pumpNow, 0, 0))
    }

    @Test
    fun lowAndHighAreKeptWhateverTheValueBesideThem() {
        // Dropping a real low is worse than any oddity in the number the pump sends with it.
        val low = GlucoseReading(at(pumpNow), null, Trend.FLAT, Bound.BELOW, now.toEpochMilli())
        val high = low.copy(bound = Bound.ABOVE)
        assertEquals(listOf(low), current(pumpNow, 0, EGVStatus.LOW, rate = 0))
        assertEquals(listOf(high), current(pumpNow, 0, EGVStatus.HIGH, rate = 0))
        assertEquals(listOf(high), g7(pumpNow, 1, 0, rate = 0))
        assertEquals(listOf(low), g7(pumpNow, 2, 0, rate = 0))
        assertEquals(listOf(high), g6(pumpNow, 1, 0, rate = 0))
        assertEquals(listOf(low), g6(pumpNow, 2, 0, rate = 0))
    }

    @Test
    fun aReadingTimedBeforeTheFirstMeasuredDriftIsNotTaken() {
        // Measured for the first time an hour ago: what the pump dated before then was never corrected.
        val from = pumpNow - 3600
        val first = PumpClock.unmeasured(zone).measured(from, asGiven(from) + slow)
        val history = { t: Long -> PumpGlucose.readings(DexcomG7CGMHistoryLog(t, 1L, 0, 0, 0, 0, -60, 142, t.toInt(), 0, 1), first, now) }
        assertEquals(emptyList<GlucoseReading>(), history(from - 1))
        assertEquals(listOf(at(from)), history(from).map { it.timeMs })
        assertEquals(listOf(at(from + 300)), history(from + 300).map { it.timeMs })
        assertEquals(emptyList<GlucoseReading>(),
            PumpGlucose.readings(CurrentEGVGuiDataResponse(from - 60, 123, EGVStatus.VALID.id(), 0), first, now))
    }

    @Test
    fun aHistoryReadingMoreThanADayOldIsNotTaken() {
        val day = 24 * 3600L
        assertEquals(1, g7(pumpNow - day + 60, 0, 142).size)
        assertEquals(emptyList<GlucoseReading>(), g7(pumpNow - day - 600, 0, 142))
        assertEquals(emptyList<GlucoseReading>(), g6(pumpNow - 40 * day, 0, 97))
    }

    @Test
    fun aTimeIsMovedByTheDriftMeasuredForIt() {
        // Measured again an hour later, 10 minutes slow: readings from then on move by 10 minutes, earlier ones by 2.5.
        val later = clock.measured(pumpNow + 3600, asGiven(pumpNow + 3600) + Duration.ofMinutes(10))
        val read = { t: Long -> PumpGlucose.readings(CurrentEGVGuiDataResponse(t, 123, EGVStatus.VALID.id(), 0), later, now).single().timeMs }
        assertEquals((asGiven(pumpNow + 3700) + Duration.ofMinutes(10)).toEpochMilli(), read(pumpNow + 3700))
        assertEquals((asGiven(pumpNow + 60) + slow).toEpochMilli(), read(pumpNow + 60))
    }

    /** The pump's clock was last asked four minutes ago, in the zone the phone has just left (#181). */
    @Test
    fun aReadingThatArrivesJustAfterAChangeOfZoneKeepsItsMoment() {
        val real = Instant.parse("2026-12-21T23:00:00Z")
        val pump = { at: Instant -> at.epochSecond - 7 * 3600 - 1199145600L }
        val home = (-600L..-4 step 5).fold(PumpClock.unmeasured(ZoneId.of("America/Phoenix"))) { c, m -> real.plusSeconds(60 * m).let { c.measured(pump(it), it) } }
        val taken = real.minusSeconds(60)
        for (to in listOf("America/New_York", "Pacific/Honolulu")) {
            val moved = PumpClock.decode(ZoneId.of(to), home.encode())
            for (clock in listOf(moved, moved.measured(pump(real), real))) {
                assertEquals(to, taken.toEpochMilli(), PumpGlucose.readings(CurrentEGVGuiDataResponse(pump(taken), 123, EGVStatus.VALID.id(), 0), clock, real).single().timeMs)
                val log = DexcomG7CGMHistoryLog(pump(taken), 1L, 0, 0, 0, 0, -60, 123, pump(taken).toInt(), 0, 1)
                assertEquals(to, taken.toEpochMilli(), PumpGlucose.readings(log, clock, real).single().timeMs)
            }
        }
    }
}
