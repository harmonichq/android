package com.harmonichq.android

import com.harmonichq.suggestions.CarbsAnswer
import com.harmonichq.suggestions.ForecastAnswer
import com.harmonichq.suggestions.Standing
import com.harmonichq.ui.now.ForecastNow
import com.harmonichq.ui.settings.SuggestionSettings
import kotlin.math.roundToInt

/** What was last worked out, as Now and the watch show it, with his [settings] as they are now. */
internal fun asNowShowsIt(s: Standing, settings: SuggestionSettings): ForecastNow = when (s) {
    Standing.None -> ForecastNow.Working
    Standing.BolusRunning -> ForecastNow.Paused(ForecastNow.Cause.BolusRunning)
    is Standing.Failed -> ForecastNow.NoAnswer(s.at.toEpochMilli(), s.at.toEpochMilli(), s.why)
    is Standing.Answered -> answered(s, settings)
}

private fun answered(s: Standing.Answered, settings: SuggestionSettings): ForecastNow {
    val f = s.forecast
    val asks = s.carbs as? CarbsAnswer.Needed
    // Carbs needed stands without a forecast: its card is up, and opens the page.
    if (f is ForecastAnswer.NoAnswer && asks == null) return ForecastNow.NoAnswer(s.at.toEpochMilli(), s.reading.toEpochMilli(), why(f.cause))
    val used = when (f) {
        is ForecastAnswer.Amount -> f.figures
        is ForecastAnswer.None -> f.figures
        is ForecastAnswer.NoAnswer -> null
    }
    // Both answers come from one line and one profile: Carbs needed has them when the pump's On board, which only the bolus needs, is missing.
    val line = used?.line ?: asks?.line
    val lowest = used?.lowest ?: asks?.lowest
    return ForecastNow.Answer(
        ranMs = s.at.toEpochMilli(),
        readingMs = s.reading.toEpochMilli(),
        suggested = (f as? ForecastAnswer.Amount)?.hundredths ?: 0,
        carbsNeeded = asks?.grams ?: 0,
        lowInMinutes = asks?.lowInMinutes,
        lowest = lowest?.roundToInt(),
        // The line's first value is five minutes ahead.
        lowestInMinutes = line?.let { (it.indexOf(lowest) + 1) * 5 },
        stillNeeded = used?.stillNeeded?.let(::hundredths),
        // The two add up to all that comes off what is needed.
        bolusInsulinActing = used?.let { hundredths(it.bolusInsulinActing) - hundredths(it.toCome) },
        extendedToCome = used?.toCome?.let(::hundredths)?.takeIf { it > 0 },
        missedBasal = used?.missedBasal?.let(::hundredths)?.takeIf { it > 0 },
        bloodSugar = (used?.bloodSugar ?: asks?.bloodSugar)?.roundToInt(),
        target = used?.target?.roundToInt(),
        correctionFactor = (used?.correctionFactor ?: asks?.correctionFactor)?.roundToInt(),
        carbsOnBoard = when (val c = s.carbs) {
            is CarbsAnswer.Needed -> c.carbsOnBoard.roundToInt()
            is CarbsAnswer.None -> c.carbsOnBoard.roundToInt()
            is CarbsAnswer.NoAnswer -> null
        },
        exercise = (f as? ForecastAnswer.None)?.stop == ForecastAnswer.Stop.EXERCISE,
        maxOnBoardReached = used?.atMaxOnBoard == true,
        bolusJustGiven = used?.bolusWait == true,
        mutedUntil = settings.muteEnd.takeIf { if (asks != null) s.carbsQuiet && settings.carbs else f is ForecastAnswer.Amount && s.quiet && settings.boluses },
        line = line,
        checked = !s.rejected && (f as? ForecastAnswer.None)?.stop !in UNUSABLE && s.carbs !is CarbsAnswer.NoAnswer,
    )
}

/** Why the forecast gave no answer, as the page says it. */
internal fun why(cause: ForecastAnswer.Cause) = when (cause) {
    ForecastAnswer.Cause.FAILED -> "Could not work out the forecast"
    ForecastAnswer.Cause.VALUE_MISSING -> "Could not read the pump's On board or profile"
    ForecastAnswer.Cause.CORRECTION_FACTOR -> "The pump's correction factor is 0"
    ForecastAnswer.Cause.NOT_WARMED_UP -> "Not enough blood sugar history yet"
}

internal fun hundredths(units: Double) = (units * 100).roundToInt()

/** The stops that say the reading itself could not be used: the rest are about a bolus. */
private val UNUSABLE = setOf(ForecastAnswer.Stop.SENSOR_ERROR, ForecastAnswer.Stop.READING_AGE, ForecastAnswer.Stop.GLUCOSE_UNCHANGED, ForecastAnswer.Stop.READING_REJECTED)
