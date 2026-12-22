package com.harmonichq.oref

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.math.roundToInt

/** When a suggestion starts, updates, ends, is dismissed and is delivered, with oref0's answers and the forecast's made up. */
class SuggestionsTest {
    private val now = Instant.parse("2026-03-10T22:00:00Z")
    private val inputs = Oref0Inputs(now, listOf(Glucose(now.minusSeconds(60), 142.0)), emptyList(), emptyList(), emptyList(), PumpProfile(emptyList(), 5.0), Oref0Settings(10.0, 4.0))
    private var units = 0.3
    private var error: String? = null
    private var eventual: Double? = 172.0
    private var carbs: CarbsReq? = null
    private var asked = 0
    private var askedWith: Oref0Inputs? = null
    private var whileAsking: () -> Unit = {}
    private var ids = 0
    /** What the forecast gives: [units], or nothing to suggest under the smallest step. */
    private var forecast: () -> ForecastAnswer = { if (units < 0.05) none else amount((units * 100).roundToInt()) }
    private var workedOut = emptyList<Triple<Oref0Inputs, Double?, Boolean>>()
    private val s = Suggestions(
        ask = { asked++; askedWith = it; whileAsking(); answer(units, error) },
        workOut = { inputs, onBoard, carbsAsked -> workedOut += Triple(inputs, onBoard, carbsAsked); forecast() },
        newId = { "id${++ids}" },
    )

    private val figures = ForecastAnswer.Figures(151.6, 0.617, 0.4, listOf(170.0, 151.6), 200.0, 110.0, 40.0, atMaxOnBoard = false, bolusWait = false)
    private val none = ForecastAnswer.None(ForecastAnswer.Stop.TOO_SMALL, figures)
    private fun amount(hundredths: Int) = ForecastAnswer.Amount(hundredths, figures)

    private fun moment(
        boluses: Boolean = true,
        carbs: Boolean = true,
        sleep: Boolean? = false,
        connected: Boolean = true,
        busy: Boolean = false,
        lastBolus: LastBolus = LastBolus.None,
        inputs: Oref0Inputs? = this.inputs,
        preBolus: Boolean = false,
        unread: String? = null,
        started: Int? = null,
        now: Instant = this.now,
        onBoard: Double? = 2.5,
    ) = Moment(now, boluses, carbs, sleep, connected, busy, lastBolus, inputs, preBolus, unread, started, onBoard)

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

    @Test fun itEndsWhenNothingIsWorkedOutOrOref0ReturnsAnError() {
        at()
        units = 0.0
        assertTrue(at() is Change.Ended)
        assertNull(s.live)
        assertEquals(Change.Nothing, at())
        units = 0.3
        at()
        error = "BG data is too old"
        assertTrue(at() is Change.Ended)
    }

    /** The amount is the forecast's, worked out from what oref0 was asked. oref0's own amount decides nothing. */
    @Test fun theAmountIsTheForecastsNotOref0s() {
        units = 0.0
        forecast = { amount(45) }
        val b = Bolus(now.minusSeconds(120), 1.0)
        val read = read(moment(lastBolus = LastBolus.Delivered(b)))
        val live = (read.bolus as Change.Started).live
        assertEquals(45, live.hundredths)
        assertEquals(amount(45), live.forecast)
        assertEquals(listOf(Triple(askedWith!!, 2.5, false)), workedOut)
        assertEquals(listOf(b), workedOut.single().first.boluses)
        assertEquals(live.forecast, read.forecast)
    }

    @Test fun nothingIsWorkedOutFromAnOref0Error() {
        error = "made up"
        assertNull(read().forecast)
        assertEquals(emptyList<Any>(), workedOut)
        assertNull(s.live)
    }

