package com.harmonichq.suggestions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.math.roundToInt

/** When a suggestion starts, updates, ends, is dismissed and is delivered, with Carbs needed's answers and the forecast's made up. */
class SuggestionsTest {
    private val now = Instant.parse("2026-03-10T22:00:00Z")
    private val inputs = SuggestionInputs(now, listOf(Glucose(now.minusSeconds(60), 142.0)), emptyList(), emptyList(), emptyList(), PumpProfile(emptyList()), SuggestionLimits(10.0))
    private var units = 0.3
    private val noCarbs = CarbsAnswer.None(0.0)
    private var carbs: CarbsAnswer = noCarbs
    /** Readings Carbs needed was worked out for, and what from. */
    private var readings = 0
    private var readWith: SuggestionInputs? = null
    private var whileWorkingOut: () -> Unit = {}
    private var ids = 0
    /** What the forecast gives: [units], or nothing to suggest under the smallest step. */
    private var forecast: () -> ForecastAnswer = { if (units < 0.05) none else amount((units * 100).roundToInt()) }
    private var workedOut = emptyList<Triple<SuggestionInputs, Double?, Boolean>>()
    private val s = Suggestions(
        carbsNeeded = { inputs -> readings++; readWith = inputs; whileWorkingOut(); carbs },
        workOut = { inputs, onBoard, carbsAsked -> workedOut += Triple(inputs, onBoard, carbsAsked); forecast() },
        newId = { "id${++ids}" },
    )

    private val figures = ForecastAnswer.Figures(151.6, 0.617, 0.4, listOf(170.0, 151.6), 200.0, 110.0, 40.0, atMaxOnBoard = false, bolusWait = false)
    private val none = ForecastAnswer.None(ForecastAnswer.Stop.TOO_SMALL, figures)
    private fun amount(hundredths: Int) = ForecastAnswer.Amount(hundredths, figures)
    private fun needed(grams: Int, minutes: Int = 25) =
        CarbsAnswer.Needed(grams, minutes, 142.0, 0.0, listOf(120.0, 60.0), 75.0, 40.0, 10.0)
    private val carbsFailed = CarbsAnswer.NoAnswer(ForecastAnswer.Cause.FAILED, IllegalStateException("made up"))

    private fun moment(
        boluses: Boolean = true,
        carbs: Boolean = true,
        quiet: Boolean = false,
        connected: Boolean = true,
        busy: Boolean = false,
        lastBolus: LastBolus = LastBolus.None,
        inputs: SuggestionInputs? = this.inputs,
        preBolus: Boolean = false,
        unread: String? = null,
        started: Int? = null,
        now: Instant = this.now,
        onBoard: Double? = 2.5,
        pumpStopped: Boolean? = false,
        exercising: Boolean? = false,
        carbsQuiet: Boolean = false,
    ) = Moment(now, boluses, carbs, quiet, connected, busy, lastBolus, inputs, preBolus, unread, started, onBoard, pumpStopped, exercising, carbsQuiet)

    private fun at(m: Moment = moment()) = read(m).bolus

    @Test fun aSuggestionStartsAtTheSmallestStepAndUpdatesInPlace() {
        units = 0.05
        val started = at() as Change.Started
        assertEquals(5, started.live.hundredths)
        units = 0.35
        val updated = at() as Change.Updated
        assertEquals(started.live.runId, updated.live.runId)
        assertTrue(updated.live.id != started.live.id)
        assertEquals(35, updated.live.hundredths)
    }

    /** Stopped, or not said: no bolus, over the same figures. Carbs needed and a dismissal go on (#379). */
    @Test fun aStoppedPumpHasNoSuggestionAndGoesOnWithCarbs() {
        for (stopped in listOf(true, null)) {
            carbs = needed(15)
            val live = (read().bolus as? Change.Started)!!.live
            s.dismiss(live.id)
            val read = read(moment(pumpStopped = stopped))
            assertTrue(read.bolus is Change.Ended)
            assertTrue(read.carbs is CarbsChange.Updated)
            assertEquals(ForecastAnswer.None(ForecastAnswer.Stop.PUMP_STOPPED, figures), read.forecast)
            assertTrue((read().bolus as Change.Started).live.dismissed)
            units = 0.0; read(); units = 0.3
        }
    }

    @Test fun aPumpStoppedBetweenReadingsEndsTheSuggestionAndWhatDeliverTook() {
        read()
        val live = s.live!!
        assertEquals(Change.Ended(live), s.pumpStopped())
        assertEquals(ForecastAnswer.Stop.PUMP_STOPPED, ((s.standing as Standing.Answered).forecast as ForecastAnswer.None).stop)
        assertNull(s.take(live.id, now))
        read()
        val taken = s.take(s.live!!.id, now)!!
        s.pumpStopped()
        assertFalse("not back to deliver again", s.notSent(taken.id))
    }

    @Test fun theCompareStepWorksWithThePumpStopped() {
        assertTrue(s.compare(moment(inputs = priced, pumpStopped = true), 30, 110) is Comparison.Answer)
    }

    /** On, or not said: no bolus, over the same figures. Carbs needed and a dismissal go on (#376). */
    @Test fun inExerciseThereIsNoSuggestionAndCarbsGoOn() {
        for ((exercising, stop) in listOf(true to ForecastAnswer.Stop.EXERCISE, null to ForecastAnswer.Stop.EXERCISE_UNKNOWN)) {
            carbs = needed(15)
            val live = (read().bolus as Change.Started).live
            val read = read(moment(exercising = exercising))
            assertEquals(Change.Ended(live), read.bolus)
            assertTrue(read.carbs is CarbsChange.Updated)
            assertEquals(ForecastAnswer.None(stop, figures), read.forecast)
            assertNull(s.take(live.id, now))
            val back = (read().bolus as Change.Started).live
            assertTrue("a new run", back.runId != live.runId)
            assertEquals("a stopped pump comes first", ForecastAnswer.None(ForecastAnswer.Stop.PUMP_STOPPED, figures), read(moment(pumpStopped = true, exercising = exercising)).forecast)
            units = 0.0
            assertEquals("Exercise held nothing back", none, read(moment(exercising = exercising)).forecast)
            units = 0.3
        }
    }

    @Test fun exerciseStartedBetweenReadingsEndsTheSuggestionAndWhatDeliverTook() {
        carbs = needed(15)
        read()
        val live = s.live!!
        assertEquals(Change.Ended(live), s.exerciseStarted())
        assertEquals(ForecastAnswer.None(ForecastAnswer.Stop.EXERCISE, figures), (s.standing as Standing.Answered).forecast)
        assertEquals("Carbs needed goes on", 15, s.carbs!!.grams)
        assertNull(s.take(live.id, now))
        read()
        val taken = s.take(s.live!!.id, now)!!
        s.exerciseStarted()
        assertFalse("not back to deliver again", s.notSent(taken.id))
    }

    @Test fun theCompareStepWorksInExercise() {
        for (exercising in listOf(true, null)) assertEquals(compared(moment(inputs = priced), 30), compared(moment(inputs = priced, exercising = exercising), 30))
    }

    @Test fun itEndsWhenThereIsNothingToSuggest() {
        at()
        units = 0.0
        assertTrue(at() is Change.Ended)
        assertNull(s.live)
        assertEquals(Change.Nothing, at())
    }

    /** The amount is the forecast's, worked out from what Carbs needed was, with the pump's On board. */
    @Test fun theAmountIsTheForecasts() {
        units = 0.0
        forecast = { amount(45) }
        val b = Bolus(now.minusSeconds(120), 1.0)
        val read = read(moment(lastBolus = LastBolus.Delivered(b)))
        val live = (read.bolus as Change.Started).live
        assertEquals(45, live.hundredths)
        assertEquals(amount(45), live.forecast)
        assertEquals(listOf(Triple(readWith!!, 2.5, false)), workedOut)
        assertEquals(listOf(b), workedOut.single().first.boluses)
        assertEquals(live.forecast, read.forecast)
    }

    /** Whether carbs are needed is not known, so no bolus is worked out; what was live is not left to deliver, and what was dismissed stays so. */
    @Test fun carbsNeededThatCannotBeWorkedOutEndsBothAndKeepsWhatWasDismissed() {
        for (cause in ForecastAnswer.Cause.entries) {
            val error = if (cause == ForecastAnswer.Cause.FAILED) IllegalStateException("made up") else null
            carbs = needed(15)
            read()
            val live = s.live!!
            s.dismissCarbs(s.carbs!!.id)
            workedOut = emptyList()
            carbs = CarbsAnswer.NoAnswer(cause, error)
            val read = read()
            assertEquals(Change.Ended(live), read.bolus)
            assertTrue(read.carbs is CarbsChange.Ended)
            assertEquals(ForecastAnswer.NoAnswer(cause, error), read.forecast)
            assertEquals(emptyList<Any>(), workedOut)
            assertNull(s.take(live.id, now))
            carbs = needed(15)
            read()
            s.dismiss(s.live!!.id)
            carbs = CarbsAnswer.NoAnswer(cause, error)
            read()
            carbs = needed(15)
            read()
            assertTrue("$cause", s.live!!.dismissed)
            assertTrue("$cause", s.carbs!!.dismissed)
            carbs = noCarbs
            units = 0.0
            read()
            units = 0.3
        }
    }

