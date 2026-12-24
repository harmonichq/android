package com.harmonichq.analysis.causes

import com.harmonichq.analysis.detectors.carbUndercount
import com.harmonichq.analysis.detectors.correctionOnBoard
import com.harmonichq.analysis.detectors.mealAfter
import com.harmonichq.analysis.detectors.mealSuspend
import com.harmonichq.analysis.detectors.overTreatedLow
import com.harmonichq.analysis.detectors.stackedCorrections
import com.harmonichq.analysis.meals.lateBolus
import com.harmonichq.analysis.meals.missedMeal
import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.CorrectionFactors
import com.harmonichq.analysis.rows.PromptResponse
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.HIGH
import com.harmonichq.analysis.rules.LOW
import com.harmonichq.analysis.rules.Low
import com.harmonichq.analysis.rules.Silence
import com.harmonichq.analysis.rules.between
import com.harmonichq.analysis.rules.minutesSince
import kotlin.time.Duration.Companion.minutes

/** What can bring on a high or a low. [key] is the engine's name for it, and [title] what the app calls it. */
enum class Cause(val key: String, val title: String) {
    CARB_UNDERCOUNT("carb_undercount", "Carb undercount"),
    LATE_BOLUS("late_bolus", "Late bolus"),
    MEAL_OVER_DELIVERY("meal_over_delivery", "Meal over-delivery"),
    OVER_TREATED_LOW("over_treated_low", "Over-treated low"),
    STACKED_CORRECTIONS("correction_stacking", "Correction stacking"),
    CORRECTION_ON_BOARD("correction_on_iob", "Correction on active insulin"),
    MISSED_MEAL("missed_meal", "Missed / unannounced meal"),
}

/**
 * Whether [cause] was at work where something happened: [silence] is why not, and null where it was. [correction] is
 * the one on insulin at work, and [nadir] the low that stacked corrections brought on.
 */
data class Judgement(val cause: Cause, val silence: Silence?, val correction: BolusEvent? = null, val nadir: CgmReading? = null)

/** What drove an episode: the first [happening] in it with a [cause]. [at] is when, which for a high is its start, and [stacked] the two corrections. */
data class Driver(val cause: Cause, val happening: Happening, val at: WallTime, val stacked: Pair<BolusEvent, BolusEvent>? = null)

/** The rebound of a low that was treated with too much. A high that starts in it is the low's. */
data class LowsRebound(val low: Low, val end: WallTime) {
    internal fun explains(high: WentHigh) = high.start > low.nadir.t && high.start <= end
}

/**
 * What happened close together ([happenings], by when each starts), with every judgement of each in [judgements], and
 * the one cause it is given ([driver], null for none). [explained] are the highs in it that a low explains.
 */
data class Episode(
    val happenings: List<Happening>,
    val judgements: List<List<Judgement>>,
    val driver: Driver?,
    val explained: List<WentHigh>,
    val start: WallTime,
    val end: WallTime,
    /** How long and how far glucose was out of range, a low counted three times. */
    val severity: Double,
)

/**
 * The episodes in the readings, basal and [boluses] given, which are in time order, and what caused each. [responses]
 * are the answers to questions about lows, from [answersKnown]. With [upToNext], an episode is judged only by what came
 * up to five hours after the next one started, as Day and the patterns do, and else up to five hours after its own end.
 */
