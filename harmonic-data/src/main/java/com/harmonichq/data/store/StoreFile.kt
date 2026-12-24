package com.harmonichq.data.store

import android.database.Cursor
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.database.sqlite.SQLiteStatement
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Rows
import timber.log.Timber
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * The history's file, open to write with Android's SQLite. The live file is opened only by [LiveStore], once Python is done with it.
 */
internal class StoreFile private constructor(private val db: SQLiteDatabase, private val written: (Change) -> Unit) : AutoCloseable {
    /** One [write] that moved the recorded data's revision [from] one [to] another. [past]: it changed more than the newest day's readings, insulin and events. */
    data class Change(val from: Long, val to: Long, val past: Boolean)

    /** Set by a [write] that changes what counts from the moment it is entered, whatever its day: the settings, carbs and answers. */
    var past = false

    /** The dates (`YYYY-MM-DD`) on which rows changed in this [write]. */
    private val dates = HashSet<String>()

    val rows = Rows { sql, args -> read(sql, args) }

    fun rows(sql: String, vararg args: Any): List<List<Any?>> = read(sql, args.map(Any::toString))

    private fun read(sql: String, args: List<String>): List<List<Any?>> = db.readRows(sql, args)

    /** Runs one statement that changes rows; returns how many it changed. */
    fun change(sql: String, vararg args: Any?): Int = run(sql, args) { it.executeUpdateDelete() }

    /** Runs one statement that inserts a row; returns the number SQLite gave it. */
    fun insert(sql: String, vararg args: Any?): Long = run(sql, args) { it.executeInsert() }

    private fun <T> run(sql: String, args: Array<out Any?>, execute: (SQLiteStatement) -> T): T = db.compileStatement(sql).use { statement ->
        args.forEachIndexed { i, arg ->
            when (arg) {
                null -> statement.bindNull(i + 1)
                is Int -> statement.bindLong(i + 1, arg.toLong())
                is Long -> statement.bindLong(i + 1, arg)
                is Double -> {
                    require(arg.isFinite()) { "not a number the history can hold" } // SQLite would keep none, as if it was not recorded
                    statement.bindDouble(i + 1, arg)
                }
                else -> statement.bindString(i + 1, arg as String)
            }
        }
        execute(statement)
    }

    fun create(sql: String) = db.execSQL(sql)

    /**
     * Stores [row], a value for each column, under its [key] columns, unless the same row is there. Returns whether it
     * changed anything. A sync hands over again what is stored, and a write that changes nothing must not
     * make the answers worked out from the history old (#152).
     */
    fun put(table: String, key: List<String>, row: Map<String, Any?>): Boolean {
        val columns = row.keys.toList()
        val where = key.joinToString(" AND ") { "$it = ?" }
        val id = key.map { row.getValue(it)!! }.toTypedArray()
        val stored = rows("SELECT ${columns.joinToString()} FROM $table WHERE $where", *id).singleOrNull()
        if (stored != null && stored.zip(row.values).all { (a, b) -> same(a, b) }) return false
        // No INSERT with ON CONFLICT DO UPDATE: SQLite has it from 3.24 on, and Android from 11.
        if (stored == null) change("INSERT INTO $table (${columns.joinToString()}) VALUES (${columns.joinToString { "?" }})", *row.values.toTypedArray())
        else change("UPDATE $table SET ${columns.joinToString { "$it = ?" }} WHERE $where", *row.values.toTypedArray(), *id)
        if ("t" in row) {
            stored?.get(columns.indexOf("t"))?.let { touch(it as String) }
            touch(row["t"] as String)
        }
        return true
    }

    /** Says that rows changed on the day of [time], which starts with its date. */
    fun touch(time: String) {
        dates += time.take(10)
    }

    /**
     * Counts one write to the history. The analysis keeps an answer by the second number, and a decision on Insights is
     * refused when the first has moved.
     */
    fun advanceRevision() {
        change("UPDATE input_data_revision SET revision = revision + 1 WHERE id = 1")
        change("UPDATE recorded_data_revision SET revision = revision + 1 WHERE id = 1")
    }

