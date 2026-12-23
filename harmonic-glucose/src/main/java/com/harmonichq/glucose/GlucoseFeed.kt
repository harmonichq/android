package com.harmonichq.glucose

import kotlinx.coroutines.flow.StateFlow

/**
 * The current glucose reading and the ones before it, from the pump first, then the paired
 * sensor when the pump's reading is late, and Dexcom Share when no sensor can be asked or it
 * missed (ADR 124).
 */
interface GlucoseFeed {
    /** The newest reading not after the phone's clock, or null when there is none. */
    fun latest(): GlucoseReading?

    /** Readings from [sinceMs] (epoch milliseconds) up to the phone's clock, oldest first. */
    fun since(sinceMs: Long): List<GlucoseReading>

    /** Those of [since] no later than [untilMs]. */
    fun between(sinceMs: Long, untilMs: Long): List<GlucoseReading> = since(sinceMs).filter { it.timeMs <= untilMs }

    /** The newest reading, updated as readings arrive from either source. */
    val changes: StateFlow<GlucoseReading?>
}

data class GlucoseReading(
    /** When the sensor took the reading, by Dexcom's clock or the pump's moved onto the phone's, epoch milliseconds. */
    val timeMs: Long,
    /** mg/dL, or null when Dexcom reports LOW or HIGH ([bound]) and has no number. */
    val mgdl: Int?,
    /** Dexcom's own trend arrow; null when Dexcom gives none. */
    val trend: Trend?,
    val bound: Bound = Bound.NONE,
    /** When this phone first received the reading, epoch milliseconds. */
    val arrivedMs: Long = timeMs,
) {
    init {
        require((mgdl == null) == (bound != Bound.NONE)) { "A reading has a number exactly when it is not LOW or HIGH" }
    }
}

/**
 * The newest reading from the pump and from Dexcom Share, and the newest of any source ([current]),
 * none after the phone's clock. [current] is the pump's when its time is [pump]'s, Share's when it is
 * [share]'s, and otherwise the paired sensor's: no two readings share a time.
 */
data class NewestReadings(val pump: GlucoseReading?, val share: GlucoseReading?, val current: GlucoseReading?)

/** Dexcom's seven trend arrows. */
enum class Trend(val arrow: String) {
    DOUBLE_UP("⇈"),
    SINGLE_UP("↑"),
    FORTY_FIVE_UP("↗"),
    FLAT("→"),
    FORTY_FIVE_DOWN("↘"),
    SINGLE_DOWN("↓"),
    DOUBLE_DOWN("⇊");

    companion object {
        /**
         * The arrow for the rate the sensor sends, in tenths of mg/dL per minute, 127 meaning none,
         * on xDrip's thresholds (Dex_Constants.TREND_ARROW_VALUES).
         */
        fun fromRate(tenthsPerMinute: Int): Trend? = when {
            tenthsPerMinute == 127 -> null
            tenthsPerMinute > 35 -> DOUBLE_UP
            tenthsPerMinute > 20 -> SINGLE_UP
            tenthsPerMinute > 10 -> FORTY_FIVE_UP
            tenthsPerMinute > -10 -> FLAT
            tenthsPerMinute > -20 -> FORTY_FIVE_DOWN
            tenthsPerMinute > -35 -> SINGLE_DOWN
            else -> DOUBLE_DOWN
        }
    }
}

/** Dexcom shows LOW under 40 mg/dL and HIGH over 400. */
enum class Bound {
    NONE, BELOW, ABOVE;

    companion object {
        /**
         * Dexcom's sensor range. Dexcom's official API sends 39 for LOW and 401
         * for HIGH; that Share does the same is not documented.
         */
        const val LOW_LIMIT = 40
        const val HIGH_LIMIT = 400

        /** Where a sensor's value falls: LOW under [LOW_LIMIT], HIGH over [HIGH_LIMIT]. */
        fun of(mgdl: Int): Bound = when {
            mgdl < LOW_LIMIT -> BELOW
            mgdl > HIGH_LIMIT -> ABOVE
            else -> NONE
        }
    }
}

/**
 * Dexcom Share's state, which the Dexcom page shows. A [stopped] state asks
 * Dexcom nothing until the next sign-in, so nothing needs to keep running for it.
 */
enum class FeedState(val stopped: Boolean = false) {
    /** No Dexcom account is signed in. */
    SIGNED_OUT(stopped = true),
    /** Readings are coming in. */
    WORKING,
    /** The phone cannot reach the internet. */
    NO_INTERNET,
    /** Dexcom's server errs or does not answer. */
    DEXCOM_NOT_ANSWERING,
    /** Dexcom refused the username or password. */
    WRONG_PASSWORD(stopped = true),
    /** Dexcom refused the sign-in after too many attempts. */
    ACCOUNT_LOCKED(stopped = true),
    /** Dexcom answered the sign-in some other way than success. */
    SIGN_IN_REFUSED(stopped = true),
    /** Signed in, but Share has no recent readings: Share is off, or the sensor is not sending. */
    NO_READINGS,
}
