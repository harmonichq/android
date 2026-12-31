package com.harmonichq.data

import com.harmonichq.clock.PumpClock
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BGHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BasalDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusRequestedMsg1HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusRequestedMsg2HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusRequestedMsg3HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.CannulaFilledHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.CartridgeFilledHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.CgmDataFsl2HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.ControlIQUserModeChangeHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.DexcomG6CGMHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.DexcomG7CGMHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.PumpingSuspendedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.TubingFilledHistoryLog
import java.time.Instant
import java.util.IdentityHashMap

/**
 * The pump's own history, as the records Harmonic's engine reads.
 *
 * The website's engine reads Tandem Source events through tconnectsync, by class
 * name and raw field (`LidBasalDelivery.commandedRate`, ...). The phone has the same
 * events from the pump over Bluetooth, parsed by pumpX2 under other names. This only
 * renames each event and field to tconnectsync's; `PumpRows` turns
 * them into store rows.
 *
 * The two parsers read the same 26-byte record in two layouts: Tandem Source keeps
 * each 4-byte word from byte 10 on in reverse order, so tconnectsync's big-endian
 * field at offset 16 is pumpX2's little-endian field at 14, and so on. Every field
 * below lines up under that rule. Events the engine does not read are skipped.
 *
 * Times are the one change: each moves onto the phone's clock through [PumpClock] (#86), so the
 * store holds the pump's events on the same clock as Dexcom's readings and the phone's own.
 */
object PumpEvents {
    /** The pump history types the engine reads, by pumpX2's (and the pump's) type id. */
    val TYPE_IDS: List<Int> = listOf(279, 256, 399, 372, 16, 20, 64, 65, 66, 55, 59, 280, 21, 33, 61, 63, 11, 229)

    /** Of those, a bolus's three request records and its start. They are read only together with its completion. */
    val BOLUS_REQUEST_TYPE_IDS: List<Int> = listOf(64, 65, 66, 55)

    /** A bolus's requests, its start and its completion, and what an extended one's later part adds: its start, how far it is and its end (#324). */
    val BOLUS_TYPE_IDS: List<Int> = BOLUS_REQUEST_TYPE_IDS + listOf(20, 59, 280, 21)

