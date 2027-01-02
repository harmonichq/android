package com.harmonichq.analysis.day

import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.Database
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.Span
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** The edges of the rules, which a history seldom lands on. That they give Python's answers is the comparison's to show. */
class DayTest {
    private val day = LocalDate.of(2026, 12, 3) // a Thursday
    private fun t(clock: String) = "2026-12-03 $clock"

    @Suppress("UNCHECKED_CAST")
    private fun Database.chart(date: LocalDate = day) = dayChart(this, date.toEpochDay()).let { it + it["timeline"] as Map<String, Any?> }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.rows(name: String) = this[name] as List<Map<String, Any?>>

    private fun Database.reading(t: String, bg: Double?) = add("cgm_readings", "t" to t, "bg" to bg)

    // The day's chart

    @Test
    fun aDayHasItsOwnRowsFromMidnightToMidnight() {
        val store = Database()
        for ((n, t) in listOf("2026-12-02 23:59:59", t("00:00:00"), t("23:59:59"), "2026-12-04 00:00:00").withIndex()) {
            store.reading(t, 100.0 + n)
            store.add("bolus_events", "t" to t, "insulin" to 1.0)
            store.add("basal_events", "delivery_type" to "profileDelivery", "t" to t, "duration_mins" to 5.0, "basal_rate" to 1.0)
            store.add("pump_events", "t" to t, "event_type" to "Sleep")
            store.add("carb_entries", "t" to t, "grams" to 10.0, "certainty" to "exact", "source" to "manual", "created_at" to t)
        }
        val chart = store.chart()
        for (name in listOf("boluses", "basal", "pump_events", "carb_entries")) {
            assertEquals(name, listOf(t("00:00:00"), t("23:59:59")), chart.rows(name).map { it["t"] })
        }
        // The first of two readings a second apart stands for both.
        assertEquals(listOf(t("23:59:59")), chart.rows("cgm").map { it["t"] })
        assertFalse("stretches" in chart)
    }

    @Test
    fun aBolusSaysWhoGaveItAndWhetherItWasExtended() {
        val store = Database()
        for ((n, row) in listOf(Triple(1.0, 3, 0), Triple(1.0, 0, 1), Triple(1.0, null, null), Triple(0.0, 0, 0), Triple(null, 0, 0), Triple(1.0, 5, 0)).withIndex()) {
            store.add("bolus_events", "t" to t("0$n:00:00"), "insulin" to row.first, "bolus_options" to row.second, "extended" to row.third)
        }
        assertEquals(listOf(true to false, false to true, false to false, false to true), store.chart().rows("boluses").map { it["control_iq"] to it["extended"] })
    }

    @Test
    fun aBolusSaysHowMuchOfItWasToCorrect() {
        val store = Database()
        fun add(at: String, units: Double, carbs: Double?, food: Double?, correction: Double?) =
            store.add("bolus_events", "t" to t(at), "insulin" to units, "carbs" to carbs, "food_insulin" to food, "correction_insulin" to correction)
        add("01:00:00", 4.0, 40.0, 3.0, 1.0)
        add("02:00:00", 2.0, 40.0, 3.0, 1.0) // Stopped halfway.
        add("03:00:00", 3.0, 30.0, null, null)
        add("04:00:00", 1.5, null, null, null)
        assertEquals(listOf(1.0, 0.5, 0.0, 1.5), store.chart().rows("boluses").map { it["corrected"] })
    }

    @Test
    fun aDaysTimeInRangeIsOfItsOwnReadings() {
        val store = Database()
        assertNull(store.chart()["glucose"])
        store.reading("2026-12-02 23:55:00", 60.0)
        store.reading(t("09:00:00"), null)
        assertNull("none with a value", store.chart()["glucose"])
        for ((n, bg) in listOf(69.0, 70.0, 120.0, 180.0, 181.0, 250.0, 100.0, 110.0).withIndex()) store.reading(t("10:${10 + 5 * n}:00"), bg)
        assertEquals(mapOf("in_range" to 62.5, "below" to 12.5, "above" to 25.0), store.chart()["glucose"])
    }

