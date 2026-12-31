package com.harmonichq.suggestions

import com.harmonichq.forecast.PumpForecast
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** What [ForecastSuggestion] says at a reading. */
sealed interface ForecastAnswer {
    /** What the forecast gave, whether or not it leads to a bolus. */
    data class Figures(
        /** The lowest point of [line], in mg/dL. */
        val lowest: Double,
        /** The insulin [lowest] calls for less [bolusInsulinActing], plus [missedBasal], in units: under zero when more is acting than that. */
        val needed: Double,
        /** In units, with what an extended bolus is still to give. */
        val bolusInsulinActing: Double,
        /** The forecasts 5, 10 and so on to 120 minutes ahead, in mg/dL. */
        val line: List<Double>,
        /** The glucose it was worked out from, in mg/dL: the mean of any readings close to the newest. */
        val bloodSugar: Double,
        /** As used, in mg/dL. */
        val target: Double,
        /** As used, in mg/dL per unit. */
        val correctionFactor: Double,
        /** The pump's On board, with what an extended bolus is still to give, is at or over Max on board. */
        val atMaxOnBoard: Boolean,
        /** The newest bolus was 3 minutes ago or less. */
        val bolusWait: Boolean,
        /** The part of [needed] that is basal missed while the wearer had the pump stopped, in units ([MissedBasal]). */
        val missedBasal: Double = 0.0,
        /** [needed] to reach the profile's own target, where [target] is a pre-bolus's lower one (#399); null otherwise. */
        val neededToUsualTarget: Double? = null,
        /** The part of [bolusInsulinActing] that an extended bolus is still to give, in units (#324). */
        val toCome: Double = 0.0,
    ) {
        /** How much of a bolus of [hundredths] goes past what was needed to reach the profile's target, in hundredths, rounded down as a pre-bolus's own part is. */
        fun belowUsualTarget(hundredths: Int): Int =
            neededToUsualTarget?.let { floor(max(0.0, hundredths - max(0.0, it) * 100) + 1e-6).toInt() } ?: 0

        /** Still needed: [needed], never under zero. */
        val stillNeeded get() = max(0.0, needed)
    }

    /** A bolus to suggest, of [hundredths] of a unit: [withoutMissedBasal] had none been missed. */
    data class Amount(val hundredths: Int, val figures: Figures, val withoutMissedBasal: Int = hundredths) : ForecastAnswer

    /** Worked out, and there is nothing to suggest: [stop] is the first condition that says so. [figures] is null only when the lowest is not a number. */
    data class None(val stop: Stop, val figures: Figures?) : ForecastAnswer

    /** It could not be worked out. [error] is set for [Cause.FAILED]. */
    data class NoAnswer(val cause: Cause, val error: Exception? = null) : ForecastAnswer

    /** Why there is nothing to suggest, in the order they are checked. */
    enum class Stop {
        SENSOR_ERROR, READING_AGE, GLUCOSE_UNCHANGED, GLUCOSE_JUMPED, READING_REJECTED, CARBS_ASKED,
        GLUCOSE_LOW, FORECAST_LOW, OVER_MAX_ON_BOARD, JUST_BOLUSED, TOO_SMALL,
        /** Not [ForecastSuggestion]'s: there is an amount, and insulin is stopped on the pump, or it did not say ([Suggestions]). */
        PUMP_STOPPED,
        /** Nor these: there is an amount, and the pump says Control-IQ's Exercise is on, or did not say its activity ([Suggestions], #376). */
        EXERCISE, EXERCISE_UNKNOWN,
    }

    enum class Cause {
        /** Working it out, or whether carbs are needed, threw. */
        FAILED,
        /** There is no On board figure, no reading, or no usable profile segment for the time of day. */
        VALUE_MISSING,
        /** The correction factor is not above zero. */
        CORRECTION_FACTOR,
        /** The forecast's model has not been fed enough history. */
        NOT_WARMED_UP,
    }
}

