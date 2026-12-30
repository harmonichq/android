package com.harmonichq.data

import android.content.Context
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.day.CarbEntry
import com.harmonichq.ui.day.DayAnswer
import com.harmonichq.ui.day.DayLink
import com.harmonichq.ui.day.DayNavigator
import com.harmonichq.ui.day.DayState
import com.harmonichq.ui.day.Prompt
import com.harmonichq.ui.day.PromptAnswer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import timber.log.Timber
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

/**
 * What Day reads from the store and writes to it ([Engine]'s answers on the phone; a fake in tests). Each is of the store
 * as it is now, in a fraction of a second.
 */
internal interface DayEngine {
    /** The first and latest days, and Day's questions. */
    suspend fun frame(): EngineJson.Frame
    /** One day, with the phone's own marks: which boluses were suggestions and pre-boluses. */
    suspend fun day(date: LocalDate): DayAnswer
    suspend fun navigator(month: YearMonth): DayNavigator
    suspend fun answer(prompt: Prompt, answer: PromptAnswer)
    suspend fun changeCarbs(entry: CarbEntry, grams: Int)
    suspend fun removeCarbs(entry: CarbEntry)
}

/** The phone's [DayEngine]: [Engine] over the store, and the phone's own records. */
internal class PhoneDayEngine(private val context: Context) : DayEngine {
    private val engine = Engine(context)
    override suspend fun frame() = engine.dayFrame()
    override suspend fun day(date: LocalDate) = engine.day(date, ::mark)
    override suspend fun navigator(month: YearMonth) = engine.navigator(month)

    private fun mark(day: DayAnswer): DayAnswer {
        val clock = runCatching { HarmonicData.pumpClock(context) }.getOrNull()
        val now = Instant.now()
        val suggested = runCatching { SuggestionRecord.mark(day, SuggestionRecord.delivered(context), clock!!, now) }.getOrDefault(day)
        return runCatching { PreBolusRecord.mark(suggested, PreBolusRecord.read(context), clock!!, now) }.getOrDefault(suggested)
    }

    override suspend fun answer(prompt: Prompt, answer: PromptAnswer) {
        HarmonicData.answerPrompt(context, prompt.detector, EngineJson.time(prompt.anchorT), answer.wire, (answer as? PromptAnswer.Carbs)?.grams)
    }

    override suspend fun changeCarbs(entry: CarbEntry, grams: Int) = HarmonicData.changeCarbs(context, entry.id, grams.toDouble())
    override suspend fun removeCarbs(entry: CarbEntry) = HarmonicData.takeOutCarbs(context, entry.id)
}

/**
 * Day on the phone. A day, a month or the frame (the first and latest days, the questions) is worked out when Day asks for
 * it, beside whatever the engine is computing, and stays on screen until its new one lands. The days either side of the open
 * one are held too, so a swipe finds them ready.
 *
 * The frame follows each write to the store while Harmonic is on screen, since every tab shows whether Day has a question.
 * The day Day last opened, or before it opens any the latest day, follows each write only while Day is open, or when nothing
 * is held for it; any other is looked at again when Day next asks for it. [updating] says while the frame, the open
 * day or the picker's month is older than the store. One per process ([of]).
 */
