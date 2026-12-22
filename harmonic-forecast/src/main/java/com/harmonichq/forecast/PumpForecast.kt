package com.harmonichq.forecast

import kotlin.math.exp
import kotlin.math.max

/**
 * The pump's own 15-minute and 30-minute glucose forecasts, from a model fitted to the forecasts
 * Control-IQ writes to its history (docs/research/control-iq-forecast-model). It says what the pump
 * expects, not where glucose will go. [Forecast.ahead] carries it on to two hours, where no pump value
 * exists to check it. harmonic-suggestions works out the boluses it suggests for Connor's approval from that
 * line (docs/adr/adr-177-forecast-suggestions.md). Nothing may use it to convert a glucose gap into
 * units of insulin: it gives insulin far less effect than the correction factor does.
 *
 * One [cycle] is one run of the pump's controller, about every five minutes. Give every cycle in
 * order: the model carries the smoothed glucose and the insulin and carbs still acting between them.
 *
 * A new instance knows of no insulin or carbs given before its first cycle, so its forecasts leave
 * them out. Feed it the [WARM_UP_CYCLES] cycles before the one wanted (about seven and a half
 * hours); until then [Forecast.warmedUp] is false and the forecasts are not to be relied on. The
 * model's closeness to the pump was measured only on warmed-up cycles.
 *
 * Use one instance for one pump, from one thread at a time.
 */
class PumpForecast {
    /**
     * A reading the pump recorded since the last cycle. For one the pump rejected, [mgdl] is the
     * last accepted value again. [steps] is the sensor five-minute steps since the reading before
     * it: 1 with no gap, and no more than [MAX_STEPS] are counted.
     */
    class Reading(val mgdl: Double, val accepted: Boolean, val steps: Int)

    /**
     * [smoothed] glucose in mg/dL, its [trend] in mg/dL per minute, and the two forecasts in mg/dL.
     * [warmedUp] is false until the model has been fed more than [WARM_UP_CYCLES] cycles. [ahead] is
     * the forecasts 5, 10 and so on to 120 minutes ahead, in mg/dL, with no bolus or carbs to come and
     * basal at the profile rate.
     */
    class Forecast(
        val smoothed: Double,
        val trend: Double,
        val in30: Double,
        val in15: Double,
        val warmedUp: Boolean,
        val ahead: List<Double>,
    )

    private var glucose: Double? = null // smoothed, less TARGET
    private var trend = 0.0
    private var spread = STEADY.spread
    private var cycles = 0
    private val insulinStages = DoubleArray(INSULIN_POLES.size)
    private val carbStages = DoubleArray(CARB_POLES.size)

    /**
     * Advances one cycle. [readings] are in sensor-time order, one per sensor minute. [insulin] is
     * the units delivered since the last cycle less the profile's over the same time, with every
     * bolus that completed in the cycle. [carbs] is the grams on the request of each bolus that
     * completed in the cycle, times its delivered over requested units.
     */
    fun cycle(readings: List<Reading>, insulin: Double, carbs: Double): Forecast {
        var g = glucose ?: (readings.firstOrNull()?.let { it.mgdl - TARGET } ?: 0.0)
        var d = trend
        for (reading in readings) {
            repeat(minOf(reading.steps, MAX_STEPS)) {
                g = A * g + B * d + C
                d *= D
                spread = spread.ahead()
            }
            val miss = reading.mgdl - TARGET - g
            if (reading.accepted) {
                // The longer since an accepted reading, the more of the miss is taken up.
                g += spread.glucoseGain * miss
                d += spread.trendGain * miss
                spread = STEADY.spread
            } else {
                g += STEADY.glucoseGain * miss
                d += STEADY.trendGain * miss
            }
        }
        glucose = g
        trend = d
        cascade(insulinStages, INSULIN_POLES, insulin)
        cascade(carbStages, CARB_POLES, carbs / 10.0)
        cycles++
        return Forecast(
            g + TARGET,
            d,
            in30 = max(FLOOR, weigh(IN_30, g, d, insulinStages, carbStages)),
            in15 = max(FLOOR, weigh(IN_15, g, d, insulinStages, carbStages)),
            warmedUp = cycles > WARM_UP_CYCLES,
            ahead = ahead(g, d),
        )
    }

    /**
     * Steps a copy of the state on, with nothing new given. Past the 30-minute point the trend fades
     * as it does between readings, so one reading's rise or fall does not carry to two hours (issue #207).
     */
    private fun ahead(glucose: Double, trend: Double): List<Double> {
        var g = glucose
        var d = trend
        val insulin = insulinStages.copyOf()
        val carbs = carbStages.copyOf()
        return List(AHEAD_STEPS) {
            val next = weigh(STEP_GLUCOSE, g, d, insulin, carbs)
            d = weigh(STEP_TREND, g, d, insulin, carbs) * (if (it < PUMP_STEPS) 1.0 else D)
            g = next
            cascade(insulin, INSULIN_POLES, 0.0)
            cascade(carbs, CARB_POLES, 0.0)
            max(FLOOR, g + TARGET)
        }
    }

