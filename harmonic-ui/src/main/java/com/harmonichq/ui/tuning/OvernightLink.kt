package com.harmonichq.ui.tuning

import java.time.LocalDateTime

/** The round's name, on its card, its panels and its notification (docs/design/tuning-rounds.md). */
const val OVERNIGHT_BASAL = "Overnight basal"

/**
 * The overnight basal round and its bedtime offer as their screens see them. The app's implementation runs them whether or
 * not a screen is open; [state] is read during composition, so it is backed with Compose state.
 */
interface OvernightLink {
    val state: OvernightState

    /** Ask to test at bedtime, on or off. */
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
 */
data class OvernightState(
    val asksAtBedtime: Boolean = false, val offered: Boolean = false, val check: StartCheck? = null, val round: OvernightNow? = null, val report: OvernightReport? = null,
) {
    /** Whether a Start can be tapped. Every Start of every round is dark otherwise. */
    val startable: Boolean get() = round == null && report == null

    /** The Now tab's grey 1: something waits for him. The offer has none. */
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
    val controlIq: ControlIq,
    val hours: Pair<Int, Int>? = null,
    val drift: Int? = null,
    val notificationsOff: Boolean = false,
) {
    /** "Overnight basal · Step 1 of 3". */
    val title: String get() = "$OVERNIGHT_BASAL · Step ${step.count}"

    /** The card's one short line. */
    val says: String get() = when (step) {
        OvernightStep.ControlIqOff -> "Turn Control-IQ off"
        OvernightStep.Morning -> "Waiting for morning"
        OvernightStep.ControlIqOn -> RoundNow.TURN_ON
    }

    /** "3 of 6 h · Drift +6 mg/dL", under the bar. */
    val progress: String? get() = hours?.let { (at, of) -> listOfNotNull("$at of $of h", drift?.let { "Drift ${signed(it)} mg/dL" }).joinToString(" · ") }

    /** "Control-IQ Off" or "Control-IQ Unknown" while it is either. */
    val warning: String? get() = "Control-IQ $controlIq".takeIf { controlIq != ControlIq.On }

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
    val ready: Boolean, val measured: MeasuredNight? = null, val spoiled: SpoiledNight? = null, val shown: Boolean = false, val answered: Boolean = false,
)

/** What a night measured from [at] on: how far glucose drifted, mg/dL, over how many [hours], and the [rate] that would have held, U/h. */
data class MeasuredNight(val at: LocalDateTime, val drift: Int, val hours: Int, val rate: Double)

/** Why it does not count, [at] when (epoch ms), and the step it was at. */
data class SpoiledNight(val reason: String, val at: Long?, val step: OvernightStep = OvernightStep.Morning)
