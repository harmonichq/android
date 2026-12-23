package com.harmonichq.android

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.harmonichq.bolus.HarmonicBolus
import com.harmonichq.clock.PumpClock
import com.harmonichq.data.HarmonicData
import com.harmonichq.ui.day.CarbEntry
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.util.getMissingIds
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoAbstractResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog.BolusSource
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusRequestedMsg1HistoryLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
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
 * A round goes through four steps. It runs. It ends at the first thing the wearer did that ends one, or
 * when its kind says that it has run its course ([finish]). It is settled when all of the pump's history up to then has been looked at and the pump has said since
 * what Control-IQ is, minutes later or once the pump is back: until then an ending found to be earlier
 * takes the place of the one known. Then its kind judges it ([judge]). What ended a round is always
 * worked out from the lasting records (the pump's history, the carb logs, [ControlIqWatch]'s changes
 * and gaps), so it makes no difference whether the app ran.
 */
class TuningRounds internal constructor(
    private val context: Context,
    private val controlIq: ControlIqWatch,
    private val carbLog: suspend (at: Instant, grams: Double, note: String) -> Unit,
    private val takeOut: suspend (entry: Long) -> Unit,
    private val clock: () -> Instant,
) {
    sealed interface Start {
        data class Started(val round: Round) : Start
        enum class Refused : Start { ALREADY_RUNNING, CONTROL_IQ_ON, CONTROL_IQ_UNKNOWN }
    }

    /** What came of [logCarbs]: with [ROUND_OVER] they are in the carb log, but the round ended meanwhile. With [NOT_LOGGED] no round was running, so none were. */
    enum class Eaten { LOGGED, ROUND_OVER, NOT_LOGGED }

    /**
     * A bolus he gave: begun [at], or with its last record then while the first is missing. [grams] is what was entered with it, [requested] and [delivered] units; each is null
     * until the pump's history has it, the last two once it is over. [extended] when some of it was to come later. [over] once the pump gives no more of it, by what it says or by its history.
     */
    data class GivenBolus(val id: Int, val at: Instant, val grams: Int? = null, val requested: Double? = null, val delivered: Double? = null, val extended: Boolean = false, val over: Boolean = false) {
        /** It ended before it was all in. */
        val canceled get() = delivered != null && requested != null && delivered < requested - ROUNDED
    }

    private val file = TuningFile(file(context))
    private val current by lazy { MutableStateFlow(file.read()) }

    /** Every round and reading as they are now, and whether a round is [TuningRecord.running]. */
    val record: StateFlow<TuningRecord> get() = current.asStateFlow()

    /**
     * What the pump said, for [follow] to act on off the pump thread: a bolus it is delivering, or null
     * for an answer about Control-IQ. That comes at least every five minutes: time to look at the carb logs too.
     */
    private val said = Channel<Delivering?>(capacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private class Delivering(val bolus: CurrentBolusStatusResponse, val at: Instant) {
        val over get() = bolus.status != CurrentBolusStatusResponse.CurrentBolusStatus.DELIVERING
    }

    /** On the pump thread: whether the last it said of a bolus was that it gives one. */
    private var delivers = false

    /** How many fetches have asked for each hole in the pump's history in vain, by the record just above it. */
    private var inVain = mapOf<Long, Int>()

    /** The bolus last seen while it was delivered, with its number, which the pump's history has only minutes later. */
    private var seenDelivering: Pair<Int, Ending>? = null

    /** The number of the one seen until it was over. */
    private var seenOver: Int? = null

    /**
     * Starts a round with [bolus], its own, for the [grams] it asked him to eat: it began with that, and any other bolus of his, or carbs, since [since] end it. He can have turned Control-IQ on again since,
     * which ends it too.
     */
    suspend fun start(kind: RoundKind, since: Instant, bolus: GivenBolus, grams: Int): Start = changing {
        look()
        if (current.value.running != null) Start.Refused.ALREADY_RUNNING
        else {
            add(TuningFile.started(UUID.randomUUID().toString(), kind, bolus.at, minOf(since, bolus.at), bolus.id, grams))
            Start.Started(current.value.rounds.last()).also { look() }
        }
    }

    /** Starts a round now. Control-IQ has to be off by the pump's own word. A bolus or carbs since [since] that only come to light later end it too, but for [bolus], its own, by the pump's number for it. */
    suspend fun start(kind: RoundKind, since: Instant? = null, bolus: Int? = null): Start = changing {
        look()
        val now = clock() // Before Control-IQ is read, so that a change after that is a change in the round.
        if (current.value.running != null) Start.Refused.ALREADY_RUNNING
        else when (controlIq.status().state) {
            ControlIqWatch.State.ON -> Start.Refused.CONTROL_IQ_ON
            ControlIqWatch.State.UNKNOWN -> Start.Refused.CONTROL_IQ_UNKNOWN
            ControlIqWatch.State.OFF -> {
                add(TuningFile.started(UUID.randomUUID().toString(), kind, now, minOf(since ?: now, now), bolus))
                Start.Started(current.value.rounds.last())
            }
        }
    }

    /**
     * The first bolus he gave, or carbs, from [since] on, by all that can be read now, or null: for a kind that has told him what ends
     * its round and waits for Control-IQ to go off before it can [start] one. Until then Control-IQ still gives boluses of its own.
     */
    suspend fun firstSince(since: Instant): Ending? = changing {
        val now = clock()
        listOfNotNull(
            read("the watch's carbs") { watchCarbs(since, now) }, read("the carb log") { carbs(since, now).mapNotNull { it.ending } },
            read("the pump's history") { History(since, now).boluses(whole = false) }, listOfNotNull(seenDelivering?.second?.takeIf { it.at >= since }),
        ).flatten().filter { it.by != EndedBy.AUTOMATIC_BOLUS }.minByOrNull { it.at }
    }

    /** The boluses he gave since [since], in order, the one the pump is giving now included. Throws when the pump's history cannot be read. */
    suspend fun boluses(since: Instant): List<GivenBolus> = changing {
        val kept = History(since, clock()).given()
        (kept + listOfNotNull(seen(since)?.takeIf { seen -> kept.none { it.id == seen.id } })).map { if (it.id == seenOver) it.copy(over = true) else it }.sortedBy { it.at }
    }

    /** The last bolus he gave that the pump was seen giving, if since [since]: that much of [boluses] needs no history. */
    suspend fun seenBolus(since: Instant): GivenBolus? = changing { seen(since) }

    /** What the pump gave from one time to another: the boluses [his], in order, and Control-IQ's [automatic] ones, each when it began and its units. */
    data class Given(val his: List<GivenBolus>, val automatic: List<Pair<Instant, Double>>)

    /** The first bolus he gave from [since] to [until], by the pump's history as far as it goes; null for none. Throws when that cannot be read. */
    suspend fun firstBolus(since: Instant, until: Instant): GivenBolus? = changing { History(since, clock(), until).given().firstOrNull { it.at <= until } }

    /** What the pump gave from [since] to [until]; null while its history does not reach that far, or may lack a bolus of it. Throws when that cannot be read. */
    suspend fun given(since: Instant, until: Instant): Given? = changing {
        History(since, clock(), until).takeIf { h -> h.reaches(until) && h.holes.none { it.from <= until } && h.unfinished().none { it.from <= until } }
            ?.let { h -> Given(h.given().filter { it.at <= until }, h.automatic().filter { it.first <= until }) }
    }

    private fun seen(since: Instant) = seenDelivering?.takeIf { (_, e) -> e.by == EndedBy.BOLUS && e.at >= since }?.let { (id, e) -> GivenBolus(id, e.at, over = id == seenOver) }

    /** What Control-IQ gave by itself since [since]: each bolus that began then, with the units it came to. Throws when the pump's history cannot be read. */
    suspend fun automatic(since: Instant): List<Pair<Instant, Double>> = changing { History(since, clock()).automatic() }

    /** When carbs were last logged, by hand or on the watch, since [since], with an amount or without; null for never. Throws when a log cannot be read. */
    suspend fun lastCarbs(since: Instant): Instant? = carbs(since).maxOrNull()

    /** Every time since [since] that carbs were logged for, by hand or on the watch. Throws when a log cannot be read. */
    suspend fun carbs(since: Instant): List<Instant> = changing {
        val now = clock()
        (watchCarbs(since, now) + carbs(since, now).mapNotNull { it.ending }).map { it.at }
    }

    /** Logs [grams] eaten [at] that time, or now, because the running round asked for them, which does not end it. Throws when the carb log fails, with nothing logged. */
    suspend fun logCarbs(grams: Double, at: Instant? = null): Eaten {
        val round = changing { look(); current.value.running } ?: return Eaten.NOT_LOGGED
        carbLog(maxOf(at ?: clock(), round.startedAt), grams, OWN + round.id)
        attempt { look() } // They are logged, whatever becomes of this.
        return if (current.value.rounds.first { it.id == round.id }.ending == null) Eaten.LOGGED else Eaten.ROUND_OVER
    }

    /** Takes the running round's own carbs out of the carb log again. Throws when the carb log fails, with those still in it. */
    suspend fun takeOutCarbs() {
        val round = changing { look(); current.value.running } ?: return
        round.ownCarbs.forEach { takeOut(it.entry) }
        attempt { look() }
    }

    /** [roundId] ran its full course [at] that time. That takes the place of a later ending, until the round is settled. */
    suspend fun finish(roundId: String, at: Instant) = changing {
        current.value.rounds.firstOrNull { it.id == roundId && !it.settled }?.let { ended(it, Ending(EndedBy.FINISHED, at)) }
    }

    /** The wearer ends the running round, or [by] something its kind alone knows of, whatever else can be read. */
    suspend fun end(by: EndedBy = EndedBy.WEARER) {
        attempt { look() }
        changing { current.value.running?.let { ended(it, Ending(by, clock())) } }
    }

    /** Its kind's word on a round that is [Round.settled], with the [readings] it gave. False, with nothing kept, when it is not settled or was judged before. */
    suspend fun judge(roundId: String, verdict: Verdict, readings: List<Reading> = emptyList()): Boolean = changing {
        val open = current.value.rounds.any { it.id == roundId && it.settled && it.verdict == null }
        if (open) add(TuningFile.judged(roundId, clock(), verdict, readings.map { it.copy(roundId = roundId) }))
        open
    }

    /** Keeps a reading that no round gave. */
    suspend fun add(reading: Reading) = changing { add(TuningFile.reading(reading)) }

    /** Has [readings] as the only ones from [source]: worked out afresh from what else is stored, so they are never in the file. */
    suspend fun workedOut(source: ReadingSource, readings: List<Reading>) = changing {
        current.value = current.value.let { record -> record.copy(readings = record.readings.filter { it.source != source } + readings) }
    }

    /** Marks a reading as not counted. It is kept. */
    suspend fun doNotCount(readingId: String) = changing { add(TuningFile.notCounted(readingId, clock())) }

    /** Looks at the rounds now, and whenever something may have ended one, for as long as CommService runs. */
    suspend fun follow() = merge(HarmonicData.writes.map { null }, said.receiveAsFlow()).collect { delivering ->
        attempt { delivering?.let(::delivering); look() }
    }

    /** Every pump message, on the pump thread, after [ControlIqWatch] has had it. */
    fun onPumpMessage(message: Message) {
        when (message) {
            is ControlIQInfoAbstractResponse -> said.trySend(null)
            is CurrentBolusStatusResponse -> {
                val was = delivers
                delivers = message.status == CurrentBolusStatusResponse.CurrentBolusStatus.DELIVERING
                if (was || delivers) said.trySend(Delivering(message, clock()))
            }
        }
    }

    /** One seen before the round started is for the pump's history to tell. */
    private fun delivering(seen: Delivering) {
        if (seen.over) { seenOver = seenDelivering?.first; return }
        // It is being given now, so of the moments its time can be from, the last is the one.
        val began = HarmonicData.pumpClock(context).inSequence(listOf(seen.bolus.timestamp), seen.at).single()?.latest ?: seen.at
        val ending = Ending(by(seen.bolus.bolusSource), minOf(began, seen.at)).also { seenDelivering = seen.bolus.bolusId to it }
        current.value.running?.takeIf { it.bolus != seen.bolus.bolusId && it.startedAt <= seen.at && it.endedBy(ending) }?.let { ended(it, ending) }
    }

    private suspend fun fetched() = attempt { look(fetched = true) }

    /** What fails here is tried again at the next look. */
    private suspend fun attempt(look: () -> Unit) = try {
        changing(look)
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        Timber.e(e, "TuningRounds: the rounds could not be looked at")
    }

    private suspend fun <T> changing(change: () -> T): T = withContext(Dispatchers.IO) { synchronized(this@TuningRounds, change) }

    /**
     * Ends each round that is not settled at the first thing that ended it, by all that can be read now.
     * Once the pump has been [fetched] from, those that need wait for nothing more are settled.
     */
    private fun look(fetched: Boolean = false) {
        val asked = mutableMapOf<Long, Int>()
        for (round in current.value.rounds.filter { !it.settled }) {
            val now = clock()
            // Its answer first: every change and gap up to it is then in what is read next.
            val status = controlIq.status()
            val turnedOn = read("Control-IQ's changes") { turnedOn(round, status) }
            val gaps = read("Control-IQ's gaps") { controlIq.gaps(round.startedAt) }
            val watch = read("the watch's carbs") { watchCarbs(round.since, now) }
            val logged = read("the carb log") { carbs(round.since, now, round.id) }
            val history = read("the pump's history") { History(round.since, now) }

            logged?.mapNotNull { it.own }?.filter { own -> round.ownCarbs.none { it.entry == own.entry } }?.forEach { add(TuningFile.ate(round.id, it)) }
            if (round.ownCarbs.isNotEmpty()) read("the round's own carbs") { ownEntries(round.id) }?.let { kept ->
                round.ownCarbs.filter { it.entry !in kept }.forEach { add(TuningFile.notEaten(round.id, it.entry)) }
            }
            history?.holes?.forEach { asked[it.below] = (inVain[it.below] ?: 0) + 1 }
            val whole = fetched && history != null && history.holes.all { asked.getValue(it.below) >= ENOUGH_ASKS }
            val endings = turnedOn.orEmpty() + watch.orEmpty() + logged.orEmpty().mapNotNull { it.ending } +
                history?.boluses(whole, besides = round.bolus).orEmpty().filter { round.endedBy(it) }
            endings.minByOrNull { it.at }?.let { ended(round, it) }

            val ending = current.value.rounds.first { it.id == round.id }.ending
            if (!whole || ending == null || !history!!.reaches(ending.at) || turnedOn == null || watch == null || logged == null) continue
            // While a gap is open, the pump has yet to say what Control-IQ did in it.
            if (status.state == ControlIqWatch.State.UNKNOWN || status.confirmedAt!! <= ending.at || gaps == null || gaps.any { it.until == null }) continue
            fun within(from: Instant, until: Instant, start: Instant) = Stretch(maxOf(from, start), minOf(until, ending.at))
            add(
                TuningFile.settled(
                    round.id,
                    // After the phone's clock was set back, a gap runs from the later time to the earlier.
                    unconfirmed = gaps.filter { if (it.from > it.until!!) it.until <= ending.at else it.from < ending.at }.map { within(minOf(it.from, it.until!!), maxOf(it.from, it.until), round.startedAt) },
                    missing = (history.holes.map { Stretch(it.from, it.until) } + history.unfinished()).filter { it.from < ending.at && it.until > round.since }.map { within(it.from, it.until, round.since) },
                ),
            )
        }
        if (fetched) inVain = asked

        val status = controlIq.status()
        if (status.state == ControlIqWatch.State.ON) current.value.rounds.filter { it.ending != null && it.controlIqBackOn == null }.forEach { add(TuningFile.backOn(it.id, status.confirmedAt!!)) }
    }

    /** What [read] gives, or null when it fails: the other records are still looked at, and a round is not settled without it. */
    private fun <T> read(what: String, read: () -> T): T? = try {
        read()
    } catch (e: Exception) {
        Timber.e(e, "TuningRounds: %s could not be read", what)
        null
    }

    /** Control-IQ turned on after [round] started. If it runs while the pump says on, that ended it, whatever the times are: the phone's clock can have been set back. */
    private fun turnedOn(round: Round, status: ControlIqWatch.Status): List<Ending> {
        val now = status.confirmedAt.takeIf { status.state == ControlIqWatch.State.ON && round.ending == null }
        return (controlIq.recorded().filter { it.on && it.at >= round.startedAt }.map { it.at } + listOfNotNull(now))
            .map { Ending(EndedBy.CONTROL_IQ_ON, it) }
    }

    /** A bolus Control-IQ began before it was off is none of the round's: nobody but Control-IQ gave it. */
    private fun Round.endedBy(bolus: Ending) = bolus.by != EndedBy.AUTOMATIC_BOLUS || bolus.at >= startedAt

    /** What ended it before it had started, or by a clock that was set back, ended it as it started. */
    private fun ended(round: Round, ending: Ending) {
        val at = maxOf(ending.at, round.startedAt)
        if (round.ending == null || at < round.ending.at) add(TuningFile.ended(round.id, ending.copy(at = at)))
    }

    private fun add(line: JSONObject) { current.value = file.append(current.value, line) }

    /** An entry in a carb log: the round's [own], or one that ends it. */
    private class Logged(val own: OwnCarbs?, val ending: Ending?)

    /** Both carb logs keep whole seconds. */
    private fun during(since: Instant, now: Instant) = since.truncatedTo(ChronoUnit.SECONDS)..now

    /** What the watch logged as eaten from [since] on. Its entries stay in the bolus request log. */
    private fun watchCarbs(since: Instant, now: Instant): List<Ending> =
        (HarmonicBolus.requests(context) ?: error("no request log")).loggedCarbs().map { Instant.ofEpochSecond(it.time) }
            .filter { it in during(since, now) }.map { Ending(EndedBy.CARBS, maxOf(it, since)) }

    /** The entries of the engine's carb log that [roundId] asked for, whatever their times. */
    private fun ownEntries(roundId: String): Set<Long> = SQLiteDatabase.openDatabase(HarmonicData.storeFile(context).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        db.rawQuery("select id from carb_entries where note = ?", arrayOf(OWN + roundId)).use { c -> buildSet { while (c.moveToNext()) add(c.getLong(0)) } }
    }

    /** What the engine's carb log has as eaten from [since] on, those [roundId] asked for as its own. */
    private fun carbs(since: Instant, now: Instant, roundId: String? = null): List<Logged> {
        val store = HarmonicData.storeFile(context)
        if (!store.exists()) return emptyList()
        val pumpClock = HarmonicData.pumpClock(context)
        val from = LocalDateTime.ofInstant(since - ANY_ZONE, ZoneOffset.UTC).format(STORE_TIME)
        return SQLiteDatabase.openDatabase(store.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("select id, t, grams, source, note from carb_entries where t >= ?", arrayOf(from)).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        // The store has only the phone's wall clock, which can have read one time twice.
                        val wall = LocalDateTime.parse(c.getString(1), STORE_TIME)
                        val at = pumpClock.phoneRead(wall, now).ifEmpty { setOf(wall.atZone(pumpClock.zone).toInstant()) }
                            .filter { it in during(since, now) }.minOrNull() ?: continue
                        val own = roundId != null && c.getString(4) == OWN + roundId
                        add(
                            if (own) Logged(OwnCarbs(c.getLong(0), at, c.getDouble(2)), null)
                            else Logged(null, Ending(if (c.getString(3) == LOW_PROMPT) EndedBy.RESCUE_CARBS else EndedBy.CARBS, maxOf(at, since))),
                        )
                    }
                }
            }
        }
    }

    /** Records the phone lacks: those just [below] a record it has, from some time in this stretch. */
    private class Hole(val below: Long, val from: Instant, val until: Instant)

    /**
     * The connected pump's history as the phone has it, for a round watched since [from], or no more of it than tells of the time up to [until]. Its basal
     * records, one every five minutes, date the boluses between them and say how far it reaches.
     */
    private inner class History(private val from: Instant, now: Instant, private val until: Instant? = null) {
        private inner class Record(val item: HistoryLogItem, val date: PumpClock.Dated) {
            val bolus = if (item.typeId == BOLUS) runCatching { item.parse() }.getOrNull() as? BolusDeliveryHistoryLog else null
            val unreadable = item.typeId == BOLUS && bolus == null
        }

        private val records: List<Record>

        /** Every hole from the last record before the round to the newest, which may hold a bolus of the round. A bolus's record that cannot be read is one. */
        val holes: List<Hole>

        init {
            val dao = HistoryLogDatabase.getDatabase(context).historyLogDao()
            val pump = Prefs(context).currentPumpSid()
            val items = items(BOLUS, BASAL)
            val pumpClock = HarmonicData.pumpClock(context)
            val (unreadable, readable) = items.zip(pumpClock.inSequence(items.map { it.pumpTimeSec }, now)) { item, date ->
                Record(item, date ?: pumpClock.instant(item.pumpTimeSec).let { PumpClock.Dated(it, it) })
            }.partition { it.unreadable }
            records = readable
            holes = if (records.isEmpty()) emptyList() else {
                val before = records.indexOfFirst { it.date.latest > from }.let { if (it < 0) records.lastIndex else it - 1 }
                val first = records[maxOf(before, 0)]
                val last = records.last().item.seqId
                listOfNotNull(Hole(first.item.seqId, from, first.date.at).takeIf { before < 0 }) +
                    getMissingIds(dao.getAllIds(pump, first.item.seqId, last) - unreadable.map { it.item.seqId }.toSet(), first.item.seqId, last).map { missing ->
                        val above = records.first { it.item.seqId > missing.last }
                        Hole(missing.last + 1, records.last { it.item.seqId < missing.first }.date.at, above.date.latest)
                    }
            }
        }

        private fun items(vararg types: Int): List<HistoryLogItem> {
            val dao = HistoryLogDatabase.getDatabase(context).historyLogDao()
            val pump = Prefs(context).currentPumpSid()
            fun pumpTime(at: Instant) = at.epochSecond - Dates.JANUARY_1_2008_UNIX_EPOCH
            val since = pumpTime(from - ANY_ZONE)
            return runBlocking { (if (until == null) dao.getItemsForTypesSince(pump, types.toList(), since) else dao.getItemsForTypesBetween(pump, types.toList(), since, pumpTime(until + ANY_ZONE))).first() }
        }

        /**
         * The boluses of the round, by when each began: the pump records that, and again what it gave once
         * it is over. When the history is [whole], one that may be from the round counts as from its start:
         * a changed pump clock can leave that open. The round's own bolus, [besides], is not one.
         */
        fun boluses(whole: Boolean, besides: Int? = null): List<Ending> = records.mapIndexedNotNull { i, record ->
            val bolus = record.bolus?.takeIf { it.deliveredTotal > 0 && it.bolusID != besides } ?: return@mapIndexedNotNull null
            if (record.date.at < from && !(whole && record.date.latest >= from)) return@mapIndexedNotNull null
            val began = records.subList(0, i).lastOrNull { it.bolus?.bolusID == bolus.bolusID && it.bolus.bolusDeliveryStatusId == STARTED } ?: record
            Ending(by(bolus.bolusSource), maxOf(began.date.at, from))
        }

        /** The boluses he gave, each once, with what the pump recorded as they were asked for and once they were over. */
        fun given(): List<GivenBolus> {
            val more = items(REQUESTED, COMPLETED).mapNotNull { runCatching { it.parse() }.getOrNull() }
            val grams = more.filterIsInstance<BolusRequestedMsg1HistoryLog>().associate { it.bolusId to it.carbAmount }
            val over = more.filterIsInstance<BolusCompletedHistoryLog>().associateBy { it.bolusId }
            return records.filter { it.bolus != null }.groupBy { it.bolus!!.bolusID }.mapNotNull { (id, all) ->
                val began = all.first()
                if (began.date.at < from || by(began.bolus!!.bolusSource) != EndedBy.BOLUS) return@mapNotNull null
                GivenBolus(id, began.date.at, grams[id], over[id]?.insulinRequested?.toDouble(), over[id]?.insulinDelivered?.toDouble(), all.any { it.bolus!!.requestedLater > 0 }, over = id in over || all.any { it.bolus!!.bolusDeliveryStatusId != STARTED })
            }
        }

        /** Those Control-IQ gave, by when each began, with its units. */
        fun automatic(): List<Pair<Instant, Double>> = records.filter { it.bolus != null }.groupBy { it.bolus!!.bolusID }.values
            .filter { all -> all.first().date.at >= from && by(all.first().bolus!!.bolusSource) == EndedBy.AUTOMATIC_BOLUS }
            .map { all -> all.first().date.at to all.maxOf { it.bolus!!.deliveredTotal } / 1000.0 }

        /** For each bolus begun with no record that it is over, from then until the next bolus: some of it may have been given. */
        fun unfinished(): List<Stretch> {
            val boluses = records.filter { it.bolus != null }
            return boluses.zipWithNext().withIndex()
                .filter { (i, two) -> two.first.bolus!!.bolusDeliveryStatusId == STARTED && boluses.drop(i + 1).none { it.bolus!!.bolusID == two.first.bolus!!.bolusID } }
                .map { (_, two) -> Stretch(two.first.date.at, two.second.date.latest) }
        }

        /** Whether it has a record from [ending] or later, and every bolus begun by then is over. */
        fun reaches(ending: Instant): Boolean {
            val newest = records.lastOrNull { it.bolus != null }
            val underWay = newest?.bolus?.bolusDeliveryStatusId == STARTED && newest.date.at <= ending
            return !underWay && records.any { it.date.at >= ending }
        }
    }

    private fun by(source: BolusSource?) = if (source == BolusSource.CONTROL_IQ_AUTO_BOLUS) EndedBy.AUTOMATIC_BOLUS else EndedBy.BOLUS

    companion object {
        /** The note on a carb entry a round asked for, before the round's id. Its source stays the engine's "manual". */
        private const val OWN = CarbEntry.ROUND_NOTE

        /** The engine's source for carbs logged in answer to a low. */
        private const val LOW_PROMPT = "low-prompt"

        /** pumpX2's and the pump's type ids. */
        private const val BOLUS = 280
        private const val BASAL = 279
        /** The first of the pump's records of a bolus as it is asked for, which has its carbs; and the one of what became of it. */
        private const val REQUESTED = 64
        private const val COMPLETED = 20

        /** Units: the pump gives hundredths, so less than this is none of a bolus left out. */
        private const val ROUNDED = 0.015

        /** The status in a bolus's first record. */
        private const val STARTED = 1

        /** Fetches come about every five minutes, and each has waited for its own answers. */
        private const val ENOUGH_ASKS = 3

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
                takeOut = { entry -> HarmonicData.takeOutCarbs(app, entry) },
                clock = Instant::now,
            )
        }.also { instance = it }

        /** A fetch has asked the pump for every record the phone lacked, and was not cut off. */
        suspend fun historyStored() { instance?.fetched() }
    }
}
