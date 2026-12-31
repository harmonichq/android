package com.harmonichq.android

import android.content.Context
import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.LoggedCarbs
import com.harmonichq.data.SuggestionRecord
import com.harmonichq.meals.Had
import com.harmonichq.ui.now.Suggestion
import com.harmonichq.watch.WatchAdvice
import com.harmonichq.watch.WatchBolus
import com.harmonichq.watch.WatchBolusKind
import com.harmonichq.watch.WatchCandy
import com.harmonichq.watch.WatchCarbsNeeded
import com.harmonichq.watch.WatchCarbsOnBoard
import com.harmonichq.watch.WatchForecast
import com.harmonichq.watch.WatchSuggestion
import timber.log.Timber
import java.time.Instant
import kotlin.math.roundToInt

/** [HarmonicSuggestions] as the watch link shows it and asks it to act (#316). [carbLog] takes what is logged on the watch, and [meals] has his candies and his food diary (#427). */
internal class SuggestionsOnWatch(private val app: Context, private val meals: SparkyFitnessLink = SparkyFitnessLink.of(app), private val carbLog: (LoggedCarbs) -> Unit) : WatchAdvice {
    override val forecast get() = HarmonicSuggestions.forecastNow(app)?.let { f ->
        val lowest = f.lowest ?: return@let null
        val line = f.line?.map { it.roundToInt() } ?: return@let null
        WatchForecast(f.readingMs, line, lowest, f.readingMs + (f.lowestInMinutes ?: 0) * 60_000L)
    }

    override val carbsOnBoard get() = HarmonicSuggestions.carbsLeft?.let { WatchCarbsOnBoard(it.grams.roundToInt(), it.reading.toEpochMilli()) }

    override val suggestion get() = HarmonicSuggestions.liveNow(app)?.let { (live, reading) ->
        val f = live.forecast.figures
        WatchSuggestion(live.id, live.runId, live.hundredths, hundredths(f.stillNeeded), f.lowest.roundToInt(), f.target.roundToInt(), reading.toEpochMilli(), live.quiet)
    }

    override val carbsNeeded get() = HarmonicSuggestions.carbsNow()?.let { (live, reading) ->
        WatchCarbsNeeded(live.id, live.runId, live.grams, live.needed.lowInMinutes, live.needed.lowest.roundToInt(), reading.toEpochMilli())
    }

    override val candies get() = meals.candies.map { WatchCandy(it.id, it.name, it.thousandths) }

    override fun look() {
        HarmonicSuggestions.standing(app)
    }

    override suspend fun deliver(id: String, sentAt: Long, suggestionId: String, hundredths: Int): Answer? =
        HarmonicSuggestions.deliver(app, Suggestion(suggestionId, hundredths, null, null), from = "watch", request = id, sentAt = sentAt, hundredths = hundredths)

    override suspend fun dismissSuggestion(id: String, run: String?) = HarmonicSuggestions.dismiss(app, id, run)
    override suspend fun dismissCarbs(id: String, run: String?) = HarmonicSuggestions.dismissCarbs(app, id, run)

    /** As the phone's panel writes one down. A line not written is logged; the bolus was sent regardless. */
    override fun sent(bolus: WatchBolus) {
        val kind = when (bolus.kind) {
            WatchBolusKind.BOLUS -> "bolus"
            WatchBolusKind.PRE_BOLUS -> "pre-bolus"
            WatchBolusKind.FINISH -> "finish"
        }
        runCatching {
            val line = SentLine.of(System.currentTimeMillis(), kind, bolus.answer, bolus.offered, bolus.hundredths.takeIf { it != bolus.offered }, bolus.correction, bolus.quote, bolus.later)
            SuggestionRecord.append(app, line.put("from", "watch"))
        }.onFailure { Timber.e(it, "Harmonic: the watch's bolus was not recorded") }
    }

    /** As the phone's Log carbs: they go in the carb log and his food diary, and answer a Carbs needed that is up. A candy he has removed since goes there as its grams, and a saved meal is there already. */
    override suspend fun logged(carbs: LoggedCarbs, candy: String?, count: Int?, inDiary: Boolean) {
        HarmonicSuggestions.carbsAnswered(app, Instant.ofEpochSecond(carbs.time), carbs.grams, stored = false)
        carbLog(carbs)
        if (inDiary) return
        val had = meals.candies.find { it.id == candy }?.let { c -> count?.let { Had(c, it.toDouble()) } }
        meals.ate(carbs.id, carbs.time * 1000, had ?: Had.grams(carbs.grams))
    }

    override fun posts(on: Boolean) = HarmonicSuggestions.watchPosts(app, on)
    override fun posted(run: String) = HarmonicSuggestions.watchPosted(app, run)
}
