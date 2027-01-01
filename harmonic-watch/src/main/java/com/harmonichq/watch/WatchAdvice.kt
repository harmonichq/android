package com.harmonichq.watch

import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.Later
import com.harmonichq.bolus.LoggedCarbs
import com.harmonichq.bolus.Quote

/**
 * What Harmonic works out for him, as the watch shows it (#316): its forecast, carbs on board, a
 * suggested bolus and Carbs needed. Each is null while the phone itself would not show it. In the app
 * it is the phone's suggestions; in the tests a fake.
 */
interface WatchAdvice {
    val forecast: WatchForecast?
    val carbsOnBoard: WatchCarbsOnBoard?
    val suggestion: WatchSuggestion?
    val carbsNeeded: WatchCarbsNeeded?
    /** What he may count on Log carbs, the default first (#427). */
    val candies: List<WatchCandy>

    /** The watch app is in use: a forecast with none standing is worked out again. */
    fun look()

    /**
     * One bolus of [hundredths] for the suggestion [suggestionId], sent as the request [id], only while that
     * suggestion is the live one and a bolus may be sent. Null, with nothing sent, otherwise.
     */
    suspend fun deliver(id: String, sentAt: Long, suggestionId: String, hundredths: Int): Answer?

    /** Dismisses the live one if [id] or [run] is its own, so a reading that arrives as he taps does not undo it. */
    suspend fun dismissSuggestion(id: String, run: String?)
    suspend fun dismissCarbs(id: String, run: String?)

    /** A bolus was sent from the watch's own panel: it is written down as the phone's panel does one. */
    fun sent(bolus: WatchBolus)

    /** Carbs were logged on the watch: they go where the phone's own go. They were [count] of the candy with the id [candy], or null for plain grams. [inDiary]: his food diary has them already, as a saved meal (#430). */
    suspend fun logged(carbs: LoggedCarbs, candy: String?, count: Int?, inDiary: Boolean)

    /** The watch app says whether it posts its own notifications: only one from before harmonichq/garmin#42 does. */
    fun posts(on: Boolean)

    /** The watch app has posted its notification for [run]. */
    fun posted(run: String)
}

/** What a bolus sent from the watch's panel is. */
enum class WatchBolusKind { BOLUS, PRE_BOLUS, FINISH }

/**
 * A bolus of [hundredths] sent from the watch, and the pump's first [answer] to it. The watch was [offered] so many
 * hundredths, worked out from [quote], with its [correction] or for its carbs alone. [later] is the part of an extended one given over a time (#324).
 */
data class WatchBolus(val kind: WatchBolusKind, val hundredths: Int, val offered: Int, val correction: Boolean, val quote: Quote, val answer: Answer, val later: Later? = null)

/** Harmonic's forecast from the reading at [readingMs]: [line], mg/dL, 5 minutes apart from 5 minutes after it, and its [lowest] point at [lowestMs]. */
data class WatchForecast(val readingMs: Long, val line: List<Int>, val lowest: Int, val lowestMs: Long)

/** A candy, and the carbs of one in [thousandths] of a gram. */
data class WatchCandy(val id: String, val name: String, val thousandths: Int)

data class WatchCarbsOnBoard(val grams: Int, val readingMs: Long)

/**
 * A suggested bolus of [hundredths], with [needed] hundredths needed in all. [id] is this reading's amount
 * and [run] the suggestion as it goes on from reading to reading. [quiet]: shown, with no notification.
 */
data class WatchSuggestion(
    val id: String, val run: String, val hundredths: Int, val needed: Int, val lowest: Int, val target: Int, val readingMs: Long, val quiet: Boolean,
)

/** Carbs needed: [grams], and [lowInMinutes] after the reading at [readingMs], 0 when low then. [id] and [run] as in [WatchSuggestion]. */
data class WatchCarbsNeeded(val id: String, val run: String, val grams: Int, val lowInMinutes: Int, val lowest: Int, val readingMs: Long)
