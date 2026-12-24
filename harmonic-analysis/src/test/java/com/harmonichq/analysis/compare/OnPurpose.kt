package com.harmonichq.analysis.compare

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

/**
 * Where Kotlin differs from Python on purpose in the made-up history, one by one (`docs/adr/adr-347-stacked-corrections.md`).
 * Each is held to what is said of it here and is then taken back to Python's, so that the comparison finds any other.
 */
class OnPurpose(
    /** Lows that Python has in an episode of their own and Kotlin in the one before: by the lists of `causes`, when each was lowest. */
    private val joined: List<Pair<List<String>, String>> = JOINED,
    /** Corrections that Python puts no low down to: in `detectors.*.stacked`, which, and the pair that Kotlin does. */
    private val stacked: List<Triple<String, Int, List<Long>>> = STACKED,
) {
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
        val lows = joined.filter { list in it.first }.map { it.second }
        if (lows.isEmpty()) return all
        val was = python.asJsonArray.map { plain(it) as Map<*, *> }
        val now = (all as List<*>).map { it as Map<*, *> }.toMutableList()
        for (low in lows) {
            val second = was.indexOfFirst { episode -> episode.happenings().first().let { it[0] == "low" && it[1].toString().startsWith(low) } }
            val both = was.subList(second - 1, second + 1)
            val one = now.indexOfFirst { it.happenings() == both.flatMap { episode -> episode.happenings() } }
            check(one >= 0) { "a low is not in the episode before" }
            check(plain(now[one]["driver"]) == both[0]["driver"] && both[1]["driver"] == null) { "an episode has another cause" }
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
        for ((_, row, pair) in rows) {
            check((now[row] as List<*>).let { it[0] == null && it.subList(1, 3) == pair }) { "another pair brought on the low" }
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
            lists(0) to "2026-10-31 18:45",
            lists(0) to "2026-11-04 17:25",
            lists(0) to "2026-11-13 11:40",
            lists(0) to "2026-11-21 11:30",
            lists(0) to "2026-11-28 10:10",
            lists(0) to "2026-12-02 17:50",
            lists(0) to "2026-12-11 07:15",
            lists(0) to "2026-12-12 17:55",
            lists(-45) to "2026-11-02 16:00",
            lists(-45) to "2026-11-29 11:40",
            lists(-45) to "2026-12-10 12:00",
            lists(-45) to "2026-12-13 18:15",
            listOf("0 ways") to "2026-11-19 02:00",
            listOf("-45 ways") to "2026-11-14 02:00",
        )

        /** A low just before explains the last pair, and the pair before it brought on that low. */
        val STACKED = listOf(
            Triple("-45", 46, listOf(21000823L, 21000843L)),
            Triple("-45", 47, listOf(21000823L, 21000843L)),
        )
    }
}
