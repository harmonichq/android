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
import com.harmonichq.bolus.HarmonicBolus
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.PreBolusRecord
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.Glucose
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.suggestions.SuggestionInputs
import com.harmonichq.ui.now.LOW_UNDER
import com.harmonichq.ui.tuning.ControlIq
import com.harmonichq.ui.tuning.InTheWay
import com.harmonichq.ui.tuning.Measured
import com.harmonichq.ui.tuning.RoundLink
import com.harmonichq.ui.tuning.RoundNow
import com.harmonichq.ui.tuning.RoundReport
import com.harmonichq.ui.tuning.RoundState
import com.harmonichq.ui.tuning.RoundStep
import com.harmonichq.ui.tuning.Spoiled
import com.harmonichq.ui.tuning.StartCheck
import com.jwoglom.controlx2.R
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
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * The carb-rise test (#221, docs/design/tuning.md, docs/adr/adr-221-carb-rise-test.md): its five steps, its
 * notification and its report. [TuningRounds] keeps the round and says what ended it; [CarbRise] has the numbers.
 *
 * Each [look] works out where the test is from what lasts: the readings, the round, and [file], which has
 * what neither of them knows. So it goes on where it was after the app or the phone restarts. Step 1 comes
 * before [TuningRounds] can start a round, because Control-IQ is still on, and is kept here alone.
 *
 * It sends the pump nothing but the question whether Control-IQ is on. Until the test has ended and the pump says Control-IQ is on, [pausesBoluses].
 */
class CarbRiseTest internal constructor(
    private val context: Context,
    private val rounds: TuningRounds,
    private val controlIq: ControlIqWatch,
    private val outside: Sources,
    private val clock: () -> Instant,
) : RoundLink {
    /** What else the steps go by: the app's own, or a test's. */
    internal class Sources(
        val feed: GlucoseFeed,
        val connected: () -> Boolean,
        /** A bolus is running, or has no answer. */
        val bolusUnderWay: () -> Boolean,
        /** The carbs asked for now, grams, whether or not their card is up; 0 for none. */
        val carbsAsked: () -> Int,
        /** Carbs needed's card, or a pending pre-bolus's, has the round's place on Now. */
        val placeTaken: () -> Boolean,
        /** The pump's On board, units, as it last said; null when it has not lately. */
        val onBoard: () -> Double?,
        /** The history suggestions are worked out from: carbs eaten, and the pump's profile. Null when it cannot be read. */
        val history: (Instant) -> SuggestionInputs?,
        /** The newest carbs logged on the watch, which that history lacks. */
        val watchCarbs: () -> Instant?,
        /** Ends the suggested bolus that is live. */
        val endSuggestion: () -> Unit,
        /** The ± of a correction factor these readings give, %; null for none. */
        val plusMinus: (List<Reading>) -> Int?,
    )

    /**
     * What the readings and the round do not say. [roundId] is null at step 1. [endedAt] is an ending there, which leaves
     * no round. [step] is the last it was at before it ended. [waitingSince] is when step 2 began; [saidEatAt]
     * is the reading at which the round first said eat, [eatAlertedAt] the last time that alerted, and [riseAt] when glucose began to rise
     * after it. [carbRatio] is the one programmed when he ate. [notFlat] is a Done at step 2, which ends and spoils it. [onAlertedAt] is the last alert to turn Control-IQ on,
     * [dismissed] that there are to be no more. [backOn] once it has ended and the pump said on.
     */
    private data class Test(
        val startedAt: Instant,
        val grams: Int,
        val roundId: String? = null,
        val endedAt: Instant? = null,
        val step: RoundStep = RoundStep.ControlIqOff,
        val waitingSince: Instant? = null,
        val saidEatAt: Instant? = null,
        val eatAlertedAt: Instant? = null,
        val riseAt: Instant? = null,
        val carbRatio: Double? = null,
        val notFlat: Boolean = false,
        val onAlertedAt: Instant? = null,
        val dismissed: Boolean = false,
        /** The other asks that have alerted. */
        val alerted: Set<Ask> = emptySet(),
        val undo: Boolean = false,
        val reportShown: Boolean = false,
        val backOn: Boolean = false,
    )

    private enum class Ask { CONTROL_IQ_OFF, ATE, NOT_TODAY }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Mutex()
    private val file = file(context)
    private var loaded = false
    private var test: Test? = null
        get() { if (!loaded) { field = read(); loaded = true }; return field }

    private var logging = false
    private var notLogged = false

    /** What the notification last said, so that it is posted only for something new. */
    private var posted: List<Any?>? = null

    override var state by mutableStateOf(RoundState())
        private set

    /** No bolus is suggested: from Start until the test has ended and the pump says Control-IQ is on. */
    val pausesBoluses: Boolean get() = synchronized(file) { test?.backOn == false }

    /** Looks at the test whenever something may have moved it on, for as long as CommService runs. */
    suspend fun follow() = withContext(Dispatchers.Main.immediate) {
        val ticks = flow { while (true) { emit(Unit); delay(LOOK_EVERY_MS) } }
        merge(ticks, outside.feed.changes.map { }, rounds.record.map { }, said.receiveAsFlow()).conflate().collect { attempt { look() } }
    }

    private val said = Channel<Unit>(Channel.CONFLATED)

    /** Every pump message, on the pump thread, after [ControlIqWatch] and [TuningRounds] have had it. */
    fun onPumpMessage(message: Message) {
        if (message is ControlIQInfoAbstractResponse || message is CurrentBolusStatusResponse) said.trySend(Unit)
    }

    /** Works out where the test is now, and shows it. */
    suspend fun look() = lock.withLock { step(); show() }

    // What he does

    override suspend fun check() = lock.withLock { state = state.copy(check = startCheck()) }

    override suspend fun start(grams: Int): Boolean = lock.withLock {
        val check = startCheck()
        state = state.copy(check = check)
        if (test != null || rounds.record.value.running != null || check.inTheWay != null || check.onBoard == null) return@withLock false
        keep(Test(Instant.ofEpochMilli(clock().toEpochMilli()), grams))
        outside.endSuggestion()
        step(); show()
        true
    }

    override fun end() = act {
        val t = test ?: return@act
        if (t.roundId == null) endAtStepOne(t) else rounds.end()
    }

    override fun done() {
        scope.launch { attempt { logOwnCarbs() } }
    }

    /** Done, on the card or the notification. It logs once: only while the card has it. */
    internal suspend fun logOwnCarbs() {
        lock.withLock {
            step(); show()
            if (state.round?.canLog != true) return
            val t = test!!
            logging = true; notLogged = false
            show()
            try {
                // Kept first: carbs in the log with this unsaid would let the test go on.
                val notFlat = t.step == RoundStep.Flat
                keep(t.copy(notFlat = notFlat))
                if (rounds.logCarbs(t.grams.toDouble(), t.riseAt) == TuningRounds.Eaten.LOGGED) keep(t.copy(undo = true, notFlat = notFlat))
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Timber.e(e, "CarbRiseTest: the test's carbs were not logged")
                notLogged = true
            } finally {
                logging = false
            }
            step(); show()
        }
    }

    override fun undo() = act {
        if (state.round?.undo != true) return@act
        rounds.takeOutCarbs()
        test?.let { keep(it.copy(undo = false, carbRatio = null)) }
    }

    override fun undoOver() = act { test?.let { keep(it.copy(undo = false)) } }

    override fun reportShown() = act { test?.let { keep(it.copy(reportShown = true)) } }

    override fun save(otherCarbs: Boolean?) = act {
        val round = round() ?: return@act
        val report = report(round) ?: return@act
        if (!report.ready || report.answered || report.spoiled == null && otherCarbs == null) return@act
        val verdict = spoiledBy(round)?.let { Verdict.Spoiled(it) } ?: if (otherCarbs == true) Verdict.Spoiled(SpoiledBy.OTHER_CARBS) else Verdict.Counted
        rounds.judge(round.id, verdict, if (verdict == Verdict.Counted) listOfNotNull(reading(round)) else emptyList())
    }

    internal suspend fun dismiss() = lock.withLock {
        test?.takeIf { state.round?.step == RoundStep.ControlIqOn }?.let { keep(it.copy(dismissed = true)) }
        step(); show()
    }

    /** The notification was swiped away: it is posted again, silently. */
    internal suspend fun swiped() = lock.withLock { posted = null; step(); show() }

    private fun act(what: suspend () -> Unit) {
        scope.launch { attempt { lock.withLock { what(); step(); show() } } }
    }

    private suspend fun attempt(what: suspend () -> Unit) = try {
        what()
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        Timber.e(e, "CarbRiseTest: not looked at")
    }

    // Starting

    private suspend fun startCheck(): StartCheck {
        val now = clock()
        val onBoard = outside.onBoard()
        val newest = withContext(Dispatchers.IO) { outside.feed.latest() }
        val age = newest?.let { Duration.between(Instant.ofEpochMilli(it.timeMs), now) }
        val asked = outside.carbsAsked()
        val inTheWay = when {
            asked > 0 -> InTheWay.carbsNeeded(asked)
            newest == null || age!! > NO_READING_AFTER -> InTheWay.NoReading
            newest.isLow -> InTheWay.bloodSugar(newest.mgdl)
            age > CarbRise.GAP -> InTheWay.OldReading
            !outside.connected() -> InTheWay.PumpNotConnected
            outside.bolusUnderWay() -> InTheWay.BolusRunning
            onBoard != null && onBoard > CarbRise.MAX_ON_BOARD -> InTheWay.onBoard(onBoard)
            !notificationsOn() -> InTheWay.NotificationsOff
            else -> lastCarbsInTheWay(now)
        }
        return StartCheck(onBoard, inTheWay)
    }

    private suspend fun lastCarbsInTheWay(now: Instant): InTheWay? {
        val history = withContext(Dispatchers.IO) { outside.history(now) } ?: return InTheWay.NoLastCarbs
        val last = (history.carbs.filter { it.grams > 0 && it.time <= now }.map { it.time } + listOfNotNull(outside.watchCarbs())).maxOrNull() ?: return null
        return Duration.between(last, now).takeIf { it < CarbRise.CARBS_GONE_AFTER }?.let { InTheWay.lastCarbs(it.toMinutes().coerceAtLeast(0)) }
    }

    /** The app's notifications, and the Rounds channel. */
    private fun notificationsOn(): Boolean {
        channel()
        return NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private val com.harmonichq.glucose.GlucoseReading.isLow get() = mgdl?.let { it < LOW_UNDER } ?: (bound == Bound.BELOW)

    // The steps

    private fun round(): Round? = test?.roundId?.let { id -> rounds.record.value.rounds.firstOrNull { it.id == id } }

    /** What the last look saw, for [show]. */
    private var points = emptyList<CarbRise.Point>()

    /** Moves the test on as far as it goes now. */
    private suspend fun step() {
        var t = test ?: return
        val now = clock()
        if (t.roundId == null && t.endedAt == null) {
            // Started just before the app stopped, and not kept here.
            val mine = rounds.record.value.rounds.lastOrNull { it.kind == RoundKind.CARB_RISE_TEST && it.since == t.startedAt }
            when {
                mine != null -> t = t.copy(roundId = mine.id, step = RoundStep.Flat)
                rounds.firstSince(t.startedAt) != null -> { endAtStepOne(t); t = test!! }
                controlIq.status().state == ControlIqWatch.State.OFF -> {
                    val started = rounds.start(RoundKind.CARB_RISE_TEST, since = t.startedAt) as? TuningRounds.Start.Started ?: return
                    t = t.copy(roundId = started.round.id, step = RoundStep.Flat)
                }
                else -> return
            }
            keep(t)
        }
        var round = round()
        if (round != null) {
            points = withContext(Dispatchers.IO) { outside.feed.since(round!!.startedAt.toEpochMilli()) }.map(::point)
            round.ownCarbs.firstOrNull()?.takeIf { !round!!.settled }?.let { carbs ->
                (if (t.notFlat) carbs.at else CarbRise.finished(points, carbs.at, now))?.takeIf { round!!.ending == null || it < round!!.ending!!.at }?.let { rounds.finish(round!!.id, it) }
                round = round()
            }
            if (round!!.ending == null) t = running(t, round!!, now)
            if (t.carbRatio == null) round!!.ownCarbs.firstOrNull()?.let { t = t.copy(carbRatio = carbRatioAt(it.at)) }
        }
        if (round?.ending != null || t.endedAt != null) {
            t = t.copy(undo = false)
            if (controlIq.status().state == ControlIqWatch.State.ON) t = t.copy(backOn = true)
            if (t.backOn && (round == null || round!!.verdict != null || endedAsItStarted(round!!))) return keep(null)
        }
        keep(t)
    }

    /** Steps 2, 3 and 4. */
    private fun running(t: Test, round: Round, now: Instant): Test {
        if (round.ownCarbs.isNotEmpty()) return t.copy(step = RoundStep.Level, waitingSince = null)
        val riseAt = t.riseAt ?: t.saidEatAt?.let { said -> CarbRise.riseBegan(points.filter { it.at >= said }) }
        val newest = points.lastOrNull()
        val flat = CarbRise.flatSince(points, now)
        val safe = newest != null && newest.at + CarbRise.GAP >= now && (newest.mgdl ?: Double.MAX_VALUE) >= LOW_UNDER && !CarbRise.isFalling(points) &&
            outside.carbsAsked() == 0 && outside.connected() && controlIq.status().state == ControlIqWatch.State.OFF && !outside.bolusUnderWay()
        val flatEnough = flat != null && CarbRise.minutes(flat, newest!!.at) >= CarbRise.FLAT_FOR.toMinutes()
        return if (riseAt != null || safe && (t.step != RoundStep.Flat || flatEnough)) {
            t.copy(step = RoundStep.Eat, riseAt = riseAt, saidEatAt = t.saidEatAt ?: newest!!.at, waitingSince = null)
        } else {
            t.copy(step = RoundStep.Flat, waitingSince = t.waitingSince ?: now)
        }
    }

    /** Any ending before Control-IQ was off. The pump is asked afresh: he may have turned it off since it last said. */
    private suspend fun endAtStepOne(t: Test) {
        keep(t.copy(endedAt = clock()))
        controlIq.askAgain()
        scope.launch { delay(ANSWER_WITHIN.toMillis()); attempt { look() } }
    }

    /** It was over before Control-IQ went off, though that came to light only later. */
    private fun endedAsItStarted(round: Round) = round.ending!!.at <= round.startedAt

    private fun point(r: com.harmonichq.glucose.GlucoseReading) =
        CarbRise.Point(Instant.ofEpochMilli(r.timeMs), r.mgdl?.toDouble() ?: if (r.bound == Bound.BELOW) Bound.LOW_LIMIT - 1.0 else null)

    private suspend fun carbRatioAt(at: Instant): Double? = withContext(Dispatchers.IO) { outside.history(at) }?.profile
        ?.segmentAt(at.atZone(ZoneId.systemDefault()).let { it.hour * 60 + it.minute })?.carbRatio?.takeIf { it.isFinite() && it > 0 }

    // The report

    private fun outcome(round: Round) = CarbRise.outcome(points, round.ownCarbs.first().at, round.ending!!.at)

    /** For a round that is settled. */
    private fun spoiledBy(round: Round): SpoiledBy? = when {
        round.ending!!.by != EndedBy.FINISHED -> SpoiledBy.ENDED_TOO_SOON
        test!!.notFlat && round.ownCarbs.isNotEmpty() -> SpoiledBy.NOT_LEVEL
        !round.unconfirmed.isNullOrEmpty() -> SpoiledBy.CONTROL_IQ_UNCONFIRMED
        !round.missing.isNullOrEmpty() -> SpoiledBy.HISTORY_MISSING
        round.ownCarbs.isEmpty() -> SpoiledBy.CARBS_NOT_LOGGED
        else -> when (outcome(round)) {
            is CarbRise.Outcome.Rise -> null
            CarbRise.Outcome.NotLevel -> SpoiledBy.NOT_LEVEL
            CarbRise.Outcome.NoReading -> SpoiledBy.NO_READING
        }
    }

    private fun reason(round: Round, by: SpoiledBy): Pair<String, Instant?> = when (by) {
        SpoiledBy.ENDED_TOO_SOON -> when (round.ending!!.by) {
            EndedBy.BOLUS, EndedBy.AUTOMATIC_BOLUS -> "Bolus"
            EndedBy.CARBS, EndedBy.RESCUE_CARBS -> "Carbs"
            EndedBy.CONTROL_IQ_ON -> "Control-IQ on"
            EndedBy.WEARER, EndedBy.FINISHED -> "Ended"
        } to round.ending.at
        SpoiledBy.CONTROL_IQ_UNCONFIRMED -> "Control-IQ unknown" to round.unconfirmed!!.first().from
        SpoiledBy.HISTORY_MISSING -> "No history" to round.missing!!.first().from
        SpoiledBy.CARBS_NOT_LOGGED -> "Not logged" to null
        SpoiledBy.OTHER_CARBS -> "Other carbs" to null
        SpoiledBy.NOT_LEVEL -> "Not level" to round.ending!!.at
        SpoiledBy.NO_READING -> "No reading" to round.ending!!.at
    }

    /** What a round that counts gives: how far one gram raised glucose. That times the carb ratio programmed then, kept with it, is the correction factor (ADR 228). */
    private fun reading(round: Round): Reading? {
        val carbs = round.ownCarbs.first()
        val perGram = ((outcome(round) as? CarbRise.Outcome.Rise)?.mgdl ?: return null) / carbs.grams
        val ratio = test?.carbRatio ?: return null
        return Reading(ReadingSource.CARB_RISE_TEST, TuningSetting.CORRECTION_FACTOR, perGram, ReadingUnit.MGDL_PER_GRAM, FULL, carbs.at, carbRatio = ratio)
    }

    /** Null while the round runs, and for one that ended as it started. */
    private fun report(round: Round): RoundReport? {
        val t = test ?: return null
        if (round.ending == null || endedAsItStarted(round)) return null
        val verdict = round.verdict
        val by = if (!round.settled) null else (verdict as? Verdict.Spoiled)?.by ?: spoiledBy(round)
        val mine = if (round.settled && by == null) reading(round) else null
        // Its history is still to be read, or the carb ratio.
        if (!round.settled || by == null && mine == null) return RoundReport(ready = false)
        val others = rounds.record.value.readings(TuningSetting.CORRECTION_FACTOR).filter { it.counted && it.roundId != round.id }
        return RoundReport(
            ready = true,
            measured = mine?.let { Measured((it.value * round.ownCarbs.first().grams).roundToInt(), it.value, (it.value * it.carbRatio!!).roundToInt()) },
            spoiled = by?.let { b -> reason(round, b).let { (why, at) -> Spoiled(why, at?.toEpochMilli(), if (b == SpoiledBy.NOT_LEVEL && t.notFlat) RoundStep.Flat else t.step) } },
            before = outside.plusMinus(others),
            after = mine?.let { outside.plusMinus(others + it) },
            shown = t.reportShown,
            answered = verdict != null,
        )
    }

    // What is shown

    private fun show() {
        val t = test
        val now = clock()
        val round = round()
        val shown = t?.takeIf { !it.backOn && !awaitsAnswer(it, now) }?.let { roundNow(it, round, now) }
        state = state.copy(round = shown, report = round?.let(::report))
        notify(t, shown, now)
        wakeAt(t, shown, round, now)
    }

    /** Ended at step 1, and the pump has a moment to say what Control-IQ is. */
    private fun awaitsAnswer(t: Test, now: Instant) =
        t.endedAt != null && now < t.endedAt + ANSWER_WITHIN && controlIq.status().state == ControlIqWatch.State.UNKNOWN

    private fun roundNow(t: Test, round: Round?, now: Instant): RoundNow {
        val controlIq = when (controlIq.status().state) {
            ControlIqWatch.State.ON -> ControlIq.On
            ControlIqWatch.State.OFF -> ControlIq.Off
            ControlIqWatch.State.UNKNOWN -> ControlIq.Unknown
        }
        val step = if (t.endedAt != null || round?.ending != null) RoundStep.ControlIqOn else t.step
        val eaten = round?.ownCarbs?.firstOrNull()
        return RoundNow(
            step, t.grams, controlIq,
            flatMinutes = CarbRise.flatSince(points, now)?.takeIf { step == RoundStep.Flat || step == RoundStep.Eat }?.let { CarbRise.minutes(it, points.last().at) } ?: 0,
            notToday = step == RoundStep.Flat && t.waitingSince != null && now >= t.waitingSince + CarbRise.NOT_TODAY_AFTER,
            risen = step == RoundStep.Eat && t.riseAt != null,
            sinceCarbs = eaten?.takeIf { step == RoundStep.Level }?.let { Duration.between(it.at, now).toMinutes().toInt().coerceAtLeast(0) } ?: 0,
            rise = eaten?.takeIf { step == RoundStep.Level }?.let { CarbRise.riseSoFar(points, it.at) },
            canLog = !logging && !outside.placeTaken() && (step == RoundStep.Eat || step == RoundStep.Flat && t.saidEatAt != null),
            logging = logging,
            notLogged = notLogged && (step == RoundStep.Eat || step == RoundStep.Flat),
            undo = step == RoundStep.Level && t.undo,
            notificationsOff = !notificationsOn(),
        )
    }

    // The notification

    private fun notify(t: Test?, r: RoundNow?, now: Instant) {
        val nm = NotificationManagerCompat.from(context)
        if (t == null || r == null) {
            posted = null
            return nm.cancel(NOTIFICATION_ID)
        }
        if (r.notificationsOff) {
            // What it would have said, it says once they are on again.
            posted = null
            return
        }
        val line = outside.placeTaken()
        val (alert, then) = alerting(t, r, now, line)
        val title = if (line) r.title else r.says
        val text = if (line) r.lineSays.orEmpty() else listOfNotNull(r.title, r.warning).joinToString(" · ")
        val done = r.canLog && !line
        val saying = listOf(title, text, done, r.step)
        if (!alert && saying == posted) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        channel()
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.harmonic_mark)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(!alert)
            .setSilent(!alert)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(false)
            .setContentIntent(PendingIntent.getActivity(context, 0, context.packageManager.getLaunchIntentForPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE))
            .setDeleteIntent(action(Actions.SWIPED))
            .apply {
                if (done) addAction(0, "Done", action(Actions.DONE))
                if (r.step == RoundStep.ControlIqOn) addAction(0, "Dismiss", action(Actions.DISMISS))
            }
            .build()
        nm.notify(NOTIFICATION_ID, n)
        posted = saying
        if (alert) keep(then)
    }

    /** Whether this step alerts now, and the test with that noted. As one line on Now, only step 5 does. */
    private fun alerting(t: Test, r: RoundNow, now: Instant, line: Boolean): Pair<Boolean, Test> {
        fun once(ask: Ask) = (ask !in t.alerted && !line) to t.copy(alerted = t.alerted + ask)
        return when {
            r.step == RoundStep.ControlIqOff -> once(Ask.CONTROL_IQ_OFF)
            r.notToday -> once(Ask.NOT_TODAY)
            r.step == RoundStep.Eat && r.risen -> once(Ask.ATE)
            r.step == RoundStep.Eat -> {
                val flat = CarbRise.flatSince(points, now)
                (!line && (t.eatAlertedAt == null || flat != null && flat > t.eatAlertedAt)) to t.copy(eatAlertedAt = now)
            }
            r.step == RoundStep.ControlIqOn -> (!t.dismissed && (t.onAlertedAt == null || Duration.between(t.onAlertedAt, now).abs() >= ON_AGAIN_AFTER)) to t.copy(onAlertedAt = now)
            else -> false to t
        }
    }

    private fun action(what: String) = PendingIntent.getBroadcast(
        context, what.hashCode(), Intent(context, Actions::class.java).setAction(what), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun channel() = context.getSystemService(NotificationManager::class.java)
        .createNotificationChannel(NotificationChannel(CHANNEL, "Rounds", NotificationManager.IMPORTANCE_HIGH))

    /** Wakes the phone for the next thing that comes by the clock alone, which a sleeping phone would let pass. */
    private fun wakeAt(t: Test?, r: RoundNow?, round: Round?, now: Instant) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val at = when {
            t == null || r == null -> null
            r.step == RoundStep.ControlIqOn -> if (t.dismissed) null else (t.onAlertedAt ?: now) + ON_AGAIN_AFTER
            r.step == RoundStep.Flat && !r.notToday -> t.waitingSince?.plus(CarbRise.NOT_TODAY_AFTER)
            r.step == RoundStep.Level -> round?.ownCarbs?.firstOrNull()?.at?.plus(CarbRise.LATEST)
            else -> null
        }?.takeIf { it > now }
        val wake = action(Actions.LOOK)
        if (at == null) alarms.cancel(wake)
        else if (Glucose.exactAlarmsAllowed(context)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), wake)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), wake)
    }

    /** The notification's buttons and its swipe, and the alarm. */
    class Actions : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val pending = goAsync()
            val test = of(context)
            test.scope.launch {
                try {
                    test.attempt {
                        when (intent.action) {
                            DONE -> test.logOwnCarbs()
                            DISMISS -> test.dismiss()
                            SWIPED -> test.swiped()
                            LOOK -> test.look()
                        }
                    }
                } finally {
                    pending.finish()
                }
            }
        }

        companion object {
            const val DONE = "com.harmonichq.android.round.DONE"
            const val DISMISS = "com.harmonichq.android.round.DISMISS"
            const val SWIPED = "com.harmonichq.android.round.SWIPED"
            const val LOOK = "com.harmonichq.android.round.LOOK"
        }
    }

    // What lasts

    private fun keep(next: Test?) {
        if (next == test) return
        synchronized(file) { test = next }
        if (next == null) {
            points = emptyList()
            notLogged = false
            file.delete()
            return
        }
        file.parentFile?.mkdirs()
        // Whole or not at all: the new one takes the old one's place once it is on the disk.
        val whole = File(file.path + ".new")
        whole.outputStream().use { it.write(json(next).toString().toByteArray()); it.fd.sync() }
        check(whole.renameTo(file)) { "the test was not kept" }
    }

    private fun json(t: Test) = JSONObject().put("startedAt", t.startedAt.toEpochMilli()).put("grams", t.grams).putOpt("roundId", t.roundId)
        .putOpt("endedAt", t.endedAt?.toEpochMilli()).put("step", t.step.name).putOpt("waitingSince", t.waitingSince?.toEpochMilli())
        .putOpt("saidEatAt", t.saidEatAt?.toEpochMilli()).putOpt("eatAlertedAt", t.eatAlertedAt?.toEpochMilli()).putOpt("riseAt", t.riseAt?.toEpochMilli())
        .putOpt("carbRatio", t.carbRatio).put("notFlat", t.notFlat).putOpt("onAlertedAt", t.onAlertedAt?.toEpochMilli()).put("dismissed", t.dismissed)
        .put("alerted", JSONArray(t.alerted.map { it.name })).put("undo", t.undo).put("reportShown", t.reportShown).put("backOn", t.backOn)

    private fun read(): Test? = file.takeIf { it.exists() }?.let { f ->
        runCatching {
            val o = JSONObject(f.readText())
            fun time(name: String) = if (o.has(name)) Instant.ofEpochMilli(o.getLong(name)) else null
            Test(
                time("startedAt")!!, o.getInt("grams"), o.optString("roundId").ifEmpty { null }, time("endedAt"), RoundStep.valueOf(o.getString("step")),
                time("waitingSince"), time("saidEatAt"), time("eatAlertedAt"), time("riseAt"), o.optDouble("carbRatio").takeIf { it.isFinite() }, o.getBoolean("notFlat"),
                time("onAlertedAt"), o.getBoolean("dismissed"), o.getJSONArray("alerted").let { a -> (0 until a.length()).map { Ask.valueOf(a.getString(it)) }.toSet() },
                o.getBoolean("undo"), o.getBoolean("reportShown"), o.getBoolean("backOn"),
            )
        }.onFailure { Timber.e(it, "CarbRiseTest: the running test could not be read") }.getOrNull()
    }

    companion object {
        /** A clean round's weight. */
        private const val FULL = 1.0
        /** As on Now: no reading for this long is none. */
        private val NO_READING_AFTER: Duration = Duration.ofMinutes(30)
        /** Turn Control-IQ on alerts again after this. */
        private val ON_AGAIN_AFTER: Duration = Duration.ofMinutes(15)
        /** How long the pump has to answer before a test ended at step 1 says to turn Control-IQ on. */
        private val ANSWER_WITHIN: Duration = Duration.ofSeconds(10)
        /** The pump's On board stands this long: it is asked at each reading. */
        internal val ON_BOARD_GOOD_FOR: Duration = Duration.ofMinutes(11)
        private const val LOOK_EVERY_MS = 30_000L
        private const val CHANNEL = "harmonic-rounds"
        private const val NOTIFICATION_ID = 5304

        fun file(context: Context) = File(context.filesDir, "harmonic-tuning/test.json")

        private var instance: CarbRiseTest? = null

        /** The process's one. */
        @Synchronized
        fun of(context: Context): CarbRiseTest = instance ?: context.applicationContext.let { app ->
            CarbRiseTest(
                app, TuningRounds.of(app), ControlIqWatch.of(app),
                Sources(
                    feed = Glucose.feed(app),
                    connected = { com.harmonichq.bolus.ControlX2PumpLink.connected },
                    bolusUnderWay = { HarmonicSuggestions.bolusUnderWay(app) },
                    carbsAsked = { HarmonicSuggestions.carbsAsked },
                    placeTaken = {
                        HarmonicSuggestions.shownCarbs != null || runCatching { PreBolusRecord.pending(app, System.currentTimeMillis()) }.getOrNull() != null
                    },
                    onBoard = { HarmonicSuggestions.onBoardWithin(ON_BOARD_GOOD_FOR) },
                    history = { at -> AdvisorHistory.inputs(app, at, HarmonicSuggestions.settings(app).settings, HarmonicData.pumpClock(app)).getOrNull() },
                    watchCarbs = { HarmonicBolus.requests(app)?.loggedCarbs()?.maxOfOrNull { Instant.ofEpochSecond(it.time) } },
                    endSuggestion = { HarmonicSuggestions.roundStarted(app) },
                    // Each of these has its carb ratio with it.
                    plusMinus = { CorrectionFactorEstimate.of(it) { null }?.estimate?.margin?.roundToInt() },
                ),
                Instant::now,
            )
        }.also { instance = it }
    }
}
