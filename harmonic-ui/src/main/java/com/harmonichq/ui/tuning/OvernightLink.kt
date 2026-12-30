package com.harmonichq.ui.tuning

import com.harmonichq.ui.insights.TuningReading

/** The round's name, on its card, its panels and its notification (docs/design/tuning-rounds.md). */
const val OVERNIGHT_BASAL = "Overnight basal"

/**
 * The overnight basal round and its bedtime offer as their screens see them. The app's implementation runs them whether or
 * not a screen is open; [state] is read during composition, so it is backed with Compose state.
 */
interface OvernightLink {
    val state: OvernightState

    /** Whether he has it asked for at bedtime. */
    fun askAtBedtime(on: Boolean)

    /** Not tonight: X on the offer. */
    fun dismissOffer()

    /** Looks again at what stands in the way of a Start, into [OvernightState.check]. The start panel asks while it is open. */
    suspend fun check()

    /** Starts a round, if nothing stands in the way now. False, with nothing started, otherwise. */
    suspend fun start(): Boolean

    /** End, in the End round dialog. */
    fun end()

    /** The report has slid up by itself. */
    fun reportShown()

    /** Done on the report: saves it, with [carbsEaten] his answer, null when it had no question. */
    fun save(carbsEaten: Boolean?)

    /** No round, and none can start. */
    object None : OvernightLink {
        override val state = OvernightState()
        override fun askAtBedtime(on: Boolean) {}
        override fun dismissOffer() {}
        override suspend fun check() {}
        override suspend fun start() = false
        override fun end() {}
        override fun reportShown() {}
        override fun save(carbsEaten: Boolean?) {}
    }
}

/**
 * [asksAtBedtime] is his switch, and [offered] whether "Test tonight" stands. [round] is what Now shows, from Start until the round has
 * ended and the pump says Control-IQ is on. [report] is there once a round that had begun to measure has ended, until it is answered and the round has left Now.
 * [otherRuns] with [check], when a round of another kind does.
 */
data class OvernightState(
    val asksAtBedtime: Boolean = false, val offered: Boolean = false, val check: StartCheck? = null, val round: OvernightNow? = null, val report: OvernightReport? = null, val otherRuns: Boolean = false,
) {
    /** Nothing is left of this round. Every Start of every round is dark otherwise. */
    val startable: Boolean get() = round == null && report == null

    /** Whether this round's Start can be tapped. */
    val canStart: Boolean get() = startable && !otherRuns

    /** The Home tab's grey 1: something waits for him. The offer has none. */
    val waiting: Boolean get() = round?.asks == true || report?.answered == false
}

/** The three steps, in order. */
enum class OvernightStep {
    ControlIqOff, Morning, ControlIqOn;

    /** "2 of 3". */
    val count: String get() = "${ordinal + 1} of ${entries.size}"
}

/**
 * A running round at [step], with the words the card and the notification share. [hours] is how many of the night's are measured, of how many, and [drift]
 * how far glucose has gone in them, mg/dL, once there is enough to tell. [notificationsOff] once nothing would ask him to turn Control-IQ on.
 */
data class OvernightNow(
    val step: OvernightStep,
    override val controlIq: ControlIq,
    val hours: Pair<Int, Int>? = null,
    val drift: Int? = null,
    val notificationsOff: Boolean = false,
) : SlotRound {
    /** "Overnight basal · Step 1 of 3". */
    val title: String get() = "$OVERNIGHT_BASAL · Step ${step.count}"

    override val number: Int get() = step.ordinal + 1
    override val count: String get() = step.count

    override val says: String get() = when (step) {
        OvernightStep.ControlIqOff -> "Turn Control-IQ off"
        OvernightStep.Morning -> "Waiting for morning"
        OvernightStep.ControlIqOn -> RoundNow.TURN_ON
    }

    override val along: Pair<Int, Int>? get() = hours

    /** "3 of 6 h", under the bar and on the line. */
    override val brief: RoundNote? get() = hours?.let { (at, of) -> RoundNote("$at of $of h", RoundNote.Tone.Strong) }

    override val notes: List<RoundNote> get() =
        listOfNotNull(RoundNow.NOTIFICATIONS_OFF.takeIf { notificationsOff }, brief, drift?.let { RoundNote("Drift ${signed(it)} mg/dL") })

    override val onPump: Boolean get() = step != OvernightStep.Morning
    override val running: Boolean get() = step != OvernightStep.ControlIqOn

    /** It asks something of him. */
    val asks: Boolean get() = step != OvernightStep.Morning
}

/** "+6", "−6" or "0". */
internal fun signed(n: Int) = if (n > 0) "+$n" else if (n < 0) "−${-n}" else "0"

/**
 * How a night went. [ready] once the pump's history up to its end has been read; until then nothing else here is known. It has either [measured], and asks
 * about carbs, or [spoiled]. [shown] once it has slid up by itself; [answered] once saved.
 */
data class OvernightReport(
    override val ready: Boolean, val measured: MeasuredNight? = null, override val spoiled: SpoiledNight? = null,
    override val shown: Boolean = false, override val answered: Boolean = false,
) : SlotReport

/** What a night measured, over how many [hours]: the [night] as Tuning would have it, with how far glucose drifted and the rate that would have held. */
data class MeasuredNight(val night: TuningReading, val hours: Int)

/** Why it does not count, [at] when (epoch ms), and the step it was at. */
data class SpoiledNight(val reason: String, val at: Long?, val step: OvernightStep = OvernightStep.Morning)
