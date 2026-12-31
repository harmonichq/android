package com.harmonichq.suggestions

import com.harmonichq.forecast.PumpForecast
import com.harmonichq.suggestions.ForecastAnswer.Cause
import com.harmonichq.suggestions.ForecastAnswer.Stop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sin

/**
 * How much is suggested and from what forecast, on made-up readings, a made-up profile and a made-up On board.
 * [ForecastSuggestionOracleTest] sets the refusals beside oref0's own.
 */
class ForecastSuggestionTest {
    // 2026-03-10 15:00 in Phoenix, ten seconds after the newest reading.
    private val newest = Instant.parse("2026-03-10T22:00:00Z")
    private val now = newest.plusSeconds(10)

    /** Before the newest reading. */
    private fun ago(minutes: Long): Instant = newest - Duration.ofMinutes(minutes)

    /** The glucose of the reading [back] cycles before the newest: a slow wave, well above target. */
    private fun mgdl(back: Int) = 170 + 15 * sin(back / 7.0)

    private fun readings(count: Int) = (count - 1 downTo 0).map { Glucose(ago(it * 5L), mgdl(it)) }

    private fun inputs(
        glucose: List<Glucose> = readings(100),
        boluses: List<Bolus> = emptyList(),
        basal: List<BasalDelivery> = emptyList(),
        carbs: List<Carbs> = emptyList(),
        maxOnBoard: Double = 10.0,
        largestMinutes: Int = 120,
        basalRate: Double = 1.0,
        correctionFactor: Double = 40.0,
        target: Double = 80.0,
    ) = SuggestionInputs(
        now, glucose, boluses, basal, carbs,
        PumpProfile(listOf(ProfileSegment(0, basalRate, correctionFactor, 9.0, target))),
        SuggestionLimits(maxOnBoard, largestMinutes),
    )

    private fun at(inputs: SuggestionInputs, onBoard: Double? = 0.0, carbsAsked: Boolean = false) = ForecastSuggestion.at(inputs, onBoard, carbsAsked)

    private fun amount(inputs: SuggestionInputs, onBoard: Double? = 0.0) = at(inputs, onBoard) as ForecastAnswer.Amount

    private fun none(inputs: SuggestionInputs, onBoard: Double? = 0.0, carbsAsked: Boolean = false) = at(inputs, onBoard, carbsAsked) as ForecastAnswer.None

    private fun stop(inputs: SuggestionInputs, onBoard: Double? = 0.0) = none(inputs, onBoard).stop

    private fun cause(inputs: SuggestionInputs, onBoard: Double? = 0.0) = (at(inputs, onBoard) as ForecastAnswer.NoAnswer).cause

    // How much.

    /** The correction factor, to the tenth the rule reads, at which about [units] are needed with no bolus acting. */
    private fun factorFor(units: Double) = Math.round((amount(inputs()).figures.lowest - 80) / units * 10) / 10.0

    @Test
    fun halfOfWhatIsNeededIsSuggested() {
        val factor = factorFor(1.03)
        val a = amount(inputs(correctionFactor = factor))
        assertEquals(50, a.hundredths) // 0.515 U, down to a 0.05 U step
        assertEquals((a.figures.lowest - 80) / factor, a.figures.stillNeeded, 1e-9)
        assertEquals(a.figures.line.min(), a.figures.lowest, 0.0)
        assertEquals(24, a.figures.line.size)
        assertEquals(listOf(170.0, 80.0, factor), listOf(a.figures.bloodSugar, a.figures.target, a.figures.correctionFactor))
    }

    /** Six units, 40% of them at once an hour ago and the rest over two hours (#324). */
    private fun running() = inputs(
        boluses = listOf(Bolus(ago(60), 2.4, 77)) + (0L..11L).map { Bolus(ago(5 * it), 0.15, 77, later = true) },
        correctionFactor = 5.0,
    ).copy(toCome = 1.8)

