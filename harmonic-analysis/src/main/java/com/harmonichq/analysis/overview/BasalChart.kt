package com.harmonichq.analysis.overview

import com.harmonichq.analysis.basal.basalAnalysis
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rules.Windows

/**
 * Basal, by the days of each window: the rate set in each half hour of the day, what the nights say of it, and which
 * way it should move, if at all. A window ends with the last reading or basal record, not at midnight as the other cards' do.
 */
internal fun basalChart(history: History): Map<Int, List<Map<String, Any?>>> = Windows.DAYS.associateWith { days ->
    basalAnalysis(history, days, joinAgreeing = false).map {
        mapOf(
            "slot" to it.index,
            "current" to it.set,
            "estimate" to mapOf("value" to it.measured.value, "lo" to it.measured.lo, "hi" to it.measured.hi),
            "asserts_move" to it.step.verdict.moves,
            "direction" to it.direction,
        )
    }
}
