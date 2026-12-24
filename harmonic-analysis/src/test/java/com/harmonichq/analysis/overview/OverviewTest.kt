package com.harmonichq.analysis.overview

import com.harmonichq.analysis.rows.Database
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rules.Windows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Overview's Time of day, Insulin and basal, rule by rule. That they agree with Python is the comparison's to show. */
class OverviewTest {
    /** The last day with a reading is the 31st, so 14 days start on the 18th, 30 on the 2nd and 90 on 3 October. */
    private fun store() = Database().reading("2026-12-31 12:00:00", 100.0)

    private fun Database.reading(t: String, bg: Double) = add("cgm_readings", "t" to t, "bg" to bg)

    private fun Database.basal(t: String, minutes: Double?, rate: Double) =
        add("basal_events", "delivery_type" to "profileDelivery", "t" to t, "duration_mins" to minutes, "basal_rate" to rate)

    private var number = 0
    private fun Database.bolus(t: String, units: Double?, vararg more: Pair<String, Any?>) =
        add("bolus_events", *(mapOf("seq_num" to ++number, "t" to t, "completion" to "Completed", "insulin" to units, "bolus_options" to 0) + more).toList().toTypedArray())

    // --- Time of day ---

    @Suppress("UNCHECKED_CAST")
    private fun Database.bins(days: Int = 14) = (timeOfDay(Windows(this)).getValue(days)["pooled"] as Map<String, Any?>)["bins"] as List<Map<String, Any?>>

    private fun Database.drawnAt(days: Int = 14) = bins(days).filter { it["median"] != null }.map { it["minute"] }

    @Test
    fun aPointIsOfTheReadingsWithin45MinutesOfItsMiddle() {
        // The point at 11:15 has its middle at 11:22:30, so its last minute is 12:07 and its first 10:38.
        assertEquals((11 * 60 + 15..12 * 60 + 30 step 15).toList(), store().drawnAt())
        assertEquals((11 * 60 + 15..12 * 60 + 45 step 15).toList(), store().reading("2026-12-31 12:08:00", 100.0).drawnAt())
        assertEquals((11 * 60..12 * 60 + 30 step 15).toList(), store().reading("2026-12-31 11:52:59", 100.0).drawnAt())
        assertEquals(List(96) { it * 15 }, store().bins().map { it["minute"] })
    }

    @Test
    fun aPointHasTheMiddleHalfAndTheMiddleFourFifths() {
        val store = store()
        for (day in 21..30) store.reading("2026-12-$day 12:00:00", 100.0 + 10 * (day - 20))
        val noon = store.bins()[48]
        assertEquals(listOf(150.0, 110.0, 125.0, 175.0, 190.0), listOf("median", "p10", "p25", "p75", "p90").map { noon[it] })
        // One reading alone is all of them.
        assertEquals(setOf(100.0), store().bins()[48].run { setOf(this["median"], this["p10"], this["p25"], this["p75"], this["p90"]) })
    }

    @Test
    fun aPointNeedsEightNightsAndAReadingOverMidnightIsOfItsOwn() {
        fun supported(vararg times: String) = Database().apply { times.forEach { reading(it, 100.0) } }.bins()[0]["supported"]
        val seven = Array(7) { "2026-12-2$it 00:10:00" }
        assertEquals(listOf(false, true), listOf(supported(*seven), supported(*seven, "2026-12-27 00:10:00")))
        // 23:50 is of the night that follows it: of the 20th's here, and then of the 28th's.
        assertEquals(listOf(false, true), listOf(supported(*seven, "2026-12-19 23:50:00"), supported(*seven, "2026-12-27 23:50:00")))
    }

    @Test
    fun aWindowStartsAtMidnightAndHasNoFalseLow() {
        val store = store().reading("2026-12-17 23:59:00", 100.0).reading("2026-12-18 06:00:00", 100.0).reading("2026-12-01 03:00:00", 100.0)
        assertEquals((5 * 60 + 15..6 * 60 + 30 step 15) + (11 * 60 + 15..12 * 60 + 30 step 15), store.drawnAt())
        assertEquals(null, store.bins()[0]["median"])
        assertEquals(100.0, store.bins(30)[0]["median"])
        assertEquals(90.0, store().reading("2026-12-18 00:00:00", 90.0).bins()[0]["median"])
        assertEquals(listOf(null, 100.0), listOf(30, 90).map { store.bins(it)[12]["median"] })
        // Each reading of a low marked false goes.
        val low = store().reading("2026-12-20 03:00:00", 50.0)
        assertEquals(50.0, low.bins()[12]["median"])
        low.add("prompt_responses", "detector" to "low", "anchor_t" to "2026-12-20 03:00:00", "answer" to "false-low", "answered_at" to "2026-12-20 04:00:00")
        assertNull(low.bins()[12]["median"])
    }

