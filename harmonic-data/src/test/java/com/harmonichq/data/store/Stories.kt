package com.harmonichq.data.store

import android.database.sqlite.SQLiteDatabase
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.harmonichq.data.SentBoluses
import org.junit.Assert.assertEquals
import java.io.File
import java.io.InputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.zip.GZIPInputStream

/** One table or index: how it was made, and its rows. */
internal class Table(val sql: String, val rows: MutableSet<List<Any?>>)

/** Every table and index by its name, an index without rows. */
internal class Tables : LinkedHashMap<String, Table>()

/** Makes the changes that Python made; returns the tables whose rows changed. */
internal fun Tables.take(changes: JsonElement): List<String> = changes.asJsonObject.entrySet().mapNotNull { (name, json) ->
    val change = json.asJsonObject
    val table = Table(change["sql"].asString, this[name]?.rows ?: HashSet())
    table.rows.removeAll(rows(change["gone"]).toSet())
    table.rows.addAll(rows(change["new"]))
    put(name, table)
    name.takeIf { change["gone"].asJsonArray.size() + change["new"].asJsonArray.size() > 0 }
}

internal val JsonObject.steps get() = getAsJsonArray("steps").map { it.asJsonObject }
internal val JsonObject.name get() = get("call").asString

private fun rows(json: JsonElement) = json.asJsonArray.map { row -> row.asJsonArray.map(::value) }

internal fun value(json: JsonElement): Any? = when {
    json.isJsonNull -> null
    json.asJsonPrimitive.isNumber -> json.asString.let { it.toLongOrNull() ?: it.toDouble() }
    json.asJsonPrimitive.isBoolean -> json.asBoolean
    else -> json.asString
}

/** Each story of `feed_stories.py` in [file], with its number. */
internal fun forEachStory(file: InputStream, run: (Int, JsonObject) -> Unit) {
    GZIPInputStream(file).bufferedReader().useLines { lines ->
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

/** Makes the store in [file] that a [story] begins with; none, where it begins with none. */
internal fun makeStore(file: File, story: JsonObject) {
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
internal class Done(val rows: Int?, val dates: Set<String>)

internal fun StoreWriter.call(step: JsonObject): Done {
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
        "look" -> lookAtChanges(now()).run { Done(null, emptySet()) }
        "done" -> done(text("subject")!!, text("state_token")!!, now()).done()
        "end_trial" -> endWatched(text("trial_id")!!, now()).done()
        "snooze" -> snooze(text("subject")!!, text("state_token")!!, now()).done()
        "restore" -> restore(text("subject")!!).run { Done(null, emptySet()) }
        else -> error(step.name)
    }
}

internal fun onAndroid(file: File, run: (SQLiteDatabase) -> Unit) =
    SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use(run)

internal fun read(file: File): Tables = StoreFile.open(file).use { store ->
    store.rows("SELECT name, sql FROM sqlite_master WHERE sql IS NOT NULL ORDER BY name").associateTo(Tables()) { (name, sql) ->
        name as String to Table(sql as String, if (sql.startsWith("CREATE TABLE")) store.rows("SELECT * FROM $name").toHashSet() else HashSet())
    }
}

internal fun assertSame(where: String, expected: Tables, found: Tables) {
    assertEquals("tables, $where", expected.keys.toSortedSet(), found.keys.toSortedSet())
    for ((name, table) in expected) {
        assertEquals("$name's columns, $where", plain(table.sql), plain(found.getValue(name).sql))
        val (python, kotlin) = listOf(table, found.getValue(name)).map { t -> t.rows.mapTo(HashSet()) { comparable(name, it) } }
        // Only the rows that differ, so that a failure can be read.
        assertEquals("$name, $where", (python - kotlin).take(3), (kotlin - python).take(3))
    }
}

/** The record of a watched change or a suggestion is JSON, whose spacing and order of fields say nothing. */
private fun comparable(table: String, row: List<Any?>): List<Any?> = if (table == "follow_up_records" || table == "plan_history") row.dropLast(1) + JsonParser.parseString(row.last() as String) else row

/** How a table was made, without the engine's comments and spacing. */
private fun plain(sql: String) = sql.replace(Regex("--[^\n]*"), "").replace(Regex("\\s+"), "")
