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
 * [CarbsRequired]'s arithmetic against oref0 v0.7.1's own, on made-up inputs: given oref0's own
 * starting figure, low point, minutes and carbs, it must come to the same grams and ask or not as
 * oref0 did. Every [Theirs] here is what oref0 v0.7.1 gave: it logs them at `determine-basal.js`
 * line 897, and its low point in its reason.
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

    /** What oref0 v0.7.1 worked its grams out from, what it came to, and whether it asked for them. */
    private data class Theirs(val start: Double, val undershoot: Double, val lowest: Double, val minutes: Int, val grams: Int, val carbs: CarbsOnBoard, val asked: Boolean)

    private fun live(inputs: Oref0Inputs): Theirs = runBlocking {
        val s = oref0.suggest(inputs)
        fun find(what: Regex) = s.log.firstNotNullOf { what.find(it) }.groupValues.drop(1).map(String::toDouble)
        val (start, undershoot, minutes, grams) = find(WORKED)
        val (onBoard, entered) = find(CARBS)
        s.carbsReq?.let { assertEquals(CarbsReq(grams.toInt(), minutes.toInt()), it) }
        Theirs(start, undershoot, LOWEST.find(s.reason)!!.groupValues[1].toDouble(), minutes.toInt(), grams.toInt(), CarbsOnBoard(onBoard, entered), s.carbsReq != null)
    }

    /** The port comes to oref0's grams from oref0's figures, and asks or not as it did. */
    private fun assertEqualGrams(theirs: Theirs, segment: ProfileSegment = ROUND) {
        val scheduled = Scheduled.at(NOW, PumpProfile(listOf(segment), 5.0))!!
        val ours = CarbsRequired.required(theirs.start, theirs.lowest, theirs.minutes, scheduled, theirs.carbs)
        assertEquals("grams", theirs.grams, ours.grams)
        assertEquals("asked", theirs.asked, ours.asked)
        assertEquals("the figure they were worked from", scheduled.lowThreshold - theirs.undershoot, ours.headingTo.toDouble(), 0.0)
    }

    @Test
    fun aFallWithInsulinOnBoard() {
        // 80 after a fall of 30, 1 U 40 minutes ago.
        assertEqualGrams(Theirs(45.0, 30.0, 34.0, 10, 5, CarbsOnBoard(0.0, 0.0), asked = true).also { assertEquals(it, live(inputs(80, 30, 1.0 to 40, emptyList()))) })
    }

    @Test
    fun oneGramIsAskedForAndNoneIsNot() {
        // 110 after a fall of 60, 2 U 40 minutes ago; then 95, and 1 U.
        assertEqualGrams(Theirs(40.0, 35.0, 23.0, 45, 1, CarbsOnBoard(0.0, 0.0), asked = true).also { assertEquals(it, live(inputs(110, 60, 2.0 to 40, emptyList()))) })
        assertEqualGrams(Theirs(60.0, 15.0, 38.0, 25, 0, CarbsOnBoard(0.0, 0.0), asked = false).also { assertEquals(it, live(inputs(95, 60, 1.0 to 40, emptyList()))) })
    }

    @Test
    fun aLowInFortyFiveMinutesIsAskedForAndOneInFiftyIsNot() {
        // 110 after a fall of 30, 4 U 40 minutes ago; then a fall of 20, 5 U 30 minutes ago and 10 g 20 minutes ago.
        assertEqualGrams(Theirs(-30.0, 105.0, -27.0, 45, 15, CarbsOnBoard(0.0, 0.0), asked = true).also { assertEquals(it, live(inputs(110, 30, 4.0 to 40, emptyList()))) })
        assertEqualGrams(Theirs(-75.0, 150.0, -49.0, 50, 19, CarbsOnBoard(7.0, 10.0), asked = false).also { assertEquals(it, live(inputs(110, 20, 5.0 to 30, listOf(10.0 to 20L)))) })
    }

    /** The low point is lower in the first and higher in the second. */
    @Test
    fun aStartingFigureUnderFortyTakesTheForecastsLowPointWhenThatIsLower() {
        // 80 after a fall of 60, 2 U 40 minutes ago; then a fall of 30, and 4 U.
        assertEqualGrams(Theirs(10.0, 82.0, -7.0, 10, 15, CarbsOnBoard(0.0, 0.0), asked = true).also { assertEquals(it, live(inputs(80, 60, 2.0 to 40, emptyList()))) })
        assertEqualGrams(Theirs(-60.0, 135.0, -57.0, 10, 26, CarbsOnBoard(0.0, 0.0), asked = true).also { assertEquals(it, live(inputs(80, 30, 4.0 to 40, emptyList()))) })
    }

    /** 40 itself is not under it, though the forecast's low point is 23. */
    @Test
    fun aStartingFigureOfFortyIsUsedAsItIs() {
        // 110 after a fall of 60, 2 U 40 minutes ago.
        assertEqualGrams(Theirs(40.0, 35.0, 23.0, 45, 1, CarbsOnBoard(0.0, 0.0), asked = true).also { assertEquals(it, live(inputs(110, 60, 2.0 to 40, emptyList()))) })
    }

    @Test
    fun carbsOnBoardComeOffLessAQuarterOfWhatWasEntered() {
        // 90 after a fall of 20, insulin 30 minutes ago: 3 U, and 5 U the third time.
        assertEqualGrams(Theirs(-21.0, 96.0, 3.0, 35, 10, CarbsOnBoard(7.0, 10.0), asked = true).also { assertEquals(it, live(inputs(90, 20, 3.0 to 30, listOf(10.0 to 20L)))) })
        assertEqualGrams(Theirs(-21.0, 96.0, 15.0, 35, 8, CarbsOnBoard(14.0, 30.0), asked = true).also { assertEquals(it, live(inputs(90, 20, 3.0 to 30, listOf(30.0 to 60L)))) })
        assertEqualGrams(Theirs(-95.0, 170.0, 30.0, 35, 0, CarbsOnBoard(44.0, 60.0), asked = false).also { assertEquals(it, live(inputs(90, 20, 5.0 to 30, listOf(60.0 to 60L)))) })
        // Under a quarter is left: nothing comes off, and nothing is added.
        assertEqualGrams(Theirs(-21.0, 96.0, -11.0, 30, 15, CarbsOnBoard(0.0, 10.0), asked = true).also { assertEquals(it, live(inputs(90, 20, 3.0 to 30, listOf(10.0 to 60L)))) })
    }

    /** Over a spread of falls of 35, boluses 35 minutes ago and carbs, with a profile that needs oref0's rounding. */
    @Test
    fun theGramsAreEqualOverASpread() {
        val theirs = listOf(
            // 65 now, 1.0 U: no carbs, 15 g, then 40 g.
            Theirs(26.0, 55.5, 15.0, 0, 9, CarbsOnBoard(0.0, 0.0), asked = true),
            Theirs(26.0, 44.5, 40.0, 0, 0, CarbsOnBoard(11.0, 15.0), asked = false),
            Theirs(26.0, 44.5, 34.0, 0, -4, CarbsOnBoard(22.0, 40.0), asked = false),
            // 65 now, 2.6 U: no carbs, 15 g, then 40 g.
            Theirs(-35.0, 108.5, -38.0, 0, 19, CarbsOnBoard(0.0, 0.0), asked = true),
            Theirs(-35.0, 105.5, 10.0, 0, 11, CarbsOnBoard(11.0, 15.0), asked = true),
            Theirs(-35.0, 105.5, 0.0, 0, 6, CarbsOnBoard(22.0, 40.0), asked = true),
            // 65 now, 4.3 U: no carbs, 15 g, then 40 g.
            Theirs(-101.0, 171.5, -96.0, 0, 29, CarbsOnBoard(0.0, 0.0), asked = true),
            Theirs(-101.0, 171.5, -53.0, 0, 22, CarbsOnBoard(11.0, 15.0), asked = true),
            Theirs(-101.0, 171.5, -35.0, 0, 17, CarbsOnBoard(22.0, 40.0), asked = true),
            // 85 now, 1.0 U: no carbs, 15 g, then 40 g.
            Theirs(46.0, 24.5, 35.0, 30, 1, CarbsOnBoard(0.0, 0.0), asked = true),
            Theirs(46.0, 24.5, 60.0, 40, -7, CarbsOnBoard(11.0, 15.0), asked = false),
            Theirs(46.0, 24.5, 54.0, 45, -12, CarbsOnBoard(22.0, 40.0), asked = false),
            // 85 now, 2.6 U: no carbs, 15 g, then 40 g.
            Theirs(-15.0, 88.5, -18.0, 25, 13, CarbsOnBoard(0.0, 0.0), asked = true),
            Theirs(-15.0, 85.5, 30.0, 30, 5, CarbsOnBoard(11.0, 15.0), asked = true),
            Theirs(-15.0, 85.5, 20.0, 30, 0, CarbsOnBoard(22.0, 40.0), asked = false),
            // 85 now, 4.3 U: no carbs, 15 g, then 40 g.
            Theirs(-81.0, 151.5, -76.0, 20, 24, CarbsOnBoard(0.0, 0.0), asked = true),
            Theirs(-81.0, 151.5, -33.0, 25, 16, CarbsOnBoard(11.0, 15.0), asked = true),
            Theirs(-81.0, 151.5, -15.0, 25, 12, CarbsOnBoard(22.0, 40.0), asked = true),
            // 105 now, 1.0 U: no carbs, 15 g, then 40 g.
            Theirs(66.0, 4.5, 55.0, 100, -8, CarbsOnBoard(0.0, 0.0), asked = false),
            Theirs(66.0, 4.5, 80.0, 240, -28, CarbsOnBoard(11.0, 15.0), asked = false),
            Theirs(66.0, 4.5, 74.0, 240, -33, CarbsOnBoard(22.0, 40.0), asked = false),
            // 105 now, 2.6 U: no carbs, 15 g, then 40 g.
            Theirs(5.0, 68.5, 2.0, 55, 7, CarbsOnBoard(0.0, 0.0), asked = false),
            Theirs(5.0, 65.5, 50.0, 85, -4, CarbsOnBoard(11.0, 15.0), asked = false),
            Theirs(5.0, 65.5, 40.0, 240, -22, CarbsOnBoard(22.0, 40.0), asked = false),
            // 105 now, 4.3 U: no carbs, 15 g, then 40 g.
            Theirs(-61.0, 131.5, -57.0, 40, 19, CarbsOnBoard(0.0, 0.0), asked = true),
            Theirs(-61.0, 131.5, -14.0, 50, 11, CarbsOnBoard(11.0, 15.0), asked = false),
            Theirs(-61.0, 131.5, 5.0, 50, 6, CarbsOnBoard(22.0, 40.0), asked = false),
            // 125 now, 1.0 U: no carbs, 15 g, then 40 g.
            Theirs(86.0, -15.5, 75.0, 240, -24, CarbsOnBoard(0.0, 0.0), asked = false),
            Theirs(86.0, -15.5, 100.0, 240, -31, CarbsOnBoard(11.0, 15.0), asked = false),
            Theirs(86.0, -15.5, 94.0, 240, -36, CarbsOnBoard(22.0, 40.0), asked = false),
            // 125 now, 2.6 U: no carbs, 15 g, then 40 g.
            Theirs(25.0, 48.5, 22.0, 85, 1, CarbsOnBoard(0.0, 0.0), asked = false),
            Theirs(25.0, 45.5, 70.0, 240, -21, CarbsOnBoard(11.0, 15.0), asked = false),
            Theirs(25.0, 45.5, 60.0, 240, -26, CarbsOnBoard(22.0, 40.0), asked = false),
            // 125 now, 4.3 U: no carbs, 15 g, then 40 g.
            Theirs(-41.0, 111.5, -37.0, 60, 14, CarbsOnBoard(0.0, 0.0), asked = false),
            Theirs(-41.0, 111.5, 6.0, 80, 5, CarbsOnBoard(11.0, 15.0), asked = false),
            Theirs(-41.0, 111.5, 25.0, 90, -1, CarbsOnBoard(22.0, 40.0), asked = false),
        )
        var row = 0
        for (to in listOf(65, 85, 105, 125)) for (bolus in listOf(1.0, 2.6, 4.3)) for (carbs in listOf(null, 15.0 to 25L, 40.0 to 75L)) {
            assertEquals(theirs[row++], live(inputs(to, fall = 35, bolus = bolus to 35, carbs = listOfNotNull(carbs), segment = UNEVEN)))
        }
        for (t in theirs) assertEqualGrams(t, UNEVEN)
        assertTrue(theirs.count { it.asked } >= 10 && theirs.count { !it.asked } >= 10)
    }

    /** 40 g eaten an hour ago with 2 U on board, then a gap of [next] minutes before the newest reading, [to], but for the readings [kept]. */
    private fun afterAGap(to: Int, next: Long, vararg kept: Long): Oref0Inputs {
        val i = inputs(to, fall = 0, bolus = 2.0 to 5, carbs = listOf(40.0 to 60), segment = ROUND.copy(carbRatio = 10.0))
        val newest = i.glucose.last()
        val older = i.glucose.filter { it.time < newest.time - Duration.ofMinutes(next) } + (kept.toList() + next).map { Glucose(newest.time - Duration.ofMinutes(it), 0.0) }
        return i.copy(glucose = older.map { it.copy(mgdl = to + 1.0) }.sortedBy { it.time } + newest)
    }

    /** With the reading so many minutes before the newest at [mgdl]. */
    private fun Oref0Inputs.reading(back: Long, mgdl: Double) = glucose.last().time.let { newest ->
        copy(glucose = glucose.map { if (it.time == newest - Duration.ofMinutes(back)) it.copy(mgdl = mgdl) else it })
    }

    /**
     * Carbs whose absorbing nobody could see do not hold back the asking, on Harmonic's own carbs on board.
     * The grams are oref0's, then Harmonic's: each takes its own forecast's low point when that is under where the insulin leads.
     */
    @Test
    fun carbsEatenBeforeAGapDoNotHoldBackTheAsking() {
        fun assertAsks(theirs: Theirs, harmonics: Int, inputs: Oref0Inputs) {
            assertEquals(theirs, live(inputs))
            assertEquals(theirs.carbs, CarbsOnBoard.of(inputs))
            assertEqualGrams(theirs, ROUND.copy(carbRatio = 10.0))
            val ours = CarbsRequired.at(inputs, onBoard = 2.0) as CarbsAnswer.Needed
            assertEquals(harmonics to 0, ours.grams to ours.lowInMinutes)
        }
        assertAsks(Theirs(-10.0, 86.0, -11.0, 0, 22, CarbsOnBoard(0.0, 40.0), asked = true), 21, afterAGap(70, 50, 5))
        assertAsks(Theirs(-20.0, 95.0, -18.0, 0, 24, CarbsOnBoard(0.0, 40.0), asked = true), 24, afterAGap(60, 50))
    }

    /** Over 60 with no other reading in the last 45 minutes, oref0 v0.7.1 took glucose for unchanged ("CGM data is unchanged") and stopped before it got to carbs. */
    @Test
    fun aLoneReadingOver60AfterAGapAsksForNone() {
        val inputs = afterAGap(70, 50)
        val theirs = runBlocking { oref0.suggest(inputs) }
        assertTrue(theirs.reason, theirs.reason.startsWith("CGM data is unchanged"))
        assertEquals(null, theirs.carbsReq)
        assertEquals(CarbsAnswer.None(0.0), CarbsRequired.at(inputs, onBoard = 2.0))
    }

    /**
     * Which gaps leave none to count on: each side of 45 minutes (the newest is a minute old), and of four points five
     * minutes apart; a reading under 39 is a gap. Each is with whether oref0 v0.7.1 counted any.
     */
    @Test
    fun carbsOnBoardCountAfterTheGapsOref0CountsThemAfter() {
        for ((inputs, theirs) in listOf(
            afterAGap(60, 15) to true,
            afterAGap(60, 20) to true,
            afterAGap(60, 44) to true,
            afterAGap(60, 45) to false,
            afterAGap(60, 50, 5, 10) to false,
            afterAGap(60, 50, 5, 10, 15) to true,
            afterAGap(60, 50, 10) to false,
            afterAGap(60, 50, 15) to false,
            afterAGap(60, 50, 16) to true,
            afterAGap(60, 50, 20) to true,
            afterAGap(60, 50, 5, 13) to false,
            afterAGap(60, 50, 5, 14) to false,
            afterAGap(60, 50, 2, 5, 10) to false,
            afterAGap(60, 50, 3, 6, 9) to true,
            afterAGap(60, 50, 5, 10, 15).reading(15, 38.0) to false,
            afterAGap(60, 50, 5, 10, 15).reading(15, 39.0) to true,
            afterAGap(40, 50, 5, 10, 15).reading(0, 12.0) to false,
        )) {
            assertEquals(theirs, live(inputs).carbs.grams > 0)
            assertEquals("${inputs.glucose.takeLast(5)}", theirs, CarbsOnBoard.of(inputs)!!.grams > 0)
        }
    }

    /** What was entered is the total oref0 v0.7.1's meal step counted, each written here, though the carbs on board are worked out another way. */
    @Test
    fun carbsEnteredAreTheOnesOref0Counts() {
        fun assertEntered(entered: Double, vararg carbs: Pair<Double, Long>, glucose: (Long) -> Double = { if (it > 60) 150.0 else 120.0 + it / 2 }) {
            val inputs = inputs(to = 120, fall = 0, bolus = 0.1 to 200, carbs = carbs.toList())
                .let { i -> i.copy(glucose = i.glucose.map { it.copy(mgdl = glucose(Duration.between(it.time, NOW).toMinutes())) }) }
            assertEquals("oref0", entered, live(inputs).carbs.entered, 0.0)
            assertEquals(entered, CarbsOnBoard.of(inputs)!!.entered, 0.0)
        }
        assertEntered(80.0, 60.0 to 60, 20.0 to 20)
        assertEntered(30.0, 30.0 to 359)
        assertEntered(0.0, 30.0 to 360)
        assertEntered(20.0, 0.5 to 40, 20.0 to 20)
        // 30 g absorbed in a rise four hours ago, then 20 g: only the 20 g are what is on board.
        assertEntered(20.0, 30.0 to 300, 20.0 to 20) { ago ->
            when {
                ago > 290 -> 100.0
                ago > 230 -> 100.0 + (290 - ago) * 3
                ago > 60 -> 280.0 - (230 - ago) * 0.8
                else -> 144.0 - (60 - ago) * 0.4
            }
        }
    }
}
