package com.harmonichq.suggestions

import com.harmonichq.suggestions.ForecastSuggestion.minutes
import com.harmonichq.suggestions.ForecastSuggestion.shareStillToAct
import java.time.Duration
import java.time.Instant
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Harmonic's own carbs on board (issue #185): [grams] still to absorb, of the [entered] grams they are
 * what is left of.
 *
 * The bolus insulin that acted between two readings, on ADR 177's curve, times the correction factor is
 * the fall to expect. Glucose that rose above that is carbs absorbing: over the correction factor and
 * times the carb ratio, it is grams.
 */
internal data class CarbsOnBoard(val grams: Double, val entered: Double) {
    private class Entry(val time: Instant, val grams: Double) {
        var left = grams
    }

    companion object {
        /**
         * At [SuggestionInputs.now]. Null when the profile has no usable values at one of the readings. The
         * pump keeps no rejected reading, so one is a gap here as it was in the research.
         *
         * What was entered is counted as oref0's meal step does (`meal/total.js`): 1 g or more, less than
         * six hours ago (lines 49 to 53), and not before the carbs on board last ran out (lines 75 to 95).
         *
         * None are left to count on when too few recent readings say whether they are still absorbing, as
         * oref0 has it (lines 114 to 119).
         */
        fun of(inputs: SuggestionInputs): CarbsOnBoard? {
            val readings = inputs.glucose.filter { it.accepted }.sortedBy { it.time }
            val waiting = ArrayDeque(inputs.carbs.filter { it.grams >= 1 }.sortedBy { it.time })
            val entries = ArrayList<Entry>()
            fun enterUpTo(time: Instant) {
                while (waiting.isNotEmpty() && waiting.first().time <= time) {
                    if (entries.all { it.left == 0.0 }) entries.clear()
                    waiting.removeFirst().let { entries += Entry(it.time, it.grams) }
                }
                entries.removeAll { Duration.between(it.time, time) > WINDOW }
            }
            for ((n, reading) in readings.withIndex()) {
                val scheduled = Scheduled.at(reading.time, inputs.profile)?.takeIf { it.correctionFactor > 0 } ?: return null
                enterUpTo(reading.time)
                val rise = riseAboveInsulin(inputs.boluses, readings, n, scheduled.correctionFactor) ?: continue
                var absorbed = max(0.0, rise) / scheduled.correctionFactor * scheduled.carbRatio
                for (entry in entries) { // The oldest is absorbed first.
                    val taken = min(absorbed, entry.left)
                    entry.left -= taken
                    absorbed -= taken
                }
            }
            enterUpTo(inputs.now)
            val left = if (recentPoints(readings, inputs.now) < 4) 0.0 else entries.sumOf { it.left }
            return CarbsOnBoard(left, entries.filter { Duration.between(it.time, inputs.now) < WINDOW }.sumOf { it.grams })
        }

        /**
         * The points five minutes apart that oref0 makes of the newest reading and those of the last 45
         * minutes, filling a gap between two (`determine-basal/cob.js` lines 43 to 113). It needs four for
         * a deviation (line 122), and a newest reading of 39 or more (line 134): none without one.
         */
        private fun recentPoints(readings: List<Glucose>, now: Instant): Int {
            val newest = readings.lastOrNull()?.takeIf { it.mgdl >= 39 } ?: return 0
            var last = newest.time
            var points = 1
            for (reading in readings.asReversed().drop(1)) {
                if (reading.mgdl < 39 || minutes(reading.time, now) !in 0.0..45.0) continue // lines 51 and 67 to 70
                val elapsed = minutes(reading.time, last)
                points += if (elapsed > 8) ceil(elapsed / 5).toInt() - 1 else if (elapsed > 2) 1 else 0
                last = reading.time
            }
            return points
        }

        /**
         * How far glucose rose above what insulin should have done, in mg/dL per five minutes, averaged over
         * the last 15 minutes: or the last 10 or 5, when the reading that long before is missing. Null with none.
         */
        private fun riseAboveInsulin(boluses: List<Bolus>, readings: List<Glucose>, n: Int, correctionFactor: Double): Double? {
            val now = readings[n]
            for (steps in 3 downTo 1) {
                val then = readings.getOrNull(n - steps) ?: continue
                if ((Duration.between(then.time, now.time) - STEP.multipliedBy(steps.toLong())).abs() > STEP_WOBBLE) continue
                val acted = boluses.filter { it.time <= now.time }.sumOf { it.units * (stillToAct(it, then.time) - stillToAct(it, now.time)) }
                return (now.mgdl - then.mgdl + acted * correctionFactor) / steps
            }
            return null
        }

        /** The share of [bolus] still to act at [time]: all of it before it was given. */
        private fun stillToAct(bolus: Bolus, time: Instant) = if (time < bolus.time) 1.0 else shareStillToAct(minutes(bolus.time, time))

        private val STEP: Duration = Duration.ofMinutes(5)

        /** How far from its due time a reading may be and still be the one that many steps before. */
        private val STEP_WOBBLE: Duration = Duration.ofMinutes(2)

        /** Nothing is left of an entry after this. */
        private val WINDOW: Duration = Duration.ofHours(6)
    }
}