    /** It fell from 11:20 PM and came back by 12:20 AM, and its answer is on the day before. */
    @Test
    fun aLowThatWasNotRealIsNotInEitherDaysTimeInRange() {
        val store = Database()
        val low = listOf(110.0, 110.0, 110.0, 110.0, 100.0, 80.0, 60.0, 50.0, 50.0, 50.0, 60.0, 80.0, 100.0, 110.0, 110.0, 110.0, 110.0, 110.0, 110.0, 110.0)
        val start = WallTime(0) + day.minusDays(1).toEpochDay().toInt().days + 23.hours
        for ((n, bg) in low.withIndex()) store.reading("${start + (5 * n).minutes}", bg)
        fun below() = listOf(day.minusDays(1), day).map { (store.chart(it)["glucose"] as Map<*, *>)["below"] as Double > 0 }
        assertEquals(listOf(true, false), below())
        store.add("prompt_responses", "detector" to "low", "anchor_t" to "2026-12-02 23:40:00", "answer" to "false-low", "answered_at" to t("08:00:00"))
        assertEquals(listOf(false, false), below())
    }

    /** #324: over, stopped or running, with its later part, and one whose later part is not known. */
    @Test
    fun anExtendedBolusSaysHowItsLaterPartWent() {
        val store = Database()
        fun add(at: String, extended: Int, completion: String?, ended: String) = store.add("bolus_events", "t" to t(at), "insulin" to 3.0, "bolus_options" to 1,
            "extended" to extended, "completion" to completion, "completion_t" to t(ended))
        add("01:00:00", 1, "Completed", "03:00:00")
        add("04:00:00", 1, "User Aborted", "04:45:00")
        add("06:00:00", 0, "Completed", "06:00:00")
        add("08:00:00", 1, null, "08:15:00")
        assertEquals(listOf(120.0 to null, 45.0 to null, null to null, null to true), store.chart().rows("boluses").map { it["later_mins"] to it["running"] })
    }

    @Test
    fun sleepIsFromTheLastSettingsAndCutAtMidnight() {
        val store = Database()
        fun settings(at: String, vararg schedules: String) =
            store.add("profile_settings", "captured_at" to at, "idp" to 1, "active_idp" to 1, "segments_json" to "[]", "control_iq_json" to "[${schedules.joinToString()}]")
        settings("2026-12-01 08:00:00", "[0, 720, [0, 1, 2, 3, 4, 5, 6]]")
        // Wednesday and Thursday nights, a nap on Thursdays, and one on Fridays.
        settings("2026-12-02 08:00:00", "[1380, 420, [2, 3]]", "[780, 840, [3]]", "[600, 660, [4]]")
        assertEquals(
            listOf(t("00:00:00") to t("07:00:00"), t("13:00:00") to t("14:00:00"), t("23:00:00") to "2026-12-04 00:00:00"),
            store.chart().rows("sleep_windows").map { it["start"] to it["end"] },
        )
    }

    @Test
    fun sleepThatEndsWhenItStartsIsAWholeDay() {
        val store = Database().add("profile_settings", "captured_at" to "2026-12-01 08:00:00", "idp" to 1, "active_idp" to 1, "segments_json" to "[]", "control_iq_json" to "[[480, 480, [3]]]")
        assertEquals(listOf(t("08:00:00") to "2026-12-04 00:00:00"), store.chart().rows("sleep_windows").map { it["start"] to it["end"] })
    }

    @Test
    fun theProfilesRateBeforeTheDayIsTheLastThatWasSaid() {
        val store = Database()
        assertNull(store.chart()["profile_rate_before"])
        store.add("basal_events", "delivery_type" to "profileDelivery", "t" to "2026-12-01 08:00:00", "profile_basal_rate" to 0.7).add("basal_events", "delivery_type" to "profileDelivery", "t" to "2026-12-02 23:00:00")
            .add("basal_events", "delivery_type" to "profileDelivery", "t" to t("00:00:00"), "profile_basal_rate" to 0.9)
        assertEquals(0.7, store.chart()["profile_rate_before"])
    }

