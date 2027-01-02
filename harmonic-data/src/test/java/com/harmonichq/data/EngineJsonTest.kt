package com.harmonichq.data

import com.harmonichq.ui.day.Bolus
import com.harmonichq.ui.day.Cgm
import com.harmonichq.ui.day.GlucoseShares
import com.harmonichq.ui.day.CurvePoint
import com.harmonichq.ui.day.Stretch
import com.harmonichq.ui.day.TargetRange
import com.harmonichq.ui.overview.BasalEstimate
import com.harmonichq.ui.overview.BasalSlot
import com.harmonichq.ui.overview.Window
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/**
 * The engine's answers for the synthetic database, as Day and Overview receive them. The
 * answers are Python's, computed on this machine (Gradle's `engineAnswers`): Kotlin's on the phone are the same.
 */
class EngineJsonTest {
    private val dir = File(System.getProperty("harmonic.engineAnswers") ?: error("run through Gradle"))
    private fun read(name: String) = JSONObject(File(dir, name).readText())

    @Test
    fun overviewReadsEveryWindowWithTheEnginesNumbers() {
        val answers = EngineJson.overview(wholeOverview())
        assertEquals(Window.entries.toSet(), answers.keys)
        val thirty = answers.getValue(Window.Days30)

        val pooled = thirty.timeOfDay.pooled!!
        assertEquals(70 to 180, thirty.timeOfDay.targetLow to thirty.timeOfDay.targetHigh)
        assertEquals(15, pooled.binMinutes)
        assertEquals(96, pooled.bins.size)
        assertEquals(124.0, pooled.bins[0].p90, 0.0)

        val basal = thirty.basal
        assertEquals(48, basal.size)
        assertEquals(BasalSlot(0, 0.6, BasalEstimate(0.6, 0.6, 0.6), false, null), basal[0])
        assertEquals(BasalSlot(6, 0.6, BasalEstimate(0.48, 0.48, 0.48), true, "lower"), basal[6])

        val i = thirty.insulin
        assertEquals(30, i.deliveryDays)
        assertEquals(19.987000000002112, i.dailyDose!!, 0.0)
        assertEquals(1.1333333333333333, i.boluses.manual.count!!, 0.0)
        assertEquals(0.6382978723404256, i.boluses.controlIq.share!!, 0.0)
    }

    @Test
    fun whereNoBasalWasEverRecordedThereIsNoEstimateAndTheOtherCardsAreRead() {
        val none = wholeOverview()
        none.getJSONObject("30").getJSONArray("basal").let { slots -> for (i in 0 until slots.length()) slots.getJSONObject(i).put("current", JSONObject.NULL) }
        val thirty = EngineJson.overview(none).getValue(Window.Days30)
        assertEquals(emptyList<BasalSlot>(), thirty.basal)
        assertEquals(99.4, thirty.outcomes.metrics.tir!!, 0.0)
    }

    @Test
    fun onlyTheHalfHoursWithARateSetAreShown() {
        val some = wholeOverview()
        some.getJSONObject("30").getJSONArray("basal").let { slots -> for (i in 8 until 16) slots.getJSONObject(i).put("current", JSONObject.NULL) }
        assertEquals((0 until 48) - (8 until 16), EngineJson.overview(some).getValue(Window.Days30).basal.map { it.slot })
    }

