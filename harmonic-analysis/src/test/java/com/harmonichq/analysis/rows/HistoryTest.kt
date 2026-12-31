package com.harmonichq.analysis.rows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.time.Duration.Companion.minutes

/** What the reads make of rows. [rowsAnswers] is for holding them to Python's answers on a whole history. */
class HistoryTest {
    private fun at(clock: String) = WallTime.parse("2026-12-01 $clock")

    private fun history(vararg tables: Pair<String, List<List<Any?>>>) = History { sql, _ -> tables.first { " ${it.first} " in "$sql " }.second }

    private fun readings(vararg rows: Pair<String, Double?>) =
        history("cgm_readings" to rows.map { (clock, bg) -> listOf("2026-12-01 $clock", bg) })

    @Test
    fun aTimeIsReadAsItIsWritten() {
        assertEquals("2024-02-29 23:59:59", "${WallTime.parse("2024-02-29 23:59:59")}")
        assertEquals("1969-12-31 00:00:01", "${WallTime.parse("1969-12-31 00:00:01")}")
        assertEquals(-1, WallTime.parse("1969-12-31 00:00:01").day)
        assertEquals(1439, WallTime.parse("1969-12-31 23:59:59").minuteOfDay)
        assertEquals(at("00:00:00"), at("23:30:00") + 30.minutes - (24 * 60).minutes)
        for (text in listOf("", "2026-12-01", "2026-12-01T08:00:00", "2026-13-01 08:00:00", "2026-02-29 08:00:00", "2026-12-01 24:00:00", "2026-12-01 08:0x:00")) {
            assertThrows(text, Exception::class.java) { WallTime.parse(text) }
        }
    }

    /** No two values of a row are the same, so one read for another shows. */
    @Test
    fun everyColumnIsReadAsWhatItIs() {
        val asked = ArrayList<String>()
        fun one(columns: Map<String, Any?>) = History { sql, _ ->
            asked += sql
            listOf(sql.substringAfter("SELECT ").substringBefore(" FROM").split(", ").map { columns.getValue(it) })
        }
        val t = "2026-12-01 08:00:00"
        val basal = mapOf("t" to t, "delivery_type" to "algorithmDelivery", "duration_mins" to 5.0, "basal_rate" to 0.7, "profile_basal_rate" to 0.6)
        assertEquals(listOf(BasalEvent(at("08:00:00"), "algorithmDelivery", minutes = 5.0, rate = 0.7, programmed = 0.6)), one(basal).basal())
        assertEquals(0.6, one(basal).programmedBasalBefore(at("09:00:00"))!!, 0.0)

        val bolus = mapOf(
            "t" to t, "completion" to "Completed", "insulin" to 4.0, "requested_insulin" to 4.5, "carbs" to 31.0, "bg" to 151.0, "user_override" to 1L, "extended" to 0L,
            "bolus_options" to 2L, "correction_insulin" to 1.1, "food_insulin" to 3.2, "pump_iob" to 0.8, "standard_percent" to 60L, "extended_duration" to 90L,
            "isf" to 35.0, "carb_ratio" to 9.0, "target_bg" to 110.0, "seq_num" to 501L, "completion_t" to "2026-12-01 08:02:00",
        )
        assertEquals(
            listOf(
                BolusEvent(
                    at("08:00:00"), completion = "Completed", units = 4.0, requested = 4.5, carbs = 31.0, bg = 151.0, overridden = 1, extended = 0, options = 2,
                    correctionUnits = 1.1, foodUnits = 3.2, onBoard = 0.8, immediatePercent = 60, extendedMinutes = 90, correctionFactor = 35.0,
                    carbRatio = 9.0, target = 110.0, number = 501, ended = at("08:02:00"),
                )
            ),
            one(bolus).boluses(),
        )

        val carbs = mapOf("id" to 7L, "t" to t, "grams" to 15.0, "certainty" to "estimate", "source" to "low-prompt", "note" to "Juice", "created_at" to "2026-12-01 08:10:00")
        assertEquals(listOf(CarbEntry(7, at("08:00:00"), 15.0, "estimate", "low-prompt", "Juice", at("08:10:00"))), one(carbs).carbEntries())
        val answer = mapOf("id" to 8L, "detector" to "low", "anchor_t" to t, "answer" to "carbs", "carb_entry_id" to 7L, "answered_at" to "2026-12-01 08:10:00")
        assertEquals(listOf(PromptResponse(8, "low", at("08:00:00"), "carbs", 7, at("08:10:00"))), one(answer).promptResponses)
        assertEquals(42, one(mapOf("revision" to 42L)).revision())
        assertEquals(at("08:00:00"), one(mapOf("max(t)" to t)).latestReadingOrBasal())
        assertEquals(at("08:00:00").day..at("08:00:00").day + 1, one(mapOf("min(t)" to t, "max(t)" to "2026-12-02 01:00:00")).readingDays())
    }

