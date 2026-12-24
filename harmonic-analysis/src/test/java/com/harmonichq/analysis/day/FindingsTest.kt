package com.harmonichq.analysis.day

import com.harmonichq.analysis.rows.Database
import com.harmonichq.analysis.rows.WallTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/** The edges of Day's findings and questions. That they give Python's answers is the comparison's to show. */
class FindingsTest {
    private val noon = WallTime.parse("2026-12-03 12:00:00")
    private fun at(minutes: Int) = "${noon + minutes.minutes}"

    /** Glucose every five minutes, in straight lines through [points], and flat before the first and after the last. */
    private fun Database.glucose(vararg points: Pair<Int, Double>, from: Int = -400, to: Int = 400) = apply {
        for (minute in from..to step 5) {
            val after = points.indexOfFirst { it.first >= minute }
            val bg = when (after) {
                0 -> points[0].second
                -1 -> points.last().second
                else -> points[after - 1].let { (m, bg) -> bg + (points[after].second - bg) * (minute - m) / (points[after].first - m) }
            }
            add("cgm_readings", "t" to at(minute), "bg" to bg)
        }
    }

    /** A low at each of [minutes], and up again to 200. */
    private fun Database.overTreated(vararg minutes: Int, from: Int = -400, to: Int = 400) =
        glucose(*minutes.flatMap { listOf(it - 60 to 120.0, it to 60.0, it + 20 to 200.0, it + 160 to 120.0) }.toTypedArray(), from = from, to = to)

    private fun Database.correction(minutes: Int) = add("bolus_events", "seq_num" to minutes + 10_000, "t" to at(minutes), "insulin" to 2.0, "bolus_options" to 0)
    private fun Database.answer(detector: String, minutes: Int, answer: String, answered: Int = minutes) =
        add("prompt_responses", "detector" to detector, "anchor_t" to at(minutes), "answer" to answer, "answered_at" to at(answered))
    private fun Database.carbs(minutes: Int, source: String = "manual") =
        add("carb_entries", "t" to at(minutes), "grams" to 15.0, "certainty" to "exact", "source" to source, "created_at" to at(minutes))

    private fun Database.findings(day: Long = noon.day) = dayFindings(this, day)

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.causes() = (this["levers"] as List<Map<String, Any?>>).map { it["lever"] }

    @Suppress("UNCHECKED_CAST")
    private fun Database.questions(now: Int = 400) = dayFrame(this, noon + now.minutes)["prompts"] as List<Map<String, Any?>>

    // Findings

    @Test
    fun aDayHasWhatHappenedOnItWithACause() {
        val store = Database().overTreated(0)
        assertEquals(
            listOf(mapOf("t" to at(0), "kind" to "low", "bg" to 60.0, "levers" to listOf(mapOf("lever" to "over_treated_low", "title" to "Over-treated low")))),
            store.findings(),
        )
        assertEquals(emptyList<Any>(), store.findings(noon.day + 1))
        assertEquals(emptyList<Any>(), Database().findings())
    }

    @Test
    fun aLowThatStackedCorrectionsBroughtOnHasThemAsItsCauseToo() {
        val found = Database().glucose(-100 to 200.0, 60 to 60.0, 80 to 120.0).correction(-100).correction(-40).findings()
        assertEquals(true, "correction_stacking" in found.single { it["kind"] == "low" }.causes())
        // Of the two corrections, the second is the one that they are told at.
        assertEquals(listOf(at(-40)), found.filter { it["kind"] == "correction" && "correction_stacking" in it.causes() }.map { it["t"] })
    }

    @Test
    fun aLowThatStackedCorrectionsBroughtOnSaysSoWhateverCameBeforeThem() {
        val found = Database().glucose(-60 to 120.0, -20 to 200.0, 60 to 200.0, 100 to 300.0, 140 to 300.0, 240 to 60.0, 260 to 100.0)
            .correction(0).correction(120).correction(150).findings()
        assertEquals(listOf("high" to listOf("missed_meal"), "correction" to listOf("correction_stacking"), "low" to listOf("correction_stacking")), found.map { it["kind"] to it.causes() })
    }

    @Test
    fun aLowAfterThreeCorrectionsInAShortRunIsPutDownToThePairThatBroughtItOn() {
        // The third chases a rise, which is no mistake.
        val found = Database().glucose(20 to 150.0, 40 to 230.0, 60 to 230.0, 140 to 60.0, 160 to 100.0).correction(-30).correction(0).correction(40).findings()
        assertEquals(listOf(at(0) to listOf("correction_stacking"), at(140) to listOf("correction_stacking")), found.map { it["t"] to it.causes() })
    }

    @Test
    fun aCorrectionIsStackedOnAFoodBolusStillAtWorkToo() {
        fun causes(units: Double) = Database().glucose(20 to 160.0, 100 to 60.0, 120 to 100.0)
            .add("bolus_events", "seq_num" to 1, "t" to at(-90), "completion" to "Completed", "insulin" to units, "carbs" to 40.0, "bolus_options" to 0)
            .add("bolus_events", "seq_num" to 2, "t" to at(-30), "insulin" to 0.1, "bolus_options" to 0).correction(0).findings().firstOrNull { it["t"] == at(0) }?.causes()
        assertEquals(listOf(listOf("correction_stacking"), null), listOf(4.0, 0.2).map(::causes))
    }

