package com.harmonichq.analysis.carbratio

import com.harmonichq.analysis.estimates.Cause
import com.harmonichq.analysis.estimates.CausedLow
import com.harmonichq.analysis.estimates.Estimate
import com.harmonichq.analysis.estimates.RECURS
import com.harmonichq.analysis.estimates.causedLows
import com.harmonichq.analysis.python.fsum
import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.python.sum
import com.harmonichq.analysis.rows.CorrectionFactors
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.RatioBlock
import com.harmonichq.analysis.rows.carbRatioAtPumpStep
import com.harmonichq.analysis.rows.ratioBlocks
import com.harmonichq.analysis.rules.TreatedLow
import com.harmonichq.analysis.rules.falseLows
import com.harmonichq.analysis.rules.without
import kotlin.math.abs
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.microseconds

/** The days that a carb ratio is measured over, however many are asked for of the basal rate: there are too few meals in less. */
const val RATIO_DAYS = 90

/** What the last [RATIO_DAYS] days say of the carb ratio in one block of the day. */
data class BlockRatio(
    /** The block, and the ratio set now. */
    val block: RatioBlock,
    /** The runs that count, by time, with the part of each that was eaten here. */
    val runs: List<CountedRun>,
    /** The ratio that [runs] measured. None under three runs' worth, or where they cannot tell this block from another. */
    val measured: Estimate,
    /** How much of 1 / [measured] comes from the change in glucose over the meals, and so rests on the correction factor. Null where [measured] is none. */
    val fromGlucose: Double?,
    /** Whether the history goes back far enough, and there are enough runs, to go by [measured]. */
    val enough: Boolean,
    /** All the carbs of the meals here, whether they count or not. */
    val carbs: Double,
    /** The lows that the meals here brought about, by time. */
    val lows: List<CausedLow>,
    /** The lows headed off after the meals here, whose carbs are in no run. */
    val headedOff: List<TreatedLow>,
    /** All the carbs that treated a low after the meals here, those of [headedOff] too. */
    val treatedWith: Double,
) {
    /** Half way from the ratio set to [measured], and no more than a fifth of it at once. */
    val suggested: Double? = if (block.ratio == null || measured.value == null) null else {
        val half = block.ratio + (measured.value - block.ratio) / 2.0
        round(minOf(maxOf(half, block.ratio * (1.0 - LARGEST_STEP)), block.ratio * (1.0 + LARGEST_STEP)), 1)
    }

    /** Whether the ratio set is outside the range of [measured], and that is not too wide to go by. */
    val disagrees: Boolean get() = !measured.wide && measured.excludes(block.ratio, ::carbRatioAtPumpStep)

    /** Whether [suggested] is one to make. */
    val moves: Boolean get() = enough && disagrees && measured.value != block.ratio && abs(suggested!! - block.ratio!!) >= 1e-9

    /** The days with a low after a meal here. */
    val lowDays: Int get() = lows.map { it.t.day }.distinct().size

    val lowsRecur: Boolean get() = lowDays >= RECURS
}

private const val LARGEST_STEP = 0.2

/** Runs' worth, where a run that is part here counts as that part. */
private const val FEWEST_TO_MEASURE = 3
private const val FEWEST_TO_MOVE = 8

/** Each block of the day at one carb ratio, from the last [RATIO_DAYS] days of [history]. */
fun carbRatioAnalysis(history: History): List<BlockRatio> {
    val blocks = ratioBlocks(history.snapshots.maxByOrNull { it.capturedAt }?.schedule(Parameter.CARB_RATIO).orEmpty())
    val now = history.lastReadingOrBasal() ?: return emptyList()
    val from = now - RATIO_DAYS.days
    // Everything before counts too: a run is read whole, with what was still acting when it began.
    val boluses = history.boluses(until = now + 1.microseconds)
    val readings = history.readings()
    val insulinSince = listOfNotNull(boluses.firstOrNull()?.t, readings.firstOrNull()?.t, history.basal().firstOrNull()?.t).min()
    val lows = causedLows(readings.without(falseLows(readings, history.promptResponses)), boluses)
    val meals = MealRuns(
        boluses, readings, history.basal(), history.carbEntries(until = now + 1.microseconds).filter { it.enteredAt <= now }, lows, CorrectionFactors(history.snapshots), insulinSince,
    )
    val runs = meals.all().filter { it.t >= from }
    val counted = countedRuns(runs, blocks, history.snapshots)
    val fit = RatioFit(counted, blocks)
    val inRuns = runs.flatMap { it.rescues.flatten() }.map { it.t }.toSet()
    val headedOff = meals.headedOff.filter { it.bolus!!.t >= from && it.entry.t !in inRuns }

    return blocks.map { block ->
        val own = counted.filter { block.start in it.shares }
        val worth = own.count { it.whole(block.start) } + fsum(own.filter { !it.whole(block.start) }.map { it.shares.getValue(block.start) })
        val measured = fit.estimates[block.start]?.takeIf { worth >= FEWEST_TO_MEASURE }
        val here = runs.flatMap { run -> run.boluses.zip(run.rescues).filter { (meal, _) -> meal.t.minuteOfDay in block } }
        val after = headedOff.filter { it.bolus!!.t.minuteOfDay in block }
        BlockRatio(
            block, own, measured ?: Estimate.none(own.size), if (measured == null) null else fit.fromGlucose.getValue(block.start),
            enough = now - insulinSince >= RATIO_DAYS.days && measured != null && worth >= FEWEST_TO_MOVE,
            carbs = round(sum(here.map { (meal, _) -> meal.carbs!! }), 3),
            lows = lows.filter { it.cause == Cause.CARB_RATIO && it.t >= from && it.bolus!!.t.minuteOfDay in block },
            headedOff = after,
            treatedWith = sum(after.map { it.entry.grams ?: 0.0 }) + sum(here.map { (_, treated) -> round(sum(treated.map { it.grams!! }), 3) }),
        )
    }
}
