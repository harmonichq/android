package com.harmonichq.analysis.carbratio

import com.harmonichq.analysis.estimates.Estimate
import com.harmonichq.analysis.estimates.draws
import com.harmonichq.analysis.estimates.rangeOf
import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.rows.RatioBlock
import kotlin.math.abs
import kotlin.math.max

/** With fewer draws than this out of a thousand that tell the blocks apart, the runs do not either. */
private const val FEWEST_DRAWS = 800

/**
 * The carb ratio of every block of the [day] at once, from all of [runs]. A gram takes 1 / ratio units, so what a run took is a mix of
 * what its blocks take, by its [shares][CountedRun.shares] of each. This finds the ones that all the runs together fit
 * best, those with more carbs weighing more. A run in two blocks says something of both.
 */
internal class RatioFit(private val runs: List<CountedRun>, day: List<RatioBlock>) {
    /** What one run says: its [carbs] took [units] for each gram, with these [shares] of them in each block. */
    private class Equation(val carbs: Double, val units: Double, val shares: DoubleArray)

    private val blocks = day.map { it.start }.filter { block -> runs.any { block in it.shares } }

    /** The estimate for each block, by its start. Empty where the runs cannot tell the blocks apart. */
    val estimates: Map<Int, Estimate> = estimates()

    /** How many of the units for each gram in each block come from the change in glucose over its meals, which is the correction factor's to say. Empty where [estimates] is. */
    val fromGlucose: Map<Int, Double> =
        if (estimates.isEmpty()) emptyMap() else blocks.zip(solve(equations { it.changeUnits ?: 0.0 })!!.asIterable()).toMap()

    private fun equations(units: (MealRun) -> Double) =
        runs.map { (run, shares) -> Equation(run.carbs, units(run) / run.carbs, DoubleArray(blocks.size) { shares[blocks[it]] ?: 0.0 }) }

    private fun estimates(): Map<Int, Estimate> {
        if (runs.isEmpty()) return emptyMap()
        val equations = equations { it.insulin }
        val ratios = ratios(equations) ?: return emptyMap()
        val drawn = draws(equations).mapNotNull(::ratios)
        if (drawn.size < FEWEST_DRAWS) return emptyMap()
        return blocks.withIndex().associate { (i, block) ->
            val (lo, hi) = rangeOf(drawn.map { it[i] })
            block to Estimate(round(ratios[i], 4), lo, hi, runs.count { block in it.shares })
        }
    }

    private fun ratios(equations: List<Equation>): DoubleArray? =
        solve(equations)?.takeIf { units -> units.all { it.isFinite() && it > 0 } }?.let { units -> DoubleArray(units.size) { 1.0 / units[it] } }

    /** The units for each gram in each block, by weighted least squares. Null where some block cannot be told from the others. */
    private fun solve(equations: List<Equation>): DoubleArray? {
        val n = blocks.size
        val rows = Array(n) { DoubleArray(n + 1) }
        for (of in equations) for (i in 0 until n) {
            rows[i][n] += of.carbs * of.shares[i] * of.units
            for (j in 0 until n) rows[i][j] += of.carbs * of.shares[i] * of.shares[j]
        }
        val least = max(1e-12, rows.maxOf { row -> (0 until n).maxOf { abs(row[it]) } } * 1e-10)
        for (column in 0 until n) {
            val pivot = (column until n).maxBy { abs(rows[it][column]) }
            if (abs(rows[pivot][column]) <= least) return null
            rows[column] = rows[pivot].also { rows[pivot] = rows[column] }
            val scale = rows[column][column]
            for (k in 0..n) rows[column][k] /= scale
            for (i in 0 until n) if (i != column) {
                val factor = rows[i][column]
                for (k in 0..n) rows[i][k] -= factor * rows[column][k]
            }
        }
        return DoubleArray(n) { rows[it][n] }
    }
}