    /**
     * The record for one pump event: `name`, `seqNum`, `pumpTimeSec` (seconds since 2008 on
     * the wall clock, moved onto the phone's clock by [clock]), `epochSec` (the same moment as
     * an instant), `ownTimeSec` (as the pump's own clock had it) and the event's fields, a reading's `egvTimeStamp` moved like `pumpTimeSec`,
     * or null for an event the engine does not read.
     */
    fun record(log: HistoryLog, clock: PumpClock): Map<String, Any>? {
        val fields: Pair<String, Map<String, Any>> = when (log) {
            is BasalDeliveryHistoryLog -> "LidBasalDelivery" to mapOf(
                "commandedRateSourceRaw" to log.commandedRateSource,
                "commandedRate" to log.commandedRate,
                "profileBasalRate" to log.profileBasalRate,
                "algorithmRate" to log.algorithmRate,
                "tempRate" to log.tempRate,
            )
            is DexcomG6CGMHistoryLog -> "LidCgmDataGxb" to mapOf(
                "glucoseValueStatusRaw" to log.glucoseValueStatusRaw,
                "cgmDataTypeRaw" to log.cgmDataTypeRaw,
                "currentGlucoseDisplayValue" to log.currentGlucoseDisplayValue,
                "egvTimeStamp" to clock.reading(log.timeStampSeconds),
                "interval" to log.interval,
            )
            is DexcomG7CGMHistoryLog -> "LidCgmDataG7" to mapOf(
                "glucoseValueStatusRaw" to log.glucoseValueStatusRaw,
                "cgmDataTypeRaw" to log.cgmDataTypeRaw,
                "currentGlucoseDisplayValue" to log.currentGlucoseDisplayValue,
                "egvTimeStamp" to clock.reading(log.egvTimestamp),
                "interval" to log.interval,
            )
            is CgmDataFsl2HistoryLog -> "LidCgmDataFsl2" to mapOf(
                "glucoseValueStatusRaw" to (log.status and 0xFF),
                "currentGlucoseDisplayValue" to log.value,
                "egvTimeStamp" to clock.reading(log.timestamp),
            )
            is BGHistoryLog -> "LidBgReadingTaken" to mapOf(
                "bg" to log.bg,
                "iob" to exact(log.iob),
                "isf" to log.isf,
                "targetBg" to log.targetBG,
            )
            is BolusCompletedHistoryLog -> "LidBolusCompleted" to mapOf(
                "bolusId" to log.bolusId,
                "completionStatusRaw" to log.completionStatusId,
                "insulinDelivered" to exact(log.insulinDelivered),
                "insulinRequested" to exact(log.insulinRequested),
                "iob" to exact(log.iob),
            )
            is BolusRequestedMsg1HistoryLog -> "LidBolusRequestedMsg1" to mapOf(
                "bolusId" to log.bolusId,
                "carbAmount" to log.carbAmount,
                "bg" to log.bg,
                "iob" to exact(log.iob),
                "carbRatioRaw" to log.carbRatio,
            )
            is BolusRequestedMsg2HistoryLog -> "LidBolusRequestedMsg2" to mapOf(
                "bolusId" to log.bolusId,
                "optionsRaw" to log.options,
                "standardPercent" to log.standardPercent,
                "duration" to log.duration,
                "isf" to log.isf,
                "targetBg" to log.targetBG,
                "userOverrideRaw" to if (log.userOverride) 1 else 0,
                "declinedCorrectionRaw" to if (log.declinedCorrection) 1 else 0,
                "selectedIobRaw" to log.selectedIOB,
            )
            is BolusRequestedMsg3HistoryLog -> "LidBolusRequestedMsg3" to mapOf(
                "bolusId" to log.bolusId,
                "foodBolusSize" to exact(log.foodBolusSize),
                "correctionBolusSize" to exact(log.correctionBolusSize),
                "totalBolusSize" to exact(log.totalBolusSize),
            )
            // Not the engine's: `filled.py` reads it, for what the request of a bolus sent over Bluetooth leaves out.
            is BolusActivatedHistoryLog -> "LidBolusActivated" to mapOf(
                "bolusId" to log.bolusId,
                "iob" to exact(log.iob),
            )
            // These three are not the engine's either: `PumpRows` makes an extended bolus whole of them (#324).
            is BolexActivatedHistoryLog -> "LidBolexActivated" to mapOf("bolusId" to log.bolusId)
            is BolusDeliveryHistoryLog -> "LidBolusDelivery" to mapOf(
                "bolusId" to log.bolusID,
                "statusRaw" to log.bolusDeliveryStatusId,
                "requestedNow" to log.requestedNow,
                "requestedLater" to log.requestedLater,
                "deliveredTotal" to log.deliveredTotal,
            )
            is BolexCompletedHistoryLog -> "LidBolexCompleted" to mapOf(
                "bolusId" to log.bolusId,
                "completionStatusRaw" to log.completionStatusId,
                "insulinDelivered" to exact(log.insulinDelivered),
                "insulinRequested" to exact(log.insulinRequested),
            )
            is CartridgeFilledHistoryLog -> "LidCartridgeFilled" to emptyMap()
            is CannulaFilledHistoryLog -> "LidCannulaFilled" to emptyMap()
            is TubingFilledHistoryLog -> "LidTubingFilled" to emptyMap()
            is PumpingSuspendedHistoryLog -> "LidPumpingSuspended" to emptyMap()
            is ControlIQUserModeChangeHistoryLog -> "LidAaUserModeChange" to mapOf(
                "currentUserModeRaw" to log.currentUserMode,
                "previousUserModeRaw" to log.previousUserMode,
                "exerciseTime" to log.exerciseTime,
            )
            else -> return null
        }
        return mapOf(
            "name" to fields.first,
            "seqNum" to log.sequenceNum,
            "pumpTimeSec" to clock.onPhoneClock(log.pumpTimeSec),
            "epochSec" to clock.instant(log.pumpTimeSec).epochSecond,
            "ownTimeSec" to log.pumpTimeSec,
        ) + fields.second
    }

    /**
     * When each of [logs] was, in seconds since 1970, whatever the phone's zone did since: `moment`,
     * and for a reading `readingMoment` and the pump's own stamp `readingPumpTime`. Beside a [record],
     * which stays as it was, and for Day's drawing only: [PumpClock.moments] never refuses.
     */
    fun moments(logs: List<HistoryLog>, clock: PumpClock, now: Instant): Map<HistoryLog, Map<String, Any>> {
        val inOrder = logs.sortedBy { it.sequenceNum }
        val moments = IdentityHashMap<HistoryLog, Map<String, Any>>()
        for ((log, at) in inOrder.zip(clock.moments(inOrder.map { it.pumpTimeSec }, now))) {
            val stamp = when (log) {
                is DexcomG6CGMHistoryLog -> log.timeStampSeconds
                is DexcomG7CGMHistoryLog -> log.egvTimestamp
                is CgmDataFsl2HistoryLog -> log.timestamp
                else -> null
            }?.toLong()
            // The pump can fill a reading in later, so it is dated apart from its record, but never after it: that tells
            // which pass a time is from when the pump's clock was set back. No stamp: the record's time.
            val reading = stamp?.let {
                if (it == 0L) log.pumpTimeSec to at
                else it to (clock.canBe(it, now).filter { can -> can <= at.plusSeconds(60) }.maxOrNull() ?: clock.moments(listOf(it), now).single())
            }
            moments[log] = mapOf("moment" to at.epochSecond) +
                reading?.let { (pumpTime, readAt) -> mapOf("readingMoment" to readAt.epochSecond, "readingPumpTime" to pumpTime) }.orEmpty()
        }
        return moments
    }

    /** A reading's own time on the phone's clock; 0, no time, stays 0 for the engine to fall back on. */
    private fun PumpClock.reading(egvTimeSec: Number): Long =
        egvTimeSec.toLong().let { if (it == 0L) 0L else onPhoneClock(it) }

    /**
     * The pump's 32-bit float as the exact double tconnectsync reads, so 1.15 U
     * stays 1.149999976158142 as on the website and never turns into 1.15.
     */
    private fun exact(value: Float): Double = value.toDouble()
}
