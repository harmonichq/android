package com.harmonichq.android

import com.harmonichq.meals.Candy
import com.harmonichq.meals.Had
import android.database.sqlite.SQLiteDatabase
import androidx.lifecycle.MutableLiveData
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.clock.PumpClock
import com.harmonichq.bolus.Later
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.PumpLink
import com.harmonichq.bolus.Quote
import com.harmonichq.data.HarmonicData
import com.harmonichq.data.PreBolusRecord
import com.harmonichq.history.BadHistory
import com.harmonichq.suggestions.Bolus
import com.harmonichq.suggestions.CarbsAnswer
import com.harmonichq.suggestions.CarbsLeft
import com.harmonichq.suggestions.Comparison
import com.harmonichq.suggestions.ForecastAnswer
import com.harmonichq.suggestions.InsulinLeft
import com.harmonichq.suggestions.Standing
import com.harmonichq.ui.now.BasalStep
import com.harmonichq.ui.pump.DeliveredBolus
import com.harmonichq.ui.now.CarbsOnBoard
import com.harmonichq.ui.now.Compared
import com.harmonichq.ui.now.ForecastNow
import com.harmonichq.ui.now.HarmonicAnswer
import com.harmonichq.ui.now.InsulinOnBoard
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.now.PreBolus
import com.harmonichq.ui.now.RunningExtended
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.db.historylog.HistoryLogDatabase
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.itemLruCache
import com.jwoglom.controlx2.shared.util.pumpTimeToLocalTz
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.models.ApiVersion
import com.jwoglom.pumpx2.pump.messages.models.KnownApiVersion
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BasalDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusRequestedMsg1HistoryLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.json.JSONObject
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import com.harmonichq.ui.pump.PumpLink as DevicesLink
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.shell.HarmonicApp
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowLooper
import org.robolectric.annotation.Config

