package com.harmonichq.server

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.harmonichq.analysis.day.dayShown
import com.harmonichq.analysis.insights.insightsShown
import com.harmonichq.analysis.overview.overviewCards
import com.harmonichq.analysis.python.json
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.suggestions.CarbsAnswer
import com.harmonichq.suggestions.DecisionRecord
import com.harmonichq.suggestions.ForecastAnswer
import com.harmonichq.suggestions.Standing
import com.harmonichq.sync.DECISIONS
import java.sql.SQLException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/** What Claude asked cannot be answered, in words that tell it why. */
class CannotAnswer(message: String) : Exception(message)

/** A question Claude can ask of his records. [arguments] are its arguments with what each is; one whose text starts with "Optional" can be left out. */
class Tool(val name: String, val description: String, val arguments: Map<String, Argument>, val answer: (JsonObject) -> String) {
    class Argument(val type: String, val description: String) {
        val optional get() = description.startsWith("Optional")
    }
}

/** Every question there is. Each only reads. */
fun tools(store: Store, now: () -> Instant): List<Tool> = listOf(
    Tool(
        "status",
        "How things stood when the phone last sent its records: the last glucose reading and its age, insulin on board, the last bolus and the last carbs logged, and when the phone last " +
            "synced. Glucose is in mg/dL and insulin in units. Look at the ages before you call anything current.",
        emptyMap(),
    ) { store.read { rows -> status(rows, now()) } },
    Tool(
        "day",
        "One day as the app's Day page works it out: glucose, boluses, basal, carbs, pump events, insulin totals, and what was found in the day. Times are the phone's clock. The app then names " +
            "suggested boluses and pre-boluses from their own records, which moves units from Correction to Suggested; here they are still under Correction.",
        mapOf("date" to Tool.Argument("string", "The day, as YYYY-MM-DD")),
    ) { asked ->
        val date = try {
            LocalDate.parse(asked.text("date"))
        } catch (e: DateTimeParseException) {
            throw CannotAnswer("date is a day, as 2026-05-25")
        }
        store.read { rows -> json(dayShown(rows, date.toEpochDay()), compact = true) }
    },
    Tool(
        "overview",
        "The app's Overview for each of its windows, by their number of days: time in range and the other outcomes beside the period before, glucose by time of day, meals by size, insulin and basal.",
        emptyMap(),
    ) { store.read { rows -> json(overviewCards(rows), compact = true) } },
    Tool(
        "insights",
        "The app's Insights and Tuning: its suggestions and what each rests on, the patterns found, and the analysis of basal rates and carb ratios. They are the app's findings, not advice.",
        emptyMap(),
    ) { store.read { rows -> json(insightsShown(rows), compact = true) } },
    Tool(
        "decisions",
        "What the app decided at each glucose reading between two times, up to a day: the bolus it suggested, or why it suggested none (silence), and the forecast's figures. The app never sends a " +
            "bolus by itself; he does. whole gives the complete saved record, with everything a decision was made from, for up to an hour.",
        mapOf(
            "from" to Tool.Argument("string", "The start: $TIME"),
            "to" to Tool.Argument("string", "The end: $TIME"),
            "whole" to Tool.Argument("boolean", "Optional. true for the complete records"),
        ),
    ) { asked -> store.read { rows -> decisions(rows, asked.text("from"), asked.text("to"), asked["whole"]?.takeIf { it.isJsonPrimitive }?.asBoolean == true) } },
    Tool(
        "query",
        "One SELECT in SQLite's SQL over his records, for what the other tools do not answer. At most $MOST_ROWS rows and $SECONDS seconds. SELECT name, sql FROM sqlite_master lists the tables. Times " +
            "named t are the phone's wall clock, and lived_zones has its offsets from UTC. record_lines has the lines of the app's files (file, at in UTC, line as JSON, for json_extract): suggestions, " +
            "pre-boluses, Control-IQ on and off, meals, and harmonic-decisions. replaced_rows has rows the phone has since changed or removed, which are no longer true.",
        mapOf("sql" to Tool.Argument("string", "The SELECT")),
    ) { asked -> query(store, asked.text("sql")) },
)

private const val TIME = "an ISO time with an offset, or without one by the phone's clock, as 2026-05-25T18:00"
private const val MOST_ROWS = 1_000
private const val MOST_TEXT = 400_000
private const val SECONDS = 5L

private fun JsonObject.text(name: String) = get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString ?: throw CannotAnswer("$name is missing")

private fun Rows.one(sql: String) = rows(sql, emptyList()).singleOrNull()