    @Test
    fun aDaysInsulinHasTheBasalThatRunsIntoIt() {
        val store = Database()
        assertNull(store.chart()["insulin_totals"])
        store.add("basal_events", "delivery_type" to "profileDelivery", "t" to "2026-12-02 23:55:00", "duration_mins" to 11.0, "basal_rate" to 1.2, "profile_basal_rate" to 0.6)
        @Suppress("UNCHECKED_CAST") val totals = store.chart()["insulin_totals"] as Map<String, Double>
        assertEquals(listOf(0.12, 0.06, 0.12), listOf("basal", "basal_programmed", "total").map { Math.round(totals.getValue(it) * 1e9) / 1e9 })
    }

    @Test
    fun aRecordFromMoreThanTenMinutesBeforeTheDayIsNotCountedInItButSaysTheProfilesRate() {
        val store = Database().add("basal_events", "delivery_type" to "profileDelivery", "t" to "2026-12-02 23:49:59", "duration_mins" to 60.0, "basal_rate" to 9.0, "profile_basal_rate" to 0.6)
            .add("basal_events", "delivery_type" to "profileDelivery", "t" to t("01:00:00"), "duration_mins" to 60.0, "basal_rate" to 0.0)
        @Suppress("UNCHECKED_CAST") val totals = store.chart()["insulin_totals"] as Map<String, Double>
        assertEquals(listOf(0.0, 0.6), listOf("basal", "basal_programmed").map { totals.getValue(it) })
    }

    // A day's insulin

    private val whole = Span(WallTime.parse(t("00:00:00")), WallTime.parse("2026-12-04 00:00:00"))
    private fun basal(clock: String, minutes: Double?, rate: Double?, programmed: Double?) = BasalEvent(WallTime.parse(clock), "profileDelivery", minutes, rate, programmed)
    private fun bolus(units: Double?, food: Double? = null, correction: Double? = null, carbs: Double? = null, options: Int? = 0) =
        BolusEvent(WallTime.parse(t("12:00:00")), units = units, foodUnits = food, correctionUnits = correction, carbs = carbs, options = options)

    @Test
    fun basalIsCountedForTheTimeItRanInsideTheDay() {
        val records = listOf(basal("2026-12-02 23:55:00", 10.0, 1.2, 0.6), basal(t("12:00:00"), 5.0, 0.0, null), basal(t("13:00:00"), null, 9.0, 0.6), basal(t("23:57:30"), 5.0, 2.4, 1.2))
        val totals = insulinTotals(records, emptyList(), whole, null)!!
        assertEquals(0.1 + 0.1, totals.basal, 1e-12)
        assertEquals(0.05 + 0.05 + 0.05, totals.programmed!!, 1e-12)
        assertEquals(totals.basal, totals.total, 0.0)
    }

    @Test
    fun whatTheProfileProgrammedIsKnownFromTheFirstRecordOrNotAtAll() {
        val records = listOf(basal(t("00:00:00"), 60.0, 0.0, null), basal(t("01:00:00"), 60.0, 1.0, 0.8))
        assertNull(insulinTotals(records, emptyList(), whole, null)!!.programmed)
        assertEquals(1.3, insulinTotals(records, emptyList(), whole, 0.5)!!.programmed!!, 1e-12)
        // A record with no length has a rate for the next too.
        assertEquals(1.5, insulinTotals(listOf(basal("2026-12-02 23:59:00", null, 1.0, 0.7)) + records, emptyList(), whole, null)!!.programmed!!, 1e-12)
    }

