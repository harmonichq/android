package com.harmonichq.analysis.insights

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.harmonichq.analysis.basal.BasalHalfHour
import com.harmonichq.analysis.carbratio.BlockRatio
import com.harmonichq.analysis.estimates.Verdict
import com.harmonichq.analysis.python.json
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Snooze
import kotlin.math.floor

/** Something for Insights to suggest, or only to tell of. */
class Suggestion internal constructor(
    /** Its name, such as `pattern:highs_after_meals`, `habit:late_bolus` or `setting:basal_rate`. */
    val subject: String,
    val title: String,
    /** Those of the setting that it is about, and else null. */
    val units: String?,
    val priority: Int,
    /** What it stands for, which it is snoozed as: see [Snooze.state]. */
    val state: Map<String, Any?>,
    action: Any?,
    /** What Done plans: each new value, and the minute of the day it holds from. */
    val items: List<Map<String, Any?>>,
    /** Null where it was never snoozed, or not since that was undone. */
    snooze: Snooze?,
    /** Whether it was marked as done, and the pump's settings were not read since. */
    val waiting: Boolean = false,
) {
    val kind: String get() = state.getValue("kind") as String

    /** Whether there is something to do about it, and not only to know. */
    val asks: Boolean = action != null

    /** When it was snoozed, as it was written. It can have come [back][snoozed] since. */
    val snoozedAt: String? = snooze?.decidedAt

    /** Whether it still is: until it asks for something else, or is more serious. */
    val snoozed: Boolean = snooze != null && holds(snooze, state)

    /** Whether it is up for an answer now. */
    val queued: Boolean get() = asks && !snoozed && !waiting

    /** Changes with anything that it says. A Snooze or Done of it is refused when it is no longer the one that was drawn. The engine's own sum. */
    val token: String = sha256(json(mapOf("baseline" to mapOf("comparison_version" to SNOOZE_VERSION, "state" to state), "action" to action, "items" to items), compact = true))
}

/** The rules a snooze is held to. A snooze by any others stays, whatever changes. */
const val SNOOZE_VERSION = "383:1"

/** One part of the day whose [parameter] is to change, to [value]. [starts] are the times it is set at now, for a carb ratio. */
private class Change(val parameter: Parameter, val start: Int, val end: Int, val starts: List<Int>?, val raise: Boolean, val value: Double) {
    val units get() = if (parameter == Parameter.BASAL_RATE) "U/h" else "g/U"

    val told: Map<String, Any?> get() = action(end) + mapOf("kind" to "setting_instruction") + if (starts == null) emptyMap() else mapOf("member_start_mins" to starts)

    fun action(end: Int): Map<String, Any?> = mapOf(
        "parameter" to parameter.key, "start_min" to start, "end_min" to end, "direction" to if (raise) "raise" else "lower", "units" to units, "recommended" to value,
    )

    /** What Done plans. */
    val items: List<Map<String, Any?>>
        get() = if (starts == null) listOf(mapOf("type" to "basal", "start_min" to start, "value" to value)) else starts.map {
            mapOf(
                "type" to "ic", "start_min" to it, "value" to value,
                "ic_block_provenance" to mapOf("block_start_min" to start, "block_end_min" to end, "block_member_start_mins" to starts),
            )
        }
}

/** [value] as it is set on the pump. */
private fun planned(value: Double, times: Double) = floor(value * times + 0.5) / times

private fun basalChanges(day: List<BasalHalfHour>): List<Change> = day.filter { it.step.verdict.moves }
    .map { Change(Parameter.BASAL_RATE, it.index * 30, it.index * 30 + 30, null, it.step.rate!! > it.set!!, planned(it.step.rate, 1000.0)) }

private fun ratioChanges(blocks: List<BlockRatio>): List<Change> = blocks.filter { it.moves }
    .map { Change(Parameter.CARB_RATIO, it.block.start, it.block.end, it.block.segments, it.raises, planned(it.suggested!!, 10.0)) }
    .sortedBy { it.start }

