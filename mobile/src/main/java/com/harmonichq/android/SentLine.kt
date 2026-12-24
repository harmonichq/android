package com.harmonichq.android

import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.Quote
import org.json.JSONObject

/**
 * The suggestions' record's line for a bolus sent from the Bolus panel, the phone's or the watch's (#123, #330): the
 * pump's first answer to it, the quote, and the dose offered and typed. The food and correction parts come from it.
 */
internal object SentLine {
    /** [offered] hundredths worked out from [quote], and [typed] sent in place of them, null when they were taken. */
    fun of(t: Long, kind: String, answer: Answer, offered: Int, typed: Int?, correction: Boolean, quote: Quote) = JSONObject().apply {
        put("t", t)
        put("what", "panel")
        put("kind", kind)
        put("bolusId", answer.id)
        put("firstOutcome", answer.outcome.wire)
        put("offered", offered)
        put("typed", typed ?: JSONObject.NULL)
        // Off, the quote's forBloodSugar and onBoard are the amounts not used (#165).
        put("correction", correction)
        put("quote", JSONObject().apply {
            put("carbs", quote.carbs)
            put("bloodSugar", quote.bloodSugar ?: JSONObject.NULL)
            put("hundredths", quote.hundredths)
            put("forCarbs", quote.forCarbs)
            put("forBloodSugar", quote.forBloodSugar)
            put("onBoard", quote.onBoard)
            put("carbRatio", quote.carbRatio)
            put("target", quote.target)
            put("correctionFactor", quote.correctionFactor)
        })
    }
}
