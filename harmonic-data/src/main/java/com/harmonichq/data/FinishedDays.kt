package com.harmonichq.data

import com.harmonichq.analysis.rows.History
import com.harmonichq.data.store.StoreFile
import timber.log.Timber
import java.io.IOException
import com.harmonichq.analysis.rows.Rows as StoredRows

/**
 * What Insights is worked out from, said so that it stays the same while no finished day changes: a new reading today
 * leaves Insights as it is (ADR 152). A day is *finished* once the history has data for a later one.
 *
 * It keeps the revision of the history at which a finished day last changed, as the writer says ([wrote]). After a write it was not told of,
 * as when the app stops between the write and this, it counts one: Insights is then worked out once more than needed.
 */
internal class FinishedDays(private val kept: KeptAnswers) {
    /** The history was written ([StoreWriter][com.harmonichq.data.store.StoreWriter]). */
    @Synchronized
    fun wrote(change: StoreFile.Change) {
        val (seen, changed) = last() ?: return
        // Already asked about since the write: that counted it.
        if (seen == change.to) return
        keep(change.to, if (seen != change.from || change.past) change.to else changed)
    }

    /** What an answer over the finished days of [store] is kept by. */
    fun state(store: StoredRows): String {
        val history = History(store)
        val newest = history.latestReadingOrBasal()?.toString()
        fun one(sql: String, vararg args: String) = store.rows(sql, args.asList())
        // Each of the three instants that the analysis takes for the newest data. It leaves out carbs and answers entered after them, and counts
        // them once later data has come: which ones those are is part of what the answer was worked out from.
        val ends = if (newest == null) emptyList() else
            listOf(newest, maxOf(newest, one("SELECT max(t) FROM bolus_events").single()[0] as String? ?: ""), history.latestRecord().toString())
        val left = ends.map { end ->
            one("SELECT id FROM prompt_responses WHERE answered_at > ? ORDER BY id", end) to one("SELECT id FROM carb_entries WHERE created_at > ? ORDER BY id", end)
        }
        // A decision moves the first of these and not the second.
        val decisions = one("SELECT (SELECT revision FROM input_data_revision WHERE id = 1) - (SELECT revision FROM recorded_data_revision WHERE id = 1)").single()[0]
        return "${lastChange(history.revision())} ${newest?.take(10)} $left $decisions"
    }

    @Synchronized
    private fun lastChange(now: Long): Long {
        val (seen, changed) = last() ?: (-1L to -1L)
        if (seen == now) return changed
        // Beside a write: the next question counts what that changed.
        if (seen < now) keep(now, now)
        return now
    }

    /** The revision this is for, and the one at which a finished day last changed. */
    private fun last(): Pair<Long, Long>? = kept.read(NAME)?.let { it.of.toLong() to it.text.toLong() }

    private fun keep(seen: Long, changed: Long) {
        try {
            kept.write(NAME, "$seen", "$changed")
        } catch (e: IOException) {
            Timber.w(e, "Harmonic engine: the last change of a finished day could not be kept") // a full disk: Insights is worked out again
        }
    }

    private companion object {
        const val NAME = "finished-days"
    }
}
