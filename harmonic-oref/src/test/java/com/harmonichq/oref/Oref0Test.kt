package com.harmonichq.oref

import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.time.Duration
import java.time.Instant

/** The advisor through its public interface, on made-up readings. */
class Oref0Test {
    companion object {
        private lateinit var oref0: Oref0

        @BeforeClass @JvmStatic
        fun start() = runBlocking { oref0 = Oref0.start() }

        @AfterClass @JvmStatic
        fun stop() = oref0.close()

        // 2026-03-10 15:00 in Phoenix.
        private val NOW = Instant.parse("2026-03-10T22:00:00Z")
        private val PROFILE = PumpProfile(
            listOf(
                ProfileSegment(0, 0.8, 45.0, 9.0, 110.0),
                ProfileSegment(360, 1.1, 40.0, 7.0, 110.0),
                ProfileSegment(720, 0.9, 45.0, 8.0, 110.0),
            ),
            insulinHours = 5.0,
        )
        private val SETTINGS = Oref0Settings(maxIob = 6.0, maxBasal = 3.6)

        private fun minutesAgo(m: Long): Instant = NOW - Duration.ofMinutes(m)

        /** Readings every 5 minutes for 3 hours, in a straight line from [from] to [to]. */
        private fun line(from: Double, to: Double) = (180L downTo 0L step 5).map { m ->
            Glucose(minutesAgo(m), Math.round(to - (to - from) * m / 180.0).toDouble())
        }

        /** Control-IQ's 5-minute rows for 12 hours, at [rate]. */
        private fun controlIq(rate: Double) = (720L downTo 5L step 5).map { BasalDelivery(minutesAgo(it), 5.0, rate) }

        private fun inputs(
            glucose: List<Glucose>,
            basal: List<BasalDelivery> = controlIq(0.9),
            boluses: List<Bolus> = emptyList(),
            carbs: List<Carbs> = emptyList(),
        ) = Oref0Inputs(NOW, glucose, boluses, basal, carbs, PROFILE, SETTINGS)
    }

    @Test
    fun suggestsAMicrobolusOnARiseWithNothingOnBoard() = runBlocking {
        val s = oref0.suggest(inputs(line(140.0, 210.0)))
        assertEquals(0.5, s.smbUnits, 1e-9)
        assertTrue(s.reason, s.reason.contains("Microbolusing 0.5U"))
        assertEquals(245.0, s.eventualBg!!, 1e-9)
        assertNotNull(s.predictions.iob)
        assertNull(s.error)
    }

    @Test
    fun suggestsNoneWhenGlucoseIsHeadingLow() = runBlocking {
        val s = oref0.suggest(inputs(line(140.0, 78.0)))
        assertEquals(0.0, s.smbUnits, 0.0)
        assertTrue(s.reason, s.reason.contains("<75"))
        assertEquals(0.0, s.informationalTempBasal!!.unitsPerHour, 0.0)
    }

    /** A fall with insulin on board that a zero basal cannot catch: oref0's own carbs, and the minutes it gives them. */
    @Test
    fun asksForCarbsWhenAFallGoesLowEvenWithTheBasalCut() = runBlocking {
        val s = oref0.suggest(inputs(line(150.0, 95.0), boluses = listOf(Bolus(minutesAgo(40), 3.0))))
        val carbs = s.carbsReq!!
        assertTrue(s.reason, s.reason.contains("${carbs.grams} add'l carbs req w/in ${carbs.withinMinutes}m"))
        assertTrue("grams ${carbs.grams}", carbs.grams >= 1)
        assertTrue("minutes ${carbs.withinMinutes}", carbs.withinMinutes!! <= 45)
        assertEquals(0.0, s.smbUnits, 0.0)
    }

    @Test
    fun asksForNoCarbsOnARise() = runBlocking {
        assertNull(oref0.suggest(inputs(line(140.0, 210.0))).carbsReq)
    }

    @Test
    fun countsControlIqsExtraBasalAsInsulinOnBoard() = runBlocking {
        val readings = line(160.0, 200.0)
        val atProfile = oref0.suggest(inputs(readings, basal = controlIq(0.9)))
        val aboveProfile = oref0.suggest(inputs(readings, basal = controlIq(2.4)))
        assertEquals(0.0, atProfile.iob!!, 0.06)
        assertTrue("IOB ${aboveProfile.iob}", aboveProfile.iob!! > 2.0)
        assertTrue(aboveProfile.smbUnits < atProfile.smbUnits)
    }

    @Test
    fun waitsAfterAnyBolusControlIqsIncluded() = runBlocking {
        val s = oref0.suggest(inputs(line(170.0, 195.0), boluses = listOf(Bolus(minutesAgo(2), 0.6))))
        assertEquals(0.0, s.smbUnits, 0.0)
        assertTrue(s.reason, s.reason.contains("to microbolus again"))
    }

    @Test
    fun countsCarbsOnBoard() = runBlocking {
        val s = oref0.suggest(
            inputs(line(110.0, 175.0), boluses = listOf(Bolus(minutesAgo(50), 5.0)), carbs = listOf(Carbs(minutesAgo(50), 45.0))),
        )
        assertTrue("COB ${s.cob}", s.cob!! > 0)
        assertNotNull(s.predictions.cob)
    }

    @Test
    fun suggestsNothingFromOldGlucose() = runBlocking {
        val old = line(150.0, 220.0).map { it.copy(time = it.time - Duration.ofMinutes(30)) }
        val s = oref0.suggest(inputs(old))
        assertEquals(0.0, s.smbUnits, 0.0)
        assertTrue(s.reason, s.reason.contains("BG data is too old"))
    }

    @Test
    fun saysSoWhenThereIsNoGlucose() = runBlocking {
        val s = oref0.suggest(inputs(emptyList()))
        assertEquals(0.0, s.smbUnits, 0.0)
        assertEquals("No glucose reading to work from", s.error)
    }

    /** The page's "Used by oref0" (#166): the settings of the segment in force, and Max on board. */
    @Test
    fun givesWhatItUsedAndForecastsFromTheReading() = runBlocking {
        val s = oref0.suggest(inputs(line(140.0, 210.0)))
        assertEquals(Used(target = 110.0, carbRatio = 8.0, correctionFactor = 45.0, maxOnBoard = 6.0), s.used)
        assertEquals(s.bg!!, s.predictions.iob!!.first(), 0.0)
        assertTrue(!s.bolusJustGiven)
    }

    @Test
    fun saysWhenABolusWasJustGiven() = runBlocking {
        val s = oref0.suggest(inputs(line(140.0, 260.0), boluses = listOf(Bolus(minutesAgo(1), 0.1))))
        assertTrue(s.reason, s.bolusJustGiven)
        assertEquals(0.0, s.smbUnits, 0.0)
    }

    /** Flat readings: oref0 refuses in its reason alone, with no error and no eventual BG. */
    @Test
    fun refusesUnchangedReadingsWithNoEventualBg() = runBlocking {
        val s = oref0.suggest(inputs(line(140.0, 140.0)))
        assertNull(s.error)
        assertNull(s.eventualBg)
        assertTrue(s.reason, s.reason.startsWith("CGM data is unchanged"))
    }
}
