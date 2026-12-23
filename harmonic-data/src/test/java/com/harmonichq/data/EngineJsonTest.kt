package com.harmonichq.data

import com.harmonichq.ui.day.Bolus
import com.harmonichq.ui.day.Cgm
import com.harmonichq.ui.day.CurvePoint
import com.harmonichq.ui.day.Stretch
import com.harmonichq.ui.day.TargetRange
import com.harmonichq.ui.overview.BasalEstimate
import com.harmonichq.ui.overview.BasalSlot
import com.harmonichq.ui.overview.MealLine
import com.harmonichq.ui.overview.MealSizeRow
import com.harmonichq.ui.overview.Window
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/**
 * The engine's answers for the synthetic database, as Day and Overview receive them. The
 * answers are computed by `harmonic_data/answers.py` on this machine's Python (Gradle's
 * `engineAnswers`), the same code the phone runs.
 */
class EngineJsonTest {
    private val dir = File(System.getProperty("harmonic.engineAnswers") ?: error("run through Gradle"))
    private fun read(name: String) = JSONObject(File(dir, name).readText())

    @Test
    fun overviewReadsEveryWindowWithTheEnginesNumbers() {
        val answers = EngineJson.overview(read("overview.json"))
        assertEquals(Window.entries.toSet(), answers.keys)
        val thirty = answers.getValue(Window.Days30)

        val o = thirty.outcomes
        assertEquals(30, o.windowDays)
        assertEquals(LocalDateTime.of(2024, 6, 1, 0, 0), o.spanStart)
        assertEquals(99.4, o.metrics.tir!!, 0.0)
        assertEquals(8640, o.metrics.nReadings)
        assertEquals(8.2, o.metrics.cv!!, 0.0)
        // The 30 days before hold the history's first 12 days.
        assertEquals(1440, o.previous.metrics.nReadings)

        val pooled = thirty.timeOfDay.pooled!!
        assertEquals(70 to 180, thirty.timeOfDay.targetLow to thirty.timeOfDay.targetHigh)
        assertEquals(15, pooled.binMinutes)
        assertEquals(96, pooled.bins.size)
        assertEquals(124.0, pooled.bins[0].p90, 0.0)

        val basal = EngineJson.basal(JSONArray(File(dir, "basal-30.json").readText()))
        assertEquals(48, basal.size)
        assertEquals(BasalSlot(0, 0.6, BasalEstimate(0.6, 0.6, 0.6), false, null), basal[0])
        assertEquals(BasalSlot(6, 0.6, BasalEstimate(0.48, 0.48, 0.48), true, "lower"), basal[6])

        // Each size's two lines, Climb and At 3 h, each its median and middle half (ADR 602).
        assertEquals(3, thirty.mealSize.horizonHours)
        assertEquals(
            MealSizeRow(40, 60, 31, MealLine(7.0, 4.450000000000003, 9.549999999999997), 31, MealLine(6.400000000000006, 3.1999999999999953, 9.399999999999999)),
            thirty.mealSize.sizes[2],
        )
        assertEquals(MealSizeRow(null, 25, 0, MealLine(null, null, null), 0, MealLine(null, null, null)), thirty.mealSize.sizes[0])

        val i = thirty.insulin
        assertEquals(30, i.deliveryDays)
        assertEquals(19.987000000002112, i.dailyDose!!, 0.0)
        assertEquals(1.1333333333333333, i.boluses.manual.count!!, 0.0)
        assertEquals(0.6382978723404256, i.boluses.controlIq.share!!, 0.0)
    }

    @Test
    fun dayReadsTheLatestDayAndItsFrame() {
        val frame = EngineJson.frame(read("status.json"))
        assertEquals(YearMonth.of(2024, 5), frame.first)
        assertEquals(LocalDate.of(2024, 6, 30), frame.latest)
        assertEquals(TargetRange(70, 180), frame.targetRange)
        assertEquals(emptyList<Any>(), frame.prompts)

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
        assertEquals(0.48, totals.controlIqBolus, 0.0)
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

    @Test
    fun anAnswerNotYetSavedIsNothing() {
        assertTrue(EngineJson.overview(JSONObject("""{"14": null, "30": null, "90": null}""")).isEmpty())
        assertNull(EngineJson.frame(JSONObject("""{"earliest_data_day": null, "latest_data_day": null, "target_range": {"low": 70, "high": 180}, "prompts": null}""")).prompts)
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
