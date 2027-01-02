package com.harmonichq.sync

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** What the phone and the server must agree on. A change to [TABLES], [FILES], the cut or the encoding is a new one, and the phone and the server are then updated together. */
const val FORMAT = 1

/** How records are cut into parts: a part is sent whole when anything in it changed. */
enum class Cut { HOUR, DAY, MONTH, WHOLE }

/**
 * A table of the history that is sent. [columns] are its columns with their types, and [key] those that tell its rows apart. [time] is the column
 * a row is cut by: a wall-clock time, or with [epoch] seconds since 1970.
 */
class Table(val name: String, val cut: Cut, val time: String?, val columns: Map<String, String>, val key: List<String>, val epoch: Boolean = false, val kept: Boolean = true) {
    /** The part that a row is in, by its [time]. */
    fun part(time: Any?): String = if (cut == Cut.WHOLE) name else "$name/" + cut.of(if (epoch) Instant.ofEpochSecond(time as Long).atOffset(ZoneOffset.UTC).toString() else time as String)

    /** The first [time] there can be on [day], as its column holds it. */
    fun from(day: LocalDate): Any = if (epoch) day.atStartOfDay().toEpochSecond(ZoneOffset.UTC) else "$day"

    /** The first day of [part], and the first after it. Null for a table that goes whole. It throws on what is no part. */
    fun days(part: String): Pair<LocalDate, LocalDate>? {
        val of = part.removePrefix("$name/")
        return when (cut) {
            Cut.WHOLE -> null
            Cut.MONTH -> YearMonth.parse(of).let { it.atDay(1) to it.plusMonths(1).atDay(1) }
            else -> LocalDate.parse(of).let { it to it.plusDays(1) }
        }
    }
}

/** A file of JSON lines that is sent, or with [folder] a folder with such a file for each day. */
class Lines(val name: String, val cut: Cut, val folder: Boolean = false) {
    fun part(at: Instant) = "$name/" + cut.of(at.atOffset(ZoneOffset.UTC).toString())
}

/** What an hour, a day or a month is called in a part's name: the start of an ISO time. */
private fun Cut.of(time: String) = when (this) {
    Cut.HOUR -> time.replace(' ', 'T').take(13)
    Cut.DAY -> time.take(10)
    Cut.MONTH -> time.take(7)
    Cut.WHOLE -> ""
}

/** Every name of this cut from [from] to [until]. */
internal fun Cut.names(from: LocalDateTime, until: LocalDateTime): Sequence<String> = when (this) {
    Cut.HOUR -> generateSequence(from.truncatedTo(ChronoUnit.HOURS)) { it.plusHours(1) }.takeWhile { it <= until }.map { "$it".take(13) }
    Cut.DAY -> generateSequence(from.toLocalDate()) { it.plusDays(1) }.takeWhile { it <= until.toLocalDate() }.map { "$it" }
    Cut.MONTH -> generateSequence(YearMonth.from(from)) { it.plusMonths(1) }.takeWhile { it <= YearMonth.from(until) }.map { "$it" }
    Cut.WHOLE -> sequenceOf("")
}

private fun columns(text: String) = text.split(", ").associate { it.substringBefore(' ') to it.substringAfter(' ') }

private fun whole(name: String, key: List<String>, columns: String, kept: Boolean = true) = Table(name, Cut.WHOLE, null, columns(columns), key, kept = kept)

/**
 * The tables that are sent, and no other is: his sign-ins are in the same file. Each is as `StoreFile` and the app's own tables beside it have it,
 * and a test holds them to it.
 */