class EngineDay internal constructor(
    private val engine: DayEngine,
    private val today: () -> LocalDate = LocalDate::now,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : DayLink {
    override var state by mutableStateOf(DayState(today = today()))
        private set

    /** The store's writes as Day last noticed them. An answer held from before the last of them is out of date. */
    private var writes by mutableStateOf(-1L)
    private var frameAt by mutableStateOf<Long?>(null)
    private val dayAt = mutableStateMapOf<LocalDate, Long>()
    private val monthAt = mutableStateMapOf<YearMonth, Long>()
    private var opened by mutableStateOf<LocalDate?>(null)
    private var month by mutableStateOf<YearMonth?>(null)

    /** The writes to the carb log that Day has made: an answer asked for before the last may hold the old entry. */
    private var carbWrites = 0

    private val asks = Asks(scope, Tab.Day) {
        writes = HarmonicData.writes.value
        state = state.copy(today = today())
        // First, as every tab shows whether Day has a question: a day that cannot be read does not hold it up.
        if (frameAt != writes) readFrame()
        // Before Day opens a day, the latest day and its month are worked out ahead of it.
        (opened ?: state.latest)?.let { readDay(it) }
        // A day opened meanwhile goes first.
        if (Turns.open == Tab.Day) opened?.takeIf { dayAt[it] == writes }?.let { neighbours(it) }
        // Last, so that a month that cannot be read holds up nothing.
        (month ?: state.latest?.let(YearMonth::from))?.takeIf { monthAt[it] != writes }?.let { readMonth(it) }
    }

    /** The days either side of [date] that are not held yet. */
    private fun missingBeside(date: LocalDate): List<LocalDate> {
        val span = (state.first ?: return emptyList()).atDay(1)..(state.latest ?: return emptyList())
        return listOf(date.minusDays(1), date.plusDays(1)).filter { it in span && it !in state.days }
    }

    /** Readies the days either side of [date] for a swipe. */
    private suspend fun neighbours(date: LocalDate) {
        for (day in missingBeside(date)) {
            if (opened != date) return // Day has moved on, and asks for the day it shows
            readDay(day)
        }
    }

    override val updating: Boolean by derivedStateOf {
        frameAt != writes || opened?.let { dayAt[it] != writes } == true || month?.let { monthAt[it] != writes } == true
    }

    override fun open(date: LocalDate) {
        opened = date
        if (dayAt[date] != writes || missingBeside(date).isNotEmpty()) asks.ask()
    }

    override suspend fun current(date: LocalDate): DayAnswer? = try {
        engine.day(date)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "Harmonic engine: the day could not be read")
        null
    }

    override fun month(month: YearMonth) {
        this.month = month
        if (monthAt[month] != writes) scope.launch {
            try {
                readMonth(month)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                asks.ask() // which reads it again, later each time while it fails
            }
        }
    }

    /** Finished even if the panel that asked for it has closed. */
    override suspend fun answer(prompt: Prompt, answer: PromptAnswer): Boolean = scope.async {
        try {
            engine.answer(prompt, answer)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Harmonic engine: the prompt's answer was not recorded")
            false
        }.also { asks.ask() }
    }.await()

    override suspend fun changeCarbs(entry: CarbEntry, grams: Int) =
        logged({ engine.changeCarbs(entry, grams) }) { if (it.id == entry.id) it.copy(grams = grams.toDouble()) else it }

    override suspend fun removeCarbs(entry: CarbEntry) = logged({ engine.removeCarbs(entry) }) { it.takeIf { it.id != entry.id } }

    /**
     * [write] to the carb log, then every held day with the entries as [now] has them, at once: the engine's own answer
     * follows. It is finished even if the panel that asked for it has closed.
     */
    private suspend fun logged(write: suspend () -> Unit, now: (CarbEntry) -> CarbEntry?): Boolean = scope.async {
        try {
            write()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Harmonic engine: the carb log was not changed")
            return@async false
        }
        carbWrites++
        state = state.copy(days = state.days.mapValues { (_, day) -> day.copy(carbEntries = day.carbEntries.mapNotNull(now)) })
        asks.ask()
        true
    }.await()

    private suspend fun readFrame() {
        val frame = engine.frame()
        state = state.copy(first = frame.first, latest = frame.latest, targetRange = frame.targetRange, prompts = frame.prompts)
        frameAt = writes
    }

    /** Reads [date] where it is out of date and Day shows it, or it is not held at all. */
    private suspend fun readDay(date: LocalDate) {
        if (dayAt[date] == writes || (date in state.days && Turns.open != Tab.Day)) return
        val before = carbWrites
        val day = engine.day(date)
        if (before != carbWrites) return // the ask that follows the write to the carb log reads it again
        state = state.copy(days = state.days + (date to day))
        dayAt[date] = writes
    }

    private suspend fun readMonth(month: YearMonth) {
        val at = writes
        val read = engine.navigator(month)
        // Of one read before a write that has been noticed since, only a month not held yet is shown.
        if (at != writes && month in state.navigator) return
        state = state.copy(navigator = state.navigator + (month to read))
        monthAt[month] = at
    }

    companion object {
        private var instance: EngineDay? = null

        /** The process's one Day: an activity created again gets the same answers. Call on the main thread. */
        fun of(context: Context): EngineDay = instance ?: EngineDay(PhoneDayEngine(context.applicationContext)).also { instance = it }
    }
}