    @Test
    fun aBolusIsSplitAsItWasAskedFor() {
        fun of(bolus: BolusEvent) = insulinTotals(emptyList(), listOf(bolus), whole, null)?.let { listOf(it.meal, it.correction, it.controlIq) }
        assertEquals(listOf(3.0, 1.0, 0.0), of(bolus(4.0, food = 6.0, correction = 2.0)))
        assertEquals(listOf(4.0, 0.0, 0.0), of(bolus(4.0, food = 6.0, correction = -2.0)))
        assertEquals(listOf(4.0, 0.0, 0.0), of(bolus(4.0, food = 0.0, correction = 0.0, carbs = 20.0)))
        assertEquals(listOf(0.0, 4.0, 0.0), of(bolus(4.0, carbs = 0.0)))
        assertEquals(listOf(0.0, 4.0, 0.0), of(bolus(4.0, food = 0.0, correction = 2.0, carbs = 20.0)))
        assertEquals(listOf(0.0, 0.0, 4.0), of(bolus(4.0, food = 4.0, options = 3)))
        assertNull(of(bolus(0.0)))
        assertNull(of(bolus(null)))
    }

    // A day on which the phone's clock changed

    /** Seconds since 1970 at [t], by a clock in UTC. */
    private fun utc(t: String) = WallTime.parse(t).micros / 1_000_000

    /** The clock went back three hours at 14:00 on the day, from five hours behind UTC to eight. */
    private fun west() = Database().add("lived_zones", "since" to utc("2026-12-01 05:00:00"), "offset" to -5 * 3600, "alone" to 0)
        .add("lived_zones", "since" to utc(t("19:00:00")), "offset" to -8 * 3600, "alone" to 0)

    @Test
    fun aDayWhoseClockWentBackIsTwoStretches() {
        val stretches = west().chart().rows("stretches")
        assertEquals(listOf(listOf(t("00:00:00"), t("14:00:00"), null, -180L), listOf(t("11:00:00"), "2026-12-04 00:00:00", -180L, null)), stretches.map { it.values.toList() })
        // The days beside it are drawn as any other.
        for (beside in listOf(-1L, 1L)) assertFalse("stretches" in west().chart(day.plusDays(beside)))
    }

    @Test
    fun aRepeatedHourKeepsBothOfItsReadings() {
        val store = west()
        // 13:30 in either pass, and the end of the first. The history could keep one of the two.
        for ((n, moment) in listOf("18:30:00", "18:59:59", "21:30:00").withIndex()) store.add("lived_readings", "moment" to utc(t(moment)), "bg" to 100.0 + n)
        store.add("lived_times", "t" to t("13:30:00")).reading(t("13:30:00"), 102.0)
        // One of the second pass alone, which the history has too.
        store.add("lived_readings", "moment" to utc(t("21:40:00")), "bg" to 103.0).add("lived_times", "t" to t("13:40:00")).reading(t("13:40:00"), 103.0)
        // One that the history has another value for.
        store.add("lived_readings", "moment" to utc(t("16:00:00")), "bg" to 89.0).reading(t("11:00:00"), 99.0)
        // From before moments were kept: each goes to the first stretch that has it.
        store.reading(t("12:00:00"), 90.0).reading(t("15:00:00"), 91.0)
        assertEquals(
            listOf(
                Triple(0, t("11:00:00"), 89.0), Triple(0, t("12:00:00"), 90.0), Triple(0, t("13:30:00"), 100.0), Triple(0, t("13:59:59"), 101.0),
                Triple(1, t("13:30:00"), 102.0), Triple(1, t("13:40:00"), 103.0), Triple(1, t("15:00:00"), 91.0),
            ),
            store.chart().rows("cgm").map { Triple(it["stretch"], it["t"], it["bg"]) },
        )
    }

    @Test
    fun aDayAsLivedHasOneReadingForEachSlotToo() {
        val store = west()
        for ((moment, bg) in listOf("12:00:00" to 100.0, "12:01:59" to 100.0, "12:05:00" to 105.0)) store.add("lived_readings", "moment" to utc(t(moment)), "bg" to bg)
        assertEquals(listOf(t("07:00:00"), t("07:05:00")), store.chart().rows("cgm").map { it["t"] })
    }

