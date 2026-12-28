package com.harmonichq.bolus

/**
 * A pre-bolus the pump took that is not yet finished, ended or lapsed (#54): [hundredths] sent at
 * [sentMs] (epoch ms, its Sent to pump), worked out down to [target] mg/dL, [belowTarget]
 * hundredths of it below the pump's target. [suggested] has each suggested bolus delivered
 * since, by its bolus id (#399).
 */
data class WaitingPreBolus(val id: String, val sentMs: Long, val hundredths: Int, val target: Int, val belowTarget: Int, val suggested: Map<String, SuggestedBolus> = emptyMap()) {
    /** What the suggestions put below target, hundredths. */
    val suggestedBelow get() = suggested.values.sumOf { it.belowTarget }
}

/** A suggested bolus delivered while a pre-bolus waited: [belowTarget] hundredths of it went below the pump's target, 0 for none, and it is [running] until the pump is done with it. */
data class SuggestedBolus(val belowTarget: Int, val running: Boolean = false)

/** Where pre-boluses are written down. In the app it is the phone's pre-bolus record; in tests, memory. */
interface PreBolusBook {
    /** The pre-bolus waiting at [nowMs]: sent under 30 minutes ago, not finished, and not ended unless undone. */
    fun waiting(nowMs: Long): WaitingPreBolus?
    /** The pre-bolus [id] as [waiting] gives it, whether or not it still waits; null for one never written down. */
    fun find(id: String): WaitingPreBolus?
    /** The pump took a pre-bolus at [t]. */
    fun started(id: String, t: Long, hundredths: Int, target: Int, belowTarget: Int)
    /** The pump took [preBolusId]'s Finish at [t], [preBolusLine] hundredths taken off for the pre-bolus and the suggestions after it. */
    fun finished(preBolusId: String, t: Long, hundredths: Int, carbs: Int, preBolusLine: Int)
    /** The X, at [t]. */
    fun ended(id: String, t: Long)
    /** Undo after the X, at [t]. */
    fun undone(id: String, t: Long)
}

/**
 * Pre-bolus to target (#54), for the phone's Bolus panel and the watch alike: its numbers, and
 * the pre-bolus and Finish written down once the pump takes them, now or at a later check, from
 * whichever side sent or checked them. [target] is Settings' Pre-bolus target, mg/dL.
 */
class PreBoluses(
    private val book: PreBolusBook,
    val target: () -> Int,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    /** What a bolus is, written down once the pump takes it. */
    sealed interface Sending {
        val hundredths: Int
        data class Start(override val hundredths: Int, val target: Int, val belowTarget: Int) : Sending
        data class Finish(override val hundredths: Int, val preBolusId: String, val carbs: Int, val preBolusLine: Int) : Sending
    }

    /** Bolus ids sent as a pre-bolus or a Finish, until the pump takes or refuses them. */
    private val awaiting = java.util.concurrent.ConcurrentHashMap<String, Sending>()

    /** Called when one starts, its X ends it, or Undo brings it back: the target of the suggested boluses changes (#399). */
    @Volatile var onChanged: () -> Unit = {}

    fun waiting(): WaitingPreBolus? = book.waiting(clockMs())

    /** The pre-bolus [id], also once it no longer waits: a suggestion delivered while it did can be confirmed after that. */
    fun find(id: String): WaitingPreBolus? = book.find(id)

    /** A pre-bolus or Finish is being sent as [bolusId]. */
    fun sending(bolusId: String, what: Sending) {
        awaiting[bolusId] = what
    }

    /** [answer] about [bolusId], from its bolus or a check: written down if the pump took it. */
    fun answered(bolusId: String, answer: Answer) {
        val what = awaiting[bolusId] ?: return
        if (answer.outcome == Outcome.NOT_SENT) awaiting.remove(bolusId)
        if (answer.outcome != Outcome.SENT) return
        if (awaiting.remove(bolusId) == null) return
        val t = clockMs()
        when (what) {
            is Sending.Start -> {
                book.started(bolusId, t, what.hundredths, what.target, what.belowTarget)
                onChanged()
            }
            is Sending.Finish -> book.finished(what.preBolusId, t, what.hundredths, what.carbs, what.preBolusLine)
        }
    }

    /** The X: ends [id] at once, if it is the one waiting. */
    fun end(id: String) {
        if (waiting()?.id != id) return
        book.ended(id, clockMs())
        onChanged()
    }

    /** Undo after the X: [id] waits again, still lapsing from when it was sent. */
    fun undo(id: String) {
        book.undone(id, clockMs())
        onChanged()
    }

    companion object {
        /**
         * Below target, hundredths: from the lower of [q]'s blood sugar and the pump's target down to
         * [target], at the pump's correction factor, rounded down; none without a blood sugar.
         */
        fun belowTarget(q: Quote, target: Int): Int? {
            val bg = q.bloodSugar ?: return null
            return maxOf(0, (minOf(bg, q.target) - target) * 100 / q.correctionFactor)
        }

        /** A pre-bolus's dose: [q]'s correction with nothing for carbs, and Below target. */
        fun dose(q: Quote, target: Int): Int? = belowTarget(q, target)?.let { q.hundredths + it }

        /**
         * Finish's Pre-bolus line, hundredths: [p]'s Below target, only as far as [q]'s calculator
         * left it, the smaller of Below target and the pump's insulin on board ([pumpOnBoard],
         * hundredths) less the calculator's On board.
         */
        fun line(q: Quote, p: WaitingPreBolus, pumpOnBoard: Int): Int = minOf(p.belowTarget, left(q, pumpOnBoard))

        /** Finish's Suggested line, hundredths: by the same rule, what the suggestions delivered since put below the target, as far as [line] left it, of the insulin and of the dose (#399). */
        fun suggestedLine(q: Quote, p: WaitingPreBolus, pumpOnBoard: Int): Int = line(q, p, pumpOnBoard).let { minOf(p.suggestedBelow, left(q, pumpOnBoard) - it, maxOf(0, q.hundredths - it)) }

        private fun left(q: Quote, pumpOnBoard: Int) = maxOf(0, pumpOnBoard + q.onBoard)

        /** A Finish's dose: [q]'s, less [takenOff], its [line] and [suggestedLine]. */
        fun finishDose(q: Quote, takenOff: Int): Int = maxOf(0, q.hundredths - takenOff)
    }
}