fun episodes(
    readings: List<CgmReading>,
    basal: List<BasalEvent>,
    boluses: List<BolusEvent>,
    factors: CorrectionFactors,
    responses: List<PromptResponse>,
    upToNext: Boolean,
): List<Episode> {
    fun ateNothing(low: Low) = responses.filter { (it.anchor - low.nadir.t).absoluteValue <= 10.minutes }
        .minByOrNull { (it.anchor - low.nadir.t).absoluteValue }?.answer == "no"

    fun judge(group: Group, end: WallTime, known: List<LowsRebound>): Judged {
        val from = group.start - AROUND
        val to = end + AROUND
        return Judge(readings.between(from, to), basal.between(from, to) { it.t }, boluses.between(from, to) { it.t }, factors, ::ateNothing)
            .judge(group, known)
    }

    val groups = groups(readings, basal, boluses, ::ateNothing) { judge(it, it.end, emptyList()).driver?.cause == Cause.CORRECTION_ON_BOARD }
    // A high can come before the rebound that it is in is told, so those told apart are known from the start.
    val rebounds = groups.flatMap { it.all }.filterIsInstance<Rebounded>().mapTo(ArrayList()) { LowsRebound(it.low, it.end) }
    val judged = groups.mapIndexed { i, group ->
        val next = groups.getOrNull(i + 1)?.start
        judge(group, if (upToNext && next != null) minOf(group.end, next) else group.end, rebounds).also { found -> rebounds += found.rebounds.filter { it !in rebounds } }
    }

    // A high that a low explains counts as part of the low, until it is over or a next meal comes.
    val highsEnd = HashMap<LowsRebound, WallTime>()
    for ((high, rebound) in judged.flatMap { it.explained }) {
        val meal = mealAfter(rebound.low.nadir.t, boluses)
        highsEnd.merge(rebound, if (meal == null) high.end else minOf(high.end, meal), ::maxOf)
    }
    return groups.mapIndexed { i, group ->
        val found = judged[i]
        val next = groups.getOrNull(i + 1)?.start
        val end = if (next == null) group.end else minOf(group.end, next)
        val over = if (found.reboundEnd != null) {
            val nextDriven = groups.indices.firstOrNull { it > i && judged[it].driver != null }?.let { groups[it].start }
            val rebound = (found.rebounds.mapNotNull { highsEnd[it] } + found.reboundEnd).max()
            maxOf(end, if (nextDriven == null) rebound else minOf(rebound, nextDriven))
        } else {
            backInRange(group.start, end, next, readings)
        }
        Episode(group.all, found.judgements, found.driver, found.explained.map { it.first }, group.start, over, severity(readings.between(group.start, over)))
    }
}

/** The answers to questions about lows from [from] to [now] that were given by then. A low answered as not real is known at any time. */
fun answersKnown(responses: List<PromptResponse>, from: WallTime, now: WallTime): List<PromptResponse> =
    responses.filter { it.detector == "low" && it.anchor in from..now && (it.answer == "false-low" || it.answeredAt <= now) }

private val AROUND = 300.minutes

/** What was found in one group. [reboundEnd] is set where its cause is a low treated with too much. */
private class Judged(
    val judgements: List<List<Judgement>>,
    val driver: Driver?,
    val reboundEnd: WallTime?,
    val rebounds: List<LowsRebound>,
    val explained: List<Pair<WentHigh, LowsRebound>>,
)

