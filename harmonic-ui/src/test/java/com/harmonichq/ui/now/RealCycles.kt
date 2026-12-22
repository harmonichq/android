package com.harmonichq.ui.now

import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend

/**
 * Three real cycles of Connor's, for the pictures of Now's forecast chart (#205), by his say-so of 2026-12-22
 * (docs/HARMONIC.md): [readings] every five minutes up to the cycle's, what the pump forecast [in15] and [in30]
 * minutes after it, and Harmonic's [line] from it, lowest [lowestInMinutes] on. They hold values only: every time is a made-up one of [NOW_MS]'s.
 */
class RealCycle(private val readings: List<Int>, private val in15: Int, private val in30: Int, private val line: List<Int>, private val lowestInMinutes: Int) {
    /** Now with this cycle on its chart, and everything else as [inRange] makes it up. */
    fun now(pumps: Boolean = true): NowState {
        val at = NOW_MS - 3 * 60_000L
        return inRange().copy(
            readings = readings.mapIndexed { i, g -> GlucoseReading(at - (readings.size - 1 - i) * 5 * 60_000L, g, Trend.FLAT) },
            forecastOnChart = true,
            forecast = noBolus().copy(
                bloodSugar = readings.last(), lowest = line.min(), lowestInMinutes = lowestInMinutes, line = line, pumps = if (pumps) ForecastNow.Pumps(in15, in30) else null,
            ),
        )
    }
}

/** Level throughout. */
val quiet = RealCycle(
    listOf(
        137, 133, 135, 133, 131, 131, 131, 131, 131, 131, 132, 132, 132, 132, 134, 134, 132, 132, 133, 132, 129, 129,
        127, 128, 133, 138, 136, 135, 137, 137, 135, 139, 139, 139, 138, 138,
    ),
    in15 = 136, in30 = 137,
    listOf(
        137, 136, 136, 135, 135, 134, 134, 134, 134, 134, 134, 134, 134, 135, 135, 135, 136, 136, 137, 138, 138, 139,
        140, 141,
    ),
    lowestInMinutes = 50,
)

/** Going down, then level: Lowest is mid-line. */
val dip = RealCycle(
    listOf(
        165, 160, 152, 148, 146, 144, 140, 148, 158, 160, 172, 165, 169, 176, 176, 174, 175, 183, 175, 169, 174, 176,
        175, 180, 175, 174, 170, 167, 170, 170, 169, 169, 166, 164, 163, 156,
    ),
    in15 = 147, in30 = 139,
    listOf(
        154, 150, 147, 144, 142, 140, 138, 136, 135, 134, 133, 132, 132, 132, 132, 132, 133, 133, 134, 134, 135, 136,
        137, 138,
    ),
    lowestInMinutes = 70,
)

/** Going up: Lowest is the first point, five minutes ahead. */
val climb = RealCycle(
    listOf(
        124, 132, 139, 149, 152, 149, 153, 151, 145, 137, 136, 135, 139, 136, 131, 125, 115, 99, 90, 85, 87, 95, 100,
        103, 101, 102, 102, 101, 101, 96, 91, 92, 94, 98, 101, 106,
    ),
    in15 = 114, in30 = 123,
    listOf(
        108, 111, 114, 117, 120, 123, 126, 129, 132, 135, 138, 141, 144, 147, 150, 152, 155, 157, 160, 162, 164, 167,
        169, 171,
    ),
    lowestInMinutes = 5,
)
