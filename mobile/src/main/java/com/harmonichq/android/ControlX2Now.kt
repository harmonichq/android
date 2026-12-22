package com.harmonichq.android

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.LiveData
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.BolusQuotes
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.ControlX2Quotes
import com.harmonichq.bolus.HarmonicBolus
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.PreBoluses
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.SuggestionRecord
import com.harmonichq.oref.CarbsAnswer
import com.harmonichq.oref.ForecastAnswer
import com.harmonichq.oref.Oref0Suggestion
import com.harmonichq.oref.Standing
import com.harmonichq.glucose.Glucose
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.ui.now.ForecastNow
import com.harmonichq.ui.now.NowLink
import com.harmonichq.ui.now.NowState
import com.harmonichq.ui.now.PreBolus
import com.harmonichq.ui.now.CarbsNeeded
import com.harmonichq.ui.now.Compared
import com.harmonichq.ui.now.Oref0Answer
import com.harmonichq.ui.now.Suggestion
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.DataStore
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Now, from Dexcom Share and Harmonic's bolus layer. One per process ([of]): rotation and a
 * recreated activity keep the readings and the requests under way.
 *
 * What the pump reports, and its connection, are the Devices tab's link's
 * ([ControlX2PumpLink]); Now reads them there. The chart's bolus dots are the pump's bolus
 * history ([boluses]), automatic ones included. Glucose is Dexcom Share's ([feed]); every
 * bolus, check and cancel goes through [BolusRequests]; carbs logged without a bolus go in
 * Harmonic's carb log ([carbLog], the engine's store on the phone); and quotes are
 * ControlX2's calculator's ([ControlX2Quotes]). A pre-bolus and its Finish are kept by
 * [preBoluses], the one the watch shares ([HarmonicPreBolus]), once the pump takes them. The
 * Bolus panel's compare step asks oref0 through [oref0] ([HarmonicSuggestions.compare]), and
 * each bolus the panel sends keeps oref0's whole answer, the pump's quote and the typed dose in the
 * suggestions' record ([keep], #123). What was last worked out, for the Forecast row and page, is [standing] (#166).
 *
 * Build it on the main thread.
 */
