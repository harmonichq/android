package com.harmonichq.sync

import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.CancellationException
import java.util.zip.GZIPInputStream

/** Answers a query of the history: each row's columns in order, as Long, Double, String or null. */
fun interface Query {
    fun rows(sql: String, args: List<String>): List<List<Any?>>
}

/** The phone's history, to read. */
interface Records {
    /** Runs [work] on one view of the history, which no write changes meanwhile. */
    fun <T> read(work: (Query) -> T): T
}

/** How a pass ended. */
sealed interface Pass {
    /** The server has what was offered; [sent] parts of it were new to it. */
    data class Done(val sent: Int) : Pass

    /** The phone has no glucose and no pump record, so nothing was offered. */
    data object NoHistory : Pass

    /** What was sent before stays there, and the next pass goes on from it. */
    data class Stopped(val failure: SyncFailure, val words: String? = null) : Pass
}

/**
 * Sends his records to his own server. Each part is offered by its digest, and the server says which it lacks; so nothing is remembered of what was
 * sent, and a pass that stops anywhere is completed by the next. It sends and is told nothing else, so nothing on the server reaches a dose.
 *
 * [files] is the app's folder of files. Passes are run one at a time.
 */
class RecordSync(private val records: Records, private val files: File, private val server: RecordsServer, private val now: () -> Instant = Instant::now) {
    private var wanted: () -> Boolean = { true }

    private fun lacks(offered: Map<String, String>): List<String> = asked { server.lacks(offered) }
    private fun take(parts: Map<String, List<String>>) = asked { server.take(parts) }
    private fun <T> asked(request: () -> T): T = if (wanted()) request() else throw CancellationException()

    /** The digests of the days of decisions that are over, by their file as it was: reading years of them again every day is for nothing. */
    private val settled = HashMap<String, Pair<Pair<Long, Long>, Map<String, String>>>()

    /**
     * Brings the server up to date with the last days, or with [all] with everything. It blocks, and throws only when the phone's own records cannot be read, and
     * CancellationException once [goOn] says no, which it asks before each request: nothing is sent after that.
     */
    @Synchronized
    fun pass(all: Boolean, goOn: () -> Boolean = { true }): Pass {
        wanted = goOn
        val first = records.read(::first) ?: return Pass.NoHistory
        // The records' own times are the phone's clock or the pump's, in some zone: a day either way covers them.
        val until = LocalDateTime.ofInstant(now(), ZoneOffset.UTC).plusDays(1)
        val from = if (all) LocalDateTime.parse(first.replace(' ', 'T')) else maxOf(until.minusDays(RECENT), LocalDateTime.parse(first.replace(' ', 'T')))
        return try {
            var sent = 0
            for (table in TABLES.filter { it.cut != Cut.WHOLE }) sent += send(table.offered(from, until, all)) { part -> table.lines(part) }
            for (file in FILES) sent += send(file.offered(from, until, all), file.reader())
            Pass.Done(sent + sendWhole())
        } catch (e: SyncException) {
            Pass.Stopped(e.failure, e.words)
        }
    }

    /** The time of the first record there is; null with no glucose and no pump record. */
    private fun first(query: Query): String? {
        fun min(table: Table) = query.rows("SELECT min(${table.time}) FROM ${table.name}", emptyList()).single()[0] as String?
        val recorded = TABLES.filter { it.name in RECORDED }.mapNotNull(::min)
        return if (recorded.isEmpty()) null else (recorded + TABLES.filter { it.name == "carb_entries" }.mapNotNull(::min)).min()
    }

    /** Offers parts by their digests and sends those the server lacks, as they are by then. One that cannot be read now is left for a later pass. Returns how many were sent. */
    private fun send(offered: Map<String, String>, lines: (String) -> List<String>?): Int {
        if (offered.isEmpty()) return 0
        val lacking = lacks(offered)
        var batch = LinkedHashMap<String, List<String>>()
        var size = 0
        var sent = 0
        for (part in lacking) {
            val of = lines(part) ?: continue
            sent++
            batch[part] = of
            size += of.sumOf { it.length }
            if (size >= BATCH) {
                take(batch)
                batch = LinkedHashMap()
                size = 0
            }
        }
        if (batch.isNotEmpty()) take(batch)
        return sent
    }

    /** The tables that go whole, all as they were at one moment, and in one request: the analysis reads them together. */
    private fun sendWhole(): Int {
        val lines = records.read { query -> TABLES.filter { it.cut == Cut.WHOLE }.associate { it.name to it.read(query, null, null).map(::line) } }
        val lacking = lacks(lines.mapValues { digest(it.value) })
        if (lacking.isNotEmpty()) take(lines.filterKeys { it in lacking })
        return lacking.size
    }

    /** The digest of every part from [from] on, those without a row among them: what was deleted here is to go there. With [all] also of parts outside that, if they have rows. */
    private fun Table.offered(from: LocalDateTime, until: LocalDateTime, all: Boolean): Map<String, String> {
        val offered = LinkedHashMap<String, String>()
        cut.names(from, until).associateTo(offered) { "$name/$it" to EMPTY }
        val first = from.toLocalDate().let { if (cut == Cut.MONTH) it.withDayOfMonth(1) else it }
        var start = if (all) null else first
        val time = columns.keys.indexOf(time)
        // A month at a time. The last stretch has no end, and of all there is the first has no start.
        while (true) {
            val end = (start ?: first).plusMonths(1).takeIf { it <= until.toLocalDate() }
            for ((part, rows) in records.read { read(it, start, end) }.groupBy { part(it[time]) }) offered[part] = digest(rows.map(::line))
            start = end ?: return offered
        }
    }

