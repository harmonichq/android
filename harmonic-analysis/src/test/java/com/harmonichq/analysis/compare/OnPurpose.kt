package com.harmonichq.analysis.compare

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlin.math.abs

/**
 * Where Kotlin differs from Python on purpose in the made-up history, one by one (`docs/adr/adr-347-stacked-corrections.md`).
 * Each is held to what is said of it here and is then taken back to Python's, so that the comparison finds any other.
 */
class OnPurpose(
    private val joined: List<Joined> = JOINED,
    /** Rows of `detectors.*.stacked` that Python puts no low down to: by glucose, which, and Kotlin's row: the pair, and when the low was lowest. */
    private val stacked: List<Triple<String, Int, List<Any?>>> = STACKED,
) {
    /** A low that Python has in an episode of its own and Kotlin in the one before: in which [lists] of `causes`, and when Kotlin's ends and how severe it is. */
    class Joined(val lists: List<String>, val low: String, val end: String, val severity: Double)

    /** What [piece] works out, with what is named here as [python] has it. Fails where one is not as it is named. */
    fun takenBack(piece: Piece, python: PythonAnswers) = Piece(piece.name, piece.near) { store ->
        val worked = piece.work(store)
        when (piece.name) {
            "causes" -> worked.mapValues { (list, all) -> apart(list, all, python.piece("causes")[list]) }
            "detectors" -> worked.mapValues { (glucose, all) -> withoutLows(glucose, all, python.piece("detectors")[glucose]) }
            else -> worked
        }
    }

    private fun apart(list: String, all: Any?, python: JsonElement): Any? {
        val lows = joined.filter { list in it.lists }
        if (lows.isEmpty()) return all
        val was = python.asJsonArray.map { plain(it) as Map<*, *> }
        val now = (all as List<*>).map { it as Map<*, *> }.toMutableList()
        for (at in lows) {
            val second = was.indexOfFirst { episode -> episode.happenings().first().let { it[0] == "low" && it[1].toString().startsWith(at.low) } }
            val both = was.subList(second - 1, second + 1)
            val one = now.indexOfFirst { it.happenings() == both.flatMap { episode -> episode.happenings() } }
            check(one >= 0) { "a low is not in the episode before" }
            // It is judged as the two were, and has the first one's cause.
            for (part in listOf("happenings", "judgements", "explained")) check(plain(now[one][part]) == both.flatMap { it[part] as List<*> }) { "an episode has other $part" }
            for (part in listOf("driver", "claims")) check(plain(now[one][part]) == both[0][part] && both[1][part] == null) { "an episode has another $part" }
            val (start, end) = (now[one]["span"] as List<*>).map { it.toString() }
            check(start == (both[0]["span"] as List<*>)[0] && end.startsWith(at.end)) { "an episode has another span" }
            check(abs(now[one]["severity"] as Double - at.severity) < 0.001) { "an episode has another severity" }
            now.removeAt(one)
            now.addAll(one, both)
        }
        return now
    }

    private fun Map<*, *>.happenings() = (this["happenings"] as List<*>).map { it as List<*> }

    private fun withoutLows(glucose: String, all: Any?, python: JsonElement): Any? {
        val rows = stacked.filter { it.first == glucose }
        if (rows.isEmpty()) return all
        val judged = (all as Map<*, *>)
        val now = (judged["stacked"] as List<*>).toMutableList()
        for ((_, row, given) in rows) {
            check((plain(now[row]) as List<*>).let { it.dropLast(1) == given.dropLast(1) && it.last().toString().startsWith(given.last().toString()) }) { "another pair brought on the low" }
            now[row] = plain(python.asJsonObject["stacked"].asJsonArray[row]).also { check((it as List<*>)[0] != null) { "Python has it too" } }
        }
        return judged + ("stacked" to now)
    }

    /** Gson's as the pieces have theirs. */
    private fun plain(one: Any?): Any? = when {
        one is JsonObject -> one.entrySet().associate { (key, value) -> key to plain(value) }
        one is JsonArray -> one.map(::plain)
        one !is JsonElement -> if (one is Number) one.toDouble() else if (one is List<*>) one.map(::plain) else one
        one.isJsonNull -> null
        one.asJsonPrimitive.isNumber -> one.asDouble
        one.asJsonPrimitive.isBoolean -> one.asBoolean
        else -> one.asString
    }

    private companion object {
        private fun lists(glucose: Int) = listOf("$glucose given", "$glucose given_wide", "$glucose ways")

        /** A meal came before the rebound got to 160, or nothing was eaten for the low, so it was not treated with too much. */
        val JOINED = listOf(
            Joined(lists(0), "2026-10-31 18:45", "2026-10-31 18:51", 2893.45),
            Joined(lists(0), "2026-11-04 17:25", "2026-11-04 19:25", 11111.85),
            Joined(lists(0), "2026-11-13 11:40", "2026-11-13 12:03", 3748.133),
            Joined(lists(0), "2026-11-21 11:30", "2026-11-21 11:33", 1213.275),
            Joined(lists(0), "2026-11-28 10:10", "2026-11-28 11:25", 674.575),
            Joined(lists(0), "2026-12-02 17:50", "2026-12-02 18:16", 1746.625),
            Joined(lists(0), "2026-12-11 07:15", "2026-12-11 07:21", 1184.175),
            Joined(lists(0), "2026-12-12 17:55", "2026-12-12 17:57", 1296.3),
            Joined(lists(-45), "2026-11-02 16:00", "2026-11-02 16:05", 4503.55),
            Joined(lists(-45), "2026-11-29 11:40", "2026-11-29 13:21", 150.0),
            Joined(lists(-45), "2026-12-10 12:00", "2026-12-10 12:04", 239.775),
            Joined(lists(-45), "2026-12-13 18:15", "2026-12-13 18:47", 1874.925),
            Joined(listOf("0 ways"), "2026-11-19 02:00", "2026-11-19 02:17", 1680.642),
            Joined(listOf("-45 ways"), "2026-11-14 02:00", "2026-11-14 02:25", 12495.175),
        )

        /** A low just before explains the last pair, and the pair before it brought on that low. */
        val STACKED = listOf(
            Triple("-45", 46, listOf(null, 21000823.0, 21000843.0, "2026-12-10 12:00")),
            Triple("-45", 47, listOf(null, 21000823.0, 21000843.0, "2026-12-10 12:00")),
        )
    }
}
