package com.harmonichq.android

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.android.AdvisorHistory.carbRatioAt
import com.harmonichq.data.HarmonicData
import com.harmonichq.suggestions.CapturedProfile
import com.harmonichq.ui.insights.AFTER_TEST_CORRECTIONS
import com.harmonichq.ui.insights.CARB_RISE_TESTS
import com.harmonichq.ui.insights.Hours
import com.harmonichq.ui.insights.LastTest
import com.harmonichq.ui.insights.OVERNIGHT_CORRECTIONS
import com.harmonichq.ui.insights.RESCUE_CARBS
import com.harmonichq.ui.insights.SNOOZE_DAYS
import com.harmonichq.ui.insights.Setting
import com.harmonichq.ui.insights.SettingSuggestion
import com.harmonichq.ui.insights.Source
import com.harmonichq.ui.insights.TuningLink
import com.harmonichq.ui.insights.TuningReading
import com.harmonichq.ui.insights.TuningState
import com.harmonichq.ui.insights.end
import com.harmonichq.ui.insights.joined
import com.harmonichq.ui.insights.start
import com.harmonichq.ui.pump.ProfileSegment
import com.harmonichq.ui.tuning.FAST_CARBS
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Tuning's overnight tests and carb ratio tests, and its correction factor: [CorrectionFactorEstimate] of the readings the rounds stored, against the profile
 * the pump last gave, worked out again when either changes, and those readings by source. A suggestion only shows a value; the wearer programs it.
 *
 * What he said of a suggestion, one of these or one of several the engine has for a setting, is in the app's preferences, by its subject, which holds what it changes and which way:
 * another change is another suggestion, that he has said nothing of. As with the engine's, Done hides one until
 * the pump's settings are next captured; it is back if they have not moved. Snooze hides one for [SNOOZE_DAYS]. The fast carbs he chose are there too.
 */