private fun status(rows: Rows, now: Instant): String {
    val offset = rows.one("SELECT offset FROM lived_zones ORDER BY since DESC LIMIT 1")?.get(0) as Long?
    fun at(t: Any?) = mapOf(
        "time" to t,
        "minutes_ago" to offset?.let { Duration.between(wall(t as String).toInstant(ZoneOffset.ofTotalSeconds(it.toInt())), now).toMinutes() },
    )
    val glucose = rows.one("SELECT t, bg FROM cgm_readings WHERE bg IS NOT NULL ORDER BY t DESC LIMIT 1")
    val onBoard = rows.one("SELECT t, iob FROM iob_events WHERE iob IS NOT NULL ORDER BY t DESC, seq_num DESC LIMIT 1")
    val bolus = rows.one("SELECT t, insulin, carbs FROM bolus_events WHERE insulin > 0 ORDER BY t DESC, seq_num DESC LIMIT 1")
    val carbs = rows.one("SELECT t, grams FROM carb_entries ORDER BY t DESC, id DESC LIMIT 1")
    return json(
        mapOf(
            "glucose" to glucose?.let { (t, bg) -> at(t) + ("mg_dl" to bg) },
            "insulin_on_board" to onBoard?.let { (t, units) -> at(t) + ("units" to units) },
            "last_bolus" to bolus?.let { (t, units, grams) -> at(t) + mapOf("units" to units, "carbs_entered_with_it" to grams) },
            "last_carbs_logged" to carbs?.let { (t, grams) -> at(t) + ("grams" to grams) },
            "last_sync_utc" to rows.one("SELECT at FROM last_sync")?.get(0),
            "now_utc" to "$now",
            "phone_seconds_ahead_of_utc" to offset,
        ),
        compact = true,
    )
}

private fun wall(t: String): LocalDateTime = LocalDateTime.parse(t.replace(' ', 'T'))

private fun decisions(rows: Rows, from: String, to: String, whole: Boolean): String {
    val zones = rows.rows("SELECT since, offset FROM lived_zones ORDER BY since", emptyList()).map { it[0] as Long to it[1] as Long }
    fun moment(text: String): Instant = try {
        if (Regex(".*(Z|[+-]\\d\\d:?\\d\\d)$").matches(text.drop(10))) OffsetDateTime.parse(text).toInstant()
        else wall(text).let { t ->
            val seconds = t.toEpochSecond(ZoneOffset.UTC)
            val zone = zones.lastOrNull { (since, offset) -> since + offset <= seconds } ?: zones.firstOrNull() ?: throw CannotAnswer("The phone's clock is not known, so give the times an offset")
            Instant.ofEpochSecond(seconds - zone.second)
        }
    } catch (e: DateTimeParseException) {
        throw CannotAnswer("from and to are each $TIME")
    }
    val (start, end) = moment(from) to moment(to)
    val longest = if (whole) Duration.ofHours(1) else Duration.ofDays(1)
    if (Duration.between(start, end) > longest) throw CannotAnswer(if (whole) "Complete records go for up to an hour at a time" else "Ask for up to a day at a time")
    // By the second: as text, a time with a fraction sorts before the same one without.
    val lines = rows.rows("SELECT line FROM record_lines WHERE file = ? AND at >= ? AND at < ? ORDER BY at", listOf(DECISIONS, "$start".take(19), "$end".take(19))).map { it[0] as String }
    if (whole) return lines.joinToString(",", "[", "]")
    return json(lines.map(::summary), compact = true)
}

/** What was decided, in short. One of a newer app than this server can be only its time. */
private fun summary(line: String): Map<String, Any?> {
    val decision = runCatching { DecisionRecord.decision(line) }.getOrNull()
        ?: return mapOf("at" to JsonParser.parseString(line).asJsonObject["at"].asString, "unreadable" to true)
    val said = decision.worked?.said as? Standing.Answered
    val amount = said?.forecast as? ForecastAnswer.Amount
    val figures = amount?.figures ?: (said?.forecast as? ForecastAnswer.None)?.figures
    return mapOf(
        "at" to "${decision.at}",
        "reading" to "${decision.reading}",
        "suggested_units" to amount?.let { it.hundredths / 100.0 }?.takeIf { decision.suggestion != null },
        "silence" to decision.silence,
        "error" to decision.error,
        "carbs_needed_grams" to (said?.carbs as? CarbsAnswer.Needed)?.grams,
        "insulin_on_board" to decision.moment?.onBoard?.finite(),
        "glucose" to figures?.bloodSugar?.finite(),
        "forecast_lowest" to figures?.lowest?.finite(),
        "target" to figures?.target?.finite(),
        "correction_factor" to figures?.correctionFactor?.finite(),
        "units_needed" to figures?.needed?.finite(),
        "bolus_insulin_acting" to figures?.bolusInsulinActing?.finite(),
    )
}

private fun Double.finite() = takeIf { it.isFinite() }

private fun query(store: Store, sql: String): String {
    if (!Regex("\\s*(SELECT|WITH)\\b.*", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).matches(sql)) throw CannotAnswer("Only one SELECT is answered")
    val (columns, rows) = try {
        store.query(sql, MOST_ROWS + 1, MOST_TEXT, SECONDS) ?: throw CannotAnswer("Other queries are still running")
    } catch (e: SQLException) {
        throw CannotAnswer(if ("interrupt" in e.message.orEmpty().lowercase()) "The query ran for more than $SECONDS seconds" else e.message ?: "The query failed")
    }
    var size = 0
    val shown = rows.take(MOST_ROWS).takeWhile { row ->
        size += row.sumOf { "$it".length + 3 }
        size <= MOST_TEXT
    }
    return json(mapOf("columns" to columns, "rows" to shown.map { row -> row.map { if (it is ByteArray) "${it.size} bytes" else if (it is Double) it.finite() else it } }, "more_rows_left_out" to (shown.size < rows.size)), compact = true)
}
