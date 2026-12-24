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
 * What Day reads from the engine and writes to the store ([engine] on the phone; a fake in tests).
 * [status], [day] and [navigator] answer as [Engine]'s do: `saved` reads what is kept at once,
 * otherwise the engine computes in its turn.
 */
internal interface DayEngine {
    suspend fun status(saved: Boolean): Engine.Answer<EngineJson.Frame>
    /** One day, with the phone's own marks: which boluses were suggestions and pre-boluses. */
    suspend fun day(date: LocalDate, saved: Boolean): Engine.Answer<DayAnswer>
    suspend fun navigator(month: YearMonth, saved: Boolean): Engine.Answer<DayNavigator>
    /** Works out ahead every finished day and past month that is not kept ([Engine.fill]). */
    suspend fun fill()
    suspend fun answer(prompt: Prompt, answer: PromptAnswer)
    suspend fun changeCarbs(entry: CarbEntry, grams: Int)
    suspend fun removeCarbs(entry: CarbEntry)
}

/** The phone's [DayEngine]: [Engine] over the store, and the phone's own records. */
internal class PhoneDayEngine(private val context: Context) : DayEngine {
    private val engine = Engine(context)
    override suspend fun status(saved: Boolean) = engine.status(saved)
    override suspend fun day(date: LocalDate, saved: Boolean) = engine.day(date, saved, ::mark)
    override suspend fun navigator(month: YearMonth, saved: Boolean) = engine.navigator(month, saved)
    override suspend fun fill() = engine.fill()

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
 * Day from the engine on the phone. A day or month Day asks for shows what is kept for it at
 * once, whatever the engine is computing, and is computed in its turn ([Turns]) only when what
 * is kept is not for the store as it is now. A finished day is kept by the
 * rows near it, so a new reading leaves it current, and every one that is not kept is worked out
 * ahead, after everything else ([DayEngine.fill]). The days either side of the open one are
 * held too, so a swipe finds them ready. Every answer stays on screen until its new
 * one lands.
 *
 * The frame (the first and latest days, the prompts) follows each write to the store while
 * Harmonic is on screen, since every tab shows whether Day has a question. The day Day last
 * opened, or before it opens any the latest day, and the picker's month, or the latest day's,
 * follow each write only while Day is open, or when nothing is held for them; any other is
 * looked at again when Day next asks for it. [updating] says while the frame, the open
 * day or the picker's month is older than the store. One per process ([of]).
 */
class EngineDay internal constructor(
    private val engine: DayEngine,
    private val today: () -> LocalDate = LocalDate::now,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : DayLink {
    override var state by mutableStateOf(DayState(today = today()))
        private set

    /** The store write each held answer was computed after; a later write makes it out of date. */
    private var writes = -1L
    private val dayAt = mutableMapOf<LocalDate, Long>()
    private val monthAt = mutableMapOf<YearMonth, Long>()
    private var opened by mutableStateOf<LocalDate?>(null)
    private var month by mutableStateOf<YearMonth?>(null)
    /** Months the picker reached that are not answered for the latest write. */
    private val months = linkedSetOf<YearMonth>()

    /** The writes to the carb log that Day has made: an answer asked for before the last may hold the old entry. */
    private var carbWrites = 0

    /** Whether each held answer is for the store as it is now. */
    private var frameCurrent by mutableStateOf(false)
    private val dayCurrent = mutableStateMapOf<LocalDate, Boolean>()
    private val monthCurrent = mutableStateMapOf<YearMonth, Boolean>()

    private val asks = Asks(scope, Tab.Day) {
        if (HarmonicData.writes.value != writes) {
            writes = HarmonicData.writes.value
            frameCurrent = false
            dayCurrent.clear()
            monthCurrent.clear()
        }
        val at = writes
        showFrame(engine.status(saved = true))
        // Before Day opens a day, the latest day and its month are worked out ahead of it.
        val day = (opened ?: state.latest)?.takeIf { dayAt[it] != at }
        val wanted = (months + listOfNotNull(month ?: state.latest?.let(YearMonth::from))).filter { monthAt[it] != at }
        months.clear()
        // What is kept first, at once; what is kept for the store as it is now is not computed again.
        if (day != null && dayCurrent[day] != true) readDay(day, saved = true)
        wanted.filter { monthCurrent[it] != true }.forEach { showMonth(it, engine.navigator(it, saved = true)) }
        // What reads today is older after every reading, so it is computed only for Day to show.
        if (day != null && (dayCurrent[day] == true || Turns.open == Tab.Day || day !in state.days)) {
            if (dayCurrent[day] != true) readDay(day, saved = false)
            dayAt[day] = at
        }
        if (!frameCurrent) showFrame(engine.status(saved = false))
        wanted.filter { monthCurrent[it] == true || Turns.open == Tab.Day || it !in state.navigator }.forEach {
            if (monthCurrent[it] != true) showMonth(it, engine.navigator(it, saved = false))
            monthAt[it] = at
        }
        // A day opened meanwhile goes first: it has asked, and its neighbours follow it.
        if (Turns.open == Tab.Day) opened?.takeIf { dayAt[it] == at }?.let { neighbours(it) }
    }

    /** The days either side of [date] that are not held yet. */
    private fun missingBeside(date: LocalDate): List<LocalDate> {
        val span = (state.first ?: return emptyList()).atDay(1)..(state.latest ?: return emptyList())
        return listOf(date.minusDays(1), date.plusDays(1)).filter { it in span && it !in state.days }
    }

    /** Readies the days either side of [date] for a swipe: what is kept, else worked out. */
    private suspend fun neighbours(date: LocalDate) {
        val missing = missingBeside(date)
        missing.forEach { kept(it) }
        for (day in missing) {
            if (opened != date) return // Day has moved on, and asks for the day it shows
            if (day !in state.days) readDay(day, saved = false)
        }
    }

    init {
        Asks(scope) { engine.fill() }
    }

    override val updating: Boolean by derivedStateOf {
        !frameCurrent || opened?.let { dayCurrent[it] != true } == true || month?.let { monthCurrent[it] != true } == true
    }

    override fun open(date: LocalDate) {
        opened = date
        if (date !in state.days) scope.launch { kept(date) }
        if (dayAt[date] != writes || missingBeside(date).isNotEmpty()) asks.ask()
    }

    /** Shows what is kept for [date] at once, unless an answer lands first. */
    private suspend fun kept(date: LocalDate) {
        val at = writes
        val before = carbWrites
        val answer = runCatching { engine.day(date, saved = true) }.getOrNull() ?: return
        if (date in state.days || before != carbWrites) return
        showDay(date, answer)
        if (at != writes) dayCurrent -= date // read before a write that has been noticed since
    }

    override fun month(month: YearMonth) {
        this.month = month
        if (month !in state.navigator) scope.launch {
            val at = writes
            val answer = runCatching { engine.navigator(month, saved = true) }.getOrNull() ?: return@launch
            if (month in state.navigator) return@launch
            showMonth(month, answer)
            if (at != writes) monthCurrent -= month // as in kept()
        }
        if (monthAt[month] != writes) {
            months += month
            asks.ask()
        }
    }

    override fun answer(prompt: Prompt, answer: PromptAnswer) {
        scope.launch {
            try {
                engine.answer(prompt, answer)
            } catch (e: Exception) {
                Timber.e(e, "Harmonic engine: the prompt's answer was not recorded")
            }
            asks.ask()
        }
    }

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

    private fun showFrame(answer: Engine.Answer<EngineJson.Frame>) {
        val frame = answer.value ?: return
        if (answer.current || state.latest == null) Turns.landed(Turns.DAY_FRAME, answer.current)
        state = state.copy(
            today = today(), first = frame.first, latest = frame.latest, targetRange = frame.targetRange,
            prompts = frame.prompts ?: state.prompts,
        )
        if (frame.prompts != null) frameCurrent = answer.current
    }

    /** Reads [date] and shows it, unless the carb log was written meanwhile: the ask that follows a write reads it again. */
    private suspend fun readDay(date: LocalDate, saved: Boolean) {
        val before = carbWrites
        val answer = engine.day(date, saved)
        if (before == carbWrites) showDay(date, answer)
    }

    /** An older answer lands only where nothing is held yet: it would undo a change to the carbs. */
    private fun showDay(date: LocalDate, answer: Engine.Answer<DayAnswer>) {
        if (!answer.current && date in state.days) {
            dayCurrent[date] = false
            return
        }
        answer.value?.let {
            // Not the days beside it, which are readied for a swipe.
            if (date == (opened ?: state.latest)) Turns.landed(Turns.DAY, answer.current)
            state = state.copy(days = state.days + (date to it))
            dayCurrent[date] = answer.current
        }
    }

    private fun showMonth(month: YearMonth, answer: Engine.Answer<DayNavigator>) {
        answer.value?.let {
            if (answer.current || month !in state.navigator) Turns.landed(Turns.MONTH, answer.current)
            state = state.copy(navigator = state.navigator + (month to it))
            monthCurrent[month] = answer.current
        }
    }

    companion object {
        private var instance: EngineDay? = null

        /** The process's one Day: an activity created again gets the same answers. Call on the main thread. */
        fun of(context: Context): EngineDay = instance ?: EngineDay(PhoneDayEngine(context.applicationContext)).also { instance = it }
    }
}
