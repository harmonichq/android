package com.harmonichq.android

import androidx.lifecycle.LiveData
import androidx.lifecycle.asLiveData
import com.harmonichq.data.HarmonicData
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLogParser.LOG_MESSAGE_CLASS_TO_ID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.transform

/**
 * The newest [count] of the pump's records of [types], newest first, for a screen's link that lives as long as the process (#403).
 * Room reads them again for every record stored, some eleven in five minutes. That is wanted only while Harmonic
 * is [onScreen]: away, they are read at most every [AWAY_MS], and again as it comes back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun latestRecords(repo: HistoryLogRepo, pumpSid: Int, types: List<Class<out HistoryLog>>, count: Int, onScreen: StateFlow<Boolean> = HarmonicData.onScreen): LiveData<List<HistoryLogItem>> {
    val records = repo.getLatestItemsForTypes(pumpSid, types.mapNotNull { LOG_MESSAGE_CLASS_TO_ID[it] }, count)
    return onScreen.flatMapLatest { shown ->
        // Room reads only when the last result has been taken, so whatever is stored during the wait is one read.
        if (shown) records else records.transform { emit(it); delay(AWAY_MS) }
    }.asLiveData()
}

private const val AWAY_MS = 5 * 60_000L
