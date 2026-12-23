package com.harmonichq.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.PreBolusRecord
import com.harmonichq.glucose.Bound
import com.harmonichq.ui.now.LOW_UNDER
import com.harmonichq.ui.tuning.CarbRatioLink
import com.harmonichq.ui.tuning.CarbRatioNow
import com.harmonichq.ui.tuning.CarbRatioReport
import com.harmonichq.ui.tuning.CarbRatioState
import com.harmonichq.ui.tuning.RoundStep
import com.harmonichq.ui.tuning.Spoiled
import com.harmonichq.ui.tuning.StartCheck
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoAbstractResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.time.Duration
import java.time.Instant
import kotlin.math.roundToInt

/**
 * The carb ratio round (#224, docs/design/tuning-rounds.md, docs/adr/adr-224-carb-ratio-round.md): its five steps, their notification, what
 * happens when it goes, and its report. [TuningRounds] keeps the round and says what ended it; [CarbRatio] has the numbers.
 *
 * As in [CarbRiseTest], each [look] works out where the round is from what lasts, and [file] has what the readings and the record do not say. The
 * record of a round starts with its own bolus, the first he gives while step 3 asks for one: until then the round, and what ended it, is kept here alone.
 *
 * It sends the pump nothing but the question whether Control-IQ is on, and names no dose: the bolus is whatever he gives. Until the round has ended and the pump says Control-IQ is on, [pausesBoluses].
 */
