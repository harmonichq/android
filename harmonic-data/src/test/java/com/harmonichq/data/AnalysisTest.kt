package com.harmonichq.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Overview's answer, of the synthetic database. */
internal fun wholeOverview() = JSONObject(File(System.getProperty("harmonic.engineAnswers") ?: error("run through Gradle"), "overview.json").readText())

/** The answers that Kotlin works out, beside Python's and kept for the next start. */
class AnalysisTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun overviewHasBothInEachWindowAndIsCurrentOnlyWithBoth() {
        fun both(python: Boolean, kotlin: Boolean, cards: String? = """{"14": {"insulin": 4}, "30": {"insulin": 5}, "90": {"insulin": 6}}""") = JSONObject(Analysis.withCards(
            """{"answer": {"14": {"outcomes": 1}, "30": null, "90": {"outcomes": 3}}, "current": $python}""",
            Analysis.Reply(cards, kotlin),
        ))
        assertEquals(listOf(true, false, false), listOf(both(true, true), both(true, false), both(false, true)).map { it.getBoolean("current") })
        val windows = both(true, true).getJSONObject("answer")
        assertEquals(listOf(1 to 4, null, 3 to 6), listOf("14", "30", "90").map { days -> windows.optJSONObject(days)?.run { getInt("outcomes") to getInt("insulin") } })
        val none = both(true, false, cards = null)
        assertEquals(false to 0, none.getBoolean("current") to EngineJson.overview(none.getJSONObject("answer")).size)
    }

    @Test
    fun aDayHasNoAnswerUntilItHasFindings() {
        val none = """{"answer": null, "current": false}"""
        assertEquals(none, Analysis.withChart(none) { error("read") })
        // Findings kept by an earlier version have its own chart beside them, which is not used.
        val kept = """{"answer": {"timeline": "old", "findings": [1]}, "current": false}"""
        val day = JSONObject(Analysis.withChart(kept) { """{"timeline": "new"}""" })
        assertEquals("new" to 1, day.getJSONObject("answer").run { getString("timeline") to getJSONArray("findings").length() })
        assertEquals(false, day.getBoolean("current"))
    }

    /** A store with no reading, whose [revision] a write moves on. */
    private class Empty : OpenStore {
        var revision = 7L
        val asked = mutableListOf<String>()
        override fun rows(sql: String, args: List<String>): List<List<Any?>> {
            asked += sql
            return if ("revision" in sql) listOf(listOf(revision)) else listOf(listOf(null, null))
        }
        override fun close() = Unit
    }

    @Test
    fun overviewIsWorkedOutOnceForEachWriteAndSavedIsTheLast() {
        val store = Empty()
        val kept = File(folder.root, "answers")
        val analysis = Analysis({ store }, KeptAnswers(kept))
        fun ask(saved: Boolean) = store.asked.clear().let { analysis.overview(saved) }.let { it.current to (store.asked.size > 1) }
        // The first start after an update has none, and what is worked out waits its turn.
        assertEquals(false to false, ask(saved = true))
        assertNull(analysis.overview(saved = true).text)
        assertEquals(true to true, ask(saved = false))
        assertEquals(true to false, ask(saved = true))
        store.revision++
        assertEquals(false to false, ask(saved = true))
        assertEquals(true to true, ask(saved = false))
        assertEquals(true to false, ask(saved = true))
        // One from an app that worked it out another way.
        KeptAnswers(kept).write("overview", "0 ${store.revision}", "{}")
        assertEquals(false to false, ask(saved = true))
        assertEquals(true to true, ask(saved = false))
        assertEquals(setOf("14", "30", "90"), JSONObject(analysis.overview(true).text!!).keys().asSequence().toSet())
    }

    @Test
    fun anAnswerThatCannotBeKeptIsStillGiven() {
        val analysis = Analysis({ Empty() }, KeptAnswers(folder.newFile("not a folder")))
        assertEquals(true, analysis.overview(false).current)
    }

    @Test
    fun anAnswerIsKeptUntilTheNext() {
        val kept = KeptAnswers(File(folder.root, "answers"))
        assertNull(kept.read("meal-size"))
        kept.write("meal-size", "1 revision 7", "{\"é\":1}")
        kept.write("meal-size", "1 revision 8", "{\"é\":2}")
        assertEquals("1 revision 8" to "{\"é\":2}", kept.read("meal-size")!!.let { it.of to it.text })
        assertEquals(listOf("meal-size"), File(folder.root, "answers").list()!!.toList())
        // One cut short is none.
        File(folder.root, "answers/meal-size").apply { writeBytes(readBytes().copyOf(20)) }
        assertNull(kept.read("meal-size"))
    }
}
