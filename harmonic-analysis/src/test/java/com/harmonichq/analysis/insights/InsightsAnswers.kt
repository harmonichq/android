package com.harmonichq.analysis.insights

import com.google.gson.JsonParser
import com.harmonichq.analysis.basal.basalAnalysis
import com.harmonichq.analysis.carbratio.carbRatioAnalysis
import com.harmonichq.analysis.changes.doneSuggestions
import com.harmonichq.analysis.changes.waiting
import com.harmonichq.analysis.python.json
import com.harmonichq.analysis.python.repr
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Rows

private val WAYS = listOf(Triple(0, 1.0, 1.0), Triple(-45, 0.75, 1.5), Triple(60, 1.5, 0.75), Triple(-20, 1.5, 1.0))

/** The same as `insights_answers.py`, from Kotlin. */
fun insightsAnswers(store: Rows): Map<String, Any?> {
    var before = emptyList<List<Any?>>()
    val waiting = doneSuggestions(store).waiting()
    return WAYS.associate { (glucose, ratio, basal) ->
        val history = History(store.changed(glucose, ratio, basal, null))
        val day = basalAnalysis(history, INSIGHTS_DAYS, joinAgreeing = true)
        val blocks = carbRatioAnalysis(history)
        val found = insights(history, day, blocks, waiting)
        fun snoozed(saved: List<List<Any?>>?) =
            insights(if (saved == null) history else History(store.changed(glucose, ratio, basal, saved)), day, blocks, waiting).suggestions.map { listOf(it.subject, it.queued, it.snoozed, it.snoozedAt, it.waiting) }

        val states = found.suggestions.map { listOf(it.subject, "2026-01-01 00:00:00", "383:1", json(it.state, compact = false)) }
        val snoozed = listOf(snoozed(null), snoozed(states), snoozed(before), snoozed(before.map { it.take(2) + "1" + it[3] }))
        before = states
        named(glucose, ratio, basal) to mapOf(
            "suggestions" to found.suggestions.map { listOf(it.subject, it.kind, it.title, it.units, it.priority, it.asks, it.token, it.state) },
            "snoozed" to snoozed,
            "patterns" to found.patterns.map {
                listOf(it.kind.key, it.kind.title, if (it.isOneHabit) "collapse_to_member" else "remain_pattern", it.action, it.wide, it.seen.times, it.seen.of)
            },
            "findings" to found.findings.map(::told),
        )
    }
}

private fun told(one: Finding) = mapOf(
    "id" to one.id, "kind" to one.kind, "title" to one.title, "chips" to one.chips, "count_sentences" to told(one.tally), "parameter" to one.parameter?.key,
    "span" to one.start?.let { mapOf("start_min" to it, "end_min" to one.end) }, "members" to one.starts.map { mapOf("start_min" to it) }.ifEmpty { null },
    "served_as" to one.patternTally?.let { mapOf("count_sentences" to told(it)) },
)

private fun told(tally: Tally?) = tally?.let { listOf(mapOf("count" to it.seen.times, "denominator" to it.seen.of, "noun" to it.of.noun)) }

/** The histories that `insights_answers.py` reads, each by its name there. */
fun changedWays(store: Rows): Map<String, History> = WAYS.associate { (glucose, ratio, basal) -> named(glucose, ratio, basal) to History(store.changed(glucose, ratio, basal, null)) }

private fun named(glucose: Int, ratio: Double, basal: Double) = "$glucose ${repr(ratio)} ${repr(basal)}"

/** The store as `insights_answers.py` changes it, and with [snoozes] in place of its own. */
private fun Rows.changed(glucose: Int, ratio: Double, basal: Double, snoozes: List<List<Any?>>?) = Rows { sql, args ->
    fun scaled(column: Int, by: Double) = rows(sql, args).map { row -> row.toMutableList().also { it[column] = (it[column] as Number?)?.toDouble()?.times(by) } }
    when {
        sql.startsWith("SELECT t, bg FROM cgm_readings") -> rows(sql, args).map { (t, bg) -> listOf(t, (bg as Number?)?.toDouble()?.plus(glucose)) }
        sql.startsWith("SELECT t, delivery_type") -> scaled(4, basal)
        sql.startsWith("SELECT t, completion") -> scaled(15, ratio)
        sql.startsWith("SELECT captured_at") -> rows(sql, args).map { row -> row.toMutableList().also { it[4] = scaled(it[4] as String, ratio, basal) } }
        "FROM guidance_preferences" in sql && snoozes != null -> snoozes
        else -> rows(sql, args)
    }
}

private fun scaled(segments: String, ratio: Double, basal: Double): String = json(
    JsonParser.parseString(segments).asJsonArray.map { segment -> segment.asJsonArray.mapIndexed { i, one -> one.asDouble * if (i == 1) basal else if (i == 3) ratio else 1.0 } }, compact = false,
)
