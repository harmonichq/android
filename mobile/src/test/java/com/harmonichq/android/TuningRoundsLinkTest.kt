package com.harmonichq.android

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.data.HarmonicData
import com.harmonichq.ui.insights.SettingSuggestion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

/** Tuning's correction factor from the rounds' own record and the engine's store, both made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class TuningRoundsLinkTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private var today = LocalDate.of(2026, 1, 20)
    private val scope = CoroutineScope(Dispatchers.Unconfined + Job())
    private val rounds by lazy { TuningRounds(app, ControlIqWatch.of(app), { _, _, _ -> }, Instant::now) }

    /** As the app has it after each start. */
    private fun link() = TuningRoundsLink(app, rounds, scope, Dispatchers.Unconfined) { today }

    @Before
    fun setUp() {
        sql("create table profile_settings (captured_at text, idp integer, active_idp integer, dia_min integer, segments_json text)")
        pumpClockIsAhead(Duration.ZERO)
        captured("2026-01-20 08:00:00", "[[0, 0.8, 30, 10.0, 110], [720, 1.0, 40, 8.0, 110]]")
    }

    @After
    fun tearDown() {
        scope.coroutineContext[Job]!!.cancel()
        for ((of, name) in listOf(HarmonicData::class.java to "pumpClock", ControlIqWatch::class.java to "instance")) of.getDeclaredField(name).apply { isAccessible = true }.set(null, null)
    }

    private fun sql(sql: String, vararg values: Any) = SQLiteDatabase.openOrCreateDatabase(HarmonicData.storeFile(app), null).use { it.execSQL(sql, values) }

    /** A sync captured the pump's settings. */
    private fun captured(at: String, segments: String) {
        sql("insert into profile_settings values (?, 1, 1, 300, ?)", at, segments)
        @Suppress("UNCHECKED_CAST")
        (HarmonicData::class.java.getDeclaredField("written").apply { isAccessible = true }.get(HarmonicData) as MutableStateFlow<Long>).value++
    }

    private fun pumpClockIsAhead(by: Duration) = Instant.now().let { now ->
        HarmonicData.pumpClockRead(app, LocalDateTime.ofInstant(now + by, ZoneId.systemDefault()).toEpochSecond(ZoneOffset.UTC) - 1199145600L, now)
    }

    /** A carb-rise test at [hour] on the phone's clock found that a gram raises glucose by [rise]. */
    private fun test(rise: Double, hour: Int, source: ReadingSource = ReadingSource.CARB_RISE_TEST) = runBlocking {
        rounds.add(Reading(source, TuningSetting.CORRECTION_FACTOR, rise, ReadingUnit.MGDL_PER_GRAM, 1.0, LocalDate.of(2026, 1, 15).atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant()))
    }

    private fun List<SettingSuggestion>.lines() = map { "${it.startMin}-${it.endMin} ${it.current.toInt()} ${it.suggested.toInt()}" }

    @Test
    fun `with no rounds it has the programmed settings alone`() {
        val state = link().state
        assertEquals(listOf(0 to 30, 720 to 40), state.programmed.map { it.startMinutes to it.correction })
        assertEquals(listOf(800 to 10_000L, 1_000 to 8_000L), state.programmed.map { it.basalMilliunits to it.carbRatioThousandths })
        assertNull(state.correctionFactor)
        assertEquals(0, state.tests + state.suggestions.size)
    }

    @Test
    fun `each test counts at the carb ratio of its hour, and each segment outside the range is suggested a step`() {
        val link = link()
        repeat(6) { test(5.0, hour = 9); test(6.25, hour = 15) } // 5 x 10.0 and 6.25 x 8.0 are 50, 44 to 56
        assertEquals(50.0, link.state.correctionFactor!!.value, 0.0)
        assertEquals(12, link.state.tests)
        assertEquals(listOf("0-720 30 33", "720-1440 40 44"), link.state.suggestions.lines())
    }

    @Test
    fun `the pump runs its profile by its own clock`() {
        pumpClockIsAhead(Duration.ofHours(3))
        val link = link()
        test(5.0, hour = 10) // 1 PM to the pump: 8.0
        assertEquals(40.0, link.state.correctionFactor!!.value, 0.0)
    }

    @Test
    fun `weak readings alone change nothing`() {
        val link = link()
        repeat(20) { test(9.0, hour = 9, source = ReadingSource.RESCUE_CARBS) }
        assertNull(link.state.correctionFactor)
        assertEquals(emptyList<String>(), link.state.suggestions.lines())
    }

    @Test
    fun `a snooze lasts fourteen days, through a restart, and can be undone`() {
        repeat(12) { test(5.0, hour = 9) }
        val link = link()
        val (night, day) = link.state.suggestions.map { it.subject }
        link.snooze(night)
        assertEquals(listOf(day), link.state.suggestions.map { it.subject })
        val again = link().state
        assertEquals(listOf(night to LocalDate.of(2026, 2, 3)), again.snoozed.map { it.suggestion.subject to it.until })
        link.restore(night)
        assertEquals(listOf(night, day), link.state.suggestions.map { it.subject })
        link.snooze(night)
        today = LocalDate.of(2026, 2, 3)
        assertEquals(listOf(night, day), link.state.suggestions.map { it.subject })
    }

    @Test
    fun `done waits for the pump's settings, and comes back if they have not moved`() {
        repeat(12) { test(5.0, hour = 9) }
        val link = link()
        link.done(link.state.suggestions.first().subject)
        assertEquals(listOf("720-1440 40 44"), link.state.suggestions.lines())
        captured("2026-01-20 08:05:00", "[[0, 0.8, 30, 10.0, 110], [720, 1.0, 40, 8.0, 110]]")
        assertEquals(listOf("0-720 30 33", "720-1440 40 44"), link.state.suggestions.lines())
        link.done(link.state.suggestions.first().subject)
        captured("2026-01-20 08:10:00", "[[0, 0.8, 33, 10.0, 110], [720, 1.0, 40, 8.0, 110]]")
        assertEquals("the next step is a new suggestion", listOf("0-720 33 36", "720-1440 40 44"), link.state.suggestions.lines())
    }
}
