package com.harmonichq.analysis.rows

import com.harmonichq.analysis.python.round

/** A setting that a profile can have several values of in a day. [key] is its name in the history and in the app's answers. */
enum class Parameter(val key: String) {
    BASAL_RATE("basal_rate"), CORRECTION_FACTOR("isf"), CARB_RATIO("carb_ratio"), TARGET("target_bg")
}

/** The [value] of a setting from [start], in minutes since midnight, until the next. */
data class Programmed(val start: Int, val value: Double)

data class ProfileSegment(val start: Int, val basalRate: Double, val correctionFactor: Int, val carbRatio: Double, val target: Int) {
    operator fun get(parameter: Parameter): Double = when (parameter) {
        Parameter.BASAL_RATE -> basalRate
        Parameter.CORRECTION_FACTOR -> correctionFactor.toDouble()
        Parameter.CARB_RATIO -> carbRatio
        Parameter.TARGET -> target.toDouble()
    }
}

/** One of the pump's profiles. [number] is the pump's own for it. */
data class Profile(
    val number: Int,
    val segments: List<ProfileSegment>,
    val name: String? = null,
    /** How long the pump counts insulin as on board. */
    val insulinMinutes: Int? = null,
    /** Whether the pump asks for carbs, not units. */
    val carbEntry: Boolean = false,
    val maxBolus: Double? = null,
) {
    fun schedule(parameter: Parameter): List<Programmed> = segments.map { Programmed(it.start, it[parameter]) }
}

/**
 * One of Control-IQ's sleep schedules, in minutes since midnight. It runs past midnight where [end] is not after
 * [start]. [days] are those it starts on, 0 for Monday.
 */
data class SleepSchedule(val start: Int, val end: Int, val days: List<Int>)

/** The pump's settings as they were read from it at [capturedAt]. */
data class Snapshot(val capturedAt: WallTime, val activeProfile: Int, val profiles: List<Profile>, val sleep: List<SleepSchedule> = emptyList()) {
    fun profile(number: Int): Profile? = profiles.firstOrNull { it.number == number }

    /** The active profile's values. Empty where the pump named a profile that it does not have. */
    fun schedule(parameter: Parameter): List<Programmed> = profile(activeProfile)?.schedule(parameter).orEmpty()
}

/** A change seen between two snapshots, dated at the later one: the first that shows it. */
sealed interface SettingChange {
    val at: WallTime

    data class Switch(override val at: WallTime, val from: Int, val to: Int) : SettingChange
    data class Edit(override val at: WallTime, val profile: Int, val parameter: Parameter, val before: List<Programmed>, val after: List<Programmed>) : SettingChange
}

/** What changed from each of [snapshots] to the next, oldest first. A profile seen for the first time is no change. */
fun changes(snapshots: List<Snapshot>): List<SettingChange> = snapshots.sortedBy { it.capturedAt }.zipWithNext { before, now ->
    buildList {
        if (before.activeProfile != now.activeProfile) add(SettingChange.Switch(now.capturedAt, before.activeProfile, now.activeProfile))
        for (profile in now.profiles) {
            val was = before.profile(profile.number) ?: continue
            for (parameter in Parameter.entries) {
                val old = was.schedule(parameter)
                val new = profile.schedule(parameter)
                if (old != new) add(SettingChange.Edit(now.capturedAt, profile.number, parameter, old, new))
            }
        }
    }
}.flatten()

/** A part of the day, in minutes since midnight. It runs past midnight where [end] is not after [start]. */
data class DayPart(val start: Int, val end: Int) {
    operator fun contains(minute: Int): Boolean = if (end > start) minute in start until end else minute >= start || minute < end
}

/** The value in force at each of [minutes] of the day. Before the first of [schedule], the last applies. Nulls where it is empty. */
fun inForce(schedule: List<Programmed>, minutes: Iterable<Int>): List<Double?> {
    val sorted = schedule.sortedWith(compareBy(Programmed::start, Programmed::value))
    return minutes.map { minute -> (sorted.lastOrNull { it.start <= minute } ?: sorted.lastOrNull())?.value }
}

/** The value in force at each of the day's 48 half hours. */
fun halfHours(schedule: List<Programmed>): List<Double?> = inForce(schedule, List(48) { it * 30 })

/** The settings that differ between two profiles at any half hour of the day. */
fun differences(old: Profile, new: Profile): List<Parameter> =
    Parameter.entries.filter { halfHours(old.schedule(it)) != halfHours(new.schedule(it)) }

/** [rate] at the step that the pump takes a basal rate in. */
fun basalAtPumpStep(rate: Double): Double = round(rate, 3)

/** [ratio] at the step that the pump takes a carb ratio in: 0.1 g below 10, and whole grams from there. */
fun carbRatioAtPumpStep(ratio: Double): Double = round(ratio, if (ratio < 10) 1 else 0)

/** Which correction factor turns a meal's miss into units. */
class CorrectionFactors private constructor(private val snapshots: List<Snapshot>, private val fixed: Double?) {
    /** The bolus's own, or else the profile's at that time of day in the last snapshot before it. A meal without either is not converted. */
    constructor(snapshots: List<Snapshot>) : this(snapshots.sortedBy { it.capturedAt }, null)

    /** One value for every bolus. */
    constructor(fixed: Double) : this(emptyList(), fixed)

    fun at(bolus: BolusEvent): Double? {
        if (fixed != null) return fixed.takeIf { it > 0 }
        bolus.correctionFactor?.takeIf { it > 0 }?.let { return it }
        val snapshot = snapshots.lastOrNull { it.capturedAt <= bolus.t } ?: return null
        return inForce(snapshot.schedule(Parameter.CORRECTION_FACTOR), listOf(bolus.t.minuteOfDay)).single()?.takeIf { it > 0 }
    }
}
