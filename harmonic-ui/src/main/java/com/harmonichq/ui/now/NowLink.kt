package com.harmonichq.ui.now

import com.harmonichq.meals.Had
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.BolusQuotes
import com.harmonichq.bolus.CurrentBolus
import com.harmonichq.bolus.Later
import com.harmonichq.bolus.Quote
import com.harmonichq.bolus.SuggestedBolus
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.ui.pump.DeliveredBolus
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.LocalTime

/**
 * Now as its screens see it: glucose, and the bolus and carbs requests. What the pump last
 * reported comes from the app's [com.harmonichq.ui.pump.PumpLink]. The app's implementation reads
 * glucose from Dexcom Share and sends every request through the bolus layer; the screens know
 * none of that.
 *
 * [state] is read during composition, so an implementation backs it with Compose state.
 * Each request makes its own id and is sent once: Try again is a new request.
 */
interface NowLink : BolusQuotes {
    val state: NowState

    /**
     * Now is on screen. Called when it comes to the front and every second it stays there: reads
     * again what changes without a message, the clock, the bolus in progress and whether a
     * bolus is allowed.
     */
    fun refresh()

    /** A bolus from the Bolus panel, sent with what its confirm step stands on, which is kept with it (#123). [later] is the part of it given over a time after the rest (#324), null for all at once. */
    suspend fun bolus(hundredths: Int, carbs: Int, compared: Compared, later: Later?): Answer
    suspend fun check(bolusId: String): Answer
    suspend fun cancel(bolusId: String): Answer

    /** Stop: ends what is still to come of [extended], whoever sent it (#324). */
    suspend fun stop(extended: RunningExtended): Answer

    /** Logs carbs eaten now. A Carbs needed that is up is answered by them: it goes until a reading asks for none, or he takes them out or lowers them on Day. [had] is what his food diary gets for them (#427): null when it has them already. */
    suspend fun logCarbs(grams: Int, had: Had? = Had.grams(grams)): Answer

    /**
     * Whether a bolus or carbs were recorded since [sinceMs], one given on the pump itself included, but no automatic bolus (#419). Null when that is
     * not known. It asks the pump, which can take 3 seconds, and changes nothing.
     */
    suspend fun recordedSince(sinceMs: Long): Boolean?

    /**
     * Harmonic's own answer now, for the Bolus panel's compare step (#123): worked out fresh, whatever the
     * Suggestions switch says and also while a pre-bolus is pending, with the panel's [carbs] at the
     * carb ratio, a correction down to [target], the one of the quote on show, mg/dL (#376), and for a Finish the pre-bolus it is [finishing]. It never throws: when it cannot be worked out, the answer carries the error.
     */
    suspend fun askHarmonic(carbs: Int, target: Int, finishing: PreBolus?): HarmonicAnswer

    /**
     * Deliver on a suggestion: sends a bolus of its units only if [suggestion] is still the live
     * one with that amount. Null, with nothing sent, when a new reading changed or ended it. One he
     * dismissed is sent only with [alsoDismissed], from the Forecast page (#366).
     */
    suspend fun deliver(suggestion: Suggestion, alsoDismissed: Boolean = false): Answer?

    /** Dismiss: hides [suggestion] until the next reading (#381). */
    fun dismiss(suggestion: Suggestion)

    /** Dismiss on Carbs needed: hides [carbs] until a reading asks for none. */
    fun dismiss(carbs: CarbsNeeded)

    /**
     * A pre-bolus (#54): a bolus of [hundredths] with no carbs, worked out down to [target] mg/dL,
     * [belowTarget] hundredths of it below the pump's target. Once the pump has it (Sent to pump,
     * also after Check again) it is [NowState.preBolus] until finished, ended or lapsed.
     */
    suspend fun preBolus(hundredths: Int, target: Int, belowTarget: Int, compared: Compared): Answer

    /**
     * Finish of [preBolus]: a bolus of [hundredths] for [carbs], [preBolusLine] hundredths taken off
     * for it and for the suggestions delivered since. Sent to pump ends the pre-bolus.
     */
    suspend fun finish(preBolus: PreBolus, hundredths: Int, carbs: Int, preBolusLine: Int, compared: Compared): Answer

    /**
     * [preBolus]'s suggestions as the pump has them now, as [PreBolus.suggested] has them (#399): also once it is no longer pending, as one can be delivered, or confirmed, just before or after it lapses.
     */
    fun suggested(preBolus: PreBolus): Map<String, SuggestedBolus>

    /** X: ends [preBolus] at once. */
    fun endPreBolus(preBolus: PreBolus)

