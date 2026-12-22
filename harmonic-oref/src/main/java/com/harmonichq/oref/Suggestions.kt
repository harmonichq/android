package com.harmonichq.oref

import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * What the phone knows at a new reading, for [Suggestions.read]. [inputs] is null with no reading or
 * no pump profile to work from.
 */
data class Moment(
    val now: Instant,
    /** Boluses is on in Settings: a suggested bolus shows and notifies. oref0 is asked either way. */
    val boluses: Boolean,
    /** Carbs is on in Settings, the same way for Carbs needed. */
    val carbs: Boolean,
    /** Control-IQ's Sleep activity is on; null when the pump has not said. Unless it is off a suggestion is quiet ([Live.quiet]). */
    val sleep: Boolean?,
    val pumpConnected: Boolean,
    /** A bolus has been requested and is not delivered yet: being sent, running, or with no answer. */
    val bolusBusy: Boolean,
    /** The pump's own last bolus, asked at this reading, on the phone's clock. */
    val lastBolus: LastBolus,
    val inputs: Oref0Inputs?,
    /** A pre-bolus is pending: sent, and not yet finished, ended or lapsed (#54). */
    val preBolus: Boolean = false,
    /** What could not be read from the pump or the store; null when all of it was. */
    val unread: String? = null,
    /** [Suggestions.bolusesStarted] before any of this was read: one started since counts as [bolusBusy]. */
    val bolusesStarted: Int? = null,
    /** The pump's own On board figure, in units, asked at this reading; null when it did not answer. */
    val onBoard: Double? = null,
) {
    /** Nothing but [inputs] stops oref0: it is asked when they are there, so they are read only then. */
    val clear: Boolean get() = pumpConnected && !bolusBusy && !preBolus && lastBolus != LastBolus.Unknown && unread == null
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
 * [runId] names the run of back-to-back readings it belongs to. [forecast] is the amount and what it
 * came from.
 */
data class Live(
    val runId: String,
    val id: String,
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

/** What was last worked out, for the Forecast row and page on Now, whatever the switches say. */
sealed interface Standing {
    /** Nothing: no answer yet, or the last one was dropped. */
    data object None : Standing

    /** A bolus started, or the pump was running one, when an answer was last to be worked out. */
    data object BolusRunning : Standing

    /** At [at], oref0 failed or could not be asked: [why], with the [error] it threw. */
    data class Failed(val at: Instant, val why: String, val error: Exception? = null) : Standing

    /**
     * Worked out at [at] from the reading of [reading]: the [forecast]'s answer, and oref0's own [answer],
     * which says whether carbs are needed. [rejected]: the pump was already known to have rejected that
     * reading. [sleep]: the pump said Sleep was on.
     */
    data class Answered(
        val at: Instant, val reading: Instant, val forecast: ForecastAnswer, val answer: Oref0Suggestion, val sleep: Boolean, val rejected: Boolean = false,
    ) : Standing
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
 * At each reading [read] asks oref0 whether carbs are needed, then works the bolus out from Harmonic's
 * own forecast ([ForecastSuggestion]), whatever the switches say, unless something stops it:
 * the pump not connected, a bolus requested and not yet delivered, a pre-bolus pending, no answer from
 * the pump about its last bolus, or no numbered reading in the last [goodFor]. The pump's last bolus is always counted in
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
 * What was worked out stands in [standing] until the next one, a bolus, or [expire]: [goodFor] after
 * the reading it used, or once the pump is not connected, it and both runs end, when
 * [expire] is called; [good] tells of the first at once. Ending so is not having nothing to suggest: what was dismissed
 * comes back dismissed, and a run goes on at a reading with one missed before it. Between readings [look] asks for
 * [standing] alone, once [wanted].
 *
 * The caller asks one thing at a time, except [bolusStarted], which may come from another thread
 * while [read] waits on oref0.
 */
class Suggestions(
    private val ask: suspend (Oref0Inputs) -> Oref0Suggestion,
    /** From the inputs, the pump's On board figure, and whether the reading asks for carbs. */
    private val workOut: (Oref0Inputs, Double?, Boolean) -> ForecastAnswer = ForecastSuggestion::at,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val goodFor: Duration = Duration.ofMinutes(10),
) {
    /** What was last worked out, whatever the switches say. */
    @Volatile var standing: Standing = Standing.None
        private set

    @Volatile var live: Live? = null
        private set

    /** Carbs needed while oref0 asks for carbs, dismissed or not. */
    @Volatile var carbs: CarbsLive? = null
        private set

    /** Counts boluses started, so an answer worked out while one started is thrown away. */
    private val bolusStarts = AtomicInteger()

    /** Boluses started so far, for [Moment.bolusesStarted]. */
    val bolusesStarted: Int get() = bolusStarts.get()

    /** Dismissed, and no reading since has had nothing to suggest. It outlasts the run. */
    private var dismissed = false

    /** The grams of the Carbs needed he dismissed, the same way; null with none. */
    private var dismissedGrams: Int? = null

    /** The suggestion Deliver took, until a reading, a bolus or [expire] settles that it is no longer current. */
    private var taken: Taken? = null

    /** What Deliver took, and what stood then: a bolus permitted since has dropped the second. */
    private class Taken(val live: Live, val standing: Standing)

    /** The runs [expire] ended, for the next reading to go on with. */
    private class Lapsed(val bolusRun: String?, val carbsRun: String?, val reading: Instant)
    private var lapsed: Lapsed? = null

    /** When the reading behind the two runs was taken; null once [expire] has ended them. */
    private var reading: Instant? = null
    private var lookedAt: Instant? = null

    /** A new reading: the suggestion's change and Carbs needed's, from one answer. */
    suspend fun read(moment: Moment): Reading {
        val started = bolusStarts.get()
        val said = say(moment)
        return synchronized(this) {
            taken = null
            val answered = said as? Standing.Answered
            val before = lapsed ?: reading?.let { Lapsed(live?.runId, carbs?.runId, it) }
            val goesOn = before?.takeIf { answered != null && Duration.between(it.reading, answered.reading) <= ONE_MISSED }
            lapsed = null
            if (bolusStarts.get() != started) return Reading(Change.Nothing, CarbsChange.Nothing)
            standing = said
            reading = answered?.reading
            Reading(
                settle(answered?.forecast, moment.boluses, quiet = moment.sleep != false, goesOn?.bolusRun),
                settleCarbs(answered?.answer, moment.carbs, goesOn?.carbsRun),
                answered?.forecast ?: (said as? Standing.Failed)?.error?.let { ForecastAnswer.NoAnswer(ForecastAnswer.Cause.FAILED, it) },
            )
        }
    }

    /**
     * Whether [look] is wanted at [now]: nothing stands, or a bolus was running, and the last look was
     * a while ago. True counts as that look.
     */
    fun wanted(now: Instant): Boolean = synchronized(this) {
        if (standing != Standing.None && standing != Standing.BolusRunning) return false
        if (lookedAt?.let { Duration.between(it, now) < LOOK_EVERY } == true) return false
        lookedAt = now
        true
    }

    /** The answer between readings, for [standing] alone: it changes no run, and gives way to a reading's answer. */
    suspend fun look(moment: Moment) {
        val started = bolusStarts.get()
        fun gaveWay() = bolusStarts.get() != started || standing is Standing.Answered || standing is Standing.Failed
        if (gaveWay()) return
        val said = say(moment)
        synchronized(this) { if (!gaveWay()) standing = said }
    }

    /** What is worked out at [m], or why nothing was. */
    private suspend fun say(m: Moment): Standing {
        if (!m.pumpConnected || m.preBolus) return Standing.None
        if (m.bolusBusy || m.bolusesStarted?.let { it != bolusStarts.get() } == true) return Standing.BolusRunning
        val inputs = m.inputs
        if (!m.clear || inputs == null) return Standing.Failed(m.now, m.unread ?: "Could not read the pump's history")
        val used = inputs.glucose.maxOfOrNull { it.time }?.takeIf { Duration.between(it, m.now) <= goodFor }
            ?: return Standing.Failed(m.now, "No recent blood sugar number")
        val counted = inputs.counting(m.lastBolus)
        // An error from oref0 is no answer: whether carbs are needed is then not known, so no bolus is worked out either.
        val a = try {
            ask(counted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Standing.Failed(m.now, e.message ?: "oref0 could not answer", e)
        }
        a.error?.let { return Standing.Failed(m.now, it) }
        val forecast = workOut(counted, m.onBoard, a.carbsAsked != null)
        return Standing.Answered(m.now, used, forecast, a, m.sleep == true, rejected = !inputs.glucose.maxBy { it.time }.accepted)
    }

    /** Ends whatever stands on a reading over [goodFor] old, or all of it once the pump is not connected. */
    fun expire(now: Instant, pumpConnected: Boolean): Reading = synchronized(this) {
        val said = standing
        if (!pumpConnected || said is Standing.Answered && old(said.reading, now) || said is Standing.Failed && old(said.at, now)) standing = Standing.None
        if (pumpConnected && !old(reading, now)) return Reading(Change.Nothing, CarbsChange.Nothing)
        reading?.let { lapsed = Lapsed(live?.runId, carbs?.runId, it) }
        reading = null
        taken = null
        Reading(settle(null, on = false, quiet = false), settleCarbs(null, on = false))
    }

    /** Whether the reading behind the two runs is still good at [now]: [expire] ends them, but only when it is called. */
    fun good(now: Instant): Boolean = synchronized(this) { !old(reading, now) }

    private fun old(reading: Instant?, now: Instant) = reading != null && Duration.between(reading, now) > goodFor

    /** Ends everything: both runs and [standing]. A pre-bolus was sent, for one. */
    fun end(): Reading = synchronized(this) {
        standing = Standing.None
        reading = null
        Reading(endBoluses(), endCarbs())
    }

    /** Boluses was turned off: ends its run alone. */
    fun endBoluses(): Change = synchronized(this) {
        taken = null
        lapsed = lapsed?.let { Lapsed(null, it.carbsRun, it.reading) }
        settle(null, on = false, quiet = false)
    }

    /** Carbs was turned off: ends its run alone. */
    fun endCarbs(): CarbsChange = synchronized(this) {
        lapsed = lapsed?.let { Lapsed(it.bolusRun, null, it.reading) }
        settleCarbs(null, on = false)
    }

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

    private fun settleCarbs(answer: Oref0Suggestion?, on: Boolean, run: String? = null): CarbsChange {
        val asks = answer?.carbsAsked
        // Asking for well over what he dismissed starts a new one, which alerts (Connor, 2026-12-21).
        val risen = asks != null && dismissedGrams?.let { asks.grams >= it + DISMISSED_RISE_GRAMS } == true
        if (answer != null && asks == null || risen) dismissedGrams = null
        val req = asks.takeIf { on }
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
            headingTo = answer!!.eventualBg?.roundToInt(),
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
     * A bolus started, from the phone, the watch or the pump: the live suggestion is withdrawn, the
     * answer dropped, and one oref0 is working out now is thrown away. Carbs needed stays, until its
     * reading turns old. With [permitted] the pump has only allowed one, which it may yet refuse:
     * then the one Deliver took can still come back ([notSent]).
     */
    fun bolusStarted(permitted: Boolean = false): Change = synchronized(this) {
        bolusStarts.incrementAndGet()
        if (!permitted) taken = null
        lapsed = lapsed?.let { Lapsed(null, it.carbsRun, it.reading) }
        standing = Standing.BolusRunning
        val was = live ?: return Change.Nothing
        live = null
        Change.Ended(was)
    }

    /** The pump turned out to have rejected the live suggestion's reading: it ends now, before the reading is worked out again. A dismissal is kept. */
    fun readingRejected(): Change = synchronized(this) { settle(null, on = false, quiet = false) }

    /** An amount is a suggestion while Boluses is [on], and nothing to suggest clears a dismissal. No [forecast], or one that could not be worked out, keeps it. */
    private fun settle(forecast: ForecastAnswer?, on: Boolean, quiet: Boolean, run: String? = null): Change {
        if (forecast is ForecastAnswer.None) dismissed = false
        val was = live
        if (!on || forecast !is ForecastAnswer.Amount) {
            live = null
            return if (was != null) Change.Ended(was) else Change.Nothing
        }
        val next = Live(
            runId = run ?: newId(),
            id = newId(),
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
     * [goodFor] old at [now].
     */
    fun take(id: String, now: Instant): Live? = synchronized(this) {
        if (old(reading, now)) return null
        val l = live?.takeIf { it.id == id && !it.dismissed } ?: return null
        live = null
        taken = Taken(l, standing)
        l
    }

    /**
     * The bolus Deliver took [id] for was not sent: its suggestion is live again, as it was, and the
     * answer it came from stands again, unless something has settled since that it is no longer current. Whether it is.
     */
    fun notSent(id: String): Boolean = synchronized(this) {
        val t = taken?.takeIf { it.live.id == id } ?: return false
        taken = null
        live = t.live
        standing = t.standing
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

        /** Readings this close, at five minutes each, have one missing between them at most. */
        private val ONE_MISSED: Duration = Duration.ofMinutes(12)

        /** Carbs needed that he dismissed comes back when oref0 asks for this many grams more. */
        const val DISMISSED_RISE_GRAMS = 10

        /** How long after one [look] the next is wanted. */
        private val LOOK_EVERY: Duration = Duration.ofSeconds(30)

        /** The pump's last bolus and a history row this close together are the same bolus. */
        private val SAME_BOLUS: Duration = Duration.ofSeconds(120)
    }
}
