package com.harmonichq.analysis.rules

import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.WallTime
import kotlin.time.Duration.Companion.days

/** What Overview's cards are worked out from: the last 14, 30 and 90 days, which all end with the day of the last reading. */
class Windows(store: Rows) {
    /** The midnight that all of them end at. Null with no reading. */
    val end: WallTime? = History(store).readingDays()?.let { days ->
        // The day of the last reading that is kept: of two either side of midnight in one slot, that is the first.
        val last = History(store, WallTime(0) + (days.last - 1).toInt().days, null).readings().last()
        WallTime(0) + (last.t.day + 1).toInt().days
    }

    /** What was recorded in the widest, and in the two days before it, for a meal, a slot or a false low that runs over its start. */
    val history: History? = end?.let { History(store, it - (DAYS.max() + 2).days, it) }

    /** Its readings that have a value, without the false lows. */
    val readings: List<CgmReading> by lazy {
        history?.run { readings().let { it.without(falseLows(it, promptResponses)) }.filter { it.bg != null } }.orEmpty()
    }

    companion object {
        val DAYS = listOf(14, 30, 90)
    }
}