    /** A fault in asking settles the reading: what was live is not left to deliver, and what was dismissed stays so. */
    @Test fun oref0ThrowingEndsBothAndKeepsWhatWasDismissed() {
        carbs = CarbsReq(15, 25)
        read()
        val live = s.live!!
        s.dismissCarbs(s.carbs!!.id)
        val fault = IllegalStateException("made up")
        whileAsking = { throw fault }
        val read = read()
        assertEquals(Change.Ended(live), read.bolus)
        assertTrue(read.carbs is CarbsChange.Ended)
        assertEquals(ForecastAnswer.NoAnswer(ForecastAnswer.Cause.FAILED, fault), read.forecast)
        assertNull(s.take(live.id, now))
        whileAsking = {}
        read()
        s.dismiss(s.live!!.id)
        whileAsking = { throw fault }
        read()
        whileAsking = {}
        read()
        assertTrue(s.live!!.dismissed)
        assertTrue(s.carbs!!.dismissed)
    }

    /** Stopping the service cancels the ask: that is no answer about the reading, and changes nothing. */
    @Test fun aCanceledAskSettlesNothing() {
        val live = (at() as Change.Started).live
        whileAsking = { throw CancellationException("made up") }
        assertThrows(CancellationException::class.java) { read() }
        assertEquals(live, s.live)
    }

    /** Insulin and carbs are never offered together: this reading's own answer decides, from the first that asks to the first that does not. */
    @Test fun noBolusIsOfferedAtAReadingThatAsksForCarbs() {
        forecast = { if (workedOut.last().third) ForecastAnswer.None(ForecastAnswer.Stop.CARBS_ASKED, figures) else amount(30) }
        carbs = CarbsReq(1, 25)
        val first = read()
        assertEquals(Change.Nothing, first.bolus)
        assertTrue(first.carbs is CarbsChange.Started)
        carbs = null
        val after = read()
        assertTrue(after.bolus is Change.Started)
        assertTrue(after.carbs is CarbsChange.Ended)
        carbs = CarbsReq(15, 25)
        assertTrue(read().bolus is Change.Ended)
        s.dismissCarbs(s.carbs!!.id)
        assertEquals("dismissed, they are still asked for", Change.Nothing, read().bolus)
        assertTrue(s.carbs!!.dismissed)
        carbs = CarbsReq(0, null)
        assertTrue("under a gram is none", read().bolus is Change.Started)
        assertNull(s.carbs)
    }

    /** A fault in the forecast is no answer: Carbs needed goes on. */
    @Test fun carbsNeededGoesOnWhenTheForecastCannotBeWorkedOut() {
        carbs = CarbsReq(15, 25)
        forecast = { ForecastAnswer.NoAnswer(ForecastAnswer.Cause.FAILED, RuntimeException("made up")) }
        val read = read()
        assertEquals(Change.Nothing, read.bolus)
        assertTrue(read.carbs is CarbsChange.Started)
    }

    @Test fun aBolusStartingWhileItIsWorkedOutDropsTheAnswer() {
        forecast = { s.bolusStarted(); amount(30) }
        assertEquals(Reading(Change.Nothing, CarbsChange.Nothing), read())
        assertNull(s.live)
    }

    /** Dismissed, a reading that could not be worked out keeps it so; one with nothing to suggest, whatever stopped it, does not. */
    @Test fun dismissOutlastsNoAnswerAndNotNone() {
        val worksOut = forecast
        for (stop in listOf(ForecastAnswer.Stop.READING_AGE, ForecastAnswer.Stop.GLUCOSE_UNCHANGED, ForecastAnswer.Stop.TOO_SMALL)) {
            at()
            s.dismiss(s.live!!.id)
            forecast = { ForecastAnswer.NoAnswer(ForecastAnswer.Cause.NOT_WARMED_UP) }
            assertTrue(at() is Change.Ended)
            forecast = worksOut
            at()
            assertTrue(s.live!!.dismissed)
            forecast = { ForecastAnswer.None(stop, figures) }
            assertTrue(at() is Change.Ended)
            forecast = worksOut
            at()
            assertFalse("$stop", s.live!!.dismissed)
        }
    }

    /** #54: none while a pre-bolus is pending, and a live one ends at the reading after it was sent. */
    @Test fun aPendingPreBolusPausesSuggestions() {
        at()
        assertTrue(at(moment(preBolus = true)) is Change.Ended)
        val before = asked
        assertEquals(Change.Nothing, at(moment(preBolus = true)))
        assertEquals(before, asked)
    }

