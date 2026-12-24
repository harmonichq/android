package com.harmonichq.suggestions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import kotlin.math.exp
import kotlin.math.max
import kotlin.random.Random

/**
 * Carbs on board on made-up readings, worked by hand: a rise of 5 mg/dL above insulin is 1 g, and each
 * reading takes the rise over the 15 minutes before it, per five minutes. What is left of an entry is
 * never more than the digestion curve leaves of it.
 */
class CarbsOnBoardTest {
    // 2026-03-10 15:00 in Phoenix.
    private val now = Instant.parse("2026-03-10T22:00:00Z")
    private val segment = ProfileSegment(0, 1.0, 40.0, 8.0, 110.0)

    private fun ago(minutes: Long): Instant = now - Duration.ofMinutes(minutes)

    /** Seven hours of readings at 100 but for [changed], by the minutes before now. */
    private fun readings(vararg changed: Pair<Long, Double>) = changed.toMap().let { c -> (420L downTo 0L step 5).map { Glucose(ago(it), c[it] ?: 100.0) } }

    private fun of(
        glucose: List<Glucose>,
        carbs: List<Carbs> = emptyList(),
        boluses: List<Bolus> = emptyList(),
        segments: List<ProfileSegment> = listOf(segment),
        at: Instant = now,
    ) = CarbsOnBoard.of(SuggestionInputs(at, glucose, boluses, emptyList(), carbs, PumpProfile(segments), SuggestionLimits(10.0)))

    /** The digestion curve: the share of an entry it leaves after so many [minutes]. */
    private fun share(minutes: Int) = (1 + minutes / 30.0) * exp(-minutes / 30.0)

    private fun assertCarbs(grams: Double, actual: Double?) = assertEquals(grams, actual!!, 1e-9)

    /** 10 over the 15 minutes is 3.33 a step, 2/3 g; then 30 is 10 a step, 2 g. */
    @Test
    fun carbsWithNoBolusAreAbsorbedByTheRise() =
        assertCarbs(20 - 2 / 3.0 - 2, of(readings(5L to 110.0, 0L to 130.0), listOf(Carbs(ago(10), 20.0))))

    /**
     * Level glucose under 12 U given ten minutes ago with 30 g: what insulin took, the carbs gave. Of the
     * bolus 0.01, 0.0333 and 0.0567 had acted at the three readings since, which at 12 U, 40 mg/dL a unit,
     * a third of it a step and 5 mg/dL a gram are 0.32, 1.0667 and 1.8133 g.
     */
    @Test
    fun carbsWithABolusAreAbsorbedAsItActs() {
        val acted = 0.01 + (0.01 + 0.07 / 3) + (0.01 + 0.14 / 3)
        assertCarbs(30 - acted * 12 * 40 / 3 / 5, of(readings(), listOf(Carbs(ago(10), 30.0, CarbSource.WITH_BOLUS)), listOf(Bolus(ago(10), 12.0))))
    }

    @Test
    fun insulinWithNoCarbsLeavesNone() {
        assertCarbs(0.0, of(readings(), boluses = listOf(Bolus(ago(30), 5.0))))
        assertCarbs(0.0, of(readings(5L to 150.0, 0L to 200.0)))
    }

    /** A rise of 100 is 6.7 g, over the 2 g eaten; the rest is not carried over to what is eaten next. */
    @Test
    fun moreAbsorbedThanWasEatenIsNeverUnderNone() {
        val rise = readings(15L to 200.0, 10L to 200.0, 5L to 200.0, 0L to 200.0)
        assertCarbs(0.0, of(rise, listOf(Carbs(ago(20), 2.0))))
        assertCarbs(30.0, of(rise, listOf(Carbs(ago(20), 2.0), Carbs(ago(0), 30.0))))
    }

    /** Carbs digest whether or not glucose rises: of 100 g, about half are left after 50 minutes, 9 g after two hours and 2 g after three. */
    @Test
    fun carbsDigestByTheClockWithoutARise() {
        for (glucose in listOf(readings(), readings(10L to 95.0, 5L to 90.0, 0L to 80.0))) {
            for ((minutes, left) in listOf(0L to 100.0, 30L to 73.6, 50L to 50.4, 60L to 40.6, 90L to 19.9, 120L to 9.2, 180L to 1.7, 300L to 0.05)) {
                assertEquals("$minutes minutes", left, of(glucose, listOf(Carbs(ago(minutes), 100.0)))!!, 0.05)
            }
        }
    }

