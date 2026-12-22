package com.harmonichq.oref

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** A made-up profile's values by time of day in Phoenix, the zone the tests run in. */
class ScheduledTest {
    private val profile = PumpProfile(
        listOf(ProfileSegment(0, 0.6184, 38.27, 8.0, 104.6), ProfileSegment(390, 0.8755, 41.04, 9.5, 113.4), ProfileSegment(1320, 1.1, 50.0, 9.0, 120.0)),
        5.0,
    )

    private fun phoenix(time: String) = Instant.parse("2026-03-10T$time-07:00")

    private val morning = Scheduled(0.876, 41.0, 113.0, 9.5)
    private val night = Scheduled(0.618, 38.3, 105.0, 8.0)

    @Test
    fun aSegmentRunsFromItsStartToTheNext() {
        assertEquals(night, Scheduled.at(phoenix("06:29:59"), profile))
        assertEquals(morning, Scheduled.at(phoenix("06:30:00"), profile))
        assertEquals(morning, Scheduled.at(phoenix("21:59:59"), profile))
    }

    @Test
    fun theDayStartsAgainAtMidnight() {
        assertEquals(Scheduled(1.1, 50.0, 120.0, 9.0), Scheduled.at(phoenix("23:59:59"), profile))
        assertEquals(night, Scheduled.at(phoenix("00:00:00"), profile))
    }

    private fun target(mgdl: Double) = Scheduled.at(phoenix("12:00:00"), PumpProfile(listOf(ProfileSegment(0, 1.0, 40.0, 8.0, mgdl)), 5.0))!!.target

    @Test
    fun aTargetIsHeldBetween80And200() {
        assertEquals(80.0, target(70.0), 0.0)
        assertEquals(200.0, target(230.0), 0.0)
        assertEquals("5.6 mmol/L", 101.0, target(5.6), 0.0)
        assertEquals(80.0, target(20.0), 0.0)
    }

    @Test
    fun aProfileThatCoversNothingNowIsNoAnswer() {
        assertNull(Scheduled.at(phoenix("12:00:00"), PumpProfile(emptyList(), 5.0)))
        assertNull(Scheduled.at(phoenix("06:00:00"), profile.copy(segments = profile.segments.drop(1))))
        val offAtNight = profile.segments.dropLast(1) + profile.segments.last().copy(basalRate = 0.0)
        assertNull("the last segment has no basal", Scheduled.at(phoenix("12:00:00"), profile.copy(segments = offAtNight)))
    }

    private fun assertNoneWith(values: List<Double> = listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY), broken: ProfileSegment.(Double) -> ProfileSegment) {
        for (value in values) for (segment in profile.segments.indices) {
            val segments = profile.segments.mapIndexed { i, s -> if (i == segment) s.broken(value) else s }
            assertNull("$value in segment $segment", Scheduled.at(phoenix("12:00:00"), profile.copy(segments = segments)))
        }
    }

    @Test
    fun aBasalRateThatIsNotAFiniteNumberIsNoAnswer() = assertNoneWith { copy(basalRate = it) }

    @Test
    fun aCorrectionFactorThatIsNotAFiniteNumberIsNoAnswer() = assertNoneWith { copy(isf = it) }

    @Test
    fun aTargetThatIsNotAFiniteNumberIsNoAnswer() = assertNoneWith { copy(targetBg = it) }

    @Test
    fun aCarbRatioThatIsNotAFiniteNumberAboveZeroIsNoAnswer() =
        assertNoneWith(listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.0, -8.0)) { copy(carbRatio = it) }

    /** oref0 bounds and rounds none, so neither does this: a ratio out of `profile/carbs.js`'s bounds is used as it is. */
    @Test
    fun aCarbRatioIsUsedAsThePumpGivesIt() {
        for (ratio in listOf(2.0, 7.123, 160.0)) assertEquals(ratio, Scheduled.at(phoenix("12:00:00"), PumpProfile(listOf(ProfileSegment(0, 1.0, 40.0, ratio, 110.0)), 5.0))!!.carbRatio, 0.0)
    }

    /** Each is what oref0 v0.7.1's `profile/basal.js` and `profile/targets.js` gave, called by themselves: oref0's meal step leaves an older basal rate in the profile. */
    @Test
    fun itIsWhatOref0sOwnFilesSay() = runBlocking {
        val runtime = Oref0Runtime.start()
        val basals = profile.segments.mapIndexed { i, s -> "{i:$i,minutes:${s.startMinute},rate:${s.basalRate}}" }.joinToString(",", "[", "]")
        for ((time, theirs) in listOf("00:00:00" to 0.618, "06:29:59" to 0.618, "06:30:00" to 0.876, "21:59:59" to 0.876, "22:00:00" to 1.1, "23:59:59" to 1.1)) {
            val at = phoenix(time)
            assertEquals(theirs, runtime.eval("String(__require('harmonic-oref/main.js', '../oref0/lib/profile/basal').basalLookup($basals, new Date(${at.toEpochMilli()})))").toDouble(), 0.0)
            assertEquals(time, theirs, Scheduled.at(at, profile)!!.basalRate, 0.0)
        }
        for ((mgdl, theirs) in listOf(5.6 to 101.0, 19.9 to 200.0, 20.0 to 80.0, 70.0 to 80.0, 104.6 to 105.0, 113.4 to 113.0, 230.0 to 200.0)) {
            assertEquals(theirs, runtime.eval("String(Math.round(__require('harmonic-oref/main.js', '../oref0/lib/profile/targets').bound_target_range({low:$mgdl,high:$mgdl}).min_bg))").toDouble(), 0.0)
            assertEquals("$mgdl", theirs, target(mgdl), 0.0)
        }
        runtime.close()
    }
}