    @Test
    fun aRecordWhoseMomentIsOnAnotherDayGoesByItsTime() {
        val store = west().add("pump_events", "seq_num" to 1, "t" to t("15:00:00"), "event_type" to "Sleep")
            .add("lived_records", "kind" to "pump", "id" to 1, "moment" to utc("2026-12-05 12:00:00"))
        assertEquals(listOf(t("15:00:00") to 1), store.chart().rows("pump_events").map { it["t"] to it["stretch"] })
    }

    @Test
    fun whatHappenedInARepeatedHourIsInItsOwnPass() {
        val store = west().add("lived_records", "kind" to "carb", "id" to 3, "moment" to utc(t("21:15:00")))
        fun bolus(n: Int, clock: String, moment: String?) {
            store.add("bolus_events", "seq_num" to n, "t" to t(clock), "insulin" to n.toDouble())
            if (moment != null) store.add("lived_records", "kind" to "pump", "id" to n, "moment" to utc(t(moment)))
        }
        bolus(1, "13:00:00", "18:00:00")
        bolus(2, "12:30:00", "20:30:00")
        // Two at one time by the clock, one from each pass, and one with no moment.
        bolus(3, "13:15:00", "18:15:00")
        bolus(4, "13:15:00", "21:15:00")
        bolus(5, "13:20:00", null)
        assertEquals(
            listOf(Triple(0, t("13:00:00"), 1.0), Triple(0, t("13:15:00"), 3.0), Triple(0, t("13:20:00"), 5.0), Triple(1, t("12:30:00"), 2.0), Triple(1, t("13:15:00"), 4.0)),
            store.chart().rows("boluses").map { Triple(it["stretch"], it["t"], it["insulin"]) },
        )
        for (n in 2..3) store.add("carb_entries", "id" to n, "t" to t("13:15:00"), "grams" to 1.0, "certainty" to "exact", "source" to "manual", "created_at" to t("13:15:00"))
        assertEquals(listOf(2L to 0, 3L to 1), store.chart().rows("carb_entries").map { it["id"] to it["stretch"] })
    }

    @Test
    fun aTimeTheClockSkippedGoesToTheNearestStretch() {
        val store = Database().add("lived_zones", "since" to utc("2026-12-01 08:00:00"), "offset" to -8 * 3600, "alone" to 0)
            .add("lived_zones", "since" to utc(t("22:00:00")), "offset" to -5 * 3600, "alone" to 0) // 14:00 to 17:00
        for (clock in listOf("15:29:00", "15:30:00", "15:31:00")) store.add("pump_events", "t" to t(clock), "event_type" to "Sleep")
        assertEquals(listOf(null to 180L, 180L to null), store.chart().rows("stretches").map { it["before"] to it["after"] })
        assertEquals(listOf(t("15:29:00") to 0, t("15:30:00") to 0, t("15:31:00") to 1), store.chart().rows("pump_events").map { it["t"] to it["stretch"] })
    }

    // The date picker

    private fun Database.picker(month: YearMonth = YearMonth.of(2026, 12)) = dayPicker(this, month).rows("days").associateBy { it["iso"] }
    private fun Database.pick(day: String) = picker().getValue(day)

    /** Readings five minutes apart from [from]. */
    private fun Database.run(from: String, vararg bg: Double?) = apply {
        bg.forEachIndexed { i, value -> reading("${WallTime(WallTime.parse(from).micros + i * 300_000_000L)}", value) }
    }

    @Test
    fun thePickerHasAWeekEitherSideOfTheMonth() {
        val days = Database().reading(t("12:00:00"), null).picker()
        assertEquals(listOf("2026-11-24", "2027-01-07", 45), listOf(days.keys.first(), days.keys.last(), days.size))
        assertEquals(setOf(false), days.values.map { it["has_data"] }.toSet())
        assertEquals(listOf("0", "0", "0", "[]"), listOf("lows", "highs", "tir", "curve").map { "${days.getValue("2026-12-03")[it]}" })
    }