    /** The active profile is the last row's, and the sleep schedules are the first row's. */
    @Test
    fun theRowsOfOneTimeAreOneSnapshot() {
        val history = history("profile_settings" to listOf(
            listOf("2026-12-01 08:00:00", 1L, "[[1380, 420, [0, 4]]]", 1L, "[[0, 0.65, 35, 9.0, 110], [480, 1, 30.0, 8, 120]]", "Day", 300L, 1L, 15.0),
            listOf("2026-12-01 08:00:00", 2L, null, 2L, "[]", null, null, null, null),
            listOf("2026-12-01 09:00:00", 2L, "", 2L, "[]", "Ill", 240L, 0L, 10.0),
        ))
        val day = Profile(1, listOf(ProfileSegment(0, 0.65, 35, 9.0, 110), ProfileSegment(480, 1.0, 30, 8.0, 120)), "Day", insulinMinutes = 300, carbEntry = true, maxBolus = 15.0)
        assertEquals(
            listOf(
                Snapshot(at("08:00:00"), 2, listOf(day, Profile(2, emptyList())), listOf(SleepSchedule(1380, 420, listOf(0, 4)))),
                Snapshot(at("09:00:00"), 2, listOf(Profile(2, emptyList(), "Ill", insulinMinutes = 240, maxBolus = 10.0))),
            ),
            history.snapshots,
        )
    }

    /** The first with a value stands, and neither does where two values disagree. */
    @Test
    fun readingsUnderTwoMinutesApartAreOne() {
        val history = readings("08:00:00" to 100.0, "08:01:59" to 100.0, "08:03:58" to 100.0, "08:05:58" to 101.0, "08:11:00" to null, "08:11:05" to 120.0, "08:16:00" to 130.0, "08:16:01" to 131.0, "08:21:00" to null)
        val kept = listOf(
            CgmReading(at("08:00:00"), 100.0), CgmReading(at("08:05:58"), 101.0), CgmReading(at("08:11:05"), 120.0),
            CgmReading(at("08:16:00"), null), CgmReading(at("08:21:00"), null),
        )
        assertEquals(kept, history.readings())
        // A range is cut by the time of the reading kept, whichever others are in it.
        assertEquals(kept.drop(1), history.readings(at("08:01:00")))
        assertEquals(kept.subList(1, 2), history.readings(at("08:05:58"), at("08:11:05")))
        assertEquals(emptyList<CgmReading>(), history.readings(at("09:00:00"), at("08:00:00")))
        assertEquals(emptyList<CgmReading>(), readings().readings())
    }

    @Test
    fun theFillsOfOneSiteChangeAreOneEvent() {
        val fill = PumpEvent.SITE_CHANGE
        val history = history("pump_events" to listOf(
            listOf("2026-12-01 23:40:00", fill, null), listOf("2026-12-01 23:41:00", "Sleep", 400.0), listOf("2026-12-01 23:50:30", fill, null),
            listOf("2026-12-02 00:20:30", fill, null), listOf("2026-12-02 00:50:31", fill, null),
        ))
        val midnight = WallTime.parse("2026-12-02 00:00:00")
        val second = PumpEvent(WallTime.parse("2026-12-02 00:20:30"), fill)
        val apart = PumpEvent(WallTime.parse("2026-12-02 00:50:31"), fill)
        assertEquals(listOf(PumpEvent(at("23:40:00"), fill, 40.5), PumpEvent(at("23:41:00"), "Sleep", 400.0), apart), history.pumpEvents())
        // One over midnight is an event of both days.
        assertEquals(PumpEvent(at("23:40:00"), fill, 10.5), history.pumpEvents(until = midnight).first())
        assertEquals(listOf(second, apart), history.pumpEvents(midnight))
    }