    // --- Insulin ---

    private fun Database.insulin(days: Int = 14) = insulin(Windows(this)).getValue(days)

    /** The figure at [path] over all the days, or its share where the path says so. */
    private fun Map<String, Any?>.at(path: String): Double? {
        val found = path.split('.').fold(this as Any?) { at, name -> (at as Map<*, *>)[name] } as Double?
        return if (path.endsWith("share")) found else found?.times(this["delivery_days"] as Int)
    }

    private fun units(insulin: Map<String, Any?>, group: String, vararg rows: String) = rows.map { insulin.at("$group.$it.units") }

    @Test
    fun aDayCountsWithAnyInsulinGivenInIt() {
        fun days(add: Database.() -> Unit) = store().apply(add).insulin()["delivery_days"]
        assertEquals(0, days { })
        assertEquals(1, days { bolus("2026-12-20 08:00:00", 1.0) })
        assertEquals(1, days { basal("2026-12-20 23:00:00", 60.0, 1.0) })
        // Basal over midnight counts on both days, and before the window on neither.
        assertEquals(2, days { basal("2026-12-20 23:00:00", 61.0, 0.0) })
        assertEquals(1, days { basal("2026-12-17 23:55:00", 10.0, 1.0) })
        // One that started more than ten minutes before the window is not read.
        assertEquals(listOf(1, 0), listOf("50", "49").map { days { basal("2026-12-17 23:$it:00", 60.0, 1.0) } })
        assertEquals(0, days { basal("2026-12-17 23:55:00", 5.0, 1.0); basal("2026-12-20 08:00:00", null, 1.0); bolus("2026-12-20 08:00:00", 0.0); bolus("2026-12-21 08:00:00", null) })
        assertEquals(1, days { basal("2026-12-31 23:55:00", 60.0, 1.0) })
    }

    @Test
    fun whatIsNotKnownIsNullAndNothingIsNotDividedBy() {
        for (insulin in listOf(Database().insulin(), store().insulin())) {
            assertEquals(0, insulin["delivery_days"])
            for (path in listOf("daily_dose.units", "basal.units", "basal.share", "bolus.share", "boluses.count", "boluses.manual.share", "carbs.grams", "by_type.food.units", "by_method.quick.share"))
                assertNull(path, insulin.at(path))
        }
        // Basal alone has all of the dose, and boluses have no shares.
        val basal = store().basal("2026-12-20 08:00:00", 60.0, 1.0).insulin()
        assertEquals(listOf(1.0, 0.0, null, null), listOf("basal.share", "bolus.share", "by_type.food.share", "boluses.manual.share").map { basal.at(it) })
    }

    @Test
    fun theFourKindsAddUpToTheBolusesAndTheDose() {
        val insulin = store().basal("2026-12-20 08:00:00", 120.0, 2.0)
            .bolus("2026-12-20 09:00:00", 4.0, "food_insulin" to 3.0, "correction_insulin" to 1.0, "carbs" to 30.0)
            .bolus("2026-12-20 10:00:00", 5.0, "food_insulin" to 1.0, "user_override" to 1, "bolus_options" to 2, "carbs" to 10.0)
            // Control-IQ's own is its own whatever its mark says.
            .bolus("2026-12-21 10:00:00", 2.0, "user_override" to 1, "bolus_options" to 3)
            .bolus("2026-12-21 11:00:00", 1.0, "food_insulin" to 1.0, "bolus_options" to 1)
            .add("carb_entries", "t" to "2026-12-22 08:00:00", "grams" to 7.0, "certainty" to "exact", "source" to "manual", "created_at" to "2026-12-22 08:00:00")
            .add("carb_entries", "t" to "2026-12-17 08:00:00", "grams" to 9.0, "certainty" to "exact", "source" to "manual", "created_at" to "2026-12-17 08:00:00")
            .insulin()
        assertEquals(listOf(4.0, 1.0, 5.0, 2.0), units(insulin, "by_type", "food", "correction", "override", "control_iq"))
        assertEquals(listOf(4.0, 1.0, 5.0, 2.0), units(insulin, "by_method", "standard", "extended", "quick", "control_iq"))
        assertEquals(listOf(16.0, 4.0, 12.0), listOf("daily_dose.units", "basal.units", "bolus.units").map { insulin.at(it) })
        assertEquals(listOf(0.25, 0.75, 5 / 12.0, 0.25), listOf("basal.share", "bolus.share", "by_type.override.share", "boluses.control_iq.share").map { insulin.at(it) })
        assertEquals(listOf(4.0, 3.0, 1.0, 47.0), listOf("boluses.count", "boluses.manual.count", "boluses.control_iq.count", "carbs.grams").map { insulin.at(it) })
    }

