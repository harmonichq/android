package com.harmonichq.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.zip.GZIPInputStream

/**
 * The fields that Kotlin's answers are compared with Python's in (`app-fields.txt` in `harmonic-analysis`)
 * are the ones this app reads, no more and no fewer. It reads Python's saved answers and notes each field it asks for.
 */
class AppFieldsTest {
    private val saved = File(System.getProperty("harmonic.savedAnswers") ?: error("run through Gradle"))
    private val asked = sortedSetOf<String>()

    @Test
    fun theComparedFieldsAreTheOnesTheAppReads() {
        saved.listFiles { f -> f.isDirectory }!!.forEach { moment ->
            val answers = JSONObject(GZIPInputStream(File(moment, "answers.json.gz").inputStream()).reader().readText()).getJSONObject("answers")
            answers.keys().forEach { name -> read(name, answers.get(name)) }
        }
        val listed = File(saved.parentFile, "app-fields.txt").readLines().map { it.removeSuffix("~").trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        // What holds other fields is asked for on the way to them.
        val fields = asked.filter { one -> one !in KOTLINS_ALONE && (asked + NOT_IN_THE_HISTORY).none { it.startsWith("$one.") || it.startsWith("$one[]") } }
        assertEquals((listed - NOT_IN_THE_HISTORY).joinToString("\n"), fields.joinToString("\n"))
    }

    private fun read(name: String, answer: Any) {
        val kind = name.substringBefore(' ')
        val noted = noted(kind, answer)
        when (kind) {
            "overview" -> EngineJson.overview(noted as JSONObject)
            "status" -> EngineJson.frame(noted as JSONObject)
            "day" -> EngineJson.day(LocalDate.parse(name.substringAfter(' ')), noted as JSONObject)
            "navigator" -> EngineJson.navigator(noted as JSONObject)
            "insights" -> InsightsJson.read(noted as JSONObject)
            else -> error("an answer the app does not read: $kind")
        }
    }

    private fun noted(path: String, value: Any?): Any? {
        asked += path
        return when (value) {
            is JSONObject -> NotedObject(path, value)
            is JSONArray -> NotedArray(path, value)
            else -> value
        }
    }

    private inner class NotedObject(val path: String, val of: JSONObject) : JSONObject() {
        override fun opt(key: String?): Any? = noted("$path.${if (path in BY_NAME) "*" else key}", of.opt(key))
        override fun keys(): MutableIterator<String> = of.keys()
    }

    private inner class NotedArray(val path: String, val of: JSONArray) : JSONArray() {
        override fun opt(index: Int): Any? = noted("$path[]", of.opt(index))
        override fun length() = of.length()
    }

    private companion object {
        /** What is held by a name of the data's rather than a field's: the windows, and the case files. */
        val BY_NAME = setOf("overview", "insights.cases")

        /** What Python never had an answer for: an extended bolus's later part, which it left out (#324), and Day's time in range and what corrected (#368). */
        val KOTLINS_ALONE = setOf("insights.behind", "day.timeline.boluses[].later_mins", "day.timeline.boluses[].running", "day.glucose", "day.timeline.boluses[].corrected")

        /** Fields the app reads of something the made-up history has none of. */
        val NOT_IN_THE_HISTORY = setOf(
            "insights.guidance.candidates[].acknowledgment.state",
            "insights.changes.trials[].ending.outcomes[].key",
            "insights.changes.trials[].ending.outcomes[].state",
        )
    }
}
