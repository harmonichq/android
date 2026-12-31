package com.harmonichq.ui.now

import com.harmonichq.meals.Had
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import com.harmonichq.bolus.SuggestedBolus
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.CurrentBolus
import com.harmonichq.bolus.Later
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.Quote
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.pump.DeliveredBolus
import com.harmonichq.ui.pump.Made
import kotlinx.coroutines.CompletableDeferred
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Made-up now: 2:30 in the afternoon. */
val NOW_MS: Long = LocalDateTime.of(2026, 3, 14, 14, 30).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()

/**
 * A made-up day of readings, one every five minutes for 24 hours, ending [lastAgoMin] minutes
 * before now at [last] mg/dL. It wanders in range, with a rise over lunch, and then over the
 * last hour or so heads to [last], the way the design's pictures do.
 */
fun day(last: Int, trend: Trend = Trend.FORTY_FIVE_UP, lastAgoMin: Int = 3): List<GlucoseReading> {
    val end = NOW_MS - lastAgoMin * 60_000L
    return (288 downTo 0).map { i ->
        val t = end - i * 5 * 60_000L
        val pull = exp(-i / 10.0)
        val wander = 125 + 45 * exp(-(i - 26.0) * (i - 26.0) / 60.0) + 18 * sin(i / 11.0)
        GlucoseReading(t, (last * pull + wander * (1 - pull)).roundToInt(), if (i == 0) trend else Trend.FLAT)
    }
}

/**
 * Now with made-up values, the pump's settings those of the design's Bolus pictures: 1 U per
 * 10 g, target 110, 1 U per 34, 0.8 U on board. It records what it is asked; a request answers
 * with [answer] once [hold] lets it.
 */
class FakeNow(state: NowState) : NowLink {
    private var given by mutableStateOf(state)
    /** What a test gives, as the app would send it ([asSent]). */
    override var state: NowState
        get() = asSent(given)
        set(value) { given = value }
    val sent = mutableListOf<String>()
    val quotes = mutableListOf<Pair<Int, Int?>>()
    /** Holds each quote back until it is let through. */
    var quoteHold: CompletableDeferred<Unit>? = null
    var answer: (kind: String, id: String) -> Answer = { _, id -> Answer(id, Outcome.SENT, running = true) }
    var hold: CompletableDeferred<Unit>? = null
    var refreshes = 0
    /** The units on board the calculator counts; the design's 0.80 unless a test says otherwise. */
    var onBoard = 0.8
    private var ids = 0
    /** The suggestions delivered, once the pre-bolus is no longer pending; while it is, [NowState.preBolus] has it. */
    var suggestedSince: Map<String, SuggestedBolus>? = null

    /** What each bolus, pre-bolus and Finish was sent with, in order. */
    val compared = mutableListOf<Compared>()
    /** Harmonic's answer for the compare step; it answers once [harmonicHold] lets it. Made up. */
    var harmonic: () -> HarmonicAnswer = { answered() }
    var harmonicHold: CompletableDeferred<Unit>? = null
    /** The carbs Harmonic was asked with, once per ask. */
    val asked = mutableListOf<Int>()
    /** The target Harmonic was asked with, mg/dL, once per ask. */
    val askedTargets = mutableListOf<Int>()
    /** The pre-bolus each ask was finishing, null for none. */
    val askedFinishing = mutableListOf<PreBolus?>()

    override suspend fun askHarmonic(carbs: Int, target: Int, finishing: PreBolus?): HarmonicAnswer {
        asked += carbs
        askedTargets += target
        askedFinishing += finishing
        harmonicHold?.await()
        return harmonic()
    }

    override fun refresh() {
        refreshes++
    }

    /** The pump's calculator, when a test has its own. */
    var calculator: ((carbs: Int, bloodSugar: Int?) -> Quote)? = null

