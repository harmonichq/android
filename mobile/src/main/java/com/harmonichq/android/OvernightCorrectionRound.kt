package com.harmonichq.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.bolus.HarmonicBolus
import com.harmonichq.data.EngineInsights
import com.harmonichq.data.HarmonicData
import com.harmonichq.glucose.Bound
import com.harmonichq.ui.insights.BasalHeld
import com.harmonichq.ui.insights.InsightsModel
import com.harmonichq.ui.insights.TuningReading
import com.harmonichq.ui.insights.basalHeld
import com.harmonichq.ui.now.LOW_UNDER
import com.harmonichq.ui.tuning.CorrectionLink
import com.harmonichq.ui.tuning.CorrectionNow
import com.harmonichq.ui.tuning.CorrectionReport
import com.harmonichq.ui.tuning.CorrectionState
import com.harmonichq.ui.tuning.CorrectionStep
import com.harmonichq.ui.tuning.InTheWay
import com.harmonichq.ui.tuning.LowAlert
import com.harmonichq.ui.tuning.MeasuredCorrection
import com.harmonichq.ui.tuning.OVERNIGHT_CORRECTION
import com.harmonichq.ui.tuning.SpoiledCorrection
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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import kotlin.math.roundToInt

/**
 * The overnight correction round and its bedtime offer (#225, docs/design/tuning-rounds.md, docs/adr/adr-225-overnight-correction.md): a correction he
 * gives, Control-IQ off, and how far glucose comes down by morning. [TuningRounds] keeps the round and says what ended it; [OvernightCorrection] has the numbers;
 * [BedtimeOffer] the offer, and [BedtimePump] what the pump says of its low alert, the one thing that watches him then.
 *
 * As in [OvernightBasalRound], each [look] works out where the night is from what lasts, and [file] has what the readings and the record do not say. The record of a
 * round starts once its bolus is in and the pump says Control-IQ is off: until then the round is kept here alone.
 *
 * It sends the pump nothing but questions and names no dose: the bolus is whatever he gives. Until the night has ended and the pump says Control-IQ is on, [pausesBoluses].
 */