    /** Insulin and carbs are never offered together: this reading's own answer decides, from the first that asks to the first that does not. */
    @Test fun noBolusIsOfferedAtAReadingThatAsksForCarbs() {
        forecast = { if (workedOut.last().third) ForecastAnswer.None(ForecastAnswer.Stop.CARBS_ASKED, figures) else amount(30) }
        carbs = needed(1)
        val first = read()
        assertEquals(Change.Nothing, first.bolus)
        assertTrue(first.carbs is CarbsChange.Started)
        carbs = noCarbs
        val after = read()
        assertTrue(after.bolus is Change.Started)
        assertTrue(after.carbs is CarbsChange.Ended)
        carbs = needed(15)
        assertTrue(read().bolus is Change.Ended)
        s.dismissCarbs(s.carbs!!.id)
        assertEquals("dismissed, they are still asked for", Change.Nothing, read().bolus)
        assertTrue(s.carbs!!.dismissed)
        carbs = noCarbs
        assertTrue("none needed", read().bolus is Change.Started)
        assertNull(s.carbs)
    }

    /** Carbs off hides Carbs needed and nothing more: a reading that asks for carbs still offers no bolus. */
    @Test fun carbsSwitchedOffStillStopABolus() {
        forecast = { if (workedOut.last().third) ForecastAnswer.None(ForecastAnswer.Stop.CARBS_ASKED, figures) else amount(30) }
        assertTrue(read(moment(carbs = false)).bolus is Change.Started)
        carbs = needed(15)
        val asks = read(moment(carbs = false))
        assertTrue(asks.bolus is Change.Ended)
        assertEquals(CarbsChange.Nothing, asks.carbs)
        assertNull(s.live)
    }

    /** A fault in the forecast is no answer: Carbs needed goes on. */
    @Test fun carbsNeededGoesOnWhenTheForecastCannotBeWorkedOut() {
        carbs = needed(15)
        forecast = { ForecastAnswer.NoAnswer(ForecastAnswer.Cause.FAILED, RuntimeException("made up")) }
        val read = read()
        assertEquals(Change.Nothing, read.bolus)
        assertTrue(read.carbs is CarbsChange.Started)
    }

    @Test fun aBolusStartingWhileItIsWorkedOutDropsTheAnswer() {
        forecast = { s.bolusStarted(); amount(30) }
        val answer = Standing.Answered(now, now.minusSeconds(60), amount(30), noCarbs, quiet = false)
        assertEquals(Reading(Change.Nothing, CarbsChange.Nothing, worked = WorkedOut(answer, startedBefore = false, startedDuring = true)), read())
        assertNull(s.live)
    }

    /** The count of boluses goes on for as long as the app runs: only one since the moment began to be read matters. */
    @Test fun aReadingSaysWhetherABolusHadStarted() {
        s.bolusStarted()
        assertEquals(false to false, read(moment(started = 1)).worked!!.run { startedBefore to startedDuring })
        s.bolusStarted()
        assertEquals(WorkedOut(Standing.BolusRunning, startedBefore = true, startedDuring = false), read(moment(started = 1)).worked)
    }

    /** Worked out again from one reading, whatever that gives, he is not asked again (#381). */
    @Test fun dismissHoldsForItsOwnReading() {
        val worksOut = forecast
        at()
        s.dismiss(s.live!!.id)
        for (gives in listOf(none, ForecastAnswer.NoAnswer(ForecastAnswer.Cause.NOT_WARMED_UP))) {
            forecast = { gives }
            assertTrue(at() is Change.Ended)
            forecast = worksOut
            assertTrue((at() as Change.Started).live.dismissed)
        }
        s.readingRejected()
        assertTrue("rejected by the pump", (at() as Change.Started).live.dismissed)
        val fromAnotherSource = moment(inputs = inputs.copy(glucose = listOf(Glucose(inputs.glucose.single().time.plusSeconds(60), 142.0))))
        assertTrue("the same reading, dated a minute apart", (at(fromAnotherSource) as Change.Updated).live.dismissed)
    }

    private val aim = PreBolusAim(80, now.plusSeconds(120))
    private val aimed = inputs.copy(preBolus = aim)

    /** With the rules themselves, on glucose that rises after a pre-bolus of 25 minutes ago (#399). */
    @Test fun afterAPreBolusARisingReadingSuggestsDownToItsTargetForItsThirtyMinutes() {
        val sent = now.minusSeconds(25 * 60)
        fun known(at: Instant): SuggestionInputs {
            val glucose = (99 downTo 0).map { back -> at.minusSeconds(back * 300L + 10).let { t -> Glucose(t, 120 + back % 2 + maxOf(0L, java.time.Duration.between(sent, t).toMinutes()) * 2.0) } }
            val profile = PumpProfile(listOf(ProfileSegment(0, 2.0, 40.0, 9.0, 110.0)))
            return SuggestionInputs(at, glucose, listOf(Bolus(sent, 1.0)), emptyList(), emptyList(), profile, SuggestionLimits(10.0, 120))
        }
        val rules = Suggestions()
        val until = sent.plusSeconds(30 * 60)
        val within = (rules.read(moment(inputs = known(now).copy(preBolus = PreBolusAim(80, until)))).bolus as Change.Started).live
        val usual = (Suggestions().read(moment(inputs = known(now))).bolus as Change.Started).live
        val f = within.forecast.figures
        assertEquals(80.0, f.target, 0.0)
        assertEquals((f.lowest - 80) / 40 - f.bolusInsulinActing, f.needed, 1e-9)
        assertEquals("30 mg/dL more at 40 to the unit", usual.forecast.figures.needed + 0.75, f.needed, 1e-9)
        assertTrue("${within.hundredths} over ${usual.hundredths}", within.hundredths > usual.hundredths)

        assertNull("its 30 minutes are up", rules.take(within.id, until))
        val after = (rules.read(moment(inputs = known(until), now = until)).bolus as Change.Updated).live
        assertEquals(110.0, after.forecast.figures.target, 0.0)
        assertEquals((after.forecast.figures.lowest - 110) / 40 - after.forecast.figures.bolusInsulinActing, after.forecast.figures.needed, 1e-9)
    }

    /** #399: what was worked out for its target is over with it, and the run goes on at the next reading. */
    @Test fun whatAimedAtAPreBolusTargetEndsWithIt() {
        val live = (at(moment(inputs = aimed)) as Change.Started).live
        val before = aim.until.minusMillis(1)
        assertTrue(s.good(before))
        assertEquals(Reading(Change.Nothing, CarbsChange.Nothing), s.expire(before, pumpConnected = true))
        assertFalse(s.good(aim.until))
        assertNull(s.take(live.id, aim.until, alsoDismissed = true))
        assertEquals(live, s.live)
        assertEquals(Change.Ended(live), s.expire(aim.until, pumpConnected = true).bolus)
        assertEquals(Standing.None, s.standing)
        assertTrue(s.good(aim.until))
        assertEquals(live.runId, (at(moment(now = aim.until)) as Change.Updated).live.runId)
        assertTrue("the usual one lasts as before", s.good(now.plusSeconds(500)))
    }

    @Test fun anAnswerBetweenReadingsEndsWithThePreBolusToo() {
        s.look(moment(inputs = aimed))
        assertTrue(s.standing is Standing.Answered)
        assertFalse(s.good(aim.until))
        s.expire(aim.until, pumpConnected = true)
        assertEquals(Standing.None, s.standing)
    }

    /** One Deliver took that was not sent is back, and still over with the pre-bolus. */
    @Test fun oneNotSentStillEndsWithThePreBolus() {
        val live = (at(moment(inputs = aimed)) as Change.Started).live
        assertEquals(live, s.take(live.id, now))
        s.bolusStarted(permitted = true)
        assertTrue(s.notSent(live.id))
        assertNull(s.take(live.id, aim.until))
    }

    /** No card and no alert, as with Carbs off, and still no insulin beside them. */
    @Test fun whileAPreBolusIsPendingCarbsNeededIsSilentAndStillStopsTheBolus() {
        carbs = needed(15)
        val r = read(moment(inputs = aimed))
        assertEquals(CarbsChange.Nothing, r.carbs)
        assertNull(s.carbs)
        assertEquals(needed(15), (s.standing as Standing.Answered).carbs)
        assertTrue("the rule is told of them", workedOut.last().third)
        assertTrue("and are asked for once it is over", read(moment()).carbs is CarbsChange.Started)
    }

    @Test fun whatHoldsASuggestionBackHoldsOneAfterAPreBolusBack() {
        assertEquals(ForecastAnswer.Stop.EXERCISE, (read(moment(inputs = aimed, exercising = true)).forecast as ForecastAnswer.None).stop)
        assertEquals(ForecastAnswer.Stop.PUMP_STOPPED, (read(moment(inputs = aimed, pumpStopped = true)).forecast as ForecastAnswer.None).stop)
        assertTrue((at(moment(inputs = aimed, quiet = true)) as Change.Started).live.quiet)
        assertEquals("the target goes to the rule", aim, workedOut.last().first.preBolus)
    }

    /** A decision saved before #399 has a pre-bolus that stopped everything (#54). */
    @Test fun aPreBolusOfBeforePausesSuggestions() {
        at()
        assertTrue(at(moment(preBolus = true)) is Change.Ended)
        val before = readings
        assertEquals(Change.Nothing, at(moment(preBolus = true)))
        assertEquals(before, readings)
    }

    /** The phone reads the inputs only when [Moment.heard]: a bolus and a pre-bolus stop a suggestion, and not carbs on board. */
    @Test fun aMomentIsClearWhenOnlyItsInputsAreLeft() {
        assertTrue(moment(inputs = null).clear)
        assertTrue(moment(busy = true, preBolus = true, inputs = null).heard)
        for (m in listOf(moment(connected = false), moment(lastBolus = LastBolus.Unknown), moment(unread = "x"))) assertFalse(m.heard)
        val stopped = listOf(
            moment(connected = false), moment(busy = true), moment(preBolus = true), moment(lastBolus = LastBolus.Unknown), moment(unread = "x"),
        )
        for (m in stopped) {
            assertFalse(m.clear)
            assertEquals(Change.Nothing, at(m))
        }
        assertEquals(0, readings)
    }

