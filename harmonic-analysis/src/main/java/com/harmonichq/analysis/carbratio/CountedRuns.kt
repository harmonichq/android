package com.harmonichq.analysis.carbratio

import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.python.sum
import com.harmonichq.analysis.rows.MealRunEvidence
import com.harmonichq.analysis.rows.PastBlock
import com.harmonichq.analysis.rows.RatioBlock
import com.harmonichq.analysis.rows.Snapshot
import com.harmonichq.analysis.rows.proveRuns

/** A run that counts toward the carb ratios set now. [shares] is the part of its carbs that was eaten in each block, by the block's start. */
data class CountedRun(val run: MealRun, val shares: Map<Int, Double>) {
    /** Whether all of it was eaten in the block that starts at [block]. */
    fun whole(block: Int): Boolean = shares.keys == setOf(block)
}

/**
 * Those of [runs] that the blocks of today's carb ratios can be measured from: no carb
 * ratio changed during the run, every bolus had the ratio of the block it is in now, and the run [measures] one.
 */
fun countedRuns(runs: List<MealRun>, blocks: List<RatioBlock>, snapshots: List<Snapshot>): List<CountedRun> {
    fun MealRun.at(i: Int) = blocks.firstOrNull { boluses[i].t.minuteOfDay in it }
    val proven = blocks.associateWith { block ->
        proveRuns(runs.mapNotNull { run -> run.evidence { run.at(it) == block }.takeIf { it.boluses.isNotEmpty() } }, snapshots)
    }
    val current = runs.filter { run ->
        run.measures && run.boluses.indices.all { i ->
            val block = run.at(i)
            block?.ratio != null && proven.getValue(block)[run.t]?.block == PastBlock(block.start, block.end, block.ratio)
        }
    }
    return best(current).map { run ->
        val shares = LinkedHashMap<Int, Double>()
        run.boluses.forEachIndexed { i, bolus ->
            val eaten = bolus.carbs!! + round(sum(run.rescues[i].map { it.grams!! }), 3)
            shares.merge(run.at(i)!!.start, eaten / run.carbs, Double::plus)
        }
        CountedRun(run, shares)
    }
}

private fun MealRun.evidence(of: (Int) -> Boolean) =
    MealRunEvidence(t, last + MEAL_LASTS, boluses.filterIndexed { i, _ -> of(i) }.map { it.t to it.carbRatio })

/** Whether a run measures a ratio, and is not a bare hint of which way it is off or mixed with an earlier meal. */
val MealRun.measures: Boolean get() = apart && !overshot

/** Those of [runs] to work a ratio out from: the ones whose end is known, or all where that is so for none. */
fun best(runs: List<MealRun>): List<MealRun> = runs.filter { it.measures }.let { all -> all.filter { it.changeUnits != null }.ifEmpty { all } }
