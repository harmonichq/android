package com.harmonichq.suggestions

import java.time.Duration
import java.time.Instant
import kotlin.math.roundToInt

/**
 * What the rules work from at one moment. [SuggestionHistory] builds it from Harmonic's
 * store; docs/suggestions.md says where each part comes from.
 *
 * Times of day (the profile's segments) are read on this process's clock zone:
 * [PumpProfile.onPhoneClock] moves the pump's onto it.
 */
data class SuggestionInputs(
    val now: Instant,
    /** CGM readings with a value. A reading with no value is a gap, and is left out; the phone passes the sensor's LOW as 40. */
    val glucose: List<Glucose>,
    /** Every bolus delivered: Connor's own and Control-IQ's automatic ones. */
    val boluses: List<Bolus>,
    /** What the pump delivered as basal, row by row, at the rate it actually ran. */
    val basal: List<BasalDelivery>,
    /** Carbs logged, and those entered with each of [boluses]. */
    val carbs: List<Carbs>,
    val profile: PumpProfile,
    val settings: SuggestionLimits,
    /** The sensor's newest reading has no value and is left out (HIGH), so the newest in [glucose] is not what Now shows. */
    val newestHasNoValue: Boolean = false,
    /** A stop of the pump whose missed basal a suggested bolus may make up (#378); null with none. */
    val stop: BasalStop? = null,
    /** The pre-bolus that is pending, whose target a suggested bolus aims at (#399); null with none. */
    val preBolus: PreBolusAim? = null,
    /** The units an extended bolus that runs is still to give: asked for, and not yet in [boluses] (#324). */
    val toCome: Double = 0.0,
)

/** A pending pre-bolus's own [target], in mg/dL, and when its 30 minutes are [until]. */
data class PreBolusAim(val target: Int, val until: Instant)

/** [accepted] is false for a reading the pump rejected. */
data class Glucose(val time: Instant, val mgdl: Double, val accepted: Boolean = true)

/** [pumpId] is the number the pump gave it; null where that was not read. [later] is for a piece of an extended bolus's later part, some five minutes of it. */
data class Bolus(val time: Instant, val units: Double, val pumpId: Int? = null, val later: Boolean = false)

/**
 * [unitsPerHour] ran from [start] for [minutes]. [profileUnitsPerHour] is the profile's rate recorded
 * with it, null when none was.
 */
data class BasalDelivery(
    val start: Instant,
    val minutes: Double,
    val unitsPerHour: Double,
    val profileUnitsPerHour: Double? = null,
)

/** [deliveredShare] is, for carbs [CarbSource.WITH_BOLUS], the bolus's delivered over requested units. */
data class Carbs(
    val time: Instant,
    val grams: Double,
    val source: CarbSource = CarbSource.LOGGED,
    val deliveredShare: Double = 1.0,
)

enum class CarbSource { WITH_BOLUS, LOGGED }

/** The pump's active profile: its segments by start time. */
data class PumpProfile(val segments: List<ProfileSegment>) {
    /** This profile by the phone's time of day, when the pump, which runs it by its own, is [ahead] of the phone. */
    fun onPhoneClock(ahead: Duration): PumpProfile {
        val minutes = (ahead.seconds / 60.0).roundToInt()
        val moved = segments.map { it.copy(startMinute = Math.floorMod(it.startMinute - minutes, DAY)) }.sortedBy { it.startMinute }
        // Midnight falls in the segment that began last the day before.
        val whole = if (moved.isEmpty() || moved.first().startMinute == 0) moved else listOf(moved.last().copy(startMinute = 0)) + moved
        return copy(segments = whole)
    }

    /** The scheduled rate at [minute] of the day; one before midnight or past the next is taken round. */
    fun basalRateAt(minute: Int): Double? = segmentAt(minute)?.basalRate

    /** The segment in force at [minute] of the day, taken round the same way. */
    fun segmentAt(minute: Int): ProfileSegment? = Math.floorMod(minute, DAY).let { m -> segments.lastOrNull { it.startMinute <= m } }

    private companion object {
        const val DAY = 24 * 60
    }
}

/** A [profile] and the engine's stamp of when it was captured, which every sync does, changed or not. */
data class CapturedProfile(val profile: PumpProfile, val capturedAt: String)

/** One segment of the pump's profile, from [startMinute] after midnight until the next one. */
data class ProfileSegment(
    val startMinute: Int,
    val basalRate: Double,
    /** mg/dL per unit. */
    val isf: Double,
    /** grams per unit. */
    val carbRatio: Double,
    val targetBg: Double,
)

/** The limits a suggested bolus is held to: [maxOnBoard], the pump's On board it may go up to, in units, and Largest, in [largestMinutes] of basal. */
data class SuggestionLimits(val maxOnBoard: Double, val largestMinutes: Int = 30)