    /** Undo, on the bar X leaves: [preBolus] is pending again, still lapsing from when it was sent. */
    fun undoEndPreBolus(preBolus: PreBolus)

    /** Nothing: no reading, no pump, and a clock that stands still, so a picture of it never changes. */
    object None : NowLink {
        override val state = NowState(nowMs = 0, zone = ZoneOffset.UTC)
        override fun refresh() {}
        override suspend fun quote(carbs: Int, bloodSugar: Int?): Quote? = null
        override suspend fun bolus(hundredths: Int, carbs: Int, compared: Compared, later: Later?) = error("no pump")
        override suspend fun check(bolusId: String) = error("no pump")
        override suspend fun cancel(bolusId: String) = error("no pump")
        override suspend fun stop(extended: RunningExtended) = error("no pump")
        override suspend fun logCarbs(grams: Int, had: Had?) = error("no pump")
        override suspend fun recordedSince(sinceMs: Long): Boolean? = null
        override suspend fun askHarmonic(carbs: Int, target: Int, finishing: PreBolus?) = HarmonicAnswer("none", error = "No pump")
        override suspend fun deliver(suggestion: Suggestion, alsoDismissed: Boolean): Answer? = null
        override fun dismiss(suggestion: Suggestion) {}
        override fun dismiss(carbs: CarbsNeeded) {}
        override suspend fun preBolus(hundredths: Int, target: Int, belowTarget: Int, compared: Compared) = error("no pump")
        override suspend fun finish(preBolus: PreBolus, hundredths: Int, carbs: Int, preBolusLine: Int, compared: Compared) = error("no pump")
        override fun suggested(preBolus: PreBolus) = preBolus.suggested
        override fun endPreBolus(preBolus: PreBolus) {}
        override fun undoEndPreBolus(preBolus: PreBolus) {}
    }
}

/**
 * What Now shows, as of [nowMs] (epoch milliseconds) in [zone].
 *
 * [readings] are the day's Dexcom readings, oldest first. [bolusAllowed] is ControlX2's "actions
 * affecting insulin delivery": without it Bolus cannot be tapped. [bolus] is the Harmonic bolus
 * in progress, and [extended] the extended bolus whose later part runs. [boluses] are the pump's, from its history, for the chart's marks, and [basal] the rates it
 * ran over the last 24 hours, oldest first, empty when they are not known. [carbsOnBoard] is worked out at
 * each reading and when carbs are logged, whatever pauses the forecast, null until it has been, and so is
 * [insulinOnBoard], the bolus and basal in the pump's On board. [suggestion] is
 * the suggested bolus while one is live and not dismissed, [carbsNeeded] Carbs needed
 * likewise. [currentSuggestion] and [currentCarbs] are the same two for the Forecast page, there also once
 * dismissed (#366), but no Carbs needed once carbs were logged for it. [forecast] is the last answer worked out, whatever their switches say, and [forecastOnChart]
 * Settings' switch for its line (#166). [preBolus] is the pre-bolus
 * pending; [preBolusTarget] is Settings' Pre-bolus target, mg/dL.
 */
data class NowState(
    val nowMs: Long = System.currentTimeMillis(),
    val zone: ZoneId = ZoneId.systemDefault(),
    val readings: List<GlucoseReading> = emptyList(),
    val bolusAllowed: Boolean = false,
    val bolus: CurrentBolus? = null,
    val extended: RunningExtended? = null,
    val boluses: List<DeliveredBolus> = emptyList(),
    val basal: List<BasalStep> = emptyList(),
    val carbsOnBoard: CarbsOnBoard? = null,
    val insulinOnBoard: InsulinOnBoard? = null,
    val suggestion: Suggestion? = null,
    val carbsNeeded: CarbsNeeded? = null,
    val currentSuggestion: Suggestion? = null,
    val currentCarbs: CarbsNeeded? = null,
    val forecast: ForecastNow = ForecastNow.Working,
    val forecastOnChart: Boolean = false,
    val preBolus: PreBolus? = null,
    val preBolusTarget: Int = PreBolus.DEFAULT_TARGET,
)

/**
 * An extended bolus whose later part the pump is giving (#324), by the pump's history: the pump's number for it, [hundredths] in all,
 * [atOnceMilliunits] of it given at once, [toComeMilliunits] still to come, and [untilMs] (epoch milliseconds), when it is to be over.
 */
data class RunningExtended(val pumpBolus: Int, val hundredths: Int, val atOnceMilliunits: Long, val toComeMilliunits: Long, val untilMs: Long)

/**
 * The pump's basal from [timeMs] (epoch milliseconds) until the next step: [unitsPerHour], or null where its
 * records have a hole over [GAP_MS]. The last step is its latest record, there even where the rate is the one before's.
 */
