/*
 * Harmonic: the G7's messages after sign-on. Derived from xDrip+ (NightscoutFoundation/xDrip) at
 * commit 0c90cd2, app/src/main/java/com/eveningoutpost/dexdrip/g5model/: BaseMessage.java,
 * BaseGlucoseRxMessage.java, EGlucoseTxMessage.java, EGlucoseRxMessage2.java, BackFillTxMessage2.java,
 * BackFillControlRxMessage.java, BackFillStream.java (the G7 stream type only), DisconnectTxMessage.java,
 * CalibrationState.java and BluetoothServices.java.
 * Copyright JamOrHam and xDrip contributors; modified by Harmonic.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** The G7's characteristics in its CGM service (BluetoothServices). */
enum class G7Characteristic(val uuid: UUID) {
    Control(UUID.fromString("F8083534-849E-531C-C594-30F1F86A4EA5")),
    Authentication(UUID.fromString("F8083535-849E-531C-C594-30F1F86A4EA5")),
    /** xDrip's ProbablyBackfill. */
    Backfill(UUID.fromString("F8083536-849E-531C-C594-30F1F86A4EA5")),
    ExtraData(UUID.fromString("F8083538-849E-531C-C594-30F1F86A4EA5"));

    companion object {
        val CGM_SERVICE: UUID = UUID.fromString("F8083532-849E-531C-C594-30F1F86A4EA5")
    }
}

/** The sensor's state byte (CalibrationState), with what xDrip reads from it. */
enum class G7SensorState(val code: Int) {
    Unknown(0x00), Stopped(0x01), WarmingUp(0x02), ExcessNoise(0x03), NeedsFirstCalibration(0x04),
    NeedsSecondCalibration(0x05), Ok(0x06), NeedsCalibration(0x07), CalibrationConfused1(0x08),
    CalibrationConfused2(0x09), NeedsDifferentCalibration(0x0a), SensorFailed(0x0b), SensorFailed2(0x0c),
    UnusualCalibration(0x0d), InsufficientCalibration(0x0e), Ended(0x0f), SensorFailed3(0x10),
    TransmitterProblem(0x11), Errors(0x12), SensorFailed4(0x13), SensorFailed5(0x14), SensorFailed6(0x15),
    SensorFailedStart(0x16), SensorFailedStart2(0x17), SensorExpired(0x18), SensorFailed7(0x19),
    SensorStopped2(0x1a), SensorFailed8(0x1b), SensorFailed9(0x1c), SensorFailed10(0x1d), SensorFailed11(0x1e),
    SensorStarted(0xc1), SensorStopped(0xc2), CalibrationSent(0xc3);

    /** The glucose in this state is one to use (usableGlucose). */
    val usable: Boolean get() = this == Ok || this == NeedsCalibration

    /** A sensor session is running (sensorStarted: not one of the stopped states). */
    val started: Boolean get() = this !in STOPPED

    /** The session has run its course (ended). */
    val ended: Boolean get() = this == Ended

    companion object {
        private val STOPPED = setOf(
            Stopped, Ended, SensorExpired, SensorFailed, SensorFailed2, SensorFailed3, SensorFailed4, SensorFailed5,
            SensorFailed6, SensorFailed7, SensorFailed8, SensorFailed9, SensorFailed10, SensorFailedStart,
            SensorStopped, SensorStopped2,
        )

        /** An unknown code reads as [Unknown], as xDrip's parse does. */
        fun of(code: Int): G7SensorState = entries.firstOrNull { it.code == (code and 0xff) } ?: Unknown
    }
}

/**
 * The sensor's current reading. [mgdl] is null when [state] is not usable. [rate] is the sensor's raw
 * rate in tenths of mg/dL per minute, [NO_RATE] for none.
 */
data class G7Reading(
    val secondsSinceStart: Long,
    val ageSeconds: Int,
    val mgdl: Int?,
    val rate: Int,
    val state: G7SensorState,
) {
    companion object {
        const val NO_RATE = 127
    }
}

/** One reading from a backfill: as [G7Reading], without the age. */
data class G7BackfillReading(
    val secondsSinceStart: Long,
    val mgdl: Int?,
    val rate: Int,
    val state: G7SensorState,
)

/** The G7's messages after sign-on: the bytes to write, and decoders that return null for a packet they cannot read. */
object G7Messages {
    private const val GLUCOSE = 0x4e.toByte()
    private const val BACKFILL = 0x59.toByte()
    private const val DISCONNECT = 0x09.toByte()
    private const val BACKFILL_RECORD = 9

    /** Ask for the current reading: EGlucoseTxMessage's one-byte G7 form, written to Control. */
    fun glucoseRequest(): ByteArray = byteArrayOf(GLUCOSE)

    /** The current reading from Control (EGlucoseRxMessage2), or null if [packet] is short or not one. */
    fun decodeReading(packet: ByteArray): G7Reading? {
        if (packet.size < 19 || packet[0] != GLUCOSE) return null
        val data = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN)
        data.position(2) // opcode, status
        val timestamp = data.int.toLong() and 0xffffffffL
        data.short // sequence
        data.short // unused
        val age = data.short.toInt() and 0xffff
        val glucose = data.short.toInt() and 0xfff
        val state = G7SensorState.of(data.get().toInt())
        val rate = data.get().toInt()
        return G7Reading(timestamp, age, glucose.takeIf { state.usable }, rate, state)
    }

    /** Ask for the readings between [start] and [end], the sensor's seconds since start (BackFillTxMessage2), written to Control. */
    fun backfillRequest(start: Long, end: Long): ByteArray =
        ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN)
            .put(BACKFILL).putInt(start.toInt()).putInt(end.toInt()).array()

    /** Whether [packet], from Control, is the sensor's answer to a backfill request (BackFillControlRxMessage). */
    fun isBackfillAnswer(packet: ByteArray): Boolean = packet.isNotEmpty() && packet[0] == BACKFILL

    /**
     * The readings in a backfill [stream]: the Backfill notifications' bytes, joined. Each reading is 9 bytes
     * (BackFillStream's G7 type); a trailing part of one is dropped, and so is a reading at time 0, as xDrip does.
     */
    fun decodeBackfill(stream: ByteArray): List<G7BackfillReading> {
        val data = ByteBuffer.wrap(stream).order(ByteOrder.LITTLE_ENDIAN)
        val readings = ArrayList<G7BackfillReading>()
        while (data.remaining() >= BACKFILL_RECORD) {
            val time = data.int.toLong() and 0xffffffffL
            val glucose = data.short.toInt() and 0xfff
            val state = G7SensorState.of(data.get().toInt())
            data.get() // extra
            val rate = data.get().toInt()
            if (time != 0L) readings += G7BackfillReading(time, glucose.takeIf { state.usable }, rate, state)
        }
        return readings
    }

    /** Hang up: DisconnectTxMessage, written to Control. */
    fun disconnect(): ByteArray = byteArrayOf(DISCONNECT)
}
