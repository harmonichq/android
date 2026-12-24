package com.harmonichq.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * What the phone wrote down of each bolus as it was sent, for its food and correction parts, which the
 * pump's record lacks (#330): the panel's or the watch's quote and a suggestion's size from [SuggestionRecord], and what
 * [PreBolusRecord] took off the food for a pre-bolus. The engine's side of it is `parts.py`.
 */
internal object SentBoluses {
    /**
     * A bolus sent at [t] (epoch ms), all in hundredths of a unit: [hundredths] sent for [carbs] grams, [worked]
     * the size worked out, [forCarbs] what it had for the carbs, and [taken] what was taken off that for a
     * pre-bolus, below zero for the pre-bolus itself. Null where it was not written down.
     */
    data class Sent(val t: Long, val hundredths: Int, val carbs: Int, val worked: Int? = null, val forCarbs: Int? = null, val taken: Int? = null)

    /** Every bolus written down, as `parts.py` reads them. */
    fun json(context: Context): String {
        val file = SuggestionRecord.file(context)
        return json(of(if (file.exists()) file.readLines() else emptyList(), PreBolusRecord.read(context)))
    }

    fun json(sent: List<Sent>) =
        JSONArray(sent.map {
            JSONObject().put("t", it.t).put("hundredths", it.hundredths).put("carbs", it.carbs)
                .put("worked", it.worked ?: JSONObject.NULL).put("forCarbs", it.forCarbs ?: JSONObject.NULL).put("taken", it.taken ?: JSONObject.NULL)
        }).toString()

    /** From the suggestions' record's [lines] and the pre-boluses' [preBoluses]. */
    fun of(lines: List<String>, preBoluses: List<PreBolusRecord.Line>): List<Sent> {
        val taken = preBoluses.mapNotNull {
            when (it.kind) {
                PreBolusRecord.START -> Sent(it.t, it.hundredths, 0, taken = -it.belowTarget)
                PreBolusRecord.FINISH -> Sent(it.t, it.hundredths, it.carbs, taken = it.preBolusLine)
                else -> null
            }
        }
        // A line cut short by a stop says nothing.
        val sized = lines.mapNotNull { line -> runCatching { sized(JSONObject(line)) }.getOrNull() }
        fun same(a: Sent, b: Sent) = a.hundredths == b.hundredths && a.carbs == b.carbs && abs(a.t - b.t) <= MATCH_MS
        return sized.map { s -> s.copy(taken = taken.filter { same(it, s) }.minByOrNull { abs(it.t - s.t) }?.taken) } +
            taken.filter { p -> sized.none { same(it, p) } }
    }

    private fun sized(o: JSONObject): Sent? = when {
        o.optString("what") == "panel" -> {
            val quote = o.getJSONObject("quote")
            val offered = o.getInt("offered")
            Sent(o.getLong("t"), if (o.isNull("typed")) offered else o.getInt("typed"), quote.getInt("carbs"), offered, quote.getInt("forCarbs"))
        }
        o.optString("kind") == "delivered" -> {
            val suggested = o.getInt("hundredths")
            // `asked`: the size he set on the watch.
            Sent(o.getLong("t"), o.optInt("asked", suggested), 0, suggested, 0)
        }
        else -> null
    }

    /** A pre-bolus's two lines are at most this far apart. */
    private const val MATCH_MS = 3 * 60_000L
}