    /**
     * Runs [work], which returns how many rows it changed, in one transaction: a stop or a failure anywhere in it leaves the history as it was.
     */
    fun write(work: () -> Int): StoreWriter.Written {
        dates.clear()
        past = false
        val result: StoreWriter.Written
        val change: Change
        db.beginTransactionNonExclusive()
        try {
            val history = History(rows)
            val from = history.revision()
            val newest = history.latestReadingOrBasal()?.toString().orEmpty()
            result = StoreWriter.Written(work(), dates.toSet())
            // Readings taken out can make an earlier day the newest one again.
            change = Change(from, history.revision(), past || dates.any { it < newest.take(10) } || history.latestReadingOrBasal()?.toString().orEmpty().take(10) < newest.take(10))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (change.to != change.from) written(change)
        return result
    }

    override fun close() = db.close()

    companion object {
        /** The engine's version of the tables, which the previous build checks for. They do not change. */
        private const val VERSION = 393

        /**
         * Opens the history in [file], or makes an empty one. It leaves no table of Android's in it, and a
         * damaged file stays where it is: by default Android deletes one. A file of another version is refused.
         * [written] is told of each write that changed the recorded data.
         */
        fun open(file: File, written: (Change) -> Unit = {}): StoreFile {
            val db = database(file)
            try {
                db.setForeignKeyConstraintsEnabled(true)
                val store = StoreFile(db, written)
                val tables = store.rows("SELECT name FROM sqlite_master WHERE type = 'table'").map { it[0] }
                if (tables.isEmpty()) db.transaction { TABLES.split(";\n").forEach(db::execSQL); db.version = VERSION }
                else check(db.version == VERSION && "recorded_data_revision" in tables) { "not a history this version of the app can write" }
                return store
            } catch (e: Throwable) {
                db.close()
                throw e
            }
        }

        /**
         * What was written outlives a dead battery, as with Python; Android's own setting is weaker. Android keeps several connections
         * and chooses which one runs a PRAGMA, so the file is opened with the setting, which gives it to each. Android 8 has only the PRAGMA.
         */
        private fun database(file: File): SQLiteDatabase {
            val flags = SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING or SQLiteDatabase.NO_LOCALIZED_COLLATORS
            val damaged = DatabaseErrorHandler { Timber.e("The history file is damaged") }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                return SQLiteDatabase.openDatabase(file.path, null, flags, damaged).also { it.execSQL("PRAGMA synchronous = FULL") }
            }
            return SQLiteDatabase.openDatabase(file, SQLiteDatabase.OpenParams.Builder().addOpenFlags(flags).setErrorHandler(damaged).setSynchronousMode("FULL").build())
        }

        /** Whether two values are one in the history. A computed -0.0 is stored as 0, and to `==` on `Any` the two differ. */
        fun same(a: Any?, b: Any?): Boolean = if (a is Number && b is Number) a.toDouble() == b.toDouble() else a == b

        /** The engine's tables (`store.py`, `_SCHEMA`), those the app does not use among them: the previous build checks for every one. */
        private val TABLES = """
CREATE TABLE carb_entries (
    id INTEGER PRIMARY KEY,
    t TEXT NOT NULL,
    grams REAL,
    certainty TEXT NOT NULL,
    source TEXT NOT NULL,
    note TEXT,
    created_at TEXT NOT NULL
);
CREATE TABLE prompt_responses (
    id INTEGER PRIMARY KEY,
    detector TEXT NOT NULL,
    anchor_t TEXT NOT NULL,
    answer TEXT NOT NULL,
    carb_entry_id INTEGER REFERENCES carb_entries(id) ON DELETE CASCADE,
    answered_at TEXT NOT NULL
);
CREATE TABLE basal_events (
    seq_num INTEGER NOT NULL,
    t TEXT NOT NULL,
    delivery_type TEXT NOT NULL,
    duration_mins REAL,
    basal_rate REAL,
    profile_basal_rate REAL,
    PRIMARY KEY (seq_num)
);
CREATE TABLE bolus_events (
    seq_num INTEGER NOT NULL,
    t TEXT NOT NULL,
    description TEXT NOT NULL,
    completion TEXT,
    insulin REAL,
    requested_insulin REAL,
    carbs REAL,
    bg REAL,
    user_override INTEGER,
    extended INTEGER,
    completion_t TEXT,
    bolus_options INTEGER,
    correction_insulin REAL,
    food_insulin REAL,
    pump_iob REAL,
    selected_iob INTEGER,
    standard_percent INTEGER,
    extended_duration INTEGER,
    declined_correction INTEGER,
    isf REAL,
    target_bg REAL,
    carb_ratio REAL,
    PRIMARY KEY (seq_num)
);
CREATE TABLE cgm_readings (
    t TEXT PRIMARY KEY,
    bg REAL,
    type TEXT
);
CREATE TABLE iob_events (
    seq_num INTEGER NOT NULL,
    t TEXT NOT NULL,
    iob REAL,
    event_id TEXT NOT NULL,
    PRIMARY KEY (seq_num)
);
CREATE TABLE pump_events (
    seq_num INTEGER NOT NULL,
    t TEXT NOT NULL,
    event_type TEXT NOT NULL,
    duration_mins REAL,
    PRIMARY KEY (seq_num)
);
CREATE TABLE profile_settings (
    captured_at TEXT NOT NULL,
    idp INTEGER NOT NULL,
    active_idp INTEGER NOT NULL,
    name TEXT,
    dia_min INTEGER,
    carb_entry INTEGER,
    max_bolus REAL,
    segments_json TEXT NOT NULL,
    control_iq_json TEXT,
    PRIMARY KEY (captured_at, idp)
);
CREATE TABLE credentials (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    email TEXT NOT NULL,
    password_encrypted BLOB NOT NULL,
    region TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE TABLE fetch_status (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    last_attempt_at TEXT,
    last_success_at TEXT,
    last_error TEXT,
    last_error_label TEXT,
    last_written_json TEXT
);
CREATE TABLE plan_draft (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    items_json TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE TABLE plan_history (
    applied_at TEXT PRIMARY KEY,
    items_json TEXT NOT NULL
);
CREATE TABLE focus (
    id INTEGER PRIMARY KEY,
    lever TEXT NOT NULL,
    pinned_at TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'active'
);
CREATE UNIQUE INDEX focus_one_active
    ON focus(status) WHERE status = 'active';
CREATE TABLE pattern_reviews (
    id INTEGER PRIMARY KEY,
    cell_id TEXT NOT NULL,
    era_start TEXT NOT NULL,
    decision TEXT NOT NULL,
    decided_at TEXT NOT NULL,
    UNIQUE (cell_id, era_start)
);
CREATE TABLE guidance_preferences (
    subject TEXT PRIMARY KEY,
    decided_at TEXT NOT NULL,
    reason TEXT,
    comparison_version TEXT NOT NULL,
    state_json TEXT NOT NULL
);
CREATE TABLE input_data_revision (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    revision INTEGER NOT NULL
);
INSERT OR IGNORE INTO input_data_revision (id, revision) VALUES (1, 0);
CREATE TABLE recorded_data_revision (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    revision INTEGER NOT NULL
);
INSERT OR IGNORE INTO recorded_data_revision (id, revision)
    SELECT 1, revision FROM input_data_revision WHERE id = 1;
CREATE TABLE follow_up_records (
    kind TEXT NOT NULL CHECK (kind IN ('plan', 'trial', 'focus')),
    id TEXT NOT NULL,
    record_json TEXT NOT NULL,
    PRIMARY KEY (kind, id)
);
CREATE TABLE follow_up_frontier (
    singleton INTEGER PRIMARY KEY CHECK (singleton = 1),
    trial_id TEXT,
    detected_at TEXT,
    reconciled_input_revision INTEGER NOT NULL,
    CHECK ((trial_id IS NULL) = (detected_at IS NULL))
);
CREATE TABLE follow_up_requests (
    request_id TEXT PRIMARY KEY,
    operation TEXT NOT NULL,
    kind TEXT NOT NULL,
    subject_id TEXT NOT NULL,
    result_json TEXT NOT NULL
)
        """.trim()
    }
}

