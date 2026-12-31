package com.harmonichq.android

import com.harmonichq.meals.Had
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.LiveData
import androidx.lifecycle.asFlow
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.BolusQuotes
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.ControlX2Quotes
import com.harmonichq.bolus.HarmonicBolus
import com.harmonichq.bolus.Later
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.PreBoluses
import com.harmonichq.bolus.SuggestedBolus
import com.harmonichq.clock.PumpClock
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.StoreReads
import com.harmonichq.data.SuggestionRecord
import com.harmonichq.suggestions.CarbsLeft
import com.harmonichq.suggestions.Comparison
import com.harmonichq.suggestions.ForecastAnswer
import com.harmonichq.suggestions.InsulinLeft
import com.harmonichq.suggestions.Standing
import com.harmonichq.glucose.Glucose
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.ui.now.BasalStep
import com.harmonichq.ui.now.CarbsOnBoard
import com.harmonichq.ui.now.ForecastNow
import com.harmonichq.ui.now.GAP_MS
import com.harmonichq.ui.now.InsulinOnBoard
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.PreBolus
import com.harmonichq.ui.now.RunningExtended
import com.harmonichq.ui.now.CarbsNeeded
import com.harmonichq.ui.now.Compared
import com.harmonichq.ui.now.HarmonicAnswer
import com.harmonichq.ui.now.Suggestion
import com.harmonichq.ui.pump.DeliveredBolus
import com.harmonichq.ui.settings.SuggestionSettings
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.DataStore
import com.jwoglom.controlx2.shared.util.SendType
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBolusStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HistoryLogStatusRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse.CurrentBolusStatus
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BasalDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import timber.log.Timber
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * Now, from Dexcom Share and Harmonic's bolus layer. One per process ([of]): rotation and a
 * recreated activity keep the readings and the requests under way.
 *
 * What the pump reports, and its connection, are Devices' link's
 * ([ControlX2PumpLink]); Now reads them there. The chart's bolus dots, automatic ones included, and its
 * basal are the pump's history ([history]). Glucose is Dexcom Share's ([feed]); every
 * bolus, check and cancel goes through [BolusRequests]; carbs logged without a bolus go in
 * Harmonic's carb log ([carbLog], the engine's store on the phone); and quotes are
 * ControlX2's calculator's ([ControlX2Quotes]). A pre-bolus and its Finish are kept by
 * [preBoluses], the one the watch shares ([HarmonicPreBolus]), once the pump takes them. The
 * Bolus panel's compare step asks for Harmonic's own figure through [harmonic] ([HarmonicSuggestions.compare]), and
 * each bolus the panel sends keeps that whole answer, the pump's quote and the typed dose in the
 * suggestions' record ([keep], #123). What was last worked out, for Lowest and the Forecast page, is [standing] (#166),
 * and carbs on board, which no bolus pauses, are [carbsLeft]; the bolus and basal in
 * the pump's On board are [insulinLeft]. Whether a saved meal's carbs may still be offered (#419) is read from the pump, asked through [pump], its
 * history on the phone, the bolus layer and the store together ([recordedSince]).
 *
 * Build it on the main thread.
 */
class ControlX2Now(
    private val context: Context,
    history: LiveData<List<HistoryLogItem>>,
    quotes: BolusQuotes,
    private val feed: GlucoseFeed = Glucose.feed(context),
    private val requests: () -> BolusRequests? = { HarmonicBolus.requests(context) },
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val preBoluses: PreBoluses = HarmonicPreBolus.make(context, clockMs),
    private val carbLog: suspend (timeMs: Long, grams: Int) -> Long = { timeMs, grams -> HarmonicData.logCarbs(context, timeMs, grams.toDouble()) },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val harmonic: suspend (grams: Int, target: Int, preBolus: String?) -> Comparison = { grams, target, preBolus -> HarmonicSuggestions.compare(context, grams, target, preBolus) },
    private val standing: () -> Standing = { HarmonicSuggestions.standing(context) },
    private val keep: (JSONObject) -> Unit = { SuggestionRecord.append(context, it) },
    private val roundRuns: () -> Boolean = { roundPausesBoluses(context) },
    private val carbsLeft: () -> CarbsLeft? = { HarmonicSuggestions.carbsLeft },
    private val insulinLeft: () -> InsulinLeft? = { HarmonicSuggestions.insulinLeft },
    private val pumpClock: () -> PumpClock = { HarmonicData.pumpClock(context) },
    private val pump: Asked = Asked({ false }, {}, { null }, { null }),
    private val ate: suspend (id: String, atMs: Long, Had) -> Unit = { id, atMs, had -> SparkyFitnessLink.of(context).ate(id, atMs, had) },
) : NowLink, BolusQuotes by quotes {
    override var state by mutableStateOf(NowState(nowMs = clockMs()))
        private set

    init {
        scope.launch {
            history.asFlow().collectLatest { items ->
                val (boluses, basal, extended) = withContext(Dispatchers.IO) {
                    val logs = items.sortedBy { it.seqId }.mapNotNull { runCatching { it.parse() }.getOrNull() }
                    // In the pump's own order, which says which side of a set clock each is from.
                    val moments = pumpClock().moments(logs.map { it.pumpTimeSec }, Instant.ofEpochMilli(clockMs()))
                    val dated = logs.zip(moments) { log, at -> log to at.toEpochMilli() }
                    Triple(boluses(dated), basal(dated), extended(dated))
                }
                recordedExtended = extended
                state = state.copy(boluses = boluses, basal = basal, extended = running())
            }
        }
        scope.launch {
            feed.changes.collect {
                val readings = withContext(Dispatchers.IO) { feed.since(clockMs() - DAY_MS) }
                state = state.copy(readings = readings)
            }
        }
    }

    /** The extended bolus whose later part the pump's history last had running (#324). */
    private var recordedExtended: RunningExtended? = null
    /** The pump's numbers of those it confirmed it stopped: their end is in its history a little later. */
    private val stopped = HashSet<Int>()

    /** That one, until it was stopped, or was to be over [OVERDUE_MS] ago with no word of its end. */
    private fun running() = recordedExtended?.takeIf { it.pumpBolus !in stopped && clockMs() < it.untilMs + OVERDUE_MS }

    /** How often the pump was asked for its records of each extended bolus Harmonic sent, and when last. */
    private val asks = HashMap<String, Pair<Int, Long>>()

    /** Once what an extended bolus gives at once is in, what is to come is only in the pump's history, so that is asked for at once, not at its next turn. */
    private fun askForExtended(requests: BolusRequests) {
        if (!pump.connected() || requests.current() != null) return
        for (sent in requests.extended()) {
            if (sent.pumpBolusId in stopped || sent.pumpBolusId == recordedExtended?.pumpBolus) continue
            val (times, last) = asks[sent.id] ?: (0 to 0L)
            if (times >= ASK_AT_MOST || clockMs() - last < ASK_EVERY_MS) continue
            asks[sent.id] = times + 1 to clockMs()
            pump.ask()
        }
    }

    override fun refresh() {
        val requests = requests()
        requests?.let(::askForExtended)
        val settings = HarmonicSuggestions.settings(context).settings
        val waiting = runCatching { preBoluses.waiting() }.getOrNull()
        state = state.copy(
            nowMs = clockMs(),
            zone = ZoneId.systemDefault(),
            bolusAllowed = requests != null && Prefs(context).insulinDeliveryActions(),
            bolus = requests?.current(),
            extended = running(),
            suggestion = HarmonicSuggestions.shown,
            carbsNeeded = HarmonicSuggestions.shownCarbs,
            currentSuggestion = HarmonicSuggestions.current,
            currentCarbs = HarmonicSuggestions.currentCarbs,
            forecast = forecastNow(standing(), settings).let {
                // No amount of a bolus shows while a tuning round runs.
                if (it is ForecastNow.Answer && it.suggested > 0 && roundRuns()) it.copy(suggested = 0, mutedUntil = if (it.carbsNeeded > 0) it.mutedUntil else null) else it
            },
            carbsOnBoard = carbsLeft()?.let { CarbsOnBoard(it.grams.roundToInt(), it.reading.toEpochMilli()) },
            insulinOnBoard = insulinLeft()?.let { InsulinOnBoard(it.bolus, it.basal, it.at.toEpochMilli(), it.newest?.pumpId, it.newest?.time?.toEpochMilli()) },
            forecastOnChart = settings.forecast,
            preBolus = waiting?.let { PreBolus(it.id, it.sentMs, it.hundredths, it.target, it.belowTarget, it.suggested) },
            preBolusTarget = PreBolusTarget.of(context).target,
        )
    }

    override suspend fun bolus(hundredths: Int, carbs: Int, compared: Compared, later: Later?) =
        send(Outcome.NOT_SENT) { r, id, at -> r.bolus(id, at, hundredths, carbs, later) }.also { kept("bolus", compared, it, later) }
    override suspend fun check(bolusId: String) = send(Outcome.NO_ANSWER) { r, id, at -> r.check(id, at, bolusId) }.also { keep { preBoluses.answered(bolusId, it) } }

    override suspend fun preBolus(hundredths: Int, target: Int, belowTarget: Int, compared: Compared): Answer =
        sendKept(hundredths, 0, PreBoluses.Sending.Start(hundredths, target, belowTarget)).also { kept("pre-bolus", compared, it) }

    override suspend fun finish(preBolus: PreBolus, hundredths: Int, carbs: Int, preBolusLine: Int, compared: Compared): Answer =
        sendKept(hundredths, carbs, PreBoluses.Sending.Finish(hundredths, preBolus.id, carbs, preBolusLine)) { preBoluses.find(preBolus.id)?.suggested.orEmpty() == preBolus.suggested }.also { kept("finish", compared, it) }

    /** What was last worked out with these settings, and as Now shows it: turned into it once for each. */
    private var said: Triple<Standing, SuggestionSettings, ForecastNow>? = null

    private fun forecastNow(s: Standing, settings: SuggestionSettings): ForecastNow =
        said?.takeIf { it.first === s && it.second == settings }?.third ?: asNowShowsIt(s, settings).also { said = Triple(s, settings, it) }

    /** Harmonic's whole answers, by the id the compare step shows them under; the last few only. */
    private val answers = object : LinkedHashMap<String, Comparison.Answer>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Comparison.Answer>?) = size > KEEP_ANSWERS
    }

    /** Harmonic's own figure worked out afresh for the compare step; its whole answer is kept under the id it is shown with. */
    override suspend fun askHarmonic(carbs: Int, target: Int, finishing: PreBolus?): HarmonicAnswer {
        val id = UUID.randomUUID().toString()
        val said = try {
            harmonic(carbs, target, finishing?.id)
        } catch (e: Exception) {
            Comparison.NoAnswer(ForecastAnswer.Cause.FAILED, e)
        }
        val a = when (said) {
            is Comparison.Answer -> said
            is Comparison.Failed -> return HarmonicAnswer(id, error = said.why)
            is Comparison.NoAnswer -> {
                Timber.w(said.error, "Harmonic: no answer for the compare step: %s", said.cause)
                return HarmonicAnswer(id, error = why(said.cause))
            }
        }
        synchronized(answers) { answers[id] = a }
        return HarmonicAnswer(
            id,
            bloodSugar = a.figures.bloodSugar.roundToInt(),
            lowest = a.figures.lowest.roundToInt(),
            bolusInsulinActing = hundredths(a.figures.bolusInsulinActing),
            uncovered = hundredths(a.uncovered),
            carbsOnBoard = a.carbsOnBoard?.roundToInt(),
            required = hundredths(a.required),
            correction = hundredths(a.correction),
            target = a.figures.target.roundToInt(),
        )
    }

    /**
     * One line in the suggestions' record for a bolus sent from the panel ([SentLine]), with Harmonic's whole answer
     * as the compare step showed it. A line not written is logged; the bolus goes on regardless.
     */
    private fun kept(kind: String, compared: Compared, answer: Answer, later: Later? = null) = runCatching {
        val h = compared.harmonic
        keep(SentLine.of(clockMs(), kind, answer, compared.offered, compared.typed, compared.correction, compared.quote, later)
            .put("harmonic", if (h == null) JSONObject.NULL else harmonicJson(h)))
    }.onFailure { Timber.e(it, "Harmonic: the bolus's compare was not recorded") }

    /** Harmonic's whole answer for [shown], or why there was none; what was shown if it is no longer kept. */
    private fun harmonicJson(shown: HarmonicAnswer) = JSONObject().apply {
        val a = synchronized(answers) { answers[shown.id] }
        if (shown.error != null) {
            put("error", shown.error)
        } else if (a != null) {
            put("required", a.required)
            put("correction", a.correction)
            put("uncovered", a.uncovered)
            put("carbRatio", a.carbRatio)
            put("carbsOnBoard", a.carbsOnBoard ?: JSONObject.NULL)
            with(HarmonicSuggestions) { putFigures(a.figures) }
        } else {
            put("required", shown.required?.let { it / 100.0 } ?: JSONObject.NULL)
            put("correction", shown.correction?.let { it / 100.0 } ?: JSONObject.NULL)
            put("uncovered", shown.uncovered?.let { it / 100.0 } ?: JSONObject.NULL)
            put("target", shown.target ?: JSONObject.NULL)
            put("carbsOnBoard", shown.carbsOnBoard ?: JSONObject.NULL)
            put("lowest", shown.lowest ?: JSONObject.NULL)
            put("bolusInsulinActing", shown.bolusInsulinActing?.let { it / 100.0 } ?: JSONObject.NULL)
            put("bloodSugar", shown.bloodSugar ?: JSONObject.NULL)
        }
    }

    override fun suggested(preBolus: PreBolus): Map<String, SuggestedBolus> =
        runCatching { preBoluses.find(preBolus.id) }.onFailure { Timber.e(it, "Harmonic: the pre-bolus record was not read") }.getOrNull()?.suggested ?: preBolus.suggested
    override fun endPreBolus(preBolus: PreBolus) = keep { preBoluses.end(preBolus.id) }
    override fun undoEndPreBolus(preBolus: PreBolus) = keep { preBoluses.undo(preBolus.id) }
    override suspend fun cancel(bolusId: String) = send(Outcome.CANCEL_NO_ANSWER) { r, id, at -> r.cancel(id, at, bolusId) }
        .also { if (it.outcome == Outcome.CANCELED) ended(requests()?.pumpBolusId(bolusId)) }
    override suspend fun stop(extended: RunningExtended) =
        send(Outcome.CANCEL_NO_ANSWER) { r, id, at -> r.stopExtended(id, at, extended.pumpBolus, extended.atOnceMilliunits) }
            .also { if (it.outcome == Outcome.CANCELED) ended(extended.pumpBolus) }

    private fun ended(pumpBolus: Int?) {
        if (pumpBolus != null) stopped += pumpBolus
        refresh()
    }
    /** Logs [grams] eaten now in Harmonic's carb log, which answers a Carbs needed that is up, and [had] in his food diary; nothing is logged for none. */
    override suspend fun logCarbs(grams: Int, had: Had?): Answer = underWay {
        val id = UUID.randomUUID().toString()
        if (grams <= 0) return@underWay Answer(id, Outcome.NOT_LOGGED)
        val at = clockMs()
        val entry = try {
            carbLog(at, grams)
        } catch (e: Exception) {
            Timber.e(e, "Harmonic: the carbs were not logged")
            return@underWay Answer(id, Outcome.NOT_LOGGED)
        }
        HarmonicSuggestions.carbsAnswered(context, Instant.ofEpochMilli(at), grams, stored = true)
        if (had != null) ate(id, at, had)
        refresh()
        Answer(id, Outcome.LOGGED, entry = entry)
    }

    /** His requests for a bolus or carbs from the tap until they are answered: what they record may be nowhere yet. */
    private val underWay = AtomicInteger()

    private suspend fun <T> underWay(request: suspend () -> T): T {
        underWay.incrementAndGet()
        return try { request() } finally { underWay.decrementAndGet() }
    }

    /** The phone may be behind the pump, whose newest records come only once it is asked, so they are given [ASKED_FOR_MS]. */
    override suspend fun recordedSince(sinceMs: Long): Boolean? = try {
        val (history, bolus) = pump.history() to pump.bolus()
        if (!pump.connected()) null else {
            pump.ask()
            withTimeoutOrNull(ASKED_FOR_MS) {
                var said: Boolean? = null
                while (said == null) {
                    delay(250)
                    // Only what the pump said since it was asked.
                    val newest = pump.history()?.takeIf { it !== history } ?: continue
                    val current = pump.bolus()?.takeIf { it !== bolus } ?: continue
                    said = withContext(Dispatchers.IO) { recorded(Instant.ofEpochMilli(sinceMs), newest.lastSequenceNum, current) }
                }
                said
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "Harmonic: whether a bolus or carbs were recorded is not known")
        null
    }

    /** False only when each place one can be recorded in was read and has none. */
    private suspend fun recorded(since: Instant, newest: Long, running: CurrentBolusStatusResponse): Boolean? {
        val requests = requests() ?: return null
        val mine = requests.current()
        val (given, onlyLater) = given(since, newest)
        // The later part of one from before the meal is not a bolus given for it (#324). Its part at once is, while that still went in at the meal.
        val runs = running.status in RUNS && running.bolusId !in onlyLater
        return when {
            mine?.running == true || runs && running.bolusSource != AUTOMATIC || given == true -> true
            requests.loggedCarbs().any { it.time >= since.epochSecond } || carbsEntered(since) -> true
            mine != null || runs || given == null || underWay.get() > 0 -> null
            else -> false
        }
    }

    /**
     * Whether the pump recorded a bolus since [since] that was not an automatic one, and the numbers of the extended boluses whose part at once was over before: the rest of one of those is no new bolus. Null when the phone lacks a record between the last one from before and
     * the pump's [newest]. One from less than [CLOCKS_DIFFER] before counts, as the two clocks are not read closer than that.
     */
    private suspend fun given(since: Instant, newest: Long): Pair<Boolean?, Set<Int>> {
        val dao = HistoryLogDatabase.getDatabase(context).historyLogDao()
        val pump = Prefs(context).currentPumpSid()
        val items = dao.getItemsForTypesSince(pump, listOf(BOLUS, BASAL, AT_ONCE_OVER), (since - LOOKBACK).epochSecond - Dates.JANUARY_1_2008_UNIX_EPOCH).first().sortedBy { it.seqId }
        val dates = pumpClock().inSequence(items.map { it.pumpTimeSec }, Instant.ofEpochMilli(clockMs()))
        val before = items.zip(dates).lastOrNull { (_, date) -> date != null && date.latest <= since - CLOCKS_DIFFER }?.first?.seqId ?: return null to emptySet()
        val earlier = items.filter { it.seqId <= before && it.typeId != BASAL }.mapNotNull { it.parse() }
        val over = earlier.filter { it is BolusCompletedHistoryLog || it is BolusDeliveryHistoryLog && it.deliveredTotal >= it.requestedNow }.mapNotNullTo(HashSet(), AdvisorHistory::bolusId)
        // Its numbers are read before its records: one that is stored between the two is then missing, not passed over.
        val here = dao.getAllIds(pump, before, newest).toSet()
        val boluses = dao.getRangeForType(pump, BOLUS, before + 1, Long.MAX_VALUE).first().map { it.parse() as? BolusDeliveryHistoryLog }
        return when {
            boluses.any { it != null && it.bolusSource != AUTOMATIC && !(it.requestedLater > 0 && it.bolusID in over) } -> true
            null in boluses || newest < before || !(before..newest).all(here::contains) -> null
            else -> false
        } to (earlier + boluses).filterIsInstance<BolusDeliveryHistoryLog>().filter { it.requestedLater > 0 && it.bolusID in over }.mapTo(HashSet()) { it.bolusID }
    }

    /** Whether carbs were entered in Harmonic's store since [since], for whatever time. created_at is the time on the wall, which a new time zone can put back, so an entry's own moment counts too. */
    private fun carbsEntered(since: Instant): Boolean = StoreReads.read(context) { store ->
        store.rows(
            "select 1 from carb_entries c left join lived_records r on r.kind = 'carb' and r.id = c.id where c.created_at >= ? or r.moment >= ${since.epochSecond} limit 1",
            listOf(LocalDateTime.ofInstant(since, ZoneId.systemDefault()).format(WALL_CLOCK)),
        ).isNotEmpty()
    }

    /** Deliver on Now's card or the Forecast page: [HarmonicSuggestions] sends it only while it is still the live amount. */
    override suspend fun deliver(suggestion: Suggestion, alsoDismissed: Boolean): Answer? =
        HarmonicSuggestions.deliver(context, suggestion, from = "phone", alsoDismissed = alsoDismissed).also { refresh() }

    override fun dismiss(suggestion: Suggestion) {
        scope.launch { HarmonicSuggestions.dismiss(context, suggestion.id); refresh() }
    }

    override fun dismiss(carbs: CarbsNeeded) {
        scope.launch { HarmonicSuggestions.dismissCarbs(context, carbs.id); refresh() }
    }

    /**
     * Sends one new request, [cannot] when the bolus layer's log cannot be read, then reads the
     * bolus in progress again so Now shows what it became.
     */
    private suspend fun send(cannot: Outcome, request: suspend (BolusRequests, String, Long) -> Answer): Answer = underWay {
        val id = UUID.randomUUID().toString()
        val requests = requests() ?: return@underWay Answer(id, cannot)
        withContext(Dispatchers.IO) { request(requests, id, clockMs() / 1000) }.also { refresh() }
    }

    /** A pre-bolus or Finish, sent while it [stands]: written down once the pump takes it, now or at a later check. */
    private suspend fun sendKept(hundredths: Int, carbs: Int, what: PreBoluses.Sending, stands: () -> Boolean = { true }): Answer =
        send(Outcome.NOT_SENT) { r, id, at -> preBoluses.sending(id, what); r.bolus(id, at, hundredths, carbs, stands = stands) }
            .also { keep { preBoluses.answered(it.id, it) } }

    private fun keep(write: () -> Unit) {
        runCatching(write).onFailure { Timber.e(it, "Harmonic: the pre-bolus was not recorded") }
        refresh()
    }

    /** Each once: of two records of one bolus, the latest. An extended one has some every five minutes, and stays where it began (#324). */
    private fun boluses(logs: List<Pair<HistoryLog, Long>>): List<DeliveredBolus> =
        logs.mapNotNull { (log, at) -> (log as? BolusDeliveryHistoryLog)?.let { it to at } }
            .groupBy { (log, _) -> log.bolusID }.values.mapNotNull { records ->
                records.filter { (log, _) -> log.deliveredTotal > 0 }.maxByOrNull { (_, at) -> at }?.let { (log, at) ->
                    DeliveredBolus(log.bolusID, log.deliveredTotal.toLong(), if (log.requestedLater > 0) records.minOf { it.second } else at)
                }
            }

    /** The extended bolus whose later part these records, in the pump's order, have running (#324): what is to come by its last word of it, about every five minutes. */
    private fun extended(logs: List<Pair<HistoryLog, Long>>): RunningExtended? {
        val ends = logs.mapNotNullTo(HashSet()) { (log, _) -> (log as? BolexCompletedHistoryLog)?.bolusId }
        val starts = logs.mapNotNull { (log, at) -> (log as? BolexActivatedHistoryLog)?.let { it.bolusId to at } }.toMap()
        return logs.mapNotNull { (log, at) -> (log as? BolusDeliveryHistoryLog)?.takeIf { it.requestedLater > 0 }?.let { it to at } }
            .groupBy { (log, _) -> log.bolusID }.mapNotNull { (id, records) ->
                val last = records.last().first
                val begun = id in starts || last.deliveredTotal >= last.requestedNow
                val toCome = minOf(last.requestedNow + last.requestedLater - last.deliveredTotal, last.requestedLater)
                if (id in ends || last.bolusDeliveryStatus != BolusDeliveryHistoryLog.BolusDeliveryStatus.STARTED || !begun || toCome <= 0) null
                else RunningExtended(
                    id, (last.requestedNow + last.requestedLater) / 10, last.requestedNow.toLong(), toCome.toLong(),
                    (starts[id] ?: records.first().second) + last.extendedDurationRequested * 60_000L,
                )
            }.maxByOrNull { it.untilMs }
    }

    /**
     * The rates the pump ran, from the one running a day ago. It records one every five minutes: this keeps a step
     * where the rate changed, an unknown one from the last record before a hole, and the latest record.
     */
    private fun basal(logs: List<Pair<HistoryLog, Long>>): List<BasalStep> {
        val steps = logs.mapNotNull { (log, at) -> (log as? BasalDeliveryHistoryLog)?.let { BasalStep(at, it.commandedRate / 1000.0) } }.sortedBy { it.timeMs }
        val dayAgo = clockMs() - DAY_MS
        val day = steps.drop(maxOf(0, steps.indexOfLast { it.timeMs <= dayAgo }))
        val holes = day.zipWithNext { a, b -> if (b.timeMs - a.timeMs > GAP_MS) listOf(BasalStep(a.timeMs, null), b) else listOf(b) }
        val known = (day.take(1) + holes.flatten())
            .fold(mutableListOf<BasalStep>()) { kept, step -> kept.apply { if (isEmpty() || last().unitsPerHour != step.unitsPerHour) add(step) } }
        return if (known.lastOrNull() == day.lastOrNull()) known else known + day.last()
    }

    /** The pump, as [recordedSince] asks it: whether it is [connected], the [ask] itself, and its last answers, a new one each time it gives one. */
    class Asked(val connected: () -> Boolean, val ask: () -> Unit, val history: () -> HistoryLogStatusResponse?, val bolus: () -> CurrentBolusStatusResponse?)

    companion object {
        private var instance: ControlX2Now? = null

        /** The process's one Now: an activity created again, on rotation, gets the same one. */
        fun of(make: () -> ControlX2Now): ControlX2Now = instance ?: make().also { instance = it }

        /** The process's one Now, with quotes from ControlX2's calculator over [ds] and ControlX2's message bus. */
        fun of(context: Context, ds: DataStore, history: LiveData<List<HistoryLogItem>>) = of {
            val app = context.applicationContext
            ControlX2Now(app, history, ControlX2Quotes(ds, pumpCommands(app), { HarmonicBolus.requests(app)?.lastBolus() }), preBoluses = HarmonicPreBolus.of(app), pump = asks(app, ds))
        }

        /** The two reads of the pump, and [ds], where its answers come in. */
        private fun asks(app: Context, ds: DataStore) = Asked(
            { ds.pumpConnected.value == true },
            { pumpCommands(app)(SendType.BUST_CACHE, listOf(HistoryLogStatusRequest(), CurrentBolusStatusRequest())) },
            { ds.historyLogStatus.value }, { ds.bolusCurrentResponse.value },
        )

        private const val ASKED_FOR_MS = 3_000L
        private val CLOCKS_DIFFER = Duration.ofMinutes(1)
        /** Far enough to have a record from before, whatever zone the pump's clock is in: it writes one every five minutes. */
        private val LOOKBACK = Duration.ofDays(1)
        private val RUNS = setOf(CurrentBolusStatus.REQUESTING, CurrentBolusStatus.DELIVERING)
        private val AUTOMATIC = BolusDeliveryHistoryLog.BolusSource.CONTROL_IQ_AUTO_BOLUS
        /** The pump's type ids. */
        private const val BOLUS = 280
        private const val BASAL = 279
        /** The end of a bolus, and of an extended one's part at once. */
        private const val AT_ONCE_OVER = 20
        /** An extended bolus with no word of its end this long after it was to be over is taken to have ended. */
        private const val OVERDUE_MS = 15 * 60_000L
        /** The pump writes the later part's first record a little after what is given at once. */
        private const val ASK_EVERY_MS = 10_000L
        private const val ASK_AT_MOST = 6
        /** A time as Harmonic's store writes it. */
        private val WALL_CLOCK = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        const val DAY_MS = 24 * 60 * 60_000L
        /** Harmonic's answers kept for the compare step: enough for the openings of one bolus. */
        private const val KEEP_ANSWERS = 8
        /** What Now reads of the pump's history, and enough of it for a day's chart: basal every five minutes, and the boluses, automatic ones included, with the start and the end of an extended one's later part. */
        val HISTORY = listOf(BolusDeliveryHistoryLog::class.java, BasalDeliveryHistoryLog::class.java, BolexActivatedHistoryLog::class.java, BolexCompletedHistoryLog::class.java)
        const val HISTORY_ITEMS = 400
    }
}
