package com.harmonichq.analysis.changes

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.harmonichq.analysis.rows.DayPart
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.WallTime

/** A change to the pump's settings that the app watches, as it is saved. */
data class Trial(
    val id: String,
    /** What was changed. Null for a whole profile, or several settings at once. */
    val parameter: Parameter?,
    /** The half hour that the change starts in, in minutes since midnight. Null where it is of the whole day. */
    val slot: Int?,
    /** The part of the day that it is of. Null for the whole day, and in one that an older version of the app saved. */
    val block: DayPart?,
    /** Where each of the profile's segments in [block] starts, for a carb ratio. */
    val segments: List<Int>?,
    val changedAt: WallTime,
    val before: Double?,
    val after: Double?,
    /** Null where it was saved without the settings that a comparison needs. */
    val basis: Basis?,
    /** When it was over. Null while it goes on. */
    val endedAt: WallTime?,
) {
    /** The part of the day whose setting was changed. */
    val part: DayPart get() = block ?: slot?.let { DayPart(it, it + 30) } ?: DayPart(0, 1440)
}

/** What the figures of a [Trial] are worked out by, kept so that they stay the same. */
data class Basis(
    /** When the pump's settings in force were read. */
    val settingsReadAt: WallTime,
    /** The correction factor for every meal, as older versions of the app did it. Null where each meal has its own. */
    val correctionFactor: Double?,
)

/** Every change saved, the last first, and those of one moment by their name. */
fun trials(store: Rows): List<Trial> = store.rows("SELECT record_json FROM follow_up_records WHERE kind = 'trial' ORDER BY id", emptyList())
    .map { trial(JsonParser.parseString(it[0] as String).asJsonObject) }.sortedByDescending { it.changedAt }

private fun trial(saved: JsonObject): Trial {
    val parameter = saved["parameter"].asString
    val ending = saved.one("ending")
    return Trial(
        saved["id"].asString,
        if (parameter == WHOLE_PROFILE) null else Parameter.entries.first { it.key == parameter },
        saved.text("slot")?.let { it.substring(0, 2).toInt() * 60 + it.substring(3, 5).toInt() },
        saved.held("block")?.asJsonArray?.let { DayPart(it[0].asInt, it[1].asInt) },
        (saved.held("members") as JsonArray?)?.map { it.asInt },
        saved.time("changed_at")!!,
        saved.held("before")?.asDouble,
        saved.held("after")?.asDouble,
        saved.one("comparison_context")?.let(::basis),
        ending?.takeIf { it.has("kind") }?.time("effective_at"),
    )
}

/** Null for one that says it has none, and for one of a version that this app does not know. */
private fun basis(saved: JsonObject): Basis? {
    if (saved.text("state") != "available" || saved.text("version") != "386:1" || saved.text("policy") != "340:1/386:1/387:1") return null
    val factor = saved.one("programmed_isf")?.takeIf { it.text("unit") == "mg/dL/U" }?.held("value")?.asDouble
    if (saved.text("isf_source") != "dose_stamped" && factor == null) return null
    return Basis(saved.one("source_snapshot")?.time("captured_at") ?: return null, factor.takeIf { saved.text("isf_source") != "dose_stamped" })
}

private const val WHOLE_PROFILE = "profile"

private fun JsonObject.held(key: String): JsonElement? = this[key]?.takeUnless { it.isJsonNull }
private fun JsonObject.one(key: String): JsonObject? = held(key)?.asJsonObject
private fun JsonObject.text(key: String): String? = held(key)?.asString
private fun JsonObject.time(key: String): WallTime? = text(key)?.let(WallTime::parse)