    @Test
    fun highsAreCountedAsTheyBeginAndRangeHasBothItsEnds() {
        val found = Database().run(t("08:00:00"), 181.0, 180.0, 70.0, 181.0, null, 190.0, 180.0, 200.0).pick("2026-12-03")
        assertEquals(3, found["highs"])
        assertEquals(43L, (found["tir"] as Number).toLong())
    }

    @Test
    fun aCurveHasEverySixthReadingAndTheLast() {
        val found = Database().run(t("06:00:00"), *Array(14) { 100.0 + it }).pick("2026-12-03").rows("curve")
        assertEquals(listOf(0.25 to 100.0, 0.2708 to 106.0, 0.2917 to 112.0, 0.2951 to 113.0), found.map { it["x"] to it["bg"] })
    }

    @Test
    fun aLowIsCountedOnTheDayOfItsLowestWhicheverMonthIsAsked() {
        // One low from the last evening of November into December, at its lowest after midnight.
        val low = Array(40) { if (it == 30) 50.0 else 60.0 }
        val store = Database().run("2026-11-30 20:00:00", 100.0, 100.0).run("2026-11-30 22:00:00", *low).run("2026-12-01 01:20:00", 100.0, 100.0, 100.0, 100.0, 100.0)
        for (month in listOf(YearMonth.of(2026, 11), YearMonth.of(2026, 12))) {
            assertEquals(listOf(0, 1), listOf("2026-11-30", "2026-12-01").map { store.picker(month).getValue(it)["lows"] })
        }
        store.add("prompt_responses", "detector" to "low", "anchor_t" to "2026-12-01 00:30:00", "answer" to "false-low", "answered_at" to "2026-12-01 09:00:00")
        assertEquals(0, store.pick("2026-12-01")["lows"])
    }

    @Test
    fun aReadingWithNoValueAtTheEdgeOfWhatIsReadDoesNotEndALow() {
        // At its lowest on the 22nd; the 23rd, the first day that is read, begins with no value.
        val store = Database().run("2026-11-22 23:50:00", 45.0, 60.0, null).run("2026-11-23 00:05:00", *Array(12 * 24) { if (it == 12 * 24 - 1) 50.0 else 60.0 }).run("2026-11-24 00:05:00", 100.0)
        assertEquals(0, store.pick("2026-11-24")["lows"])
    }

    @Test
    fun theReboundOfAFalseLowTheDayBeforeThePickerIsLeftOut() {
        val store = Database().run("2026-11-23 23:40:00", 60.0, 50.0, 60.0, 80.0, 85.0, 65.0, 90.0, 110.0, 130.0, 130.0)
        assertEquals(1, store.pick("2026-11-24")["lows"])
        store.add("prompt_responses", "detector" to "low", "anchor_t" to "2026-11-23 23:45:00", "answer" to "false-low", "answered_at" to "2026-11-24 09:00:00")
        assertEquals(0, store.pick("2026-11-24")["lows"])
    }

    @Test
    fun aLowOverTheEdgeOfWhatIsReadIsOneWithItsLowestOutside() {
        // It starts two days before the picker's first day and is at its lowest there, and runs on past what is read.
        val hours = Array(12 * 40) { 60.0 as Double? }.also { it[0] = 45.0; it[12 * 36] = 50.0 }
        val store = Database().run("2026-11-22 20:00:00", *hours).run("2026-11-24 12:00:00", 100.0, 100.0, 100.0, 100.0, 100.0)
        assertEquals(0, store.pick("2026-11-24")["lows"])
        val after = Database().run("2027-01-07 12:00:00", 60.0, 60.0).run("2027-01-07 12:10:00", *Array(12 * 40) { 60.0 as Double? }.also { it[12 * 39] = 45.0 })
        assertEquals(0, after.pick("2027-01-07")["lows"])
    }
}
