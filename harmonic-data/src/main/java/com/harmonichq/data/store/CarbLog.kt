package com.harmonichq.data.store

/**
 * The carb log and his answers to Day's questions, as the engine's `Store` writes them for `harmonic_data/feed.py` and
 * `server.answer_prompt`. An answer that logged carbs names its entry, and goes with it when that is taken out.
 */
internal class CarbLog(private val store: StoreFile) {
    /** Logs [grams] eaten at [t], entered [now]; both are the stored texts of wall-clock times. Returns the entry's id. */
    fun add(t: String, grams: Double, now: String, certainty: String = "exact", source: String = "manual", note: String? = null): Long =
        store.insert("INSERT INTO carb_entries (t, grams, certainty, source, note, created_at) VALUES (?, ?, ?, ?, ?, ?)", t, grams, certainty, source, note, now)

    /** Corrects the [grams] of [entry], which are then exact. Its time and all else it says stay. Returns how many there were to correct. */
    fun change(entry: Long, grams: Double): Int = store.change("UPDATE carb_entries SET grams = ?, certainty = 'exact' WHERE id = ?", grams, entry)

    fun takeOut(entry: Long): Int = store.change("DELETE FROM carb_entries WHERE id = ?", entry)

    private fun requests() = store.create("CREATE TABLE IF NOT EXISTS watch_carbs (request TEXT PRIMARY KEY) WITHOUT ROWID")

    /** Counts the watch's [requests] as taken, and logs none of them. */
    fun pass(requests: Collection<String>) {
        requests()
        for (request in requests) store.change("INSERT OR IGNORE INTO watch_carbs (request) VALUES (?)", request)
    }

    /** Logs those of the watch's [all] that never were, by their request, and gives [keep] each one's id. */
    fun addNew(all: List<StoreWriter.WatchCarbs>, now: String, keep: (Long, StoreWriter.WatchCarbs) -> Unit): Int {
        requests()
        val taken = store.rows("SELECT request FROM watch_carbs").mapTo(HashSet()) { it[0] }
        val new = all.filter { it.request !in taken }
        for (carbs in new) {
            store.change("INSERT INTO watch_carbs (request) VALUES (?)", carbs.request)
            keep(add(carbs.t, carbs.grams, now), carbs)
        }
        return new.size
    }

    /**
     * Removes his answers to the [detector]'s question at [at], in seconds since 1970, with the carbs they logged; returns how many. A question is worked out anew
     * each time and its time can move a little, so any within [SAME_QUESTION] is this one.
     */
    fun clear(detector: String, at: Long): Int {
        val answers = store.rows("SELECT id, carb_entry_id FROM prompt_responses WHERE detector = ? AND anchor_t BETWEEN ? AND ?", detector, wall(at - SAME_QUESTION), wall(at + SAME_QUESTION))
        for ((id, entry) in answers) if (entry != null) takeOut(entry as Long) else store.change("DELETE FROM prompt_responses WHERE id = ?", id)
        return answers.size
    }

    /** Stores his [answer] to the [detector]'s question at [t]; carbs come with their [grams], remembered later and so an estimate. */
    fun answer(detector: String, t: String, answer: String, grams: Double?, now: String) {
        val entry = grams?.let { add(t, it, now, "estimate", SOURCES.getValue(detector)) }
        store.insert("INSERT INTO prompt_responses (detector, anchor_t, answer, carb_entry_id, answered_at) VALUES (?, ?, ?, ?, ?)", detector, t, answer, entry, now)
    }

    private companion object {
        const val SAME_QUESTION = 10 * 60L

        /** What an entry says it came from, by whose question it answered. */
        val SOURCES = mapOf("missed-meal" to "rise-prompt", "low" to "low-prompt")
    }
}
