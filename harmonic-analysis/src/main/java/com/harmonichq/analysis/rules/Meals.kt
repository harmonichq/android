package com.harmonichq.analysis.rules

import com.harmonichq.analysis.python.sum
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.WallTime
import kotlin.time.Duration.Companion.minutes

/**
 * A meal: its first bolus, and every later one for the same food. It is timed, and its settings are read, at the first.
 * [boluses] is in time order.
 */
data class Meal(val boluses: List<BolusEvent>) {
    val first: BolusEvent get() = boluses[0]
    val t: WallTime get() = first.t

    /** Whether the pump finished any of its boluses. */
    val completed: Boolean get() = boluses.any { it.completion == COMPLETED && it.units != null && it.units > 0 }

    /** The carbs of the boluses that the pump did not stop, or of all where it stopped each one: a stopped bolus is given again with the same carbs. */
    val carbs: Double
        get() = sum(boluses.filter { it.completion == COMPLETED || it.completion == null }.ifEmpty { boluses }.map { it.carbs!! })

    /** What all its boluses gave. Null where none has an amount. */
    val units: Double? get() = boluses.mapNotNull { it.units }.ifEmpty { null }?.let(::sum)

    private companion object {
        const val COMPLETED = "Completed"
    }
}

private const val MEAL_CARBS = 10.0
private val SAME_MEAL = 30.minutes
private val PEAK_WITHIN = 180.minutes

/**
 * The meals among [boluses], both in time order. A bolus with 10 g or more starts a meal, and any other up to 30 minutes
 * after that first one is part of it.
 */
fun meals(boluses: List<BolusEvent>): List<Meal> {
    val meals = ArrayList<MutableList<BolusEvent>>()
    for (bolus in boluses) {
        if (bolus.carbs == null || bolus.carbs < MEAL_CARBS) continue
        val open = meals.lastOrNull()
        if (open != null && bolus.t <= open[0].t + SAME_MEAL) open += bolus else meals += mutableListOf(bolus)
    }
    return meals.map(::Meal)
}

/** The first of [this] that starts after [t], where a meal at [t] stops counting for what follows. */
fun List<Meal>.nextAfter(t: WallTime): Meal? = getOrNull(firstIndex { it.t > t })

/** The highest reading in the three hours after a meal at [t], or up to the [next] one if that is sooner. Of two as high, the first. */
fun mealPeak(t: WallTime, next: WallTime?, readings: List<CgmReading>): CgmReading? {
    val end = (t + PEAK_WITHIN).let { if (next != null && next < it) next else it }
    return readings.between(t, end).filter { it.bg != null && it.t > t }.maxByOrNull { it.bg!! }
}