class CarbRatioRound internal constructor(
    private val context: Context,
    private val rounds: TuningRounds,
    private val controlIq: ControlIqWatch,
    private val outside: Sources,
    private val clock: () -> Instant,
) : CarbRatioLink {
    /** What else the steps go by, beside what every round does. */
    internal class Sources(
        val round: RoundSources,
        /** Whether he sent a pre-bolus from one time to another. Throws when that cannot be read. */
        val preBolus: (Instant, Instant) -> Boolean,
    )

    /** What ended a round that had no bolus yet, at which [step]. */
    private data class Ended(val reason: String, val at: Instant, val step: RoundStep)

    /**
     * What the readings and the record do not say. [going] is there once it went at step 1, and [offAt] is when the pump said Control-IQ was off. [askedFrom] is when step 3 last
     * asked for a bolus, and [askedUntil] when it stopped. [given] once the round's own is delivered. [ended] is for a round that ended before its own bolus; from that on it is in the record, as [roundId]. [ate] once
     * he said so, or glucose rose. [found] is what a settled round came to. [backOn] once it has ended and the pump said on.
     */
    private data class Test(
        val startedAt: Instant,
        val grams: Int,
        val offAt: Instant? = null,
        val waitingSince: Instant? = null,
        val askedFrom: Instant? = null,
        val askedUntil: Instant? = null,
        val roundId: String? = null,
        val given: Boolean = false,
        val ate: Boolean = false,
        val going: Going? = null,
        val ended: Ended? = null,
        val found: Found? = null,
        /** The asks that have alerted, and the last time that step 3's, and the last step's, did. */
        val alerted: Set<Ask> = emptySet(),
        val bolusAlertedAt: Instant? = null,
        val onAlertedAt: Instant? = null,
        /** There are to be no more alerts to turn Control-IQ on. */
        val dismissed: Boolean = false,
        val reportShown: Boolean = false,
        /** Its report is answered, for one the record does not have. */
        val answered: Boolean = false,
        val backOn: Boolean = false,
    ) {
        val asking get() = askedFrom != null && askedUntil == null
    }

    private enum class Ask { CONTROL_IQ_OFF, NOT_TODAY, EAT }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Mutex()
    private val file = file(context)
    private val notices = RoundNotices(context, Actions::class.java)
    private var loaded = false
    private var test: Test? = null
        get() { if (!loaded) { field = read(); loaded = true }; return field }

    /** What the notification last said, so that it is posted only for something new. */
    private var posted: List<Any?>? = null

    override var state by mutableStateOf(CarbRatioState())
        private set

    /** No bolus is suggested: from Start until the round has ended and the pump says Control-IQ is on. */
    val pausesBoluses: Boolean get() = synchronized(file) { test?.let { !it.backOn && it.going?.onlyWatched != true } == true }

    /** Looks at the round whenever something may have moved it on, for as long as CommService runs. */
    suspend fun follow() = withContext(Dispatchers.Main.immediate) {
        val ticks = flow { while (true) { emit(Unit); delay(LOOK_EVERY_MS) } }
        merge(ticks, outside.round.app.feed.changes.map { }, rounds.record.map { }, HarmonicData.writes.map { }, said.receiveAsFlow()).conflate().collect { attempt { look() } }
    }

    /** What [follow] does, with no service: [lookOnScreen]. */
    internal suspend fun followOnScreen() = lookOnScreen(HarmonicData.onScreen, held = { test != null }) {
        var read = false
        attempt { read = looked() } && read
    }

    private val said = Channel<Unit>(Channel.CONFLATED)

    /** Every pump message, on the pump thread, after [ControlIqWatch] and [TuningRounds] have had it. */
    fun onPumpMessage(message: Message) {
        if (message is ControlIQInfoAbstractResponse || message is CurrentBolusStatusResponse) said.trySend(Unit)
    }

    /** Works out where the round is now, and shows it. */
    suspend fun look() { looked() }

    /** [look], and whether it could read all it goes by. */
    private suspend fun looked(): Boolean = lock.withLock { step().also { show() } }

    // What he does

    override suspend fun check() = lock.withLock { state = state.copy(check = startCheck(), otherRuns = anotherRound()) }

    override suspend fun start(grams: Int): Boolean = lock.withLock {
        step()
        val check = startCheck()
        state = state.copy(check = check, otherRuns = anotherRound())
        if (test?.let { it.going?.onlyWatched != true } == true || anotherRound() || check.inTheWay != null || check.onBoard == null) return@withLock false
        keep(null)
        keep(Test(Instant.ofEpochMilli(clock().toEpochMilli()), grams))
        outside.round.app.endSuggestion()
        step(); show()
        true
    }

    override fun end() = act {
        val t = test ?: return@act
        when {
            t.going != null || t.ended != null -> {}
            t.roundId != null -> rounds.end()
            t.offAt == null -> goes(t)
            else -> ends(t, "Ended", clock())
        }
    }

    override fun done() = act { ate() }

    /** Done, on the card or the notification: only while the card has it. */
    internal suspend fun sayAte() = lock.withLock { ate() }

    private suspend fun ate() {
        step(); show()
        if (state.round?.canSayAte == true) keep(test!!.copy(ate = true))
        step(); show()
    }

    override fun reportShown() = act { test?.let { keep(it.copy(reportShown = true)) } }

    override fun save(otherCarbs: Boolean?) = act {
        val t = test ?: return@act
        if (t.ended != null) return@act keep(t.copy(answered = true))
        val found = t.found ?: return@act
        val round = round()?.takeIf { it.verdict == null } ?: return@act
        if (found.spoiled == null && otherCarbs == null) return@act
        val verdict = found.spoiled ?: if (otherCarbs == true) Verdict.Spoiled(SpoiledBy.OTHER_CARBS) else Verdict.Counted
        rounds.judge(round.id, verdict, if (verdict == Verdict.Counted) listOf(found.reading!!) else emptyList())
    }

    internal suspend fun dismiss() = lock.withLock {
        step() // First: the tap can have started the app.
        test?.takeIf(::isOver)?.let { keep(it.copy(dismissed = true)) }
        show()
    }

    /** The notification was swiped away: it is posted again, silently. */
    internal suspend fun swiped() = lock.withLock { posted = null; step(); show() }

    private fun act(what: suspend () -> Unit) {
        scope.launch { attempt { lock.withLock { what(); step(); show() } } }
    }

    /** Whether it could. */
    private suspend fun attempt(what: suspend () -> Unit): Boolean = try {
        what()
        true
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        Timber.e(e, "CarbRatioRound: not looked at")
        false
    }

    // Starting

    private fun anotherRound() = outside.round.otherRound() || rounds.record.value.running != null

    private suspend fun startCheck() = StartCheck(outside.round.app.onBoard(), outside.round.inTheWay(rounds, notices, clock(), GLUCOSE))

    // The steps

    private fun round(): Round? = test?.roundId?.let { id -> rounds.record.value.rounds.firstOrNull { it.id == id } }

    /** It has gone or ended, and he is to turn Control-IQ on. */
    private fun isOver(t: Test) = t.going != null || t.ended != null || round()?.ending != null

    /** What the last look saw, for [show]. */
    private var points = emptyList<CarbRise.Point>()

    /**
     * Moves the round on as far as it goes now, and says whether it could read all it goes by. What it could not is read at a later look: the round
     * is shown and ends all the same, for Control-IQ may be off. What is not known is not safe, so it does not ask for a bolus meanwhile.
     */
    private suspend fun step(): Boolean {
        val now = clock()
        var read = true
        if (test?.let { it.offAt == null && it.going == null && it.roundId == null } == true) read = attempt { waitForOff(now) }
        fun off() = test?.takeIf { it.offAt != null && it.going == null && it.ended == null }
        off()?.let { t ->
            read = attempt { points = withContext(Dispatchers.IO) { outside.round.app.feed.since(t.offAt!!.toEpochMilli()) }.map(::point) }
            if (t.roundId == null) read = attempt { waitForBolus(t, now) } && read
        }
        off()?.takeIf { !read && it.roundId == null && it.asking }?.let { keep(it.copy(askedUntil = now, waitingSince = now)) }
        off()?.takeIf { it.roundId != null }?.let { bolused(it, now, read) }
        val t = test ?: return read
        val round = round()
        when {
            t.going != null -> keep(t.going.next(controlIq.status(), now, anotherRound())?.let { t.copy(going = it) })
            isOver(t) -> {
                val on = t.backOn || controlIq.status().state == ControlIqWatch.State.ON
                if (on && (t.answered || round?.verdict != null)) keep(null) else keep(t.copy(backOn = on))
            }
        }
        return read
    }

    /** Step 1. */
    private suspend fun waitForOff(now: Instant) {
        val t = test!!
        if (rounds.firstSince(t.startedAt) != null || outside.preBolus(t.startedAt, now)) goes(t)
        else if (controlIq.status().state == ControlIqWatch.State.OFF) keep(t.copy(offAt = now, waitingSince = now))
    }

    /** It goes at step 1. The pump is asked afresh: he may have switched Control-IQ since it last said. */
    private fun goes(t: Test) {
        val now = clock()
        keep(t.copy(going = Going(now, askedAt = now)))
        controlIq.askAgain()
        scope.launch { delay(Going.ANSWER_WITHIN.toMillis()); attempt { look() } }
    }

    /** It ends after step 1 with no bolus of its own, so the record has none of it. */
    private fun ends(t: Test, reason: String, at: Instant) = keep(t.copy(ended = Ended(reason, at, if (t.asking) RoundStep.Eat else RoundStep.Flat)))

    /** Steps 2 and 3, until the round's own bolus. */
    private suspend fun waitForBolus(t: Test, now: Instant) {
        // Kept in the record just before the app stopped, and not here.
        rounds.record.value.rounds.lastOrNull { it.kind == RoundKind.CARB_RATIO && it.since == t.startedAt && it.bolus != null }?.let { return keep(t.copy(roundId = it.id)) }
        val preBolus = runCatching { outside.preBolus(t.startedAt, now) }
        if (preBolus.getOrNull() == true) return ends(t, "Pre-bolus", now)
        val first = rounds.firstSince(t.startedAt)
        val on = controlIq.recorded().firstOrNull { it.on && it.at >= t.offAt!! }?.at ?: now.takeIf { controlIq.status().state == ControlIqWatch.State.ON }
        val own = t.askedFrom?.takeIf { first == null || first.at >= it }?.let { from ->
            boluses(from).firstOrNull()?.takeIf { b -> (t.askedUntil == null || b.at <= t.askedUntil + STILL_ASKED) && (first == null || first.by == EndedBy.BOLUS || b.at <= first.at) }
        }
        when {
            // It started before he turned Control-IQ off: that came to light only now.
            first != null && first.at < t.offAt!! -> goes(t)
            on != null && (first == null || on <= first.at) -> ends(t, "Control-IQ on", on)
            own != null -> {
                val started = rounds.start(RoundKind.CARB_RATIO, since = t.startedAt, own, t.grams) as? TuningRounds.Start.Started ?: return
                keep(t.copy(roundId = started.round.id, waitingSince = null))
            }
            first != null -> ends(t, ended(first.by, OTHER_CARBS), first.at)
            else -> {
                // A bolus, a pre-bolus or carbs since Start can be there and not be seen: then he is not asked for another.
                preBolus.getOrThrow(); rounds.boluses(t.startedAt); rounds.carbs(t.startedAt)
                keep(waiting(t, now))
            }
        }
    }

    /** The boluses he gave since [since] or, when the pump's history cannot be read, the one the pump was seen giving: he is still to eat for it. */
    private suspend fun boluses(since: Instant): List<TuningRounds.GivenBolus> = try {
        rounds.boluses(since)
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        Timber.e(e, "CarbRatioRound: the pump's history could not be read")
        listOfNotNull(rounds.seenBolus(since))
    }

    private fun waiting(t: Test, now: Instant): Test {
        val flat = CarbRise.flatSince(points, now)
        // What is not known is not safe.
        val safe = !steadyIsOver(now) && outside.round.app.carbsAsked() == 0 && outside.round.app.connected() && controlIq.status().state == ControlIqWatch.State.OFF
        val flatEnough = flat != null && CarbRise.minutes(flat, points.last().at) >= CarbRise.FLAT_FOR.toMinutes() && CarbRise.isSteady(points)
        return when {
            safe && t.asking -> t
            // One that runs while it asks can only be the one it asked for.
            safe && flatEnough && outside.round.app.bolusUnderWay() == false -> t.copy(askedFrom = now, askedUntil = null, waitingSince = null)
            t.asking -> t.copy(askedUntil = now, waitingSince = now)
            else -> t
        }
    }

    /** Something is known that he should not bolus and eat on. */
    private fun steadyIsOver(now: Instant): Boolean {
        val newest = points.lastOrNull() ?: return true
        return newest.at + CarbRise.GAP < now || (newest.mgdl ?: Double.MAX_VALUE) < LOW_UNDER || CarbRise.isFalling(points)
    }

    /** From its own bolus on: ends the round three hours later, or at once when that bolus is none to measure by, and works out what it came to once it is settled, with its readings [read]. */
    private suspend fun bolused(t: Test, now: Instant, read: Boolean) {
        // Its record was lost with the phone's power: nothing can say what became of it, and Control-IQ is still off.
        val at = round() ?: return ends(t, "No history", now)
        val until = at.startedAt + CarbRatio.MEASURED_AFTER
        // What cannot be read now is read at a later look: the round still ends in time, and Control-IQ is asked for.
        if (at.ending == null) attempt {
            val bolus = boluses(at.since).firstOrNull { it.id == at.bolus }
            if (bolus?.over == true) keep(test!!.copy(given = true))
            if (outside.preBolus(t.startedAt, minOf(now, until)) || bolus?.canceled == true || bolus?.extended == true) rounds.end(EndedBy.BOLUS)
            else if (bolus?.grams != null && bolus.grams != at.grams) rounds.end(EndedBy.CARBS)
        }
        if (now >= at.startedAt + GIVEN_WITHIN) keep(test!!.copy(given = true))
        if (now >= until && !at.settled && (round()!!.ending == null || round()!!.ending!!.at > until)) rounds.finish(at.id, until)
        val round = round()!!
        if (!t.ate && round.ending == null && CarbRise.riseBegan(points.filter { it.at >= round.startedAt }) != null) keep(test!!.copy(ate = true))
        if (round.settled && t.found == null && read) attempt { keep(test!!.copy(found = withContext(Dispatchers.IO) { found(t, round) })) }
    }

    private fun point(r: com.harmonichq.glucose.GlucoseReading) =
        CarbRise.Point(Instant.ofEpochMilli(r.timeMs), r.mgdl?.toDouble() ?: if (r.bound == Bound.BELOW) Bound.LOW_LIMIT - 1.0 else null)

    // What it came to

    private suspend fun found(t: Test, round: Round): Found {
        fun spoiled(by: SpoiledBy) = Found(spoiled = Verdict.Spoiled(by))
        val bolus = rounds.boluses(round.since).firstOrNull { it.id == round.bolus }
        when {
            outside.preBolus(t.startedAt, round.ending!!.at) -> return spoiled(SpoiledBy.PRE_BOLUS)
            bolus?.canceled == true -> return spoiled(SpoiledBy.BOLUS_CANCELED)
            bolus?.extended == true -> return spoiled(SpoiledBy.BOLUS_EXTENDED)
            bolus?.grams != null && bolus.grams != round.grams -> return spoiled(SpoiledBy.OTHER_CARBS)
            round.ending.by != EndedBy.FINISHED -> return spoiled(SpoiledBy.ENDED_TOO_SOON)
            !round.unconfirmed.isNullOrEmpty() || controlIq.gaps(t.offAt!!).any { it.from < round.startedAt } -> return spoiled(SpoiledBy.CONTROL_IQ_UNCONFIRMED)
            round.missing.isNotEmpty() || bolus?.delivered == null || bolus.grams == null -> return spoiled(SpoiledBy.HISTORY_MISSING)
        }
        // Carbs he had eaten when he started can come to light since. Those after its end are none of it.
        val eatenFrom = t.startedAt - CarbRise.CARBS_GONE_AFTER
        val eaten = rounds.carbs(eatenFrom) + rounds.boluses(eatenFrom).filter { it.id != bolus.id && (it.grams ?: 0) > 0 }.map { it.at }
        if (eaten.any { it > eatenFrom && it < round.ending.at }) return spoiled(SpoiledBy.OTHER_CARBS)
        val basal = outside.round.basal(minOf(t.startedAt, t.offAt - OvernightBasal.BEFORE), round.ending.at)
        OvernightBasal.spoiledBy(basal, t.startedAt, t.offAt)?.let { return Found(spoiled = it) }
        val level = when (val o = CarbRatio.outcome(points, round.startedAt)) {
            is CarbRatio.Outcome.Level -> o
            CarbRatio.Outcome.NotSteady -> return spoiled(SpoiledBy.NOT_STEADY)
            CarbRatio.Outcome.NotLevel -> return spoiled(SpoiledBy.NOT_LEVEL)
            CarbRatio.Outcome.NoReading -> return spoiled(SpoiledBy.NO_READING)
        }
        val factor = outside.round.correctionFactor(round.startedAt) ?: return spoiled(SpoiledBy.NO_CORRECTION_FACTOR)
        val delivered = bolus.delivered
        val units = CarbRatio.units(delivered, level.change, factor) ?: return spoiled(SpoiledBy.NOT_LEVEL)
        val grams = round.grams!!.toDouble()
        return Found(
            Reading(
                ReadingSource.CARB_RATIO_ROUND, TuningSetting.CARB_RATIO, grams / units, ReadingUnit.GRAMS_PER_UNIT, 1.0, round.startedAt,
                carbRatio = outside.round.app.carbRatio(round.startedAt), correctionFactor = factor, grams = grams, units = delivered, from = level.before, to = level.after, change = level.change,
            ),
        )
    }

    /** Null while the round runs, and for one that went at step 1. */
    private fun report(t: Test, round: Round?): CarbRatioReport? {
        t.ended?.let { return CarbRatioReport(ready = true, spoiled = Spoiled(it.reason, it.at.toEpochMilli(), it.step), shown = t.reportShown, answered = t.answered) }
        if (round?.ending == null || t.going != null) return null
        // The pump's history is still to be read.
        val found = t.found ?: return CarbRatioReport(ready = false)
        val spoiled = found.spoiled ?: round.verdict as? Verdict.Spoiled
        val step = if (t.ate || round.ending.by == EndedBy.FINISHED) RoundStep.Level else RoundStep.Eat
        return CarbRatioReport(
            ready = true,
            measured = found.reading?.let { CarbRatio.reading(it, outside.round.pumpClock().zone, it.correctionFactor) },
            spoiled = spoiled?.let { v -> reason(round, v.by, carbs = OTHER_CARBS, eaten = OTHER_CARBS).let { (why, at) -> Spoiled(why, at?.toEpochMilli(), step) } },
            shown = t.reportShown,
            answered = round.verdict != null,
        )
    }

    // What is shown

    private fun show() {
        val t = test
        val now = clock()
        val round = round()
        val shown = t?.takeIf { !it.backOn && it.going?.onlyWatched != true && it.going?.awaitsAnswer(now) != true }?.let { roundNow(it, round, now) }
        state = state.copy(round = shown, report = t?.let { report(it, round) })
        notify(t, shown, now)
        notices.wake(wakeAt(t, shown, round, now)?.takeIf { it > now }, Actions.LOOK)
    }

    private fun roundNow(t: Test, round: Round?, now: Instant): CarbRatioNow {
        val step = when {
            isOver(t) -> RoundStep.ControlIqOn
            t.offAt == null -> RoundStep.ControlIqOff
            round != null -> if (t.ate) RoundStep.Level else RoundStep.Eat
            else -> if (t.asking) RoundStep.Eat else RoundStep.Flat
        }
        val bolusAt = round?.startedAt
        return CarbRatioNow(
            step, t.grams, controlIq.shown,
            flatMinutes = CarbRise.flatSince(points, now)?.takeIf { step == RoundStep.Flat }?.let { CarbRise.minutes(it, points.last().at) } ?: 0,
            notToday = step == RoundStep.Flat && t.waitingSince != null && now >= t.waitingSince + CarbRise.NOT_TODAY_AFTER,
            bolused = step == RoundStep.Eat && t.given,
            sinceBolus = bolusAt?.takeIf { step == RoundStep.Level }?.let { Duration.between(it, now).toMinutes().toInt().coerceAtLeast(0) } ?: 0,
            change = bolusAt?.takeIf { step == RoundStep.Level }?.let { CarbRatio.changeSoFar(points, it) }?.roundToInt(),
            canSayAte = step == RoundStep.Eat && t.given && outside.round.app.carbsAsked()?.let { it > 0 } != true && !outside.round.app.placeTaken(),
            notificationsOff = !notices.on(),
        )
    }

    // The notification

    private fun notify(t: Test?, r: CarbRatioNow?, now: Instant) {
        if (t == null || r == null) {
            posted = null
            return notices.cancel(NOTIFICATION)
        }
        if (r.notificationsOff) {
            // What it would have said, it says once they are on again.
            posted = null
            return
        }
        val (alert, then) = alerting(t, r, now, quiet = outside.round.app.placeTaken())
        val saying = listOf(r.says, r.title, r.warning, r.canSayAte)
        if (!alert && saying == posted) return
        val buttons = listOfNotNull(
            ("Done" to notices.action(Actions.ATE)).takeIf { r.canSayAte }, ("Dismiss" to notices.action(Actions.DISMISS)).takeIf { r.step == RoundStep.ControlIqOn },
        )
        if (!notices.post(NOTIFICATION, r.says, listOfNotNull(r.title, r.warning.takeIf { r.step != RoundStep.ControlIqOff }), alert, notices.open(OPEN_APP), Actions.SWIPED, buttons)) return
        posted = saying
        if (alert) keep(then)
    }

    /** Whether this step alerts now, and the round with that noted. While it is [quiet], only the last step does. */
    private fun alerting(t: Test, r: CarbRatioNow, now: Instant, quiet: Boolean): Pair<Boolean, Test> {
        fun once(ask: Ask) = (ask !in t.alerted && !quiet) to t.copy(alerted = t.alerted + ask)
        return when {
            r.step == RoundStep.ControlIqOn -> (!t.dismissed && RoundNotices.due(t.onAlertedAt, now)) to t.copy(onAlertedAt = now)
            r.step == RoundStep.ControlIqOff -> once(Ask.CONTROL_IQ_OFF)
            r.notToday -> once(Ask.NOT_TODAY)
            r.step == RoundStep.Eat && r.bolused -> once(Ask.EAT)
            // Each time it asks anew, and not while the pump gives it.
            r.step == RoundStep.Eat -> (t.roundId == null && !quiet && (t.bolusAlertedAt == null || t.askedFrom!! > t.bolusAlertedAt)) to t.copy(bolusAlertedAt = now)
            else -> false to t
        }
    }

    /** The next thing that comes by the clock alone, which a sleeping phone would let pass. */
    private fun wakeAt(t: Test?, r: CarbRatioNow?, round: Round?, now: Instant): Instant? = when {
        t?.going?.lookAt(now) != null -> t.going.lookAt(now)
        t == null || r == null -> null
        r.step == RoundStep.ControlIqOn -> if (t.dismissed) null else RoundNotices.next(t.onAlertedAt, now)
        round != null -> round.startedAt + if (t.given) CarbRatio.MEASURED_AFTER else GIVEN_WITHIN
        r.step == RoundStep.Flat -> t.waitingSince?.plus(CarbRise.NOT_TODAY_AFTER)
        else -> null
    }

    /** The notification's buttons and its swipe, and the alarm. */
    class Actions : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val pending = goAsync()
            val round = of(context)
            round.scope.launch {
                try {
                    round.attempt {
                        when (intent.action) {
                            ATE -> round.sayAte()
                            DISMISS -> round.dismiss()
                            SWIPED -> round.swiped()
                            LOOK -> round.look()
                        }
                    }
                } finally {
                    pending.finish()
                }
            }
        }

        companion object {
            const val ATE = "com.harmonichq.android.ratio.ATE"
            const val DISMISS = "com.harmonichq.android.ratio.DISMISS"
            const val SWIPED = "com.harmonichq.android.ratio.SWIPED"
            const val LOOK = "com.harmonichq.android.ratio.LOOK"
        }
    }

    // What lasts

    private fun keep(next: Test?) {
        if (next == test) return
        synchronized(file) { test = next }
        if (next == null) {
            points = emptyList()
            file.delete()
            return
        }
        file.keepWhole(json(next))
    }

    private fun json(t: Test) = JSONObject().put("startedAt", t.startedAt.toEpochMilli()).put("grams", t.grams).putOpt("offAt", t.offAt?.toEpochMilli())
        .putOpt("waitingSince", t.waitingSince?.toEpochMilli()).putOpt("askedFrom", t.askedFrom?.toEpochMilli()).putOpt("askedUntil", t.askedUntil?.toEpochMilli())
        .putOpt("roundId", t.roundId).put("given", t.given).put("ate", t.ate)
        .putOpt("going", t.going?.let { JSONObject().put("at", it.at.toEpochMilli()).put("askedAt", it.askedAt.toEpochMilli()).put("saidOn", it.saidOn).put("stands", it.stands) })
        .putOpt("ended", t.ended?.let { JSONObject().put("reason", it.reason).put("at", it.at.toEpochMilli()).put("step", it.step.name) })
        .putOpt("found", t.found?.json()).put("alerted", JSONArray(t.alerted.map { it.name })).putOpt("bolusAlertedAt", t.bolusAlertedAt?.toEpochMilli())
        .putOpt("onAlertedAt", t.onAlertedAt?.toEpochMilli()).put("dismissed", t.dismissed).put("reportShown", t.reportShown).put("answered", t.answered).put("backOn", t.backOn)

    private fun read(): Test? = if (!file.exists()) lost() else runCatching {
        val o = JSONObject(file.readText())
        fun JSONObject.time(name: String) = if (has(name)) Instant.ofEpochMilli(getLong(name)) else null
        Test(
            o.time("startedAt")!!, o.getInt("grams"), o.time("offAt"), o.time("waitingSince"), o.time("askedFrom"), o.time("askedUntil"), o.optString("roundId").ifEmpty { null }, o.getBoolean("given"), o.getBoolean("ate"),
            o.optJSONObject("going")?.let { Going(it.time("at")!!, it.time("askedAt")!!, it.getBoolean("saidOn"), it.getBoolean("stands")) },
            o.optJSONObject("ended")?.let { Ended(it.getString("reason"), it.time("at")!!, RoundStep.valueOf(it.getString("step"))) },
            o.optJSONObject("found")?.let(Found::of), o.getJSONArray("alerted").let { a -> (0 until a.length()).map { Ask.valueOf(a.getString(it)) }.toSet() },
            o.time("bolusAlertedAt"), o.time("onAlertedAt"), o.getBoolean("dismissed"), o.getBoolean("reportShown"), o.getBoolean("answered"), o.getBoolean("backOn"),
        )
    }.onFailure { Timber.e(it, "CarbRatioRound: the running round could not be read") }.getOrElse { lost() }

    /**
     * The last round there is, when [file] does not have it and it still waits for something: its end, the pump to say Control-IQ is on, or his answer
     * to its report. One from before its bolus is in no record, and is gone. It never asks for its bolus again nor, a while after that, for its carbs.
     */
    private fun lost(): Test? = rounds.record.value.rounds.lastOrNull { it.kind == RoundKind.CARB_RATIO }
        ?.takeIf { it.ending == null || it.controlIqBackOn == null || it.verdict == null }?.let { r ->
            val off = controlIq.recorded().lastOrNull { !it.on && it.at <= r.startedAt }?.at
            Test(r.since, r.grams!!, offAt = maxOf(off ?: r.since, r.since), roundId = r.id, given = true, ate = clock() > r.startedAt + EATEN_BY)
        }

    companion object {
        private const val OTHER_CARBS = "Other carbs"
        private const val OPEN_APP = "com.harmonichq.android.ratio.OPEN"
        /** He can have had the Bolus panel open as step 3 went back: a bolus is still the one asked for this long after. Whether glucose was steady is judged at the bolus. */
        private val STILL_ASKED: Duration = Duration.ofMinutes(5)
        /** The pump has given its bolus by then, whether or not it could say so: he must not read that he is to give one. */
        private val GIVEN_WITHIN: Duration = Duration.ofMinutes(5)
        /** With nothing kept of whether he ate, he is not told to this long after the bolus. */
        private val EATEN_BY: Duration = Duration.ofMinutes(10)
        private const val LOOK_EVERY_MS = 30_000L
        private const val NOTIFICATION = 5307

        /** The glucose, mg/dL, a round can start at: any that is not low, as for a carb-rise test. */
        private val GLUCOSE = LOW_UNDER..Bound.HIGH_LIMIT

        fun file(context: Context) = File(context.filesDir, "harmonic-tuning/carb-ratio.json")

        private var instance: CarbRatioRound? = null

        /** The process's one. It looks by itself too, so that Now has the round whatever keeps CommService from running. */
        @Synchronized
        fun of(context: Context): CarbRatioRound = instance ?: context.applicationContext.let { app ->
            CarbRatioRound(app, TuningRounds.of(app), ControlIqWatch.of(app), sources(app), Instant::now)
        }.also { made -> instance = made; made.scope.launch { made.followOnScreen() } }

        /** The app's own. */
        internal fun sources(app: Context) = Sources(
            RoundSources.of(app) { anotherRound(app, RoundKind.CARB_RATIO) },
            preBolus = { from, until -> PreBolusRecord.read(app).any { it.kind == PreBolusRecord.START && it.t in from.toEpochMilli()..until.toEpochMilli() } },
        )
    }
}
