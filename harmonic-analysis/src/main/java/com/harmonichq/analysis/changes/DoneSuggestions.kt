package com.harmonichq.analysis.changes

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.Snapshot
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rows.inForce
import kotlin.math.floor

/** A suggested change of [parameter] that was marked as done, [at] this time. It waits for the pump's settings to show whether it was. */
data class DoneSuggestion(
    val at: WallTime,
    /** Null in one from an older version of the app that was of several settings. */
    val parameter: Parameter?,
    /** Each setting that it changes, and from which minute of the day. */
    val changes: List<Pair<Parameter, Int>>,
    val state: DoneState,
)

enum class DoneState { WAITING, SETTLED, WITHDRAWN }

/** Whether a [suggestion] was put in the pump, as its settings read at [readAt] show. */
data class Settled(val suggestion: DoneSuggestion, val onPump: Boolean, val readAt: WallTime)

/** Every suggestion marked as done, the last first. */
fun doneSuggestions(store: Rows): List<DoneSuggestion> = store.rows(
    "SELECT applied_at, items_json, record_json FROM plan_history LEFT JOIN follow_up_records ON kind = 'plan' AND id = applied_at ORDER BY applied_at DESC", emptyList(),
).map { (at, items, record) ->
    val saved = (record as String?)?.let { JsonParser.parseString(it).asJsonObject } ?: JsonObject()
    fun has(field: String) = saved.one(field)?.text("state") == "available"
    val changes = JsonParser.parseString(items as String).asJsonArray.map { it.asJsonObject }.map { ITEMS.getValue(it.text("type")!!) to it["start_min"].asInt }
    val subject = saved.one("decision_context")?.takeIf { has("decision_context") }?.held("subjects")?.asJsonArray?.firstOrNull()?.asString
    DoneSuggestion(
        WallTime.parse(at as String),
        if (subject != null) Parameter.entries.first { "setting:${it.key}" == subject } else changes.map { it.first }.distinct().singleOrNull(),
        changes,
        if (has("withdrawal")) DoneState.WITHDRAWN else if (has("reconciliation")) DoneState.SETTLED else DoneState.WAITING,
    )
}

/** The settings whose last suggestion marked as done still waits for the pump. */
fun List<DoneSuggestion>.waiting(): Set<Parameter> =
    filter { it.parameter != null && it.state != DoneState.WITHDRAWN }.distinctBy { it.parameter }.filter { it.state == DoneState.WAITING }.map { it.parameter!! }.toSet()

/**
 * Those that wait no longer. A setting that moved since, to any value, settles its suggestion at once. One that did not move
 * settles it only once there are readings or basal from after it was marked: the pump may not have been read since.
 */
internal fun settled(done: List<DoneSuggestion>, history: History): List<Settled> {
    val last = history.snapshots.maxByOrNull { it.capturedAt } ?: return emptyList()
    val latest = history.latestReadingOrBasal()
    return done.filter { it.state == DoneState.WAITING && last.capturedAt > it.at }.mapNotNull { one ->
        val before = history.snapshots.filter { it.capturedAt <= one.at }.maxByOrNull { it.capturedAt } ?: return@mapNotNull null
        val moved = moved(one, before, last) ?: return@mapNotNull null
        if (moved || latest != null && latest > one.at) Settled(one, moved, last.capturedAt) else null
    }
}

/** Null where either reading has no active profile. */
private fun moved(done: DoneSuggestion, before: Snapshot, after: Snapshot): Boolean? = done.changes.map { (parameter, minute) ->
    val (then, now) = listOf(before, after).map { snapshot -> inForce(snapshot.schedule(parameter), listOf(minute)).single()?.let { asSuggested(it, parameter) } ?: return null }
    then != now
}.any { it }

/** To the digits that a suggestion has. */
private fun asSuggested(value: Double, parameter: Parameter): Double = when (parameter) {
    Parameter.BASAL_RATE -> 1000.0
    Parameter.CARB_RATIO -> 10.0
    Parameter.CORRECTION_FACTOR, Parameter.TARGET -> 1.0
}.let { floor(value * it + 0.5) / it }

/** What a suggested change of a setting is called where it is saved. */
private val ITEMS = mapOf("basal" to Parameter.BASAL_RATE, "isf" to Parameter.CORRECTION_FACTOR, "ic" to Parameter.CARB_RATIO, "target" to Parameter.TARGET)
