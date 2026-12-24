package com.harmonichq.data

import com.harmonichq.data.store.StoreFile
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
        var decisions = 0L
        val asked = mutableListOf<String>()
        override fun rows(sql: String, args: List<String>): List<List<Any?>> {
            asked += sql
            return when {
                "input_data_revision" in sql -> listOf(listOf(decisions))
                "revision" in sql -> listOf(listOf(revision))
                "max(" in sql -> listOf(listOf(null, null))
                else -> emptyList()
            }
        }
        override fun close() = Unit
    }

    private fun analysis(store: OpenStore, kept: KeptAnswers) = Analysis({ store }, kept, FinishedDays(kept))

    @Test
    fun overviewIsWorkedOutOnceForEachWriteAndSavedIsTheLast() {
        val store = Empty()
        val kept = File(folder.root, "answers")
        val analysis = analysis(store, KeptAnswers(kept))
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
        val kept = KeptAnswers(File(folder.root, "answers"))
        val analysis = analysis(store, kept)
        fun ask(saved: Boolean) = store.asked.clear().let { analysis.insights(saved) }.let { Triple(it.text != null, it.current, store.asked.any { sql -> "profile_settings" in sql }) }
        assertEquals(Triple(false, false, false), ask(saved = true))
        assertEquals(Triple(true, true, true), ask(saved = false))
        // A reading comes in, and the day is still not over.
        FinishedDays(kept).wrote(StoreFile.Change(store.revision, ++store.revision, past = false))
        assertEquals(Triple(true, true, false), ask(saved = true))
        assertEquals(Triple(true, true, false), ask(saved = false))
        store.decisions++
        assertEquals(Triple(true, false, false), ask(saved = true))
        assertEquals(Triple(true, true, true), ask(saved = false))
        analysis.outdateInsights()
        assertEquals(Triple(true, false, false), ask(saved = true))
        assertEquals(Triple(true, true, true), ask(saved = false))
    }

    @Test
    fun anAnswerThatCannotBeKeptIsStillGiven() {
        val analysis = analysis(Empty(), KeptAnswers(folder.newFile("not a folder")))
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
