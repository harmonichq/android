package com.harmonichq.ui.now

import com.harmonichq.bolus.Quote
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.pump.DeliveredBolus
import com.harmonichq.ui.pump.PumpStatus

/**
 * Four real moments of Connor's, for the pictures the docs site shows (site/), by Connor's say-so of 2026-12-22
 * (docs/HARMONIC.md): the 24 hours of [readings] before each, five minutes apart with a null where one is
 * missing, the pump's boluses in them, and what Harmonic's rules answered at the last reading, as
 * `ForecastReplayTest` worked it out from the history. They hold values only: every time is a made-up one of [NOW_MS]'s.
 */
class RealMoment(
    private val readings: List<Int?>,
    private val trend: Trend,
    private val bolusMinutesAgo: List<Int>,
    private val lastBolusMilliunits: Long,
    private val onBoard: Double,
    private val basal: Double,
    private val suggested: Int,
    private val carbsNeeded: Int,
    private val lowInMinutes: Int?,
    private val stillNeeded: Int,
    private val bolusInsulinActing: Int,
    private val carbsOnBoard: Int,
    private val target: Int,
    private val correctionFactor: Int,
    private val line: List<Int>,
) {
    private val at = NOW_MS - 3 * 60_000L
    private val lastBolus = DeliveredBolus(bolusMinutesAgo.last(), lastBolusMilliunits, at - bolusMinutesAgo.last() * 60_000L)

    /** The readings, the last one three minutes ago. */
    fun glucose(): List<GlucoseReading> = readings.mapIndexedNotNull { i, g ->
        g?.let { GlucoseReading(at - (readings.size - 1 - i) * 5 * 60_000L, it, if (i == readings.size - 1) trend else Trend.FLAT) }
    }

    /** Now at this moment, with the forecast on its chart and its card live. */
    fun now(): NowState {
        val lowest = line.min()
        return NowState(
            nowMs = NOW_MS,
            zone = java.time.ZoneId.of("UTC"),
            readings = glucose(),
            bolusAllowed = true,
            // Only the last one's amount is known.
            boluses = bolusMinutesAgo.dropLast(1).map { DeliveredBolus(it, 1_000, at - it * 60_000L) } + lastBolus,
            suggestion = if (suggested > 0) Suggestion("s1", suggested, lowest, stillNeeded) else null,
            carbsNeeded = if (carbsNeeded > 0) CarbsNeeded("n1", carbsNeeded, lowest, lowInMinutes) else null,
            forecastOnChart = true,
            forecast = ForecastNow.Answer(
                ranMs = at, readingMs = at, suggested = suggested, carbsNeeded = carbsNeeded, lowInMinutes = lowInMinutes,
                lowest = lowest, lowestInMinutes = 5 * (line.indexOf(lowest) + 1), stillNeeded = stillNeeded,
                bolusInsulinActing = bolusInsulinActing, carbsOnBoard = carbsOnBoard, bloodSugar = readings.last()!!,
                target = target, correctionFactor = correctionFactor, line = line.map { it.toDouble() }, checked = true,
            ),
        )
    }

    /** The pump at this moment: its On board, its last bolus and its basal rate. */
    fun pump(): PumpStatus = connected(onBoard).copy(
        lastBolus = lastBolus,
        basal = basal,
    )

    /** The pump's On board, for the notification. */
    val pumpsOnBoard get() = onBoard
}