class ControlX2Now(
    private val context: Context,
    boluses: LiveData<List<HistoryLogItem>>,
    quotes: BolusQuotes,
    private val feed: GlucoseFeed = Glucose.feed(context),
    private val requests: () -> BolusRequests? = { HarmonicBolus.requests(context) },
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val preBoluses: PreBoluses = HarmonicPreBolus.make(context, clockMs),
    private val carbLog: suspend (timeMs: Long, grams: Int) -> Unit = { timeMs, grams -> HarmonicData.logCarbs(context, timeMs, grams.toDouble()) },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val oref0: suspend (grams: Int) -> Result<Oref0Suggestion> = { HarmonicSuggestions.compare(context, it) },
    private val standing: () -> Standing = { HarmonicSuggestions.standing(context) },
    private val keep: (JSONObject) -> Unit = { SuggestionRecord.append(context, it) },
) : NowLink, BolusQuotes by quotes {
    override var state by mutableStateOf(NowState(nowMs = clockMs()))
        private set

    init {
        boluses.observeForever { items -> state = state.copy(bolusTimesMs = items.orEmpty().mapNotNull(::bolusTimeMs)) }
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
            bolusAllowed = requests != null && Prefs(context).insulinDeliveryActions(),
            bolus = requests?.current(),
            suggestion = HarmonicSuggestions.shown,
            carbsNeeded = HarmonicSuggestions.shownCarbs,
            // Not asked for while a pre-bolus is pending: Now pauses it, and there would be no answer.
            forecast = if (waiting != null) ForecastNow.Working else forecastNow(standing(), settings.boluses),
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
        return ForecastNow.Answer(
            ranMs = s.at.toEpochMilli(),
            readingMs = s.reading.toEpochMilli(),
            suggested = (f as? ForecastAnswer.Amount)?.hundredths ?: 0,
            carbsNeeded = asks?.grams ?: 0,
            lowInMinutes = asks?.lowInMinutes,
            headingTo = asks?.headingTo,
            lowest = used?.lowest?.roundToInt(),
            stillNeeded = used?.stillNeeded?.let(::hundredths),
            bolusInsulinActing = used?.bolusInsulinActing?.let(::hundredths),
            bloodSugar = used?.bloodSugar?.roundToInt(),
            target = used?.target?.roundToInt(),
            correctionFactor = used?.correctionFactor?.roundToInt(),
            carbsOnBoard = when (val c = s.carbs) {
                is CarbsAnswer.Needed -> c.carbsOnBoard.roundToInt()
                is CarbsAnswer.None -> c.carbsOnBoard.roundToInt()
                is CarbsAnswer.NoAnswer -> null
            },
            maxOnBoardReached = used?.atMaxOnBoard == true,
            bolusJustGiven = used?.bolusWait == true,
            quiet = s.sleep && boluses,
            line = used?.line?.map { it.roundToInt() },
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

    /** oref0's whole answers, or why it could not answer, by the id the compare step shows them under; the last few only. */
    private val answers = object : LinkedHashMap<String, Result<Oref0Suggestion>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Result<Oref0Suggestion>>?) = size > KEEP_ANSWERS
    }

    /** oref0 asked afresh for the compare step; its whole answer is kept under the id it is shown with. */
    override suspend fun askOref0(carbs: Int): Oref0Answer {
        val id = UUID.randomUUID().toString()
        val asked = try {
            oref0(carbs)
        } catch (e: Exception) {
            Timber.e(e, "Harmonic: oref0 could not answer the compare step")
            Result.failure(e)
        }
        synchronized(answers) { answers[id] = asked }
        val a = asked.getOrElse { return Oref0Answer(id, error = it.message ?: "oref0 could not answer") }
        if (a.error != null) return Oref0Answer(id, error = a.error)
        return Oref0Answer(
            id,
            bg = a.bg?.roundToInt(),
            headingTo = a.eventualBg?.roundToInt(),
            onBoard = a.iob?.let { (it * 100).roundToInt() },
            carbsOnBoard = a.cob?.roundToInt(),
            required = a.insulinReq?.let { (it * 100).roundToInt() },
        )
    }

    /**
     * One line in the suggestions' record for a bolus sent from the panel (#123): the pump's first
     * answer to it, the quote, the dose offered and typed, and oref0's whole answer as the compare
     * step showed it. A line not written is logged; the bolus goes on regardless.
     */
    private fun kept(kind: String, compared: Compared, answer: Answer) = runCatching {
        val q = compared.quote
        val o = compared.oref0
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
            put("oref0", if (o == null) JSONObject.NULL else oref0Json(o))
        })
    }.onFailure { Timber.e(it, "Harmonic: the bolus's compare was not recorded") }

    /** oref0's whole answer for [shown], or why it could not answer; what was shown if it is no longer kept. */
    private fun oref0Json(shown: Oref0Answer): JSONObject {
        val asked = synchronized(answers) { answers[shown.id] }
        val a = asked?.getOrNull() ?: return JSONObject().apply {
            put("error", shown.error ?: asked?.exceptionOrNull()?.message ?: JSONObject.NULL)
            if (asked == null) {
                put("bg", shown.bg ?: JSONObject.NULL)
                put("eventualBg", shown.headingTo ?: JSONObject.NULL)
                put("iob", shown.onBoard?.let { it / 100.0 } ?: JSONObject.NULL)
                put("cob", shown.carbsOnBoard ?: JSONObject.NULL)
                put("insulinReq", shown.required?.let { it / 100.0 } ?: JSONObject.NULL)
            }
        }
        fun list(v: List<Double>?): Any = v?.let { JSONArray(it) } ?: JSONObject.NULL
        return JSONObject().apply {
            put("smbUnits", a.smbUnits)
            put("reason", a.reason)
            put("eventualBg", a.eventualBg ?: JSONObject.NULL)
            put("predictions", JSONObject().apply {
                put("iob", list(a.predictions.iob))
                put("zeroTemp", list(a.predictions.zeroTemp))
                put("cob", list(a.predictions.cob))
                put("uam", list(a.predictions.uam))
            })
            put("insulinReq", a.insulinReq ?: JSONObject.NULL)
            put("bg", a.bg ?: JSONObject.NULL)
            put("iob", a.iob ?: JSONObject.NULL)
            put("cob", a.cob ?: JSONObject.NULL)
            put("informationalTempBasal", a.informationalTempBasal?.let { JSONObject().put("unitsPerHour", it.unitsPerHour).put("minutes", it.minutes) } ?: JSONObject.NULL)
            put("error", a.error ?: JSONObject.NULL)
            put("log", JSONArray(a.log))
            put("carbsReq", a.carbsReq?.let { JSONObject().put("grams", it.grams).put("withinMinutes", it.withinMinutes ?: JSONObject.NULL) } ?: JSONObject.NULL)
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

    private fun bolusTimeMs(item: HistoryLogItem): Long? {
        val log = runCatching { item.parse() }.getOrNull() as? BolusDeliveryHistoryLog ?: return null
        if (log.deliveredTotal <= 0) return null
        return HarmonicData.pumpClock(context).instant(log.pumpTimeSec).toEpochMilli()
    }

    companion object {
        private var instance: ControlX2Now? = null

        /** The process's one Now: an activity created again, on rotation, gets the same one. */
        fun of(make: () -> ControlX2Now): ControlX2Now = instance ?: make().also { instance = it }

        /** The process's one Now, with quotes from ControlX2's calculator over [ds] and ControlX2's message bus. */
        fun of(context: Context, ds: DataStore, boluses: LiveData<List<HistoryLogItem>>) = of {
            val app = context.applicationContext
            ControlX2Now(app, boluses, ControlX2Quotes(ds, pumpCommands(app)), preBoluses = HarmonicPreBolus.of(app))
        }

        const val DAY_MS = 24 * 60 * 60_000L
        /** oref0's answers kept for the compare step: enough for the openings of one bolus. */
        private const val KEEP_ANSWERS = 8
        /** Enough of the pump's bolus history for a day's chart, automatic boluses included. */
        const val BOLUSES = 80
    }
}