    /** Each stage takes up part of the one before it, so an amount acts late and fades slowly. */
    private fun cascade(stages: DoubleArray, poles: DoubleArray, amount: Double) {
        var x = amount
        for (j in stages.indices) {
            stages[j] = poles[j] * stages[j] + (1 - poles[j]) * x
            x = stages[j]
        }
    }

    private fun weigh(w: DoubleArray, g: Double, d: Double, insulin: DoubleArray, carbs: DoubleArray): Double {
        var sum = w[0] * g + w[1] * d
        for (j in insulin.indices) sum += w[2 + j] * insulin[j]
        for (j in carbs.indices) sum += w[2 + insulin.size + j] * carbs[j]
        return sum + w.last()
    }

    /** How unsure the smoothed glucose and trend are: it grows each step and falls at a reading. */
    private class Spread(val gg: Double, val gd: Double, val dd: Double) {
        val glucoseGain get() = gg / (gg + 1)
        val trendGain get() = gd / (gg + 1)

        fun ahead(): Spread {
            val t0 = A * gg + B * gd
            val t1 = A * gd + B * dd
            return Spread(A * t0 + B * t1 + NOISE_GG, D * t1 + NOISE_GD, D * D * dd + NOISE_DD)
        }

        fun afterReading() = Spread(gg * (1 - glucoseGain), gd * (1 - glucoseGain), dd - trendGain * gd)
    }

    /** Where [Spread] settles with a reading every step, and the gains there. */
    private class Steady(val spread: Spread, val glucoseGain: Double, val trendGain: Double)

    companion object {
        /** A gap between readings longer than this many five-minute steps counts as this many. */
        const val MAX_STEPS = 60

        /** A forecast is warmed up once this many cycles came before it. */
        const val WARM_UP_CYCLES = 90

        private const val AHEAD_STEPS = 24

        /** The steps of the line the pump has a forecast to check: to 30 minutes. */
        private const val PUMP_STEPS = 6

        // Fitted values, from docs/research/control-iq-forecast-model/constants.json. Refit there, not here.
        private const val TARGET = 110.0
        private const val FLOOR = 20.0
        private const val A = 0.9310835263666083
        private const val B = 5.0
        private const val C = 0.4836616759486575
        private const val D = 0.9309375546937958
        private val L0 = exp(-1.1569817540439493)
        private const val Q1 = 0.11456401618706073
        private val L2 = exp(-2.8266603063202593)
        private val NOISE_GG = L0 * L0
        private val NOISE_GD = L0 * Q1
        private val NOISE_DD = Q1 * Q1 + L2 * L2

        /** Per-cycle carry-over of each stage, from its fitted rate per minute. */
        private val INSULIN_POLES =
            doubleArrayOf(-4.250508070695817, -3.907797701667908, -2.605874906659254, -2.606105779352859).poles()
        private val CARB_POLES =
            doubleArrayOf(-2.3162210776659666, -3.4177188681270287, -4.904284450357615).poles()

        private fun DoubleArray.poles() = DoubleArray(size) { exp(-5 * exp(this[it])) }

        // Weights: smoothed glucose, trend, the four insulin stages, the three carb stages, constant.
        private val IN_30 = doubleArrayOf(
            0.6360909810559845, 27.10533493894566,
            -5.148632002818803, 139.51364458296294, -552.347370323659, 392.5463246487602,
            -3.442311567795881, 39.20533575766983, -16.201105938612052,
            111.5703675037705,
        )
        private val IN_15 = doubleArrayOf(
            0.8049186213186257, 14.659021041450732,
            -6.774196025372174, 126.56893140327693, -319.3181413636138, 185.13330048079146,
            -1.5877901793702567, 20.346086438658855, 2.539991745746832,
            110.48918569642933,
        )

        // One five-minute step of the smoothed glucose (less TARGET) and of the trend, weighted the same way.
        private val STEP_GLUCOSE = doubleArrayOf(
            0.9318305545094617, 5.151570500923155,
            -5.4260334488731505, 61.656067550468805, -116.02407445509643, 54.49282917623383,
            -0.38396374109206716, 6.738477515643259, 3.5903795318249405,
            0.0911351064271078,
        )
        private val STEP_TREND = doubleArrayOf(
            -0.00028295823318466237, 1.015898017978752,
            0.0534927721312374, 3.2568755164254966, -8.949732967212869, 5.6449163371702475,
            -0.19336123307965722, 0.2840140576861292, -0.47539755809463546,
            0.015417908900973647,
        )

        private val STEADY: Steady = run {
            var spread = Spread(1.0, 0.0, 0.1)
            var ahead = spread
            repeat(150) {
                ahead = spread.ahead()
                spread = ahead.afterReading()
            }
            Steady(spread, ahead.glucoseGain, ahead.trendGain)
        }
    }
}
