package com.harmonichq.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.SuggestionRecord
import com.harmonichq.ui.tuning.InTheWay
import com.harmonichq.ui.tuning.MeasuredNight
import com.harmonichq.ui.tuning.OVERNIGHT_BASAL
import com.harmonichq.ui.tuning.OvernightLink
import com.harmonichq.ui.tuning.OvernightNow
import com.harmonichq.ui.tuning.OvernightReport
import com.harmonichq.ui.tuning.OvernightState
import com.harmonichq.ui.tuning.OvernightStep
import com.harmonichq.ui.tuning.SpoiledNight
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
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
import com.harmonichq.bolus.ControlX2PumpLink as BolusPump

/**
 * The overnight basal round and its bedtime offer (#223, docs/design/tuning-rounds.md, docs/adr/adr-223-overnight-basal.md): the
 * offer, the three steps, their notifications, what happens when a night goes, and the report. [TuningRounds] keeps the round
 * and says what ended it; [OvernightBasal] has the numbers; [BedtimePump] what the pump says of its schedules and its low alert.
 *
 * As in [CarbRiseTest], each [look] works out where the night is from what lasts, and [file] has what the readings and the round do not say,
 * so it goes on where it was after a restart. Step 1 comes before [TuningRounds] can start a round, and is kept here alone.
 *
 * It sends the pump nothing but questions, and names no dose. Until the night has ended and the pump says Control-IQ is on, [pausesBoluses].
 */
