package com.harmonichq.clock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

private fun PumpClock.moment(pumpTimeSec: Long) = inSequence(listOf(pumpTimeSec), measuredAt ?: Instant.EPOCH).single()?.at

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

    /** A pump whose clock is [offset] from UTC, asked by a phone in each zone in turn. */
    private class Asked(val offset: ZoneOffset, zone: ZoneId) {
        var clock = PumpClock.unmeasured(zone)
        fun pump(at: Instant) = at.epochSecond + offset.totalSeconds - 1199145600L
        fun ask(at: Instant) = apply { clock = clock.measured(pump(at), at) }
        /** The phone asks every five minutes. */
        fun ask(from: Instant, until: Instant) = generateSequence(from) { it.plusSeconds(300) }.takeWhile { it < until }.fold(this) { a, at -> a.ask(at) }.ask(until)
        /** The phone moves to [zone], and the clock is read back from what was saved. */
        fun move(zone: ZoneId) = apply { clock = PumpClock.decode(zone, clock.encode()) }
        fun age(event: Instant, now: Instant) = Duration.between(clock.moment(pump(event)), now).toMinutes()
    }

    private val pacific = ZoneId.of("America/Los_Angeles")
    private fun Instant.min(m: Long) = plus(Duration.ofMinutes(m))

    /** Issue #181: a bolus four minutes old read as three hours old, or as still to come. */
    @Test
    fun aPumpTimeKeepsItsMomentWhenThePhoneChangesZone() {
        val now = Instant.parse("2026-12-21T23:00:00Z")
        for (to in listOf("America/New_York", "Pacific/Honolulu", "Asia/Kolkata")) {
            val moved = Asked(ZoneOffset.ofHours(-8), pacific).ask(now.min(-180)).move(ZoneId.of(to))
            assertEquals("$to, before the pump is asked again", 4, moved.age(now.min(-4), now))
            assertEquals("$to, after", 4, moved.ask(now).age(now.min(-4), now))
        }
    }

    @Test
    fun aPumpTimeKeepsItsMomentAcrossBothDaylightSavingChanges() {
        val autumn = Instant.parse("2026-11-01T09:00:00Z")
        val pdt = Asked(ZoneOffset.ofHours(-7), pacific).ask(autumn.min(-180)).ask(autumn.min(20))
        assertEquals("the first 1:30, asked in the second hour", 34, pdt.age(autumn.min(-30), autumn.min(4)))
        assertEquals("the second 1:30", 4, pdt.age(autumn.min(30), autumn.min(34)))
        assertEquals("the second 1:30, an hour on", 60, pdt.ask(autumn.min(85)).age(autumn.min(30), autumn.min(90)))
        val spring = Instant.parse("2026-03-08T10:00:00Z")
        val pst = Asked(ZoneOffset.ofHours(-8), pacific).ask(spring.min(-180)).ask(spring.min(3))
        assertEquals("before the change", 10, pst.age(spring.min(-5), spring.min(5)))
        assertEquals("after it", 4, pst.age(spring.min(65), spring.min(69)))
    }

    @Test
    fun aPumpInAnotherZoneThanThePhoneIsDatedByItsOwnOffset() {
        val now = Instant.parse("2026-12-21T23:00:00Z")
        val there = Asked(ZoneOffset.ofHours(-5), pacific).ask(now.min(-180))
        assertEquals(4, there.age(now.min(-4), now))
        assertEquals(Duration.ofHours(3), there.clock.aheadOfPhone(now))
        assertEquals(Duration.ZERO, there.move(ZoneId.of("America/New_York")).clock.aheadOfPhone(now))
    }

    @Test
    fun aTimeFromBeforeTheOffsetWasKeptIsDatedAsItWasThen() {
        // What the phone holds at the update: drifts, and no offset.
        val held = PumpClock.decode(denver, "1797883200000;${pump("2026-12-17T17:10:00")}:150")
        assertEquals(phone("2026-12-17T17:19:30"), held.instant(pump("2026-12-17T17:17:00")))
        assertNull(held.moment(pump("2026-12-17T17:17:00")))
        assertNull(held.aheadOfPhone(phone("2026-12-17T18:00:00")))
        val asked = held.measured(pump("2026-12-17T18:00:00"), phone("2026-12-17T18:02:30"))
        for (clock in listOf(asked, PumpClock.decode(ZoneId.of("America/New_York"), asked.encode()))) {
            assertEquals("${clock.zone}", phone("2026-12-17T17:19:30"), clock.moment(pump("2026-12-17T17:17:00")))
            assertEquals("${clock.zone}", phone("2026-12-17T17:05:00"), clock.moment(pump("2026-12-17T17:05:00")))
        }
        assertEquals(phone("2026-12-17T18:12:30"), asked.moment(pump("2026-12-17T18:10:00")))
        assertEquals(asked.encode(), PumpClock.decode(denver, asked.encode()).encode())
    }

    /** Clocks set by [hours]; the phone asks [after] minutes later, and the pump wrote a record every five minutes, some before it asked. */
    @Test
    fun recordsKeepTheOffsetFromTheirSideOfASetClock() {
        val now = Instant.parse("2026-12-21T23:00:00Z")
        for (hours in listOf(-12, -3, -1, 1, 3, 12)) for (after in listOf(0L, 7L, 300L)) {
            val before = Asked(ZoneOffset.ofHours(2), pacific).ask(now.min(-3000), now.min(-2))
            val records = (-600L..after step 5).map { now.min(it + 1) }
            val times = records.map { if (it <= now) before.pump(it) else before.pump(it) + hours * 3600 }
            val clock = before.clock.measured(before.pump(now.min(after)) + hours * 3600, now.min(after))
            val dated = clock.inSequence(times, maxOf(records.last(), now.min(after)))
            // With no record from after it yet, nothing shows where the clock was set.
            if (records.last() <= now) continue
            assertEquals("$hours h, asked $after min later", records, dated.map { it?.at })
            assertEquals("$hours h, asked $after min later", records, dated.map { it?.latest })
        }
    }

    @Test
    fun aTimeAnOffsetFoundLaterMayMakeNewerSaysSo() {
        val now = Instant.parse("2026-12-21T23:00:00Z")
        // Another pump, an hour behind the first, whose clock the phone has only now asked.
        val clock = Asked(ZoneOffset.ofHours(-8), pacific).ask(now.min(-900)).clock.let { it.measured(Asked(ZoneOffset.ofHours(-9), pacific).pump(now), now) }
        val bolus = clock.inSequence(listOf(Asked(ZoneOffset.ofHours(-9), pacific).pump(now.min(-20))), now).single()!!
        assertEquals(now.min(-80), bolus.at)
        assertTrue(bolus.latest >= now.min(-20))
    }

    @Test
    fun aPhoneTimeIsReadOnlyByTheOffsetThePhoneHadThen() {
        val now = Instant.parse("2026-12-21T23:00:00Z")
        val tokyo = ZoneId.of("Asia/Tokyo")
        fun wall(at: Instant, zone: ZoneId) = LocalDateTime.ofInstant(at, zone)
        for ((from, to) in listOf(pacific to tokyo, tokyo to pacific)) {
            val clock = Asked(ZoneOffset.ofHours(-8), from).ask(now.min(-3000), now.min(-3)).move(to).ask(now, now.min(120)).clock
            assertTrue(now.min(60) in clock.phoneRead(wall(now.min(60), to), now.min(120)))
            assertTrue(now.min(-1200) in clock.phoneRead(wall(now.min(-1200), from), now.min(120)))
        }
        val west = Asked(ZoneOffset.ofHours(-8), tokyo).ask(now.min(-3000), now.min(-3)).move(pacific).ask(now).clock
        val logged = wall(now.min(-120), tokyo)
        assertEquals("the other reading is still to come", setOf(now.min(-120)), west.phoneRead(logged, now.min(60 * 14)))
        assertEquals("eaten after the move, 17 h later than the clock first read it", 2, west.phoneRead(wall(now.min(60), pacific), now.min(120)).size)
        assertEquals("the clock has read it twice", setOf(now.min(-120), now.min(60 * 15)), west.phoneRead(logged, now.min(60 * 15)))
    }

    /** The phone changes zone and does not ask the pump for 40 minutes: a time it read then can be in either zone. */
    @Test
    fun aPhoneTimeFromBeforeAChangeOfZoneWasFoundCanBeEither() {
        val now = Instant.parse("2026-12-21T23:00:00Z")
        val honolulu = ZoneId.of("Pacific/Honolulu")
        val clock = Asked(ZoneOffset.ofHours(-8), pacific).ask(now.min(-3000), now.min(-180)).move(honolulu).ask(now).clock
        assertEquals(setOf(now.min(-30), now.min(-150)), clock.phoneRead(LocalDateTime.ofInstant(now.min(-30), honolulu), now))
    }

    @Test
    fun aPhoneClockSetBackForgetsWhatItMeasuredAheadOfIt() {
        val now = Instant.parse("2026-12-21T23:00:00Z")
        val asked = Asked(ZoneOffset.ofHours(-8), pacific).ask(now.min(-60), now)
        val wrong = asked.clock.measured(asked.pump(now.min(5)), now.min(600))
        // By the time the phone's clock is right the pump's has been set back an hour.
        val set = Asked(ZoneOffset.ofHours(-9), pacific)
        val right = wrong.measured(set.pump(now.min(10)), now.min(10)).measured(set.pump(now.min(15)), now.min(15))
        assertEquals(now.min(12), right.inSequence(listOf(asked.pump(now.min(-2)), set.pump(now.min(12))), now.min(15)).last()?.at)
    }

    @Test
    fun whatNoReaderLooksBackToIsNotKept() {
        val now = Instant.parse("2026-12-21T23:00:00Z")
        val asked = Asked(ZoneOffset.ofHours(-8), pacific)
        for (h in -24L * 60..0L) asked.ask(now.min(60 * h)) // Each an absence: a stretch of its own.
        assertTrue(asked.clock.encode().length < 10_000)
        assertTrue(asked.clock.keptSince(now.min(-60L * 24 * 7)))
    }

    private fun PumpClock.shown(pumpTimeSec: Long, now: Instant) = moments(listOf(pumpTimeSec), now).single()

    /** F23, and a reading that arrives before the pump is asked again: what is shown stays where it was. */
    @Test
    fun aShownTimeKeepsItsMomentWhenThePhoneChangesZone() {
        val now = Instant.parse("2026-12-21T23:00:00Z")
        for (to in listOf("America/New_York", "Pacific/Honolulu", "Asia/Kolkata", "Asia/Tokyo")) {
            val moved = Asked(ZoneOffset.ofHours(-8), pacific).ask(now.min(-3000), now.min(-5)).move(ZoneId.of(to))
            val events = listOf(-1500L, -240, -30, -4, -1).map { now.min(it) }
            assertEquals("$to, before the pump is asked again", events, events.map { moved.clock.shown(moved.pump(it), now) })
            assertEquals("$to, after", events, moved.ask(now).let { a -> a.clock.moments(events.map(a::pump), now) })
            assertEquals("$to, after a while", now.min(60), moved.ask(now, now.min(120)).clock.shown(moved.pump(now.min(60)), now.min(120)))
        }
    }

    @Test
    fun aShownTimeKeepsItsMomentAcrossBothDaylightSavingChanges() {
        for ((change, offset) in listOf("2026-11-01T09:00:00Z" to -7, "2026-03-08T10:00:00Z" to -8)) {
            val at = Instant.parse(change)
            val asked = Asked(ZoneOffset.ofHours(offset), pacific).ask(at.min(-600), at.min(-2))
            val events = listOf(-90L, -30, -1, 2).map { at.min(it) }
            assertEquals("$change, before the pump is asked again", events, asked.clock.moments(events.map(asked::pump), at.min(3)))
            val later = events + listOf(30L, 62, 90).map { at.min(it) }
            assertEquals("$change, after", later, asked.ask(at.min(3), at.min(120)).clock.moments(later.map(asked::pump), at.min(120)))
        }
    }

    /** What a rejected reading is matched by: only its own moment, across a move and both daylight-saving changes. */
    @Test
    fun aTimeCanBeOnlyItsOwnMomentWhenOnlyThePhoneChanged() {
        for ((change, offset) in listOf("2026-11-01T09:00:00Z" to -7, "2026-03-08T10:00:00Z" to -8)) for (to in listOf(pacific, ZoneId.of("Asia/Kolkata"), ZoneId.of("Pacific/Honolulu"))) {
            val at = Instant.parse(change)
            val asked = Asked(ZoneOffset.ofHours(offset), pacific).ask(at.min(-600), at.min(-2)).move(to)
            for (m in listOf(-90L, -30, -1, 2)) assertEquals("$change $to $m", setOf(at.min(m)), asked.clock.canBe(asked.pump(at.min(m)), at.min(3)))
            asked.ask(at.min(3), at.min(120))
            for (m in listOf(-90L, -30, -1, 2, 30, 62)) assertEquals("$change $to $m, after", setOf(at.min(m)), asked.clock.canBe(asked.pump(at.min(m)), at.min(120)))
        }
    }

    /** A sensor started before the offsets that are kept. */
    @Test
    fun aShownTimeOlderThanTheOffsetsKeepsItsMomentToo() {
        val now = Instant.parse("2026-12-21T23:00:00Z")
        val start = now.min(-60L * 24 * 9)
        val asked = Asked(ZoneOffset.ofHours(-8), pacific)
        for (h in -24L * 12..-1) asked.ask(now.min(60 * h))
        for (to in listOf("America/New_York", "Pacific/Honolulu"))
            assertEquals(to, start, PumpClock.decode(ZoneId.of(to), asked.clock.encode()).measured(asked.pump(now), now).shown(asked.pump(start), now))
    }

    /** A trip that ended before the offsets that are kept, and a sensor started half an hour before it. */
    @Test
    fun aShownTimeFromBeforeATripAndBackIsNotReadInTheTripsZone() {
        val now = Instant.parse("2026-12-21T23:00:00Z")
        val left = now.min(-60L * 24 * 9)
        val asked = Asked(ZoneOffset.ofHours(-8), pacific)
        fun hourly(zone: ZoneId, hours: LongRange) = hours.fold(asked.move(zone)) { a, h -> a.ask(now.min(60 * h)) }
        hourly(pacific, -24L * 12..-24L * 9)
        hourly(ZoneId.of("Pacific/Honolulu"), -24L * 9 + 1..-24L * 9 + 12)
        hourly(pacific, -24L * 9 + 13..0L)
        assertEquals(left.min(-30), asked.clock.shown(asked.pump(left.min(-30)), now))
    }

    /** With no change of zone every time is the one [PumpClock.instant] gives, to the second: a reading is kept by its time. */
    @Test
    fun aShownTimeIsAsBeforeWhenTheZoneNeverChanged() {
        val now = Instant.parse("2026-12-21T23:00:00Z")
        for (set in listOf(0L, -7200, -240, 240, 7200)) {
            val asked = Asked(ZoneOffset.ofHours(-8), pacific)
            // The pump drifts, the phone is away for an hour, and the pump's clock is set.
            for (m in -900L..0 step 5) if (m !in -500L..-440) now.min(m).let {
                asked.clock = asked.clock.measured(asked.pump(it) - m / 60 + (if (m > -200) set else 0), it)
            }
            val times = (-1000L..0 step 5).map { asked.pump(now.min(it)) - it / 60 + if (it > -200) set else 0 }
            assertEquals("$set", times.map(asked.clock::instant), times.map { asked.clock.shown(it, now) })
        }
    }

    /** He moves, and an hour later sets the pump's clock to the new zone. */
    @Test
    fun aShownTimeKeepsItsMomentWhenThePumpIsSetToTheNewZone() {
        val now = Instant.parse("2026-12-21T23:00:00Z")
        for ((to, hours) in listOf("America/New_York" to 3, "Pacific/Honolulu" to -2)) {
            val home = Asked(ZoneOffset.ofHours(-8), pacific).ask(now.min(-900), now.min(-182)).move(ZoneId.of(to)).ask(now.min(-180), now.min(-120))
            val there = Asked(ZoneOffset.ofHours(-8 + hours), ZoneId.of(to)).apply { clock = home.clock }.ask(now.min(-117), now)
            val events = (-600L..0 step 5).map { now.min(it) }
            assertEquals(to, events, there.clock.moments(events.map { if (it < now.min(-118)) home.pump(it) else there.pump(it) }, now))
        }
    }

    /** A change of daylight saving counts from its own moment, a move from when the phone was first seen there. */
    @Test
    fun thePhonesZonesAreFromWhenEachBegan() {
        val asked = Asked(ZoneOffset.ofHours(-7), pacific)
        for (at in listOf("2026-10-31T20:00:00Z", "2026-11-01T08:50:00Z", "2026-11-01T09:20:00Z")) asked.ask(Instant.parse(at))
        val now = Instant.parse("2026-11-01T18:00:00Z")
        val saving = listOf(Instant.parse("2026-10-31T20:00:00Z") to ZoneOffset.ofHours(-7), Instant.parse("2026-11-01T09:00:00Z") to ZoneOffset.ofHours(-8))
        assertEquals(saving + (now to ZoneOffset.ofHours(-8)), asked.clock.phoneZones(now))
        // Once elsewhere, the old zone's rules are gone: its change counts from when the phone saw it.
        val moved = asked.move(ZoneId.of("America/New_York"))
        val seen = Instant.parse("2026-11-01T09:20:00Z") to ZoneOffset.ofHours(-8)
        assertEquals(listOf(saving[0], seen, now to ZoneOffset.ofHours(-5)), moved.clock.phoneZones(now))
        // Never measured: only what is known now.
        assertEquals(listOf(now to ZoneOffset.ofHours(-8)), PumpClock.unmeasured(pacific).phoneZones(now))
    }
}
