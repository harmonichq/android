package com.harmonichq.analysis.rules

import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.WallTime
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.min

/**
 * How insulin wears off: it acts most [peakMinutes] after it is given, and has gone after [minutes]. [peakMinutes] is
 * above zero and under half of [minutes].
 */
class InsulinCurve(peakMinutes: Double, val minutes: Double) {
    private val tau = peakMinutes * (1 - peakMinutes / minutes) / (1 - 2 * peakMinutes / minutes)
    private val a = 2 * tau / minutes
    private val s = 1 / (1 - a + (1 + a) * exp(-minutes / tau))

    /** The part of a dose, from 0 to 1, that is still to act [after] minutes from when it was given. */
    fun left(after: Double): Double = when {
        after <= 0 -> 1.0
        after >= minutes -> 0.0
        else -> 1 - s * (1 - a) * ((after * after / (tau * minutes * (1 - a)) - after / tau - 1) * exp(-after / tau) + 1)
    }

    companion object {
        /** For an amount of insulin on board: near what the pump works out. The basal analysis has a shorter one of its own. */
        val ACCOUNTING = InsulinCurve(75.0, 300.0)
    }
}

/** An amount of insulin given at one moment. */
data class Dose(val t: WallTime, val units: Double)

/**
 * The insulin on board from boluses alone. An extended bolus is spread evenly over the time it took, all of it: the
 * history has only the part given at once (#324), and that part is what is spread.
 */
class BolusOnBoard(private val boluses: List<BolusEvent>, private val curve: InsulinCurve) {
    private class Part(val t: WallTime, val units: Double, val bolus: Int)

    private val parts = boluses.flatMapIndexed { i, bolus -> bolus.doses().map { Part(it.t, it.units, i) } }.sortedBy { it.t }

    fun at(t: WallTime): Double {
        var total = 0.0
        for (part in actingAt(t)) total += left(part, t)
        return total
    }

    /** What each bolus still has on board at [t], the most first, and of two with the same the later. */
    fun byBolusAt(t: WallTime): List<Pair<BolusEvent, Double>> {
        val byBolus = LinkedHashMap<Int, Double>()
        for (part in actingAt(t)) {
            val left = left(part, t)
            if (left > 0) byBolus[part.bolus] = (byBolus[part.bolus] ?: 0.0) + left
        }
        return byBolus.map { (i, left) -> boluses[i] to left }
            .sortedWith(compareByDescending<Pair<BolusEvent, Double>> { it.second }.thenByDescending { it.first.t })
    }

    private fun actingAt(t: WallTime) = parts.between(t - wallMinutes(curve.minutes), t) { it.t }

    private fun left(part: Part, t: WallTime) = part.units * curve.left(t.minutesSince(part.t))

    private fun BolusEvent.doses(): List<Dose> {
        val units = units
        if (units == null || units <= 0) return emptyList()
        val minutes = extendedMinutes ?: 0
        if (immediatePercent == null || immediatePercent >= 100 || minutes <= 0) return listOf(Dose(t, units))
        // Five minutes of it at a time, each in the middle of its five.
        val count = ceil(minutes / STEP).toInt()
        var placed = 0.0
        return List(count) { i ->
            val start = i * STEP
            val end = min((i + 1) * STEP, minutes.toDouble())
            val share = if (i == count - 1) units - placed else (units * (end - start) / minutes).also { placed += it }
            Dose(t + wallMinutes((start + end) / 2), share)
        }
    }

    private companion object {
        const val STEP = 5.0
    }
}

/** What each basal record gave, all of it at the record's time. */
fun basalDoses(basal: List<BasalEvent>): List<Dose> = basal.mapNotNull {
    val units = (it.rate ?: 0.0) * (it.minutes ?: 0.0) / 60
    if (units > 0) Dose(it.t, units) else null
}

/** How much of the insulin in [doses] acted between two moments. */
class InsulinActivity(doses: List<Dose>, private val curve: InsulinCurve) {
    private val doses = doses.filter { it.units > 0 }.sortedWith(compareBy({ it.t }, { it.units }))

    fun units(from: WallTime, to: WallTime): Double {
        var total = 0.0
        for (dose in doses.between(from - wallMinutes(curve.minutes), to) { it.t }) {
            total += dose.units * (curve.left(from.minutesSince(dose.t)) - curve.left(to.minutesSince(dose.t)))
        }
        return total
    }
}
