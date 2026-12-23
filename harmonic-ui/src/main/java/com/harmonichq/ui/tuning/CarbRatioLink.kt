package com.harmonichq.ui.tuning

import com.harmonichq.ui.insights.TuningReading

/** The round's name, on its card, its panels and its notification (docs/design/tuning-rounds.md). */
const val CARB_RATIO = "Carb ratio"

/**
 * The carb ratio round as its screens see it. The app's implementation runs it whether or not a screen is open; [state]
 * is read during composition, so it is backed with Compose state.
 */
interface CarbRatioLink {
    val state: CarbRatioState

    /** Looks again at what stands in the way of a Start, into [CarbRatioState.check]. The start panel asks while it is open. */
    suspend fun check()

    /** Starts a round with [grams], if nothing stands in the way now. False, with nothing started, otherwise. */
    suspend fun start(grams: Int): Boolean

    /** End, in the End round dialog. */
    fun end()

    /** Done on the card: he ate. It logs nothing, for the bolus has the carbs. */
    fun done()

    /** The report has slid up by itself. */
    fun reportShown()

    /** Done on the report: saves it, with [otherCarbs] his answer, null when it had no question. */
    fun save(otherCarbs: Boolean?)

    /** No round, and none can start. */
    object None : CarbRatioLink {
        override val state = CarbRatioState()
        override suspend fun check() {}
        override suspend fun start(grams: Int) = false
        override fun end() {}
        override fun done() {}
        override fun reportShown() {}
        override fun save(otherCarbs: Boolean?) {}
    }
}

/**
 * [round] is what Now shows, from Start until the round has ended and the pump says Control-IQ is on. [report] is there
 * once it has ended, unless that was at step 1, until it is answered and the round has left Now.
 */
data class CarbRatioState(val check: StartCheck? = null, val round: CarbRatioNow? = null, val report: CarbRatioReport? = null) {
    /** Whether a Start can be tapped. Every Start of every round is dark otherwise. */
    val startable: Boolean get() = round == null && report == null

    /** The Now tab's grey 1: something waits for him. */
    val waiting: Boolean get() = round?.asks == true || report?.answered == false
}

/**
 * A running round at [step], with the words the card and the notification share. Its steps are the carb-rise test's, but that [RoundStep.Eat] first
 * asks for a bolus with the [grams], and once that is in ([bolused]) for the carbs alone.
 *
 * [flatMinutes] is how long glucose has been flat, and [notToday] that step 2 has gone on for two hours. [sinceBolus], minutes, and [change], mg/dL, are step 4's. [canSayAte] is
 * whether the card has Done. [notificationsOff] once nothing would ask him to turn Control-IQ on.
 */
data class CarbRatioNow(
    val step: RoundStep,
    val grams: Int,
    val controlIq: ControlIq,
    val flatMinutes: Int = 0,
    val notToday: Boolean = false,
    val bolused: Boolean = false,
    val sinceBolus: Int = 0,
    val change: Int? = null,
    val canSayAte: Boolean = false,
    val notificationsOff: Boolean = false,
) {
    /** "Carb ratio · Step 3 of 5". */
    val title: String get() = "$CARB_RATIO · Step ${step.count}"

    /** The card's one short line. */
    val says: String get() = when (step) {
        RoundStep.ControlIqOff -> "Turn Control-IQ off"
        RoundStep.Flat -> "Waiting for steady glucose"
        RoundStep.Eat -> if (bolused) "Eat $grams g now" else "Bolus and eat $grams g"
        RoundStep.Level -> "Wait to level off"
        RoundStep.ControlIqOn -> RoundNow.TURN_ON
    }

    /** How far along a step that takes time is, and its full length, minutes; null for the others. */
    val minutes: Pair<Int, Int>? get() = when (step) {
        RoundStep.Flat -> flatMinutes to RoundNow.FLAT_FOR
        RoundStep.Level -> sinceBolus to HOURS * 60
        else -> null
    }

    /** "12 of 30 min", or "1 of 3 h · Change +22 mg/dL", under the bar. */
    val progress: String? get() = when (step) {
        RoundStep.Flat -> "${minOf(flatMinutes, RoundNow.FLAT_FOR)} of ${RoundNow.FLAT_FOR} min"
        RoundStep.Level -> listOfNotNull("${minOf(sinceBolus / 60, HOURS)} of $HOURS h", change?.let { "Change ${signed(it)} mg/dL" }).joinToString(" · ")
        else -> null
    }

    /** "Control-IQ Off" or "Control-IQ Unknown" while it is either. */
    val warning: String? get() = "Control-IQ $controlIq".takeIf { controlIq != ControlIq.On }

    /** It asks something of him. */
    val asks: Boolean get() = notToday || step == RoundStep.ControlIqOff || step == RoundStep.Eat || step == RoundStep.ControlIqOn

    companion object {
        /** How long after the bolus it is measured. */
        const val HOURS = 3
    }
}

/**
 * How a round went. [ready] once the pump's history up to its end has been read; until then nothing else here is known. It has either [measured], as Tuning
 * would have it, and asks about other carbs, or [spoiled]. [shown] once it has slid up by itself; [answered] once saved.
 */
data class CarbRatioReport(
    val ready: Boolean, val measured: TuningReading? = null, val spoiled: Spoiled? = null, val shown: Boolean = false, val answered: Boolean = false,
)
