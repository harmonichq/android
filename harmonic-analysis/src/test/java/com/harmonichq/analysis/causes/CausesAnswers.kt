package com.harmonichq.analysis.causes

import com.harmonichq.analysis.detectors.isCorrection
import com.harmonichq.analysis.rows.CorrectionFactors
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.PromptResponse
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.Silence
import com.harmonichq.analysis.rules.falseLows
import com.harmonichq.analysis.rules.highs
import com.harmonichq.analysis.rules.lows
import com.harmonichq.analysis.rules.meals
import com.harmonichq.analysis.rules.without
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/** The same as `causes_answers.py`, from Kotlin. */
fun causesAnswers(history: History): Map<String, Any?> {
    val basal = history.basal()
    val boluses = history.boluses()
    val readings = history.readings().without(falseLows(history.readings(), history.promptResponses))
    val factors = CorrectionFactors(history.snapshots)
    val end = readings.last().t
    val out = linkedMapOf<String, Any?>(
        "answers" to List(4) { i -> answersKnown(history.promptResponses, end - (30 * i + 30).days, end - (30 * i).days).map { listOf(text(it.anchor), it.answer) } }
    )
    val given = answersKnown(history.promptResponses, readings.first().t, end)
    for (by in listOf(0, -45, 60)) {
        val shifted = readings.map { it.copy(bg = it.bg?.plus(by)) }
        val ways = lows(shifted).flatMapIndexed { i, low ->
            listOf(listOf(10 to "no"), listOf(11 to "no"), listOf(-4 to "carbs", 4 to "no"), listOf(-5 to "carbs", 4 to "no"))[i % 4]
                .map { (late, answer) -> (low.nadir.t + late.minutes).let { PromptResponse(0, "low", it, answer, null, it) } }
        }.sortedBy { it.anchor }
        fun told(responses: List<PromptResponse>, upToNext: Boolean) = episodes(shifted, basal, boluses, factors, responses, upToNext).map(::told)
        out["$by given"] = told(given, true)
        out["$by given_wide"] = told(given, false)
        out["$by ways"] = told(ways, true)
        out["$by counts"] = listOf(meals(boluses).size, lows(shifted).size, maxOf(0, boluses.count { it.isCorrection } - 1), highs(shifted).size)
    }
    return out
}

private fun told(episode: Episode) = mapOf(
    "span" to listOf(text(episode.start), text(episode.end)),
    "severity" to episode.severity,
    "happenings" to episode.happenings.map { listOf(kind(it), text(it.t), text(it.start), text(it.end), bg(it), it is WentLow && it.reboundApart) },
    "judgements" to episode.judgements.map { all ->
        all.map { listOf(it.cause.key, text(it.silence), if (it.silence == null) text(it.correction?.t) else null, text(it.nadir?.t)) }
    },
    "driver" to episode.driver?.let { listOf(it.cause.key, kind(it.happening), text(it.happening.t), text(it.at), it.stacked?.let { (a, b) -> listOf(a.number, b.number) }) },
    "claims" to episode.driver?.let {
        when (val at = it.happening) {
            is MealEaten -> listOf("meals", text(at.t))
            is WentLow -> listOf("lows", text(at.t))
            is Rebounded -> listOf("lows", text(at.low.nadir.t))
            is WentHigh -> listOf("highs", text(at.t))
            is CorrectionGiven -> listOf("correction_clusters", text(at.t))
            is Suspended -> error("a suspend has no cause")
        }
    },
    "explained" to episode.explained.map { text(it.t) },
)

private fun kind(one: Happening) = when (one) {
    is MealEaten -> "meal"
    is CorrectionGiven -> "correction"
    is WentLow -> "low"
    is WentHigh -> "high"
    is Rebounded -> "rebound"
    is Suspended -> "suspend"
}

private fun bg(one: Happening) = when (one) {
    is WentLow -> one.low.nadir.bg
    is WentHigh -> one.high.peak.bg
    is Rebounded -> one.peak.bg
    else -> null
}

private fun text(t: WallTime?) = t?.let { "$it.${Math.floorMod(it.micros, 1_000_000L).toString().padStart(6, '0')}" }

private fun text(silence: Silence?) = when (silence) {
    null -> null
    Silence.TOO_FEW_READINGS -> "insufficient_data"
    Silence.DID_NOT_HAPPEN -> "no_trigger"
    Silence.NOT_BY_ENOUGH -> "under_threshold"
    Silence.EXPLAINED -> "upstream_cause"
    Silence.EARLIER_BOLUS -> "owned_by_prior_bolus"
    Silence.ALREADY_HIGH -> "prior_high_baseline"
    Silence.STAYED_IN_RANGE -> "stayed_in_range"
    Silence.NO_LOW_FOLLOWED -> "horizon_expired"
    Silence.MEAL_AT_THE_LOW -> "owned_by_announced_meal"
}