    override suspend fun quote(carbs: Int, bloodSugar: Int?): Quote {
        quotes += carbs to bloodSugar
        quoteHold?.await()
        calculator?.let { return it(carbs, bloodSugar) }
        val forCarbs = carbs / 10.0
        val forBloodSugar = bloodSugar?.let { (it - 110) / 34.0 } ?: 0.0
        // As the pump's calculator: a correction that what is on board covers is held back.
        val held = forBloodSugar >= 0 && forBloodSugar < onBoard
        val total = if (held) forCarbs else max(0.0, forCarbs + forBloodSugar - onBoard)
        return Quote.of(carbs, bloodSugar, total, forCarbs, forBloodSugar, 10_000, 110, 34)
    }

    private suspend fun ask(kind: String, id: String): Answer {
        sent += "$kind $id"
        hold?.await()
        return answer(kind, id)
    }

    override fun suggested(preBolus: PreBolus) = suggestedSince ?: (state.preBolus ?: preBolus).suggested

    /** The later part of each bolus sent from the panel, null for none. */
    val later = mutableListOf<Later?>()

    override suspend fun bolus(hundredths: Int, carbs: Int, compared: Compared, later: Later?): Answer {
        this.compared += compared
        this.later += later
        return sendBolus(hundredths, carbs)
    }

    override suspend fun stop(extended: RunningExtended) = ask("stop", "${extended.pumpBolus}").also { if (it.outcome == Outcome.CANCELED) state = state.copy(extended = null) }

    private suspend fun sendBolus(hundredths: Int, carbs: Int): Answer {
        val id = "b${++ids}"
        return ask("bolus $hundredths $carbs", id).also {
            if (it.outcome == Outcome.SENT && it.running || it.outcome == Outcome.NO_ANSWER) {
                state = state.copy(bolus = CurrentBolus(id, hundredths, carbs, it.outcome, it.running))
            }
        }
    }

    override suspend fun check(bolusId: String) = ask("check", bolusId)
    override suspend fun cancel(bolusId: String) = ask("cancel", bolusId)
    /** What the food diary was to get with each log, null for none. */
    val diary = mutableListOf<Had?>()
    override suspend fun logCarbs(grams: Int, had: Had?) = ask("log $grams", "c${++ids}").let { if (it.outcome != Outcome.NOT_LOGGED) it.copy(entry = 7) else it }.also { diary += had }.also { if (it.outcome == Outcome.LOGGED) state = state.copy(carbsNeeded = null, currentCarbs = null) }

    /** Whether a bolus or carbs were recorded since a time, asked at [recordedAsked]; it answers once [recordedHold] lets it. Not known unless a test says. */
    var recorded: (sinceMs: Long) -> Boolean? = { null }
    var recordedHold: CompletableDeferred<Unit>? = null
    val recordedAsked = mutableListOf<Long>()

    override suspend fun recordedSince(sinceMs: Long): Boolean? {
        recordedAsked += sinceMs
        recordedHold?.await()
        return recorded(sinceMs)
    }

    /** A new reading came before Deliver: the suggestion is [changedTo], and nothing is sent. */
    var changedTo: Suggestion? = null

    override suspend fun deliver(suggestion: Suggestion, alsoDismissed: Boolean): Answer? {
        changedTo?.let { state = state.copy(suggestion = it.takeIf { state.suggestion != null }, currentSuggestion = it); return null }
        if (state.suggestion == null && !alsoDismissed) return null
        return sendBolus(suggestion.hundredths, 0).also { if (it.outcome == Outcome.SENT) state = state.copy(suggestion = null, currentSuggestion = null) }
    }

    override fun dismiss(suggestion: Suggestion) {
        sent += "dismiss ${suggestion.id}"
        state = state.copy(suggestion = null)
    }

    override fun dismiss(carbs: CarbsNeeded) {
        sent += "dismiss carbs ${carbs.id}"
        state = state.copy(carbsNeeded = null)
    }

