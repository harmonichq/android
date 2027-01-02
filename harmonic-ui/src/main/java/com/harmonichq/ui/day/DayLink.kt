package com.harmonichq.ui.day

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/**
 * Day as its screens see it: the engine's answers, held as the engine serves them. The screens
 * print what these say and work nothing out again. The app's implementation asks the engine on
 * the phone; the tests use made-up answers of the same shape.
 *
 * [state] is read during composition, so an implementation backs it with Compose state. It
 * keeps every answer it has while a new one computes: a day already answered stays in
 * [DayState.days] until its new answer replaces it.
 */
interface DayLink {
    val state: DayState

    /**
     * The answers shown are older than the phone's history: newer ones are being worked out in
     * the background, and replace them when they land.
     */
    val updating: Boolean get() = false

    /** Day [date] is on screen: answer it, if not already answered or if its answer is out of date. */
    fun open(date: LocalDate)

    /** Day [date] as it is now, for another tab, whatever [state] holds of it. Null when it could not be read. */
    suspend fun current(date: LocalDate): DayAnswer?

    /** The date picker reaches [month]: answer its navigator. */
    fun month(month: YearMonth)

    /**
     * Records his answer to [prompt], as the engine's `POST /api/prompts/answer` does. Recording
     * is a write to the phone's own store; once made, [prompt] carries [answer] in
     * [DayState.prompts], or leaves it. False when it could not be written.
     */
    suspend fun answer(prompt: Prompt, answer: PromptAnswer): Boolean

    /** [entry] of the carb log was [grams]. False, with the log as it was, when that could not be written. */
    suspend fun changeCarbs(entry: CarbEntry, grams: Int): Boolean

    /** Takes [entry] out of the carb log. False, with the log as it was, when that could not be written. */
    suspend fun removeCarbs(entry: CarbEntry): Boolean

    /** Nothing answered yet. */
    object None : DayLink {
        override val state = DayState(today = LocalDate.of(2026, 1, 1))
        override fun open(date: LocalDate) {}
        override suspend fun current(date: LocalDate): DayAnswer? = null
        override fun month(month: YearMonth) {}
        override suspend fun answer(prompt: Prompt, answer: PromptAnswer) = false
        override suspend fun changeCarbs(entry: CarbEntry, grams: Int) = false
        override suspend fun removeCarbs(entry: CarbEntry) = false
    }
}

/**
 * What Day shows.
 *
 * [today] is the phone's date: the date picker's last week holds it. [latest] is the latest day
 * with readings, which Day opens on; [first] the month of the earliest, past which the picker
 * does not scroll (the engine's status `latest_data_day` and `earliest_data_day`). Both are null
 * before the first reading. [days] holds each day answered so far, [navigator] each month's
 * navigator, and [prompts] the engine's `GET /api/prompts`. [targetRange] is the clinical range the
 * engine's glucose profile serves as `target_range`; Day draws its two edges.
 */
data class DayState(
    val today: LocalDate,
    val latest: LocalDate? = null,
    val first: YearMonth? = null,
    val days: Map<LocalDate, DayAnswer> = emptyMap(),
    val navigator: Map<YearMonth, DayNavigator> = emptyMap(),
    val prompts: List<Prompt> = emptyList(),
    val targetRange: TargetRange = TargetRange(70, 180),
)

/**
 * One day, from three engine answers for 00:00 to 24:00 of [date]: `GET /api/timeline`,
 * `GET /api/carbs` and the `findings` of `GET /api/model-view`. [profileRateBefore] is the pump profile's
 * rate (U/h) last reported before the day, null where there is none or the day was worked out without it.
 * [glucose] is null for a day with no readings.
 */
data class DayAnswer(
    val date: LocalDate,
    val timeline: Timeline,
    val carbEntries: List<CarbEntry>,
    val findings: List<Finding>,
    val profileRateBefore: Double? = null,
    val glucose: GlucoseShares? = null,
)

/** How much of a day's readings were in range, below it and above it, in percent, as Trends counts them. */
data class GlucoseShares(val inRange: Double, val below: Double, val above: Double)

/**
 * Every time below is the pump's wall clock, as the engine serves it ("YYYY-MM-DD HH:MM:SS").
 *
 * [stretches] is empty unless the phone's clock changed that day, by a move or daylight saving. Then
 * it is the day in the order it was lived, and each item's `stretch` is the one it was in, since a
 * clock that goes back reads the same times twice.
 */
data class Timeline(
    val cgm: List<Cgm>,
    val boluses: List<Bolus>,
    val basal: List<Basal>,
    val pumpEvents: List<PumpEvent>,
    val sleepWindows: List<Span>,
    /** Null for a day with no insulin data. */
    val insulinTotals: InsulinTotals?,
    val stretches: List<Stretch> = emptyList(),
)

