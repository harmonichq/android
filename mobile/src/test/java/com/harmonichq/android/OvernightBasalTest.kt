package com.harmonichq.android

import com.harmonichq.android.OvernightBasal.Outcome
import com.harmonichq.android.OvernightBasal.Point
import com.harmonichq.suggestions.ProfileSegment
import com.harmonichq.suggestions.PumpProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

/** An overnight basal round's numbers. Every value is made up. */
class OvernightBasalTest {
    private val midnight = Instant.parse("2026-12-11T00:00:00Z")
    private val morning = midnight + Duration.ofHours(6)
    private fun night(every: Long = 5, glucose: (Double) -> Double?) =
        (0..(360 / every)).map { Point(midnight + Duration.ofMinutes(it * every), glucose(it * every / 60.0)) }

    @Test
    fun `a drift is the straight line's, whatever wobbles round it`() {
        val up = OvernightBasal.outcome(night { 100 + 3 * it + if ((it * 12).toInt() % 2 == 0) 4 else -4 }, midnight, morning) as Outcome.Drift
        assertEquals(3.0, up.perHour, 0.1)
        assertEquals(-5.0, (OvernightBasal.outcome(night { 160 - 5 * it }, midnight, morning) as Outcome.Drift).perHour, 1e-6)
    }

    @Test
    fun `a hump of half an hour over 15 from the line is not steady`() {
        fun hump(by: Double) = night { 110 + if (it in 2.0..2.99) by else 0.0 }
        assertTrue(OvernightBasal.outcome(hump(12.0), midnight, morning) is Outcome.Drift)
        assertEquals(Outcome.NotSteady, OvernightBasal.outcome(hump(24.0), midnight, morning))
        assertTrue("one odd reading, at 6 AM", OvernightBasal.outcome(night { if (it == 6.0) 140.0 else 110.0 }, midnight, morning) is Outcome.Drift)
    }

    @Test
    fun `over half an hour without a reading, at an end too, is none, and so is one with no number`() {
        val whole = night { 110.0 }
        fun without(from: Double, until: Double) = whole.filterNot { OvernightBasal.hours(Duration.between(midnight, it.at)).let { h -> h > from && h < until } }
        assertTrue(OvernightBasal.outcome(without(2.0, 2.5), midnight, morning) is Outcome.Drift)
        assertEquals(Outcome.NoReading, OvernightBasal.outcome(without(2.0, 2.6), midnight, morning))
        assertEquals(Outcome.NoReading, OvernightBasal.outcome(whole.drop(8), midnight, morning))
        assertEquals(Outcome.NoReading, OvernightBasal.outcome(whole.dropLast(8), midnight, morning))
        assertEquals(Outcome.NoReading, OvernightBasal.outcome(night { if (it == 3.0) null else 110.0 }, midnight, morning))
        assertEquals(Outcome.NoReading, OvernightBasal.outcome(emptyList(), midnight, morning))
    }

    @Test
    fun `the drift so far waits for an hour of readings`() {
        assertNull(OvernightBasal.driftSoFar(night { 110 + 6 * it }.take(12), midnight))
        assertEquals(6.0, OvernightBasal.driftSoFar(night { 110 + 6 * it }.take(13), midnight)!!, 1e-6)
    }

    @Test
    fun `the rate that would have held is what was programmed and the drift over the correction factor, and never under none`() {
        fun held(drift: Double) = OvernightBasal.wouldHold(reading(drift))!!
        assertEquals(0.95, held(4.0), 1e-9)
        assertEquals(0.75, held(-4.0), 1e-9)
        assertEquals(0.0, held(-60.0), 0.0)
    }

    @Test
    fun `the basal holds after two small drifts in a row at the rates there are now`() {
        val now = PumpProfile(listOf(segment(0, 0.85), segment(360, 1.2)))
        fun holds(vararg nights: Reading) = OvernightBasal.holds(nights.mapIndexed { i, r -> r.copy(at = midnight + Duration.ofDays(i.toLong())) }, now::basalRateAt)
        val small = reading(2.5)
        assertFalse(holds(small))
        assertTrue(holds(small, reading(-2.5)))
        assertFalse("too far", holds(small, reading(2.6)))
        assertTrue("only the two latest", holds(reading(9.0), small, small))
        assertFalse(holds(small, reading(9.0), small))
        val before = small.copy(basal = listOf(BasalFrom(0, 0.8)))
        assertFalse("from before a change of the rate", holds(before, small))
        assertTrue(holds(small, before, small))
        assertFalse("changed at one hour alone", holds(small, small.copy(basal = listOf(BasalFrom(0, 0.85), BasalFrom(180, 0.9)))))
        assertFalse("one marked as not counted", holds(small, small.copy(counted = false)))
        assertFalse("a daytime change is none", !OvernightBasal.holds(listOf(small, small), PumpProfile(listOf(segment(0, 0.85), segment(360, 0.5)))::basalRateAt))
        assertFalse(OvernightBasal.holds(listOf(small, small), PumpProfile(listOf(segment(0, 0.85), segment(300, 0.9)))::basalRateAt))
    }

