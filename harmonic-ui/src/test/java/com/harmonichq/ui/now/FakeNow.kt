package com.harmonichq.ui.now

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.CurrentBolus
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.Quote
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.pump.LastBolus
import com.harmonichq.ui.pump.Made
import kotlinx.coroutines.CompletableDeferred
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.exp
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
    override var state by mutableStateOf(state)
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

    /** What each bolus, pre-bolus and Finish was sent with, in order. */
    val compared = mutableListOf<Compared>()
    /** oref0's answer for the compare step; it answers once [oref0Hold] lets it. Made up, as in bc4-final. */
    var oref0: () -> Oref0Answer = { answered() }
    var oref0Hold: CompletableDeferred<Unit>? = null
    /** The carbs oref0 was asked with, once per ask. */
    val asked = mutableListOf<Int>()

    override suspend fun askOref0(carbs: Int): Oref0Answer {
        asked += carbs
        oref0Hold?.await()
        return oref0()
    }

    override fun refresh() {
        refreshes++
    }

    override suspend fun quote(carbs: Int, bloodSugar: Int?): Quote {
        quotes += carbs to bloodSugar
        quoteHold?.await()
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

    override suspend fun bolus(hundredths: Int, carbs: Int, compared: Compared): Answer {
        this.compared += compared
        return sendBolus(hundredths, carbs)
    }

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
    override suspend fun logCarbs(grams: Int) = ask("log $grams", "c${++ids}")

    /** A new reading came before Deliver: the suggestion is [changedTo], and nothing is sent. */
    var changedTo: Suggestion? = null

    override suspend fun deliver(suggestion: Suggestion): Answer? {
        changedTo?.let { state = state.copy(suggestion = it); return null }
        return sendBolus(suggestion.hundredths, 0).also { if (it.outcome == Outcome.SENT) state = state.copy(suggestion = null) }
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

/** oref0's answer in bc4-final, made up: 212 heading to 168, 1.12 U and 12 g on board, 2.10 U required. */
fun answered(id: String = "o1") = Oref0Answer(id, bg = 212, headingTo = 168, onBoard = 112, carbsOnBoard = 12, required = 210)

/** The design's pre-bolus: 3.08 U at 2:15, down to 80, 0.88 U of it below the pump's target. */
fun pending(sentMinAgo: Int = 15) = PreBolus("p1", NOW_MS - sentMinAgo * 60_000L, 308, 80, 88)

/** The design's suggestion: 0.30 U, heading to 172 with 0.62 U still needed. */
fun suggested(hundredths: Int = 30) = Suggestion("s1", hundredths, headingTo = 172, stillNeeded = 62)

/** The design's Now: 142 and rising, with Bolus allowed. */
fun inRange() = NowState(
    nowMs = NOW_MS,
    zone = ZoneId.of("UTC"),
    readings = day(142),
    bolusAllowed = true,
    bolusTimesMs = listOf(NOW_MS - 40 * 60_000L, NOW_MS - 150 * 60_000L, NOW_MS - 7 * 3_600_000L),
    oref0 = noBolus(),
)

/** The design's pump: connected, 2.45 U on board after 3.15 U 40 minutes ago, 0.85 U/h. */
fun connected(onBoard: Double? = 2.45) = Made.connected.copy(
    onBoard = onBoard,
    lastBolus = LastBolus(3_150, NOW_MS - 40 * 60_000L),
    basal = 0.85,
)

/** Carbs needed, made up: 15 g, heading to 62, low in 25 minutes. */
fun carbsNeeded(grams: Int = 15) = CarbsNeeded("n1", grams, headingTo = 62, lowInMinutes = 25)

/** oref0's answer as the row and page are drawn, made up: No bolus, heading to 128, 12 g on board, Nothing needed. */
fun noBolus() = Oref0Now.Answer(
    ranMs = NOW_MS - 3 * 60_000L, readingMs = NOW_MS - 3 * 60_000L, headingTo = 128, stillNeeded = 0,
    bloodSugar = 142, onBoard = 231, carbsOnBoard = 12, target = 110, carbRatio = 10_000, correctionFactor = 34,
    text = "COB: 12, Dev: 8, BGI: -1.2, ISF: 34, CR: 10, minPredBG 110, minGuardBG 98, IOBpredBG 96, COBpredBG 128, UAMpredBG 112; " +
        "Eventual BG 128 >= 110, insulinReq 0. temp 0.85 >~ req 0.85U/hr. ",
    forecast = Forecast(insulinOnly = curve(142, 96), withCarbs = curve(142, 134, 22), onTrend = curve(142, 114, 10)),
)

/** That answer with [suggested]'s 0.30 U. */
fun suggesting() = noBolus().copy(
    suggested = 30, headingTo = 172, stillNeeded = 62,
    text = "COB: 12, Dev: 21, BGI: -1.8, ISF: 34, CR: 10, minPredBG 131, minGuardBG 124, IOBpredBG 128, COBpredBG 172, UAMpredBG 154; " +
        "Eventual BG 172 >= 110, insulinReq 0.62. Microbolusing 0.3U. ",
    forecast = Forecast(insulinOnly = curve(142, 150), withCarbs = curve(142, 186, 14), onTrend = curve(142, 168, 8)),
)

/** That answer with [carbsNeeded]'s 15 g, at 96 and falling. */
fun needingCarbs() = noBolus().copy(
    carbsNeeded = 15, lowInMinutes = 25, headingTo = 62, stillNeeded = -140, bloodSugar = 96, carbsOnBoard = 0,
    text = "COB: 0, Dev: -12, BGI: -4.1, ISF: 34, CR: 10, minPredBG 58, minGuardBG 55, IOBpredBG 62; " +
        "15 add'l carbs req w/in 25m; Eventual BG 62 < 110, setting 60m zero temp. ",
)

/** Two made-up hours of a forecast from [from], the reading, to [to], rising by [bump] on the way. */
fun curve(from: Int, to: Int, bump: Int = 0) = (0..24).map { i ->
    val t = i / 24.0
    (from + (to - from) * (1 - Math.pow(1 - t, 1.6)) + bump * sin(Math.PI * t)).toInt()
}
