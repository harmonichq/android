package com.harmonichq.analysis.changes

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.WallTime

/*
 * The text that changes and suggestions are saved as, which [trials] and [doneSuggestions] read. The previous build of the app
 * must be able to read it too, and to go on from it. It refuses a record without some parts that nothing reads; those say "not_recorded".
 */

/** The text of a change that was just found, saved [at] this time by the history's write number [revision]. */
fun Trial.text(at: WallTime, revision: Long): String = JsonObject().apply {
    addProperty("kind", "trial")
    addProperty("id", id)
    addProperty("version", VERSION)
    addProperty("parameter", parameter?.key ?: WHOLE_PROFILE)
    addProperty("slot", slot?.let(::clock))
    add("block", block?.let { numbers(listOf(it.start, it.end)) } ?: JsonNull.INSTANCE)
    add("members", segments?.let(::numbers) ?: JsonNull.INSTANCE)
    addProperty("changed_at", "$changedAt")
    addProperty("before", before)
    addProperty("after", after)
    addProperty("first_observed_at", "$at")
    add("observed_context", without("not_recorded"))
    add("comparison_context", basis?.text(at, revision) ?: without("missing_programmed_isf"))
}.toString()

private fun Basis.text(at: WallTime, revision: Long) = available().apply {
    addProperty("policy", POLICY)
    addProperty("isf_source", "dose_stamped")
    add("source_snapshot", JsonObject().apply { addProperty("captured_at", "$settingsReadAt") })
    addProperty("captured_at", "$at")
    addProperty("input_revision", revision)
    addProperty("configuration", "not_recorded")
}

/** The [record] of a change with this end, which was worked out from the history before [until]. */
fun Ending.savedIn(record: String, at: WallTime, until: WallTime, revision: Long): String = with("ending", record) {
    addProperty("kind", how.key)
    addProperty("effective_at", "${this@savedIn.at}")
    addProperty("recorded_at", "$at")
    add("assessment", available().apply {
        add("outcomes", JsonArray().apply {
            for ((figure, verdict) in verdicts) add(JsonObject().apply {
                addProperty("key", figure.key)
                add("assessment", JsonObject().apply { addProperty("state", verdict.text) })
                add("availability", without("not_recorded"))
            })
        })
        add("periods", JsonObject().apply { for (side in listOf("before", "after")) add(side, without("not_recorded")) })
        add("comparison_context", without("not_recorded"))
        addProperty("assessment", "not_recorded")
        add("limitations", JsonArray())
        addProperty("data_cutoff", "$until")
        addProperty("input_revision", revision)
    })
}

/** The [record] of the suggestion, which has none until now if it was marked as done by this version of the app, with this as what became of it. */
fun Settled.savedIn(record: String?, at: WallTime): String = with("reconciliation", record ?: """{"kind": "plan", "id": "${suggestion.at}", "version": "$VERSION"}""") {
    addProperty("applied_at", "${suggestion.at}")
    addProperty("established_at", "$at")
    addProperty("on_pump", onPump)
    add("observed_snapshot", JsonObject().apply { addProperty("captured_at", "$readAt") })
}

private fun with(field: String, record: String, fill: JsonObject.() -> Unit): String = JsonParser.parseString(record).asJsonObject.apply { add(field, available().apply(fill)) }.toString()

private fun available() = JsonObject().apply {
    addProperty("version", VERSION)
    addProperty("state", "available")
}

private fun without(reason: String) = JsonObject().apply {
    addProperty("version", VERSION)
    addProperty("state", "unavailable")
    addProperty("reason", reason)
}

private fun numbers(all: List<Int>) = JsonArray().apply { all.forEach(::add) }
