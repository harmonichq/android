package com.harmonichq.data.store

import com.harmonichq.analysis.changes.HowEnded
import com.harmonichq.analysis.changes.Watched
import com.harmonichq.analysis.changes.doneSuggestions
import com.harmonichq.analysis.changes.ending
import com.harmonichq.analysis.changes.reconciled
import com.harmonichq.analysis.changes.savedIn
import com.harmonichq.analysis.changes.text
import com.harmonichq.analysis.changes.trials
import com.harmonichq.analysis.changes.watchedChanges
import com.harmonichq.analysis.insights.SNOOZE_VERSION
import com.harmonichq.analysis.insights.Suggestion
import com.harmonichq.analysis.insights.insights
import com.harmonichq.analysis.python.json
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.WallTime
import java.time.LocalDateTime

/**
 * The watched changes of the settings and his decisions about suggestions, as the engine's `watched_change.py` and the routes of its `api.py` write them, less
 * what the app does not read (docs/design/native-engine.md, piece 20). [count] ends each write.
 */
internal class Decisions(private val store: StoreFile) {
    private val revision get() = store.rows("SELECT revision FROM input_data_revision WHERE id = 1").single()[0] as Long

    /** Whether the changes were looked at since the last write. */
    val current: Boolean get() = store.rows("SELECT 1 FROM follow_up_frontier WHERE reconciled_input_revision = ?", revision).isNotEmpty()

    /** Counts this as one write to the history, of nothing that was recorded. [current]: the changes are still, or now, looked at. */
    fun count(current: Boolean = true) {
        store.change("UPDATE input_data_revision SET revision = revision + 1 WHERE id = 1")
        if (current) store.change("UPDATE follow_up_frontier SET reconciled_input_revision = ?", revision)
    }

    /** Saves what is new since the last look; returns how many rows it changed. */
    fun look(now: LocalDateTime): Int {
        if (current) return 0
        val watched = store.rows("SELECT trial_id, detected_at FROM follow_up_frontier WHERE trial_id IS NOT NULL").singleOrNull()
            ?.let { (id, at) -> Watched(id as String, WallTime.parse(at as String)) }
        val found = reconciled(trials(store.rows), doneSuggestions(store.rows), watched, History(store.rows))
        val at = WallTime.parse(store.stamp(now))
        for (trial in found.new) save("trial", trial.id, trial.text(at, revision + 1))
        for ((id, ending) in found.ended) save("trial", id, ending.savedIn(record("trial", id)!!, at, ending.at, revision + 1))
        for (settled in found.settled) "${settled.suggestion.at}".let { save("plan", it, settled.savedIn(record("plan", it), at)) }
        store.put("follow_up_frontier", listOf("singleton"),
            mapOf("singleton" to 1L, "trial_id" to found.watched?.id, "detected_at" to found.watched?.changedAt?.toString(), "reconciled_input_revision" to revision + 1))
        return found.new.size + found.ended.size + found.settled.size + 1
    }

    /** Only after a [look], in the same write. */
    fun done(subject: String, token: String, now: LocalDateTime) {
        val suggestion = drawn(subject, token)
        check(suggestion.kind == "setting" && suggestion.queued) { "not up for an answer" }
        // Without one, no later reading of the settings could settle it.
        check(History(store.rows).snapshots.lastOrNull()?.run { profile(activeProfile) } != null) { "the pump's settings are not known" }
        store.change("INSERT INTO plan_history (applied_at, items_json) VALUES (?, ?)", store.stamp(now), json(suggestion.items, compact = false))
    }

    /** Only after a [look], in the same write. */
    fun end(id: String, now: LocalDateTime) {
        val history = History(store.rows)
        val watched = watchedChanges(store.rows, history)
        check(watched.active?.trial?.id == id && watched.active!!.complete) { "not watched, or not for long enough" }
        val at = WallTime.parse(store.stamp(now))
        val until = history.latestRecord()!!
        save("trial", id, ending(watched.active!!.trial, HowEnded.BY_HAND, at, history, until).savedIn(record("trial", id)!!, at, until, revision + 1))
    }

    fun snooze(subject: String, token: String, at: String) {
        val state = json(drawn(subject, token).state, compact = false)
        store.put("guidance_preferences", listOf("subject"),
            mapOf("subject" to subject, "decided_at" to at, "reason" to null, "comparison_version" to SNOOZE_VERSION, "state_json" to state))
    }

    fun restore(subject: String): Int = store.change("DELETE FROM guidance_preferences WHERE subject = ?", subject)

    private fun record(kind: String, id: String): String? = store.rows("SELECT record_json FROM follow_up_records WHERE kind = ? AND id = ?", kind, id).singleOrNull()?.get(0) as String?

    private fun save(kind: String, id: String, record: String) = store.put("follow_up_records", listOf("kind", "id"), mapOf("kind" to kind, "id" to id, "record_json" to record))

    /** The suggestion that was on screen as [token]. */
    private fun drawn(subject: String, token: String): Suggestion =
        checkNotNull(insights(store.rows).suggestions.singleOrNull { it.subject == subject && it.token == token }) { "the suggestion has changed" }
}
