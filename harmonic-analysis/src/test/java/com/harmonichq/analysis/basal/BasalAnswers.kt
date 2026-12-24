package com.harmonichq.analysis.basal

import com.harmonichq.analysis.rows.History
import java.time.LocalDate

/** The same as `basal_answers.py`, from Kotlin. */
fun basalAnswers(history: History): Map<String, Any?> =
    listOf(14, 30, 90, 365).flatMap { days -> listOf(false, true).map { pool -> "$days ${if (pool) "True" else "False"}" to slots(basalAnalysis(history, days, pool)) } }.toMap()

private fun slots(rows: List<BasalHalfHour>) = rows.map {
    val moves = it.step.verdict.moves
    listOf(
        it.index, it.set, it.measured.value, it.measured.lo, it.measured.hi, it.measured.n, it.nights.size, it.step.rate, it.step.verdict.text, moves,
        if (moves) (if (it.step.rate!! > it.set!!) "raise" else "lower") else null,
        it.nights.map { night -> listOf("${LocalDate.ofEpochDay(night.day)}", night.rate, night.startGlucose, night.endGlucose) },
        if (moves) it.lows.map { low -> listOf("${low.t}", low.bg) } else emptyList(), it.lowsRecur,
    )
}
