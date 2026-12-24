package com.harmonichq.analysis.carbratio

import com.harmonichq.analysis.estimates.causedLows
import com.harmonichq.analysis.python.round
import com.harmonichq.analysis.python.sum
import com.harmonichq.analysis.rows.CarbEntry
import com.harmonichq.analysis.rows.CorrectionFactors
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Programmed
import com.harmonichq.analysis.rows.Snapshot
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rows.ratioBlocks
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/** The same as `carbratio_answers.py`, from Kotlin. */
fun carbratioAnswers(history: History): Map<String, Any?> {
    val readings = history.readings()
    val boluses = history.boluses()
    val snapshots = history.snapshots
    val lows = causedLows(readings, boluses)
    val given = boluses.filter { it.carbs != null && it.carbs != 0.0 }
    fun entry(id: Int, t: WallTime, grams: Double?, source: String) = CarbEntry(id.toLong(), t, grams, if (grams == null) "unknown" else "exact", source, null, t)
    val madeUp = (given.mapIndexedNotNull { i, bolus ->
        entry(i, bolus.t + (i * 37 % 330).minutes, if (i % 23 == 0) null else i % 30 * 0.7, listOf("manual", "manual", "rise-prompt", "low-prompt")[i % 4]).takeIf { i % 3 == 0 }
    } + lows.mapIndexed { i, low -> entry(-1 - i, low.t + (i % 5 * 9 - 10).minutes, 8.0 + i % 9, "manual") }).sortedBy { it.t }
    val factors = CorrectionFactors(snapshots)
    val runs = listOf(history.carbEntries() to lows, madeUp to lows, madeUp to emptyList()).map { (entries, having) ->
        MealRuns(boluses, readings, history.basal(), entries, having, factors, boluses.first().t).all()
    }
    val bare = MealRuns(boluses, emptyList(), emptyList(), history.carbEntries(), lows, CorrectionFactors(40.0), boluses[boluses.size / 2].t).all()
    val last = readings.last().t
    return mapOf(
        "runs" to runs.map { of -> of.map(::run) },
        "bare" to bare.map(::run),
        "pools" to (runs + listOf(bare)).flatMap { of -> of.chunked(9).map { best(it).map { run -> text(run.t) } } },
        "counted" to (runs + listOf(bare)).flatMap { of ->
            listOf(0, 30, 90, 200).map { back ->
                val known = snapshots.filter { it.capturedAt <= last - back.days }.ifEmpty { snapshots }
                counted(of.filter { it.t >= last - (back + 90).days && it.t <= last - back.days }, known.last().schedule(Parameter.CARB_RATIO), known)
            }
        },
        "all_counted" to runs.map { counted(it, listOf(Programmed(0, 7.0), Programmed(420, 9.0), Programmed(900, 7.0)), snapshots) },
    )
}

private fun counted(runs: List<MealRun>, schedule: List<Programmed>, snapshots: List<Snapshot>) =
    countedRuns(runs, ratioBlocks(schedule), snapshots).map { of ->
        listOf(text(of.run.t), of.shares.toSortedMap().map { (block, share) -> listOf(block, share, of.whole(block)) })
    }

private fun run(of: MealRun) = listOf(
    text(of.t), text(of.last), of.boluses.map { text(it.t) }, of.rescues.map { round(sum(it.map { entry -> entry.grams!! }), 3) }, of.rescues.flatten().map { text(it.t) },
    of.carbs, of.insulin, of.ratio, of.startGlucose, of.endGlucose, of.changeUnits, of.overshot, of.apart,
)

private fun text(t: WallTime): String = t.toString() + "." + Math.floorMod(t.micros, 1_000_000L).toString().padStart(6, '0')
