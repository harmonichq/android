package com.harmonichq.server

import com.harmonichq.analysis.rows.Rows
import com.harmonichq.sync.Cut
import com.harmonichq.sync.FILES
import com.harmonichq.sync.Lines
import com.harmonichq.sync.TABLES
import com.harmonichq.sync.Table
import com.harmonichq.sync.digest
import com.harmonichq.sync.line
import com.harmonichq.sync.row
import com.harmonichq.sync.time
import org.sqlite.ProgressHandler
import org.sqlite.SQLiteConfig
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Connection
import java.sql.PreparedStatement
import java.time.Instant
import java.util.Base64
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** Who has a key: the phone, which may only write, and Claude, which may only read. */
enum class Who { PHONE, CLAUDE }

/** What was sent is none of his records. Its message is for the phone to show, and has nothing of them in it. */
class NotRecords(message: String) : Exception(message)

/**
 * His records as the phone last had them, in [file]: the phone's own tables, and the lines of its files in `record_lines`. A part that arrives
 * takes the place of what was there, and a row that it no longer has, or has otherwise, goes to `replaced_rows`: nothing that was here is lost.
 */
class Store(private val file: File) : AutoCloseable {
    private val db: Connection = SQLiteConfig().apply {
        setJournalMode(SQLiteConfig.JournalMode.WAL)
        setSynchronous(SQLiteConfig.SynchronousMode.FULL)
        setBusyTimeout(10_000)
    }.createConnection("jdbc:sqlite:${file.path}")

    init {
        for (table in TABLES) {
            db.run("CREATE TABLE IF NOT EXISTS ${table.name} (${table.columns.entries.joinToString { "${it.key} ${it.value}" }}, PRIMARY KEY (${table.key.joinToString()}))")
            table.time?.takeIf { it !in table.key.take(1) }?.let { db.run("CREATE INDEX IF NOT EXISTS ${table.name}_time ON ${table.name} ($it)") }
        }
        // at is in UTC, and line the JSON as the phone wrote it.
        db.run("CREATE TABLE IF NOT EXISTS record_lines (file TEXT NOT NULL, part TEXT NOT NULL, at TEXT NOT NULL, line TEXT NOT NULL)")
        db.run("CREATE INDEX IF NOT EXISTS record_lines_part ON record_lines (part)")
        db.run("CREATE INDEX IF NOT EXISTS record_lines_at ON record_lines (file, at)")
        // source is a table's name or a file's, and row the line it was sent as.
        db.run("CREATE TABLE IF NOT EXISTS replaced_rows (source TEXT NOT NULL, part TEXT NOT NULL, replaced_at TEXT NOT NULL, row TEXT NOT NULL)")
        db.run("CREATE TABLE IF NOT EXISTS sync_parts (part TEXT PRIMARY KEY, digest TEXT NOT NULL)")
        db.run("CREATE TABLE IF NOT EXISTS access (who TEXT PRIMARY KEY, sha256 TEXT NOT NULL)")
        db.run("CREATE TABLE IF NOT EXISTS last_sync (id INTEGER PRIMARY KEY CHECK (id = 1), at TEXT NOT NULL)")
    }

