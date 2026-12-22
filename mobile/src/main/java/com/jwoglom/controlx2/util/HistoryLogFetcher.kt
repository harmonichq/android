package com.jwoglom.controlx2.util

import android.util.LruCache
import com.harmonichq.android.PumpForecastRecord
import com.harmonichq.history.HistoryFile
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import com.jwoglom.controlx2.db.historylog.headerTypeId
import com.jwoglom.controlx2.pump.PumpHistoryLogFetcher
import com.jwoglom.controlx2.pump.PumpSession
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HistoryLogRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.lang.Long.max
import java.lang.Long.min
import java.time.LocalDateTime
import java.time.ZoneId

const val InitialHistoryLogCount = 5000
const val FetchGroupTimeoutMs = 4000

class HistoryLogFetcher(
    private val historyLogRepo: HistoryLogRepo,
    val pumpSid: Int,
    private val commandSender: suspend (startSeqId: Long, count: Int) -> Unit,
    private val autoFetchEnabled: () -> Boolean = { true },
    private val canRequest: () -> Boolean = { true },
    private val broadcastCallback: ((HistoryLogItem) -> Unit)? = null,
    private val requestDelayMs: Long = 1000,
    private val pollIntervalMs: Long = 500,
    private val fetchGroupTimeoutMs: Long = FetchGroupTimeoutMs.toLong(),
    /** The oldest record another reader of this log still lacks (Harmonic's store, #57), or null. */
    private val fetchFrom: () -> Long? = { null },
    /** Harmonic's forecasts beside the pump's (#175), brought up to date after each fetch, or null. */
    private val forecastRecord: PumpForecastRecord? = null,
    /** Looks in what each fetch brought for Control-IQ running while the phone was away (#219), or null. */
    private val controlIq: com.harmonichq.android.ControlIqWatch? = null,
) : PumpHistoryLogFetcher {
    private var recentSeqIds = LruCache<Long, Long>(256)
    private var latestSeqId: Long = 0

    private val triggerRangeMutex = Mutex()
    private val statusResponseLock = Mutex()
    private val streamResponseLock = Mutex()
    @Volatile
    private var cancelled = false

    constructor(
        historyLogRepo: HistoryLogRepo,
        pumpSid: Int,
        pumpSession: PumpSession,
        autoFetchEnabled: () -> Boolean = { true },
        broadcastCallback: ((HistoryLogItem) -> Unit)? = null,
        fetchFrom: () -> Long? = { null },
        forecastRecord: PumpForecastRecord? = null,
        controlIq: com.harmonichq.android.ControlIqWatch? = null,
    ) : this(
        historyLogRepo = historyLogRepo,
        pumpSid = pumpSid,
        commandSender = { start, count -> pumpSession.sendCommand(HistoryLogRequest(start, count)) },
        autoFetchEnabled = autoFetchEnabled,
        canRequest = { pumpSession.isActive },
        broadcastCallback = broadcastCallback,
        fetchFrom = fetchFrom,
        forecastRecord = forecastRecord,
        controlIq = controlIq,
    )

    override fun cancel() {
        cancelled = true
    }

    private fun shouldContinue(): Boolean {
        return !cancelled && autoFetchEnabled() && canRequest()
    }

    private suspend fun request(start: Long, count: Int) {
        if (!shouldContinue()) {
            Timber.i("HistoryLogFetcher.request skipped start=$start count=$count")
            return
        }
        commandSender(start, count)
    }

    /**
     * Requests [startLog]..[endLog] from the pump and waits, chunk by chunk, until those records are
     * stored or each chunk times out. Stream responses are stored by the service's own fetcher.
     */
    suspend fun fetchRange(startLog: Long, endLog: Long) = triggerRange(startLog, endLog)

    private suspend fun triggerRange(startLog: Long, endLog: Long, failedBefore: Int = HistoryFile.failedWrites) {
        triggerRangeMutex.withLock {
            Timber.i("HistoryLogFetcher.triggerRange<lock>")
            triggerRangeInternal(startLog, endLog, failedBefore)
            Timber.i("HistoryLogFetcher.triggerRange<unlock>")
        }
    }

    private suspend fun triggerRangeInternal(
        startLog: Long,
        endLog: Long,
        failedBefore: Int
    )  {
        if (!shouldContinue()) {
            Timber.i("HistoryLogFetcher.triggerRange skipped $startLog - $endLog")
            return
        }
        Timber.i("HistoryLogFetcher.triggerRange($startLog, $endLog)")
        val chunkSize = 32
        var num = 1
        var totalNums = 1
        for (i in startLog..endLog step chunkSize.toLong()) {
            totalNums++
        }

        var i = endLog
        while (i >= startLog) {
            if (!shouldContinue()) {
                Timber.i("HistoryLogFetcher.triggerRange stopping early at $i")
                return
            }
            // Harmonic (#179): a full disk takes none of them, so the rest wait for the pump's next status.
            if (HistoryFile.failedWrites != failedBefore) return
            val count = min(chunkSize.toLong(), i - startLog + 1).toInt()
            val startI = i - count + 1
            Timber.i("HistoryLogFetcher.triggerRangeStart $startI - $i ($count)")

            // HistoryLogRequest returns items backward from the start ID,
            // so we request from the END of the range to get all items in [startI, i]
            request(i, count)

            delay(requestDelayMs)

            var waitTimeMs = 0L
            while (true) {
                if (!shouldContinue()) {
                    Timber.i("HistoryLogFetcher.triggerRange poll stopping early at $startI - $i")
                    return
                }
                delay(pollIntervalMs)
                waitTimeMs += pollIntervalMs
                val dbCount = historyLogRepo.getCount(pumpSid, startI, i).firstOrNull() ?: 0
                Timber.d("HistoryLogFetcher dbCount=${dbCount} / count=$count")
                if (dbCount >= count) {
                    break
                }
                if (waitTimeMs >= fetchGroupTimeoutMs) {
                    Timber.i("HistoryLogFetcher subset $startI - $i timed out: latest=$latestSeqId waitTime=$waitTimeMs")
                    break
                }
            }
            Timber.i("HistoryLogFetcher.triggerRangeDone $startI - $i: latest=$latestSeqId")
            num++
            i = startI - 1
        }
    }
    override suspend fun onStatusResponse(message: HistoryLogStatusResponse, scope: CoroutineScope) {
        if (!shouldContinue()) return
        statusResponseLock.withLock {
            Timber.i("HistoryLogFetcher.onStatusResponse<lock>")
            onStatusResponseInternal(message, scope)
            Timber.i("HistoryLogFetcher.onStatusResponse<unlock>")
        }
    }

    private suspend fun onStatusResponseInternal(message: HistoryLogStatusResponse, scope: CoroutineScope) {
        Timber.i("HistoryLogFetcher.onStatusResponse")
        val dbLatest = historyLogRepo.getLatest(pumpSid).firstOrNull()
        val dbLatestId = dbLatest?.seqId
        val dbCount = historyLogRepo.getCount(pumpSid).firstOrNull() ?: 0
        
        // Every record since the newest stored one, however long the pump was away; every hole in
        // the last InitialHistoryLogCount records, as an interrupted fetch leaves below the newest
        // (it fetches newest first); and back to what another reader still lacks (#57).
        var startId = message.lastSequenceNum - InitialHistoryLogCount
        if (dbLatestId != null) startId = min(startId, dbLatestId)
        fetchFrom()?.let { startId = min(startId, it) }

        // don't try and fetch earlier than the first available seq number on the pump
        // (this is not always 0; after a pump has been used for a long period old
        // data is retentioned away and deleted while keeping id numbers consistent)
        startId = max(startId, message.firstSequenceNum)
        // ...or the latest sequence num
        startId = min(startId, message.lastSequenceNum)

        // should not be possible
        if (startId < 0) {
            startId = 0
        }

        val diffCount = message.lastSequenceNum - startId

        Timber.i("HistoryLogFetcher.onStatusResponse: db: $dbLatestId pump: ${message.lastSequenceNum} (diff: $diffCount)")

        val allIds = historyLogRepo.getAllIds(pumpSid, startId, message.lastSequenceNum)
        val missingIds = getMissingIds(allIds, startId, message.lastSequenceNum)
        var missingIdsTotal: Long = 0
        missingIds.forEach {
            missingIdsTotal += (it.last - it.first + 1)
        }

        
        Timber.i("HistoryLogFetcher.onStatusResponse: missingIds=${missingIdsTotal} $missingIds")

        val failedBefore = HistoryFile.failedWrites
        scope.launch {
            if (!shouldContinue()) {
                Timber.i("HistoryLogFetcher.onStatusResponse: cancelled before launch")
                return@launch
            }
            Timber.i("HistoryLogFetcher.onStatusResponse: launching ranges: $missingIds (dbCount=$dbCount)")
            missingIds.reversed().forEach {
                if (!shouldContinue()) {
                    Timber.i("HistoryLogFetcher.onStatusResponse: cancelled during launch")
                    return@launch
                }
                triggerRange(it.first, it.last, failedBefore)
            }
            Timber.i("HistoryLogFetcher.onStatusResponse: completed, fetched $missingIdsTotal")
            com.harmonichq.android.HarmonicSuggestions.historyStored() // Harmonic (#177): the pump may have rejected the reading a live suggestion stands on, also when the rest could not be stored
            try { controlIq?.historyStored(historyLogRepo, pumpSid) } catch (e: Exception) { Timber.e(e, "HistoryLogFetcher: Control-IQ's gaps not looked at") } // Harmonic (#219)
            // Harmonic (#179): a fetch that could not store a record has not asked for them all; one that could says whether history is whole.
            if (HistoryFile.failedWrites != failedBefore) return@launch
            if (shouldContinue()) {
                val newestGap = getMissingIds(historyLogRepo.getAllIds(pumpSid, startId, message.lastSequenceNum), startId, message.lastSequenceNum).lastOrNull()
                val lacksRecent = newestGap != null && mayBeRecent(newestGap, message.lastSequenceNum)
                HistoryFile.fetched(lacking = newestGap != null, recent = lacksRecent, failedBefore)
                if (!lacksRecent) com.harmonichq.android.TuningRounds.historyStored() // Harmonic (#220): every bolus up to now is known
            }
            // Harmonic (#175): the pump's records are not trusted to be readable, and must not stop the fetch.
            // One cut off has not asked for every missing record; the next connection's will.
            try { if (shouldContinue()) forecastRecord?.update(askedFrom = startId) } catch (e: Exception) { Timber.e(e, "HistoryLogFetcher: forecast record failed") }
            val finalDbCount = historyLogRepo.getCount(pumpSid).firstOrNull() ?: 0
            Timber.i("HistoryLogFetcher.onStatusResponse: completed, ${finalDbCount - dbCount} actual: $dbCount -> $finalDbCount")
        }
    }

    /**
     * Harmonic (#179): by how far [gap] is below the pump's [last] record, or by the record above it, which
     * is no older than those in it. With none stored, they may be of just now.
     */
    private suspend fun mayBeRecent(gap: LongRange, last: Long): Boolean {
        if (last - gap.last < HistoryFile.RECENT_RECORDS) return true
        val above = historyLogRepo.getRange(pumpSid, gap.last + 1, gap.last + 1).firstOrNull()?.firstOrNull() ?: return true
        val newest = historyLogRepo.getLatest(pumpSid).firstOrNull() ?: return true
        return newest.pumpTimeSec - above.pumpTimeSec < HistoryFile.RECENT_SEC
    }

    override suspend fun onStreamResponse(log: HistoryLog) {
        streamResponseLock.withLock {
            if (recentSeqIds.get(log.sequenceNum) != null) {
                Timber.d("HistoryLogFetcher onStreamResponse skip duplicate ${log.sequenceNum}")
                return@withLock
            }
            Timber.d("HistoryLogFetcher onStreamResponse ${log.sequenceNum}")
            val item = HistoryLogItem(
                seqId = log.sequenceNum,
                pumpSid = pumpSid,
                typeId = headerTypeId(log.cargo),
                cargo = log.cargo,
                pumpTimeSec = log.pumpTimeSec,
                pumpTime = LocalDateTime.ofInstant(log.pumpTimeSecInstant, ZoneId.systemDefault()),
                addedTime = LocalDateTime.now()
            )
            historyLogRepo.insert(item)
            latestSeqId = max(latestSeqId, log.sequenceNum)
            recentSeqIds.put(log.sequenceNum, log.sequenceNum)
            broadcastCallback?.invoke(item)
        }
    }
}

fun getMissingIds(present: List<Long>, min: Long, max: Long): List<LongRange> {
    if (present.isEmpty()) {
        return listOf(min..max)
    }
    val missing = mutableListOf<LongRange>()
    if (present[0] > min) {
        missing.add(min until present[0])
    }
    var prev: Long = present[0]
    for ((k, i) in present.withIndex()) {
        if (k == 0) continue
        if (i > prev + 1) {
            missing.add(prev+1..i-1)
        }
        prev = i
    }
    if (prev < max) {
        missing.add(prev+1..max)
    }
    return missing
}
