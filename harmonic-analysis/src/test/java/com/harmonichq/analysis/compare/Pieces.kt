package com.harmonichq.analysis.compare

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.rowsAnswers
import java.io.File
import java.sql.DriverManager
import kotlin.math.abs

/**
 * What a part of the analysis makes of a history: a part that no answer the app reads shows by itself. Python's half is
 * `<name>_answers.py`, and all that it gives is compared.
 */
class Piece(val name: String, val work: (History) -> Map<String, Any?>)

/** The same as `PIECES` in `engine_answers.py`. */
val PIECES: List<Piece> = listOf(Piece("rows", ::rowsAnswers))

/** Compares each piece's answers with Python's, and [say]s where they differ: the place, never a value. */
fun comparePieces(python: PythonAnswers, pieces: List<Piece> = PIECES, say: (String) -> Unit): Outcome {
    var different = false
    for (piece in pieces) {
        val compared = PieceComparison()
        try {
            DriverManager.getConnection("jdbc:sqlite:${python.store.path}").use { db ->
                compared.walk(piece.name, python.piece(piece.name), piece.work(History(db.rows())))
            }
        } catch (e: Exception) {
            different = true
            say("  ${piece.name}: ${whereItFailed(e)}")
            continue
        }
        compared.differences.forEach { (place, times) -> say("  $place: $times differ") }
        say("  ${piece.name}: ${compared.values} values compared, ${compared.differences.values.sum()} different")
        different = different || compared.differences.isNotEmpty()
    }
    return if (different) Outcome.DIFFERENT else Outcome.SAME
}

private fun java.sql.Connection.rows() = Rows { sql, args ->
    prepareStatement(sql).use { statement ->
        args.forEachIndexed { i, arg -> statement.setString(i + 1, arg) }
        statement.executeQuery().use { found ->
            val columns = found.metaData.columnCount
            buildList { while (found.next()) add((1..columns).map { n -> found.getObject(n).let { if (it is Int) it.toLong() else it } }) }
        }
    }
}

private class PieceComparison {
    val differences = sortedMapOf<String, Int>()
    var values = 0
        private set

    fun walk(place: String, python: JsonElement?, kotlin: Any?) {
        when {
            kotlin is Map<*, *> && python is JsonObject -> {
                if (kotlin.keys != python.keySet()) note("$place (which ones)")
                kotlin.forEach { (key, one) -> if (python.has(key as String)) walk("$place.$key", python[key], one) }
            }
            kotlin is List<*> && python is JsonArray ->
                if (kotlin.size != python.size()) note("$place (how many)") else kotlin.forEachIndexed { i, one -> walk("$place[]", python[i], one) }
            else -> {
                values++
                if (!same(python, kotlin)) note(place)
            }
        }
    }

    private fun note(place: String) {
        differences.merge(place, 1, Int::plus)
    }

    private fun same(python: JsonElement?, kotlin: Any?): Boolean = when {
        kotlin == null -> python != null && python.isJsonNull
        python !is JsonPrimitive -> false
        kotlin is Number -> python.isNumber && near(python.asDouble, kotlin.toDouble())
        kotlin is Boolean -> python.isBoolean && python.asBoolean == kotlin
        else -> python.isString && python.asString == kotlin
    }

    /** Whole numbers are the same or are not. Others may differ as an unrounded field of the app's may. */
    private fun near(python: Double, kotlin: Double) =
        python == kotlin || python % 1.0 != 0.0 && kotlin % 1.0 != 0.0 && abs(python - kotlin) <= Fields.ALLOWANCE * abs(python)
}

/** The message of an error can hold a value, so only the kind and where it came from are said. */
internal fun whereItFailed(e: Exception) =
    "${e.javaClass.simpleName} in Kotlin, at ${e.stackTrace.take(4).joinToString(" < ") { "${it.fileName}:${it.lineNumber}" }}"