    @Test fun nothingIsWorkedOutWhileSomethingStopsASuggestion() {
        for (m in listOf(moment(connected = false), moment(busy = true), moment(inputs = null))) {
            assertEquals(Change.Nothing, at(m))
        }
        assertEquals(0, readings)
    }

    /** Muted (#377), a bolus is still suggested, shown on Now, but quietly, with no notification; the same run is no longer quiet once it is not. */
    @Test fun whenMutedASuggestionIsQuiet() {
        val muted = (at(moment(quiet = true)) as Change.Started).live
        assertTrue(muted.quiet)
        assertEquals(30, muted.hundredths)
        val after = (at() as Change.Updated).live
        assertEquals(muted.runId, after.runId)
        assertTrue(!after.quiet)
        assertTrue((at(moment(quiet = true)) as Change.Updated).live.quiet)
    }

    /** #381: the next reading asks again, as a new one, which alerts, with its own amount. Dismissed again, it waits again. */
    @Test fun dismissHidesASuggestionUntilTheNextReading() {
        var last = (at(readingAt(0)) as Change.Started).live
        for (minutes in listOf(5L, 10L)) {
            assertTrue(s.dismiss(last.id))
            assertNull("a dismissed suggestion cannot be delivered", s.take(last.id, now))
            units += 0.1
            val next = (at(readingAt(minutes)) as Change.Started).live
            assertFalse(next.dismissed)
            assertTrue("a new run, which alerts", next.runId != last.runId)
            assertEquals((units * 100).roundToInt(), next.hundredths)
            last = next
        }
        assertEquals("not dismissed, it goes on", last.runId, (at(readingAt(15)) as Change.Updated).live.runId)
    }

    /** Every other rule still holds at that reading, and the one after it that suggests insulin asks. */
    @Test fun aDismissedOneComesBackOnlyAsTheOtherRulesAllow() {
        at(readingAt(0))
        s.dismiss(s.live!!.id)
        assertTrue("stopped", at(readingAt(5).copy(pumpStopped = true)) is Change.Ended)
        assertEquals("a bolus runs", Change.Nothing, at(readingAt(10).copy(bolusBusy = true)))
        forecast.let { worksOut ->
            forecast = { ForecastAnswer.NoAnswer(ForecastAnswer.Cause.NOT_WARMED_UP) }
            assertEquals("no answer", Change.Nothing, at(readingAt(15)))
            forecast = worksOut
        }
        val muted = (at(readingAt(20).copy(quiet = true)) as Change.Started).live
        assertTrue("muted", muted.quiet && !muted.dismissed)
        assertTrue("no longer muted, it alerts once", (at(readingAt(25)) as Change.Updated).live.let { !it.quiet && it.runId == muted.runId })
    }

    private fun later(minutes: Long) = now.plusSeconds(60 * minutes)

    /** Ended for want of an answer, the asking has not stopped: what was dismissed comes back dismissed, the bolus until the next reading (#381), Carbs needed until one asks for none (#166). */
    @Test fun dismissOutlastsARunThatEndedWithNoAnswer() {
        val ends = listOf<Pair<String, () -> Unit>>(
            "old" to { s.expire(later(11), pumpConnected = true) },
            "not connected" to { s.expire(now, pumpConnected = false) },
            "no answer" to { carbs = carbsFailed; read(); carbs = needed(15) },
            "a bolus" to { s.bolusStarted(); read(moment(busy = true)) },
            "the switches" to { s.endBoluses(); s.endCarbs() },
        )
        for ((how, end) in ends) {
            carbs = needed(15)
            units = 0.3
            read()
            s.dismiss(s.live!!.id)
            s.dismissCarbs(s.carbs!!.id)
            end()
            assertNull(how, s.live)
            assertNull(how, s.carbs)
            read()
            assertTrue(how, s.live!!.dismissed)
            assertTrue(how, s.carbs!!.dismissed)
            read(readingAt(5))
            assertFalse("$how, then a reading", s.live!!.dismissed)
            assertTrue("$how, then a reading", s.carbs!!.dismissed)
            carbs = noCarbs
            read()
            carbs = needed(15)
            read()
            assertFalse("$how, then none", s.carbs!!.dismissed)
        }
    }

    /** Connor, 2026-12-21: Carbs needed that he dismissed comes back, alerting as a new one, when the grams rise well over it. */
    @Test fun dismissedCarbsNeededComesBackWhenItAsksForFiveGramsMore() {
        carbs = needed(15)
        read()
        s.dismissCarbs(s.carbs!!.id)
        carbs = needed(17)
        assertTrue((read().carbs as CarbsChange.Updated).live.dismissed)
        carbs = needed(19, 20)
        assertTrue("counted from what he dismissed", (read().carbs as CarbsChange.Updated).live.dismissed)
        carbs = needed(20, 20)
        assertFalse((read().carbs as CarbsChange.Started).live.dismissed)
        carbs = needed(15)
        assertFalse("and stays until he dismisses it again", (read().carbs as CarbsChange.Updated).live.dismissed)
        s.dismissCarbs(s.carbs!!.id)
        s.expire(later(11), pumpConnected = true)
        carbs = needed(20, 20)
        assertFalse("after a gap too", (read().carbs as CarbsChange.Started).live.dismissed)
    }

    @Test fun bothEndTenMinutesAfterTheirReading() {
        carbs = needed(15)
        val live = (read().bolus as Change.Started).live
        val edge = now.minusSeconds(60).plusSeconds(600)
        assertEquals(Reading(Change.Nothing, CarbsChange.Nothing), s.expire(edge, pumpConnected = true))
        assertTrue(s.good(edge))
        val old = edge.plusSeconds(1)
        assertFalse(s.good(old))
        assertNull("not delivered, though not ended yet", s.take(live.id, old))
        val r = s.expire(old, pumpConnected = true)
        assertTrue(r.bolus is Change.Ended)
        assertTrue(r.carbs is CarbsChange.Ended)
        assertEquals(Reading(Change.Nothing, CarbsChange.Nothing), s.expire(old, pumpConnected = true))
    }

    private fun readingAt(minutes: Long) = moment(now = later(minutes), inputs = inputs.copy(now = later(minutes), glucose = listOf(Glucose(later(minutes).minusSeconds(60), 142.0))))

    /** The reading after a missed one comes seconds after both ended: the asking never stopped, so neither is new. */
    @Test fun bothGoOnAfterOneMissedReading() {
        carbs = needed(15)
        val first = read(readingAt(0))
        s.expire(later(10), pumpConnected = true)
        val next = read(readingAt(10))
        assertEquals((first.bolus as Change.Started).live.runId, (next.bolus as Change.Updated).live.runId)
        assertEquals((first.carbs as CarbsChange.Started).live.runId, (next.carbs as CarbsChange.Updated).live.runId)
        s.expire(later(20), pumpConnected = true)
        val late = read(readingAt(25))
        assertTrue("two missed", late.bolus is Change.Started)
        assertTrue(late.carbs is CarbsChange.Started)
    }

    /** The phone slept through it: nothing ended either in between, and they are no less new. */
    @Test fun aLongGapStartsBothAnewWithNothingEndedMeanwhile() {
        carbs = needed(15)
        read(readingAt(0))
        val late = read(readingAt(30))
        assertTrue(late.bolus is Change.Started)
        assertTrue(late.carbs is CarbsChange.Started)
        units = 0.0
        carbs = noCarbs
        val none = read(readingAt(60))
        assertTrue("what shows still goes", none.bolus is Change.Ended)
        assertTrue(none.carbs is CarbsChange.Ended)
    }

    /** A bolus ends a suggestion that had lapsed, as it does a live one; Carbs needed goes on. */
    @Test fun aSuggestionAfterABolusIsNewThoughTheLastHadLapsed() {
        carbs = needed(15)
        read(readingAt(0))
        s.expire(later(1), pumpConnected = false)
        s.bolusStarted()
        val next = read(readingAt(5))
        assertTrue(next.bolus is Change.Started)
        assertTrue(next.carbs is CarbsChange.Updated)
    }

    /** One that comes back for asking more is a new one, whatever ended meanwhile. */
    @Test fun carbsNeededRisenAfterAMissedReadingIsNew() {
        carbs = needed(15)
        read(readingAt(0))
        s.dismissCarbs(s.carbs!!.id)
        s.expire(later(10), pumpConnected = true)
        carbs = needed(20, 20)
        assertFalse((read(readingAt(10)).carbs as CarbsChange.Started).live.dismissed)
    }

    @Test fun aRunAReadingEndedDoesNotGoOn() {
        read(readingAt(0))
        s.expire(later(10), pumpConnected = true)
        units = 0.0
        read(readingAt(10))
        units = 0.3
        assertTrue(read(readingAt(11)).bolus is Change.Started)
    }

    /** An answer about it would end at once. */
    @Test fun nothingIsWorkedOutFromAnOldReading() {
        read()
        val before = readings
        assertTrue(read(moment(now = later(10))).bolus is Change.Ended)
        assertEquals(before, readings)
    }

    /** F21: a bolus the pump refused leaves the suggestion to deliver again, itself and not a new one. */
    @Test fun aSuggestionNotSentIsLiveAgain() {
        val live = (at() as Change.Started).live
        val stood = s.standing
        s.take(live.id, now)
        s.bolusStarted(permitted = true) // The pump's permission, which it can still go back on.
        assertFalse(s.notSent("another"))
        assertTrue(s.notSent(live.id))
        assertEquals(live, s.live)
        assertEquals("the answer it came from", stood, s.standing)
        assertEquals(live, s.take(live.id, now))
    }

