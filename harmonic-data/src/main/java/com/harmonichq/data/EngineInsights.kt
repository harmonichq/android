package com.harmonichq.data

import android.content.Context
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.ui.insights.Acknowledgment
import com.harmonichq.ui.insights.Candidate
import com.harmonichq.ui.insights.InsightsAnswers
import com.harmonichq.ui.insights.InsightsLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import java.time.LocalDateTime

/** What Insights reads from the engine and writes to it ([PhoneInsightsEngine] on the phone; a fake in tests). */
internal interface InsightsEngine {
    /** The last whole read, and whether it is for the finished days and follow-up state as they are now. */
    suspend fun saved(): Engine.Answer<InsightsJson.Read>
    /** Everything Insights draws, in its turn. */
    suspend fun read(): InsightsJson.Read
    /** One of his decisions; it throws when the history refuses it. */
    suspend fun decide(decision: Decision)
}

/** What he decided about a card, by its subject and the token of the card as he saw it, or about the change that is watched. */
internal sealed interface Decision {
    data class Snooze(val subject: String, val token: String) : Decision
    data class Restore(val subject: String) : Decision
    data class Done(val subject: String, val token: String) : Decision
    data class EndWatched(val id: String) : Decision
}

internal class PhoneInsightsEngine(private val context: Context) : InsightsEngine {
    private val engine = Engine(context)
    override suspend fun saved() = engine.insights(saved = true)
    override suspend fun read() = engine.insights(saved = false).value!!

    override suspend fun decide(decision: Decision) = try {
        HarmonicData.decide(context) { writer, now ->
            when (decision) {
                is Decision.Snooze -> writer.snooze(decision.subject, decision.token, now)
                is Decision.Restore -> writer.restore(decision.subject)
                is Decision.Done -> writer.done(decision.subject, decision.token, now)
                is Decision.EndWatched -> writer.endWatched(decision.id, now)
            }
        }
    } catch (e: Exception) {
        // Insights is worked out once a day, so today's readings may have changed the card's suggestion since.
        engine.outdateInsights()
        throw e
    }
}

/**
 * Insights as Kotlin works it out from the store ([Analysis]). It
 * opens on the answers it last read, which are kept. It reads again in the background
 * once a day, when a past day changes and after a follow-up write: whether that is due is asked
 * when Insights asks ([refresh]) and after each write to the store while Harmonic is on screen.
 * Its read takes its turn after the Overview's; [updating] says while the
 * answers shown are older than the store.
 *
 * Each decision is saved in the history ([StoreWriter][com.harmonichq.data.store.StoreWriter]), which keeps the rules.
 * It shows in [answers] at once, as the history will have it, then Insights reads again.
 * One that was not saved (its card changed since it was drawn, or the history could not be written) is
 * taken out of [answers] at once and is [unsaved], and the read after it draws the card as it is. One per process ([of]).
 */
class EngineInsights internal constructor(
    private val engine: InsightsEngine,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : InsightsLink {
    private val read = Held<InsightsJson.Read>(Turns.INSIGHTS)
    private var writesMade = 0

    /** What is being saved: [read] does not have it yet, and [answers] does. */
    private var saving by mutableStateOf(emptyList<Change>())
    private class Change(val subject: String, val shown: (InsightsAnswers) -> InsightsAnswers)

    private val asks = Asks(scope) {
        val since = HarmonicData.writes.value
        // A read a write crossed is from before it: the read the write asks for lands instead.
        if (saving.isNotEmpty()) return@Asks
        val made = writesMade
        val saved = engine.saved()
        if (writesMade != made) return@Asks
        read.land(saved, since)
        if (read.current) return@Asks
        val answer = engine.read()
        if (writesMade != made) return@Asks
        read.land(Engine.Answer(answer, current = true), since)
    }

    override val answers: InsightsAnswers? by derivedStateOf { read.value?.let { saving.fold(it.answers) { answers, change -> change.shown(answers) } } }

    override var unsaved by mutableStateOf(emptyMap<String, InsightsLink.Unsaved>())
        private set

    override val isSaving: Boolean get() = saving.isNotEmpty()

    override val updating: Boolean get() = !read.current

    override fun refresh() {
        unsaved = emptyMap()
        asks.ask()
    }

    override fun snooze(subject: String) {
        val token = read.value?.tokens?.get(subject) ?: return
        change(subject, Decision.Snooze(subject, token)) {
            it.copy(queued = false, setAside = true, decidedAt = EngineJson.time(LocalDateTime.now()))
        }
    }

    override fun restore(subject: String) = change(subject, Decision.Restore(subject)) {
        it.copy(queued = it.admitted && it.acknowledgment?.state != "waiting", setAside = false, decidedAt = null)
    }

    override fun done(subject: String) {
        val token = read.value?.tokens?.get(subject) ?: return
        change(subject, Decision.Done(subject, token)) { it.copy(queued = false, acknowledgment = Acknowledgment("waiting")) }
    }

    override fun endTrial(trialId: String) = send(Decision.EndWatched(trialId), Change(trialId) {
        it.copy(changes = it.changes.copy(activeId = null, activeKind = null, canFinishTrial = false))
    })

    /** Shows [change] on the [subject]'s candidate at once, and sends the [decision]. */
    private fun change(subject: String, decision: Decision, change: (Candidate) -> Candidate) = send(decision, Change(subject) { a ->
        a.copy(guidance = a.guidance.copy(candidates = a.guidance.candidates.map { if (it.subject == subject) change(it) else it }))
    })

    private fun send(decision: Decision, change: Change) {
        writesMade++
        unsaved = unsaved - change.subject
        saving = saving + change
        scope.launch {
            try {
                engine.decide(decision)
                read.change { InsightsJson.Read(change.shown(it.answers), it.tokens) }
            } catch (e: Exception) {
                // Its card changed since it was drawn, or the history could not be written.
                Timber.w(e, "Harmonic engine: %s was not recorded", decision::class.java.simpleName)
                unsaved = unsaved + (change.subject to InsightsLink.Unsaved())
            }
            saving = saving - change
            asks.ask()
        }
    }

    companion object {
        private var instance: EngineInsights? = null

        /** The process's one Insights: an activity created again gets the same answers. Call on the main thread. */
        fun of(context: Context): EngineInsights = instance ?: EngineInsights(PhoneInsightsEngine(context.applicationContext)).also { instance = it }
    }
}