    @Test
    fun aBolusSaysWhoStartedItAndWhetherItsSizeWasChanged() {
        val bolus = BolusEvent(at("08:00:00"), requested = 5.0, foodUnits = 3.0, correctionUnits = 1.5)
        assertEquals(0.5, bolus.overrideGap!!, 0.0)
        for (none in listOf(bolus.copy(options = 1), bolus.copy(extended = 1), bolus.copy(requested = null), bolus.copy(foodUnits = null), bolus.copy(correctionUnits = null))) {
            assertNull(none.overrideGap)
        }
        assertEquals(listOf(null, false, false, false, true, false, false, true, false, null), (listOf(null) + (0..8)).map { bolus.copy(options = it).automatic })
    }

    @Test
    fun carbsWithNoGramsAreOnlyUnknownOnes() {
        fun entry(grams: Double?, certainty: String, source: String = "manual") = CarbEntry(1, at("08:00:00"), grams, certainty, source, null, at("08:00:00"))
        entry(null, "unknown")
        entry(12.0, "unknown")
        entry(12.0, "exact", "low-prompt")
        for (wrong in listOf({ entry(null, "exact") }, { entry(12.0, "sure") }, { entry(12.0, "exact", "guess") })) {
            assertThrows(IllegalArgumentException::class.java) { wrong() }
        }
    }

    @Test
    fun aHistoryWithNothingInItHasNoLatestTimeOrDays() {
        val empty = History { sql, _ -> if ("max(" in sql) listOf(listOf(null, null)) else emptyList() }
        assertNull(empty.latestReadingOrBasal())
        assertNull(empty.latestRecord())
        assertNull(empty.readingDays())
        assertNull(empty.programmedBasalBefore(at("08:00:00")))
        assertEquals(emptyList<Snapshot>(), empty.snapshots)
    }

    @Test
    fun aStretchIsReadAsTheWholeHistoryCutThere() {
        val store = Database()
        // Two slots over the edges, one that starts before and one that ends after, and a site change at each edge.
        for ((clock, bg) in listOf("07:58:30" to 90.0, "07:59:30" to null, "08:00:30" to 91.0, "08:06:00" to 95.0, "08:59:50" to null, "09:00:40" to 99.0, "09:02:00" to 99.0, "09:05:00" to 97.0)) {
            store.add("cgm_readings", "t" to "2026-12-01 $clock", "bg" to bg)
        }
        for ((n, clock) in listOf("07:59:59", "08:00:00", "08:59:59", "09:00:00").withIndex()) {
            val t = "t" to "2026-12-01 $clock"
            store.add("basal_events", t, "delivery_type" to "profileDelivery", "basal_rate" to n)
            store.add("bolus_events", t, "insulin" to n)
            store.add("pump_events", t, "event_type" to PumpEvent.SITE_CHANGE)
            store.add("carb_entries", t, "grams" to n, "certainty" to "exact", "source" to "manual", "created_at" to "2026-12-01 $clock")
        }
        val (from, until) = at("08:00:00") to at("09:00:00")
        val (whole, part) = History(store) to History(store, from, until)
        assertEquals(listOf(CgmReading(at("08:06:00"), 95.0)), part.readings())
        assertEquals(whole.readings(from, until), part.readings())
        assertEquals(whole.basal(from, until), part.basal())
        assertEquals(whole.boluses(from, until), part.boluses())
        assertEquals(whole.pumpEvents(from, until), part.pumpEvents())
        assertEquals(whole.carbEntries(from, until), part.carbEntries())
        assertEquals(listOf(2, 2, 2, 2), listOf(part.basal(), part.boluses(), part.pumpEvents(), part.carbEntries()).map { it.size })
    }

    @Test
    fun theLastSnapshotIsReadAlone() {
        val store = Database()
        assertNull(History(store).latestSnapshot)
        for ((clock, profile) in listOf("08:00:00" to 1, "09:00:00" to 1, "09:00:00" to 2)) {
            store.add("profile_settings", "captured_at" to "2026-12-01 $clock", "idp" to profile, "active_idp" to 2, "segments_json" to "[]")
        }
        assertEquals(History(store).snapshots.last(), History(store).latestSnapshot)
        assertEquals(2, History(store).latestSnapshot!!.profiles.size)
    }
}