/** Now as the app feeds it: Dexcom's readings, the pump's bolus history and the bolus layer. Every value is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ControlX2NowTest {
    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private var clockMs = 1_700_000_000_000L
    private val feed = FakeFeed()
    private val history = MutableLiveData<List<HistoryLogItem>>()
    private var requests: BolusRequests? = null
    private val carbLog = mutableListOf<Pair<Long, Int>>()
    private val ate = mutableListOf<Pair<Long, Had>>()
    private var carbLogFails = false
    private var logHold: CompletableDeferred<Unit>? = null

    private var harmonic: suspend () -> Comparison = { answer }
    private var standing: Standing = Standing.None
    private var carbsLeft: CarbsLeft? = null
    private var insulinLeft: InsulinLeft? = null
    private var standingAsked = 0
    private val askedGrams = mutableListOf<Int>()
    private val askedTargets = mutableListOf<Int>()
    private val askedPreBolus = mutableListOf<String?>()
    private val kept = mutableListOf<JSONObject>()
    private var keepFails = false

    private var roundRuns = false
    private var pumpClock: PumpClock? = null
    private val phoneZone = TimeZone.getDefault()

    @After
    fun zoneBack() = TimeZone.setDefault(phoneZone)

    private val now by lazy {
        ControlX2Now(context, history, quotes = { _, _ -> null }, feed = feed, requests = { requests }, clockMs = { clockMs },
            carbLog = { timeMs, grams -> logHold?.await(); if (carbLogFails) error("the store cannot be written") ; carbLog += timeMs to grams; carbLog.size.toLong() },
            harmonic = { grams, target, preBolus -> askedGrams += grams; askedTargets += target; askedPreBolus += preBolus; harmonic() }, standing = { standingAsked++; standing }, keep = { if (keepFails) error("the record cannot be written") else kept += it },
            roundRuns = { roundRuns }, carbsLeft = { carbsLeft }, insulinLeft = { insulinLeft }, pumpClock = { pumpClock ?: PumpClock.unmeasured(ZoneId.systemDefault()) },
            pump = ControlX2Now.Asked({ connected }, { pumpAsked++; pumpAnswers() }, { newest }, { running }),
            ate = { _, atMs, had -> ate += atMs to had })
    }

    /** Harmonic's answer, made up: 45 g at 10 g to the unit and a correction of 1.00 U, from 212 going down to 168, with 1.12 U acting, 0.72 U of it over what 4 g on board need. */
    private val answer = Comparison.Answer(
        required = 5.5, correction = 1.0, uncovered = 0.72, carbRatio = 10.0, carbsOnBoard = 4.0,
        figures = ForecastAnswer.Figures(168.0, 0.6, 1.12, listOf(200.0, 168.0), 212.0, 110.0, 34.0, atMaxOnBoard = false, bolusWait = false),
    )

    /** The design's bolus as the compare step leaves it: 45 g at 212, 6.70 U offered. */
    private fun compared(harmonic: HarmonicAnswer?, typed: Int? = null) =
        Compared(Quote.of(45, 212, 6.7, 4.5, 3.0, 10_000, 110, 34), 670, typed, harmonic, correction = true)

    @Test
    fun oneNowOutlivesRotation() {
        val before = ControlX2Now.of { now }

        // The activity is created again.
        val after = ControlX2Now.of { error("a second Now") }

        assertSame(before, after)
    }

    @Test
    fun theChartsBolusesAreThePumpsWithTheirAmounts() {
        now
        history.value = listOf(bolusLog(500_000_000L, delivered = 3_200), bolusLog(500_003_600L, delivered = 0))
        await { now.state.boluses.isNotEmpty() }

        assertEquals(listOf(DeliveredBolus(7, 3_200, at(500_000_000L))), now.state.boluses)
        assertEquals(emptyList<BasalStep>(), now.state.basal)
    }

    /** Two records of one bolus are one bolus, at what the latest says, so a mark's total never counts it twice. */
    @Test
    fun aBolusThePumpRecordedTwiceIsOne() {
        now
        history.value = listOf(bolusLog(500_300_060L, delivered = 3_200), bolusLog(500_300_000L, delivered = 1_100))
        await { now.state.boluses.isNotEmpty() }

        assertEquals(listOf(DeliveredBolus(7, 3_200, at(500_300_060L))), now.state.boluses)
    }

    /** #324: an extended bolus is one mark where it began, at what it has given so far. */
    @Test
    fun anExtendedBolusIsOneWhereItBegan() {
        now
        fun progress(minute: Long, delivered: Int) = (500_000_000L + 60 * minute).let {
            HistoryLogItem(BolusDeliveryHistoryLog(
                it, it, 8, 1, setOf(BolusDeliveryHistoryLog.BolusType.CORRECTION), BolusDeliveryHistoryLog.BolusSource.GUI, 0, 0, 2_000, 0, 60, delivered,
            ))
        }
        history.value = listOf(progress(10, 333), progress(5, 167), progress(0, 0))
        await { now.state.boluses.isNotEmpty() }

        assertEquals(listOf(DeliveredBolus(8, 333, at(500_000_000L))), now.state.boluses)
    }

    /** Of extended bolus [id], 2 U at once and 3 U over an hour, all it has given a number of minutes after [t]. */
    private fun part(t: Long, id: Int, minute: Long, delivered: Int, status: Int = 1) = (t + 60 * minute).let {
        HistoryLogItem(BolusDeliveryHistoryLog(
            it, it + 1, id, status, setOf(BolusDeliveryHistoryLog.BolusType.CORRECTION), BolusDeliveryHistoryLog.BolusSource.GUI, 0, 2_000, 3_000, 0, 60, delivered,
        ))
    }

    /** #324: from the pump's own records, whoever sent it: what is to come by the last of them, and until when. */
    @Test
    fun theExtendedBolusOnNowIsWhatThePumpsHistoryHasRunning() {
        val t = 510_000_000L
        clockMs = at(t) + 11 * 60_000L
        now
        val start = HistoryLogItem(BolexActivatedHistoryLog(t + 30, t + 30, 21, 0, 0f, 3f))
        history.value = listOf(part(t, 21, 10, 2_500), part(t, 21, 5, 2_250), start, part(t, 21, 0, 2_000))
        await { now.state.extended != null }
        val until = at(t + 30) + 3_600_000L
        assertEquals(RunningExtended(21, 500, 2_000, 2_500, until), now.state.extended)

        // With no end from the pump it goes a little after its time.
        clockMs = until + 14 * 60_000L; now.refresh()
        assertEquals(21, now.state.extended?.pumpBolus)
        clockMs = until + 16 * 60_000L; now.refresh()
        assertNull(now.state.extended)
        clockMs = at(t) + 16 * 60_000L; now.refresh()
        assertEquals(21, now.state.extended?.pumpBolus)
        history.value = listOf(HistoryLogItem(BolexCompletedHistoryLog(t + 900, t + 900, 0, 21, 0f, 0.75f, 3f))) + history.value!!
        await { now.state.extended == null }
    }

    /** Its part at once is still going in, or it was stopped then: nothing of it runs later. */
    @Test
    fun anExtendedBolusIsNotOnNowBeforeItsLaterPart() {
        val t = 511_000_000L
        clockMs = at(t) + 60_000L
        now
        history.value = listOf(part(t, 22, 0, 0))
        await { now.state.boluses.isNotEmpty() || now.state.extended != null || history.value!!.isNotEmpty() }
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS); Thread.sleep(200); ShadowLooper.idleMainLooper()
        assertNull(now.state.extended)
        history.value = listOf(part(t, 22, 1, 900, status = 0), part(t, 22, 0, 0))
        await { now.state.boluses.isNotEmpty() }
        assertNull(now.state.extended)
    }

    /** The pump's status gives its last bolus by the number its history has it under: the chart's mark counts it once. */
    @Test
    @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun thePumpsLastBolusIsNotCountedTwiceInAMark() {
        val t = 500_400_000L
        clockMs = at(t) + 4 * 60_000L
        now
        history.value = listOf(bolusLog(t, delivered = 300, id = 9), bolusLog(t - 420, delivered = 500, id = 8), bolusLog(t - 7_200, delivered = 2_000, id = 7))
        await { now.state.boluses.isNotEmpty() }
        val pump = object : DevicesLink by DevicesLink.None {
            // A second out, as the pump's status can be from its history.
            override var status by mutableStateOf(PumpStatus(connected = true, lastBolus = DeliveredBolus(9, 300, at(t) + 1_000)))
        }
        rule.setContent { HarmonicApp(pump = pump, now = now) }
        rule.onNodeWithContentDescription("2 boluses 0.80 U, last 4m ago").assertIsDisplayed()

        pump.status = PumpStatus(connected = true, lastBolus = DeliveredBolus(10, 100, at(t) + 120_000))
        rule.waitForIdle()
        rule.onNodeWithContentDescription("3 boluses 0.90 U, last 2m ago").assertIsDisplayed()
    }

    /** The pump writes its rate every five minutes, newest first here as ControlX2 hands them: Now gets a step where it changed, from the one running a day ago. */
    @Test
    fun theTracksBasalIsThePumpsRecordsAsSteps() {
        val t = 500_100_000L
        clockMs = at(t) + ControlX2Now.DAY_MS
        now
        history.value = listOf(t + 1_200 to 0, t + 900 to 0, t + 600 to 850, t + 300 to 850, t to 850, t - 300 to 1_400).map { (time, rate) -> basalLog(time, rate) } + bolusLog(t + 700, delivered = 3_200)
        await { now.state.basal.isNotEmpty() }

        assertEquals("a step at each change, and the latest record", listOf(BasalStep(at(t), 0.85), BasalStep(at(t + 900), 0.0), BasalStep(at(t + 1_200), 0.0)), now.state.basal)
        assertEquals(listOf(DeliveredBolus(7, 3_200, at(t + 700))), now.state.boluses)
    }

    /** The phone was away from the pump for three hours: the rate is not known from the last record before to the first after, though it is the same. */
    @Test
    fun aHoleInThePumpsRecordsIsNotFilledWithTheRateBefore() {
        val t = 500_200_000L
        clockMs = at(t) + 4 * 3_600_000L
        now
        val back = t + 600 + 3 * 3_600
        history.value = listOf(t, t + 300, t + 600, back, back + 300, back + 1_200, back + 2_101).map { basalLog(it, 850) }
        await { now.state.basal.isNotEmpty() }

        assertEquals(
            listOf(BasalStep(at(t), 0.85), BasalStep(at(t + 600), null), BasalStep(at(back), 0.85), BasalStep(at(back + 1_200), null), BasalStep(at(back + 2_101), 0.85)),
            now.state.basal,
        )
    }

    /** As the app sends them while he boluses for a meal with 12 g on board: the forecast waits, and the carbs do not. */
    @Test
    fun carbsOnBoardReachNowWhileABolusRunsAndWhileAPreBolusIsPending() {
        val left = CarbsOnBoard(12, clockMs - 60_000)
        carbsLeft = CarbsLeft(12.4, Instant.ofEpochMilli(clockMs - 60_000))
        assertEquals(ForecastNow.Paused(ForecastNow.Cause.BolusRunning), standsAs(Standing.BolusRunning))
        assertEquals(left, now.state.carbsOnBoard)

        PreBolusRecord.start(context, "p1", clockMs - 5 * 60_000L, 308, 80, 88)
        now.refresh()
        assertEquals("p1", now.state.preBolus?.id)
        assertEquals(left, now.state.carbsOnBoard)

        // 5 g logged since, with no reading: the next refresh, a second on, has them.
        carbsLeft = CarbsLeft(17.4, Instant.ofEpochMilli(clockMs - 60_000))
        now.refresh()
        assertEquals(CarbsOnBoard(17, clockMs - 60_000), now.state.carbsOnBoard)
    }

    @Test
    fun insulinOnBoardReachesNowWhileABolusRunsAndWhileAPreBolusIsPending() {
        val at = Instant.ofEpochMilli(clockMs - 60_000)
        insulinLeft = InsulinLeft(3.37, -0.42, at, Bolus(at.minusSeconds(2_400), 3.15, pumpId = 76))
        val told = InsulinOnBoard(3.37, -0.42, clockMs - 60_000, 76, clockMs - 2_460_000)
        assertEquals(ForecastNow.Paused(ForecastNow.Cause.BolusRunning), standsAs(Standing.BolusRunning))
        assertEquals(told, now.state.insulinOnBoard)

        PreBolusRecord.start(context, "p1", clockMs - 5 * 60_000L, 308, 80, 88)
        now.refresh()
        assertEquals("p1", now.state.preBolus?.id)
        assertEquals(told, now.state.insulinOnBoard)

        insulinLeft = InsulinLeft(0.0, 0.1, at, null)
        now.refresh()
        assertEquals(InsulinOnBoard(0.0, 0.1, clockMs - 60_000), now.state.insulinOnBoard)
    }

    private fun at(pumpTimeSec: Long) = pumpTimeToLocalTz(Dates.fromJan12008EpochSecondsToDate(pumpTimeSec)).toEpochMilli()

    /** What is read off the main thread, then shown on it. */
    private fun await(shown: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!shown() && System.currentTimeMillis() < until) ShadowLooper.idleMainLooper()
    }

    @Test
    fun readsTheDaysReadingsWhenANewOneComesIn() {
        now
        feed.readings = listOf(GlucoseReading(clockMs - 3 * 60_000L, 142, Trend.FLAT))
        feed.changes.value = feed.readings.last()
        await { now.state.readings.isNotEmpty() }

        assertEquals(feed.readings, now.state.readings)
        assertEquals(clockMs - ControlX2Now.DAY_MS, feed.askedSince)
    }

    @Test
    fun bolusIsOfferedOnlyWithControlX2sInsulinDeliveryActionsOn() {
        requests = BolusRequests.open(folder.newFolder(), Pump)
        Prefs(context).setInsulinDeliveryActions(false)
        now.refresh()
        assertFalse(now.state.bolusAllowed)

        Prefs(context).setInsulinDeliveryActions(true)
        now.refresh()
        assertTrue(now.state.bolusAllowed)
    }

    @Test
    fun withoutTheBolusLayerNothingIsSentOrOffered() = runBlocking {
        Prefs(context).setInsulinDeliveryActions(true)
        now.refresh()
        assertFalse(now.state.bolusAllowed)
        assertEquals(Outcome.NOT_SENT, now.bolus(670, 45, compared(null), null).outcome)
    }

    @Test
    fun logCarbsWritesHarmonicsCarbLogAtNow() = runBlocking {
        // No bolus layer is needed: the carbs go in the carb log, not to the pump.
        assertEquals("the store's own id of them", Outcome.LOGGED to 1L, now.logCarbs(20).run { outcome to entry })
        assertEquals(listOf(clockMs to 20), carbLog)

        assertEquals(Outcome.NOT_LOGGED, now.logCarbs(0).outcome)
        carbLogFails = true
        assertEquals(Outcome.NOT_LOGGED, now.logCarbs(15).outcome)
        assertEquals(listOf(clockMs to 20), carbLog)
        assertEquals("only what was logged is for the food diary", listOf(clockMs to Had.grams(20)), ate)
    }

    @Test
    fun whatHisDiaryHasAlreadyIsNotSentThere() = runBlocking {
        val had = Had(Candy("Skittles", 0.9, 3.75), 12.0)
        assertEquals(Outcome.LOGGED, now.logCarbs(had.grams, had).outcome)
        assertEquals(Outcome.LOGGED, now.logCarbs(45, null).outcome)
        assertEquals(listOf(11, 45) to listOf(had), carbLog.map { it.second } to ate.map { it.second })
    }

    @Test
    fun aBolusGoesThroughTheBolusLayer() = runBlocking {
        requests = BolusRequests.open(folder.newFolder(), Pump)

        val answer = now.bolus(670, 45, compared(null), null)

        assertEquals("a pump that is not connected is never sent a bolus", Outcome.NOT_SENT, answer.outcome)
        assertEquals(45, answer.carbs)
        assertNull(now.state.bolus)
    }

    @Test
    fun aPreBolusThePumpDidNotTakeIsNotPending() = runBlocking {
        requests = BolusRequests.open(folder.newFolder(), Pump)

        assertEquals(Outcome.NOT_SENT, now.preBolus(308, 80, 88, compared(null)).outcome)

        assertNull(now.state.preBolus)
        assertEquals(emptyList<PreBolusRecord.Line>(), PreBolusRecord.read(context))
    }

    @Test
    fun aPendingPreBolusEndsWithXComesBackWithUndoAndLapsesAtThirtyMinutes() {
        PreBolusRecord.start(context, "p1", clockMs - 5 * 60_000L, 308, 80, 88)
        now.refresh()
        assertEquals("p1", now.state.preBolus?.id)
        assertEquals(PreBolus.DEFAULT_TARGET, now.state.preBolusTarget)

        now.endPreBolus(now.state.preBolus!!)
        assertNull(now.state.preBolus)
        now.undoEndPreBolus(PreBolusRecord.pending(PreBolusRecord.read(context).take(1), clockMs)!!)
        assertEquals("p1", now.state.preBolus?.id)

        clockMs += 25 * 60_000L
        now.refresh()
        assertNull(now.state.preBolus)
        assertEquals(PreBolusRecord.LAPSED, PreBolusRecord.read(context).last().kind)
    }

    @Test
    fun theRecordIsReadOnceUntilItIsWritten() {
        PreBolusRecord.start(context, "p1", clockMs - 5 * 60_000L, 308, 80, 88)
        assertEquals("p1", PreBolusRecord.pending(context, clockMs)?.id)

        // The watch asks every second; the file is not read again until the record writes.
        PreBolusRecord.file(context).writeText("")
        assertEquals("p1", PreBolusRecord.pending(context, clockMs + 60_000L)?.id)
        assertNull("it still lapses at thirty minutes", PreBolusRecord.pending(context, clockMs + 25 * 60_000L))
        assertEquals(listOf(PreBolusRecord.LAPSED), PreBolusRecord.read(context).map { it.kind })
    }

    // --- The compare step (#123) ---

    @Test
    fun harmonicsAnswerIsShownAsTheCompareStepReadsIt() = runBlocking {
        val shown = now.askHarmonic(45, 110, null)
        assertEquals("it is asked with the panel's carbs", listOf(45), askedGrams)
        assertEquals(HarmonicAnswer(shown.id, bloodSugar = 212, lowest = 168, bolusInsulinActing = 112, uncovered = 72, carbsOnBoard = 4, required = 550, correction = 100, target = 110), shown)
    }

    /** The target of the quote on show, which Harmonic's correction aims at too (#376). */
    @Test
    fun harmonicIsAskedWithTheTargetItIsGiven() = runBlocking {
        now.askHarmonic(45, 150, null)
        assertEquals(listOf(150), askedTargets)
    }

    /** A Finish says which pre-bolus it is finishing (#295), by the id it was sent under. */
    @Test
    fun aFinishAsksWithItsPreBolus() = runBlocking {
        now.askHarmonic(45, 110, PreBolus("p1", clockMs, 308, 80, 88))
        now.askHarmonic(45, 110, null)
        assertEquals(listOf("p1", null), askedPreBolus)
    }

    /** Carbs on board can be unknown while the forecast answers (#295): the figures are shown and kept without them. */
    @Test
    fun anAnswerWithCarbsOnBoardNotKnownIsShownAndKept() = runBlocking {
        harmonic = { answer.copy(required = 5.1, correction = 0.6, uncovered = 1.12, carbsOnBoard = null) }
        val shown = now.askHarmonic(45, 110, null)
        assertEquals(listOf(510, 60, 112, null, null), listOf(shown.required, shown.correction, shown.uncovered, shown.carbsOnBoard, shown.error))
        now.bolus(670, 45, compared(shown), null)
        val h = kept.single().getJSONObject("harmonic")
        assertTrue(h.isNull("carbsOnBoard"))
        assertEquals(1.12, h.getDouble("uncovered"), 0.0)
    }

    /** #324: with nothing to come later the line is as it was. */
    @Test
    fun whatHeSentHasItsLaterPart() = runBlocking {
        now.bolus(450, 45, compared(null), Later(225, 90))
        now.bolus(450, 45, compared(null), null)
        val (extended, whole) = kept
        assertEquals(225 to 90, extended.getInt("later") to extended.getInt("laterMinutes"))
        assertFalse(whole.has("later") || whole.has("laterMinutes"))
    }

    /** No answer is said in the words of the Forecast page, and no number comes with it. */
    @Test
    fun withNoAnswerTheCompareStepGetsWhyAndNoNumber() = runBlocking {
        suspend fun says(words: String, said: suspend () -> Comparison) {
            harmonic = said
            val shown = now.askHarmonic(45, 110, null)
            assertEquals(HarmonicAnswer(shown.id, error = words), shown)
        }
        says("Could not read the pump's clock") { Comparison.Failed("Could not read the pump's clock") }
        says("Could not work out the forecast") { Comparison.NoAnswer(ForecastAnswer.Cause.FAILED, IllegalStateException("made up")) }
        says("Could not read the pump's On board or profile") { Comparison.NoAnswer(ForecastAnswer.Cause.VALUE_MISSING) }
        says("The pump's correction factor is 0") { Comparison.NoAnswer(ForecastAnswer.Cause.CORRECTION_FACTOR) }
        says("Not enough blood sugar history yet") { Comparison.NoAnswer(ForecastAnswer.Cause.NOT_WARMED_UP) }
        says("Could not work out the forecast") { error("made up") }
    }

    @Test
    fun aBolusFromThePanelKeepsHarmonicsWholeAnswerBesideThePumpsQuoteAndTheTypedDose() = runBlocking {
        val shown = now.askHarmonic(45, 110, null)
        val answer = now.bolus(550, 45, compared(shown, typed = 550), null)

        val line = kept.single()
        assertEquals("panel", line.getString("what"))
        assertEquals("bolus", line.getString("kind"))
        assertEquals(answer.id, line.getString("bolusId"))
        assertEquals("notSent", line.getString("firstOutcome"))
        assertEquals(670, line.getInt("offered"))
        assertEquals(550, line.getInt("typed"))
        assertTrue(line.getBoolean("correction"))
        val quote = line.getJSONObject("quote")
        assertEquals(listOf(45, 212, 670, 450, 300, -80), listOf("carbs", "bloodSugar", "hundredths", "forCarbs", "forBloodSugar", "onBoard").map(quote::getInt))
        val h = line.getJSONObject("harmonic")
        assertEquals(
            listOf(5.5, 1.0, 0.72, 10.0, 4.0, 168.0, 0.6, 1.12, 212.0, 110.0, 34.0),
            listOf("required", "correction", "uncovered", "carbRatio", "carbsOnBoard", "lowest", "stillNeeded", "bolusInsulinActing", "bloodSugar", "target", "correctionFactor").map(h::getDouble),
        )
        assertEquals("[200,168]", h.getJSONArray("line").toString())
        assertFalse("nothing named for oref0", line.toString().contains("oref0"))
    }

    /** More insulin acting than the lowest point calls for (#243): the correction is kept under zero, beside Still needed at 0. */
    @Test
    fun aCorrectionUnderZeroIsShownAndKeptAndStillNeededStaysAtZero() = runBlocking {
        harmonic = { answer.copy(required = 4.19, correction = -0.31, figures = answer.figures.copy(needed = -0.31)) }
        val shown = now.askHarmonic(45, 110, null)
        assertEquals(listOf(419, -31, 450), listOf(shown.required, shown.correction, shown.forCarbs))
        now.bolus(670, 45, compared(shown), null)
        val h = kept.single().getJSONObject("harmonic")
        assertEquals(listOf(4.19, -0.31, 0.0), listOf("required", "correction", "stillNeeded").map(h::getDouble))
        assertEquals(670, kept.single().getInt("offered"))
    }

    /** Only the last few whole answers are kept: a panel left open past them still keeps what it showed. */
    @Test
    fun anAnswerNoLongerKeptWholeIsKeptAsItWasShown() = runBlocking {
        val shown = now.askHarmonic(45, 110, null)
        repeat(8) { now.askHarmonic(45, 110, null) }
        now.bolus(670, 45, compared(shown), null)
        val h = kept.single().getJSONObject("harmonic")
        assertEquals(
            listOf(5.5, 1.0, 0.72, 110.0, 4.0, 168.0, 1.12, 212.0),
            listOf("required", "correction", "uncovered", "target", "carbsOnBoard", "lowest", "bolusInsulinActing", "bloodSugar").map(h::getDouble),
        )
    }

    /** Correction off (#165): the line says so, and the pump's whole quote still holds the two amounts not used. */
    @Test
    fun aBolusWithCorrectionOffKeepsThatAndTheAmountsNotUsed() = runBlocking {
        now.bolus(450, 45, compared(null).copy(offered = 450, correction = false), null)

        val line = kept.single()
        assertFalse(line.getBoolean("correction"))
        assertEquals(450, line.getInt("offered"))
        val quote = line.getJSONObject("quote")
        assertEquals(listOf(300, -80), listOf("forBloodSugar", "onBoard").map(quote::getInt))
    }

    @Test
    fun aPreBolusAndAFinishKeepHarmonicsErrorOrNone() = runBlocking {
        harmonic = { Comparison.Failed("Could not read the pump's clock") }
        val failed = now.askHarmonic(45, 110, null)
        now.preBolus(308, 80, 88, compared(failed))
        now.finish(PreBolus("p1", clockMs, 308, 80, 88), 362, 45, 88, compared(null))

        assertEquals(listOf("pre-bolus", "finish"), kept.map { it.getString("kind") })
        assertEquals("Could not read the pump's clock", kept[0].getJSONObject("harmonic").getString("error"))
        assertTrue(kept[0].isNull("typed"))
        assertTrue(kept[1].isNull("harmonic"))
    }

    @Test
    fun aRecordThatCannotBeWrittenNeverStopsTheBolus() = runBlocking {
        keepFails = true
        assertEquals(Outcome.NOT_SENT, now.bolus(670, 45, compared(null), null).outcome)
    }

    private fun bolusLog(pumpTimeSec: Long, delivered: Int, id: Int = 7) = HistoryLogItem(
        BolusDeliveryHistoryLog(
            pumpTimeSec, pumpTimeSec, id, 0, setOf(BolusDeliveryHistoryLog.BolusType.CORRECTION),
            BolusDeliveryHistoryLog.BolusSource.GUI, 0, delivered, 0, 0, 0, delivered,
        ),
    )

    /** The pump's bytes: little-endian type, time and sequence number, then the rate it ran at 14. pumpX2 does not write this record as it reads it. */
    private fun basalLog(pumpTimeSec: Long, milliunitsPerHour: Int) = HistoryLogItem(BasalDeliveryHistoryLog().apply {
        val bytes = ByteArray(26)
        fun put(i: Int, v: Long, n: Int) = repeat(n) { bytes[i + it] = (v shr (8 * it)).toByte() }
        put(0, 279, 2); put(2, pumpTimeSec, 4); put(6, pumpTimeSec, 4); put(14, milliunitsPerHour.toLong(), 2); put(16, 850, 2)
        parse(bytes)
    })

    /** A pump that is not connected. */
    private object Pump : PumpLink {
        override val connected = false
        override val bolusAllowed = true
        override val controlX2Pending = false
        override val pumpSid: Int? = null
        override val apiVersion: ApiVersion = KnownApiVersion.API_V2_5.get()
        override fun send(message: Message) = error("not connected")
        override fun sendBolus(request: InitiateBolusRequest) = error("not connected")
    }

    private class FakeFeed : GlucoseFeed {
        var readings = emptyList<GlucoseReading>()
        var askedSince: Long? = null
        override fun latest() = readings.lastOrNull()
        override fun since(sinceMs: Long) = readings.also { askedSince = sinceMs }
        override val changes = MutableStateFlow<GlucoseReading?>(null)
    }

    // --- The Forecast row and page (#166, #177) ---

    private fun standsAs(s: Standing): ForecastNow {
        standing = s
        now.refresh()
        return now.state.forecast
    }

    /** Made up: 24 points falling from 230.4 to the lowest, 163.6. */
    private val figures = ForecastAnswer.Figures(
        lowest = 163.6, needed = 0.896, bolusInsulinActing = 0.704, line = List(23) { 230.4 - it } + 163.6,
        bloodSugar = 187.7, target = 100.0, correctionFactor = 39.6, atMaxOnBoard = false, bolusWait = false,
    )

    private fun answered(f: ForecastAnswer, carbs: CarbsAnswer = CarbsAnswer.None(12.4), quiet: Boolean = false, carbsQuiet: Boolean = false) =
        Instant.ofEpochMilli(clockMs).let { Standing.Answered(it, it.minusSeconds(60), f, carbs, quiet, carbsQuiet = carbsQuiet) }

    /** The figures are the forecast's and Harmonic's carbs on board, rounded for the screen. */
    @Test
    fun theForecastsFiguresReachNow() {
        val boluses = HarmonicSuggestions.settings(context)
        boluses.turnBoluses(true)
        val shown = standsAs(answered(ForecastAnswer.Amount(30, figures)))
        assertEquals(
            ForecastNow.Answer(
                ranMs = clockMs, readingMs = clockMs - 60_000, suggested = 30, lowest = 164, lowestInMinutes = 120, stillNeeded = 90, bolusInsulinActing = 70,
                bloodSugar = 188, target = 100, correctionFactor = 40, carbsOnBoard = 12, line = List(23) { 230.4 - it } + 163.6, checked = true,
            ),
            shown,
        )
        now.refresh()
        assertSame("the same answer is not worked out again each second", shown, now.state.forecast)
    }

    /** #324: what an extended bolus is still to give is a row of its own, and the two make what comes off. */
    @Test
    fun whatAnExtendedBolusIsStillToGiveStandsApart() {
        val shown = standsAs(answered(ForecastAnswer.Amount(30, figures.copy(bolusInsulinActing = 1.904, toCome = 1.2)))) as ForecastNow.Answer
        assertEquals(70 to 120, shown.bolusInsulinActing to shown.extendedToCome)
        assertNull((standsAs(answered(ForecastAnswer.Amount(30, figures))) as ForecastNow.Answer).extendedToCome)
    }

    /** The page's time (#377): there while what it asks for is muted and its switch is on, and worked out again when he changes a setting. */
    @Test
    fun whatIsMutedSaysUntilWhen() {
        val nine = LocalTime.of(9, 0)
        val settings = HarmonicSuggestions.settings(context).apply { turnBoluses(true); turnCarbs(true); turnMute(true); muteUntil(nine) }
        fun until(): LocalTime? { now.refresh(); return (now.state.forecast as ForecastNow.Answer).mutedUntil }
        val needed = CarbsAnswer.Needed(15, 25, 90.0, 7.6, figures.line, 75.0, 40.0, 8.0)
        val noBolus = ForecastAnswer.None(ForecastAnswer.Stop.CARBS_ASKED, figures)

        standing = answered(ForecastAnswer.Amount(30, figures), quiet = true)
        assertEquals(nine, until())
        settings.muteUntil(LocalTime.of(8, 0))
        assertEquals("a new End", LocalTime.of(8, 0), until())
        settings.muteUntil(nine)
        settings.turnBoluses(false)
        assertNull("Boluses off has no notification to mute", until())
        settings.turnBoluses(true)
        roundRuns = true
        assertNull("nor has an amount that a tuning round hides", until())
        roundRuns = false
        standing = answered(ForecastAnswer.Amount(30, figures), carbsQuiet = true)
        assertNull("boluses are not muted", until())
        standing = answered(ForecastAnswer.None(ForecastAnswer.Stop.TOO_SMALL, figures), quiet = true, carbsQuiet = true)
        assertNull("nothing suggested", until())

        standing = answered(noBolus, needed, quiet = true)
        assertNull("carbs are not muted", until())
        standing = answered(noBolus, needed, quiet = true, carbsQuiet = true)
        assertEquals(nine, until())
        standing = answered(noBolus, needed, carbsQuiet = true)
        assertEquals("carbs alone", nine, until())
        settings.turnCarbs(false)
        assertNull("Carbs off", until())
        settings.turnMute(false)
    }

    /** Only the Bolus panel's comparison goes under zero (#243). */
    @Test
    fun stillNeededOnTheForecastPageIsNeverUnderZero() {
        val a = standsAs(answered(ForecastAnswer.None(ForecastAnswer.Stop.TOO_SMALL, figures.copy(needed = -0.31)))) as ForecastNow.Answer
        assertEquals(0, a.stillNeeded)
    }

    /** No amount shows from Start until Control-IQ is on again (#221); carbs needed do. */
    @Test
    fun aTuningRoundHidesTheAmountAndNotTheCarbs() {
        roundRuns = true
        val a = standsAs(answered(ForecastAnswer.Amount(30, figures), CarbsAnswer.Needed(15, 25, 90.0, 7.6, figures.line, 75.0, 40.0, 8.0))) as ForecastNow.Answer
        assertEquals(listOf(0, 15), listOf(a.suggested, a.carbsNeeded))
        roundRuns = false
        now.refresh()
        assertEquals(30, (now.state.forecast as ForecastNow.Answer).suggested)
    }

    /** Whatever stops a bolus, the forecast's figures and line still show, over No bolus. */
    @Test
    fun aReadingWithNothingToSuggestIsNoBolus() {
        for (stop in ForecastAnswer.Stop.entries) {
            val a = standsAs(answered(ForecastAnswer.None(stop, figures.copy(atMaxOnBoard = true, bolusWait = true)))) as ForecastNow.Answer
            assertEquals("$stop", listOf(0, 0, 164, 24), listOf(a.suggested, a.carbsNeeded, a.lowest, a.line!!.size))
            assertTrue(a.maxOnBoardReached && a.bolusJustGiven)
        }
        val a = standsAs(answered(ForecastAnswer.None(ForecastAnswer.Stop.FORECAST_LOW, null))) as ForecastNow.Answer
        assertEquals(listOf(null, null, null), listOf(a.lowest, a.stillNeeded, a.line))
    }

    /** Exercise is said only when the pump says it is on and it held a bolus back (#376). */
    @Test
    fun exerciseIsTheReasonOnlyWhenThePumpSaysItIsOn() {
        fun reason(stop: ForecastAnswer.Stop) = (standsAs(answered(ForecastAnswer.None(stop, figures))) as ForecastNow.Answer).reason?.words
        assertNull(reason(ForecastAnswer.Stop.EXERCISE_UNKNOWN))
        assertNull(reason(ForecastAnswer.Stop.PUMP_STOPPED))
        assertEquals("Exercise on", reason(ForecastAnswer.Stop.EXERCISE))
    }

    /** No bolus and no carbs say nothing when the reading could not be used, or carbs were not worked out: the Forecast page then says No answer. */
    @Test
    fun anAnswerFromAReadingThatCouldNotBeUsedIsNotChecked() {
        fun checked(f: ForecastAnswer, carbs: CarbsAnswer = CarbsAnswer.None(12.4)) = (standsAs(answered(f, carbs)) as ForecastNow.Answer).checked
        val unusable = setOf(ForecastAnswer.Stop.SENSOR_ERROR, ForecastAnswer.Stop.READING_AGE, ForecastAnswer.Stop.GLUCOSE_UNCHANGED, ForecastAnswer.Stop.READING_REJECTED)
        for (stop in ForecastAnswer.Stop.entries) assertEquals("$stop", stop !in unusable, checked(ForecastAnswer.None(stop, figures)))
        assertFalse(checked(ForecastAnswer.None(ForecastAnswer.Stop.TOO_SMALL, figures), CarbsAnswer.NoAnswer(ForecastAnswer.Cause.VALUE_MISSING)))
        val jumped = standsAs(answered(ForecastAnswer.None(ForecastAnswer.Stop.GLUCOSE_JUMPED, figures)).copy(rejected = true)) as ForecastNow.Answer
        assertFalse("a jump the pump also rejected", jumped.checked)
    }

    @Test
    fun aForecastThatCannotBeWorkedOutIsNoAnswerWithItsCause() {
        for ((cause, why) in mapOf(
            ForecastAnswer.Cause.FAILED to "Could not work out the forecast",
            ForecastAnswer.Cause.VALUE_MISSING to "Could not read the pump's On board or profile",
            ForecastAnswer.Cause.CORRECTION_FACTOR to "The pump's correction factor is 0",
            ForecastAnswer.Cause.NOT_WARMED_UP to "Not enough blood sugar history yet",
        )) assertEquals(ForecastNow.NoAnswer(clockMs, clockMs - 60_000, why), standsAs(answered(ForecastAnswer.NoAnswer(cause), CarbsAnswer.NoAnswer(cause))))
    }

    /** Carbs needed's card opens the page, so carbs are the answer even when there is none about a bolus. */
    @Test
    fun carbsNeededShowsWithOrWithoutAnAnswerAboutABolus() {
        val carbs = CarbsAnswer.Needed(15, 25, 90.0, 7.6, figures.line, 75.0, 40.0, 8.0)
        val a = standsAs(answered(ForecastAnswer.None(ForecastAnswer.Stop.CARBS_ASKED, figures), carbs)) as ForecastNow.Answer
        assertEquals(listOf(0, 15, 25, 8, 164), listOf(a.suggested, a.carbsNeeded, a.lowInMinutes, a.carbsOnBoard, a.lowest))
        val without = standsAs(answered(ForecastAnswer.NoAnswer(ForecastAnswer.Cause.VALUE_MISSING), carbs)) as ForecastNow.Answer
        assertEquals("no On board, which only the bolus needs", listOf(15, 25, 164, 120), listOf(without.carbsNeeded, without.lowInMinutes, without.lowest, without.lowestInMinutes))
        assertEquals("what the page says it used, and where the chart's line starts", listOf(90, 40), listOf(without.bloodSugar, without.correctionFactor))
        assertEquals("the chart draws the line the grams came from", a.line, without.line)
    }

    /** Lowest is marked where the forecast is lowest, not at the first point that rounds to it (#205). */
    @Test
    fun lowestIsWhereTheForecastItselfIsLowest() {
        val flat = figures.copy(lowest = 163.6, line = listOf(170.0, 164.4, 163.9, 163.6) + List(20) { 165.0 + it })
        val a = standsAs(answered(ForecastAnswer.Amount(30, flat))) as ForecastNow.Answer
        assertEquals(164 to 20, a.lowest to a.lowestInMinutes)
    }

    @Test
    fun withoutAnAnswerNowGetsWhy() {
        assertEquals(ForecastNow.Working, standsAs(Standing.None))
        assertEquals(ForecastNow.Paused(ForecastNow.Cause.BolusRunning), standsAs(Standing.BolusRunning))
        assertEquals(ForecastNow.NoAnswer(clockMs, clockMs, "Could not read the pump's history"), standsAs(Standing.Failed(Instant.ofEpochMilli(clockMs), "Could not read the pump's history")))
    }

    /** #399: the forecast goes on, down to the pre-bolus's own target. */
    @Test
    fun theAnswerReachesNowWhileAPreBolusIsPending() {
        PreBolusRecord.start(context, "p1", clockMs - 5 * 60_000L, 308, 80, 88)
        val a = standsAs(answered(ForecastAnswer.Amount(30, figures.copy(target = 80.0)))) as ForecastNow.Answer
        assertEquals("p1", now.state.preBolus?.id)
        assertEquals(listOf(30, 164, 80), listOf(a.suggested, a.lowest, a.target))
        assertEquals(1, standingAsked)
    }

    /** At the update both switches take the old one's value; after it, each is its own (#166). */
    @Test
    fun theTwoSwitchesStartAsTheOneTheyReplace() {
        val prefs = context.getSharedPreferences("harmonic-suggestions", android.content.Context.MODE_PRIVATE)
        fun settings() = HarmonicSuggestions.Settings(context).settings
        prefs.edit().clear().apply()
        assertEquals(listOf(false, false, false), settings().run { listOf(boluses, carbs, forecast) })
        prefs.edit().putBoolean("on", true).apply()
        assertEquals(listOf(true, true, false), settings().run { listOf(boluses, carbs, forecast) })
        HarmonicSuggestions.Settings(context).apply { turnBoluses(false); turnForecast(true) }
        assertEquals(listOf(false, true, true), settings().run { listOf(boluses, carbs, forecast) })
        prefs.edit().clear().apply()
    }

    /** F23: the chart's clock times are the phone's, whatever zone Now started in. */
    @Test
    fun theChartFollowsThePhonesZone() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/Phoenix"))
        now.refresh()
        assertEquals(ZoneId.of("America/Phoenix"), now.state.zone)

        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
        now.refresh()

        assertEquals(ZoneId.of("America/New_York"), now.state.zone)
    }

    /** F23: started again after the phone moved, the chart has the bolus and the basal where they were. */
    @Test
    fun theChartsBolusesAndBasalStayBesideTheirGlucoseAfterAMoveEast() = theChartKeepsItsPlacesAfterAMoveTo("America/New_York")

    @Test
    fun theChartsBolusesAndBasalStayBesideTheirGlucoseAfterAMoveWest() = theChartKeepsItsPlacesAfterAMoveTo("Pacific/Honolulu")

    private fun theChartKeepsItsPlacesAfterAMoveTo(zone: String) {
        val real = Instant.ofEpochMilli(clockMs)
        val pump = { at: Instant -> at.epochSecond - 7 * 3600 - 1199145600L }
        val home = (-600L..-4 step 5).fold(PumpClock.unmeasured(ZoneId.of("America/Phoenix"))) { c, m -> real.plusSeconds(60 * m).let { c.measured(pump(it), it) } }
        pumpClock = PumpClock.decode(ZoneId.of(zone), home.encode()).measured(pump(real), real)
        val bolus = real.minusSeconds(1800)
        val basal = real.minusSeconds(600)

        now
        history.value = listOf(basalLog(pump(basal), 800), bolusLog(pump(bolus), delivered = 3_200))
        await { now.state.boluses.isNotEmpty() }

        assertEquals(listOf(DeliveredBolus(7, 3_200, bolus.toEpochMilli())), now.state.boluses)
        assertEquals(listOf(BasalStep(basal.toEpochMilli(), 0.8)), now.state.basal)
    }

    // --- Whether a bolus or carbs were recorded since a meal was saved (#419) ---

    private var connected = true
    private var pumpAsked = 0
    private var newest: HistoryLogStatusResponse? = null
    private var running: CurrentBolusStatusResponse? = null
    /** What the pump answers when asked: its newest record's number, and no bolus running. */
    private var pumpAnswers: () -> Unit = { newest = HistoryLogStatusResponse(100, 1, SAVED_AT + 2); running = CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0) }

    /** The meal was saved between the pump's records [SAVED_AT] and the next: they come five minutes apart, and the pump keeps UTC. */
    private val savedMs get() = clockMs - 10 * 60_000L

    /** Basal records up to now, stored on the phone, with nothing else recorded; [requests] and the store can be read. */
    private fun recorded(vararg others: HistoryLogItem, lacks: Long? = null) {
        BadHistory.newProcess()
        itemLruCache.evictAll()
        StoreOnAndroid.use()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        Prefs(context).setCurrentPumpSid(SID)
        pumpClock = (24L downTo 0L).map { clockMs - it * 10 * 60_000L }.fold(PumpClock.unmeasured(ZoneId.of("UTC"))) { clock, ms -> clock.measured(pumpTime(ms), Instant.ofEpochMilli(ms)) }
        requests = BolusRequests.open(folder.newFolder(), Pump)
        val basal = (SAVED_AT - 20..SAVED_AT + 2).map { seq -> stored(seq, clockMs - (SAVED_AT + 2 - seq) * 5 * 60_000L - 2 * 60_000L, basalLog(0, 850)) }
        runBlocking { (basal.filter { b -> others.none { it.seqId == b.seqId } } + others).filter { it.seqId != lacks }.forEach { HistoryLogDatabase.getDatabase(context).historyLogDao().insert(it) } }
        HarmonicData.storeFile(context).parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(HarmonicData.storeFile(context), null).use {
            it.execSQL("create table carb_entries (id integer primary key, t text not null, grams real, certainty text not null, source text not null, note text, created_at text not null)")
            it.execSQL("create table lived_records (kind text, id integer, moment integer not null, primary key (kind, id))")
        }
    }

    private fun pumpTime(ms: Long) = ms / 1000 - Dates.JANUARY_1_2008_UNIX_EPOCH

    /** [log] as the pump's record [seq], from [ms]. */
    private fun stored(seq: Long, ms: Long, log: HistoryLogItem) = HistoryLogItem(seq, SID, log.typeId, log.cargo, pumpTime(ms), LocalDateTime.now())

    private fun bolusFrom(source: BolusDeliveryHistoryLog.BolusSource, ms: Long = clockMs - 60_000L, seq: Long = SAVED_AT + 2) = stored(seq, ms, HistoryLogItem(
        BolusDeliveryHistoryLog(0, 0, 9, 0, setOf(BolusDeliveryHistoryLog.BolusType.CORRECTION), source, 0, 1_300, 0, 0, 0, 1_300),
    ))

    /** Carbs in the store, entered at [ms]; [moment] is what the store keeps beside an entry he logged. */
    private fun entered(ms: Long, moment: Long? = ms) = SQLiteDatabase.openDatabase(HarmonicData.storeFile(context).path, null, SQLiteDatabase.OPEN_READWRITE).use {
        val wall = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()).toString().replace('T', ' ').take(19)
        it.execSQL("insert into carb_entries (id, t, grams, certainty, source, created_at) values (1, '$wall', 13, 'exact', 'manual', '$wall')")
        if (moment != null) it.execSQL("insert into lived_records values ('carb', 1, ${moment / 1000})")
    }

    /** The answer. The test's clock runs ahead of the real one, but leaves the reads of the files their time. */
    private fun since(ms: Long = savedMs): Boolean? {
        var said: Result<Boolean?>? = null
        CoroutineScope(Dispatchers.Main).launch { said = Result.success(now.recordedSince(ms)) }
        val until = System.currentTimeMillis() + 10_000
        while (said == null && System.currentTimeMillis() < until) { ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS); Thread.sleep(40) }
        return said!!.getOrThrow()
    }

    @Test
    fun nothingWasRecordedSinceWhenThePumpAndTheStoreHaveNothing() {
        recorded()
        entered(savedMs - 60_000L)
        assertEquals(false, since())
        assertEquals(1, pumpAsked)
    }

    @Test
    fun anAutomaticBolusAloneIsNotOneHeGave() {
        recorded(bolusFrom(BolusDeliveryHistoryLog.BolusSource.CONTROL_IQ_AUTO_BOLUS))
        assertEquals(false, since())
    }

    @Test
    fun aBolusGivenOnThePumpSinceIsRecorded() {
        recorded(bolusFrom(BolusDeliveryHistoryLog.BolusSource.GUI))
        assertEquals(true, since())
    }

    @Test
    fun aBolusHarmonicGaveSinceIsRecorded() {
        recorded(bolusFrom(BolusDeliveryHistoryLog.BolusSource.BLUETOOTH_REMOTE_BOLUS))
        assertEquals(true, since())
    }

    /** Of extended bolus 31, 2 U at once and 3 U later: all it had [given]. */
    private fun part(seq: Long, minutesAgo: Long, given: Int) = (clockMs - minutesAgo * 60_000L).let { ms ->
        stored(seq, ms, HistoryLogItem(BolusDeliveryHistoryLog(pumpTime(ms), seq, 31, 1, setOf(BolusDeliveryHistoryLog.BolusType.CORRECTION), BolusDeliveryHistoryLog.BolusSource.GUI, 0, 2_000, 3_000, 0, 60, given)))
    }

    /** #324: one begun just before the meal can be for it, while what it gives at once still goes in. */
    @Test
    fun anExtendedBolusStillGivingItsPartAtOnceAtTheMealIsRecorded() {
        recorded(part(SAVED_AT, 12, 500))
        pumpAnswers = { newest = HistoryLogStatusResponse(100, 1, SAVED_AT + 2); running = CurrentBolusStatusResponse(1, 31, 0, 2_000, BolusDeliveryHistoryLog.BolusSource.GUI.id(), 0) }
        assertEquals("while it runs", true, since())
        runBlocking { HistoryLogDatabase.getDatabase(context).historyLogDao().insert(part(SAVED_AT + 3, 1, 2_250)) }
        pumpAnswers = { newest = HistoryLogStatusResponse(100, 1, SAVED_AT + 3); running = CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0) }
        assertEquals("and in its later part", true, since())
    }

    /** The end of its part at once comes before the next progress record. */
    @Test
    fun anExtendedBolusWhosePartAtOnceEndedJustBeforeTheMealIsNotSince() {
        val ms = clockMs - 12 * 60_000L
        recorded(
            part(SAVED_AT - 1, 14, 500),
            stored(SAVED_AT, ms, HistoryLogItem(BolusCompletedHistoryLog(pumpTime(ms), SAVED_AT, 3, 31, 0f, 2f, 2f))),
            part(SAVED_AT + 1, 7, 2_250),
        )
        assertEquals(false, since())
    }

    /** #324: a meal saved while a later part runs is still offered. */
    @Test
    fun theLaterPartOfABolusFromBeforeIsNotSince() {
        recorded(part(SAVED_AT, 12, 2_000), part(SAVED_AT + 1, 7, 2_250))
        assertEquals(false, since())
        // The pump may say that it is busy with it.
        pumpAnswers = { newest = HistoryLogStatusResponse(100, 1, SAVED_AT + 2); running = CurrentBolusStatusResponse(1, 31, 0, 3_000, BolusDeliveryHistoryLog.BolusSource.BLUETOOTH_REMOTE_BOLUS.id(), 0) }
        assertEquals(false, since())
        runBlocking { HistoryLogDatabase.getDatabase(context).historyLogDao().insert(bolusFrom(BolusDeliveryHistoryLog.BolusSource.GUI, seq = SAVED_AT + 3)) }
        pumpAnswers = { newest = HistoryLogStatusResponse(100, 1, SAVED_AT + 3); running = CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0) }
        assertEquals("another one is", true, since())
    }

    @Test
    fun aBolusFromBeforeIsNotSince() {
        recorded(bolusFrom(BolusDeliveryHistoryLog.BolusSource.GUI, savedMs - 6 * 60_000L, SAVED_AT))
        assertEquals(false, since())
    }

    /** The phone's clock and the pump's can be read a minute apart: one that close before counts. */
    @Test
    fun aBolusInTheMinuteBeforeCountsAsSince() {
        recorded(bolusFrom(BolusDeliveryHistoryLog.BolusSource.GUI, savedMs - 30_000L, SAVED_AT + 1))
        assertEquals(true, since())
    }

    @Test
    fun aBolusRunningOnThePumpIsRecorded() {
        recorded()
        pumpAnswers = { newest = HistoryLogStatusResponse(100, 1, SAVED_AT + 2); running = CurrentBolusStatusResponse(1, 9, 0, 1_300, BolusDeliveryHistoryLog.BolusSource.GUI.id(), 0) }
        assertEquals(true, since())
    }

    /** Only a later part is let pass: an ordinary one that began just before the meal was saved can be for it (#324). */
    @Test
    fun anOrdinaryBolusFromBeforeThatStillRunsIsRecorded() {
        val ms = savedMs - 2 * 60_000L
        recorded(stored(SAVED_AT, ms, HistoryLogItem(BolusRequestedMsg1HistoryLog(pumpTime(ms), SAVED_AT, 9, 0, true, 0, 0, 0f, 0))))
        pumpAnswers = { newest = HistoryLogStatusResponse(100, 1, SAVED_AT + 2); running = CurrentBolusStatusResponse(1, 9, 0, 8_000, BolusDeliveryHistoryLog.BolusSource.GUI.id(), 0) }
        assertEquals(true, since())
    }

    /** It may be over before the next look, so nothing is offered while it runs; but it is not his. */
    @Test
    fun anAutomaticBolusRunningIsNotKnown() {
        recorded()
        pumpAnswers = { newest = HistoryLogStatusResponse(100, 1, SAVED_AT + 2); running = CurrentBolusStatusResponse(1, 9, 0, 1_300, BolusDeliveryHistoryLog.BolusSource.CONTROL_IQ_AUTO_BOLUS.id(), 0) }
        assertNull(since())
    }

    @Test
    fun carbsLoggedSinceAreRecorded() {
        recorded()
        entered(savedMs + 60_000L, moment = null)
        assertEquals(true, since())
    }

    /** The phone's clock went back an hour after the meal: the entry's wall-clock time is from before it. */
    @Test
    fun carbsLoggedAfterTheClockWentBackAreRecorded() {
        recorded()
        entered(savedMs - 50 * 60_000L, moment = savedMs + 5 * 60_000L)
        assertEquals(true, since())
    }

    /** The bolus layer has the watch's carbs before the store does. */
    @Test
    fun carbsLoggedOnTheWatchSinceAreRecorded() {
        // The layer takes carbs only by the phone's own clock.
        clockMs = System.currentTimeMillis()
        recorded()
        assertEquals(false, since())
        runBlocking { assertEquals(Outcome.LOGGED, requests!!.logCarbs("watch-1", clockMs / 1000, 13).outcome) }
        assertEquals(true, since())
    }

    @Test
    fun itIsNotKnownWithThePumpNotConnected() {
        recorded()
        connected = false
        assertNull(since())
        assertEquals("nor is it asked", 0, pumpAsked)
    }

    @Test
    fun itIsNotKnownWithoutAnAnswerInTime() {
        recorded()
        // From an earlier look.
        pumpAnswers()
        pumpAnswers = {}
        assertNull(since())
    }

    @Test
    fun itIsNotKnownWithOnlyOneOfTheTwoAnswers() {
        recorded()
        pumpAnswers = { newest = HistoryLogStatusResponse(100, 1, SAVED_AT + 2) }
        assertNull(since())
    }

    @Test
    fun itIsNotKnownWithThePhoneBehindThePumpsHistory() {
        recorded()
        pumpAnswers = { newest = HistoryLogStatusResponse(100, 1, SAVED_AT + 3); running = CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0) }
        assertNull(since())
    }

    @Test
    fun itIsNotKnownWithAHoleInThePumpsHistory() {
        recorded(lacks = SAVED_AT + 1)
        assertNull(since())
    }

    @Test
    fun itIsNotKnownWithNoRecordFromBefore() {
        recorded()
        assertNull(since(clockMs - 5 * 3_600_000L))
    }

    /** The phone fetches the pump's newest records only once it has said how many there are. */
    @Test
    fun aRecordThatComesWhileItWaitsIsCounted() {
        recorded()
        pumpAnswers = {
            newest = HistoryLogStatusResponse(100, 1, SAVED_AT + 3)
            running = CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0)
            CoroutineScope(Dispatchers.Main).launch {
                delay(1_000)
                HistoryLogDatabase.getDatabase(context).historyLogDao().insert(bolusFrom(BolusDeliveryHistoryLog.BolusSource.GUI, seq = SAVED_AT + 3))
            }
        }
        assertEquals(true, since())
    }

    @Test
    fun itIsNotKnownWithAStoreThatCannotBeRead() {
        recorded()
        SQLiteDatabase.openDatabase(HarmonicData.storeFile(context).path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("drop table carb_entries") }
        assertNull(since())
    }

    @Test
    fun itIsNotKnownWithoutTheBolusLayer() {
        recorded()
        requests = null
        assertNull(since())
    }

    /** From the tap on Log until the store has them, and from Deliver until the bolus has an answer. */
    @Test
    fun itIsNotKnownWhileARequestOfHisIsUnderWay() {
        recorded()
        assertEquals(false, since())
        logHold = CompletableDeferred()
        CoroutineScope(Dispatchers.Main).launch { now.logCarbs(13) }
        ShadowLooper.idleMainLooper()
        assertNull(since())
        logHold!!.complete(Unit)
        ShadowLooper.idleMainLooper()
        assertEquals(false, since())
    }

    private companion object {
        const val SID = 164
        /** The pump's last record before the meal was saved. */
        const val SAVED_AT = 60L
    }
}
