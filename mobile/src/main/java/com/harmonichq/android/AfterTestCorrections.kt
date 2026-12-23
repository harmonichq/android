package com.harmonichq.android

import android.content.Context
import com.harmonichq.data.HarmonicData
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.Glucose
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.suggestions.ForecastSuggestion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.time.Duration
import java.time.Instant

/**
 * The first bolus he gives after a counted carb-rise test, as a weak reading of the correction factor: how far glucose fell until it settled, for each unit that had acted by then.
 *
 * Nothing of it is kept. It is worked out again from the pump's history, the glucose readings and both carb logs whenever one of those may have changed, so carbs logged,
 * changed or taken out later count as they are now. docs/adr/adr-222-after-test-corrections.md gives the reason for each number.
 */
internal class AfterTestCorrections(
    private val rounds: TuningRounds,
    private val feed: GlucoseFeed,
    /** What the pump's history says it gave as basal, from just before one time to another. Throws when it cannot be read. */
    private val basal: (Instant, Instant) -> List<OvernightBasal.Basal>,
) {
    /** Works them out now and after each change, for as long as CommService runs. */
    suspend fun follow() = combine(rounds.record.map { it.tests() }.distinctUntilChanged(), HarmonicData.writes) { tests, _ -> tests }.collect { look(it) }

    /** What cannot be read leaves the readings as they were, until the next look. */
    suspend fun look(tests: List<Round> = rounds.record.value.tests()) = try {
        rounds.workedOut(ReadingSource.FOLLOW_UP_CORRECTION, tests.mapNotNull { after(it) })
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        Timber.e(e, "AfterTestCorrections: they could not be worked out")
    }

    private fun TuningRecord.tests(): List<Round> {
        val counted = readings(source = ReadingSource.CARB_RISE_TEST).filter { it.counted }.map { it.roundId }
        return rounds.filter { it.id in counted }
    }

    private suspend fun after(test: Round): Reading? {
        val ended = test.ending!!.at
        val bolus = rounds.firstBolus(ended, ended + WITHIN)?.takeIf { it.grams == 0 && !it.extended } ?: return null
        // The pump says every five minutes whether Control-IQ is on.
        if (test.controlIqBackOn == null || test.controlIqBackOn > bolus.at + CarbRise.GAP) return null
        val points = withContext(Dispatchers.IO) { feed.between((bolus.at - CarbRise.GAP).toEpochMilli(), (bolus.at + LATEST).toEpochMilli()) }
            .map { CarbRise.Point(Instant.ofEpochMilli(it.timeMs), it.mgdl?.toDouble() ?: if (it.bound == Bound.BELOW) Bound.LOW_LIMIT - 1.0 else null) }
        val before = points.lastOrNull { it.at <= bolus.at }?.mgdl ?: return null
        val (settled, after) = settled(points, bolus.at) ?: return null
        val from = minOf(ended, bolus.at - ACTS_FOR)
        val given = rounds.given(from, settled) ?: return null
        if (given.his.filter { it.at >= ended }.map { it.id } != listOf(bolus.id) || rounds.carbs(ended).any { it <= settled }) return null

        fun acted(at: Instant, units: Double) = units * (stillToAct(at, bolus.at) - stillToAct(at, settled))
        val boluses = given.his.map { it.at to (it.delivered ?: return null) } + given.automatic
        val each = withContext(Dispatchers.IO) { basal(from, settled) }.ifEmpty { return null }
        val beside = each.zip(each.drop(1).map { it.at } + settled) { b, next ->
            maxOf(b.at, from).let { acted(it, (b.given - b.programmed) * OvernightBasal.hours(Duration.between(it, next))) }
        }
        val units = boluses.sumOf { (at, units) -> acted(at, units) } + beside.sum()
        val fall = before - after
        if (units < LEAST_UNITS || fall < LEAST_FALL) return null
        return Reading(
            ReadingSource.FOLLOW_UP_CORRECTION, TuningSetting.CORRECTION_FACTOR, fall / units, ReadingUnit.MGDL_PER_UNIT, WEIGHT, bolus.at, test.id,
            hours = OvernightBasal.hours(Duration.between(bolus.at, settled)), units = units, from = before, to = after, change = fall, id = "after-${test.id}",
        )
    }

    /** When glucose had first settled after a bolus at [bolusAt], and at what, mg/dL; null while it has not. */
    private fun settled(points: List<CarbRise.Point>, bolusAt: Instant): Pair<Instant, Double>? =
        points.map { it.at }.filter { it >= bolusAt + SOONEST }.firstNotNullOfOrNull { at ->
            val level = CarbRatio.halfHour(points, at)?.map { it.second } ?: return@firstNotNullOfOrNull null
            if (level.max() - level.min() <= SETTLED_WITHIN) at to level.average() else null
        }

    /** The share of what was given [at] that had yet to act by [by]. */
    private fun stillToAct(at: Instant, by: Instant) = if (by <= at) 1.0 else ForecastSuggestion.shareStillToAct(Duration.between(at, by).toMillis() / 60_000.0)

    companion object {
        /** No more than this, mg/dL, between the highest and lowest of half an hour is settled, */
        private const val SETTLED_WITHIN = 15.0
        /** this long after the bolus at the soonest, and at the latest. */
        private val SOONEST: Duration = Duration.ofHours(2)
        private val LATEST: Duration = Duration.ofHours(5)
        /** A smaller fall than this, mg/dL, says nothing. */
        private const val LEAST_FALL = 40.0
        /** Nor does one of fewer units. */
        private const val LEAST_UNITS = 0.2
        /** A bolus later than this after the test is not looked for. */
        private val WITHIN: Duration = Duration.ofHours(12)
        /** Insulin from longer before the bolus has done all it will. */
        private val ACTS_FOR: Duration = Duration.ofHours(4)
        /** In tests: ADR 229's most for a weak reading. */
        private const val WEIGHT = 0.25

        fun of(context: Context) = context.applicationContext.let { app -> AfterTestCorrections(TuningRounds.of(app), Glucose.feed(app)) { from, until -> RoundSources.basal(app, from, until) } }
    }
}