    @Test
    fun whatAnExtendedBolusIsStillToGiveComesOffWhatIsNeeded() {
        val running = running()
        val figures = amount(running).figures
        val before = amount(running.copy(toCome = 0.0))
        assertEquals(before.figures.needed - 1.8, figures.needed, 1e-9)
        assertEquals(before.figures.bolusInsulinActing + 1.8, figures.bolusInsulinActing, 1e-9)
        assertEquals(1.8, figures.toCome, 0.0)
        assertEquals("a piece of five minutes is not a bolus he just had", false, figures.bolusWait)
        assertTrue(amount(running).hundredths <= before.hundredths)
        // No more than with the whole of it given at the start, by the same line.
        val whole = (figures.lowest - 80) / 5 - 6.0 * ForecastSuggestion.shareStillToAct(60.0 + 10 / 60.0)
        assertTrue("${figures.needed} of $whole", figures.needed <= whole)
        assertEquals(Stop.JUST_BOLUSED, stop(running.copy(boluses = running.boluses + Bolus(ago(1), 0.1, 78))))
    }

    @Test
    fun whatAnExtendedBolusIsStillToGiveTakesRoomUnderMaxOnBoard() {
        val running = running().let { it.copy(settings = it.settings.copy(maxOnBoard = 4.0)) }
        assertEquals("half of 4 - 1 - 1.8", 60, amount(running, onBoard = 1.0).hundredths)
        assertEquals(Stop.OVER_MAX_ON_BOARD, stop(running, onBoard = 2.3))
        assertEquals(true, none(running, onBoard = 2.3).figures!!.atMaxOnBoard)
        assertEquals("half of 4 - 2.3", 85, amount(running.copy(toCome = 0.0), onBoard = 2.3).hundredths)
    }

    /** #399: down to the pre-bolus's own target, by the same rule. */
    @Test
    fun whileAPreBolusIsPendingItAimsAtThatOnesTarget() {
        val usual = inputs(correctionFactor = 40.0, target = 110.0)
        val lower = amount(usual.copy(preBolus = PreBolusAim(80, now.plusSeconds(600))))
        assertEquals(80.0, lower.figures.target, 0.0)
        assertEquals((lower.figures.lowest - 80) / 40, lower.figures.needed, 1e-9)
        assertEquals(amount(usual).figures.needed + 30 / 40.0, lower.figures.needed, 1e-9)
        assertEquals("as with a profile whose target is 80", amount(inputs(correctionFactor = 40.0)).hundredths, lower.hundredths)
        assertTrue(lower.hundredths > amount(usual).hundredths)
    }

    /** What a pre-bolus's Finish takes off for a suggestion: what goes past the insulin still needed to reach the profile's target. */
    @Test
    fun whatGoesBelowTheUsualTargetIsWhatIsPastTheNeedToReachIt() {
        val usual = inputs(correctionFactor = 40.0, target = 110.0)
        val need = (amount(usual).figures.needed * 100)
        val lower = amount(usual.copy(preBolus = PreBolusAim(80, now.plusSeconds(600)))).figures
        assertEquals("all of it is needed anyway", 0, lower.belowUsualTarget(need.toInt()))
        assertEquals(30, lower.belowUsualTarget(ceil(need).toInt() + 30))
        val under = inputs(correctionFactor = 40.0, target = 200.0).copy(preBolus = PreBolusAim(80, now.plusSeconds(600)))
        assertEquals("already forecast below the usual target: all of it", 25, amount(under).figures.belowUsualTarget(25))
        assertEquals("at the usual target", 0, amount(usual).figures.belowUsualTarget(500))
    }

    @Test
    fun aPreBolusTargetOverTheProfilesChangesNothing() {
        val usual = inputs(target = 110.0)
        assertEquals(at(usual), at(usual.copy(preBolus = PreBolusAim(130, now.plusSeconds(600)))))
    }

    /** At 110 that is 75, and at 80 it would be 60. */
    @Test
    fun aPreBolusLeavesTheLowThresholdTheProfiles() {
        val aim = PreBolusAim(80, now.plusSeconds(600))
        val low = inputs(readings(100).map { it.copy(mgdl = it.mgdl - 98) }, target = 110.0) // the newest is 72
        assertEquals(Stop.GLUCOSE_LOW, stop(low.copy(preBolus = aim)))
        val glucose = readings(100).map { it.copy(mgdl = it.mgdl - 60) }
        val edge = none(inputs(glucose, target = 200.0)).figures!!.lowest * 2 - 40
        assertEquals(Stop.FORECAST_LOW, stop(inputs(glucose, target = ceil(edge)).copy(preBolus = aim)))
    }