    /** Connor, 2026-12-25: a dismissed one can still be delivered, on the Forecast page alone (#366). Not sent, it is as it was, dismissed. */
    @Test fun theForecastPageTakesADismissedOne() {
        val first = (at() as Change.Started).live
        s.dismiss(first.id)
        val live = (at() as Change.Updated).live // the same reading, worked out again
        assertNull("replaced", s.take(first.id, now, alsoDismissed = true))
        assertNull("old", s.take(live.id, later(11), alsoDismissed = true))
        assertNull("anywhere else", s.take(live.id, now))
        assertEquals(live, s.take(live.id, now, alsoDismissed = true))
        assertNull(s.live)
        s.bolusStarted(permitted = true)
        assertTrue(s.notSent(live.id))
        assertEquals(live, s.live)
        assertTrue(s.live!!.dismissed)
        s.take(live.id, now, alsoDismissed = true)
        s.bolusStarted()
        at(moment(busy = true))
        assertFalse("delivered, the next reading's asks", (at(readingAt(5)) as Change.Started).live.dismissed)
    }

    /** Carbs logged for one he dismissed: it is not to be logged again while they are in the carb log, and never comes back for it. */
    @Test fun carbsLoggedForADismissedOneAnswerItAndLeaveItDismissed() {
        carbs = needed(15)
        val up = (read().carbs as CarbsChange.Started).live
        s.dismissCarbs(up.id)
        assertFalse(s.carbs!!.answered)
        carbs = needed(17)
        val next = (read().carbs as CarbsChange.Updated).live
        val log = listOf(Carbs(now, 10.0, CarbSource.LOGGED))
        assertTrue(s.carbsAnswered(next.id, next.runId, now, 10, now))
        assertTrue(s.carbs!!.answered && s.carbs!!.dismissed)
        fun readAfter(seconds: Long, logged: List<Carbs>) = now.plusSeconds(seconds).let { t -> (read(moment(now = t, inputs = inputs.copy(now = t, carbs = logged))).carbs as CarbsChange.Updated).live }
        readAfter(60, log).let { assertTrue(it.answered && it.dismissed) }
        readAfter(120, emptyList()).let { assertTrue("taken out, it is there to log again, still dismissed", !it.answered && it.dismissed) }
        carbs = needed(20)
        assertFalse("five over what he dismissed, not over what stood when he logged", (read().carbs as CarbsChange.Started).live.dismissed)
    }

    /** Dismiss from the watch as he logs on the phone: still not to be logged twice, and taking the carbs out does not bring it back. */
    @Test fun aDismissAfterTheCarbsWereLoggedKeepsThemItsAnswer() {
        carbs = needed(15)
        val up = (read().carbs as CarbsChange.Started).live
        s.carbsAnswered(up.id, up.runId, now, 15, now)
        s.dismissCarbs(up.id)
        assertTrue(s.carbs!!.answered && s.carbs!!.dismissed)
        assertFalse((asksWith(1) as CarbsChange.Updated).live.answered)
        assertTrue(s.carbs!!.dismissed)
    }

    @Test fun aSuggestionNotSentStaysGoneOnceItIsNotCurrent() {
        val since = listOf<Pair<String, () -> Unit>>(
            "a reading" to { read(moment(busy = true)) },
            "a reading thrown away" to { whileWorkingOut = { s.bolusStarted(permitted = true) }; read(); whileWorkingOut = {} },
            "another bolus" to { s.bolusStarted() },
            "turned old" to { s.expire(later(11), pumpConnected = true) },
            "the pump gone" to { s.expire(now, pumpConnected = false) },
        )
        for ((what, happens) in since) {
            read()
            val live = s.live!!
            s.take(live.id, now)
            happens()
            assertFalse(what, s.notSent(live.id))
            assertNull(what, s.live)
        }
    }

    @Test fun deliverTakesOnlyTheAmountOnScreen() {
        val first = (at() as Change.Started).live
        units = 0.4
        val second = (at() as Change.Updated).live
        assertNull("a new reading changed it", s.take(first.id, now))
        assertEquals(40, s.take(second.id, now)!!.hundredths)
        assertNull("delivering ends the run", s.live)
    }


    /** Issue #85, Connor's rule: from the moment a bolus is requested until it is delivered, nothing is worked out. */
    @Test fun aRequestedOrDeliveringBolusStopsSuggestionsAndEndsTheLiveOne() {
        at()
        readings = 0
        assertTrue(at(moment(busy = true)) is Change.Ended)
        assertEquals(Change.Nothing, at(moment(busy = true)))
        assertEquals(0, readings)
    }

    /** Without the pump's own word on its last bolus, a bolus it just delivered may not be counted: nothing is worked out. */
    @Test fun nothingIsWorkedOutWithoutThePumpsLastBolus() {
        at()
        readings = 0
        assertTrue(at(moment(lastBolus = LastBolus.Unknown)) is Change.Ended)
        assertEquals(0, readings)
    }

    /** A bolus the pump has delivered but the store's history does not have yet is counted from the pump's own status. */
    @Test fun aDeliveredBolusNotYetInHistoryIsCounted() {
        val delivered = Bolus(now.minusSeconds(90), 0.3)
        assertTrue(at(moment(lastBolus = LastBolus.Delivered(delivered))) is Change.Started)
        assertEquals(listOf(delivered), readWith!!.boluses)
    }

    @Test fun aBolusAlreadyInHistoryIsCountedOnce() {
        val inHistory = Bolus(now.minusSeconds(600), 1.0)
        val withIt = inputs.copy(boluses = listOf(inHistory))
        at(moment(lastBolus = LastBolus.Delivered(Bolus(now.minusSeconds(580), 1.0)), inputs = withIt))
        assertEquals(listOf(inHistory), readWith!!.boluses)
    }

    /** Two boluses 90 seconds apart, the second not in the history yet (#326): both count in the suggestion, in Carbs needed and in carbs on board. */
    @Test fun theSecondOfTwoBolusesCloseTogetherIsCounted() {
        val first = Bolus(now.minusSeconds(990), 0.3, pumpId = 76)
        val second = Bolus(now.minusSeconds(900), 6.0, pumpId = 77)
        val eaten = priced.copy(glucose = (11 downTo 0).map { Glucose(now.minusSeconds(60 + it * 300L), 200.0) }, carbs = listOf(Carbs(now.minusSeconds(990), 10.0)))
        val behind = eaten.copy(boluses = listOf(first))
        val onBoard = CarbsOnBoard.of(eaten.copy(boluses = listOf(first, second)))!!
        assertTrue("the second bolus changes them", CarbsOnBoard.of(behind)!! - onBoard > 0.5)
        val m = moment(lastBolus = LastBolus.Delivered(second), inputs = behind)
        fun assertBothCounted() {
            assertEquals(listOf(first, second), readWith!!.boluses)
            assertEquals(listOf(first, second), workedOut.last().first.boluses)
            assertEquals(onBoard, s.carbsLeft!!.grams, 1e-9)
        }
        read(m)
        assertBothCounted()
        s.end()
        s.look(m)
        assertBothCounted()
        s.read(moment(inputs = behind))
        s.onBoardChanged(behind, LastBolus.Delivered(second))
        assertEquals(onBoard, s.carbsLeft!!.grams, 1e-9)
    }

    /** Once the history has the second too it is counted once, whether or not the pump's number for it was read on both sides. */
    @Test fun aBolusCloseToAnotherIsCountedOnceInTheHistory() {
        val two = listOf(Bolus(now.minusSeconds(990), 0.3, pumpId = 76), Bolus(now.minusSeconds(900), 2.0, pumpId = 77))
        val unnumbered = two.map { it.copy(pumpId = null) }
        for (history in listOf(two, unnumbered)) for (last in listOf(two[1], unnumbered[1])) {
            at(moment(lastBolus = LastBolus.Delivered(last), inputs = inputs.copy(boluses = history)))
            assertEquals(history, readWith!!.boluses)
        }
    }

    /** An extended bolus the history has by its number is never a second one, whether the pump tells of its start or its end (#324). */
    @Test fun anExtendedBolusIsCountedOnce() {
        val first = Bolus(now.minusSeconds(3600), 2.4, pumpId = 77)
        val pieces = listOf(first) + (11 downTo 0).map { Bolus(now.minusSeconds(it * 300L), 0.15, pumpId = 77, later = true) }
        fun counted(last: Bolus, toCome: Double, history: List<Bolus> = pieces): Double {
            at(moment(lastBolus = LastBolus.Delivered(last), inputs = inputs.copy(boluses = history, toCome = toCome)))
            return readWith!!.boluses.sumOf { it.units }
        }
        for (last in listOf(first, first.copy(units = 4.2), Bolus(now, 4.2, 77), Bolus(now, 1.8, 77))) assertEquals("$last", 4.2, counted(last, 1.8), 1e-9)
        assertEquals("ended, with its last piece not read yet", 4.2, counted(Bolus(now, 6.0, 77), 1.8), 1e-9)
        assertEquals("the pump gave more than the history can say", 10.2, counted(Bolus(now, 6.0, 77), 0.0), 1e-9)
        assertEquals("all of it later, and none of it yet", 0.0, counted(Bolus(now, 6.0, 77), 6.0, listOf(first.copy(units = 0.0))), 1e-9)
        assertEquals("only its end is here: what it gave at once still counts", 4.2, counted(first, 0.0, pieces.drop(1)), 1e-9)
        assertEquals("another bolus beside a piece of it", 5.2, counted(Bolus(now, 1.0, null), 1.8), 1e-9)
    }

    /** Once the bolus is counted, suggestions resume. */
    @Test fun suggestionsResumeOnceTheBolusIsCounted() {
        at(moment(busy = true))
        assertEquals(0, readings)
        assertTrue(at(moment(lastBolus = LastBolus.Delivered(Bolus(now.minusSeconds(30), 0.3)))) is Change.Started)
        assertEquals(1, readings)
    }

