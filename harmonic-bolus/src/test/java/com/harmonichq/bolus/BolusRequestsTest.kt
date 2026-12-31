package com.harmonichq.bolus

import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.request.control.BolusPermissionRequest
import com.jwoglom.pumpx2.pump.messages.request.control.CancelBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.RemoteCarbEntryRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBolusStatusRequest
import com.harmonichq.bolus.Outcome.CANCELED
import com.harmonichq.bolus.Outcome.CANCEL_NO_ANSWER
import com.harmonichq.bolus.Outcome.LOGGED
import com.harmonichq.bolus.Outcome.NOT_LOGGED
import com.harmonichq.bolus.Outcome.NOT_SENT
import com.harmonichq.bolus.Outcome.NO_ANSWER
import com.harmonichq.bolus.Outcome.SENDING
import com.harmonichq.bolus.Outcome.SENT
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusV2Response
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The bolus layer against a fake pump. Every number is made up. A "restart"
 * abandons the phone mid-request, as a killed process would, and starts a new
 * one over the same storage; the pump keeps whatever it already did.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BolusRequestsTest {
    @get:Rule val tmp = TemporaryFolder()

    private inner class Rig(val scope: TestScope, val dir: File = tmp.newFolder()) {
        val pump = FakePump(scope)
        /** Seconds the watch's clock runs ahead of the phone's (negative: behind). */
        var watchAhead = 0L
        /** Seconds the phone's wall clock has been moved; its monotonic clock never moves back. */
        var wallShift = 0L
        var owner = BolusOwner { scope.currentTime }
        private var process = Job()
        var phone = start()

        fun phoneNow() = 1_800_000_000L + scope.currentTime / 1000 + wallShift
        /** The watch's `sentAt` for a request it sent [ago] seconds ago. */
        fun sentAt(ago: Long = 0) = phoneNow() + watchAhead - ago
        /**
         * The process dies mid-[request]: nothing it would still do reaches
         * storage, because a killed process runs no cleanup.
         */
        fun kill(request: Job) {
            val file = File(dir, "requests.log")
            file.setWritable(false)
            request.cancel()
            scope.runCurrent()
            file.setWritable(true)
        }
        /** A new process: a new phone and a new owner record, over the same storage. */
        fun restart() {
            process.cancel()
            owner = BolusOwner { scope.currentTime }
            phone = start()
        }
        private fun start(): BolusRequests {
            process = Job(scope.backgroundScope.coroutineContext[Job])
            return BolusRequests(
                dir, pump, ::phoneNow, owner,
                monoMs = { scope.currentTime },
                scope = CoroutineScope(scope.backgroundScope.coroutineContext + process),
            ).also { pump.phone = it }
        }
    }

    private fun rig(test: suspend TestScope.(Rig) -> Unit) = runTest { test(Rig(this)) }

    // --- Sending, in hundredths ---

    @Test
    fun aBolusGoesToThePumpOnceExactlyAsAsked() = rig { r ->
        val answer = r.phone.bolus("b1", r.sentAt(), hundredths = 450, carbs = 30)

        assertEquals(Answer("b1", SENT, carbs = 30, running = true), answer)
        val sent = r.pump.boluses.single()
        assertEquals(4500L, sent.totalVolume)
        assertEquals(30, sent.bolusCarbs)
        assertEquals(4500L, sent.foodVolume)
        val carbEntry = r.pump.received.filterIsInstance<RemoteCarbEntryRequest>().single()
        assertEquals(30, carbEntry.carbs)
        assertEquals(sent.bolusID, carbEntry.bolusId)
    }

    /**
     * What the pump is sent, in numbers, for each kind of bolus this layer sends. PumpX2 1.9.3 gave its
     * bolus type labels other values, so a label can compile and mean another bolus: these stay numbers.
     */
    @Test
    fun theBolusMessageIsTheSameNumbersWhateverPumpX2CallsThem() = rig { r ->
        r.phone.bolus("units", r.sentAt(), hundredths = 450, carbs = 0)
        r.pump.finish()
        r.phone.bolus("carbs", r.sentAt(), hundredths = 450, carbs = 30)

        val (units, carbs) = r.pump.boluses
        assertEquals(8, units.bolusTypeBitmask)
        assertEquals(9, carbs.bolusTypeBitmask)
        // Total 4500, bolus id 200, type 8, nothing for food or correction.
        assertEquals("94110000" + "c800" + "0000" + "08" + "00".repeat(28), units.cargo.hex())
        // Total 4500, bolus id 201, type 9, all of it for food, 30 g.
        assertEquals("94110000" + "c900" + "0000" + "09" + "94110000" + "00000000" + "1e00" + "00".repeat(18), carbs.cargo.hex())
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    @Test
    fun hundredthsReachThePumpUnrounded() = rig { r ->
        for ((i, hundredths) in listOf(5, 13, 67, 253, 2_499).withIndex()) {
            assertEquals(SENT, r.phone.bolus("b$i", r.sentAt(), hundredths, carbs = 0).outcome)
            assertEquals(hundredths * 10L, r.pump.boluses.last().totalVolume)
            r.pump.finish()
        }
        assertTrue(r.pump.received.none { it is RemoteCarbEntryRequest })
    }

    /** What the pump then says of the bolus before it can make it out of date. */
    @Test
    fun aBolusThatNoLongerStandsOnceThePumpWasReadIsNotSent() = rig { r ->
        val answer = r.phone.bolus("b1", r.sentAt(), 450, 0, stands = { r.pump.received.isEmpty() })

        assertEquals(NOT_SENT, answer.outcome)
        assertEquals(emptyList<Message>(), r.pump.actions)
        assertEquals("nor when it comes again", NOT_SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        assertEquals(SENT, r.phone.bolus("b2", r.sentAt(), 450, 0).outcome)
    }

    /** Word that comes from another asker's read, while the pump grants permission and takes the carbs. */
    @Test
    fun aBolusThatStopsStandingBeforeItsMessageIsNotSent() = rig { r ->
        val answer = r.phone.bolus("b1", r.sentAt(), 450, 30, stands = { r.pump.received.none { it is RemoteCarbEntryRequest } })

        assertEquals(NOT_SENT, answer.outcome)
        assertEquals(1, r.pump.received.count { it is RemoteCarbEntryRequest })
        assertEquals(0, r.pump.boluses.size)
        assertEquals("the permission goes back", 1, r.pump.received.count { it is CancelBolusRequest })
    }

    @Test
    fun aBolusNobodyCanSayStillStandsIsNotSent() = rig { r ->
        val answer = r.phone.bolus("b1", r.sentAt(), 450, 30, stands = { r.pump.received.none { it is RemoteCarbEntryRequest } || error("the record cannot be read") })

        assertEquals(NOT_SENT, answer.outcome)
        assertEquals(0, r.pump.boluses.size)
        assertEquals("the permission goes back", 1, r.pump.received.count { it is CancelBolusRequest })
    }

    @Test
    fun thePumpsNumberForABolusIsKnownByItsId() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        assertEquals(r.pump.boluses.single().bolusID, r.phone.pumpBolusId("b1"))
        r.phone.bolus("none", r.sentAt(), 0, 0)
        assertEquals(null, r.phone.pumpBolusId("none"))
        assertEquals(null, r.phone.pumpBolusId("never"))
    }

    @Test
    fun aBolusOfNothingIsNotSent() = rig { r ->
        assertEquals(NOT_SENT, r.phone.bolus("b1", r.sentAt(), hundredths = 0, carbs = 0).outcome)
        assertEquals(NOT_SENT, r.phone.bolus("b2", r.sentAt(), hundredths = 100, carbs = -1).outcome)
        assertTrue(r.pump.received.isEmpty())
    }

    @Test
    fun aBolusUnderThePumpsSmallestIsNotSent() = rig { r ->
        // The pump takes 0.05 U at the least (pumpX2's InitiateBolusRequest).
        for ((i, hundredths) in listOf(1, 4).withIndex()) {
            assertEquals(NOT_SENT, r.phone.bolus("b$i", r.sentAt(), hundredths, carbs = 0).outcome)
        }
        assertTrue(r.pump.received.isEmpty())
        assertEquals(5, BolusRequests.MIN_HUNDREDTHS)
    }

    // --- The same id twice ---

    @Test
    fun theSameIdTwiceSendsOnce() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        val seen = r.pump.received.size

        val again = r.phone.bolus("b1", r.sentAt(), 900, 0)

        assertEquals(Answer("b1", SENT, carbs = 0, running = true), again)
        assertEquals(seen, r.pump.received.size)
        assertEquals(1, r.pump.boluses.size)
    }

    @Test
    fun theSameIdTwiceAtOnceSendsOnce() = rig { r ->
        r.pump.answerAfterMs = 1_000
        val first = async { r.phone.bolus("b1", r.sentAt(), 450, 0) }
        runCurrent()
        val second = async { r.phone.bolus("b1", r.sentAt(), 450, 0) }

        assertEquals(SENDING, second.await().outcome)
        assertEquals(SENT, first.await().outcome)
        assertEquals(1, r.pump.boluses.size)
    }

    @Test
    fun theSameIdTwiceLogsCarbsOnce() = rig { r ->
        assertEquals(LOGGED, r.phone.logCarbs("l1", r.sentAt(), 25).outcome)
        assertEquals(LOGGED, r.phone.logCarbs("l1", r.sentAt(), 25).outcome)
        assertEquals(1, r.phone.loggedCarbs().size)
    }

    // --- Late requests and clocks ---

    @Test
    fun aBolusSixtySecondsOldIsSentAndOneSecondLaterIsNot() = rig { r ->
        assertEquals(NOT_SENT, r.phone.bolus("late", r.sentAt(ago = 61), 450, 0).outcome)
        assertTrue(r.pump.received.isEmpty())

        assertEquals(SENT, r.phone.bolus("onTime", r.sentAt(ago = 60), 450, 0).outcome)
    }

    @Test
    fun lateCarbsAreNotLoggedAndALateCancelCancelsNothing() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)

        assertEquals(NOT_LOGGED, r.phone.logCarbs("l1", r.sentAt(ago = 61), 25).outcome)
        assertEquals(CANCEL_NO_ANSWER, r.phone.cancel("x1", r.sentAt(ago = 61), "b1").outcome)

        assertTrue(r.phone.loggedCarbs().isEmpty())
        assertTrue(r.pump.received.none { it is CancelBolusRequest })
        assertTrue(r.pump.running != null)
    }

    @Test
    fun aRequestThatTurnsLateBeforeThePumpIsAskedIsNotSent() = rig { r ->
        r.pump.answerAfterMs = 6_000

        val answer = r.phone.bolus("b1", r.sentAt(ago = 55), 450, 0)

        assertEquals(NOT_SENT, answer.outcome)
        assertTrue(r.pump.boluses.isEmpty())
        // The permission the pump gave is cancelled, so the pump does not hold it open.
        assertTrue(r.pump.received.any { it is CancelBolusRequest })
    }

    @Test
    fun aWatchClockUpToTenSecondsAheadIsTrusted() = rig { r ->
        r.watchAhead = 10
        assertEquals(SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
    }

    @Test
    fun aWatchClockMoreThanTenSecondsAheadIsNot() = rig { r ->
        r.watchAhead = 11
        assertEquals(NOT_SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        assertEquals(NOT_LOGGED, r.phone.logCarbs("l1", r.sentAt(), 25).outcome)
        assertTrue(r.pump.received.isEmpty())
    }

    @Test
    fun aWatchClockBehindCountsAgainstTheSixtySeconds() = rig { r ->
        r.watchAhead = -30
        assertEquals(NOT_SENT, r.phone.bolus("b1", r.sentAt(ago = 31), 450, 0).outcome)
        assertEquals(SENT, r.phone.bolus("b2", r.sentAt(ago = 30), 450, 0).outcome)
    }

    // --- A restart at each step ---

    @Test
    fun aRestartAfterStoringNeverSends() = rig { r ->
        r.pump.quietTo += com.jwoglom.pumpx2.pump.messages.request.control.BolusPermissionRequest::class.java
        val request = launch { r.phone.bolus("b1", r.sentAt(), 450, 0) }
        runCurrent()
        r.kill(request)
        r.pump.quietTo.clear()

        r.restart()

        assertEquals(NOT_SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        assertEquals(NOT_SENT, r.phone.check("c1", r.sentAt(), "b1").outcome)
        assertTrue(r.pump.boluses.isEmpty())
        // Not sent is settled, so it does not hold up the next bolus.
        assertEquals(SENT, r.phone.bolus("b2", r.sentAt(), 450, 0).outcome)
    }

    @Test
    fun aRestartAfterAskingThePumpIsNoAnswerUntilACheck() = rig { r ->
        r.pump.quietTo += InitiateBolusRequest::class.java
        val request = launch { r.phone.bolus("b1", r.sentAt(), 450, 0) }
        runCurrent()
        r.kill(request)

        r.restart()

        assertEquals(NO_ANSWER, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        assertEquals(NOT_SENT, r.phone.bolus("b2", r.sentAt(), 450, 0).outcome)
        assertEquals(1, r.pump.boluses.size)
        assertEquals(Answer("c1", SENT, carbs = 0, running = true), r.phone.check("c1", r.sentAt(), "b1"))
    }

    @Test
    fun aRestartAfterAskingAPumpThatNeverGotItStaysNoAnswer() = rig { r ->
        r.pump.losesBolus = true
        r.pump.quietTo += InitiateBolusRequest::class.java
        val request = launch { r.phone.bolus("b1", r.sentAt(), 450, 0) }
        runCurrent()
        r.kill(request)
        r.pump.losesBolus = false
        r.pump.quietTo.clear()

        r.restart()

        assertEquals(NO_ANSWER, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        // The pump shows nothing of it, but a finished bolus can look the same for a moment.
        assertEquals(NO_ANSWER, r.phone.check("c1", r.sentAt(), "b1").outcome)
        assertEquals(NOT_SENT, r.phone.bolus("b2", r.sentAt(), 450, 0).outcome)
        advanceTimeBy(10_000)
        assertEquals(SENT, r.phone.bolus("b3", r.sentAt(), 450, 0).outcome)
        assertEquals(NO_ANSWER, r.phone.check("c2", r.sentAt(), "b1").outcome)
    }

    @Test
    fun aRestartAfterThePumpsReplyKeepsSent() = rig { r ->
        assertEquals(SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)

        r.restart()

        assertEquals(SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        assertEquals(1, r.pump.boluses.size)
        assertEquals(NOT_SENT, r.phone.bolus("b2", r.sentAt(), 450, 0).outcome)
    }

    @Test
    fun aRestartMidCancelIsCancelNoAnswer() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.pump.quietTo += CancelBolusRequest::class.java
        val request = launch { r.phone.cancel("x1", r.sentAt(), "b1") }
        runCurrent()
        r.kill(request)

        r.restart()

        assertEquals(CANCEL_NO_ANSWER, r.phone.cancel("x1", r.sentAt(), "b1").outcome)
        assertEquals(CANCEL_NO_ANSWER, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
    }

    @Test
    fun loggedCarbsSurviveARestart() = rig { r ->
        val sentAt = r.sentAt()
        r.phone.logCarbs("l1", sentAt, 25)

        r.restart()

        assertEquals(listOf(LoggedCarbs("l1", sentAt, 25)), r.phone.loggedCarbs())
        assertTrue(r.pump.received.isEmpty())
    }

    // --- No reply and a dropped connection ---

    @Test
    fun noReplyIsNoAnswer() = rig { r ->
        r.pump.quietTo += InitiateBolusRequest::class.java

        assertEquals(NO_ANSWER, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)

        assertEquals(1, r.pump.boluses.size)
        assertEquals(NOT_SENT, r.phone.bolus("b2", r.sentAt(), 450, 0).outcome)
        assertEquals(SENT, r.phone.check("c1", r.sentAt(), "b1").outcome)
    }

    @Test
    fun aConnectionDroppedMidBolusIsNoAnswerAtOnce() = rig { r ->
        r.pump.onBolus = { r.pump.connected = false }

        val start = currentTime
        assertEquals(NO_ANSWER, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        assertTrue(currentTime - start < 1_000)

        r.pump.connected = true
        assertEquals(Answer("c1", SENT, carbs = 0, running = true), r.phone.check("c1", r.sentAt(), "b1"))
    }

    @Test
    fun noConnectionAtAllIsNotSent() = rig { r ->
        r.pump.connected = false
        assertEquals(NOT_SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        assertTrue(r.pump.received.isEmpty())
    }

    @Test
    fun aBolusTheAppDoesNotAllowIsNotSent() = rig { r ->
        r.pump.bolusAllowed = false
        assertEquals(NOT_SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        assertTrue(r.pump.received.isEmpty())
    }

    @Test
    fun aPumpThatRefusesIsNotSent() = rig { r ->
        r.pump.grantsPermission = false
        assertEquals(NOT_SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        assertTrue(r.pump.boluses.isEmpty())
    }

    // --- Check ---

    @Test
    fun checkDuringAndAfterOnlyReads() = rig { r ->
        r.pump.answerAfterMs = 2_000
        val request = async { r.phone.bolus("b1", r.sentAt(), 450, 30) }
        advanceTimeBy(1_000)

        val before = r.pump.received.size
        assertEquals(Answer("c1", SENDING, carbs = 30), r.phone.check("c1", r.sentAt(), "b1"))
        assertEquals(before, r.pump.received.size)

        assertEquals(SENT, request.await().outcome)
        val actions = r.pump.actions.size
        r.pump.answerAfterMs = 0

        assertEquals(Answer("c2", SENT, carbs = 30, running = true), r.phone.check("c2", r.sentAt(), "b1"))
        r.pump.finish()
        assertEquals(
            Answer("c3", SENT, carbs = 30, deliveredMilliunits = 4500),
            r.phone.check("c3", r.sentAt(), "b1"),
        )
        assertEquals(actions, r.pump.actions.size)
    }

    @Test
    fun checkingABolusThePhoneNeverGotMeansItNeverWill() = rig { r ->
        assertEquals(NOT_SENT, r.phone.check("c1", r.sentAt(), "b1").outcome)

        assertEquals(NOT_SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        assertTrue(r.pump.received.isEmpty())
    }

    @Test
    fun checkingWithThePumpOutOfRangeStaysNoAnswer() = rig { r ->
        r.pump.quietTo += InitiateBolusRequest::class.java
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        assertEquals(1, r.pump.boluses.size)
        r.pump.connected = false

        assertEquals(NO_ANSWER, r.phone.check("c1", r.sentAt(), "b1").outcome)
    }

    // --- Cancel ---

    @Test
    fun cancelAfterItWasAllDeliveredReportsAllOfIt() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.pump.finish()

        assertEquals(
            Answer("x1", CANCELED, carbs = 0, deliveredMilliunits = 4500),
            r.phone.cancel("x1", r.sentAt(), "b1"),
        )
        assertEquals(CANCELED, r.phone.check("c1", r.sentAt(), "b1").outcome)
    }

    @Test
    fun cancelPartWayReportsWhatThePumpDelivered() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.pump.running!!.delivered = 1234

        assertEquals(
            Answer("x1", CANCELED, carbs = 0, deliveredMilliunits = 1234),
            r.phone.cancel("x1", r.sentAt(), "b1"),
        )
        assertEquals(null, r.pump.running)
        assertEquals(SENT, r.phone.bolus("b2", r.sentAt(), 100, 0).outcome)
    }

    @Test
    fun anUnansweredCancelIsCancelNoAnswerAndCanBeTriedAgain() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.pump.connected = false

        assertEquals(CANCEL_NO_ANSWER, r.phone.cancel("x1", r.sentAt(), "b1").outcome)
        r.pump.connected = true
        assertEquals(NOT_SENT, r.phone.bolus("b2", r.sentAt(), 450, 0).outcome)

        assertEquals(
            Answer("x2", CANCELED, carbs = 0, deliveredMilliunits = 0),
            r.phone.cancel("x2", r.sentAt(), "b1"),
        )
    }

    @Test
    fun cancelBeforeThePumpIsAskedStopsTheBolus() = rig { r ->
        r.pump.answerAfterMs = 2_000
        val request = async { r.phone.bolus("b1", r.sentAt(), 450, 0) }
        advanceTimeBy(1_000)

        assertEquals(Answer("x1", CANCELED, carbs = 0), r.phone.cancel("x1", r.sentAt(), "b1"))
        assertEquals(NOT_SENT, request.await().outcome)
        advanceUntilIdle()
        assertTrue(r.pump.boluses.isEmpty())
    }

    @Test
    fun cancellingABolusThePhoneNeverGotMeansItNeverWill() = rig { r ->
        assertEquals(Answer("x1", CANCELED, carbs = 0), r.phone.cancel("x1", r.sentAt(), "b1"))
        assertEquals(NOT_SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        assertTrue(r.pump.received.isEmpty())
    }

    // --- One bolus at a time ---

    @Test
    fun twoBolusesAtOnceSendOne() = rig { r ->
        r.pump.answerAfterMs = 1_000
        val first = async { r.phone.bolus("b1", r.sentAt(), 450, 0) }
        val second = async { r.phone.bolus("b2", r.sentAt(), 200, 0) }

        assertEquals(setOf(SENT, NOT_SENT), setOf(first.await().outcome, second.await().outcome))
        assertEquals(1, r.pump.boluses.size)
    }

    @Test
    fun aNewBolusWaitsUntilTheRunningOneFinishes() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)

        assertEquals(NOT_SENT, r.phone.bolus("b2", r.sentAt(), 200, 0).outcome)
        r.pump.finish()
        assertEquals(SENT, r.phone.bolus("b3", r.sentAt(), 200, 0).outcome)
        assertEquals(listOf(4500L, 2000L), r.pump.boluses.map { it.totalVolume })
    }

    // --- The pump's last-bolus report can lag behind a stopped bolus ---

    @Test
    fun aFinishedBolusWhoseLastReportLagsIsNeverNotSent() = rig { r ->
        r.pump.quietTo += InitiateBolusRequest::class.java
        assertEquals(NO_ANSWER, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        r.pump.lastCatchesUpAfterMs = 30_000
        r.pump.finish()

        assertEquals(NO_ANSWER, r.phone.check("c1", r.sentAt(), "b1").outcome)
        advanceTimeBy(31_000)
        assertEquals(
            Answer("c2", SENT, carbs = 0, deliveredMilliunits = 4500),
            r.phone.check("c2", r.sentAt(), "b1"),
        )
    }

    @Test
    fun cancelWaitsForALaggingLastReport() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.pump.running!!.delivered = 1234
        r.pump.lastCatchesUpAfterMs = 5_000

        assertEquals(
            Answer("x1", CANCELED, carbs = 0, deliveredMilliunits = 1234),
            r.phone.cancel("x1", r.sentAt(), "b1"),
        )
    }

    @Test
    fun cancelNeverGuessesWhatWasDelivered() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.pump.running!!.delivered = 1234
        r.pump.lastCatchesUpAfterMs = 60_000

        assertEquals(Answer("x1", CANCELED, carbs = 0), r.phone.cancel("x1", r.sentAt(), "b1"))
    }

    /** The report comes after all, on whatever reads the pump next: here, the next bolus. A later one is not taken for it. */
    @Test
    fun whatACanceledBolusDeliveredIsTakenOnceThePumpSaysIt() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.pump.running!!.delivered = 1234
        r.pump.lastCatchesUpAfterMs = 60_000
        assertEquals(Answer("x1", CANCELED, carbs = 0), r.phone.cancel("x1", r.sentAt(), "b1"))
        advanceTimeBy(61_000)

        r.phone.bolus("b2", r.sentAt(), 100, 0)

        assertEquals(Answer("b1", CANCELED, carbs = 0, deliveredMilliunits = 1234), r.phone.answered("b1"))
        r.pump.lastCatchesUpAfterMs = 0
        r.pump.finish()
        assertEquals(1000L, r.phone.check("c2", r.sentAt(), "b2").deliveredMilliunits)
        assertEquals(1234L, r.phone.answered("b1")!!.deliveredMilliunits)
    }

    @Test
    fun cancelWaitsForALaggingLastReportTenSecondsReadsIncluded() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 45, 0)
        r.pump.lastCatchesUpAfterMs = 120_000
        r.pump.answerAfterMs = 2_000

        val start = currentTime
        assertEquals(Answer("x1", CANCELED, carbs = 0), r.phone.cancel("x1", r.sentAt(), "b1"))
        // The cancel's reply and first read take 6 s; then at most 10 s more, and the read under way.
        assertTrue("took ${currentTime - start} ms", currentTime - start <= 6_000 + 10_000 + 5_000)
    }

    @Test
    fun aCheckAfterAnUnansweredCancelNeverSaysNotSent() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.pump.connected = false
        assertEquals(CANCEL_NO_ANSWER, r.phone.cancel("x1", r.sentAt(), "b1").outcome)
        r.pump.connected = true
        r.pump.lastCatchesUpAfterMs = 30_000
        r.pump.finish()

        assertEquals(CANCEL_NO_ANSWER, r.phone.check("c1", r.sentAt(), "b1").outcome)
        advanceTimeBy(31_000)
        assertEquals(
            Answer("c2", CANCELED, carbs = 0, deliveredMilliunits = 4500),
            r.phone.check("c2", r.sentAt(), "b1"),
        )
    }

    // --- An unanswered bolus does not block for ever ---

    @Test
    fun anUnansweredBolusStopsBlockingOnceThePumpIsIdleTwiceTenSecondsApart() = rig { r ->
        r.pump.losesBolus = true
        r.pump.quietTo += InitiateBolusRequest::class.java
        assertEquals(NO_ANSWER, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        r.pump.losesBolus = false
        r.pump.quietTo.clear()

        r.pump.outsideBolus(2000)
        assertEquals(NOT_SENT, r.phone.bolus("b2", r.sentAt(), 450, 0).outcome)
        r.pump.finish()
        assertEquals(NOT_SENT, r.phone.bolus("b3", r.sentAt(), 450, 0).outcome)
        advanceTimeBy(10_000)

        assertEquals(SENT, r.phone.bolus("b4", r.sentAt(), 450, 0).outcome)
        assertEquals(NO_ANSWER, r.phone.check("c1", r.sentAt(), "b1").outcome)
    }

    // --- One bolus in flight across Harmonic and ControlX2 ---

    @Test
    fun harmonicRefusesWhileControlX2OwnsABolus() = rig { r ->
        assertTrue(r.owner.controlX2Acts(90_000))

        assertEquals(NOT_SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        assertTrue(r.pump.received.isEmpty())
        advanceTimeBy(90_001)
        assertEquals(SENT, r.phone.bolus("b2", r.sentAt(), 450, 0).outcome)
    }

    @Test
    fun controlX2IsRefusedWhileHarmonicOwnsABolus() = rig { r ->
        r.pump.answerAfterMs = 1_000
        val request = async { r.phone.bolus("b1", r.sentAt(), 450, 0) }
        runCurrent()

        assertEquals(BolusOwner.Who.HARMONIC, r.owner.who())
        assertFalse(r.owner.controlX2Acts(90_000))
        assertEquals(SENT, request.await().outcome)
        assertFalse(r.owner.controlX2Acts(90_000))

        r.pump.answerAfterMs = 0
        r.pump.finish()
        r.phone.check("c1", r.sentAt(), "b1")
        assertEquals(BolusOwner.Who.NONE, r.owner.who())
        assertTrue(r.owner.controlX2Acts(90_000))
    }

    @Test
    fun harmonicRefusesWhileThePumpRunsABolusFromElsewhere() = rig { r ->
        r.pump.outsideBolus(1000)

        assertEquals(NOT_SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        assertTrue(r.pump.boluses.isEmpty())
    }

    // --- The bolus in progress, as Now and the watch show it ---

    @Test
    fun aRunningBolusIsCurrentUntilThePumpFinishesIt() = rig { r ->
        assertNull(r.phone.current())
        r.phone.bolus("b1", r.sentAt(), hundredths = 670, carbs = 45)

        assertEquals(CurrentBolus("b1", hundredths = 670, carbs = 45, outcome = SENT, running = true), r.phone.current())

        r.pump.finish()
        advanceTimeBy(10_001)
        assertNull(r.phone.current())
    }

    @Test
    fun aBolusNotSentIsNotCurrent() = rig { r ->
        r.pump.connected = false
        r.phone.bolus("b1", r.sentAt(), hundredths = 450, carbs = 0)

        assertNull(r.phone.current())
    }

    @Test
    fun anUnansweredBolusIsCurrentUntilThePumpReadsIdle() = rig { r ->
        r.pump.losesBolus = true
        r.pump.quietTo += InitiateBolusRequest::class.java
        r.phone.bolus("b1", r.sentAt(), hundredths = 450, carbs = 0)
        r.pump.losesBolus = false
        r.pump.quietTo.clear()

        assertEquals(CurrentBolus("b1", hundredths = 450, carbs = 0, outcome = NO_ANSWER, running = false), r.phone.current())

        advanceTimeBy(21_000)
        assertNull(r.phone.current())
    }

    @Test
    fun aCanceledBolusIsNotCurrent() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), hundredths = 670, carbs = 0)

        assertEquals(CANCELED, r.phone.cancel("x1", r.sentAt(), "b1").outcome)

        assertNull(r.phone.current())
    }

    // --- Storage ---

    @Test
    fun aBadBolusIdIsAnsweredAndNotStored() = rig { r ->
        assertEquals(NOT_SENT, r.phone.check("c1", r.sentAt(), "bad\tid").outcome)
        assertEquals(CANCEL_NO_ANSWER, r.phone.cancel("x1", r.sentAt(), "bad\nid").outcome)

        r.restart()

        assertEquals(SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
    }

    @Test
    fun aFailedWriteStopsHarmonicBoluses() = rig { r ->
        assertEquals(SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        r.pump.finish()
        val file = File(r.dir, "requests.log")
        file.setWritable(false)

        assertEquals(NOT_SENT, r.phone.bolus("b2", r.sentAt(), 450, 0).outcome)
        file.setWritable(true)
        assertEquals(NOT_SENT, r.phone.bolus("b3", r.sentAt(), 450, 0).outcome)
        assertEquals(NOT_LOGGED, r.phone.logCarbs("l1", r.sentAt(), 25).outcome)
        assertFalse(r.phone.available)
        assertEquals(1, r.pump.boluses.size)
    }

    @Test
    fun aLogWrittenInTenthsReadsBackInHundredths() = runTest {
        val dir = tmp.newFolder()
        // A line as the log wrote it before it held hundredths: 6.7 U with 45 g, asked of pump 1001, unanswered.
        File(dir, "requests.log").writeText("2\tb1\tBOLUS\t1800000000\tNO_ANSWER\t67\t45\t\t12\ttrue\t\tfalse\t1001\tfalse\n")

        val r = Rig(this, dir)

        assertEquals(CurrentBolus("b1", hundredths = 670, carbs = 45, outcome = NO_ANSWER, running = false), r.phone.current())
    }

    @Test
    fun oneProcessHasOneInstancePerFolder() = runTest {
        val dir = tmp.newFolder()
        assertSame(BolusRequests.open(dir, FakePump(this)), BolusRequests.open(dir, FakePump(this)))
    }

    @Test
    fun theFolderIsSyncedWhenTheLogIsCreated() = runTest {
        val dir = File(tmp.newFolder(), "harmonic-bolus")
        val synced = mutableListOf<File>()
        BolusRequests(dir, FakePump(this), owner = BolusOwner { 0 }, syncDir = { synced += it })

        assertEquals(listOf(dir.parentFile, dir), synced)
        assertTrue(File(dir, "requests.log").exists())
        BolusRequests(dir, FakePump(this), owner = BolusOwner { 0 }, syncDir = { synced += it })
        assertEquals(2, synced.size)
    }

    // --- Harmonic gives the bolus in flight back when its bolus ends ---

    @Test
    fun aBolusNobodyChecksStillHandsTheBolusBackWhenItEnds() = rig { r ->
        assertEquals(SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        assertFalse(r.owner.controlX2Acts(90_000))
        r.pump.finish()

        advanceTimeBy(10_001)

        assertEquals(BolusOwner.Who.NONE, r.owner.who())
        assertTrue(r.owner.controlX2Acts(90_000))
    }

    @Test
    fun controlX2sOwnStatusReadCountsAsEvidence() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.pump.finish()

        r.pump.replyToControlX2(r.pump.currentStatus())

        assertEquals(BolusOwner.Who.NONE, r.owner.who())
    }

    @Test
    fun afterARestartARunningBolusOwnsOnlyOnceThePumpShowsIt() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.restart()

        assertEquals(BolusOwner.Who.NONE, r.owner.who())
        advanceTimeBy(10_001)
        assertEquals(BolusOwner.Who.HARMONIC, r.owner.who())
        r.pump.finish()
        advanceTimeBy(10_000)
        assertEquals(BolusOwner.Who.NONE, r.owner.who())
    }

    // --- Harmonic's replies are marked as they arrive ---

    @Test
    fun repliesToHarmonicAreMarkedAndOthersAreNot() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        assertTrue(r.pump.replies.isNotEmpty())
        assertTrue(r.pump.replies.all { it.second })

        r.pump.replyToControlX2(r.pump.currentStatus())

        assertFalse(r.pump.replies.last().second)
    }

    // --- Any failure settles the request and releases the pump ---

    @Test
    fun aFailureSendingTheBolusIsNoAnswerAndReleases() = rig { r ->
        r.pump.throwsOn += InitiateBolusRequest::class.java

        assertEquals(NO_ANSWER, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)

        advanceTimeBy(20_001)
        assertEquals(BolusOwner.Who.NONE, r.owner.who())
        assertEquals(NO_ANSWER, r.phone.check("c1", r.sentAt(), "b1").outcome)
    }

    @Test
    fun aFailureBeforeTheBolusMessageIsNotSent() = rig { r ->
        r.pump.throwsOn += BolusPermissionRequest::class.java

        assertEquals(NOT_SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        assertEquals(BolusOwner.Who.NONE, r.owner.who())
    }

    // --- The idle count runs on a clock that never moves back ---

    @Test
    fun theIdleCountIgnoresTheWallClockMovingBack() = rig { r ->
        r.pump.losesBolus = true
        r.pump.quietTo += InitiateBolusRequest::class.java
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.pump.losesBolus = false
        r.pump.quietTo.clear()
        r.phone.check("c1", r.sentAt(), "b1")

        r.wallShift = -3600
        advanceTimeBy(10_000)

        assertEquals(SENT, r.phone.bolus("b2", r.sentAt(), 450, 0).outcome)
    }

    @Test
    fun theIdleCountStartsOverAfterARestart() = rig { r ->
        r.pump.losesBolus = true
        r.pump.quietTo += InitiateBolusRequest::class.java
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.pump.losesBolus = false
        r.pump.quietTo.clear()
        r.phone.check("c1", r.sentAt(), "b1")
        advanceTimeBy(9_000)

        r.restart()
        advanceTimeBy(1_000)

        assertEquals(NOT_SENT, r.phone.bolus("b2", r.sentAt(), 450, 0).outcome)
    }

    // --- A ControlX2 confirmation still pending ---

    @Test
    fun harmonicRefusesWhileAControlX2ConfirmationIsPending() = rig { r ->
        r.pump.controlX2Pending = true

        assertEquals(NOT_SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        assertTrue(r.pump.received.isEmpty())
    }

    // --- Third review ---

    @Test
    fun anInterruptedCancelIsCancelNoAnswerWhenSentAgain() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.pump.throwsOn += CancelBolusRequest::class.java

        assertEquals(CANCEL_NO_ANSWER, r.phone.cancel("x1", r.sentAt(), "b1").outcome)
        r.pump.throwsOn.clear()

        assertEquals(CANCEL_NO_ANSWER, r.phone.cancel("x1", r.sentAt(), "b1").outcome)
    }

    @Test
    fun aStatusFromAnotherPumpNeverSettlesABolus() = rig { r ->
        r.pump.quietTo += InitiateBolusRequest::class.java
        assertEquals(NO_ANSWER, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        val x = r.pump.running!!.id
        r.pump.running = null

        r.pump.pumpSid = 2002
        r.pump.last = FakePump.Bolus(x, 4500, 777)

        assertEquals(NO_ANSWER, r.phone.check("c1", r.sentAt(), "b1").outcome)
    }

    @Test
    fun aCancelNeverWaitsBehindTheWatcher() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.pump.quietTo += CurrentBolusStatusRequest::class.java
        // The watcher's read is now waiting on a pump that does not answer it.
        advanceTimeBy(10_001)
        r.pump.quietTo.clear()

        val before = currentTime
        assertEquals(CANCELED, r.phone.cancel("x1", r.sentAt(), "b1").outcome)
        assertTrue(currentTime - before < 1_000)
    }

    @Test
    fun aCancelStillReachesThePumpWhenTheLogCannotBeWritten() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        val file = File(r.dir, "requests.log")
        file.setWritable(false)

        assertEquals(CANCEL_NO_ANSWER, r.phone.cancel("x1", r.sentAt(), "b1").outcome)

        file.setWritable(true)
        assertNull(r.pump.running)
    }

    // --- Final check ---

    @Test
    fun aBolusOnAPumpNoLongerConnectedBlocksNothing() = rig { r ->
        assertEquals(SENT, r.phone.bolus("b1", r.sentAt(), 450, 0).outcome)
        r.pump.connected = false
        r.pump.running = null
        r.pump.pumpSid = 2002
        r.pump.connected = true

        advanceTimeBy(10_001)
        assertTrue(r.owner.controlX2Acts(1_000))
        advanceTimeBy(1_001)

        assertEquals(SENT, r.phone.bolus("b2", r.sentAt(), 450, 0).outcome)
        assertEquals(SENT, r.phone.check("c1", r.sentAt(), "b1").outcome)
    }

    @Test
    fun afterARestartABolusOnAnotherPumpDoesNotStopTheNext() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.pump.running = null
        r.pump.pumpSid = 2002
        r.restart()

        assertEquals(SENT, r.phone.bolus("b2", r.sentAt(), 450, 0).outcome)
    }

    @Test
    fun aCancelNeverWaitsBehindACheck() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.pump.quietTo += CurrentBolusStatusRequest::class.java
        val check = async { r.phone.check("c1", r.sentAt(), "b1") }
        runCurrent()
        r.pump.quietTo.clear()

        val before = currentTime
        assertEquals(CANCELED, r.phone.cancel("x1", r.sentAt(), "b1").outcome)
        assertTrue(currentTime - before < 1_000)
        check.await()
    }

    // --- Extended boluses (#324) ---

    /** Half of 4.50 U now, half over two hours. */
    private val half = Later(225, 120)
    private suspend fun Rig.extended(id: String = "b1", hundredths: Int = 450, carbs: Int = 0, later: Later = half) = phone.bolus(id, sentAt(), hundredths, carbs, later)
    private fun InitiateBolusRequest.numbers() = listOf(totalVolume, bolusTypeBitmask.toLong(), foodVolume, bolusCarbs.toLong(), extendedVolume, extendedSeconds)
    private fun Rig.logged() = File(dir, "requests.log").readLines()
    private val Rig.stops get() = pump.received.count { it is CancelBolusRequest }

    @Test
    fun anExtendedBolusTellsThePumpBothPartsAndTheTime() = rig { r ->
        assertEquals(Answer("b1", SENT, carbs = 0, running = true), r.extended())
        assertEquals(listOf(2_250L, 12L, 0L, 0L, 2_250L, 7_200L), r.pump.boluses.single().numbers())
        assertEquals("the whole is what he sent", 450, r.phone.current()!!.hundredths)
    }

    /** No capture shows one with carbs: the type and the food are as an ordinary bolus has them. */
    @Test
    fun anExtendedBolusWithCarbsHasTheFoodOfTheWhole() = rig { r ->
        assertEquals(SENT, r.extended(carbs = 45).outcome)
        assertEquals(listOf(2_250L, 13L, 4_500L, 45L, 2_250L, 7_200L), r.pump.boluses.single().numbers())
        assertEquals(45, r.pump.received.filterIsInstance<RemoteCarbEntryRequest>().single().carbs)
    }

    /** The bytes of two messages Tandem's own app sent, by PumpX2's captures. */
    @Test
    fun theTwoCapturedMessagesEncodeAsCaptured() = rig { r ->
        assertEquals(
            "fa000000" + "f501" + "0000" + "0c" + "00000000" + "00000000" + "0000" + "aa00" + "fa0a0000" + "fa000000" + "201c0000" + "00000000",
            InitiateBolusRequest(250, 501, 12, 0, 0, 0, 170, 2_810, 250, 7_200, 0).cargo.hex(),
        )
        // 2 U over 8 hours with nothing now, as Harmonic sends it; only the number is the pump's own.
        r.extended(hundredths = 200, later = Later(200, 480))
        assertEquals("00000000" + "c800" + "0000" + "0c" + "00".repeat(16) + "d0070000" + "80700000" + "00000000", r.pump.boluses.single().cargo.hex())
    }

    @Test
    fun withNoLaterPartTheLogsLineIsAsItWas() = rig { r ->
        r.phone.bolus("b1", r.sentAt(), 450, 0)
        r.pump.finish()
        r.phone.bolus("b2", r.sentAt(), 450, 30)
        val t = r.phoneNow()
        assertEquals("3\tb1\tBOLUS\t$t\tSENDING\t450\t0\t\t\tfalse\t\tfalse\t\tfalse", r.logged().first())
        assertTrue(r.logged().contains("3\tb2\tBOLUS\t$t\tSENDING\t450\t30\t\t201\ttrue\t\tfalse\t1001\tfalse"))
    }

    @Test
    fun aSplitThePumpDoesNotTakeIsNotSent() = rig { r ->
        val refused = listOf(39 to Later(20, 120), 450 to Later(449, 120), 450 to Later(446, 120), 450 to Later(0, 120), 450 to Later(451, 120), 450 to Later(225, 29), 450 to Later(225, 481), 2_501 to Later(225, 120))
        for ((i, bolus) in refused.withIndex()) assertEquals("$bolus", NOT_SENT, r.extended("n$i", bolus.first, later = bolus.second).outcome)
        assertTrue("the pump is asked nothing", r.pump.received.isEmpty())

        for ((i, bolus) in listOf(40 to Later(20, 30), 450 to Later(445, 480), 450 to Later(450, 120)).withIndex()) {
            assertEquals("$bolus", SENT, r.extended("s$i", bolus.first, later = bolus.second).outcome)
            if (r.pump.running != null) r.pump.finish()
            r.pump.finishLater()
        }
    }

    @Test
    fun nothingExtendedLeavesWithTheSwitchOffOrNoPump() = rig { r ->
        r.pump.bolusAllowed = false
        assertEquals(NOT_SENT, r.extended("b1").outcome)
        r.pump.bolusAllowed = true
        r.pump.connected = false
        assertEquals(NOT_SENT, r.extended("b2").outcome)
        assertTrue(r.pump.received.isEmpty())
    }

    @Test
    fun oneIdSendsOneExtendedBolusThroughRepeatsAndARestart() = rig { r ->
        r.pump.quietTo += InitiateBolusRequest::class.java
        val request = launch { r.extended() }
        runCurrent()
        r.kill(request)
        r.restart()

        assertEquals(NO_ANSWER, r.extended().outcome)
        r.phone.check("c1", r.sentAt(), "b1")
        assertEquals("the pump shows it", SENT, r.extended().outcome)
        r.restart()
        assertEquals(SENT, r.extended(hundredths = 900).outcome)
        assertEquals(1, r.pump.boluses.size)
        assertEquals("both parts outlive a restart", listOf(SentExtended("b1", 1_800_000_000L, 200, unanswered = false)), r.phone.extended())
    }

    @Test
    fun aRestartBeforeThePumpIsAskedSendsNothingExtended() = rig { r ->
        r.pump.quietTo += BolusPermissionRequest::class.java
        val request = launch { r.extended() }
        runCurrent()
        r.kill(request)
        r.restart()
        r.pump.quietTo.clear()

        assertEquals(NOT_SENT, r.extended().outcome)
        assertEquals(0, r.pump.boluses.size)
        assertEquals(emptyList<SentExtended>(), r.phone.extended())
    }

    /** Whatever the pump says of a running bolus while the later part goes on. */
    @Test
    fun anExtendedBolusIsInProgressOnlyForItsPartNow() = rig { r ->
        for (busy in listOf(false, true)) {
            val id = "b$busy"
            r.pump.busyInLaterPart = busy
            assertEquals(SENT, r.extended(id).outcome)
            r.phone.check("c1$busy", r.sentAt(), id)
            assertTrue("the part now runs", r.phone.current()!!.running)
            r.pump.finish()

            val after = r.phone.check("c2$busy", r.sentAt(), id)
            assertEquals("only the part now is in", listOf(SENT, 2_250L, false), listOf(after.outcome, after.deliveredMilliunits, after.running))
            advanceTimeBy(60_000)
            r.phone.check("c3$busy", r.sentAt(), id)
            assertNull("busy $busy", r.phone.current())

            r.pump.finishLater()
            assertEquals("all of it", 4_500L, r.phone.check("c4$busy", r.sentAt(), id).deliveredMilliunits)
        }
    }

    @Test
    fun oneWithNothingNowIsNeverInProgress() = rig { r ->
        r.pump.busyInLaterPart = true
        val answer = r.extended(later = Later(450, 120))
        assertEquals(SENT to false, answer.outcome to answer.running)
        r.phone.check("c1", r.sentAt(), "b1")
        assertNull(r.phone.current())
        assertEquals(1, r.phone.extended().size)
    }

    /** The phone was away while the part now ended and he gave another on the pump. */
    @Test
    fun anExtendedBolusIsOverWhenAnotherIsThePumpsLast() = rig { r ->
        r.extended()
        r.pump.finish()
        r.pump.outsideBolus(1_000)
        r.pump.finish()
        r.phone.check("c1", r.sentAt(), "b1")
        assertNull(r.phone.current())
        assertEquals(SENT, r.phone.lastBolus()!!.outcome)
    }

    @Test
    fun anUnansweredExtendedBolusHoldsThePumpForTwoIdleReads() = rig { r ->
        for (later in listOf(half, Later(450, 120))) {
            r.pump.losesBolus = true
            val id = "b${later.hundredths}"
            assertEquals(NO_ANSWER, r.extended(id, later = later).outcome)
            assertEquals(NO_ANSWER, r.phone.current()!!.outcome)
            assertFalse(r.phone.extended().single { it.id == id }.unanswered)
            advanceTimeBy(30_000)
            assertNull(r.phone.current())
            assertTrue(r.phone.extended().single { it.id == id }.unanswered)
        }
        r.pump.losesBolus = false
        assertEquals("another can go", SENT, r.phone.bolus("n1", r.sentAt(), 100, 0).outcome)
    }

    @Test
    fun cancelInThePartNowStopsAllOfIt() = rig { r ->
        r.extended()
        r.pump.running!!.delivered = 1_000

        val answer = r.phone.cancel("x1", r.sentAt(), "b1")

        assertEquals(CANCELED to 1_000L, answer.outcome to answer.deliveredMilliunits)
        assertNull(r.pump.laterPart)
        assertEquals("nothing of it is to come", emptyList<SentExtended>(), r.phone.extended())
    }

    @Test
    fun stopInTheLaterPartReportsBothParts() = rig { r ->
        r.extended()
        r.pump.finish()
        r.pump.laterPart!!.delivered = 1_050
        r.phone.check("c1", r.sentAt(), "b1")

        val answer = r.phone.stopExtended("x1", r.sentAt(), 200, 2_250)

        assertEquals(CANCELED to 3_300L, answer.outcome to answer.deliveredMilliunits)
        assertEquals("the same again asks nothing", answer, r.phone.stopExtended("x1", r.sentAt(), 200, 2_250))
        assertEquals("nor does a second one", CANCELED, r.phone.stopExtended("x2", r.sentAt(), 200, 2_250).outcome)
        assertEquals(1, r.stops)
        assertEquals(1, r.pump.boluses.size)
        r.restart()
        assertEquals("known by the pump's number, and no other", true to false, r.phone.stopped(200) to r.phone.stopped(201))
    }

    /** The part now was reported complete before the stop: that says nothing of the later part. */
    @Test
    fun aCompletePartNowIsNoProofThatTheLaterPartStopped() = rig { r ->
        r.extended()
        r.pump.finish()
        r.pump.quietTo += CancelBolusRequest::class.java
        r.pump.lastCatchesUpAfterMs = 60_000

        val answer = r.phone.stopExtended("x1", r.sentAt(), 200, 2_250)
        assertEquals(CANCEL_NO_ANSWER to null, answer.outcome to answer.deliveredMilliunits)

        advanceTimeBy(60_000)
        r.phone.check("c1", r.sentAt(), "b1")
        assertEquals("once the pump says so", CANCELED, r.phone.lastBolus()!!.outcome)
        assertEquals(2_250L, r.phone.lastBolus()!!.deliveredMilliunits)
    }

    /** No capture has a last bolus with the bits of both parts (12, or 13 with carbs). If a pump sends one, it is no word of a stop, and the part now counts once. */
    @Test
    fun aPartNowReportedWithTheBitsOfBothPartsIsNoProofEither() {
        for (type in listOf(12, 13)) rig { r ->
            r.pump.atOnceType = type
            r.extended()
            r.pump.finish()
            r.phone.check("c1", r.sentAt(), "b1")
            assertEquals("type $type", 2_250L, r.phone.lastBolus()!!.deliveredMilliunits)
            r.pump.quietTo += CancelBolusRequest::class.java
            r.pump.lastCatchesUpAfterMs = 60_000

            val answer = r.phone.stopExtended("x1", r.sentAt(), 200, 2_250)
            assertEquals("type $type", CANCEL_NO_ANSWER to null, answer.outcome to answer.deliveredMilliunits)
        }
    }

    @Test
    fun aStopThePumpConfirmsHasItsUnitsOnceThePumpGivesThem() = rig { r ->
        r.extended()
        r.pump.finish()
        r.pump.laterPart!!.delivered = 500
        r.pump.lastCatchesUpAfterMs = 30_000

        val answer = r.phone.stopExtended("x1", r.sentAt(), 200, 2_250)
        assertEquals(CANCELED to null, answer.outcome to answer.deliveredMilliunits)

        r.pump.replyToControlX2(LastBolusStatusV2Response(0, 200, 0, 500, 0, 0, 4, 0, 2_250))
        assertEquals(2_750L, r.phone.lastBolus()!!.deliveredMilliunits)
    }

    /** ControlX2 asks for the two statuses apart: each counts for what it shows. */
    @Test
    fun aStatusThatDoesNotNameTheLastBolusSaysThatThePartNowIsOver() = rig { r ->
        r.extended()
        assertTrue(r.phone.current()!!.running)
        r.pump.finish()
        r.pump.replyToControlX2(r.pump.currentStatus())
        assertNull(r.phone.current())
    }

    @Test
    fun aBusyStatusInTheLaterPartDoesNotBringThePartNowBack() = rig { r ->
        r.extended()
        r.pump.finish()
        r.phone.check("c1", r.sentAt(), "b1")
        r.pump.busyInLaterPart = true
        r.pump.replyToControlX2(r.pump.currentStatus())
        assertNull(r.phone.current())
        assertEquals(2_250L, r.phone.lastBolus()!!.deliveredMilliunits)
    }

    @Test
    fun oneStartedOnThePumpIsStoppedByItsNumber() = rig { r ->
        val x = r.pump.outsideExtended(1_000, 2_000)
        r.pump.laterPart!!.delivered = 300

        val answer = r.phone.stopExtended("x1", r.sentAt(), x, 1_000)

        assertEquals(CANCELED to 1_300L, answer.outcome to answer.deliveredMilliunits)
        r.restart()
        assertEquals(answer, r.phone.stopExtended("x1", r.sentAt(), x, 1_000))
        assertEquals(1, r.stops)
        assertTrue(r.phone.stopped(x))
        assertEquals(0, r.pump.boluses.size)
        assertNull(r.phone.current())
    }

    @Test
    fun aLateOrUnansweredStopIsNoAnswer() = rig { r ->
        val x = r.pump.outsideExtended(1_000, 2_000)
        assertEquals(CANCEL_NO_ANSWER, r.phone.stopExtended("x1", r.sentAt(ago = 61), x, 1_000).outcome)
        assertEquals(0, r.stops)

        r.pump.quietTo += CancelBolusRequest::class.java
        val request = launch { r.phone.stopExtended("x2", r.sentAt(), x, 1_000) }
        runCurrent()
        r.kill(request)
        r.restart()
        assertEquals(CANCEL_NO_ANSWER, r.phone.stopExtended("x2", r.sentAt(), x, 1_000).outcome)
        assertEquals("one message for one id", 1, r.stops)
        assertFalse("with no word from the pump it may still run", r.phone.stopped(x))
    }

    @Test
    fun anotherBolusGoesWhileTheLaterPartRunsUnlessThePumpSaysItIsBusy() = rig { r ->
        r.extended()
        r.pump.finish()
        r.pump.busyInLaterPart = true
        assertEquals(NOT_SENT, r.phone.bolus("b2", r.sentAt(), 100, 0).outcome)
        r.pump.busyInLaterPart = false
        assertEquals(SENT, r.phone.bolus("b3", r.sentAt(), 100, 0).outcome)
        assertEquals("the first is still to be told of", listOf("b1"), r.phone.extended().map { it.id })
    }

    @Test
    fun oneRefusedOrCanceledDoesNotEndTheFirst() = rig { r ->
        r.extended()
        r.pump.finish()
        r.pump.grantsPermission = false
        assertEquals(NOT_SENT, r.extended("b2").outcome)
        r.pump.grantsPermission = true
        assertEquals(SENT, r.extended("b3").outcome)
        r.phone.cancel("x3", r.sentAt(), "b3")
        assertEquals(listOf("b1"), r.phone.extended().map { it.id })

        advanceTimeBy(120 * 60_000L)
        assertEquals("until its time is over", emptyList<SentExtended>(), r.phone.extended())
    }
}