    @Test
    fun whatMaxOnBoardLeavesIsHalvedToo() {
        // 3.00 U less 2.50 U on board leaves 0.50 U; what is needed is not capped.
        val a = amount(inputs(maxOnBoard = 3.0, correctionFactor = factorFor(2.0)), onBoard = 2.5)
        assertEquals(25, a.hundredths)
        assertEquals(2.0, a.figures.stillNeeded, 0.01)
    }

    /** 3.0 less 2.7 is a hair under 0.3 in doubles; rounded to 3 places as oref0 does, half of it is 0.15 U. */
    @Test
    fun whatIsLeftIsRoundedToThreePlacesBeforeItIsHalved() {
        assertEquals(15, amount(inputs(maxOnBoard = 3.0, correctionFactor = factorFor(2.0)), onBoard = 2.7).hundredths)
    }

    @Test
    fun insulinOnBoardAtMaxOnBoardLeavesNothing() {
        assertEquals(Stop.TOO_SMALL, stop(inputs(maxOnBoard = 3.0), onBoard = 3.0))
        assertEquals(Stop.OVER_MAX_ON_BOARD, stop(inputs(maxOnBoard = 3.0), onBoard = 3.001))
    }

    /** 30 minutes at 0.50 U/h is 0.25 U, which oref0's rounding makes 0.3 U. */
    @Test
    fun largestIsRoundedToATenthHalfUp() {
        val factor = factorFor(2.0)
        assertEquals(30, amount(inputs(largestMinutes = 30, basalRate = 0.5, correctionFactor = factor)).hundredths)
        assertEquals(40, amount(inputs(largestMinutes = 45, basalRate = 0.5, correctionFactor = factor)).hundredths)
    }

    @Test
    fun largestIsThirtyMinutesOfBasalWhenTheSettingsNameNone() {
        val plain = inputs(correctionFactor = factorFor(2.0)).let { it.copy(settings = SuggestionLimits(10.0)) }
        assertEquals(50, amount(plain).hundredths)
    }

    @Test
    fun underTheSmallestStepNothingIsSuggested() {
        assertEquals(Stop.TOO_SMALL, stop(inputs(correctionFactor = factorFor(0.096))))
        assertEquals(5, amount(inputs(correctionFactor = factorFor(0.104))).hundredths)
    }

    @Test
    fun bolusInsulinStillActingIsTakenOffInFull() {
        fun acting(vararg boluses: Bolus) = amount(inputs(boluses = boluses.toList(), correctionFactor = 10.0)).figures.bolusInsulinActing

        fun before(minutes: Long) = now - Duration.ofMinutes(minutes)
        assertEquals(0.96, acting(Bolus(before(60), 2.0)), 1e-9)
        // 3 U at 100 minutes, a third of the way from 0.27 to 0.14; 2 U at 150; 20 U at 222, two fifths of the way from 0.005 to 0.
        assertEquals(0.68 + 0.14 + 0.06, acting(Bolus(before(100), 3.0), Bolus(before(150), 2.0), Bolus(before(222), 20.0)), 1e-9)
        assertEquals(0.0, acting(Bolus(before(225), 3.0)), 0.0)

        val a = amount(inputs(boluses = listOf(Bolus(before(60), 2.0)), correctionFactor = 20.0))
        assertEquals((a.figures.lowest - 80) / 20 - 0.96, a.figures.stillNeeded, 1e-9)
    }

    @Test
    fun aLowestThatIsNotANumberStopsIt() {
        val broken = readings(100).toMutableList().also { it[50] = it[50].copy(mgdl = Double.NaN) }
        assertEquals(ForecastAnswer.None(Stop.FORECAST_LOW, figures = null), none(inputs(glucose = broken)))
    }

    /** A low forecast from glucose that is itself above the low threshold, which is half of target and 40 together. */
    @Test
    fun aLowestUnderTheLowThresholdStopsIt() {
        val glucose = readings(100).map { it.copy(mgdl = it.mgdl - 60) }
        val edge = at(inputs(glucose)).let { (it as? ForecastAnswer.Amount)?.figures ?: (it as ForecastAnswer.None).figures!! }.lowest * 2 - 40
        assertEquals(Stop.FORECAST_LOW, stop(inputs(glucose, target = ceil(edge))))
        assertEquals(Stop.TOO_SMALL, stop(inputs(glucose, target = floor(edge))))
    }

