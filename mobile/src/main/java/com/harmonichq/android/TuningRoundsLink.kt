package com.harmonichq.android

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.data.HarmonicData
import com.harmonichq.suggestions.CapturedProfile
import com.harmonichq.ui.insights.CORRECTION_FACTOR
import com.harmonichq.ui.insights.SNOOZE_DAYS
import com.harmonichq.ui.insights.SettingSuggestion
import com.harmonichq.ui.insights.SnoozedSuggestion
import com.harmonichq.ui.insights.TuningLink
import com.harmonichq.ui.insights.TuningState
import com.harmonichq.ui.insights.end
import com.harmonichq.ui.pump.ProfileSegment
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
 * Tuning's correction factor: [CorrectionFactorEstimate] of the readings the rounds stored, against the profile
 * the pump last gave, worked out again when either changes. A suggestion only shows a value; the wearer programs it.
 *
 * What he said of a suggestion is in the app's preferences, by its subject, which holds the change itself:
 * another change is another suggestion, that he has said nothing of. As with the engine's, Done hides one until
 * the pump's settings are next captured; it is back if they have not moved. Snooze hides one for [SNOOZE_DAYS].
 */
class TuningRoundsLink internal constructor(
    private val context: Context,
    rounds: TuningRounds,
    scope: CoroutineScope,
    io: CoroutineDispatcher,
    private val now: () -> Instant,
) : TuningLink {
    private data class Known(val captured: CapturedProfile? = null, val measured: CorrectionFactorEstimate? = null)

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
        val measured = CorrectionFactorEstimate.of(record.readings(TuningSetting.CORRECTION_FACTOR)) { at ->
            // The pump's lead over the phone is measured as of now. The reading's own offset would count a clock change since as lead.
            clock.aheadOfPhone(now())?.let { ahead ->
                val time = at.atZone(clock.zone)
                captured?.profile?.onPhoneClock(ahead)?.segmentAt(time.hour * 60 + time.minute)?.carbRatio
            }
        }
        return Known(captured, measured)
    }

    override val state: TuningState get() {
        said
        val (captured, measured) = known
        val programmed = captured?.profile?.segments.orEmpty().map {
            ProfileSegment(it.startMinute, (it.basalRate * 1000).roundToInt(), (it.carbRatio * 1000).roundToLong(), it.isf.roundToInt())
        }
        val all = measured?.let { suggestions(programmed, it) }.orEmpty().filter { prefs.getString(DONE + it.subject, null) != captured?.capturedAt }
        val (snoozed, shown) = all.map { it to snoozedUntil(it) }.partition { (_, until) -> until != null && today() < until }
        return TuningState(programmed, measured?.estimate, measured?.tests?.size ?: 0, shown.map { it.first }, snoozed.map { (s, until) -> SnoozedSuggestion(s, until!!) })
    }

    private fun suggestions(programmed: List<ProfileSegment>, measured: CorrectionFactorEstimate) = programmed.mapIndexedNotNull { i, s ->
        CorrectionFactorEstimate.step(s.correction, measured.estimate)?.let { to ->
            SettingSuggestion(
                "setting:correction_factor:${s.startMinutes}:${s.correction}>$to", CORRECTION_FACTOR, s.startMinutes, programmed.end(i),
                s.correction.toDouble(), to.toDouble(), measured.estimate, "mg/dL/U", 0, "Tests", measured.tests.size, measured.tests,
            )
        }
    }

    private fun today() = now().atZone(ZoneId.systemDefault()).toLocalDate()

    private fun snoozedUntil(s: SettingSuggestion) = prefs.getString(SNOOZE + s.subject, null)?.let { LocalDate.parse(it).plusDays(SNOOZE_DAYS) }

    override fun snooze(subject: String) = say { putString(SNOOZE + subject, today().toString()) }

    override fun restore(subject: String) = say { remove(SNOOZE + subject) }

    override fun done(subject: String) = say { putString(DONE + subject, known.captured?.capturedAt) }

    private fun say(what: SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(what).apply()
        said++
    }

    companion object {
        /** Before a subject: the day he snoozed it, and the capture that Done waits past. */
        private const val SNOOZE = "snooze "
        private const val DONE = "done "

        private var instance: TuningRoundsLink? = null

        fun of(context: Context): TuningRoundsLink = instance ?: context.applicationContext.let { app ->
            TuningRoundsLink(app, TuningRounds.of(app), MainScope(), Dispatchers.IO, Instant::now)
        }.also { instance = it }
    }
}
