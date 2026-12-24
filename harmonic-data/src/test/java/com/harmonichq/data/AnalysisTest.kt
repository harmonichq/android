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

    /** A store with nothing in it, whose [revision] a write moves on. */
    private class Empty : OpenStore {
        var revision = 7L
        val asked = mutableListOf<String>()
        override fun rows(sql: String, args: List<String>): List<List<Any?>> {
            asked += sql
            return when {
                "revision" in sql -> listOf(listOf(revision))
                "max(" in sql -> listOf(listOf(null, null))
                else -> emptyList()
            }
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
    fun insightsIsWorkedOutOnceForEachDayAndDecisionAndStaysWhenOutdated() {
        val store = Empty()
        val analysis = Analysis({ store }, KeptAnswers(File(folder.root, "answers")))
        fun ask(state: String, saved: Boolean) = store.asked.clear().let { analysis.insights(state, saved) }.let { Triple(it.text != null, it.current, store.asked.isNotEmpty()) }
        assertEquals(Triple(false, false, false), ask("monday", saved = true))
        assertEquals(Triple(true, true, true), ask("monday", saved = false))
        // A reading comes in, and Monday is still not over.
        store.revision++
        assertEquals(Triple(true, true, false), ask("monday", saved = true))
        assertEquals(Triple(true, true, false), ask("monday", saved = false))
        assertEquals(Triple(true, false, false), ask("tuesday", saved = true))
        assertEquals(Triple(true, true, true), ask("tuesday", saved = false))
        analysis.outdateInsights()
        assertEquals(Triple(true, false, false), ask("tuesday", saved = true))
        assertEquals(Triple(true, true, true), ask("tuesday", saved = false))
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
