package com.harmonichq.analysis.rules

import com.harmonichq.analysis.rows.CarbEntry
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.PromptResponse
import com.harmonichq.analysis.rows.WallTime
import java.time.LocalDate
import kotlin.time.Duration.Companion.minutes

private val CURVES = listOf(InsulinCurve.ACCOUNTING, InsulinCurve(75.0, 180.0))

/** The same as `rules_answers.py`, from Kotlin. */
fun rulesAnswers(history: History): Map<String, Any?> {
    val readings = history.readings()
    val boluses = history.boluses()
    val lows = lows(readings)
    val nadirs = lows.map { it.nadir.t }
    val meals = meals(boluses)
    val moments = boluses.map { it.t } + nadirs + every(37, readings).map { it.t + 7.minutes }
    val asked = nadirs.flatMapIndexed { i, t -> listOf(listOf(0), listOf(-14), listOf(15), listOf(-40, 16))[i % 4].map { t + it.minutes } }
    val madeUp = boluses.mapIndexed { i, bolus ->
        CarbEntry(
            i.toLong(), bolus.t + (i % 7 * 45).minutes, if (i % 11 == 0) null else i % 40 * 0.7, "unknown",
            listOf("manual", "manual", "rise-prompt", "low-prompt")[i % 4], null, bolus.t,
        )
    }
    val onBoard = CURVES.map { BolusOnBoard(boluses, it) }
    val basal = basalDoses(history.basal())
    val doses = boluses.mapNotNull { bolus -> bolus.units?.let { Dose(bolus.t, it) } } + basal
    val acted = CURVES.map { InsulinActivity(doses, it) }
    val series = GlucoseSeries(readings, 10.minutes)
    return mapOf(
        "curves" to CURVES.map { curve -> List(1300) { curve.left(it / 4.0 - 10) } },
        "on_board" to onBoard.map { moments.map(it::at) },
        "by_bolus" to onBoard.map { of -> moments.map { t -> of.byBolusAt(t).map { (bolus, units) -> listOf(bolus.number, units) } } },
        "basal_doses" to basal.map { listOf(text(it.t), it.units) },
        "acted" to acted.flatMap { of -> listOf(5, 300, 480).map { minutes -> moments.map { of.units(it, it + minutes.minutes) } } },
        "meals" to meals.map { meal -> listOf(text(meal.t), meal.boluses.map { it.number }, meal.completed, meal.carbs, meal.units) },
        "next" to every(23, moments).map { text(meals.nextAfter(it)?.t) },
        "peaks" to meals.map { meal -> mealPeak(meal.t, meals.nextAfter(meal.t)?.t, readings).let { listOf(text(it?.t), it?.bg) } },
        "lows" to lows(lows),
        "false_lows" to falseLows(readings, history.promptResponses).let { answers(readings, it) },
        "all_false" to answers(readings, falseLows(readings, asked.map { PromptResponse(0, "low", it, "false-low", null, it) })),
        "rebounds" to (nadirs + every(41, readings).map { it.t }).map { rebound(reboundAfter(it, readings)) },
        "stopped" to nadirs.map { rebound(reboundAfter(it, readings, meals.nextAfter(it)?.t)) },
        "nearest" to moments.map(series::nearest),
        "slopes" to listOf(20, 30).map { minutes -> moments.map { series.slope(it, minutes.minutes) } },
        "carb_spans" to spans(carbSpans(history.carbEntries())),
        "made_up_carb_spans" to madeUp.map { spans(carbSpans(listOf(it))) },
        "joined_carb_spans" to spans(carbSpans(madeUp)),
        "carbs_gone" to madeUp.map { entry -> (0..150 step 15).map { entry.goneAt.let { gone -> gone == null || gone <= entry.t + (it - 45).minutes } } },
        "rests" to spans(rests(readings, boluses)),
        "rests_with_gaps" to spans(rests(withGaps(readings), boluses)),
        "treated" to treated(treatedLows(history.carbEntries(), boluses, readings)),
        "made_up_treated" to treated(treatedLows(madeUp, boluses, readings)),
    )
}

private fun <T> every(step: Int, rows: List<T>) = rows.filterIndexed { i, _ -> i % step == 0 }

private fun withGaps(readings: List<CgmReading>) = readings.mapNotNull {
    val day = LocalDate.ofEpochDay(it.t.day).dayOfMonth
    val hour = it.t.minuteOfDay / 60
    if (hour >= day % 7 && hour < day % 7 + 2 + day % 5) null else if (it.t.minuteOfDay % 60 == 30) it.copy(bg = null) else it
}

private fun text(t: WallTime?) = t?.let { "$it.${Math.floorMod(it.micros, 1_000_000L).toString().padStart(6, '0')}" }

private fun spans(spans: List<Span>) = spans.map { listOf(text(it.start), text(it.end)) }

private fun lows(lows: List<Low>) = lows.map { listOf(text(it.nadir.t), it.nadir.bg, text(it.start), text(it.end)) }

private fun answers(readings: List<CgmReading>, found: List<FalseLow>): Map<String, Any?> {
    val kept = readings.without(found)
    return mapOf("found" to found.map { listOf(text(it.anchor), text(it.span.start), text(it.span.end)) }, "kept" to kept.map { text(it.t) }, "lows" to lows(lows(kept)))
}

private fun rebound(rebound: Rebound?) = listOf(text(rebound?.peak?.t), rebound?.peak?.bg, text(rebound?.end))

private fun treated(lows: List<TreatedLow>) =
    lows.map { listOf(text(it.entry.t), if (it.bolus == null) null else if (it.fromMeal) "ic" else "isf", text(it.bolus?.t), it.onBoard) }
