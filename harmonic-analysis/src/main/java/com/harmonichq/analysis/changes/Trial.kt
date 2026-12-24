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
    /** The part of the day that it is of, for a basal rate or a carb ratio. Null for the whole day, for another setting, and in one that an older version of the app saved. */
    val block: DayPart?,
    /** Where each of the profile's segments in [block] starts, for a carb ratio. */
    val segments: List<Int>?,
    val changedAt: WallTime,
    val before: Double?,
    val after: Double?,
    /** Null where it was saved without the settings that a comparison needs. */
    val basis: Basis?,
    /** Null while it goes on. */
    val ending: Ending?,
) {
    /** The part of the day that it is compared by: for a change that has only a [slot], that half hour. */
    val part: DayPart get() = block ?: slot?.let { DayPart(it, it + 30) } ?: DayPart(0, 1440)
}

/** When a change was no longer watched, and what its figures had become by then. [verdicts] is empty where they could not be compared. */
data class Ending(val how: HowEnded, val at: WallTime, val verdicts: Map<Figure, Verdict>)

/** [key] is its name in the history. */
enum class HowEnded(val key: String) {
    BY_HAND("user_finished"),

    /** The setting was put back. */
    REVERTED("reverted"),

    /** Another change came. */
    SUPERSEDED("superseded"),

    /** Nobody ended it. */
    RAN_OUT("expired_unreviewed")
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
        saved.one("ending")?.takeIf { it.has("kind") }?.let(::ending),
    )
}

private fun ending(saved: JsonObject) = Ending(
    HowEnded.entries.first { it.key == saved.text("kind") },
    saved.time("effective_at")!!,
    saved.one("assessment")?.held("outcomes")?.asJsonArray?.map { it.asJsonObject }?.associate { outcome ->
        Figure.entries.first { it.key == outcome.text("key") } to Verdict.entries.first { it.text == outcome.one("assessment")?.text("state") }
    }.orEmpty(),
)

/** Null for one that says it has none, and for one of a version that this app does not know. */
private fun basis(saved: JsonObject): Basis? {
    if (saved.text("state") != "available" || saved.text("version") != VERSION || saved.text("policy") != POLICY) return null
    val factor = saved.one("programmed_isf")?.takeIf { it.text("unit") == "mg/dL/U" }?.held("value")?.asDouble
    if (saved.text("isf_source") != "dose_stamped" && factor == null) return null
    return Basis(saved.one("source_snapshot")?.time("captured_at") ?: return null, factor.takeIf { saved.text("isf_source") != "dose_stamped" })
}

internal const val WHOLE_PROFILE = "profile"

/** The version of a saved record, and that of the rules a comparison goes by. */
internal const val VERSION = "386:1"
internal const val POLICY = "340:1/386:1/387:1"

internal fun JsonObject.held(key: String): JsonElement? = this[key]?.takeUnless { it.isJsonNull }
internal fun JsonObject.one(key: String): JsonObject? = held(key)?.asJsonObject
internal fun JsonObject.text(key: String): String? = held(key)?.asString
internal fun JsonObject.time(key: String): WallTime? = text(key)?.let(WallTime::parse)