    /**
     * Issue #185, on an evening made up like Connor's: a meal of 60 g with 8 U, then snacks logged all evening against going
     * low, more than the insulin and the glucose account for. An hour after the last 10 g, what they do not account for is not
     * still to digest: with no digestion curve it read over 50 g.
     */
    @Test
    fun snacksAgainstALowAreNotStillOnBoardHoursLater() {
        val eaten = listOf(330L to 60.0, 280L to 15.0, 270L to 10.0, 230L to 5.0, 215L to 5.0, 200L to 15.0, 60L to 10.0).map { (m, g) -> Carbs(ago(m), g) }
        val falling = (420L downTo 0L step 5).map { Glucose(ago(it), if (it > 330) 120.0 else max(85.0, 120.0 - (330 - it) / 2.0)) }
        val left = of(falling, eaten, listOf(Bolus(ago(330), 8.0)))!!
        assertTrue("$left", left in 3.0..5.0)
    }

    /** The oldest go first: 4 g of what the curve left of the 10 five minutes before, or all it left of the 2 and the rest from the next. */
    @Test
    fun aLaterMealAddsToWhatIsLeft() {
        val rise = readings(0L to 160.0)
        assertCarbs(10 * share(55) - 4 + 20 * share(30), of(rise, listOf(Carbs(ago(60), 10.0), Carbs(ago(30), 20.0))))
        assertCarbs(20 * share(25) - (4 - 2 * share(55)), of(rise, listOf(Carbs(ago(60), 2.0), Carbs(ago(30), 20.0))))
    }

    /** What the curve takes off one entry comes off no other. */
    @Test
    fun whatTheCurveTakesOffOneEntryIsNotTakenOffTheNext() =
        assertCarbs(60 * share(120) + 20 * share(30), of(readings(), listOf(Carbs(ago(120), 60.0), Carbs(ago(30), 20.0))))

    /**
     * On 500 made-up histories, never more than the rises alone leave, which is what the app showed before the curve. So
     * Harmonic's column on the Bolus panel, which has more insulin uncovered with fewer carbs, is never larger for it.
     */
    @Test
    fun theCurveNeverLeavesMoreThanTheRisesAlone() {
        val random = Random(185)
        repeat(500) {
            var level = 120.0
            val glucose = (420L downTo 0L step 5).map { m -> Glucose(ago(m), level).also { level = max(45.0, level + random.nextDouble(-12.0, 12.0)) } }
            val eaten = List(random.nextInt(1, 9)) { Carbs(ago(random.nextLong(0, 340)), random.nextInt(1, 60).toDouble()) }
            // With no insulin and none six hours old, the rises come off the sum of all that was eaten.
            var risesAlone = 0.0
            for (n in 3..glucose.lastIndex) {
                val now = glucose[n].time
                risesAlone += eaten.filter { it.time <= now && it.time > glucose[n - 1].time }.sumOf { it.grams }
                risesAlone = max(0.0, risesAlone - max(0.0, glucose[n].mgdl - glucose[n - 3].mgdl) / 3 / 5)
            }
            val left = of(glucose, eaten)!!
            assertTrue("$left of $risesAlone", left <= risesAlone + 1e-9)
        }
    }

    @Test
    fun carbsAreGoneAfterSixHours() {
        assertTrue(of(readings(), listOf(Carbs(ago(360), 40.0)))!! in 1e-9..0.01)
        assertCarbs(0.0, of(readings(), listOf(Carbs(ago(361), 40.0))))
    }

    /** With no reading 15 minutes before, the rise of 20 is over the last ten, 10 a step; with none 10 before either, over five. */
    @Test
    fun aMissingReadingShortensTheRise() {
        fun missing(vararg minutes: Long) = readings(0L to 120.0).filterNot { r -> minutes.any { r.time == ago(it) } }
        val eaten = listOf(Carbs(ago(5), 20.0))
        assertCarbs(20 - 4 / 3.0, of(missing(), eaten))
        assertCarbs(18.0, of(missing(15), eaten))
        assertCarbs(16.0, of(missing(15, 10), eaten))
        assertCarbs(20 * share(5), of(missing(15, 10, 5), eaten))
    }

    /** Level readings, with none for so many minutes before the newest but those [kept]. */
    private fun gap(next: Long, vararg kept: Long) = readings().filter { r -> r.time == now || r.time < ago(next) || kept.any { r.time == ago(it) } } + Glucose(ago(next), 100.0)