    /** A bolus starting, from the phone, the watch or the pump, withdraws the live suggestion at once. */
    @Test fun aBolusStartingWithdrawsTheLiveOne() {
        val live = (at() as Change.Started).live
        assertEquals(Change.Ended(live), s.bolusStarted())
        assertNull(s.live)
        assertNull("a withdrawn suggestion cannot be delivered", s.take(live.id, now))
        assertEquals(Change.Nothing, s.bolusStarted())
    }

    /** The answer for a reading during which a bolus started is thrown away. */
    @Test fun aBolusStartingWhileCarbsNeededIsWorkedOutDropsTheAnswer() {
        whileWorkingOut = { s.bolusStarted() }
        assertEquals(Change.Nothing, at())
        assertNull(s.live)
    }

    private fun read(m: Moment = moment()) = s.read(m)

    /** Carbs needed: one run of back-to-back readings, its grams updating in place. */
    @Test fun carbsNeededStartsUpdatesAndEnds() {
        units = 0.0
        carbs = needed(15)
        val started = read().carbs as CarbsChange.Started
        assertEquals(CarbsLive(started.live.runId, started.live.id, needed(15), dismissed = false), started.live)
        carbs = needed(18, 20)
        val updated = read().carbs as CarbsChange.Updated
        assertEquals(started.live.runId, updated.live.runId)
        assertEquals(18, updated.live.grams)
        carbs = noCarbs
        assertTrue(read().carbs is CarbsChange.Ended)
        assertNull(s.carbs)
        assertEquals(CarbsChange.Nothing, read().carbs)
    }

    /** The suggested boluses' pause rules hold for it too: whatever stops a suggestion ends it. */
    @Test fun carbsNeededPausesAsSuggestionsDo() {
        units = 0.0
        carbs = needed(15)
        for (m in listOf(moment(connected = false), moment(busy = true), moment(preBolus = true), moment(lastBolus = LastBolus.Unknown), moment(inputs = null))) {
            assertTrue(read().carbs is CarbsChange.Started)
            assertTrue("$m", read(m).carbs is CarbsChange.Ended)
        }
        carbs = carbsFailed
        read(moment())
        assertNull(s.carbs)
    }

    /** Muting suggested boluses leaves Carbs needed alone (#377). */
    @Test fun carbsNeededIsQuietOnlyWhenSaid() {
        units = 0.0
        carbs = needed(15)
        assertFalse((read(moment(quiet = true)).carbs as CarbsChange.Started).live.quiet)
        val muted = (read(moment(carbsQuiet = true)).carbs as CarbsChange.Updated).live
        assertTrue(muted.quiet)
        val after = (read(moment()).carbs as CarbsChange.Updated).live
        assertEquals(muted.runId, after.runId)
        assertFalse(after.quiet)
    }

    @Test fun dismissHidesCarbsNeededUntilItEnds() {
        units = 0.0
        carbs = needed(15)
        val first = (read().carbs as CarbsChange.Started).live
        assertTrue(!s.dismissCarbs("someone else"))
        assertTrue(s.dismissCarbs(first.id))
        assertTrue((read().carbs as CarbsChange.Updated).live.dismissed)
        carbs = noCarbs
        read()
        carbs = needed(10, 30)
        assertTrue(!(read().carbs as CarbsChange.Started).live.dismissed)
    }

    /** A reading [minutes] on, with [logged] in the carb log, that asks for 15 g. */
    private fun asksWith(minutes: Long, vararg logged: Carbs): CarbsChange {
        val at = now.plusSeconds(minutes * 60)
        return read(moment(now = at, inputs = inputs.copy(now = at, glucose = listOf(Glucose(at.minusSeconds(60), 142.0)), carbs = logged.toList()))).carbs
    }

    private fun answered(grams: Int, stored: Boolean = true) {
        carbs = needed(15)
        val up = (asksWith(0) as CarbsChange.Started).live
        assertTrue(s.carbsAnswered(up.id, up.runId, now.plusMillis(700), grams, now.plusSeconds(1).takeIf { stored }))
        assertTrue(s.carbs!!.dismissed)
    }

    @Test fun carbsNeededComesBackOnceTheEntryThatDismissedItIsTakenOutOrLowered() {
        for ((how, left) in listOf("taken out" to emptyList(), "lowered" to listOf(Carbs(now, 12.0)))) {
            answered(20)
            val dismissed = s.carbs!!.runId
            assertTrue(how, (asksWith(5, Carbs(now, 20.0)) as CarbsChange.Updated).live.dismissed)
            s.onBoardChanged(inputs.copy(now = now.plusSeconds(400), carbs = left), LastBolus.None)
            assertTrue("$how, not before a reading", s.carbs!!.dismissed)
            val back = asksWith(10, *left.toTypedArray()) as CarbsChange.Started
            assertFalse(how, back.live.dismissed)
            assertTrue("$how: a new run, which alerts", back.live.runId != dismissed)
            assertFalse("$how, and stays", (asksWith(15, *left.toTypedArray()) as CarbsChange.Updated).live.dismissed)
            s.end()
        }
    }

    @Test fun carbsNeededStaysDismissedWhileItsEntryStandsOrAsNothingAsksForThem() {
        answered(20)
        assertTrue("raised, beside another", (asksWith(5, Carbs(now, 30.0), Carbs(now.plusSeconds(60), 5.0)) as CarbsChange.Updated).live.dismissed)
        assertTrue("only the other is taken out", (asksWith(10, Carbs(now, 30.0)) as CarbsChange.Updated).live.dismissed)
        assertTrue("read before it was logged", (read(moment(inputs = inputs)).carbs as CarbsChange.Updated).live.dismissed)
        assertTrue("from too long ago to be read", (asksWith(13 * 60) as CarbsChange.Started).live.dismissed)
        carbs = noCarbs
        asksWith(13 * 60 + 5)
        assertNull("taken out, and none are needed", s.carbs)
    }

    /** The pump was out of reach overnight, and he took the entry out before it was back. */
    @Test fun carbsNeededComesBackHoursLaterToo() {
        answered(20)
        asksWith(5, Carbs(now, 20.0))
        assertFalse((asksWith(8 * 60) as CarbsChange.Started).live.dismissed)
    }

    /** From the watch: the entry gets to the carb log later. */
    @Test fun carbsNeededWaitsForAnEntryThatHasYetToGetToTheCarbLog() {
        answered(20, stored = false)
        assertTrue((asksWith(5) as CarbsChange.Updated).live.dismissed)
        s.onBoardChanged(inputs.copy(now = now.plusSeconds(400), carbs = listOf(Carbs(now, 20.0))), LastBolus.None)
        assertFalse((asksWith(10) as CarbsChange.Started).live.dismissed)
    }

    @Test fun carbsNeededDismissedByHandStaysSoWhateverIsTakenOut() {
        answered(20)
        s.dismissCarbs(s.carbs!!.id)
        assertTrue((asksWith(5) as CarbsChange.Updated).live.dismissed)
        s.end()
        carbs = noCarbs
        asksWith(10)
        carbs = needed(15)
        asksWith(15, Carbs(now, 20.0))
        s.dismissCarbs(s.carbs!!.id)
        assertTrue((asksWith(20) as CarbsChange.Updated).live.dismissed)
    }

    /** An answer thrown away for a bolus starting changes carbs needed neither. */
    @Test fun aBolusStartingMeanwhileLeavesCarbsNeeded() {
        units = 0.0
        carbs = needed(15)
        read()
        whileWorkingOut = { s.bolusStarted() }
        assertEquals(CarbsChange.Nothing, read().carbs)
        assertEquals(15, s.carbs!!.grams)
    }

    /** 10 g to the unit in the morning, 9 g from noon: it is 15:00. */
    private val priced = inputs.copy(profile = PumpProfile(listOf(ProfileSegment(0, 1.0, 40.0, 10.0, 110.0), ProfileSegment(720, 1.0, 40.0, 9.0, 110.0))))

    private fun compared(m: Moment, grams: Int = 0, target: Int = 110) = s.compare(m, grams, target) as Comparison.Answer

    private fun needs(units: Double) { forecast = { ForecastAnswer.None(ForecastAnswer.Stop.TOO_SMALL, figures.copy(needed = units)) } }

    /** The Bolus panel's compare step (#123, #190): 45 g at 9 g to the unit is 5.00 U, and 1.25 U is still needed. */
    @Test fun theCompareStepIsThePanelsCarbsAtTheCarbRatioPlusStillNeeded() {
        needs(1.25)
        val answer = compared(moment(inputs = priced), grams = 45)
        assertEquals(6.25, answer.required, 1e-9)
        assertEquals(9.0, answer.carbRatio, 0.0)
        assertEquals(figures.copy(needed = 1.25), answer.figures)
    }

    /** The pump's target in place of the profile's 110, for the comparison alone (#376): 40 mg/dL more at 40 mg/dL per unit is 1.00 U less. */
    @Test fun theCompareStepAimsAtThePumpsTarget() {
        carbs = needed(15)
        read()
        val (live, asks, standing) = Triple(s.live, s.carbs, s.standing)
        needs(1.25)
        val m = moment(inputs = priced)
        val profiles = compared(m, grams = 45)
        val pumps = compared(m, grams = 45, target = 150)
        assertEquals(profiles.correction - 1.0, pumps.correction, 1e-9)
        assertEquals(profiles.required - 1.0, pumps.required, 1e-9)
        assertEquals(figures.copy(target = 150.0, needed = 0.25), pumps.figures)
        assertEquals(profiles.uncovered, pumps.uncovered, 0.0)
        assertEquals(live, s.live); assertEquals(asks, s.carbs); assertEquals(standing, s.standing)
    }

