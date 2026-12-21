package com.harmonichq.g7

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The G7's messages after sign-on, in xDrip's byte layouts. */
class G7MessagesTest {
    @Test
    fun aReading_decodesItsTimesGlucoseRateAndState() {
        val packet = FakeG7.readingPacket(FakeG7.Served(1_234_567, ageSeconds = 62, mgdl = 187, rate = -25, state = G7SensorState.NeedsCalibration))

        assertEquals(G7Reading(1_234_567, 62, 187, -25, G7SensorState.NeedsCalibration), G7Messages.decodeReading(packet))
    }

    @Test
    fun aReadingInAStateThatIsNotUsable_hasNoGlucose() {
        for (state in listOf(G7SensorState.WarmingUp, G7SensorState.Stopped, G7SensorState.SensorFailed, G7SensorState.InsufficientCalibration)) {
            val reading = G7Messages.decodeReading(FakeG7.readingPacket(FakeG7.Served(600, mgdl = 100, rate = G7Reading.NO_RATE, state = state)))

            assertNull(reading!!.mgdl)
            assertEquals(G7Reading.NO_RATE, reading.rate)
            assertEquals(state, reading.state)
        }
    }

    @Test
    fun aShortOrWrongOpcodePacket_isNoReading() {
        val packet = FakeG7.readingPacket(FakeG7.Served(600, mgdl = 100, rate = 0, state = G7SensorState.Ok))

        assertNull(G7Messages.decodeReading(packet.copyOf(18)))
        assertNull(G7Messages.decodeReading(ByteArray(0)))
        assertNull(G7Messages.decodeReading(packet.copyOf().also { it[0] = 0x4f }))
        assertFalse(G7Messages.isBackfillAnswer(byteArrayOf(0x4e)))
        assertFalse(G7Messages.isBackfillAnswer(ByteArray(0)))
        assertTrue(G7Messages.isBackfillAnswer(byteArrayOf(0x59, 0)))
    }

    @Test
    fun aBackfillRequest_encodesTheRange() {
        assertArrayEquals(
            byteArrayOf(0x59, 0x10, 0x32, 0x54, 0x76, 0x01, 0x02, 0x03, 0x04),
            G7Messages.backfillRequest(0x76543210, 0x04030201),
        )
    }

    @Test
    fun aBackfillStream_decodesToTheReadings_droppingATrailingPartAndTimeZero() {
        val served = listOf(
            FakeG7.Served(85_800, mgdl = 120, rate = 5, state = G7SensorState.Ok),
            FakeG7.Served(0, mgdl = 99, rate = 1, state = G7SensorState.Ok),
            FakeG7.Served(86_100, mgdl = 50, rate = 127, state = G7SensorState.WarmingUp),
        )
        val stream = served.map { FakeG7.backfillRecord(it) }.reduce(ByteArray::plus) + byteArrayOf(1, 2, 3)

        assertEquals(
            listOf(G7BackfillReading(85_800, 120, 5, G7SensorState.Ok), G7BackfillReading(86_100, null, 127, G7SensorState.WarmingUp)),
            G7Messages.decodeBackfill(stream),
        )
        assertTrue(G7Messages.decodeBackfill(ByteArray(8)).isEmpty())
    }

    @Test
    fun theSensorStates_readAsXdripReadsThem() {
        assertEquals(G7SensorState.SensorStarted, G7SensorState.of(0xc1))
        assertEquals(G7SensorState.SensorStarted, G7SensorState.of(-63))
        assertEquals(G7SensorState.Unknown, G7SensorState.of(0x7f))
        assertTrue(G7SensorState.Ok.usable && G7SensorState.NeedsCalibration.usable)
        assertFalse(G7SensorState.Ended.started)
        assertTrue(G7SensorState.Ended.ended)
        assertTrue(G7SensorState.WarmingUp.started)
        assertFalse(G7SensorState.SensorExpired.started)
    }

    @Test
    fun theRequests_areXdripsBytes() {
        assertArrayEquals(byteArrayOf(0x4e), G7Messages.glucoseRequest())
        assertArrayEquals(byteArrayOf(0x09), G7Messages.disconnect())
    }
}