    @Test
    fun aReadingFortyFiveMinutesAgoKeepsThem() = assertCarbs(20 * share(60), of(gap(45), listOf(Carbs(ago(60), 20.0))))

    /** Nothing in the last 45 minutes but the newest reading: none count. */
    @Test
    fun noneCountWithNoOtherReadingInFortyFiveMinutes() = assertCarbs(0.0, of(gap(46), listOf(Carbs(ago(60), 20.0))))

    /** Three points five minutes apart are too few, and a fourth is enough. */
    @Test
    fun noneCountWithUnderFourRecentPoints() {
        assertCarbs(0.0, of(gap(50, 5, 10), listOf(Carbs(ago(60), 20.0))))
        assertCarbs(20 * share(60), of(gap(50, 5, 10, 15), listOf(Carbs(ago(60), 20.0))))
    }

    /**
     * Which gaps leave none to count on: each side of 45 minutes (the newest is a minute old), and of four points five
     * minutes apart; a reading under 39 is a gap. Whether any count is what oref0 v0.7.1 gave for each.
     */
    @Test
    fun noneCountAfterTheGapsOref0CountsNoneAfter() {
        /** Level readings to a newest a minute old, with none for [next] minutes before it but those [kept], one of them [changed]. */
        fun counts(level: Double, next: Long, vararg kept: Long, changed: Pair<Long, Double>? = null, newest: Double = level): Boolean {
            val older = (420L downTo next + 1).filter { it % 5 == 0L } + next + kept.toList()
            val glucose = older.map { Glucose(ago(it + 1), changed?.takeIf { c -> c.first == it }?.second ?: (level + 1)) } + Glucose(ago(1), newest)
            return of(glucose, listOf(Carbs(ago(60), 40.0)), listOf(Bolus(ago(5), 2.0)), listOf(segment.copy(carbRatio = 10.0)))!! > 0
        }
        for ((next, counted) in listOf(15L to true, 20L to true, 44L to true, 45L to false)) assertEquals("$next", counted, counts(60.0, next))
        for ((kept, counted) in listOf(
            listOf(5L, 10L) to false, listOf(5L, 10L, 15L) to true,
            listOf(10L) to false, listOf(15L) to false, listOf(16L) to true, listOf(20L) to true,
            listOf(5L, 13L) to false, listOf(5L, 14L) to false,
            listOf(2L, 5L, 10L) to false, listOf(3L, 6L, 9L) to true,
        )) assertEquals("$kept", counted, counts(60.0, 50, *kept.toLongArray()))
        assertFalse("a reading of 38 is a gap", counts(60.0, 50, 5, 10, 15, changed = 15L to 38.0))
        assertTrue("and one of 39 is not", counts(60.0, 50, 5, 10, 15, changed = 15L to 39.0))
        assertFalse("the newest is under 39", counts(40.0, 50, 5, 10, 15, newest = 12.0))
    }

    /** The rise of a reading the pump rejected is no rise. */
    @Test
    fun aRejectedReadingIsAGap() {
        val rejected = readings(5L to 300.0).map { if (it.time == ago(5)) it.copy(accepted = false) else it }
        assertCarbs(20 * share(30), of(rejected, listOf(Carbs(ago(30), 20.0))))
    }

    @Test
    fun carbsEatenSinceTheNewestReadingCountUpToNow() =
        assertCarbs(15 * share(1), of(readings(), listOf(Carbs(ago(-1), 15.0), Carbs(ago(-3), 30.0)), at = ago(-2)))

    /** The ratio is that of each reading's time of day: 2 mg/dL to the gram from 15:00, and 5 before. */
    @Test
    fun eachReadingTakesItsOwnTimesProfile() {
        val segments = listOf(segment, segment.copy(startMinute = 900, carbRatio = 20.0))
        val rise = readings(5L to 115.0, 0L to 115.0) // 5 a step at both: 1 g, then 2.5 g
        assertCarbs(16.5, of(rise, listOf(Carbs(ago(10), 20.0)), segments = segments))
    }

    @Test
    fun aProfileWithNoFactorAtAReadingIsNoAnswer() {
        assertNull(of(readings(), segments = listOf(segment.copy(isf = 0.0), segment.copy(startMinute = 840))))
        assertNull(of(readings(), segments = listOf(segment.copy(startMinute = 840))))
    }
}
