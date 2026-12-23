package com.harmonichq.ui.overview

import java.time.LocalDateTime

/** The three windows Overview switches between. */
enum class Window(val days: Int) { Days14(14), Days30(30), Days90(90) }

/**
 * The engine's Overview answers as Harmonic's screens see them.
 *
 * Each window keeps its last answer: [answer] gives it at once, and [refresh] asks the engine for
 * all three windows again, replacing each one only when its new answer lands. The engine works
 * the three windows out in one pass, so reading all of them costs no more than one. [answer] is read
 * during composition, so an implementation backs it with Compose state for the page to follow it.
 */
interface OverviewLink {
    /** The last answer for [window], or null before the engine has answered for it once. */
    fun answer(window: Window): OverviewAnswer?

    /**
     * The answers shown are older than the phone's history: newer ones are being worked out in
     * the background, and replace them when they land.
     */
    val updating: Boolean get() = false

    /** Asks the engine for every window again. Called when Overview opens and when the app returns to it. */
    fun refresh()

    /** No engine: nothing answered. */
    object None : OverviewLink {
        override fun answer(window: Window): OverviewAnswer? = null
        override fun refresh() {}
    }
}

/**
 * One window's answers, each exactly as the engine serves it, field for field:
 * [outcomes] from `/api/outcomes?window=`, [timeOfDay] from `/api/explore/time-of-day?days=`,
 * [basal] from `/api/analyze?window=`'s `basal`, null until it is first worked out, [mealSize] from `/api/explore/meal-size?days=`
 * and [insulin] from `/api/explore/insulin?days=`.
 */
data class OverviewAnswer(
    val outcomes: Outcomes,
    val timeOfDay: TimeOfDay,
    val basal: List<BasalSlot>?,
    val mealSize: MealSize,
    val insulin: Insulin,
)

// --- /api/outcomes -------------------------------------------------------------

/** The window's glucose panel and the same panel over the period of the same length before it. */
data class Outcomes(
    val windowDays: Int,
    /** The window's first and last readings; null when it holds none. */
    val spanStart: LocalDateTime?,
    val spanEnd: LocalDateTime?,
    val metrics: Metrics,
    val previous: Previous,
)

data class Previous(
    val windowDays: Int,
    val spanStart: LocalDateTime?,
    val spanEnd: LocalDateTime?,
    val metrics: Metrics,
)

/**
 * The consensus panel, in percent of readings and mg/dL; null when the window holds no readings.
 * The levels nest: [tbrLvl1] (under 70) includes [tbrLvl2] (under 54), and [tarLvl1] (over 180)
 * includes [tarLvl2] (over 250).
 */
data class Metrics(
    val tir: Double?,
    val tbrLvl1: Double?,
    val tbrLvl2: Double?,
    val tarLvl1: Double?,
    val tarLvl2: Double?,
    val meanGlucose: Double?,
    val gmi: Double?,
    val cv: Double?,
    val nReadings: Int,
)

// --- /api/explore/time-of-day ----------------------------------------------------

data class TimeOfDay(
    val targetLow: Int,
    val targetHigh: Int,
    /** Null when the window holds no readings. */
    val pooled: Pooled?,
)

data class Pooled(val binMinutes: Int, val bins: List<ProfileBin>)

/** One time-of-day bin across the window's days: its median and percentiles, mg/dL. Only a supported bin is drawn. */
data class ProfileBin(
    val minute: Int,
    val median: Double,
    val p10: Double,
    val p25: Double,
    val p75: Double,
    val p90: Double,
    val supported: Boolean,
)

// --- /api/analyze: basal --------------------------------------------------------------

/**
 * One of the day's 48 half-hour slots: the programmed rate, the estimate with its range
 * (null for a slot without evidence), and the move the engine stages there, if it asserts one.
 */
data class BasalSlot(
    val slot: Int,
    val current: Double,
    val estimate: BasalEstimate?,
    val assertsMove: Boolean,
    /** "raise" or "lower", as served. */
    val direction: String?,
)

data class BasalEstimate(val value: Double, val lo: Double, val hi: Double)

// --- /api/explore/meal-size --------------------------------------------------------------

data class MealSize(
    /** The hours At 3 h is read at, the engine's own horizon. */
    val horizonHours: Int,
    val sizes: List<MealSizeRow>,
)

/**
 * One meal size: carbs from [carbsFrom] (inclusive) to [carbsTo] (exclusive), either open, over
 * [count] meals. [climb] is how far glucose rose to its peak; [at3h] how far it had moved at the
 * engine's horizon, read from [at3hCount] of those meals (the ones no later meal followed by then).
 */
data class MealSizeRow(
    val carbsFrom: Int?,
    val carbsTo: Int?,
    val count: Int,
    val climb: MealLine,
    val at3hCount: Int,
    val at3h: MealLine,
)

/** One of a size's two lines: its median and its 25th and 75th percentiles, mg/dL; null with no meal. */
data class MealLine(val median: Double?, val p25: Double?, val p75: Double?)

// --- /api/explore/insulin --------------------------------------------------------------

/** Daily averages over the window's days with delivery. */
data class Insulin(
    val deliveryDays: Int,
    val dailyDose: Double?,
    val basal: InsulinPart,
    val bolus: InsulinPart,
    val boluses: Boluses,
    val carbsGrams: Double?,
    val byType: ByType,
    val byMethod: ByMethod,
)

/** Units a day and their share (0 to 1) of the total; null where the engine serves none. */
data class InsulinPart(val units: Double?, val share: Double?)

/** Boluses a day; a share is of [count]. */
data class Boluses(val count: Double?, val manual: BolusCount, val controlIq: BolusCount)

data class BolusCount(val count: Double?, val share: Double?)

data class ByType(val food: InsulinPart, val correction: InsulinPart, val override: InsulinPart, val controlIq: InsulinPart)

data class ByMethod(val standard: InsulinPart, val extended: InsulinPart, val quick: InsulinPart, val controlIq: InsulinPart)
