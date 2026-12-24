package com.harmonichq.analysis.changes

import com.harmonichq.analysis.rows.Held
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rows.basalHeld
import com.harmonichq.analysis.rows.heldByBoluses

/** What a setting has been, oldest first, as what was given before [until] shows it: the boluses, and for a basal rate the records of the half hour from [slot]. */
internal fun History.given(parameter: Parameter, slot: Int, until: WallTime? = null): List<Held> = when (parameter) {
    Parameter.BASAL_RATE -> basalHeld(basal(until = until), slot)
    Parameter.CORRECTION_FACTOR -> heldByBoluses(boluses(until = until)) { it.correctionFactor }
    Parameter.CARB_RATIO -> heldByBoluses(boluses(until = until)) { it.carbRatio }
    Parameter.TARGET -> heldByBoluses(boluses(until = until)) { it.target }
}

/** Whether the setting went back at [i] to what it was before the last change, soon after it. */
internal fun List<Held>.putBack(i: Int): Boolean = i >= 2 && this[i].value == this[i - 2].value && this[i].start - this[i - 1].start <= TRIED

/** Whether this is the change to [after], from [before]. */
internal fun Trial.isTo(after: Held, before: Held): Boolean = changedAt == after.start || isOfDay(after.firstThatDay, before.value, after.value)

/** Whether an older version of the app saved this for a change on the day of [firstThatDay], the first record of that day. */
internal fun Trial.isOfDay(firstThatDay: WallTime?, before: Double?, after: Double?): Boolean =
    changedAt == firstThatDay && (this.before == null || this.before == before) && (this.after == null || this.after == after)
