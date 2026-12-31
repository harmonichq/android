package com.harmonichq.suggestions

import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * What the phone knows at a new reading, for [Suggestions.read]. [inputs] is null with no reading or
 * no pump profile to work from.
 */
data class Moment(
    val now: Instant,
    /** Boluses is on in Settings: a suggested bolus shows and notifies. It is worked out either way. */
    val boluses: Boolean,
    /** Carbs is on in Settings, the same way for Carbs needed. */
    val carbs: Boolean,
    /** Suggested boluses are muted now: one is quiet ([Live.quiet]). */
    val quiet: Boolean,
    val pumpConnected: Boolean,
    /** A bolus has been requested and is not delivered yet: being sent, running, or with no answer. */
    val bolusBusy: Boolean,
    /** The pump's own last bolus, asked at this reading, on the phone's clock. */
    val lastBolus: LastBolus,
    val inputs: SuggestionInputs?,
    /** Of a decision saved before #399 alone: a pre-bolus was pending, which stopped everything (#54). Since then [SuggestionInputs.preBolus] has its target. */
    val preBolus: Boolean = false,
    /** What could not be read from the pump or the store; null when all of it was. */
    val unread: String? = null,
    /** [Suggestions.bolusesStarted] before any of this was read: one started since counts as [bolusBusy]. */
    val bolusesStarted: Int? = null,
    /** The pump's own On board figure, in units, asked at this reading; null when it did not answer. */
    val onBoard: Double? = null,
    /** Insulin is stopped on the pump, asked at this reading; null when it did not answer. Unless it is false no bolus is suggested. Carbs needed goes on. */
    val pumpStopped: Boolean? = false,
    /** Control-IQ's Exercise is on, asked at this reading; null when the pump did not say its activity. Unless it is false no bolus is suggested. Carbs needed goes on. */
    val exercising: Boolean? = false,
    /** Carbs needed is muted now, the same way ([CarbsLive.quiet]). */
    val carbsQuiet: Boolean = false,
) {
    /** The pump has said all that [inputs] are read with: they are read only then. */
    val heard: Boolean get() = pumpConnected && lastBolus != LastBolus.Unknown && unread == null

    /** Nothing but [inputs] stops an answer. */
    val clear: Boolean get() = heard && !bolusBusy && !preBolus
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
    /** Muted: shown on Now, with no notification. */
    val quiet: Boolean = false,
) {
    val hundredths: Int get() = forecast.hundredths
}

/**
 * Carbs needed, while a reading asks for carbs. [id] names this reading's grams; [runId] the run of
 * back-to-back readings it belongs to. [needed] is the grams and what they came from.
 */
data class CarbsLive(
    val runId: String,
    val id: String,
    val needed: CarbsAnswer.Needed,
    val dismissed: Boolean,
    /** Carbs were logged since it was asked for, and are still in the carb log: it is not to be logged again. */
    val answered: Boolean = false,
    /** Muted: shown on Now, with no notification. */
    val quiet: Boolean = false,
) {
    val grams: Int get() = needed.grams
}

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

    /** At [at], there was nothing to work from: [why]. */
    data class Failed(val at: Instant, val why: String) : Standing

    /**
     * Worked out at [at] from the reading of [reading]: the [forecast]'s answer, and whether [carbs]
     * are needed. [rejected]: the pump was already known to have rejected that
     * reading. [quiet] and [carbsQuiet]: a suggested bolus, and Carbs needed, were muted. [until]: it aims at the target of a
     * pre-bolus whose 30 minutes are up then, and so is this (#399); null with none.
     */
    data class Answered(
        val at: Instant, val reading: Instant, val forecast: ForecastAnswer, val carbs: CarbsAnswer, val quiet: Boolean, val rejected: Boolean = false,
        val carbsQuiet: Boolean = false, val until: Instant? = null,
    ) : Standing
}

/**
 * What one reading did to the suggestion and to Carbs needed. [forecast] is what the suggestion was
 * settled by; null when nothing was worked out, or it was thrown away. [worked] is what a new reading was
 * worked out to either way ([Suggestions.read]), for [DecisionRecord]; null for anything else.
 */
