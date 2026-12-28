package com.harmonichq.watch.simulator

import com.harmonichq.android.HarmonicSuggestions
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.suggestions.CarbsAnswer
import com.harmonichq.suggestions.ForecastAnswer
import com.harmonichq.suggestions.ForecastAnswer.Figures
import com.harmonichq.suggestions.Glucose
import com.harmonichq.suggestions.ProfileSegment
import com.harmonichq.suggestions.PumpLog
import com.harmonichq.suggestions.PumpProfile
import com.harmonichq.suggestions.SuggestionInputs
import com.harmonichq.suggestions.SuggestionLimits
import com.harmonichq.data.HarmonicData
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Debug builds only. A made-up forecast, carbs on board, suggested bolus and Carbs needed for the
 * watch simulator link. What they do once they are up, their notifications included, is the app's own:
 * [HarmonicSuggestions] over the simulated pump and the made-up readings.
 */
class MadeUpAdvice(private val pump: SimulatedPump, private val glucose: MadeUpGlucose, private val requests: () -> BolusRequests) {
    enum class Asks { NOTHING, BOLUS, CARBS }

    /** What is asked for from the next reading on. */
    @Volatile var asks = Asks.NOTHING
    /** The suggested bolus, in hundredths of a unit. */
    @Volatile var hundredths = 30
    /** The grams of Carbs needed. */
    @Volatile var grams = 5
    /** Whether it is a muted time, whatever the clock says. */
    @Volatile var quiet = false

    internal fun sources() = HarmonicSuggestions.Sources(
        feed = { glucose },
        pump = pump,
        askPump = { app, messages ->
            HarmonicData.pumpClockRead(app, SimulatedPump.pumpTime(), Instant.now())
            messages.forEach(pump::send)
        },
        requests = { requests() },
        log = { PumpLog { emptyMap() } },
        inputs = { _, at, _, _ ->
            val reading = glucose.changes.value!!
            Result.success(
                SuggestionInputs(
                    at, listOf(Glucose(Instant.ofEpochMilli(reading.timeMs), reading.mgdl!!.toDouble())), emptyList(), emptyList(), emptyList(),
                    PumpProfile(listOf(ProfileSegment(0, 0.8, 40.0, 10.0, 110.0))), SuggestionLimits(10.0),
                ),
            )
        },
        carbsNeeded = { inputs ->
            if (asks != Asks.CARBS) CarbsAnswer.None(CARBS_ON_BOARD)
            else line(inputs, 58.0).let { CarbsAnswer.Needed(grams, 25, inputs.glucose.last().mgdl, CARBS_ON_BOARD, it, 70.0, 40.0, 10.0) }
        },
        workOut = { inputs, _, _ ->
            val lowest = when (asks) { Asks.NOTHING -> 112.0; Asks.BOLUS -> 142.0; Asks.CARBS -> 58.0 }
            val figures = Figures(lowest, 0.64, 0.3, line(inputs, lowest), inputs.glucose.last().mgdl, 110.0, 40.0, atMaxOnBoard = false, bolusWait = false)
            if (asks == Asks.BOLUS) ForecastAnswer.Amount(hundredths, figures) else ForecastAnswer.None(ForecastAnswer.Stop.TOO_SMALL, figures)
        },
        roundRuns = { false },
        carbWrites = MutableStateFlow(0L),
        quiet = { _, _ -> quiet },
    )

    /** From the reading in a straight line to [lowest] in an hour, then up a little. */
    private fun line(inputs: SuggestionInputs, lowest: Double): List<Double> {
        val from = inputs.glucose.last().mgdl
        return (1..24).map { if (it <= 12) from + (lowest - from) * it / 12 else lowest + (it - 12) }
    }

    private companion object {
        const val CARBS_ON_BOARD = 12.0
    }
}