    /** The phone reads oref0's inputs only when [Moment.clear]: whatever else stops a suggestion leaves them unread. */
    @Test fun aMomentIsClearWhenOnlyItsInputsAreLeft() {
        assertTrue(moment(inputs = null).clear)
        val stopped = listOf(
            moment(connected = false), moment(busy = true), moment(preBolus = true), moment(lastBolus = LastBolus.Unknown), moment(unread = "x"),
        )
        for (m in stopped) {
            assertFalse(m.clear)
            assertEquals(Change.Nothing, at(m))
        }
        assertEquals(0, asked)
    }

    @Test fun nothingIsAskedWhileSomethingStopsASuggestion() {
        for (m in listOf(moment(connected = false), moment(busy = true), moment(inputs = null))) {
            assertEquals(Change.Nothing, at(m))
        }
        assertEquals(0, asked)
    }

    /**
     * Control-IQ's Sleep: oref0 still suggests, shown on Now, but quietly, with no notification
     * (amended 2026-12-18); the same run is no longer quiet once Sleep ends.
     */
    @Test fun duringSleepASuggestionIsQuiet() {
        val asleep = (at(moment(sleep = true)) as Change.Started).live
        assertTrue(asleep.quiet)
        assertEquals(30, asleep.hundredths)
        val awake = (at() as Change.Updated).live
        assertEquals(asleep.runId, awake.runId)
        assertTrue(!awake.quiet)
        assertTrue((at(moment(sleep = true)) as Change.Updated).live.quiet)
    }

    @Test fun dismissHidesTheRunUntilItEnds() {
        val first = (at() as Change.Started).live
        assertTrue(s.dismiss(first.id))
        val next = (at() as Change.Updated).live
        assertTrue(next.dismissed)
        assertNull("a dismissed suggestion cannot be delivered", s.take(next.id, now))
        units = 0.0
        at()
        units = 0.3
        val again = at() as Change.Started
        assertTrue(!again.live.dismissed)
    }

    private fun later(minutes: Long) = now.plusSeconds(60 * minutes)

    /** Ended for want of an answer, oref0 has not stopped: what was dismissed comes back dismissed, until it answers with none (#166). */
    @Test fun dismissOutlastsARunThatEndedWithNoAnswer() {
        val ends = listOf<Pair<String, () -> Unit>>(
            "old" to { s.expire(later(11), pumpConnected = true) },
            "not connected" to { s.expire(now, pumpConnected = false) },
            "an error" to { error = "made up"; read(); error = null },
            "a bolus" to { s.bolusStarted(); read(moment(busy = true)) },
            "the switches" to { s.endBoluses(); s.endCarbs() },
        )
        for ((how, end) in ends) {
            carbs = CarbsReq(15, 25)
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
            carbs = null
            units = 0.0
            read()
            carbs = CarbsReq(15, 25)
            units = 0.3
            read()
            assertFalse("$how, then none", s.live!!.dismissed)
            assertFalse("$how, then none", s.carbs!!.dismissed)
        }
    }

    /** Connor, 2026-12-21: Carbs needed that he dismissed comes back, alerting as a new one, when the grams rise well over it. */
    @Test fun dismissedCarbsNeededComesBackWhenItAsksForTenGramsMore() {
        carbs = CarbsReq(15, 25)
        read()
        s.dismissCarbs(s.carbs!!.id)
        carbs = CarbsReq(20, 25)
        assertTrue((read().carbs as CarbsChange.Updated).live.dismissed)
        carbs = CarbsReq(24, 20)
        assertTrue("counted from what he dismissed", (read().carbs as CarbsChange.Updated).live.dismissed)
        carbs = CarbsReq(25, 20)
        assertFalse((read().carbs as CarbsChange.Started).live.dismissed)
        carbs = CarbsReq(15, 25)
        assertFalse("and stays until he dismisses it again", (read().carbs as CarbsChange.Updated).live.dismissed)
        s.dismissCarbs(s.carbs!!.id)
        s.expire(later(11), pumpConnected = true)
        carbs = CarbsReq(25, 20)
        assertFalse("after a gap too", (read().carbs as CarbsChange.Started).live.dismissed)
    }