/** All there is to suggest or tell of: the settings, then the habits that are in none of [patterns], then those. */
internal fun suggestions(
    day: List<BasalHalfHour>, basalPriority: Int, blocks: List<BlockRatio>, ratioPriority: Int, habits: List<Habit>, patterns: List<Pattern>, snoozes: List<Snooze>, waiting: Set<Parameter>,
): List<Suggestion> {
    val snoozed = snoozes.associateBy { it.subject }
    val ratios = ratioChanges(blocks)

    fun setting(parameter: Parameter, title: String, units: String, priority: Int, changes: List<Change>, lows: List<Pair<Int, Int>>): Suggestion {
        val state = mapOf("kind" to "setting", "action" to joined(changes), "seriousness" to lows.map { (start, end) -> mapOf("start_min" to start, "end_min" to end, "seriousness" to RECURRING_LOW) })
        val subject = setting(parameter)
        return Suggestion(subject, title, units, priority, state, changes.map { it.told }.ifEmpty { null }, changes.flatMap { it.items }, snoozed[subject], parameter in waiting)
    }

    return buildList {
        day.filter { it.concerns }.let { of ->
            if (of.isNotEmpty()) add(setting(Parameter.BASAL_RATE, "Basal", "U/h", basalPriority, basalChanges(day), of.filter { it.lowsRecur }.map { it.index * 30 to it.index * 30 + 30 }))
        }
        blocks.filter { it.concerns }.let { of ->
            if (of.isNotEmpty()) add(setting(Parameter.CARB_RATIO, "Carb ratio", "g/U", ratioPriority, ratios, of.filter { it.lowsRecur }.map { it.block.start to it.block.end }))
        }
        val told = patterns.flatMap { it.habits }.toSet()
        for (habit in habits - told) {
            val action = if (habit.footing != Footing.UNSURE && habit.priority >= FEWEST_TO_ASK) mapOf("action_id" to habit.cause.habit) else null
            add(Suggestion(habit.cause.habit, habit.cause.title, null, habit.priority, mapOf("kind" to "habit", "action" to action, "seriousness" to habit.seriousness.key), action, emptyList(), snoozed[habit.cause.habit]))
        }
        for (pattern in patterns) {
            val action = if (pattern.byRatio) ratios.filter { pattern.kind.answeredBy(it.raise) }.map { it.told }
            else pattern.habit?.let { mapOf("action_id" to it.cause.habit, "title" to it.cause.title) }
            val state = mapOf("kind" to "pattern", "action" to pattern.action, "seriousness" to pattern.seriousness, "member_set_fingerprint" to pattern.fingerprint)
            add(Suggestion(pattern.kind.subject, pattern.kind.title, null, pattern.priority ?: 0, state, action, emptyList(), snoozed[pattern.kind.subject]))
        }
    }
}

/** A habit that is in no pattern asks for nothing under this priority. */
private const val FEWEST_TO_ASK = 30

/** Whether there is something to say of it: a change, or why there is none though its nights show something. */
private val BasalHalfHour.concerns: Boolean get() = step.verdict.moves || (nights.isNotEmpty() && step.verdict != Verdict.NO_DATA && step.verdict != Verdict.NO_CHANGE)

private val BlockRatio.concerns: Boolean get() = moves || (carbs > 0 && (!enough || disagrees))

/** Those next to each other that are the same change, as one. */
private fun joined(changes: List<Change>): List<Map<String, Any?>> {
    val joined = ArrayList<Pair<Change, Int>>()
    for (change in changes) {
        val last = joined.lastOrNull()
        if (last != null && last.second == change.start && last.first.raise == change.raise && last.first.value == change.value) joined[joined.lastIndex] = last.first to change.end
        else joined += change to change.end
    }
    return joined.map { (change, end) -> change.action(end) }
}

/** Whether [snooze] still stands for what is suggested [now]. */
private fun holds(snooze: Snooze, now: Map<String, Any?>): Boolean {
    if (snooze.version != SNOOZE_VERSION) return true
    val saved = JsonParser.parseString(snooze.state).asJsonObject
    val current = JsonParser.parseString(json(now, compact = true)).asJsonObject
    if (now["kind"] == "setting") return sameChanges(saved.list("action"), current.list("action")) && noNewLows(saved.list("seriousness"), current.list("seriousness"))
    val (before, action) = listOf(saved, current).map { of -> of["action"]?.takeIf { !it.isJsonNull } }
    if (action != null && action != before) return false
    val (was, serious) = listOf(saved, current).map { of -> of["seriousness"]?.takeIf { it.isJsonPrimitive }?.let { serious(it.asString) } }
    if (was != null && serious != null && serious > was) return false
    return now["kind"] != "pattern" || saved["member_set_fingerprint"] == current["member_set_fingerprint"]
}

/** Lows that recur are no more serious than any other. */
private fun serious(key: String) = Seriousness.entries.indexOfFirst { it.key == key }

private fun JsonObject.list(name: String): List<JsonObject> = (this[name]?.takeIf { it.isJsonArray } ?: JsonArray()).asJsonArray.map(JsonElement::getAsJsonObject)

private val JsonObject.from get() = this["start_min"].asInt
private val JsonObject.to get() = this["end_min"].asInt

/** Never so for a carb ratio of a block that runs past midnight, whose end comes before its start: the engine has it so. */
private fun JsonObject.overlaps(other: JsonObject) = maxOf(from, other.from) < minOf(to, other.to)

/** Whether every one of [now] was in [before], over all of its time. */
private fun sameChanges(before: List<JsonObject>, now: List<JsonObject>): Boolean = now.all { change ->
    val then = before.filter { it["parameter"] == change["parameter"] && it.overlaps(change) }
    then.isNotEmpty() && then.all { old -> listOf("direction", "units").all { old[it] == change[it] } && old["recommended"].asDouble == change["recommended"].asDouble } && then.cover(change)
}

private fun noNewLows(before: List<JsonObject>, now: List<JsonObject>): Boolean =
    now.all { lows -> before.filter { it["seriousness"] == lows["seriousness"] && it.overlaps(lows) }.cover(lows) }

private fun List<JsonObject>.cover(whole: JsonObject): Boolean {
    var to = whole.from
    for (part in sortedBy { it.from }) {
        if (part.from > to) return false
        to = maxOf(to, part.to)
    }
    return to >= whole.to
}