    /** The lines of one [part] of the table, now. */
    private fun Table.lines(part: String): List<String> {
        val (from, until) = days(part)!!
        return records.read { read(it, from, until) }.map(::line)
    }

    /** The rows from [from] and before [until], in an order of their own. None when this history has no such table yet. */
    private fun Table.read(query: Query, from: LocalDate?, until: LocalDate?): List<List<Any?>> {
        if (query.rows("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?", listOf(name)).isEmpty()) return emptyList()
        // What is bound is text, which SQLite compares as a number only where it is made one.
        val bound = if (epoch) "CAST(? AS INTEGER)" else "?"
        val edges = listOfNotNull(from?.let { "$time >= $bound" }, until?.let { "$time < $bound" })
        return query.rows(
            "SELECT ${columns.keys.joinToString()} FROM $name ${if (edges.isEmpty()) "" else "WHERE ${edges.joinToString(" AND ")}"} ORDER BY ${key.joinToString()}",
            listOfNotNull(from, until).map { "${from(it)}" },
        )
    }

    private fun Lines.offered(from: LocalDateTime, until: LocalDateTime, all: Boolean): Map<String, String> {
        val offered = LinkedHashMap<String, String>()
        cut.names(from, until).associateTo(offered) { "$name/$it" to EMPTY }
        if (!folder) {
            val recent = cut.names(from, until).mapTo(HashSet()) { "$name/$it" }
            File(files, name).takeIf { it.exists() }?.let { byPart(it.readLines()) }.orEmpty().filterKeys { all || it in recent }.mapValuesTo(offered) { digest(it.value) }
            return offered
        }
        for (day in days()) if (all || day >= from.toLocalDate()) {
            val digests = digests(day)
            // A damaged day is not offered, not even as empty: the server keeps what it has of it.
            if (digests == null) offered.keys.removeAll { it.startsWith("$name/$day") } else offered += digests
        }
        return offered
    }

    /** The digests of a day's hours, or null when it cannot be read; from before where the day is over and its file the same. */
    private fun Lines.digests(day: LocalDate): Map<String, String>? {
        val packed = File(files, "$name/$day$PACKED")
        val over = packed.exists() && !File(files, "$name/$day$PLAIN").exists()
        val state = packed.lastModified() to packed.length()
        settled["$day"]?.takeIf { over && it.first == state }?.let { return it.second }
        return byPart(day(day) ?: return null).mapValues { digest(it.value) }.also { if (over) settled["$day"] = state to it }
    }

    /** Gives the lines of a part, or null when its day cannot be read. A day's parts follow each other, so its file is read once for them all. */
    private fun Lines.reader(): (String) -> List<String>? {
        var read: Pair<LocalDate?, Map<String, List<String>>?>? = null
        return { part ->
            val day = if (folder) LocalDate.parse(part.substringAfter('/').take(10)) else null
            val now = read?.takeIf { it.first == day } ?: (day to (if (day != null) day(day) else File(files, name).takeIf { it.exists() }?.readLines().orEmpty())?.let { byPart(it) }).also { read = it }
            now.second?.let { it[part].orEmpty() }
        }
    }

    /** By the part each line is in, in the order of the file. A line with no time was cut off by a stop, or is being written. */
    private fun Lines.byPart(lines: List<String>): Map<String, List<String>> =
        lines.mapNotNull { line -> time(line)?.let { part(it) to line } }.groupBy({ it.first }, { it.second })

    private fun Lines.days(): List<LocalDate> = File(files, name).list().orEmpty()
        .mapNotNull { file -> listOf(PLAIN, PACKED).firstOrNull(file::endsWith)?.let { runCatching { LocalDate.parse(file.removeSuffix(it)) }.getOrNull() } }.distinct().sorted()

    /**
     * A day's lines, which can be in both files: `DecisionRecord` compresses a day once it is over, and deletes the plain file last. None when there
     * is no file, and null when what there is cannot be read, as of a day cut short by a full disk.
     */
    private fun Lines.day(day: LocalDate): List<String>? {
        val lines = LinkedHashSet<String>()
        // The plain one first: gone by the time it is read, its lines are in the other.
        val plain = File(files, "$name/$day$PLAIN")
        val was = plain.exists()
        val read = if (was) runCatching { plain.readLines() }.getOrNull() else null
        val packed = File(files, "$name/$day$PACKED")
        if (packed.exists()) {
            try {
                GZIPInputStream(packed.inputStream()).bufferedReader().useLines { all -> lines += all }
            } catch (e: IOException) {
                if (read == null) return null
            }
        } else if (was && read == null) return null
        return (lines + read.orEmpty()).filter { it.isNotEmpty() }
    }

    private companion object {
        /** The days that every pass covers, of which one is still to come. */
        const val RECENT = 4L

        /** About how many characters go in one request. */
        const val BATCH = 1_000_000

        /** What the pump and the sensor record. */
        val RECORDED = setOf("cgm_readings", "bolus_events", "basal_events", "iob_events", "pump_events")

        val EMPTY = digest(emptyList())
        const val PLAIN = ".jsonl"
        const val PACKED = ".jsonl.gz"
    }
}
