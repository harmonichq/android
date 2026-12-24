package com.harmonichq.data.store

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.harmonichq.data.SentBoluses
import com.harmonichq.suggestions.CarbsRequired
import com.harmonichq.suggestions.ForecastSuggestion
import com.harmonichq.suggestions.SuggestionHistory
import com.harmonichq.suggestions.SuggestionLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.zip.GZIPInputStream

/**
 * Kotlin's writer beside the app's Python, by what Python wrote (`feed_stories.py`): after each call every table must be the same,
 * as must the number of rows and the dates it says it changed. Everything here is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class StoreWriterTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `every table is as Python leaves it, after every write`() {
        val calls = HashMap<String, Int>()
        forEachStory { n, story ->
            val file = store(n, story)
            val expected = Tables().apply { take(story["before"]) }
            story.steps.forEachIndexed { i, step ->
                val changed = expected.take(step["left"])
                val written = StoreWriter.open(file).use { it.call(step) }
                assertSame("story $n, step $i, ${step.name}", expected, read(file))
                // Python does not count what a capture of the settings let it fill in.
                if (step.name == "record_settings") assertTrue("rows of story $n, step $i", written.rows!! >= step["rows"].asInt)
                else assertEquals("rows of story $n, step $i, ${step.name}", value(step["rows"]), written.rows?.toLong())
                assertEquals("dates of story $n, step $i, ${step.name}", step["dates"].asJsonArray.map { it.asString }.toSet(), written.dates)
                if (changed.isNotEmpty()) calls.merge(step.name, 1, Int::plus)
            }
        }
        for (name in listOf("record_pump_history", "record_glucose", "record_settings", "fill_boluses", "repair_boluses", "forget_glucose",
            "log_carbs", "log_watch_carbs", "change_carbs", "take_out_carbs", "answer_prompt")) assertTrue("$name wrote $calls", (calls[name] ?: 0) >= 5)
    }

    @Test
    fun `a write cut off anywhere leaves the history as it was, and the next one finishes it`() {
        var cut = 0
        forEachStory { n, story ->
            if (n % 5 != 0) return@forEachStory
            val file = store(n, story)
            val expected = Tables().apply { take(story["before"]) }
            for ((i, step) in story.steps.withIndex()) {
                StoreWriter.open(file).use { } // so that a new store has its tables
                val was = read(file)
                // The first change of each table it writes to fails, one table after another.
                expected.take(step["left"])
                for (table in was.keys.filter { expected.getValue(it).rows != was.getValue(it).rows }) {
                    onAndroid(file) { db ->
                        for (what in listOf("INSERT", "UPDATE", "DELETE")) db.execSQL("CREATE TRIGGER cut_$what AFTER $what ON $table BEGIN SELECT RAISE(ABORT, 'cut'); END")
                    }
                    StoreWriter.open(file).use { writer -> assertThrows("story $n, step $i, $table", Exception::class.java) { writer.call(step) } }
                    onAndroid(file) { db -> for (what in listOf("INSERT", "UPDATE", "DELETE")) db.execSQL("DROP TRIGGER cut_$what") }
                    assertSame("story $n, step $i, cut at $table", was, read(file))
                    cut++
                }
                StoreWriter.open(file).use { it.call(step) }
            }
            assertSame("story $n", expected, read(file))
        }
        assertTrue("$cut writes cut off", cut > 200)
    }

    @Test
    fun `suggestions and Python's answers are as from Python's own store, and Python goes on writing`() {
        val done = HashSet<String>()
        forEachStory { _, story ->
            val name = story["name"].asString
            val python = File(stories, "$name.sqlite").takeIf(File::exists)?.copyTo(folder.newFile("python-$name.sqlite"), overwrite = true) ?: return@forEachStory
            val kotlin = File(folder.root, "kotlin-$name.sqlite")
            File(stories, "$name-before.sqlite").takeIf(File::exists)?.copyTo(kotlin)
            for (step in story.steps) StoreWriter.open(kotlin).use { it.call(step) }
            val (own, same) = listOf(kotlin, python).map(::suggestions)
            assertEquals(same, own)
            assertTrue("$name: $own", own.any { "Amount(" in it } && own.any { "Needed(" in it } && own.size > 300)
            val goOn = ProcessBuilder(System.getProperty("harmonic.testPython"), "-m", "feed_stories", kotlin.path, python.path).redirectErrorStream(true)
            goOn.environment() += "PYTHONPATH" to System.getProperty("harmonic.testPythonPath")
            val run = goOn.start()
            val said = run.inputStream.bufferedReader().readText()
            assertEquals("$name: $said", 0, run.waitFor())
            done += name
        }
        assertEquals(setOf("new", "long"), done)
    }

    /** What the rules say after each reading of the last days. */
    private fun suggestions(file: File): List<String> = StoreFile.open(file).use { store ->
        val rows = SuggestionHistory.Store { sql, args -> store.rows(sql, *args.toTypedArray()) }
        fun moment(t: Any?) = LocalDateTime.parse((t as String).replace(' ', 'T')).toInstant(ZoneOffset.UTC)
        val to = moment(store.rows("SELECT max(t) FROM cgm_readings").single()[0])
        val history = SuggestionHistory.read(rows, ZoneOffset.UTC, to - Duration.ofDays(2), to)
        generateSequence(to) { it - Duration.ofMinutes(5) }.takeWhile { it > to - Duration.ofDays(2) }.mapNotNull { now ->
            history.inputsAt(now, SuggestionLimits(10.0, 120))?.let { inputs -> "$now $inputs ${CarbsRequired.at(inputs)} ${ForecastSuggestion.at(inputs, 0.0, false)}" }
        }.toList()
    }

    @Test
    fun `a file it cannot write is refused and stays as it is`() {
        val damaged = folder.newFile().apply { writeText("not a database, but longer than its header is: ".repeat(200)) }
        val other = folder.newFile().also { file -> file.delete(); onAndroid(file) { it.execSQL("CREATE TABLE notes (t TEXT)"); it.version = 2 } }
        val bytes = damaged.readBytes()
        for (file in listOf(damaged, other)) assertThrows(Exception::class.java) { StoreWriter.open(file) }
        assertTrue(damaged.readBytes().contentEquals(bytes))
        onAndroid(other) { assertEquals(2, it.version) }
    }

    // --- Stories ---

    private val stories = File(System.getProperty("harmonic.feedStories")!!)

    private class Table(val sql: String, val rows: MutableSet<List<Any?>>)

    /** Every table and index by its name, an index without rows. */
    private class Tables : LinkedHashMap<String, Table>()

    /** Makes the changes that Python made; returns the tables whose rows changed. */
    private fun Tables.take(changes: JsonElement): List<String> = changes.asJsonObject.entrySet().mapNotNull { (name, json) ->
        val change = json.asJsonObject
        val table = Table(change["sql"].asString, this[name]?.rows ?: HashSet())
        table.rows.removeAll(rows(change["gone"]).toSet())
        table.rows.addAll(rows(change["new"]))
        put(name, table)
        name.takeIf { change["gone"].asJsonArray.size() + change["new"].asJsonArray.size() > 0 }
    }

    private val JsonObject.steps get() = getAsJsonArray("steps").map { it.asJsonObject }
    private val JsonObject.name get() = get("call").asString

    private fun rows(json: JsonElement) = json.asJsonArray.map { row -> row.asJsonArray.map(::value) }

    private fun value(json: JsonElement): Any? = when {
        json.isJsonNull -> null
        json.asJsonPrimitive.isNumber -> json.asString.let { it.toLongOrNull() ?: it.toDouble() }
        json.asJsonPrimitive.isBoolean -> json.asBoolean
        else -> json.asString
    }

    private fun forEachStory(run: (Int, JsonObject) -> Unit) {
        GZIPInputStream(File(stories, "stories.jsonl.gz").inputStream()).bufferedReader().useLines { lines ->
            lines.forEachIndexed { n, line ->
                val story = JsonParser.parseString(line).asJsonObject
                val records = story.getAsJsonArray("records")
                for (step in story.steps) step.getAsJsonObject("given").run {
                    getAsJsonArray("records_json")?.let { numbers -> add("records_json", JsonArray().apply { numbers.forEach { add(records[it.asInt]) } }) }
                }
                run(n, story)
            }
        }
    }

    /** The store a [story] begins with; none, where it begins with none. */
    private fun store(n: Int, story: JsonObject): File = File(folder.root, "$n.sqlite").also { file ->
        val tables = Tables().apply { take(story["before"]) }
        if (tables.isNotEmpty()) onAndroid(file) { db ->
            db.beginTransaction()
            for (table in tables.values) db.execSQL(table.sql)
            for ((name, table) in tables) for (row in table.rows) db.execSQL("INSERT INTO $name VALUES (${row.joinToString { "?" }})", row.toTypedArray())
            db.version = 393
            db.setTransactionSuccessful()
            db.endTransaction()
        }
    }

    /** What a call answers in Python; the dates only of a write that says which it changed. */
    private class Done(val rows: Int?, val dates: Set<String>)

    private fun StoreWriter.call(step: JsonObject): Done {
        val given = step.getAsJsonObject("given")
        fun events() = given.getAsJsonArray("records_json").map { e -> e.asJsonObject.entrySet().associate { (k, v) -> k to value(v) } }
        fun zones() = given.getAsJsonArray("zones_json").map { it.asJsonArray }.map { Instant.ofEpochSecond(it[0].asLong) to ZoneOffset.ofTotalSeconds(it[1].asInt) }
        fun sent() = given.getAsJsonArray("sent_json").map { it.asJsonObject }.map { s ->
            fun whole(field: String) = (value(s[field]) as Long?)?.toInt()
            SentBoluses.Sent(s["t"].asLong, whole("hundredths")!!, whole("carbs")!!, whole("worked"), whole("forCarbs"), whole("taken"))
        }
        fun text(field: String) = value(given[field]) as String?
        fun now() = LocalDateTime.parse(given["now"].asString)
        fun Any?.done() = Done((this as? Boolean)?.let { if (it) 1 else 0 } ?: (this as? Number)?.toInt(), emptySet())
        fun StoreWriter.Written.done() = Done(rows, dates)
        return when (step.name) {
            "record_pump_history" -> pumpHistory(events(), zones(), sent()).done()
            "repair_boluses" -> repairBoluses(events()).done()
            "fill_boluses" -> fillBoluses(events(), sent(), given["others"].asBoolean).done()
            "record_glucose" -> glucose(given.getAsJsonArray("readings_json").map { it.asJsonObject }.map { r ->
                StoreWriter.PhoneReading(r["t"].asString, (value(r["mgdl"]) as Long?)?.toInt(), r["moment"]?.let(::value) as Long?)
            }, zones()).done()
            "record_settings" -> settings(given["settings_json"].toString(), now()).done()
            "forget_glucose" -> forgetGlucose(given.getAsJsonArray("times_json").map { it.asString }).done()
            "log_carbs" -> logCarbs(text("wall_time")!!, given["grams"].asDouble, text("note"), value(given["moment"]) as Long?, zones(), now()).done()
            "log_watch_carbs" -> logWatchCarbs(given.getAsJsonArray("entries_json").map { it.asJsonArray.toList() }.map { (id, t, grams, moment) ->
                StoreWriter.WatchCarbs(id.asString, t.asString, grams.asDouble, moment.asLong)
            }, zones(), now()).done()
            "change_carbs" -> changeCarbs(given["entry"].asLong, given["grams"].asDouble).done()
            "take_out_carbs" -> takeOutCarbs(given["entry"].asLong).done()
            "answer_prompt" -> answer(text("detector")!!, text("anchor_t")!!, text("answer")!!, (value(given["grams"]) as Number?)?.toDouble(), now()).run { Done(null, emptySet()) }
            else -> error(step.name)
        }
    }

    // --- Tables ---

    private fun onAndroid(file: File, run: (SQLiteDatabase) -> Unit) =
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use(run)

    private fun read(file: File): Tables = StoreFile.open(file).use { store ->
        store.rows("SELECT name, sql FROM sqlite_master WHERE sql IS NOT NULL ORDER BY name").associateTo(Tables()) { (name, sql) ->
            name as String to Table(sql as String, if (sql.startsWith("CREATE TABLE")) store.rows("SELECT * FROM $name").toHashSet() else HashSet())
        }
    }

    private fun assertSame(where: String, expected: Tables, found: Tables) {
        assertEquals("tables, $where", expected.keys.toSortedSet(), found.keys.toSortedSet())
        for ((name, table) in expected) {
            assertEquals("$name's columns, $where", plain(table.sql), plain(found.getValue(name).sql))
            val (python, kotlin) = listOf(table, found.getValue(name)).map { t -> t.rows.mapTo(HashSet()) { comparable(name, it) } }
            // Only the rows that differ, so that a failure can be read.
            assertEquals("$name, $where", (python - kotlin).take(3), (kotlin - python).take(3))
        }
    }

    /** A watched change's record is JSON whose fields Python writes in no fixed order. */
    private fun comparable(table: String, row: List<Any?>): List<Any?> = if (table == "follow_up_records") row.dropLast(1) + JsonParser.parseString(row.last() as String) else row

    /** How a table was made, without the engine's comments and spacing. */
    private fun plain(sql: String) = sql.replace(Regex("--[^\n]*"), "").replace(Regex("\\s+"), "")
}
