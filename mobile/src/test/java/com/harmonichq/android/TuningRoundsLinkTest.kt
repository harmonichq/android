package com.harmonichq.android

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.data.HarmonicData
import com.harmonichq.ui.insights.Setting
import com.harmonichq.ui.insights.LastTest
import com.harmonichq.ui.insights.SettingSuggestion
import com.harmonichq.ui.insights.TuningState
import com.harmonichq.ui.insights.tuning
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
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
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

/** Tuning's correction factor from the rounds' own record and the engine's store, both made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class TuningRoundsLinkTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val phoneZone = TimeZone.getDefault()
    private var now = Instant.parse("2026-01-20T20:00:00Z")
    private val scope = CoroutineScope(Dispatchers.Unconfined + Job())
    private val rounds by lazy { TuningRounds(app, ControlIqWatch.of(app), { _, _, _ -> }, {}, Instant::now) }

    /** As the app has it after each start. */
    private fun link() = TuningRoundsLink(app, rounds, scope, Dispatchers.Unconfined) { now }

    @Before
    fun setUp() {
        StoreOnAndroid.use()
        // One left running reads its own test's pump clock back into the process at any write here (#265).
        assertNull("an earlier test left the app's Tuning link running: open the app with openApp", tuningLink.get(null))
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
        sql("create table profile_settings (captured_at text, idp integer, active_idp integer, dia_min integer, segments_json text)")
        pumpClockIsAhead(Duration.ZERO)
        captured("2026-01-20 08:00:00", "[[0, 0.8, 30, 10.0, 110], [720, 1.0, 40, 8.0, 110]]")
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(phoneZone)
        scope.coroutineContext[Job]!!.cancel()
        for ((of, name) in listOf(HarmonicData::class.java to "pumpClock", ControlIqWatch::class.java to "instance", TuningRounds::class.java to "instance")) of.getDeclaredField(name).apply { isAccessible = true }.set(null, null)
    }

    private fun sql(sql: String, vararg values: Any) = SQLiteDatabase.openOrCreateDatabase(HarmonicData.storeFile(app), null).use { it.execSQL(sql, values) }

    /** A sync captured the pump's settings. */
    private fun captured(at: String, segments: String) {
        sql("insert into profile_settings values (?, 1, 1, 300, ?)", at, segments)
        @Suppress("UNCHECKED_CAST")
        (HarmonicData::class.java.getDeclaredField("written").apply { isAccessible = true }.get(HarmonicData) as MutableStateFlow<Long>).value++
    }

    private fun forgetPumpClock() {
        app.getSharedPreferences("harmonic-data", Context.MODE_PRIVATE).edit().clear().apply()
        HarmonicData::class.java.getDeclaredField("pumpClock").apply { isAccessible = true }.set(HarmonicData, null)
    }

    private fun pumpClockIsAhead(by: Duration) {
        HarmonicData.pumpClockRead(app, LocalDateTime.ofInstant(now + by, ZoneId.systemDefault()).toEpochSecond(ZoneOffset.UTC) - 1199145600L, now)
    }

    /** A carb-rise test at [hour] on the phone's clock found that a gram raises glucose by [rise]. */
    private fun test(rise: Double, hour: Int, source: ReadingSource = ReadingSource.CARB_RISE_TEST, minute: Int = 0, carbRatio: Double? = null) = runBlocking {
        rounds.add(Reading(source, TuningSetting.CORRECTION_FACTOR, rise, ReadingUnit.MGDL_PER_GRAM, 1.0, LocalDate.of(2026, 1, 15).atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant(), carbRatio = carbRatio))
    }

    /** Those that wait for nothing he said. */
    private val TuningState.shown get() = suggestions.filter { it.subject !in snoozes && it.subject !in done }

    /** How many readings the correction factor has, from every source. */
    private val TuningState.readings get() = sources.sumOf { it.readings.size }

    private fun List<SettingSuggestion>.lines() = map { "${it.startMin}-${it.endMin} ${it.current.toInt()} ${it.suggested.toInt()}" }

    @Test
    fun `with no rounds it has the programmed settings alone`() {
        val state = link().state
        assertEquals(listOf(0 to 30, 720 to 40), state.programmed.map { it.startMinutes to it.correction })
        assertEquals(listOf(800 to 10_000L, 1_000 to 8_000L), state.programmed.map { it.basalMilliunits to it.carbRatioThousandths })
        assertNull(state.correctionFactor)
        assertEquals(0, state.readings + state.suggestions.size)
    }

    @Test
    fun `each test counts at the carb ratio of its hour, and each factor outside the range is suggested a step, neighbors with the same one as one`() {
        val link = link()
        repeat(6) { test(5.0, hour = 9); test(6.25, hour = 15) } // 5 x 10.0 and 6.25 x 8.0 are 50, 45 to 55
        assertEquals(50.0, link.state.correctionFactor!!.value, 0.0)
        assertEquals(12, link.state.readings)
        assertEquals(listOf("0-720 30 33", "720-1440 40 44"), link.state.suggestions.lines())
    }

    @Test
    fun `an overnight correction is held against the higher of the factor measured and the pump's at that hour`() {
        TuningRounds::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, rounds)
        fun highest(hour: Int) = RoundSources.highestFactor(app, LocalDate.of(2026, 1, 15).atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant())
        assertEquals("with none measured", listOf(30.0, 40.0), listOf(highest(1), highest(23)))
        test(3.5, hour = 9) // 35, by the 10.0 of that hour.
        assertEquals(listOf(35.0, 40.0), listOf(highest(1), highest(23)))
        nights(50.0, 50.0)
        assertEquals("the nights' own can raise it", listOf(50.0, 50.0), listOf(highest(1), highest(23)))
        rounds.record.value.readings.filter { it.value == 50.0 }.forEach { runBlocking { rounds.doNotCount(it.id) } }
        nights(20.0, 20.0)
        assertEquals("and never lowers it", listOf(35.0, 40.0), listOf(highest(1), highest(23)))
    }

    @Test
    fun `what turns a change of glucose into units leaves the nights out`() {
        TuningRounds::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, rounds)
        fun factor(hour: Int) = RoundSources.of(app) { false }.correctionFactor(LocalDate.of(2026, 1, 15).atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant())
        nights(60.0, 60.0)
        assertEquals("nights alone: the pump's", listOf(30.0, 40.0), listOf(factor(1), factor(23)))
        test(3.5, hour = 9)
        assertEquals(listOf(35.0, 35.0), listOf(factor(1), factor(23)))
    }

    /** Overnight corrections that read [factors], mg/dL per unit. */
    private fun nights(vararg factors: Double) = runBlocking {
        factors.forEachIndexed { i, it -> rounds.add(Reading(ReadingSource.OVERNIGHT_CORRECTION_ROUND, TuningSetting.CORRECTION_FACTOR, it, ReadingUnit.MGDL_PER_UNIT, 1.0, now - Duration.ofDays(i + 1L))) }
    }

    /** The pump has these correction factors, by night and by day. */
    private fun factors(night: Int, day: Int) = captured("2026-01-20 08:05:00", "[[0, 0.8, $night, 10.0, 110], [720, 1.0, $day, 10.0, 110]]")

    @Test
    fun `a night never suggests a stronger factor for other hours`() {
        factors(30, 45)
        val link = link()
        nights(30.0)
        assertEquals("it counts, and its range leaves out 45", listOf(19.0, 41.0), link.state.correctionFactor!!.let { listOf(it.lo, it.hi) })
        assertEquals(emptyList<String>(), link.state.suggestions.lines())
    }

    @Test
    fun `nor do several that read low together`() {
        factors(45, 45)
        val link = link()
        nights(33.75, 33.75)
        assertTrue(link.state.correctionFactor!!.hi < 45)
        assertEquals(emptyList<String>(), link.state.suggestions.lines())
        rounds.record.value.readings.forEach { runBlocking { rounds.doNotCount(it.id) } }
        nights(36.0, 36.0, 36.0)
        assertTrue(link.state.correctionFactor!!.hi < 45)
        assertEquals(emptyList<String>(), link.state.suggestions.lines())
    }

    @Test
    fun `with nights a stronger factor is suggested only where it is with the nights left out`() {
        factors(45, 45)
        val link = link()
        for (rise in listOf(3.8, 3.8, 4.2, 4.2)) test(rise, hour = 9)
        nights(34.0)
        assertTrue("together they leave out 45", link.state.correctionFactor!!.hi < 45)
        assertEquals("without the night they do not", emptyList<String>(), link.state.suggestions.lines())
        assertEquals("and its page says so, for the whole day", listOf(0 to 1440), link.state.strongerWaits)
        rounds.record.value.readings.forEach { runBlocking { rounds.doNotCount(it.id) } }
        repeat(4) { test(3.6, hour = 9) }
        nights(34.0)
        assertEquals(listOf("0-1440 45 41"), link.state.suggestions.lines())
        assertEquals(emptyList<Pair<Int, Int>>(), link.state.strongerWaits)
    }

    @Test
    fun `nights alone still suggest a weaker factor`() {
        factors(30, 45)
        nights(60.0)
        assertEquals(listOf("0-720 30 33"), link().state.suggestions.lines())
    }

    @Test
    fun `a stronger factor that waits is for its own hours, beside a weaker one suggested for others`() {
        factors(30, 90)
        nights(60.0, 60.0)
        val state = link().state
        assertEquals(listOf("0-720 30 33"), state.suggestions.lines())
        assertEquals(listOf(720 to 1440), state.strongerWaits)
    }

    @Test
    fun `the factor with the nights left out is there for the carb ratio`() {
        val link = link()
        repeat(11) { test(4.0, hour = 9) }
        nights(40.0)
        assertTrue(link.state.correctionFactor!!.margin!! < 10)
        assertTrue(link.state.factorWithoutNights!!.margin!! > 10)
        assertEquals(12, link.state.readings)
    }

    /** A carb ratio round at 2:40 PM: 20 g and 2 units, and [change] mg/dL, worked out by [factor]. */
    private fun ratioTest(day: Int, change: Double, factor: Double = 40.0, counted: Boolean = true) = runBlocking {
        val at = LocalDate.of(2026, 1, day).atTime(14, 40).atZone(ZoneId.systemDefault()).toInstant()
        rounds.add(
            Reading(
                ReadingSource.CARB_RATIO_ROUND, TuningSetting.CARB_RATIO, 20 / CarbRatio.units(2.0, change, factor)!!, ReadingUnit.GRAMS_PER_UNIT, 1.0, at,
                counted = counted, correctionFactor = factor, grams = 20.0, units = 2.0, from = 118.0, to = 118 + change, change = change,
            ),
        )
    }

    @Test
    fun `nights change neither a carb ratio test's value nor whether it counts`() {
        val link = link()
        repeat(6) { test(3.8, hour = 9); test(4.6, hour = 9) } // 42
        ratioTest(15, -22.0, factor = 46.0) // worth over a quarter of the 2 units by 42, and not by 46
        ratioTest(16, 13.0)
        fun values() = link.state.ratioTests.map { it.value }
        val without = values()
        assertEquals(20 / CarbRatio.units(2.0, 13.0, 42.0)!!, without.single(), 1e-9)
        nights(46.0, 46.0, 46.0)
        assertEquals(46.0, link.state.correctionFactor!!.value, 0.0)
        assertEquals(without, values())
    }

    @Test
    fun `a carb ratio round that counted is one of its tests, and the grams he picks are kept`() {
        val link = link()
        assertEquals(20, link.state.ratioCarbs)
        link.ratioCarbs(15)
        assertEquals(15, link().state.ratioCarbs)
        ratioTest(15, 13.0); ratioTest(16, 5.0, counted = false)
        val test = link.state.ratioTests.single()
        assertEquals(LocalDate.of(2026, 1, 15).atTime(14, 40), test.at)
        assertEquals("by the pump's 40 of that hour", 8.83, test.value, 0.01)
        assertEquals("20 g · 118 → 131", test.made)
        assertEquals("and none of the correction factor's", 0, link.state.readings)
    }

    @Test
    fun `Tuning holds each carb ratio test as the correction factor known now makes it`() {
        val link = link()
        (12..14).forEach { ratioTest(it, 20.0) }
        val asKept = 20 / CarbRatio.units(2.0, 20.0, 40.0)!!
        fun ratio() = tuning(null, link.state).first { it.setting == Setting.CarbRatio }.stretches.single { 880 in it }
        assertEquals(asKept, ratio().measured!!.value, 1e-9)
        val loose = ratio().run { possible!!.hi / measured!!.hi }
        repeat(12) { test(6.25, hour = 15) } // 6.25 x 8.0 is 50, and twelve are ±10 %
        val now = 20 / CarbRatio.units(2.0, 20.0, 50.0)!!
        assertEquals(now, ratio().measured!!.value, 1e-9)
        assertTrue("a better known factor moves it less", ratio().run { possible!!.hi / measured!!.hi } < loose)
        // One that is more of its bolus than counts by today's is left out.
        ratioTest(15, -19.0)
        assertEquals("a fall of 0.38 U", 4, link.state.ratioTests.size)
        ratioTest(16, -28.0, factor = 60.0)
        assertEquals("0.47 U by its day's 60, 0.56 by 50", 4, link.state.ratioTests.size)
    }

    @Test
    fun `the pump runs its profile by its own clock`() {
        pumpClockIsAhead(Duration.ofHours(3))
        val link = link()
        test(5.0, hour = 10) // 1 PM to the pump: 8.0
        assertEquals(40.0, link.state.correctionFactor!!.value, 0.0)
    }

    @Test
    fun `a segment the pump's lead moves past midnight is in force on both sides of it`() {
        pumpClockIsAhead(Duration.ofHours(3)) // the pump's midnight is 9 PM on the phone: 10.0 from then
        val link = link()
        test(5.0, hour = 22)
        assertEquals(50.0, link.state.correctionFactor!!.value, 0.0)
        test(5.0, hour = 1)
        assertEquals(50.0, link.state.correctionFactor!!.value, 0.0)
    }

    @Test
    fun `behind the phone, the pump is still in the day before's last segment after midnight`() {
        pumpClockIsAhead(Duration.ofHours(-3)) // the pump's midnight is 3 AM on the phone: 8.0 until then
        val link = link()
        test(5.0, hour = 2)
        assertEquals(40.0, link.state.correctionFactor!!.value, 0.0)
    }

    @Test
    fun `a clock change since the test does not move its hour`() {
        now = Instant.parse("2026-07-20T20:00:00Z") // summer time; the test was in winter, and the pump was set with the phone
        pumpClockIsAhead(Duration.ZERO)
        val link = link()
        test(5.0, hour = 11, minute = 30) // 10.0 until noon, by both clocks. An hour of false lead would read 8.0.
        assertEquals(50.0, link.state.correctionFactor!!.value, 0.0)
    }

    @Test
    fun `the carb ratio kept with a test is used, after a restart too`() {
        test(5.0, hour = 9, carbRatio = 12.0)
        assertEquals(60.0, link().state.correctionFactor!!.value, 0.0)
        val again = TuningRounds(app, ControlIqWatch.of(app), { _, _, _ -> }, {}, Instant::now)
        assertEquals(12.0, again.record.value.readings.single().carbRatio)
    }

    @Test
    fun `without a profile, or the pump's clock, a test with no carb ratio kept counts for nothing yet`() {
        test(5.0, hour = 9)
        forgetPumpClock()
        assertNull(link().state.correctionFactor)
        assertEquals("the profile is still shown", 2, link().state.programmed.size)
        pumpClockIsAhead(Duration.ZERO)
        assertEquals(50.0, link().state.correctionFactor!!.value, 0.0)
        sql("drop table profile_settings")
        val unread = link().state
        assertNull(unread.correctionFactor)
        assertEquals(0, unread.programmed.size + unread.suggestions.size)
        test(5.0, hour = 9, carbRatio = 10.0)
        assertEquals("one that has its own needs neither", 1, link().state.readings)
    }

    @Test
    fun `a test marked as not counted leaves what Tuning shows at once`() {
        repeat(12) { test(5.0, hour = 9) }
        val link = link()
        val before = link.state.correctionFactor!!.margin!!
        runBlocking { rounds.doNotCount(rounds.record.value.readings.first().id) }
        assertEquals(11, link.state.readings)
        assertTrue(link.state.correctionFactor!!.margin!! > before)
        runBlocking { rounds.record.value.readings.forEach { rounds.doNotCount(it.id) } }
        assertNull(link.state.correctionFactor)
        assertEquals(emptyList<String>(), link.state.suggestions.lines())
    }

    @Test
    fun `weak readings alone change nothing`() {
        val link = link()
        repeat(20) { test(9.0, hour = 9, source = ReadingSource.FOLLOW_UP_CORRECTION) }
        assertNull(link.state.correctionFactor)
        assertEquals(emptyList<String>(), link.state.suggestions.lines())
        val source = link.state.sources.single()
        assertEquals("kept, and not counted", listOf("After-test corrections", 20, "90", false), listOf(source.name, source.readings.size, source.value, source.counted))
    }

    @Test
    fun `each source has its readings with their time and value, and counts once there is a test`() {
        test(6.0, hour = 9, source = ReadingSource.FOLLOW_UP_CORRECTION)
        test(4.0, hour = 8)
        test(5.0, hour = 9, minute = 30)
        val (tests, corrections) = link().state.sources
        assertEquals(listOf("Carb-rise tests", "45", true), listOf(tests.name, tests.value, tests.counted)) // halfway between 40 and 50
        assertEquals(listOf(LocalDateTime.of(2026, 1, 15, 8, 0) to 40.0, LocalDateTime.of(2026, 1, 15, 9, 30) to 50.0), tests.readings.map { it.at to it.value })
        assertEquals("After-test corrections" to true, corrections.name to corrections.counted)
    }

    @Test
    fun `corrections that disagree with the tests are not counted, and are again once they agree`() {
        val link = link()
        test(5.0, hour = 9) // 50: 33 to 67
        val alone = link.state.correctionFactor
        repeat(3) { test(2.0, hour = 9, source = ReadingSource.FOLLOW_UP_CORRECTION) }
        fun counted() = link.state.sources.single { it.name == "After-test corrections" }.counted
        assertFalse(counted())
        assertEquals(alone, link.state.correctionFactor)
        test(6.0, hour = 9, source = ReadingSource.FOLLOW_UP_CORRECTION)
        assertTrue(counted())
        assertTrue("they are in the range", link.state.correctionFactor != alone)
    }

    /** A round of [kind] from [day], judged: counted with [value], or spoiled with none. */
    private fun judged(file: TuningFile, id: String, kind: RoundKind, day: Int, reading: Reading?, hour: Int = 9) {
        val at = LocalDate.of(2026, 1, day).atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant()
        val verdict = if (reading == null) Verdict.Spoiled(SpoiledBy.NOT_LEVEL) else Verdict.Counted
        listOf(
            TuningFile.started(id, kind, at), TuningFile.ended(id, Ending(EndedBy.FINISHED, at)), TuningFile.settled(id, emptyList(), emptyList()),
            TuningFile.judged(id, at, verdict, listOfNotNull(reading?.copy(roundId = id, at = at))),
        ).fold(file.read()) { record, line -> file.append(record, line) }
    }

    @Test
    fun `the last test of each setting is its latest that was judged, spoiled or with its value`() {
        val file = TuningFile(TuningRounds.file(app))
        val rise = Reading(ReadingSource.CARB_RISE_TEST, TuningSetting.CORRECTION_FACTOR, 4.0, ReadingUnit.MGDL_PER_GRAM, 1.0, now, carbRatio = 10.0)
        judged(file, "a", RoundKind.CARB_RISE_TEST, 8, null)
        judged(file, "b", RoundKind.CARB_RISE_TEST, 10, rise)
        judged(file, "c", RoundKind.CARB_RATIO, 12, null)
        val link = link()
        assertEquals(
            mapOf(Setting.CorrectionFactor to LastTest(LocalDate.of(2026, 1, 10), 40.0), Setting.CarbRatio to LastTest(LocalDate.of(2026, 1, 12), null, spoiled = true)),
            link.state.lastTests,
        )
        runBlocking { rounds.doNotCount(rounds.record.value.readings.single().id) }
        assertEquals("one he takes out", LastTest(LocalDate.of(2026, 1, 10), null, spoiled = true), link.state.lastTests[Setting.CorrectionFactor])
    }

    @Test
    fun `a spoiled night has the date of its morning, begun before midnight or after it`() {
        val file = TuningFile(TuningRounds.file(app))
        val morning = LastTest(LocalDate.of(2026, 1, 14), null, spoiled = true)
        judged(file, "a", RoundKind.OVERNIGHT_BASAL, 13, null, hour = 23)
        assertEquals(morning, link().state.lastTests[Setting.Basal])
        judged(file, "b", RoundKind.OVERNIGHT_BASAL, 14, null, hour = 1)
        assertEquals(morning, TuningRoundsLink(app, TuningRounds(app, ControlIqWatch.of(app), { _, _, _ -> }, {}, Instant::now), scope, Dispatchers.Unconfined) { now }.state.lastTests[Setting.Basal])
    }

    @Test
    fun `the fast carbs he chose are kept through a restart`() {
        assertEquals(15, link().state.fastCarbs)
        link().fastCarbs(20)
        assertEquals(20, link().state.fastCarbs)
    }

    @Test
    fun `one of several from the engine is snoozed and done here by its subject`() {
        val link = link()
        val (night, day) = listOf("setting:basal_rate:0:0.8 lower", "setting:basal_rate:840:1.0 lower")
        link.snooze(night)
        link.done(day)
        assertEquals(mapOf(night to LocalDate.of(2026, 2, 3)) to setOf(day), link().state.let { it.snoozes to it.done })
        captured("2026-01-20 08:05:00", "[[0, 0.8, 30, 10.0, 110], [720, 1.0, 40, 8.0, 110]]")
        assertEquals(emptySet<String>(), link.state.done)
    }

    @Test
    fun `a snooze lasts fourteen days, through a restart, and can be undone`() {
        repeat(12) { test(5.0, hour = 9) }
        val link = link()
        val (night, day) = link.state.suggestions.map { it.subject }
        link.snooze(night)
        assertEquals(listOf(day), link.state.shown.map { it.subject })
        assertEquals(mapOf(night to LocalDate.of(2026, 2, 3)), link().state.snoozes)
        link.restore(night)
        assertEquals(listOf(night, day), link.state.shown.map { it.subject })
        link.snooze(night)
        now = Instant.parse("2026-02-03T20:00:00Z")
        assertEquals(listOf(night, day), link.state.shown.map { it.subject })
    }

    @Test
    fun `done waits for the pump's settings, and comes back if they have not moved`() {
        repeat(12) { test(5.0, hour = 9) }
        val link = link()
        link.done(link.state.shown.first().subject)
        assertEquals(listOf("720-1440 40 44"), link.state.shown.lines())
        captured("2026-01-20 08:05:00", "[[0, 0.8, 30, 10.0, 110], [720, 1.0, 40, 8.0, 110]]")
        assertEquals(listOf("0-720 30 33", "720-1440 40 44"), link.state.shown.lines())
        link.done(link.state.shown.first().subject)
        captured("2026-01-20 08:10:00", "[[0, 0.8, 33, 10.0, 110], [720, 1.0, 40, 8.0, 110]]")
        assertEquals("the next step is a new suggestion", listOf("0-720 33 36", "720-1440 40 44"), link.state.shown.lines())
    }
}
