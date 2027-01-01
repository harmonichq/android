package com.harmonichq.watch

import com.harmonichq.bolus.Answer
import com.harmonichq.bolus.BolusQuotes
import com.harmonichq.bolus.BolusRequests
import com.harmonichq.bolus.Later
import com.harmonichq.bolus.LoggedCarbs
import com.harmonichq.bolus.Outcome
import com.harmonichq.bolus.PreBoluses
import com.harmonichq.bolus.Quote
import com.harmonichq.bolus.WaitingPreBolus
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseFeed
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * The pump as the watch's state shows it. In the app it is ControlX2's pump
 * connection and history; in the tests a fake pump.
 */
interface WatchPump {
    /** True while the pump is connected and answering. */
    val connected: Boolean

    /** Insulin on board as the pump last reported it, in thousandths of a unit, or null. */
    val onBoardMilliunits: Long?

    /** The pump's last bolus as it last reported it, or null. */
    val lastBolus: PastBolus?

    /** The pump's boluses from [sinceSec] (Unix seconds), oldest first. */
    suspend fun boluses(sinceSec: Long): List<PastBolus>

    /** The extended bolus whose later part runs (#324), whoever sent it, by the history as [boluses] last read it; null for none. */
    val extended: WatchExtended?

    /** Asks the pump for its insulin on board and boluses again; the answers arrive later. */
    fun ask()
}

/** A bolus the pump delivered: when (Unix seconds), and how much, in thousandths of a unit. */
data class PastBolus(val time: Long, val milliunits: Long)

/** An extended bolus, by the pump's number for it: [hundredths] in all, and what it gives at once and what is to come, until [untilMs]. */
data class WatchExtended(val pumpBolus: Int, val hundredths: Int, val atOnceMilliunits: Long, val toComeMilliunits: Long, val untilMs: Long)

/**
 * The phone side of the system spec's phone and watch messages (garmin
 * `docs/system-spec.md`, "Phone and watch messages"). Each message is the map
 * Connect IQ carries; [send] hands one to the watch.
 *
 * Every bolus, check, cancel and carbs entry goes through [requests], which
 * keeps the spec's rules: an id is acted on once, a request over 60 seconds
 * late is not acted on, and a bolus needs no tap on the phone. Quotes are
 * [quotes]'s, the same calculator the phone's Bolus panel asks. Glucose is
 * Dexcom Share's ([glucose]) and the rest of the state the pump's ([pump]).
 * Units in `quote`, `bolus` and `state.bolus` are hundredths of a unit.
 *
 * Pre-bolus (#103) is [preBoluses]'s, the Bolus panel's own: its numbers, and what the pump took,
 * written down whichever side sent it. A carbs quote while one waits is its Finish.
 *
 * What Harmonic suggests (#316) is [advice]'s: the state shows it, and `deliver`, `logNeeded` and
 * `dismiss` act on it only while it stands. A watch app that predates it ignores those fields, and a
 * phone that predates it sends no `features`, so the watch does not ask.
 *
 * An extended bolus (#324) is a `bolus` with `later` and `minutes`, and `stopExtended` ends what is still to come of one. The watch sends the later
 * part it showed, and the bolus layer refuses one the pump does not take.
 *
 * A meal he speaks into the watch (#430) comes as `sound`, which [sound] turns into words and [meals] into a meal. The watch has it saved
 * before a `bolus` or `carbs` names it, and that is acted on only if the meal's carbs can still be taken. A phone that cannot do it sends no `speak`.
 */
