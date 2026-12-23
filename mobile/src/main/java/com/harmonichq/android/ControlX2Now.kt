package com.harmonichq.android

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
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.PreBoluses
import com.harmonichq.clock.PumpClock
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.SuggestionRecord
import com.harmonichq.suggestions.CarbsAnswer
import com.harmonichq.suggestions.CarbsLeft
import com.harmonichq.suggestions.Comparison
import com.harmonichq.suggestions.ForecastAnswer
import com.harmonichq.suggestions.Standing
import com.harmonichq.glucose.Glucose
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.ui.now.BasalStep
import com.harmonichq.ui.now.CarbsOnBoard
import com.harmonichq.ui.now.ForecastNow
import com.harmonichq.ui.now.GAP_MS
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.PreBolus
import com.harmonichq.ui.now.CarbsNeeded
import com.harmonichq.ui.now.Compared
import com.harmonichq.ui.now.HarmonicAnswer
import com.harmonichq.ui.now.Suggestion
import com.harmonichq.ui.pump.DeliveredBolus
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.DataStore
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BasalDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Now, from Dexcom Share and Harmonic's bolus layer. One per process ([of]): rotation and a
 * recreated activity keep the readings and the requests under way.
 *
 * What the pump reports, and its connection, are the Devices tab's link's
 * ([ControlX2PumpLink]); Now reads them there. The chart's bolus dots, automatic ones included, and its
 * basal are the pump's history ([history]). Glucose is Dexcom Share's ([feed]); every
 * bolus, check and cancel goes through [BolusRequests]; carbs logged without a bolus go in
 * Harmonic's carb log ([carbLog], the engine's store on the phone); and quotes are
 * ControlX2's calculator's ([ControlX2Quotes]). A pre-bolus and its Finish are kept by
 * [preBoluses], the one the watch shares ([HarmonicPreBolus]), once the pump takes them. The
 * Bolus panel's compare step asks for Harmonic's own figure through [harmonic] ([HarmonicSuggestions.compare]), and
 * each bolus the panel sends keeps that whole answer, the pump's quote and the typed dose in the
 * suggestions' record ([keep], #123). What was last worked out, for Lowest and the Forecast page, is [standing] (#166),
 * and carbs on board, which no bolus pauses, are [carbsLeft].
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
    private val carbLog: suspend (timeMs: Long, grams: Int) -> Unit = { timeMs, grams -> HarmonicData.logCarbs(context, timeMs, grams.toDouble()) },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val harmonic: suspend (grams: Int, preBolus: String?) -> Comparison = { grams, preBolus -> HarmonicSuggestions.compare(context, grams, preBolus) },
    private val standing: () -> Standing = { HarmonicSuggestions.standing(context) },
    private val keep: (JSONObject) -> Unit = { SuggestionRecord.append(context, it) },
    private val roundRuns: () -> Boolean = { roundPausesBoluses(context) },
    private val carbsLeft: () -> CarbsLeft? = { HarmonicSuggestions.carbsLeft },
    private val pumpClock: () -> PumpClock = { HarmonicData.pumpClock(context) },
) : NowLink, BolusQuotes by quotes {
    override var state by mutableStateOf(NowState(nowMs = clockMs()))
        private set

    init {
        scope.launch {
            history.asFlow().collectLatest { items ->
                val (boluses, basal) = withContext(Dispatchers.IO) {
                    val logs = items.sortedBy { it.seqId }.mapNotNull { runCatching { it.parse() }.getOrNull() }
                    // In the pump's own order, which says which side of a set clock each is from.
                    val moments = pumpClock().moments(logs.map { it.pumpTimeSec }, Instant.ofEpochMilli(clockMs()))
                    val dated = logs.zip(moments) { log, at -> log to at.toEpochMilli() }
                    boluses(dated) to basal(dated)
                }
                state = state.copy(boluses = boluses, basal = basal)
            }
        }
        scope.launch {
            feed.changes.collect {
                val readings = withContext(Dispatchers.IO) { feed.since(clockMs() - DAY_MS) }
                state = state.copy(readings = readings)
            }
        }
    }

    override fun refresh() {
        val requests = requests()
        val settings = HarmonicSuggestions.settings(context).settings
        val waiting = runCatching { preBoluses.waiting() }.getOrNull()
        state = state.copy(
            nowMs = clockMs(),
            zone = ZoneId.systemDefault(),
            bolusAllowed = requests != null && Prefs(context).insulinDeliveryActions(),
            bolus = requests?.current(),
            suggestion = HarmonicSuggestions.shown,
            carbsNeeded = HarmonicSuggestions.shownCarbs,
            // Not asked for while a pre-bolus is pending: Now pauses it, and there would be no answer.
            forecast = if (waiting != null) ForecastNow.Working else forecastNow(standing(), settings.boluses).let {
                // No amount of a bolus shows while a tuning round runs.
                if (it is ForecastNow.Answer && it.suggested > 0 && roundRuns()) it.copy(suggested = 0) else it
            },
            carbsOnBoard = carbsLeft()?.let { CarbsOnBoard(it.grams.roundToInt(), it.reading.toEpochMilli()) },
            forecastOnChart = settings.forecast,
            preBolus = waiting?.let { PreBolus(it.id, it.sentMs, it.hundredths, it.target, it.belowTarget) },
            preBolusTarget = PreBolusTarget.of(context).target,
        )
    }

    override suspend fun bolus(hundredths: Int, carbs: Int, compared: Compared) =
        send(Outcome.NOT_SENT) { r, id, at -> r.bolus(id, at, hundredths, carbs) }.also { kept("bolus", compared, it) }
    override suspend fun check(bolusId: String) = send(Outcome.NO_ANSWER) { r, id, at -> r.check(id, at, bolusId) }.also { keep { preBoluses.answered(bolusId, it) } }

    override suspend fun preBolus(hundredths: Int, target: Int, belowTarget: Int, compared: Compared): Answer =
        sendKept(hundredths, 0, PreBoluses.Sending.Start(hundredths, target, belowTarget)).also { kept("pre-bolus", compared, it) }

    override suspend fun finish(preBolus: PreBolus, hundredths: Int, carbs: Int, preBolusLine: Int, compared: Compared): Answer =
        sendKept(hundredths, carbs, PreBoluses.Sending.Finish(hundredths, preBolus.id, carbs, preBolusLine)).also { kept("finish", compared, it) }

    /** What was last worked out with Boluses on or off, and as Now shows it: turned into it once for each. */
    private var said: Triple<Standing, Boolean, ForecastNow>? = null

    private fun forecastNow(s: Standing, boluses: Boolean): ForecastNow = said?.takeIf { it.first === s && it.second == boluses }?.third ?: when (s) {
        Standing.None -> ForecastNow.Working
        Standing.BolusRunning -> ForecastNow.Paused(ForecastNow.Cause.BolusRunning)
        is Standing.Failed -> ForecastNow.NoAnswer(s.at.toEpochMilli(), s.at.toEpochMilli(), s.why)
        is Standing.Answered -> answered(s, boluses)
    }.also { said = Triple(s, boluses, it) }

    private fun answered(s: Standing.Answered, boluses: Boolean): ForecastNow {
        val f = s.forecast
        val asks = s.carbs as? CarbsAnswer.Needed
        // Carbs needed stands without a forecast: its card is up, and opens the page.
        if (f is ForecastAnswer.NoAnswer && asks == null) return ForecastNow.NoAnswer(s.at.toEpochMilli(), s.reading.toEpochMilli(), why(f.cause))
        val used = when (f) {
            is ForecastAnswer.Amount -> f.figures
            is ForecastAnswer.None -> f.figures
            is ForecastAnswer.NoAnswer -> null
        }
        // Both answers come from one line and one profile: Carbs needed has them when the pump's On board, which only the bolus needs, is missing.
        val line = used?.line ?: asks?.line
        val lowest = used?.lowest ?: asks?.lowest
        return ForecastNow.Answer(
            ranMs = s.at.toEpochMilli(),
            readingMs = s.reading.toEpochMilli(),
            suggested = (f as? ForecastAnswer.Amount)?.hundredths ?: 0,
            carbsNeeded = asks?.grams ?: 0,
            lowInMinutes = asks?.lowInMinutes,
            lowest = lowest?.roundToInt(),
            // The line's first value is five minutes ahead.
            lowestInMinutes = line?.let { (it.indexOf(lowest) + 1) * 5 },
            stillNeeded = used?.stillNeeded?.let(::hundredths),
            bolusInsulinActing = used?.bolusInsulinActing?.let(::hundredths),
            bloodSugar = (used?.bloodSugar ?: asks?.bloodSugar)?.roundToInt(),
            target = used?.target?.roundToInt(),
            correctionFactor = (used?.correctionFactor ?: asks?.correctionFactor)?.roundToInt(),
            carbsOnBoard = when (val c = s.carbs) {
                is CarbsAnswer.Needed -> c.carbsOnBoard.roundToInt()
                is CarbsAnswer.None -> c.carbsOnBoard.roundToInt()
                is CarbsAnswer.NoAnswer -> null
            },
            maxOnBoardReached = used?.atMaxOnBoard == true,
            bolusJustGiven = used?.bolusWait == true,
            quiet = s.sleep && boluses,
            line = line?.map { it.roundToInt() },
            checked = !s.rejected && (f as? ForecastAnswer.None)?.stop !in UNUSABLE && s.carbs !is CarbsAnswer.NoAnswer,
        )
    }

    /** Why the forecast gave no answer, as the page says it. */
    private fun why(cause: ForecastAnswer.Cause) = when (cause) {
        ForecastAnswer.Cause.FAILED -> "Could not work out the forecast"
        ForecastAnswer.Cause.VALUE_MISSING -> "Could not read the pump's On board or profile"
        ForecastAnswer.Cause.CORRECTION_FACTOR -> "The pump's correction factor is 0"
        ForecastAnswer.Cause.NOT_WARMED_UP -> "Not enough blood sugar history yet"
    }

    private fun hundredths(units: Double) = (units * 100).roundToInt()

    /** Harmonic's whole answers, by the id the compare step shows them under; the last few only. */
    private val answers = object : LinkedHashMap<String, Comparison.Answer>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Comparison.Answer>?) = size > KEEP_ANSWERS
    }

    /** Harmonic's own figure worked out afresh for the compare step; its whole answer is kept under the id it is shown with. */
    override suspend fun askHarmonic(carbs: Int, finishing: PreBolus?): HarmonicAnswer {
        val id = UUID.randomUUID().toString()
        val said = try {
            harmonic(carbs, finishing?.id)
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
     * One line in the suggestions' record for a bolus sent from the panel (#123): the pump's first
     * answer to it, the quote, the dose offered and typed, and Harmonic's whole answer as the compare
     * step showed it. A line not written is logged; the bolus goes on regardless.
     */
    private fun kept(kind: String, compared: Compared, answer: Answer) = runCatching {
        val q = compared.quote
        val h = compared.harmonic
        keep(JSONObject().apply {
            put("t", clockMs())
            put("what", "panel")
            put("kind", kind)
            put("bolusId", answer.id)
            put("firstOutcome", answer.outcome.wire)
            put("offered", compared.offered)
            put("typed", compared.typed ?: JSONObject.NULL)
            // Off, the quote's forBloodSugar and onBoard are the amounts not used (#165).
            put("correction", compared.correction)
            put("quote", JSONObject().apply {
                put("carbs", q.carbs)
                put("bloodSugar", q.bloodSugar ?: JSONObject.NULL)
                put("hundredths", q.hundredths)
                put("forCarbs", q.forCarbs)
                put("forBloodSugar", q.forBloodSugar)
                put("onBoard", q.onBoard)
                put("carbRatio", q.carbRatio)
                put("target", q.target)
                put("correctionFactor", q.correctionFactor)
            })
            put("harmonic", if (h == null) JSONObject.NULL else harmonicJson(h))
        })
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

    override fun endPreBolus(preBolus: PreBolus) = keep { preBoluses.end(preBolus.id) }
    override fun undoEndPreBolus(preBolus: PreBolus) = keep { preBoluses.undo(preBolus.id) }
    override suspend fun cancel(bolusId: String) = send(Outcome.CANCEL_NO_ANSWER) { r, id, at -> r.cancel(id, at, bolusId) }
    /** Logs [grams] eaten now in Harmonic's carb log; nothing is logged for none. */
    override suspend fun logCarbs(grams: Int): Answer {
        val id = UUID.randomUUID().toString()
        if (grams <= 0) return Answer(id, Outcome.NOT_LOGGED)
        return try {
            carbLog(clockMs(), grams)
            Answer(id, Outcome.LOGGED)
        } catch (e: Exception) {
            Timber.e(e, "Harmonic: the carbs were not logged")
            Answer(id, Outcome.NOT_LOGGED)
        }
    }

    /** Deliver on Now's card: [HarmonicSuggestions] sends it only while it is still the live amount. */
    override suspend fun deliver(suggestion: Suggestion): Answer? =
        HarmonicSuggestions.deliver(context, suggestion, from = "phone").also { refresh() }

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
    private suspend fun send(cannot: Outcome, request: suspend (BolusRequests, String, Long) -> Answer): Answer {
        val id = UUID.randomUUID().toString()
        val requests = requests() ?: return Answer(id, cannot)
        return withContext(Dispatchers.IO) { request(requests, id, clockMs() / 1000) }.also { refresh() }
    }

    /** A pre-bolus or Finish: written down once the pump takes it, now or at a later check. */
    private suspend fun sendKept(hundredths: Int, carbs: Int, what: PreBoluses.Sending): Answer =
        send(Outcome.NOT_SENT) { r, id, at -> preBoluses.sending(id, what); r.bolus(id, at, hundredths, carbs) }
            .also { keep { preBoluses.answered(it.id, it) } }

    private fun keep(write: () -> Unit) {
        runCatching(write).onFailure { Timber.e(it, "Harmonic: the pre-bolus was not recorded") }
        refresh()
    }

    /** Each once: of two records of one bolus, the latest. */
    private fun boluses(logs: List<Pair<HistoryLog, Long>>): List<DeliveredBolus> =
        logs.mapNotNull { (log, at) -> (log as? BolusDeliveryHistoryLog)?.takeIf { it.deliveredTotal > 0 }?.let { DeliveredBolus(it.bolusID, it.deliveredTotal.toLong(), at) } }
            .groupBy { it.id }.values.map { records -> records.maxBy { it.timeMs } }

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

    companion object {
        private var instance: ControlX2Now? = null

        /** The process's one Now: an activity created again, on rotation, gets the same one. */
        fun of(make: () -> ControlX2Now): ControlX2Now = instance ?: make().also { instance = it }

        /** The process's one Now, with quotes from ControlX2's calculator over [ds] and ControlX2's message bus. */
        fun of(context: Context, ds: DataStore, history: LiveData<List<HistoryLogItem>>) = of {
            val app = context.applicationContext
            ControlX2Now(app, history, ControlX2Quotes(ds, pumpCommands(app)), preBoluses = HarmonicPreBolus.of(app))
        }

        const val DAY_MS = 24 * 60 * 60_000L
        /** Harmonic's answers kept for the compare step: enough for the openings of one bolus. */
        private const val KEEP_ANSWERS = 8
        /** The stops that say the reading itself could not be used: the rest are about a bolus. */
        private val UNUSABLE = setOf(ForecastAnswer.Stop.SENSOR_ERROR, ForecastAnswer.Stop.READING_AGE, ForecastAnswer.Stop.GLUCOSE_UNCHANGED, ForecastAnswer.Stop.READING_REJECTED)
        /** What Now reads of the pump's history, and enough of it for a day's chart: basal every five minutes, and the boluses, automatic ones included. */
        val HISTORY = listOf(BolusDeliveryHistoryLog::class.java, BasalDeliveryHistoryLog::class.java)
        const val HISTORY_ITEMS = 400
    }
}
