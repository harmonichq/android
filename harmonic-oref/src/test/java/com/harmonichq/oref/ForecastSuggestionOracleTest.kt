package com.harmonichq.oref

import com.harmonichq.oref.ForecastAnswer.Stop
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.time.Duration
import java.time.Instant

/**
 * The refusals [ForecastSuggestion] ports against the vendored oref0's own, both given the same
 * made-up inputs. oref0 allows a microbolus when it suggests one; its reason says which check it
 * stopped at, so no case passes by another.
 */
class ForecastSuggestionOracleTest {
    companion object {
        private lateinit var oref0: Oref0

        @BeforeClass @JvmStatic
        fun start() = runBlocking { oref0 = Oref0.start() }

        @AfterClass @JvmStatic
        fun stop() = oref0.close()

        private val NOW = Instant.parse("2026-03-10T22:00:00Z")
        private val PROFILE = PumpProfile(listOf(ProfileSegment(0, 1.0, 40.0, 8.0, 110.0)), insulinHours = 5.0)

        private fun minutesAgo(m: Long): Instant = NOW - Duration.ofMinutes(m)

        /** Ten hours of readings, the newest a minute old: level at [from], then in a straight line to [to] over the last hour. */
        private fun glucose(from: Double, to: Double) = (120 downTo 0).map { back ->
            Glucose(minutesAgo(back * 5L + 1), Math.round(to - (to - from) * minOf(back, 12) / 12.0).toDouble())
        }

        private fun List<Glucose>.newest(mgdl: Double) = dropLast(1) + last().copy(mgdl = mgdl)

        private fun List<Glucose>.later(minutes: Long) = map { it.copy(time = it.time + Duration.ofMinutes(minutes)) }

        /** Control-IQ's five-minute rows for ten hours: at the profile's rate, and at [rate] over the last [minutes]. */
        private fun controlIq(rate: Double = 1.0, minutes: Long = 0) = (600L downTo 5L step 5).map {
            BasalDelivery(minutesAgo(it), 5.0, if (it <= minutes) rate else 1.0, profileUnitsPerHour = 1.0)
        }

        private val RISE = glucose(150.0, 210.0)

        private fun inputs(
            glucose: List<Glucose> = RISE,
            boluses: List<Bolus> = emptyList(),
            basal: List<BasalDelivery> = controlIq(),
            maxOnBoard: Double = 10.0,
        ) = Oref0Inputs(NOW, glucose, boluses, basal, emptyList(), PROFILE, Oref0Settings(maxOnBoard, 4.0))
    }

    /** The port, given oref0's insulin on board as the pump's, so both hold one figure against Max on board. */
    private fun ours(inputs: Oref0Inputs, theirs: Oref0Suggestion) = ForecastSuggestion.at(inputs, onBoard = theirs.iob, carbsAsked = false)

    /** oref0 suggests nothing, for the reason [says], and the port stops at [stop]. */
    private fun bothStop(stop: Stop, says: String, inputs: Oref0Inputs) = runBlocking {
        val theirs = oref0.suggest(inputs)
        assertEquals(theirs.reason, 0.0, theirs.smbUnits, 0.0)
        assertTrue(theirs.reason, theirs.reason.contains(says))
        val ours = ours(inputs, theirs) as ForecastAnswer.None
        assertEquals(stop, ours.stop)
        assertNotNull(ours.figures)
    }

    /** oref0 suggests nothing, for the reason [says], and the port, which reads Harmonic's forecast there, suggests a bolus. */
    private fun onlyOref0Stops(says: String, inputs: Oref0Inputs) = runBlocking {
        val theirs = oref0.suggest(inputs)
        assertEquals(theirs.reason, 0.0, theirs.smbUnits, 0.0)
        assertTrue(theirs.reason, theirs.reason.contains(says))
        val ours = ours(inputs, theirs)
        assertTrue("$ours", ours is ForecastAnswer.Amount)
    }

    /** Both suggest a bolus. */
    private fun bothAllow(inputs: Oref0Inputs) = runBlocking {
        val theirs = oref0.suggest(inputs)
        assertTrue(theirs.reason, theirs.smbUnits > 0)
        val ours = ours(inputs, theirs)
        assertTrue("$ours", ours is ForecastAnswer.Amount)
    }

