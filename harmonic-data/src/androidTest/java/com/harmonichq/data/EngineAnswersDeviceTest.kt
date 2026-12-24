package com.harmonichq.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.harmonichq.ui.components.Tab
import com.harmonichq.ui.day.DayState
import com.harmonichq.ui.day.Prompt
import com.harmonichq.ui.day.PromptAnswer
import com.harmonichq.ui.overview.Window
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

/**
 * Day, Overview and Insights on Android itself, on a copy of the engine's synthetic database as the
 * phone's store, which Python hands over at the first write: the answers, a restart opening on the
 * saved ones, new answers after carbs are logged and a prompt is answered, Insights'
 * decisions, and carbs logged while Insights is worked out.
 */
@RunWith(AndroidJUnit4::class)
class EngineAnswersDeviceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val main = InstrumentationRegistry.getInstrumentation()
    private val june30 = LocalDate.of(2024, 6, 30)

    @Before
    fun syntheticStore() {
        val store = HarmonicData.storeFile(context)
        store.parentFile!!.listFiles()!!.forEach { it.delete() }
        InstrumentationRegistry.getInstrumentation().context.assets.open("harmonic.sqlite").use { from ->
            store.outputStream().use { from.copyTo(it) }
        }
        HarmonicData.prefs(context).edit().clear().commit()
        HarmonicData.onScreen(true)
    }

    @After
    fun offScreen() {
        HarmonicData.open(null)
        HarmonicData.onScreen(false)
    }

    private fun <T> onMain(read: () -> T): T {
        var value: Any? = null
        main.runOnMainSync { value = read() }
        @Suppress("UNCHECKED_CAST")
        return value as T
    }

    private fun <T : Any> waitFor(what: String, read: () -> T?): T {
        val deadline = System.currentTimeMillis() + 180_000
        while (System.currentTimeMillis() < deadline) {
            onMain(read)?.let { return it }
            Thread.sleep(100)
        }
        error("no $what in 3 minutes")
    }

    @Test
    fun overviewAnswersEveryWindowAndARestartOpensOnThem() {
        HarmonicData.open(Tab.Overview)
        val overview = onMain { EngineOverview(Engine(context)) }
        waitFor("Overview") { overview.takeIf { !it.updating } }
        val answers = Window.entries.associateWith { w -> onMain { overview.answer(w)!! } }
        assertEquals(98.6, answers.getValue(Window.Days14).outcomes.metrics.tir!!, 0.0)
        // The disputed reading has no value, so it is not counted.
        assertEquals(4032, answers.getValue(Window.Days14).outcomes.metrics.nReadings)
        assertEquals(99.4, answers.getValue(Window.Days30).outcomes.metrics.tir!!, 0.0)
        assertEquals(48, answers.getValue(Window.Days90).basal.size)

        // The app starts again: the saved answers are the same answers, and current.
        val again = onMain { EngineOverview(Engine(context)) }
        Window.entries.forEach { w -> assertEquals(answers[w], waitFor("$w saved answer") { again.answer(w) }) }
        assertEquals(false, onMain { again.updating })
    }

    @Test
    fun dayOpensOnTheLatestDayAndFollowsWrites() = runBlocking {
        HarmonicData.open(Tab.Day)
        val day = onMain { EngineDay(PhoneDayEngine(context), today = { LocalDate.of(2024, 7, 2) }) }
        val latest = waitFor("latest day") { day.state.latest }
        assertEquals(june30, latest)
        assertEquals(YearMonth.of(2024, 5), onMain { day.state.first })

        main.runOnMainSync { day.open(june30); day.month(YearMonth.of(2024, 6)) }
        val answered = waitFor("Sun 30 June") { day.state.days[june30] }
        // 288 readings, one of them disputed (its records disagree): it is drawn as a gap.
        assertEquals(287, answered.timeline.cgm.size)
        assertEquals(3, answered.timeline.boluses.size)
        waitFor("June's picker") { day.state.navigator[YearMonth.of(2024, 6)] }

        // Carbs logged now: the day on screen is computed again with them.
        val at = LocalDateTime.of(2024, 6, 30, 15, 0)
        HarmonicData.logCarbs(context, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), 30.0)
        val logged = waitFor("the logged carbs") { day.state.days[june30]?.carbEntries?.takeIf { it.isNotEmpty() } }
        assertEquals(listOf(at to 30.0), logged.map { it.t to it.grams })

        // A low's question answered with carbs: they are logged at the low, as the website does.
        val low = Prompt(Prompt.LOW, LocalDateTime.of(2024, 6, 30, 3, 0), 62.0, LocalDateTime.of(2024, 6, 30, 3, 0), "", null, 0.5, emptyList(), null)
        assertTrue(runBlocking(Dispatchers.Main) { day.answer(low, PromptAnswer.Carbs(15)) })
        val both = waitFor("the low's carbs") { day.state.days[june30]?.carbEntries?.takeIf { it.size == 2 } }
        assertEquals(listOf(low.anchorT to "low-prompt", at to "manual"), both.map { it.t to it.source })
        assertEquals(DayState(today = LocalDate.of(2024, 7, 2)).targetRange, onMain { day.state.targetRange })
        waitFor("Day caught up") { day.takeIf { !it.updating } }
        Unit
    }

    @Test
    fun insightsWaitsWhileHarmonicIsAwayAndGoesOnWhenItIsBack() = runBlocking {
        val engine = PhoneInsightsEngine(context)
        HarmonicData.onScreen(false)
        val insights = async(Dispatchers.Default) { engine.read() }
        delay(6_000)
        assertFalse(insights.isCompleted)
        assertFalse(engine.saved().current)
        HarmonicData.onScreen(true)
        withTimeout(120_000) { insights.await() }
        assertTrue(engine.saved().current)
    }

    @Test
    fun noChangeIsLookedForWhileHarmonicIsAway() = runBlocking {
        HarmonicData.followChanges(context) // the history is handed over
        var followed = 0
        val following = async(Dispatchers.Default) { runCatching { while (true) { HarmonicData.followChanges(context); followed++ } }.exceptionOrNull() }
        delay(1_000)
        assertFalse(following.isCompleted)
        HarmonicData.onScreen(false)
        assertTrue(withTimeout(5_000) { following.await() } is EngineStopped)
        assertTrue(followed > 0)
        // It goes on once Harmonic is back.
        HarmonicData.onScreen(true)
        HarmonicData.followChanges(context)
    }

    @Test
    fun aDayAndAMonthAreReadAtOnceBesideInsights() = runBlocking {
        val insights = async(Dispatchers.Default) { PhoneInsightsEngine(context).read() }
        delay(200)
        val engine = PhoneDayEngine(context)
        assertTrue(engine.day(LocalDate.of(2024, 6, 10)).timeline.cgm.isNotEmpty())
        assertTrue(engine.navigator(YearMonth.of(2024, 5)).days.any { it.hasData })
        assertFalse(insights.isCompleted)
        insights.await()
        Unit
    }

    @Test
    fun carbsAreLoggedWhileInsightsIsWorkedOut() = runBlocking {
        val insights = async(Dispatchers.Default) { Engine(context).insights(saved = false) }
        delay(200)
        withTimeout(10_000) { HarmonicData.logCarbs(context, System.currentTimeMillis(), 30.0) }
        assertTrue(insights.await().value!!.answers.guidance.candidates.isNotEmpty())
    }

    @Test
    fun aRefusedSnoozeHasInsightsWorkedOutAgain() = runBlocking {
        val engine = PhoneInsightsEngine(context)
        engine.read()
        assertTrue(engine.saved().current)
        assertTrue(runCatching { engine.decide(Decision.Snooze("setting:basal_rate", "of an older card")) }.isFailure)
        assertFalse(engine.saved().current)
        assertNotNull(engine.saved().value)
    }

    @Test
    fun aSnoozeAndItsUndoingAreSaved() {
        val insights = onMain { EngineInsights(PhoneInsightsEngine(context)) }
        val basal = "setting:basal_rate"
        fun candidate() = insights.answers?.guidance?.candidates?.first { it.subject == basal }
        assertEquals(true, waitFor("Insights") { candidate() }.queued)
        assertEquals("carb_ratio-all-20240616080000", onMain { insights.answers!!.changes.activeId })

        // Snooze shows at once, then the engine's answer says the same.
        main.runOnMainSync { insights.snooze(basal) }
        assertEquals(true to false, onMain { candidate()!!.setAside to candidate()!!.queued })
        val shown = onMain { insights.answers }
        waitFor("the engine's snooze") { insights.answers?.takeIf { it !== shown } }
        assertEquals(true, onMain { candidate()!!.setAside })

        main.runOnMainSync { insights.restore(basal) }
        assertEquals(false to true, onMain { candidate()!!.setAside to candidate()!!.queued })
        val restored = onMain { insights.answers }
        waitFor("the engine's restore") { insights.answers?.takeIf { it !== restored } }
        assertEquals(false to true, onMain { candidate()!!.setAside to candidate()!!.queued })

        // The app starts again: it opens on the answers last read.
        val again = onMain { EngineInsights(PhoneInsightsEngine(context)) }
        assertEquals(false, waitFor("saved Insights") { again.answers }.guidance.candidates.first { it.subject == basal }.setAside)
    }
}
