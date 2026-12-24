package com.harmonichq.analysis.day

import com.harmonichq.analysis.causes.Cause
import com.harmonichq.analysis.causes.CorrectionGiven
import com.harmonichq.analysis.causes.Driver
import com.harmonichq.analysis.causes.Episode
import com.harmonichq.analysis.causes.Happening
import com.harmonichq.analysis.causes.MealEaten
import com.harmonichq.analysis.causes.Rebounded
import com.harmonichq.analysis.causes.Suspended
import com.harmonichq.analysis.causes.WentHigh
import com.harmonichq.analysis.causes.WentLow
import com.harmonichq.analysis.causes.answersKnown
import com.harmonichq.analysis.causes.episodes
import com.harmonichq.analysis.rows.CorrectionFactors
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.Span
import com.harmonichq.analysis.rules.between
import com.harmonichq.analysis.rules.falseLows
import com.harmonichq.analysis.rules.without
import kotlin.time.Duration.Companion.days

/**
 * What happened on [day] (in days since 1970) that a cause was found for, in time order, each with its causes, named as
 * the app reads it. On a day the phone's clock changed, each has where it was lived.
 */
fun dayFindings(store: Rows, day: Long): List<Map<String, Any?>> {
    val span = Span(midnight(day), midnight(day + 1))
    val found = findings(episodesAround(store, day), day)
    val lived = LivedDay.of(store, span)
    val places = lived?.foundPlaces(found.map { it.happening.t }, History(store, span.start, span.end).boluses().filter { it.delivered }.map { it.t })
    return found.mapIndexed { i, finding ->
        val place = places?.get(i)
        mapOf(
            "t" to "${place?.t ?: finding.happening.t}", "kind" to finding.happening.kind, "bg" to finding.happening.glucose,
            "levers" to finding.causes.map { mapOf("lever" to it.key, "title" to it.title) },
        ) + if (place == null) emptyMap() else mapOf("stretch" to place.stretch)
    }
}

/** The episodes of the last 30 days for a day wholly in them, as the patterns count them, and else those of the day and two days either side. */
private fun episodesAround(store: Rows, day: Long): List<Episode> {
    val newest = newest(store)
    val span = if (newest != null && day > (newest - 30.days).day && day <= newest.day) Span(newest - 30.days, newest)
    else Span(midnight(day) - 2.days, midnight(day) + 3.days)
    // Two days more, for a false low that runs over an edge.
    val history = History(store, span.start - 2.days, span.end + 2.days)
    return episodes(
        history.readings().let { it.without(falseLows(it, history.promptResponses)) }.between(span.start, span.end),
        history.basal().between(span.start, span.end) { it.t },
        history.boluses().between(span.start, span.end) { it.t },
        CorrectionFactors(history.snapshots),
        answersKnown(history.promptResponses, span.start, span.end),
        upToNext = true,
    )
}

/** The time of the last reading or basal record. Of two readings in one slot, that is the one that is kept. */
private fun newest(store: Rows): WallTime? = History(store).latestReadingOrBasal()?.let { last ->
    History(store, last - 1.days, null).run { listOfNotNull(readings().lastOrNull()?.t, basal().lastOrNull()?.t).max() }
}

private class Finding(val happening: Happening, val causes: List<Cause>)

/** What happened on [day] in any of [all], with each cause that it drove its episode with or was judged to have. */
private fun findings(all: List<Episode>, day: Long): List<Finding> {
    // A low that stacked corrections brought on can be in a later episode than they are.
    val lows = all.flatMap { it.happenings }.filterIsInstance<WentLow>()
    val fromStacked = all.mapNotNull { episode ->
        if (episode.driver?.cause != Cause.STACKED_CORRECTIONS) return@mapNotNull null
        val nadir = episode.judgements.flatten().firstNotNullOf { it.nadir }
        lows.firstOrNull { nadir.t in it.start..it.end }
    }
    return all.flatMap { episode ->
        episode.happenings.zip(episode.judgements).filter { (one, _) -> one.t.day == day }.map { (one, judgements) ->
            val causes = listOfNotNull(episode.driver?.takeIf { it.drives(one) }?.cause) + judgements.filter { it.silence == null }.map { it.cause } +
                if (fromStacked.any { it === one }) listOf(Cause.STACKED_CORRECTIONS) else emptyList()
            Finding(one, causes.distinct())
        }
    }.filter { it.causes.isNotEmpty() }.sortedBy { it.happening.t }
}

/** Whatever else happened or began at that moment counts as the driver too. */
private fun Driver.drives(one: Happening) =
    if (stacked != null && one is CorrectionGiven) one.bolus.number == stacked.second.number else one.t == at || one.start == at

private val Happening.kind
    get() = when (this) {
        is MealEaten -> "meal"
        is CorrectionGiven -> "correction"
        is WentLow -> "low"
        is WentHigh, is Rebounded -> "high"
        is Suspended -> "suspend"
    }

private val Happening.glucose
    get() = when (this) {
        is WentLow -> low.nadir.bg
        is WentHigh -> high.peak.bg
        is Rebounded -> peak.bg
        is MealEaten, is CorrectionGiven, is Suspended -> null
    }
