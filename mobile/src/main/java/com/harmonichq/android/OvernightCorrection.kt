package com.harmonichq.android

import com.harmonichq.glucose.Bound
import com.harmonichq.suggestions.ForecastSuggestion
import java.time.Duration
import java.time.Instant
import kotlin.math.max
import kotlin.math.min

/**
 * An overnight correction's numbers: how far glucose came down after its bolus, and the units that did it. A correction factor that reads too low asks for more insulin, so what
 * could read low either does not count or is taken the other way. docs/adr/adr-225-overnight-correction.md gives the reason for each, and which way what is left errs.
 */
internal object OvernightCorrection {
    /** A night counts with this much after the bolus, so none starts, and step 1 lapses, this long before morning. */
    val COUNTS_WITH: Duration = Duration.ofHours(5)
    /** None starts sooner than this before midnight: no Test night measures the evening. */
    val SOONEST: Duration = Duration.ofHours(2)
    /** The glucose, mg/dL, it is offered at, and step 1 asks for. */
    val GLUCOSE = 181..Bound.HIGH_LIMIT
    /** He has this long for step 1, and again for step 2, from the bolus. */
    val EACH_WITHIN: Duration = Duration.ofMinutes(30)

    /** The mean of a half hour this much, mg/dL, above one before it is something else at work: a sensor's own wander is less. */
    private const val WANDER = 15.0
    /** Falling faster than this at the end, mg/dL per hour, the insulin may not be done. */
    private const val STILL_FALLING = 10.0
    private val AT_THE_END: Duration = Duration.ofHours(1)
    /**
     * The least drop, mg/dL, that says anything, and the least share of what the correction factor known then expects. One test alone reaches 34 % either way,
     * so with this a night's own range has that factor in it, and one night by itself never suggests a stronger one.
     */
    private const val LEAST_DROP = 40.0
    private const val LEAST_OF_EXPECTED = 0.75

    sealed interface Outcome {
        /** From the highest glucose at the bolus or after it to the lowest, each of half an hour, mg/dL. */
        data class Drop(val before: Double, val after: Double) : Outcome
        /** It was moving as he bolused. */
        data object NotSteady : Outcome
        /** It rose again, or was still falling at the end. */
        data object NotLevel : Outcome
        data object NoReading : Outcome
    }

    fun outcome(points: List<CarbRise.Point>, bolusAt: Instant, until: Instant): Outcome {
        val atBolus = CarbRatio.halfHour(points, bolusAt) ?: return Outcome.NoReading
        val since = points.filter { it.at in bolusAt..until }
        if (OvernightBasal.hasGap(since.map { it.at }, bolusAt, until) || since.any { it.mgdl == null || it.mgdl < Bound.LOW_LIMIT } || CarbRatio.halfHour(points, until) == null) return Outcome.NoReading
        if (!CarbRise.isSteady(points.filter { it.at <= bolusAt })) return Outcome.NotSteady
        val before = StraightLine.through(atBolus).at(bolusAt)
        var highest = before
        var lowest = before
        for (end in since.map { it.at }.filter { it >= bolusAt + CarbRise.FLAT_FOR } + until) {
            // One with a reading missing says less than those beside it.
            val mean = CarbRatio.halfHour(points, end)?.map { it.second }?.average() ?: continue
            if (mean > lowest + WANDER) return Outcome.NotLevel
            highest = max(highest, mean)
            lowest = min(lowest, mean)
        }
        val end = since.filter { it.at >= until - AT_THE_END }.map { it.at to it.mgdl!! }
        return if (StraightLine.through(end).perHour < -STILL_FALLING) Outcome.NotLevel else Outcome.Drop(highest, lowest)
    }

    /**
     * The units at work after a bolus of [delivered], begun [bolusAt] in a round he started [since]: that; what Control-IQ gave by itself since Start ([automatic]) and with the [basal], more or less than was
     * programmed; and what the basal fell short of in the hours before Start. More than programmed then is not in it, which reads high. Of what came before the bolus, the part that had yet to act.
     */
    fun units(delivered: Double, automatic: List<Pair<Instant, Double>>, basal: List<OvernightBasal.Basal>, since: Instant, bolusAt: Instant, until: Instant): Double {
        fun atWork(at: Instant, units: Double) = if (at >= bolusAt) units else units * ForecastSuggestion.shareStillToAct(Duration.between(at, bolusAt).toMillis() / 60_000.0)
        fun besides(from: Instant, to: Instant): Double {
            val each = OvernightBasal.since(basal, from).filter { it.at < to }
            return each.zip(each.drop(1).map { it.at } + to).sumOf { (b, next) -> maxOf(b.at, from).let { atWork(it, (b.given - b.programmed) * OvernightBasal.hours(Duration.between(it, next))) } }
        }
        return delivered + automatic.filter { it.first <= until }.sumOf { (at, units) -> atWork(at, units) } + besides(since, until) + min(0.0, besides(since - OvernightBasal.BEFORE, since))
    }

    /** How far [units] brought glucose down each, mg/dL; null when that was too little to be theirs alone, by the correction factor [known] then. */
    fun factor(drop: Outcome.Drop, units: Double, known: Double): Double? {
        val fell = drop.before - drop.after
        return (fell / units).takeIf { units > 0 && fell >= LEAST_DROP && it >= known * LEAST_OF_EXPECTED }
    }

    /** How far glucose is under what it was as he bolused; null before there is a reading since. */
    fun dropSoFar(points: List<CarbRise.Point>, bolusAt: Instant): Double? = CarbRatio.changeSoFar(points, bolusAt)?.let { -it }
}