    override suspend fun preBolus(hundredths: Int, target: Int, belowTarget: Int, compared: Compared): Answer {
        this.compared += compared
        val id = "b${++ids}"
        return ask("pre-bolus $hundredths $target $belowTarget", id).also {
            if (it.outcome == Outcome.SENT) {
                state = state.copy(
                    bolus = CurrentBolus(id, hundredths, 0, it.outcome, it.running),
                    preBolus = PreBolus(id, state.nowMs, hundredths, target, belowTarget),
                )
            }
        }
    }

    override suspend fun finish(preBolus: PreBolus, hundredths: Int, carbs: Int, preBolusLine: Int, compared: Compared): Answer {
        this.compared += compared
        val id = "b${++ids}"
        return ask("finish $hundredths $carbs $preBolusLine", id).also {
            if (it.outcome == Outcome.SENT) state = state.copy(bolus = CurrentBolus(id, hundredths, carbs, it.outcome, it.running), preBolus = null)
        }
    }

    override fun endPreBolus(preBolus: PreBolus) {
        sent += "end ${preBolus.id}"
        state = state.copy(preBolus = null)
    }

    override fun undoEndPreBolus(preBolus: PreBolus) {
        sent += "undo ${preBolus.id}"
        state = state.copy(preBolus = preBolus)
    }
}

/**
 * [state] as the app sends it: a suggestion or Carbs needed that is up is also the Forecast page's, no answer stands while a bolus runs or has no answer, and
 * carbs on board are a value of their own, those of the answer at its reading unless given.
 */
fun asSent(state: NowState): NowState {
    val answer = state.forecast as? ForecastNow.Answer
    val bolus = state.bolus
    return state.copy(
        currentSuggestion = state.currentSuggestion ?: state.suggestion,
        currentCarbs = state.currentCarbs ?: state.carbsNeeded,
        carbsOnBoard = state.carbsOnBoard ?: answer?.carbsOnBoard?.let { CarbsOnBoard(it, answer.readingMs) },
        forecast = when {
            bolus != null && (bolus.running || bolus.outcome == Outcome.NO_ANSWER) -> ForecastNow.Paused(ForecastNow.Cause.BolusRunning)
            else -> state.forecast
        },
    )
}

/** Harmonic's answer for 45 g, made up: 212 heading to 168, 1.12 U acting and no carbs on board, 5.09 U required. */
fun answered(id: String = "o1") = adding(212, lowest = 168, acting = 112).copy(id = id)

/** Harmonic's answer for [grams] by its own rule, at the fake pump's settings: target 110, 1 U per 34, 1 U per 10 g. */
fun adding(bloodSugar: Int, lowest: Int, acting: Int, grams: Int = 45, carbsOnBoard: Int = 0): HarmonicAnswer {
    val uncovered = max(0, acting - carbsOnBoard * 10)
    val correction = max((lowest - 110) / 34.0 - uncovered / 100.0, -grams / 10.0)
    return HarmonicAnswer(
        "o1", bloodSugar, lowest, acting, uncovered, carbsOnBoard, required = ((grams / 10.0 + correction) * 100).roundToInt(),
        correction = (correction * 100).roundToInt(), target = 110,
    )
}

/** The design's extended bolus, made up: 4.50 U, 2.25 U of it at once and 1.20 U of the rest to come until 4:40 PM. */
fun toCome() = RunningExtended(77, 450, 2_250, 1_200, NOW_MS + 130 * 60_000L)

/** The design's pre-bolus: 3.08 U at 2:15, down to 80, 0.88 U of it below the pump's target. */
fun pending(sentMinAgo: Int = 15) = PreBolus("p1", NOW_MS - sentMinAgo * 60_000L, 308, 80, 88)

/** The design's suggestion: 0.30 U, Lowest 164 with 0.90 U still needed. */
fun suggested(hundredths: Int = 30) = Suggestion("s1", hundredths, lowest = 164, stillNeeded = 90)

/** A bolus the pump ended [minAgo] minutes ago, numbered by that. */
fun delivered(minAgo: Int, milliunits: Long) = DeliveredBolus(minAgo, milliunits, NOW_MS - minAgo * 60_000L)

