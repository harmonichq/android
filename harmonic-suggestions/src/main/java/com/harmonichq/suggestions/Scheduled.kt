package com.harmonichq.suggestions

import java.time.Instant
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min

/** What the pump's profile schedules at one moment, with oref0 v0.7.1's bounds and rounding. */
internal data class Scheduled(
    /** Units an hour. */
    val basalRate: Double,
    /** mg/dL per unit. */
    val correctionFactor: Double,
    /** mg/dL, never under 80 or over 200. */
    val target: Double,
    /** Grams per unit. */
    val carbRatio: Double,
) {
    /** The glucose, in mg/dL, that counts as low (determine-basal.js line 329). */
    val lowThreshold: Double get() = target - 0.5 * (target - 40)

    companion object {
        /**
         * By the whole minute of the day in this process's zone. Null when no segment covers it, or the
         * day's last one has no basal, which oref0 takes for a broken schedule (profile/basal.js lines 15 to 19).
         * Null too when any segment has a value that is not a finite number, or a carb ratio not above
         * zero: the profile is the pump's data.
         */
        fun at(time: Instant, profile: PumpProfile): Scheduled? {
            val s = profile.segmentAt(time.atZone(ZoneId.systemDefault()).let { it.hour * 60 + it.minute }) ?: return null
            if (profile.segments.any { !it.basalRate.isFinite() || !it.isf.isFinite() || !it.targetBg.isFinite() }) return null
            if (profile.segments.any { !it.carbRatio.isFinite() || it.carbRatio <= 0 }) return null
            if (profile.segments.last().basalRate == 0.0) return null
            // profile/targets.js lines 70 to 81: a target under 20 is taken for mmol/L.
            val target = if (s.targetBg < 20) s.targetBg * 18 else s.targetBg
            return Scheduled(
                basalRate = Math.round(s.basalRate * 1000) / 1000.0, // profile/basal.js line 29
                correctionFactor = Math.round(s.isf * 10) / 10.0, // determine-basal.js line 340
                target = Math.round(min(200.0, max(80.0, target))).toDouble(), // bounded as profile/targets.js does, to a whole number
                carbRatio = s.carbRatio, // as the pump gives it: no bounds and no rounding
            )
        }
    }
}
