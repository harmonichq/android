package com.harmonichq.analysis.rows

import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/** A store for a test, in [file] or else in memory: the rows go through real SQL, as on the phone. */
class Database(file: File? = null) : Rows, AutoCloseable {
    private val connection: Connection = DriverManager.getConnection("jdbc:sqlite:${file?.path ?: ":memory:"}")

    init {
        if (file == null) TABLES.forEach { connection.createStatement().use { statement -> statement.execute("CREATE TABLE $it") } }
    }

    /** Adds a row to [table]: each column's name and its value. */
    fun add(table: String, vararg row: Pair<String, Any?>) = apply {
        connection.prepareStatement("INSERT INTO $table (${row.joinToString { it.first }}) VALUES (${row.joinToString { "?" }})").use { insert ->
            row.forEachIndexed { i, (_, value) -> insert.setObject(i + 1, value) }
            insert.execute()
        }
    }

    override fun rows(sql: String, args: List<String>): List<List<Any?>> = connection.prepareStatement(sql).use { query ->
        args.forEachIndexed { i, arg -> query.setString(i + 1, arg) }
        query.executeQuery().use { found ->
            buildList {
                while (found.next()) add(List(found.metaData.columnCount) { i -> found.getObject(i + 1).let { if (it is Int) it.toLong() else it } })
            }
        }
    }

    override fun close() = connection.close()

    private companion object {
        /** The engine's tables, and the app's own beside them (`lived.py`), with the columns that are read. */
        val TABLES = listOf(
            "cgm_readings (t TEXT PRIMARY KEY, bg REAL)",
            "basal_events (seq_num INTEGER PRIMARY KEY, t TEXT, delivery_type TEXT, duration_mins REAL, basal_rate REAL, profile_basal_rate REAL)",
            "bolus_events (seq_num INTEGER PRIMARY KEY, t TEXT, completion TEXT, insulin REAL, requested_insulin REAL, carbs REAL, bg REAL, user_override INTEGER, " +
                "extended INTEGER, bolus_options INTEGER, correction_insulin REAL, food_insulin REAL, pump_iob REAL, standard_percent INTEGER, extended_duration INTEGER, " +
                "isf REAL, carb_ratio REAL, target_bg REAL, completion_t TEXT)",
            "pump_events (seq_num INTEGER PRIMARY KEY, t TEXT, event_type TEXT, duration_mins REAL)",
            "carb_entries (id INTEGER PRIMARY KEY, t TEXT, grams REAL, certainty TEXT, source TEXT, note TEXT, created_at TEXT)",
            "prompt_responses (id INTEGER PRIMARY KEY, detector TEXT, anchor_t TEXT, answer TEXT, carb_entry_id INTEGER, answered_at TEXT)",
            "guidance_preferences (subject TEXT PRIMARY KEY, decided_at TEXT, reason TEXT, comparison_version TEXT, state_json TEXT)",
            "lived_zones (since INTEGER PRIMARY KEY, offset INTEGER NOT NULL, alone INTEGER NOT NULL)",
            "lived_readings (moment INTEGER PRIMARY KEY, bg REAL, seq_num INTEGER, pump_time INTEGER)",
            "lived_times (t TEXT PRIMARY KEY) WITHOUT ROWID",
            "lived_records (kind TEXT, id INTEGER, moment INTEGER NOT NULL, PRIMARY KEY (kind, id))",
            "profile_settings (captured_at TEXT, idp INTEGER, active_idp INTEGER, name TEXT, dia_min INTEGER, carb_entry INTEGER, max_bolus REAL, segments_json TEXT, " +
                "control_iq_json TEXT, PRIMARY KEY (captured_at, idp))",
        )
    }
}
