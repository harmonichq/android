package com.harmonichq.ui.pump

import java.time.Instant
import java.time.LocalDateTime

/**
 * The pump as Harmonic's screens see it: what it last reported, and pairing.
 *
 * The app's implementation reads and pairs through ControlX2; the screens know nothing of it.
 * [status] and [pairing] are read during composition, so an implementation backs them with
 * Compose state for the screens to follow them.
 */
interface PumpLink {
    val status: PumpStatus
    val pairing: Pairing

    /**
     * Asks the pump for what the Devices tab shows: when the tab opens or the app returns to the front
     * with [profile] true, and each minute after with it false. The profile is read only with it true.
     */
    fun refresh(profile: Boolean)

    /** Pairs with the code shown on the pump: six digits, or sixteen characters when [long]. */
    fun pair(code: String, long: Boolean)

    /** After [Pairing.CouldNotConnect]: tries the last code again. */
    fun tryAgain()

    /** He left Pair pump: a Couldn't connect, Code didn't work or Paired is put behind him. */
    fun leave()

    /** No pump: nothing reported, never paired. */
    object None : PumpLink {
        override val status = PumpStatus()
        override val pairing = Pairing.Ready
        override fun refresh(profile: Boolean) {}
        override fun pair(code: String, long: Boolean) {}
        override fun tryAgain() {}
        override fun leave() {}
    }
}

/** Where pairing stands. */
enum class Pairing {
    /** Waiting for a code. */
    Ready,
    /** A code was sent; waiting for the pump. */
    Connecting,
    /** The pump was not found or did not answer. */
    CouldNotConnect,
    /** The pump turned the code down: wrong or expired. */
    CodeDidNotWork,
    /** The pump took the code. */
    Paired,
}

/**
 * What the pump last reported, exactly as it reported it. A null field is one it has not
 * reported. [asOf] is when it last answered; with [connected] false the values are as of then.
 * [lostAt] is when the connection was lost, null unless the app saw it go.
 */
data class PumpStatus(
    val connected: Boolean = false,
    val asOf: Instant? = null,
    val lostAt: Instant? = null,
    val alerts: List<PumpAlert> = emptyList(),
    /** Whole units, as the pump shows them. */
    val insulinLeft: Int? = null,
    /** The pump has a low-insulin alert up. */
    val insulinLow: Boolean = false,
    /** Percent. */
    val battery: Int? = null,
    /** The pump has a low-power alert up. */
    val batteryLow: Boolean = false,
    val controlIQ: Boolean? = null,
    /** When the cartridge was last filled, on the pump's clock. */
    val cartridgeFilled: LocalDateTime? = null,
    /** When the sensor session ends. */
    val sensorEnds: Instant? = null,
    val profile: PumpProfile? = null,
    /** Insulin on board, in units. */
    val onBoard: Double? = null,
    /** The basal rate, in units per hour. */
    val basal: Double? = null,
    val lastBolus: DeliveredBolus? = null,
) {
    /** The Devices tab's "!" badge: an alert is up, or the pump is not connected. */
    val needsAttention get() = alerts.isNotEmpty() || !connected
}

/** A bolus the pump delivered: its number for it, how much, in thousandths of a unit, and when it ended (epoch milliseconds). */
data class DeliveredBolus(val id: Int, val milliunits: Long, val timeMs: Long)

/** An alert or alarm the pump has up, named as the pump names it, and when the app first saw it. */
data class PumpAlert(val name: String, val seen: Instant)

/** The active profile. */
data class PumpProfile(val name: String, val segments: List<ProfileSegment>)

/**
 * One time segment of a profile, in the pump's own units: basal in milliunits per hour,
 * carb ratio in thousandths of a gram per unit, correction factor in mg/dL per unit.
 */
data class ProfileSegment(
    val startMinutes: Int,
    val basalMilliunits: Int,
    val carbRatioThousandths: Long,
    val correction: Int,
)
