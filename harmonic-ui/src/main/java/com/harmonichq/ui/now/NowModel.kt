package com.harmonichq.ui.now

import androidx.compose.runtime.SnapshotMutationPolicy
import androidx.compose.ui.graphics.Color
import com.harmonichq.bolus.Outcome
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.harmonichq.ui.pump.DeliveredBolus
import com.harmonichq.ui.pump.PumpStatus
import com.harmonichq.ui.theme.CardPalette
import com.harmonichq.ui.tuning.RoundOnNow
import com.harmonichq.ui.tuning.SlotReport
import com.harmonichq.ui.tuning.SlotRound
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** The reading's state, as Now and the watch show it. */
internal enum class Level { InRange, Low, High, Old, None }

/** What the Bolus button's place holds. Sending and Canceling hold it, dark, until the pump answers. */
internal enum class Offer { Bolus, CancelBolus, CheckAgain, Sending, Canceling }

/** The rules Now draws by, from what [state], the [pump] and the tuning [rounds], one of each kind, report. */
internal class NowModel(val state: NowState, val pump: PumpStatus, rounds: List<RoundOnNow> = emptyList()) {
    val latest: GlucoseReading? = state.readings.lastOrNull { it.timeMs <= state.nowMs + FUTURE_SLACK_MS }

    /** Whole minutes since the latest reading. */
    val ageMinutes: Long? = latest?.let { maxOf(0L, (state.nowMs - it.timeMs) / 60_000) }

    val level: Level = when {
        latest == null || state.nowMs - latest.timeMs > NONE_AFTER_MS -> Level.None
        state.nowMs - latest.timeMs > OLD_AFTER_MS -> Level.Old
        else -> rangeOf(latest)
    }

    /** The reading's number, or the bound Dexcom gives in its place. */
    val number: String? = latest?.let(::numberOf)

    /** The number and arrow's colour on Now's dark screens. In range, the number is plain and the arrow green. */
    val numberColor: Color = when (level) {
        Level.Low -> CardPalette.Now.glucoseLow
        Level.High -> CardPalette.Now.glucoseHigh
        Level.Old, Level.None -> CardPalette.Now.meta
        Level.InRange -> CardPalette.Now.ink
    }
    val arrowColor: Color = if (level == Level.InRange) CardPalette.Now.inRangeLine else numberColor

    /** "3 min ago", or with no reading for 30 minutes, "No reading". */
    val ageText: String = if (level == Level.None) "No reading" else "$ageMinutes min ago"

    /**
     * The blood sugar the Bolus panel works out with: Dexcom's LOW and HIGH at 40 and 400, and
     * none once the reading counts as no reading.
     */
    val bloodSugar: Int? = latest?.takeIf { level != Level.None }?.let { it.mgdl ?: if (it.bound == Bound.BELOW) 40 else 400 }

    /** That blood sugar as the panel fills it in: "<40" and ">400" for Dexcom's LOW and HIGH. */
    val bloodSugarText: String? = number?.takeIf { level != Level.None }

    /**
     * Bolus is offered only when no bolus could still be going out: none, or one not sent,
     * canceled, or sent and finished. One running offers Cancel bolus; one with no answer, Check
     * again. One still being sent or canceled holds the place, dark, until the pump answers.
     */
    val offer: Offer = when (state.bolus?.outcome) {
        null, Outcome.NOT_SENT, Outcome.CANCELED -> Offer.Bolus
        Outcome.SENT -> if (state.bolus.running) Offer.CancelBolus else Offer.Bolus
        Outcome.SENDING -> Offer.Sending
        Outcome.CANCELING -> Offer.Canceling
        Outcome.CANCEL_NO_ANSWER -> Offer.CancelBolus
        else -> Offer.CheckAgain
    }

    /** Deliver on a suggestion can be tapped only where Bolus could: offered, the pump connected, delivery on. */
    val deliverable: Boolean = offer == Offer.Bolus && pump.connected && state.bolusAllowed

    /**
     * The forecast's answer as it stands now (#166): paused by what Now itself shows, else the last one
     * worked out, until the reading it used turns old.
     */
    val forecast: ForecastNow = run {
        val said = state.forecast
        val cause = when {
            !pump.connected -> ForecastNow.Cause.PumpNotConnected
            level == Level.None -> ForecastNow.Cause.NoReading
            level == Level.Old -> ForecastNow.Cause.OldReading
            offer == Offer.CheckAgain -> ForecastNow.Cause.BolusNotAnswered
            offer != Offer.Bolus -> ForecastNow.Cause.BolusRunning
            else -> null
        }
        when {
            cause != null -> ForecastNow.Paused(cause)
            said is ForecastNow.Said && state.nowMs - said.readingMs > ForecastNow.GOOD_FOR_MS -> ForecastNow.Working
            else -> said
        }
    }

