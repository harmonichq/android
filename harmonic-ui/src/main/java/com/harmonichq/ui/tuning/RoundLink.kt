package com.harmonichq.ui.tuning

import com.harmonichq.ui.insights.Estimate
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDateTime

/** The round's name, on its card, its panels, its notification and Day (docs/design/tuning.md). */
const val CARB_RISE_TEST = "Carb-rise test"

/** The grams of fast carbs a carb-rise test can take, the first by default (ADR 228). */
val FAST_CARBS = listOf(15, 20)

/**
 * The carb-rise test as its screens see it. The app's implementation runs it whether or not a screen
 * is open; [state] is read during composition, so it is backed with Compose state.
 */
interface RoundLink {
    val state: RoundState

    /** Looks again at what stands in the way of a Start, into [RoundState.check]. The start panel asks while it is open. */
    suspend fun check()

    /** Starts a test with [grams], if nothing stands in the way now. False, with nothing started, otherwise. */
    suspend fun start(grams: Int): Boolean

    /** End, in the End round dialog. */
    fun end()

    /** Done on the round's part of Now: logs the test's carbs. */
    fun done()

    /** Undo on the bar Done leaves: takes them out of the log. */
    fun undo()

    /** The bar's time is up. */
    fun undoOver()

    /** The report has slid up by itself. */
    fun reportShown()

    /** Done on the report: saves it, with [otherCarbs] his answer, null when it had no question. */
    fun save(otherCarbs: Boolean?)

    /** No round, and none can start. */
    object None : RoundLink {
        override val state = RoundState()
        override suspend fun check() {}
        override suspend fun start(grams: Int) = false
        override fun end() {}
        override fun done() {}
        override fun undo() {}
        override fun undoOver() {}
        override fun reportShown() {}
        override fun save(otherCarbs: Boolean?) {}
    }
}

/**
 * [round] is what Now shows, from Start until the round has ended and the pump says Control-IQ is on.
 * [report] is there once it has ended, unless that was at step 1, until it is answered and the round has left Now. [held]
 * while the test is kept, also with neither to show: ended at step 1, until the pump has said what Control-IQ is. [otherRuns] while a round of another kind does.
 */
data class RoundState(val check: StartCheck? = null, val round: RoundNow? = null, val report: RoundReport? = null, val held: Boolean = false, val otherRuns: Boolean = false) {
    /** Nothing is left of this test. Every Start of every round is dark otherwise. */
    val startable: Boolean get() = round == null && report == null && !held

    /** Whether this test's Start can be tapped. */
    val canStart: Boolean get() = startable && !otherRuns

    /** The Home tab's grey 1: something waits for him. */
    val waiting: Boolean get() = round?.asks == true || report?.answered == false
}

/** The start panel's last row: the pump's [onBoard], units, and what is [inTheWay]. Start can be tapped with nothing in the way. */
data class StartCheck(val onBoard: Double?, val inTheWay: InTheWay?)

/** What stands in the way of a Start, as the panel's last row says it. */
data class InTheWay(val label: String, val value: String = "") {
    companion object {
        val PumpNotConnected = InTheWay("Pump not connected")
        val OldReading = InTheWay("Old reading")
        val NoReading = InTheWay("No reading")
        val BolusRunning = InTheWay("Bolus running")
        val NotificationsOff = InTheWay("Notifications off")

        /** The pump has not said whether a bolus is running, or whether carbs are needed was not worked out. */
        val NoBolusStatus = InTheWay("Bolus", "No data")
        val NoCarbsAsked = InTheWay("Carbs needed", "No data")

        /** The pump's history could not be read, so nobody knows when he last ate. */
        val NoLastCarbs = InTheWay("Last carbs", "No data")
        fun carbsNeeded(grams: Int) = InTheWay("Carbs needed", "$grams g")
        fun bloodSugar(mgdl: Int?) = InTheWay("Blood sugar", mgdl?.toString() ?: "<40")
        fun onBoard(units: Double) = InTheWay("On board", onBoardText(units))
        fun lastCarbs(minutes: Long) = InTheWay("Last carbs", "$minutes min ago")
    }
}

internal fun onBoardText(units: Double) = "${BigDecimal.valueOf(units).setScale(2, RoundingMode.HALF_UP).toPlainString()} U"

/** The five steps, in order. */
enum class RoundStep {
    ControlIqOff, Flat, Eat, Level, ControlIqOn;

    /** "3 of 5". */
    val count: String get() = "${ordinal + 1} of ${entries.size}"
}

