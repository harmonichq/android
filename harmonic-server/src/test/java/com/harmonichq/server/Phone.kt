package com.harmonichq.server

import com.harmonichq.sync.Query
import com.harmonichq.sync.Records
import java.io.File
import java.io.FileOutputStream
import java.sql.Connection
import java.sql.DriverManager
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.zip.GZIPOutputStream

/** A phone with a history and files of its own in [folder]. The tables are the ones the app itself makes, read from its source. Every figure is made up. */
class Phone(val folder: File) : Records, AutoCloseable {
    private val db: Connection = DriverManager.getConnection("jdbc:sqlite:${File(folder.apply { mkdirs() }, "harmonic.sqlite")}")

    init {
        SCHEMA.forEach(::run)
    }

    fun run(sql: String, vararg args: Any?) = apply {
        db.prepareStatement(sql).use {
            args.forEachIndexed { i, arg -> it.setObject(i + 1, arg) }
            it.executeUpdate()
        }
    }

    override fun <T> read(work: (Query) -> T): T = work { sql, args -> rows(sql, args) }

    /** As Android binds them: every argument as text. */
    fun rows(sql: String, args: List<String> = emptyList()): List<List<Any?>> = db.prepareStatement(sql).use { query ->
        args.forEachIndexed { i, arg -> query.setString(i + 1, arg) }
        query.executeQuery().use { found -> buildList { while (found.next()) add(List(found.metaData.columnCount) { i -> found.getObject(i + 1).let { if (it is Int) it.toLong() else it } }) } }
    }

    fun tables() = rows("SELECT name FROM sqlite_master WHERE type = 'table'").map { it[0] as String }

    fun write(name: String, vararg lines: String) = File(folder, name).run {
        parentFile.mkdirs()
        if (name.endsWith(".gz")) GZIPOutputStream(FileOutputStream(this)).bufferedWriter().use { w -> lines.forEach { w.write(it + "\n") } } else writeText(lines.joinToString("") { it + "\n" })
    }

