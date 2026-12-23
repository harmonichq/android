package com.harmonichq.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jwoglom.controlx2.DataStore
import com.jwoglom.controlx2.MainActivity
import com.jwoglom.controlx2.dataStore
import com.jwoglom.controlx2.messaging.MessageBusFactory
import com.jwoglom.controlx2.shared.MessagePaths
import com.jwoglom.controlx2.shared.PumpMessageSerializer
import com.jwoglom.controlx2.testutil.RecordingMessageBus
import com.jwoglom.pumpx2.pump.messages.calculator.BolusCalcUnits
import com.jwoglom.pumpx2.pump.messages.calculator.BolusParameters
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.BolusCalcDataSnapshotResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * The bolus message ControlX2's own sender makes, in numbers, for each kind of bolus it can send. PumpX2 1.9.3
 * gave its bolus type labels other values, so a label can compile and mean another bolus: these stay numbers.
 * Nothing in the app calls that sender now, so the test reaches it by name. `BolusRequestsTest` pins the
 * sender every Harmonic bolus uses. All values are made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BolusTypesSentTest {
    private val bus = RecordingMessageBus()

    @Before
    fun setUp() {
        dataStore = DataStore()
        MessageBusFactory.setInstanceForTesting(bus)
    }

    @After
    fun tearDown() = MessageBusFactory.setInstanceForTesting(null)

    @Test
    fun eachKindOfBolusKeepsItsNumbers() {
        val app = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val sent = { carbs: Double, bg: Double, iob: Double -> app.get().sends(carbs, bg, iob).let { listOf(it.bolusTypeBitmask, it.foodVolume.toInt(), it.correctionVolume.toInt()) } }

            assertEquals("units only", listOf(8, 0, 0), sent(0.0, 0.0, 0.0))
            assertEquals("carbs", listOf(9, 2000, 0), sent(2.0, 0.0, 0.0))
            assertEquals("correction", listOf(10, 0, 1000), sent(0.0, 1.0, 0.0))
            assertEquals("carbs and correction", listOf(11, 2000, 750), sent(2.0, 1.0, -0.25))
            assertEquals("carbs, with insulin on board over the correction", listOf(9, 2000, 0), sent(2.0, 0.5, -1.0))
            // The whole message: total 3000, bolus id 7, type 11, food 2000, correction 1000, 20 g, 180 mg/dL, 500 on board.
            assertEquals(
                "b80b0000" + "0700" + "0000" + "0b" + "d0070000" + "e8030000" + "1400" + "b400" + "f4010000" + "00".repeat(12),
                app.get().sends(2.0, 1.0, 0.0).cargo.joinToString("") { "%02x".format(it) },
            )
        } finally {
            app.pause().stop().destroy()
        }
    }

    /** The bolus message the sender puts on the bus for 3 U, 20 g and 180 mg/dL, with the units divided as given. */
    private fun MainActivity.sends(carbs: Double, bg: Double, iob: Double): InitiateBolusRequest {
        val double = Double::class.javaPrimitiveType
        val units = BolusCalcUnits::class.java.getDeclaredConstructor(double, double, double, double).apply { isAccessible = true }
            .newInstance(3.0, carbs, bg, iob)
        bus.clear()
        MainActivity::class.java.getDeclaredMethod(
            "sendServiceBolusRequest", Int::class.javaPrimitiveType, BolusParameters::class.java, BolusCalcUnits::class.java,
            BolusCalcDataSnapshotResponse::class.java, TimeSinceResetResponse::class.java,
        ).apply { isAccessible = true }.invoke(
            this, 7, BolusParameters(3.0, 20, 180), units,
            BolusCalcDataSnapshotResponse(false, 0, 500, 100, 110, 50, true, 10_000, 25_000, 0, false, false, false),
            TimeSinceResetResponse(1_000, 1_000),
        )
        return PumpMessageSerializer.fromBytes(bus.messagesForPath(MessagePaths.TO_SERVER_BOLUS_REQUEST_PHONE).single().data) as InitiateBolusRequest
    }
}
