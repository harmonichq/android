package com.harmonichq.suggestions

import com.harmonichq.clock.PumpClock
import com.harmonichq.suggestions.ForecastAnswer.Stop
import com.harmonichq.suggestions.StopLog.Kind
import com.harmonichq.suggestions.StopLog.Record
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** Basal missed while the pump was stopped (#378), on made-up readings, a made-up profile and a made-up pump's history. */
class MissedBasalTest {
    // 2026-03-10 15:00 in Phoenix, ten seconds after the newest reading. Insulin came back three minutes before that reading.
    private val newest = Instant.parse("2026-03-10T22:00:00Z")
    private val now = newest.plusSeconds(10)
    private val back = ago(3)
    private val stopped = BasalStop(ago(48), back)

    private fun ago(minutes: Long): Instant = newest - Duration.ofMinutes(minutes)

    // How much it adds, through the suggestion.

    /** Steady at 150, but for [mgdl] of the readings from so many minutes before the newest. */
    private fun inputs(
        stop: BasalStop? = stopped, basalRate: Double = 0.8, correctionFactor: Double = 100.0, target: Double = 100.0, largestMinutes: Int = 30,
        boluses: List<Bolus> = emptyList(), segments: List<ProfileSegment>? = null, mgdl: (Long) -> Double = { 150.0 + it % 2 },
    ) = SuggestionInputs(
        now, (99L downTo 0L).map { Glucose(ago(it * 5), mgdl(it * 5)) }, boluses, emptyList(), emptyList(),
        PumpProfile(segments ?: listOf(ProfileSegment(0, basalRate, correctionFactor, 9.0, target))),
        SuggestionLimits(10.0, largestMinutes), stop = stop,
    )

    private fun at(inputs: SuggestionInputs, onBoard: Double = 0.0, carbsAsked: Boolean = false) = ForecastSuggestion.at(inputs, onBoard, carbsAsked)
    private fun figures(answer: ForecastAnswer) = (answer as? ForecastAnswer.Amount)?.figures ?: (answer as ForecastAnswer.None).figures!!
    private fun missed(inputs: SuggestionInputs) = figures(at(inputs)).missedBasal
    private fun amount(inputs: SuggestionInputs, onBoard: Double = 0.0) = at(inputs, onBoard) as ForecastAnswer.Amount

    /** 45 minutes at 0.80 U/h is 0.60 U. */
    @Test
    fun halfOfWhatIsNeededAndMissedIsSuggested() {
        val without = amount(inputs(stop = null, correctionFactor = 300.0))
        val with = amount(inputs(correctionFactor = 300.0))
        assertEquals(0.60, with.figures.missedBasal, 1e-9)
        assertEquals(without.figures.needed + 0.60, with.figures.needed, 1e-9)
        assertEquals(without.figures.copy(needed = with.figures.needed, missedBasal = with.figures.missedBasal), with.figures)
        assertEquals((with.figures.needed / 2 * 20).toInt() * 5, with.hundredths)
        assertTrue("${without.hundredths} to ${with.hundredths}", with.hundredths > without.hundredths)
        assertEquals("what it would have been", without.hundredths, with.withoutMissedBasal)
        assertEquals(without.hundredths, without.withoutMissedBasal)
        assertEquals(0.0, without.figures.missedBasal, 0.0)
    }

    @Test
    fun theProfilesRateIsCountedHourByHour() {
        // 15:00 less 48 minutes is 14:12; 18 minutes at 0.60 to 14:30, then 27 at 1.20 to 14:57.
        val segments = listOf(ProfileSegment(0, 0.6, 100.0, 9.0, 100.0), ProfileSegment(14 * 60 + 30, 1.2, 100.0, 9.0, 100.0))
        assertEquals(0.18 + 0.54, missed(inputs(segments = segments)), 1e-9)
    }

    @Test
    fun aRiseSinceTheStopBeganComesOff() {
        // 20 mg/dL since the reading at 50 minutes, 2 before the stop: 0.20 U at 100 a unit.
        assertEquals(0.40, missed(inputs { if (it >= 50) 150.0 else 170.0 + (it - 0) / 1000.0 }), 1e-9)
        // 80 mg/dL is more than was missed.
        assertEquals(0.0, missed(inputs { if (it >= 50) 150.0 else 230.0 - it / 1000.0 }), 0.0)
        // A small fall adds nothing.
        assertEquals(0.60, missed(inputs { if (it >= 50) 170.0 else 160.0 + it / 1000.0 }), 1e-9)
    }

    @Test
    fun aFallOfMoreThanTwentyDuringTheStopAddsNothing() {
        assertEquals(0.60, missed(inputs { if (it == 25L) 150.0 else 170.0 + it % 2 / 10.0 }), 0.01)
        assertEquals("though it came back up", 0.0, missed(inputs { if (it == 25L) 149.0 else 170.0 + it % 2 / 10.0 }), 0.0)
    }

    @Test
    fun withNoReadingWhereTheStopBeganItAddsNothing() {
        val some = inputs()
        fun without(vararg minutes: Long) = some.copy(glucose = some.glucose.filter { g -> minutes.none { g.time == ago(it) } })
        assertEquals("55 minutes ago is 7 before it", 0.60, missed(without(50)), 0.02)
        assertEquals(0.0, missed(without(50, 55)), 0.0)
        assertEquals("one the pump rejected is none", 0.0, missed(some.copy(glucose = some.glucose.map { it.copy(accepted = it.time != ago(50) && it.time != ago(55)) })), 0.0)
    }

    @Test
    fun glucoseLowOrHeadingBelowTargetOrAskingForCarbsAddsNothing() {
        assertEquals(0.0, missed(inputs(target = 180.0)), 0.0)
        val low = at(inputs(target = 80.0) { 59.0 + it % 2 }) as ForecastAnswer.None
        assertEquals(Stop.GLUCOSE_LOW, low.stop)
        assertEquals(0.0, low.figures!!.missedBasal, 0.0)
        val carbs = at(inputs(), carbsAsked = true) as ForecastAnswer.None
        assertEquals(Stop.CARBS_ASKED, carbs.stop)
        assertEquals(0.0, carbs.figures!!.missedBasal, 0.0)
    }

    @Test
    fun itStandsForReadingsInTheFirstFifteenMinutes() {
        fun ended(minutes: Long) = missed(inputs(stop = BasalStop(ago(minutes + 45), ago(minutes))))
        assertEquals(0.60, ended(0), 0.02)
        assertEquals(0.60, ended(15), 0.02)
        assertEquals(0.0, ended(16), 0.0)
        assertEquals("a reading from before insulin was back", 0.0, missed(inputs(stop = BasalStop(ago(45), newest.plusSeconds(5)))), 0.0)
    }

    @Test
    fun aBolusSinceUsesItUpAndOneFromBeforeIsTakenOffAsEver() {
        assertEquals("however small, and whoever gave it", 0.0, missed(inputs(boluses = listOf(Bolus(ago(1), 0.05)))), 0.0)
        assertEquals(0.0, missed(inputs(boluses = listOf(Bolus(back, 0.05)))), 0.0)
        assertEquals("the clocks wobble", 0.0, missed(inputs(boluses = listOf(Bolus(back.minusSeconds(40), 0.05)))), 0.0)
        val before = figures(at(inputs(boluses = listOf(Bolus(now - Duration.ofMinutes(60), 1.0)))))
        assertEquals(0.60, before.missedBasal, 0.02)
        assertEquals((before.lowest - 100) / 100 - 0.48 + before.missedBasal, before.needed, 1e-9)
    }

    @Test
    fun maxOnBoardHoldsAsEver() {
        val capped = amount(inputs(), onBoard = 9.8)
        assertEquals("half of the 0.20 U left", 10, capped.hundredths)
        assertEquals(Stop.TOO_SMALL, (at(inputs(), onBoard = 10.0) as ForecastAnswer.None).stop)
    }

    @Test
    fun itMakesABolusOfNoMoreThanThirtyMinutesOfBasal() {
        // Two hours missed is 1.60 U; 30 minutes at 0.80 U/h is 0.40 U.
        val long = BasalStop(ago(123), back)
        assertEquals(40, amount(inputs(stop = long)).hundredths)
        assertEquals("whatever Largest is", 40, amount(inputs(stop = long, largestMinutes = 120)).hundredths)
        assertEquals("a Largest set lower holds", 20, amount(inputs(stop = long, largestMinutes = 15)).hundredths)
        val more = inputs(stop = long, largestMinutes = 120, correctionFactor = 20.0)
        assertEquals("nor less than with none missed", amount(more.copy(stop = null)).hundredths, amount(more).hundredths)
        assertTrue(amount(more).hundredths > 40)
    }

    @Test
    fun theBolusPanelDoesNotCountIt() {
        val moment = Moment(now, true, true, false, true, false, LastBolus.None, inputs(), onBoard = 0.0)
        val none = moment.copy(inputs = inputs(stop = null))
        assertEquals(Suggestions().compare(none, 20, 110), Suggestions().compare(moment, 20, 110))
    }

    // Which stop counts, from the pump's own history.

    private val offset = ZoneOffset.ofHours(-7)
    private fun wall(at: Instant) = at.epochSecond + offset.totalSeconds - 1199145600L
    private val clock = generateSequence(ago(13 * 60)) { it + Duration.ofMinutes(5) }.takeWhile { it <= now }
        .fold(PumpClock.unmeasured(ZoneId.of("America/Phoenix"))) { clock, at -> clock.measured(wall(at), at) }

    /** A basal record each five minutes for ten hours, and [more], by how many minutes ago. */
    private fun log(vararg more: Pair<Long, Kind>, newer: Long? = 0, lost: (Record) -> Boolean = { false }): StopLog {
        val all = ((0L..120).map { it * 5 + 1 to Kind.OTHER } + more).sortedByDescending { it.first }
            .mapIndexed { i, (minutes, kind) -> 1_000L + i to Record(kind, wall(ago(minutes))) }.toMap()
        val here = all.filterValues { !lost(it) }
        return StopLog(here, newer?.let { all.keys.max() + it }) { range -> range.all(here::containsKey) }
    }

    private fun stop(log: StopLog, exercising: Boolean? = false) = MissedBasal.stop(log, clock, now, exercising)
    private val his = arrayOf(48L to Kind.STOPPED_BY_WEARER, 3L to Kind.RESUMED)

    @Test
    fun aStopHeMadeOfThirtyMinutesCounts() {
        assertEquals(stopped, stop(log(*his)))
        assertEquals(BasalStop(ago(33), back), stop(log(33L to Kind.STOPPED_BY_WEARER, 3L to Kind.RESUMED)))
        assertNull(stop(log(32L to Kind.STOPPED_BY_WEARER, 3L to Kind.RESUMED)))
        assertNull("with none", stop(log()))
        assertNull("still stopped", stop(log(48L to Kind.STOPPED_BY_WEARER)))
    }

    @Test
    fun aStopHeDidNotMakeOrThatHasNoRecordDoesNot() {
        assertNull(stop(log(48L to Kind.STOPPED, 3L to Kind.RESUMED)))
        assertNull("an alarm in the middle", stop(log(48L to Kind.STOPPED_BY_WEARER, 20L to Kind.STOPPED, 3L to Kind.RESUMED)))
        assertNull(stop(log(3L to Kind.RESUMED)))
    }

    @Test
    fun ofTwoStopsTheLastAloneCounts() {
        val before = arrayOf(120L to Kind.STOPPED_BY_WEARER, 60L to Kind.RESUMED)
        assertEquals(stopped, stop(log(*before, *his)))
        assertNull("a short one drops what was left", stop(log(48L to Kind.STOPPED_BY_WEARER, 14L to Kind.RESUMED, 12L to Kind.STOPPED_BY_WEARER, 3L to Kind.RESUMED)))
        assertNull("so does one still on", stop(log(*his, 2L to Kind.STOPPED_BY_WEARER)))
    }

    @Test
    fun aRefillOrSiteChangeFromHalfAnHourBeforeItRulesItOut() {
        for (minutes in listOf(77L, 40L, 2L)) assertNull("$minutes minutes ago", stop(log(*his, minutes to Kind.SITE)))
        assertEquals(stopped, stop(log(*his, 79L to Kind.SITE)))
    }

    @Test
    fun exerciseInTheThreeHoursBeforeItEndedOrSinceRulesItOut() {
        for (minutes in listOf(182L, 40L, 2L)) assertNull("$minutes minutes ago", stop(log(*his, minutes to Kind.EXERCISE)))
        assertEquals(stopped, stop(log(*his, 184L to Kind.EXERCISE)))
        assertNull("on now", stop(log(*his), exercising = true))
        assertNull("not known", stop(log(*his), exercising = null))
    }

    @Test
    fun whileARecordIsMissingNothingCounts() {
        assertNull("the pump has a newer one", stop(log(*his, newer = 1)))
        assertNull("the pump did not say", stop(log(*his, newer = null)))
        assertNull(stop(log(*his) { it.pumpTimeSec == wall(ago(101)) }))
        assertEquals("one from long before", stopped, stop(log(*his) { it.pumpTimeSec == wall(ago(301)) }))
        val short = log(*his).let { l -> StopLog(l.records.filterValues { it.pumpTimeSec > wall(ago(100)) }, l.newest, l.has) }
        assertNull("the phone's records begin too late", stop(short))
    }

    @Test
    fun aStopThatCannotBeDatedDoesNotCount() {
        assertNull(MissedBasal.stop(log(*his), PumpClock.unmeasured(ZoneId.of("America/Phoenix")), now, exercising = false))
        // The pump's clock was set an hour back while the phone was away, during the stop.
        val away = PumpClock.unmeasured(ZoneId.of("America/Phoenix")).measured(wall(ago(600)), ago(600)).measured(wall(now) - 3600, now)
        assertNull(MissedBasal.stop(log(*his), away, now, exercising = false))
    }

    @Test
    fun thePumpIsAskedForItsNewestRecordsOnlyAroundTheEndOfAStop() {
        fun awaits(vararg more: Pair<Long, Kind>) = MissedBasal.awaits(log(*more), clock, now)
        assertTrue(awaits(48L to Kind.STOPPED_BY_WEARER))
        assertTrue(awaits(*his))
        assertFalse(awaits())
        assertFalse(awaits(148L to Kind.STOPPED_BY_WEARER, 60L to Kind.RESUMED))
    }
}
