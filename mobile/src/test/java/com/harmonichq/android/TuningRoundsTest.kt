package com.harmonichq.android

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.android.EndedBy.AUTOMATIC_BOLUS
import com.harmonichq.android.EndedBy.BOLUS
import com.harmonichq.android.EndedBy.CARBS
import com.harmonichq.android.EndedBy.CONTROL_IQ_ON
import com.harmonichq.android.EndedBy.RESCUE_CARBS
import com.harmonichq.android.EndedBy.WEARER
import com.harmonichq.android.RoundKind.CARB_RISE_TEST
import com.harmonichq.android.RoundKind.OVERNIGHT_BASAL
import com.harmonichq.android.TuningRounds.Start
import com.harmonichq.bolus.HarmonicBolus
import com.harmonichq.data.HarmonicData
import com.harmonichq.history.BadHistory
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import com.jwoglom.controlx2.db.historylog.itemLruCache
import com.jwoglom.controlx2.util.HistoryLogFetcher
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog.BolusSource
import com.jwoglom.pumpx2.pump.messages.response.historyLog.ControlIQPcmChangeHistoryLog
import io.mockk.mockk
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Tuning rounds over the phone's own stores and a made-up pump: its answers, and the history the app's
 * fetcher finds. Only the engine's write of a carb entry is stood in for, by the row it writes.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class TuningRoundsTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()

    /** Real time, which the watch's carbs are checked against; the round began four hours before. */
    private val present = Instant.ofEpochSecond(Instant.now().epochSecond)
    private var now = present - Duration.ofHours(4)
    private var connected = true
    private var seq = 100L

    /** What the phone's clock lost while the time since it started did not. */
    private var clockSetBack = Duration.ZERO

    /** Done at each look at the rounds' clock. */
    private var asClockIsRead: () -> Unit = {}

    private lateinit var controlIq: ControlIqWatch
    private lateinit var rounds: TuningRounds

    @Before
    fun setUp() {
        mockk<Runnable>() // before the first database: the tests after this could not attach mockk to this JVM
        StoreOnAndroid.use()
        BadHistory.newProcess()
        itemLruCache.evictAll() // read records, kept by number from one test to the next
        field(HarmonicData::class.java, "pumpClock").set(HarmonicData, null)
        Prefs(app).setCurrentPumpSid(SID)
        SQLiteDatabase.openOrCreateDatabase(HarmonicData.storeFile(app), null).use {
            it.execSQL("create table carb_entries (id integer primary key, t text not null, grams real, certainty text not null, source text not null, note text, created_at text not null)")
        }
        newProcess()
        answers(on = false)
        pumpRanBasal(now - Duration.ofMinutes(5))
    }

    @After
    fun tearDown() {
        BadHistory.newProcess()
        field(TuningRounds::class.java, "instance").set(null, null)
    }

    private fun field(of: Class<*>, name: String) = of.getDeclaredField(name).apply { isAccessible = true }

    /** As the app has them after each start. */
    private fun newProcess() {
        controlIq = ControlIqWatch(ControlIqWatch.file(app), { connected }, { now }, { Duration.between(present - Duration.ofDays(3), now) + clockSetBack }, { HarmonicData.pumpClock(app) }, {})
        rounds = TuningRounds(app, controlIq, { at, grams, note -> asCarbsAreLogged(); log(at, grams, note) }, { store("delete from carb_entries where id = ?", it) }, { asClockIsRead(); now })
        field(TuningRounds::class.java, "instance").set(null, rounds)
    }

    /** What happens as the round's own carbs are being logged. */
    private var asCarbsAreLogged: () -> Unit = {}

    private fun log(at: Instant, grams: Double?, note: String?, source: String = "manual") =
        store("insert into carb_entries (t, grams, certainty, source, note, created_at) values (?, ?, 'exact', ?, ?, '')", wall(at), grams, source, note)

    private fun store(sql: String, vararg values: Any?) =
        SQLiteDatabase.openDatabase(HarmonicData.storeFile(app).path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL(sql, values) }

    private fun wall(at: Instant) = LocalDateTime.ofInstant(at, ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
    private fun pumpTime(at: Instant) = LocalDateTime.ofInstant(at, ZoneId.systemDefault()).toEpochSecond(ZoneOffset.UTC) - 1199145600L

    private fun later(minutes: Long) { now += Duration.ofMinutes(minutes) }

    private fun answers(on: Boolean) {
        HarmonicData.pumpClockRead(app, pumpTime(now), now)
        ControlIQInfoV2Response(on, 150, 1, 40, 0, 0, 0, 0, 0, 0, 0, 0).let { controlIq.onPumpMessage(it); rounds.onPumpMessage(it) }
    }

    private fun bolusStatus(status: Int, source: BolusSource = BolusSource.GUI) =
        rounds.onPumpMessage(CurrentBolusStatusResponse(status, 7, pumpTime(now), 1_000, source.id(), 1))

    private fun keep(item: HistoryLogItem) = runBlocking { HistoryLogDatabase.getDatabase(app).historyLogDao().insert(item) }

    private fun item(type: Int, at: Instant, cargo: ByteArray) =
        HistoryLogItem(seq, SID, type, cargo, pumpTime(at), LocalDateTime.now(), LocalDateTime.now()).also { seq++ }

    /** The pump's record of bolus [id] once it is over. */
    private fun pumpGave(at: Instant, milliunits: Int = 1_000, source: BolusSource = BolusSource.GUI, id: Int = 7) = bolusRecord(at, id, 0, milliunits, source)

    /** The one it writes as the bolus starts. */
    private fun pumpBeganBolus(at: Instant, id: Int = 7) = bolusRecord(at, id, 1, 0, BolusSource.GUI)

    private fun bolusRecord(at: Instant, id: Int, status: Int, milliunits: Int, source: BolusSource) = ranTo(at).also { keep(
        item(280, at, BolusDeliveryHistoryLog(pumpTime(at), seq, id, status, setOf(BolusDeliveryHistoryLog.BolusType.CORRECTION), source, 0, 1_000, 0, 0, 0, milliunits).cargo),
    ) }

    /** What the pump recorded as number [number], which the phone gets only now. */
    private fun late(number: Long, record: () -> Unit) {
        val next = seq to lastBasal
        seq = number
        lastBasal = Instant.MAX
        record()
        seq = next.first
        lastBasal = next.second
    }

    private var lastBasal: Instant? = null

    /** The pump writes one every five minutes, with the phone there or not. */
    private fun ranTo(at: Instant) {
        while (lastBasal?.let { it != Instant.MAX && it + Duration.ofMinutes(5) < at } == true) basalRecord(lastBasal!! + Duration.ofMinutes(5))
    }

    private fun pumpRanBasal(at: Instant) { ranTo(at); basalRecord(at) }

    private fun basalRecord(at: Instant) = ByteArray(26).let { b ->
        lastBasal = at
        fun put(i: Int, v: Long, n: Int) = repeat(n) { b[i + it] = (v shr (8 * it)).toByte() }
        put(0, 279, 2); put(2, pumpTime(at), 4); put(6, seq, 4); put(14, 1000, 2); put(16, 1000, 2)
        keep(item(279, at, b))
    }

    /** The pump's record of a new control mode: from the open loop (1) to the closed one (3). */
    private fun pumpClosedTheLoop(at: Instant) = ranTo(at).also { keep(item(230, at, ControlIQPcmChangeHistoryLog(pumpTime(at), seq, 3, 1, 0, 0, 0, 0, 0).cargo)) }

    /** The app's fetcher asks the pump for what the phone lacks, and gets nothing more than is stored. */
    private fun fetch() = runBlocking(Dispatchers.IO) {
        val fetcher = HistoryLogFetcher(
            HistoryLogRepo(HistoryLogDatabase.getDatabase(app).historyLogDao()), SID, commandSender = { _, _ -> },
            requestDelayMs = 1, pollIntervalMs = 1, fetchGroupTimeoutMs = 2, controlIq = controlIq,
        )
        coroutineScope { fetcher.onStatusResponse(HistoryLogStatusResponse(seq - 100, 100, seq - 1), this) }
    }

    private fun start(kind: RoundKind = CARB_RISE_TEST) = runBlocking { (rounds.start(kind) as Start.Started).round }
    private val round get() = rounds.record.value.rounds.last()

    /** What CommService does all along, once. */
    private fun follow() = following {}

    /** The same while the pump [says] something. */
    private fun following(says: () -> Unit) = runBlocking {
        val before = rounds.record.value
        val following = launch(Dispatchers.IO) { rounds.follow() }
        says()
        runCatching { withTimeout(300) { rounds.record.first { it != before } } }
        following.cancel()
    }

    private fun endedAt(by: EndedBy, at: Instant) {
        assertEquals(Ending(by, at), round.ending)
        assertNull(rounds.record.value.running)
        val asKept = rounds.record.value
        newProcess()
        assertEquals("the same after a restart", asKept, rounds.record.value)
    }

    // Starting

    @Test
    fun `one round runs at a time, only with Control-IQ known to be off`() = runBlocking {
        connected = false
        assertEquals(Start.Refused.CONTROL_IQ_UNKNOWN, rounds.start(OVERNIGHT_BASAL))
        connected = true
        answers(on = true)
        assertEquals(Start.Refused.CONTROL_IQ_ON, rounds.start(OVERNIGHT_BASAL))
        later(1); answers(on = false)
        assertEquals(emptyList<Round>(), rounds.record.value.rounds)
        val started = (rounds.start(OVERNIGHT_BASAL) as Start.Started).round
        assertEquals(started, rounds.record.value.running)
        assertEquals(now to OVERNIGHT_BASAL, started.startedAt to started.kind)
        assertEquals(Start.Refused.ALREADY_RUNNING, rounds.start(CARB_RISE_TEST))
        rounds.end()
        later(1)
        assertTrue(rounds.start(CARB_RISE_TEST) is Start.Started)
        assertEquals(2, rounds.record.value.rounds.size)
    }

    // Its own carbs, and an end of its own

    @Test
    fun `its own carbs can be logged at an earlier time, and taken out again`() = runBlocking {
        start()
        later(20)
        val eaten = now
        later(10)
        assertEquals(TuningRounds.Eaten.LOGGED, rounds.logCarbs(15.0, eaten))
        assertEquals(listOf(eaten to 15.0), round.ownCarbs.map { it.at to it.grams })
        rounds.takeOutCarbs()
        follow()
        assertEquals(emptyList<OwnCarbs>(), round.ownCarbs)
        assertNull(round.ending)
        val asKept = rounds.record.value
        newProcess()
        assertEquals("the same after a restart", asKept, rounds.record.value)
    }

    @Test
    fun `one that ran its course ends then, also when something came after`() {
        start()
        later(90)
        val over = now
        later(5); answers(on = true); follow()
        assertEquals(CONTROL_IQ_ON, round.ending?.by)
        runBlocking { rounds.finish(round.id, over) }
        endedAt(EndedBy.FINISHED, over)
        runBlocking { rounds.finish(round.id, now) }
        endedAt(EndedBy.FINISHED, over)
    }

    @Test
    fun `carbs from before Control-IQ went off end it as it starts, when he had been told they would`() {
        val told = now
        later(3); log(now, 12.0, null)
        assertEquals(Ending(CARBS, now), runBlocking { rounds.firstSince(told) })
        assertNull(runBlocking { rounds.firstSince(now + Duration.ofMinutes(1)) })
        later(5); answers(on = false)
        runBlocking { rounds.start(CARB_RISE_TEST, since = told) }
        follow()
        endedAt(CARBS, round.startedAt)
        assertEquals(told, round.since)
    }

    // What ends one while the app watches

    @Test
    fun `a bolus being delivered ends it at once`() {
        start()
        later(20)
        bolusStatus(2) // being set up on the pump: nothing given yet
        bolusStatus(0)
        assertEquals("not yet", round, rounds.record.value.running)
        following { bolusStatus(1) }
        endedAt(BOLUS, now)
    }

    @Test
    fun `one that starts with its own bolus is ended by the next, and its record keeps both numbers`() = runBlocking {
        answers(on = false); pumpRanBasal(now)
        val since = now
        later(40)
        pumpBeganBolus(now, id = 7); pumpGave(now + Duration.ofMinutes(1), id = 7)
        later(2)
        val own = rounds.boluses(since).single()
        val started = (rounds.start(RoundKind.CARB_RATIO, since, own, grams = 20) as Start.Started).round
        assertEquals(listOf(since + Duration.ofMinutes(40), since, 7, 20), listOf(started.startedAt, started.since, started.bolus, started.grams))
        assertEquals("one at a time", Start.Refused.ALREADY_RUNNING, rounds.start(RoundKind.CARB_RATIO, since, own, grams = 20))
        following { bolusStatus(1) }
        assertEquals("the same one, still seen", started, rounds.record.value.running)
        later(20)
        pumpGave(now, id = 8)
        follow()
        endedAt(BOLUS, now)
    }

    @Test
    fun `an automatic bolus is named as one`() {
        start()
        later(20)
        following { bolusStatus(1, BolusSource.CONTROL_IQ_AUTO_BOLUS) }
        endedAt(AUTOMATIC_BOLUS, now)
    }

    @Test
    fun `carbs in the carb log end it when they were eaten`() {
        start()
        later(20); log(now, 12.0, null)
        val eaten = now
        later(2); follow()
        endedAt(CARBS, eaten)
    }

    @Test
    fun `carbs of an unknown amount end it too`() {
        start()
        later(20); log(now, null, "round:another")
        follow()
        endedAt(CARBS, now)
    }

    @Test
    fun `rescue carbs, logged later in answer to a low, end it at the low`() {
        start()
        later(20)
        val low = now
        later(60); log(low, 8.0, null, source = "low-prompt")
        follow()
        endedAt(RESCUE_CARBS, low)
    }

    @Test
    fun `carbs logged on the watch end it`() {
        start()
        now = present
        runBlocking { HarmonicBolus.requests(app)!!.logCarbs("watch-1", Instant.now().epochSecond, 15) }
        now = Instant.now() + Duration.ofSeconds(1)
        answers(on = false)
        follow()
        assertEquals(CARBS, round.ending?.by)
        assertTrue(Duration.between(present, round.ending!!.at).abs() < Duration.ofMinutes(2))
    }

    @Test
    fun `carbs from the watch, put in the carb log later, change no round`() {
        start()
        now = present
        val requests = HarmonicBolus.requests(app)!!
        val eaten = Instant.ofEpochSecond(Instant.now().epochSecond)
        runBlocking { requests.logCarbs("watch-1", eaten.epochSecond, 15) }
        now = Instant.now() + Duration.ofSeconds(1)
        answers(on = false)
        follow()
        val ended = rounds.record.value
        assertEquals(CARBS, round.ending?.by)
        val before = runBlocking { rounds.carbs(eaten - Duration.ofHours(1)) }
        assertEquals(listOf(eaten), before)
        log(eaten, 15.0, null)
        log(eaten - Duration.ofDays(4), 20.0, null)
        store("create table watch_carbs (request text primary key)")
        store("insert into watch_carbs (request) values ('watch-1')")
        follow()
        assertEquals(ended, rounds.record.value)
        assertEquals(before, runBlocking { rounds.carbs(eaten - Duration.ofHours(1)) })
        store("delete from carb_entries")
        assertEquals("taken out on Day", emptyList<Instant>(), runBlocking { rounds.carbs(eaten - Duration.ofHours(1)) })
        later(5); start()
        follow()
        assertNotNull("one begun since goes on", rounds.record.value.running)
    }

    @Test
    fun `carbs eaten before it, or not eaten yet, do not end it`() {
        later(10); start()
        log(now - Duration.ofMinutes(5), 20.0, null)
        log(now + Duration.ofMinutes(30), 20.0, null)
        later(5); follow()
        assertEquals(round, rounds.record.value.running)
    }

    @Test
    fun `Control-IQ back on ends it`() {
        start()
        later(5); answers(on = false); follow()
        assertEquals(round, rounds.record.value.running)
        later(5); answers(on = true); follow()
        endedAt(CONTROL_IQ_ON, now)
    }

    @Test
    fun `Control-IQ found on ends it also when that could not be recorded`() {
        start()
        later(5)
        val record = ControlIqWatch.file(app)
        val kept = record.readText()
        record.delete(); record.mkdirs()
        answers(on = true); follow()
        assertEquals(Ending(CONTROL_IQ_ON, now), round.ending)
        record.delete(); record.writeText(kept)
    }

    @Test
    fun `the wearer ends it`() {
        start()
        later(5); runBlocking { rounds.end() }
        endedAt(WEARER, now)
        later(5); runBlocking { rounds.end() }
        assertEquals("nothing runs", 1, rounds.record.value.rounds.size)
    }

    @Test
    fun `not knowing whether Control-IQ is on does not end it`() {
        start()
        connected = false
        later(120); follow()
        assertEquals(round, rounds.record.value.running)
    }

    @Test
    fun `it follows on its own, from the pump's next answer`() = runBlocking {
        start()
        later(5)
        val following = launch(Dispatchers.IO, CoroutineStart.UNDISPATCHED) { rounds.follow() }
        log(now, 12.0, null)
        withTimeout(10_000) { while (rounds.record.value.running != null) { answers(on = false); kotlinx.coroutines.delay(20) } }
        following.cancel()
        assertEquals(CARBS, round.ending?.by)
    }

    // The round's own carbs

    @Test
    fun `carbs it asked for do not end it, and are kept with it`() = runBlocking {
        assertEquals("none runs", TuningRounds.Eaten.NOT_LOGGED, rounds.logCarbs(15.0))
        start()
        later(30)
        assertEquals(TuningRounds.Eaten.LOGGED, rounds.logCarbs(15.0))
        val eaten = now
        assertEquals(listOf(15.0 to eaten), round.ownCarbs.map { it.grams to it.at })
        newProcess()
        later(30); follow()
        assertEquals("kept once", 1, round.ownCarbs.size)
        assertEquals(round, rounds.record.value.running)
        log(now, 10.0, null); follow()
        endedAt(CARBS, now)
    }

    @Test
    fun `carbs it asked for are its own also when the app ended before writing that down`() {
        val id = start().id
        later(30); log(now, 15.0, "round:$id")
        newProcess()
        later(5); follow()
        assertEquals(15.0, round.ownCarbs.single().grams, 0.0)
        assertEquals(round, rounds.record.value.running)
    }

    // While the app was not running

    @Test
    fun `after a restart with nothing missed it goes on`() {
        val started = start()
        later(5); pumpRanBasal(now)
        newProcess()
        later(5); answers(on = false); fetch(); follow()
        assertEquals(started, rounds.record.value.running)
    }

    @Test
    fun `a bolus missed ends it when the pump gave it`() {
        pumpRanBasal(now - Duration.ofMinutes(5))
        pumpGave(now - Duration.ofMinutes(3)) // before it
        start()
        later(5); pumpGave(now, milliunits = 0) // canceled before any went in
        later(25); pumpGave(now, source = BolusSource.CONTROL_IQ_AUTO_BOLUS)
        val given = now
        later(10); pumpGave(now)
        later(5); pumpRanBasal(now)
        newProcess()
        later(1); answers(on = false); fetch()
        endedAt(AUTOMATIC_BOLUS, given)
        assertTrue(round.settled)
    }

    @Test
    fun `the first of several things missed is what ended it, in whatever order they are learned`() {
        start()
        later(20)
        val bolus = now
        later(20); log(now, 10.0, null)
        val carbs = now
        newProcess()
        later(60); answers(on = true)
        follow()
        endedAt(CARBS, carbs) // the pump's history has not come yet
        assertFalse(round.settled)
        assertFalse("nothing is judged on it", runBlocking { rounds.judge(round.id, Verdict.Counted) })

        pumpGave(bolus); pumpRanBasal(now); answers(on = true)
        fetch()
        endedAt(BOLUS, bolus)
        assertTrue(round.settled)
    }

    @Test
    fun `Control-IQ turned on while the app was away ends it, with the time not confirmed`() {
        start()
        val off = now
        connected = false
        later(120)
        connected = true
        newProcess()
        answers(on = true)
        val on = now
        later(5); answers(on = true); pumpRanBasal(now); fetch()
        endedAt(CONTROL_IQ_ON, on)
        assertEquals(listOf(Stretch(off, on)), round.unconfirmed)
    }

    @Test
    fun `Control-IQ on and off again while the app was away is only a time not confirmed, until the pump's history shows it`() {
        start()
        later(5); answers(on = false)
        val lastHeard = now
        later(60)
        val closedLoop = now
        later(60)
        newProcess()
        answers(on = false); follow()
        assertEquals("it does not end it", round, rounds.record.value.running)
        later(5); answers(on = false); runBlocking { rounds.end() }
        assertEquals(WEARER, round.ending?.by)

        pumpClosedTheLoop(closedLoop); later(5); answers(on = false); pumpRanBasal(now); fetch()
        endedAt(CONTROL_IQ_ON, closedLoop)
        assertEquals(listOf(Stretch(lastHeard, closedLoop)), round.unconfirmed)
    }

    @Test
    fun `a time not confirmed is kept with a round that goes on after it`() {
        start()
        later(5); answers(on = false)
        val lastHeard = now
        later(60); answers(on = false)
        val back = now
        later(5); answers(on = false); runBlocking { rounds.end() }
        val wearer = now
        later(5); pumpRanBasal(now)
        connected = false
        later(20); fetch()
        assertFalse("the pump has not said what Control-IQ did since", round.settled)
        connected = true; answers(on = false); fetch()
        endedAt(WEARER, wearer)
        assertEquals("the one from its end on is not in it", listOf(Stretch(lastHeard, back)), round.unconfirmed)
    }

    // Settling

    @Test
    fun `it settles only once the whole of the pump's history reaches its end`() {
        start()
        later(3); pumpRanBasal(now)
        later(2); answers(on = false); runBlocking { rounds.end() }
        fetch()
        assertFalse("the newest record is older", round.settled)
        answers(on = false); fetch()
        assertFalse("the newest record is older", round.settled)

        later(3); seq++; pumpRanBasal(now); answers(on = false) // a record between is missing
        fetch()
        assertFalse(round.settled)

        val missing = seq - 2
        keep(HistoryLogItem(missing, SID, 3, ByteArray(26), pumpTime(now), LocalDateTime.now(), LocalDateTime.now()))
        fetch()
        assertTrue(round.settled)
        assertEquals(emptyList<Stretch>(), round.unconfirmed)
        val asKept = rounds.record.value
        newProcess()
        assertEquals(asKept, rounds.record.value)
    }

    private fun settledRound(): Round {
        start()
        later(90); runBlocking { rounds.end() }
        later(5); answers(on = false); pumpRanBasal(now); fetch()
        return round
    }

    // Verdicts and readings

    private fun reading(source: ReadingSource, setting: TuningSetting = TuningSetting.CORRECTION_FACTOR, value: Double = 4.5) =
        Reading(source, setting, value, ReadingUnit.MGDL_PER_GRAM, 0.5, Instant.ofEpochSecond(now.epochSecond))

    @Test
    fun `its kind judges it once, with its readings`() = runBlocking {
        val ended = settledRound()
        assertNull(ended.verdict)
        val found = reading(ReadingSource.CARB_RISE_TEST)
        assertTrue(rounds.judge(ended.id, Verdict.Counted, listOf(found)))
        assertFalse(rounds.judge(ended.id, Verdict.Spoiled(SpoiledBy.CARBS_NOT_LOGGED), listOf(found)))
        newProcess()
        assertEquals(Verdict.Counted, round.verdict)
        assertEquals(listOf(found.copy(roundId = ended.id)), rounds.record.value.readings)

        later(5); answers(on = false)
        val spoiled = settledRound()
        assertTrue(rounds.judge(spoiled.id, Verdict.Spoiled(SpoiledBy.ENDED_TOO_SOON)))
        newProcess()
        assertEquals(listOf(Verdict.Counted, Verdict.Spoiled(SpoiledBy.ENDED_TOO_SOON)), rounds.record.value.rounds.map { it.verdict })
        assertEquals(Ending(WEARER, spoiled.ending!!.at), round.ending)
    }

    @Test
    fun `readings are listed by setting and by source, and kept when they no longer count`() = runBlocking {
        val rise = reading(ReadingSource.CARB_RISE_TEST)
        val followUp = reading(ReadingSource.FOLLOW_UP_CORRECTION)
        val basal = reading(ReadingSource.OVERNIGHT_BASAL_ROUND, TuningSetting.OVERNIGHT_BASAL)
        listOf(rise, followUp, basal).forEach { rounds.add(it) }
        rounds.doNotCount(rise.id)
        repeat(2) {
            val record = rounds.record.value
            assertEquals(listOf(rise.copy(counted = false), followUp, basal), record.readings())
            assertEquals(listOf(rise.copy(counted = false), followUp), record.readings(TuningSetting.CORRECTION_FACTOR))
            assertEquals(listOf(basal), record.readings(source = ReadingSource.OVERNIGHT_BASAL_ROUND))
            assertEquals(emptyList<Reading>(), record.readings(TuningSetting.CARB_RATIO, ReadingSource.CARB_RISE_TEST))
            newProcess()
        }
    }

    // The file

    @Test
    fun `a line that is cut off or cannot be read costs only itself`() {
        val started = start()
        val file = TuningRounds.file(app)
        file.appendText("not a line\n{\"kind\":\"started\",\"id\":\"x\",\"round\":\"NO_SUCH_KIND\",\"t\":1}\n{\"kind\":\"ended\",\"id\":\"${started.id}\",\"by\":\"WEA")
        newProcess()
        assertEquals("it still runs", started, rounds.record.value.running)
        answers(on = false)
        later(5); runBlocking { rounds.end() }
        endedAt(WEARER, now)
        assertEquals(1, rounds.record.value.rounds.size)
    }

    @Test
    fun `a round that could not be written has not started`() {
        val folder = TuningRounds.file(app).parentFile!!.apply { deleteRecursively(); writeText("") }
        assertTrue(runCatching { start() }.isFailure)
        assertNull(rounds.record.value.running)
        folder.delete()
        assertEquals(start(), rounds.record.value.running)
    }

    // The review of 7b6429d1

    @Test
    fun `a hole in the pump's history holds it open, however old, until the pump has failed to fill it three times`() {
        for (arrives in listOf(true, false)) {
            answers(on = false)
            val started = start().startedAt
            later(20); pumpRanBasal(now)
            val before = now
            later(5)
            val given = now
            val lost = seq++
            later(5); pumpRanBasal(now)
            val after = given // the first record that came then
            later(13 * 60); pumpRanBasal(now); answers(on = false)
            later(1); runBlocking { rounds.end() }
            val wearer = now
            later(5); pumpRanBasal(now); answers(on = false)
            fetch(); fetch()
            assertFalse(round.settled)
            if (arrives) late(lost) { pumpGave(given) }
            fetch()
            assertTrue(round.settled)
            assertEquals(if (arrives) Ending(BOLUS, given) else Ending(WEARER, wearer), round.ending)
            assertEquals(if (arrives) emptyList() else listOf(Stretch(before, after)), round.missing)
            assertTrue(started < before)
            later(60)
        }
    }

    @Test
    fun `records missing from before the round's start on hold it open too`() {
        runBlocking { HistoryLogDatabase.getDatabase(app).historyLogDao().deleteAll() }
        lastBasal = null
        val started = start().startedAt
        later(5); pumpRanBasal(now)
        val first = now
        later(5); runBlocking { rounds.end() }
        later(1); pumpRanBasal(now); answers(on = false)
        fetch(); fetch()
        assertFalse(round.settled)
        fetch()
        assertTrue(round.settled)
        assertEquals(listOf(Stretch(started, first)), round.missing)
    }

    @Test
    fun `it settles only once the pump has said since what Control-IQ is`() {
        start()
        later(5); answers(on = false)
        later(5); runBlocking { rounds.end() }
        later(1); pumpRanBasal(now); fetch()
        assertFalse("its last word is from before the end", round.settled)
        answers(on = false); fetch()
        assertTrue(round.settled)
    }

    @Test
    fun `Control-IQ turned on just as it starts is never missed`() {
        asClockIsRead = { asClockIsRead = {}; answers(on = true); later(1) }
        assertEquals(Start.Refused.CONTROL_IQ_ON, runBlocking { rounds.start(CARB_RISE_TEST) })
        answers(on = false)
        assertTrue(runBlocking { rounds.start(CARB_RISE_TEST) } is Start.Started)
    }

    @Test
    fun `Control-IQ on ends it also after the phone's clock was set back to before its start`() {
        later(60); answers(on = false)
        val started = start().startedAt
        now -= Duration.ofMinutes(30)
        clockSetBack = Duration.ofMinutes(30)
        answers(on = true); follow()
        endedAt(CONTROL_IQ_ON, started)
    }

    @Test
    fun `a clock set back during it is a time not confirmed, by what the clock read twice`() {
        start()
        later(60); answers(on = false)
        val read = now
        now -= Duration.ofMinutes(30)
        val again = now
        clockSetBack = Duration.ofMinutes(30)
        answers(on = false)
        later(70); answers(on = false); runBlocking { rounds.end() }
        later(5); answers(on = false); pumpRanBasal(now); fetch()
        assertTrue(round.settled)
        assertTrue("$round", Stretch(again, read) in round.unconfirmed!!)
    }

    @Test
    fun `the wearer can end it while a record cannot be read, and what that hid still counts later`() {
        start()
        later(5); log(now, 10.0, null)
        val eaten = now
        later(5)
        store("alter table carb_entries rename to away")
        runBlocking { rounds.end() }
        endedAt(WEARER, now)
        later(5); pumpRanBasal(now); answers(on = false); fetch()
        assertFalse("not all is read", round.settled)
        store("alter table away rename to carb_entries")
        fetch()
        endedAt(CARBS, eaten)
        assertTrue(round.settled)
    }

    @Test
    fun `it ends but does not settle while the watch's carbs cannot be read`() {
        File(app.filesDir, "harmonic-bolus").writeText("") // The log stays off until the app starts again.
        start()
        later(5); runBlocking { rounds.end() }
        endedAt(WEARER, now)
        later(5); pumpRanBasal(now); answers(on = false); fetch()
        assertFalse(round.settled)
    }

    @Test
    fun `a bolus's record that cannot be read is a missing one`() {
        start()
        later(4); ranTo(now); keep(item(280, now, ByteArray(3)))
        later(6); runBlocking { rounds.end() }
        later(5); pumpRanBasal(now); answers(on = false)
        fetch(); fetch()
        assertFalse(round.settled)
        fetch()
        assertTrue(round.settled)
        assertEquals(1, round.missing.size)
    }

    @Test
    fun `a round whose end cannot be read goes on, and can end again`() {
        val started = start()
        TuningRounds.file(app).appendText("{\"kind\":\"ended\",\"id\":\"${started.id}\"\n" + TuningFile.settled(started.id, emptyList(), emptyList()) + "\n")
        newProcess()
        assertEquals(started, rounds.record.value.running)
        answers(on = false)
        later(5); runBlocking { rounds.end() }
        later(1); pumpRanBasal(now); answers(on = false); fetch()
        assertTrue(round.settled)
    }

    @Test
    fun `a reading that does not count from the start is kept so`() {
        val reading = reading(ReadingSource.CARB_RISE_TEST).copy(counted = false)
        runBlocking { rounds.add(reading) }
        newProcess()
        assertEquals(listOf(reading), rounds.record.value.readings)
    }

    @Test
    fun `a bolus being delivered after the pump's clock was set back an hour ends it now, not an hour ago`() {
        start()
        later(120)
        HarmonicData.pumpClockRead(app, pumpTime(now) - 3600, now)
        following { rounds.onPumpMessage(CurrentBolusStatusResponse(1, 7, pumpTime(now) - 3600, 1_000, BolusSource.GUI.id(), 1)) }
        endedAt(BOLUS, now)
    }

    @Test
    fun `a bolus missed ends it when it began, not when it was all in`() {
        start()
        later(5); pumpBeganBolus(now, id = 8); pumpGave(now, milliunits = 0, id = 8) // canceled before any went in
        later(5); pumpBeganBolus(now)
        val began = now
        later(4); pumpGave(now)
        later(5); pumpRanBasal(now); answers(on = false); fetch()
        endedAt(BOLUS, began)
        assertTrue(round.settled)
    }

    @Test
    fun `a bolus that began before the end is waited for`() {
        start()
        later(5); pumpBeganBolus(now)
        val began = now
        later(1); runBlocking { rounds.end() }
        later(1); pumpRanBasal(now); answers(on = false); fetch()
        assertFalse(round.settled)
        later(1); pumpGave(now); fetch()
        endedAt(BOLUS, began)
        assertTrue(round.settled)
    }

    @Test
    fun `a bolus the pump never says is over leaves a time missing, not a clean round`() {
        start()
        later(60); pumpBeganBolus(now, id = 8)
        val began = now
        later(180); runBlocking { rounds.end() }
        val wearer = now
        later(5); pumpRanBasal(now); answers(on = false); fetch()
        assertFalse("it may still be given", round.settled)
        later(120); pumpBeganBolus(now, id = 9); later(2); pumpGave(now, id = 9)
        later(5); pumpRanBasal(now); answers(on = false); fetch()
        assertTrue(round.settled)
        endedAt(WEARER, wearer)
        assertEquals(listOf(Stretch(began, wearer)), round.missing)
    }

    @Test
    fun `a long bolus whose last record is lost after the end leaves a time missing too`() {
        start()
        later(60); pumpBeganBolus(now, id = 8)
        val began = now
        later(180); runBlocking { rounds.end() }
        val wearer = now
        later(60); ranTo(now); seq++ // its second record, which the pump fails to give
        later(60); pumpBeganBolus(now, id = 9); later(2); pumpGave(now, id = 9)
        later(5); pumpRanBasal(now); answers(on = false)
        fetch(); fetch()
        assertFalse(round.settled)
        fetch()
        assertTrue(round.settled)
        endedAt(WEARER, wearer)
        assertEquals(listOf(Stretch(began, wearer)), round.missing)
    }

    @Test
    fun `a bolus begun before the start that the pump never says is over leaves a time missing too`() {
        pumpBeganBolus(now - Duration.ofMinutes(2), id = 8)
        val started = start().startedAt
        later(30)
        val wearer = now
        runBlocking { rounds.end() }
        later(60); pumpBeganBolus(now, id = 9); later(2); pumpGave(now, id = 9)
        later(5); pumpRanBasal(now); answers(on = false); fetch()
        assertTrue(round.settled)
        assertEquals(listOf(Stretch(started, wearer)), round.missing)
    }

    @Test
    fun `a bolus or carbs at the very start end it`() {
        val started = start().startedAt
        log(started, 10.0, null); follow()
        endedAt(CARBS, started)
        later(60); answers(on = false)
        val again = start().startedAt
        pumpGave(again)
        later(5); pumpRanBasal(now); answers(on = false); fetch()
        endedAt(BOLUS, again)
    }

    @Test
    fun `carbs logged as the round ended are said to be`() = runBlocking {
        start()
        later(5)
        asCarbsAreLogged = { log(now - Duration.ofMinutes(1), 10.0, null) }
        assertEquals(TuningRounds.Eaten.ROUND_OVER, rounds.logCarbs(15.0))
        assertEquals("they are logged all the same", 15.0, round.ownCarbs.single().grams, 0.0)
        endedAt(CARBS, now - Duration.ofMinutes(1))
    }

    @Test
    fun `the pump is never kept waiting while the records are read`() = runBlocking {
        start()
        val reading = CountDownLatch(1)
        val read = CountDownLatch(1)
        val pumpThread = Thread.currentThread()
        asClockIsRead = { if (Thread.currentThread() != pumpThread) { reading.countDown(); read.await(5, TimeUnit.SECONDS) } }
        val looking = launch(Dispatchers.IO) { rounds.end() }
        withContext(Dispatchers.IO) { reading.await() }
        val asked = System.nanoTime()
        bolusStatus(1)
        assertTrue(Duration.ofNanos(System.nanoTime() - asked) < Duration.ofSeconds(1))
        read.countDown()
        looking.join()
    }

    @Test
    fun `a record that cannot be written stops neither the pump's messages nor the fetch`() {
        start()
        val file = TuningRounds.file(app)
        val kept = file.readText()
        file.delete(); file.mkdirs()
        later(5)
        following { bolusStatus(1); answers(on = false) }
        pumpRanBasal(now); fetch()
        assertNotNull("what is not written has not happened", rounds.record.value.running)
        file.delete(); file.writeText(kept)
        following { bolusStatus(1) }
        endedAt(BOLUS, now)
    }

    @Test
    fun `two starts at once make one round`() = runBlocking {
        val said = List(2) { async(Dispatchers.IO) { rounds.start(CARB_RISE_TEST) } }.awaitAll()
        assertEquals(1, said.count { it is Start.Started })
        assertEquals(1, said.count { it == Start.Refused.ALREADY_RUNNING })
        assertEquals(1, rounds.record.value.rounds.size)
    }

    @Test
    fun `two verdicts at once are one`() = runBlocking {
        val ended = settledRound()
        val said = List(2) { async(Dispatchers.IO) { rounds.judge(ended.id, Verdict.Counted, listOf(reading(ReadingSource.CARB_RISE_TEST))) } }.awaitAll()
        assertEquals(setOf(true, false), said.toSet())
        assertEquals(1, rounds.record.value.readings.size)
    }

    @Test
    fun `the wearer's end and one found at the same time come to the earlier`() {
        start()
        later(5); log(now, 10.0, null)
        val eaten = now
        later(5)
        runBlocking {
            val following = launch(Dispatchers.IO) { rounds.follow() }
            launch(Dispatchers.IO) { rounds.end() }.join()
            following.cancel()
        }
        endedAt(CARBS, eaten)
    }

    // Once it has ended

    @Test
    fun `it says that it waits for the pump's records, and when Control-IQ is on again`() {
        start()
        later(5); runBlocking { rounds.end() }
        assertTrue(round.settling)
        later(5); pumpRanBasal(now); answers(on = false); fetch()
        assertTrue(round.settled)
        assertFalse(round.settling)
        connected = false; follow()
        assertNull("off, and then not known", round.controlIqBackOn)

        connected = true
        later(5); answers(on = true); follow()
        val back = now
        assertEquals(back, round.controlIqBackOn)
        later(5); answers(on = false); follow()
        newProcess()
        assertEquals("off again later is not the round's", back, round.controlIqBackOn)
    }

    private companion object { const val SID = 7 }
}
