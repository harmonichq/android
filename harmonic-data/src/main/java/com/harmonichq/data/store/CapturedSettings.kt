package com.harmonichq.data.store

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.harmonichq.analysis.python.json
import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Programmed
import com.harmonichq.analysis.rows.Snapshot
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** The pump's settings as rows, one for each profile each time they are read from it (`feed.record_settings`, `harmonic_data/captures.py`). */
internal class CapturedSettings(private val store: StoreFile) {
    /** Stores the settings in [details], the shape `PumpSettingsDetails` gives, at [now] or just after the last ones; returns how many rows. */
    fun write(details: String, now: LocalDateTime): Int {
        val settings = JSONObject(details)
        val at = stamp(now)
        val profiles = settings.getJSONObject("profiles")
        val sleep = json(sleep(settings.getJSONObject("controlIqSettings")), compact = false)
        val all = profiles.getJSONArray("profile")
        for (i in 0 until all.length()) {
            val profile = all.getJSONObject(i)
            store.put("profile_settings", listOf("captured_at", "idp"), mapOf(
                "captured_at" to at,
                "idp" to profile.getLong("idp"),
                "active_idp" to profiles.getLong("activeIdp"),
                "name" to profile.getString("name"),
                "dia_min" to profile.getLong("insulinDuration"),
                "carb_entry" to if (profile.getInt("carbEntry") != 0) 1L else 0L,
                "max_bolus" to round(profile.getInt("maxBolus") / 1000.0, 4),
                "segments_json" to json(segments(profile), compact = false),
                "control_iq_json" to sleep,
            ))
        }
        if (all.length() > 0) store.advanceRevision()
        return all.length()
    }

    /** [now], or a second after the last capture, plan or Focus where that is not earlier: the engine reads the settings' history in the order of these times. */
    private fun stamp(now: LocalDateTime): String {
        val last = store.rows("SELECT max(t) FROM (SELECT max(captured_at) AS t FROM profile_settings UNION ALL SELECT max(applied_at) FROM plan_history " +
            "UNION ALL SELECT max(pinned_at) FROM focus)").single()[0] as String?
        val floor = last?.let { LocalDateTime.parse(it.replace(' ', 'T')) }
        return (if (floor != null && now.withNano(0) <= floor) floor.plusSeconds(1) else now).format(TIME)
    }

    private fun segments(profile: JSONObject): List<List<Any>> = profile.getJSONArray("timeDependentSegments").let { all -> List(all.length(), all::getJSONObject) }
        // The pump fills up a profile with empty ones.
        .filterNot { s -> SEGMENT.all { s.getInt(it) == 0 } }
        .sortedBy { it.getInt("startTime") }
        .map { listOf(it.getInt("startTime"), round(it.getInt("basalRate") / 1000.0, 4), it.getInt("isf"), round(it.getInt("carbRatio") / 1000.0, 4), it.getInt("targetBg")) }

    /** Control-IQ's sleep schedules that are on: start and end in minutes since midnight, and the days they start on, 0 for Monday. */
    private fun sleep(controlIq: JSONObject): List<List<Any>> = controlIq.keys().asSequence().sorted().map(controlIq::getJSONObject).filter { it.getBoolean("enabled") }
        .mapNotNull { s ->
            val days = s.getJSONArray("activeDays").let { all -> List(all.length()) { DAYS.indexOf(all.getString(it)) } }
            if (days.isEmpty()) null else listOf(s.getInt("startTime"), s.getInt("endTime"), days)
        }.toList()

    /**
     * Gives captures that name the wrong active profile the right one, and takes out of the watched changes what only the wrong ones said (#329,
     * docs/adr/adr-329-wrong-profile-numbers.md). Those of the app's first day have the active segment's index in the number's high byte (#65), so 2562 is profile 2. The next look at the
     * changes records what the captures say now. Returns how many rows it changed, none without such a capture.
     */
    fun putRight(): Int {
        if (store.rows("SELECT 1 FROM profile_settings WHERE $WRONG LIMIT 1").isEmpty()) return 0
        val before = changes()
        val changed = store.change("UPDATE profile_settings SET active_idp = active_idp & 255 WHERE $WRONG")
        val after = changes()
        forget(before.keys.filterTo(HashSet()) { before[it] != after[it] })
        store.advanceRevision()
        return changed
    }