    @Test
    fun glucoseOfTenOrThirtyEightIsASensorError() {
        fun at(mgdl: Double) = stop(inputs(readings(100).let { it.dropLast(1) + it.last().copy(mgdl = mgdl) }))
        assertEquals(Stop.SENSOR_ERROR, at(10.0))
        assertEquals(Stop.SENSOR_ERROR, at(38.0))
        assertEquals(Stop.GLUCOSE_LOW, at(60.0)) // the low threshold itself
        assertEquals("the sensor's LOW, as the phone passes it", Stop.GLUCOSE_LOW, at(40.0))
    }

    /** The sensor says HIGH: the last reading with a value is not where glucose is. */
    @Test
    fun aNewestReadingWithNoValueIsASensorError() {
        assertTrue(at(inputs()) is ForecastAnswer.Amount)
        assertEquals(Stop.SENSOR_ERROR, stop(inputs().copy(newestHasNoValue = true)))
    }

    /** To a tenth of a minute: 12.0 old and 5.0 ahead are allowed. */
    @Test
    fun aReadingOverTwelveMinutesOldOrOverFiveAheadIsStopped() {
        fun aged(seconds: Long) = inputs().copy(now = newest.plusSeconds(seconds))
        amount(aged(720))
        assertEquals(Stop.READING_AGE, stop(aged(726)))
        amount(aged(-300))
        assertEquals(Stop.READING_AGE, stop(aged(-306)))
    }

    @Test
    fun aRiseOverAFifthOfGlucoseIsAJump() {
        fun risenFrom(mgdl: Double) = inputs(readings(100).map { it.copy(mgdl = if (it.time == newest) 200.0 else mgdl) })
        amount(risenFrom(160.0)) // 40 is a fifth of 200
        assertEquals(Stop.GLUCOSE_JUMPED, stop(risenFrom(159.0)))
    }

    /** After the reading's own checks, and before what the forecast says. */
    @Test
    fun aReadingThatAsksForCarbsStopsIt() {
        fun newest(change: (Glucose) -> Glucose) = inputs(readings(100).let { it.dropLast(1) + change(it.last()) })
        assertEquals(Stop.CARBS_ASKED, none(inputs(), carbsAsked = true).stop)
        assertEquals(Stop.CARBS_ASKED, none(newest { it.copy(mgdl = 60.0) }, carbsAsked = true).stop)
        assertEquals(Stop.READING_REJECTED, none(newest { it.copy(accepted = false) }, carbsAsked = true).stop)
    }

    @Test
    fun aRejectedNewestReadingStopsIt() {
        val rejected = readings(100).let { it.dropLast(1) + it.last().copy(accepted = false) }
        assertEquals(Stop.READING_REJECTED, stop(inputs(glucose = rejected)))
    }

    /** Whatever stops a suggestion, its figures are those a bolus would have had. */
    @Test
    fun aNoneCarriesTheForecastsFigures() {
        val figures = amount(inputs()).figures
        assertEquals(listOf(false, false), listOf(figures.atMaxOnBoard, figures.bolusWait))
        assertEquals(ForecastAnswer.None(Stop.CARBS_ASKED, figures), none(inputs(), carbsAsked = true))
        assertEquals(ForecastAnswer.None(Stop.TOO_SMALL, figures), none(inputs(largestMinutes = 1)))
        // At Max on board, not over it.
        assertEquals(ForecastAnswer.None(Stop.TOO_SMALL, figures.copy(atMaxOnBoard = true)), none(inputs(maxOnBoard = 3.0), onBoard = 3.0))
        val waiting = none(inputs(boluses = listOf(Bolus(now - Duration.ofMinutes(3), 0.3))))
        assertEquals(Stop.JUST_BOLUSED, waiting.stop)
        assertTrue(waiting.figures!!.bolusWait)
        val high = none(inputs(target = 200.0)).figures!!
        assertEquals(0.0, high.stillNeeded, 0.0)
        assertTrue("only the Bolus panel's comparison reads it under zero", high.needed < 0)
    }

    // No answer.