/** High after a meal, with insulin acting: 0.25 U suggested. */
val highAndSuggested = RealMoment(
    readings = listOf(81, 77, 75, 72, 72, 69, 79, 89, 100, 116, 126, 122, 127, 127, 132, 140, 151, 156, 163, 174, 178, 191, 186, 171, 164, 172, 178, 174, 168, 162, 158, 156, 148, 135, 125, 116, 106, 101, 95, 91, 83, 76, 73, 71, 74, 67, 66, 78, 95, 113, 142, 156, 158, 168, 165, 162, 166, 170, 169, 168, 170, 170, 171, 173, 170, 161, 159, 154, 153, 148, 143, 135, 129, 123, 118, 115, 113, 108, 102, 97, 95, 103, 109, 123, 122, 123, 136, 141, 151, 164, 177, 188, 182, 188, 188, 176, 152, 127, 111, 99, 88, 78, 71, 65, 61, 60, 70, 89, 113, 127, 148, 169, 180, 193, 207, 213, 228, 240, 247, 250, 252, 256, 252, 246, 234, 216, 202, 188, 175, 164, 159, 151, 141, 137, 137, 140, 144, 143, 140, 140, 144, 147, 147, 148, 145, 144, 141, 141, 138, 141, 136, 128, 127, 130, 134, 137, 139, 141, 149, 153, 143, 130, 132, 133, 135, 141, 147, 154, 173, 188, 182, 195, 194, 184, 183, 183, 183, 184, 181, 183, 170, 161, 161, 166, 166, 169, 172, 173, 172, 170, 164, 163, 164, 165, 165, 166, 168, 169, 169, 171, 172, 172, 176, 178, 176, 172, 169, 168, 166, 164, 161, 158, 158, 159, 160, 161, 164, 160, 155, 158, 150, 150, 150, 151, 151, 152, 152, 157, 162, 165, 146, 143, 137, 136, 135, 133, 139, 139, 124, 122, 121, 126, 130, 124, 120, 120, 118, 123, 114, 100, 101, 108, 119, 109, 100, 96, 94, 93, 90, 90, 84, 89, 93, 103, 113, 123, 129, 133, 135, 136, 137, 141, 144, 152, 156, 156, 158, 162, 165, 171, 178, 185, 188, 187, 195, 195, 199, 209, 206),
    trend = Trend.FLAT,
    bolusMinutesAgo = listOf(1388, 1185, 1122, 1038, 971, 895, 863, 751, 60),
    lastBolusMilliunits = 2963,
    onBoard = 2.33,
    basal = 1.20,
    suggested = 25,
    carbsNeeded = 0,
    lowInMinutes = null,
    stillNeeded = 52,
    bolusInsulinActing = 141,
    carbsOnBoard = 0,
    target = 110,
    correctionFactor = 36,
    line = listOf(209, 210, 211, 211, 212, 212, 213, 213, 212, 211, 210, 208, 206, 204, 202, 200, 197, 195, 192, 190, 187, 184, 182, 179),
)

/** Falling toward a low: 4 g of carbs needed. */
val fallingAndCarbsNeeded = RealMoment(
    readings = listOf(155, 156, 154, 153, 151, 149, 148, 142, 137, 136, 136, 130, 123, 120, 116, 113, 111, 111, 111, 108, 102, 99, 95, 88, 89, 90, 86, 83, 83, 82, 82, 92, 116, 141, 159, 180, 185, 182, 181, 181, 179, 169, 157, 147, 132, 126, 117, 108, 98, 88, 82, 73, 59, 55, 59, 72, 90, 123, 143, 159, 173, 164, 167, 172, 176, 167, 174, 171, 154, 136, 115, 100, 101, 97, 97, 98, 109, 96, 79, 77, 86, 100, 105, 109, 129, 151, 159, 152, 153, 149, 143, 142, 145, 147, 138, 138, 143, 147, 153, 160, 161, 164, 165, 168, 165, 166, 168, 166, 165, 167, 160, 162, 163, 157, 152, 149, 146, 139, 135, 135, 126, 120, 123, 124, 122, 125, 126, 126, 116, 117, 115, 120, 117, 118, 117, 121, 123, 121, 119, 123, 116, 115, 116, 118, 113, 115, 113, 112, 116, 112, 109, 106, 111, 111, 102, 90, 86, 104, 120, 110, 92, 99, 116, 112, 110, 111, 112, 112, 113, 113, 114, 114, 114, 114, 114, 113, 107, 107, 108, 107, 109, 109, 107, 107, 106, 106, 106, 106, 108, 108, 108, 109, 110, 113, 115, 112, 114, 116, 114, 110, 107, 109, 112, 111, 109, 107, 112, 120, 136, 134, 132, 137, 139, 136, 136, 135, 134, 132, 130, 128, 126, 125, 127, 116, 105, 108, 108, 113, 115, 110, 106, 102, 89, 95, 114, 114, 108, 108, 107, 108, 108, 112, 112, 108, 105, 106, 108, 106, 102, 98, 104, 103, 109, 119, 116, 109, 110, 127, 145, 147, 147, 143, 140, 134, 130, 129, 129, 135, 137, 136, 136, 136, 137, 133, 133, 125, 122, 121, 118, 110, 110, 104, 102, 108, 105, 96, 95, 92, 88),
    trend = Trend.FLAT,
    bolusMinutesAgo = listOf(1269, 1133, 184, 3),
    lastBolusMilliunits = 6790,
    onBoard = 0.83,
    basal = 0.00,
    suggested = 0,
    carbsNeeded = 4,
    lowInMinutes = 35,
    stillNeeded = 0,
    bolusInsulinActing = 691,
    carbsOnBoard = 45,
    target = 110,
    correctionFactor = 36,
    line = listOf(85, 83, 82, 80, 79, 77, 74, 72, 70, 67, 65, 63, 61, 58, 56, 55, 53, 52, 51, 51, 50, 50, 50, 51),
)

