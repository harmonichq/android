package com.harmonichq.analysis.detectors

import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.CorrectionFactors
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.Low
import com.harmonichq.analysis.rules.Meal
import com.harmonichq.analysis.rules.Silence
import com.harmonichq.analysis.rules.between
import com.harmonichq.analysis.rules.explained
import com.harmonichq.analysis.rules.lows
import com.harmonichq.analysis.rules.meals
import com.harmonichq.analysis.rules.suspends
import kotlin.time.Duration.Companion.hours

/** The same as `detectors_answers.py`, from Kotlin. */
fun detectorsAnswers(history: History): Map<String, Any?> {
    val basal = history.basal()
    val boluses = history.boluses()
    val factors = CorrectionFactors(history.snapshots)
    return mapOf("suspends" to suspends(basal).map { listOf(text(it.start), text(it.end)) }) + listOf(0, -45, 60).associate { by ->
        "$by" to judged(history.readings().map { it.copy(bg = it.bg?.plus(by)) }, basal, boluses, factors)
    }
}

private class Around(val readings: List<CgmReading>, val basal: List<BasalEvent>, val boluses: List<BolusEvent>)

private fun judged(readings: List<CgmReading>, basal: List<BasalEvent>, boluses: List<BolusEvent>, factors: CorrectionFactors): Map<String, Any?> {
    fun around(start: WallTime, end: WallTime = start) = (start - 5.hours to end + 5.hours).let { (from, to) ->
        Around(readings.between(from, to), basal.between(from, to) { it.t }, boluses.between(from, to) { it.t })
    }
    fun undercount(meal: Meal) = around(meal.t).run { text(carbUndercount(meal, this.readings, this.basal, this.boluses, factors)) }
    fun suspend(meal: Meal) = around(meal.t).run { text(mealSuspend(meal, this.readings, this.basal, this.boluses)) }
    fun onBoard(low: Low) = around(low.nadir.t).run { correctionOnBoard(low, this.readings, this.basal, this.boluses) }.let { listOf(text(it.silence), text(it.correction?.t)) }
    fun overTreated(low: Low) = around(low.nadir.t).run { overTreatedLow(low, this.readings, this.boluses) }
        .let { listOf(text(it.silence), it.rebound?.peak?.bg, text(it.rebound?.peak?.t), if (it.rebound?.peak == null) null else text(it.rebound.end)) }
    fun stacked(some: List<BolusEvent>, every: Boolean) = around(some.first().t, some.last().t).run {
        if (every) stackedCorrections(some, this.readings, this.basal, this.boluses) else stackedCorrections(some, this.readings, this.basal)
    }.let { listOf(text(it.silence), it.first?.number, it.second?.number, text(it.nadir?.t)) }

    val meals = meals(boluses)
    val lows = lows(readings)
    val corrections = boluses.filter { it.isCorrection }
    val some = corrections.indices.map { corrections.subList(it, minOf(it + 2 + it % 4, corrections.size)) }
    return mapOf(
        "undercount" to meals.map(::undercount),
        "meal_suspend" to meals.map(::suspend),
        "on_board" to lows.map(::onBoard),
        "over_treated" to lows.map(::overTreated),
        "corrections" to corrections.map { it.number },
        "stacked" to some.map { stacked(it, false) },
        "stacked_on_every_bolus" to some.map { stacked(it, true) },
        "explained" to readings.filterIndexed { i, _ -> i % 11 == 0 }.map { reading -> around(reading.t).run { explained(reading.t, this.readings, this.basal) } },
    )
}

private fun text(t: WallTime?) = t?.let { "$it.${Math.floorMod(it.micros, 1_000_000L).toString().padStart(6, '0')}" }

private fun text(silence: Silence?) = when (silence) {
    null -> null
    Silence.TOO_FEW_READINGS -> "insufficient_data"
    Silence.DID_NOT_HAPPEN -> "no_trigger"
    Silence.NOT_BY_ENOUGH -> "under_threshold"
    Silence.EXPLAINED -> "upstream_cause"
    Silence.NO_LOW_FOLLOWED -> "horizon_expired"
    Silence.MEAL_AT_THE_LOW -> "owned_by_announced_meal"
    else -> error("a meal's reason")
}