    @Test
    fun aMissingValueIsNoAnswer() {
        assertEquals("On board", Cause.VALUE_MISSING, cause(inputs(), onBoard = null))
        assertEquals("a reading", Cause.VALUE_MISSING, cause(inputs(glucose = emptyList())))
        assertEquals("the profile", Cause.VALUE_MISSING, cause(inputs().copy(profile = PumpProfile(emptyList()))))
    }

    @Test
    fun aCorrectionFactorNotAboveZeroIsNoAnswer() {
        assertEquals(Cause.CORRECTION_FACTOR, cause(inputs(correctionFactor = 0.0)))
        assertEquals(Cause.CORRECTION_FACTOR, cause(inputs(correctionFactor = -40.0)))
    }

    @Test
    fun theModelIsWarmedUpAfterNinetyCycles() {
        assertEquals(Cause.NOT_WARMED_UP, cause(inputs(glucose = readings(90))))
        amount(inputs(glucose = readings(91)))
        assertEquals(Cause.NOT_WARMED_UP, cause(inputs(glucose = readings(100).map { it.copy(accepted = false) })))
    }

    /** A bolus dated after now, which the curve has no share for. */
    @Test
    fun whatThrowsIsNoAnswer() {
        val a = at(inputs(boluses = listOf(Bolus(now.plusSeconds(60), 1.0)))) as ForecastAnswer.NoAnswer
        assertEquals(Cause.FAILED, a.cause)
        assertNotNull(a.error)
    }

    // The forecast, against the model fed the same cycles directly.

    /** The line after 100 cycles of the wave, each cycle [back] before the newest given what the arguments say. */
    private fun line(
        insulin: Map<Int, Double> = emptyMap(),
        carbs: Map<Int, Double> = emptyMap(),
        reading: (Int) -> List<PumpForecast.Reading> = { listOf(PumpForecast.Reading(mgdl(it), accepted = true, steps = 1)) },
    ): List<Double> {
        val model = PumpForecast()
        return (99 downTo 0).map { model.cycle(reading(it), insulin[it] ?: 0.0, carbs[it] ?: 0.0) }.last().ahead
    }

    private fun assertLine(expected: List<Double>, inputs: SuggestionInputs) {
        // A correction factor this small needs so much that no bolus still acting hides the line.
        val profile = inputs.profile.copy(segments = inputs.profile.segments.map { it.copy(isf = 1.0) })
        val line = amount(inputs.copy(profile = profile)).figures.line
        assertEquals(expected.size, line.size)
        expected.forEachIndexed { i, mgdl -> assertEquals("${5 * (i + 1)} minutes ahead", mgdl, line[i], 1e-9) }
    }

    @Test
    fun eachReadingIsACycleWithTheInsulinAndCarbsOfItsFiveMinutes() {
        val inputs = inputs(
            // One at a reading's own time goes with it, one just after with the next.
            boluses = listOf(Bolus(ago(20), 1.0), Bolus(ago(20).plusSeconds(1), 0.4)),
            // 1.2 U/h over the profile for 10 minutes, over three cycles: 2, 5 and 3 minutes of it.
            basal = listOf(BasalDelivery(ago(52), 10.0, 2.0, profileUnitsPerHour = 0.8)),
            carbs = listOf(Carbs(ago(20), 30.0, CarbSource.WITH_BOLUS), Carbs(ago(60), 15.0)),
        )
        assertLine(
            line(insulin = mapOf(4 to 1.0, 3 to 0.4, 10 to 0.04, 9 to 0.1, 8 to 0.06), carbs = mapOf(4 to 30.0)),
            inputs,
        )
    }

    @Test
    fun theFirstCycleTakesTheFiveMinutesBeforeIt() {
        val first = ago(99 * 5L)
        val inputs = inputs(boluses = listOf(Bolus(first - Duration.ofMinutes(4), 3.0), Bolus(first - Duration.ofMinutes(5), 9.0)))
        assertLine(line(insulin = mapOf(99 to 3.0)), inputs)
    }

    /** The profile's rate is 0.8 U/h before noon in Phoenix and 1.2 after; 15:00 is 180 minutes past noon. */
    @Test
    fun basalWithNoProfileRateOfItsOwnTakesTheProfilesForThatTimeOfDay() {
        val rows = listOf(BasalDelivery(ago(205), 5.0, 2.0), BasalDelivery(ago(105), 5.0, 2.0))
        val profile = PumpProfile(listOf(ProfileSegment(0, 0.8, 40.0, 9.0, 80.0), ProfileSegment(720, 1.2, 40.0, 9.0, 80.0)))
        assertLine(line(insulin = mapOf(40 to 1.2 / 12, 20 to 0.8 / 12)), inputs(basal = rows).copy(profile = profile))
    }

