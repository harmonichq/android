package com.harmonichq.android

import android.content.Context
import com.harmonichq.clock.PumpClock
import com.harmonichq.data.HarmonicData
import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentEGVGuiDataResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentEGVGuiDataResponse.EGVStatus
import com.jwoglom.pumpx2.pump.messages.response.historyLog.DexcomG6CGMHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.DexcomG7CGMHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import java.time.Duration
import java.time.Instant

/**
 * The pump's G6 and G7 readings as Harmonic's glucose readings (#124): its current reading and
 * the readings in its history, each moved onto the phone's clock (ADR 86), with the arrow from the
 * rate the sensor sends. A reading the pump dated before its clock was first measured is not
 * taken: its time was never corrected, and could pair it with the wrong copy from Share. Nor is a
 * history reading more than a day old: the history fetch can bring months after a move. A number
 * of 0 or below is no reading, as Share's are not; LOW and HIGH are kept whatever value comes with them.
 */
object PumpGlucose {
    /** The reading in a reply fresh from the pump; none for any other reply. */
    fun readings(context: Context, message: Message): List<GlucoseReading> =
        readings(message, HarmonicData.pumpClock(context), Instant.now())

    /** The reading in a record of the pump's history; none for any other record. */
    fun readings(context: Context, log: HistoryLog): List<GlucoseReading> =
        readings(log, HarmonicData.pumpClock(context), Instant.now())

    /** What [pumpMessage], a reply or a history record, holds, read by [clock] when the phone's clock reads [now]. */
    internal fun readings(pumpMessage: Any, clock: PumpClock, now: Instant): List<GlucoseReading> {
        val reading = when (pumpMessage) {
            is CurrentEGVGuiDataResponse -> pumpMessage.run {
                when (egvStatus) {
                    EGVStatus.VALID -> reading(clock, now, bgReadingTimestampSeconds, cgmReading, Bound.NONE, trendRate)
                    EGVStatus.LOW -> reading(clock, now, bgReadingTimestampSeconds, cgmReading, Bound.BELOW, trendRate)
                    EGVStatus.HIGH -> reading(clock, now, bgReadingTimestampSeconds, cgmReading, Bound.ABOVE, trendRate)
                    else -> null
                }
            }
            is DexcomG7CGMHistoryLog -> pumpMessage.run {
                history(clock, now, egvTimestamp, glucoseValueStatusRaw, currentGlucoseDisplayValue, rate)
            }
            is DexcomG6CGMHistoryLog -> pumpMessage.run {
                history(clock, now, timeStampSeconds, glucoseValueStatusRaw, currentGlucoseDisplayValue, rate)
            }
            else -> null
        }
        return listOfNotNull(reading)
    }

    /** A history record's reading: status 0 is a number, 1 HIGH, 2 LOW; any other is not shown. */
    private fun history(clock: PumpClock, now: Instant, timeSec: Long, status: Int, value: Int, rate: Int): GlucoseReading? {
        val bound = when (status) {
            0 -> Bound.NONE
            1 -> Bound.ABOVE
            2 -> Bound.BELOW
            else -> return null
        }
        return reading(clock, now, timeSec, value, bound, rate)
            ?.takeIf { it.timeMs >= (now - HISTORY_KEPT).toEpochMilli() }
    }

    /**
     * The reading the pump gave [value] for, with [bound] LOW or HIGH as its status says, or NONE when
     * it is a number; a number out of the sensor's range is LOW or HIGH, as Share's are.
     */
    private fun reading(clock: PumpClock, now: Instant, timeSec: Long, value: Int, bound: Bound, rate: Int): GlucoseReading? {
        if (timeSec == 0L || (bound == Bound.NONE && value <= 0) || !clock.covers(timeSec)) return null
        val shown = if (bound == Bound.NONE) Bound.of(value) else bound
        return GlucoseReading(
            timeMs = clock.moments(listOf(timeSec), now).single().toEpochMilli(),
            mgdl = value.takeIf { shown == Bound.NONE },
            trend = Trend.fromRate(rate),
            bound = shown,
            arrivedMs = now.toEpochMilli(),
        )
    }

    private val HISTORY_KEPT: Duration = Duration.ofHours(24)
}
