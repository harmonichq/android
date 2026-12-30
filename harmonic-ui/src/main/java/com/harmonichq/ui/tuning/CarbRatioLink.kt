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
 * once it has ended, unless that was at step 1, until it is answered and the round has left Now. [otherRuns] with [check], when a round of another kind does.
 */
data class CarbRatioState(val check: StartCheck? = null, val round: CarbRatioNow? = null, val report: CarbRatioReport? = null, val otherRuns: Boolean = false) {
    /** Nothing is left of this round. Every Start of every round is dark otherwise. */
    val startable: Boolean get() = round == null && report == null

    /** Whether this round's Start can be tapped. */
    val canStart: Boolean get() = startable && !otherRuns

    /** The Home tab's grey 1: something waits for him. */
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
    override val controlIq: ControlIq,
    val flatMinutes: Int = 0,
    val notToday: Boolean = false,
    val bolused: Boolean = false,
    val sinceBolus: Int = 0,
    val change: Int? = null,
    val canSayAte: Boolean = false,
    val notificationsOff: Boolean = false,
) : SlotRound {
    /** "Carb ratio · Step 3 of 5". */
    val title: String get() = "$CARB_RATIO · Step ${step.count}"

    override val number: Int get() = step.ordinal + 1
    override val count: String get() = step.count

    override val says: String get() = when (step) {
        RoundStep.ControlIqOff -> "Turn Control-IQ off"
        RoundStep.Flat -> "Waiting for steady glucose"
        RoundStep.Eat -> if (bolused) "Eat $grams g now" else "Bolus and eat $grams g"
        RoundStep.Level -> "Wait to level off"
        RoundStep.ControlIqOn -> RoundNow.TURN_ON
    }

    /** In minutes. */
    override val along: Pair<Int, Int>? get() = when (step) {
        RoundStep.Flat -> flatMinutes to RoundNow.FLAT_FOR
        RoundStep.Level -> sinceBolus to HOURS * 60
        else -> null
    }

    /** "12 of 30 min", or "1 of 3 h", under the bar and on the line; or "Not today". */
    override val brief: RoundNote? get() = when (step) {
        RoundStep.Flat -> if (notToday) RoundNote(RoundNow.NOT_TODAY, RoundNote.Tone.Amber) else RoundNote("${minOf(flatMinutes, RoundNow.FLAT_FOR)} of ${RoundNow.FLAT_FOR} min", RoundNote.Tone.Strong)
        RoundStep.Level -> RoundNote("${minOf(sinceBolus / 60, HOURS)} of $HOURS h", RoundNote.Tone.Strong)
        else -> null
    }

    override val notes: List<RoundNote> get() = listOfNotNull(RoundNow.NOTIFICATIONS_OFF.takeIf { notificationsOff }, brief, change?.let { RoundNote("Change ${signed(it)} mg/dL") })

    override val onPump: Boolean get() = step == RoundStep.ControlIqOff || step == RoundStep.ControlIqOn
    override val hasDone: Boolean get() = canSayAte
    override val running: Boolean get() = step != RoundStep.ControlIqOn

    /** Not while it asks for its own. */
    override val bolusEnds: Boolean get() = running && (step != RoundStep.Eat || bolused)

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
    override val ready: Boolean, val measured: TuningReading? = null, override val spoiled: Spoiled? = null, override val shown: Boolean = false, override val answered: Boolean = false,
) : SlotReport
