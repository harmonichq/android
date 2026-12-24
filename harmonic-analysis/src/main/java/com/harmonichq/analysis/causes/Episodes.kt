package com.harmonichq.analysis.causes

import com.harmonichq.analysis.detectors.REBOUNDED
import com.harmonichq.analysis.detectors.isCorrection
import com.harmonichq.analysis.detectors.mealAt
import com.harmonichq.analysis.detectors.overTreatedLow
import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.HIGH
import com.harmonichq.analysis.rules.High
import com.harmonichq.analysis.rules.LOW
import com.harmonichq.analysis.rules.Low
import com.harmonichq.analysis.rules.Meal
import com.harmonichq.analysis.rules.Span
import com.harmonichq.analysis.rules.between
import com.harmonichq.analysis.rules.highs
import com.harmonichq.analysis.rules.lows
import com.harmonichq.analysis.rules.meals
import com.harmonichq.analysis.rules.reboundAfter
import com.harmonichq.analysis.rules.suspends
import kotlin.time.Duration.Companion.minutes

/** Something that happened at [t], and that an episode is made of. It reaches from [start] to [end]. */
sealed interface Happening {
    val t: WallTime
    val start: WallTime get() = t
    val end: WallTime get() = t
}

data class MealEaten(val meal: Meal) : Happening {
    override val t get() = meal.t
    override val end get() = t + 300.minutes
}

data class CorrectionGiven(val bolus: BolusEvent) : Happening {
    override val t get() = bolus.t
}

/** A low. Where its [reboundApart], the rebound is a [Rebounded] of its own, and the low is left with what brought it on. */
data class WentLow(val low: Low, val reboundApart: Boolean = false) : Happening {
    override val t get() = low.nadir.t
    override val start get() = low.start
    override val end get() = low.end
}

data class WentHigh(val high: High) : Happening {
    override val t get() = high.peak.t
    override val start get() = high.start
    override val end get() = high.end
}

/** The rebound of a [low] that was treated with too much, from when glucose was back in range. */
data class Rebounded(val low: Low, val peak: CgmReading, override val start: WallTime, override val end: WallTime) : Happening {
    override val t get() = peak.t
}

data class Suspended(val span: Span) : Happening {
    override val t get() = span.start
    override val end get() = span.end
}

/** All that happened, in time order. The lists are too. */
private fun happenings(readings: List<CgmReading>, basal: List<BasalEvent>, boluses: List<BolusEvent>): List<Happening> {
    val meals = meals(boluses).associateBy { it.t }
    return buildList {
        for (bolus in boluses) {
            meals[bolus.t]?.let { if (it.first === bolus) add(MealEaten(it)) }
            if (bolus.isCorrection) add(CorrectionGiven(bolus))
        }
        lows(readings).mapTo(this) { WentLow(it) }
        highs(readings).mapTo(this, ::WentHigh)
        suspends(basal).mapTo(this, ::Suspended)
    }.sortedBy { it.t }.sortedBy { it.start }
}

/** What happened close together, by when each starts. */
internal class Group(val all: List<Happening>) {
    val start: WallTime = all[0].start
    val end: WallTime = all.maxOf { it.end }
}

/**
 * Everything that happened in groups, each to be given one cause: what is up to 90 minutes apart, five hours of it at
 * most. A group is cut where glucose was back in range between two stories, and before a low that rebounded. A low that
 * was treated with too much and that also has [ownCause] is cut from its rebound, so that both are told.
 */
internal fun groups(
    readings: List<CgmReading>,
    basal: List<BasalEvent>,
    boluses: List<BolusEvent>,
    ateNothing: (Low) -> Boolean,
    ownCause: (Group) -> Boolean,
): List<Group> = together(happenings(readings, basal, boluses))
    .flatMap { betweenStories(it, readings) }
    .flatMap { beforeRebounds(it, readings, boluses) }
    .flatMap { group -> reboundApart(group, readings, boluses, ateNothing, ownCause) }

private fun together(happenings: List<Happening>): List<Group> {
    val groups = ArrayList<MutableList<Happening>>()
    var end = WallTime(0)
    for (next in happenings) {
        val open = groups.lastOrNull()
        if (open != null && next.start - end <= 90.minutes && next.end - open[0].start <= 300.minutes) {
            open += next
            end = maxOf(end, next.end)
        } else {
            groups += mutableListOf(next)
            end = next.end
        }
    }
    return groups.map(::Group)
}

private fun betweenStories(group: Group, readings: List<CgmReading>): List<Group> {
    val stories = group.all.filter { it is MealEaten || it is CorrectionGiven || it is WentHigh }
    for ((left, right) in stories.zipWithNext()) {
        val trough = trough(left, right, readings) ?: continue
        val (before, after) = group.all.partition { it.start <= trough }
        if (after.isNotEmpty()) return listOf(Group(before)) + betweenStories(Group(after), readings)
    }
    return listOf(group)
}

/** The lowest that glucose was in range between two stories, if it was out of range in both. */
private fun trough(left: Happening, right: Happening, readings: List<CgmReading>): WallTime? {
    fun within(from: WallTime, to: WallTime) = if (from >= to) emptyList() else readings.between(from, to).filter { it.bg != null && it.t > from && it.t < to }
    val (inRange, out) = within(left.start, right.t).partition { it.bg!! in LOW..HIGH }
    if (out.isEmpty() || within(right.t, right.end).none { it.bg!! !in LOW..HIGH }) return null
    return inRange.minByOrNull { it.bg!! }?.t
}

/** Here the rebound is not cut short at a next meal, as it is where the low is judged. */
private fun beforeRebounds(group: Group, readings: List<CgmReading>, boluses: List<BolusEvent>): List<Group> {
    val cut = group.all.withIndex().indexOfFirst { (i, it) ->
        i > 0 && it is WentLow && !mealAt(it.t, boluses) && (reboundAfter(it.t, readings)?.peak?.bg ?: 0.0) >= REBOUNDED
    }
    if (cut < 0) return listOf(group)
    return listOf(Group(group.all.subList(0, cut))) + beforeRebounds(Group(group.all.subList(cut, group.all.size)), readings, boluses)
}

private fun reboundApart(
    group: Group,
    readings: List<CgmReading>,
    boluses: List<BolusEvent>,
    ateNothing: (Low) -> Boolean,
    ownCause: (Group) -> Boolean,
): List<Group> {
    for (one in group.all) {
        if (one !is WentLow || ateNothing(one.low)) continue
        val (silence, rebound) = overTreatedLow(one.low, readings, boluses)
        if (silence != null) continue
        val peak = rebound!!.peak!!
        val back = readings.between(one.t, peak.t).filter { it.bg != null && it.t > one.t && it.bg in LOW..HIGH }.minByOrNull { it.bg!! } ?: continue
        val lowAlone = Group(group.all.map { if (it === one) one.copy(reboundApart = true) else it })
        if (ownCause(lowAlone)) return listOf(lowAlone, Group(listOf(Rebounded(one.low, peak, back.t, rebound.end))))
    }
    return listOf(group)
}
