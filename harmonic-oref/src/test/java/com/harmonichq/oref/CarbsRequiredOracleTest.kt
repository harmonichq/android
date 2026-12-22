package com.harmonichq.oref

import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.time.Duration
import java.time.Instant

/**
 * [CarbsRequired]'s arithmetic against the vendored oref0's own, on made-up inputs: given oref0's own
 * starting figure, low point, minutes and carbs, it must come to the same grams and ask or not as
 * oref0 does. oref0 logs them at `determine-basal.js` line 897, and its low point in its reason.
 */
class CarbsRequiredOracleTest {
    companion object {
        private lateinit var oref0: Oref0

        @BeforeClass @JvmStatic
        fun start() = runBlocking { oref0 = Oref0.start() }

        @AfterClass @JvmStatic
        fun stop() = oref0.close()

        private val NOW = Instant.parse("2026-03-10T22:00:00Z")
        private val ROUND = ProfileSegment(0, 1.0, 40.0, 8.0, 110.0)

        /** Values that need oref0's rounding, and a low threshold of 70.5. */
        private val UNEVEN = ProfileSegment(0, 0.7384, 42.77, 7.3, 101.0)

        private fun minutesAgo(m: Long): Instant = NOW - Duration.ofMinutes(m)

        private val CARBS = Regex("""COB: (\S+) / (\S+)""")
        private val WORKED = Regex("""naive_eventualBG: (\S+) bgUndershoot: (\S+) zeroTempDuration: (\S+) zeroTempEffect: \S+ carbsReq: (\S+)""")
        private val LOWEST = Regex("""minGuardBG (-?[\d.]+)""")
    }

    /** Glucose [to] now, having fallen [fall] over the last hour, with a bolus and carbs so many minutes ago. */
    private fun inputs(to: Int, fall: Int, bolus: Pair<Double, Long>, carbs: List<Pair<Double, Long>>, segment: ProfileSegment = ROUND) = Oref0Inputs(
        NOW,
        (120 downTo 0).map { back -> Glucose(minutesAgo(back * 5L + 1), Math.round(to + fall * minOf(back, 12) / 12.0).toDouble()) },
        listOf(Bolus(minutesAgo(bolus.second), bolus.first)),
        (600L downTo 5L step 5).map { BasalDelivery(minutesAgo(it), 5.0, segment.basalRate) },
        carbs.map { (grams, ago) -> Carbs(minutesAgo(ago), grams) },
        PumpProfile(listOf(segment), 5.0),
        Oref0Settings(10.0, 4.0),
    )

    /** What oref0 worked its grams out from, and what it came to. */
    private class Theirs(val start: Double, val undershoot: Double, val lowest: Double, val minutes: Int, val grams: Int, val carbs: CarbsOnBoard, val asked: CarbsReq?)

    private fun theirs(inputs: Oref0Inputs): Theirs = runBlocking {
        val s = oref0.suggest(inputs)
        fun find(what: Regex) = s.log.firstNotNullOf { what.find(it) }.groupValues.drop(1).map(String::toDouble)
        val (start, undershoot, minutes, grams) = find(WORKED)
        val (onBoard, entered) = find(CARBS)
        Theirs(start, undershoot, LOWEST.find(s.reason)!!.groupValues[1].toDouble(), minutes.toInt(), grams.toInt(), CarbsOnBoard(onBoard, entered), s.carbsReq)
    }

    private fun assertEqualGrams(theirs: Theirs, scheduled: Scheduled) {
        val ours = CarbsRequired.required(theirs.start, theirs.lowest, theirs.minutes, scheduled, theirs.carbs)
        assertEquals("grams", theirs.grams, ours.grams)
        assertEquals("asked", theirs.asked != null, ours.asked)
        assertEquals("the figure they were worked from", scheduled.lowThreshold - theirs.undershoot, ours.headingTo.toDouble(), 0.0)
    }

    /** Both come to [grams] in [minutes], and [asked] or not. */
    private fun both(grams: Int, minutes: Int, asked: Boolean, to: Int, fall: Int, bolus: Pair<Double, Long>, vararg carbs: Pair<Double, Long>): Theirs {
        val inputs = inputs(to, fall, bolus, carbs.toList())
        val theirs = theirs(inputs)
        assertEquals("oref0's grams and minutes", grams to minutes, theirs.grams to theirs.minutes)
        assertEquals("oref0 asks", if (asked) CarbsReq(grams, minutes) else null, theirs.asked)
        assertEqualGrams(theirs, Scheduled.at(NOW, inputs.profile)!!)
        return theirs
    }

    @Test
    fun aFallWithInsulinOnBoard() {
        both(5, 10, true, to = 80, fall = 30, bolus = 1.0 to 40)
    }

