package com.harmonichq.android

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.data.HarmonicData
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.history.BadHistory
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.itemLruCache
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog.BolusSource
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusRequestedMsg1HistoryLog
import com.harmonichq.suggestions.ForecastSuggestion
import io.mockk.mockk
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The correction after a carb-rise test, from the pump's history, the readings and the carb logs, to the weak reading Tuning has. Every value is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class AfterTestCorrectionsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val zone = TimeZone.getDefault()
    private val pumpX2Log = PumpX2Log()
    private val day = LocalDate.now().minusDays(100)
    private var seq = 100L
    private var bolusId = 40

    private val readings = mutableListOf<GlucoseReading>()
    private var feedFails = false
    private val feed = object : GlucoseFeed {
        override val changes = MutableStateFlow<GlucoseReading?>(null)
        override fun latest() = readings.lastOrNull()
        override fun since(sinceMs: Long) = if (feedFails) error("made up") else readings.filter { it.timeMs >= sinceMs }
    }
    private var now = at(23)
    private var process: Pair<TuningRounds, AfterTestCorrections>? = null
    private val rounds get() = process().first
    private val corrections get() = process().second

    /** What the service has, read from the files when first asked for. */
    private fun process() = process ?: TuningRounds(app, ControlIqWatch.of(app), { _, _, _ -> }, {}, { now }).let { rounds ->
        rounds to AfterTestCorrections(AfterTestCorrections.file(app), rounds, feed, { from, until -> RoundSources.basal(app, from, until) }, { now })
    }.also { process = it }

    private fun startAnew() {
        process = null
    }

    /** As each write to the store does. */
    @Suppress("UNCHECKED_CAST")
    private fun wrote() = (field(HarmonicData::class.java, "written").get(HarmonicData) as MutableStateFlow<Long>).let { it.value += 1 }

    /** Nothing found yet: what the pump or the sensor say is another day's. */
    private fun forget() {
        AfterTestCorrections.file(app).delete()
        startAnew()
    }

    @Before
    fun setUp() {
        mockk<Runnable>() // before the first database: the tests after this could not attach mockk to this JVM
        StoreOnAndroid.use()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        BadHistory.newProcess()
        itemLruCache.evictAll()
        field(HarmonicData::class.java, "pumpClock").set(HarmonicData, null)
        Prefs(app).setCurrentPumpSid(SID)
        HarmonicData.pumpClockRead(app, pumpTime(at(0)), at(0))
        store("create table carb_entries (id integer primary key, t text not null, grams real, certainty text not null, source text not null, note text, created_at text not null)")
    }

    @After
    fun tearDown() {
        BadHistory.newProcess()
        pumpX2Log.restore()
        for ((of, name) in listOf(HarmonicData::class.java to "pumpClock", ControlIqWatch::class.java to "instance", TuningRounds::class.java to "instance")) field(of, name).set(null, null)
        TimeZone.setDefault(zone)
    }

    private fun field(of: Class<*>, name: String) = of.getDeclaredField(name).apply { isAccessible = true }
    private fun at(hour: Int, minute: Int = 0) = day.atTime(hour, minute).toInstant(ZoneOffset.UTC)
    private fun pumpTime(at: Instant) = at.epochSecond - 1199145600L
    private fun store(sql: String, vararg values: Any?) = SQLiteDatabase.openOrCreateDatabase(HarmonicData.storeFile(app), null).use { it.execSQL(sql, values) }

    private fun logs(at: Instant) =
        store("insert into carb_entries (t, grams, certainty, source, note, created_at) values (?, 12, 'exact', 'manual', null, '')", LocalDateTime.ofInstant(at, ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")))

    private fun keep(type: Int, at: Instant, cargo: ByteArray) = runBlocking {
        HistoryLogDatabase.getDatabase(app).historyLogDao().insert(HistoryLogItem(seq++, SID, type, cargo, pumpTime(at), LocalDateTime.now(), LocalDateTime.now()))
    }

    private fun basal(at: Instant, given: Int) = ByteArray(26).let { b ->
        fun put(i: Int, v: Long, n: Int) = repeat(n) { b[i + it] = (v shr (8 * it)).toByte() }
        put(0, 279, 2); put(2, pumpTime(at), 4); put(6, seq, 4); put(10, 1, 2); put(14, given.toLong(), 2); put(16, 1_000, 2)
        keep(279, at, b)
    }

    private class Bolus(val at: Instant, val units: Double, val grams: Int = 0, val by: BolusSource = BolusSource.GUI, val later: Int = 0, val over: Boolean = true)

    private fun gives(b: Bolus) {
        bolusId++
        fun record(status: Int, delivered: Int) = keep(280, b.at, BolusDeliveryHistoryLog(pumpTime(b.at), seq, bolusId, status, setOf(BolusDeliveryHistoryLog.BolusType.CORRECTION), b.by, 0, (b.units * 1000).roundToInt(), b.later, 0, 0, delivered).cargo)
        keep(64, b.at, BolusRequestedMsg1HistoryLog.buildCargo(pumpTime(b.at), seq, bolusId, 0, false, b.grams, 200, 0f, 10_000))
        record(1, 0)
        if (!b.over) return
        keep(20, b.at, BolusCompletedHistoryLog.buildCargo(pumpTime(b.at), seq, 3, bolusId, 0f, b.units.toFloat(), b.units.toFloat()))
        record(0, (b.units * 1000).roundToInt())
    }

    /** The pump's records in order, basal of 1 U/h programmed every five minutes [from] 5 AM, [given] of it, until [until], but for those [lost]. */
    private fun pump(vararg boluses: Bolus, given: (Instant) -> Int = { 1_000 }, until: Instant = at(20), from: Instant = at(5), lost: (Instant) -> Boolean = { false }) {
        var next = from
        val left = boluses.sortedBy { it.at }.toMutableList()
        while (next <= until) {
            while (left.isNotEmpty() && left.first().at <= next) gives(left.removeAt(0))
            if (lost(next)) seq++ else basal(next, given(next))
            next += Duration.ofMinutes(5)
        }
    }

    /** Glucose [mgdl] at each five minutes from noon to 8 PM. */
    private fun glucose(mgdl: (minutesSinceBolus: Int) -> Int?) {
        forget()
        readings.clear()
        for (m in -120..360 step 5) mgdl(m)?.let { readings += GlucoseReading((at(14) + Duration.ofMinutes(m.toLong())).toEpochMilli(), it.takeIf { v -> v >= 40 }, null, if (it < 40) Bound.BELOW else Bound.NONE) }
    }

    /** Down evenly from 200 at the bolus, 2 PM, to [to] in two hours, and then level. */
    private fun falls(to: Int = 120) = glucose { m -> if (m <= 0) 200 else if (m >= 120) to else 200 - (200 - to) * m / 120 }

    /** A carb-rise test from noon to [ended] that counted, with Control-IQ on again [backOn]. */
    private fun tested(ended: Instant = at(13, 40), backOn: Instant? = at(13, 45)) {
        val id = "test"
        val reading = Reading(ReadingSource.CARB_RISE_TEST, TuningSetting.CORRECTION_FACTOR, 4.0, ReadingUnit.MGDL_PER_GRAM, 1.0, at(12), roundId = id, carbRatio = 10.0)
        val file = TuningFile(TuningRounds.file(app))
        listOfNotNull(
            TuningFile.started(id, RoundKind.CARB_RISE_TEST, at(11)), TuningFile.ended(id, Ending(EndedBy.FINISHED, ended)), TuningFile.settled(id, emptyList(), emptyList()),
            TuningFile.judged(id, ended, Verdict.Counted, listOf(reading)), backOn?.let { TuningFile.backOn(id, it) },
        ).fold(file.read()) { record, line -> file.append(record, line) }
    }

    private fun found(): Reading? = runBlocking { corrections.look() }.let { rounds.record.value.readings(source = ReadingSource.FOLLOW_UP_CORRECTION).singleOrNull() }

    private fun correction(at: Instant = at(14), units: Double = 2.0) = Bolus(at, units)

    @Test
    fun `the first bolus after a counted test is a weak reading of the correction factor`() {
        tested(); falls(); pump(correction())
        val r = found()!!
        // Settled at 2 h 20: the first half hour within 15. By the curve about a sixth is still to act over it.
        assertEquals(listOf(200.0, "test", 0.25, at(14)), listOf(r.from, r.roundId, r.weight, r.at))
        assertEquals(r.change!! / r.units!!, r.value, 1e-9)
        assertTrue("${r.units}", r.units!! in 1.6..1.75)
        assertEquals(45.0, r.value, 3.0)
        assertEquals("nothing of it is in the file", emptyList<Reading>(), TuningFile(TuningRounds.file(app)).read().readings(source = ReadingSource.FOLLOW_UP_CORRECTION))
    }

    @Test
    fun `looking again changes nothing, and it goes when its test no longer counts`() {
        tested(); falls(); pump(correction())
        val first = found()!!
        assertEquals(first, found())
        runBlocking { rounds.doNotCount(rounds.record.value.readings(source = ReadingSource.CARB_RISE_TEST).single().id) }
        assertNull(found())
    }

    @Test
    fun `Control-IQ's own insulin counts, and basal it held back is taken off`() {
        tested(); falls(); pump(correction())
        val alone = found()!!.units!!
        pumpAgain(correction(), Bolus(at(14, 10), 1.0, by = BolusSource.CONTROL_IQ_AUTO_BOLUS))
        assertTrue(found()!!.units!! > alone + 0.7)
        pumpAgain(correction(), given = { if (it >= at(14)) 0 else 1_000 })
        assertTrue(found()!!.units!! < alone - 0.7)
    }

    /** The pump's history from nothing. */
    private fun pumpAgain(vararg boluses: Bolus, given: (Instant) -> Int = { 1_000 }, until: Instant = at(20), lost: (Instant) -> Boolean = { false }) {
        runBlocking { HistoryLogDatabase.getDatabase(app).historyLogDao().deleteAll() }
        itemLruCache.evictAll()
        forget()
        pump(*boluses, given = given, until = until, lost = lost)
    }

    @Test
    fun `insulin from before the bolus counts for what had yet to act`() {
        tested(); falls(); pump(correction())
        val alone = found()!!.units!!
        pumpAgain(correction(), Bolus(at(13), 1.0, by = BolusSource.CONTROL_IQ_AUTO_BOLUS))
        assertEquals("about half of it, an hour on", alone + 0.45, found()!!.units!!, 0.1)
    }

    @Test
    fun `carbs before it settles drop it, whenever they are logged, and taking them out brings it back`() {
        tested(); falls(); pump(correction())
        val was = found()!!
        logs(at(15))
        assertNull(found())
        store("update carb_entries set t = ?", "$day 18:30:00")
        assertEquals("eaten once it had settled", was, found())
        store("update carb_entries set t = ?", "$day 13:50:00")
        assertNull("eaten between the test and the bolus", found())
        store("delete from carb_entries")
        assertEquals(was, found())
    }

    @Test
    fun `another bolus of his before it settles drops it, and one after does not`() {
        tested(); falls(); pump(correction(), correction(at(15)))
        assertNull(found())
        pumpAgain(correction(), correction(at(18)))
        assertEquals(at(14), found()!!.at)
    }

    @Test
    fun `a first bolus with carbs, or given over time, is none, and neither is the next one`() {
        tested(); falls(); pump(Bolus(at(14), 2.0, grams = 20))
        assertNull(found())
        pumpAgain(Bolus(at(13, 45), 1.0, grams = 10), correction())
        assertNull(found())
        pumpAgain(Bolus(at(14), 2.0, later = 1_000))
        assertNull(found())
    }

    @Test
    fun `it counts only once the pump has said Control-IQ is on again`() {
        tested(backOn = null); falls(); pump(correction())
        assertNull(found())
    }

    @Test
    fun `a bolus well before Control-IQ was on is none`() {
        tested(backOn = at(14, 30)); falls(); pump(correction())
        assertNull(found())
    }

    @Test
    fun `the pump can say Control-IQ is on a few minutes after the bolus`() {
        tested(backOn = at(14, 5)); falls(); pump(correction())
        assertEquals(at(14), found()!!.at)
    }

    @Test
    fun `glucose settles from two to five hours on, within 15 over half an hour`() {
        tested(); pump(correction())
        glucose { m -> if (m <= 0) 200 else if (m <= 90) 120 else 120 + (m / 5 % 2) * 16 }
        assertNull("swinging by 16", found())
        glucose { m -> if (m <= 0) 200 else if (m <= 90) 120 else 120 + (m / 5 % 2) * 15 }
        assertEquals(2.0, found()!!.hours!!, 1e-9)
        glucose { m -> if (m < 300) 260 - m * 2 / 3 else 60 }
        assertNull("falling by 20 in each half hour until five hours on", found())
    }

    @Test
    fun `a fall under 40 says nothing`() {
        tested(); pump(correction())
        falls(to = 161)
        assertNull(found())
        glucose { m -> if (m <= 0) 200 else 160 }
        assertEquals(40.0, found()!!.change!!, 0.0)
    }

    @Test
    fun `with next to no insulin at work it says nothing`() {
        tested(); falls(); pump(correction(units = 0.2))
        assertNull(found())
    }

    @Test
    fun `readings missing at the bolus, or as it settles, or a LOW, give nothing`() {
        tested(); pump(correction())
        glucose { m -> if (m in -15..0) null else if (m < 0) 200 else 120 }
        assertNull("at the bolus", found())
        glucose { m -> if (m <= 0) 200 else if (m >= 95) null else 120 }
        assertNull("as it settles", found())
        glucose { m -> if (m <= 0) 200 else 39 }
        assertNull("LOW has no number", found())
    }

    @Test
    fun `it waits for the pump's history to reach that far, and for records it may lack`() {
        tested(); falls(); pump(correction(), until = at(15))
        assertNull(found())
        pumpAgain(correction(), lost = { it == at(14, 30) })
        assertNull("one that may be a bolus", found())
        pumpAgain(correction(), Bolus(at(15), 1.0, by = BolusSource.CONTROL_IQ_AUTO_BOLUS, over = false))
        assertNull("one that never said it was over", found())
        pumpAgain(correction(), lost = { it == at(19) })
        assertEquals("one from later", at(14), found()!!.at)
    }

    @Test
    fun `what cannot be read is looked at again, and a carb log that cannot be leaves it as it was`() {
        tested(); falls(); pump(correction())
        feedFails = true
        assertNull(found())
        feedFails = false
        val was = found()!!
        logs(at(15))
        store("alter table carb_entries rename to gone")
        assertEquals(was, found())
        store("alter table gone rename to carb_entries")
        assertNull(found())
    }

    @Test
    fun `it stays once found, when the pump's clock can no longer date that day`() {
        tested(); falls(); pump(correction())
        val was = found()!!
        // Out of the pump's reach for most of each hour.
        for (hour in 24..24 * 12) HarmonicData.pumpClockRead(app, pumpTime(at(0) + Duration.ofHours(hour.toLong())), at(0) + Duration.ofHours(hour.toLong()))
        now = at(0) + Duration.ofDays(12)
        startAnew()
        assertEquals(was, found())
        logs(at(15))
        assertNull("its carbs still count", found())
        forget()
        store("delete from carb_entries")
        assertNull("that long after, it is not looked for", found())
    }

    @Test
    fun `a bolus that another round began with is that round's`() {
        tested(); falls(); pump(correction())
        assertEquals("test", found()!!.roundId)
        TuningFile(TuningRounds.file(app)).let { it.append(it.read(), TuningFile.started("night", RoundKind.OVERNIGHT_CORRECTION, at(14, 10), at(13, 58), bolus = 41)) }
        startAnew()
        assertNull(found())
    }

    @Test
    fun `insulin acts on while glucose settles, and that makes no reading low`() {
        tested(); pump(correction())
        glucose { m -> if (m <= 0) 200 else (200 - 45 * 2.0 * (ForecastSuggestion.shareStillToAct(0.0) - ForecastSuggestion.shareStillToAct(m.toDouble()))).roundToInt() }
        assertEquals("45 mg/dL a unit, by the same curve", 45.0, found()!!.value, 0.5)
    }

    @Test
    fun `a bolus over twelve hours after the test is none`() {
        tested(ended = at(1, 50), backOn = at(1, 55)); falls(); pump(correction(), from = at(1))
        assertNull(found())
    }

    @Test
    fun `one just under twelve hours after it is`() {
        tested(ended = at(2, 10), backOn = at(2, 15)); falls(); pump(correction(), from = at(1))
        assertEquals(at(14), found()!!.at)
    }

    @Test
    fun `glucose that arrives late changes it for a day`() {
        tested(); falls(); pump(correction())
        val late = readings.filter { it.timeMs in at(15, 30).toEpochMilli()..at(17).toEpochMilli() }
        readings.removeAll(late)
        val early = found()!!
        assertEquals(3.5, early.hours!!, 0.1)
        readings += late; readings.sortBy { it.timeMs }
        val whole = found()!!
        assertTrue("${whole.hours}", whole.hours!! < 2.5)
        now = at(14) + Duration.ofDays(1)
        readings.removeAll(late)
        assertEquals(whole, found())
        startAnew()
        assertEquals(whole, found())
    }

    @Test
    fun `it is still found six days on, the phone often away from the pump`() {
        tested(); falls(); pump(correction())
        val was = found()!!
        now = at(12) + Duration.ofDays(6)
        for (hour in 24..24 * 6 + 12) HarmonicData.pumpClockRead(app, pumpTime(at(0) + Duration.ofHours(hour.toLong())), at(0) + Duration.ofHours(hour.toLong()))
        pumpAgain(correction(), until = now)
        assertEquals(was, found())
    }

    @Test
    fun `those kept are not lost when their file cannot be read`() {
        tested(); falls(); pump(correction())
        val was = found()!!
        val file = AfterTestCorrections.file(app)
        val whole = file.readText()
        file.writeText("{")
        startAnew()
        assertNull(found())
        assertEquals("{", file.readText())
        file.writeText(whole)
        assertEquals(was, found())
    }

    @Test
    fun `from a HIGH there is no fall to tell`() {
        tested(); falls(); pump(correction())
        readings.replaceAll { if (it.timeMs <= at(14).toEpochMilli()) GlucoseReading(it.timeMs, null, null, Bound.ABOVE) else it }
        assertNull(found())
    }

    @Test
    fun `it follows what is stored`() = runBlocking {
        tested(); falls(); pump(correction())
        fun known() = rounds.record.value.readings(source = ReadingSource.FOLLOW_UP_CORRECTION).size
        suspend fun until(count: Int) = withTimeout(10_000) { while (known() != count) delay(10) }
        val following = launch(Dispatchers.Default) { corrections.follow() }
        until(1)
        logs(at(15))
        wrote()
        until(0)
        store("delete from carb_entries")
        wrote()
        until(1)
        rounds.doNotCount(rounds.record.value.readings(source = ReadingSource.CARB_RISE_TEST).single().id)
        until(0)
        following.cancel()
    }

    @Test
    fun `each test has its own, and a test that was spoiled has none`() {
        tested(); falls(); pump(correction())
        val file = TuningFile(TuningRounds.file(app))
        listOf(
            TuningFile.started("spoiled", RoundKind.CARB_RISE_TEST, at(11)), TuningFile.ended("spoiled", Ending(EndedBy.FINISHED, at(13, 40))), TuningFile.settled("spoiled", emptyList(), emptyList()),
            TuningFile.judged("spoiled", at(13, 40), Verdict.Spoiled(SpoiledBy.NOT_LEVEL), emptyList()), TuningFile.backOn("spoiled", at(13, 45)),
        ).fold(file.read()) { record, line -> file.append(record, line) }
        assertEquals("test", found()!!.roundId)
    }

    private companion object { const val SID = 90_022 }
}
