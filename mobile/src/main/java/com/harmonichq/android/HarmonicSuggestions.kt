package com.harmonichq.android

import android.Manifest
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
import androidx.core.net.toUri
import org.json.JSONArray
import org.json.JSONObject
import com.harmonichq.data.PreBolusRecord
import com.harmonichq.data.SuggestionRecord
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.HarmonicBolus
import com.harmonichq.bolus.ControlX2PumpLink as BolusPump
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.SentExtended
import com.harmonichq.bolus.SuggestedBolus
import com.harmonichq.bolus.PumpLink
import com.harmonichq.data.HarmonicData
import com.harmonichq.glucose.Glucose as Feed
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.clock.PumpClock
import com.harmonichq.suggestions.BasalStop
import com.harmonichq.suggestions.CarbsAnswer
import com.harmonichq.suggestions.CarbsChange
import com.harmonichq.suggestions.CarbsLeft
import com.harmonichq.suggestions.CarbsLive
import com.harmonichq.suggestions.CarbsRequired
import com.harmonichq.suggestions.Change
import com.harmonichq.suggestions.Comparison
import com.harmonichq.suggestions.Decision
import com.harmonichq.suggestions.DecisionRecord
import com.harmonichq.suggestions.ForecastAnswer
import com.harmonichq.suggestions.ForecastSuggestion
import com.harmonichq.suggestions.InsulinLeft
import com.harmonichq.suggestions.LastBolus
import com.harmonichq.suggestions.Live
import com.harmonichq.suggestions.MissedBasal
import com.harmonichq.suggestions.Moment
import com.harmonichq.suggestions.PreBolusAim
import com.harmonichq.suggestions.PumpLog
import com.harmonichq.suggestions.PumpRecord
import com.harmonichq.suggestions.Reading
import com.harmonichq.suggestions.Standing
import com.harmonichq.suggestions.StopLog
import com.harmonichq.suggestions.SuggestionHistory
import com.harmonichq.suggestions.SuggestionInputs
import com.harmonichq.suggestions.Suggestions
import com.harmonichq.ui.now.CarbsNeeded
import com.harmonichq.ui.now.ForecastNow
import com.harmonichq.ui.now.PreBolus
import com.harmonichq.ui.now.Suggestion
import com.harmonichq.ui.now.mgdlText
import com.harmonichq.ui.settings.SuggestionSettings
import com.harmonichq.ui.settings.SuggestionsLink
import com.harmonichq.watch.HarmonicWatch
import com.harmonichq.watch.WatchLink
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.R
import com.jwoglom.controlx2.shared.util.SendType
import com.jwoglom.controlx2.util.AppVersionInfo
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.builders.ControlIQInfoRequestBuilder
import com.jwoglom.pumpx2.pump.messages.builders.LastBolusStatusRequestBuilder
import com.jwoglom.pumpx2.pump.messages.models.InsulinUnit
import com.jwoglom.pumpx2.pump.messages.models.MinsTime
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQIOBRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQSleepScheduleRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBolusStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HistoryLogStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HomeScreenMirrorRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.control.BolusPermissionResponse
import com.jwoglom.pumpx2.pump.messages.response.control.InitiateBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoAbstractResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQIOBResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQSleepScheduleResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HomeScreenMirrorResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusAbstractResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Suggested boluses on the phone, for as long as CommService runs: CommService starts it, hands it
 * every pump message, and stops it. At each new Dexcom reading it asks the pump whether Control-IQ's
 * Exercise is on, for its last bolus, its On board, its clock, whether a bolus is running and whether insulin is stopped, then works
 * Carbs needed and the bolus out from Harmonic's own forecast ([Suggestions] decides what that does). A bolus
 * starting, from any source, withdraws the live suggestion at once (issue #85), and its reading is
 * worked out again when the pump turns out to have rejected it ([historyStored], issue #177). Insulin
 * stopped on the pump ends it too, and none starts until the first reading after it is back (#379). So does Control-IQ's Exercise (#376). The
 * live suggestion shows on Now ([shown]) and in a notification that alerts once when it starts,
 * updates silently, and goes when it ends or is dismissed. While he has it muted (#377) it shows on
 * Now only, with no notification (so nothing reaches the watch); at the first reading after that, the
 * notification comes, alerting if it has not before. Garmin Connect copies it to the watch, except while an older
 * watch app posts its own ([WristAlerts], #316). Every run is kept in [SuggestionRecord], and
 * what each reading was decided from, offered or not, in [DecisionRecord] (#386).
 *
 * It never doses by itself: Deliver, on Now, the notification, the watch or the Forecast page, sends one bolus through
 * Harmonic's bolus layer, only while that amount is still the live one. A dismissed one is only on the Forecast page
 * ([current], #366), and only its Deliver sends it.
 *
 * Carbs needed rides on the same readings ([shownCarbs]): the carbs to eat while Harmonic's forecast goes
 * low within 45 minutes, on Now and in its own notification on the same channel, which alerts once
 * when it starts, and has a mute of its own. Dismiss hides it until a reading asks for none, or for well over that; it doses nothing.
 *
 * Both are worked out whatever the two switches say: a switch gates its own card and notification alone
 * (#166). What was last worked out stands for its row and page on Now ([standing]). An answer, and both
 * runs, end ten minutes after the reading they used, or once the pump is not connected,
 * at the next look ([expire]); an old one is off Now at once.
 */
object HarmonicSuggestions {
    /** The live suggestion as Now shows it: null with none, or a dismissed one, or one whose reading is old. Read on the main thread. */
    val shown: Suggestion? get() = drawn?.takeIf { suggestions.good(outside.now()) }
    private var drawn by mutableStateOf<Suggestion?>(null)

    /** The live suggestion for the Forecast page: [shown], or the one he dismissed. Read on the main thread. */
    val current: Suggestion? get() = drawnCurrent?.takeIf { suggestions.good(outside.now()) }
    private var drawnCurrent by mutableStateOf<Suggestion?>(null)

    /** Carbs needed as Now shows it: null with none, or a dismissed one, or one whose reading is old. Read on the main thread. */
    val shownCarbs: CarbsNeeded? get() = drawnCarbs?.takeIf { suggestions.good(outside.now()) }
    private var drawnCarbs by mutableStateOf<CarbsNeeded?>(null)

    /** Carbs needed for the Forecast page: [shownCarbs], or the one he dismissed; null once carbs were logged for it. Read on the main thread. */
    val currentCarbs: CarbsNeeded? get() = drawnCurrentCarbs?.takeIf { suggestions.good(outside.now()) }
    private var drawnCurrentCarbs by mutableStateOf<CarbsNeeded?>(null)

    /** Carbs on board as last worked out, whatever has paused the forecast, with the time of its reading. */
    val carbsLeft: CarbsLeft? get() = suggestions.carbsLeft

    /** Insulin on board told apart as bolus and basal, as last worked out, with the moment it is for. Only to be shown. */
    val insulinLeft: InsulinLeft? get() = suggestions.insulinLeft

    /** The suggestion that Deliver would send now, with the time of its reading: null with none, a dismissed or old one, a bolus going out or a tuning round. */
    internal fun liveNow(app: Context): Pair<Live, Instant>? {
        val live = suggestions.live?.takeIf { !it.dismissed && suggestions.good(outside.now()) } ?: return null
        return if (busy(app) || outside.roundRuns(app) || noBolusNow) null else suggestions.readAt?.let { live to it }
    }

    /** Carbs needed as it is up now, with the time of its reading. */
    internal fun carbsNow(): Pair<CarbsLive, Instant>? =
        suggestions.carbs?.takeIf { !it.dismissed && suggestions.good(outside.now()) }?.let { live -> suggestions.readAt?.let { live to it } }

    /** The forecast that stands, as Now's chart has it: null while a bolus or the pump away pauses it, and once its reading is old. */
    internal fun forecastNow(app: Context): ForecastNow.Answer? {
        val said = asNowShowsIt(suggestions.standing, Settings.of(app).settings) as? ForecastNow.Answer ?: return null
        val old = outside.now().toEpochMilli() - said.readingMs > ForecastNow.GOOD_FOR_MS
        return said.takeIf { !old && outside.pump.connected && !busy(app) }
    }

    private val lock = Mutex()
    private var scope: CoroutineScope? = null
    private var appContext: Context? = null

    /** What this works from: the app's own, or a test's after [useForTesting]. */
    internal class Sources(
        val now: () -> Instant = Instant::now,
        val feed: (Context) -> GlucoseFeed = Feed::feed,
        val pump: PumpLink = BolusPump,
        val askPump: (Context, List<Message>) -> Unit = { app, messages -> pumpCommands(app)(SendType.BUST_CACHE, messages) },
        val requests: (Context) -> BolusRequests? = HarmonicBolus::requests,
        val log: (Context) -> PumpLog = AdvisorHistory::log,
        val inputs: (Context, Instant, SuggestionSettings, PumpClock) -> Result<SuggestionInputs> = AdvisorHistory::inputs,
        val stops: (Context, Instant, Long?) -> StopLog = AdvisorHistory::stops,
        val carbsNeeded: (SuggestionInputs) -> CarbsAnswer = CarbsRequired::at,
        /** Whether the pump never took an extended bolus it gave no answer to, by its records up to the number given (#324). */
        val neverTook: (Context, SentExtended, Long, Instant) -> Boolean = AdvisorHistory::neverTook,
        val workOut: (SuggestionInputs, Double?, Boolean) -> ForecastAnswer = ForecastSuggestion::at,
        /** A tuning round runs, and no bolus is suggested (#221). Carbs needed goes on. */
        val roundRuns: (Context) -> Boolean = ::roundPausesBoluses,
        /** Counts what is written to the carb log. */
        val carbWrites: StateFlow<Long> = HarmonicData.carbWrites,
        /** Opens the watch app on what it asks: [WatchLink.SUGGESTION] or [WatchLink.CARBS_NEEDED]. */
        val openWatch: (String) -> Unit = HarmonicWatch::open,
        /** Whether it is a muted time, by the phone's clock (#377). */
        val quiet: (SuggestionSettings, Instant) -> Boolean = { s, at -> s.mutedAt(at.atZone(ZoneId.systemDefault()).toLocalTime()) },
    )

    private var outside = Sources()
    private var suggestions = suggestions()
    private fun suggestions() = Suggestions(
        carbsNeeded = { outside.carbsNeeded(it) },
        workOut = { inputs, onBoard, carbsAsked -> outside.workOut(inputs, onBoard, carbsAsked) },
        goodFor = Duration.ofMillis(ForecastNow.GOOD_FOR_MS),
    )

    /** Stops it and forgets everything, then works from [sources]. */
    internal fun useForTesting(sources: Sources) {
        stop()
        outside = sources
        suggestions = suggestions()
        asking = Mutex() // what was stopped may never run again to let go of it
        lastBolus = null
        pumpBolusing = null
        onBoard = null
        pumpStopped = null
        exercising = null
        newestRecord = null
        extendedSettled.clear()
        unansweredSince.clear()
        notifiedRun = null
        notifiedCarbsRun = null
        wrist = null
        Settings.forget()
    }

    /** Held while an answer is being worked out, so [standing] never works one out beside a reading. */
    private var asking = Mutex()

    /** The pump's last bolus as it dates it (null for none that delivered insulin), and when it answered. */
    @Volatile private var lastBolus: Pair<PumpBolus?, Long>? = null
    /** Whether the pump is delivering or setting up a bolus from any source, and when it answered. */
    @Volatile private var pumpBolusing: Pair<Boolean, Long>? = null
    /** The pump's own On board, in units, and when it answered. */
    @Volatile private var onBoard: Pair<Double, Long>? = null
    /** Whether insulin is stopped on the pump (null when its answer does not say), and when it answered. */
    @Volatile private var pumpStopped: Pair<Boolean?, Long>? = null
    /** Whether Control-IQ's Exercise is on (null when its answer names no activity), and when it answered. */
    @Volatile private var exercising: Pair<Boolean?, Long>? = null
    /** The pump's last answers say that insulin is stopped, or Exercise is on: no bolus is offered or sent. */
    private val noBolusNow get() = pumpStopped?.first == true || exercising?.first == true
    /** The number of the newest record in the pump's history, and when it answered. */
    @Volatile private var newestRecord: Pair<Long, Long>? = null

    /** The extended boluses Harmonic sent, by id, whose later part the pump's history has, or which the pump never took: these no longer pause anything ([awaited]). In memory: after a restart the history is read again. */
    private val extendedSettled: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** When each of them with no answer was first seen so: only a record's number the pump gave since then says that it has none of it. */
    private val unansweredSince = ConcurrentHashMap<String, Long>()

    /** Starts it. Call it on the main thread. Nothing it does can stop the pump service starting. */
    fun start(context: Context) = try {
        stop()
        val app = context.applicationContext
        appContext = app
        channel(app)
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope = it }
        // What stood when it stopped may have turned old, and what an earlier process left up is not live here.
        settled(app, suggestions.expire(outside.now(), outside.pump.connected))
        show(app)
        showCarbs(app)
        val feed = outside.feed(app)
        s.launch {
            while (true) {
                delay(EXPIRE_EVERY_MS)
                expire(app)
            }
        }
        s.launch {
            var lastMs = 0L
            feed.changes.collect { reading ->
                if (reading == null || reading.timeMs <= lastMs) return@collect
                lastMs = reading.timeMs
                runCatching { asking.withLock { onReading(app, Instant.ofEpochMilli(reading.timeMs), Decision.Trigger.NEW_READING) } }.onFailure { Timber.e(it, "HarmonicSuggestions: a reading was not worked out") }
            }
        }
        s.launch {
            outside.carbWrites.drop(1).collectLatest {
                // A reading being worked out may have read the store before this write, and would put its own figure back.
                val besideReading = asking.isLocked
                onBoardChanged(app)
                if (besideReading) asking.withLock { onBoardChanged(app) }
            }
        }
    } catch (e: Exception) {
        Timber.e(e, "HarmonicSuggestions: not started")
    }

    /** Every pump message, on the pump thread. */
    fun onPumpMessage(message: Message) {
        when (message) {
            is ControlIQInfoAbstractResponse -> {
                exercising = message.currentUserModeType?.let { it == ControlIQInfoAbstractResponse.UserModeType.EXERCISE } to outside.now().toEpochMilli()
                if (exercising?.first == true) appContext?.let { app -> end(app) { Reading(suggestions.exerciseStarted(), CarbsChange.Nothing) } }
            }
            is ControlIQSleepScheduleResponse -> scope?.launch { appContext?.let { Settings.of(it).startMute(message) } }
            is HistoryLogStatusResponse -> newestRecord = message.lastSequenceNum to outside.now().toEpochMilli()
            is LastBolusStatusAbstractResponse -> lastBolus = message.takeIf { it.timestamp > 0 && it.deliveredVolume > 0 }
                ?.let { PumpBolus(it.timestamp, it.deliveredVolume / 1000.0, it.bolusId) } to outside.now().toEpochMilli()
            is ControlIQIOBResponse -> onBoard = InsulinUnit.from1000To1(message.pumpDisplayedIOB) to outside.now().toEpochMilli()
            is HomeScreenMirrorResponse -> {
                // Control-IQ's own cut to zero has other icons (docs/suggestions.md, "A stopped pump").
                val stopped = when (message.basalStatusIcon) {
                    HomeScreenMirrorResponse.BasalStatusIcon.SUSPEND -> true
                    HomeScreenMirrorResponse.BasalStatusIcon.HIDE, null -> null.also { Timber.w("HarmonicSuggestions: the pump shows no basal icon: no bolus is suggested") }
                    else -> false
                }
                pumpStopped = stopped to outside.now().toEpochMilli()
                if (stopped == true) appContext?.let { app -> end(app) { Reading(suggestions.pumpStopped(), CarbsChange.Nothing) } }
            }
            is CurrentBolusStatusResponse -> {
                val running = message.status == CurrentBolusStatusResponse.CurrentBolusStatus.REQUESTING ||
                    message.status == CurrentBolusStatusResponse.CurrentBolusStatus.DELIVERING
                pumpBolusing = running to outside.now().toEpochMilli()
                if (running) onBolusStarted()
            }
            is BolusPermissionResponse -> if (message.isPermissionGranted) onBolusStarted(permitted = true)
            is InitiateBolusResponse -> if (message.wasBolusInitiated()) onBolusStarted()
        }
        // The 30-second look stops while the phone sleeps, so what has turned old also goes when the pump is heard from.
        if (!suggestions.good(outside.now())) appContext?.let { app -> scope?.launch { expire(app) } }
    }

    /** A bolus started, from the phone, the watch or the pump: the live suggestion goes at once. */
    private fun onBolusStarted(permitted: Boolean = false) {
        val change = suggestions.bolusStarted(permitted)
        if (change is Change.Ended) scope?.launch { record(appContext ?: return@launch, "withdrawn", change.live); show(appContext ?: return@launch) }
    }

    /**
     * A fetch of the pump's history has stored what it brought. The pump can write that it rejected a
     * reading after an answer was worked out from it: the reading is then worked out again, whether or
     * not it led to a suggestion, so the row and the chart do not keep it. Otherwise carbs and insulin
     * on board are: it can have brought a bolus and its carbs.
     */
    fun historyStored() {
        scope?.launch {
            val app = appContext ?: return@launch
            runCatching {
                readExtended(app)
                // The next reading may be being worked out, for seconds: what this ends does not wait for it.
                lock.withLock { endRejected(app) }
                asking.withLock {
                    val rejected = lock.withLock { (suggestions.standing as? Standing.Answered)?.reading?.takeIf { endRejected(app) } }
                    if (rejected != null) onReading(app, rejected, Decision.Trigger.READING_REJECTED) else onBoardChanged(app)
                }
            }.onFailure { Timber.e(it, "HarmonicSuggestions: the pump's rejected readings were not read") }
        }
    }

    /**
     * Whether the pump has rejected the reading behind the standing answer, which was worked out without
     * knowing it. The suggestion from it ends at once: working the reading out again takes seconds, and may
     * fail. Call it on the main thread, holding [lock].
     */
    private suspend fun endRejected(app: Context): Boolean {
        val stands = suggestions.standing as? Standing.Answered ?: return false
        if (stands.rejected || !withContext(Dispatchers.IO) { AdvisorHistory.wasRejected(app, stands.reading, HarmonicData.pumpClock(app), outside.now()) }) return false
        suggestions.live?.let { record(app, "readRejected", it) }
        settled(app, Reading(suggestions.readingRejected(), CarbsChange.Nothing))
        return true
    }

    /** A bolus as the pump dates it: seconds since 2008 on its own wall clock. */
    private data class PumpBolus(val pumpTimeSec: Long, val units: Double, val id: Int)

    /** Stops it, ending any live suggestion without a record of it lapsing. Call it on the main thread. */
    fun stop() {
        scope?.let { (it.coroutineContext[Job])?.cancel() }
        scope = null
        drawn = null
        drawnCurrent = null
        drawnCarbs = null
        drawnCurrentCarbs = null
    }

    /** Settings' link: the switches and their values, kept in the app's preferences. */
    fun settings(context: Context): SuggestionsLink = Settings.of(context.applicationContext)

    /**
     * Deliver, from Now, the notification or the watch ([from]): one bolus of [suggestion]'s units, only if it
     * is still the live amount and a bolus may be sent now. Null, with nothing sent, otherwise. One
     * that came back Not sent leaves the suggestion live, to deliver again, while it is still current.
     * The watch gives its own [request] id and when it was sent, and the [hundredths] he set there.
     * [alsoDismissed] is Deliver on the Forecast page: it sends one he dismissed too, which comes back dismissed when not sent.
     */
    suspend fun deliver(
        context: Context, suggestion: Suggestion, from: String,
        request: String = UUID.randomUUID().toString(), sentAt: Long? = null, hundredths: Int? = null,
        alsoDismissed: Boolean = false,
    ): Answer? {
        val app = context.applicationContext
        val requests = outside.requests(app) ?: return null
        if (!Prefs(app).insulinDeliveryActions() || !outside.pump.connected || busy(app) || outside.roundRuns(app)) return null
        // The pump can have stopped, or Exercise started, while this waited for the lock: what ends the suggestion then waits behind it.
        val live = lock.withLock { if (noBolusNow) null else suggestions.take(suggestion.id, outside.now(), alsoDismissed) } ?: return null
        withContext(Dispatchers.Main) { show(app) }
        StandsAlone.cancel(app, NOT_SENT_NOTIFICATION_ID)
        val sent = hundredths ?: live.hundredths
        // Its Finish takes off what of this goes below the usual target, once the pump has it. Written first, so that a stop while it is sent loses nothing.
        pendingPreBolus(app)?.let { p ->
            withContext(Dispatchers.IO) {
                runCatching { PreBolusRecord.suggested(app, p, outside.now().toEpochMilli(), request, sent, live.forecast.figures.belowUsualTarget(sent)) }
                    .onFailure { Timber.e(it, "HarmonicSuggestions: not recorded with its pre-bolus") }
            }
        }
        val answer = withContext(Dispatchers.IO) { requests.bolus(request, sentAt ?: outside.now().epochSecond, sent, 0) }
        val notSent = answer.outcome == Outcome.NOT_SENT
        record(app, if (notSent) "notSent" else "delivered", live) {
            put("from", from); put("outcome", answer.outcome.wire); put("bolusId", answer.id); if (sent != live.hundredths) put("asked", sent)
            live.forecast.figures.belowUsualTarget(live.hundredths).let { if (it > 0) put("belowTarget", it) }
        }
        if (notSent) withContext(Dispatchers.Main) {
            // A rejection fetched while the pump had the bolus found no answer: it ends this before it is shown.
            val rejected = lock.withLock {
                suggestions.notSent(live.id) && runCatching { endRejected(app) }.onFailure { Timber.e(it, "HarmonicSuggestions: the pump's rejected readings were not read") }.getOrDefault(false)
            }
            show(app)
            if (rejected) historyStored()
        }
        return answer
    }

    /** Dismiss, from Now or the notification: hides it until the next reading, which offers its own amount as a new one, and alerts, if it still suggests insulin (#381). */
    suspend fun dismiss(context: Context, id: String, run: String? = null) {
        val app = context.applicationContext
        val live = lock.withLock { if (suggestions.dismiss(id, run)) suggestions.live else null } ?: return
        withContext(Dispatchers.Main) { show(app) }
        record(app, "dismissed", live)
    }

    /** Dismiss on Carbs needed, from Now or the notification: hides it until a reading asks for none, or for well over that. */
    suspend fun dismissCarbs(context: Context, id: String, run: String? = null) = dismissCarbs(context) { suggestions.dismissCarbs(id, run) }

    /**
     * He logged [grams] eaten [at] that time, from Now or the watch, which answers a Carbs needed that is up: dismissed, until that entry is
     * taken out or lowered on Day (#317). One he had dismissed stays so, and is not offered to log again. Call it once they are [stored] in the carb log, or before they are put there.
     */
    suspend fun carbsAnswered(context: Context, at: Instant, grams: Int, stored: Boolean) {
        val up = suggestions.carbs?.takeIf { suggestions.good(outside.now()) } ?: return
        val answered = { suggestions.carbsAnswered(up.id, up.runId, at, grams, outside.now().takeIf { stored }) }
        // The entry as the carb log has it, to the second.
        val entry: JSONObject.() -> Unit = { put("answeredAt", at.truncatedTo(ChronoUnit.SECONDS).toEpochMilli()); put("answeredGrams", grams) }
        if (!up.dismissed) return dismissCarbs(context, entry, answered)
        val app = context.applicationContext
        if (!lock.withLock { answered() }) return
        withContext(Dispatchers.Main) { showCarbs(app) }
        if (!up.answered) recordCarbs(app, "answered", up, entry)
    }

    private suspend fun dismissCarbs(context: Context, more: JSONObject.() -> Unit = {}, dismiss: () -> Boolean) {
        val app = context.applicationContext
        val live = lock.withLock { if (dismiss()) suggestions.carbs else null } ?: return
        withContext(Dispatchers.Main) { showCarbs(app) }
        recordCarbs(app, "dismissed", live, more)
    }

    /** The reading [taken] then, worked out, shown and kept. */
    private suspend fun onReading(app: Context, taken: Instant, trigger: Decision.Trigger) {
        val (reading, decision) = try {
            val asked = moment(app, atReading = true)
            lock.withLock {
                // The switches as they stand now: one turned off while the pump was asked has ended its run.
                val s = Settings.of(app).settings
                withContext(Dispatchers.Default) {
                    val round = outside.roundRuns(app)
                    val moment = asked.moment.asItIsNow(app).copy(boluses = s.boluses && !round, carbs = s.carbs)
                    val zone = ZoneId.systemDefault().id
                    val r = suggestions.read(moment)
                    r to Decision(
                        moment.now, taken, trigger, commit = "", zone, moment, asked.at, asked.lastOnBoard, bolusesOn = s.boluses, tuningRound = round, worked = r.worked,
                        suggestion = when (val c = r.bolus) { is Change.Started -> c.live; is Change.Updated -> c.live; else -> null }
                            ?.let { Decision.Offer(it.runId, it.id, it.dismissed, it.quiet) },
                        carbsNeeded = when (val c = r.carbs) { is CarbsChange.Started -> c.live; is CarbsChange.Updated -> c.live; else -> null }
                            ?.let { Decision.Offer(it.runId, it.id, it.dismissed, it.quiet) },
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            keep(app, Decision(outside.now(), taken, trigger, commit = "", ZoneId.systemDefault().id, error = e.toString()))
            throw e
        }
        try { settled(app, reading) } finally { keep(app, decision) }
    }

    /** Saves [decision] beside whatever else goes on, which a failure leaves as it is. Only the kind of error is logged then: its text could have a part of the decision, and the log goes in the problem report. */
    private fun keep(app: Context, decision: Decision) {
        scope?.launch(Dispatchers.IO) {
            runCatching { DecisionRecord(decisions(app)).add(decision.copy(commit = AppVersionInfo(app).buildVersion)) }
                .onFailure { Timber.w("HarmonicSuggestions: a decision was not saved: %s", it.javaClass.simpleName) }
        }
    }

    /** What every reading was decided from: [DecisionRecord]'s folder. */
    internal fun decisions(context: Context) = File(context.filesDir, "harmonic-decisions")

    /**
     * Carbs on board, and the bolus and basal in insulin on board, worked out again, the carb log or the pump's history having changed: at once, so from what the pump said
     * lately and not asked for again, connected or not. Without that the next reading brings them. The forecast
     * and what stands from it are left as they were. A failure is logged, and the next logged carbs still count.
     */
    private suspend fun onBoardChanged(app: Context) = try {
        lock.withLock {
            val now = outside.now()
            val lately = now.toEpochMilli() - ForecastNow.GOOD_FOR_MS
            val clock = clock(app, lately) ?: return@withLock
            val last = lastBolusSince(app, lately, clock, now)
            if (last == LastBolus.Unknown) return@withLock
            val settings = Settings.of(app).settings
            val inputs = withContext(Dispatchers.IO) { outside.inputs(app, now, settings, clock) }.getOrNull() ?: return@withLock
            withContext(Dispatchers.Default) { suggestions.onBoardChanged(inputs, last) }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "HarmonicSuggestions: carbs and insulin on board were not worked out again")
    }

    /** What became of the two runs, recorded and shown. */
    private fun settled(app: Context, r: Reading) {
        carbs(app, r.carbs)
        (r.forecast as? ForecastAnswer.NoAnswer)?.let { Timber.w(it.error, "HarmonicSuggestions: no bolus could be worked out: %s", it.cause) }
        when (val change = r.bolus) {
            is Change.Started -> { record(app, "offered", change.live); show(app) }
            is Change.Updated -> { record(app, "offered", change.live); show(app) }
            is Change.Ended -> { record(app, "lapsed", change.live); show(app) }
            Change.Nothing -> {}
        }
    }

    /**
     * What was last worked out, for the Forecast row and page on Now (#166), read each second while the app
     * is open. With nothing standing and nothing known to stop it, it is worked out again: for this, and for
     * a Carbs needed still up, so its figures stay the chart's.
     */
    fun standing(context: Context): Standing {
        val app = context.applicationContext
        val s = scope
        // The next look can be 30 seconds away, and a pre-bolus that is over ends what aims at its target.
        if (!suggestions.good(outside.now())) s?.launch { expire(app) }
        if (s != null && outside.pump.connected && !busy(app) && !asking.isLocked && suggestions.wanted(outside.now())) {
            s.launch {
                runCatching { asking.withLock { val m = moment(app).moment; lock.withLock { withContext(Dispatchers.Default) { suggestions.look(m.asItIsNow(app)) } } }.let { carbs(app, it) } }
                    .onFailure { Timber.e(it, "HarmonicSuggestions: the row was not worked out") }
            }
        }
        return suggestions.standing
    }

    /**
     * Ends what has turned old, or all of it with the pump not connected. Not while a reading is
     * worked out: it settles both itself.
     */
    private suspend fun expire(app: Context) {
        if (!asking.isLocked) settled(app, lock.withLock { suggestions.expire(outside.now(), outside.pump.connected) })
    }

    /** What was known at a reading, or a look: the pump was asked [at] that time, null when it was not connected, and [lastOnBoard] is its last figure by then, new or not. */
    private class Asked(val moment: Moment, val at: Instant?, val lastOnBoard: Decision.OnBoard?)

    /** The pump asked, then what [Suggestions] needs to know: read from the store only when it would be used. */
    private suspend fun moment(app: Context, atReading: Boolean = false): Asked {
        val settings = Settings.of(app).settings
        val startsBefore = suggestions.bolusesStarted
        val canAsk = outside.pump.connected
        val asked = outside.now().toEpochMilli()
        askPump(app, asked, startsMute = atReading && !Settings.of(app).muteSettled)
        readExtended(app, ask = atReading)
        val now = outside.now()
        // As it stands now: the pump may just have started it.
        val mute = Settings.of(app).settings
        val muted = outside.quiet(mute, now)
        val clock = clock(app, asked)
        val last = lastBolusSince(app, asked, clock, now)
        val running = pumpBolusing?.takeIf { it.second >= asked }?.first
        val board = onBoard
        val moment = Moment(
            now = now,
            boluses = settings.boluses,
            carbs = settings.carbs,
            quiet = muted && mute.muteBoluses,
            pumpConnected = outside.pump.connected,
            // Requested through delivered, from any source.
            bolusBusy = busy(app) || running == true,
            lastBolus = last,
            inputs = null,
            unread = when {
                clock == null -> NO_CLOCK
                last == LastBolus.Unknown -> NO_LAST_BOLUS
                running == null -> "Could not read whether a bolus is running"
                else -> null
            },
            // One started while the pump and the store were read throws the answer away.
            bolusesStarted = startsBefore,
            onBoard = board?.takeIf { it.second >= asked }?.first,
            pumpStopped = pumpStopped?.takeIf { it.second >= asked }?.first,
            exercising = exercising?.takeIf { it.second >= asked }?.first,
            carbsQuiet = muted && mute.muteCarbs,
        ).let { m ->
            // The store is read only when its inputs would be used: a bolus stops the forecast, and not carbs on board.
            if (!m.heard || clock == null) return@let m
            val stop = if (m.pumpStopped == false && !m.bolusBusy) stopToMakeUp(app, asked, clock, now) else null
            withContext(Dispatchers.IO) { outside.inputs(app, now, settings, clock) }
                .fold({ m.copy(inputs = it.copy(stop = stop)) }, { m.copy(unread = it.message ?: NO_HISTORY) })
        }
        return Asked(moment, Instant.ofEpochMilli(asked).takeIf { canAsk }, board?.let { (units, at) -> Decision.OnBoard(units, Instant.ofEpochMilli(at)) })
    }

    /**
     * Harmonic's own figure now, for the Bolus panel's compare step (#123): the pump asked first, as at a
     * reading, whatever the Suggestions switches say and also while a pre-bolus is pending, with the
     * pump's last bolus counted and the panel's [grams] priced at the carb ratio, down to [target], the pump calculator's (#376). For a Finish, [preBolus] is the id its pre-bolus was sent under. It shows nothing and records
     * nothing. With nothing to work from, it says what could not be read.
     */
    suspend fun compare(context: Context, grams: Int, target: Int, preBolus: String? = null): Comparison {
        val app = context.applicationContext
        val settings = Settings.of(app).settings
        val asked = outside.now().toEpochMilli()
        askPump(app, asked)
        readExtended(app)
        if (outside.requests(app)?.let(::awaited) == true) return Comparison.Failed(NOT_RECORDED)
        val now = outside.now()
        val clock = clock(app, asked) ?: return Comparison.Failed(NO_CLOCK)
        val last = lastBolusSince(app, asked, clock, now)
        if (last == LastBolus.Unknown) return Comparison.Failed(NO_LAST_BOLUS)
        val inputs = withContext(Dispatchers.IO) { outside.inputs(app, now, settings, clock) }.getOrElse { return Comparison.Failed(it.message ?: NO_HISTORY) }
        val moment = Moment(
            now, settings.boluses, settings.carbs, quiet = false, pumpConnected = outside.pump.connected, bolusBusy = false,
            lastBolus = last, inputs = inputs, onBoard = onBoardSince(asked),
        )
        val pumpId = preBolus?.let { outside.requests(app)?.pumpBolusId(it) }
        return lock.withLock { withContext(Dispatchers.Default) { suggestions.compare(moment, grams, target, pumpId) } }
    }

    /**
     * The target of the pre-bolus pending now, and when its 30 minutes are up (#399). Null with none, or when its record cannot be read: the target is then the profile's.
     * Null too once another bolus than a suggestion was sent after it: a Finish whose answer was lost is not in that record until he checks it.
     */
    private suspend fun preBolusAim(app: Context): PreBolusAim? =
        pendingPreBolus(app)
            ?.takeIf { p -> outside.requests(app)?.bolusesAfter(p.id).orEmpty().let { it.isEmpty() || delivered(app).containsAll(it) } }
            ?.let { PreBolusAim(it.target, Instant.ofEpochMilli(it.sentMs + PreBolus.LAPSES_AFTER_MS)) }

    /** The ids of the boluses that were suggestions he delivered. */
    private suspend fun delivered(app: Context): Set<String> = withContext(Dispatchers.IO) {
        runCatching { SuggestionRecord.file(app).readLines() }.getOrDefault(emptyList()).filter { "\"delivered\"" in it }
            .mapNotNullTo(HashSet()) { line -> runCatching { JSONObject(line) }.getOrNull()?.takeIf { it.optString("kind") == "delivered" }?.optString("bolusId") }
    }

    private suspend fun pendingPreBolus(app: Context): PreBolus? =
        withContext(Dispatchers.IO) { runCatching { PreBolusRecord.pending(app, outside.now().toEpochMilli()) }.getOrNull() }

    /**
     * The suggested boluses delivered while the pre-bolus [id] was pending, by bolus id, with what each put below the usual target, for its Finish to take off (#399).
     * One the pump is not known to have, or delivered nothing of, is not there, as a pre-bolus waits only once the pump has it. What it did not deliver of one is the part that went below:
     * of one he canceled, all of it until the pump says how much went in.
     */
    fun suggestedSince(context: Context, id: String): Map<String, SuggestedBolus> = PreBolusRecord.suggested(context, id).mapNotNull { s ->
        val bolus = outside.requests(context.applicationContext)?.answered(s.bolusId) ?: return@mapNotNull null
        if (bolus.outcome in UNCONFIRMED || bolus.deliveredMilliunits == 0L) return@mapNotNull null
        val delivered = bolus.deliveredMilliunits?.let { (it / 10.0).roundToInt() } ?: if (bolus.outcome == Outcome.SENT) s.hundredths else 0
        s.bolusId to SuggestedBolus(maxOf(0, s.belowTarget - maxOf(0, s.hundredths - delivered)), bolus.running)
    }.toMap()

    /** What a bolus is answered while the pump is not known to have it. */
    private val UNCONFIRMED = setOf(Outcome.NOT_SENT, Outcome.SENDING, Outcome.NO_ANSWER)

    /**
     * This moment with the pre-bolus that is pending now (#399), and with insulin stopped, or Exercise on, if the pump has said so since: call it holding [lock], which any of them later waits for.
     * Where the pump did not say its activity at this reading, an Exercise from before it is not carried on: there is no bolus either way, and the page would say it is on.
     */
    private suspend fun Moment.asItIsNow(app: Context) = copy(
        inputs = inputs?.copy(preBolus = preBolusAim(app)),
        pumpStopped = if (this@HarmonicSuggestions.pumpStopped?.first == true) true else pumpStopped,
        exercising = if (this@HarmonicSuggestions.exercising?.let { (on, at) -> on == true && (exercising != null || at >= now.toEpochMilli()) } == true) true else exercising,
    )

    /** The pump's own On board, as it answered since [asked]; null without an answer. */
    private fun onBoardSince(asked: Long) = onBoard?.takeIf { it.second >= asked }?.first

    /** The pump's clock, measured since [asked] (#86); null without an answer, and nothing is worked out. */
    private fun clock(app: Context, asked: Long) =
        HarmonicData.pumpClock(app).takeIf { clock -> clock.measuredAt?.let { it.toEpochMilli() >= asked } == true }

    /** The pump's last bolus, as it answered since [asked], on the phone's clock; Unknown without an answer or a clock. */
    private suspend fun lastBolusSince(app: Context, asked: Long, clock: PumpClock?, now: Instant): LastBolus {
        val last = lastBolus?.takeIf { it.second >= asked }
        if (last == null || clock == null) return LastBolus.Unknown
        val bolus = last.first ?: return LastBolus.None
        return withContext(Dispatchers.IO) { runCatching { SuggestionHistory.lastBolus(bolus.pumpTimeSec, bolus.units, outside.log(app), clock, now, bolus.id) } }
            .onFailure { Timber.e(it, "HarmonicSuggestions: the pump's history could not be read") }.getOrDefault(LastBolus.Unknown)
    }

    /**
     * Asks the pump for Control-IQ's mode, its last bolus, its On board, its clock, whether a bolus
     * is running and whether insulin is stopped, and gives it a few seconds to answer all six. Then its last bolus's record is there, too, if it can be ([fetchLastBolus]).
     * With [startsMute] it is asked for its Sleep schedules as well (#377), and given the same few seconds. Nothing else waits on that answer.
     */
    private suspend fun askPump(app: Context, asked: Long, startsMute: Boolean = false) {
        if (!outside.pump.connected) return
        val api = outside.pump.apiVersion
        outside.askPump(
            app,
            listOf(ControlIQInfoRequestBuilder.create(api), LastBolusStatusRequestBuilder.create(api), ControlIQIOBRequest(), TimeSinceResetRequest(), CurrentBolusStatusRequest(), HomeScreenMirrorRequest()) +
                listOfNotNull(ControlIQSleepScheduleRequest().takeIf { startsMute }),
        )
        fun answered() = listOf(exercising?.second, lastBolus?.second, onBoard?.second, HarmonicData.pumpClock(app).measuredAt?.toEpochMilli(), pumpBolusing?.second, pumpStopped?.second)
            .all { (it ?: 0) >= asked }
        for (i in 1..10) {
            if (answered() && (!startsMute || Settings.of(app).muteSettled)) break
            delay(500)
        }
        if (answered()) fetchLastBolus(app)
    }

    /**
     * The pump's answer about its last bolus has no carbs: its history does, which the phone fetches every five minutes. So for one
     * that just ended it is asked for now, and given a few seconds. Without it the insulin counts alone, which offers no more of a bolus.
     * With the wait for the answers it stays under the 10 seconds a reading holds the phone awake.
     */
    private suspend fun fetchLastBolus(app: Context) {
        val bolus = lastBolus?.first?.takeIf { justEnded(app, it) } ?: return
        if (recorded(app, bolus)) return
        outside.askPump(app, listOf(HistoryLogStatusRequest()))
        repeat(6) {
            delay(500)
            if (recorded(app, bolus)) return
        }
    }

    private fun justEnded(app: Context, bolus: PumpBolus) = Duration.between(HarmonicData.pumpClock(app).instant(bolus.pumpTimeSec), outside.now()) <= JUST_ENDED

    /**
     * The stop whose missed basal a suggested bolus may make up (#378), or null. A record the phone has yet to fetch can rule it out, or be
     * its end, so around the end of a stop the pump is asked for its newest ones, and given a few seconds. Never after a bolus that just ended: that
     * one uses up what was missed, and has had the wait of [fetchLastBolus].
     */
    private suspend fun stopToMakeUp(app: Context, asked: Long, clock: PumpClock, now: Instant): BasalStop? = try {
        if (lastBolus?.first?.let { justEnded(app, it) } == true || !withContext(Dispatchers.IO) { MissedBasal.awaits(outside.stops(app, now, null), clock, now) }) null
        else {
            outside.askPump(app, listOf(HistoryLogStatusRequest()))
            var stop: BasalStop? = null
            var tries = 0
            do {
                delay(500)
                val newest = newestRecord?.takeIf { it.second >= asked }?.first
                val whole = newest != null && withContext(Dispatchers.IO) {
                    val log = outside.stops(app, now, newest)
                    stop = MissedBasal.stop(log, clock, now, exercising?.takeIf { it.second >= asked }?.first)
                    log.has(log.records.keys.min()..newest) // The pump sends the newest first.
                }
            } while (stop == null && !whole && ++tries < 6)
            stop
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "HarmonicSuggestions: the pump's stops could not be read: no missed basal is made up")
        null
    }

    /** Whether the phone has the pump's record of [bolus] with its carbs, which come in a record of their own. */
    private suspend fun recorded(app: Context, bolus: PumpBolus): Boolean = withContext(Dispatchers.IO) {
        val before = LocalDateTime.of(2008, 1, 1, 0, 0).plusSeconds(bolus.pumpTimeSec) - JUST_ENDED
        runCatching { outside.log(app).since(before).values.any { it.kind == PumpRecord.Kind.BOLUS && it.bolusId == bolus.id && it.carbs != null } }
            .getOrDefault(true) // Asking again would not make it readable.
    }

    /** A bolus is running, being sent or canceled, or has no answer, or the pump's history has yet to tell of an extended one ([awaited]). */
    private fun busy(app: Context): Boolean {
        val requests = outside.requests(app) ?: return false
        val b = requests.current() ?: return awaited(requests)
        return b.running || b.outcome in setOf(Outcome.SENDING, Outcome.NO_ANSWER, Outcome.CANCELING, Outcome.CANCEL_NO_ANSWER) || awaited(requests)
    }

    /**
     * Whether an extended bolus Harmonic sent may be giving insulin that the pump's history does not tell of yet (#324): only that history has what is
     * still to come, so until then nothing is worked out. It ends once the history has the later part, or with the time asked for.
     */
    private fun awaited(requests: BolusRequests) = requests.extended().any { it.id !in extendedSettled }

    /**
     * Reads what the pump's history has of the extended boluses that are [awaited]. One it cannot be read for stays so. To [ask] the pump for its
     * newest records is for a reading alone: each answer ends in [historyStored], which reads this again.
     */
    private suspend fun readExtended(app: Context, ask: Boolean = false) {
        val waiting = outside.requests(app)?.extended().orEmpty().filter { it.id !in extendedSettled }
        if (waiting.isEmpty()) return
        withContext(Dispatchers.IO) {
            runCatching {
                // The pump's own wall clock can be most of a day from UTC.
                val from = LocalDateTime.ofEpochSecond(waiting.minOf { it.sentAt }, 0, ZoneOffset.UTC).minusDays(1)
                val told = outside.log(app).since(from).values.filter { it.extended != null }.mapNotNullTo(HashSet()) { it.bolusId }
                waiting.filter { it.pumpBolusId in told }.mapTo(extendedSettled) { it.id }
            }.onFailure { Timber.e(it, "HarmonicSuggestions: the pump's history of an extended bolus could not be read") }
            val unanswered = waiting.filter { it.unanswered && it.id !in extendedSettled }
            for (sent in unanswered) {
                val since = unansweredSince.getOrPut(sent.id) { outside.now().toEpochMilli() }
                val newest = newestRecord?.takeIf { it.second > since }?.first ?: continue
                if (runCatching { outside.neverTook(app, sent, newest, outside.now()) }.getOrDefault(false)) extendedSettled += sent.id
            }
            // Its answer brings what the phone lacks, and is looked at when that is stored, or at the next reading.
            if (ask && unanswered.any { it.id !in extendedSettled } && outside.pump.connected) outside.askPump(app, listOf(HistoryLogStatusRequest()))
        }
    }

    /** Which notifications Garmin Connect may copy to the watch. */
    private var wrist: WristAlerts? = null
    private fun wrist(app: Context) = wrist ?: WristAlerts(app.getSharedPreferences("harmonic-suggestions", Context.MODE_PRIVATE)) { run ->
        if (suggestions.live?.runId == run) show(app)
        if (suggestions.carbs?.runId == run) showCarbs(app)
    }.also { wrist = it }

    /** The watch app says whether it posts its own notifications. */
    internal fun watchPosts(app: Context, on: Boolean) { CoroutineScope(Dispatchers.Main).launch { wrist(app).posts(on) } }

    /** The watch app has posted its own notification for [run]. */
    internal fun watchPosted(app: Context, run: String) { CoroutineScope(Dispatchers.Main).launch { wrist(app).posted(run) } }

    /** The run whose notification has been posted, so one that was muted alerts when it no longer is. */
    @Volatile private var notifiedRun: String? = null
    /** The same for Carbs needed. */
    @Volatile private var notifiedCarbsRun: String? = null

    /**
     * Shows the live suggestion on Now and in the notification, or takes both away; a dismissed one
     * is only on the Forecast page, and a quiet one has no notification. It reads what is live now, not what the caller saw,
     * so a run that ended meanwhile is never drawn again. Call it on the main thread.
     */
    private fun show(app: Context) {
        val live = suggestions.live
        val current = live?.let { it.forecast.figures.let { f -> Suggestion(it.id, it.hundredths, f.lowest.roundToInt(), (f.stillNeeded * 100).roundToInt()) } }
        val s = current?.takeIf { !live.dismissed }
        drawnCurrent = current
        drawn = s
        val nm = NotificationManagerCompat.from(app)
        if (s == null || live.quiet) return nm.cancel(NOTIFICATION_ID)
        val alert = notifiedRun != live.runId
        notifiedRun = live.runId
        // Every one is to alert once, so one that is to alert must be new.
        if (alert) nm.cancel(NOTIFICATION_ID)
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val amount = "${units(s.hundredths)} U"
        val detail = listOfNotNull(s.lowest?.let { "Lowest $it" }, s.stillNeeded?.let { "Still needed ${units(it)} U" }).joinToString(" · ")
        val deliver = NotificationCompat.Action(0, "Deliver", action(app, Actions.DELIVER, s, "harmonic:${live.runId}/${s.hundredths}"))
        val dismiss = NotificationCompat.Action(0, "Dismiss", action(app, Actions.DISMISS, s))
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.harmonic_mark)
            .setContentTitle("Suggested $amount")
            .setContentText(detail)
            .setOnlyAlertOnce(true)
            .setSilent(!alert)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(false)
            .setContentIntent(PendingIntent.getActivity(app, 0, app.packageManager.getLaunchIntentForPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE))
            .addAction(deliver)
            .addAction(dismiss)
            .onWatch(keepOff = wrist(app).keepOff(app, live.runId, scope), deliver, open(app, Actions.OPEN_SUGGESTION), dismiss)
            .build()
        nm.notify(NOTIFICATION_ID, n)
    }

    /** The notification's Deliver came back Not sent: said once, in the Bolus panel's words, until he taps or clears it, or delivers again. */
    private fun showNotSent(app: Context, s: Suggestion) {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.harmonic_mark)
            .setContentTitle("Not sent")
            .setContentText("${units(s.hundredths)} U")
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(
                app, NOT_SENT_NOTIFICATION_ID,
                app.packageManager.getLaunchIntentForPackage(app.packageName)?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)?.putExtra(FROM_NOT_SENT, true) ?: Intent(),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ))
            .setDeleteIntent(broadcast(app, Actions.NOT_SENT_CLEARED))
        StandsAlone.post(app, NOT_SENT_NOTIFICATION_ID, n)
    }

    /** Call it with what opened the app. A tap takes Not sent away without its delete intent, so its summary is taken away here. */
    fun opened(app: Context, intent: Intent?) {
        if (intent?.getBooleanExtra(FROM_NOT_SENT, false) == true) StandsAlone.cancel(app, NOT_SENT_NOTIFICATION_ID)
    }

    private fun broadcast(app: Context, what: String) =
        PendingIntent.getBroadcast(app, what.hashCode(), Intent(app, Actions::class.java).setAction(what), PendingIntent.FLAG_IMMUTABLE)

    /** The watch's Open. The phone has none: a tap on its notification opens the app there. */
    private fun open(app: Context, what: String) = NotificationCompat.Action(0, "Open", broadcast(app, what))

    /**
     * [only] sets apart one for another amount. The copy on the watch can be a moment behind: its Deliver then
     * names the amount it shows, which is no longer the live one, and sends nothing.
     */
    private fun action(app: Context, what: String, s: Suggestion, only: String? = null) = PendingIntent.getBroadcast(
        app, what.hashCode(),
        Intent(app, Actions::class.java).setAction(what).setData(only?.toUri()).putExtra(Actions.ID, s.id).putExtra(Actions.HUNDREDTHS, s.hundredths),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun channel(app: Context) {
        val c = NotificationChannel(CHANNEL, "Suggested boluses", NotificationManager.IMPORTANCE_HIGH)
        app.getSystemService(NotificationManager::class.java).createNotificationChannel(c)
    }

    /** One line of the run's record: what happened, the amount, and the forecast it came from. */
    private fun record(app: Context, kind: String, live: Live, more: JSONObject.() -> Unit = {}) = runCatching {
        SuggestionRecord.append(app, JSONObject().apply {
            put("t", outside.now().toEpochMilli())
            put("run", live.runId)
            put("id", live.id)
            put("kind", kind)
            put("hundredths", live.hundredths)
            putFigures(live.forecast.figures)
            if (live.forecast.figures.missedBasal > 0) put("withoutMissedBasal", live.forecast.withoutMissedBasal)
            more()
        })
    }.onFailure { Timber.e(it, "HarmonicSuggestions: not recorded") }

    /** What the bolus rule worked out, as every line of the record names it. */
    internal fun JSONObject.putFigures(f: ForecastAnswer.Figures) {
        put("lowest", f.lowest)
        put("stillNeeded", f.stillNeeded)
        put("bolusInsulinActing", f.bolusInsulinActing)
        put("line", JSONArray(f.line))
        put("bloodSugar", f.bloodSugar)
        put("target", f.target)
        put("correctionFactor", f.correctionFactor)
        if (f.missedBasal > 0) put("missedBasal", f.missedBasal)
        if (f.toCome > 0) put("extendedToCome", f.toCome)
        f.neededToUsualTarget?.let { put("neededToUsualTarget", it) }
    }

    /** What a reading did to Carbs needed, kept and shown as a suggestion is. */
    private fun carbs(app: Context, change: CarbsChange) {
        when (change) {
            is CarbsChange.Started -> { recordCarbs(app, "offered", change.live); showCarbs(app) }
            is CarbsChange.Updated -> { recordCarbs(app, "offered", change.live); showCarbs(app) }
            is CarbsChange.Ended -> { recordCarbs(app, "lapsed", change.live); showCarbs(app) }
            CarbsChange.Nothing -> {}
        }
    }

    /** Shows the live Carbs needed on Now and in its notification, or takes both away, as [show] does. */
    private fun showCarbs(app: Context) {
        val live = suggestions.carbs
        val current = live?.let { CarbsNeeded(it.id, it.grams, it.needed.lowest.roundToInt(), it.needed.lowInMinutes) }
        val c = current?.takeIf { !live.dismissed }
        drawnCurrentCarbs = current?.takeIf { !live.answered }
        drawnCarbs = c
        if (c == null || live.quiet) return StandsAlone.cancel(app, CARBS_NOTIFICATION_ID)
        val alert = notifiedCarbsRun != live.runId
        notifiedCarbsRun = live.runId
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        // As the suggestion's: one that is to alert must be new.
        if (alert) StandsAlone.cancel(app, CARBS_NOTIFICATION_ID)
        val detail = listOfNotNull(c.lowest?.let { "Lowest ${mgdlText(it)}" }, c.lowInMinutes?.let { "Low in $it min" }).joinToString(" · ")
        val dismiss = NotificationCompat.Action(0, "Dismiss", PendingIntent.getBroadcast(
            app, Actions.DISMISS_CARBS.hashCode(),
            Intent(app, Actions::class.java).setAction(Actions.DISMISS_CARBS).putExtra(Actions.ID, c.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ))
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.harmonic_mark)
            .setContentTitle("Carbs needed ${c.grams} g")
            .setContentText(detail)
            .setOnlyAlertOnce(true)
            .setSilent(!alert)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(false)
            .setContentIntent(PendingIntent.getActivity(app, 0, app.packageManager.getLaunchIntentForPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE))
            .addAction(dismiss)
            .setDeleteIntent(broadcast(app, Actions.CARBS_CLEARED))
            .onWatch(keepOff = wrist(app).keepOff(app, live.runId, scope), open(app, Actions.OPEN_CARBS), dismiss)
        StandsAlone.post(app, CARBS_NOTIFICATION_ID, n)
    }

    /** One line of Carbs needed's record, beside the suggestions': what happened, the grams, and what they came from. */
    private fun recordCarbs(app: Context, kind: String, live: CarbsLive, more: JSONObject.() -> Unit = {}) = runCatching {
        val n = live.needed
        SuggestionRecord.append(app, JSONObject().apply {
            put("t", outside.now().toEpochMilli())
            put("what", "carbs")
            put("run", live.runId)
            put("id", live.id)
            put("kind", kind)
            put("grams", live.grams)
            put("lowInMinutes", n.lowInMinutes)
            put("lowest", n.lowest)
            put("bloodSugar", n.bloodSugar)
            put("carbsOnBoard", n.carbsOnBoard)
            put("line", JSONArray(n.line))
            put("lowThreshold", n.lowThreshold)
            put("correctionFactor", n.correctionFactor)
            put("carbRatio", n.carbRatio)
            more()
        })
    }.onFailure { Timber.e(it, "HarmonicSuggestions: carbs needed not recorded") }

    /** A pre-bolus was sent, ended by its X, or brought back (#399): the answer and its suggestions end now, as their target was another. The next reading has the one in force. */
    fun preBolusChanged(context: Context) = end(context.applicationContext, suggestions::end)

    /** A tuning round started (#221): the live suggestion ends now, and none is offered while it runs. Carbs needed stands. */
    fun roundStarted(context: Context) = end(context.applicationContext) { Reading(suggestions.endBoluses(), CarbsChange.Nothing) }

    /** The carbs asked for, grams, whether or not their card is up: 0 for none, and null when no answer from a reading of the last [age] stands. */
    fun carbsAskedWithin(age: Duration): Int? =
        when (val c = (suggestions.standing as? Standing.Answered)?.takeIf { Duration.between(it.reading, outside.now()) <= age }?.carbs) {
            is CarbsAnswer.Needed -> c.grams
            is CarbsAnswer.None -> 0
            is CarbsAnswer.NoAnswer, null -> null
        }

    /** The pump's own On board, units, when it answered no longer than [age] ago. */
    fun onBoardWithin(age: Duration): Double? = onBoard?.takeIf { outside.now().toEpochMilli() - it.second <= age.toMillis() }?.first

    /** A bolus from any source is running, or one of Harmonic's has no answer; null when the pump has not said so in the last [age]. */
    fun bolusUnderWay(context: Context, age: Duration): Boolean? =
        busy(context.applicationContext) || (pumpBolusing?.takeIf { outside.now().toEpochMilli() - it.second <= age.toMillis() } ?: return null).first

    /** Ends [what] now, as a reading that suggests nothing would. */
    private fun end(app: Context, what: () -> Reading) {
        scope?.launch { settled(app, lock.withLock { what() }) }
    }

    /** The notification's Deliver, Dismiss and, on the watch, Open, and a notification of [StandsAlone]'s cleared by hand. */
    class Actions : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                CARBS_CLEARED -> return StandsAlone.cancel(context, CARBS_NOTIFICATION_ID)
                NOT_SENT_CLEARED -> return StandsAlone.cancel(context, NOT_SENT_NOTIFICATION_ID)
                OPEN_SUGGESTION -> return outside.openWatch(WatchLink.SUGGESTION)
                OPEN_CARBS -> return outside.openWatch(WatchLink.CARBS_NEEDED)
            }
            val id = intent.getStringExtra(ID) ?: return
            val s = Suggestion(id, intent.getIntExtra(HUNDREDTHS, 0), null, null)
            val pending = goAsync()
            CoroutineScope(Dispatchers.Main).launch {
                try {
                    when (intent.action) {
                        DELIVER -> if (deliver(context, s, from = "notification")?.outcome == Outcome.NOT_SENT) showNotSent(context, s)
                        DISMISS -> dismiss(context, id)
                        DISMISS_CARBS -> dismissCarbs(context, id)
                    }
                } finally {
                    pending.finish()
                }
            }
        }

        companion object {
            const val DELIVER = "com.harmonichq.android.suggestion.DELIVER"
            const val DISMISS = "com.harmonichq.android.suggestion.DISMISS"
            const val DISMISS_CARBS = "com.harmonichq.android.suggestion.DISMISS_CARBS"
            const val OPEN_SUGGESTION = "com.harmonichq.android.suggestion.OPEN"
            const val OPEN_CARBS = "com.harmonichq.android.suggestion.OPEN_CARBS"
            const val CARBS_CLEARED = "com.harmonichq.android.suggestion.CARBS_CLEARED"
            const val NOT_SENT_CLEARED = "com.harmonichq.android.suggestion.NOT_SENT_CLEARED"
            const val ID = "id"
            const val HUNDREDTHS = "hundredths"
        }
    }

    /**
     * The switches and their values, in the app's preferences. Off until he turns them on; Boluses and
     * Carbs start as the one switch they replace ("on", #166) was left. Mute starts from the pump's Sleep schedule, once ([startMute]).
     */
    internal class Settings(private val app: Context) : SuggestionsLink {
        private val prefs = app.getSharedPreferences("harmonic-suggestions", Context.MODE_PRIVATE)
        private fun time(name: String, before: LocalTime) = LocalTime.MIDNIGHT.plusMinutes(prefs.getInt(name, minutes(before)).toLong())
        private fun minutes(time: LocalTime) = time.toSecondOfDay() / 60

        override var settings by mutableStateOf(
            SuggestionSettings(
                boluses = prefs.getBoolean("boluses", prefs.getBoolean("on", false)),
                carbs = prefs.getBoolean("carbs", prefs.getBoolean("on", false)),
                maxOnBoardHundredths = prefs.getInt("maxOnBoardHundredths", 1_000),
                largestMinutes = prefs.getInt("largestMinutes", 30),
                forecast = prefs.getBoolean("forecast", false),
            ).let {
                it.copy(
                    mute = prefs.getBoolean("mute", it.mute),
                    muteStart = time("muteStart", it.muteStart),
                    muteEnd = time("muteEnd", it.muteEnd),
                    muteBoluses = prefs.getBoolean("muteBoluses", it.muteBoluses),
                    muteCarbs = prefs.getBoolean("muteCarbs", it.muteCarbs),
                )
            },
        )
            private set

        override fun turnBoluses(on: Boolean) {
            prefs.edit().putBoolean("boluses", on).apply()
            settings = settings.copy(boluses = on)
            if (!on) end(app) { Reading(suggestions.endBoluses(), CarbsChange.Nothing) }
        }

        override fun turnCarbs(on: Boolean) {
            prefs.edit().putBoolean("carbs", on).apply()
            settings = settings.copy(carbs = on)
            if (!on) end(app) { Reading(Change.Nothing, suggestions.endCarbs()) }
        }

        override fun turnForecast(on: Boolean) {
            prefs.edit().putBoolean("forecast", on).apply()
            settings = settings.copy(forecast = on)
        }

        override fun turnMute(on: Boolean) = mute(settings.turningMute(on))
        override fun turnMuteBoluses(on: Boolean) = mute(settings.muting(boluses = on))
        override fun turnMuteCarbs(on: Boolean) = mute(settings.muting(carbs = on))
        override fun muteFrom(start: LocalTime) = mute(settings.copy(muteStart = start))
        override fun muteUntil(end: LocalTime) = mute(settings.copy(muteEnd = end))

        private fun mute(to: SuggestionSettings) {
            prefs.edit().putBoolean("mute", to.mute).putInt("muteStart", minutes(to.muteStart)).putInt("muteEnd", minutes(to.muteEnd))
                .putBoolean("muteBoluses", to.muteBoluses).putBoolean("muteCarbs", to.muteCarbs).putBoolean("muteSettled", true).apply()
            settings = to
        }

        /** He has set Mute, or it has started from the pump: no answer of the pump's moves it from then on. */
        val muteSettled get() = prefs.getBoolean("muteSettled", false)

        /**
         * Mute's one start (#377), so that an update leaves his nights as quiet as the pump's Sleep had them: on, with the times of the schedule that is on
         * and starts last in the night, whatever its days. One that starts by day, or lasts longer than a night, does not count; with none, Mute stays off.
         */
        fun startMute(pump: ControlIQSleepScheduleResponse) {
            if (muteSettled) return
            fun MinsTime.minute() = hour() * 60 + min()
            val night = listOf(pump.schedule0, pump.schedule1, pump.schedule2, pump.schedule3).filter { it.enabled != 0 }.map { it.startTime().minute() to it.endTime().minute() }
                .filter { (start, end) -> (start >= EVENING || start <= LATEST_START) && Math.floorMod(end - start, DAY) in 1..LONGEST_NIGHT }
                .maxByOrNull { (start, _) -> if (start >= EVENING) start else start + DAY }
            fun at(minute: Int) = LocalTime.MIDNIGHT.plusMinutes(minute.toLong())
            mute(if (night == null) settings else settings.turningMute(true).copy(muteStart = at(night.first), muteEnd = at(night.second)))
        }

        companion object {
            /** In minutes, as the pump has its schedules. */
            private const val DAY = 24 * 60
            private const val EVENING = 18 * 60
            private const val LATEST_START = 3 * 60
            private const val LONGEST_NIGHT = 12 * 60

            private var instance: Settings? = null
            /** From the main thread and the watch link's: they must share one. */
            @Synchronized fun of(app: Context) = instance ?: Settings(app).also { instance = it }
            @Synchronized fun forget() { instance = null }
        }
    }

    /** Hundredths of a unit: 30 is "0.30". */
    private fun units(h: Int) = java.math.BigDecimal(h).movePointLeft(2).setScale(2).toPlainString()

    private const val NOT_RECORDED = "Waiting for the pump's record of the extended bolus"
    private const val NO_CLOCK = "Could not read the pump's clock"
    private const val NO_HISTORY = "Could not read the pump's history"
    private const val NO_LAST_BOLUS = "Could not read the pump's last bolus"
    /** How often what has turned old is looked for while the phone is awake. */
    private const val EXPIRE_EVERY_MS = 30_000L
    private const val CHANNEL = "harmonic-suggestions"
    private const val NOTIFICATION_ID = 5301
    private const val CARBS_NOTIFICATION_ID = 5302
    private const val NOT_SENT_NOTIFICATION_ID = 5303
    /** On the intent that opens the app from Not sent. */
    private const val FROM_NOT_SENT = "from-not-sent"
    /** A bolus that ended this long ago has been in a regular fetch of the pump's history, or will not come sooner for being asked for. */
    private val JUST_ENDED: Duration = Duration.ofMinutes(10)
}
