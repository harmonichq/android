package com.harmonichq.android

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.harmonichq.clock.PumpClock
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.PreBolusRecord
import com.harmonichq.data.SuggestionRecord
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.Glucose
import com.harmonichq.ui.tuning.ControlIq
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
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.R
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoAbstractResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BasalDeliveryHistoryLog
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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import kotlin.math.abs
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
    /** What else the night goes by, beside [app], which the carb-rise test goes by too. */
    internal class Sources(
        val app: CarbRiseTest.Sources,
        val pumpClock: () -> PumpClock,
        /** The app is open on screen. */
        val onScreen: StateFlow<Boolean>,
        /** Whether a pre-bolus waits for its second part; null when that cannot be read. */
        val preBolusPending: () -> Boolean?,
        /** When each suggested bolus the pump took was sent. */
        val delivered: () -> List<Instant>,
        /** A round of another kind runs, or its report is not answered. */
        val otherRound: () -> Boolean,
        /** What the pump's history says it gave as basal, from just before one time to another. Throws when it cannot be read. */
        val basal: (Instant, Instant) -> List<OvernightBasal.Basal>,
        /** The correction factor to turn a drift into a rate, mg/dL per unit: the measured one or, with none, the pump's at that time. */
        val correctionFactor: (Instant) -> Double?,
    )

    /**
     * What the readings and the round do not say. [midnight] and [morning] are fixed at Start. [roundId] is null at step 1. [goneAt] is when it went
     * before it had begun to measure, which leaves no report: [byHim] when by something he did, and [awake] when he was at the app in the
     * [AWAKE_FOR] before. The pump is asked then, at [askedAt]. [saidOn] once it answered On, which is watched for [WATCHED_FOR]; [stands] once Control-IQ is or may be off, and he is to turn it on.
     * [found] is what the pump's history made of a round that is settled. [backOn] once a round has ended and the pump said on.
     */
    private data class Night(
        val startedAt: Instant,
        val midnight: Instant,
        val morning: Instant,
        val offAlerted: Boolean = false,
        val roundId: String? = null,
        val goneAt: Instant? = null,
        val askedAt: Instant? = null,
        val byHim: Boolean = false,
        val awake: Boolean = false,
        val saidOn: Boolean = false,
        val stands: Boolean = false,
        val found: Found? = null,
        val onAlertedAt: Instant? = null,
        /** There are to be no more alerts, those not begun included. */
        val dismissed: Boolean = false,
        val reportShown: Boolean = false,
        val backOn: Boolean = false,
    ) {
        val lastStart: Instant get() = morning - OvernightBasal.COUNTS_WITH
        /** It has gone, and nothing is asked of him: the pump is watched only in case Control-IQ goes off after all. */
        val onlyWatched get() = goneAt != null && saidOn && !stands
    }

    /** What a night came to: a [reading], or what spoiled it. */
    private data class Found(val reading: Reading? = null, val spoiled: Verdict? = null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Mutex()
    private val file = file(context)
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
        merge(ticks, outside.app.feed.changes.map { }, rounds.record.map { }, HarmonicData.writes.map { }, screen.map { }, said.receiveAsFlow()).conflate().collect { attempt { look() } }
    }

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
        outside.app.endSuggestion()
        step(); show()
        true
    }

    override fun end() = act {
        val n = night ?: return@act
        if (n.goneAt != null) return@act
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
        night?.takeIf { it.goneAt != null || round()?.ending != null }?.let { keep(it.copy(dismissed = true)) }
        show()
    }

    /** A notification was swiped away: it is posted again, silently. */
    internal suspend fun swiped() = lock.withLock { posted = null; step(); show() }

    private fun act(what: suspend () -> Unit) {
        scope.launch { attempt { lock.withLock { what(); step(); show() } } }
    }

    private suspend fun attempt(what: suspend () -> Unit) = try {
        what()
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        Timber.e(e, "OvernightBasalRound: not looked at")
    }

    // Bedtime, and starting

    /** The night it is, by the pump's clock; null while that, or its Sleep schedules, was never read. */
    private fun tonight(now: Instant): OvernightBasal.Night? {
        val clock = outside.pumpClock()
        val ahead = clock.aheadOfPhone(now) ?: return null
        return OvernightBasal.night(now, LocalDateTime.ofInstant(now + ahead, clock.zone), pump.schedules ?: return null)
    }

    /** Whether the offer is over for [tonight]: he turned it down or took it, or a suggested bolus was delivered since bedtime began. */
    private suspend fun over(tonight: OvernightBasal.Night, now: Instant) = prefs.getString(OVER, null) == tonight.evening.toString() ||
        withContext(Dispatchers.IO) { outside.delivered() }.any { it >= tonight.opens && it <= now }

    private fun anotherRound() = outside.otherRound() || rounds.record.value.running != null

    private suspend fun startCheck(): StartCheck {
        val onBoard = outside.app.onBoard()
        return StartCheck(onBoard, inTheWay(onBoard) ?: lowAlertInTheWay())
    }

    private fun lowAlertInTheWay() = when (pump.lowAlert(GOOD_FOR)) {
        BedtimePump.LowAlert.ON -> null
        BedtimePump.LowAlert.OFF -> InTheWay("Low alert", "Off on pump")
        BedtimePump.LowAlert.UNKNOWN -> InTheWay("Low alert", "Unknown")
    }

    /** What stands in the way of a Start, and so of the offer, but the pump's low alert. The offer stands with that off, and the panel says so. */
    private suspend fun inTheWay(onBoard: Double?): InTheWay? {
        val now = clock()
        val newest = withContext(Dispatchers.IO) { outside.app.feed.latest() }
        val age = newest?.let { Duration.between(Instant.ofEpochMilli(it.timeMs), now) }
        val asked = outside.app.carbsAsked()
        val bolusing = outside.app.bolusUnderWay()
        val tonight = tonight(now)
        return when {
            asked != null && asked > 0 -> InTheWay.carbsNeeded(asked)
            newest == null || age!! > NO_READING_AFTER -> InTheWay.NoReading
            newest.mgdl == null && newest.bound == Bound.ABOVE -> InTheWay("Blood sugar", ">400")
            newest.mgdl?.let { it in OvernightBasal.GLUCOSE } != true -> InTheWay.bloodSugar(newest.mgdl)
            age > CarbRise.GAP -> InTheWay.OldReading
            !outside.app.connected() -> InTheWay.PumpNotConnected
            bolusing == true -> InTheWay.BolusRunning
            bolusing == null -> InTheWay.NoBolusStatus
            asked == null -> InTheWay.NoCarbsAsked
            onBoard != null && onBoard > CarbRise.MAX_ON_BOARD -> InTheWay.onBoard(onBoard)
            outside.preBolusPending() != false -> InTheWay("Pre-bolus", "Pending")
            tonight == null -> InTheWay("Bedtime", "Unknown")
            now !in tonight.opens..tonight.closes || over(tonight, now) -> InTheWay("Bedtime", "Over")
            !asks -> InTheWay("Ask to test at bedtime", "Off")
            !notificationsOn() -> InTheWay.NotificationsOff
            else -> lastCarbsInTheWay(now)
        }
    }

    private suspend fun lastCarbsInTheWay(now: Instant): InTheWay? {
        val history = withContext(Dispatchers.IO) { outside.app.history(now) } ?: return InTheWay.NoLastCarbs
        val logged = try {
            rounds.lastCarbs(now - CarbRise.CARBS_GONE_AFTER)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Timber.e(e, "OvernightBasalRound: the carb logs could not be read")
            return InTheWay.NoLastCarbs
        }
        val last = (history.carbs.filter { it.grams > 0 && it.time <= now }.map { it.time } + listOfNotNull(logged)).maxOrNull() ?: return null
        return Duration.between(last, now).takeIf { it < CarbRise.CARBS_GONE_AFTER }?.let { InTheWay.lastCarbs(it.toMinutes().coerceAtLeast(0)) }
    }

    /** The app's notifications, and the Rounds channel. */
    private fun notificationsOn(): Boolean {
        channel()
        return NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** Whether "Test tonight" stands. It asks the pump what it needs for that while it is bedtime. */
    private suspend fun offered(now: Instant): Boolean {
        if (!asks) return false
        if (outside.app.connected()) pump.askSchedules()
        val tonight = tonight(now)?.takeIf { now in it.opens..it.closes } ?: return false
        if (night?.onlyWatched == false || anotherRound()) return false
        if (over(tonight, now)) { notTonight(); return false }
        if (outside.app.connected()) pump.askLowAlert()
        val onBoard = outside.app.onBoard() ?: return false
        return inTheWay(onBoard) == null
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
        if (n.roundId == null && n.goneAt == null) {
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
        if (n.roundId != null && round == null && n.goneAt == null) goes(n, now, byHim = false)
        // It was over before it had begun to measure, though that came to light only later.
        if (round?.ending != null && round.ending.at <= round.startedAt && n.goneAt == null) goes(n, now, byHim = true)
        n = night!!
        when {
            n.goneAt != null -> gone(n, now)
            round?.ending != null -> over(n, round)
        }
        aloud = night?.let { it.goneAt != null || round?.ending != null } == true && aloud(night!!, round)
    }

    /** Steps 2 and 3: ends the round at 6 AM, and works out what it came to once it is settled. */
    private suspend fun running(n: Night, now: Instant): Round? {
        val at = round() ?: return null
        points = withContext(Dispatchers.IO) { outside.app.feed.since(at.startedAt.toEpochMilli()) }.map { OvernightBasal.Point(Instant.ofEpochMilli(it.timeMs), it.mgdl?.toDouble()) }
        if (now >= n.morning && !at.settled && (at.ending == null || at.ending.at > n.morning)) rounds.finish(at.id, n.morning)
        val round = round()!!
        // What cannot be read now is read at a later look: Control-IQ is asked for meanwhile.
        if (round.settled && n.found == null) attempt { keep(n.copy(found = withContext(Dispatchers.IO) { found(n, round) })) }
        return round
    }

    /** It goes before it has begun to measure, as of [at]. The pump is asked afresh: he may have switched Control-IQ since it last said. */
    private fun goes(n: Night, at: Instant, byHim: Boolean) {
        val now = clock()
        keep(n.copy(goneAt = at, askedAt = now, byHim = byHim, awake = lastAtApp?.let { it >= minOf(at, now) - AWAKE_FOR } == true))
        controlIq.askAgain()
        scope.launch { delay(ANSWER_WITHIN.toMillis()); attempt { look() } }
    }

    /** The going rule: On, and the card goes, watched for a while; anything else, and he is to turn it on. */
    private fun gone(n: Night, now: Instant) {
        val status = controlIq.status()
        when (status.state) {
            ControlIqWatch.State.ON -> when {
                n.stands -> keep(null)
                // An answer from before the watch was over says nothing of its end.
                status.confirmedAt!! >= n.goneAt!! + WATCHED_FOR || anotherRound() -> keep(null)
                else -> keep(n.copy(saidOn = true))
            }
            ControlIqWatch.State.OFF -> if (n.saidOn && !n.stands && anotherRound()) keep(null) else keep(n.copy(stands = true))
            ControlIqWatch.State.UNKNOWN -> when {
                n.stands || awaitsAnswer(n, now) -> {}
                n.saidOn -> if (anotherRound()) keep(null)
                else -> keep(n.copy(stands = true))
            }
        }
    }

    /** It has gone, and the pump has a moment to say what Control-IQ is. */
    private fun awaitsAnswer(n: Night, now: Instant) = n.goneAt != null && !n.saidOn && !n.stands && now < n.askedAt!! + ANSWER_WITHIN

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
        n.goneAt == null && !finished(n, round!!) -> true
        n.goneAt != null && (n.byHim || n.awake) -> true
        else -> rounds.firstSince(if (n.goneAt != null) n.startedAt else n.morning) != null
    }

    private fun finished(n: Night, round: Round) = round.ending!!.by == EndedBy.FINISHED || round.ending.at >= n.morning

    // What a night came to

    private fun found(n: Night, round: Round): Found {
        val from = maxOf(n.midnight, round.startedAt)
        val until = minOf(round.ending!!.at, n.morning)
        if (until < from + OvernightBasal.COUNTS_WITH) return Found(spoiled = Verdict.Spoiled(SpoiledBy.ENDED_TOO_SOON))
        if (!round.unconfirmed.isNullOrEmpty()) return Found(spoiled = Verdict.Spoiled(SpoiledBy.CONTROL_IQ_UNCONFIRMED))
        if (round.missing.isNotEmpty()) return Found(spoiled = Verdict.Spoiled(SpoiledBy.HISTORY_MISSING))
        val basal = outside.basal(minOf(round.since, round.startedAt - OvernightBasal.BEFORE), until)
        val (rates, mean) = OvernightBasal.programmed(basal, n.midnight, from, until) ?: return Found(spoiled = Verdict.Spoiled(SpoiledBy.HISTORY_MISSING))
        val missed = OvernightBasal.missedBefore(basal, round.startedAt) ?: return Found(spoiled = Verdict.Spoiled(SpoiledBy.HISTORY_MISSING))
        val sinceStart = OvernightBasal.since(basal, round.since)
        if (sinceStart.any { it.temporary }) return Found(spoiled = Verdict.NightSpoiled(NightSpoiledBy.TEMPORARY_BASAL))
        // Until he has turned Control-IQ off, it may cut the basal to none for a little while.
        if (missed || sinceStart.any { it.suspended || it.stopped && it.at > round.startedAt }) return Found(spoiled = Verdict.NightSpoiled(NightSpoiledBy.BASAL_STOPPED))
        val drift = when (val o = OvernightBasal.outcome(points, from, until)) {
            is OvernightBasal.Outcome.Drift -> o.perHour
            OvernightBasal.Outcome.NotSteady -> return Found(spoiled = Verdict.NightSpoiled(NightSpoiledBy.NOT_STEADY))
            OvernightBasal.Outcome.NoReading -> return Found(spoiled = Verdict.Spoiled(SpoiledBy.NO_READING))
        }
        val factor = outside.correctionFactor(from) ?: return Found(spoiled = Verdict.NightSpoiled(NightSpoiledBy.NO_CORRECTION_FACTOR))
        return Found(
            Reading(
                ReadingSource.OVERNIGHT_BASAL_ROUND, TuningSetting.OVERNIGHT_BASAL, drift, ReadingUnit.MGDL_PER_HOUR, 1.0, from,
                hours = OvernightBasal.hours(Duration.between(from, until)), basal = rates, basalRate = mean, correctionFactor = factor,
            ),
        )
    }

    private fun reason(round: Round, verdict: Verdict): Pair<String, Instant?> = when (verdict) {
        Verdict.Counted -> error("not spoiled")
        is Verdict.NightSpoiled -> when (verdict.by) {
            NightSpoiledBy.TEMPORARY_BASAL -> "Temporary basal"
            NightSpoiledBy.BASAL_STOPPED -> "Basal stopped"
            NightSpoiledBy.NOT_STEADY -> "Not steady"
            NightSpoiledBy.NO_CORRECTION_FACTOR -> "No correction factor"
        } to null
        is Verdict.Spoiled -> when (verdict.by) {
            SpoiledBy.CONTROL_IQ_UNCONFIRMED -> "Control-IQ unknown" to round.unconfirmed!!.first().from
            SpoiledBy.HISTORY_MISSING -> "No history" to round.missing.firstOrNull()?.from
            SpoiledBy.NO_READING -> "No reading" to null
            SpoiledBy.OTHER_CARBS -> "Carbs eaten" to null
            else -> when (round.ending!!.by) {
                EndedBy.BOLUS, EndedBy.AUTOMATIC_BOLUS -> "Bolus"
                EndedBy.CARBS, EndedBy.RESCUE_CARBS -> "Carbs"
                EndedBy.CONTROL_IQ_ON -> "Control-IQ on"
                EndedBy.WEARER, EndedBy.FINISHED -> "Ended"
            } to round.ending.at
        }
    }

    /** Null while the round runs, and for one that went before it had begun to measure. */
    private fun report(n: Night, round: Round): OvernightReport? {
        if (round.ending == null || n.goneAt != null) return null
        // The pump's history is still to be read.
        val found = n.found ?: return OvernightReport(ready = false)
        val spoiled = found.spoiled ?: round.verdict?.takeIf { it != Verdict.Counted }
        return OvernightReport(
            ready = true,
            measured = found.reading?.let { MeasuredNight(OvernightBasal.reading(it, outside.pumpClock().zone)!!, it.hours!!.roundToInt()) },
            spoiled = spoiled?.let { v -> reason(round, v).let { (why, at) -> SpoiledNight(why, at?.toEpochMilli()) } },
            shown = n.reportShown,
            answered = round.verdict != null,
        )
    }

    // What is shown

    private suspend fun show() {
        val n = night
        val now = clock()
        val round = round()
        val shown = n?.takeIf { !it.backOn && !it.onlyWatched && !awaitsAnswer(it, now) }?.let { nightNow(it, round, now) }
        var offered = false
        attempt { offered = offered(now) }
        state = state.copy(asksAtBedtime = asks, offered = offered, round = shown, report = if (n != null && round != null) report(n, round) else null)
        notify(shown, now)
        notifyOffer(offered, now)
        wakeAt(night, shown, offered, now)
    }

    private fun nightNow(n: Night, round: Round?, now: Instant): OvernightNow {
        val controlIq = when (controlIq.status().state) {
            ControlIqWatch.State.ON -> ControlIq.On
            ControlIqWatch.State.OFF -> ControlIq.Off
            ControlIqWatch.State.UNKNOWN -> ControlIq.Unknown
        }
        val step = if (n.goneAt != null || round?.ending != null) OvernightStep.ControlIqOn else if (round == null) OvernightStep.ControlIqOff else OvernightStep.Morning
        val from = round?.takeIf { step == OvernightStep.Morning }?.let { maxOf(n.midnight, it.startedAt) }
        return OvernightNow(
            step, controlIq,
            hours = from?.let { Duration.between(it, now).toHours().toInt().coerceAtLeast(0) to OvernightBasal.hours(Duration.between(it, n.morning)).roundToInt() },
            drift = from?.let { OvernightBasal.driftSoFar(points, it) }?.roundToInt(),
            notificationsOff = !notificationsOn(),
        )
    }

    // The notifications

    private fun notify(r: OvernightNow?, now: Instant) {
        val nm = NotificationManagerCompat.from(context)
        val n = night
        if (n == null || r == null) {
            posted = null
            return nm.cancel(ROUND_NOTIFICATION)
        }
        if (r.notificationsOff) {
            // What it would have said, it says once they are on again.
            posted = null
            return
        }
        val alert = when (r.step) {
            OvernightStep.ControlIqOff -> !n.offAlerted
            OvernightStep.Morning -> false
            OvernightStep.ControlIqOn -> aloud && !n.dismissed && (n.onAlertedAt == null || Duration.between(n.onAlertedAt, now).abs() >= ON_AGAIN_AFTER)
        }
        val saying = listOf(r.says, r.title, r.warning)
        if (!alert && saying == posted) return
        val posting = post(
            ROUND_NOTIFICATION, r.says, listOfNotNull(r.title, r.warning.takeIf { r.step != OvernightStep.ControlIqOff }), alert, open(OPEN_APP), Actions.SWIPED,
            if (r.step == OvernightStep.ControlIqOn) listOf("Dismiss" to action(Actions.DISMISS)) else emptyList(),
        )
        if (!posting) return
        posted = saying
        if (alert) keep(if (r.step == OvernightStep.ControlIqOff) n.copy(offAlerted = true) else n.copy(onAlertedAt = now))
    }

    /** "Test tonight". It alerts once a night, and comes back silently. */
    private fun notifyOffer(offered: Boolean, now: Instant) {
        val newest = if (offered) outside.app.feed.latest() else null
        val evening = tonight(now)?.evening?.toString()
        if (newest == null || evening == null) {
            offerPosted = null
            return NotificationManagerCompat.from(context).cancel(OFFER_NOTIFICATION)
        }
        val saying = listOf(OVERNIGHT_BASAL, "${newest.mgdl} · On board ${InTheWay.onBoard(outside.app.onBoard() ?: return).value}", "Control-IQ off overnight")
        val alert = prefs.getString(ALERTED, null) != evening
        if (!alert && saying == offerPosted) return
        val posting = post(OFFER_NOTIFICATION, "Test tonight", saying, alert, open(OPEN_APP), Actions.OFFER_SWIPED, listOf("Start" to open(START), "Dismiss" to action(Actions.NOT_TONIGHT)))
        if (!posting) return
        offerPosted = saying
        if (alert) prefs.edit().putString(ALERTED, evening).apply()
    }

    private fun post(id: Int, title: String, lines: List<String>, alert: Boolean, tap: PendingIntent, swiped: String, buttons: List<Pair<String, PendingIntent>>): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        channel()
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.harmonic_mark)
            .setContentTitle(title)
            .setContentText(lines.joinToString(" · "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
            .setOnlyAlertOnce(!alert)
            .setSilent(!alert)
            .setOngoing(id == ROUND_NOTIFICATION)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(false)
            .setContentIntent(tap)
            .setDeleteIntent(action(swiped))
            .apply { buttons.forEach { (name, does) -> addAction(0, name, does) } }
            .build()
        NotificationManagerCompat.from(context).notify(id, n)
        return true
    }

    private fun open(what: String) = PendingIntent.getActivity(
        context, what.hashCode(),
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)?.apply { if (what == START) putExtra(START, true) } ?: Intent(),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(what: String) = PendingIntent.getBroadcast(
        context, what.hashCode(), Intent(context, Actions::class.java).setAction(what), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun channel() = context.getSystemService(NotificationManager::class.java)
        .createNotificationChannel(NotificationChannel(CHANNEL, "Rounds", NotificationManager.IMPORTANCE_HIGH))

    /** Wakes the phone for the next thing that comes by the clock alone, which a sleeping phone would let pass. */
    private fun wakeAt(n: Night?, r: OvernightNow?, offered: Boolean, now: Instant) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val round = when {
            n == null -> null
            awaitsAnswer(n, now) -> n.askedAt!! + ANSWER_WITHIN
            n.onlyWatched -> n.goneAt!! + WATCHED_FOR
            r == null -> null
            r.step == OvernightStep.ControlIqOff -> n.lastStart
            r.step == OvernightStep.Morning -> n.morning
            // One that is due has just alerted, or waits for notifications to be on again: the next comes after it either way.
            else -> if (!aloud || n.dismissed) null else ((n.onAlertedAt ?: now) + ON_AGAIN_AFTER).takeIf { it > now } ?: (now + ON_AGAIN_AFTER)
        }
        val bedtime = if (!asks) null else tonight(now)?.let { t ->
            if (offered) t.closes + Duration.ofSeconds(1) else t.opens.takeIf { it > now } ?: tonight(now + Duration.ofDays(1))?.opens
        }
        val at = listOfNotNull(round, bedtime).filter { it > now }.minOrNull()
        val wake = action(Actions.LOOK)
        if (at == null) alarms.cancel(wake)
        else if (Glucose.exactAlarmsAllowed(context)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), wake)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), wake)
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
        file.parentFile?.mkdirs()
        // Whole or not at all: the new one takes the old one's place once it is on the disk.
        val whole = File(file.path + ".new")
        whole.outputStream().use { it.write(json(next).toString().toByteArray()); it.fd.sync() }
        check(whole.renameTo(file)) { "the night was not kept" }
    }

    private fun json(n: Night) = JSONObject().put("startedAt", n.startedAt.toEpochMilli()).put("midnight", n.midnight.toEpochMilli()).put("morning", n.morning.toEpochMilli())
        .put("offAlerted", n.offAlerted).putOpt("roundId", n.roundId).putOpt("goneAt", n.goneAt?.toEpochMilli()).putOpt("askedAt", n.askedAt?.toEpochMilli())
        .put("byHim", n.byHim).put("awake", n.awake).put("saidOn", n.saidOn).put("stands", n.stands)
        .putOpt("found", n.found?.let { f ->
            JSONObject().putOpt("reading", f.reading?.let(TuningFile::reading))
                .putOpt("spoiledBy", (f.spoiled as? Verdict.Spoiled)?.by?.name).putOpt("nightSpoiledBy", (f.spoiled as? Verdict.NightSpoiled)?.by?.name)
        })
        .putOpt("onAlertedAt", n.onAlertedAt?.toEpochMilli()).put("dismissed", n.dismissed).put("reportShown", n.reportShown).put("backOn", n.backOn)

    private fun read(): Night? = if (!file.exists()) lost() else file.let { f ->
        runCatching {
            val o = JSONObject(f.readText())
            fun time(name: String) = if (o.has(name)) Instant.ofEpochMilli(o.getLong(name)) else null
            Night(
                time("startedAt")!!, time("midnight")!!, time("morning")!!, o.getBoolean("offAlerted"), o.optString("roundId").ifEmpty { null }, time("goneAt"), time("askedAt"),
                o.getBoolean("byHim"), o.getBoolean("awake"), o.getBoolean("saidOn"), o.getBoolean("stands"),
                o.optJSONObject("found")?.let { found ->
                    Found(
                        found.optJSONObject("reading")?.let(TuningFile::reading),
                        found.optString("spoiledBy").ifEmpty { null }?.let { Verdict.Spoiled(SpoiledBy.valueOf(it)) }
                            ?: found.optString("nightSpoiledBy").ifEmpty { null }?.let { Verdict.NightSpoiled(NightSpoiledBy.valueOf(it)) },
                    )
                },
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
            val clock = outside.pumpClock()
            val that = OvernightBasal.night(r.since, LocalDateTime.ofInstant(r.since + (clock.aheadOfPhone(r.since) ?: Duration.ZERO), clock.zone), emptyList())
            Night(r.since, that.midnight, that.morning, offAlerted = true, roundId = r.id)
        }

    companion object {
        /** On the intent that opens the app with the start panel up. */
        const val START = "com.harmonichq.android.night.START"
        private const val OPEN_APP = "com.harmonichq.android.night.OPEN"

        /** As on Now: no reading for this long is none. */
        private val NO_READING_AFTER: Duration = Duration.ofMinutes(30)
        /** Turn Control-IQ on alerts again after this. */
        private val ON_AGAIN_AFTER: Duration = Duration.ofMinutes(15)
        /** How long the pump has to answer before a night that went says to turn Control-IQ on. */
        private val ANSWER_WITHIN: Duration = Duration.ofSeconds(10)
        /** How long after a night went with Control-IQ on it is still looked at. */
        private val WATCHED_FOR: Duration = Duration.ofMinutes(30)
        /** He is awake this long after the app was on screen. */
        private val AWAKE_FOR: Duration = Duration.ofMinutes(15)
        /** What the pump said stands this long. */
        private val GOOD_FOR: Duration = Duration.ofMinutes(11)
        private const val LOOK_EVERY_MS = 30_000L
        private const val CHANNEL = "harmonic-rounds"
        private const val ROUND_NOTIFICATION = 5305
        private const val OFFER_NOTIFICATION = 5306

        /** Tuning's preferences: his switch, and the nights the offer has alerted on and was turned down on, by the evening's date. */
        private const val PREFS = "harmonic-tuning"
        private const val ASKS = "ask at bedtime"
        private const val ALERTED = "bedtime alerted"
        private const val OVER = "bedtime over"

        fun file(context: Context) = File(context.filesDir, "harmonic-tuning/night.json")

        private var instance: OvernightBasalRound? = null

        /** The process's one. */
        @Synchronized
        fun of(context: Context): OvernightBasalRound = instance ?: context.applicationContext.let { app ->
            OvernightBasalRound(app, TuningRounds.of(app), ControlIqWatch.of(app), pump(app, Instant::now, BolusPump::send), sources(app), Instant::now)
        }.also { instance = it }

        internal fun pump(app: Context, clock: () -> Instant, send: (Message) -> Unit) =
            BedtimePump(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE), clock, { HarmonicData.pumpClock(app).instant(it) }, send)

        /** The app's own. */
        internal fun sources(app: Context) = Sources(
            app = CarbRiseTest.sources(app),
            pumpClock = { HarmonicData.pumpClock(app) },
            onScreen = HarmonicData.onScreen,
            preBolusPending = { runCatching { PreBolusRecord.pending(app, System.currentTimeMillis()) != null }.getOrNull() },
            delivered = { SuggestionRecord.delivered(app).map { (sent, _) -> Instant.ofEpochMilli(sent) } },
            otherRound = { CarbRiseTest.of(app).let { !it.state.startable || it.pausesBoluses } },
            basal = { from, until -> basal(app, from, until) },
            correctionFactor = { at -> correctionFactor(app, at) },
        )

        /** The connected pump's basal records over that time, and the one in force as it began. */
        private suspend fun records(app: Context, from: Instant) =
            HistoryLogDatabase.getDatabase(app).historyLogDao()
                .getItemsForTypesSince(Prefs(app).currentPumpSid(), listOf(BASAL), (from - Duration.ofHours(24)).epochSecond - Dates.JANUARY_1_2008_UNIX_EPOCH).first()

        private fun basal(app: Context, from: Instant, until: Instant): List<OvernightBasal.Basal> {
            val items = runBlocking { records(app, from) }
            val all = items.zip(HarmonicData.pumpClock(app).inSequence(items.map { it.pumpTimeSec }, Instant.now())).mapNotNull { (item, dated) ->
                val log = item.parse() as? BasalDeliveryHistoryLog ?: return@mapNotNull null
                OvernightBasal.Basal(
                    dated?.at ?: return@mapNotNull null, log.profileBasalRate / 1000.0,
                    temporary = log.commandedRateSource in TEMPORARY, stopped = log.commandedRateSource == SUSPENDED || log.commandedRate == 0 && log.profileBasalRate > 0,
                    suspended = log.commandedRateSource == SUSPENDED,
                )
            }
            return listOfNotNull(all.lastOrNull { it.at <= from }) + all.filter { it.at > from && it.at <= until }
        }

        private fun correctionFactor(app: Context, at: Instant): Double? {
            val profile = AdvisorHistory.profile(app)?.profile
            val clock = HarmonicData.pumpClock(app)
            val measured = CorrectionFactorEstimate.of(TuningRounds.of(app).record.value.readings(TuningSetting.CORRECTION_FACTOR)) { then ->
                with(AdvisorHistory) { profile?.carbRatioAt(then, clock, Instant.now()) }
            }
            return (measured?.estimate?.value ?: profile?.let { p ->
                clock.aheadOfPhone(Instant.now())?.let { ahead -> at.atZone(clock.zone).let { p.onPhoneClock(ahead).segmentAt(it.hour * 60 + it.minute)?.isf } }
            })?.takeIf { it.isFinite() && it > 0 }
        }

        private const val BASAL = 279

        /** What the pump says drives the basal: 0 suspended, 1 the profile, 2 a temporary rate, 3 Control-IQ, 4 Control-IQ over a temporary rate. */
        private const val SUSPENDED = 0
        private val TEMPORARY = setOf(2, 4)
    }
}
