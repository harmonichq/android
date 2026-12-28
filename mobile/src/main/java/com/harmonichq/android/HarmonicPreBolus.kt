package com.harmonichq.android

import android.content.Context
import com.harmonichq.bolus.PreBolusBook
import com.harmonichq.bolus.PreBoluses
import com.harmonichq.bolus.WaitingPreBolus
import com.harmonichq.data.PreBolusRecord
import com.harmonichq.ui.now.PreBolus

/**
 * The process's one [PreBoluses], so a pre-bolus sent from Now or the watch is written down once
 * the pump takes it, whichever side then checks it (#54, #103). Its book is [PreBolusRecord]; its
 * target is [PreBolusTarget]'s. One starting, its X and Undo end the suggested bolus there is, as each changes what that aims at (#399).
 */
object HarmonicPreBolus {
    private var instance: PreBoluses? = null

    fun of(context: Context): PreBoluses = instance ?: make(context.applicationContext).also { instance = it }

    /** A keeper over [context]'s record on [clockMs]: the process's is [of]'s. */
    fun make(context: Context, clockMs: () -> Long = System::currentTimeMillis) =
        PreBoluses(Book(context), target = { PreBolusTarget.of(context).target }, clockMs = clockMs)
            .apply { onChanged = { HarmonicSuggestions.preBolusChanged(context) } }

    /** [PreBolusRecord], as the keeper writes in it. */
    private class Book(private val context: Context) : PreBolusBook {
        override fun waiting(nowMs: Long) = PreBolusRecord.pending(context, nowMs)?.let { find(it.id) }

        override fun find(id: String) = start(id)?.let { WaitingPreBolus(it.id, it.t, it.hundredths, it.target, it.belowTarget, HarmonicSuggestions.belowTargetSince(context, it.id)) }

        override fun started(id: String, t: Long, hundredths: Int, target: Int, belowTarget: Int) =
            PreBolusRecord.start(context, id, t, hundredths, target, belowTarget)

        override fun finished(preBolusId: String, t: Long, hundredths: Int, carbs: Int, preBolusLine: Int) {
            val start = start(preBolusId) ?: return
            PreBolusRecord.finish(context, PreBolus(start.id, start.t, start.hundredths, start.target, start.belowTarget), t, hundredths, carbs, preBolusLine)
        }

        override fun ended(id: String, t: Long) = PreBolusRecord.end(context, ofId(id), t)
        override fun undone(id: String, t: Long) = PreBolusRecord.undo(context, ofId(id), t)

        private fun start(id: String) = PreBolusRecord.read(context).lastOrNull { it.kind == PreBolusRecord.START && it.id == id }

        /** The record's X and Undo name a pre-bolus by its id alone. */
        private fun ofId(id: String) = PreBolus(id, 0, 0, 0, 0)
    }
}
