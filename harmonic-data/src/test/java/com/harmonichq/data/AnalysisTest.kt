package com.harmonichq.data

import com.harmonichq.ui.overview.MealLine
import com.harmonichq.ui.overview.MealSizeRow
import com.harmonichq.ui.overview.Window
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Python's answer for Overview, of the synthetic database, with a Meal size in it as Kotlin gives one. */
internal fun wholeOverview(): JSONObject {
    val python = File(System.getProperty("harmonic.engineAnswers") ?: error("run through Gradle"), "overview.json").readText()
    return JSONObject(Analysis.withMealSize("""{"answer": $python, "current": true}""", Analysis.Reply(MEAL_SIZE, true))).getJSONObject("answer")
}

private val MEAL_SIZE = """{"horizon_hours":3,"sizes":[
    {"carbs_from":null,"carbs_to":25,"count":0,"climb":{"median":null,"p25":null,"p75":null},"at_3h":{"median":null,"p25":null,"p75":null,"count":0}},
    {"carbs_from":40,"carbs_to":60,"count":31,"climb":{"median":7.0,"p25":4.450000000000003,"p75":9.5},"at_3h":{"median":6.4,"p25":3.2,"p75":9.4,"count":30}}
]}""".let { """{"14":$it,"30":$it,"90":$it}""" }

/** The answers that Kotlin works out, beside Python's and kept for the next start. */
class AnalysisTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun mealSizeIsInEachWindow() {
        val sizes = EngineJson.overview(wholeOverview()).also { assertEquals(Window.entries.toSet(), it.keys) }.getValue(Window.Days30).mealSize
        assertEquals(3, sizes.horizonHours)
        assertEquals(listOf(
            MealSizeRow(null, 25, 0, MealLine(null, null, null), 0, MealLine(null, null, null)),
            MealSizeRow(40, 60, 31, MealLine(7.0, 4.450000000000003, 9.5), 30, MealLine(6.4, 3.2, 9.4)),
        ), sizes.sizes)
    }

    @Test
    fun overviewIsCurrentOnlyWithBoth() {
        fun current(python: Boolean, kotlin: Boolean) =
            JSONObject(Analysis.withMealSize("""{"answer": {"14": {}, "30": null, "90": {}}, "current": $python}""", Analysis.Reply(MEAL_SIZE, kotlin)))
        assertEquals(listOf(true, false, false), listOf(current(true, true), current(true, false), current(false, true)).map { it.getBoolean("current") })
        assertEquals(listOf(false, true, false), listOf("14", "30", "90").map { current(true, true).getJSONObject("answer").isNull(it) })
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
    fun mealSizeIsWorkedOutOnceForEachWriteAndSavedIsTheLast() {
        val store = Empty()
        val kept = File(folder.root, "answers")
        val analysis = Analysis({ store }, KeptAnswers(kept))
        fun ask(saved: Boolean) = store.asked.clear().let { analysis.mealSize(saved) }.let { it.current to (store.asked.size > 1) }
        // The first start after an update has none, and it does not wait for the turn of one.
        assertEquals(true to true, ask(saved = true))
        assertEquals(true to false, ask(saved = false))
        store.revision++
        assertEquals(false to false, ask(saved = true))
        assertEquals(true to true, ask(saved = false))
        assertEquals(true to false, ask(saved = true))
        // One from an app that worked it out another way.
        KeptAnswers(kept).write("meal-size", "0 ${store.revision}", "{}")
        assertEquals(false to false, ask(saved = true))
        assertEquals(true to true, ask(saved = false))
        assertEquals(setOf("14", "30", "90"), JSONObject(analysis.mealSize(true).text).keys().asSequence().toSet())
    }

    @Test
    fun anAnswerThatCannotBeKeptIsStillGiven() {
        val analysis = Analysis({ Empty() }, KeptAnswers(folder.newFile("not a folder")))
        assertEquals(true, analysis.mealSize(false).current)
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
