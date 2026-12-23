package com.harmonichq.data

import com.harmonichq.ui.insights.InsightsModel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun theEnginesQueueIsASettingsSuggestionAndAPattern() {
        assertEquals(listOf("pattern:highs_after_treating_lows"), model.patterns.map { it.subject })
        assertTrue(model.carbRatio.suggestions.isEmpty())
        val basal = model.basal.suggestions.single()
        assertEquals(180 to 240, basal.startMin to basal.endMin)
        assertEquals(0.6 to 0.48, basal.current to basal.suggested)
        assertEquals("setting:basal_rate:180:0.6 lower" to "setting:basal_rate", basal.subject to basal.engine)
        assertEquals(30, model.basal.parts.first { basal.startMin in it.startMin until it.endMin }.readings.size)
        assertEquals(0.6, model.basal.parts.first().estimate!!.value, 0.0)
        val meal = model.carbRatio.parts.single().readings.also { assertEquals(16, it.size) }.first()
        assertTrue(meal.at != null && meal.grams != null && meal.from != null && meal.to != null)
        val pattern = model.patterns.single()
        assertNotNull(pattern.count)
        assertEquals(1 to 5, pattern.count!!.count to pattern.count!!.denominator)
        assertTrue(model.snoozed.isEmpty())
    }

    @Test
    fun aCarbRatioComesWithHowFarTheFactorMovesItAndItsLows() {
        read.answers.analyze.icBlocks.forEach {
            assertNotNull(it.byFactor); assertNotNull(it.lowDays); assertEquals(90, it.windowDays)
            assertTrue(it.countedRuns.all { run -> run.share > 0 && run.share <= 1 })
        }
    }

    @Test
    fun aMoveServedWithNoEstimateIsStillSuggested() {
        val served = JSONObject(File(dir, "insights.json").readText())
        val slots = served.getJSONObject("analyze").getJSONArray("basal")
        (0 until slots.length()).map(slots::getJSONObject).filter { it.getBoolean("asserts_move") }
            .forEach { it.put("estimate", JSONObject.NULL).put("days", 0).put("lows", JSONArray("""[{"t": "2024-06-20T03:10:00", "bg": 58}]""")) }
        val basal = InsightsModel.of(InsightsJson.read(served).answers).basal.suggestions.single()
        assertEquals(180 to 240, basal.startMin to basal.endMin)
        assertEquals(0.6 to 0.48, basal.current to basal.suggested)
        assertEquals(1 to listOf(58.0), basal.lows!!.let { it.count to it.readings.map { r -> r.value } }) // two half hours, one night
    }

    @Test
    fun anAnswerKeptBeforeReadingsWereServedIsStillRead() {
        val kept = JSONObject(File(dir, "insights.json").readText())
        val analyze = kept.getJSONObject("analyze")
        fun each(of: JSONArray, change: (JSONObject) -> Unit) = (0 until of.length()).map(of::getJSONObject).forEach(change)
        each(analyze.getJSONArray("basal")) { s -> s.remove("lows"); each(s.getJSONArray("night_roster")) { it.remove("glucose_entry"); it.remove("glucose_exit") } }
        each(analyze.getJSONArray("ic_blocks")) { b -> each(b.getJSONArray("counted_runs")) { r -> listOf("t", "carbs", "start_bg", "outcome_bg", "share").forEach(r::remove) }; listOf("by_factor", "low_days", "window_days").forEach(b::remove) }
        val old = InsightsModel.of(InsightsJson.read(kept).answers)
        assertEquals(model.carbRatio.parts.single().readings.map { it.value }, old.carbRatio.parts.single().readings.map { it.value })
        assertNull(old.carbRatio.parts.single().readings.first().made)
        val block = InsightsJson.read(kept).answers.analyze.icBlocks.first()
        assertEquals(listOf(null, null, null), listOf(block.byFactor, block.lowDays, block.windowDays))
        assertTrue(block.countedRuns.all { it.share == 1.0 })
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
