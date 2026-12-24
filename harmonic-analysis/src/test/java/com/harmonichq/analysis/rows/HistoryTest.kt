package com.harmonichq.analysis.rows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.time.Duration.Companion.minutes

/** What the reads make of rows that neither made-up history has. That they give Python's answers is [RowsComparisonTest]'s to show. */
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
}