    /** [days] days of a made-up life that end at [NOW], every table with rows. */
    fun live(days: Long) = apply {
        db.autoCommit = false
        val from = NOW_THERE.minusDays(days)
        fun t(at: LocalDateTime) = "$at".replace('T', ' ').let { if (it.length == 16) "$it:00" else it }
        fun moment(at: LocalDateTime) = at.toEpochSecond(ZoneOffset.ofHours(-7))
        run("INSERT INTO lived_zones VALUES (?, ?, 0)", moment(from), -7 * 3600)
        var seq = 1
        for (i in 0 until days * 288) {
            val at = from.plusMinutes(5 * i)
            val bg = 120.0 + 60 * Math.sin(i / 23.0) + i % 7
            run("INSERT INTO cgm_readings VALUES (?, ?, 'EGV')", t(at), bg)
            run("INSERT INTO lived_readings VALUES (?, ?, NULL, NULL)", moment(at), bg)
            run("INSERT INTO lived_times VALUES (?)", t(at))
            run("INSERT INTO iob_events VALUES (?, ?, ?, 'x')", seq++, t(at), 1.5 + i % 5 / 10.0)
            run("INSERT INTO basal_events VALUES (?, ?, 'algorithmDelivery', 5.0, ?, 0.8)", seq, t(at), 0.7 + i % 3 / 10.0)
            run("INSERT INTO lived_records VALUES ('pump', ?, ?)", seq++, moment(at))
            if (i % 96 == 60L) {
                run("INSERT INTO bolus_events (seq_num, t, description, completion, insulin, requested_insulin, carbs, bg, user_override, extended, completion_t, isf, target_bg, carb_ratio, food_insulin, correction_insulin, pump_iob) " +
                    "VALUES (?, ?, 'Food', 'Completed', 4.5, 4.5, 45.0, ?, 0, 0, ?, 40.0, 110.0, 10.0, 4.5, 0.0, 0.3)", seq, t(at), bg, t(at.plusMinutes(2)))
                run("INSERT INTO app_parts VALUES (?, 4.5, 4.5, 0.0)", seq)
                run("INSERT INTO filled_settings VALUES (?, ?, 10, 40.0, 110.0, 10.0)", seq++, t(at))
            }
            if (i % 288 == 100L) run("INSERT INTO carb_entries (t, grams, certainty, source, note, created_at) VALUES (?, 15.0, 'exact', 'manual', 'made up', ?)", t(at), t(at))
        }
        run("INSERT INTO pump_events VALUES (?, ?, 'Cartridge', NULL)", seq, t(from.plusHours(3)))
        run("INSERT INTO prompt_responses (detector, anchor_t, answer, carb_entry_id, answered_at) VALUES ('unlogged', ?, 'yes', 1, ?)", t(from.plusHours(9)), t(from.plusHours(10)))
        run("INSERT INTO profile_settings VALUES (?, 0, 0, 'Made up', 300, 1, 10.0, ?, NULL)", t(from), SEGMENTS)
        run("INSERT INTO guidance_preferences VALUES ('pattern:made-up', ?, NULL, '1', '{}')", t(from.plusDays(1)))
        run("INSERT INTO plan_history VALUES (?, '[]')", t(from.plusDays(1)))
        run("INSERT INTO focus (lever, pinned_at) VALUES ('lows', ?)", t(from.plusDays(1)))
        run("INSERT INTO pattern_reviews (cell_id, era_start, decision, decided_at) VALUES ('a', 'b', 'c', 'd')")
        run("INSERT INTO follow_up_records VALUES ('focus', 'x', '{}')")
        run("INSERT INTO follow_up_frontier VALUES (1, NULL, NULL, 0)")
        // What must never be sent.
        run("INSERT INTO credentials VALUES (1, 'made-up-sign-in', 'x', 'US', 'x')")
        run("INSERT INTO fetch_status (id, last_error) VALUES (1, 'made-up-error')")
        db.commit()
        db.autoCommit = true
        val ms = NOW.toEpochMilli()
        write("harmonic-suggestions/runs.jsonl", """{"kind":"offered","t":${ms - 86_400_000}}""", """{"kind":"delivered","t":$ms}""", """{"kind":"cut o""")
        write("harmonic-prebolus/runs.jsonl", """{"kind":"start","id":"p1","t":$ms}""")
        write("harmonic-control-iq/changes.jsonl", """{"t":$ms,"on":true}""")
        write("harmonic-meals/runs.jsonl", """{"kind":"approved","meal":"m1","t":$ms,"ate":$ms,"name":"Made-up soup"}""")
        write("harmonic-decisions/2026-05-24.jsonl.gz", decision("2026-05-24T10:00:01Z"), decision("2026-05-24T10:05:01Z"), decision("2026-05-24T12:00:01.5Z"))
        write("harmonic-decisions/2026-05-25.jsonl", decision("2026-05-25T18:00:01Z"))
        // Files of the app's that must never be sent.
        write("harmonic-bolus/requests.log", "made-up-request")
        write("harmonic-tuning/rounds.jsonl", """{"t":$ms}""")
    }

    override fun close() = db.close()

    companion object {
        /** The moment the made-up life has come to, at which the phone's clock reads [NOW_THERE]. */
        val NOW: Instant = Instant.parse("2026-05-25T19:00:00Z")
        val NOW_THERE: LocalDateTime = LocalDateTime.of(2026, 5, 25, 12, 0)

        fun decision(at: String) = """{"at":"$at","reading":"$at","trigger":"NEW_READING","commit":"abc1234","zone":"America/Phoenix","bolusesOn":true,"tuningRound":false,"error":"made up","version":2}"""

        private const val SEGMENTS = "[[0, 0.8, 40, 10.0, 110]]"

        /** The app's own CREATE statements, out of its source. */
        private val SCHEMA: List<String> = run {
            val store = File("../harmonic-data/src/main/java/com/harmonichq/data/store")
            fun text(name: String) = File(store, name).readText()
            val engine = text("StoreFile.kt").substringAfter("private val TABLES = \"\"\"").substringBefore("\"\"\"").trim().split(";\n")
            val lived = Regex("\"(CREATE TABLE [^\"]+)\"").findAll(text("LivedMoments.kt")).map { it.groupValues[1] }
            val parts = Regex("\"(CREATE TABLE [^\"]+)\"").find(text("BolusParts.kt"))!!.groupValues[1]
            val filled = Regex("\"(CREATE TABLE [^\"]+)\" \\+\\s*\"([^\"]+)\"").find(text("FilledSettings.kt"))!!.let { it.groupValues[1] + it.groupValues[2] }
            (engine + lived + parts + filled).also { check(it.size > 20) }
        }
    }
}
