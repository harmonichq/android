package com.harmonichq.oref

import java.time.Duration
import java.time.Instant
import kotlin.math.roundToInt

/**
 * What oref0 is asked at one moment. [Oref0History.inputsAt] builds it from Harmonic's
 * store; docs/oref0.md says where each part comes from.
 *
 * Times of day (the profile's segments) are read on this process's clock zone, as
 * oref0 itself reads them: [PumpProfile.onPhoneClock] moves the pump's onto it.
 */
data class Oref0Inputs(
    val now: Instant,
    /** CGM readings with a value. A reading with no value is a gap, and is left out; the phone passes the sensor's LOW as 40. */
    val glucose: List<Glucose>,
    /** Every bolus delivered: Connor's own and Control-IQ's automatic ones. */
    val boluses: List<Bolus>,
    /** What the pump delivered as basal, row by row, at the rate it actually ran. */
    val basal: List<BasalDelivery>,
    val carbs: List<Carbs>,
    val profile: PumpProfile,
    val settings: Oref0Settings,
    /** The sensor's newest reading has no value and is left out (HIGH), so the newest in [glucose] is not what Now shows. oref0 is not given it. */
    val newestHasNoValue: Boolean = false,
)

/** [accepted] is false for a reading the pump rejected. oref0 is given it either way. */
data class Glucose(val time: Instant, val mgdl: Double, val accepted: Boolean = true)

data class Bolus(val time: Instant, val units: Double)

/**
 * [unitsPerHour] ran from [start] for [minutes]. [profileUnitsPerHour] is the profile's rate recorded
 * with it, null when none was; oref0 is not given it.
 */
data class BasalDelivery(
    val start: Instant,
    val minutes: Double,
    val unitsPerHour: Double,
    val profileUnitsPerHour: Double? = null,
)

/**
 * [deliveredShare] is, for carbs [CarbSource.WITH_BOLUS], the bolus's delivered over requested units.
 * oref0 is given neither it nor the [source]: it counts every carb in full.
 */
data class Carbs(
    val time: Instant,
    val grams: Double,
    val source: CarbSource = CarbSource.LOGGED,
    val deliveredShare: Double = 1.0,
)

enum class CarbSource { WITH_BOLUS, LOGGED }

/** The pump's active profile: its segments by start time, and its insulin duration. */
data class PumpProfile(val segments: List<ProfileSegment>, val insulinHours: Double) {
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

/**
 * How oref0 is set up. [maxIob] and [maxBasal] have no safe default, so they are asked
 * for. [preferences] are oref0's own preference names over oref0's defaults; [ADVISOR]
 * holds what the advisor sets.
 */
data class Oref0Settings(
    /** oref0's `max_iob`: it suggests nothing that would take IOB above this. */
    val maxIob: Double,
    /** oref0's `max_basal`, for its informational temp basal only. */
    val maxBasal: Double,
    val preferences: Map<String, Any> = ADVISOR,
) {
    companion object {
        /**
         * Microboluses whenever oref0's own checks allow them, with unannounced-meal
         * detection, in the pump's 0.05 U steps. The rest is oref0's defaults.
         */
        val ADVISOR: Map<String, Any> = mapOf(
            "enableSMB_always" to true,
            "enableUAM" to true,
            "bolus_increment" to 0.05,
            "curve" to "rapid-acting",
        )
    }
}