class OvernightBasalRound internal constructor(
    private val context: Context,
    private val rounds: TuningRounds,
    private val controlIq: ControlIqWatch,
    private val pump: BedtimePump,
    private val outside: Sources,
    private val clock: () -> Instant,
) : OvernightLink {
    /** What else the night goes by, beside what every round does. */
    internal class Sources(
        val round: RoundSources,
        /** The app is open on screen. */
        val onScreen: StateFlow<Boolean>,
        /** When each suggested bolus the pump took was sent. */
        val delivered: () -> List<Instant>,
    )

    /**
     * What the readings and the round do not say. [midnight] and [morning] are fixed at Start. [roundId] is null at step 1. [going] is there once it went
     * before it had begun to measure: [byHim] when by something he did, and [awake] when he was at the app in the [AWAKE_FOR] before.
     * [found] is what the pump's history made of a round that is settled. [backOn] once a round has ended and the pump said on.
     */
    private data class Night(
        val startedAt: Instant,
        val midnight: Instant,
        val morning: Instant,
        val offAlerted: Boolean = false,
        val roundId: String? = null,
        val going: Going? = null,
        val byHim: Boolean = false,
        val awake: Boolean = false,
        val found: Found? = null,
        val onAlertedAt: Instant? = null,
        /** There are to be no more alerts, those not begun included. */
        val dismissed: Boolean = false,
        val reportShown: Boolean = false,
        val backOn: Boolean = false,
    ) {
        val lastStart: Instant get() = morning - OvernightBasal.COUNTS_WITH
        val onlyWatched get() = going?.onlyWatched == true
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Mutex()
    private val file = file(context)
    private val notices = RoundNotices(context, Actions::class.java)
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private var loaded = false
    private var night: Night? = null
        get() { if (!loaded) { field = read(); loaded = true }; return field }

    /** What each notification last said, so that it is posted only for something new. */
    private var posted: List<Any?>? = null
    private var offerPosted: List<Any?>? = null

    /** When the app was last on screen, now included; null when it has not been since it started. */
    @Volatile private var lastAtApp: Instant? = null

    override var state by mutableStateOf(OvernightState(asksAtBedtime = asks))
        private set

    private val asks: Boolean get() = prefs.getBoolean(ASKS, false)

    /** No bolus is suggested: from Start until the night has ended and the pump says Control-IQ is on. */
    val pausesBoluses: Boolean get() = synchronized(file) { night?.let { !it.backOn && !it.onlyWatched } == true }

    /** Looks at the night whenever something may have moved it on, for as long as CommService runs. */
    suspend fun follow() = withContext(Dispatchers.Main.immediate) {
        val ticks = flow { while (true) { emit(Unit); delay(LOOK_EVERY_MS) } }
        val screen = outside.onScreen.onEach { on -> if (on || lastAtApp != null) lastAtApp = clock() }
        merge(ticks, outside.round.app.feed.changes.map { }, rounds.record.map { }, HarmonicData.writes.map { }, screen.map { }, said.receiveAsFlow()).conflate().collect { attempt { look() } }
    }

    /** What [follow] does, with no service: [lookOnScreen]. */
    internal suspend fun followOnScreen() = lookOnScreen(outside.onScreen, held = { night != null }) { attempt { look() } }

    private val said = Channel<Unit>(Channel.CONFLATED)

    /** Every pump message, on the pump thread, after [ControlIqWatch] and [TuningRounds] have had it. */
    fun onPumpMessage(message: Message) {
        pump.onPumpMessage(message)
        if (message is ControlIQInfoAbstractResponse || message is CurrentBolusStatusResponse) said.trySend(Unit)
    }

    /** Works out where the night is now, and shows it. */
    suspend fun look() = lock.withLock { step(); show() }

    // What he does

    override fun askAtBedtime(on: Boolean) = act { prefs.edit().putBoolean(ASKS, on).apply() }

    override fun dismissOffer() = act { notTonight() }

    /** The offer is over for this night alone. */
    private fun notTonight() {
        tonight(clock())?.let { prefs.edit().putString(OVER, it.evening.toString()).apply() }
    }

    override suspend fun check() = lock.withLock {
        pump.askLowAlert()
        state = state.copy(check = startCheck())
    }

    override suspend fun start(): Boolean = lock.withLock {
        step()
        val check = startCheck()
        state = state.copy(check = check)
        val tonight = tonight(clock())
        if (night?.onlyWatched == false || anotherRound() || check.inTheWay != null || check.onBoard == null || tonight == null) return@withLock false
        keep(null)
        keep(Night(Instant.ofEpochMilli(clock().toEpochMilli()), tonight.midnight, tonight.morning))
        notTonight()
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
        Timber.e(e, "OvernightBasalRound: not looked at")
        false
    }

    // Bedtime, and starting

    /** The night it is, by the pump's clock; null while that, or its Sleep schedules, was never read. */
    private fun tonight(now: Instant): OvernightBasal.Night? {
        val clock = outside.round.pumpClock()
        val ahead = clock.aheadOfPhone(now) ?: return null
        return OvernightBasal.night(now, LocalDateTime.ofInstant(now + ahead, clock.zone), pump.schedules ?: return null)
    }

    /** Whether the offer is over for [tonight]: he turned it down or took it, or a suggested bolus was delivered since bedtime began. */
    private suspend fun over(tonight: OvernightBasal.Night, now: Instant) = prefs.getString(OVER, null) == tonight.evening.toString() ||
        withContext(Dispatchers.IO) { outside.delivered() }.any { it >= tonight.opens && it <= now }

    private fun anotherRound() = outside.round.otherRound() || rounds.record.value.running != null

    private suspend fun startCheck(): StartCheck {
        val onBoard = outside.round.app.onBoard()
        return StartCheck(onBoard, inTheWay() ?: lowAlertInTheWay())
    }

    private fun lowAlertInTheWay() = when (pump.lowAlert(GOOD_FOR)) {
        BedtimePump.LowAlert.ON -> null
        BedtimePump.LowAlert.OFF -> InTheWay("Low alert", "Off on pump")
        BedtimePump.LowAlert.UNKNOWN -> InTheWay("Low alert", "Unknown")
    }

    /** What stands in the way of a Start, and so of the offer, but the pump's low alert. The offer stands with that off, and the panel says so. */
    private suspend fun inTheWay(): InTheWay? {
        val now = clock()
        return outside.round.inTheWay(rounds, notices, now, OvernightBasal.GLUCOSE) {
            val tonight = tonight(now)
            when {
                tonight == null -> InTheWay("Bedtime", "Unknown")
                now !in tonight.opens..tonight.closes || over(tonight, now) -> InTheWay("Bedtime", "Over")
                !asks -> InTheWay("Ask to test at bedtime", "Off")
                else -> null
            }
        }
    }

    /** Whether "Test tonight" stands. It asks the pump what it needs for that while it is bedtime. */
    private suspend fun offered(now: Instant): Boolean {
        if (!asks) return false
        if (outside.round.app.connected()) pump.askSchedules()
        val tonight = tonight(now)?.takeIf { now in it.opens..it.closes } ?: return false
        if (night?.onlyWatched == false || anotherRound()) return false
        if (over(tonight, now)) { notTonight(); return false }
        if (outside.round.app.connected()) pump.askLowAlert()
        return outside.round.app.onBoard() != null && inTheWay() == null
    }

    // The steps

    private fun round(): Round? = night?.roundId?.let { id -> rounds.record.value.rounds.firstOrNull { it.id == id } }

    /** What the last look saw, for [show]. */
    private var points = emptyList<OvernightBasal.Point>()
    /** Whether he is asked aloud to turn Control-IQ on. */
    private var aloud = false

    /** Moves the night on as far as it goes now. */
    private suspend fun step() {
        val now = clock()
        if (outside.onScreen.value) lastAtApp = now
        var n = night ?: return
        if (n.roundId == null && n.going == null) {
            // Started just before the app stopped, and not kept here.
            val mine = rounds.record.value.rounds.lastOrNull { it.kind == RoundKind.OVERNIGHT_BASAL && it.since == n.startedAt }
            val did = if (mine == null) rounds.firstSince(n.startedAt)?.takeIf { it.at < n.lastStart } else null
            when {
                mine != null -> keep(n.copy(roundId = mine.id))
                did != null -> goes(n, now, byHim = true)
                now >= n.lastStart -> goes(n, n.lastStart, byHim = false)
                controlIq.status().state == ControlIqWatch.State.OFF -> {
                    val started = rounds.start(RoundKind.OVERNIGHT_BASAL, since = n.startedAt) as? TuningRounds.Start.Started ?: return
                    keep(n.copy(roundId = started.round.id))
                }
                else -> return
            }
            n = night!!
        }
        val round = n.roundId?.let { running(n, now) }
        n = night!!
        // Its record was lost with the phone's power: nothing can say what became of it, and Control-IQ is still off.
        if (n.roundId != null && round == null && n.going == null) goes(n, now, byHim = false)
        // It was over before it had begun to measure, though that came to light only later.
        if (round?.ending != null && round.ending.at <= round.startedAt && n.going == null) goes(n, now, byHim = true)
        n = night!!
        when {
            n.going != null -> keep(n.going.next(controlIq.status(), now, anotherRound())?.let { n.copy(going = it) })
            round?.ending != null -> over(n, round)
        }
        aloud = night?.let { it.going != null || round?.ending != null } == true && aloud(night!!, round)
    }

    /** Steps 2 and 3: ends the round at 6 AM, and works out what it came to once it is settled. */
    private suspend fun running(n: Night, now: Instant): Round? {
        val at = round() ?: return null
        points = withContext(Dispatchers.IO) { outside.round.app.feed.since(at.startedAt.toEpochMilli()) }.map { OvernightBasal.Point(Instant.ofEpochMilli(it.timeMs), it.mgdl?.toDouble()) }
        if (now >= n.morning && !at.settled && (at.ending == null || at.ending.at > n.morning)) rounds.finish(at.id, n.morning)
        val round = round()!!
        // What cannot be read now is read at a later look: Control-IQ is asked for meanwhile.
        if (round.settled && n.found == null) attempt { keep(n.copy(found = withContext(Dispatchers.IO) { found(n, round) })) }
        return round
    }

    /** It goes before it has begun to measure, as of [at]. The pump is asked afresh: he may have switched Control-IQ since it last said. */
    private fun goes(n: Night, at: Instant, byHim: Boolean) {
        val now = clock()
        keep(n.copy(going = Going(at, askedAt = now), byHim = byHim, awake = lastAtApp?.let { it >= minOf(at, now) - AWAKE_FOR } == true))
        controlIq.askAgain()
        scope.launch { delay(Going.ANSWER_WITHIN.toMillis()); attempt { look() } }
    }

    /** A round that had begun to measure stays until the pump says Control-IQ is on, and its report until it is answered. */
    private fun over(n: Night, round: Round) {
        val on = n.backOn || controlIq.status().state == ControlIqWatch.State.ON
        if (on && round.verdict != null) keep(null) else keep(n.copy(backOn = on))
    }

    /**
     * Whether the alerts to turn Control-IQ on sound. They do at once when something he did ended the night, or he was at the app as it went. When it reached 6 AM, or
     * went by itself, he may be asleep: then from his first bolus or carbs on, which for one that went by itself may also have come to light only since.
     */
    private suspend fun aloud(n: Night, round: Round?): Boolean = when {
        n.going == null && !finished(n, round!!) -> true
        n.going != null && (n.byHim || n.awake) -> true
        else -> rounds.firstSince(if (n.going != null) n.startedAt else n.morning) != null
    }

    private fun finished(n: Night, round: Round) = round.ending!!.by == EndedBy.FINISHED || round.ending.at >= n.morning

    // What a night came to

    private fun found(n: Night, round: Round): Found {
        val from = maxOf(n.midnight, round.startedAt)
        val until = minOf(round.ending!!.at, n.morning)
        if (until < from + OvernightBasal.COUNTS_WITH) return Found(spoiled = Verdict.Spoiled(SpoiledBy.ENDED_TOO_SOON))
        if (!round.unconfirmed.isNullOrEmpty()) return Found(spoiled = Verdict.Spoiled(SpoiledBy.CONTROL_IQ_UNCONFIRMED))
        if (round.missing.isNotEmpty()) return Found(spoiled = Verdict.Spoiled(SpoiledBy.HISTORY_MISSING))
        val basal = outside.round.basal(minOf(round.since, round.startedAt - OvernightBasal.BEFORE), until)
        val (rates, mean) = OvernightBasal.programmed(basal, n.midnight, from, until) ?: return Found(spoiled = Verdict.Spoiled(SpoiledBy.HISTORY_MISSING))
        OvernightBasal.spoiledBy(basal, round.since, round.startedAt)?.let { return Found(spoiled = it) }
        val drift = when (val o = OvernightBasal.outcome(points, from, until)) {
            is OvernightBasal.Outcome.Drift -> o.perHour
            OvernightBasal.Outcome.NotSteady -> return Found(spoiled = Verdict.NightSpoiled(NightSpoiledBy.NOT_STEADY))
            OvernightBasal.Outcome.NoReading -> return Found(spoiled = Verdict.Spoiled(SpoiledBy.NO_READING))
        }
        val factor = outside.round.correctionFactor(from) ?: return Found(spoiled = Verdict.NightSpoiled(NightSpoiledBy.NO_CORRECTION_FACTOR))
        return Found(
            Reading(
                ReadingSource.OVERNIGHT_BASAL_ROUND, TuningSetting.OVERNIGHT_BASAL, drift, ReadingUnit.MGDL_PER_HOUR, 1.0, from,
                hours = OvernightBasal.hours(Duration.between(from, until)), basal = rates, basalRate = mean, correctionFactor = factor,
            ),
        )
    }

    /** Null while the round runs, and for one that went before it had begun to measure. */
    private fun report(n: Night, round: Round): OvernightReport? {
        if (round.ending == null || n.going != null) return null
        // The pump's history is still to be read.
        val found = n.found ?: return OvernightReport(ready = false)
        val spoiled = found.spoiled ?: round.verdict?.takeIf { it != Verdict.Counted }
        return OvernightReport(
            ready = true,
            measured = found.reading?.let { MeasuredNight(OvernightBasal.reading(it, outside.round.pumpClock().zone)!!, it.hours!!.roundToInt()) },
            spoiled = spoiled?.let { v -> reason(round, v, carbs = "Carbs", eaten = "Carbs eaten").let { (why, at) -> SpoiledNight(why, at?.toEpochMilli()) } },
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
        state = state.copy(asksAtBedtime = asks, offered = offered, round = shown, report = if (n != null && round != null) report(n, round) else null)
        notify(shown, now)
        notifyOffer(offered, now)
        wakeAt(night, shown, offered, now)
    }

    private fun nightNow(n: Night, round: Round?, now: Instant): OvernightNow {
        val step = if (n.going != null || round?.ending != null) OvernightStep.ControlIqOn else if (round == null) OvernightStep.ControlIqOff else OvernightStep.Morning
        val from = round?.takeIf { step == OvernightStep.Morning }?.let { maxOf(n.midnight, it.startedAt) }
        return OvernightNow(
            step, controlIq.shown,
            hours = from?.let { Duration.between(it, now).toHours().toInt().coerceAtLeast(0) to OvernightBasal.hours(Duration.between(it, n.morning)).roundToInt() },
            drift = from?.let { OvernightBasal.driftSoFar(points, it) }?.roundToInt(),
            notificationsOff = !notices.on(),
        )
    }

    // The notifications

    private fun notify(r: OvernightNow?, now: Instant) {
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
            OvernightStep.ControlIqOff -> !n.offAlerted
            OvernightStep.Morning -> false
            OvernightStep.ControlIqOn -> aloud && !n.dismissed && RoundNotices.due(n.onAlertedAt, now)
        }
        val saying = listOf(r.says, r.title, r.warning)
        if (!alert && saying == posted) return
        val posting = notices.post(
            ROUND_NOTIFICATION, r.says, listOfNotNull(r.title, r.warning.takeIf { r.step != OvernightStep.ControlIqOff }), alert, notices.open(OPEN_APP), Actions.SWIPED,
            if (r.step == OvernightStep.ControlIqOn) listOf("Dismiss" to notices.action(Actions.DISMISS)) else emptyList(),
        )
        if (!posting) return
        posted = saying
        if (alert) keep(if (r.step == OvernightStep.ControlIqOff) n.copy(offAlerted = true) else n.copy(onAlertedAt = now))
    }

    /** "Test tonight". It alerts once a night, and comes back silently. */
    private fun notifyOffer(offered: Boolean, now: Instant) {
        val newest = if (offered) outside.round.app.feed.latest() else null
        val evening = tonight(now)?.evening?.toString()
        if (newest == null || evening == null) {
            offerPosted = null
            return notices.cancel(OFFER_NOTIFICATION)
        }
        val saying = listOf(OVERNIGHT_BASAL, "${newest.mgdl} · On board ${InTheWay.onBoard(outside.round.app.onBoard() ?: return).value}", "Control-IQ off overnight")
        val alert = prefs.getString(ALERTED, null) != evening
        if (!alert && saying == offerPosted) return
        val posting = notices.post(
            OFFER_NOTIFICATION, "Test tonight", saying, alert, notices.open(OPEN_APP), Actions.OFFER_SWIPED,
            listOf("Start" to notices.open(START, extra = START), "Dismiss" to notices.action(Actions.NOT_TONIGHT)), stays = false,
        )
        if (!posting) return
        offerPosted = saying
        if (alert) prefs.edit().putString(ALERTED, evening).apply()
    }

    /** Wakes the phone for the next thing that comes by the clock alone, which a sleeping phone would let pass. */
    private fun wakeAt(n: Night?, r: OvernightNow?, offered: Boolean, now: Instant) {
        val round = when {
            n == null -> null
            n.going?.lookAt(now) != null -> n.going.lookAt(now)
            r == null -> null
            r.step == OvernightStep.ControlIqOff -> n.lastStart
            r.step == OvernightStep.Morning -> n.morning
            else -> if (!aloud || n.dismissed) null else RoundNotices.next(n.onAlertedAt, now)
        }
        val bedtime = if (!asks) null else tonight(now)?.let { t ->
            if (offered) t.closes + Duration.ofSeconds(1) else t.opens.takeIf { it > now } ?: tonight(now + Duration.ofDays(1))?.opens
        }
        notices.wake(listOfNotNull(round, bedtime).filter { it > now }.minOrNull(), Actions.LOOK)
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
                            NOT_TONIGHT, OFFER_SWIPED -> round.lock.withLock { round.notTonight(); round.show() }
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
            const val DISMISS = "com.harmonichq.android.night.DISMISS"
            const val NOT_TONIGHT = "com.harmonichq.android.night.NOT_TONIGHT"
            const val OFFER_SWIPED = "com.harmonichq.android.night.OFFER_SWIPED"
            const val SWIPED = "com.harmonichq.android.night.SWIPED"
            const val LOOK = "com.harmonichq.android.night.LOOK"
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
        .put("offAlerted", n.offAlerted).putOpt("roundId", n.roundId).putOpt("goneAt", n.going?.at?.toEpochMilli()).putOpt("askedAt", n.going?.askedAt?.toEpochMilli())
        .put("byHim", n.byHim).put("awake", n.awake).put("saidOn", n.going?.saidOn == true).put("stands", n.going?.stands == true)
        .putOpt("found", n.found?.json())
        .putOpt("onAlertedAt", n.onAlertedAt?.toEpochMilli()).put("dismissed", n.dismissed).put("reportShown", n.reportShown).put("backOn", n.backOn)

    private fun read(): Night? = if (!file.exists()) lost() else file.let { f ->
        runCatching {
            val o = JSONObject(f.readText())
            fun time(name: String) = if (o.has(name)) Instant.ofEpochMilli(o.getLong(name)) else null
            Night(
                time("startedAt")!!, time("midnight")!!, time("morning")!!, o.getBoolean("offAlerted"), o.optString("roundId").ifEmpty { null },
                time("goneAt")?.let { Going(it, time("askedAt")!!, o.getBoolean("saidOn"), o.getBoolean("stands")) }, o.getBoolean("byHim"), o.getBoolean("awake"),
                o.optJSONObject("found")?.let(Found::of),
                time("onAlertedAt"), o.getBoolean("dismissed"), o.getBoolean("reportShown"), o.getBoolean("backOn"),
            )
        }.onFailure { Timber.e(it, "OvernightBasalRound: the running night could not be read") }
            .getOrElse { lost() }
    }

    /**
     * The night of the last round there is, when [file] does not have it and the round still waits for something: its end, the pump to say Control-IQ is
     * on, or his answer to its report. Its step 1 is behind it.
     */
    private fun lost(): Night? = rounds.record.value.rounds.lastOrNull { it.kind == RoundKind.OVERNIGHT_BASAL }
        ?.takeIf { it.ending == null || it.controlIqBackOn == null || it.verdict == null && it.ending.at > it.startedAt }?.let { r ->
            val clock = outside.round.pumpClock()
            val that = OvernightBasal.night(r.since, LocalDateTime.ofInstant(r.since + (clock.aheadOfPhone(r.since) ?: Duration.ZERO), clock.zone), emptyList())
            Night(r.since, that.midnight, that.morning, offAlerted = true, roundId = r.id)
        }

    companion object {
        /** On the intent that opens the app with the start panel up. */
        const val START = "com.harmonichq.android.night.START"
        private const val OPEN_APP = "com.harmonichq.android.night.OPEN"

        /** He is awake this long after the app was on screen. */
        private val AWAKE_FOR: Duration = Duration.ofMinutes(15)
        /** What the pump said stands this long. */
        private val GOOD_FOR: Duration = Duration.ofMinutes(11)
        private const val LOOK_EVERY_MS = 30_000L
        private const val ROUND_NOTIFICATION = 5305
        private const val OFFER_NOTIFICATION = 5306

        /** Tuning's preferences: his switch, and the nights the offer has alerted on and was turned down on, by the evening's date. */
        private const val PREFS = "harmonic-tuning"
        private const val ASKS = "ask at bedtime"
        private const val ALERTED = "bedtime alerted"
        private const val OVER = "bedtime over"

        fun file(context: Context) = File(context.filesDir, "harmonic-tuning/night.json")

        private var instance: OvernightBasalRound? = null

        /** The process's one. It looks by itself too, so that Now has the round whatever keeps CommService from running. */
        @Synchronized
        fun of(context: Context): OvernightBasalRound = instance ?: context.applicationContext.let { app ->
            OvernightBasalRound(app, TuningRounds.of(app), ControlIqWatch.of(app), pump(app, Instant::now, BolusPump::send), sources(app), Instant::now)
        }.also { made -> instance = made; made.scope.launch { made.followOnScreen() } }

        internal fun pump(app: Context, clock: () -> Instant, send: (Message) -> Unit) =
            BedtimePump(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE), clock, { HarmonicData.pumpClock(app).instant(it) }, send)

        /** The app's own. */
        internal fun sources(app: Context) = Sources(
            RoundSources.of(app) { CarbRiseTest.of(app).let { !it.state.startable || it.pausesBoluses } || CarbRatioRound.of(app).let { !it.state.startable || it.pausesBoluses } },
            onScreen = HarmonicData.onScreen,
            delivered = { SuggestionRecord.delivered(app).map { (sent, _) -> Instant.ofEpochMilli(sent) } },
        )
    }
}
