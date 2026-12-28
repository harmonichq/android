package com.harmonichq.android

import android.app.PendingIntent
import android.content.Context
import com.harmonichq.clock.PumpClock
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.ui.tuning.InTheWay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import kotlin.math.roundToLong

/**
 * "Test tonight" for one overnight round (docs/design/tuning-rounds.md, "Asked at bedtime"): his switch, when it is bedtime, whether the offer is over for the
 * night, and its notification, which alerts once a night and comes back silently. What else the round asks of a Start is its own.
 */
internal class BedtimeOffer(
    private val context: Context,
    private val kind: Kind,
    private val notices: RoundNotices,
    private val pump: BedtimePump,
    private val pumpClock: () -> PumpClock,
    /** When each suggested bolus the pump took was sent. */
    private val delivered: () -> List<Instant>,
) {
    /** The round's [name] and notification; how long before morning, and how soon before midnight, it can start; and [suffix], after the names of what is kept for it. */
    class Kind(val name: String, val notification: Int, val needs: Duration, val soonest: Duration, private val suffix: String) {
        fun key(name: String) = name + suffix
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** What the notification last said, so that it is posted only for something new. */
    private var posted: List<String>? = null

    /** His switch, off until he turns it on. */
    var asks: Boolean
        get() = prefs.getBoolean(kind.key(ASKS), false)
        set(on) = prefs.edit().putBoolean(kind.key(ASKS), on).apply()

    /** The night it is, by the pump's clock; null while that was never read. He goes to bed when Mute starts (#377), which is on the phone's clock. */
    fun tonight(now: Instant): OvernightBasal.Night? {
        val clock = pumpClock()
        val ahead = clock.aheadOfPhone(now) ?: return null
        // By whole quarter hours, as time zones differ: the minutes that a clock drifts would take his 3 AM past the last start.
        val zones = Duration.ofMinutes((ahead.toSeconds() / (15 * 60.0)).roundToLong() * 15)
        val bedtime = HarmonicSuggestions.settings(context).settings.run { muteStart.takeIf { mute } }?.plus(zones)
        return OvernightBasal.night(now, LocalDateTime.ofInstant(now + ahead, clock.zone), bedtime, kind.needs, kind.soonest)
    }

    /** The offer is over for this night alone. */
    fun notTonight(now: Instant) {
        tonight(now)?.let { prefs.edit().putString(kind.key(OVER), it.evening.toString()).apply() }
    }

    /** Whether the offer is over for [tonight]: he turned it down or took it, or a suggested bolus was delivered since bedtime began. */
    private suspend fun over(tonight: OvernightBasal.Night, now: Instant) = prefs.getString(kind.key(OVER), null) == tonight.evening.toString() ||
        withContext(Dispatchers.IO) { delivered() }.any { it >= tonight.opens && it <= now }

    /** What of bedtime stands in the way of a Start, and so of the offer. */
    suspend fun inTheWay(now: Instant): InTheWay? {
        val tonight = tonight(now)
        return when {
            tonight == null -> InTheWay("Bedtime", "Unknown")
            now !in tonight.opens..tonight.closes || over(tonight, now) -> InTheWay("Bedtime", "Over")
            !asks -> InTheWay("Ask to test at bedtime", "Off")
            else -> null
        }
    }

    /** Whether the offer stands, for a round whose Start is [clear] but for the pump's low alert. It asks the pump, when [connected], for that while it is bedtime. */
    suspend fun stands(now: Instant, connected: Boolean, clear: suspend () -> Boolean): Boolean {
        if (!asks) return false
        val tonight = tonight(now)?.takeIf { now in it.opens..it.closes } ?: return false
        if (over(tonight, now)) { notTonight(now); return false }
        if (connected) pump.askLowAlert()
        return clear()
    }

    /** Posts "Test tonight" while [offered], with [more] lines under its own, or takes it away. */
    fun notify(offered: Boolean, now: Instant, newest: GlucoseReading?, onBoard: Double?, more: List<String>, tap: PendingIntent, start: PendingIntent, dismiss: PendingIntent, swiped: String) {
        val evening = tonight(now)?.evening?.toString()
        if (!offered || newest == null || evening == null) {
            posted = null
            return notices.cancel(kind.notification)
        }
        val saying = listOf(kind.name, "${newest.mgdl} · On board ${InTheWay.onBoard(onBoard ?: return).value}", "Control-IQ off overnight") + more
        val alert = prefs.getString(kind.key(ALERTED), null) != evening
        if (!alert && saying == posted) return
        if (!notices.post(kind.notification, "Test tonight", saying, alert, tap, swiped, listOf("Start" to start, "Dismiss" to dismiss), stays = false)) return
        posted = saying
        if (alert) prefs.edit().putString(kind.key(ALERTED), evening).apply()
    }

    /** When bedtime next begins or, while [offered], ends. */
    fun next(offered: Boolean, now: Instant): Instant? = if (!asks) null else tonight(now)?.let { t ->
        if (offered) t.closes + Duration.ofSeconds(1) else t.opens.takeIf { it > now } ?: tonight(now + Duration.ofDays(1))?.opens
    }

    companion object {
        /** Tuning's preferences: his switch, and the nights the offer has alerted on and was turned down on, by the evening's date. */
        const val PREFS = "harmonic-tuning"
        private const val ASKS = "ask at bedtime"
        private const val ALERTED = "bedtime alerted"
        private const val OVER = "bedtime over"
    }
}

/** Whether he was at the app: a round that goes by itself then can sound at once. */
internal class AtTheApp(private val onScreen: StateFlow<Boolean>, private val clock: () -> Instant) {
    /** When the app was last on screen, now included; null when it has not been since it started. */
    @Volatile private var last: Instant? = null

    /** Each time it comes on screen or leaves it. */
    val changes: Flow<Boolean> get() = onScreen.onEach { on -> if (on || last != null) last = clock() }

    fun look() { if (onScreen.value) last = clock() }

    /** It was, in the [AWAKE_FOR] before [at]. */
    fun awake(at: Instant) = last?.let { it >= at - AWAKE_FOR } == true

    private companion object {
        /** He is awake this long after the app was on screen. */
        val AWAKE_FOR: Duration = Duration.ofMinutes(15)
    }
}
