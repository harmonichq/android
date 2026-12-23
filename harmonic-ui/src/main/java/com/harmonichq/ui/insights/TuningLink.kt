package com.harmonichq.ui.insights

import com.harmonichq.ui.pump.ProfileSegment
import com.harmonichq.ui.tuning.FAST_CARBS
import java.time.LocalDate

/**
 * What Tuning shows that the engine does not know: the pump's programmed settings, the correction
 * factor the tuning rounds measured, with its suggestions, and what he chose for the tests
 * (docs/design/tuning-rounds.md). [state] is read during composition, so an implementation backs it with Compose state.
 *
 * Snooze, restore and done are of a suggestion by its subject: one of [TuningState]'s own, or one of several
 * the engine has for a setting, which it can only take an answer to all at once. They mean what they
 * do for the engine's ([InsightsLink]): each shows in [state] the moment it is made, and changes nothing on the pump.
 */
interface TuningLink {
    val state: TuningState

    fun snooze(subject: String)
    fun restore(subject: String)
    fun done(subject: String)

    /** Keeps the [grams] a carb-rise test's start panel opens on. */
    fun fastCarbs(grams: Int)

    /** Keeps the [grams] a carb ratio round's start panel opens on. */
    fun ratioCarbs(grams: Int)

    /** No rounds and no pump: nothing measured. */
    object None : TuningLink {
        override val state = TuningState()
        override fun snooze(subject: String) {}
        override fun restore(subject: String) {}
        override fun done(subject: String) {}
        override fun fastCarbs(grams: Int) {}
        override fun ratioCarbs(grams: Int) {}
    }
}

/**
 * [programmed] is the active profile, empty until it is known. [correctionFactor] is what the rounds
 * measured; null until one has counted. [sources] are the readings kept for it, weak ones too.
 * [factorWithoutNights] is the same with the overnight corrections left out, which the other settings go by. [strongerWaits] is when, from one minute of the day to another, [correctionFactor] steps to a stronger factor than [suggestions] has.
 * [suggestions] are for the profile segments outside its range, in the day's order, whatever he has said of them.
 *
 * [testNights] are the counted overnight basal rounds, each with the rate that would have held. Tuning puts them with the engine's everyday nights,
 * and [ratioTests], the counted carb ratio rounds, each with the ratio that would have ended level, with its everyday meals.
 *
 * [nightsHold] is whether the two latest of [testNights] each had a small drift, at the rates programmed now.
 *
 * [lastTests] has the latest test of each setting that was judged, counted or not. A carb ratio test that goes before its bolus is never recorded, so it is not one.
 *
 * [snoozes] and [done] are what he has said of any suggestion here, by its subject: until when, and those that
 * wait for the pump's settings to be read again. [fastCarbs] is the grams a carb-rise test's start panel opens on, and [ratioCarbs] a carb ratio round's.
 */
data class TuningState(
    val programmed: List<ProfileSegment> = emptyList(),
    val correctionFactor: Estimate? = null,
    val sources: List<Source> = emptyList(),
    val suggestions: List<SettingSuggestion> = emptyList(),
    val snoozes: Map<String, LocalDate> = emptyMap(),
    val done: Set<String> = emptySet(),
    val fastCarbs: Int = FAST_CARBS.first(),
    val testNights: List<TuningReading> = emptyList(),
    val ratioTests: List<TuningReading> = emptyList(),
    val ratioCarbs: Int = FAST_CARBS.last(),
    val nightsHold: Boolean = false,
    val factorWithoutNights: Estimate? = null,
    val strongerWaits: List<Pair<Int, Int>> = emptyList(),
    val lastTests: Map<Setting, LastTest> = emptyMap(),
)

/** The [day] of a test and the [value] it gave, null when it was [spoiled] or cannot be worked out yet. */
data class LastTest(val day: LocalDate, val value: Double?, val spoiled: Boolean = false)

/** Start on a test's row: [open] opens its test's start panel. Dark while [enabled] is false: a round runs, or its report is not answered. */
class RoundStart(val enabled: Boolean, val open: () -> Unit)

/** Whether a test is asked for at bedtime, his switch on its row: [on], and what a tap makes it, with [under] the test's name. Dark while not [enabled]. */
class BedtimeSwitch(val on: Boolean, val onChange: (Boolean) -> Unit, val under: String = AT_BEDTIME, val enabled: Boolean = true)

const val AT_BEDTIME = "At bedtime"