data class BasalStep(val timeMs: Long, val unitsPerHour: Double?)

/** The [grams] still to absorb, worked out from the readings to [readingMs] (epoch milliseconds). */
data class CarbsOnBoard(val grams: Int, val readingMs: Long)

/**
 * The insulin on board at [atMs] (epoch milliseconds), in units, as Harmonic tells it apart: [bolus], of every bolus, and
 * [basal], given above the profile's rate or, under zero, held back below it. The newest bolus counted ended at
 * [newestMs], null with none, and [newestId] is the pump's number for it, null where that was not read.
 */
data class InsulinOnBoard(val bolus: Double, val basal: Double, val atMs: Long, val newestId: Int? = null, val newestMs: Long? = null)

/**
 * A pre-bolus the pump took and that is not yet finished, ended or lapsed (#54): [hundredths] sent
 * at [sentMs] (epoch ms, its Sent to pump), worked out down to [target] mg/dL, [belowTarget]
 * hundredths of it below the pump's target. [suggested] has each suggested bolus delivered
 * since, by its bolus id (#399).
 */
data class PreBolus(val id: String, val sentMs: Long, val hundredths: Int, val target: Int, val belowTarget: Int, val suggested: Map<String, SuggestedBolus> = emptyMap()) {
    companion object {
        /** Settings' Pre-bolus target until he changes it. */
        const val DEFAULT_TARGET = 80
        /** A pre-bolus with no tap this long after Sent to pump lapses. */
        const val LAPSES_AFTER_MS = 30 * 60_000L
    }
}

/**
 * A suggested bolus (docs/suggestions.md), good until the next reading. [hundredths] is the amount on
 * show; [lowest] is the lowest point of Harmonic's forecast in mg/dL and [stillNeeded] the insulin
 * that point still calls for, in hundredths.
 */
data class Suggestion(
    val id: String,
    val hundredths: Int,
    val lowest: Int?,
    val stillNeeded: Int?,
)

internal const val UNDER_40 = "<40"

/** A reading under this, mg/dL, is low. */
const val LOW_UNDER = NowModel.LOW_UNDER

/** A worked-out glucose, mg/dL, as the screens write it: "<40" under 40, as for a reading. */
fun mgdlText(mgdl: Int): String = if (mgdl < 40) UNDER_40 else mgdl.toString()

/**
 * Carbs needed: the carbs to eat (docs/suggestions.md) while Harmonic's forecast goes low within 45
 * minutes, good until the next reading. [grams] is the amount on show; [lowest] is the lowest point of
 * that forecast in mg/dL, the chart's Lowest, and [lowInMinutes] how soon it is low.
 */
data class CarbsNeeded(
    val id: String,
    val grams: Int,
    val lowest: Int?,
    val lowInMinutes: Int?,
)

/**
 * What the Forecast page, and Lowest on Now's chart, show (#166, #177, docs/design/oref0-on-now.md). None
 * of it is ever a dose: only a [Suggestion] can be delivered.
 */
sealed interface ForecastNow {
    companion object {
        /** An answer is good for this long after the reading it used: until that reading turns old. */
        const val GOOD_FOR_MS = 10 * 60_000L
    }

    /** No answer stands, and one is being worked out. */
    data object Working : ForecastNow

    /** No answer is worked out, for [cause]. */
    data class Paused(val cause: Cause) : ForecastNow

    /** What stops it, in the page's words. */
    enum class Cause(val words: String) {
        PumpNotConnected("Pump not connected"),
        OldReading("Old reading"),
        NoReading("No reading"),
        BolusRunning("Bolus running"),
        BolusNotAnswered("Bolus not answered"),
    }

    /** What was worked out at [ranMs] from the reading of [readingMs]. */
    sealed interface Said : ForecastNow {
        val ranMs: Long
        val readingMs: Long
    }

    /** What it is worked out from could not be read, or it could not be worked out: [why]. */
    data class NoAnswer(override val ranMs: Long, override val readingMs: Long, val why: String) : Said