/** The rows of one query: Long, Double, String or null. [args] are bound as text. */
internal fun SQLiteDatabase.readRows(sql: String, args: List<String>): List<List<Any?>> = rawQuery(sql, args.toTypedArray()).use { c ->
    List(c.count) {
        c.moveToNext()
        List(c.columnCount) { i ->
            when (c.getType(i)) {
                Cursor.FIELD_TYPE_NULL -> null
                Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                else -> c.getString(i)
            }
        }
    }
}

private fun SQLiteDatabase.transaction(work: () -> Unit) {
    beginTransactionNonExclusive()
    try {
        work()
        setTransactionSuccessful()
    } finally {
        endTransaction()
    }
}

private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

/** [now] as it is stored, or a second after the last reading of the settings, suggestion marked as done or Focus where that is not earlier: these are read in the order of their times. */
internal fun StoreFile.stamp(now: LocalDateTime): String {
    val last = rows("SELECT max(t) FROM (SELECT max(captured_at) AS t FROM profile_settings UNION ALL SELECT max(applied_at) FROM plan_history " +
        "UNION ALL SELECT max(pinned_at) FROM focus)").single()[0] as String?
    val floor = last?.let { LocalDateTime.parse(it.replace(' ', 'T')) }
    return (if (floor != null && now.withNano(0) <= floor) floor.plusSeconds(1) else now).format(TIME)
}