    @Test
    fun oneGramIsAskedForAndNoneIsNot() {
        both(1, 45, true, to = 110, fall = 60, bolus = 2.0 to 40)
        both(0, 25, false, to = 95, fall = 60, bolus = 1.0 to 40)
    }

    @Test
    fun aLowInFortyFiveMinutesIsAskedForAndOneInFiftyIsNot() {
        both(15, 45, true, to = 110, fall = 30, bolus = 4.0 to 40)
        both(19, 50, false, to = 110, fall = 20, bolus = 5.0 to 30, 10.0 to 20)
    }

    @Test
    fun aStartingFigureUnderFortyTakesTheForecastsLowPointWhenThatIsLower() {
        val lower = both(15, 10, true, to = 80, fall = 60, bolus = 2.0 to 40)
        assertTrue(lower.start < 40 && lower.lowest < lower.start)
        val higher = both(26, 10, true, to = 80, fall = 30, bolus = 4.0 to 40)
        assertTrue(higher.start < 40 && higher.lowest > higher.start)
    }

    /** 40 itself is not under it, though the forecast's low point is 23. */
    @Test
    fun aStartingFigureOfFortyIsUsedAsItIs() {
        val theirs = both(1, 45, true, to = 110, fall = 60, bolus = 2.0 to 40)
        assertEquals(40.0 to 23.0, theirs.start to theirs.lowest)
    }

    @Test
    fun carbsOnBoardComeOffLessAQuarterOfWhatWasEntered() {
        fun assertCarbs(left: Double, entered: Double, theirs: Theirs) = assertEquals(CarbsOnBoard(left, entered), theirs.carbs)
        assertCarbs(7.0, 10.0, both(10, 35, true, to = 90, fall = 20, bolus = 3.0 to 30, 10.0 to 20))
        assertCarbs(14.0, 30.0, both(8, 35, true, to = 90, fall = 20, bolus = 3.0 to 30, 30.0 to 60))
        assertCarbs(44.0, 60.0, both(0, 35, false, to = 90, fall = 20, bolus = 5.0 to 30, 60.0 to 60))
        // Under a quarter is left: nothing comes off, and nothing is added.
        assertCarbs(0.0, 10.0, both(15, 30, true, to = 90, fall = 20, bolus = 3.0 to 30, 10.0 to 60))
    }

    /** Over a spread of falls, boluses and carbs, with a profile that needs oref0's rounding. */
    @Test
    fun theGramsAreEqualOverASpread() {
        val asked = ArrayList<Boolean>()
        for (to in listOf(65, 85, 105, 125)) for (bolus in listOf(1.0, 2.6, 4.3)) for (carbs in listOf(null, 15.0 to 25L, 40.0 to 75L)) {
            val inputs = inputs(to, fall = 35, bolus = bolus to 35, carbs = listOfNotNull(carbs), segment = UNEVEN)
            val theirs = theirs(inputs)
            assertEqualGrams(theirs, Scheduled.at(NOW, inputs.profile)!!)
            asked += theirs.asked != null
        }
        assertTrue("$asked", asked.count { it } >= 10 && asked.count { !it } >= 10)
    }

    /** What was entered is the total oref0's meal step counts, though the carbs on board are worked out another way. */
    @Test
    fun carbsEnteredAreTheOnesOref0Counts() {
        fun both(entered: Double, vararg carbs: Pair<Double, Long>, glucose: (Long) -> Double = { if (it > 60) 150.0 else 120.0 + it / 2 }) {
            val inputs = inputs(to = 120, fall = 0, bolus = 0.1 to 200, carbs = carbs.toList())
                .let { i -> i.copy(glucose = i.glucose.map { it.copy(mgdl = glucose(Duration.between(it.time, NOW).toMinutes())) }) }
            assertEquals("oref0", entered, theirs(inputs).carbs.entered, 0.0)
            assertEquals(entered, CarbsOnBoard.of(inputs)!!.entered, 0.0)
        }
        both(80.0, 60.0 to 60, 20.0 to 20)
        both(30.0, 30.0 to 359)
        both(0.0, 30.0 to 360)
        both(20.0, 0.5 to 40, 20.0 to 20)
        // 30 g absorbed in a rise four hours ago, then 20 g: only the 20 g are what is on board.
        both(20.0, 30.0 to 300, 20.0 to 20) { ago ->
            when {
                ago > 290 -> 100.0
                ago > 230 -> 100.0 + (290 - ago) * 3
                ago > 60 -> 280.0 - (230 - ago) * 0.8
                else -> 144.0 - (60 - ago) * 0.4
            }
        }
    }
}