private class Judge(
    private val readings: List<CgmReading>,
    private val basal: List<BasalEvent>,
    private val boluses: List<BolusEvent>,
    private val factors: CorrectionFactors,
    private val ateNothing: (Low) -> Boolean,
) {
    fun judge(group: Group, known: List<LowsRebound>): Judged {
        val corrections = group.all.filterIsInstance<CorrectionGiven>()
        val stacked = if (corrections.size < 2) null else stackedCorrections(corrections.map { it.bolus }, readings, basal, boluses)
        val rebounds = ArrayList<LowsRebound>()
        val explained = ArrayList<Pair<WentHigh, LowsRebound>>()
        var driver: Driver? = null
        var reboundEnd: WallTime? = null
        val judgements = group.all.map { one ->
            val found = when (one) {
                is MealEaten -> listOf(
                    Judgement(Cause.CARB_UNDERCOUNT, carbUndercount(one.meal, readings, basal, boluses, factors)),
                    Judgement(Cause.LATE_BOLUS, lateBolus(one.meal, readings, basal, boluses).silence),
                    Judgement(Cause.MEAL_OVER_DELIVERY, mealSuspend(one.meal, readings, basal, boluses)),
                )
                is WentLow -> buildList {
                    if (!one.reboundApart && !ateNothing(one.low)) {
                        val (silence, rebound) = overTreatedLow(one.low, readings, boluses)
                        add(Judgement(Cause.OVER_TREATED_LOW, silence))
                        if (silence == null) rebounds += LowsRebound(one.low, rebound!!.end)
                    }
                    correctionOnBoard(one.low, readings, basal, boluses).let { add(Judgement(Cause.CORRECTION_ON_BOARD, it.silence, correction = it.correction)) }
                }
                is WentHigh -> {
                    val rebound = (known + rebounds).firstOrNull { it.explains(one) }
                    if (rebound != null) explained += one to rebound
                    listOf(Judgement(Cause.MISSED_MEAL, missedMeal(one.start, readings, basal, boluses, rebound != null).silence))
                }
                is Rebounded -> {
                    rebounds += LowsRebound(one.low, one.end)
                    listOf(Judgement(Cause.OVER_TREATED_LOW, null))
                }
                is CorrectionGiven -> when {
                    stacked == null -> emptyList()
                    stacked.silence == null -> if (one.bolus === stacked.second) listOf(Judgement(Cause.STACKED_CORRECTIONS, null, nadir = stacked.nadir)) else emptyList()
                    else -> if (one.t == corrections.last().t) listOf(Judgement(Cause.STACKED_CORRECTIONS, stacked.silence)) else emptyList()
                }
                is Suspended -> emptyList()
            }
            if (driver == null) {
                // Stacked corrections count from the start of their run, and not from a correction hours before.
                driver = if (one is CorrectionGiven) {
                    if (stacked == null || stacked.silence != null || one.bolus !== stacked.start) null
                    else Driver(Cause.STACKED_CORRECTIONS, CorrectionGiven(stacked.second!!), stacked.second.t, stacked.first!! to stacked.second)
                } else {
                    found.firstOrNull { it.silence == null }?.let { Driver(it.cause, one, if (one is WentHigh) one.start else one.t) }
                }
                if (driver?.cause == Cause.OVER_TREATED_LOW) reboundEnd = rebounds.last().end
            }
            found
        }
        return Judged(judgements, driver, reboundEnd, rebounds, explained)
    }
}

/**
 * When an episode that ends out of range, or has no reading, is over: at the first reading in range after it, within
 * three hours and before the [next]. Else it is over at the last reading before that.
 */
private fun backInRange(start: WallTime, end: WallTime, next: WallTime?, readings: List<CgmReading>): WallTime {
    val last = readings.between(start, end).lastOrNull { it.bg != null }
    if (last != null && last.bg!! in LOW..HIGH) return end
    val after = readings.between(end, (end + 180.minutes).let { if (next != null && next < it) next else it }).filter { it.bg != null && it.t > end }
    return (after.firstOrNull { it.bg!! in LOW..HIGH } ?: after.lastOrNull())?.t ?: end
}

/** In mg/dL times minutes. The lowest reading counts for another 15 minutes, so that a deep low outweighs a long shallow one. */
private fun severity(readings: List<CgmReading>): Double {
    val valued = readings.filter { it.bg != null }
    if (valued.isEmpty()) return 0.0
    fun out(bg: Double) = if (bg < LOW) (LOW - bg) * 3.0 else if (bg > HIGH) bg - HIGH else 0.0
    fun gap(i: Int) = if (i in 1..valued.lastIndex) minOf(15.0, valued[i].t.minutesSince(valued[i - 1].t)) else 15.0
    var score = 0.0
    valued.forEachIndexed { i, reading -> score += out(reading.bg!!) * (gap(i) / 2.0 + gap(i + 1) / 2.0) }
    val lowest = valued.minOf { it.bg!! }
    return if (lowest < LOW) score + out(lowest) * 15.0 else score
}
