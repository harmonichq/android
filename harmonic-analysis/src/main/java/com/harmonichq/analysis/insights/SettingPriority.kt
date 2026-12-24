package com.harmonichq.analysis.insights

import com.harmonichq.analysis.basal.BasalHalfHour
import com.harmonichq.analysis.carbratio.BlockRatio
import com.harmonichq.analysis.carbratio.RATIO_DAYS
import com.harmonichq.analysis.day.delivered
import com.harmonichq.analysis.estimates.Frequency
import com.harmonichq.analysis.python.median
import com.harmonichq.analysis.python.sum
import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rules.basalDoses
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The insulin a day that what a change is worth is measured by. */
private const val USUAL_DAY = 50.0
private const val FEWEST_DAYS = 5

/** The insulin of a usual day in the rows given, in units: the median day's or, with fewer than five days, 50. */
internal fun dailyInsulin(basal: List<BasalEvent>, boluses: List<BolusEvent>): Double {
    val days = HashMap<Long, Double>()
    for (bolus in boluses) if (bolus.delivered) days.merge(bolus.t.day, bolus.units!!, Double::plus)
    for (dose in basalDoses(basal)) days.merge(dose.t.day, dose.units, Double::plus)
    val some = days.values.filter { it > 0.0 }
    return if (some.size < FEWEST_DAYS) USUAL_DAY else median(some)
}

/** Up to here a change is worth as much as it moves, in units a day. Past it, each unit more adds less, and it stays under 1. */
private const val IN_STEP = 0.7

/** What a change that moves [units] a day is worth, from 0 to 1, to someone who takes [daily] a day. */
private fun worth(units: Double, daily: Double): Double {
    if (units <= 0.0) return 0.0
    val moved = units * USUAL_DAY / daily
    if (moved <= IN_STEP) return moved
    val left = 1.0 - IN_STEP
    val past = moved - IN_STEP
    return IN_STEP + left * past / (past + left)
}

/** The nights that a basal change has to show itself in, at the least. */
private const val FEWEST_NIGHTS = 30

/**
 * The priority of all the changes to the basal rates together: what they move, and how often a night of the longest
 * known stretch took more or less than is set, the way that the change goes. 0 where nothing moves.
 */
internal fun basalPriority(day: List<BasalHalfHour>, daily: Double): Int {
    val moving = day.filter { it.step.verdict.moves }
    val stretch = stretches(moving).maxWithOrNull(compareBy<List<BasalHalfHour>> { of -> of.sumOf { it.nights.size } }.thenBy { of -> sum(of.map { abs(it.change) }) }) ?: return 0
    val nights = stretch.flatMap { half -> half.nights.map { it.day to it.rate - half.set!! } }.groupBy({ it.first }, { it.second })
    val sameWay = nights.values.count { of -> (sum(of) / of.size).let { if (stretch[0].change > 0) it > 0 else it < 0 } }
    return priority(worth(sum(moving.map { abs(it.change) * 0.5 }), daily), Frequency(sameWay, max(FEWEST_NIGHTS, nights.size)).lo)
}

private val BasalHalfHour.change: Double get() = step.rate!! - set!!

/** The half hours that change the same way, with no more than one between them. */
private fun stretches(moving: List<BasalHalfHour>): List<List<BasalHalfHour>> {
    val stretches = ArrayList<MutableList<BasalHalfHour>>()
    for (half in moving) {
        val last = stretches.lastOrNull()?.last()
        if (last != null && (last.change > 0) == (half.change > 0) && half.index - last.index <= 2) stretches.last() += half else stretches += mutableListOf(half)
    }
    return stretches
}

/**
 * The priority of all the changes to the carb ratios together: what they move and the carbs that lows after meals were
 * treated with, in all blocks, and how often the block that stands highest by itself shows the need. 0 where nothing moves.
 */
internal fun carbRatioPriority(blocks: List<BlockRatio>, daily: Double): Int {
    val moving = blocks.filter { it.moves }
    val first = moving.maxWithOrNull(compareBy<BlockRatio> { priority(worth(it.moved, daily), it.often) }.thenByDescending { it.block.start }) ?: return 0
    val treated = sum(blocks.map { it.treatedWith }) / RATIO_DAYS
    return priority(worth(sum(moving.map { it.moved }) + treated / first.measured.value!!, daily), first.often)
}

/** The insulin that the change moves, in units a day. */
private val BlockRatio.moved: Double get() = carbs / RATIO_DAYS * abs(1.0 / block.ratio!! - 1.0 / suggested!!)

/** How often this shows at the least: runs on the measured side of the ratio set, days with a low after a meal, or days with one headed off. */
private val BlockRatio.often: Double
    get() {
        val above = measured.value!! > block.ratio!!
        val runs = Frequency(runs.count { if (above) it.run.ratio > block.ratio else it.run.ratio < block.ratio }, runs.size)
        val days = listOf(lowDays, headedOff.map { it.entry.t.day }.distinct().size).map { Frequency(min(it, RATIO_DAYS), RATIO_DAYS) }
        return (days + runs).filter { it.times > 0 }.maxOfOrNull { it.lo } ?: 0.0
    }