/** What the pump says Control-IQ is, never guessed. */
enum class ControlIq { On, Off, Unknown }

/**
 * A running round at [step], with the words the card and the notification share.
 *
 * [flatMinutes] is how long glucose has been flat, [notToday] that step 2 has gone on for two hours, [risen]
 * that it has risen since the round said eat. [sinceCarbs] and [rise], mg/dL, are step 4's. [canLog] is
 * whether it has Done in full, dark while [logging]; [notLogged] is a Done that failed. [undo] offers to take the carbs out again. [notificationsOff] once the app's
 * notifications or the Rounds channel are off, so that nothing would ask him to turn Control-IQ on.
 */
data class RoundNow(
    val step: RoundStep,
    val grams: Int,
    override val controlIq: ControlIq,
    val flatMinutes: Int = 0,
    val notToday: Boolean = false,
    val risen: Boolean = false,
    val sinceCarbs: Int = 0,
    val rise: Int? = null,
    val canLog: Boolean = false,
    override val logging: Boolean = false,
    val notLogged: Boolean = false,
    val undo: Boolean = false,
    val notificationsOff: Boolean = false,
) : SlotRound {
    /** "Carb-rise test · 3 of 5". */
    val title: String get() = "$CARB_RISE_TEST · ${step.count}"

    override val number: Int get() = step.ordinal + 1
    override val count: String get() = step.count

    override val says: String get() = when (step) {
        RoundStep.ControlIqOff -> "Turn Control-IQ off"
        RoundStep.Flat -> "Waiting for steady glucose"
        RoundStep.Eat -> if (risen) "Ate the $grams g" else "Eat $grams g now"
        RoundStep.Level -> "Wait to level off"
        RoundStep.ControlIqOn -> TURN_ON
    }

    /** In minutes. */
    override val along: Pair<Int, Int>? get() = when (step) {
        RoundStep.Flat -> flatMinutes to FLAT_FOR
        RoundStep.Level -> sinceCarbs to if (sinceCarbs < LEVEL_AFTER) LEVEL_AFTER else LEVEL_BY
        else -> null
    }

    /** "12 of 30 min", past the full length only how long it has been, or "Not today". */
    override val stands: RoundNote? get() = if (notToday) RoundNote(NOT_TODAY, RoundNote.Tone.Amber)
    else along?.let { (at, of) -> RoundNote(if (at < of) "$at of $of min" else "$at min") }

    override val notes: List<RoundNote> get() = listOfNotNull(
        RoundNote("Not logged", RoundNote.Tone.Red).takeIf { notLogged }, NOTIFICATIONS_OFF.takeIf { notificationsOff }, rise?.let { RoundNote("Rise $it mg/dL") },
    )

    override val onPump: Boolean get() = step == RoundStep.ControlIqOff || step == RoundStep.ControlIqOn
    override val hasDone: Boolean get() = canLog || logging
    override val running: Boolean get() = step != RoundStep.ControlIqOn

    /** It asks something of him. */
    val asks: Boolean get() = notToday || step == RoundStep.ControlIqOff || step == RoundStep.Eat || step == RoundStep.ControlIqOn

    companion object {
        const val TURN_ON = "Turn Control-IQ on"
        const val NOT_TODAY = "Not today"
        internal val NOTIFICATIONS_OFF = RoundNote(InTheWay.NotificationsOff.label, RoundNote.Tone.Amber)

        /** Minutes: how long glucose is flat before he eats, and how long after the carbs step 4 ends at the soonest and the latest. */
        const val FLAT_FOR = 30
        const val LEVEL_AFTER = 90
        const val LEVEL_BY = 120
    }
}

/**
 * How a round went. [ready] once the pump's history up to its end has been read, minutes later; until
 * then nothing else here is known. It has either [measured], and asks about other carbs, or [spoiled].
 * [before] and [after] are the correction factor without and with this test; null for no data. [shown]
 * once it has slid up by itself; [answered] once saved.
 */
data class RoundReport(
    override val ready: Boolean,
    val measured: Measured? = null,
    override val spoiled: Spoiled? = null,
    val before: Estimate? = null,
    val after: Estimate? = null,
    override val shown: Boolean = false,
    override val answered: Boolean = false,
) : SlotReport

/** What a test measured, [at] when it began: how far glucose rose, mg/dL, for one gram, and the correction factor that makes. */
data class Measured(val at: LocalDateTime, val rise: Int, val perGram: Double, val correctionFactor: Int)

/** Why it does not count, [at] when (epoch ms), and the step it was at. */
data class Spoiled(val reason: String, val at: Long?, val step: RoundStep)