    @Test fun theCompareStepWithNoCarbsIsStillNeededAlone() {
        needs(1.25)
        assertEquals(1.25, compared(moment(inputs = priced), grams = 0).required, 0.0)
    }

    /** More insulin acting than the lowest point calls for comes off the carbs (#243). Still needed stays 0. */
    @Test fun theCompareStepsCorrectionGoesUnderZero() {
        needs(-0.75)
        val answer = compared(moment(inputs = priced), grams = 45)
        assertEquals(-0.75, answer.correction, 1e-9)
        assertEquals(4.25, answer.required, 1e-9)
        assertEquals(0.0, answer.figures.stillNeeded, 0.0)
    }

    @Test fun theCompareStepsTotalStopsAtZeroAndItsCorrectionIsCutToTheCarbs() {
        needs(-8.0)
        val answer = compared(moment(inputs = priced), grams = 45)
        assertEquals(0.0, answer.required, 0.0)
        assertEquals(-5.0, answer.correction, 1e-9)
        val noCarbs = compared(moment(inputs = priced), grams = 0)
        assertEquals(0.0, noCarbs.required, 0.0)
        assertEquals(0.0, noCarbs.correction, 0.0)
    }

    /** The forecast's [lowest] with [acting] units acting, and [onBoard] grams from earlier meals, null when not known. At 9 g to the unit, target 110 and 40 mg/dL per unit. */
    private fun comparing(lowest: Double, acting: Double, onBoard: Double?, grams: Int): Comparison.Answer {
        val f = figures.copy(lowest = lowest, needed = (lowest - 110) / 40 - acting, bolusInsulinActing = acting)
        forecast = { ForecastAnswer.None(ForecastAnswer.Stop.TOO_SMALL, f) }
        carbs = onBoard?.let { CarbsAnswer.None(it) } ?: CarbsAnswer.NoAnswer(ForecastAnswer.Cause.VALUE_MISSING)
        val answer = compared(moment(inputs = priced), grams)
        assertEquals("what the bolus rule worked out stays as it was", f, answer.figures)
        assertEquals(onBoard, answer.carbsOnBoard)
        assertEquals("the column adds up", answer.required, grams / 9.0 + answer.correction, 1e-9)
        return answer
    }

    private fun assertColumn(required: Double, correction: Double, uncovered: Double, answer: Comparison.Answer) =
        listOf(required to answer.required, correction to answer.correction, uncovered to answer.uncovered).forEach { (e, a) -> assertEquals("$answer", e, a, 1e-9) }

    /** 45 g just eaten with 5.00 U (#295): what is acting is for those carbs, and 18 g more needs its own 2.00 U. */
    @Test fun aSnackSoonAfterAMealIsNotCoveredByTheMealsInsulin() {
        assertColumn(2.0, 0.0, 0.0, comparing(lowest = 110.0, acting = 4.9, onBoard = 45.0, grams = 18))
        assertColumn(1.5, -0.5, 0.5, comparing(lowest = 110.0, acting = 4.5, onBoard = 36.0, grams = 18))
    }

    /** Fewer earlier carbs leave more of the insulin acting to come off: the figure is the same or smaller, never larger (#185). */
    @Test fun fewerCarbsOnBoardNeverMakeTheFigureLarger() {
        for (lowest in listOf(60.0, 110.0, 190.0)) for (acting in listOf(0.0, 1.5, 4.9)) for (grams in listOf(0, 18, 45)) {
            val figures = (0..60).map { comparing(lowest, acting, onBoard = it.toDouble(), grams = grams).required }
            assertEquals("$lowest, $acting, $grams", figures.sorted(), figures)
        }
    }

    /** With no food, every correction still acting comes off the next. */
    @Test fun stackedCorrectionsWithNoFoodAllComeOff() {
        assertColumn(0.5, 0.5, 1.5, comparing(lowest = 190.0, acting = 1.5, onBoard = 0.0, grams = 0))
        assertColumn(1.6, -0.4, 2.4, comparing(lowest = 190.0, acting = 2.4, onBoard = 0.0, grams = 18))
    }

    /** The gap under target still comes off new food, whatever covers the insulin acting. */
    @Test fun aForecastUnderTargetStillComesOffTheCarbs() =
        assertColumn(1.0, -1.0, 0.0, comparing(lowest = 70.0, acting = 4.0, onBoard = 45.0, grams = 18))

    /** The carbs then cover nothing, and the forecast still answers. */
    @Test fun withCarbsOnBoardNotKnownAllTheInsulinActingComesOff() =
        assertColumn(1.5, -0.5, 1.5, comparing(lowest = 150.0, acting = 1.5, onBoard = null, grams = 18))

    @Test fun theCompareStepWithNothingStillNeededIsTheCarbsAlone() {
        needs(0.0)
        assertEquals(5.0, compared(moment(inputs = priced), grams = 45).required, 1e-9)
    }

    /**
     * It answers whatever the switch, Mute, a busy bolus or a pending pre-bolus say, with the pump's
     * last bolus counted and its On board given, and leaves everything that stands as it was.
     */
    @Test fun theCompareStepAnswersWhateverTheSwitchSays() {
        val live = (at() as Change.Started).live
        val standing = s.standing
        carbs = needed(15)
        val delivered = Bolus(now.minusSeconds(90), 0.3)
        compared(moment(boluses = false, carbs = false, quiet = true, busy = true, preBolus = true, lastBolus = LastBolus.Delivered(delivered), inputs = priced))
        assertEquals(Triple(priced.copy(boluses = listOf(delivered)), 2.5, true), workedOut.last())
        assertEquals(live, s.live)
        assertEquals(standing, s.standing)
        assertNull(s.carbs)
    }

    /** They are priced, not eaten: neither rule is given them. */
    @Test fun theCompareStepsCarbsReachNeitherRule() {
        compared(moment(inputs = priced), grams = 45)
        assertEquals(priced, readWith!!)
        assertEquals(priced, workedOut.single().first)
    }

    /** With nothing to work from, or no answer from either rule, there is no number. */
    @Test fun theCompareStepSaysWhyThereIsNoAnswer() {
        assertEquals(Comparison.Failed("Could not read the pump's history"), s.compare(moment(inputs = null), 45, 110))
        assertEquals(Comparison.Failed("Could not read the pump's history"), s.compare(moment(lastBolus = LastBolus.Unknown, inputs = priced), 45, 110))
        val old = priced.copy(glucose = listOf(Glucose(now.minusSeconds(601), 142.0)))
        assertEquals(Comparison.Failed("No recent blood sugar number"), s.compare(moment(inputs = old), 45, 110))
        for (cause in ForecastAnswer.Cause.entries) {
            forecast = { ForecastAnswer.NoAnswer(cause) }
            assertEquals(Comparison.NoAnswer(cause), s.compare(moment(inputs = priced), 45, 110))
        }
    }

    /** With no forecast worked out, and never from a reading over ten minutes old, or in place of a figure that is newer. */
    @Test fun carbsOnBoardWaitForNoBolus() {
        val eaten = priced.copy(
            glucose = (99 downTo 0).map { Glucose(now.minusSeconds(60 + it * 300L), 200.0) },
            carbs = listOf(Carbs(now.minusSeconds(30), 20.0)),
        )
        val left = CarbsLeft(CarbsOnBoard.of(eaten)!!, now.minusSeconds(60))
        assertEquals(20.0, left.grams, 0.01)
        for (m in listOf(moment(busy = true, inputs = eaten), moment(preBolus = true, inputs = eaten))) {
            val s = Suggestions(carbsNeeded = { error("no forecast is asked for") }, workOut = { _, _, _ -> error("no forecast is asked for") })
            s.read(m)
            assertEquals(left, s.carbsLeft)
            s.read(moment(unread = "x", inputs = null))
            assertEquals("the last one, with its reading's time", left, s.carbsLeft)
        }
        val old = Suggestions()
        old.read(moment(inputs = eaten.copy(glucose = eaten.glucose.filter { it.time < now.minusSeconds(600) })))
        assertNull(old.carbsLeft)
    }

    /** With no forecast worked out and no glucose, at a reading, a look and a history fetch: 1 U an hour ago, and an hour at half the profile's rate. */
    @Test fun insulinOnBoardWaitsForNoBolusAndNoReading() {
        val held = priced.copy(glucose = emptyList(), boluses = listOf(Bolus(now.minusSeconds(3600), 1.0, pumpId = 7)), basal = listOf(BasalDelivery(now.minusSeconds(3600), 60.0, 0.5, 1.0)))
        val left = InsulinOnBoard.of(held)
        assertEquals(0.768, left.bolus, 1e-9)
        assertTrue(left.basal < 0)
        assertEquals(now to held.boluses[0], left.at to left.newest)
        fun fresh() = Suggestions(carbsNeeded = { error("no forecast is asked for") }, workOut = { _, _, _ -> error("no forecast is asked for") })
        for (m in listOf(moment(busy = true, inputs = held), moment(preBolus = true, inputs = held))) {
            assertEquals("a reading", left, fresh().apply { read(m) }.insulinLeft)
            assertEquals("a look", left, fresh().apply { look(m) }.insulinLeft)
        }
        assertEquals("a history fetch", left, fresh().apply { onBoardChanged(held, LastBolus.None) }.insulinLeft)
    }

    @Test fun insulinOnBoardCountsThePumpsLastBolusOnce() {
        val last = Bolus(now.minusSeconds(3600), 1.0, pumpId = 7)
        for (history in listOf(emptyList(), listOf(last))) {
            val s = Suggestions()
            s.onBoardChanged(priced.copy(boluses = history), LastBolus.Delivered(last))
            assertEquals(0.768, s.insulinLeft!!.bolus, 1e-9)
            assertEquals(last, s.insulinLeft!!.newest)
        }
    }

