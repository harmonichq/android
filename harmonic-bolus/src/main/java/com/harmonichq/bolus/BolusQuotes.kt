package com.harmonichq.bolus

import kotlin.math.floor

/**
 * Works out a bolus with the pump's own calculator, PumpX2's, as ControlX2's
 * Bolus window uses it. The Bolus panel asks it, and so will the watch's
 * `quote` message. In the app it is ControlX2's calculator over the pump's
 * current bolus settings. Harmonic does not copy its math; a dose of
 * Harmonic's own beside it is allowed (the design doc's 2026-12-18 #116 entry).
 */
fun interface BolusQuotes {
    /**
     * A bolus for [carbs] grams at [bloodSugar] mg/dL, or null when the pump
     * has not given its bolus settings. With no blood sugar the dose is for
     * the carbs alone: no correction, and nothing taken off for insulin on board.
     */
    suspend fun quote(carbs: Int, bloodSugar: Int?): Quote?
}

/**
 * A bolus worked out for [carbs] and [bloodSugar], in hundredths of a unit, as
 * the system spec's messages carry it. [forCarbs], [forBloodSugar] and
 * [onBoard] are the recap's three lines, and they add up to the dose:
 * [forCarbs] + [forBloodSugar] + [onBoard] = [hundredths]. [forBloodSugar] is
 * the calculator's correction, and [onBoard] only the insulin on board it took
 * off for it (zero or less), never more of what the pump reports.
 *
 * [carbRatio] (thousandths of a gram per unit), [target] (mg/dL) and
 * [correctionFactor] (mg/dL per unit) are the pump's, exactly as it reports them.
 */
data class Quote(
    val carbs: Int,
    val bloodSugar: Int?,
    val hundredths: Int,
    val forCarbs: Int,
    val forBloodSugar: Int,
    val onBoard: Int,
    val carbRatio: Long,
    val target: Int,
    val correctionFactor: Int,
) {
    /**
     * This quote with its correction left out (#165): the calculator's own units for the carbs, with
     * nothing for the blood sugar and nothing taken off for insulin on board. It is the dose the
     * calculator gives for the same carbs with no blood sugar.
     */
    fun carbsOnly() = copy(hundredths = forCarbs, forBloodSugar = 0, onBoard = 0)

    companion object {
        /**
         * The quote for the calculator's answer: [total] units, [fromCarbs] for
         * the carbs and [fromBloodSugar] for the blood sugar. The dose and every
         * line are rounded down to the hundredth, so a quote never gives more
         * than the calculator worked out.
         *
         * What the dose holds beyond the carbs is what the correction and
         * insulin on board came to as the calculator applied them. On board is
         * that less the correction: all of it when the correction went in, as
         * much as the correction when insulin on board covered it. Only when the
         * calculator stopped the dose at nothing is the correction itself cut,
         * to what the carbs leave.
         */
        fun of(
            carbs: Int,
            bloodSugar: Int?,
            total: Double,
            fromCarbs: Double,
            fromBloodSugar: Double,
            carbRatio: Long,
            target: Int,
            correctionFactor: Int,
        ): Quote {
            val dose = hundredthsOf(total).coerceAtLeast(0)
            val forCarbs = hundredthsOf(fromCarbs)
            val beyondCarbs = dose - forCarbs
            val correction = maxOf(hundredthsOf(fromBloodSugar), beyondCarbs)
            return Quote(
                carbs, bloodSugar, dose, forCarbs, correction, beyondCarbs - correction,
                carbRatio = carbRatio, target = target, correctionFactor = correctionFactor,
            )
        }

        // A hair over, so 6.7 worked out as 6.6999... stays 6.70.
        private fun hundredthsOf(units: Double) = floor(units * 100 + 1e-6).toInt()
    }
}