class TuningRoundsLink internal constructor(
    private val context: Context,
    rounds: TuningRounds,
    scope: CoroutineScope,
    io: CoroutineDispatcher,
    private val now: () -> Instant,
) : TuningLink {
    private data class Known(
        val captured: CapturedProfile? = null, val measured: CorrectionFactorEstimate? = null, val sources: List<Source> = emptyList(), val testNights: List<TuningReading> = emptyList(),
        val ratioTests: List<TuningReading> = emptyList(), val nightsHold: Boolean = false, val lastTests: Map<Setting, LastTest> = emptyMap(),
    )

    private val prefs = context.getSharedPreferences("harmonic-tuning", Context.MODE_PRIVATE)
    private var known by mutableStateOf(Known())

    /** Counts what he said, which [state] reads from [prefs]. */
    private var said by mutableIntStateOf(0)

    init {
        scope.launch {
            combine(flow { emitAll(rounds.record) }, HarmonicData.writes) { record, _ -> know(record) }.flowOn(io).collect { known = it }
        }
    }

    private fun know(record: TuningRecord): Known {
        val captured = AdvisorHistory.profile(context)
        val clock = HarmonicData.pumpClock(context)
        val ratioAt = { at: Instant -> captured?.profile?.carbRatioAt(at, clock, now()) }
        val measured = CorrectionFactorEstimate.of(record.readings(TuningSetting.CORRECTION_FACTOR), ratioAt)
        return Known(
            captured, measured, SOURCES.mapNotNull { (source, name) -> source(record, source, name, measured != null, ratioAt) },
            record.readings(TuningSetting.OVERNIGHT_BASAL).filter { it.counted }.mapNotNull { OvernightBasal.reading(it, ZoneId.systemDefault()) },
            record.readings(TuningSetting.CARB_RATIO).filter { it.counted }.mapNotNull { CarbRatio.reading(it, ZoneId.systemDefault(), measured.orOn(captured?.profile, it.at, clock, now())) },
            nightsHold = captured != null && OvernightBasal.holds(record.readings, captured.profile::basalRateAt),
            lastTests = listOfNotNull(
                record.lastTest(RoundKind.OVERNIGHT_BASAL, ReadingSource.OVERNIGHT_BASAL_ROUND) { OvernightBasal.reading(it, ZoneId.systemDefault())?.value }?.let { Setting.Basal to it },
                record.lastTest(RoundKind.CARB_RATIO, ReadingSource.CARB_RATIO_ROUND) {
                    CarbRatio.reading(it, ZoneId.systemDefault(), measured.orOn(captured?.profile, it.at, clock, now()))?.value
                }?.let { Setting.CarbRatio to it },
                record.lastTest(RoundKind.CARB_RISE_TEST, ReadingSource.CARB_RISE_TEST) { CorrectionFactorEstimate.value(it, ratioAt) }?.let { Setting.CorrectionFactor to it },
            ).toMap(),
        )
    }

    /** The latest round of [kind] that was judged, with what [value] makes of its reading from [source]. One he said does not count is spoiled too. A night's is the date of its morning. */
    private fun TuningRecord.lastTest(kind: RoundKind, source: ReadingSource, value: (Reading) -> Double?): LastTest? {
        val round = rounds.lastOrNull { it.kind == kind && it.verdict != null } ?: return null
        val reading = readings(source = source).lastOrNull { it.roundId == round.id }
        val spoiled = round.verdict != Verdict.Counted || reading?.counted == false
        val at = (reading?.at ?: round.startedAt).atZone(ZoneId.systemDefault()).toLocalDateTime()
        return LastTest((if (kind == RoundKind.OVERNIGHT_BASAL) at.plusHours(12) else at).toLocalDate(), reading?.takeIf { !spoiled }?.let(value), spoiled)
    }

    /** The readings kept from [source], with the middle one's value; not counted before a round has [measured] anything. Null when there are none. */
    private fun source(record: TuningRecord, source: ReadingSource, name: String, measured: Boolean, ratioAt: (Instant) -> Double?): Source? {
        val (counted, not) = record.readings(TuningSetting.CORRECTION_FACTOR, source).partition { it.counted && measured }
        val readings = counted.ifEmpty { not }.mapNotNull { r ->
            val grams = record.rounds.find { it.id == r.roundId }?.ownCarbs?.sumOf { it.grams }?.takeIf { it > 0 && r.unit == ReadingUnit.MGDL_PER_GRAM }
            CorrectionFactorEstimate.value(r, ratioAt)?.let { TuningReading(r.at.atZone(ZoneId.systemDefault()).toLocalDateTime(), it, grams, r.from, r.to, rise = grams?.times(r.value)) }
        }
        if (readings.isEmpty()) return null
        val sorted = readings.map { it.value }.sorted()
        val middle = (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
        return Source(name, readings, "${middle.roundToInt()}", counted = counted.isNotEmpty())
    }

    override val state: TuningState get() {
        said
        val (captured, measured, sources, testNights, ratioTests, nightsHold, lastTests) = known
        val programmed = captured?.profile?.segments.orEmpty().map {
            ProfileSegment(it.startMinute, (it.basalRate * 1000).roundToInt(), (it.carbRatio * 1000).roundToLong(), it.isf.roundToInt())
        }
        fun said(what: String) = prefs.all.filterKeys { it.startsWith(what) }.map { (key, value) -> key.removePrefix(what) to value as String }.toMap()
        return TuningState(
            programmed, measured?.estimate, sources, measured?.let { suggestions(programmed, it) }.orEmpty(),
            snoozes = said(SNOOZE).mapValues { (_, day) -> LocalDate.parse(day).plusDays(SNOOZE_DAYS) }.filterValues { today() < it },
            done = said(DONE).filterValues { it == captured?.capturedAt }.keys,
            fastCarbs = prefs.getInt(FAST, FAST_CARBS.first()), testNights = testNights,
            ratioTests = ratioTests, ratioCarbs = prefs.getInt(RATIO, FAST_CARBS.last()), nightsHold = nightsHold, factorWithoutNights = measured?.withoutNights,
            strongerWaits = measured?.let { strongerWaits(programmed, it) }.orEmpty(), lastTests = lastTests,
        )
    }

    /** The hours of the segments for which a stronger factor waits, neighbors as one. */
    private fun strongerWaits(programmed: List<ProfileSegment>, measured: CorrectionFactorEstimate) =
        programmed.indices.filter { measured.strongerWaits(programmed[it].correction) }.fold(emptyList<Pair<Int, Int>>()) { hours, i ->
            val (start, end) = programmed[i].startMinutes to programmed.end(i)
            if (hours.lastOrNull()?.second == start) hours.dropLast(1) + (hours.last().first to end) else hours + (start to end)
        }

    /** One for each time of day with one factor on the pump, neighboring segments as one. */
    private fun suggestions(programmed: List<ProfileSegment>, measured: CorrectionFactorEstimate) =
        joined(programmed.mapIndexed { i, s -> Hours(s.startMinutes, programmed.end(i)) to s.correction }).mapNotNull { (hours, from) ->
            measured.step(from)?.let { to ->
                SettingSuggestion("setting:correction_factor:${hours.start}:$from>$to", Setting.CorrectionFactor, hours.start, hours.end, from.toDouble(), to.toDouble())
            }
        }

    private fun today() = now().atZone(ZoneId.systemDefault()).toLocalDate()

    override fun snooze(subject: String) = say { putString(SNOOZE + subject, today().toString()) }

    override fun restore(subject: String) = say { remove(SNOOZE + subject) }

    override fun done(subject: String) = say { putString(DONE + subject, known.captured?.capturedAt) }

    override fun fastCarbs(grams: Int) = say { putInt(FAST, grams) }

    override fun ratioCarbs(grams: Int) = say { putInt(RATIO, grams) }

    private fun say(what: SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(what).apply()
        said++
    }

    companion object {
        /** Before a subject: the day he snoozed it, and the capture that Done waits past. */
        private const val SNOOZE = "snooze "
        private const val DONE = "done "

        /** The grams a carb-rise test's start panel opens on, and a carb ratio round's. */
        private const val FAST = "fast carbs"
        private const val RATIO = "carb ratio carbs"

        /** Where a correction factor's readings come from, in the order Tuning lists them. */
        private val SOURCES = listOf(
            ReadingSource.CARB_RISE_TEST to CARB_RISE_TESTS, ReadingSource.OVERNIGHT_CORRECTION_ROUND to OVERNIGHT_CORRECTIONS,
            ReadingSource.FOLLOW_UP_CORRECTION to AFTER_TEST_CORRECTIONS, ReadingSource.RESCUE_CARBS to RESCUE_CARBS,
        )

        private var instance: TuningRoundsLink? = null

        fun of(context: Context): TuningRoundsLink = instance ?: context.applicationContext.let { app ->
            TuningRoundsLink(app, TuningRounds.of(app), MainScope(), Dispatchers.IO, Instant::now)
        }.also { instance = it }
    }
}