val TABLES: List<Table> = listOf(
    Table("cgm_readings", Cut.DAY, "t", columns("t TEXT, bg REAL, type TEXT"), listOf("t")),
    Table(
        "bolus_events", Cut.DAY, "t",
        columns(
            "seq_num INTEGER, t TEXT, description TEXT, completion TEXT, insulin REAL, requested_insulin REAL, carbs REAL, bg REAL, user_override INTEGER, extended INTEGER, " +
                "completion_t TEXT, bolus_options INTEGER, correction_insulin REAL, food_insulin REAL, pump_iob REAL, selected_iob INTEGER, standard_percent INTEGER, " +
                "extended_duration INTEGER, declined_correction INTEGER, isf REAL, target_bg REAL, carb_ratio REAL"
        ),
        listOf("seq_num"),
    ),
    Table("basal_events", Cut.DAY, "t", columns("seq_num INTEGER, t TEXT, delivery_type TEXT, duration_mins REAL, basal_rate REAL, profile_basal_rate REAL"), listOf("seq_num")),
    Table("iob_events", Cut.DAY, "t", columns("seq_num INTEGER, t TEXT, iob REAL, event_id TEXT"), listOf("seq_num")),
    Table("pump_events", Cut.DAY, "t", columns("seq_num INTEGER, t TEXT, event_type TEXT, duration_mins REAL"), listOf("seq_num")),
    Table(
        "profile_settings", Cut.DAY, "captured_at",
        columns("captured_at TEXT, idp INTEGER, active_idp INTEGER, name TEXT, dia_min INTEGER, carb_entry INTEGER, max_bolus REAL, segments_json TEXT, control_iq_json TEXT"),
        listOf("captured_at", "idp"),
    ),
    Table("lived_readings", Cut.DAY, "moment", columns("moment INTEGER, bg REAL, seq_num INTEGER, pump_time INTEGER"), listOf("moment"), epoch = true),
    Table("lived_records", Cut.DAY, "moment", columns("kind TEXT, id INTEGER, moment INTEGER"), listOf("kind", "id"), epoch = true),
    Table("lived_times", Cut.DAY, "t", columns("t TEXT"), listOf("t")),
    Table("carb_entries", Cut.MONTH, "t", columns("id INTEGER, t TEXT, grams REAL, certainty TEXT, source TEXT, note TEXT, created_at TEXT"), listOf("id")),
    Table("prompt_responses", Cut.MONTH, "anchor_t", columns("id INTEGER, detector TEXT, anchor_t TEXT, answer TEXT, carb_entry_id INTEGER, answered_at TEXT"), listOf("id")),
    whole("lived_zones", listOf("since"), "since INTEGER, offset INTEGER, alone INTEGER"),
    whole("app_parts", listOf("seq_num"), "seq_num INTEGER, worked REAL, for_carbs REAL, taken REAL"),
    whole("filled_settings", listOf("seq_num"), "seq_num INTEGER, asked_t TEXT, seconds INTEGER, isf REAL, target_bg REAL, carb_ratio REAL"),
    whole("plan_history", listOf("applied_at"), "applied_at TEXT, items_json TEXT"),
    whole("focus", listOf("id"), "id INTEGER, lever TEXT, pinned_at TEXT, status TEXT"),
    whole("pattern_reviews", listOf("id"), "id INTEGER, cell_id TEXT, era_start TEXT, decision TEXT, decided_at TEXT"),
    whole("guidance_preferences", listOf("subject"), "subject TEXT, decided_at TEXT, reason TEXT, comparison_version TEXT, state_json TEXT"),
    whole("follow_up_records", listOf("kind", "id"), "kind TEXT, id TEXT, record_json TEXT"),
    // Counters that move with every write, so their old values are worth nothing.
    whole("follow_up_frontier", listOf("singleton"), "singleton INTEGER, trial_id TEXT, detected_at TEXT, reconciled_input_revision INTEGER", kept = false),
    whole("input_data_revision", listOf("id"), "id INTEGER, revision INTEGER", kept = false),
    whole("recorded_data_revision", listOf("id"), "id INTEGER, revision INTEGER", kept = false),
)

/** The folder of suggestion decisions (ADR 386). */
const val DECISIONS = "harmonic-decisions"

/** The app's files that are sent, and no other is. */
val FILES: List<Lines> = listOf(
    Lines("harmonic-suggestions/runs.jsonl", Cut.DAY),
    Lines("harmonic-prebolus/runs.jsonl", Cut.DAY),
    Lines("harmonic-control-iq/changes.jsonl", Cut.DAY),
    Lines("harmonic-meals/runs.jsonl", Cut.DAY),
    // A day of them is megabytes, so they are cut by the hour.
    Lines(DECISIONS, Cut.HOUR, folder = true),
)