    /** Nor does the profile have a rate for then: it is not guessed, and nothing is suggested. */
    @Test
    fun basalWithNoRateKnownForItsTimeGivesNoAnswer() {
        val fromNoon = PumpProfile(listOf(ProfileSegment(720, 1.2, 40.0, 9.0, 80.0)))
        val inputs = inputs(basal = listOf(BasalDelivery(ago(205), 5.0, 0.0))).copy(profile = fromNoon)
        assertTrue(at(inputs) is ForecastAnswer.NoAnswer)
        assertTrue(CarbsRequired.at(inputs) is CarbsAnswer.NoAnswer)
    }

    /** 60 g with a bolus, then two hours with no reading: the bolus and its carbs act on through the gap. */
    @Test
    fun aGapIsACycleWithNoReadingForEachFiveMinutes() {
        val gap = 6..28 // 23 missing, so the reading after it is 24 steps on
        val glucose = readings(100).filterNot { (Duration.between(it.time, newest).toMinutes() / 5).toInt() in gap }
        val inputs = inputs(glucose, boluses = listOf(Bolus(ago(145), 5.0)), carbs = listOf(Carbs(ago(145), 60.0, CarbSource.WITH_BOLUS)))
        assertLine(
            line(insulin = mapOf(29 to 5.0), carbs = mapOf(29 to 60.0)) { back ->
                if (back in gap) emptyList() else listOf(PumpForecast.Reading(mgdl(back), accepted = true, steps = if (back == 5) 24 else 1))
            },
            inputs,
        )
    }

    @Test
    fun insulinGivenInAGapGoesInTheCycleItWasGivenIn() {
        val glucose = readings(100).filterNot { it.time in ago(50)..ago(30) }
        assertLine(
            line(insulin = mapOf(8 to 2.0)) { back ->
                if (back in 6..10) emptyList() else listOf(PumpForecast.Reading(mgdl(back), accepted = true, steps = if (back == 5) 6 else 1))
            },
            inputs(glucose, boluses = listOf(Bolus(ago(42), 2.0))),
        )
    }

    @Test
    fun aGapOverThreeHoursStartsTheModelAgain() {
        // Eighty readings since the gap are not enough on their own.
        fun withGap(minutes: Long) = readings(100).map { it.copy(time = it.time - Duration.ofMinutes(79 * 5L + minutes)) } + readings(80)
        assertEquals(Cause.NOT_WARMED_UP, cause(inputs(withGap(181))))
        amount(inputs(withGap(180)))
    }

    /** A bolus stopped at a tenth of what was asked: 6 g of its 60 g. */
    @Test
    fun aStoppedBolusTakesItsShareOfItsCarbs() {
        val inputs = inputs(boluses = listOf(Bolus(ago(60), 0.7)), carbs = listOf(Carbs(ago(60), 60.0, CarbSource.WITH_BOLUS, deliveredShare = 0.1)))
        assertLine(line(insulin = mapOf(12 to 0.7), carbs = mapOf(12 to 6.0)), inputs)
    }

    @Test
    fun aRejectedReadingIsTheLastAcceptedOneAgain() {
        val glucose = readings(100).map { if (it.time in ago(20)..ago(15)) Glucose(it.time, 300.0, accepted = false) else it }
        assertLine(
            line { back -> listOf(PumpForecast.Reading(mgdl(if (back in 3..4) 5 else back), accepted = back !in 3..4, steps = 1)) },
            inputs(glucose),
        )
    }

    /** With none accepted yet there is no value to give the model, so it starts at the first that is. */
    @Test
    fun theModelStartsAtTheFirstReadingThePumpAccepted() {
        val rejected = (102 downTo 100).map { Glucose(ago(it * 5L), 300.0, accepted = false) }
        assertLine(line(), inputs(rejected + readings(100)))
        assertTrue(at(inputs(rejected + readings(90))) is ForecastAnswer.NoAnswer)
    }
}