    /** A profile with no rate for then, as for the forecast. */
    @Test fun insulinOnBoardThatCannotBeWorkedOutLeavesTheLastWithItsOwnMoment() {
        val s = Suggestions()
        s.onBoardChanged(priced, LastBolus.None)
        val left = s.insulinLeft
        assertEquals(InsulinLeft(0.0, 0.0, now, null), left)
        val later = now.plusSeconds(300)
        s.onBoardChanged(priced.copy(now = later, basal = listOf(BasalDelivery(now, 5.0, 0.5)), profile = PumpProfile(emptyList())), LastBolus.None)
        assertEquals(left, s.insulinLeft)
        s.read(moment(unread = "x", inputs = null))
        assertEquals(left, s.insulinLeft)
        s.onBoardChanged(priced.copy(now = later), LastBolus.None)
        assertEquals(later, s.insulinLeft!!.at)
    }

    /** With the rules themselves: the figures are the bolus rule's own, and 20 g just eaten are on board. */
    @Test fun theCompareStepsFiguresAreTheBolusRulesOwn() {
        val given = Bolus(now.minusSeconds(3600), 1.0)
        val level = priced.copy(
            glucose = (99 downTo 0).map { Glucose(now.minusSeconds(60 + it * 300L), 200.0) },
            carbs = listOf(Carbs(now.minusSeconds(30), 20.0)),
        )
        val answer = Suggestions().compare(moment(lastBolus = LastBolus.Delivered(given), inputs = level), grams = 18, target = 110) as Comparison.Answer
        val rule = (ForecastSuggestion.at(level.copy(boluses = listOf(given)), 2.5, carbsAsked = false) as ForecastAnswer.None).figures!!
        assertEquals(rule, answer.figures)
        assertTrue(rule.bolusInsulinActing > 0)
        assertEquals("20 g need all that is acting", 0.0, answer.uncovered, 0.0)
        assertEquals(2.0 + (rule.lowest - 110) / 40, answer.required, 1e-9)
        assertEquals(20.0, answer.carbsOnBoard!!, 0.01)
        assertEquals(Comparison.NoAnswer(ForecastAnswer.Cause.VALUE_MISSING), Suggestions().compare(moment(inputs = level, onBoard = null), 18, 110))
    }

    /** With the rules themselves, two minutes after 45 g and 5.00 U. */
    @Test fun aSnackMinutesAfterAMealIsNotCoveredByTheMealsInsulin() {
        val meal = Bolus(now.minusSeconds(120), 5.0)
        val level = priced.copy(glucose = (99 downTo 0).map { Glucose(now.minusSeconds(60 + it * 300L), 200.0) }, boluses = listOf(meal))
        fun with(share: Double) = moment(lastBolus = LastBolus.Delivered(meal), inputs = level.copy(carbs = listOf(Carbs(meal.time, 45.0, CarbSource.WITH_BOLUS, share))))
        val answer = Suggestions().compare(with(1.0), 18, 110) as Comparison.Answer
        assertEquals("less what absorbed since", 45.0, answer.carbsOnBoard!!, 0.5)
        assertColumn(2.0 + (answer.figures.lowest - 110) / 40, (answer.figures.lowest - 110) / 40, 0.0, answer)
        // Stopped partway: he may be entering the rest of them now, so only the share delivered uses up insulin.
        assertEquals("a fifth of it was delivered", 9.0, (Suggestions().compare(with(0.2), 18, 110) as Comparison.Answer).carbsOnBoard!!, 0.5)
        val now = Suggestions().apply { read(with(0.2)) }
        assertEquals("Now has them in full", 45.0, now.carbsLeft!!.grams, 0.5)
    }

    /** The reason given is the first one's, as at a reading. */
    @Test fun theCompareStepGivesTheReasonCarbsNeededGives() {
        carbs = CarbsAnswer.NoAnswer(ForecastAnswer.Cause.NOT_WARMED_UP)
        forecast = { ForecastAnswer.NoAnswer(ForecastAnswer.Cause.VALUE_MISSING) }
        assertEquals(Comparison.NoAnswer(ForecastAnswer.Cause.NOT_WARMED_UP), s.compare(moment(inputs = priced), 45, 110))
    }

    /** A Finish at 10 g to the unit, the forecast's lowest at target, 15 minutes after its pre-bolus of 2.00 U: 1.84 U of that is acting, and [other] units of other insulin. */
    private fun finished(other: Double, onBoard: Double?): Comparison.Answer {
        val preBolus = Bolus(now.minusSeconds(900), 2.0, pumpId = 77)
        val f = figures.copy(lowest = 110.0, needed = -1.84 - other, bolusInsulinActing = 1.84 + other)
        forecast = { ForecastAnswer.None(ForecastAnswer.Stop.TOO_SMALL, f) }
        carbs = onBoard?.let { CarbsAnswer.None(it) } ?: CarbsAnswer.NoAnswer(ForecastAnswer.Cause.VALUE_MISSING)
        val tens = inputs.copy(profile = PumpProfile(listOf(ProfileSegment(0, 1.0, 40.0, 10.0, 110.0))), boluses = listOf(Bolus(now.minusSeconds(9000), 5.0, pumpId = 76), preBolus))
        return s.compare(moment(preBolus = true, inputs = tens), 45, 110, preBolus = 77) as Comparison.Answer
    }

    /** It was given for these grams, so carbs from anything else never use it up (#295). */
    @Test fun aFinishAlwaysTakesOffItsOwnPreBolusInFull() {
        assertColumn(2.66, -1.84, 1.84, finished(other = 0.0, onBoard = 0.0))
        // 30 g left from an earlier meal, and 0.50 U of its insulin.
        assertColumn(2.66, -1.84, 1.84, finished(other = 0.5, onBoard = 30.0))
        // The meal was already logged, and has no insulin of its own.
        assertColumn(2.66, -1.84, 1.84, finished(other = 0.0, onBoard = 45.0))
    }

    /** What the other insulin has over the other carbs comes off too. */
    @Test fun aFinishAlsoTakesOffOtherInsulinThatNoCarbsNeed() {
        assertColumn(2.16, -2.34, 2.34, finished(other = 1.5, onBoard = 10.0))
        assertColumn(1.16, -3.34, 3.34, finished(other = 1.5, onBoard = null))
    }

    /** The pump's last bolus is the pre-bolus, 90 seconds after another that the history has: both count. */
    @Test fun aPreBolusRightAfterAnotherBolusIsStillTakenOff() {
        val history = priced.copy(boluses = listOf(Bolus(now.minusSeconds(990), 0.3, pumpId = 76)))
        forecast = { ForecastAnswer.None(ForecastAnswer.Stop.TOO_SMALL, figures.copy(bolusInsulinActing = 2.1)) }
        carbs = CarbsAnswer.None(500.0)
        val m = moment(lastBolus = LastBolus.Delivered(Bolus(now.minusSeconds(900), 2.0, pumpId = 77)), inputs = history)
        assertEquals(1.84, (s.compare(m, 45, 110, preBolus = 77) as Comparison.Answer).uncovered, 0.02)
        assertEquals(listOf(76, 77), workedOut.single().first.boluses.map { it.pumpId })
    }

    /** With the rules themselves, and the pump's last bolus the pre-bolus: the part taken off is what the bolus rule says is acting. */
    @Test fun aFinishTakesOffWhatTheBolusRuleSaysIsActing() {
        val level = priced.copy(
            glucose = (99 downTo 0).map { Glucose(now.minusSeconds(60 + it * 300L), 200.0) },
            carbs = listOf(Carbs(now.minusSeconds(30), 60.0)),
        )
        val m = moment(preBolus = true, lastBolus = LastBolus.Delivered(Bolus(now.minusSeconds(900), 3.0, pumpId = 77)), inputs = level)
        val answer = Suggestions().compare(m, 45, 110, preBolus = 77) as Comparison.Answer
        assertEquals(answer.figures.bolusInsulinActing, answer.uncovered, 1e-9)
        assertEquals("as any other bolus", 0.0, (Suggestions().compare(m, 45, 110) as Comparison.Answer).uncovered, 0.0)
    }

    // --- What stands for the row and page on Now (#166) ---

    private fun answered() = s.standing as Standing.Answered

    /** The switches gate the card and its notification alone: the answer is worked out, and stands, with both off. */
    @Test fun withBothSwitchesOffAnAnswerStandsAndNothingIsSuggested() {
        carbs = needed(15)
        val r = read(moment(boluses = false, carbs = false))
        assertEquals(Reading(Change.Nothing, CarbsChange.Nothing, amount(30), WorkedOut(s.standing, startedBefore = false, startedDuring = false)), r)
        assertEquals(1, readings)
        assertEquals(amount(30), answered().forecast)
        assertEquals(now.minusSeconds(60), answered().reading)
        assertNull(s.live)
        assertNull(s.carbs)
    }

    @Test fun eachSwitchGatesItsOwnRunAlone() {
        carbs = needed(15)
        val bolusesOnly = read(moment(carbs = false))
        assertTrue(bolusesOnly.bolus is Change.Started && bolusesOnly.carbs == CarbsChange.Nothing)
        assertTrue(s.endBoluses() is Change.Ended)
        assertTrue("the answer stands on", s.standing is Standing.Answered)
        val carbsOnly = read(moment(boluses = false))
        assertTrue(carbsOnly.bolus == Change.Nothing && carbsOnly.carbs is CarbsChange.Started)
        assertTrue(s.endCarbs() is CarbsChange.Ended)
        assertTrue(s.standing is Standing.Answered)
    }

