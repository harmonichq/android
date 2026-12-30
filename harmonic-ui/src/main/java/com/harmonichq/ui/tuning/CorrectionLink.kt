package com.harmonichq.ui.tuning

import com.harmonichq.ui.insights.AT_BEDTIME
import com.harmonichq.ui.insights.BasalHeld
import com.harmonichq.ui.insights.BedtimeSwitch
import com.harmonichq.ui.insights.Estimate
import com.harmonichq.ui.insights.TuningReading

/** The round's name, on its card, its panels and its notification (docs/design/tuning-rounds.md). */
const val OVERNIGHT_CORRECTION = "Overnight correction"

/**
 * The overnight correction round and its bedtime offer as their screens see them. The app's implementation runs them whether or
 * not a screen is open; [state] is read during composition, so it is backed with Compose state.
 */
interface CorrectionLink {
    val state: CorrectionState

    /** Whether he has it asked for at bedtime. */
    fun askAtBedtime(on: Boolean)

    /** Not tonight: X on the offer. */
    fun dismissOffer()

    /** Looks again at what stands in the way of a Start, into [CorrectionState.check] and [CorrectionState.lowAlert]. The start panel asks while it is open. */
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
    object None : CorrectionLink {
        override val state = CorrectionState()
        override fun askAtBedtime(on: Boolean) {}
        override fun dismissOffer() {}
        override suspend fun check() {}
        override suspend fun start() = false
        override fun end() {}
        override fun reportShown() {}
        override fun save(carbsEaten: Boolean?) {}
    }
}

/** The switch on Correction factor's page, dark until the overnight basal has been tested. One that is on can always be turned off. */
fun CorrectionLink.bedtimeSwitch(basal: BasalHeld) = BedtimeSwitch(
    state.asksAtBedtime, ::askAtBedtime,
    under = when (basal) {
        BasalHeld.Known -> AT_BEDTIME
        BasalHeld.NotTested -> "After 2 overnight tests"
        BasalHeld.OutsideRange -> "Overnight basal outside range"
    },
    enabled = basal != BasalHeld.NotTested || state.asksAtBedtime,
)

/** The pump's own low alert, never guessed. */
sealed interface LowAlert {
    /** As the panel and the offer say it. */
    val words: String

    data class On(val under: Int) : LowAlert { override val words get() = "Pump, under $under" }
    data object Off : LowAlert { override val words get() = "Off on pump" }
    data object Unknown : LowAlert { override val words get() = "Unknown" }
}

/**
 * [asksAtBedtime] is his switch, and [offered] whether "Test tonight" stands, with the pump's [lowAlert]. [check] has every other thing that stands in the way of a Start. [round] is what
 * Now shows, from Start until the round has ended and the pump says Control-IQ is on. [report] is there once a round that had begun to measure has ended, until it is answered and the round has left Now.
 * [otherRuns] with [check], when a round of another kind does.
 */
data class CorrectionState(
    val asksAtBedtime: Boolean = false, val offered: Boolean = false, val lowAlert: LowAlert = LowAlert.Unknown, val check: StartCheck? = null, val round: CorrectionNow? = null, val report: CorrectionReport? = null, val otherRuns: Boolean = false,
) {
    /** Nothing is left of this round. Every Start of every round is dark otherwise. */
    val startable: Boolean get() = round == null && report == null

    /** Whether this round's Start can be tapped: never without the pump's low alert. */
    val canStart: Boolean get() = startable && !otherRuns && lowAlert is LowAlert.On

    /** The Home tab's grey 1: something waits for him. The offer has none. */
    val waiting: Boolean get() = round?.asks == true || report?.answered == false

    /** "Low alert: Pump, under 70", on the offer every time. */
    val offerLowAlert: String get() = "Low alert: ${lowAlert.words}"
}

/** The four steps, in order. */
enum class CorrectionStep {
    Bolus, ControlIqOff, Morning, ControlIqOn;

    /** "2 of 4". */
    val count: String get() = "${ordinal + 1} of ${entries.size}"
}

/**
 * A running round at [step], with the words the card and the notification share. [hours] is how many of those since the bolus are measured, of how many, and [drop]
 * how far glucose has gone down since, mg/dL. [bolused] once the pump has begun the round's own. [notificationsOff] once nothing would ask him to turn Control-IQ on.
 */
data class CorrectionNow(
    val step: CorrectionStep,
    override val controlIq: ControlIq,
    val bolused: Boolean = false,
    val hours: Pair<Int, Int>? = null,
    val drop: Int? = null,
    val notificationsOff: Boolean = false,
) : SlotRound {
    /** "Overnight correction · Step 1 of 4". */
    val title: String get() = "$OVERNIGHT_CORRECTION · Step ${step.count}"

    override val number: Int get() = step.ordinal + 1
    override val count: String get() = step.count

    override val says: String get() = when (step) {
        CorrectionStep.Bolus -> "Bolus the correction"
        CorrectionStep.ControlIqOff -> "Turn Control-IQ off"
        CorrectionStep.Morning -> "Waiting for morning"
        CorrectionStep.ControlIqOn -> RoundNow.TURN_ON
    }

    override val along: Pair<Int, Int>? get() = hours

    /** "3 of 7 h", under the bar and on the line. */
    override val brief: RoundNote? get() = hours?.let { (at, of) -> RoundNote("$at of $of h", RoundNote.Tone.Strong) }

    override val notes: List<RoundNote> get() =
        listOfNotNull(RoundNow.NOTIFICATIONS_OFF.takeIf { notificationsOff }, brief, drop?.let { RoundNote("Drop ${if (it < 0) signed(it) else "$it"} mg/dL") })

    override val onPump: Boolean get() = step == CorrectionStep.ControlIqOff || step == CorrectionStep.ControlIqOn
    override val byBolus: Boolean get() = step == CorrectionStep.Bolus
    override val running: Boolean get() = step != CorrectionStep.ControlIqOn

    /** Not while it asks for its own. */
    override val bolusEnds: Boolean get() = running && (step != CorrectionStep.Bolus || bolused)

    /** It asks something of him. */
    val asks: Boolean get() = step != CorrectionStep.Morning
}

/**
 * How a night went. [ready] once the pump's history up to its end has been read; until then nothing else here is known. It has either [measured], and asks
 * about carbs, or [spoiled]. [shown] once it has slid up by itself; [answered] once saved.
 */
data class CorrectionReport(
    override val ready: Boolean, val measured: MeasuredCorrection? = null, override val spoiled: SpoiledCorrection? = null, override val shown: Boolean = false, override val answered: Boolean = false,
) : SlotReport

/** What a night measured: the [night] as Tuning would have it, how far glucose came down ([drop]), and the correction factor's range [before] it and, with it counted, [after]. */
data class MeasuredCorrection(val night: TuningReading, val drop: Double, val before: Estimate?, val after: Estimate?)

/** Why it does not count, and [at] when (epoch ms). It was at step 3: one that went before leaves no report. */
data class SpoiledCorrection(val reason: String, val at: Long?)