/**
 * The bolus to suggest at a reading, worked out from Harmonic's own forecast
 * (docs/adr/adr-177-forecast-suggestions.md). It cannot dose: only his Deliver sends one.
 *
 * oref0 v0.7.1's refusals are ported here, each beside its line in oref0's `determine-basal.js`.
 * Not ported:
 * - Sensor noise and the calibration record (lines 174 and 189): Harmonic's readings have neither.
 * - The two exits for a temp basal that does not match its history (lines 380 to 391): they check
 *   oref0's own temp basal, and Harmonic sets none.
 * - `skip_neutral_temps` (line 925): off by default in oref0, and only about temp basals.
 * - Its low forecast (lines 862 and 912) and its eventual BG under target (line 930): the lowest
 *   point of Harmonic's line replaces both.
 * - The four "SMB disabled" lines. Three (lines 61, 64 and 124) are for settings Harmonic does not
 *   have, and the fourth (line 67) is for Bolus Wizard records, which Harmonic does not keep.
 *
 * One check goes further than oref0's: the newest reading itself is checked for a sensor's error
 * value, which is not a reading. oref0's meal step averages a lone one into the reading before it,
 * so oref0 misses it.
 *
 * One check is not oref0's at all: at a reading that asks for carbs there is no bolus, whatever the
 * forecast says, since insulin and carbs are never offered together.
 *
 * Nor is the target of a pending pre-bolus, which it aims at in place of a higher one of the profile's (#399).
 *
 * Nor is [MissedBasal], which adds basal missed while he had the pump stopped to what is needed (#378).
 */
object ForecastSuggestion {
    /**
     * The answer for [inputs], with the pump's last bolus counted in them. [onBoard] is the pump's own
     * On board figure at the reading, in units, or null when it is not known; [carbsAsked] whether
     * carbs are needed at this same reading ([CarbsRequired]), dismissed or not.
     */
    fun at(inputs: SuggestionInputs, onBoard: Double?, carbsAsked: Boolean): ForecastAnswer = try {
        answer(inputs, onBoard, carbsAsked)
    } catch (e: Exception) {
        ForecastAnswer.NoAnswer(ForecastAnswer.Cause.FAILED, e)
    }

    private fun answer(inputs: SuggestionInputs, onBoard: Double?, carbsAsked: Boolean): ForecastAnswer {
        if (onBoard == null) return ForecastAnswer.NoAnswer(ForecastAnswer.Cause.VALUE_MISSING)
        val basis = basis(inputs) { return ForecastAnswer.NoAnswer(it) }
        val status = basis.status
        val scheduled = basis.scheduled
        val correctionFactor = scheduled.correctionFactor
        // Not oref0's: down to a pending pre-bolus's own target (#399). What counts as low stays the profile's.
        val target = min(scheduled.target, inputs.preBolus?.target?.toDouble() ?: scheduled.target)

        val maxOnBoard = inputs.settings.maxOnBoard
        val lowest = basis.line.min()
        // What an extended bolus is still to give is his already: it counts in full, here and against Max on board (docs/adr/adr-324-extended-boluses.md).
        val acting = inputs.boluses.sumOf { acting(it, inputs.now) } + inputs.toCome
        val committed = onBoard + inputs.toCome
        val missedBasal = if (carbsAsked) 0.0 else MissedBasal.units(inputs, status.glucose, scheduled, lowest)
        val withoutMissed = (lowest - target) / correctionFactor - acting
        val needed = withoutMissed + missedBasal
        val neededToUsual = if (target < scheduled.target) (lowest - scheduled.target) / correctionFactor - acting + missedBasal else null
        fun hundredths(needed: Double, largestMinutes: Int): Int {
            // Lines 1058 to 1100, rounded to 3 places before it is halved as at line 1068.
            val capped = round(min(needed, maxOnBoard - committed), 1000)
            return floor(min(capped / 2, largest(scheduled.basalRate, largestMinutes)) * 20).toInt() * 5
        }
        val normal = hundredths(withoutMissed, inputs.settings.largestMinutes)
        // Missed basal makes a bolus no larger than 30 minutes of basal, whatever Largest is set to, and never a smaller one.
        val hundredths = if (missedBasal > 0) max(normal, hundredths(needed, min(inputs.settings.largestMinutes, MissedBasal.LARGEST_MINUTES))) else normal

        val bolusWait = inputs.boluses.any { !it.later && round(minutes(it.time, inputs.now), 10) <= 3 } // lines 1072 and 1143
        val figures = ForecastAnswer.Figures(lowest, needed, acting, basis.line, status.glucose, target, correctionFactor, committed >= maxOnBoard, bolusWait, missedBasal, neededToUsual, inputs.toCome)
            .takeUnless { lowest.isNaN() }

        val glucose = status.glucose
        val stop = basis.unusable ?: when {
            // Lines 166 and 870 to 879.
            maxOf(status.delta, status.shortAvgDelta, status.longAvgDelta) > 0.2 * glucose -> ForecastAnswer.Stop.GLUCOSE_JUMPED
            // Not oref0's: the pump rejected the reading.
            !inputs.glucose.maxBy { it.time }.accepted -> ForecastAnswer.Stop.READING_REJECTED
            // Not oref0's: insulin and carbs are never offered together.
            carbsAsked -> ForecastAnswer.Stop.CARBS_ASKED
            // Line 1076.
            glucose <= scheduled.lowThreshold -> ForecastAnswer.Stop.GLUCOSE_LOW
            // In place of lines 862 and 930. No figures: the lowest is not a number.
            figures == null || lowest < scheduled.lowThreshold -> ForecastAnswer.Stop.FORECAST_LOW
            // Line 1045.
            committed > maxOnBoard -> ForecastAnswer.Stop.OVER_MAX_ON_BOARD
            bolusWait -> ForecastAnswer.Stop.JUST_BOLUSED
            hundredths < Suggestions.MIN_HUNDREDTHS -> ForecastAnswer.Stop.TOO_SMALL
            else -> null
        }
        return if (stop != null) ForecastAnswer.None(stop, figures) else ForecastAnswer.Amount(hundredths, figures!!, max(0, normal))
    }