    /**
     * The bolus going out, or not answered, on the card. Only with the pump connected: without it, what the
     * bolus is doing is not known. A cancel with no answer leaves that unknown too.
     */
    private val goingOut: Part.GoingOut? = state.bolus?.takeIf { pump.connected }?.let {
        when (offer) {
            Offer.Bolus -> null
            Offer.Sending -> Part.GoingOut(it.hundredths, Going.Sending)
            Offer.Canceling -> Part.GoingOut(it.hundredths, Going.Canceling)
            Offer.CheckAgain -> Part.GoingOut(it.hundredths, Going.NoAnswer)
            Offer.CancelBolus -> Part.GoingOut(it.hundredths, if (it.outcome == Outcome.CANCEL_NO_ANSWER) Going.NoAnswer else Going.Delivering)
        }
    }

    /** The tuning round that runs, of whatever kind. */
    val round: Part.Round? = rounds.firstNotNullOfOrNull { kind -> kind.round?.let { r -> Part.Round(r, null, kind) } }

    /** What a round's Done logged, "15 g logged", while Undo is offered; and whose. */
    val logged: Pair<String, RoundOnNow>? = rounds.firstNotNullOfOrNull { kind -> kind.logged?.let { it to kind } }

    /**
     * What is asked of him and what is under way, the most urgent first (docs/design/now.md): Carbs needed, a
     * suggestion, a pre-bolus, a bolus going out, an extended bolus's later part (#324), a test offered at bedtime, a tuning round, and once that has ended its report. None of
     * Carbs needed, a suggestion and the offer stands without the pump or on an old reading, and no suggestion while a round is there. The offer waits
     * for all but a suggestion.
     */
    val card: List<Part> = run {
        val current = pump.connected && level != Level.Old && level != Level.None
        val carbs = state.carbsNeeded?.takeIf { current }?.let(Part::Carbs)
        val preBolus = state.preBolus?.let(Part::Pending)
        val free = current && offer == Offer.Bolus && carbs == null && round == null
        val suggested = state.suggestion?.takeIf { free }?.let(Part::Suggested)
        val offered = rounds.firstOrNull { it.offered }?.takeIf { free && preBolus == null }?.let(Part::Offered)
        val asked = (forecast as? ForecastNow.Answer)?.carbsNeeded?.takeIf { it > 0 && carbs == null }
        listOfNotNull(carbs, suggested, preBolus, goingOut, state.extended?.let(Part::Extended), offered, round?.copy(carbsAsked = asked), rounds.firstNotNullOfOrNull { kind -> kind.report?.let { Part.Report(it, kind) } })
    }

    /**
     * What the Forecast page has a button for (#366): the amount its answer states, dismissed or not, while Now could have it in
     * full. Nothing where the page states no amount, or one that is not the one a tap would take.
     */
    val onPage: Part? = (forecast as? ForecastNow.Answer)?.let { a ->
        val carbs = state.currentCarbs
        val suggestion = state.currentSuggestion
        when {
            a.carbsNeeded > 0 -> carbs?.takeIf { it.grams == a.carbsNeeded }?.let(Part::Carbs)
            a.suggested > 0 && carbs == null && round == null -> suggestion?.takeIf { it.hundredths == a.suggested }?.let(Part::Suggested)
            else -> null
        }
    }

    /** The round whose report slides up by itself now: it has not yet, and no bolus or Carbs needed comes first. */
    val reportDue: RoundOnNow? = (card.lastOrNull() as? Part.Report)
        ?.takeIf { (r) -> r.ready && !r.shown && !r.answered && offer == Offer.Bolus && card.none { it is Part.Carbs } }?.of

    /** What stands where Lowest does on the chart: with no forecast to give one, a word for why, or a turning ring. */
    val ahead: Ahead? = when (forecast) {
        is ForecastNow.Answer -> forecast.lowest?.let(Ahead::Lowest)
        is ForecastNow.NoAnswer -> Ahead.None("No answer")
        is ForecastNow.Paused -> Ahead.None(
            when (forecast.cause) {
                ForecastNow.Cause.PumpNotConnected -> "No answer"
                ForecastNow.Cause.NoReading -> "No reading"
                else -> "Paused"
            },
        )
        ForecastNow.Working -> Ahead.Working
    }

