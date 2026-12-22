package com.harmonichq.oref

import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

/**
 * What the phone knows at a new reading, for [Suggestions.at]. [inputs] is null with no reading or
 * no pump profile to work from.
 */
data class Moment(
    val now: Instant,
    /** Suggestions is on in Settings. */
    val on: Boolean,
    /** Control-IQ's Sleep activity is on: a suggestion is quiet ([Live.quiet]). */
    val sleep: Boolean,
    val pumpConnected: Boolean,
    /** A bolus has been requested and is not delivered yet: being sent, running, or with no answer. */
    val bolusBusy: Boolean,
    /** The pump's own last bolus, asked at this reading, on the phone's clock. */
    val lastBolus: LastBolus,
    val inputs: Oref0Inputs?,
    /** A pre-bolus is pending: sent, and not yet finished, ended or lapsed (#54). */
    val preBolus: Boolean = false,
    /** The pump's own On board figure, in units, asked at this reading; null when it did not answer. */
    val onBoard: Double? = null,
) {
    /** Nothing but [inputs] stops a suggestion: oref0 is asked when they hold a reading still good, so they are read only then. */
    val clear: Boolean get() = on && pumpConnected && !bolusBusy && !preBolus && lastBolus != LastBolus.Unknown
}

/** The pump's answer, at this reading, about its last bolus. */
sealed interface LastBolus {
    /** The pump did not answer: a bolus it just delivered may be missing, so nothing is suggested. */
    data object Unknown : LastBolus
    /** The pump answered, with no bolus that delivered insulin. */
    data object None : LastBolus
    data class Delivered(val bolus: Bolus) : LastBolus
}

/**
 * The live suggestion. [id] names this reading's amount, so Deliver sends only what is on screen;
 * [runId] names the run of back-to-back readings it belongs to. [reading] is when the reading it was
 * worked out from was taken. [forecast] is the amount and what it came from.
 */
data class Live(
    val runId: String,
    val id: String,
    val reading: Instant,
    val forecast: ForecastAnswer.Amount,
    val dismissed: Boolean,
    /** Control-IQ's Sleep is on: shown on Now, with no notification. */
    val quiet: Boolean = false,
) {
    val hundredths: Int get() = forecast.hundredths
}

/**
 * Carbs needed: oref0's [CarbsReq] while it asks for carbs. [id] names this reading's grams;
 * [runId] the run of back-to-back readings it belongs to. [headingTo] is oref0's eventual BG, mg/dL;
 * [lowInMinutes] how soon oref0 says the carbs are needed.
 */
data class CarbsLive(
    val runId: String,
    val id: String,
    val grams: Int,
    val headingTo: Int?,
    val lowInMinutes: Int?,
    val dismissed: Boolean,
    val answer: Oref0Suggestion,
)

/** What a reading did to Carbs needed, as [Change] does for the suggestion. */
sealed interface CarbsChange {
    data class Started(val live: CarbsLive) : CarbsChange
    data class Updated(val live: CarbsLive) : CarbsChange
    data class Ended(val live: CarbsLive) : CarbsChange
    data object Nothing : CarbsChange
}

/**
 * What one reading did to the suggestion and to Carbs needed, from one answer of oref0's. [forecast] is
 * what the suggestion was settled by; null when nothing was worked out, or it was thrown away.
 */
data class Reading(val bolus: Change, val carbs: CarbsChange, val forecast: ForecastAnswer? = null)

/** What a reading did to the live suggestion. */
sealed interface Change {
    /** A run began: the one moment that alerts. */
    data class Started(val live: Live) : Change
    /** The same run, with this reading's amount. */
    data class Updated(val live: Live) : Change
    /** The run ended: there is nothing more to suggest, or something now stops a suggestion. */
    data class Ended(val live: Live) : Change
    data object Nothing : Change
}