    /**
     * What Carbs needed and a suggested bolus are both worked out from. [unusable] is why the reading
     * says nothing about glucose, null when it does: oref0 stops there before it works out either.
     */
    internal class Basis(
        val status: GlucoseStatus,
        val scheduled: Scheduled,
        /** Harmonic's forecasts 5, 10 and so on to 120 minutes ahead, in mg/dL. */
        val line: List<Double>,
        val unusable: ForecastAnswer.Stop?,
    )

    /** The [Basis] for [inputs]; [none] is told why there is none. */
    internal inline fun basis(inputs: SuggestionInputs, none: (ForecastAnswer.Cause) -> Nothing): Basis {
        val status = GlucoseStatus.of(inputs.glucose) ?: none(ForecastAnswer.Cause.VALUE_MISSING)
        val scheduled = Scheduled.at(inputs.now, inputs.profile) ?: none(ForecastAnswer.Cause.VALUE_MISSING)
        if (scheduled.correctionFactor <= 0) none(ForecastAnswer.Cause.CORRECTION_FACTOR)
        val forecast = forecast(inputs)
        if (forecast == null || !forecast.warmedUp) none(ForecastAnswer.Cause.NOT_WARMED_UP)
        return Basis(status, scheduled, forecast.ahead, unusable(inputs, status))
    }

    private fun unusable(inputs: SuggestionInputs, status: GlucoseStatus): ForecastAnswer.Stop? {
        val glucose = status.glucose
        val readingAge = round(minutes(status.time, inputs.now), 10)
        return when {
            // Line 174, the newest reading itself, and a newest reading with no value.
            inputs.newestHasNoValue || isSensorError(glucose) || isSensorError(inputs.glucose.maxBy { it.time }.mgdl) -> ForecastAnswer.Stop.SENSOR_ERROR
            // Lines 150 and 187.
            readingAge > 12 || readingAge < -5 -> ForecastAnswer.Stop.READING_AGE
            // Line 178.
            glucose > 60 && status.delta == 0.0 && status.shortAvgDelta > -1 && status.shortAvgDelta < 1 &&
                status.longAvgDelta > -1 && status.longAvgDelta < 1 -> ForecastAnswer.Stop.GLUCOSE_UNCHANGED
            else -> null
        }
    }

    /** 38 is how some sensors' software writes a failure. */
    private fun isSensorError(mgdl: Double) = mgdl <= 10 || mgdl == 38.0

    /** Largest: so many [minutes] of [basal], to a tenth of a unit (lines 1077 to 1095). */
    private fun largest(basal: Double, minutes: Int): Double = round(basal * minutes / 60, 10)

