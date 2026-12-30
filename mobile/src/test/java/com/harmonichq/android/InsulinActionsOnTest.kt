package com.harmonichq.android

import android.os.Looper
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jwoglom.controlx2.CommService
import com.jwoglom.controlx2.MainActivity
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.messaging.MessageBusFactory
import com.jwoglom.controlx2.testutil.RecordingMessageBus
import com.jwoglom.pumpx2.pump.PumpState
import com.jwoglom.pumpx2.pump.bluetooth.TandemPumpFinder
import io.mockk.every
import io.mockk.mockkConstructor
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import com.harmonichq.bolus.ControlX2PumpLink as BolusLink

/**
 * Insulin delivery actions on a fresh install, with none of ControlX2's setup screens: Harmonic
 * boluses from the phone and the watch (Connor's decision). Nothing here reaches a pump.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xhdpi")
class InsulinActionsOnTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @After
    fun teardown() {
        BolusLink.detach()
        MessageBusFactory.setInstanceForTesting(null)
        unmockkAll()
    }

    @Test
    fun aFreshInstallOpensOnHarmonicWithItsServiceReadyToPair() {
        ActivityScenario.launch(MainActivity::class.java).use {
            rule.onNodeWithContentDescription("Home").assertIsSelected()
            rule.onNodeWithText("Health and Safety Warning").assertDoesNotExist()
        }
        val prefs = Prefs(context)
        assertTrue("ControlX2's service may start", prefs.tosAccepted() && prefs.serviceEnabled())
        assertTrue("its pump finder looks for the pump Harmonic pairs", prefs.pumpFinderServiceEnabled())
        assertTrue("App Setup counts as done", prefs.appSetupComplete())
        assertFalse("pump setup waits for Harmonic's pairing", prefs.pumpSetupComplete())
        assertTrue(prefs.insulinDeliveryActions())
    }

    @Test
    fun aFreshInstallMayBolusOnceTheServiceStarts() {
        // What Harmonic's first launch leaves, before ControlX2's App Setup was ever opened.
        Prefs(context).apply { setTosAccepted(true); setServiceEnabled(true); setPumpFinderServiceEnabled(true) }
        assertFalse(Prefs(context).insulinDeliveryActions())
        MessageBusFactory.setInstanceForTesting(RecordingMessageBus())
        mockkConstructor(TandemPumpFinder::class)
        every { anyConstructed<TandemPumpFinder>().startScan() } returns Unit
        every { anyConstructed<TandemPumpFinder>().stop() } returns Unit

        val service = Robolectric.buildService(CommService::class.java).create()
        try {
            shadowOf(Looper.getMainLooper()).idle()

            assertTrue("Harmonic's bolus is allowed", BolusLink.bolusAllowed)
            assertTrue("PumpX2 sends a bolus", PumpState.actionsAffectingInsulinDeliveryEnabled())
        } finally {
            service.destroy()
        }
    }
}
