package com.harmonichq.suggestions

import com.harmonichq.suggestions.ForecastSuggestion.round

/** What [CarbsRequired] says at a reading. */
sealed interface CarbsAnswer {
    /** [grams] to eat to stay out of a low, 1 or more, with what they were worked out from. */
    data class Needed(
        val grams: Int,
        /** How soon [line] goes under [lowThreshold], in minutes; 0 when glucose already is. */
        val lowInMinutes: Int,
        /** In mg/dL: the mean of any readings close to the newest. */
        val bloodSugar: Double,
        /** In grams, worked out by [CarbsOnBoard]. Shown beside [grams], which do not come from it. */
        val carbsOnBoard: Double,
        /** The forecasts 5, 10 and so on to 120 minutes ahead, in mg/dL. */
        val line: List<Double>,
        /** In mg/dL. */
        val lowThreshold: Double,
        /** As used, in mg/dL per unit. */
        val correctionFactor: Double,
        /** As used, in grams per unit. */
        val carbRatio: Double,
    ) : CarbsAnswer {
        /** The lowest point of [line], in mg/dL, which [grams] were worked from: the chart's Lowest. */
        val lowest: Double get() = line.min()
    }

    /** Worked out, and no carbs are needed, or the reading says nothing about glucose. [carbsOnBoard] is in grams. */
    data class None(val carbsOnBoard: Double) : CarbsAnswer

    /** It could not be worked out. [error] is set for [ForecastAnswer.Cause.FAILED]. */
    data class NoAnswer(val cause: ForecastAnswer.Cause, val error: Exception? = null) : CarbsAnswer
}

/**
 * Carbs needed at a reading, worked out from Harmonic's forecast line alone
 * (docs/adr/adr-177-forecast-suggestions.md, "ADR 190"): asked for when the line goes low within
 * [WITHIN_MINUTES], and as many grams as lift its lowest point to the low threshold.
 *
 * The insulin given, the basal the pump cut and the carbs entered with a bolus are in the line
 * already, so none of them is counted again here.
 */
object CarbsRequired {
    /** The answer for [inputs], with the pump's last bolus counted in them. */
    fun at(inputs: SuggestionInputs): CarbsAnswer = try {
        answer(inputs)
    } catch (e: Exception) {
        CarbsAnswer.NoAnswer(ForecastAnswer.Cause.FAILED, e)
    }

    private fun answer(inputs: SuggestionInputs): CarbsAnswer {
        val basis = ForecastSuggestion.basis(inputs) { return CarbsAnswer.NoAnswer(it) }
        val carbsOnBoard = CarbsOnBoard.of(inputs)
        if (carbsOnBoard == null || basis.line.any { it.isNaN() }) return CarbsAnswer.NoAnswer(ForecastAnswer.Cause.VALUE_MISSING)
        val none = CarbsAnswer.None(carbsOnBoard)
        if (basis.unusable != null) return none

        val glucose = basis.status.glucose
        val scheduled = basis.scheduled
        val steps = (listOf(glucose) + basis.line).indexOfFirst { it < scheduled.lowThreshold }
        if (steps == -1 || steps * 5 > WITHIN_MINUTES) return none
        val grams = round((scheduled.lowThreshold - basis.line.min()) * scheduled.carbRatio / scheduled.correctionFactor, 1).toInt()
        if (grams < 1) return none
        return CarbsAnswer.Needed(
            grams, steps * 5, glucose, carbsOnBoard, basis.line, scheduled.lowThreshold, scheduled.correctionFactor, scheduled.carbRatio,
        )
    }

    private const val WITHIN_MINUTES = 45
}
