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
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.time.Duration
import java.time.Instant
import kotlin.math.roundToLong

/**
 * The first bolus he gives after a counted carb-rise test, as a weak reading of the correction factor: how far glucose fell until it settled, for each unit that had acted by then.
 *
 * What the pump and the sensor say of one is kept in [file] once it is known, by its test, for the pump's clock cannot date records from long ago. Whether it counts is worked out again
 * whenever something is stored, from both carb logs and the rounds, so carbs logged, changed or taken out later count as they are now. docs/adr/adr-222-after-test-corrections.md gives the reason for each number.
 */
internal class AfterTestCorrections(
    private val file: File,
    private val rounds: TuningRounds,
    private val feed: GlucoseFeed,
    /** What the pump's history says it gave as basal, from just before one time to another. Throws when it cannot be read. */
    private val basal: (Instant, Instant) -> List<OvernightBasal.Basal>,
    private val clock: () -> Instant,
) {
    /** By the id of each one's test. */
    private var kept: Map<String, Reading>
        get() = known ?: read().also { known = it }
        set(all) { known = all }
    private var known: Map<String, Reading>? = null

    /** Works them out now and after each change, for as long as CommService runs. */
    suspend fun follow() = combine(rounds.record.map { it.rounds to it.tests() }.distinctUntilChanged(), HarmonicData.writes) { _, _ -> }.collect { look() }

    /** What cannot be read leaves the readings as they were, until the next look. */
    suspend fun look() = try {
        withContext(Dispatchers.IO) {
            val record = rounds.record.value
            val tests = record.tests()
            for (test in tests.filter { it.ending!!.at + LOOKED_FOR > clock() && kept[it.id]?.let { found -> found.at + LATE > clock() } != false }) try {
                val now = kept - test.id + listOfNotNull(after(test)?.let { test.id to it })
                if (now != kept) file.keepWhole(json(now))
                kept = now
            } catch (e: Exception) {
                failed(e)
            }
            rounds.workedOut(ReadingSource.FOLLOW_UP_CORRECTION, tests.mapNotNull { test -> kept[test.id]?.takeIf { it.counts(test, record) } })
        }
    } catch (e: Exception) {
        failed(e)
    }

    private suspend fun failed(e: Exception) {
        currentCoroutineContext().ensureActive()
        Timber.e(e, "AfterTestCorrections: they could not be worked out")
    }

    private fun read(): Map<String, Reading> = if (!file.exists()) emptyMap() else
        JSONObject(file.readText()).let { o -> o.keys().asSequence().associateWith { TuningFile.reading(o.getJSONObject(it)) } }

    private fun json(all: Map<String, Reading>) = JSONObject().apply { all.forEach { (test, reading) -> put(test, TuningFile.reading(reading)) } }

    private fun TuningRecord.tests(): List<Round> {
        val counted = readings(source = ReadingSource.CARB_RISE_TEST).filter { it.counted }.map { it.roundId }
        return rounds.filter { it.id in counted }
    }

    /** Whether no carbs were eaten between [test] and when glucose had settled, and no other round began then: that has its own use for the bolus. */
    private suspend fun Reading.counts(test: Round, record: TuningRecord): Boolean {
        val meanwhile = test.ending!!.at..at + Duration.ofMillis((hours!! * 3_600_000).roundToLong())
        return record.rounds.none { it.id != test.id && (it.since in meanwhile || it.startedAt in meanwhile) } && rounds.carbs(meanwhile.start).none { it in meanwhile }
    }

    private suspend fun after(test: Round): Reading? {
        val ended = test.ending!!.at
        val bolus = rounds.boluses(ended).firstOrNull()?.takeIf { it.at <= ended + WITHIN && it.grams == 0 && !it.extended } ?: return null
        // The pump says every five minutes whether Control-IQ is on.
        if (test.controlIqBackOn == null || test.controlIqBackOn > bolus.at + CarbRise.GAP) return null
        val points = feed.since((bolus.at - CarbRise.GAP).toEpochMilli()).map { CarbRise.Point(Instant.ofEpochMilli(it.timeMs), it.mgdl?.toDouble() ?: if (it.bound == Bound.BELOW) Bound.LOW_LIMIT - 1.0 else null) }
        val before = points.lastOrNull { it.at <= bolus.at }?.mgdl ?: return null
        val level = settled(points, bolus.at) ?: return null
        val settled = level.last().first
        val from = minOf(ended, bolus.at - ACTS_FOR)
        val given = rounds.given(from, settled) ?: return null
        if (given.his.filter { it.at >= ended }.map { it.id } != listOf(bolus.id)) return null

        val each = basal(from, settled)
        if (each.isEmpty() || each.first().at > from) return null
        val beside = each.zip(each.drop(1).map { it.at } + settled) { b, next -> maxOf(b.at, from).let { it to (b.given - b.programmed) * OvernightBasal.hours(Duration.between(it, next)) } }
        val all = given.his.map { it.at to (it.delivered ?: return null) } + given.automatic + beside
        // By each reading that the level is the mean of: insulin acts on while glucose settles.
        val units = level.map { (by, _) -> all.sumOf { (at, units) -> units * (stillToAct(at, bolus.at) - stillToAct(at, by)) } }.average()
        val after = level.map { it.second }.average()
        val fall = before - after
        if (units < LEAST_UNITS || fall < LEAST_FALL) return null
        return Reading(
            ReadingSource.FOLLOW_UP_CORRECTION, TuningSetting.CORRECTION_FACTOR, fall / units, ReadingUnit.MGDL_PER_UNIT, WEIGHT, bolus.at, test.id,
            hours = OvernightBasal.hours(Duration.between(bolus.at, settled)), units = units, from = before, to = after, change = fall, id = "after-${test.id}",
        )
    }

    /** The first half hour of readings in which glucose had settled after a bolus at [bolusAt]; null while it has not. */
    private fun settled(points: List<CarbRise.Point>, bolusAt: Instant): List<Pair<Instant, Double>>? =
        points.map { it.at }.filter { it >= bolusAt + SOONEST && it <= bolusAt + LATEST }.firstNotNullOfOrNull { at ->
            CarbRatio.halfHour(points, at)?.takeIf { half -> half.maxOf { it.second } - half.minOf { it.second } <= SETTLED_WITHIN }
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
        /** A test's bolus is looked for this long. The pump's clock is known for 8 days back, and the insulin before the bolus is dated by it too. */
        private val LOOKED_FOR: Duration = Duration.ofDays(7)
        /** Glucose readings can come this long after they were taken: until then what was found is worked out again. */
        private val LATE: Duration = Duration.ofDays(1)
        /** A bolus later than this after the test is not looked for. */
        private val WITHIN: Duration = Duration.ofHours(12)
        /** Insulin from longer before the bolus has done all it will. */
        private val ACTS_FOR: Duration = Duration.ofHours(4)
        /** In tests: ADR 229's most for a weak reading. */
        private const val WEIGHT = 0.25

        fun file(context: Context) = File(context.filesDir, "harmonic-tuning/after-tests.json")

        fun of(context: Context) = context.applicationContext.let { app ->
            AfterTestCorrections(file(app), TuningRounds.of(app), Glucose.feed(app), { from, until -> RoundSources.basal(app, from, until) }, Instant::now)
        }
    }
}
