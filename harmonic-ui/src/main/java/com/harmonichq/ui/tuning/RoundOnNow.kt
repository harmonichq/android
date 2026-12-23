package com.harmonichq.ui.tuning

/**
 * One kind of tuning round as Now has it: what the slot draws of it, and what he can do there. Now knows no kind by itself, so a kind has its place
 * there by being in its list. One round runs at a time, of all the kinds; the report of the last can still wait. It is read during composition.
 */
interface RoundOnNow {
    /** "Carb-rise test". */
    val name: String

    /** From Start until the round has ended and the pump says Control-IQ is on. */
    val round: SlotRound?

    /** Once it has ended, until it is answered and the round has left Now. */
    val report: SlotReport?

    /** Whether "Test tonight" stands. */
    val offered: Boolean get() = false

    /** What stands under it, in full: the line has no Start, and no room. */
    val offerNote: RoundNote? get() = null

    /** What Done logged, "15 g logged", while Undo is offered. */
    val logged: String? get() = null

    /** One of its panels is open. */
    val up: Boolean

    /** The start panel. Start on the offer opens it: that starts nothing by itself. */
    fun openStart()
    fun openReport()

    /** X on the round: asks whether to end it. */
    fun askToEnd()

    /** X on the offer: not tonight. */
    fun dismissOffer() {}

    /** The report has slid up by itself. */
    fun reportShown()

    /** Done on a step he answers, and Undo on the bar that leaves, until its time is up. */
    fun done() {}
    fun undo() {}
    fun undoOver() {}
}

/** A running round, of any kind, in the words Now, the Bolus panel and its report have for it. */
interface SlotRound {
    /** The step it is at, from 1, and "2 of 5". */
    val number: Int
    val count: String

    /** What to do, or what it waits for. */
    val says: String

    /** How far along a step that waits is, and its full length: the bar. Null for a step that asks something. */
    val along: Pair<Int, Int>?

    /** How a step that waits stands, beside its count. */
    val stands: RoundNote? get() = null

    /** The same in as few words, for the line. */
    val brief: RoundNote? get() = stands

    /** Short states under [says], the most pressing first. */
    val notes: List<RoundNote>

    /** The step is done on the pump. */
    val onPump: Boolean

    /** The step is done with a bolus, which Now's Bolus gives. */
    val byBolus: Boolean get() = false

    /** The step has Done, which is dark while [logging]. */
    val hasDone: Boolean get() = false
    val logging: Boolean get() = false

    /** Until its last step: X ends it, and so do carbs and, but for one it asks for, a bolus. */
    val running: Boolean

    /** A bolus given now ends it. A pre-bolus always does while it is [running]. */
    val bolusEnds: Boolean get() = running

    val controlIq: ControlIq

    /** "Control-IQ Off" or "Control-IQ Unknown" while it is either. */
    val warning: String? get() = "Control-IQ $controlIq".takeIf { controlIq != ControlIq.On }
}

/** A few words about a round, and how much they matter. */
data class RoundNote(val words: String, val tone: Tone = Tone.Plain) {
    enum class Tone { Plain, Strong, Amber, Red }

    /** Something is wrong: the line says this before how the round stands. */
    val warns: Boolean get() = tone == Tone.Amber || tone == Tone.Red
}

/** How a round of any kind went. [ready] once the pump's history up to its end has been read; [shown] once it has slid up by itself; [answered] once saved. */
interface SlotReport {
    val ready: Boolean
    val spoiled: Any?
    val shown: Boolean
    val answered: Boolean

    /** "New" until it is answered. */
    val word: String get() = if (!answered) "New" else if (spoiled == null) "Counted" else "Spoiled"
}
