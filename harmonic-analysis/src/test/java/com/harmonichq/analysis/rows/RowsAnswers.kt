package com.harmonichq.analysis.rows

import java.time.LocalDate
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The same as `rows_answers.py`, from Kotlin. */
fun rowsAnswers(history: History): Map<String, Any?> {
    val snapshots = history.snapshots
    val latest = history.latestRecord()!!
    val midnight = WallTime(latest.day * 86_400_000_000)
    val factors = CorrectionFactors(snapshots)
    val seen = snapshots.flatMap { it.profiles }.filter { it.segments.isNotEmpty() }.distinct()
    return mapOf(
        "readings" to readings(history.readings()), "basal" to basal(history.basal()), "boluses" to boluses(history.boluses()),
        "pump_events" to pumpEvents(history.pumpEvents()), "carb_entries" to carbs(history.carbEntries()),
        "prompt_responses" to history.promptResponses.map { listOf(it.id, it.detector, "${it.anchor}", it.answer, it.carbEntryId, "${it.answeredAt}") },
        "snapshots" to snapshots.map { s ->
            listOf(
                "${s.capturedAt}", s.activeProfile,
                s.profiles.map { p -> listOf(p.number, p.name, p.insulinMinutes, p.carbEntry, p.maxBolus, p.segments.map { listOf(it.start, it.basalRate, it.correctionFactor, it.carbRatio, it.target) }) },
                s.sleep.map { listOf(it.start, it.end, it.days) },
            )
        },
        "latest_reading_or_basal" to "${history.latestReadingOrBasal()}", "latest_record" to "$latest",
        "reading_days" to history.readingDays()!!.let { listOf("${LocalDate.ofEpochDay(it.first)}", "${LocalDate.ofEpochDay(it.last)}") },
        "revision" to history.revision(),
        "days" to (0 until 60).flatMap { back ->
            (midnight - back.days).let { listOf(it, it + 9.hours + 1.minutes + 7.seconds) }.map { from ->
                val until = from + 1.days
                listOf(
                    "$from", readings(history.readings(from, until)), basal(history.basal(from, until)), boluses(history.boluses(from, until)),
                    pumpEvents(history.pumpEvents(from, until)), carbs(history.carbEntries(from, until)), history.programmedBasalBefore(from),
                )
            }
        },
        "changes" to changes(snapshots).map {
            when (it) {
                is SettingChange.Switch -> listOf("${it.at}", -1, "active_idp", it.from, it.to)
                is SettingChange.Edit -> listOf("${it.at}", it.profile, it.parameter.key, schedule(it.before), schedule(it.after))
            }
        },
        "correction_factors" to history.boluses().map { listOf(factors.at(it), factors.at(it.copy(correctionFactor = null))) },
        "cut_offs" to listOf(0, 1, 2, 3, 5, 8, 13, 21, 34, 55, 89, 144, 233).map { cutOff(history, latest - it.days) },
        "blocks" to seen.map { p -> ratioBlocks(p.schedule(Parameter.CARB_RATIO)).map { listOf(it.start, it.end, it.ratio, it.segments) } },
        "half_hours" to seen.map { p -> Parameter.entries.map { halfHours(p.schedule(it)) } },
        "differences" to seen.zipWithNext { a, b -> differences(a, b).map { it.key } },
        "steps" to (history.basal().takeLast(3000).mapNotNull { it.rate } + (0 until 4000).map { it / 2000.0 })
            .map { listOf(basalAtPumpStep(it / 1.7), carbRatioAtPumpStep(it * 9.7)) },
    )
}

private fun cutOff(history: History, until: WallTime): Map<String, Any?> {
    val snapshots = history.snapshots.filter { it.capturedAt <= until }
    val boluses = history.boluses().filter { it.t <= until }
    val basal = history.basal().filter { it.t <= until }
    val bySettings = carbRatioEpoch(snapshots)
    val byBoluses = carbRatioEpochFromBoluses(boluses)
    val now = snapshots.lastOrNull()?.schedule(Parameter.CARB_RATIO).orEmpty()
    val runs = boluses.mapIndexed { i, first ->
        val members = boluses.subList(i, minOf(i + 40, boluses.size)).filter { it.t < first.t + 3.hours }
        MealRunEvidence(first.t, members.last().t + 4.hours, members.map { it.t to it.carbRatio })
    }
    return mapOf(
        "slots" to basalSlotChanges(basal).toSortedMap().map { (slot, start) -> listOf(slot, start?.toString()) },
        "basal" to epoch(basalEpoch(basal)), "settings" to epoch(bySettings), "boluses" to epoch(byBoluses),
        "together" to listOf(14, 30, 90).map { epoch(together(bySettings, byBoluses, until - it.days)) },
        "proven" to proveRuns(runs, snapshots).map { (start, proof) ->
            listOf(mealRunId(start), proof.block.id, proof.block.start, proof.block.end, proof.block.ratio, proof.until?.toString(), ratiosNow(proof.block, now))
        },
    )
}

private fun epoch(epoch: Epoch) = listOf(epoch.start?.toString(), epoch.provenFrom?.toString())

private fun schedule(schedule: List<Programmed>) = schedule.map { listOf(it.start, it.value) }

private fun readings(rows: List<CgmReading>) = rows.map { listOf("${it.t}", it.bg) }

private fun basal(rows: List<BasalEvent>) = rows.map { listOf("${it.t}", it.deliveryType, it.minutes, it.rate, it.programmed) }

private fun boluses(rows: List<BolusEvent>) = rows.map {
    listOf(
        "${it.t}", it.completion, it.units, it.requested, it.carbs, it.bg, it.overridden, it.extended, it.options, it.correctionUnits, it.foodUnits, it.onBoard,
        it.immediatePercent, it.extendedMinutes, it.correctionFactor, it.carbRatio, it.target, it.number, it.overrideGap, it.automatic,
    )
}

private fun pumpEvents(rows: List<PumpEvent>) = rows.map { listOf("${it.t}", it.type, it.minutes) }

private fun carbs(rows: List<CarbEntry>) = rows.map { listOf(it.id, "${it.t}", it.grams, it.certainty, it.source, it.note, "${it.enteredAt}") }
