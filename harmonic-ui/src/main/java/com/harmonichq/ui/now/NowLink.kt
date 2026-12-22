package com.harmonichq.ui.now

import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.BolusQuotes
import com.harmonichq.bolus.CurrentBolus
import com.harmonichq.bolus.Quote
import com.harmonichq.glucose.GlucoseReading
import java.time.ZoneId
import java.time.ZoneOffset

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

    /** A bolus from the Bolus panel, sent with what its confirm step stands on, which is kept with it (#123). */
    suspend fun bolus(hundredths: Int, carbs: Int, compared: Compared): Answer
    suspend fun check(bolusId: String): Answer
    suspend fun cancel(bolusId: String): Answer
    suspend fun logCarbs(grams: Int): Answer

    /**
     * oref0's answer now, for the Bolus panel's compare step (#123): asked fresh, whatever the
     * Suggestions switch says and also while a pre-bolus is pending, with the panel's [carbs] as a
     * meal eaten now. It never throws: when oref0 cannot be asked or cannot answer, the answer
     * carries the error.
     */
    suspend fun askOref0(carbs: Int): Oref0Answer

    /**
     * Deliver on a suggestion: sends a bolus of its units only if [suggestion] is still the live
     * one with that amount. Null, with nothing sent, when a new reading changed or ended it.
     */
    suspend fun deliver(suggestion: Suggestion): Answer?

    /** Dismiss: hides [suggestion] until oref0 stops suggesting. */
    fun dismiss(suggestion: Suggestion)

    /** Dismiss on Carbs needed: hides [carbs] until oref0 stops asking for carbs. */
    fun dismiss(carbs: CarbsNeeded)

    /**
     * A pre-bolus (#54): a bolus of [hundredths] with no carbs, worked out down to [target] mg/dL,
     * [belowTarget] hundredths of it below the pump's target. Once the pump has it (Sent to pump,
     * also after Check again) it is [NowState.preBolus] until finished, ended or lapsed.
     */
    suspend fun preBolus(hundredths: Int, target: Int, belowTarget: Int, compared: Compared): Answer

    /**
     * Finish of [preBolus]: a bolus of [hundredths] for [carbs], [preBolusLine] hundredths taken off
     * for it. Sent to pump ends the pre-bolus.
     */
    suspend fun finish(preBolus: PreBolus, hundredths: Int, carbs: Int, preBolusLine: Int, compared: Compared): Answer

    /** X: ends [preBolus] at once. */
    fun endPreBolus(preBolus: PreBolus)

    /** Undo, on the bar X leaves: [preBolus] is pending again, still lapsing from when it was sent. */
    fun undoEndPreBolus(preBolus: PreBolus)

    /** Nothing: no reading, no pump, and a clock that stands still, so a picture of it never changes. */
    object None : NowLink {
        override val state = NowState(nowMs = 0, zone = ZoneOffset.UTC)
        override fun refresh() {}
        override suspend fun quote(carbs: Int, bloodSugar: Int?): Quote? = null
        override suspend fun bolus(hundredths: Int, carbs: Int, compared: Compared) = error("no pump")
        override suspend fun check(bolusId: String) = error("no pump")
        override suspend fun cancel(bolusId: String) = error("no pump")
        override suspend fun logCarbs(grams: Int) = error("no pump")
        override suspend fun askOref0(carbs: Int) = Oref0Answer("none", error = "No oref0")
        override suspend fun deliver(suggestion: Suggestion): Answer? = null
        override fun dismiss(suggestion: Suggestion) {}
        override fun dismiss(carbs: CarbsNeeded) {}
        override suspend fun preBolus(hundredths: Int, target: Int, belowTarget: Int, compared: Compared) = error("no pump")
        override suspend fun finish(preBolus: PreBolus, hundredths: Int, carbs: Int, preBolusLine: Int, compared: Compared) = error("no pump")
        override fun endPreBolus(preBolus: PreBolus) {}
        override fun undoEndPreBolus(preBolus: PreBolus) {}
    }
}

/**
 * What Now shows, as of [nowMs] (epoch milliseconds) in [zone].
 *
 * [readings] are the day's Dexcom readings, oldest first. [bolusAllowed] is ControlX2's "actions
 * affecting insulin delivery": without it Bolus cannot be tapped. [bolus] is the Harmonic bolus
 * in progress. [bolusTimesMs] are the pump's boluses, for the chart's dots. [suggestion] is
 * oref0's suggested bolus while one is live and not dismissed, [carbsNeeded] its carbs needed
 * likewise. [oref0] is what oref0 last said, whatever its switches say, and [forecastOnChart]
 * Settings' switch for its forecast (#166). [preBolus] is the pre-bolus
 * pending; [preBolusTarget] is Settings' Pre-bolus target, mg/dL.
 */
data class NowState(
    val nowMs: Long = System.currentTimeMillis(),
    val zone: ZoneId = ZoneId.systemDefault(),
    val readings: List<GlucoseReading> = emptyList(),
    val bolusAllowed: Boolean = false,
    val bolus: CurrentBolus? = null,
    val bolusTimesMs: List<Long> = emptyList(),
    val suggestion: Suggestion? = null,
    val carbsNeeded: CarbsNeeded? = null,
    val oref0: Oref0Now = Oref0Now.Working,
    val forecastOnChart: Boolean = false,
    val preBolus: PreBolus? = null,
    val preBolusTarget: Int = PreBolus.DEFAULT_TARGET,
)

/**
 * A pre-bolus the pump took and that is not yet finished, ended or lapsed (#54): [hundredths] sent
 * at [sentMs] (epoch ms, its Sent to pump), worked out down to [target] mg/dL, [belowTarget]
 * hundredths of it below the pump's target.
 */