    /** Makes a new key for [who], which ends their old one. It is given this once, and the store has only its SHA-256. */
    @Synchronized
    fun newKey(who: Who): String {
        val key = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))
        db.run("INSERT OR REPLACE INTO access (who, sha256) VALUES (?, ?)", who.name, sha256(key))
        return key
    }

    /** Whether [key] is the one [who] has. It takes as long whatever the key is. */
    @Synchronized
    fun isKey(key: String, who: Who): Boolean {
        val hash = db.rows("SELECT sha256 FROM access WHERE who = ?", who.name).singleOrNull()?.get(0) as String?
        return MessageDigest.isEqual(hash.orEmpty().toByteArray(), sha256(key).toByteArray())
    }

    private fun sha256(key: String) = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Which of the [offered] parts, each with its digest, are not here so. */
    @Synchronized
    fun lacks(offered: Map<String, String>, now: Instant): List<String> {
        offered.keys.forEach(::source)
        val here = db.rows("SELECT part, digest FROM sync_parts").associate { it[0] as String to it[1] as String }
        return offered.filter { (part, digest) -> (here[part] ?: NOTHING) != digest }.keys.toList().also { if (offered.isNotEmpty() && it.isEmpty()) synced(now) }
    }

    /** What was offered is here. */
    private fun synced(now: Instant) = db.run("INSERT OR REPLACE INTO last_sync (id, at) VALUES (1, ?)", "$now")

    /** Puts [parts], each with its lines, in the place of what is here, all or none. */
    @Synchronized
    fun take(parts: Map<String, List<String>>, now: Instant) {
        db.autoCommit = false
        try {
            for ((part, lines) in parts) {
                when (val source = source(part)) {
                    is Table -> take(source, part, lines, now)
                    is Lines -> take(source, part, lines, now)
                }
                db.run("INSERT OR REPLACE INTO sync_parts (part, digest) VALUES (?, ?)", part, digest(lines))
            }
            synced(now)
            db.commit()
        } catch (e: Throwable) {
            db.rollback()
            throw e
        } finally {
            db.autoCommit = true
        }
    }

    private fun take(table: Table, part: String, lines: List<String>, now: Instant) {
        val names = table.columns.keys.toList()
        val at = names.indexOf(table.time)
        val key = table.key.map(names::indexOf)
        val rows = try {
            lines.map { row(table, it) }.onEach { require(table.part(it.getOrNull(at)) == part) }
        } catch (e: RuntimeException) {
            throw NotRecords("A row of ${table.name} could not be read")
        }
        val (where, edges) = table.days(part)?.let { (from, until) -> "WHERE ${table.time} >= ? AND ${table.time} < ?" to arrayOf(table.from(from), table.from(until)) } ?: ("" to emptyArray())
        val columns = names.joinToString()
        if (table.kept) {
            val arriving = rows.mapTo(HashSet(), ::line)
            db.rows("SELECT $columns FROM ${table.name} $where", *edges).map(::line).filter { it !in arriving }.forEach { keep(table.name, part, it, now) }
        }
        db.run("DELETE FROM ${table.name} $where", *edges)
        db.prepareStatement("INSERT INTO ${table.name} ($columns) VALUES (${names.joinToString { "?" }})").use { insert ->
            for (row in rows) {
                // Only a row of another part can have this one's key now. The phone has one row of a key, so this is where it is.
                val same = "WHERE ${table.key.joinToString(" AND ") { "$it = ?" }}"
                val id = key.map { row[it] ?: throw NotRecords("A row of ${table.name} has no key") }.toTypedArray()
                for (other in db.rows("SELECT $columns FROM ${table.name} $same", *id)) {
                    val elsewhere = table.part(other.getOrNull(at))
                    if (elsewhere == part) throw NotRecords("Two rows of ${table.name} have one key")
                    keep(table.name, elsewhere, line(other), now)
                    db.run("DELETE FROM ${table.name} $same", *id)
                    db.run("UPDATE sync_parts SET digest = '' WHERE part = ?", elsewhere)
                }
                insert.bind(row)
                insert.executeUpdate()
            }
        }
    }

    private fun take(file: Lines, part: String, lines: List<String>, now: Instant) {
        val times = lines.map { line -> time(line)?.takeIf { file.part(it) == part } ?: throw NotRecords("A line of ${file.name} could not be read") }
        val arriving = lines.toHashSet()
        db.rows("SELECT line FROM record_lines WHERE part = ? ORDER BY rowid", part).map { it[0] as String }.filter { it !in arriving }.forEach { keep(file.name, part, it, now) }
        db.run("DELETE FROM record_lines WHERE part = ?", part)
        for ((line, at) in lines.zip(times)) db.run("INSERT INTO record_lines (file, part, at, line) VALUES (?, ?, ?, ?)", file.name, part, "$at", line)
    }

    private fun keep(source: String, part: String, row: String, now: Instant) = db.run("INSERT INTO replaced_rows (source, part, replaced_at, row) VALUES (?, ?, ?, ?)", source, part, "$now", row)

    /** The table or the file that [part] is of. */
    private fun source(part: String): Any {
        val source: Any? = TABLES.find { if (it.cut == Cut.WHOLE) part == it.name else part.startsWith("${it.name}/") } ?: FILES.find { part.startsWith("${it.name}/") }
        val named = when (source) {
            is Table -> runCatching { source.days(part) }.isSuccess
            is Lines -> Regex(if (source.cut == Cut.HOUR) "\\d{4}-\\d\\d-\\d\\dT\\d\\d" else "\\d{4}-\\d\\d-\\d\\d").matches(part.removePrefix("${source.name}/"))
            else -> false
        }
        return if (named) source!! else throw NotRecords("The server does not know one of the records")
    }

    /** Runs [work] on the records as they are now. Nothing it does can change them, and a query is stopped once it has run for [seconds]. */
    fun <T> read(seconds: Long = 60, work: (Rows) -> T): T = reader().use { db ->
        val until = System.nanoTime() + seconds * 1_000_000_000
        ProgressHandler.setHandler(db, 10_000, object : ProgressHandler() {
            override fun progress() = if (System.nanoTime() > until) 1 else 0
        })
        db.autoCommit = false // one view for all its queries
        work { sql, args -> db.rows(sql, *args.toTypedArray()) }
    }

    /**
     * The answer to Claude's own [sql] as a table: the names of its columns, and at most [most] of its rows, fewer once they have [text] characters.
     * Null when others have been running for [seconds]: one call of a function in SQLite cannot be stopped, so only a few may run and the phone's sync has threads left.
     */
    fun query(sql: String, most: Int, text: Int, seconds: Long): Pair<List<String>, List<List<Any?>>>? {
        if (!queries.tryAcquire(seconds, TimeUnit.SECONDS)) return null
        try {
            return ask(sql, most, text, seconds)
        } finally {
            queries.release()
        }
    }

    private val queries = Semaphore(2)

    private fun ask(sql: String, most: Int, text: Int, seconds: Long): Pair<List<String>, List<List<Any?>>> = reader(longest = 1_000_000).use { db ->
        val until = System.nanoTime() + seconds * 1_000_000_000
        ProgressHandler.setHandler(db, 10_000, object : ProgressHandler() {
            override fun progress() = if (System.nanoTime() > until) 1 else 0
        })
        db.prepareStatement(sql).use { statement ->
            statement.executeQuery().use { found ->
                val names = List(found.metaData.columnCount) { found.metaData.getColumnLabel(it + 1) }
                var long = 0
                names to buildList {
                    while (size < most && long <= text && found.next()) add(List(names.size) { i -> value(found.getObject(i + 1)).also { long += if (it is ByteArray) it.size else "$it".length } })
                }
            }
        }
    }

    /** [longest] is the most bytes a value can have. */
    private fun reader(longest: Int = 50_000_000): Connection = SQLiteConfig().apply {
        setReadOnly(true)
        setBusyTimeout(10_000)
        // No other file can be opened from a query, and none written: VACUUM INTO needs to attach one too.
        setPragma(SQLiteConfig.Pragma.LIMIT_ATTACHED, "0")
        setPragma(SQLiteConfig.Pragma.LIMIT_LENGTH, "$longest")
    }.createConnection("jdbc:sqlite:${file.path}")

    override fun close() = db.close()

    private companion object {
        val NOTHING = digest(emptyList())
    }
}

private fun value(found: Any?): Any? = if (found is Int) found.toLong() else found

private fun PreparedStatement.bind(values: List<Any?>) = values.forEachIndexed { i, value -> setObject(i + 1, value) }

private fun Connection.run(sql: String, vararg args: Any?) {
    prepareStatement(sql).use {
        it.bind(args.asList())
        it.executeUpdate()
    }
}

private fun Connection.rows(sql: String, vararg args: Any?): List<List<Any?>> = prepareStatement(sql).use { query ->
    query.bind(args.asList())
    query.executeQuery().use { found -> buildList { while (found.next()) add(List(found.metaData.columnCount) { value(found.getObject(it + 1)) }) } }
}