    @Test
    fun dayReadsTheLatestDayAndItsFrame() {
        val frame = EngineJson.frame(read("status.json"))
        assertEquals(YearMonth.of(2024, 5), frame.first)
        assertEquals(LocalDate.of(2024, 6, 30), frame.latest)
        assertEquals(TargetRange(70, 180), frame.targetRange)
        assertEquals(emptyList<Any>(), frame.prompts)

        val made = read("day.json").apply { getJSONObject("timeline").getJSONArray("boluses").getJSONObject(2).put("extended", true).put("later_mins", 119.98) }
        assertEquals(Bolus(LocalDateTime.of(2024, 6, 30, 8, 0), 4.8, 48.0, null, true, laterMinutes = 120), EngineJson.day(LocalDate.of(2024, 6, 30), made).timeline.boluses[2])
        made.getJSONObject("timeline").getJSONArray("boluses").getJSONObject(1).put("extended", true).put("running", true)
        assertEquals(true to null, EngineJson.day(LocalDate.of(2024, 6, 30), made).timeline.boluses[1].let { it.running to it.laterMinutes })

        made.put("glucose", JSONObject("""{"in_range": 77.4, "below": 1.9, "above": 20.7}""")).getJSONObject("timeline").getJSONArray("boluses").getJSONObject(2).put("corrected", 0.8)
        EngineJson.day(LocalDate.of(2024, 6, 30), made).let { assertEquals(GlucoseShares(77.4, 1.9, 20.7) to 0.8, it.glucose to it.timeline.boluses[2].corrected) }

        val day = EngineJson.day(LocalDate.of(2024, 6, 30), read("day.json"))
        assertEquals(288, day.timeline.cgm.size)
        assertEquals(Cgm(LocalDateTime.of(2024, 6, 30, 0, 0), 122.7), day.timeline.cgm[0])
        assertEquals(
            listOf(
                Bolus(LocalDateTime.of(2024, 6, 30, 4, 10), 0.24, null, null, false, controlIq = true),
                Bolus(LocalDateTime.of(2024, 6, 30, 4, 35), 0.24, null, null, false, controlIq = true),
                Bolus(LocalDateTime.of(2024, 6, 30, 8, 0), 4.8, 48.0, null, false),
            ),
            day.timeline.boluses,
        )
        assertEquals(288, day.timeline.basal.size)
        assertEquals("algorithmDelivery", day.timeline.basal[0].deliveryType)
        val totals = day.timeline.insulinTotals!!
        assertEquals(19.56000000000007, totals.total, 0.0)
        assertEquals(0.6, day.profileRateBefore!!, 0.0)
        // The profile's own rates over the day's records, as the chart draws them.
        assertEquals(day.timeline.basal.sumOf { it.profileBasalRate!! * it.durationMins!! / 60 }, totals.basalProgrammed!!, 1e-9)
        assertTrue(day.carbEntries.isEmpty() && day.findings.isEmpty())

        val june = EngineJson.navigator(read("navigator.json"))
        assertEquals(YearMonth.of(2024, 6), june.month)
        val fourth = june.days.single { it.iso == LocalDate.of(2024, 6, 4) }
        assertEquals(100, fourth.tir)
        assertEquals(CurvePoint(0.0, 122.5), fourth.curve[0])
    }

    @Test
    fun aReadingWithNoValueIsAGapInTheDay() {
        // The test store's 8:00 slot holds two records that disagree, so the engine withholds its value.
        val day = EngineJson.day(LocalDate.of(2024, 6, 30), read("real-shapes/day.json"))
        assertEquals(287, day.timeline.cgm.size)
        assertTrue(day.timeline.cgm.none { it.t == LocalDateTime.of(2024, 6, 30, 8, 0) })
        assertEquals(LocalDateTime.of(2024, 6, 30, 8, 5), day.timeline.cgm.first { it.t.hour == 8 }.t)
    }

    /** A day the phone's clock changed has its stretches, and each item the one it was in (#181); any other has none. */
    @Test
    fun aDayTheClockChangedOnHasItsStretches() {
        val json = read("day.json")
        val date = LocalDate.parse(json.getJSONObject("timeline").getString("start").take(10))
        assertTrue(EngineJson.day(date, json).timeline.stretches.isEmpty())
        val t = json.getJSONObject("timeline")
        t.put("stretches", JSONArray("""[{"start": "$date 00:00:00", "end": "$date 14:00:00", "before": null, "after": -180}, {"start": "$date 11:00:00", "end": "${date.plusDays(1)} 00:00:00", "before": -180, "after": null}]"""))
        for (key in listOf("cgm", "boluses", "basal")) t.getJSONArray(key).getJSONObject(1).put("stretch", 1)
        val day = EngineJson.day(date, json).timeline
        assertEquals(
            listOf(Stretch(date.atStartOfDay(), date.atTime(14, 0), null, -180), Stretch(date.atTime(11, 0), date.plusDays(1).atStartOfDay(), -180, null)),
            day.stretches,
        )
        assertEquals(listOf(0, 1), day.cgm.take(2).map { it.stretch })
        assertEquals(listOf(0, 1), day.boluses.take(2).map { it.stretch })
        assertEquals(listOf(0, 1), day.basal.take(2).map { it.stretch })
    }
}
