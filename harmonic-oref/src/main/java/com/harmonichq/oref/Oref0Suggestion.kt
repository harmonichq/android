package com.harmonichq.oref

/**
 * oref0's answer at one moment. It is advice only: nothing here is ever sent to the pump.
 */
data class Oref0Suggestion(
    /** The microbolus oref0 suggests now, in units; 0.0 when it suggests none. */
    val smbUnits: Double,
    /** oref0's own explanation, as it wrote it. */
    val reason: String,
    /** Where oref0 expects glucose to end up, in mg/dL. */
    val eventualBg: Double?,
    /** oref0's predicted glucose curves, one value per 5 minutes from now. */
    val predictions: Predictions,
    /** Insulin oref0 says is needed beyond what is on board, in units. */
    val insulinReq: Double?,
    /** Glucose oref0 worked from, mg/dL. */
    val bg: Double?,
    /** Insulin on board oref0 counted, in units: boluses plus basal above or below the profile. */
    val iob: Double?,
    /** Carbs on board oref0 counted, in grams. */
    val cob: Double?,
    /**
     * The temp basal oref0 would set. The pump takes no temp basal from Harmonic, and
     * Control-IQ runs the basal, so this is shown for understanding only.
     */
    val informationalTempBasal: TempBasal?,
    /** Set when oref0 could not work out an answer (for example, no recent glucose). */
    val error: String?,
    /** What oref0 logged while working, capped. */
    val log: List<String>,
    /** The carbs oref0 asks for to stay out of a low its zero-basal forecast still reaches; null when it asks for none. */
    val carbsReq: CarbsReq? = null,
    /** The settings oref0 worked with; null when it had no reading to work from. */
    val used: Used? = null,
    /** oref0 held a microbolus back because one was given in the last few minutes, as its reason says. */
    val bolusJustGiven: Boolean = false,
)

/** What oref0 worked with: [target] in mg/dL, [carbRatio] in grams and [correctionFactor] in mg/dL per unit, [maxOnBoard] in units. */
data class Used(val target: Double, val carbRatio: Double, val correctionFactor: Double, val maxOnBoard: Double)

/**
 * oref0's `carbsReq`: [grams] to eat, served only when its forecast falls below its low threshold
 * within 45 minutes even with the basal cut to zero. [withinMinutes] is how soon, as oref0 writes it
 * in its reason ("15 add'l carbs req w/in 25m"); null if that text is missing.
 */
data class CarbsReq(val grams: Int, val withinMinutes: Int?)

/** oref0's four forecasts, each starting with the reading it used: insulin only, zero temp, with carbs, and unannounced meal. Absent ones are null. */
data class Predictions(
    val iob: List<Double>?,
    val zeroTemp: List<Double>?,
    val cob: List<Double>?,
    val uam: List<Double>?,
)

data class TempBasal(val unitsPerHour: Double, val minutes: Double)
