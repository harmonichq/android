package com.harmonichq.android

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.harmonichq.bolus.HarmonicBolus
import com.harmonichq.data.HarmonicData
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoAbstractResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog.BolusSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Tuning rounds of every kind (#220, docs/adr/adr-220-round-skeleton.md): it runs one at a time, notices
 * what ends it, and keeps it with its readings in [file]. It shows nothing, sends the pump nothing and
 * alerts nobody.
 *
 * A round goes through four steps. It runs. It ends at the first thing the wearer did that ends one. It
 * is settled when all of the pump's history up to then has been looked at, minutes later or once the
 * pump is back: until then an ending found to be earlier takes the place of the one known. Then its kind
 * judges it ([judge]). What ended a round is always worked out from the lasting records (the pump's
 * history, the carb log, [ControlIqWatch]'s changes and gaps), so it makes no difference whether the app ran.
 */
class TuningRounds internal constructor(
    private val context: Context,
    private val controlIq: ControlIqWatch,
    private val carbLog: suspend (at: Instant, grams: Double, note: String) -> Unit,
    private val clock: () -> Instant,
) {
    sealed interface Start {
        data class Started(val round: Round) : Start
        enum class Refused : Start { ALREADY_RUNNING, CONTROL_IQ_ON, CONTROL_IQ_UNKNOWN }
    }

    private val file = TuningFile(file(context))
    private val current by lazy { MutableStateFlow(file.read()) }

    /** Every round and reading as they are now, and whether a round is [TuningRecord.running]. */
    val record: StateFlow<TuningRecord> get() = current.asStateFlow()

    /** The pump answered about Control-IQ, which it does at least every five minutes: time to look at the carb logs too. */
    private val answered = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Starts a round now. Control-IQ has to be off by the pump's own word. */
    suspend fun start(kind: RoundKind): Start = changing {
        look()
        when {
            current.value.running != null -> Start.Refused.ALREADY_RUNNING
            controlIq.status().state == ControlIqWatch.State.ON -> Start.Refused.CONTROL_IQ_ON
            controlIq.status().state == ControlIqWatch.State.UNKNOWN -> Start.Refused.CONTROL_IQ_UNKNOWN
            else -> {
                add(TuningFile.started(UUID.randomUUID().toString(), kind, clock()))
                Start.Started(current.value.rounds.last())
            }
        }
    }

    /** Logs [grams] eaten now because the running round asked for them, which does not end it. False, with nothing logged, when none runs. */
    suspend fun logCarbs(grams: Double): Boolean {
        val round = changing { look(); current.value.running } ?: return false
        carbLog(clock(), grams, OWN + round.id)
        changing { look() }
        return true
    }

    /** The wearer ends the running round. */
    suspend fun end() = changing {
        look()
        current.value.running?.let { ended(it, Ending(EndedBy.WEARER, maxOf(clock(), it.startedAt))) }
        Unit
    }

    /** Its kind's word on a round that is [Round.settled], with the [readings] it gave. False, with nothing kept, when it is not settled or was judged before. */
    suspend fun judge(roundId: String, verdict: Verdict, readings: List<Reading> = emptyList()): Boolean = changing {
        val open = current.value.rounds.any { it.id == roundId && it.settled && it.verdict == null }
        if (open) add(TuningFile.judged(roundId, clock(), verdict, readings.map { it.copy(roundId = roundId) }))
        open
    }

    /** Keeps a reading that no round gave. */
    suspend fun add(reading: Reading) = changing { add(TuningFile.reading(reading)) }

    /** Marks a reading as not counted. It is kept. */
    suspend fun doNotCount(readingId: String) = changing { add(TuningFile.notCounted(readingId, clock())) }

    /** Looks at an open round now, and whenever something may have ended it, for as long as CommService runs. */
    suspend fun follow() = merge(HarmonicData.writes, answered).collect { attempt { look() } }

    /** Every pump message, on the pump thread, after [ControlIqWatch] has had it. */
    fun onPumpMessage(message: Message) {
        when (message) {
            is ControlIQInfoAbstractResponse -> answered.tryEmit(Unit)
            is CurrentBolusStatusResponse -> if (message.status == CurrentBolusStatusResponse.CurrentBolusStatus.DELIVERING) try {
                delivering(message)
            } catch (e: Exception) {
                Timber.e(e, "TuningRounds: a bolus was not noticed; the pump's history will tell")
            }
        }
    }

    @Synchronized
    private fun delivering(message: CurrentBolusStatusResponse) {
        val round = current.value.running ?: return
        val now = clock()
        val since = HarmonicData.pumpClock(context).inSequence(listOf(message.timestamp), now).single()?.at ?: now
        ended(round, Ending(by(message.bolusSource), since.coerceIn(round.startedAt, maxOf(now, round.startedAt))))
    }

    private suspend fun historyStored() = attempt { look(historyWhole = true) }

    /** What fails here is tried again at the next look. */
    private suspend fun attempt(look: () -> Unit) = try {
        changing(look)
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        Timber.e(e, "TuningRounds: an open round could not be looked at")
    }

    private suspend fun <T> changing(change: () -> T): T = withContext(Dispatchers.IO) { synchronized(this@TuningRounds, change) }

    /**
     * Ends each round that is not settled at the first thing that ended it, by all that is known now.
     * With [historyWhole], the phone has every record the pump had when it was last asked, and a round
     * that ended before the newest of them is settled.
     */
    private fun look(historyWhole: Boolean = false) {
        for (round in current.value.rounds.filter { !it.settled }) {
            val now = clock()
            val carbs = carbs(round, now)
            carbs.mapNotNull { it.own }.filter { own -> round.ownCarbs.none { it.entry == own.entry } }.forEach { add(TuningFile.ate(round.id, it)) }

            val history = history(round.startedAt, now, historyWhole)
            val turnedOn = controlIq.recorded().filter { it.on && it.at >= round.startedAt }.map { Ending(EndedBy.CONTROL_IQ_ON, it.at) }
            val endings = history.boluses + carbs.mapNotNull { it.ending } + turnedOn
            endings.minByOrNull { it.at }?.let { ended(round, it) }

            val ending = current.value.rounds.first { it.id == round.id }.ending
            val gaps = controlIq.gaps(round.startedAt)
            // While a gap is open, the pump has yet to say what Control-IQ did in it.
            if (historyWhole && ending != null && history.through?.let { it >= ending.at } == true && gaps.none { it.until == null }) {
                // One that begins as the round ends is not in it, unless its length is not known.
                val within = gaps.filter { it.from < ending.at || (it.from == ending.at && it.until == it.from) }
                add(TuningFile.settled(round.id, within.map { Unconfirmed(maxOf(it.from, round.startedAt), minOf(it.until!!, ending.at)) }))
            }
        }
    }

    private fun ended(round: Round, ending: Ending) {
        if (round.ending == null || ending.at < round.ending.at) add(TuningFile.ended(round.id, ending))
    }

    private fun add(line: JSONObject) { current.value = file.append(current.value, line) }

    /** An entry in a carb log: the round's [own], or one that ends it. */
    private class Logged(val own: OwnCarbs?, val ending: Ending?)

    /** What was logged as eaten during [round]: in the engine's carb log, and by the watch, whose entries stay in the bolus request log. */
    private fun carbs(round: Round, now: Instant): List<Logged> {
        val during = round.startedAt.truncatedTo(ChronoUnit.SECONDS)..now // Both logs keep whole seconds.
        val watch = HarmonicBolus.requests(context)?.loggedCarbs().orEmpty().map { Instant.ofEpochSecond(it.time) }
            .filter { it in during }.map { Logged(null, Ending(EndedBy.CARBS, maxOf(it, round.startedAt))) }
        val store = HarmonicData.storeFile(context)
        if (!store.exists()) return watch
        val pumpClock = HarmonicData.pumpClock(context)
        val from = LocalDateTime.ofInstant(round.startedAt - ANY_ZONE, ZoneOffset.UTC).format(STORE_TIME)
        return watch + SQLiteDatabase.openDatabase(store.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("select id, t, grams, source, note from carb_entries where t >= ?", arrayOf(from)).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        // The store has only the phone's wall clock, which can have read one time twice.
                        val wall = LocalDateTime.parse(c.getString(1), STORE_TIME)
                        val at = pumpClock.phoneRead(wall, now).ifEmpty { setOf(wall.atZone(pumpClock.zone).toInstant()) }
                            .filter { it in during }.minOrNull() ?: continue
                        val own = c.getString(4) == OWN + round.id
                        add(
                            if (own) Logged(OwnCarbs(c.getLong(0), at, c.getDouble(2)), null)
                            else Logged(null, Ending(if (c.getString(3) == LOW_PROMPT) EndedBy.RESCUE_CARBS else EndedBy.CARBS, maxOf(at, round.startedAt))),
                        )
                    }
                }
            }
        }
    }

    /** The boluses since a time, as what they end a round by, and when the newest of the records is from. */
    private class History(val boluses: List<Ending>, val through: Instant?)

    /**
     * The connected pump's history as the phone has it, from [from] on. Its basal records, one every five
     * minutes, date the boluses between them and say how far it reaches. With the history [whole], a
     * bolus that may be from after [from] counts as from then: a changed pump clock can leave that open.
     */
    private fun history(from: Instant, now: Instant, whole: Boolean): History {
        val since = (from - ANY_ZONE).epochSecond - Dates.JANUARY_1_2008_UNIX_EPOCH
        val dao = HistoryLogDatabase.getDatabase(context).historyLogDao()
        val items = runBlocking { dao.getItemsForTypesSince(Prefs(context).currentPumpSid(), listOf(BOLUS, BASAL), since).first() }
        val pumpClock = HarmonicData.pumpClock(context)
        val dated = items.zip(pumpClock.inSequence(items.map { it.pumpTimeSec }, now))
        val boluses = dated.mapNotNull { (item, date) ->
            val bolus = runCatching { item.parse() }.getOrNull() as? BolusDeliveryHistoryLog ?: return@mapNotNull null
            val at = date?.at ?: pumpClock.instant(item.pumpTimeSec)
            val during = at >= from || (whole && date != null && date.latest >= from)
            if (bolus.deliveredTotal > 0 && during) Ending(by(bolus.bolusSource), maxOf(at, from)) else null
        }
        return History(boluses, dated.lastOrNull()?.let { (item, date) -> date?.at ?: pumpClock.instant(item.pumpTimeSec) })
    }

    private fun by(source: BolusSource?) = if (source == BolusSource.CONTROL_IQ_AUTO_BOLUS) EndedBy.AUTOMATIC_BOLUS else EndedBy.BOLUS

    companion object {
        /** The note on a carb entry a round asked for, before the round's id. Its source stays the engine's "manual". */
        private const val OWN = "round:"

        /** The engine's source for carbs logged in answer to a low. */
        private const val LOW_PROMPT = "low-prompt"

        /** pumpX2's and the pump's type ids. */
        private const val BOLUS = 280
        private const val BASAL = 279

        /** More than a wall clock is from UTC. */
        private val ANY_ZONE: Duration = Duration.ofHours(24)

        private val STORE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        fun file(context: Context) = File(context.filesDir, "harmonic-tuning/rounds.jsonl")

        private var instance: TuningRounds? = null

        /** The process's one. */
        @Synchronized
        fun of(context: Context): TuningRounds = instance ?: context.applicationContext.let { app ->
            TuningRounds(
                app, ControlIqWatch.of(app),
                carbLog = { at, grams, note -> HarmonicData.logCarbs(app, at.toEpochMilli(), grams, note) },
                clock = Instant::now,
            )
        }.also { instance = it }

        /** A fetch has asked the pump for every record the phone lacked, and has all the recent ones. */
        suspend fun historyStored() { instance?.historyStored() }
    }
}
