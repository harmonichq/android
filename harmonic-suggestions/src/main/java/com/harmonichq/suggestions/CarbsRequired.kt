package com.harmonichq.suggestions

import com.harmonichq.suggestions.ForecastSuggestion.round
import kotlin.math.max
import kotlin.math.min

/** What [CarbsRequired] says at a reading. */
sealed interface CarbsAnswer {
    /** [grams] to eat to stay out of a low, 1 or more, with what they were worked out from. */
    data class Needed(
        val grams: Int,
        /** The glucose [grams] were worked from, in mg/dL: where the insulin on board alone would take it. */
        val headingTo: Int,
        /** How soon the forecast goes under [lowThreshold], in minutes; 0 when glucose already is. */
        val lowInMinutes: Int,
        /** In mg/dL: the mean of any readings close to the newest. */
        val bloodSugar: Double,
        /** The pump's own On board, in units. */
        val onBoard: Double,
        /** In grams, worked out by [CarbsOnBoard]. */
        val carbsOnBoard: Double,
        /** The grams entered that [carbsOnBoard] are what is left of. */
        val carbsEntered: Double,
        /** The forecasts 5, 10 and so on to 120 minutes ahead, in mg/dL. */
        val line: List<Double>,
        /** In mg/dL. */
        val lowThreshold: Double,
        /** As used, in units an hour. */
        val basalRate: Double,
        /** As used, in mg/dL per unit. */
        val correctionFactor: Double,
        /** As used, in grams per unit. */
        val carbRatio: Double,
    ) : CarbsAnswer

    /** Worked out, and no carbs are needed, or the reading says nothing about glucose. [carbsOnBoard] is in grams. */
    data class None(val carbsOnBoard: Double) : CarbsAnswer

    /** It could not be worked out. [error] is set for [ForecastAnswer.Cause.FAILED]. */
    data class NoAnswer(val cause: ForecastAnswer.Cause, val error: Exception? = null) : CarbsAnswer
}

/**
 * Carbs needed at a reading: oref0 v0.7.1's carbs required (`determine-basal.js` lines 822 to 902),
 * by its line numbers, on Harmonic's forecast (docs/adr/adr-177-forecast-suggestions.md, "ADR 190").
 *
 * The grams are worked from glucose less what the pump's On board will take off it, which is arithmetic
 * and not a forecast. Harmonic's line gives only what oref0's forecast gave: how soon glucose goes low,
 * and the low point once the arithmetic falls under 40.
 */
object CarbsRequired {
    /** The answer for [inputs], with the pump's last bolus counted in them. [onBoard] is the pump's own On board figure at the reading, in units, or null when it is not known. */
    fun at(inputs: SuggestionInputs, onBoard: Double?): CarbsAnswer = try {
        answer(inputs, onBoard)
    } catch (e: Exception) {
        CarbsAnswer.NoAnswer(ForecastAnswer.Cause.FAILED, e)
    }

    private fun answer(inputs: SuggestionInputs, onBoard: Double?): CarbsAnswer {
        val basis = ForecastSuggestion.basis(inputs, onBoard) { return CarbsAnswer.NoAnswer(it) }
        val carbs = CarbsOnBoard.of(inputs)
        if (carbs == null || basis.line.any { it.isNaN() }) return CarbsAnswer.NoAnswer(ForecastAnswer.Cause.VALUE_MISSING)
        if (basis.unusable != null) return CarbsAnswer.None(carbs.grams)

        val glucose = basis.status.glucose
        val scheduled = basis.scheduled
        val startingFigure = round(glucose - basis.onBoard * scheduled.correctionFactor, 1) // line 412
        val minutes = minutesToLow(glucose, basis.line, scheduled.lowThreshold)
        val required = required(startingFigure, round(basis.line.min(), 1), minutes, scheduled, carbs)
        if (!required.asked) return CarbsAnswer.None(carbs.grams)
        return CarbsAnswer.Needed(
            required.grams, required.headingTo, minutes, glucose, basis.onBoard, carbs.grams, carbs.entered,
            basis.line, scheduled.lowThreshold, scheduled.basalRate, scheduled.correctionFactor, scheduled.carbRatio,
        )
    }

    /** Five minutes for each step to the first point under [lowThreshold], [glucose] now being the first; 240 with none (lines 829 and 851 to 858). oref0 rounds the points first (line 651). */
    internal fun minutesToLow(glucose: Double, line: List<Double>, lowThreshold: Double): Int {
        val first = (listOf(glucose) + line).indexOfFirst { round(it, 1) < lowThreshold }
        return if (first == -1) 240 else 5 * first
    }

    /** [asked] is whether [grams] are asked for. [headingTo] is the figure they were worked from. */
    internal class Required(val grams: Int, val headingTo: Int, val asked: Boolean)

    /**
     * The arithmetic itself. [startingFigure] is where the insulin on board alone takes glucose, and
     * [lowest] the forecast's low point, both whole mg/dL; [minutes] is how soon the forecast is low.
     */
    internal fun required(startingFigure: Double, lowest: Double, minutes: Int, scheduled: Scheduled, carbs: CarbsOnBoard): Required {
        val headingTo = if (startingFigure < 40) min(lowest, startingFigure) else startingFigure // lines 822 to 825
        val undershoot = scheduled.lowThreshold - headingTo // line 826
        // What cutting the basal to zero until then gives back.
        val zeroBasalEffect = scheduled.basalRate * scheduled.correctionFactor * minutes / 60 // line 891
        // The last quarter of what was entered is not counted on; both are rounded as meal/total.js lines 127 and 131 do.
        val carbsCounted = max(0.0, round(carbs.grams, 1) - 0.25 * round(carbs.entered, 1000)) // line 893
        val riseFromAGram = scheduled.correctionFactor / scheduled.carbRatio // line 477
        val grams = round((undershoot - zeroBasalEffect) / riseFromAGram - carbsCounted, 1).toInt() // lines 894 and 896
        return Required(grams, headingTo.toInt(), asked = grams >= 1 && minutes <= 45) // line 900
    }
}