/** In range and easing down, with nothing to suggest. */
val easingDown = RealMoment(
    readings = listOf(94, 93, 98, 100, 98, 104, 113, 110, 109, 114, 125, 135, 142, 144, 152, 163, 164, 161, 163, 165, 165, 163, 155, 156, 157, 150, 146, 144, 146, 151, 160, 168, 172, 185, 184, 185, 190, 194, 208, 225, 244, 262, 268, 266, 284, 306, 311, 319, 328, 331, 332, 332, 335, 333, 335, 346, 350, 350, 354, 354, 353, 347, 349, 353, 354, 356, 360, 371, 366, 364, 362, 360, 354, 355, 352, 344, 324, 305, 282, 259, 218, 209, 205, 190, 156, 141, 135, 128, 121, 113, 109, 103, 97, 92, 86, 82, 77, 71, 67, 62, 56, 52, 47, 44, 43, 40, null, null, 47, 62, 83, 93, 95, 98, 108, 123, 138, 135, 158, 167, 177, 184, 173, 175, 177, 177, 182, 188, 194, 198, 205, 202, 205, 220, 233, 237, 241, 243, 243, 242, 238, 251, 258, 246, 248, 250, 262, 269, 277, 284, 288, 292, 295, 294, 292, 288, 282, 273, 265, 261, 259, 257, 253, 247, 242, 240, 238, 234, 231, 226, 221, 216, 211, 207, 205, 202, 200, 197, 195, 192, 190, 188, 182, 177, 173, 169, 169, 168, 164, 161, 156, 159, 158, 152, 147, 143, 137, 132, 130, 126, 122, 118, 115, 114, 111, 117, 117, 117, 111, 116, 126, 125, 128, 128, 129, 133, 146, 167, 170, 175, 177, 174, 165, 162, 160, 155, 153, 151, 151, 154, 157, 155, 157, 160, 163, 165, 165, 161, 158, 156, 154, 151, 147, 143, 141, 143, 137, 136, 133, 133, 138, 146, 156, 156, 164, 164, 164, 161, 157, 162, 163, 159, 162, 162, 154, 146, 150, 152, 141, 141, 143, 157, 168, 178, 181, 190, 189, 188, 186, 178, 172, 168, 167, 162, 159, 158, 155, 149, 146),
    trend = Trend.FLAT,
    bolusMinutesAgo = listOf(1360, 1300, 1258, 1226, 1195, 1128, 855, 368, 208, 141, 103, 7),
    lastBolusMilliunits = 2680,
    onBoard = 3.18,
    basal = 0.60,
    suggested = 0,
    carbsNeeded = 0,
    lowInMinutes = null,
    stillNeeded = 0,
    bolusInsulinActing = 364,
    carbsOnBoard = 16,
    target = 110,
    correctionFactor = 36,
    line = listOf(143, 140, 137, 134, 131, 129, 126, 123, 120, 118, 116, 113, 111, 109, 108, 106, 105, 104, 103, 103, 102, 102, 102, 101),
)