data class Reading(val bolus: Change, val carbs: CarbsChange, val forecast: ForecastAnswer? = null, val worked: WorkedOut? = null)

/** What [Suggestions.read] [said] at a reading. */
data class WorkedOut(
    val said: Standing,
    /** A bolus had started since the pump was asked ([Moment.bolusesStarted]), so [said] is that one is running, unless something came before that. */
    val startedBefore: Boolean,
    /** A bolus started while it was worked out, so [said] was thrown away. */
    val startedDuring: Boolean,
)

/** The [grams] of carbs still to absorb, worked out from the readings to [reading]. */
data class CarbsLeft(val grams: Double, val reading: Instant)

/**
 * The insulin on board at [at], in units, told apart: [bolus], of every bolus, and [basal], given above the profile's rate
 * or, under zero, held back below it. [newest] is the newest bolus counted, null with none. It is only to be shown.
 */
data class InsulinLeft(val bolus: Double, val basal: Double, val at: Instant, val newest: Bolus?)

/** What the Bolus panel's compare step gets from [Suggestions.compare]. */
sealed interface Comparison {
    /**
     * [required] is the insulin for the panel's carbs, at [carbRatio], plus [correction], in units, never under zero.
     * [correction] is the insulin the forecast's lowest calls for less [uncovered], so it can be under zero; where [required]
     * stops at zero it is cut to what the carbs leave, so the two still add up. [uncovered] is the bolus insulin acting
     * that [carbsOnBoard], the grams from earlier meals without the panel's, do not need: all of it when they are not
     * known, null, and always all of a Finish's own pre-bolus. [figures] is what the bolus rule worked out,
     * with the target of the pump's calculator in place of the profile's.
     */
    data class Answer(
        val required: Double, val correction: Double, val uncovered: Double, val carbRatio: Double, val carbsOnBoard: Double?, val figures: ForecastAnswer.Figures,
    ) : Comparison

    /** There was nothing to work from: [why]. */
    data class Failed(val why: String) : Comparison

