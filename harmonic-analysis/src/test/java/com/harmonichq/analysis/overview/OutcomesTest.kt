package com.harmonichq.analysis.overview

import com.harmonichq.analysis.rows.Database
import com.harmonichq.analysis.rows.WallTime
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

class OutcomesTest {
    private val noon = WallTime.parse("2026-12-01 12:00:00")

    private fun Database.reading(minutes: Int, bg: Double?, daysBefore: Int = 0) = add("cgm_readings", "t" to "${noon + minutes.minutes - daysBefore.days}", "bg" to bg)

    private fun of(vararg glucose: Double?) = Database().apply { glucose.forEachIndexed { i, bg -> reading(5 * i, bg) } }

    @Suppress("UNCHECKED_CAST")
    private fun period(history: Database, days: Int = 14, previous: Boolean = false) =
        outcomes(history).getValue(days).let { if (previous) it["previous"] as Map<String, Any?> else it }

    @Suppress("UNCHECKED_CAST")
    private fun metrics(history: Database, previous: Boolean = false) = period(history, 14, previous)["metrics"] as Map<String, Any?>
    private fun count(history: Database, days: Int = 14, previous: Boolean = false) = (period(history, days, previous)["metrics"] as Map<*, *>)["n_readings"]

    @Test
    fun theEdgesOfTheRangeAreInIt() {
        val found = metrics(of(53.9, 54.0, 69.9, 70.0, 180.0, 180.1, 250.0, 250.1, null))
        assertEquals(listOf(8, 25.0, 37.5, 12.5, 37.5, 12.5), listOf("n_readings", "tir", "tbr_lvl1", "tbr_lvl2", "tar_lvl1", "tar_lvl2").map(found::get))
    }

    @Test
    fun theMeanAndWhatComesOfIt() {
        // GMI is 3.31 + 0.02392 of the mean, and CV the spread of a sample over it.
        assertEquals(listOf(150.0, 6.9, 47.1), metrics(of(100.0, 200.0)).let { found -> listOf("mean_glucose", "gmi", "cv").map(found::get) })
        assertEquals(listOf(100.0, 5.7, null), metrics(of(100.0)).let { found -> listOf("mean_glucose", "gmi", "cv").map(found::get) })
        assertEquals(setOf(0, null), metrics(of(null)).values.toSet())
    }

    @Test
    fun aWindowEndsAtTheLastThingRecordedAndTheOneBeforeItAtItsStart() {
        fun history() = Database().reading(0, 100.0).reading(0, 100.0, 14).reading(-5, 100.0, 14).reading(0, 100.0, 28).reading(-5, 100.0, 28)
        assertEquals(listOf(2, 2), listOf(false, true).map { count(history(), previous = it) })
        val spans = listOf(false, true).map { previous -> period(history(), previous = previous).let { listOf(it["window_days"], it["span_start"], it["span_end"]) } }
        assertEquals(listOf(listOf(14, "2026-11-17 12:00:00", "2026-12-01 12:00:00"), listOf(14, "2026-11-03 12:00:00", "2026-11-17 11:55:00")), spans)
        val later = "${noon + 5.minutes}"
        assertEquals(listOf(1, 2), listOf(false, true).map { count(history().add("bolus_events", "t" to later), previous = it) })
        assertEquals(listOf(1, 2), listOf(false, true).map { count(history().add("basal_events", "t" to later, "delivery_type" to "algorithmDelivery"), previous = it) })
        assertEquals(listOf(2, 2), listOf(false, true).map { count(history().add("profile_settings", "captured_at" to later, "idp" to 1), previous = it) })
        assertEquals(listOf(5, 0), listOf(false, true).map { count(history(), 30, it) })
    }

    @Test
    fun theWidestWindowHasAllOfTheOneBeforeIt() {
        val history = Database().reading(0, 100.0).reading(0, 100.0, 90).reading(-5, 100.0, 90).reading(0, 100.0, 180).reading(-5, 100.0, 180)
        assertEquals(listOf(2, 2), listOf(false, true).map { count(history, 90, it) })
        // A low that was not real, and that runs over its start, is left out whole.
        val low = Database().reading(0, 100.0)
        for (minutes in -30..30 step 5) low.reading(minutes, 60.0, 180)
        low.reading(35, 100.0, 180).reading(200, 100.0, 180)
        assertEquals(9, count(low, 90, true))
        low.add("prompt_responses", "detector" to "low", "anchor_t" to "${noon - 30.minutes - 180.days}", "answer" to "false-low", "answered_at" to "$noon")
        assertEquals(1, count(low, 90, true))
    }

    @Test
    fun aWindowEndsAtTheReadingThatStandsForItsSlot() {
        val twice = Database().reading(0, 100.0).add("cgm_readings", "t" to "2026-12-01 12:00:30", "bg" to null).reading(0, 100.0, 14)
        assertEquals(listOf(2, 0), listOf(false, true).map { count(twice, previous = it) })
    }

    @Test
    fun aReadingWithNoValueIsInTheSpanAlone() {
        val found = period(of(null, 100.0, null))
        assertEquals(listOf("2026-12-01 12:00:00", "2026-12-01 12:10:00", 1), listOf(found["span_start"], found["span_end"], (found["metrics"] as Map<*, *>)["n_readings"]))
    }

    @Test
    fun aLowThatWasNotRealIsLeftOutAndTheWindowStays() {
        val history = of(null, 60.0, 60.0).reading(-300, 100.0).reading(0, 100.0, 14).reading(5, 100.0, 14)
        assertEquals(listOf(3, 2), listOf(false, true).map { count(history, previous = it) })
        history.add("prompt_responses", "detector" to "low", "anchor_t" to "${noon + 5.minutes}", "answer" to "false-low", "answered_at" to "${noon + 20.minutes}")
        assertEquals(listOf(1, 2), listOf(false, true).map { count(history, previous = it) })
    }

    @Test
    fun anEmptyHistoryHasNone() {
        assertEquals(listOf(14, null, null), period(Database()).let { listOf(it["window_days"], it["span_start"], it["span_end"]) })
        assertEquals(0, count(Database(), 90, true))
    }
}