/** Falling before a 65 g meal, as the Bolus panel is opened. */
val fallingBeforeMeal = RealMoment(
    readings = listOf(222, 225, 232, 234, 244, 265, 278, 273, 257, 270, 279, 279, 283, 279, 268, 263, 260, 250, 233, 224, 216, 227, 221, 216, 203, 218, 212, 199, 196, 192, 188, 171, 161, 158, 154, 154, 152, 148, 147, 146, 142, 140, 138, 134, 131, 130, 127, 126, 122, 121, 118, 118, 114, 112, 109, 105, 113, 111, 107, 105, 104, 103, 98, 87, 87, 86, 82, 81, 77, 75, 74, 72, 79, 92, 84, 81, 81, 72, 62, 64, 68, 64, 64, 65, 68, 60, 55, 74, 78, 82, 91, 103, 115, 126, 136, 146, 154, 159, 162, 162, 159, 157, 155, 153, 152, 148, 143, 146, 140, 139, 138, 140, 139, 139, 133, 133, 124, 121, 130, 140, 137, 139, 141, 142, 147, 143, 140, 139, 134, 133, 134, 137, 139, 140, 136, 140, 143, 137, 133, 134, 145, 141, 136, 136, 137, 148, 140, 136, 140, 140, 132, 134, 142, 140, 136, 136, 135, 135, 124, 131, 133, 138, 143, 146, 142, 144, 150, 166, 184, 180, 177, 174, 178, 176, 175, 174, 174, 170, 167, 169, 178, 178, 176, 168, 165, 160, 156, 156, 154, 156, 144, 150, 160, 157, 152, 125, 108, 112, 116, 112, 116, 120, 120, 118, 115, 115, 119, 121, 116, 127, 137, 139, 143, 151, 156, 162, 163, 166, 166, 168, 165, 170, 182, 175, 180, 179, 184, 217, 228, 236, 228, 236, 248, 244, 249, 246, 241, 241, 233, 229, 234, 228, 231, 231, 227, 236, 237, 258, 251, 263, 278, 269, 266, 268, 271, 274, 269, 261, 253, 250, 239, 231, 221, 212, 194, 180, 170, 163, 160, 131, 115, 100, 98, 97, 86, 90, 97, 108, 117, 123, 132, 142, 140, 135, 127, 115, 110, 108, 100),
    trend = Trend.FORTY_FIVE_DOWN,
    bolusMinutesAgo = listOf(1415, 1349, 592, 528, 359, 333, 227, 160),
    lastBolusMilliunits = 1464,
    onBoard = 0.26,
    basal = 0.00,
    suggested = 0,
    carbsNeeded = 1,
    lowInMinutes = 35,
    stillNeeded = 0,
    bolusInsulinActing = 8,
    carbsOnBoard = 0,
    target = 110,
    correctionFactor = 36,
    line = listOf(96, 91, 87, 83, 79, 76, 73, 71, 70, 69, 68, 68, 68, 68, 69, 70, 71, 73, 74, 76, 77, 79, 81, 83),
)

/** The pump's calculator for that meal, with the settings then: 5.6 g/U, 36 mg/dL per unit, target 110 and 0.264 U on board. */
fun mealQuote(carbs: Int, bloodSugar: Int?): Quote {
    val forCarbs = carbs / 5.6
    val forBloodSugar = bloodSugar?.let { (it - 110) / 36.0 } ?: 0.0
    return Quote.of(carbs, bloodSugar, forCarbs + forBloodSugar - 0.264, forCarbs, forBloodSugar, 5_600, 110, 36)
}

/** Harmonic's answer for it: its forecast goes to 68, 1.17 U under target, with 0.08 U still acting. */
val mealAnswer = HarmonicAnswer("r1", bloodSugar = 100, lowest = 68, bolusInsulinActing = 8, uncovered = 8, carbsOnBoard = 0, required = 1035, correction = -125, target = 110)
