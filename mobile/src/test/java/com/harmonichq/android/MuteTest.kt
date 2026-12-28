package com.harmonichq.android

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.PumpLink
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.settings.SuggestionSettings
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.models.ApiVersion
import com.jwoglom.pumpx2.pump.messages.models.KnownApiVersion
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQSleepScheduleRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQSleepScheduleResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQSleepScheduleResponse.SleepSchedule
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.util.TimeZone

/** Mute (#377): when it is a muted time, what his switches do to one another, and its one start from the pump's Sleep schedule. Every value is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class MuteTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val zone = TimeZone.getDefault()
    private var now = Instant.parse("2026-03-10T23:30:00Z")
    private val asked = mutableListOf<Message>()
    private val feed = object : GlucoseFeed {
        override val changes = MutableStateFlow<GlucoseReading?>(null)
        override fun latest() = changes.value
        override fun since(sinceMs: Long) = listOfNotNull(changes.value)
    }
    private val pump = object : PumpLink {
        override val connected = true
        override val bolusAllowed = false
        override val controlX2Pending = false
        override val pumpSid = 90_002
        override val apiVersion: ApiVersion = KnownApiVersion.API_V2_5.get()
        override fun send(message: Message) = error("nothing is sent")
        override fun sendBolus(request: InitiateBolusRequest) = error("nothing is sent")
    }

    @Before fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        process()
    }

    @After fun tearDown() {
        HarmonicSuggestions.useForTesting(HarmonicSuggestions.Sources())
        TimeZone.setDefault(zone)
    }

    /** The app started, with what the phone kept. The pump answers nothing at a reading, so none is worked out. */
    private fun process() {
        HarmonicSuggestions.useForTesting(HarmonicSuggestions.Sources(now = { now }, feed = { feed }, pump = pump, requests = { null }, askPump = { _, messages -> asked += messages }))
        HarmonicSuggestions.start(app)
    }

    private val link get() = HarmonicSuggestions.settings(app)
    private val set get() = link.settings
    /** On or off, then Mute bolus notifications and Mute carb notifications. */
    private fun switches() = set.run { listOf(mute, muteBoluses, muteCarbs) }

    @Test fun `it is muted from Start up to End, by the phone's clock`() {
        val muted = HarmonicSuggestions.Sources().quiet
        fun hours(s: SuggestionSettings, vararg at: String) = at.map { muted(s, Instant.parse("2026-03-10T${it}Z")) }
        val night = SuggestionSettings(mute = true, muteStart = LocalTime.of(23, 0), muteEnd = LocalTime.of(9, 0))
        assertEquals(listOf(false, true, true, true, false, false), hours(night, "22:59:59", "23:00:00", "00:00:00", "08:59:59", "09:00:00", "12:00:00"))
        val day = night.copy(muteStart = LocalTime.of(1, 0))
        assertEquals(listOf(false, true, true, false, false), hours(day, "00:59:59", "01:00:00", "08:59:59", "09:00:00", "23:30:00"))
        assertEquals(listOf(false, false), hours(night.copy(mute = false), "23:30:00", "02:00:00"))
        TimeZone.setDefault(TimeZone.getTimeZone("GMT-08:00"))
        assertEquals("three in the afternoon there", listOf(false, true), hours(night, "23:00:00", "07:00:00"))
    }

    @Test fun `Mute is never on with nothing muted`() {
        link.turnMute(true)
        assertEquals("as it starts", listOf(true, true, false), switches())
        link.turnMuteBoluses(false)
        assertEquals("the second of the two off", listOf(false, false, false), switches())
        link.turnMute(true)
        assertEquals(listOf(true, true, false), switches())
        link.turnMuteCarbs(true); link.turnMuteBoluses(false)
        assertEquals(listOf(true, false, true), switches())
        link.turnMute(false); link.turnMute(true)
        assertEquals("one that is on is kept", listOf(true, false, true), switches())
        link.muteFrom(LocalTime.of(22, 15)); link.muteUntil(LocalTime.of(6, 45))
        val before = set
        process()
        assertEquals("after a restart", before, set)
        link.turnMuteCarbs(false)
        process()
        assertEquals(listOf(false, false, false), switches())
    }

    private fun on(start: Int, end: Int, days: Int = 127) = SleepSchedule(1, days, start, end)
    private val none = SleepSchedule(0, 0, 0, 0)
    private fun pumpSays(vararg s: SleepSchedule) {
        val all = s.toList() + List(4 - s.size) { none }
        HarmonicSuggestions.onPumpMessage(ControlIQSleepScheduleResponse(all[0], all[1], all[2], all[3]))
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** As the update leaves it. */
    private fun fresh() {
        HarmonicSuggestions.stop()
        app.getSharedPreferences("harmonic-suggestions", 0).edit().clear().commit()
        process()
    }

    private fun startsFrom(vararg s: SleepSchedule): Pair<LocalTime, LocalTime>? { fresh(); pumpSays(*s); return set.run { (muteStart to muteEnd).takeIf { mute } } }
    private fun hours(from: Int, to: Int) = LocalTime.of(from / 60, from % 60) to LocalTime.of(to / 60, to % 60)

    @Test fun `it starts from the pump's Sleep schedule`() {
        assertFalse("before the pump has said", set.mute)
        val eleven = on(23 * 60, 9 * 60)
        assertEquals(hours(23 * 60, 9 * 60), startsFrom(eleven))
        assertEquals("boluses alone", listOf(true, true, false), switches())
        assertEquals("the later start, whatever its days", hours(30, 8 * 60), startsFrom(eleven, on(30, 8 * 60, days = 1)))
        assertEquals("one that is off", hours(23 * 60, 9 * 60), startsFrom(eleven, SleepSchedule(0, 127, 60, 8 * 60)))
        assertEquals("all day, 23 hours, and from 1 PM", hours(23 * 60, 9 * 60), startsFrom(on(60, 60), on(60, 0), on(13 * 60, 15 * 60), eleven))
        assertEquals("from 6 PM and to 3 AM", hours(3 * 60, 15 * 60), startsFrom(on(18 * 60, 6 * 60), on(3 * 60, 15 * 60)))
        assertEquals(null, startsFrom(on(17 * 60 + 59, 60), on(3 * 60 + 1, 9 * 60)))
        assertEquals("with none, off", null, startsFrom())
    }

    @Test fun `it starts from the pump once`() {
        startsFrom(on(23 * 60, 9 * 60))
        pumpSays(on(22 * 60, 6 * 60))
        process(); pumpSays(on(22 * 60, 6 * 60))
        assertEquals(hours(23 * 60, 9 * 60), set.run { muteStart to muteEnd })
        startsFrom()
        pumpSays(on(22 * 60, 6 * 60))
        assertFalse("nor after an answer with none", set.mute)
        fresh(); link.turnMute(true); link.muteUntil(LocalTime.of(5, 0)); pumpSays(on(22 * 60, 6 * 60))
        assertEquals("what he set by hand stays", hours(23 * 60, 5 * 60), set.run { muteStart to muteEnd })
        fresh(); link.turnMute(false); pumpSays(on(22 * 60, 6 * 60))
        assertFalse(set.mute)
    }

    private fun readingAsksForSchedules(): Boolean {
        asked.clear()
        now += Duration.ofMinutes(5)
        feed.changes.value = GlucoseReading(now.toEpochMilli(), 120, Trend.FLAT)
        // The reading before it may still be at work.
        val end = System.nanoTime() + 10_000_000_000
        while (asked.isEmpty()) {
            check(System.nanoTime() < end) { "the reading never asked the pump" }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            Thread.sleep(5)
        }
        return asked.any { it is ControlIQSleepScheduleRequest }
    }

    @Test fun `each reading asks the pump until it answers, and none after`() {
        assertTrue(readingAsksForSchedules())
        assertTrue(readingAsksForSchedules())
        pumpSays()
        assertFalse(readingAsksForSchedules())
        fresh(); link.turnMute(true)
        assertFalse("set by hand", readingAsksForSchedules())
    }
}