/**
 * Suggested boluses, one run at a time (docs/design/harmonic-app.md, "Suggested boluses").
 * At each reading [at] asks oref0 whether carbs are needed, then works the bolus out from Harmonic's
 * own forecast ([ForecastSuggestion]), unless something stops a suggestion: Suggestions off,
 * the pump not connected, a bolus requested and not yet delivered, a pre-bolus pending, no answer from
 * the pump about its last bolus, or nothing to work from. The pump's last bolus is always counted in
 * oref0's insulin on board, also before the store's history has it (issue #85). A bolus starting
 * ([bolusStarted]) withdraws the live suggestion at once. A suggestion starts when 0.05 U or more is worked out; back-to-back readings with one are
 * one run whose amount updates in place; it ends when there is nothing to suggest, it could not be
 * worked out, carbs are needed at the same reading, or oref0 fails or returns an error, which leaves
 * that unknown. The last lapses when Carbs needed is Harmonic's own (issue #190).
 * Dismiss hides it until a reading has nothing to suggest; Deliver takes it, which ends it unless the bolus was [notSent]. While Control-IQ's Sleep is on
 * a suggestion is quiet: shown on Now with no notification.
 *
 * oref0's answer feeds Carbs needed ([carbs], [read]): a run while oref0 asks for carbs, with the
 * same pauses, dismissed the same way. A bolus starting does not withdraw it.
 *
 * Both runs end [GOOD_FOR] after the reading they stand on, or once the pump is not connected, when
 * [expire] is called; [good] tells of the first at once. Ending so is not having nothing to suggest: what was dismissed
 * comes back dismissed, and a run goes on at a reading with one missed before it.
 *
 * The caller asks one thing at a time, except [bolusStarted], which may come from another thread
 * while [at] waits on oref0.
 */