class WatchLink(
    private val send: (Map<String, Any>) -> Unit,
    private val requests: () -> BolusRequests?,
    private val quotes: BolusQuotes,
    private val glucose: GlucoseFeed,
    private val pump: WatchPump,
    private val preBoluses: PreBoluses? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val advice: WatchAdvice? = null,
    private val meals: WatchMeals? = null,
    private val sound: WatchSound? = null,
) {
    /** One message from the watch. A malformed one, or one of a `v` or `type` this phone does not know, is ignored. */
    suspend fun handle(message: Any?) {
        val m = message as? Map<*, *> ?: return
        if (number(m["v"]) != VERSION.toLong()) return
        val id = m["id"] as? String ?: return
        val sentAt = number(m["sentAt"]) ?: return
        when (m["type"]) {
            "refresh" -> {
                // Absent from an older watch app and from the data field, which changes nothing.
                val posts = m["posts"] as? Boolean
                posts?.let { advice?.posts(it) }
                pump.ask()
                // Only the watch app says it, so the data field does not take what the app is to open on.
                if (posts != null) opened() else sendState()
            }
            "quote" -> quote(id, sentAt, int(m["carbs"]) ?: return, m["kind"] == PRE_BOLUS)
            "bolus" -> when (val meal = m["meal"] as? String) {
                null -> {
                    val again = requests()?.answered(id) != null
                    bolus(m, id, sentAt)?.let { if (!again && it.outcome != Outcome.NOT_SENT) meals?.typed(int(m["carbs"])!!, id, bolus = true) }
                }
                else -> delivering.withLock { using(meal, id, Outcome.NOT_SENT, int(m["carbs"]) ?: 0) { bolus(m, id, sentAt) } }
            }
            "endPreBolus" -> {
                preBoluses?.end(m["preBolusId"] as? String ?: return)
                sendState()
            }
            "undoEndPreBolus" -> {
                preBoluses?.undo(m["preBolusId"] as? String ?: return)
                sendState()
            }
            "check" -> {
                val bolusId = m["bolusId"] as? String ?: return
                act(id, Outcome.NO_ANSWER, answers = bolusId) { it.check(id, sentAt, bolusId) }
            }
            "cancel" -> {
                val bolusId = m["bolusId"] as? String ?: return
                act(id, Outcome.CANCEL_NO_ANSWER) { it.cancel(id, sentAt, bolusId) }
            }
            "stopExtended" -> {
                val (pumpBolus, atOnce) = (int(m["bolus"]) ?: return) to (number(m["atOnce"]) ?: return)
                act(id, Outcome.CANCEL_NO_ANSWER) { it.stopExtended(id, sentAt, pumpBolus, atOnce) }
            }
            "carbs" -> {
                val grams = int(m["grams"]) ?: return
                val meal = m["meal"] as? String
                val candy = m["candy"] as? String
                logging.withLock {
                    when (meal) {
                        null -> act(id, Outcome.NOT_LOGGED) { logCarbs(it, id, sentAt, grams, candy, int(m["count"])) { candy == null && meals?.typed(grams, id, bolus = false) == true } }
                        // The answer to the first was lost: Try again is a new request.
                        meals?.logged -> answer(Answer(id, Outcome.LOGGED))
                        else -> using(meal, id, Outcome.NOT_LOGGED, grams) {
                            // Marked before the answer goes out, which may fail.
                            act(id, Outcome.NOT_LOGGED) { r -> logCarbs(r, id, sentAt, grams) { true }.also { if (it.outcome == Outcome.LOGGED) meals?.logged = meal } }
                        }
                    }
                }
            }
            "deliver" -> {
                val suggestion = m["suggestionId"] as? String ?: return
                val units = int(m["units"]) ?: return
                delivering.withLock { standing(id, Outcome.NOT_SENT, { suggestion()?.id == suggestion }) { advice?.deliver(id, sentAt, suggestion, units) } }
            }
            "logNeeded" -> {
                val needed = m["carbsNeededId"] as? String ?: return
                val grams = int(m["grams"]) ?: return
                logging.withLock { standing(id, Outcome.NOT_LOGGED, { advice?.carbsNeeded?.id == needed }) { logCarbs(it, id, sentAt, grams) } }
            }
            "dismiss" -> {
                val run = m["run"] as? String
                (m["suggestionId"] as? String)?.let { advice?.dismissSuggestion(it, run) }
                (m["carbsNeededId"] as? String)?.let { advice?.dismissCarbs(it, run) }
                sendState()
            }
            "posted" -> advice?.posted(m["run"] as? String ?: return)
            in SOUND -> spoken(m, m["meal"] as? String ?: return)
            "askMic" -> meals?.askForMicrophone()
            "mealSave" -> {
                val meal = m["meal"] as? String ?: return
                if (meals == null || clockMs() / 1000 - sentAt > SAVE_LATE_AFTER_S) return
                // It comes before every tap. For a meal the watch logged, Log carbs is then told so again.
                val saved = if (logging.withLock { meal == meals.logged }) WatchSaved(WatchSaved.Outcome.SAVED) else meals.save(meal)
                Timber.i("WatchLink: $id ${saved.outcome.wire}")
                send(linkedMapOf<String, Any>("v" to VERSION, "type" to "mealSaved", "id" to id, "meal" to meal, "outcome" to saved.outcome.wire).apply { saved.why?.let { put("why", it) } })
            }
        }
    }

    /** What was last sent of the meal he spoke last: both go again when the watch says again that he is done. */
    private class Spoken(val meal: String) {
        @Volatile var sent = emptyList<Map<String, Any>>()
    }
    @Volatile private var spoken: Spoken? = null

    /** A piece of what he says as the meal [id], its end, or that he dropped it. */
    private suspend fun spoken(m: Map<*, *>, id: String) {
        if (meals == null || sound == null) return
        when (m["type"]) {
            "sound" -> sound.piece(id, int(m["n"]) ?: return, (m["sound"] as? List<*> ?: return).map { (it as? Number)?.toByte() ?: return }.toByteArray())
            "soundDrop" -> sound.drop(id)
            "soundEnd" -> {
                spoken?.takeIf { it.meal == id }?.let { return it.sent.forEach(send) }
                val said = Spoken(id).also { spoken = it }
                fun answer(type: String, vararg fields: Pair<String, Any>) = (linkedMapOf<String, Any>("v" to VERSION, "type" to type, "meal" to id) + fields).let { said.sent += it; send(it) }
                sound.end(id, int(m["pieces"]) ?: return) { words ->
                    answer("words", "words" to words)
                    if (words.isEmpty()) return@end
                    val meal = meals.workOut(id, words)
                    val foods = meal.foods.map { f ->
                        linkedMapOf<String, Any>("name" to f.name, "under" to f.under).apply {
                            if (f.unsure) put("unsure", true)
                            f.carbs?.let { put("carbs", it) }
                        }
                    }
                    answer("meal", *listOfNotNull("foods" to foods, "leftOut" to meal.leftOut, meal.total?.let { "total" to it }).toTypedArray())
                }
            }
        }
    }

    /**
     * [request], which has [grams], uses the carbs of [meal], a saved one: it runs only if they can be taken, and they are given back when it ends in [refusal]. Otherwise it
     * answers [refusal] with `gone`. A request [id] that was answered is answered the same again, and takes nothing.
     */
    private suspend fun using(meal: String, id: String, refusal: Outcome, grams: Int, request: suspend () -> Answer?): Answer? {
        if (requests()?.answered(id) != null) return request()
        if (id in refused || meals?.take(meal) != true) {
            refused[id] = true
            answer(Answer(id, refusal), gone = true)
            return null
        }
        return request().also { if (it == null || it.outcome == refusal) meals.giveBack(meal) else meals.fed(meal, id, bolus = refusal == Outcome.NOT_SENT, grams) }
    }

    /** A bolus from the watch's panel, a pre-bolus or a Finish; null for a malformed one. Without a later part he chose, all of it would be given at once. */
    private suspend fun bolus(m: Map<*, *>, id: String, sentAt: Long): Answer? {
        val units = int(m["units"]) ?: return null
        val carbs = int(m["carbs"]) ?: return null
        val later = if ("later" !in m && "minutes" !in m) null else Later(int(m["later"]) ?: return null, int(m["minutes"]) ?: return null)
        if (later != null && "kind" in m) return null
        when (m["kind"]) {
            PRE_BOLUS -> preBoluses?.sending(id, PreBoluses.Sending.Start(units, int(m["target"]) ?: return null, int(m["belowTarget"]) ?: return null))
            FINISH -> preBoluses?.sending(id, PreBoluses.Sending.Finish(units, m["preBolusId"] as? String ?: return null, carbs, int(m["preBolus"]) ?: return null))
        }
        val kind = when (m["kind"]) {
            PRE_BOLUS -> WatchBolusKind.PRE_BOLUS
            FINISH -> WatchBolusKind.FINISH
            else -> WatchBolusKind.BOLUS
        }
        // None after a restart, or for a bolus of other carbs than were last asked about, or sent before they were.
        val from = quoted?.takeIf { it.kind == kind && it.quote.carbs == carbs && it.askedAt <= sentAt }
        val finishes = (m["preBolusId"] as? String)?.takeIf { kind == WatchBolusKind.FINISH }
        fun outdated() = finishes != null && outdated(finishes, from)
        return act(id, Outcome.NOT_SENT, answers = id, gone = { it.outcome == Outcome.NOT_SENT && outdated() }) { r ->
            val again = r.answered(id) != null
            r.bolus(id, sentAt, units, carbs, later, stands = { !outdated() }).also { if (!again && from != null) advice?.sent(from.sentAs(units, it).copy(later = later)) }
        }
    }

    /** The dose last worked out for the watch, which asked at [askedAt] by its own clock: [units], and [offUnits] with Correction off, null where it has no such switch. A Finish's took off for [waiting]. */
    private class Quoted(val askedAt: Long, val kind: WatchBolusKind, val quote: Quote, val units: Int, val offUnits: Int?, val waiting: WaitingPreBolus? = null) {
        /** A size that is neither was changed from the one with the correction in it: the watch does not say. */
        fun sentAs(hundredths: Int, answer: Answer): WatchBolus {
            val off = hundredths != units && hundredths == offUnits
            return WatchBolus(kind, hundredths, if (off) hundredths else units, !off, quote, answer)
        }
    }
    @Volatile private var quoted: Quoted? = null

    /**
     * Whether a Finish of [preBolusId], worked out as [from], is from before the last suggestion the pump took (#399), which counts also once
     * the pre-bolus lapsed. With no quote it is from, as after a restart, any suggestion the pump took makes it so: he is to ask again.
     */
    private fun outdated(preBolusId: String, from: Quoted?): Boolean {
        val now = preBoluses?.find(preBolusId) ?: return false
        return now.suggested != from?.waiting?.takeIf { it.id == preBolusId }?.suggested.orEmpty()
    }

    /** Held through a request of each kind, so the same id sent twice at once is acted on once. */
    private val delivering = Mutex()
    private val logging = Mutex()

    /** Requests refused with nothing in the bolus layer's log, and whether each was gone: it answers the same again. In memory, as what they named is. */
    private val refused = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, Boolean>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 50
    })

    /**
     * One request about what Harmonic asks of him: [request] runs only while what it names [stands], and once
     * for its [id]. One that no longer stands answers [refusal] with `gone`, so the watch does not offer to try it again.
     */
    private suspend fun standing(id: String, refusal: Outcome, stands: () -> Boolean, request: suspend (BolusRequests) -> Answer?) {
        val requests = requests()
        val answer = requests?.answered(id) ?: if (requests != null && id !in refused && stands()) request(requests) else null
        if (answer != null) return answer(answer)
        answer(Answer(id, refusal), gone = refused.getOrPut(id) { !stands() })
    }

    /** Carbs logged once, then handed on for the carb log. [inDiary] is asked once they are. */
    private suspend fun logCarbs(requests: BolusRequests, id: String, sentAt: Long, grams: Int, candy: String? = null, count: Int? = null, inDiary: suspend () -> Boolean = { false }): Answer {
        requests.answered(id)?.let { return it }
        return requests.logCarbs(id, sentAt, grams).also { if (it.outcome == Outcome.LOGGED) advice?.logged(LoggedCarbs(id, sentAt, grams), candy, count, inDiary()) }
    }

    /** True while a Harmonic bolus is in progress, or the pump's history has yet to tell of an extended one's later part, so the state is worth sending often. */
    fun bolusInProgress(): Boolean {
        val requests = requests() ?: return false
        return requests.current() != null ||
            requests.extended().any { sent -> !sent.unanswered && clockMs() / 1000 < sent.sentAt + UNTOLD_S && sent.pumpBolusId?.let { it != toldExtended && !requests.stopped(it) } == true }
    }

    /** The pump's number of the extended bolus last in the state. */
    @Volatile private var toldExtended: Int? = null

    /**
     * True when anything the watch's state shows, that the phone can learn of
     * without a read of its history, differs from the state last sent: the pump
     * connected or not, insulin on board, the pump's last bolus, the current
     * bolus. Readings have their own signal.
     */
    fun changed() = known() != sentKnown

    /** True when the pump is connected, or not, unlike in the state last sent. */
    fun pumpChanged() = pump.connected != sentKnown?.first()

    /**
     * True when what is asked of him differs from the state last sent. It is sent at once also to a watch
     * whose app is closed, as that is what the watch app's own notification is posted from.
     */
    fun askedChanged() = asked() != sentAsked

    private fun asked(): List<Any?> = listOf(suggestion(), advice?.carbsNeeded)
    @Volatile private var sentAsked: List<Any?> = listOf(null, null)

    /** The suggested bolus as Now shows it: Carbs needed comes before it. */
    private fun suggestion() = advice?.suggestion?.takeIf { advice.carbsNeeded == null }

    /** The watch app is in use: a forecast that a bolus dropped is worked out again, as while Now is on screen. */
    fun look() {
        advice?.look()
    }

    private fun known(): List<Any?> = listOf(pump.connected, pump.onBoardMilliunits, pump.lastBolus, pump.extended, requests()?.current(), preBoluses?.waiting()) +
        listOf(asked(), advice?.forecast, advice?.carbsOnBoard, meals?.speak)
    @Volatile private var sentKnown: List<Any?>? = null

    /**
     * In place of [sendState] when the state could not go anyway: it is not built, and what it
     * would show counts as sent, as it did for a state built and dropped.
     */
    fun skipState() {
        sentKnown = known()
        sentAsked = asked()
    }

    /** What Open on a notification asked for, and until when: the next state the watch app asks for names it, once. */
    @Volatile private var opening: Pair<String, Long>? = null

    /** The watch app is being opened to show [what]: [SUGGESTION] or [CARBS_NEEDED]. */
    fun open(what: String) { opening = what to clockMs() + OPENING_MS }

    /** The watch app is open: it is sent the state, with what it was opened for. */
    suspend fun opened() {
        val what = opening?.takeIf { clockMs() < it.second }?.first
        opening = null
        sendState(what)
    }

    /** Sends the watch the phone's state. [open]: what the watch app is to open on. */
    suspend fun sendState(open: String? = null) {
        val nowMs = clockMs()
        skipState()   // a history that cannot be read is not read again until something changes
        val boluses = pump.boluses(nowMs / 1000 - DAY_MS / 1000)
        sentKnown = known()   // the read may have found an extended bolus
        val suggestion = suggestion()
        val carbsNeeded = advice?.carbsNeeded
        sentAsked = listOf(suggestion, carbsNeeded)
        val readings = glucose.since(nowMs - DAY_MS)
        val connected = pump.connected
        val state = linkedMapOf<String, Any>(
            "v" to VERSION,
            "type" to "state",
            "now" to (nowMs / 1000).toInt(),
            "readings" to readings.map { listOf((it.timeMs / 1000).toInt(), it.mgdl ?: bounds.getValue(it.bound)) },
            "trend" to (readings.lastOrNull()?.trend?.let(trends::getValue) ?: "none"),
            "boluses" to boluses.map { listOf(it.time.toInt(), it.milliunits.toInt()) },
            "pump" to connected,
        )
        pump.onBoardMilliunits?.takeIf { connected }?.let { state["iob"] = it.toInt() }
        // The bolus layer stops naming a bolus once the pump shows it is not running.
        requests()?.current()?.let { b ->
            state["bolus"] = linkedMapOf<String, Any>(
                "id" to b.id, "units" to b.hundredths, "carbs" to b.carbs, "outcome" to b.outcome.wire, "running" to b.running,
            ).apply { b.deliveredMilliunits?.let { put("delivered", it.toInt()) } }
        }
        pump.extended?.let { e ->
            toldExtended = e.pumpBolus
            state["extended"] = linkedMapOf<String, Any>(
                "bolus" to e.pumpBolus, "units" to e.hundredths, "atOnce" to e.atOnceMilliunits.toInt(), "toCome" to e.toComeMilliunits.toInt(), "until" to sec(e.untilMs),
            )
        }
        preBoluses?.waiting()?.let { p ->
            state["preBolus"] = linkedMapOf<String, Any>("id" to p.id, "sentAt" to (p.sentMs / 1000).toInt(), "units" to p.hundredths)
        }
        meals?.speak?.let { state["speak"] = it.wire }
        if (advice != null) {
            state["features"] = FEATURES
            open?.let { state["open"] = it }
            advice.candies.takeIf { it.isNotEmpty() }?.let { all -> state["candies"] = all.map { listOf(it.id, it.name, it.thousandths) } }
            advice.forecast?.let { f ->
                state["forecast"] = linkedMapOf<String, Any>("at" to sec(f.readingMs), "line" to f.line, "lowest" to f.lowest, "lowestAt" to sec(f.lowestMs))
            }
            advice.carbsOnBoard?.let { state["carbsOnBoard"] = linkedMapOf<String, Any>("grams" to it.grams, "at" to sec(it.readingMs)) }
            suggestion?.let { s ->
                state[SUGGESTION] = linkedMapOf<String, Any>(
                    "id" to s.id, "run" to s.run, "units" to s.hundredths, "needed" to s.needed,
                    "lowest" to s.lowest, "target" to s.target, "at" to sec(s.readingMs), "quiet" to s.quiet,
                )
            }
            carbsNeeded?.let { c ->
                state[CARBS_NEEDED] = linkedMapOf<String, Any>(
                    "id" to c.id, "run" to c.run, "grams" to c.grams, "lowIn" to c.lowInMinutes, "lowest" to c.lowest, "at" to sec(c.readingMs),
                )
            }
        }
        send(state)
    }

    private fun sec(ms: Long) = (ms / 1000).toInt()

    /**
     * Answers a quote for [carbs] with the blood sugar the Bolus panel would fill in:
     * the newest reading, unless it counts as no reading (over 30 minutes old).
     * With no quote (the pump has not given its bolus settings) nothing is sent,
     * and the watch shows its keypad again when its wait ends.
     */
    private suspend fun quote(id: String, askedAt: Long, carbs: Int, preBolus: Boolean) {
        val reading = glucose.latest()?.takeIf { clockMs() - it.timeMs <= NO_READING_AFTER_MS }
        // Dexcom's LOW and HIGH at 40 and 400, as the Bolus panel works out with.
        val bloodSugar = reading?.let { it.mgdl ?: bounds.getValue(it.bound) }
        val answer = linkedMapOf<String, Any>("v" to VERSION, "type" to "quote", "id" to id)
        if (preBolus) {
            val p = preBoluses ?: return
            val q: Quote = quotes.quote(0, bloodSugar ?: return) ?: return
            val target = p.target()
            val below = PreBoluses.belowTarget(q, target) ?: return
            answer += listOf("units" to q.hundredths + below, "carbs" to 0, "kind" to PRE_BOLUS, "target" to target, "belowTarget" to below)
            answer += madeOf(q, reading)
            quoted = Quoted(askedAt, WatchBolusKind.PRE_BOLUS, q, q.hundredths + below, null)
            return send(answer)
        }
        val q: Quote = quotes.quote(carbs, bloodSugar) ?: return
        // The dose with Correction off, worked out with it, so the watch's switch waits for nothing (#165's rules).
        val carbsOnly = q.carbsOnly()
        var units = q.hundredths
        val off = linkedMapOf<String, Any>("units" to carbsOnly.hundredths)
        val waiting = preBoluses?.waiting()
        if (waiting == null) {
            answer += listOf("units" to units, "carbs" to carbs)
        } else {
            // The pump's insulin on board, to the hundredth, as the Bolus panel reads it.
            val onBoard = pump.onBoardMilliunits?.let { java.math.BigDecimal.valueOf(it).movePointLeft(1).setScale(0, java.math.RoundingMode.HALF_UP).toInt() } ?: 0
            // The watch has one Pre-bolus row, which holds the suggestions' part too.
            fun takenOff(q: Quote) = PreBoluses.line(q, waiting, onBoard) + PreBoluses.suggestedLine(q, waiting, onBoard)
            val line = takenOff(q)
            units = PreBoluses.finishDose(q, line)
            answer += listOf("units" to units, "carbs" to carbs, "kind" to FINISH, "preBolusId" to waiting.id, "preBolus" to line)
            val offLine = takenOff(carbsOnly)
            off += listOf("units" to PreBoluses.finishDose(carbsOnly, offLine), "preBolus" to offLine)
        }
        answer += madeOf(q, reading)
        if (bloodSugar != null) {
            val more = off.getValue("units") as Int - units
            if (bloodSugar < LOW_UNDER && more > 0) off["notTakenOff"] = more
            answer["off"] = off
        }
        quoted = Quoted(askedAt, if (waiting == null) WatchBolusKind.BOLUS else WatchBolusKind.FINISH, q, units, off.getValue("units") as Int, waiting)
        send(answer)
    }

    /** What a dose is made of: its carbs, and with a reading, the correction (blood sugar and on board together) and that reading. */
    private fun madeOf(q: Quote, reading: GlucoseReading?): Map<String, Any> = linkedMapOf<String, Any>("forCarbs" to q.forCarbs).apply {
        if (reading == null) return@apply
        put("correction", q.forBloodSugar + q.onBoard)
        put("reading", q.bloodSugar!!)
        put("readingAt", sec(reading.timeMs))
    }

    /** Runs one request through the bolus layer, [cannot] when its log cannot be read, answers it, [gone] or not, then sends the state. */
    private suspend fun act(id: String, cannot: Outcome, answers: String? = null, gone: (Answer) -> Boolean = { false }, request: suspend (BolusRequests) -> Answer): Answer {
        val requests = requests()
        val answer = requests?.let { request(it) } ?: Answer(id, cannot)
        answers?.let { preBoluses?.answered(it, answer) }
        answer(answer.copy(id = id), gone = gone(answer))
        return answer
    }

    /** Sends [answer], [gone] when what it was about no longer stands, then the state. */
    private suspend fun answer(answer: Answer, gone: Boolean = false) {
        Timber.i("WatchLink: ${answer.id} ${answer.outcome.wire}${if (gone) ", gone" else ""}")
        send(
            linkedMapOf<String, Any>("v" to VERSION, "type" to "result", "id" to answer.id, "outcome" to answer.outcome.wire).apply {
                if (gone) put("gone", true)
                answer.deliveredMilliunits?.let { put("delivered", it.toInt()) }
                answer.carbs?.let { put("carbs", it) }
            },
        )
        sendState()
    }

    /** A whole number as Connect IQ delivers one, an Integer or a Long. */
    private fun number(x: Any?): Long? = when (x) {
        is Int -> x.toLong()
        is Long -> x
        else -> null
    }

    private fun int(x: Any?): Int? = number(x)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

    companion object {
        /** The messages' version: 2 since their units became hundredths. A message of any other is ignored. */
        const val VERSION = 2
        /** The pump's history tells of a later part well within this of its Deliver. After that the state once a minute is enough. */
        private const val UNTOLD_S = 15 * 60

        /** In the state's `features`: this phone sends what Harmonic suggests, and takes the requests about it. From 2 it takes an extended bolus too (#324): an older one would give all of it at once. */
        const val FEATURES = 2
        /** A reading under this, mg/dL, is low. */
        private const val LOW_UNDER = 70
        /** The state's fields for what the phone asks of him, and the values of its `open`. */
        const val SUGGESTION = "suggestion"
        const val CARBS_NEEDED = "carbsNeeded"
        /** How long after Open the watch app counts as opened by it: he has to say yes on the watch first. */
        const val OPENING_MS = 60_000L
        private const val PRE_BOLUS = "preBolus"
        private const val FINISH = "finish"
        /** The watch's id, in its `manifest.xml` in harmonichq/garmin. */
        const val APP_ID = "0e4c31d8-1388-4543-941f-87c46f1ca7c0"
        /** The watch's activity data field's id, in `field/manifest.xml` in harmonichq/garmin. It reads the same state. */
        const val FIELD_APP_ID = "3f38b6e1-0874-40e0-8c6f-10d774f515a0"
        /** The messages of a recording, which are taken in the order they came. */
        internal val SOUND = setOf("sound", "soundEnd", "soundDrop")
        /** As the bolus layer has it for a bolus. */
        private const val SAVE_LATE_AFTER_S = 60
        const val DAY_MS = 24 * 60 * 60_000L
        /** A reading counts as no reading after 30 minutes (system spec, rule 7). */
        const val NO_READING_AFTER_MS = 30 * 60_000L

        /** Dexcom's own names for its trend arrows, which the watch reads. */
        private val trends = mapOf(
            Trend.DOUBLE_UP to "doubleUp",
            Trend.SINGLE_UP to "singleUp",
            Trend.FORTY_FIVE_UP to "fortyFiveUp",
            Trend.FLAT to "flat",
            Trend.FORTY_FIVE_DOWN to "fortyFiveDown",
            Trend.SINGLE_DOWN to "singleDown",
            Trend.DOUBLE_DOWN to "doubleDown",
        )

        /** Dexcom's LOW and HIGH, which carry no number, as the edges of what it reads: 40 and 400 mg/dL. */
        private val bounds = mapOf(Bound.BELOW to 40, Bound.ABOVE to 400)
    }
}