    @Test
    fun aCancelledBolusIsNoCorrectionToStackOn() {
        fun causes(units: Double) = Database().glucose(-100 to 200.0, 60 to 60.0, 80 to 120.0)
            .add("bolus_events", "seq_num" to 1, "t" to at(-42), "insulin" to units, "bolus_options" to 0).correction(-40).findings().flatMap { it.causes() }
        assertEquals(listOf(true, false), listOf(2.0, 0.0).map { "correction_stacking" in causes(it) })
        // With food's insulin still at work, the low is put down to the one that was given.
        val afterFood = Database().glucose(-100 to 200.0, 60 to 60.0, 80 to 120.0)
            .add("bolus_events", "seq_num" to 1, "t" to at(-90), "completion" to "Completed", "insulin" to 4.0, "carbs" to 40.0, "bolus_options" to 0)
            .add("bolus_events", "seq_num" to 2, "t" to at(-42), "insulin" to 0.0, "bolus_options" to 0).correction(-40).findings()
        assertEquals(listOf("correction_on_iob"), afterFood.single { it["kind"] == "low" }.causes())
    }

    @Test
    fun theDayThatTheLast30DaysStartInHasAllOfItsFindings() {
        // A low in the morning, before the newest reading's time of day, 30 days on.
        val store = Database().overTreated(-300)
        val whole = store.findings()
        assertEquals(1, whole.size)
        for (later in listOf(29, 30, 31)) {
            val on = Database().overTreated(-300).add("cgm_readings", "t" to "${noon + later.days}", "bg" to 120.0)
            assertEquals(whole, on.findings())
        }
    }

    @Test
    fun aFalseLowIsNoFinding() {
        assertEquals(emptyList<Any>(), Database().overTreated(0).answer("low", 0, "false-low").findings())
    }

    @Test
    fun aFindingIsWhereItWasLived() {
        // The phone's clock went back an hour at 14:00, so 13:00 to 14:00 came twice.
        val zero = LocalDateTime.of(2026, 12, 3, 14, 0).toEpochSecond(ZoneOffset.UTC)
        val store = Database().overTreated(0)
            .add("lived_zones", "since" to zero - 100 * 86400, "offset" to 0, "alone" to 0)
            .add("lived_zones", "since" to zero, "offset" to -3600, "alone" to 0)
        assertEquals(listOf(0), store.findings().map { it["stretch"] })
        // One in the hour that came twice goes with the later pass.
        val twice = Database().overTreated(80)
            .add("lived_zones", "since" to zero - 100 * 86400, "offset" to 0, "alone" to 0)
            .add("lived_zones", "since" to zero, "offset" to -3600, "alone" to 0)
        assertEquals(listOf(at(80) to 1), twice.findings().map { it["t"] to it["stretch"] })
        assertNull(Database().overTreated(0).findings().single()["stretch"])
    }

    // Questions

    @Test
    fun aStoreWithNoReadingsHasNoDaysAndNoQuestions() {
        assertEquals(
            mapOf("earliest_data_day" to null, "latest_data_day" to null, "target_range" to mapOf("low" to 70, "high" to 180), "prompts" to emptyList<Any>()),
            dayFrame(Database(), noon),
        )
    }

    @Test
    fun aLowAndARiseWithNoBolusAreAskedAbout() {
        val low = Database().overTreated(0).questions().single()
        assertEquals(
            listOf("low", at(0), 60.0, at(0), "Did you treat this low?", "Glucose dropped to 60 mg/dL.", null, 0.28),
            listOf("detector", "anchor_t", "key_bg", "key_t", "question", "context", "answer", "age_days").map { low[it] },
        )
        val rise = Database().glucose(0 to 120.0, 40 to 260.0, 90 to 260.0, 200 to 120.0).questions().single()
        assertEquals(listOf("missed-meal", 260.0, "Did you eat here?", "Glucose rose to 260 mg/dL with no bolus logged."), listOf("detector", "key_bg", "question", "context").map { rise[it] })
    }

    @Test
    fun aQuestionIsAboutTheLast24Hours() {
        fun asked(until: Int) = Database().overTreated(0, to = until).questions(until).size
        assertEquals(listOf(1, 0), listOf(1440, 1445).map(::asked))
    }

    @Test
    fun carbsLoggedWithin20MinutesAnswerIt() {
        fun asked(minutes: Int, source: String = "manual") = Database().overTreated(0).carbs(minutes, source).questions().size
        assertEquals(listOf(0, 0, 1, 1, 1), listOf(asked(-20), asked(20), asked(-21), asked(21), asked(0, "low-prompt")))
    }

    @Test
    fun anAnswerIsOfTheQuestionWithin10MinutesAndCanBeChangedForThreeHours() {
        fun answers(minutes: Int, now: Int, detector: String = "low") = Database().overTreated(0).answer(detector, minutes, "no", 100).questions(now).map { it["answer"] }
        assertEquals(listOf(listOf("no"), listOf("no"), listOf(null)), listOf(-10, 10, 11).map { answers(it, 280) })
        assertEquals(emptyList<Any?>(), answers(0, 281))
        assertEquals(listOf(null), answers(0, 281, "missed-meal"))
    }

    @Test
    fun tenAreAskedAtMostTheOldestFirst() {
        // Twelve lows, two hours apart.
        val lows = (0 until 12).map { it * 120 }
        fun store() = Database().glucose(*lows.flatMap { listOf(it - 30 to 120.0, it to 60.0, it + 30 to 120.0) }.toTypedArray(), to = 1400)
        assertEquals(lows.take(10).map(::at), store().questions(1400).map { it["anchor_t"] })
        // With three answered just now, nine are open and there is room for the newest of the three.
        val answered = lows.take(3).fold(store()) { store, low -> store.answer("low", low, "no", 1390) }
        assertEquals(listOf(null to 9, "no" to 1), answered.questions(1400).groupBy { it["answer"] }.map { it.key to it.value.size }.sortedByDescending { it.second })
        assertEquals(at(lows[2]), answered.questions(1400).first()["anchor_t"])
    }
}
