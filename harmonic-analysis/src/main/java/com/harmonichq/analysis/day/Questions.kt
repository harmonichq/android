package com.harmonichq.analysis.day

import com.harmonichq.analysis.causes.answersKnown
import com.harmonichq.analysis.causes.episodes
import com.harmonichq.analysis.meals.missedMeal
import com.harmonichq.analysis.python.fixed
import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.CorrectionFactors
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.HIGH
import com.harmonichq.analysis.rules.LOW
import com.harmonichq.analysis.rules.between
import com.harmonichq.analysis.rules.highs
import com.harmonichq.analysis.rules.lows
import java.time.LocalDate
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** The first and last days that Day has, the target range, and the questions it asks at [now] by the phone's clock, named as the app reads them. */
fun dayFrame(store: Rows, now: WallTime): Map<String, Any?> {
    val days = History(store).readingDays()
    return mapOf(
        "earliest_data_day" to days?.let { "${LocalDate.ofEpochDay(it.first)}" }, "latest_data_day" to days?.let { "${LocalDate.ofEpochDay(it.last)}" },
        "target_range" to mapOf("low" to LOW.toInt(), "high" to HIGH.toInt()),
        "prompts" to questions(store, now),
    )
}

/** What Day can ask about a low, or about a rise with no bolus. [asked] is when that began, and [reading] its lowest or highest. */
private class Question(val of: String, val asked: WallTime, val reading: CgmReading, val text: String, val context: String)

/**
 * The questions about the last day of the history, in time order: up to ten with no answer, the oldest first, and in
 * what room is left the newest that were answered in the three hours before [now], which can be answered again.
 */
private fun questions(store: Rows, now: WallTime): List<Map<String, Any?>> {
    val newest = History(store).latestReadingOrBasal() ?: return emptyList()
    val history = History(store, newest - 7.days, null)
    val readings = history.readings().filter { it.t <= newest }
    val responses = history.promptResponses
    val carbs = history.carbEntries().filter { it.source == "manual" }

    val asked = candidates(history, readings, newest).filter { it.asked in newest - 24.hours..newest }.sortedBy { it.asked }
        .map { one -> one to responses.firstOrNull { it.detector == one.of && (it.anchor - one.asked).absoluteValue <= 10.minutes } }
    val open = asked.filter { (one, answer) -> answer == null && carbs.none { (it.t - one.asked).absoluteValue <= 20.minutes } }.take(MOST)
    val answered = asked.filter { (_, answer) -> answer != null && now - answer.answeredAt <= 3.hours }.takeLast(MOST - open.size)

    return (open + answered).sortedBy { it.first.asked }.map { (one, answer) ->
        mapOf(
            "detector" to one.of, "anchor_t" to "${one.asked}", "key_bg" to one.reading.bg, "key_t" to "${one.reading.t}",
            "question" to one.text, "context" to one.context, "answer" to answer?.answer,
            "age_days" to round((newest - one.asked).inWholeMicroseconds / 1e6 / 86400, 2),
            "cgm" to readings.between(one.asked - 2.hours, maxOf(one.asked + 2.hours, one.reading.t)).filter { it.bg != null }.map { mapOf("t" to "${it.t}", "bg" to it.bg) },
        )
    }
}

private const val MOST = 10

/** Every low of the history's last week, and every high that began like a meal with no bolus, but for one that a low explains. */
private fun candidates(history: History, readings: List<CgmReading>, newest: WallTime): List<Question> {
    val basal = history.basal().filter { it.t <= newest }
    val boluses = history.boluses().filter { it.t <= newest }
    val explained = episodes(
        readings, basal, boluses, CorrectionFactors(emptyList()), answersKnown(history.promptResponses, newest - 7.days, newest), upToNext = true,
    ).flatMapTo(HashSet()) { episode -> episode.explained.map { it.high } }
    return lows(readings).map {
        Question("low", it.nadir.t, it.nadir, "Did you treat this low?", "Glucose dropped to ${fixed(it.nadir.bg!!, 0)} mg/dL.")
    } + highs(readings).filter { it !in explained && missedMeal(it.start, readings, basal, boluses, false).silence == null }.map {
        Question("missed-meal", it.start, it.peak, "Did you eat here?", "Glucose rose to ${fixed(it.peak.bg!!, 0)} mg/dL with no bolus logged.")
    }
}