data class PreBolus(val id: String, val sentMs: Long, val hundredths: Int, val target: Int, val belowTarget: Int) {
    companion object {
        /** Settings' Pre-bolus target until he changes it. */
        const val DEFAULT_TARGET = 80
        /** A pre-bolus with no tap this long after Sent to pump lapses. */
        const val LAPSES_AFTER_MS = 30 * 60_000L
    }
}

/**
 * oref0's suggested bolus (docs/oref0.md), good until the next reading. [hundredths] is the amount
 * on show; [headingTo] is oref0's eventual BG in mg/dL and [stillNeeded] its insulin still needed,
 * in hundredths.
 */
data class Suggestion(
    val id: String,
    val hundredths: Int,
    val headingTo: Int?,
    val stillNeeded: Int?,
)

/**
 * Carbs needed: the carbs oref0 asks for (docs/oref0.md) while its forecast goes low even with the
 * basal cut to zero, good until the next reading. [grams] is the amount on show; [headingTo] is
 * oref0's eventual BG in mg/dL and [lowInMinutes] how soon oref0 says they are needed.
 */
data class CarbsNeeded(
    val id: String,
    val grams: Int,
    val headingTo: Int?,
    val lowInMinutes: Int?,
)

/**
 * oref0's word for its row and page on Now (#166, docs/design/oref0-on-now.md). Read only: none of it
 * is ever a dose, and only a [Suggestion] can be delivered.
 */
sealed interface Oref0Now {
    companion object {
        /** An answer is good for this long after the reading it used: until that reading turns old. */
        const val GOOD_FOR_MS = 10 * 60_000L
    }

    /** No answer stands, and one is being worked out. */
    data object Working : Oref0Now

    /** oref0 is not asked, for [cause]. */
    data class Paused(val cause: Cause) : Oref0Now

    /** What stops oref0, in the page's words. */
    enum class Cause(val words: String) {
        PumpNotConnected("Pump not connected"),
        OldReading("Old reading"),
        NoReading("No reading"),
        BolusRunning("Bolus running"),
        BolusNotAnswered("Bolus not answered"),
        PreBolus("Pre-bolus"),
    }

    /** What oref0 said at [ranMs] about the reading of [readingMs]. */
    sealed interface Said : Oref0Now {
        val ranMs: Long
        val readingMs: Long
    }

    /** oref0 failed, or its inputs could not be read: [why] is its error, or what could not be read. */
    data class NoAnswer(override val ranMs: Long, override val readingMs: Long, val why: String) : Said

    /**
     * oref0's answer. [suggested] is the bolus it suggests, hundredths, 0 for none; [carbsNeeded] the
     * grams it asks for, 0 for none, low in [lowInMinutes]. [headingTo] is its eventual BG, mg/dL, and
     * [stillNeeded] its insulin still needed, hundredths. It used [bloodSugar] and [target], mg/dL,
     * [onBoard], hundredths, [carbsOnBoard], grams, [carbRatio], thousandths of a gram per unit, and
     * [correctionFactor]. [maxOnBoardReached] and [bolusJustGiven] say what held a bolus back.
     * [quiet] is Control-IQ's Sleep with Boluses on: its notifications are off. [text] is oref0's own.
     */
    data class Answer(
        override val ranMs: Long,
        override val readingMs: Long,
        val suggested: Int = 0,
        val carbsNeeded: Int = 0,
        val lowInMinutes: Int? = null,
        val headingTo: Int? = null,
        val stillNeeded: Int? = null,
        val bloodSugar: Int? = null,
        val onBoard: Int? = null,
        val carbsOnBoard: Int? = null,
        val target: Int? = null,
        val carbRatio: Long? = null,
        val correctionFactor: Int? = null,
        val maxOnBoardReached: Boolean = false,
        val bolusJustGiven: Boolean = false,
        val quiet: Boolean = false,
        val text: String = "",
        val forecast: Forecast = Forecast(),
    ) : Said
}

/**
 * oref0's forecasts, mg/dL, a value every 5 minutes from the reading it used, that reading first:
 * with the insulin alone, with the carbs on board, and with the present unexplained rise or fall
 * fading. One it does not give is null.
 */
data class Forecast(val insulinOnly: List<Int>? = null, val withCarbs: List<Int>? = null, val onTrend: List<Int>? = null)

/**
 * oref0's answer as the Bolus panel's compare step shows it (#123). [id] names oref0's whole answer,
 * which the app keeps with a bolus sent after it. [bg] is the reading oref0 used and [headingTo] its
 * eventual BG, mg/dL; [onBoard] its insulin on board and [required] its insulin required, in
 * hundredths; [carbsOnBoard] its carbs on board, whole grams. [error] is set, and the rest null, when
 * oref0 could not be asked or could not answer. Display only: none of it is ever a dose.
 */
data class Oref0Answer(
    val id: String,
    val bg: Int? = null,
    val headingTo: Int? = null,
    val onBoard: Int? = null,
    val carbsOnBoard: Int? = null,
    val required: Int? = null,
    val error: String? = null,
)

/**
 * What the confirm step stands on, kept with the bolus it sends (#123): the pump's [quote] as it
 * stood at the entry step's Next, the dose the panel [offered] (hundredths), the dose he [typed]
 * (null when he typed none), and oref0's answer as the compare step showed it at its Next (its
 * error, or null when it had not answered). [quote] is the pump's whole answer whatever the
 * Correction switch says; with [correction] off (#165) its blood sugar and on board parts were not used.
 */
data class Compared(val quote: Quote, val offered: Int, val typed: Int?, val oref0: Oref0Answer?, val correction: Boolean)