    /** Insulin on board, units, as the pump gives it: what a closed On board shows, and all there is while [insulin] is not known. */
    val onBoard: String? = pump.onBoard?.let { decimal(it, 2) }

    /**
     * That figure told apart as bolus and basal (#388), which add up to it as they are written. The pump never shows less than
     * 0, so while it shows that, basal is Harmonic's own, but at least as far under zero as bolus is over it. Null, not known,
     * without the pump's figure, with Harmonic's over 10 minutes old or over a minute ahead of the clock, or with the two further from
     * the pump than [APART_AT_MOST].
     */
    val insulin: Insulin? = run {
        val figure = pump.onBoard ?: return@run null
        val told = state.insulinOnBoard?.takeIf { state.nowMs - it.atMs in -FUTURE_SLACK_MS..OLD_AFTER_MS } ?: return@run null
        val given = told.bolus + (pump.lastBolus?.takeIf { late(it, told) }?.let { it.milliunits / 1000.0 } ?: 0.0)
        if (abs(maxOf(0.0, given + told.basal) - figure) > APART_AT_MOST + 1e-9) return@run null
        val pumps = inHundredths(figure)
        val bolus = inHundredths(given)
        Insulin(bolus, if (pumps > 0) pumps - bolus else minOf(inHundredths(told.basal), -bolus))
    }

    /** Whether the pump's last [bolus] is not in [told] and is recent enough to be on board in full. */
    private fun late(bolus: DeliveredBolus, told: InsulinOnBoard): Boolean =
        bolus.id != told.newestId && (told.newestMs == null || bolus.timeMs > told.newestMs + SAME_BOLUS_MS) && bolus.timeMs >= told.atMs - OLD_AFTER_MS

    /** The pump's boluses up to now, oldest first. Its status gives its last bolus before its history has it. */
    val boluses: List<DeliveredBolus> =
        (state.boluses + listOfNotNull(pump.lastBolus?.takeIf { it.milliunits > 0 && state.boluses.none { b -> b.id == it.id } }))
            .filter { it.timeMs <= state.nowMs }.sortedBy { it.timeMs }

    /** Carbs on board, grams. Nothing that pauses the forecast hides them; they go once their reading has turned old. */
    val carbsOnBoard: Int? = state.carbsOnBoard?.takeIf { state.nowMs - it.readingMs <= OLD_AFTER_MS }?.grams

    /** The answer whose line the chart draws: while Forecast on chart is on and one stands. */
    val onChart: ForecastNow.Answer? = (forecast as? ForecastNow.Answer)?.takeIf { state.forecastOnChart && !it.line.isNullOrEmpty() }

    /** Whole minutes since the pending pre-bolus was sent. */
    val preBolusMinutes: Long = state.preBolus?.let { maxOf(0L, (state.nowMs - it.sentMs) / 60_000) } ?: 0

    /**
     * What Now draws by: everything but the clock, and what the clock changes. The chart moves
     * along by the minute; a reading or bolus stamped ahead of the clock joins it at its time.
     */
    private val drawn: List<Any?>
        get() = listOf(
            state.copy(nowMs = 0), pump, card, logged, state.nowMs / 60_000,
            latest, level, ageMinutes, preBolusMinutes, forecast, carbsOnBoard, insulin,
            state.readings.count { it.timeMs <= state.nowMs }, state.boluses.count { it.timeMs <= state.nowMs },
        )

