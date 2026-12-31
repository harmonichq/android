package com.harmonichq.bolus

/**
 * What came of a request, in the words of the phone and watch messages
 * (garmin `docs/system-spec.md`, "Phone and watch messages").
 */
enum class Outcome(val wire: String) {
    SENDING("sending"),
    SENT("sent"),
    NOT_SENT("notSent"),
    NO_ANSWER("noAnswer"),
    CANCELING("canceling"),
    CANCELED("canceled"),
    CANCEL_NO_ANSWER("cancelNoAnswer"),
    LOGGED("logged"),
    NOT_LOGGED("notLogged"),
}

/**
 * The answer to one request.
 *
 * [id] is the request's own id. [carbs] is the bolus's carbs when the request
 * names a bolus. [deliveredMilliunits] is what the pump reports it delivered,
 * exactly as it reports it (thousandths of a unit), or null when it has not
 * reported it. [running] is true while a sent bolus may still be delivering.
 * [entry] is the store's id of carbs logged on the phone.
 */
data class Answer(
    val id: String,
    val outcome: Outcome,
    val carbs: Int? = null,
    val deliveredMilliunits: Long? = null,
    val running: Boolean = false,
    val entry: Long? = null,
)

/** The part of a bolus the pump gives evenly over [minutes] after what it gives at once, in [hundredths] of a unit (#324). */
data class Later(val hundredths: Int, val minutes: Int)

/**
 * An extended bolus Harmonic sent, whose later part may not be in the pump's history yet: sent at [sentAt] (Unix seconds)
 * under the pump's number [pumpBolusId]. [unanswered]: the pump gave no answer to it, or to its Stop, and has read idle since.
 */
data class SentExtended(val id: String, val sentAt: Long, val pumpBolusId: Int?, val unanswered: Boolean)

/** Carbs eaten without a bolus, logged at [time] (Unix seconds). */
data class LoggedCarbs(val id: String, val time: Long, val grams: Int)

/**
 * The Harmonic bolus still in progress: being sent, running on the pump, not
 * answered, or being cancelled. [hundredths] is what was asked for, in
 * hundredths of a unit, and [carbs] its carbs; [deliveredMilliunits] and
 * [running] are as in [Answer].
 */
data class CurrentBolus(
    val id: String,
    val hundredths: Int,
    val carbs: Int,
    val outcome: Outcome,
    val running: Boolean,
    val deliveredMilliunits: Long? = null,
)