    @Test
    fun aPlainRiseIsAllowedByBoth() = bothAllow(inputs())

    @Test
    fun aReadingTwelveMinutesOldOrFiveAheadIsAllowedByBoth() {
        bothAllow(inputs(RISE.later(-11)))
        bothAllow(inputs(RISE.later(6)))
    }

    @Test
    fun aReadingJustPastTwelveMinutesOldOrFiveAhead() {
        bothStop(Stop.READING_AGE, "BG data is too old", inputs(RISE.map { it.copy(time = it.time - Duration.ofSeconds(666)) }))
        bothStop(Stop.READING_AGE, "BG data is too old", inputs(RISE.map { it.copy(time = it.time + Duration.ofSeconds(366)) }))
    }

    @Test
    fun aRiseOfExactlyAFifthIsAllowedByBothAndOneMoreByNeither() {
        bothAllow(inputs(glucose(160.0, 160.0).newest(200.0)))
        bothStop(Stop.GLUCOSE_JUMPED, "maxDelta", inputs(glucose(159.0, 159.0).newest(200.0)))
    }

    /** Every reading is 38: oref0 sees the value itself only with no real reading before it. */
    @Test
    fun aSensorsErrorValue() = bothStop(Stop.SENSOR_ERROR, "CGM is calibrating", inputs(glucose(38.0, 38.0)))

    /** oref0's meal step has averaged the 38 into the 205 before it, so oref0 stops only at its low forecast. */
    @Test
    fun aLoneSensorsErrorValueIsNamedOnlyByThePort() = runBlocking {
        val inputs = inputs(RISE.newest(38.0))
        val theirs = oref0.suggest(inputs)
        assertEquals(121.5, theirs.bg!!, 0.0)
        assertEquals(theirs.reason, 0.0, theirs.smbUnits, 0.0)
        assertTrue(theirs.reason, theirs.reason.contains("minGuardBG -338<75"))
        assertFalse(theirs.reason, theirs.reason.contains("CGM is calibrating"))
        assertEquals(Stop.SENSOR_ERROR, (ours(inputs, theirs) as ForecastAnswer.None).stop)
    }

    @Test
    fun aReadingThirteenMinutesOld() = bothStop(Stop.READING_AGE, "BG data is too old", inputs(RISE.later(-12)))

    @Test
    fun aReadingSixMinutesAhead() = bothStop(Stop.READING_AGE, "BG data is too old", inputs(RISE.later(7)))

    @Test
    fun unchangedGlucose() = bothStop(Stop.GLUCOSE_UNCHANGED, "CGM data is unchanged", inputs(glucose(200.0, 200.0)))

    @Test
    fun aRiseOverAFifth() = bothStop(Stop.GLUCOSE_JUMPED, "maxDelta", inputs(RISE.newest(270.0)))

    @Test
    fun glucoseUnderTheLowThreshold() = bothStop(Stop.GLUCOSE_LOW, "<75", inputs(glucose(50.0, 74.0)))

    @Test
    fun insulinOnBoardOverMaxOnBoard() =
        bothStop(Stop.OVER_MAX_ON_BOARD, "> max_iob", inputs(boluses = listOf(Bolus(minutesAgo(90), 1.0)), maxOnBoard = 0.2))

    @Test
    fun aBolusTwoMinutesAgo() =
        bothStop(Stop.JUST_BOLUSED, "to microbolus again", inputs(boluses = listOf(Bolus(minutesAgo(2), 0.3))))

    /** Both count the age to a tenth of a minute, so this one is 3.0 minutes old. */
    @Test
    fun aBolusThreeMinutesAndTwoSecondsAgo() =
        bothStop(Stop.JUST_BOLUSED, "to microbolus again", inputs(boluses = listOf(Bolus(minutesAgo(3).minusSeconds(2), 0.3))))

    @Test
    fun oref0sLowForecastDoesNotStopThePort() =
        onlyOref0Stops("minGuardBG 58<75", inputs(glucose(140.0, 150.0), basal = controlIq(rate = 5.0, minutes = 120)))

    @Test
    fun oref0sEventualBgUnderTargetDoesNotStopThePort() =
        onlyOref0Stops("Eventual BG 89 < 110", inputs(glucose(170.0, 180.0), basal = controlIq(rate = 5.0, minutes = 120)))
}
