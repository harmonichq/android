package com.harmonichq.sync

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.security.MessageDigest
import java.time.Instant

/** The digest by which the phone and the server tell whether they have the same part, of its lines as they are sent. */
fun digest(lines: List<String>): String {
    val sha = MessageDigest.getInstance("SHA-256")
    for (line in lines) {
        sha.update(line.toByteArray())
        sha.update('\n'.code.toByte())
    }
    return sha.digest().joinToString("") { "%02x".format(it) }
}

/** A row of a table as a line: its values in the table's order of columns. A fraction always has a point or an exponent, and a whole number never. */
fun line(row: List<Any?>): String = JsonArray().apply {
    row.forEach {
        add(
            when (it) {
                null -> JsonNull.INSTANCE
                is Number -> JsonPrimitive(it)
                else -> JsonPrimitive(it as String)
            }
        )
    }
}.toString()

/** The row that [line] is of [table]. It throws on what is none. */
fun row(table: Table, line: String): List<Any?> = JsonParser.parseString(line).asJsonArray.map { value ->
    when {
        value.isJsonNull -> null
        value.asJsonPrimitive.isString -> value.asString
        value.asJsonPrimitive.isNumber -> value.asString.let { if (it.any { c -> c in ".eE" }) it.toDouble() else it.toLong() }
        else -> throw IllegalArgumentException("no value of a row")
    }
}.also { require(it.size == table.columns.size) { "not as many values as ${table.name} has columns" } }

/** When [line] of one of [FILES] was: `at`, an ISO time, in a decision, and else `t`, in epoch ms. Null for a line that a stop cut off. */
fun time(line: String): Instant? = runCatching {
    JsonParser.parseString(line).asJsonObject.let { o -> o["at"]?.let { Instant.parse(it.asString) } ?: Instant.ofEpochMilli(o["t"].asLong) }
}.getOrNull()
