package com.harmonichq.data

import android.content.Context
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

/**
 * Insights from the harmonic server's own routes on the phone (`harmonic_data/server.py`). It
 * opens on the answers it last read, saved beside the store. It reads again in the background
 * once a day, when a past day changes and after a follow-up write: whether that is due is asked
 * when Insights asks ([refresh]) and after each write to the store while Harmonic is on screen.
 * Its read takes its turn after the Overview's and Day's, and hands the engine to any piece that
 * goes first between its parts ([Turns.handOver]); [updating] says while the
 * answers shown are older than the store.
 *
 * Each write goes through the server's own route, which keeps the follow-up rules: Snooze and
 * Restore are its guidance preferences, Done records a Plan, End Trial saves the Trial's verdicts.
 * The write shows in [answers] at once, as the engine will leave it, then Insights reads again.
 * A write the engine refuses (its card changed since it was drawn) records nothing, and the read
 * after it draws what the engine serves. One per process ([of]).
 */
class EngineInsights internal constructor(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : InsightsLink {
    private val app = context.applicationContext
    private val read = Held<InsightsJson.Read>()
    private var writesMade = 0

    private val asks = Asks(scope) {
        val since = HarmonicData.writes.value
        // A read a write crossed is from before it: the read the write asks for lands instead.
        val made = writesMade
        val saved = HarmonicData.savedInsights(app)
        if (writesMade != made) return@Asks
        read.land(saved, since) { json -> json.takeIf { it != "null" }?.let { runCatching { InsightsJson.read(it) }.getOrNull() } }
        if (read.current) return@Asks
        val json = Turns.take(Turns.INSIGHTS) {
            HarmonicData.insights(app) { Turns.handOver(Turns.INSIGHTS) }
        } ?: return@Asks
        if (writesMade != made) return@Asks
        read.land(Engine.Answer(json, current = true), since) { InsightsJson.read(it) }
    }

    override val answers: InsightsAnswers? get() = read.value?.answers

    override val updating: Boolean get() = !read.current

    override fun refresh() = asks.ask()

    override fun snooze(subject: String) {
        val token = read.value?.tokens?.get(subject) ?: return
        write("snooze", subject, token) {
            it.copy(queued = false, setAside = true, decidedAt = EngineJson.time(LocalDateTime.now()))
        }
    }

    override fun restore(subject: String) = write("restore", subject) {
        it.copy(queued = it.admitted && it.acknowledgment?.state != "waiting", setAside = false, decidedAt = null)
    }

    override fun done(subject: String) {
        val token = read.value?.tokens?.get(subject) ?: return
        write("done", subject, token) { it.copy(queued = false, acknowledgment = Acknowledgment("waiting")) }
    }

    override fun endTrial(trialId: String) {
        read.change { h ->
            InsightsJson.Read(
                h.answers.copy(changes = h.answers.changes.copy(activeId = null, activeKind = null, canFinishTrial = false)),
                h.tokens,
            )
        }
        send("end_trial", trialId)
    }

    /** Shows [change] on the [subject]'s candidate at once, then sends the write. */
    private fun write(name: String, subject: String, vararg rest: String, change: (Candidate) -> Candidate) {
        read.change { h ->
            val candidates = h.answers.guidance.candidates.map { if (it.subject == subject) change(it) else it }
            InsightsJson.Read(h.answers.copy(guidance = h.answers.guidance.copy(candidates = candidates)), h.tokens)
        }
        send(name, subject, *rest)
    }

    private fun send(name: String, vararg args: String) {
        writesMade++
        scope.launch {
            try {
                HarmonicData.followUp(app, name, *args)
            } catch (e: Exception) {
                // The engine refused it (its card changed since it was drawn), or could not load.
                Timber.w(e, "Harmonic engine: %s was not recorded", name)
            }
            asks.ask()
        }
    }

    companion object {
        private var instance: EngineInsights? = null

        /** The process's one Insights: an activity created again gets the same answers. Call on the main thread. */
        fun of(context: Context): EngineInsights = instance ?: EngineInsights(context).also { instance = it }
    }
}