    companion object {
        /** Two models are the same when Now would draw them the same. */
        val Drawn = object : SnapshotMutationPolicy<NowModel> {
            override fun equivalent(a: NowModel, b: NowModel) = a.drawn == b.drawn
        }

        /** A reading turns old after 10 minutes and counts as no reading after 30, as on the watch. */
        const val OLD_AFTER_MS = ForecastNow.GOOD_FOR_MS
        const val NONE_AFTER_MS = 30 * 60_000L
        /** A reading under this, mg/dL, is low. */
        const val LOW_UNDER = 70
        /** Harmonic's bolus and basal further than this from the pump's On board, in units, are not shown. */
        private const val APART_AT_MOST = 0.5
        /** A last bolus that ended no later than this after the newest one counted is taken for that one. */
        private const val SAME_BOLUS_MS = 60_000L
        /** A reading, or what was worked out, stamped a little ahead of the phone's clock still counts. */
        private const val FUTURE_SLACK_MS = 60_000L

        fun rangeOf(r: GlucoseReading): Level {
            val v = r.mgdl ?: return if (r.bound == Bound.BELOW) Level.Low else Level.High
            return if (v < LOW_UNDER) Level.Low else if (v > 180) Level.High else Level.InRange
        }

        /** Dexcom gives no number under 40 or over 400. */
        fun numberOf(r: GlucoseReading) = r.mgdl?.toString() ?: if (r.bound == Bound.BELOW) UNDER_40 else ">400"

        /** The arrow's turn from pointing right, in degrees clockwise; null with no trend. */
        fun arrowDegrees(trend: Trend?): Float? = when (trend) {
            null -> null
            Trend.DOUBLE_UP, Trend.SINGLE_UP -> -90f
            Trend.FORTY_FIVE_UP -> -45f
            Trend.FLAT -> 0f
            Trend.FORTY_FIVE_DOWN -> 45f
            Trend.SINGLE_DOWN, Trend.DOUBLE_DOWN -> 90f
        }

        /** "40m", or past an hour "4h 48m". */
        fun ago(ms: Long): String {
            val m = maxOf(0L, ms / 60_000)
            return if (m < 60) "${m}m" else "${m / 60}h ${m % 60}m"
        }

        /** Hundredths of a unit: 670 is "6.70". */
        fun hundredths(h: Int): String = BigDecimal(h).movePointLeft(2).setScale(2).toPlainString()

        /** Thousandths of a unit to the nearest hundredth: 1215 is "1.22". */
        fun thousandths(m: Long): String = BigDecimal(m).movePointLeft(3).setScale(2, RoundingMode.HALF_UP).toPlainString()

        /** [v] to [places] decimals, with a point whatever the phone's language. */
        fun decimal(v: Double, places: Int): String = BigDecimal.valueOf(v).setScale(places, RoundingMode.HALF_UP).toPlainString()

        /** Units to the nearest hundredth, as [decimal] writes them. */
        private fun inHundredths(units: Double): Int = BigDecimal.valueOf(units).setScale(2, RoundingMode.HALF_UP).unscaledValue().toInt()

        /** "2:30", as the pictures label the chart. */
        val clock: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm")

        fun at(ms: Long, state: NowState): String = clock.format(Instant.ofEpochMilli(ms).atZone(state.zone))

        /** "2:15 PM", as the Finish recap gives the pre-bolus's time and the Forecast page its own. */
        private val clock12: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US)

        fun at12(ms: Long, state: NowState): String = clock12.format(Instant.ofEpochMilli(ms).atZone(state.zone))
        fun at12(time: LocalTime): String = clock12.format(time)
    }
}

/** Insulin on board told apart, each in hundredths of a unit: [bolus], and [basal] over or under the profile's. */
internal data class Insulin(val bolus: Int, val basal: Int)

/** One part of the card on Now. */
internal sealed interface Part {
    data class Carbs(val carbs: CarbsNeeded) : Part
    data class Pending(val preBolus: PreBolus) : Part
    data class Suggested(val suggestion: Suggestion) : Part
    data class GoingOut(val hundredths: Int, val going: Going) : Part
    /** An extended bolus whose later part runs (#324). */
    data class Extended(val bolus: RunningExtended) : Part
    /** "Test tonight", of a round he can start at bedtime. */
    data class Offered(val of: RoundOnNow) : Part
    /** A tuning round, with [carbsAsked] the grams needed while Carbs needed is not up. */
    data class Round(val round: SlotRound, val carbsAsked: Int?, val of: RoundOnNow) : Part
    /** The report of a round that has ended, until the round has left Now and it is answered. */
    data class Report(val report: SlotReport, val of: RoundOnNow) : Part
}

/** What a bolus going out is doing, in the card's words. "Delivering" is the pump's own for it. */
internal enum class Going(val word: String) {
    Sending(Wait.Sending.word),
    Delivering("Delivering"),
    Canceling(Wait.Canceling.word),
    NoAnswer("No answer"),
}

/** What stands where Lowest does on the chart. Each opens the Forecast page. */
internal sealed interface Ahead {
    /** The lowest point of the forecast, mg/dL. */
    data class Lowest(val mgdl: Int) : Ahead
    /** No forecast stands, for [word]. */
    data class None(val word: String) : Ahead
    /** A first answer is being worked out. */
    data object Working : Ahead
}
