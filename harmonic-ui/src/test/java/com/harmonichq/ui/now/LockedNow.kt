package com.harmonichq.ui.now

import com.harmonichq.bolus.CurrentBolus
import com.harmonichq.bolus.Outcome
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.pump.PumpStatus
import java.time.Instant
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The phones docs/design/now.md locks (`mockups/now/lock-*.png`), with the curves and values
 * `mockups/redesign.py` draws them from, so a recorded picture can be laid beside each. Every value is made up.
 */
object LockedNow {
    private const val MINUTE = 60_000L
    private fun shape(at: (Double) -> Double) = (0..36).map { at(it.toDouble()).roundToInt() }
    private fun bump(i: Double, at: Double, wide: Double) = exp(-((i - at) / wide).pow(2))
    private fun step(i: Double, at: Double, wide: Double) = 1 / (1 + exp(-(i - at) / wide))

    private val quietLine = shape { 118 + 80 * bump(it, 13.0, 6.0) - 16 * bump(it, 28.0, 5.0) + 27.2 * step(it, 33.0, 1.8) }
    private val fallingLine = shape { 150 + 34 * bump(it, 10.0, 5.0) - 54 * step(it, 27.0, 3.5) }
    private val risingLine = shape { 112 + 100 * step(it, 26.0, 3.6) + 6 * sin(it / 4) - 16 * it / 36 }

    /** [line] five minutes apart, its last [lastAgoMin] minutes ago at [last]. */
    private fun readings(line: List<Int>, last: Int, trend: Trend, lastAgoMin: Int = 3) = (line.dropLast(1) + last).mapIndexed { i, g ->
        GlucoseReading(NOW_MS - (lastAgoMin + 5 * (line.size - 1 - i)) * MINUTE, g, if (i == line.size - 1) trend else Trend.FLAT)
    }

    /** [onBoard] is the pump's that it is shown with: 0.42 U of basal held back is in it. */
    private fun now(line: List<Int>, last: Int, trend: Trend, lowest: Int, carbsOnBoard: Int, onBoard: Double): NowState {
        val ahead = (1..24).map { j -> (if (j <= 10) last + (lowest - last) * sin(PI * j / 20) else lowest + 20 * ((j - 10) / 14.0).pow(1.5)).roundToInt() }
        return inRange().copy(
            readings = readings(line, last, trend),
            boluses = listOf(delivered(135, 2_100), delivered(40, 3_150)),
            forecastOnChart = true,
            forecast = noBolus().copy(bloodSugar = last, lowest = lowest, lowestInMinutes = 50, carbsOnBoard = carbsOnBoard, line = ahead),
            carbsOnBoard = CarbsOnBoard(carbsOnBoard, NOW_MS - 3 * MINUTE),
            insulinOnBoard = told(onBoard + 0.42, -0.42),
        )
    }

    /** Insulin on board told apart at the last reading, with the last bolus, 40 minutes ago, counted. */
    fun told(bolus: Double, basal: Double, newestAgoMin: Int = 40) = InsulinOnBoard(bolus, basal, NOW_MS - 3 * MINUTE, newestAgoMin, NOW_MS - newestAgoMin * MINUTE)

    val pump = connected()

    // lock-a.png
    val quiet = now(quietLine, 142, Trend.FORTY_FIVE_UP, lowest = 104, carbsOnBoard = 12, onBoard = 2.45)
    val quietForecastOff = quiet.copy(forecastOnChart = false)
    val carbsNeeded = now(fallingLine, 96, Trend.FORTY_FIVE_DOWN, lowest = 62, carbsOnBoard = 0, onBoard = 1.10).copy(carbsNeeded = carbsNeeded().copy(lowest = 62))
    val carbsNeededPump = connected(onBoard = 1.10)
    val suggested = now(risingLine, 196, Trend.FORTY_FIVE_UP, lowest = 164, carbsOnBoard = 34, onBoard = 0.80).copy(suggestion = suggested())
    val suggestedPump = connected(onBoard = 0.80)

    // lock-d.png's boluses.
    val bolusesTogether = quiet.copy(boluses = listOf(145 to 2_100L, 137 to 600L, 125 to 400L, 23 to 300L, 17 to 300L, 11 to 300L, 4 to 300L).map { (ago, amount) -> delivered(ago, amount) }, insulinOnBoard = told(2.87, -0.42, newestAgoMin = 4))
    val bolusesTogetherPump = pump.copy(lastBolus = delivered(4, 300))
    val suggestedBolusesTogether = suggested.copy(boluses = bolusesTogether.boluses, insulinOnBoard = told(1.22, -0.42, newestAgoMin = 4))

    // lock-b.png's two phones without a round.
    val preBolus = quiet.copy(preBolus = PreBolus("p1", NOW_MS - 18 * MINUTE, 450, 80, 88))
    val bolusGoingOut = quiet.copy(bolus = CurrentBolus("b1", 670, 45, Outcome.SENT, running = true), forecast = ForecastNow.Paused(ForecastNow.Cause.BolusRunning))

    // slot4.png, with a pre-bolus and a bolus where it draws a round.
    val two = carbsNeeded.copy(preBolus = preBolus.preBolus)
    val three = two.copy(bolus = bolusGoingOut.bolus)

    // ps1.png: #399.
    val suggestedOverPreBolus = suggested.copy(preBolus = PreBolus("p1", NOW_MS - 12 * MINUTE, 210, 80, 88))

    // lock-c.png
    val noReading = quiet.copy(
        readings = readings(quietLine.take(30), quietLine[29], Trend.FLAT, lastAgoMin = 34),
        forecast = ForecastNow.Working,
        carbsOnBoard = CarbsOnBoard(12, NOW_MS - 34 * MINUTE),
    )
    /** Last heard 25 minutes ago. */
    val notConnectedPump: PumpStatus = pump.copy(connected = false, asOf = Instant.ofEpochMilli(NOW_MS - 25 * MINUTE))
    val forecastPaused = quiet.copy(forecast = ForecastNow.Paused(ForecastNow.Cause.BolusRunning))
}
