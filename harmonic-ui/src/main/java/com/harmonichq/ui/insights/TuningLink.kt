package com.harmonichq.ui.insights

import com.harmonichq.ui.pump.ProfileSegment

/**
 * What Tuning shows that the engine does not know: the pump's programmed settings and the correction
 * factor the tuning rounds measured, with its suggestions (docs/design/tuning.md). [state] is read during
 * composition, so an implementation backs it with Compose state.
 *
 * Snooze, restore and done are of one of [TuningState]'s own suggestions, by its subject, and mean what they
 * do for the engine's ([InsightsLink]): each shows in [state] the moment it is made, and changes nothing on the pump.
 */
interface TuningLink {
    val state: TuningState

    fun snooze(subject: String)
    fun restore(subject: String)
    fun done(subject: String)

    /** No rounds and no pump: three empty bars. */
    object None : TuningLink {
        override val state = TuningState()
        override fun snooze(subject: String) {}
        override fun restore(subject: String) {}
        override fun done(subject: String) {}
    }
}

/**
 * [programmed] is the active profile, empty until it is known. [correctionFactor] is what the rounds
 * measured, from so many [tests]; null until one has counted. [suggestions] are for the profile segments
 * outside its range, in the day's order.
 */
data class TuningState(
    val programmed: List<ProfileSegment> = emptyList(),
    val correctionFactor: Estimate? = null,
    val tests: Int = 0,
    val suggestions: List<SettingSuggestion> = emptyList(),
    val snoozed: List<SnoozedSuggestion> = emptyList(),
)

/** Start on a setting's card: [open] opens its round's start panel. Dark while [enabled] is false: a round runs, or its report is not answered. */
class RoundStart(val enabled: Boolean, val open: () -> Unit)
