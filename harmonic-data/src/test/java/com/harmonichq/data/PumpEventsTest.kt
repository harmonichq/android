package com.harmonichq.data

import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusRequestedMsg1HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.ControlIQUserModeChangeHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLogParser
import com.jwoglom.pumpx2.pump.messages.response.historyLog.NewDayHistoryLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.harmonichq.clock.PumpClock
import com.jwoglom.pumpx2.pump.messages.response.historyLog.DexcomG7CGMHistoryLog
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Made-up pump records, read back from their bytes as the phone reads the pump's:
 * ControlX2's `HistoryLogItem.parse()` picks the class by the stored type id and
 * parses the bytes with it.
 */
class PumpEventsTest {
    private val phoenix = ZoneId.of("America/Phoenix")

    private fun fromBytes(typeId: Int, cargo: ByteArray, clock: PumpClock = PumpClock.unmeasured(phoenix)) = PumpEvents.record(
        HistoryLogParser.LOG_MESSAGE_IDS[typeId]!!.getDeclaredConstructor().newInstance().apply { parse(cargo) }, clock)

    /** A time on the pump's wall clock: seconds since 2008. */
    private fun pump(wall: String) = LocalDateTime.parse(wall).toEpochSecond(ZoneOffset.UTC) - 1199145600L

    /** A pump record's 26 bytes: little-endian type, pump time and sequence number, then [shorts] at their offsets. */
    private fun record(typeId: Int, seq: Long, time: Long, vararg shorts: Pair<Int, Int>): ByteArray {
        val b = ByteArray(26)
        fun put(at: Int, v: Long, n: Int) = repeat(n) { b[at + it] = (v shr (8 * it)).toByte() }
        put(0, typeId.toLong(), 2)
        put(2, time, 4)
        put(6, seq, 4)
        shorts.forEach { (at, v) -> put(at, v.toLong(), 2) }
        return b
    }

    @Test
    fun basalDeliveryKeepsDeliveredAndProgrammedRatesApart() {
        // pumpX2's own builder disagrees with its parser here, so the bytes are written out:
        // source at 10, delivered at 14, programmed at 16, Control-IQ's at 18, temp at 20.
        val cargo = record(279, 42L, 1_000L, 10 to 3, 14 to 850, 16 to 700, 18 to 840, 20 to 0)
        assertEquals(
            mapOf(
                "name" to "LidBasalDelivery", "seqNum" to 42L, "pumpTimeSec" to 1_000L, "epochSec" to 1199145600L + 1_000L + 7 * 3600, "ownTimeSec" to 1_000L,
                "commandedRateSourceRaw" to 3, "commandedRate" to 850, "profileBasalRate" to 700,
                "algorithmRate" to 840, "tempRate" to 0,
            ),
            fromBytes(279, cargo),
        )
    }

    @Test
    fun bolusAmountsAreThePumpsFloatExactly() {
        val record = fromBytes(20, BolusCompletedHistoryLog(1_000L, 43L, 3, 77, 0.5f, 1.15f, 1.15f).cargo)!!
        assertEquals("LidBolusCompleted", record["name"])
        assertEquals(77, record["bolusId"])
        assertEquals(3, record["completionStatusRaw"])
        // What tconnectsync reads from the same float, so both feeds store the same number.
        assertEquals(1.149999976158142, record["insulinDelivered"])
        assertNotEquals(1.15, record["insulinDelivered"])
    }

    @Test
    fun bolusRequestCarriesCarbsAndTheCarbRatioForTheJoin() {
        val record = fromBytes(64, BolusRequestedMsg1HistoryLog(1_000L, 41L, 77, 1, true, 45, 142, 0.5f, 9_000L).cargo)!!
        assertEquals("LidBolusRequestedMsg1", record["name"])
        assertEquals(77, record["bolusId"])
        assertEquals(45, record["carbAmount"])
        assertEquals(142, record["bg"])
        assertEquals(9_000L, record["carbRatioRaw"])
    }

    @Test
    fun exerciseCarriesItsPlannedMinutes() {
        val cargo = ControlIQUserModeChangeHistoryLog.buildCargo(1_000L, 44L, 2, 0, 0, 0, 0, 0, 0, 60, 0)
        val record = fromBytes(229, cargo)!!
        assertEquals("LidAaUserModeChange", record["name"])
        assertEquals(2, record["currentUserModeRaw"])
        assertEquals(60, record["exerciseTime"])
    }

    /** Issue #325: of a bolus sent from the app, only its start and its end say what was on board. */
    @Test
    fun aBolusStartHasTheInsulinOnBoard() {
        val started = fromBytes(55, BolusActivatedHistoryLog(1_000L, 45L, 77, 0, 3.5f, 4f).cargo)!!
        assertEquals(listOf("LidBolusActivated", 77, 3.5), listOf(started["name"], started["bolusId"], started["iob"]))
    }

    @Test
    fun everyListedTypeBecomesARecordAndOthersAreSkipped() {
        for (id in PumpEvents.TYPE_IDS) {
            assertNotNull("type $id", fromBytes(id, ByteArray(26)))
        }
        assertNull(PumpEvents.record(NewDayHistoryLog(), PumpClock.unmeasured(phoenix)))
    }

