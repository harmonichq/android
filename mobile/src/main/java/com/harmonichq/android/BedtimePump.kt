package com.harmonichq.android

import android.content.SharedPreferences
import com.harmonichq.ui.tuning.LowAlert
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.models.MultiDay
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CGMGlucoseAlertSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQSleepScheduleRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentEGVGuiDataRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CGMGlucoseAlertSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQSleepScheduleResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentEGVGuiDataResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentEGVGuiDataResponse.EGVStatus
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant

/**
 * What a night's round has to know of the pump beside Control-IQ: when its Sleep schedules start, which is kept in [prefs], and
 * whether its own low alert is on. It asks for both only when told to, and sends nothing else.
 */
internal class BedtimePump(
    private val prefs: SharedPreferences,
    private val clock: () -> Instant,
    /** A pump time on the phone's clock. */
    private val dated: (Long) -> Instant,
    private val send: (Message) -> Unit,
) {
    private class Said(val lowAlert: LowAlert, val at: Instant)

    @Volatile private var lowAlert: Said? = null
    /** When the pump last had a glucose reading of its own, without which its low alert is silent. */
    @Volatile private var readingAt: Instant? = null
    @Volatile private var schedulesAt: Instant? = null
    private val asked = mutableMapOf<Class<*>, Instant>()

    /** Known while the pump's last answer, and its own reading, are no older than [age]. */
    fun lowAlert(age: Duration): LowAlert {
        fun good(at: Instant?) = at != null && Duration.between(at, clock()).abs() <= age
        return lowAlert?.takeIf { good(it.at) && good(readingAt) }?.lowAlert ?: LowAlert.Unknown
    }

    /** The Sleep schedules that are on; null until the pump has ever said. */
    val schedules: List<OvernightBasal.Sleep>? get() = prefs.getString(SCHEDULES, null)?.let { kept ->
        kept.split(";").filter { it.isNotEmpty() }.map { one ->
            val (start, days) = one.split(":").map { it.toInt() }
            OvernightBasal.Sleep(start, DayOfWeek.entries.filter { days and (1 shl it.ordinal) != 0 }.toSet())
        }
    }

    fun askSchedules() { if (old(schedulesAt, SCHEDULES_STAND)) ask(ControlIQSleepScheduleRequest()) }

    fun askLowAlert() {
        if (old(lowAlert?.at, LOW_ALERT_STANDS)) ask(CGMGlucoseAlertSettingsRequest())
        if (old(readingAt, LOW_ALERT_STANDS)) ask(CurrentEGVGuiDataRequest())
    }

    private fun old(at: Instant?, stands: Duration) = at == null || Duration.between(at, clock()).abs() >= stands

    /** Once a minute at the most: the answer takes a moment, and the pump can be away. */
    private fun ask(what: Message) {
        val now = clock()
        if (asked[what.javaClass]?.let { Duration.between(it, now).abs() < ASK_AGAIN_AFTER } == true) return
        asked[what.javaClass] = now
        send(what)
    }

    /** Every pump message, on the pump thread. */
    fun onPumpMessage(message: Message) {
        when (message) {
            is CGMGlucoseAlertSettingsResponse -> lowAlert = Said(if (message.lowGlucoseAlertEnabled != 0) LowAlert.On(message.lowGlucoseAlertThreshold) else LowAlert.Off, clock())
            is CurrentEGVGuiDataResponse -> readingAt = dated(message.bgReadingTimestampSeconds).takeIf { message.egvStatus in HAS_READING }
            is ControlIQSleepScheduleResponse -> {
                val on = listOf(message.schedule0, message.schedule1, message.schedule2, message.schedule3).filter { it.enabled != 0 }
                prefs.edit().putString(SCHEDULES, on.joinToString(";") { "${it.startTime().hour() * 60 + it.startTime().min()}:${days(it)}" }).apply()
                schedulesAt = clock()
            }
        }
    }

    /** The schedule's days as bits, Monday the lowest. PumpX2's own `activeDays()` misread them before 1.9.5: PumpSettingsDetails in the db module says how. */
    private fun days(s: ControlIQSleepScheduleResponse.SleepSchedule): Int {
        val mask = s.build()[1].toInt() and 0xFF
        return MultiDay.entries.filter { mask and it.id() != 0 }.sumOf { 1 shl it.ordinal }
    }

    private companion object {
        const val SCHEDULES = "sleep schedules"
        val HAS_READING = setOf(EGVStatus.VALID, EGVStatus.LOW, EGVStatus.HIGH)
        val SCHEDULES_STAND: Duration = Duration.ofHours(1)
        val LOW_ALERT_STANDS: Duration = Duration.ofMinutes(4)
        val ASK_AGAIN_AFTER: Duration = Duration.ofMinutes(1)
    }
}
