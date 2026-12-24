package com.harmonichq.analysis.compare

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.harmonichq.analysis.basal.basalAnswers
import com.harmonichq.analysis.carbratio.carbratioAnswers
import com.harmonichq.analysis.changes.changesAnswers
import com.harmonichq.analysis.detectors.detectorsAnswers
import com.harmonichq.analysis.estimates.estimatesAnswers
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.rowsAnswers
import com.harmonichq.analysis.rules.rulesAnswers
import java.io.File
import java.sql.DriverManager

/**
 * What a part of the analysis makes of a history: a part that no answer the app reads shows by itself. Python's half is
 * `<name>_answers.py`. All that it gives is compared, and must be identical, but at the places that are
 * [near]: numbers can differ there in their last digits, as the maths libraries of the two do.
 */
class Piece(val name: String, val near: (place: String) -> Boolean = { false }, val work: (Rows) -> Map<String, Any?>)

/** The same as `PIECES` in `engine_answers.py`. */
val PIECES: List<Piece> = listOf(
    Piece("rows") { rowsAnswers(History(it)) },
    Piece("rules", near = { true }) { rulesAnswers(History(it)) },
    Piece("estimates", near = { it == "estimates.lows[][]" }) { estimatesAnswers(History(it)) },
    Piece("carbratio", near = { it == "carbratio.from_glucose[]" }) { carbratioAnswers(History(it)) },
    Piece("basal") { basalAnswers(History(it)) },
    Piece("changes", near = { it.endsWith(".from") || it.endsWith(".to") }) { changesAnswers(it) },
    Piece("detectors", near = { true }) { detectorsAnswers(History(it)) },
)

/** Compares each piece's answers with Python's, and [say]s where they differ: the place, never a value. */
fun comparePieces(python: PythonAnswers, pieces: List<Piece> = PIECES, say: (String) -> Unit): Outcome {
    var different = false
    for (piece in pieces) {
        val compared = PieceComparison(piece.near)
        try {
            DriverManager.getConnection("jdbc:sqlite:${python.store.path}").use { db ->
                compared.walk(piece.name, python.piece(piece.name), piece.work(db.rows()))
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

private class PieceComparison(private val near: (place: String) -> Boolean) {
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
                if (!same(python, kotlin, near(place))) note(place)
            }
        }
    }

    private fun note(place: String) {
        differences.merge(place, 1, Int::plus)
    }

    private fun same(python: JsonElement?, kotlin: Any?, near: Boolean): Boolean = when {
        kotlin == null -> python != null && python.isJsonNull
        python !is JsonPrimitive -> false
        kotlin is Number -> python.isNumber && same(python.asDouble, kotlin.toDouble(), near)
        kotlin is Boolean -> python.isBoolean && python.asBoolean == kotlin
        else -> python.isString && python.asString == kotlin
    }
}

/** The message of an error can hold a value, so only the kind and where it came from are said. */
internal fun whereItFailed(e: Exception) =
    "${e.javaClass.simpleName} in Kotlin, at ${e.stackTrace.take(4).joinToString(" < ") { "${it.fileName}:${it.lineNumber}" }}"