class OvernightCorrectionRound internal constructor(
    private val context: Context,
    private val rounds: TuningRounds,
    private val controlIq: ControlIqWatch,
    private val pump: BedtimePump,
    private val outside: Sources,
    private val clock: () -> Instant,
) : CorrectionLink {
    /** What else the night goes by, beside what every round does. */
    internal class Sources(
        val round: RoundSources,
        /** The app is open on screen. */
        val onScreen: StateFlow<Boolean>,
        /** When each suggested bolus the pump took was sent. */
        val delivered: () -> List<Instant>,
        /** The overnight basal's "Test tonight" stands. Of the two it is the one: this round needs what that one measures. */
        val basalOffered: () -> Boolean,
        /** Whether he sent a pre-bolus from one time to another. Throws when that cannot be read. */
        val preBolus: (Instant, Instant) -> Boolean,
        /** A bolus sent from here is under way, or has no answer. */
        val bolusSent: () -> Boolean,
        /** Whether the overnight basal is known to hold from now on, in minutes from midnight, before it as less than 0. */
        val basalHolds: suspend (Int) -> Boolean,
        /** The highest of the correction factor measured, with these nights and without, and the pump's at a time: held against the measured one alone, low nights would let lower ones by. */
        val knownFactor: (Instant) -> Double?,
    )

    /**
     * What the readings and the record do not say. [midnight] and [morning] are fixed at Start. [bolus] is the round's own, by the pump's number, begun [bolusAt], and [given] once it is delivered. [bolused] once he
     * has bolused since Start, or may have. [roundId] once it measures. [going] is there once it went before that: [byHim] when by something he did, and [awake] when he was at the app just before.
     * [found] is what a settled round came to. [backOn] once it has ended and the pump said on.
     */
    private data class Night(
        val startedAt: Instant,
        val midnight: Instant,
        val morning: Instant,
        val bolus: Int? = null,
        val bolusAt: Instant? = null,
        val given: Boolean = false,
        val bolused: Boolean = false,
        val roundId: String? = null,
        val going: Going? = null,
        val byHim: Boolean = false,
        val awake: Boolean = false,
        val found: Found? = null,
        /** The step whose ask has alerted last, of the first two. */
        val alerted: CorrectionStep? = null,
        val onAlertedAt: Instant? = null,
        /** There are to be no more alerts to turn Control-IQ on, those not begun included. */
        val dismissed: Boolean = false,
        val reportShown: Boolean = false,
        val backOn: Boolean = false,
    ) {
        val onlyWatched get() = going?.onlyWatched == true
        /** When the step it asks for is over: 30 minutes, and for the bolus no later than leaves enough of the night. */
        val askedUntil: Instant get() = bolusAt?.plus(OvernightCorrection.EACH_WITHIN) ?: bolusUntil
        val bolusUntil: Instant get() = minOf(startedAt + OvernightCorrection.EACH_WITHIN, morning - OvernightCorrection.COUNTS_WITH)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Mutex()
    private val file = file(context)
    private val notices = RoundNotices(context, Actions::class.java)
    private val offer = BedtimeOffer(
        context, BedtimeOffer.Kind(OVERNIGHT_CORRECTION, OFFER_NOTIFICATION, needs = OvernightCorrection.COUNTS_WITH, soonest = OvernightCorrection.SOONEST, suffix = " correction"),
        notices, pump, outside.round.pumpClock, outside.delivered,
    )
    private val atApp = AtTheApp(outside.onScreen, clock)
    private var loaded = false
    private var night: Night? = null
        get() { if (!loaded) { field = read(); loaded = true }; return field }

    /** What the round's notification last said, so that it is posted only for something new. */
    private var posted: List<Any?>? = null

    /** When this process first looked at a step that asks: what it does not know yet it waits for, [KNOWN_WITHIN]. */
    private var lookedFrom: Instant? = null
    /** Since when nobody can tell whether he has bolused or eaten, at a step that asks for a bolus. */
    private var untoldFrom: Instant? = null

    override var state by mutableStateOf(CorrectionState(asksAtBedtime = offer.asks))
        private set

    /** No bolus is suggested: from Start until the night has ended and the pump says Control-IQ is on. */
    val pausesBoluses: Boolean get() = synchronized(file) { night?.let { !it.backOn && !it.onlyWatched } == true }

    /** Looks at the night whenever something may have moved it on, for as long as CommService runs. */
    suspend fun follow() = withContext(Dispatchers.Main.immediate) {
        val ticks = flow { while (true) { emit(Unit); delay(LOOK_EVERY_MS) } }
        merge(ticks, outside.round.app.feed.changes.map { }, rounds.record.map { }, HarmonicData.writes.map { }, atApp.changes.map { }, said.receiveAsFlow()).conflate().collect { attempt { look() } }
    }

    /** What [follow] does, with no service: [lookOnScreen]. */
    internal suspend fun followOnScreen() = lookOnScreen(outside.onScreen, held = { night != null }) { attempt { look() } && read }

    private val said = Channel<Unit>(Channel.CONFLATED)

    /** Every pump message, on the pump thread, after [ControlIqWatch] and [TuningRounds] have had it, and [OvernightBasalRound], which hands it to [pump]. */
    fun onPumpMessage(message: Message) {
        if (message is ControlIQInfoAbstractResponse || message is CurrentBolusStatusResponse) said.trySend(Unit)
    }

    /** Works out where the night is now, and shows it. */
    suspend fun look() = lock.withLock { step(); show() }

    // What he does

    override fun askAtBedtime(on: Boolean) = act { offer.asks = on }

    override fun dismissOffer() = act { offer.notTonight(clock()) }

    override suspend fun check() = lock.withLock {
        pump.askLowAlert()
        state = state.copy(check = startCheck(), lowAlert = pump.lowAlert(GOOD_FOR), otherRuns = anotherRound())
    }

    override suspend fun start(): Boolean = lock.withLock {
        step()
        val check = startCheck()
        val lowAlert = pump.lowAlert(GOOD_FOR)
        state = state.copy(check = check, lowAlert = lowAlert, otherRuns = anotherRound())
        val tonight = offer.tonight(clock())
        if (night?.onlyWatched == false || anotherRound() || check.inTheWay != null || check.onBoard == null || lowAlert !is LowAlert.On || tonight == null) return@withLock false
        keep(null)
        untoldFrom = null
        keep(Night(Instant.ofEpochMilli(clock().toEpochMilli()), tonight.midnight, tonight.morning))
        offer.notTonight(clock())
        outside.round.app.endSuggestion()
        step(); show()
        true
    }

    override fun end() = act {
        val n = night ?: return@act
        if (n.going != null) return@act
        if (n.roundId == null) goes(n, clock(), byHim = true) else rounds.end()
    }

    override fun reportShown() = act { night?.let { keep(it.copy(reportShown = true)) } }

    override fun save(carbsEaten: Boolean?) = act {
        val found = night?.found ?: return@act
        val round = round()?.takeIf { it.verdict == null } ?: return@act
        if (found.spoiled == null && carbsEaten == null) return@act
        val verdict = found.spoiled ?: if (carbsEaten == true) Verdict.Spoiled(SpoiledBy.OTHER_CARBS) else Verdict.Counted
        rounds.judge(round.id, verdict, if (verdict == Verdict.Counted) listOf(found.reading!!) else emptyList())
    }

    internal suspend fun dismiss() = lock.withLock {
        step() // First: the tap can have started the app.
        night?.takeIf { it.going != null || round()?.ending != null }?.let { keep(it.copy(dismissed = true)) }
        show()
    }

    /** A notification was swiped away: it is posted again, silently. */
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
        Timber.e(e, "OvernightCorrectionRound: not looked at")
        false
    }

    // Starting

    private fun anotherRound() = outside.round.otherRound() || rounds.record.value.running != null

    /** Everything a Start waits for but the pump's low alert, which has a row of its own. */
    private suspend fun startCheck() = StartCheck(outside.round.app.onBoard(), inTheWay())

    private suspend fun inTheWay(): InTheWay? {
        val now = clock()
        return outside.round.inTheWay(rounds, notices, now, OvernightCorrection.GLUCOSE) {
            if (CarbRise.isFalling(lately(now))) InTheWay("Blood sugar", "Falling")
            else offer.inTheWay(now) ?: InTheWay("Overnight basal", "Outside range").takeIf { !outside.basalHolds(minutesOfNight(now, offer.tonight(now)!!.midnight)) }
        }
    }

    /** Whether "Test tonight" stands. The pump's low alert is no part of that: the offer says what it is. */
    private suspend fun offered(now: Instant) = night?.onlyWatched != false && !anotherRound() && !outside.basalOffered() &&
        offer.stands(now, outside.round.app.connected()) { outside.round.app.onBoard() != null && inTheWay() == null }

    private fun minutesOfNight(at: Instant, midnight: Instant) = Math.floorDiv(Duration.between(midnight, at).toMillis(), 60_000L).toInt()

    // The steps

    private fun round(): Round? = night?.roundId?.let { id -> rounds.record.value.rounds.firstOrNull { it.id == id } }

    /** What the last look saw, for [show]. */
    private var points = emptyList<CarbRise.Point>()
    /** Whether it could read all it goes by. */
    private var read = true
    /** Whether he is asked aloud to turn Control-IQ on. */
    private var aloud = false

    /** Moves the night on as far as it goes now. What it could not read is read at a later look: it is shown and ends all the same, for Control-IQ may be off. */
    private suspend fun step() {
        read = true
        val now = clock()
        atApp.look()
        night?.let { if (it.roundId == null && it.going == null) asks(it, now) }
        val round = if (night?.roundId != null) running(night!!, now) else null
        // Its record was lost with the phone's power: nothing can say what became of it, and Control-IQ is still off.
        night?.let { if (it.roundId != null && round == null && it.going == null) goes(it.copy(bolused = true), now, byHim = false) }
        // It was over before it had begun to measure, though that came to light only later.
        night?.let { if (round?.ending != null && round.ending.at <= round.startedAt && it.going == null) goes(it, now, byHim = true) }
        val n = night ?: return
        when {
            n.going != null -> keep(n.going.next(controlIq.status(), now, anotherRound())?.let { n.copy(going = it) })
            round?.ending != null -> over(n, round)
        }
        aloud = night?.let { it.going != null || round?.ending != null } == true && aloud(night!!, round)
    }

    /** Steps 1 and 2, until the bolus is in and Control-IQ is off. */
    private suspend fun asks(started: Night, now: Instant) {
        // Started just before the app stopped, and not kept here.
        rounds.record.value.rounds.lastOrNull { it.kind == RoundKind.OVERNIGHT_CORRECTION && it.since == started.startedAt }?.let { return keep(started.copy(bolus = it.bolus, given = true, bolused = true, roundId = it.id)) }
        val from = lookedFrom ?: now.also { lookedFrom = it }
        if (outside.round.app.connected()) pump.askLowAlert()
        // Without them it moves on to nothing, but its time still runs.
        val boluses = readable { rounds.boluses(started.startedAt) }
        val others = readable { rounds.carbs(started.startedAt).isNotEmpty() || outside.preBolus(started.startedAt, now) }
        // The pump was seen giving it: he must not read that he is to give one.
        val seen = if (boluses == null) rounds.seenBolus(started.startedAt) else null
        val own = boluses?.firstOrNull() ?: seen?.takeIf { started.bolus == null || it.id == started.bolus }
        val second = boluses.orEmpty().size > 1 || seen != null && started.bolus != null && seen.id != started.bolus
        val n = when {
            own != null -> started.copy(bolus = own.id, bolusAt = own.at, given = started.given || own.over || now >= own.at + GIVEN_WITHIN, bolused = true)
            else -> started.copy(given = started.given || started.bolusAt?.let { now >= it + GIVEN_WITHIN } == true, bolused = started.bolused || outside.bolusSent())
        }
        keep(n)
        readable { points = lately(now) }
        val safe = isSafe(n, now)
        untoldFrom = if (n.bolusAt == null && (boluses == null || others == null)) untoldFrom ?: now else null
        when {
            others == true || second || own != null && (own.canceled || own.extended || (own.grams ?: 0) > 0) -> goes(n, now, byHim = true)
            n.bolusAt != null && n.bolusAt > n.bolusUntil -> goes(n, n.bolusUntil, byHim = false)
            // He may have bolused or eaten, so it sounds.
            untoldFrom?.let { now >= it + KNOWN_WITHIN } == true -> goes(n.copy(bolused = true), now, byHim = false)
            now >= n.askedUntil -> goes(n, n.askedUntil, byHim = false)
            safe == false || safe == null && now >= from + KNOWN_WITHIN -> goes(n, now, byHim = false)
            safe == true && n.given && read && controlIq.status().state == ControlIqWatch.State.OFF -> {
                val started = rounds.start(RoundKind.OVERNIGHT_CORRECTION, since = n.startedAt, bolus = n.bolus) as? TuningRounds.Start.Started ?: return
                keep(n.copy(roundId = started.round.id))
            }
        }
    }

    /** Whether he can be asked to go to bed on a correction with Control-IQ off; null while that is not known. With the readings not readable it goes by the last it saw, until that is old. */
    private suspend fun isSafe(n: Night, now: Instant): Boolean? {
        val newest = points.lastOrNull()
        val lowAlert = pump.lowAlert(GOOD_FOR)
        val asked = outside.round.app.carbsAsked()
        val stillHigh = n.bolused || outside.round.app.bolusUnderWay() == true || newest?.mgdl?.let { it >= OvernightCorrection.GLUCOSE.first } == true
        return when {
            newest == null && !read -> null
            newest?.mgdl == null || newest.at + CarbRise.GAP < now || newest.mgdl < LOW_UNDER || CarbRise.isFalling(points) || !stillHigh || lowAlert == LowAlert.Off || asked != null && asked > 0 -> false
            lowAlert == LowAlert.Unknown || asked == null -> null
            else -> true
        }
    }

    private suspend fun lately(now: Instant) = seen(now - Duration.ofHours(1))

    private suspend fun seen(from: Instant) = withContext(Dispatchers.IO) { outside.round.app.feed.since(from.toEpochMilli()) }
        .map { CarbRise.Point(Instant.ofEpochMilli(it.timeMs), it.mgdl?.toDouble() ?: if (it.bound == Bound.BELOW) Bound.LOW_LIMIT - 1.0 else null) }

    private suspend fun <T> readable(what: suspend () -> T): T? = try {
        what()
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        Timber.e(e, "OvernightCorrectionRound: the records since Start could not be read")
        read = false
        null
    }

    /** Steps 3 and 4: ends the round at 6 AM, or at once when its bolus is none to measure by, and works out what it came to once it is settled. */
    private suspend fun running(n: Night, now: Instant): Round? {
        val at = round() ?: return null
        // What cannot be read now is read at a later look: the round still ends in time, and Control-IQ is asked for.
        readable { points = seen(at.since - Duration.ofHours(1)) }
        val bolus = readable { own(at) }
        val preBolus = readable { outside.preBolus(at.since, minOf(now, n.morning)) }
        attempt {
            if (bolus != null) keep(night!!.copy(bolusAt = bolus.at))
            if (at.ending == null) {
                if (preBolus == true || bolus?.canceled == true || bolus?.extended == true) rounds.end(EndedBy.BOLUS)
                else if ((bolus?.grams ?: 0) > 0) rounds.end(EndedBy.CARBS)
            }
        }
        if (now >= n.morning && !at.settled && round()!!.ending.let { it == null || it.at > n.morning }) rounds.finish(at.id, n.morning)
        val round = round()!!
        if (round.settled && n.found == null && read) attempt { keep(night!!.copy(found = withContext(Dispatchers.IO) { found(n, round) })) }
        return round
    }

    private suspend fun own(round: Round) = rounds.boluses(round.since).firstOrNull { it.id == round.bolus }

    /** It goes before it has begun to measure, as of [at]. The pump is asked afresh: he may have switched Control-IQ since it last said. */
    private fun goes(n: Night, at: Instant, byHim: Boolean) {
        val now = clock()
        keep(n.copy(going = Going(at, askedAt = now), byHim = byHim, awake = atApp.awake(minOf(at, now))))
        controlIq.askAgain()
        scope.launch { delay(Going.ANSWER_WITHIN.toMillis()); attempt { look() } }
    }

    /** A round that had begun to measure stays until the pump says Control-IQ is on, and its report until it is answered. */
    private fun over(n: Night, round: Round) {
        val on = n.backOn || controlIq.status().state == ControlIqWatch.State.ON
        if (on && round.verdict != null) keep(null) else keep(n.copy(backOn = on))
    }

    /**
     * Whether the alerts to turn Control-IQ on sound. They do at once when something he did ended the night, or he was at the app as it went; and when it went with a bolus in, or one that has no answer or came to
     * light since, or while nobody can tell. When it reached 6 AM, or went by itself with none, he may be asleep: then from his first bolus or carbs on.
     */
    private suspend fun aloud(n: Night, round: Round?): Boolean = when {
        n.going == null -> round!!.ending!!.let { it.by != EndedBy.FINISHED && it.at < n.morning } || rounds.firstSince(n.morning) != null
        n.byHim || n.awake || n.bolused -> true
        else -> (outside.bolusSent() || readable { rounds.boluses(n.startedAt).isNotEmpty() } != false).also { if (it) keep(n.copy(bolused = true)) } || rounds.firstSince(n.startedAt) != null
    }

    // What a night came to

    private suspend fun found(n: Night, round: Round): Found {
        fun spoiled(by: SpoiledBy) = Found(spoiled = Verdict.Spoiled(by))
        val bolus = own(round)
        val until = minOf(round.ending!!.at, n.morning)
        when {
            outside.preBolus(round.since, until) -> return spoiled(SpoiledBy.PRE_BOLUS)
            bolus?.canceled == true -> return spoiled(SpoiledBy.BOLUS_CANCELED)
            bolus?.extended == true -> return spoiled(SpoiledBy.BOLUS_EXTENDED)
            (bolus?.grams ?: 0) > 0 -> return spoiled(SpoiledBy.OTHER_CARBS)
            bolus != null && until < bolus.at + OvernightCorrection.COUNTS_WITH -> return spoiled(SpoiledBy.ENDED_TOO_SOON)
            !round.unconfirmed.isNullOrEmpty() -> return spoiled(SpoiledBy.CONTROL_IQ_UNCONFIRMED)
            round.missing.isNotEmpty() || bolus?.delivered == null || bolus.grams == null -> return spoiled(SpoiledBy.HISTORY_MISSING)
        }
        // Carbs he had eaten when he started can come to light since. Those after its end are none of it.
        val eatenFrom = round.since - CarbRise.CARBS_GONE_AFTER
        val eaten = rounds.carbs(eatenFrom) + rounds.boluses(eatenFrom).filter { it.id != bolus.id && (it.grams ?: 0) > 0 }.map { it.at }
        if (eaten.any { it > eatenFrom && it < until }) return spoiled(SpoiledBy.OTHER_CARBS)
        val basal = outside.round.basal(round.since - OvernightBasal.BEFORE, until)
        val missed = OvernightBasal.missedBefore(basal, round.since) ?: return spoiled(SpoiledBy.HISTORY_MISSING)
        if (missed) return spoiled(SpoiledBy.BASAL_STOPPED)
        OvernightBasal.spoiledBy(basal, round.since, round.startedAt)?.let { return Found(spoiled = it) }
        // By the pump's own record of the night: he can have programmed another basal since Start, or before it and not yet read.
        val (rates, mean) = OvernightBasal.programmed(basal, n.midnight, bolus.at, until) ?: return spoiled(SpoiledBy.HISTORY_MISSING)
        fun programmed(minute: Int) = (if (minute > MORNING_FROM) minute - DAY else minute).let { m -> rates.lastOrNull { it.minute <= m } ?: rates.first() }.rate
        if (!OvernightBasal.holds(rounds.record.value.readings, ::programmed, minOf(0, minutesOfNight(bolus.at, n.midnight)), minutesOfNight(until, n.midnight))) return spoiled(SpoiledBy.BASAL_CHANGED)
        val drop = when (val o = OvernightCorrection.outcome(points, bolus.at, until)) {
            is OvernightCorrection.Outcome.Drop -> o
            OvernightCorrection.Outcome.NotSteady -> return spoiled(SpoiledBy.NOT_STEADY)
            OvernightCorrection.Outcome.NotLevel -> return spoiled(SpoiledBy.NOT_LEVEL)
            OvernightCorrection.Outcome.NoReading -> return spoiled(SpoiledBy.NO_READING)
        }
        val known = outside.knownFactor(bolus.at) ?: return spoiled(SpoiledBy.NO_CORRECTION_FACTOR)
        val units = OvernightCorrection.units(bolus.delivered, rounds.automatic(round.since), basal, round.since, bolus.at, until)
        val factor = OvernightCorrection.factor(drop, units, known) ?: return spoiled(SpoiledBy.SMALL_DROP)
        return Found(
            Reading(
                ReadingSource.OVERNIGHT_CORRECTION_ROUND, TuningSetting.CORRECTION_FACTOR, factor, ReadingUnit.MGDL_PER_UNIT, 1.0, bolus.at,
                hours = OvernightBasal.hours(Duration.between(bolus.at, until)), basal = rates, basalRate = mean, correctionFactor = known, units = units, from = drop.before, to = drop.after, change = drop.before - drop.after,
            ),
        )
    }

    /** Null while the round runs, and for one that went before it had begun to measure. */
    private fun report(n: Night, round: Round): CorrectionReport? {
        if (round.ending == null || n.going != null) return null
        // The pump's history is still to be read.
        val found = n.found ?: return CorrectionReport(ready = false)
        val spoiled = found.spoiled ?: round.verdict as? Verdict.Spoiled
        val others = rounds.record.value.readings(TuningSetting.CORRECTION_FACTOR).filter { it.counted && it.roundId != round.id }
        return CorrectionReport(
            ready = true,
            measured = found.reading?.let { r ->
                val then = r.at.atZone(outside.round.pumpClock().zone).toLocalDateTime()
                MeasuredCorrection(TuningReading(then, r.value, from = r.from, to = r.to), r.change!!, outside.round.app.estimate(others), outside.round.app.estimate(others + r))
            },
            spoiled = spoiled?.let { v -> reason(round, v.by, carbs = "Carbs", eaten = "Carbs eaten").let { (why, at) -> SpoiledCorrection(why, at?.toEpochMilli()) } },
            shown = n.reportShown,
            answered = round.verdict != null,
        )
    }

    // What is shown

    private suspend fun show() {
        val n = night
        val now = clock()
        val round = round()
        val shown = n?.takeIf { !it.backOn && !it.onlyWatched && it.going?.awaitsAnswer(now) != true }?.let { nightNow(it, round, now) }
        var offered = false
        attempt { offered = offered(now) }
        val lowAlert = pump.lowAlert(GOOD_FOR)
        state = state.copy(asksAtBedtime = offer.asks, offered = offered, lowAlert = lowAlert, round = shown, report = if (n != null && round != null) report(n, round) else null)
        notify(shown, now)
        val newest = if (offered) outside.round.app.feed.latest() else null
        offer.notify(offered, now, newest, outside.round.app.onBoard(), listOf(state.offerLowAlert), notices.open(OPEN_APP), notices.open(START, extra = START), notices.action(Actions.NOT_TONIGHT), Actions.OFFER_SWIPED)
        notices.wake(listOfNotNull(wakeAt(night, shown, now), offer.next(offered, now)).filter { it > now }.minOrNull(), Actions.LOOK)
    }

    private fun nightNow(n: Night, round: Round?, now: Instant): CorrectionNow {
        val step = when {
            n.going != null || round?.ending != null -> CorrectionStep.ControlIqOn
            round != null -> CorrectionStep.Morning
            else -> if (n.given) CorrectionStep.ControlIqOff else CorrectionStep.Bolus
        }
        val from = (n.bolusAt ?: round?.startedAt)?.takeIf { step == CorrectionStep.Morning }
        return CorrectionNow(
            step, controlIq.shown, bolused = n.bolusAt != null,
            hours = from?.let { Duration.between(it, now).toHours().toInt().coerceAtLeast(0) to OvernightBasal.hours(Duration.between(it, n.morning)).roundToInt() },
            drop = from?.let { OvernightCorrection.dropSoFar(points, it) }?.roundToInt(),
            notificationsOff = !notices.on(),
        )
    }

    // The notifications

    private fun notify(r: CorrectionNow?, now: Instant) {
        val n = night
        if (n == null || r == null) {
            posted = null
            return notices.cancel(ROUND_NOTIFICATION)
        }
        if (r.notificationsOff) {
            // What it would have said, it says once they are on again.
            posted = null
            return
        }
        val alert = when (r.step) {
            CorrectionStep.Bolus, CorrectionStep.ControlIqOff -> n.alerted != r.step
            CorrectionStep.Morning -> false
            CorrectionStep.ControlIqOn -> aloud && !n.dismissed && RoundNotices.due(n.onAlertedAt, now)
        }
        val saying = listOf(r.says, r.title, r.warning)
        if (!alert && saying == posted) return
        val posting = notices.post(
            ROUND_NOTIFICATION, r.says, listOfNotNull(r.title, r.warning.takeIf { r.step >= CorrectionStep.Morning }), alert, notices.open(OPEN_APP), Actions.SWIPED,
            if (r.step == CorrectionStep.ControlIqOn) listOf("Dismiss" to notices.action(Actions.DISMISS)) else emptyList(),
        )
        if (!posting) return
        posted = saying
        if (alert) keep(if (r.step == CorrectionStep.ControlIqOn) n.copy(onAlertedAt = now) else n.copy(alerted = r.step))
    }

    /** The next thing that comes by the clock alone, which a sleeping phone would let pass. */
    private fun wakeAt(n: Night?, r: CorrectionNow?, now: Instant): Instant? = when {
        n == null -> null
        n.going?.lookAt(now) != null -> n.going.lookAt(now)
        r == null -> null
        r.step == CorrectionStep.Bolus || r.step == CorrectionStep.ControlIqOff -> n.askedUntil
        r.step == CorrectionStep.Morning -> n.morning
        else -> if (!aloud || n.dismissed) null else RoundNotices.next(n.onAlertedAt, now)
    }

    /** The notifications' buttons and swipes, and the alarm. */
    class Actions : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val pending = goAsync()
            val round = of(context)
            round.scope.launch {
                try {
                    round.attempt {
                        when (intent.action) {
                            DISMISS -> round.dismiss()
                            NOT_TONIGHT, OFFER_SWIPED -> round.lock.withLock { round.offer.notTonight(round.clock()); round.show() }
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
            const val DISMISS = "com.harmonichq.android.correction.DISMISS"
            const val NOT_TONIGHT = "com.harmonichq.android.correction.NOT_TONIGHT"
            const val OFFER_SWIPED = "com.harmonichq.android.correction.OFFER_SWIPED"
            const val SWIPED = "com.harmonichq.android.correction.SWIPED"
            const val LOOK = "com.harmonichq.android.correction.LOOK"
        }
    }

    // What lasts

    private fun keep(next: Night?) {
        if (next == night) return
        synchronized(file) { night = next }
        if (next == null) {
            points = emptyList()
            file.delete()
            return
        }
        file.keepWhole(json(next))
    }

    private fun json(n: Night) = JSONObject().put("startedAt", n.startedAt.toEpochMilli()).put("midnight", n.midnight.toEpochMilli()).put("morning", n.morning.toEpochMilli())
        .putOpt("bolus", n.bolus).putOpt("bolusAt", n.bolusAt?.toEpochMilli()).put("given", n.given).put("bolused", n.bolused).putOpt("roundId", n.roundId)
        .putOpt("goneAt", n.going?.at?.toEpochMilli()).putOpt("askedAt", n.going?.askedAt?.toEpochMilli())
        .put("byHim", n.byHim).put("awake", n.awake).put("saidOn", n.going?.saidOn == true).put("stands", n.going?.stands == true)
        .putOpt("found", n.found?.json()).putOpt("alerted", n.alerted?.name)
        .putOpt("onAlertedAt", n.onAlertedAt?.toEpochMilli()).put("dismissed", n.dismissed).put("reportShown", n.reportShown).put("backOn", n.backOn)

    private fun read(): Night? = if (!file.exists()) lost() else runCatching {
        val o = JSONObject(file.readText())
        fun time(name: String) = if (o.has(name)) Instant.ofEpochMilli(o.getLong(name)) else null
        Night(
            time("startedAt")!!, time("midnight")!!, time("morning")!!, if (o.has("bolus")) o.getInt("bolus") else null, time("bolusAt"), o.getBoolean("given"), o.getBoolean("bolused"),
            o.optString("roundId").ifEmpty { null }, time("goneAt")?.let { Going(it, time("askedAt")!!, o.getBoolean("saidOn"), o.getBoolean("stands")) }, o.getBoolean("byHim"), o.getBoolean("awake"),
            o.optJSONObject("found")?.let(Found::of), o.optString("alerted").ifEmpty { null }?.let(CorrectionStep::valueOf),
            time("onAlertedAt"), o.getBoolean("dismissed"), o.getBoolean("reportShown"), o.getBoolean("backOn"),
        )
    }.onFailure { Timber.e(it, "OvernightCorrectionRound: the running night could not be read") }.getOrElse { lost() }

    /**
     * The night of the last round there is, when [file] does not have it and the round still waits for something: its end, the pump to say Control-IQ is
     * on, or his answer to its report. One from before that is in no record, and is gone.
     */
    private fun lost(): Night? = rounds.record.value.rounds.lastOrNull { it.kind == RoundKind.OVERNIGHT_CORRECTION }
        ?.takeIf { it.ending == null || it.controlIqBackOn == null || it.verdict == null && it.ending.at > it.startedAt }?.let { r ->
            val clock = outside.round.pumpClock()
            val that = OvernightBasal.night(r.since, LocalDateTime.ofInstant(r.since + (clock.aheadOfPhone(r.since) ?: Duration.ZERO), clock.zone), bedtime = null)
            Night(r.since, that.midnight, that.morning, bolus = r.bolus, given = true, bolused = true, roundId = r.id)
        }

    companion object {
        /** On the intent that opens the app with the start panel up. */
        const val START = "com.harmonichq.android.correction.START"
        private const val OPEN_APP = "com.harmonichq.android.correction.OPEN"

        /** The pump has given its bolus by then, whether or not it could say so: he must not read that he is to give one. */
        private val GIVEN_WITHIN: Duration = Duration.ofMinutes(5)
        /** What the pump said stands this long. */
        private val GOOD_FOR: Duration = Duration.ofMinutes(11)
        /** After a restart nothing is known of the pump, or of whether carbs are needed, until the next reading. */
        private val KNOWN_WITHIN: Duration = Duration.ofMinutes(6)
        private const val LOOK_EVERY_MS = 30_000L
        private const val ROUND_NOTIFICATION = 5309
        private const val OFFER_NOTIFICATION = 5310
        private const val DAY = 24 * 60
        /** A minute of the day after noon is the evening before's. */
        private const val MORNING_FROM = 12 * 60

        fun file(context: Context) = File(context.filesDir, "harmonic-tuning/correction.json")

        private var instance: OvernightCorrectionRound? = null

        /** The process's one. It looks by itself too, so that Now has the round whatever keeps CommService from running. */
        fun of(context: Context): OvernightCorrectionRound {
            // First, and outside the lock: the overnight basal, once made, looks at once, and that asks for this one.
            val pump = OvernightBasalRound.of(context).pump
            return synchronized(this) {
                instance ?: context.applicationContext.let { app -> OvernightCorrectionRound(app, TuningRounds.of(app), ControlIqWatch.of(app), pump, sources(app), Instant::now) }
                    .also { made -> instance = made; made.scope.launch { made.followOnScreen() } }
            }
        }

        /** The app's own. */
        internal fun sources(app: Context): Sources {
            val night = OvernightBasalRound.sources(app)
            return Sources(
                RoundSources.of(app) { anotherRound(app, RoundKind.OVERNIGHT_CORRECTION) },
                night.onScreen, night.delivered, { OvernightBasalRound.of(app).state.offered }, CarbRatioRound.sources(app).preBolus,
                bolusSent = { HarmonicBolus.requests(app)?.current() != null },
                basalHolds = { from -> basalHolds(app, from) },
                knownFactor = { at -> RoundSources.highestFactor(app, at) },
            )
        }

        /** What history measured has to be known too, or a rate outside the range could pass for one inside. */
        private suspend fun basalHolds(app: Context, from: Int): Boolean {
            val insights = EngineInsights.of(app)
            val answers = insights.answers ?: return false.also { insights.refresh() }
            val profile = withContext(Dispatchers.IO) { AdvisorHistory.profile(app)?.profile } ?: return false
            return OvernightBasal.holds(TuningRounds.of(app).record.value.readings, profile::basalRateAt, minOf(0, from)) &&
                basalHeld(InsightsModel.of(answers), TuningRoundsLink.of(app).state) == BasalHeld.Known
        }
    }
}
