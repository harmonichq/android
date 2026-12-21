package com.harmonichq.clock

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The pump's clock against the phone's. The pump dates everything by its own wall clock in
 * [zone], and that clock drifts: on 17 December 2026 Connor's ran 2.5 minutes slow, and dated a
 * 17:19 bolus 17:17 (issue #86). Every pump time the app stores or shows is moved onto the phone's
 * clock here, so the pump's times agree with Dexcom's and the phone's own.
 *
 * The phone measures the pump's clock ([measured]) and keeps each drift it found from the pump
 * time it was found at. A time is moved by the drift found last before it, so a time moves the
 * same way however often it is read: the store writes the last day again at every sync, and a
 * reading moved differently the second time would be stored twice. A new drift is kept only when
 * it differs from the last by [TOLERANCE] or more. Times before the first measurement are taken as
 * the pump gave them, as the store already holds them.
 *
 * Pump times are seconds since 2008 on the pump's wall clock, as pumpX2 gives them.
 */
class PumpClock private constructor(
    val zone: ZoneId,
    private val drifts: List<Drift>,
    /** When the phone last measured the pump's clock, or null when it never has. */
    val measuredAt: Instant?,
) {
    /** The pump's clock ran [behind] the phone's (negative when ahead) from the pump time [from] on. */
    private data class Drift(val from: Long, val behind: Duration)

    /**
     * The phone's instant for a pump time. In the hour that repeats when clocks go back this is the
     * first one, and in the hour that is skipped when they go forward it counts on from the hour
     * before, both as Python's zone-tagged times do on the website.
     */
    fun instant(pumpTimeSec: Long): Instant = asGiven(pumpTimeSec) + behindAt(pumpTimeSec)

    /** Whether a measured drift moves [pumpTimeSec]: false for a time before the first measurement, which is taken as given. */
    fun covers(pumpTimeSec: Long): Boolean = drifts.any { it.from <= pumpTimeSec }

    /** A pump time moved onto the phone's clock, still in seconds since 2008 on the wall clock: what the pump would have said had it kept the phone's time. */
    fun onPhoneClock(pumpTimeSec: Long): Long =
        LocalDateTime.ofInstant(instant(pumpTimeSec), zone).toEpochSecond(ZoneOffset.UTC) - EPOCH_2008

    /** The clock after the pump said its time was [pumpTimeSec] when the phone's clock read [phoneNow]. */
    fun measured(pumpTimeSec: Long, phoneNow: Instant): PumpClock {
        val behind = Duration.between(asGiven(pumpTimeSec), phoneNow)
        val kept = drifts.filter { it.from < pumpTimeSec }
        val last = kept.lastOrNull()?.behind
        val changed = last == null || (behind - last).abs() >= TOLERANCE || kept.size < drifts.size
        return PumpClock(zone, if (changed) kept + Drift(pumpTimeSec, behind) else drifts, phoneNow)
    }

    /** The clock as text, for [decode]. */
    fun encode(): String =
        (listOf(measuredAt?.toEpochMilli()?.toString().orEmpty()) + drifts.map { "${it.from}:${it.behind.seconds}" }).joinToString(";")

    private fun asGiven(pumpTimeSec: Long): Instant =
        LocalDateTime.ofEpochSecond(pumpTimeSec + EPOCH_2008, 0, ZoneOffset.UTC).atZone(zone).toInstant()

    private fun behindAt(pumpTimeSec: Long): Duration =
        drifts.lastOrNull { it.from <= pumpTimeSec }?.behind ?: Duration.ZERO

    companion object {
        /** A drift this close to the last one is the same drift, wobbled by Bluetooth's delay and the pump's whole seconds. */
        val TOLERANCE: Duration = Duration.ofSeconds(10)

        private const val EPOCH_2008 = 1199145600L

        /** A clock never measured: every pump time as the pump gave it. */
        fun unmeasured(zone: ZoneId) = PumpClock(zone, emptyList(), null)

        /** The clock [encode] wrote, or an unmeasured one when [text] is missing or unreadable. */
        fun decode(zone: ZoneId, text: String?): PumpClock {
            val parts = text?.split(";") ?: return unmeasured(zone)
            return try {
                val drifts = parts.drop(1).map { part ->
                    val (from, behind) = part.split(":").map { it.toLong() }
                    Drift(from, Duration.ofSeconds(behind))
                }
                PumpClock(zone, drifts.sortedBy { it.from }, parts[0].takeIf { it.isNotEmpty() }?.let { Instant.ofEpochMilli(it.toLong()) })
            } catch (e: RuntimeException) {
                unmeasured(zone)
            }
        }
    }
}