    @Test
    fun aBolusFromTheAppIsStandardAndNotAChangedOneAndACodeUnknownIsInNoRow() {
        val insulin = store().bolus("2026-12-20 09:00:00", 4.0, "food_insulin" to 4.0, "user_override" to 1, "bolus_options" to 4)
            .bolus("2026-12-20 10:00:00", 1.0, "bolus_options" to 6).bolus("2026-12-20 11:00:00", 3.0, "bolus_options" to 5).insulin()
        assertEquals(listOf(4.0, 0.0, 0.0, 1.0), units(insulin, "by_method", "standard", "extended", "quick", "control_iq"))
        assertEquals(listOf(4.0, 3.0, 0.0, 1.0), units(insulin, "by_type", "food", "correction", "override", "control_iq"))
        assertEquals(8.0, insulin.at("bolus.units"))
    }

    @Test
    fun eachWindowHasItsOwn() {
        val store = store()
        for (t in listOf("2026-12-18 00:00:00", "2026-12-17 23:59:59", "2026-12-01 23:59:59", "2026-10-03 00:00:00", "2026-10-02 23:59:59", "2027-01-01 00:00:00")) store.bolus(t, 1.0)
        assertEquals(listOf(1.0, 2.0, 4.0), Windows.DAYS.map { store.insulin(it).at("bolus.units") })
        assertEquals(setOf("14", "30", "90"), overviewCards(store).keys)
    }

    // --- Basal ---

    /** Level glucose from 01:00 to 02:00 on the first twelve nights of December, at [rate] with 0.8 in the profile. */
    private fun nights(rate: Double) = Database().apply {
        for (night in 1..12) for (minute in 0..55 step 5) {
            val t = "2026-12-%02d 01:%02d:00".format(night, minute)
            reading(t, 110.0)
            add("basal_events", "delivery_type" to "algorithmDelivery", "t" to t, "duration_mins" to 5.0, "basal_rate" to rate, "profile_basal_rate" to 0.8)
        }
    }

    private fun Database.basal(days: Int = 30) = basalChart(History(this)).getValue(days)

    @Test
    fun aHalfHourHasItsRateWhatTheNightsMeasuredAndWhichWayToMove() {
        fun slot(estimate: Double?, moves: Boolean, direction: String?, at: Int = 2) =
            mapOf("slot" to at, "current" to 0.8, "estimate" to mapOf("value" to estimate, "lo" to estimate, "hi" to estimate), "asserts_move" to moves, "direction" to direction)
        assertEquals(slot(0.9, true, "raise"), nights(0.9).basal()[2])
        assertEquals(slot(0.7, true, "lower"), nights(0.7).basal()[2])
        assertEquals(slot(0.8, false, null), nights(0.8).basal()[2])
        assertEquals(List(48) { it }, nights(0.9).basal().map { it["slot"] })
    }

    @Test
    fun aHalfHourWithNothingRecordedHasNeitherARateNorAnEstimate() {
        val none = mapOf("slot" to 30, "current" to null, "estimate" to mapOf("value" to null, "lo" to null, "hi" to null), "asserts_move" to false, "direction" to null)
        assertEquals(none, nights(0.9).basal()[30])
        assertEquals(setOf(null), Database().basal().map { it["current"] }.toSet())
    }

    @Test
    fun basalCountsBackFromTheLastRecordAndNotFromMidnight() {
        fun moves(last: String, days: Int = 14) = nights(0.9).basal(last, 5.0, 0.8).basal(days)[2]["asserts_move"]
        // 14 days before them the night of the 3rd was still to come, which makes ten, or was over, and nine are too few.
        assertEquals(listOf(true, false), listOf("2026-12-17 00:30:00", "2026-12-17 02:00:00").map { moves(it) })
        assertEquals(true, moves("2026-12-17 02:00:00", 30))
    }
}
