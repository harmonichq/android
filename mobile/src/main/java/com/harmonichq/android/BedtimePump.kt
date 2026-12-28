package com.harmonichq.android

import com.harmonichq.ui.tuning.LowAlert
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CGMGlucoseAlertSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentEGVGuiDataRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CGMGlucoseAlertSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentEGVGuiDataResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentEGVGuiDataResponse.EGVStatus
import java.time.Duration
import java.time.Instant

/**
 * What a night's round has to know of the pump beside Control-IQ: whether its own low alert is on. It asks only when told to, and sends
 * nothing else.
 */
internal class BedtimePump(
    private val clock: () -> Instant,
    /** A pump time on the phone's clock. */
    private val dated: (Long) -> Instant,
    private val send: (Message) -> Unit,
) {
    private class Said(val lowAlert: LowAlert, val at: Instant)

    @Volatile private var lowAlert: Said? = null
    /** When the pump last had a glucose reading of its own, without which its low alert is silent. */
    @Volatile private var readingAt: Instant? = null
    private val asked = mutableMapOf<Class<*>, Instant>()

    /** Known while the pump's last answer, and its own reading, are no older than [age]. */
    fun lowAlert(age: Duration): LowAlert {
        fun good(at: Instant?) = at != null && Duration.between(at, clock()).abs() <= age
        return lowAlert?.takeIf { good(it.at) && good(readingAt) }?.lowAlert ?: LowAlert.Unknown
    }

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
        }
    }

    private companion object {
        val HAS_READING = setOf(EGVStatus.VALID, EGVStatus.LOW, EGVStatus.HIGH)
        val LOW_ALERT_STANDS: Duration = Duration.ofMinutes(4)
        val ASK_AGAIN_AFTER: Duration = Duration.ofMinutes(1)
    }
}