    /**
     * The answer. [suggested] is the bolus suggested, hundredths, 0 for none; [carbsNeeded] the grams
     * needed, 0 for none, with their [lowInMinutes]. [lowest] is the lowest
     * point of Harmonic's forecast from 5 to 120 minutes ahead, mg/dL, [lowestInMinutes] after [readingMs]; [stillNeeded], never under 0, and
     * [bolusInsulinActing] are hundredths. The last two are null when a bolus could not be worked out, [lowest] too when no carbs are needed.
     * It used [bloodSugar] and [target], mg/dL, and [correctionFactor], mg/dL per unit. [carbsOnBoard]
     * is in grams. [maxOnBoardReached] is insulin on board at or over Max on board, [bolusJustGiven]
     * the wait after a bolus. [mutedUntil] is when his notifications come back, while what it asks for is muted (#377).
     * [line] is the forecast, mg/dL, 24 values 5 minutes apart, the first 5 minutes after [readingMs]. It is not rounded: a gentle slope in whole
     * numbers is stairs (#421).
     * [checked] is that the reading could be used and carbs were worked out from it: without it, no bolus and no carbs
     * do not mean that none are needed. [missedBasal] is the part of [stillNeeded] that is basal missed while the pump was stopped, hundredths; null with none (#378).
     * [extendedToCome] is what an extended bolus that runs is still to give, hundredths, taken off [stillNeeded] too and not in [bolusInsulinActing]; null with none (#324).
     * [exercise] is that Control-IQ's Exercise held a bolus back (#376).
     */
    data class Answer(
        override val ranMs: Long,
        override val readingMs: Long,
        val suggested: Int = 0,
        val carbsNeeded: Int = 0,
        val lowInMinutes: Int? = null,
        val lowest: Int? = null,
        val lowestInMinutes: Int? = null,
        val stillNeeded: Int? = null,
        val bolusInsulinActing: Int? = null,
        val bloodSugar: Int? = null,
        val target: Int? = null,
        val correctionFactor: Int? = null,
        val carbsOnBoard: Int? = null,
        val maxOnBoardReached: Boolean = false,
        val bolusJustGiven: Boolean = false,
        val mutedUntil: LocalTime? = null,
        val line: List<Double>? = null,
        val checked: Boolean = false,
        val missedBasal: Int? = null,
        val exercise: Boolean = false,
        val extendedToCome: Int? = null,
    ) : Said {
        /** The first of the lock's short reasons that fits, or none. */
        val reason: Reason? get() = when {
            carbsNeeded > 0 -> Reason.HeadingLow
            lowest != null && target != null && lowest < target -> Reason.HeadingBelowTarget
            suggested > 0 && missedBasal != null -> Reason.MissedBasal
            suggested > 0 -> Reason.HeadingAboveTarget
            exercise -> Reason.ExerciseOn
            maxOnBoardReached -> Reason.MaxOnBoardReached
            bolusJustGiven -> Reason.BolusJustGiven
            stillNeeded == 0 -> Reason.NothingNeeded
            else -> null
        }
    }

    /** The short reasons, in the page's words. */
    enum class Reason(val words: String) {
        HeadingLow("Heading low"),
        HeadingBelowTarget("Heading below target"),
        MissedBasal("Missed basal"),
        HeadingAboveTarget("Heading above target"),
        ExerciseOn("Exercise on"),
        MaxOnBoardReached("Max on board reached"),
        BolusJustGiven("Bolus just given"),
        NothingNeeded("Nothing needed"),
    }
}

/**
 * Harmonic's own answer as the Bolus panel's compare step shows it (#123, #190). [id] names the whole
 * answer, which the app keeps with a bolus sent after it. [bloodSugar] is the one it was worked out from
 * and [lowest] the lowest point of Harmonic's forecast, mg/dL, and [target] the one it aims at;
 * [bolusInsulinActing], [uncovered], the part of it that the carbs on board do not need, [correction], which can be
 * under 0, and [required], the panel's carbs at the carb ratio plus [correction], are hundredths; [carbsOnBoard] is from
 * earlier meals, whole grams, null when not known. [error] is set, and the rest null, when it could not be worked out. Display only: none of
 * it is ever a dose.
 */
data class HarmonicAnswer(
    val id: String,
    val bloodSugar: Int? = null,
    val lowest: Int? = null,
    val bolusInsulinActing: Int? = null,
    val uncovered: Int? = null,
    val carbsOnBoard: Int? = null,
    val required: Int? = null,
    val correction: Int? = null,
    val target: Int? = null,
    val error: String? = null,
) {
    /** The part of [required] for the panel's carbs, so that the two parts shown add up to it. */
    val forCarbs get() = if (required != null && correction != null) required - correction else null
}

/**
 * What the confirm step stands on, kept with the bolus it sends (#123): the pump's [quote] as it
 * stood at the entry step's Next, the dose the panel [offered] (hundredths), the dose he [typed]
 * (null when he typed none), and Harmonic's answer as the compare step showed it at its Next (its
 * error, or null when it had not answered). [quote] is the pump's whole answer whatever the
 * Correction switch says; with [correction] off (#165) its blood sugar and on board parts were not used.
 */
data class Compared(val quote: Quote, val offered: Int, val typed: Int?, val harmonic: HarmonicAnswer?, val correction: Boolean)