    /** It could not be worked out. [error] is set for [ForecastAnswer.Cause.FAILED]. */
    data class NoAnswer(val cause: ForecastAnswer.Cause, val error: Exception? = null) : Comparison
}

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
 * At each reading [read] works out whether carbs are needed ([CarbsRequired]), then the bolus
 * ([ForecastSuggestion]), both from Harmonic's own forecast, whatever the switches say, unless something stops it:
 * the pump not connected, a bolus requested and not yet delivered, no answer from
 * the pump about its last bolus, or no numbered reading in the last [goodFor]. The pump's last bolus is always counted in
 * the bolus insulin still acting, also before the store's history has it (issue #85). A bolus starting
 * ([bolusStarted]) withdraws the live suggestion at once. A suggestion starts when 0.05 U or more is worked out; back-to-back readings with one are
 * one run whose amount updates in place; it ends when there is nothing to suggest, it could not be
 * worked out, carbs are needed at the same reading, or whether they are could not be worked out.
 * Dismiss hides it until the next reading (#381); Deliver takes it, which ends it unless the bolus was [notSent]. A dismissed one stays
 * [live], for the Forecast page alone to deliver (#366). One that is muted
 * is quiet: shown on Now with no notification, as Carbs needed is while that is muted (#377). While insulin is stopped on the pump there is none ([pumpStopped], #379),
 * nor while Control-IQ's Exercise is on ([exerciseStarted], #376).
 *
 * While a pre-bolus is pending ([SuggestionInputs.preBolus]) a suggested bolus aims at its target, until its 30 minutes are up or the caller
 * [end]s it: neither [take] nor [good] has it after that. Carbs needed is then as with its switch off, and still stops the bolus (#399).
 *
 * Carbs needed ([carbs], [read]) is a run while readings ask for carbs, with the same pauses,
 * dismissed the same way. A bolus starting does not withdraw it. Carbs logged while it is up dismiss it too ([carbsAnswered]),
 * until that entry is taken out of the carb log or lowered (#317).
 *
 * What was worked out stands in [standing] until the next one, a bolus, or [expire]: [goodFor] after
 * the reading it used, with the pre-bolus whose target it aims at, or once the pump is not connected, it and both runs end, when
 * [expire] is called; [good] tells of the first two at once. Ending so is not an answer: a dismissed Carbs needed
 * comes back dismissed, and a run goes on at a reading with one missed before it. Between readings [look] asks for
 * [standing], once [wanted], and brings a Carbs needed still up into line with it.
 *
 * Carbs on board ([carbsLeft]) are worked out at each reading and look too, when carbs are logged and when the pump's history is fetched ([onBoardChanged]), and wait for no
 * bolus: they need no forecast. A bolus still being delivered is not in them until the pump reports it. The carbs of one that is over
 * count with its insulin, unless the phone has yet to fetch the pump's record of it: until then its insulin alone counts.
 * The bolus and basal in the pump's On board ([insulinLeft]) are worked out with them, for showing alone.
 *
 * The caller asks one thing at a time, except [bolusStarted], which may come from another thread
 * while [read] works a reading out.
 */
class Suggestions(
    private val carbsNeeded: (SuggestionInputs) -> CarbsAnswer = CarbsRequired::at,
    /** From the inputs, the pump's On board figure, and whether the reading asks for carbs. */
    private val workOut: (SuggestionInputs, Double?, Boolean) -> ForecastAnswer = ForecastSuggestion::at,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val goodFor: Duration = Duration.ofMinutes(10),
) {
    /** What was last worked out, whatever the switches say. */
    @Volatile var standing: Standing = Standing.None
        private set

    @Volatile var live: Live? = null
        private set

    /** Carbs needed while readings ask for carbs, dismissed or not. */
    @Volatile var carbs: CarbsLive? = null
        private set

    /** Carbs on board as last worked out. It is no better than its reading: how old that may be is the caller's to say. */
    @Volatile var carbsLeft: CarbsLeft? = null
        private set

    /** Insulin on board as last worked out. It is no better than its moment: how old that may be is the caller's to say. */
    @Volatile var insulinLeft: InsulinLeft? = null
        private set

    /** Counts boluses started, so an answer worked out while one started is thrown away. */
    private val bolusStarts = AtomicInteger()

    /** Boluses started so far, for [Moment.bolusesStarted]. */
    val bolusesStarted: Int get() = bolusStarts.get()

    /** When the reading behind the suggestion he dismissed was taken; null with none, and from the next reading on (#381). It outlasts the run. */
    private var dismissed: Instant? = null

    /** The Carbs needed he dismissed, until a reading asks for none; null with none. */
    private var dismissedCarbs: DismissedCarbs? = null

    /** Carbs needed of [grams] was dismissed: [byHand], or by the carbs he logged. [entry] is those, also when he logged them after his Dismiss (#366). */
    private class DismissedCarbs(val grams: Int, val byHand: Boolean, val entry: Entry?)

    /** An entry of the carb log, as last [seen] there; null while it has yet to get there. */
    private class Entry(val at: Instant, val grams: Int, var seen: Instant?)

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

    /** When the reading behind [live] and [carbs] was taken; null with neither good. */
    val readAt: Instant? get() = synchronized(this) { reading }

    /** A new reading: the suggestion's change and Carbs needed's. */
    fun read(moment: Moment): Reading {
        val started = bolusStarts.get()
        val startedBefore = moment.startedBefore(started)
        val said = say(moment, startedBefore)
        val left = carbsLeft(moment)
        val insulin = insulinLeft(moment)
        return synchronized(this) {
            carbsLeft = left ?: carbsLeft
            insulinLeft = insulin ?: insulinLeft
            taken = null
            val answered = said as? Standing.Answered
            val before = lapsed ?: reading?.let { Lapsed(live?.runId, carbs?.runId, it) }
            val goesOn = before?.takeIf { answered != null && Duration.between(it.reading, answered.reading) <= ONE_MISSED }
            lapsed = null
            val startedDuring = bolusStarts.get() != started
            val worked = WorkedOut(said, startedBefore, startedDuring)
            if (startedDuring) return Reading(Change.Nothing, CarbsChange.Nothing, worked = worked)
            standing = said
            reading = answered?.reading
            // The same reading can come twice, from two sources that date it apart.
            val asksAgain = answered != null && dismissed?.let { Duration.between(it, answered.reading) >= SuggestionHistory.SAME_READING } == true
            if (asksAgain) dismissed = null
            Reading(
                settle(answered?.forecast, moment.boluses, quiet = moment.quiet, goesOn?.bolusRun.takeUnless { asksAgain }),
                settleCarbs(answered?.carbs, on = moment.carbs && moment.inputs?.preBolus == null, goesOn?.carbsRun, quiet = moment.carbsQuiet, takenBack = moment.inputs?.let(::takenBack) == true),
                answered?.forecast,
                worked,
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

    /**
     * The answer between readings, for [standing]. It gives way to a reading's answer, and starts no run.
     * Carbs needed still up after a bolus is worked out again with it, or ended when it asks for none, so its
     * figures are those of [standing]; it lasts no longer for it. No answer leaves it up until its reading turns old.
     */
    fun look(moment: Moment): CarbsChange {
        val started = bolusStarts.get()
        fun gaveWay() = bolusStarts.get() != started || standing is Standing.Answered || standing is Standing.Failed
        if (gaveWay()) return CarbsChange.Nothing
        val said = say(moment, moment.startedBefore(started))
        val left = carbsLeft(moment)
        val insulin = insulinLeft(moment)
        return synchronized(this) {
            carbsLeft = left ?: carbsLeft
            insulinLeft = insulin ?: insulinLeft
            if (gaveWay()) return CarbsChange.Nothing
            standing = said
            val up = carbs
            val answer = (said as? Standing.Answered)?.carbs
            if (up == null || answer == null || answer is CarbsAnswer.NoAnswer) CarbsChange.Nothing else settleCarbs(answer, on = true, up.runId, quiet = moment.carbsQuiet)
        }
    }

    /** Whether a bolus had started since this moment began to be read, by the count of them [now]. */
    private fun Moment.startedBefore(now: Int) = bolusesStarted?.let { it != now } == true

    /** What is worked out at [m], or why nothing was. */
    private fun say(m: Moment, startedBefore: Boolean): Standing {
        if (!m.pumpConnected || m.preBolus) return Standing.None
        if (m.bolusBusy || startedBefore) return Standing.BolusRunning
        val inputs = m.inputs
        if (!m.clear || inputs == null) return Standing.Failed(m.now, m.unread ?: NO_HISTORY)
        return workedOut(m, inputs) ?: Standing.Failed(m.now, NO_READING)
    }

    /** Carbs on board at [m]; null when they cannot be worked out, or the newest reading they count is over [goodFor] old. */
    private fun carbsLeft(m: Moment): CarbsLeft? = m.inputs?.takeIf { m.heard }?.let { carbsLeft(it, m.lastBolus) }

    private fun carbsLeft(read: SuggestionInputs, lastBolus: LastBolus): CarbsLeft? {
        val inputs = read.counting(lastBolus)
        val newest = inputs.glucose.filter { it.accepted }.maxOfOrNull { it.time }?.takeIf { Duration.between(it, inputs.now) <= goodFor } ?: return null
        return runCatching { CarbsOnBoard.of(inputs) }.getOrNull()?.let { CarbsLeft(it, newest) }
    }

    /** Insulin on board at [m]; null when it cannot be worked out. It needs no glucose reading. */
    private fun insulinLeft(m: Moment): InsulinLeft? = m.inputs?.takeIf { m.heard }?.let { insulinLeft(it, m.lastBolus) }

    private fun insulinLeft(read: SuggestionInputs, lastBolus: LastBolus): InsulinLeft? = runCatching { InsulinOnBoard.of(read.counting(lastBolus)) }.getOrNull()

    /** The carb log or the pump's history changed between readings: works [carbsLeft] and [insulinLeft] out again from [inputs], and nothing else. Carbs needed waits for the next reading. */
    fun onBoardChanged(inputs: SuggestionInputs, lastBolus: LastBolus) {
        val left = carbsLeft(inputs, lastBolus)
        val insulin = insulinLeft(inputs, lastBolus)
        synchronized(this) {
            carbsLeft = left ?: carbsLeft
            insulinLeft = insulin ?: insulinLeft
            takenBack(inputs)
        }
    }

    /** Whether the carbs that answered Carbs needed were in the carb log, and by [inputs] no longer are, or are fewer. */
    private fun takenBack(inputs: SuggestionInputs): Boolean {
        val entry = dismissedCarbs?.entry ?: return false
        val seen = entry.seen
        if (inputs.carbs.any { it.source == CarbSource.LOGGED && it.time == entry.at && it.grams >= entry.grams }) {
            if (seen == null || inputs.now > seen) entry.seen = inputs.now
            return false
        }
        // What was read before it was last seen does not count, and one from long ago is no longer read.
        return seen != null && inputs.now > seen && Duration.between(entry.at, inputs.now) < SuggestionHistory.LOOKBACK
    }

    /** Carbs needed and the bolus from [inputs], with the pump's last bolus counted; null with no reading in the last [goodFor]. */
    private fun workedOut(m: Moment, inputs: SuggestionInputs): Standing.Answered? {
        val used = newest(m, inputs) ?: return null
        val counted = inputs.counting(m.lastBolus)
        val needed = carbsNeeded(counted)
        val forecast = when (needed) {
            // Whether carbs are needed is not known, so no bolus is worked out either.
            is CarbsAnswer.NoAnswer -> ForecastAnswer.NoAnswer(needed.cause, needed.error)
            else -> workOut(counted, m.onBoard, needed is CarbsAnswer.Needed).let { f -> stop(m)?.let { f.withNoBolus(it) } ?: f }
        }
        return Standing.Answered(m.now, used, forecast, needed, m.quiet, rejected = !inputs.glucose.maxBy { it.time }.accepted, carbsQuiet = m.carbsQuiet, until = inputs.preBolus?.until)
    }

    /** What at [m] stops any amount, whatever the forecast says; null with nothing. */
    private fun stop(m: Moment) = when {
        m.pumpStopped != false -> ForecastAnswer.Stop.PUMP_STOPPED
        m.exercising == null -> ForecastAnswer.Stop.EXERCISE_UNKNOWN
        m.exercising -> ForecastAnswer.Stop.EXERCISE
        else -> null
    }

    /** When the newest reading was taken; null with none in the last [goodFor]. */
    private fun newest(m: Moment, inputs: SuggestionInputs) = inputs.glucose.maxOfOrNull { it.time }?.takeIf { Duration.between(it, m.now) <= goodFor }

    /** Ends whatever stands on a reading over [goodFor] old, or aims at the target of a pre-bolus that is over, or all of it once the pump is not connected. */
    fun expire(now: Instant, pumpConnected: Boolean): Reading = synchronized(this) {
        val said = standing
        val preBolusOver = preBolusOver(now)
        if (!pumpConnected || preBolusOver || said is Standing.Answered && old(said.reading, now) || said is Standing.Failed && old(said.at, now)) standing = Standing.None
        if (pumpConnected && !preBolusOver && !old(reading, now)) return Reading(Change.Nothing, CarbsChange.Nothing)
        reading?.let { lapsed = Lapsed(live?.runId, carbs?.runId, it) }
        reading = null
        taken = null
        Reading(settle(null, on = false, quiet = false), settleCarbs(null, on = false))
    }

    /** Whether the reading behind the two runs is still good at [now], and so is the pre-bolus whose target [standing] aims at: [expire] ends them, but only when it is called. */
    fun good(now: Instant): Boolean = synchronized(this) { !old(reading, now) && !preBolusOver(now) }

    /** [standing] aims at the target of a pre-bolus whose 30 minutes are up at [now]. */
    private fun preBolusOver(now: Instant) = (standing as? Standing.Answered)?.until?.let { now >= it } == true

    private fun old(reading: Instant?, now: Instant) = reading != null && Duration.between(reading, now) > goodFor

    /** Ends everything: both runs and [standing]. A pre-bolus was sent, or ended by hand, for one. */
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

    /** Insulin was stopped on the pump: ends the suggestion, and the answer that stands has no bolus. Carbs needed goes on. */
    fun pumpStopped(): Change = stopped(ForecastAnswer.Stop.PUMP_STOPPED)

    /** Control-IQ's Exercise started: the same. */
    fun exerciseStarted(): Change = stopped(ForecastAnswer.Stop.EXERCISE)

    private fun stopped(stop: ForecastAnswer.Stop): Change = synchronized(this) {
        (standing as? Standing.Answered)?.let { standing = it.copy(forecast = it.forecast.withNoBolus(stop)) }
        endBoluses()
    }

    /** This answer while [stop] holds: an amount is none, and its figures stay. */
    private fun ForecastAnswer.withNoBolus(stop: ForecastAnswer.Stop) = if (this is ForecastAnswer.Amount) ForecastAnswer.None(stop, figures) else this

    /** Carbs was turned off: ends its run alone. */
    fun endCarbs(): CarbsChange = synchronized(this) {
        lapsed = lapsed?.let { Lapsed(it.bolusRun, null, it.reading) }
        settleCarbs(null, on = false)
    }

    /**
     * The Bolus panel's compare step (#123): the panel's [grams] at the carb ratio in force, plus a correction, whatever the
     * switch, Mute, Exercise, a bolus busy or a pre-bolus pending say. The correction is what [read]'s bolus rule needs now, but down to
     * [target], the one the pump's calculator gave, in mg/dL (#376), and only
     * the insulin acting that earlier carbs do not need comes off (#295), and it can go under zero (#243). For a Finish,
     * [preBolus] is the pump's number for its pre-bolus, which was given for these grams: it comes off in full. The grams are only
     * priced: the forecast and the carbs on board never see them. Missed basal (#378) is for a suggested bolus alone. The live suggestion, Carbs needed and [standing] are left as they were.
     */
    fun compare(moment: Moment, grams: Int, target: Int, preBolus: Int? = null): Comparison {
        val inputs = moment.inputs
        if (inputs == null || moment.lastBolus == LastBolus.Unknown) return Comparison.Failed(NO_HISTORY)
        if (newest(moment, inputs) == null) return Comparison.Failed(NO_READING)
        val counted = inputs.counting(moment.lastBolus).copy(stop = null)
        val carbs = carbsNeeded(counted)
        val worked = when (val f = workOut(counted, moment.onBoard, carbs is CarbsAnswer.Needed)) {
            is ForecastAnswer.Amount -> f.figures
            is ForecastAnswer.None -> f.figures
            is ForecastAnswer.NoAnswer -> return (carbs as? CarbsAnswer.NoAnswer)?.let { Comparison.NoAnswer(it.cause, it.error) } ?: Comparison.NoAnswer(f.cause, f.error)
        }
        // He may be entering the rest of a stopped bolus's carbs now: they use up insulin by the share delivered.
        val carbsOnBoard = if (counted.carbs.any { it.deliveredShare < 1 }) {
            runCatching { CarbsOnBoard.of(counted.copy(carbs = counted.carbs.map { it.copy(grams = it.grams * it.deliveredShare) })) }.getOrNull()
        } else when (carbs) {
            is CarbsAnswer.Needed -> carbs.carbsOnBoard
            is CarbsAnswer.None -> carbs.carbsOnBoard
            is CarbsAnswer.NoAnswer -> null
        }
        val carbRatio = Scheduled.at(inputs.now, inputs.profile)?.carbRatio
        if (worked == null || carbRatio == null) return Comparison.NoAnswer(ForecastAnswer.Cause.VALUE_MISSING)
        val figures = worked.copy(target = target.toDouble(), needed = worked.needed + (worked.target - target) / worked.correctionFactor)
        val forCarbs = grams / carbRatio
        val acting = figures.bolusInsulinActing
        val preBolusActing = counted.boluses.filter { preBolus != null && it.pumpId == preBolus }.sumOf { ForecastSuggestion.acting(it, counted.now) }
        val uncovered = preBolusActing + maxOf(0.0, acting - preBolusActing - (carbsOnBoard ?: 0.0) / carbRatio)
        // [ForecastAnswer.Figures.needed] has all of it off.
        val correction = maxOf(figures.needed + (acting - uncovered), -forCarbs)
        return Comparison.Answer(forCarbs + correction, correction, uncovered, carbRatio, carbsOnBoard, figures)
    }

    /** Carbs are needed while Carbs is [on], and none needed clears a dismissal. No [answer], or one that could not be worked out, keeps it. So do the carbs that dismissed it, until they are [takenBack]; one dismissed by hand is then only to be logged again. */
    private fun settleCarbs(answer: CarbsAnswer?, on: Boolean, run: String? = null, quiet: Boolean = false, takenBack: Boolean = false): CarbsChange {
        val asks = answer as? CarbsAnswer.Needed
        // Asking for well over what he dismissed starts a new one, which alerts (Connor, 2026-12-21).
        val risen = asks != null && dismissedCarbs?.let { asks.grams >= it.grams + DISMISSED_RISE_GRAMS } == true
        val byHand = dismissedCarbs?.takeIf { it.byHand }
        val again = risen || takenBack && byHand == null
        if (answer is CarbsAnswer.None || again) dismissedCarbs = null
        else if (takenBack && byHand != null) dismissedCarbs = DismissedCarbs(byHand.grams, byHand = true, entry = null)
        val req = asks.takeIf { on }
        val was = carbs
        val goesOn = run.takeIf { !again }
        if (req == null) {
            carbs = null
            return if (was != null) CarbsChange.Ended(was) else CarbsChange.Nothing
        }
        val next = CarbsLive(
            runId = goesOn ?: newId(),
            id = newId(),
            needed = req,
            dismissed = dismissedCarbs != null,
            answered = dismissedCarbs?.entry != null,
            quiet = quiet,
        )
        carbs = next
        return if (goesOn == null) CarbsChange.Started(next) else CarbsChange.Updated(next)
    }

    /**
     * Dismiss on Carbs needed: hides it until a reading asks for none, or for
     * [DISMISSED_RISE_GRAMS] more than the grams dismissed. False when neither [id] nor [run] is the live one's.
     */
    fun dismissCarbs(id: String, run: String? = null): Boolean = dismissCarbs(id, run, by = null)

    /**
     * He logged [grams] eaten [at] that second while Carbs needed was up: dismisses the one of [id], or of its [run], until a
     * reading finds them taken out of the carb log or lowered, too. [stored] is a time at which they were in the carb log, null while they have
     * yet to get there. One dismissed by hand stays so, and is [CarbsLive.answered] as long. False as with [dismissCarbs].
     */
    fun carbsAnswered(id: String, run: String, at: Instant, grams: Int, stored: Instant?): Boolean =
        dismissCarbs(id, run, Entry(at.truncatedTo(ChronoUnit.SECONDS), grams, stored))

    private fun dismissCarbs(id: String, run: String?, by: Entry?): Boolean = synchronized(this) {
        val c = carbs?.takeIf { it.id == id || it.runId == run } ?: return false
        val before = dismissedCarbs?.takeIf { c.dismissed }
        val now = if (by == null || before == null) DismissedCarbs(c.grams, byHand = by == null, before?.entry ?: by) else DismissedCarbs(before.grams, before.byHand, before.entry ?: by)
        dismissedCarbs = now
        carbs = c.copy(dismissed = true, answered = now.entry != null)
        true
    }

    /**
     * A bolus started, from the phone, the watch or the pump: the live suggestion is withdrawn, the
     * answer dropped, and one being worked out now is thrown away. Carbs needed stays, until its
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

    /** An amount is a suggestion while Boluses is [on]. */
    private fun settle(forecast: ForecastAnswer?, on: Boolean, quiet: Boolean, run: String? = null): Change {
        val was = live
        if (!on || forecast !is ForecastAnswer.Amount) {
            live = null
            return if (was != null) Change.Ended(was) else Change.Nothing
        }
        val next = Live(
            runId = run ?: newId(),
            id = newId(),
            forecast = forecast,
            dismissed = dismissed != null,
            quiet = quiet,
        )
        live = next
        return if (run == null) Change.Started(next) else Change.Updated(next)
    }

    /**
     * Dismiss: hides it until the next reading, which starts a new run if it still suggests insulin (#381). False when [id] is not the live amount, nor
     * [run] its run, which the watch gives: a reading that arrives as he taps there does not undo it.
     */
    fun dismiss(id: String, run: String? = null): Boolean = synchronized(this) {
        val l = live?.takeIf { it.id == id || it.runId == run } ?: return false
        dismissed = reading
        live = l.copy(dismissed = true)
        true
    }

    /**
     * Deliver: the live suggestion if [id] still names it and it is not dismissed, which ends its
     * run; null, and nothing changes, when a new reading changed or ended it, or its reading is not
     * [good] at [now]. [alsoDismissed] is Deliver on the Forecast page, which takes a dismissed one too (#366).
     */
    fun take(id: String, now: Instant, alsoDismissed: Boolean = false): Live? = synchronized(this) {
        if (!good(now)) return null
        val l = live?.takeIf { it.id == id && (alsoDismissed || !it.dismissed) } ?: return null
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

    /**
     * These inputs with the pump's last bolus, unless the history already has it: one within [SAME_BOLUS] of it.
     * Two with different pump numbers are two boluses, however close (#326). An extended bolus the history has by its number is that bolus,
     * whenever the pump says it was, once what was given and what is to come make all the pump says it gave (#324). Any other with
     * one number over [SAME_BOLUS] apart counts twice: too much insulin counted is the safe way to be wrong.
     */
    private fun SuggestionInputs.counting(last: LastBolus): SuggestionInputs {
        val b = (last as? LastBolus.Delivered)?.bolus?.takeIf { it.time <= now } ?: return this
        fun another(it: Bolus) = it.pumpId != null && b.pumpId != null && it.pumpId != b.pumpId
        if (boluses.any { !it.later && Duration.between(it.time, b.time).abs() <= SAME_BOLUS && !another(it) }) return this
        val same = boluses.filter { it.pumpId != null && it.pumpId == b.pumpId }
        val extended = same.any { !it.later } && (same.any { it.later } || toCome > 0)
        if (extended && same.sumOf { it.units } + toCome > b.units - SAME_AMOUNT) return this
        return copy(boluses = (boluses + b).sortedBy { it.time })
    }

    companion object {
        /** The pump's smallest bolus step: a suggestion is 0.05 U or more. */
        const val MIN_HUNDREDTHS = 5

        private const val NO_HISTORY = "Could not read the pump's history"
        private const val NO_READING = "No recent blood sugar number"

        /** Readings this close, at five minutes each, have one missing between them at most. */
        private val ONE_MISSED: Duration = Duration.ofMinutes(12)

        /** Carbs needed that he dismissed comes back when a reading asks for this many grams more (Connor, 2026-12-22). */
        const val DISMISSED_RISE_GRAMS = 5

        /** How long after one [look] the next is wanted. */
        private val LOOK_EVERY: Duration = Duration.ofSeconds(30)

        /** Two readings of one bolus's units differ by less. */
        private const val SAME_AMOUNT = 0.005

        /** The pump's last bolus and a history row this close together are the same bolus, unless their pump numbers differ. */
        private val SAME_BOLUS: Duration = Duration.ofSeconds(120)
    }
}
