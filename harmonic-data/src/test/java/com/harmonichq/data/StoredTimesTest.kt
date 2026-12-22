package com.harmonichq.data

import com.harmonichq.clock.PumpClock
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The times the store's writer is handed stay as they were before the clock also kept the pump's
 * offset (#181). Each expected line is what main at 36bd7f17 gave for the same made-up measurements.
 */
class StoredTimesTest {
    private val pacific = ZoneId.of("America/Los_Angeles")
    private val pumpOffset = ZoneOffset.ofHours(-8)

    private fun pump(at: Instant) = at.epochSecond + pumpOffset.totalSeconds - 1199145600L

    /** The times written for a bolus every half hour from three hours before [change] to three after, after measurements before and after it, read back from the text main saved. */
    private fun written(change: String, after: ZoneId): String {
        val at = Instant.parse(change)
        fun PumpClock.read(minutes: Long, slowSec: Long) = (at + Duration.ofMinutes(minutes)).let { measured(pump(it) - slowSec, it) }
        val before = PumpClock.unmeasured(pacific).read(-150, 40).read(-60, 55)
        val clock = PumpClock.decode(after, before.encode().substringBefore("|")).read(10, 57).read(70, 70)
        return (-6..6).joinToString("\n") { i ->
            val record = PumpEvents.record(BolusCompletedHistoryLog(pump(at + Duration.ofMinutes(30L * i)), 100L + i, 3, 5, 1f, 1f, 1f), clock)!!
            "${record["pumpTimeSec"]} ${record["epochSec"]}"
        }
    }

    @Test
    fun withNoChange() = assertEquals(
        """
            598708800 1797883200
            598710640 1797885040
            598712440 1797886840
            598714240 1797888640
            598716055 1797890455
            598717855 1797892255
            598719655 1797894055
            598721455 1797895855
            598723255 1797897655
            598725070 1797899470
            598726870 1797901270
            598728670 1797903070
            598730470 1797904870
        """.trimIndent(),
        written("2026-12-21T23:00:00Z", pacific),
    )

    @Test
    fun afterAMoveEast() = assertEquals(
        """
            598708800 1797872400
            598710640 1797874240
            598712440 1797876040
            598714240 1797877840
            598716055 1797879655
            598717855 1797881455
            598719655 1797883255
            598732257 1797895857
            598734057 1797897657
            598735870 1797899470
            598737670 1797901270
            598739470 1797903070
            598741270 1797904870
        """.trimIndent(),
        written("2026-12-21T23:00:00Z", ZoneId.of("America/New_York")),
    )

    @Test
    fun afterAMoveWest() = assertEquals(
        """
            598708800 1797890400
            598710640 1797892240
            598712440 1797894040
            598714240 1797895840
            598716055 1797897655
            598717855 1797899455
            598719655 1797901255
            598714257 1797895857
            598716057 1797897657
            598717870 1797899470
            598719670 1797901270
            598721470 1797903070
            598723270 1797904870
        """.trimIndent(),
        written("2026-12-21T23:00:00Z", ZoneId.of("Pacific/Honolulu")),
    )

    @Test
    fun acrossTheAutumnChange() = assertEquals(
        """
            594338400 1793509200
            594343840 1793514640
            594345640 1793516440
            594347440 1793518240
            594349255 1793520055
            594351055 1793521855
            594349255 1793523655
            594351055 1793525455
            594356455 1793530855
            594354670 1793529070
            594356470 1793530870
            594358270 1793532670
            594360070 1793534470
        """.trimIndent(),
        written("2026-11-01T09:00:00Z", pacific),
    )

    @Test
    fun acrossTheSpringChange() = assertEquals(
        """
            573778800 1772953200
            573780640 1772955040
            573782440 1772956840
            573784240 1772958640
            573786055 1772960455
            573787855 1772962255
            573793255 1772964055
            573795055 1772965855
            573793255 1772964055
            573798670 1772969470
            573800470 1772971270
            573802270 1772973070
            573804070 1772974870
        """.trimIndent(),
        written("2026-03-08T10:00:00Z", pacific),
    )
}
