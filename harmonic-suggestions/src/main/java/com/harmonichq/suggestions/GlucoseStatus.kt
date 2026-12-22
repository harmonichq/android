package com.harmonichq.suggestions

import java.time.Instant

/**
 * The newest reading and how glucose has been changing, as oref0 works them out. [glucose] is in mg/dL,
 * the mean of any readings within two and a half minutes of the newest, taken at [time]. The changes are
 * in mg/dL per five minutes: [delta] since the reading about 5 minutes before, [shortAvgDelta] over the
 * last 15 or so, [longAvgDelta] over 20 to 40; each is 0 with no reading there.
 */
internal data class GlucoseStatus(
    val glucose: Double,
    val delta: Double,
    val shortAvgDelta: Double,
    val longAvgDelta: Double,
    val time: Instant,
) {
    companion object {
        /**
         * A port of oref0 v0.7.1's `lib/glucose-get-last.js`, by its line numbers. Null with no reading.
         * Harmonic's readings have no calibration records, device or noise (lines 27 to 30, 32 and 82).
         */
        fun of(readings: List<Glucose>): GlucoseStatus? {
            val newestFirst = readings.filter { it.mgdl != 0.0 }.sortedByDescending { it.time } // lines 6 to 8
            val newest = newestFirst.firstOrNull() ?: return null
            var glucose = newest.mgdl
            var time = newest.time.toEpochMilli().toDouble()
            val last = ArrayList<Double>()
            val short = ArrayList<Double>()
            val long = ArrayList<Double>()
            for (then in newestFirst.drop(1)) {
                if (then.mgdl <= 38) continue // line 32
                val minutesAgo = Math.round((time - then.time.toEpochMilli()) / 60_000) // line 38
                val change = (glucose - then.mgdl) / minutesAgo * 5 // lines 40 and 41
                when {
                    // Lines 47 to 49: the mean of the readings in the last two and a half minutes.
                    minutesAgo > -2 && minutesAgo < 2.5 -> {
                        glucose = (glucose + then.mgdl) / 2
                        time = (time + then.time.toEpochMilli()) / 2
                    }
                    // Lines 52 to 58.
                    minutesAgo > 2.5 && minutesAgo < 17.5 -> {
                        short += change
                        if (minutesAgo < 7.5) last += change
                    }
                    // Lines 61 and 62.
                    minutesAgo > 17.5 && minutesAgo < 42.5 -> long += change
                }
            }
            // Lines 66 to 85.
            fun mean(changes: List<Double>) = if (changes.isEmpty()) 0.0 else toHundredths(changes.average())
            return GlucoseStatus(toHundredths(glucose), mean(last), mean(short), mean(long), Instant.ofEpochMilli(time.toLong()))
        }

        private fun toHundredths(v: Double) = Math.round(v * 100) / 100.0
    }
}
