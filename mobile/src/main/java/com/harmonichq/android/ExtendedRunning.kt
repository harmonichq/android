package com.harmonichq.android

import com.harmonichq.bolus.BolusRequests
import com.harmonichq.ui.now.RunningExtended
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog

/**
 * The extended bolus whose later part these records, in the pump's order and each with its moment (ms), have running (#324), for Now and the
 * watch: what is to come by its last word of it, about every five minutes.
 */
internal fun runningExtended(logs: List<Pair<HistoryLog, Long>>): RunningExtended? {
    val ends = logs.mapNotNullTo(HashSet()) { (log, _) -> (log as? BolexCompletedHistoryLog)?.bolusId }
    val starts = logs.mapNotNull { (log, at) -> (log as? BolexActivatedHistoryLog)?.let { it.bolusId to at } }.toMap()
    return logs.mapNotNull { (log, at) -> (log as? BolusDeliveryHistoryLog)?.takeIf { it.requestedLater > 0 }?.let { it to at } }
        .groupBy { (log, _) -> log.bolusID }.mapNotNull { (id, records) ->
            val last = records.last().first
            val begun = id in starts || last.deliveredTotal >= last.requestedNow
            val toCome = minOf(last.requestedNow + last.requestedLater - last.deliveredTotal, last.requestedLater)
            if (id in ends || last.bolusDeliveryStatus != BolusDeliveryHistoryLog.BolusDeliveryStatus.STARTED || !begun || toCome <= 0) null
            else RunningExtended(
                id, (last.requestedNow + last.requestedLater) / 10, last.requestedNow.toLong(), toCome.toLong(),
                (starts[id] ?: records.first().second) + last.extendedDurationRequested * 60_000L,
            )
        }.maxByOrNull { it.untilMs }
}

/** Not stopped from Harmonic, whose end the pump's history has a little later, nor to be over [OVERDUE_MS] ago with no word of its end. */
internal fun RunningExtended.stillRuns(nowMs: Long, requests: BolusRequests?) = requests?.stopped(pumpBolus) != true && nowMs < untilMs + OVERDUE_MS

/** An extended bolus with no word of its end this long after it was to be over is taken to have ended. */
private const val OVERDUE_MS = 15 * 60_000L
