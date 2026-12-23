package com.harmonichq.android

import com.harmonichq.glucose.Bound
import com.harmonichq.suggestions.ForecastSuggestion
import com.harmonichq.ui.insights.TuningReading
import com.harmonichq.ui.tuning.CarbRatioNow
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min

/**
 * A carb ratio round's numbers: what glucose came to three hours after its bolus, and the units that would have ended level.
 * What is flat, too much at Start and a gap is [CarbRise]'s. docs/adr/adr-224-carb-ratio-round.md gives the reason for each, and which way what is left errs.
 */
internal object CarbRatio {
    /** Glucose is measured this long after the bolus. */
    val MEASURED_AFTER: Duration = Duration.ofHours(CarbRatioNow.HOURS.toLong())

    /** A rise counts for no more than this share of the bolus, and a fall for no more than that: the units are only as well known as the correction factor, and after a fall a wrong one errs further toward more insulin. */
    private const val MOST_RISE = 0.5
    private const val MOST_FALL = 0.25

    /** Of the readings in half an hour, one may be missing. */
    private const val ENOUGH = 5

    sealed interface Outcome {
        /** Glucose at the bolus and three hours on, mg/dL, and how much of the difference is the bolus's and the carbs' ([change]): a rise there was before is taken off, a fall is left on. */
        data class Level(val before: Double, val after: Double, val change: Double) : Outcome
        /** It was moving as he bolused. */
        data object NotSteady : Outcome
        /** It was still moving three hours on. */
        data object NotLevel : Outcome
        data object NoReading : Outcome
    }

    fun outcome(points: List<CarbRise.Point>, bolusAt: Instant): Outcome {
        val until = bolusAt + MEASURED_AFTER
        val before = halfHour(points, bolusAt) ?: return Outcome.NoReading
        val after = halfHour(points, until) ?: return Outcome.NoReading
        if (!CarbRise.isSteady(points.filter { it.at <= bolusAt })) return Outcome.NotSteady
        val flat = CarbRise.flatSince(points.filter { it.at <= until }, until)
        if (flat == null || flat > after.first().first) return Outcome.NotLevel
        val led = StraightLine.through(before)
        // What reads low asks for less insulin.
        val level = min(StraightLine.through(after).at(until), after.map { it.second }.average())
        val rising = max(0.0, led.perHour) * OvernightBasal.hours(MEASURED_AFTER)
        return led.at(bolusAt).let { Outcome.Level(it, level, level - it - rising) }
    }

    /** The readings of the half hour up to [end], each with a number; null with a gap in them. */
    private fun halfHour(points: List<CarbRise.Point>, end: Instant): List<Pair<Instant, Double>>? {
        val seen = points.filter { it.at <= end && it.at >= end - CarbRise.FLAT_FOR - A_MINUTE }
        val gap = (listOf(end - CarbRise.FLAT_FOR) + seen.map { it.at } + end).zipWithNext { a, b -> Duration.between(a, b) }.any { it > CarbRise.GAP + A_MINUTE }
        // Under 40 it has no number either.
        if (gap || seen.size < ENOUGH || seen.any { it.mgdl == null || it.mgdl < Bound.LOW_LIMIT }) return null
        return seen.map { it.at to it.mgdl!! }
    }

    /**
     * The units that would have ended level: those [delivered], less what is still to act, and what the [change] asks for by the [correctionFactor].
     * Null when that is more of the bolus than counts.
     */
    fun units(delivered: Double, change: Double, correctionFactor: Double): Double? {
        val more = change / correctionFactor
        if (more > delivered * MOST_RISE || -more > delivered * MOST_FALL) return null
        return acted(delivered) + more
    }

    private fun acted(delivered: Double) = delivered * (1 - ForecastSuggestion.shareStillToAct(MEASURED_AFTER.toMinutes().toDouble()))

    /** How far glucose is from what it was as he bolused; null before there is a reading since. */
    fun changeSoFar(points: List<CarbRise.Point>, bolusAt: Instant): Double? {
        val last = points.lastOrNull()?.takeIf { it.at > bolusAt }?.mgdl ?: return null
        return halfHour(points, bolusAt)?.let { last - StraightLine.through(it).at(bolusAt) }
    }

    /**
     * A round's reading as Tuning has it, with its value worked out again by the [correctionFactor] known now or, with none, the one it was kept with.
     * Null when its change is then more of the bolus than counts.
     */
    fun reading(r: Reading, zone: ZoneId, correctionFactor: Double?): TuningReading? {
        val grams = r.grams ?: return null
        val delivered = r.units ?: return null
        val then = r.correctionFactor ?: return null
        val change = r.change ?: ((grams / r.value - acted(delivered)) * then)
        return units(delivered, change, correctionFactor ?: then)?.let { TuningReading(r.at.atZone(zone).toLocalDateTime(), grams / it, grams, r.from, r.to) }
    }

    /** How far a reading may be from its five minutes. */
    private val A_MINUTE: Duration = Duration.ofMinutes(1)
}