    @Test
    fun `a night from midnight is one from minute 0, whatever the seconds of the pump's record before it`() {
        val before = OvernightBasal.Basal(Instant.parse("2026-12-10T23:57:20Z"), 0.85, temporary = false, stopped = false, suspended = false)
        val (rates, mean) = OvernightBasal.programmed(listOf(before), midnight, midnight, morning)!!
        assertEquals(listOf(BasalFrom(0, 0.85)), rates)
        assertEquals(0.85, mean, 1e-9)
        val night = reading(1.0).copy(basal = rates)
        assertTrue(OvernightBasal.holds(listOf(night, night), PumpProfile(listOf(segment(0, 0.85)))::basalRateAt))
        assertFalse("another rate since", OvernightBasal.holds(listOf(night, night), PumpProfile(listOf(segment(0, 0.95)))::basalRateAt))
    }

    @Test
    fun `basal stopped for over 15 minutes in all of the 2 hours before it began is missed`() {
        fun record(at: Instant, stopped: Boolean) = OvernightBasal.Basal(at, 0.85, temporary = false, stopped = stopped, suspended = false)
        /** Stopped from and for so many minutes, before midnight. */
        fun missed(vararg stops: Pair<Long, Duration>) = OvernightBasal.missedBefore(
            listOf(record(midnight - Duration.ofHours(4), false)) + stops.flatMap { (from, lasted) -> (midnight - Duration.ofMinutes(from)).let { listOf(record(it, true), record(it + lasted, false)) } },
            midnight,
        )
        fun minutes(n: Long) = Duration.ofMinutes(n)
        assertEquals(false, missed())
        assertEquals(false, missed(60L to minutes(15)))
        assertEquals(true, missed(60L to minutes(15) + Duration.ofSeconds(1)))
        assertEquals("in all", true, missed(100L to minutes(8), 50L to minutes(8)))
        assertEquals("up to its beginning", false, missed(15L to minutes(60)))
        assertEquals(true, missed(16L to minutes(60)))
        assertEquals("what was before the 2 hours is not in them", false, missed(135L to minutes(30)))
        assertEquals(true, missed(135L to minutes(31)))
        assertNull("nobody knows", OvernightBasal.missedBefore(listOf(record(midnight - minutes(110), false)), midnight))
    }

    @Test
    fun `a night that begins at 6 AM or later measured nothing of the profile`() {
        val late = reading(1.0).copy(basal = listOf(BasalFrom(1439, 0.85)))
        assertFalse(OvernightBasal.holds(listOf(late, late), PumpProfile(listOf(segment(0, 0.85)))::basalRateAt))
    }

    @Test
    fun `a change of the rate is the profile's though the pump's record of it comes minutes later`() {
        fun at(minute: Int) = Instant.parse("2026-12-11T00:00:40Z") + Duration.ofMinutes(minute - 1L)
        fun record(minute: Int, rate: Double) = OvernightBasal.Basal(at(minute), rate, temporary = false, stopped = false, suspended = false)
        val (rates, _) = OvernightBasal.programmed(listOf(record(-3, 0.85), record(60, 0.85), record(185, 1.05)), midnight, midnight, morning)!!
        val night = reading(1.0).copy(basal = rates)
        fun holds(vararg s: ProfileSegment) = OvernightBasal.holds(listOf(night, night), PumpProfile(s.toList())::basalRateAt)
        assertTrue(holds(segment(0, 0.85), segment(180, 1.05)))
        assertFalse("the second changed since", holds(segment(0, 0.85), segment(180, 0.95)))
        assertFalse("it begins at another hour since", holds(segment(0, 0.85), segment(210, 1.05)))
        assertFalse("one rate now", holds(segment(0, 0.85)))
    }

    @Test
    fun `it holds only for the hours the nights measured, and before midnight at the rate that follows it alone`() {
        val night = reading(1.0)
        fun holds(one: Reading, two: Reading = night, since: Int = 0, until: Int = 360, vararg s: ProfileSegment = arrayOf(segment(0, 0.85))) = OvernightBasal.holds(listOf(one, two), PumpProfile(s.toList())::basalRateAt, since, until)
        assertTrue(holds(night))
        assertFalse("from 1 AM", holds(night.copy(hours = 5.0, basal = listOf(BasalFrom(60, 0.85)))))
        assertFalse("to 5 AM", holds(night.copy(hours = 5.0)))
        assertTrue("the evening, at one rate", holds(night, since = -120))
        assertFalse("another from 10 PM", holds(night, since = -120, s = arrayOf(segment(0, 0.85), segment(1320, 1.0))))
        assertFalse("another at 11:59 PM", holds(night, since = -1, s = arrayOf(segment(0, 0.85), segment(1439, 1.0))))
        assertTrue("it is past by now", holds(night, since = 0, s = arrayOf(segment(0, 0.85), segment(1320, 1.0))))
        assertTrue("another after its end", holds(night, until = 300, s = arrayOf(segment(0, 0.85), segment(300, 1.0))))
    }

    private fun segment(start: Int, rate: Double) = ProfileSegment(start, rate, 40.0, 10.0, 110.0)
    private fun reading(drift: Double) = Reading(
        ReadingSource.OVERNIGHT_BASAL_ROUND, TuningSetting.OVERNIGHT_BASAL, drift, ReadingUnit.MGDL_PER_HOUR, 1.0, midnight,
        hours = 6.0, basal = listOf(BasalFrom(0, 0.85)), basalRate = 0.85, correctionFactor = 40.0,
    )
}