    @Test fun bothEndTenMinutesAfterTheirReading() {
        carbs = CarbsReq(15, 25)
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

    /** The reading after a missed one comes seconds after both ended: oref0 never stopped, so neither is new. */
    @Test fun bothGoOnAfterOneMissedReading() {
        carbs = CarbsReq(15, 25)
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
        carbs = CarbsReq(15, 25)
        read(readingAt(0))
        val late = read(readingAt(30))
        assertTrue(late.bolus is Change.Started)
        assertTrue(late.carbs is CarbsChange.Started)
        units = 0.0
        carbs = null
        val none = read(readingAt(60))
        assertTrue("what shows still goes", none.bolus is Change.Ended)
        assertTrue(none.carbs is CarbsChange.Ended)
    }

    /** A bolus ends a suggestion that had lapsed, as it does a live one; Carbs needed goes on. */
    @Test fun aSuggestionAfterABolusIsNewThoughTheLastHadLapsed() {
        carbs = CarbsReq(15, 25)
        read(readingAt(0))
        s.expire(later(1), pumpConnected = false)
        s.bolusStarted()
        val next = read(readingAt(5))
        assertTrue(next.bolus is Change.Started)
        assertTrue(next.carbs is CarbsChange.Updated)
    }

    /** One that comes back for asking more is a new one, whatever ended meanwhile. */
    @Test fun carbsNeededRisenAfterAMissedReadingIsNew() {
        carbs = CarbsReq(15, 25)
        read(readingAt(0))
        s.dismissCarbs(s.carbs!!.id)
        s.expire(later(10), pumpConnected = true)
        carbs = CarbsReq(25, 20)
        assertFalse((read(readingAt(10)).carbs as CarbsChange.Started).live.dismissed)
    }

    @Test fun aRunOref0EndedDoesNotGoOn() {
        read(readingAt(0))
        s.expire(later(10), pumpConnected = true)
        units = 0.0
        read(readingAt(10))
        units = 0.3
        assertTrue(read(readingAt(11)).bolus is Change.Started)
    }

    /** An answer about it would end at once. */
    @Test fun nothingIsAskedAboutAnOldReading() {
        read()
        val before = asked
        assertTrue(read(moment(now = later(10))).bolus is Change.Ended)
        assertEquals(before, asked)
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

    @Test fun aSuggestionNotSentStaysGoneOnceItIsNotCurrent() {
        val since = listOf<Pair<String, () -> Unit>>(
            "a reading" to { read(moment(busy = true)) },
            "a reading thrown away" to { whileAsking = { s.bolusStarted(permitted = true) }; read(); whileAsking = {} },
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


    /** Issue #85, Connor's rule: from the moment a bolus is requested until it is delivered, oref0 is not asked. */
    @Test fun aRequestedOrDeliveringBolusStopsOref0AndEndsTheLiveOne() {
        at()
        asked = 0
        assertTrue(at(moment(busy = true)) is Change.Ended)
        assertEquals(Change.Nothing, at(moment(busy = true)))
        assertEquals(0, asked)
    }

    /** Without the pump's own word on its last bolus, a bolus it just delivered may not be counted: oref0 is not asked. */
    @Test fun nothingIsAskedWithoutThePumpsLastBolus() {
        at()
        asked = 0
        assertTrue(at(moment(lastBolus = LastBolus.Unknown)) is Change.Ended)
        assertEquals(0, asked)
    }

    /** A bolus the pump has delivered but the store's history does not have yet is counted from the pump's own status. */
    @Test fun aDeliveredBolusNotYetInHistoryIsCounted() {
        val delivered = Bolus(now.minusSeconds(90), 0.3)
        assertTrue(at(moment(lastBolus = LastBolus.Delivered(delivered))) is Change.Started)
        assertEquals(listOf(delivered), askedWith!!.boluses)
    }

    @Test fun aBolusAlreadyInHistoryIsCountedOnce() {
        val inHistory = Bolus(now.minusSeconds(600), 1.0)
        val withIt = inputs.copy(boluses = listOf(inHistory))
        at(moment(lastBolus = LastBolus.Delivered(Bolus(now.minusSeconds(580), 1.0)), inputs = withIt))
        assertEquals(listOf(inHistory), askedWith!!.boluses)
    }

    /** Once the bolus is counted, suggestions resume. */
    @Test fun suggestionsResumeOnceTheBolusIsCounted() {
        at(moment(busy = true))
        assertEquals(0, asked)
        assertTrue(at(moment(lastBolus = LastBolus.Delivered(Bolus(now.minusSeconds(30), 0.3)))) is Change.Started)
        assertEquals(1, asked)
    }

    /** A bolus starting, from the phone, the watch or the pump, withdraws the live suggestion at once. */
    @Test fun aBolusStartingWithdrawsTheLiveOne() {
        val live = (at() as Change.Started).live
        assertEquals(Change.Ended(live), s.bolusStarted())
        assertNull(s.live)
        assertNull("a withdrawn suggestion cannot be delivered", s.take(live.id, now))
        assertEquals(Change.Nothing, s.bolusStarted())
    }

    /** oref0's answer for a reading during which a bolus started is thrown away. */
    @Test fun aBolusStartingWhileOref0WorksDropsItsAnswer() {
        whileAsking = { s.bolusStarted() }
        assertEquals(Change.Nothing, at())
        assertNull(s.live)
    }

    private fun answer(units: Double, error: String?) = Oref0Suggestion(
        smbUnits = units, reason = "", eventualBg = eventual, predictions = Predictions(null, null, null, null),
        insulinReq = 0.62, bg = 142.0, iob = 2.45, cob = 0.0, informationalTempBasal = null, error = error, log = emptyList(),
        carbsReq = carbs,
    )

    private fun read(m: Moment = moment()) = runBlocking { s.read(m) }

    /** Carbs needed: oref0's carbs, one run of back-to-back readings, its grams updating in place. */
    @Test fun carbsNeededStartsUpdatesAndEnds() {
        units = 0.0
        carbs = CarbsReq(15, 25)
        val started = read().carbs as CarbsChange.Started
        assertEquals(CarbsLive(started.live.runId, started.live.id, 15, 172, 25, false, started.live.answer), started.live)
        carbs = CarbsReq(18, 20)
        val updated = read().carbs as CarbsChange.Updated
        assertEquals(started.live.runId, updated.live.runId)
        assertEquals(18, updated.live.grams)
        carbs = null
        assertTrue(read().carbs is CarbsChange.Ended)
        assertNull(s.carbs)
        assertEquals(CarbsChange.Nothing, read().carbs)
    }

    /** The suggested boluses' pause rules hold for it too: whatever stops a suggestion ends it. */
    @Test fun carbsNeededPausesAsSuggestionsDo() {
        units = 0.0
        carbs = CarbsReq(15, 25)
        for (m in listOf(moment(connected = false), moment(busy = true), moment(preBolus = true), moment(lastBolus = LastBolus.Unknown), moment(inputs = null))) {
            assertTrue(read().carbs is CarbsChange.Started)
            assertTrue("$m", read(m).carbs is CarbsChange.Ended)
        }
        error = "BG data is too old"
        read(moment())
        assertNull(s.carbs)
    }

    /** Control-IQ's Sleep does not pause Carbs needed. */
    @Test fun carbsNeededGoesOnDuringSleep() {
        units = 0.0
        carbs = CarbsReq(15, 25)
        assertTrue(read(moment(sleep = true)).carbs is CarbsChange.Started)
        assertTrue(read(moment(sleep = true)).carbs is CarbsChange.Updated)
    }

    @Test fun dismissHidesCarbsNeededUntilItEnds() {
        units = 0.0
        carbs = CarbsReq(15, 25)
        val first = (read().carbs as CarbsChange.Started).live
        assertTrue(!s.dismissCarbs("someone else"))
        assertTrue(s.dismissCarbs(first.id))
        assertTrue((read().carbs as CarbsChange.Updated).live.dismissed)
        carbs = null
        read()
        carbs = CarbsReq(10, 30)
        assertTrue(!(read().carbs as CarbsChange.Started).live.dismissed)
    }

    /** A suggested bolus and carbs needed are each their own run, from the one answer. */
    @Test fun oneAnswerFeedsBoth() {
        carbs = CarbsReq(15, 25)
        val r = read()
        assertTrue(r.bolus is Change.Started)
        assertTrue(r.carbs is CarbsChange.Started)
        assertEquals(1, asked)
    }

    /** An answer thrown away for a bolus starting changes carbs needed neither. */
    @Test fun aBolusStartingWhileOref0WorksLeavesCarbsNeeded() {
        units = 0.0
        carbs = CarbsReq(15, 25)
        read()
        whileAsking = { s.bolusStarted() }
        assertEquals(CarbsChange.Nothing, read().carbs)
        assertEquals(15, s.carbs!!.grams)
    }

    private fun compare(m: Moment, grams: Int = 0) = runBlocking { s.compare(m, grams) }

    /**
     * The Bolus panel's compare step (#123): oref0 is asked whatever the switch, Sleep, a busy bolus
     * or a pending pre-bolus say, with the pump's last bolus counted, and the live suggestion and
     * Carbs needed are left as they were.
     */
    @Test fun theCompareStepAsksWhateverTheSwitchSays() {
        val live = (at() as Change.Started).live
        carbs = CarbsReq(15, 25)
        val delivered = Bolus(now.minusSeconds(90), 0.3)
        val off = moment(boluses = false, carbs = false, sleep = true, busy = true, preBolus = true, lastBolus = LastBolus.Delivered(delivered))
        val before = asked
        val answer = compare(off)!!
        assertEquals(before + 1, asked)
        assertEquals(listOf(delivered), askedWith!!.boluses)
        assertEquals(0.62, answer.insulinReq!!, 0.0)
        assertEquals(live, s.live)
        assertNull(s.carbs)
    }

    /**
     * The carbs on the panel are a meal eaten as oref0 is asked, for that ask only: the next ask
     * without them, and the next reading, see only the history's.
     */
    @Test fun theCompareStepGivesOref0ThePanelsCarbsForThatAskOnly() {
        val m = moment()
        val history = m.inputs!!.carbs
        compare(m, grams = 45)
        assertEquals(history + Carbs(m.inputs!!.now, 45.0), askedWith!!.carbs)
        compare(m, grams = 0)
        assertEquals(history, askedWith!!.carbs)
        compare(m, grams = 45)
        at(m)
        assertEquals(history, askedWith!!.carbs)
    }

    /** With nothing to work from, or no answer from the pump about its last bolus, oref0 is not asked. */
    @Test fun theCompareStepCannotAskWithoutInputsOrTheLastBolus() {
        assertNull(compare(moment(inputs = null)))
        assertNull(compare(moment(lastBolus = LastBolus.Unknown)))
        assertEquals(0, asked)
    }

    // --- What stands for the row and page on Now (#166) ---

    private fun answered() = s.standing as Standing.Answered

    /** The switches gate the card and its notification alone: oref0 is asked, and its answer stands, with both off. */
    @Test fun withBothSwitchesOffOref0IsAskedAndNothingIsSuggested() {
        carbs = CarbsReq(15, 25)
        val r = read(moment(boluses = false, carbs = false))
        assertEquals(Reading(Change.Nothing, CarbsChange.Nothing, amount(30)), r)
        assertEquals(1, asked)
        assertEquals(amount(30), answered().forecast)
        assertEquals(now.minusSeconds(60), answered().reading)
        assertNull(s.live)
        assertNull(s.carbs)
    }

    @Test fun eachSwitchGatesItsOwnRunAlone() {
        carbs = CarbsReq(15, 25)
        val bolusesOnly = read(moment(carbs = false))
        assertTrue(bolusesOnly.bolus is Change.Started && bolusesOnly.carbs == CarbsChange.Nothing)
        assertTrue(s.endBoluses() is Change.Ended)
        assertTrue("the answer stands on", s.standing is Standing.Answered)
        val carbsOnly = read(moment(boluses = false))
        assertTrue(carbsOnly.bolus == Change.Nothing && carbsOnly.carbs is CarbsChange.Started)
        assertTrue(s.endCarbs() is CarbsChange.Ended)
        assertTrue(s.standing is Standing.Answered)
    }

    @Test fun whatStopsOref0IsWhatStands() {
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

    /** oref0's error, and a failure of its own code: whether carbs are needed is then not known. */
    @Test fun oref0sFailuresStandAsNoAnswerAndEndTheLiveOne() {
        read()
        error = "BG data is too old"
        assertTrue(read().bolus is Change.Ended)
        assertEquals(Standing.Failed(now, "BG data is too old"), s.standing)
        error = null
        read()
        val fault = IllegalStateException("oref0 broke")
        whileAsking = { throw fault }
        assertTrue(read().bolus is Change.Ended)
        assertEquals(Standing.Failed(now, "oref0 broke", fault), s.standing)
    }

    /** oref0 refuses unchanged glucose with no eventual BG. The forecast's own answer stands: it is not a failure. */
    @Test fun anOref0AnswerWithNoEventualBgIsAnAnswer() {
        eventual = null
        val unchanged = ForecastAnswer.None(ForecastAnswer.Stop.GLUCOSE_UNCHANGED, figures)
        forecast = { unchanged }
        read()
        assertEquals(unchanged, answered().forecast)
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

    /** Dexcom's LOW has no number: with none in ten minutes, oref0 has nothing current to answer about. */
    @Test fun oref0IsNotAskedAboutAnOldNumber() {
        val old = inputs.copy(glucose = listOf(Glucose(now.minusSeconds(601), 55.0)))
        assertEquals(Change.Nothing, at(moment(inputs = old)))
        assertEquals(0, asked)
        assertEquals(Standing.Failed(now, "No recent blood sugar number"), s.standing)
    }

    /** Ten minutes after its reading, an answer, its card and its notification are gone, and Deliver sends nothing. */
    @Test fun everythingEndsTenMinutesAfterTheReading() {
        carbs = CarbsReq(15, 25)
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
        carbs = CarbsReq(15, 25)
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
        carbs = CarbsReq(15, 25)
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
        carbs = CarbsReq(15, 25)
        read(readingAt(0))
        s.expire(later(1), pumpConnected = false)
        read(readingAt(5).copy(pumpConnected = false))
        val next = read(readingAt(10))
        assertTrue(next.bolus is Change.Started)
        assertTrue(next.carbs is CarbsChange.Started)
    }

    /** The bolus is counted from before the pump and the store were read, not from when oref0 is asked. */
    @Test fun aBolusStartingWhileTheInputsAreReadDropsTheAnswer() {
        val m = moment(started = s.bolusesStarted)
        s.bolusStarted()
        assertEquals(Change.Nothing, at(m))
        assertEquals(Standing.BolusRunning, s.standing)
        look(m)
        assertEquals(Standing.BolusRunning, s.standing)
    }

    private fun look(m: Moment = moment()) = runBlocking { s.look(m) }
    private fun inputsAt(t: Instant) = inputs.copy(now = t, glucose = listOf(Glucose(t, 142.0)))

    /** Between readings, for the row alone: no suggestion and no Carbs needed starts, changes or ends. */
    @Test fun aLookGivesTheRowItsAnswerAndChangesNoRun() {
        carbs = CarbsReq(15, 25)
        look()
        assertEquals(amount(30), answered().forecast)
        assertNull(s.live)
        assertNull(s.carbs)
        look()
        assertEquals("one standing answer is enough", 1, asked)
    }

    /** A reading worked out while a look waited on oref0 is the newer: the look gives way. */
    @Test fun aLookNeverReplacesAReadingsAnswer() {
        units = 0.0
        whileAsking = { whileAsking = {}; units = 0.4; read(); units = 0.0 }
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
        carbs = CarbsReq(15, 25)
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

    @Test fun anAnswerSaysWhetherSleepWasOn() {
        read(moment(sleep = true))
        assertTrue(answered().sleep)
        read(moment(sleep = false))
        assertFalse(answered().sleep)
        read(moment(sleep = null))
        assertFalse("the pump has not said", answered().sleep)
        assertTrue("but nothing notifies until it does", s.live!!.quiet)
    }
}
