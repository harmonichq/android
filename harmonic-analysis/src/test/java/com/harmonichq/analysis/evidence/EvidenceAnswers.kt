package com.harmonichq.analysis.evidence

import com.harmonichq.analysis.basal.basalAnalysis
import com.harmonichq.analysis.carbratio.carbRatioAnalysis
import com.harmonichq.analysis.insights.INSIGHTS_DAYS
import com.harmonichq.analysis.insights.changedWays
import com.harmonichq.analysis.insights.insights
import com.harmonichq.analysis.rows.Rows

/** The same as `evidence_answers.py`, from Kotlin. */
fun evidenceAnswers(store: Rows): Map<String, Any?> = changedWays(store).mapValues { (_, history) ->
    evidence(history, insights(history, basalAnalysis(history, INSIGHTS_DAYS, joinAgreeing = true), carbRatioAnalysis(history), waiting = emptySet())).mapValues { (_, one) ->
        mapOf("traces" to mapOf("anchor" to one.start.key, "window_min" to listOf(one.minutes.first, one.minutes.last), "pattern" to one.own.map(::told), "typical" to one.usual.map(::told))) +
            one.tally.let { if (it == null) emptyMap() else mapOf("summary" to mapOf("claimed" to it.seen.times, "denominator" to it.seen.of, "noun" to it.of.noun)) }
    }
}

private fun told(band: Band) = mapOf("minute" to band.minute, "median" to band.median, "p25" to band.quarter, "p75" to band.threeQuarters)
