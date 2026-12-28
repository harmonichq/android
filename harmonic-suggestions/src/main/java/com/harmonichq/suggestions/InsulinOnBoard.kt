package com.harmonichq.suggestions

import com.harmonichq.suggestions.ForecastSuggestion.basalAgainstProfile
import com.harmonichq.suggestions.ForecastSuggestion.minutes
import java.time.Duration

/**
 * The pump's On board told apart as bolus and basal, for Now (issue #388). The pump sends one figure: every bolus, and basal
 * above or below the profile.
 *
 * The curve was fitted to that figure on the first half of Connor's history. On the second half the two together are
 * 0.05 U off it at the median and 0.19 U at the 90th percentile. It is slower than the curve of [ForecastSuggestion], and
 * only for showing: nothing that sizes or sends a dose may use it.
 */
internal object InsulinOnBoard {
    /** At [SuggestionInputs.now]. It throws when the profile's rate is not known beside some basal. */
    fun of(inputs: SuggestionInputs): InsulinLeft {
        val given = inputs.boluses.filter { it.time <= inputs.now }
        val basal = (0 until SLICES).sumOf { n ->
            val to = inputs.now - SLICE.multipliedBy(n.toLong())
            basalAgainstProfile(inputs, to - SLICE, to) * shareOnBoard((n + 0.5) * SLICE.toMinutes())
        }
        return InsulinLeft(given.sumOf { it.units * shareOnBoard(minutes(it.time, inputs.now)) }, basal, inputs.now, given.maxByOrNull { it.time })
    }

    /** The share of insulin still on board this many [minutes] after it was delivered. */
    private fun shareOnBoard(minutes: Double): Double {
        val next = CURVE.indexOfFirst { it.first > minutes }
        if (next == -1) return 0.0
        val (startMinute, startShare) = CURVE[next - 1]
        val (endMinute, endShare) = CURVE[next]
        return startShare + (endShare - startShare) * (minutes - startMinute) / (endMinute - startMinute)
    }

    /** Minutes since delivery, and the share still on board, with straight lines between. */
    private val CURVE = listOf(
        0.0 to 1.0, 20.0 to 0.984, 40.0 to 0.896, 60.0 to 0.768, 80.0 to 0.623, 100.0 to 0.473, 120.0 to 0.35, 140.0 to 0.239,
        160.0 to 0.168, 180.0 to 0.113, 200.0 to 0.067, 220.0 to 0.03, 240.0 to 0.017, 260.0 to 0.006, 300.0 to 0.0,
    )

    /** Basal is summed over the curve's 300 minutes in slices, each at the share of its middle. */
    private val SLICE: Duration = Duration.ofMinutes(5)
    private const val SLICES = 60
}