/** The design's Now: 142 and rising, with Bolus allowed. */
fun inRange() = NowState(
    nowMs = NOW_MS,
    zone = ZoneId.of("UTC"),
    readings = day(142),
    bolusAllowed = true,
    boluses = listOf(delivered(40, 3_150), delivered(150, 2_100), delivered(7 * 60, 4_000)),
    basal = basalSteps(),
    forecast = noBolus(),
)

/** That Now with its last reading [lastAgoMin] minutes old, and the answer worked out from it as old. */
fun lastRead(lastAgoMin: Int) = inRange().copy(
    readings = day(142, lastAgoMin = lastAgoMin),
    forecast = noBolus().copy(ranMs = NOW_MS - lastAgoMin * 60_000L, readingMs = NOW_MS - lastAgoMin * 60_000L),
)

/** The design's basal: 0.85 U/h for a day, off for 25 minutes, and up at 1.40 U/h for 45 up to 40 minutes ago; last recorded 3 minutes ago. */
fun basalSteps() = listOf(24 * 60 to 0.85, 140 to 0.0, 115 to 0.85, 85 to 1.4, 40 to 0.85, 3 to 0.85).map { (ago, rate) -> BasalStep(NOW_MS - ago * 60_000L, rate) }

/** Lowest on the chart, or what stands in its place: the way to the Forecast page. */
val opensForecast = SemanticsMatcher("opens the Forecast page") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Forecast" }

/** The design's pump: connected, 2.45 U on board after 3.15 U 40 minutes ago, 0.85 U/h. */
fun connected(onBoard: Double? = 2.45) = Made.connected.copy(
    onBoard = onBoard,
    lastBolus = delivered(40, 3_150),
    basal = 0.85,
)

/** Carbs needed, made up: 15 g, lowest 58, low in 25 minutes. */
fun carbsNeeded(grams: Int = 15) = CarbsNeeded("n1", grams, lowest = 58, lowInMinutes = 25)

/** The answer as Now and the page are drawn, made up: No bolus, Lowest 104, 12 g on board, Nothing needed. */
fun noBolus() = ForecastNow.Answer(
    ranMs = NOW_MS - 3 * 60_000L, readingMs = NOW_MS - 3 * 60_000L, lowest = 104, lowestInMinutes = 120, stillNeeded = 0, bolusInsulinActing = 70,
    carbsOnBoard = 12, bloodSugar = 142, target = 100, correctionFactor = 40,
    line = curve(142, 104), checked = true,
)

/** That answer with [suggested]'s 0.30 U, at 188: (164 - 100) / 40 - 0.70 = 0.90 U still needed. */
fun suggesting() = noBolus().copy(
    suggested = 30, lowest = 164, stillNeeded = 90, bloodSugar = 188, line = curve(188, 164),
)

/** That answer with [carbsNeeded]'s 15 g, at 96 and falling. */
fun needingCarbs() = noBolus().copy(
    carbsNeeded = 15, lowInMinutes = 25, lowest = 58, bloodSugar = 96, carbsOnBoard = 0,
    line = curve(96, 58),
)

/** Two made-up hours of a forecast after the reading at [from], drifting slowly to [to] as real ones do. */
fun curve(from: Int, to: Int) = (1..24).map { it / 24.0 }.map { from + (to - from) * it * it * (3 - 2 * it) }

/** Two made-up hours with one gentle bend: from [from] down to [lowest] at step [at], then on to [to]. */
fun bend(from: Int, lowest: Int, at: Int, to: Int) = (1..24).map {
    val (end, far) = if (it < at) from to (at - it) / at.toDouble() else to to (it - at) / (24.0 - at)
    lowest + (end - lowest) * far * far
}

/** Two made-up hours that go on rising from [from], slower and slower, to [to]. */
fun rise(from: Int, to: Int) = (1..24).map { 1 - it / 24.0 }.map { from + (to - from) * (1 - it * it.pow(0.6)) }