class Suggestions(
    private val ask: suspend (Oref0Inputs) -> Oref0Suggestion,
    /** From the inputs, the pump's On board figure, and whether the reading asks for carbs. */
    private val workOut: (Oref0Inputs, Double?, Boolean) -> ForecastAnswer = ForecastSuggestion::at,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    @Volatile var live: Live? = null
        private set

    /** Carbs needed while oref0 asks for carbs, dismissed or not. */
    @Volatile var carbs: CarbsLive? = null
        private set

    /** Counts boluses started, so an answer worked out while one started is thrown away. */
    private val bolusStarts = AtomicInteger()

    /** Dismissed, and no reading since has had nothing to suggest. It outlasts the run. */
    private var dismissed = false

    /** The grams of the Carbs needed he dismissed, the same way; null with none. */
    private var dismissedGrams: Int? = null

    /** The suggestion Deliver took, until a reading, a bolus or [expire] settles that it is no longer current. */
    private var taken: Live? = null

    /** The runs [expire] ended, for the next reading to go on with. */
    private class Lapsed(val bolusRun: String?, val carbsRun: String?, val reading: Instant)
    private var lapsed: Lapsed? = null

    /** When the reading behind the two runs was taken; null with none, or once [expire] has ended them. */
    private var reading: Instant? = null

    suspend fun at(moment: Moment): Change = read(moment).bolus

    /** A new reading: the suggestion's change and Carbs needed's, from one answer. None without a reading still good. */
    suspend fun read(moment: Moment): Reading {
        val used = moment.inputs?.glucose?.maxOfOrNull { it.time }?.takeIf { !old(it, moment.now) }
        val inputs = moment.inputs?.takeIf { used != null }
        val started = bolusStarts.get()
        val counted = inputs?.takeIf { moment.clear }?.counting(moment.lastBolus)
        var failed: ForecastAnswer? = null
        // An error from oref0 is no answer: whether carbs are needed is then not known, so no bolus is worked out either.
        val answer = try {
            counted?.let { ask(it) }?.takeIf { it.error == null }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = ForecastAnswer.NoAnswer(ForecastAnswer.Cause.FAILED, e)
            null
        }
        val forecast = answer?.let { workOut(counted!!, moment.onBoard, it.carbsAsked() != null) } ?: failed
        return synchronized(this) {
            taken = null
            val before = lapsed ?: reading?.let { Lapsed(live?.runId, carbs?.runId, it) }
            val goesOn = before?.takeIf { used != null && Duration.between(it.reading, used) <= ONE_MISSED }
            lapsed = null
            if (bolusStarts.get() != started) return Reading(Change.Nothing, CarbsChange.Nothing)
            reading = used
            Reading(settle(forecast, moment.sleep, goesOn?.bolusRun), settleCarbs(answer, goesOn?.carbsRun), forecast)
        }
    }

    /** Ends both runs once their reading is over [GOOD_FOR] old at [now], or the pump is not connected. */
    fun expire(now: Instant, pumpConnected: Boolean): Reading = synchronized(this) {
        if (pumpConnected && !old(reading, now)) return Reading(Change.Nothing, CarbsChange.Nothing)
        reading?.let { lapsed = Lapsed(live?.runId, carbs?.runId, it) }
        reading = null
        taken = null
        Reading(settle(null, quiet = false), settleCarbs(null))
    }

    /** Whether the reading behind the two runs is still good at [now]: [expire] ends them, but only when it is called. */
    fun good(now: Instant): Boolean = synchronized(this) { !old(reading, now) }

    private fun old(reading: Instant?, now: Instant) = reading != null && Duration.between(reading, now) > GOOD_FOR

    /**
     * The Bolus panel's compare step (#123): oref0's answer now, whatever the switch, Sleep, a bolus
     * busy or a pre-bolus pending say, with the pump's last bolus counted as [read] counts it. Null,
     * with oref0 not asked, without inputs or an answer from the pump about its last bolus. The
     * panel's [grams] are a meal eaten as oref0 is asked, so its insulin required covers the same
     * meal as the pump's dose. It changes neither the live suggestion nor Carbs needed.
     */
    suspend fun compare(moment: Moment, grams: Int): Oref0Suggestion? {
        val inputs = moment.inputs ?: return null
        if (moment.lastBolus == LastBolus.Unknown) return null
        val meal = if (grams > 0) inputs.copy(carbs = inputs.carbs + Carbs(inputs.now, grams.toDouble())) else inputs
        return ask(meal.counting(moment.lastBolus))
    }

    /** The carbs an answer asks for: Carbs needed is live for them, and no bolus is suggested with them. */
    private fun Oref0Suggestion.carbsAsked(): CarbsReq? = carbsReq?.takeIf { it.grams >= 1 }

    /** Settles Carbs needed by [answer]; null with none, or an error. */
    private fun settleCarbs(answer: Oref0Suggestion?, run: String? = null): CarbsChange {
        val req = answer?.carbsAsked()
        // Asking for well over what he dismissed starts a new one, which alerts (Connor, 2026-12-21).
        val risen = req != null && dismissedGrams?.let { req.grams >= it + DISMISSED_RISE_GRAMS } == true
        if (answer != null && req == null || risen) dismissedGrams = null
        val was = carbs
        val goesOn = run.takeIf { !risen }
        if (req == null) {
            carbs = null
            return if (was != null) CarbsChange.Ended(was) else CarbsChange.Nothing
        }
        val next = CarbsLive(
            runId = goesOn ?: newId(),
            id = newId(),
            grams = req.grams,
            headingTo = answer.eventualBg?.roundToInt(),
            lowInMinutes = req.withinMinutes,
            dismissed = dismissedGrams != null,
            answer = answer,
        )
        carbs = next
        return if (goesOn == null) CarbsChange.Started(next) else CarbsChange.Updated(next)
    }

    /**
     * Dismiss on Carbs needed: hides it until oref0 answers asking for none, or asks for
     * [DISMISSED_RISE_GRAMS] more than the grams dismissed. False when [id] is not the live one.
     */
    fun dismissCarbs(id: String): Boolean = synchronized(this) {
        val c = carbs?.takeIf { it.id == id } ?: return false
        dismissedGrams = c.grams
        carbs = c.copy(dismissed = true)
        true
    }

    /**
     * A bolus started, from the phone, the watch or the pump: the live suggestion is withdrawn, and
     * an answer oref0 is working out now is thrown away. With [permitted] the pump has only allowed
     * one, which it may yet refuse: then the one Deliver took can still come back ([notSent]).
     */
    fun bolusStarted(permitted: Boolean = false): Change = synchronized(this) {
        bolusStarts.incrementAndGet()
        if (!permitted) taken = null
        lapsed = lapsed?.let { Lapsed(null, it.carbsRun, it.reading) }
        val was = live ?: return Change.Nothing
        live = null
        Change.Ended(was)
    }

    /** The pump turned out to have rejected the live suggestion's reading: it ends now, before the reading is worked out again. A dismissal is kept. */
    fun readingRejected(): Change = synchronized(this) { settle(null, quiet = false) }

    /** An amount is a suggestion, and nothing to suggest clears a dismissal. No [forecast], or one that could not be worked out, keeps it. */
    private fun settle(forecast: ForecastAnswer?, quiet: Boolean, run: String? = null): Change {
        if (forecast is ForecastAnswer.None) dismissed = false
        val was = live
        if (forecast !is ForecastAnswer.Amount) {
            live = null
            return if (was != null) Change.Ended(was) else Change.Nothing
        }
        val next = Live(
            runId = run ?: newId(),
            id = newId(),
            reading = reading!!,
            forecast = forecast,
            dismissed = dismissed,
            quiet = quiet,
        )
        live = next
        return if (run == null) Change.Started(next) else Change.Updated(next)
    }

    /** Dismiss: hides it until a reading has nothing to suggest. False when [id] is not the live amount. */
    fun dismiss(id: String): Boolean = synchronized(this) {
        val l = live?.takeIf { it.id == id } ?: return false
        dismissed = true
        live = l.copy(dismissed = true)
        true
    }

    /**
     * Deliver: the live suggestion if [id] still names it and it is not dismissed, which ends its
     * run; null, and nothing changes, when a new reading changed or ended it, or its reading is over
     * [GOOD_FOR] old at [now].
     */
    fun take(id: String, now: Instant): Live? = synchronized(this) {
        if (old(reading, now)) return null
        val l = live?.takeIf { it.id == id && !it.dismissed } ?: return null
        live = null
        taken = l
        l
    }

    /**
     * The bolus Deliver took [id] for was not sent: its suggestion is live again, as it was, unless
     * something has settled since that it is no longer current. Whether it is.
     */
    fun notSent(id: String): Boolean = synchronized(this) {
        val l = taken?.takeIf { it.id == id } ?: return false
        taken = null
        live = l
        true
    }

    /** These inputs with the pump's last bolus, unless the store's history already has it. */
    private fun Oref0Inputs.counting(last: LastBolus): Oref0Inputs {
        val b = (last as? LastBolus.Delivered)?.bolus?.takeIf { it.time <= now } ?: return this
        if (boluses.any { Duration.between(it.time, b.time).abs() <= SAME_BOLUS }) return this
        return copy(boluses = (boluses + b).sortedBy { it.time })
    }

    companion object {
        /** The pump's smallest bolus step: a suggestion is 0.05 U or more. */
        const val MIN_HUNDREDTHS = 5

        /** How long a reading's answer is good for: as long as Now calls the reading current. */
        private val GOOD_FOR: Duration = Duration.ofMinutes(10)

        /** Readings this close, at five minutes each, have one missing between them at most. */
        private val ONE_MISSED: Duration = Duration.ofMinutes(12)

        /** Carbs needed that he dismissed comes back when oref0 asks for this many grams more. */
        const val DISMISSED_RISE_GRAMS = 10

        /** The pump's last bolus and a history row this close together are the same bolus. */
        private val SAME_BOLUS: Duration = Duration.ofSeconds(120)
    }
}
