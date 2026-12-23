package com.harmonichq.android

import android.Manifest
import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.data.HarmonicData
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.history.BadHistory
import com.harmonichq.suggestions.ProfileSegment
import com.harmonichq.suggestions.PumpProfile
import com.harmonichq.suggestions.SuggestionInputs
import com.harmonichq.suggestions.SuggestionLimits
import com.jwoglom.controlx2.MainActivity
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.itemLruCache
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQSleepScheduleResponse.SleepSchedule
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CGMGlucoseAlertSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQSleepScheduleResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentEGVGuiDataResponse
import io.mockk.mockk
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters
import java.util.TimeZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Each two kinds of round in the running app: while one is there, the other cannot start. Every value is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class OneRoundAtATimeTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val zone = TimeZone.getDefault()
    private val pumpX2Log = PumpX2Log()
    @get:Rule
    val rule = createEmptyComposeRule()

    /** A Thursday at bedtime. */
    private var now = LocalDate.now().minusDays(12).with(TemporalAdjusters.previousOrSame(DayOfWeek.THURSDAY)).atTime(22, 32).toInstant(ZoneOffset.UTC)
    private var reading = GlucoseReading(now.toEpochMilli(), 118, null)
    private val feed = object : GlucoseFeed {
        override val changes = MutableStateFlow<GlucoseReading?>(null)
        override fun latest() = reading
        override fun since(sinceMs: Long) = listOf(reading).filter { it.timeMs >= sinceMs }
    }
    private var pumpSays = true
    private var seq = 100L

    private lateinit var controlIq: ControlIqWatch
    private lateinit var pump: BedtimePump
    private lateinit var rise: CarbRiseTest
    private lateinit var night: OvernightBasalRound
    private lateinit var ratio: CarbRatioRound

    /** A kind of round, as this test uses it: the setting whose page has its Start test, none for the night, and what he does. */
    private class Kind(val setting: String?, val start: suspend () -> Boolean, val canStart: suspend () -> Boolean, val shows: () -> Boolean, val end: () -> Unit, val reports: () -> Boolean, val answer: () -> Unit)

    private val carbRise = Kind("Correction factor", { rise.start(15) }, { rise.check(); rise.state.canStart }, { rise.state.round != null }, { rise.end() }, { rise.state.report?.ready == true }, { rise.save(null) })
    private val overnight = Kind(null, { night.start() }, { night.check(); night.state.canStart }, { night.state.round != null }, { night.end() }, { night.state.report?.ready == true }, { night.save(null) })
    private val carbRatio = Kind("Carb ratio", { ratio.start(20) }, { ratio.check(); ratio.state.canStart }, { ratio.state.round != null }, { ratio.end() }, { ratio.state.report?.ready == true }, { ratio.save(null) })

    @Before
    fun setUp() {
        mockk<Runnable>() // before the first database: the tests after this could not attach mockk to this JVM
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        BadHistory.newProcess()
        itemLruCache.evictAll()
        field(HarmonicData::class.java, "pumpClock").set(HarmonicData, null)
        Prefs(app).setCurrentPumpSid(SID)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        SQLiteDatabase.openOrCreateDatabase(HarmonicData.storeFile(app), null).use {
            it.execSQL("create table carb_entries (id integer primary key, t text not null, grams real, certainty text not null, source text not null, note text, created_at text not null)")
        }
        app.getSharedPreferences("harmonic-tuning", 0).edit().putBoolean("ask at bedtime", true).commit()
        newProcess()
    }

    @After
    fun tearDown() {
        ShadowLooper.idleMainLooper()
        BadHistory.newProcess()
        pumpX2Log.restore()
        endRounds()
        field(TuningRounds::class.java, "instance").set(null, null)
        TimeZone.setDefault(zone)
    }

    private fun field(of: Class<*>, name: String) = of.getDeclaredField(name).apply { isAccessible = true }

    /** The three rounds over one made-up pump and sensor, each asking the others as the app's own do. */
    private fun newProcess() {
        endRounds()
        controlIq = ControlIqWatch(ControlIqWatch.file(app), { true }, { now }, { Duration.between(Instant.EPOCH, now) }, { HarmonicData.pumpClock(app) }, { answers() })
        val rounds = TuningRounds(app, controlIq, { _, _, _ -> error("nothing is logged") }, {}, { now })
        field(TuningRounds::class.java, "instance").set(null, rounds)
        val sources = CarbRiseTest.Sources(
            feed, { true }, { false }, { 0 }, { false }, { 0.0 },
            history = { SuggestionInputs(it, emptyList(), emptyList(), emptyList(), emptyList(), PumpProfile(listOf(ProfileSegment(0, 0.85, 40.0, 10.0, 110.0))), SuggestionLimits(10.0)) },
            carbRatio = { 10.0 }, endSuggestion = {}, estimate = { null },
        )
        fun of(kind: RoundKind) = RoundSources(
            sources, pumpClock = { HarmonicData.pumpClock(app) }, preBolusPending = { false }, otherRound = { anotherRound(app, kind) }, basal = { _, _ -> emptyList() }, correctionFactor = { 40.0 },
        )
        pump = OvernightBasalRound.pump(app, { now }) {}
        rise = CarbRiseTest(app, rounds, controlIq, sources, { anotherRound(app, RoundKind.CARB_RISE_TEST) }) { now }
        night = OvernightBasalRound(app, rounds, controlIq, pump, OvernightBasalRound.Sources(of(RoundKind.OVERNIGHT_BASAL), MutableStateFlow(false)) { emptyList() }) { now }
        ratio = CarbRatioRound(app, rounds, controlIq, CarbRatioRound.Sources(of(RoundKind.CARB_RATIO)) { _, _ -> false }) { now }
        for (round in listOf(rise, night, ratio)) field(round.javaClass, "instance").set(null, round)
        val none = SleepSchedule(0, 0, 0, 0)
        pump.onPumpMessage(ControlIQSleepScheduleResponse(none, none, none, none))
        moment()
    }

    private fun answers() {
        val pumpTime = now.epochSecond - 1199145600L
        HarmonicData.pumpClockRead(app, pumpTime, now)
        controlIq.onPumpMessage(ControlIQInfoV2Response(pumpSays, 150, 1, 40, 0, 0, 0, 0, 0, 0, 0, 0))
        pump.onPumpMessage(CGMGlucoseAlertSettingsResponse(200, 1, 60, 0, 70, 1, 30, 0))
        pump.onPumpMessage(CurrentEGVGuiDataResponse(pumpTime, 118, 1, 0))
    }

    /** The pump's basal record, the profile's rate: a round is settled once the history reaches its end. */
    private fun history() = ByteArray(26).let { b ->
        fun put(i: Int, v: Long, n: Int) = repeat(n) { b[i + it] = (v shr (8 * it)).toByte() }
        val at = now.epochSecond - 1199145600L
        put(0, 279, 2); put(2, at, 4); put(6, seq, 4); put(10, 1, 2); put(14, 850, 2); put(16, 850, 2)
        runBlocking { HistoryLogDatabase.getDatabase(app).historyLogDao().insert(HistoryLogItem(seq, SID, 279, b, at, LocalDateTime.now(), LocalDateTime.now())) }
        seq++
    }

    /** A minute on, with a reading, the pump's answer, its history, and a look by each round. */
    private fun moment() {
        now += Duration.ofMinutes(1)
        reading = GlucoseReading(now.toEpochMilli(), 118, null)
        answers()
        history()
        ShadowLooper.idleMainLooper()
        runBlocking { TuningRounds.historyStored() }
        val looks = CoroutineScope(Dispatchers.Main).launch { rise.look(); night.look(); ratio.look() }
        val end = System.nanoTime() + 10_000_000_000
        while (!looks.isCompleted) {
            check(System.nanoTime() < end) { "never looked" }
            ShadowLooper.idleMainLooper()
            Thread.sleep(1)
        }
    }

    private fun nextEvening() { now = now.atZone(ZoneOffset.UTC).toLocalDate().plusDays(1).atTime(22, 32).toInstant(ZoneOffset.UTC); repeat(2) { moment() } }

    /** In the app, [other]'s Start test is dark, the night is not offered, and Start starts nothing, until [first] is over. */
    private fun keepsOut(first: Kind, other: Kind) = ActivityScenario.launch(MainActivity::class.java).use {
        other.setting?.let {
            rule.onNodeWithContentDescription("Insights").performClick()
            rule.onNodeWithText("Tuning", useUnmergedTree = true).performClick()
            rule.onNodeWithText(it).performScrollTo().performClick()
        }
        fun out(at: String) {
            rule.waitForIdle()
            if (other.setting != null) rule.onNodeWithText("Start test").performScrollTo().assertIsNotEnabled() else assertFalse(at, night.state.offered)
            assertFalse("$at, in its open panel", runBlocking { other.canStart() })
            assertFalse(at, runBlocking { other.start() })
            assertFalse(at, other.shows())
        }
        assertTrue(runBlocking { first.start() })
        moment(); assertTrue(first.shows())
        out("step 1")
        pumpSays = false; moment()
        out("step 2")
        now += Duration.ofMinutes(1); first.end(); repeat(5) { moment() }
        assertTrue("on Now", first.shows()); assertTrue("its report", first.reports())
        out("ended, Control-IQ off")
        first.answer(); moment()
        out("answered, Control-IQ off")
        pumpSays = true; repeat(2) { moment() }
        assertFalse(first.shows())
        if (other.setting != null) rule.onNodeWithText("Start test").performScrollTo().assertIsEnabled() else assertTrue(night.state.offered)

        // The report unanswered, with Control-IQ on. A night starts once an evening.
        nextEvening()
        assertTrue(runBlocking { first.start() }); pumpSays = false; moment(); now += Duration.ofMinutes(1); first.end(); repeat(5) { moment() }; pumpSays = true; moment()
        assertTrue(!first.shows() && first.reports())
        out("not answered")
        first.answer(); moment()
        assertTrue(runBlocking { other.canStart() })
        assertTrue(runBlocking { other.start() })
        assertTrue(other.shows())
        other.end(); moment()
        assertFalse(other.shows())
        nextEvening()
    }

    @Test
    fun `the carb-rise test and the carb ratio round`() {
        keepsOut(carbRatio, carbRise)
        keepsOut(carbRise, carbRatio)
    }

    @Test
    fun `the overnight basal round and the carb ratio round`() {
        keepsOut(overnight, carbRatio)
        keepsOut(carbRatio, overnight)
    }

    @Test
    fun `the carb-rise test and the overnight basal round`() {
        keepsOut(overnight, carbRise)
        keepsOut(carbRise, overnight)
    }

    private companion object { const val SID = 90_004 }
}
