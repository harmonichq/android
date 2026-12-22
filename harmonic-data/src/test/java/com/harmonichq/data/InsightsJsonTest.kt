package com.harmonichq.data

import com.harmonichq.ui.insights.InsightsModel
import com.harmonichq.ui.insights.PatternSuggestion
import com.harmonichq.ui.insights.SettingSuggestion
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The engine's Insights for the synthetic database, as Insights draws them. The answers are read
 * by `harmonic_data/server.py` on this machine's Python (Gradle's `engineAnswers`), the same
 * code the phone runs.
 */
class InsightsJsonTest {
    private val dir = File(System.getProperty("harmonic.engineAnswers") ?: error("run through Gradle"))
    private val read = InsightsJson.read(JSONObject(File(dir, "insights.json").readText()))
    private val model = InsightsModel.of(read.answers)

    @Test
    fun suggestionsAreTheEnginesQueueInItsOrder() {
        assertEquals(listOf("setting:basal_rate", "pattern:highs_after_treating_lows"), model.suggestions.map { it.subject })
        val basal = model.suggestions[0] as SettingSuggestion
        assertEquals(180 to 240, basal.startMin to basal.endMin)
        assertEquals(0.6 to 0.48, basal.current to basal.suggested)
        assertEquals(30, basal.count)
        val pattern = model.suggestions[1] as PatternSuggestion
        assertNotNull(pattern.count)
        assertEquals(1 to 5, pattern.count!!.count to pattern.count!!.denominator)
        assertTrue(model.snoozed.isEmpty())
    }

    @Test
    fun theWatchedTrialIsTheEnginesWithItsComparison() {
        val watched = model.watched!!
        assertEquals("carb_ratio-all-20240616080000", watched.trialId)
        assertEquals(12.0 to 10.0, watched.before to watched.after)
        assertEquals(14 to 14, watched.daysElapsed to watched.daysRequired)
        assertTrue(watched.canEnd)
        val tir = watched.rows.first()
        assertEquals(100.0 to 96.1, tir.before to tir.after)
    }

    @Test
    fun aTrialWithNoComparisonIsWatchedWithoutOne() {
        val watched = InsightsModel.of(InsightsJson.read(JSONObject(File(dir, "real-shapes/insights.json").readText())).answers).watched!!
        assertEquals("carb_ratio-all-20240616080000", watched.trialId)
        assertEquals(12.0 to 10.0, watched.before to watched.after)
        assertTrue(watched.rows.isEmpty())
    }

    @Test
    fun aSnoozeOrDoneNamesTheCardItWasMadeOn() {
        assertEquals(read.answers.guidance.candidates.map { it.subject }.toSet(), read.tokens.keys)
        assertEquals(64, read.tokens.getValue("setting:basal_rate").length)
    }
}