    /**
     * Issue #86: with the pump's clock 2.5 minutes slow, a bolus it dates 17:17 is stored at
     * 17:19:30 and a reading it dates 17:15 at 17:17:30, on the phone's clock like Dexcom's.
     */
    @Test
    fun recordsAreDatedOnThePhonesClock() {
        val slow = PumpClock.unmeasured(phoenix).measured(pump("2026-12-17T17:00:00"), LocalDateTime.parse("2026-12-17T17:02:30").atZone(phoenix).toInstant())
        val bolus = fromBytes(20, BolusCompletedHistoryLog(pump("2026-12-17T17:17:00"), 43L, 3, 77, 0.5f, 1.15f, 1.15f).cargo, slow)!!
        assertEquals(pump("2026-12-17T17:19:30"), bolus["pumpTimeSec"])
        assertEquals(LocalDateTime.parse("2026-12-17T17:19:30").atZone(phoenix).toEpochSecond(), bolus["epochSec"])
        assertEquals("the pump's own clock, which its profile runs on", pump("2026-12-17T17:17:00"), bolus["ownTimeSec"])

        val g7 = DexcomG7CGMHistoryLog(pump("2026-12-17T17:16:00"), 44L, 0, 1, 1, 1, 1, 120, pump("2026-12-17T17:15:00").toInt(), 1, 1)
        val reading = fromBytes(399, g7.cargo, slow)!!
        assertEquals(pump("2026-12-17T17:17:30"), reading["egvTimeStamp"])
    }

    /**
     * Issue #181: he flies east and the pump keeps its clock. Each record's moment is when it was, beside
     * the record, which stays as it was; a reading the pump filled in later has its own.
     */
    @Test
    fun momentsAreWhenEachRecordWasWhateverThePhonesZoneDidSince() {
        fun at(utc: String) = Instant.parse("2026-12-17T$utc:00Z")
        fun stamp(at: Instant) = at.epochSecond - 7 * 3600 - 1199145600L // the pump stays on Phoenix's time
        val home = listOf("17:00", "17:10", "17:20").fold(PumpClock.unmeasured(phoenix)) { c, t -> c.measured(stamp(at(t)), at(t)) }
        val away = listOf("17:30", "17:40").fold(PumpClock.decode(ZoneId.of("America/New_York"), home.encode())) { c, t -> c.measured(stamp(at(t)), at(t)) }
        val before = BolusCompletedHistoryLog(stamp(at("17:15")), 50L, 3, 77, 0.5f, 1f, 1f)
        val late = DexcomG7CGMHistoryLog(stamp(at("17:36")), 52L, 0, 1, 1, 1, 1, 120, stamp(at("17:05")).toInt(), 1, 1)
        val unstamped = DexcomG7CGMHistoryLog(stamp(at("17:38")), 53L, 0, 1, 1, 1, 1, 121, 0, 1, 1)
        val moments = PumpEvents.moments(listOf(late, unstamped, before), away, at("17:41"))
        assertEquals(mapOf("moment" to at("17:15").epochSecond), moments[before])
        assertEquals(mapOf("moment" to at("17:36").epochSecond, "readingMoment" to at("17:05").epochSecond, "readingPumpTime" to stamp(at("17:05"))), moments[late])
        assertEquals(mapOf("moment" to at("17:38").epochSecond, "readingMoment" to at("17:38").epochSecond, "readingPumpTime" to stamp(at("17:38"))), moments[unstamped])
    }

    /**
     * Issue #181: he flies west, and an hour after landing sets the pump to local time, so the pump's stamps
     * come round again. Handed over at every sync since, each reading keeps the moment it was measured.
     */
    @Test
    fun aReadingKeepsItsMomentWhenThePumpIsSetBack() {
        val east = ZoneId.of("America/New_York")
        val west = ZoneId.of("America/Los_Angeles")
        val landed = Instant.parse("2026-12-17T19:00:00Z")
        for (phase in listOf(0L, 90L)) {
            val set = landed.plusSeconds(3600)
            fun stamp(at: Instant) = at.epochSecond - 1199145600L - if (at < set) 5 * 3600 else 8 * 3600 + phase
            var clock = PumpClock.unmeasured(east)
            val readings = mutableListOf<Instant>()
            var at = landed.minusSeconds(8 * 3600)
            while (at < landed.plusSeconds(9 * 3600)) {
                if (at == landed) clock = PumpClock.decode(west, clock.encode())
                clock = clock.measured(stamp(at), at)
                readings += at
                val logs = readings.mapIndexed { i, r -> DexcomG7CGMHistoryLog(stamp(r), i.toLong(), 0, 1, 1, 1, 1, 120, stamp(r).toInt() - 10, 1, 1) }
                val moments = PumpEvents.moments(logs, clock, at.plusSeconds(60))
                // The sync at which the pump's clock is first seen changed can still date the last few by the old one.
                if (at >= set.plusSeconds(300) || at < set) for ((r, log) in readings.zip(logs)) {
                    val found = moments.getValue(log).getValue("readingMoment") as Long
                    assertTrue("$phase at $at: $r is ${Instant.ofEpochSecond(found)}", Math.abs(found - (r.epochSecond - 10)) <= 60)
                }
                at = at.plusSeconds(300)
            }
        }
    }
}
