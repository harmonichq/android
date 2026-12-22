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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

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

    private lateinit var controlIq: ControlIqWatch
    private lateinit var rounds: TuningRounds

    @Before
    fun setUp() {
        BadHistory.newProcess()
        itemLruCache.evictAll() // read records, kept by number from one test to the next
        field(HarmonicData::class.java, "pumpClock").set(HarmonicData, null)
        Prefs(app).setCurrentPumpSid(SID)
        SQLiteDatabase.openOrCreateDatabase(HarmonicData.storeFile(app), null).use {
            it.execSQL("create table carb_entries (id integer primary key, t text not null, grams real, certainty text not null, source text not null, note text, created_at text not null)")
        }
        newProcess()
        answers(on = false)
    }

    @After
    fun tearDown() {
        BadHistory.newProcess()
        field(TuningRounds::class.java, "instance").set(null, null)
    }

    private fun field(of: Class<*>, name: String) = of.getDeclaredField(name).apply { isAccessible = true }

    /** As the app has them after each start. */
    private fun newProcess() {
        controlIq = ControlIqWatch(ControlIqWatch.file(app), { connected }, { now }, { Duration.between(present - Duration.ofDays(3), now) }, { HarmonicData.pumpClock(app) }, {})
        rounds = TuningRounds(app, controlIq, ::log, { now })
        field(TuningRounds::class.java, "instance").set(null, rounds)
    }

    private fun log(at: Instant, grams: Double?, note: String?, source: String = "manual") =
        SQLiteDatabase.openDatabase(HarmonicData.storeFile(app).path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("insert into carb_entries (t, grams, certainty, source, note, created_at) values (?, ?, 'exact', ?, ?, '')", arrayOf<Any?>(wall(at), grams, source, note))
        }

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

    private fun pumpGave(at: Instant, milliunits: Int = 1_000, source: BolusSource = BolusSource.GUI) = keep(
        item(280, at, BolusDeliveryHistoryLog(pumpTime(at), seq, 7, 0, setOf(BolusDeliveryHistoryLog.BolusType.FOOD2), source, 0, milliunits, 0, 0, 0, milliunits).cargo),
    )

    private fun pumpRanBasal(at: Instant) = ByteArray(26).let { b ->
        fun put(i: Int, v: Long, n: Int) = repeat(n) { b[i + it] = (v shr (8 * it)).toByte() }
        put(0, 279, 2); put(2, pumpTime(at), 4); put(6, seq, 4); put(14, 1000, 2); put(16, 1000, 2)
        keep(item(279, at, b))
    }

    /** The pump's record of a new control mode: from the open loop (1) to the closed one (3). */
    private fun pumpClosedTheLoop(at: Instant) = keep(item(230, at, ControlIQPcmChangeHistoryLog(pumpTime(at), seq, 3, 1).cargo))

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
    private fun follow() = runBlocking {
        val before = rounds.record.value
        val following = launch(Dispatchers.IO) { rounds.follow() }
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

    // What ends one while the app watches

    @Test
    fun `a bolus being delivered ends it at once`() {
        start()
        later(20)
        bolusStatus(2) // being set up on the pump: nothing given yet
        bolusStatus(0)
        assertEquals("not yet", round, rounds.record.value.running)
        bolusStatus(1)
        endedAt(BOLUS, now)
    }

    @Test
    fun `an automatic bolus is named as one`() {
        start()
        later(20)
        bolusStatus(1, BolusSource.CONTROL_IQ_AUTO_BOLUS)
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
        assertFalse("none runs", rounds.logCarbs(15.0))
        start()
        later(30)
        assertTrue(rounds.logCarbs(15.0))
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

        pumpRanBasal(bolus - Duration.ofMinutes(5)); pumpGave(bolus); pumpRanBasal(now)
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
        pumpRanBasal(now); fetch()
        endedAt(CONTROL_IQ_ON, now)
        assertEquals(listOf(Unconfirmed(off, now)), round.unconfirmed)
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
        assertEquals(listOf(Unconfirmed(lastHeard, closedLoop)), round.unconfirmed)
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
        assertEquals("the one from its end on is not in it", listOf(Unconfirmed(lastHeard, back)), round.unconfirmed)
    }

    // Settling

    @Test
    fun `it settles only once the whole of the pump's history reaches its end`() {
        start()
        later(3); pumpRanBasal(now)
        later(2); answers(on = false); runBlocking { rounds.end() }
        fetch()
        assertFalse("the newest record is older", round.settled)

        later(3); seq++; pumpRanBasal(now) // a record between is missing
        fetch()
        assertFalse(round.settled)

        val missing = seq - 2
        keep(HistoryLogItem(missing, SID, 3, ByteArray(26), pumpTime(now), LocalDateTime.now(), LocalDateTime.now()))
        fetch()
        assertTrue(round.settled)
        assertEquals(emptyList<Unconfirmed>(), round.unconfirmed)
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
        val rescue = reading(ReadingSource.RESCUE_CARBS)
        val followUp = reading(ReadingSource.FOLLOW_UP_CORRECTION)
        val basal = reading(ReadingSource.OVERNIGHT_BASAL_ROUND, TuningSetting.OVERNIGHT_BASAL)
        listOf(rescue, followUp, basal).forEach { rounds.add(it) }
        rounds.doNotCount(rescue.id)
        repeat(2) {
            val record = rounds.record.value
            assertEquals(listOf(rescue.copy(counted = false), followUp, basal), record.readings())
            assertEquals(listOf(rescue.copy(counted = false), followUp), record.readings(TuningSetting.CORRECTION_FACTOR))
            assertEquals(listOf(basal), record.readings(source = ReadingSource.OVERNIGHT_BASAL_ROUND))
            assertEquals(emptyList<Reading>(), record.readings(TuningSetting.CARB_RATIO, ReadingSource.RESCUE_CARBS))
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

    private companion object { const val SID = 7 }
}