    /** What changed in the profile the pump ran, by the capture that first shows it: for each setting, each minute of the day it moved at, and from and to what. */
    private fun changes(): Map<String, Map<Parameter, List<Triple<Int, Double?, Double?>>>> = History(store.rows).snapshots.zipWithNext { before, now ->
        val switched = before.activeProfile != now.activeProfile
        // For a switch, the old profile as it is now: the two are compared, not an edit made with it.
        val was = (if (switched) now else before).profile(before.activeProfile)
        val moved = if (was == null) emptyMap() else Parameter.entries.associateWith { moved(was.schedule(it), now, it) }.filterValues { it.isNotEmpty() }
        if (switched || moved.isNotEmpty()) "${now.capturedAt}" to moved else null
    }.filterNotNull().toMap()

    private fun moved(old: List<Programmed>, now: Snapshot, parameter: Parameter): List<Triple<Int, Double?, Double?>> {
        if (now.profile(now.activeProfile) == null) return emptyList()
        val new = now.schedule(parameter)
        if (old == new) return emptyList()
        fun List<Programmed>.at(minute: Int) = sortedWith(compareBy(Programmed::start, Programmed::value)).let { s -> (s.lastOrNull { it.start <= minute } ?: s.lastOrNull())?.value }
        return (0 until 24 * 60).map { Triple(it, old.at(it), new.at(it)) }.filter { it.second != it.third }
    }

    /** Removes the watched changes dated at one of the [untrue] times, and opens again those that ended for one. The newest change is then for the engine to find again. */
    private fun forget(untrue: Set<String>) {
        for ((id, text) in store.rows("SELECT id, record_json FROM follow_up_records WHERE kind = 'trial'")) {
            // Gson keeps every number as it is written.
            val record = JsonParser.parseString(text as String).asJsonObject
            val ending = record["ending"] as? JsonObject
            if (record["changed_at"].asString in untrue) {
                store.change("DELETE FROM follow_up_records WHERE kind = 'trial' AND id = ?", id)
                store.change("UPDATE follow_up_frontier SET trial_id = NULL, detected_at = NULL WHERE trial_id = ?", id)
            } else if (ending?.text("kind") in ENDED_FOR_ANOTHER && ending?.text("effective_at") in untrue) {
                // As the engine reads a record: with a note for each part it has none of.
                for (part in PARTS) if (!record.has(part)) record.add(part, notRecorded())
                record.add("ending", notRecorded())
                store.change("UPDATE follow_up_records SET record_json = ? WHERE kind = 'trial' AND id = ?", "$record", id)
            }
        }
    }

    private fun JsonObject.text(field: String): String? = get(field)?.takeUnless { it.isJsonNull }?.asString

    private fun notRecorded() = JsonObject().apply {
        addProperty("version", "386:1")
        addProperty("state", "unavailable")
        addProperty("reason", "not_recorded")
    }

    private companion object {
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        val SEGMENT = listOf("startTime", "basalRate", "isf", "carbRatio", "targetBg")
        val DAYS = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        val ENDED_FOR_ANOTHER = setOf("superseded", "reverted")

        /** The parts of a watched change's record that the engine expects. */
        val PARTS = listOf("observed_context", "comparison_context", "reconciliation", "late_conclusion")

        const val WRONG = "active_idp > 255 AND EXISTS (SELECT 1 FROM profile_settings named WHERE named.captured_at = profile_settings.captured_at " +
            "AND named.idp = profile_settings.active_idp & 255) AND NOT EXISTS (SELECT 1 FROM profile_settings named " +
            "WHERE named.captured_at = profile_settings.captured_at AND named.idp = profile_settings.active_idp)"
    }
}