    /**
     * The forecast at the newest reading, from one model run over all of them: a cycle for each
     * reading, and one with no reading for each five minutes missing between two. After a gap over
     * [LONGEST_GAP] the model starts again. It starts at a reading the pump accepted, since a
     * rejected one is fed as the last accepted value. Null with none accepted.
     */
    private fun forecast(inputs: SuggestionInputs): PumpForecast.Forecast? {
        var model = PumpForecast()
        var forecast: PumpForecast.Forecast? = null
        var before: Instant? = null
        var accepted: Double? = null
        for (reading in inputs.glucose.sortedBy { it.time }) {
            if (before != null && Duration.between(before, reading.time) > LONGEST_GAP) {
                model = PumpForecast()
                forecast = null
                before = null
                accepted = null
            }
            if (reading.accepted) accepted = reading.mgdl
            val mgdl = accepted ?: continue
            val steps = before?.let { Math.round(minutes(it, reading.time) / CYCLE.toMinutes()).toInt() } ?: 1
            var from = before ?: (reading.time - CYCLE)
            repeat(steps - 1) {
                model.cycle(emptyList(), insulin(inputs, from, from + CYCLE), carbs(inputs, from, from + CYCLE))
                from += CYCLE
            }
            forecast = model.cycle(
                listOf(PumpForecast.Reading(mgdl, reading.accepted, steps)),
                insulin(inputs, from, reading.time),
                carbs(inputs, from, reading.time),
            )
            before = reading.time
        }
        return forecast
    }

    /** The units delivered after [from] up to [to], less the profile's basal over the same time. */
    private fun insulin(inputs: SuggestionInputs, from: Instant, to: Instant): Double {
        val boluses = inputs.boluses.filter { it.time > from && it.time <= to }.sumOf { it.units }
        return boluses + basalAgainstProfile(inputs, from, to)
    }

    /** The units of basal delivered after [from] up to [to], less the profile's over the same time. It throws when a row's rate in the profile is not known. */
    internal fun basalAgainstProfile(inputs: SuggestionInputs, from: Instant, to: Instant): Double = inputs.basal.sumOf { d ->
        val start = minutes(from, d.start)
        val overlap = min(start + d.minutes, minutes(from, to)) - max(start, 0.0)
        if (overlap <= 0) return@sumOf 0.0
        (d.unitsPerHour - (d.profileUnitsPerHour ?: scheduledRate(inputs.profile, d.start))) * overlap / 60
    }

    /** The grams entered with a bolus after [from] up to [to], each times the share of its bolus delivered. */
    private fun carbs(inputs: SuggestionInputs, from: Instant, to: Instant): Double =
        inputs.carbs.filter { it.source == CarbSource.WITH_BOLUS && it.time > from && it.time <= to }
            .sumOf { it.grams * it.deliveredShare }

    /** The rate scheduled at [time], for a basal row with no profile rate recorded. It throws when the profile has none for then, so that there is no answer. */
    private fun scheduledRate(profile: PumpProfile, time: Instant): Double =
        profile.basalRateAt(time.atZone(ZoneId.systemDefault()).let { it.hour * 60 + it.minute })!!

    /** The units of [bolus] still acting at [now]. */
    internal fun acting(bolus: Bolus, now: Instant) = bolus.units * shareStillToAct(minutes(bolus.time, now))

    /** The share of a bolus still to act this many [minutes] after it was given. */
    fun shareStillToAct(minutes: Double): Double = shareAt(CURVE, minutes)

    /** The share an insulin [curve], of minutes and shares, gives this many [minutes] on, with straight lines between; none past its end. */
    internal fun shareAt(curve: List<Pair<Double, Double>>, minutes: Double): Double {
        val next = curve.indexOfFirst { it.first > minutes }
        if (next == -1) return 0.0
        val (startMinute, startShare) = curve[next - 1]
        val (endMinute, endShare) = curve[next]
        return startShare + (endShare - startShare) * (minutes - startMinute) / (endMinute - startMinute)
    }

    internal fun minutes(from: Instant, to: Instant): Double = Duration.between(from, to).toMillis() / 60_000.0

    /** To one part in [scale], a half up, as oref0's JavaScript rounds. */
    internal fun round(value: Double, scale: Int): Double = Math.round(value * scale) / scale.toDouble()

    /** One run of the pump's controller. */
    private val CYCLE: Duration = Duration.ofMinutes(5)

    private val LONGEST_GAP: Duration = Duration.ofHours(3)

    /** ADR 177's insulin curve: minutes since a bolus, and the share of it still to act. */
    private val CURVE = listOf(
        0.0 to 0.99, 15.0 to 0.92, 30.0 to 0.78, 45.0 to 0.62, 60.0 to 0.48, 90.0 to 0.27, 120.0 to 0.14,
        150.0 to 0.07, 180.0 to 0.03, 220.0 to 0.005, 225.0 to 0.0,
    )
}