    @Test fun whatStopsAnAnswerIsWhatStands() {
        for ((m, stands) in listOf(
            moment(connected = false) to Standing.None,
            moment(preBolus = true) to Standing.None,
            moment(busy = true) to Standing.BolusRunning,
            moment(unread = "Could not read the pump's clock") to Standing.Failed(now, "Could not read the pump's clock"),
            moment(inputs = null) to Standing.Failed(now, "Could not read the pump's history"),
        )) {
            read()
            assertTrue(s.live != null)
            assertTrue(read(m).bolus is Change.Ended)
            assertEquals(stands, s.standing)
        }
    }

    /** Whether carbs are needed is then not known, so the row has no answer either. */
    @Test fun carbsNeededThatCannotBeWorkedOutStandsAsNoAnswer() {
        read()
        carbs = CarbsAnswer.NoAnswer(ForecastAnswer.Cause.NOT_WARMED_UP)
        assertTrue(read().bolus is Change.Ended)
        assertEquals(ForecastAnswer.NoAnswer(ForecastAnswer.Cause.NOT_WARMED_UP), answered().forecast)
        assertEquals(carbs, answered().carbs)
    }

    /** It stands for the page whether or not carbs are needed, with the carbs on board. */
    @Test fun whatCarbsNeededSaysStands() {
        for (said in listOf(needed(15), CarbsAnswer.None(12.0))) {
            carbs = said
            read(moment(carbs = false))
            assertEquals(said, answered().carbs)
        }
    }

    /** What the forecast says stands with both switches off, and in a look, with whether the pump had rejected the reading. */
    @Test fun theForecastStandsWhateverTheSwitchesSay() {
        read(moment(boluses = false, carbs = false))
        assertEquals(amount(30), answered().forecast)
        assertFalse(answered().rejected)
        s.bolusStarted()
        forecast = { none }
        look(moment(inputs = inputs.copy(glucose = inputs.glucose.map { it.copy(accepted = false) })))
        assertEquals(none, answered().forecast)
        assertTrue(answered().rejected)
    }

    /** Dexcom's LOW has no number: with none in ten minutes, there is nothing current to work from. */
    @Test fun nothingIsWorkedOutFromAnOldNumber() {
        val old = inputs.copy(glucose = listOf(Glucose(now.minusSeconds(601), 55.0)))
        assertEquals(Change.Nothing, at(moment(inputs = old)))
        assertEquals(0, readings)
        assertEquals(Standing.Failed(now, "No recent blood sugar number"), s.standing)
    }

    /** Ten minutes after its reading, an answer, its card and its notification are gone, and Deliver sends nothing. */
    @Test fun everythingEndsTenMinutesAfterTheReading() {
        carbs = needed(15)
        read()
        val id = s.live!!.id
        val none = Reading(Change.Nothing, CarbsChange.Nothing)
        assertEquals(none, s.expire(later(9), pumpConnected = true))
        assertTrue(s.standing is Standing.Answered)
        val past = later(9).plusSeconds(1)
        assertNull("Deliver, before the clock is next looked at", s.take(id, past))
        val r = s.expire(past, pumpConnected = true)
        assertTrue(r.bolus is Change.Ended && r.carbs is CarbsChange.Ended)
        assertEquals(Standing.None, s.standing)
        assertEquals(none, s.expire(past, pumpConnected = true))
    }

    @Test fun everythingEndsWithThePumpNotConnected() {
        read()
        val id = s.live!!.id
        assertTrue(s.expire(now, pumpConnected = false).bolus is Change.Ended)
        assertEquals(Standing.None, s.standing)
        assertNull("a pump that comes back does not bring it back", s.take(id, now))
    }

    @Test fun aBolusStartingDropsTheAnswerAndLeavesCarbsNeededUntilItsReadingIsOld() {
        carbs = needed(15)
        read()
        s.bolusStarted()
        assertEquals(Standing.BolusRunning, s.standing)
        assertEquals(15, s.carbs!!.grams)
        look(moment(now = later(5), inputs = inputsAt(later(5))))
        assertTrue(s.standing is Standing.Answered)
        assertTrue("a look does not make it last longer", s.expire(later(10), pumpConnected = true).carbs is CarbsChange.Ended)
        assertTrue("the look's own answer is still good", s.standing is Standing.Answered)
    }

    /** A switch turned off ends what had lapsed too: turned on again, it starts a new one. */
    @Test fun aLapsedRunDoesNotGoOnPastItsSwitch() {
        carbs = needed(15)
        read(readingAt(0))
        s.expire(later(10), pumpConnected = true)
        s.endBoluses()
        val next = read(readingAt(10))
        assertTrue(next.bolus is Change.Started)
        assertTrue(next.carbs is CarbsChange.Updated)
        s.expire(later(20), pumpConnected = true)
        s.endCarbs()
        assertTrue(read(readingAt(20)).carbs is CarbsChange.Started)
    }

    /** A reading while the pump is not connected has no answer, so the next one starts anew. */
    @Test fun aReadingWhileThePumpIsNotConnectedMakesTheNextOneNew() {
        carbs = needed(15)
        read(readingAt(0))
        s.expire(later(1), pumpConnected = false)
        read(readingAt(5).copy(pumpConnected = false))
        val next = read(readingAt(10))
        assertTrue(next.bolus is Change.Started)
        assertTrue(next.carbs is CarbsChange.Started)
    }

    /** The bolus is counted from before the pump and the store were read, not from when the answer is worked out. */
    @Test fun aBolusStartingWhileTheInputsAreReadDropsTheAnswer() {
        val m = moment(started = s.bolusesStarted)
        s.bolusStarted()
        assertEquals(Change.Nothing, at(m))
        assertEquals(Standing.BolusRunning, s.standing)
        look(m)
        assertEquals(Standing.BolusRunning, s.standing)
    }

    private fun look(m: Moment = moment()) = s.look(m)
    private fun inputsAt(t: Instant) = inputs.copy(now = t, glucose = listOf(Glucose(t, 142.0)))

    /** Between readings, with no card up: no suggestion and no Carbs needed starts. */
    @Test fun aLookGivesTheRowItsAnswerAndStartsNoRun() {
        carbs = needed(15)
        look()
        assertEquals(amount(30), answered().forecast)
        assertNull(s.live)
        assertNull(s.carbs)
        look()
        assertEquals("one standing answer is enough", 1, readings)
    }

    /** #214: after a bolus the card and the chart are worked out from one history, whatever reached it meanwhile. */
    @Test fun aLookAfterABolusBringsCarbsNeededIntoLineWithTheAnswer() {
        carbs = needed(15)
        val before = (read().carbs as CarbsChange.Started).live
        s.bolusStarted()
        carbs = needed(4, minutes = 40).copy(line = listOf(110.0, 63.0))
        val after = (look() as CarbsChange.Updated).live
        assertEquals("the same run, so no alert", before.runId, after.runId)
        assertEquals(answered().carbs, s.carbs!!.needed)
        assertEquals(63.0, s.carbs!!.needed.lowest, 0.0)
        s.dismissCarbs(after.id)
        s.bolusStarted()
        assertTrue("a dismissal is kept", (look() as CarbsChange.Updated).live.dismissed)
        s.bolusStarted()
        carbs = noCarbs
        assertTrue(look() is CarbsChange.Ended)
        assertNull(s.carbs)
    }

    /** With no answer the chart has no line to disagree with, and a low that was asked about is not dropped for it. */
    @Test fun aLookWithNoAnswerLeavesCarbsNeededUp() {
        for (m in listOf(moment(unread = "Could not read the pump's clock"), moment())) {
            carbs = needed(15)
            read()
            s.bolusStarted()
            carbs = CarbsAnswer.NoAnswer(ForecastAnswer.Cause.NOT_WARMED_UP)
            assertEquals(CarbsChange.Nothing, look(m))
            assertEquals(15, s.carbs!!.grams)
        }
    }

    /** A reading worked out while a look was being so is the newer: the look gives way. */
    @Test fun aLookNeverReplacesAReadingsAnswer() {
        units = 0.0
        whileWorkingOut = { whileWorkingOut = {}; units = 0.4; read(); units = 0.0 }
        look()
        assertEquals(amount(40), answered().forecast)
        assertEquals(40, s.live!!.hundredths)
    }

    @Test fun aLookIsWantedAtMostEveryThirtySecondsAndOnlyWithNoAnswer() {
        assertTrue(s.wanted(now))
        assertFalse(s.wanted(now.plusSeconds(29)))
        assertTrue(s.wanted(now.plusSeconds(30)))
        read()
        assertFalse(s.wanted(later(5)))
        s.bolusStarted()
        assertTrue(s.wanted(later(6)))
        read(moment(unread = "Could not read the pump's clock"))
        assertFalse("No answer waits for the next reading", s.wanted(later(7)))
    }

    /** The pump, asked at a reading, says a bolus is running: that starts it here too, and Carbs needed still ends. */
    @Test fun aBolusFoundRunningWhileThePumpIsAskedEndsCarbsNeeded() {
        carbs = needed(15)
        read()
        val before = s.bolusesStarted
        s.bolusStarted()
        assertTrue(read(moment(now = later(5), busy = true, started = before)).carbs is CarbsChange.Ended)
        assertNull(s.carbs)
        assertEquals(Standing.BolusRunning, s.standing)
    }

    /** What is shown goes at ten minutes, whenever [Suggestions.expire] is next called. */
    @Test fun theRunsAreGoodForTenMinutesOfTheirReading() {
        read()
        assertTrue(s.good(later(9)))
        assertFalse(s.good(later(11)))
    }

    @Test fun anAnswerSaysWhatWasMuted() {
        for ((boluses, carbs) in listOf(true to false, false to true, false to false)) {
            read(moment(quiet = boluses, carbsQuiet = carbs))
            assertEquals(boluses to carbs, answered().run { quiet to carbsQuiet })
        }
    }
}