/**
 * A part of the day through which the phone's clock ran on from [start] to [end]. The clock moved by
 * [before] minutes as it began and [after] as it ended (negative: back), null where it did not.
 */
data class Stretch(val start: LocalDateTime, val end: LocalDateTime, val before: Int?, val after: Int?)

data class Cgm(val t: LocalDateTime, val bg: Double, val stretch: Int = 0)

/**
 * A delivered bolus; [carbs] is null or 0 for a correction. [suggested]: he delivered it from a
 * suggestion. [preBolus]: it was a pre-bolus, [minutes] before its Finish, or null when no meal followed.
 * [controlIq]: Control-IQ gave it by itself. [extended]: some of it was to come later, which took [laterMinutes];
 * while it runs, [running], [insulin] is what it has given so far. With neither, the later part is not known (#324).
 * [corrected] is how much of [insulin] was to correct, and not for food.
 */
data class Bolus(
    val t: LocalDateTime,
    val insulin: Double,
    val carbs: Double?,
    val bg: Double?,
    val extended: Boolean,
    val suggested: Boolean = false,
    val preBolus: Boolean = false,
    val minutes: Int? = null,
    val stretch: Int = 0,
    val controlIq: Boolean = false,
    val laterMinutes: Int? = null,
    val running: Boolean = false,
    val corrected: Double = 0.0,
)

/** One basal row: what Control-IQ delivered ([basalRate], U/h) against the pump profile's rate. */
data class Basal(
    val t: LocalDateTime,
    val deliveryType: String?,
    val durationMins: Double?,
    val basalRate: Double?,
    val profileBasalRate: Double?,
    val stretch: Int = 0,
)

data class PumpEvent(val t: LocalDateTime, val eventType: String, val durationMins: Double?, val stretch: Int = 0) {
    companion object {
        /** The pump event the Day list names: a site and cartridge change. */
        const val SITE_CHANGE = "Site/Cartridge Change"
    }
}

data class Span(val start: LocalDateTime, val end: LocalDateTime)

/**
 * The day's insulin in units: [total], of which [basal] was delivered as basal and the rest as the day's boluses.
 * [basalProgrammed] is outside the total: what the pump profile's rates would have delivered over the very
 * records [basal] is counted from, or null when one of them has no known rate.
 */
data class InsulinTotals(val basal: Double, val total: Double, val basalProgrammed: Double?)

/** A carb log entry; [grams] is null when he did not know how much. [note] says who asked for it, or nothing. */
data class CarbEntry(val id: Long, val t: LocalDateTime, val grams: Double?, val certainty: String, val source: String, val note: String? = null, val stretch: Int = 0) {
    /** A tuning round's own carbs. */
    val ofRound: Boolean get() = note?.startsWith(ROUND_NOTE) == true

    companion object {
        /** What the note on a round's own carbs begins with; the round's id follows. */
        const val ROUND_NOTE = "round:"
    }
}

/** A moment of the day the engine counted toward one or more habits. */
data class Finding(val t: LocalDateTime, val kind: String, val bg: Double?, val levers: List<Lever>, val stretch: Int = 0)

data class Lever(val lever: String, val title: String)

data class TargetRange(val low: Int, val high: Int)

/** `GET /api/day-navigator` for [month]: each day from a week before it to a week after. */
data class DayNavigator(val month: YearMonth, val days: List<NavigatorDay>)

/** [curve] runs across the day, [CurvePoint.x] from 0 at midnight to 1 at the next. */
data class NavigatorDay(
    val iso: LocalDate,
    val hasData: Boolean,
    val lows: Int,
    val highs: Int,
    val tir: Int,
    val curve: List<CurvePoint>,
)

data class CurvePoint(val x: Double, val bg: Double)

/**
 * A question the engine asks: a low (`detector` "low") at its nadir, or a rise ("missed-meal") at
 * its peak. [keyT] and [keyBg] are that reading; [cgm] the readings around it. [anchorT] and
 * [detector] name it when answering. [answer] is null while unanswered.
 */
data class Prompt(
    val detector: String,
    val anchorT: LocalDateTime,
    val keyBg: Double,
    val keyT: LocalDateTime,
    val question: String,
    val context: String?,
    val ageDays: Double,
    val cgm: List<Cgm>,
    val answer: String?,
) {
    companion object {
        const val LOW = "low"
        const val RISE = "missed-meal"
    }
}

/** His answer to a [Prompt], as the engine names it in [wire]. */
sealed class PromptAnswer(val wire: String) {
    data class Carbs(val grams: Int) : PromptAnswer("carbs")
    object No : PromptAnswer("no")
    object FalseLow : PromptAnswer("false-low")
    object NotSure : PromptAnswer("not-sure")
}
