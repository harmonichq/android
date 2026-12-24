package com.harmonichq.analysis.overview

import com.harmonichq.analysis.python.median
import com.harmonichq.analysis.python.quantiles
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rules.HIGH
import com.harmonichq.analysis.rules.LOW
import com.harmonichq.analysis.rules.Windows
import kotlin.time.Duration.Companion.days

/** How much of the day one point of the profile stands for, in minutes. */
private const val BIN = 15

/** A point is worked out from the readings of this many minutes either side of its middle, on any day. */
private const val REACH = 45

/** A point with readings from fewer days than this is not drawn. */
private const val DAYS_NEEDED = 8

private const val DAY = 24 * 60

/** Overview's glucose through the day, by the days of each window. */
fun timeOfDay(windows: Windows): Map<Int, Map<String, Any?>> = Windows.DAYS.associateWith { days ->
    mapOf(
        "target_range" to mapOf("low" to LOW.toInt(), "high" to HIGH.toInt()),
        "pooled" to windows.end?.let { end -> profile(windows.readings.filter { it.t >= end - days.days }) },
    )
}

private fun profile(readings: List<CgmReading>): Map<String, Any?> {
    val byMinute = readings.groupBy { it.t.minuteOfDay }
    return mapOf("bin_minutes" to BIN, "bins" to (0 until DAY step BIN).map { minute ->
        val values = ArrayList<Double>()
        // A reading over midnight counts for the night it is part of.
        val nights = HashSet<Long>()
        // The middle is half a minute from any whole one, so one more minute is within reach after it than before.
        for (at in minute + BIN / 2 + 1 - REACH..minute + BIN / 2 + REACH) {
            for (reading in byMinute[Math.floorMod(at, DAY)].orEmpty()) {
                values += reading.bg!!
                nights += reading.t.day - Math.floorDiv(at, DAY)
            }
        }
        mapOf("minute" to minute, "supported" to (nights.size >= DAYS_NEEDED)) + spread(values)
    })
}

/** The middle value, and the edges of the middle half and of the middle four fifths. One value alone is all of them. */
private fun spread(values: List<Double>): Map<String, Double?> {
    val hundredths = if (values.size > 1) quantiles(values, 100) else null
    fun at(percent: Int) = if (hundredths == null) values.firstOrNull() else hundredths[percent - 1]
    return mapOf("median" to values.takeIf { it.isNotEmpty() }?.let(::median), "p10" to at(10), "p25" to at(25), "p75" to at(75), "p90" to at(90))
}
