package com.jwoglom.controlx2.util

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import com.jwoglom.controlx2.Prefs
import com.jwoglom.controlx2.shared.util.DebugTree
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import timber.log.Timber
import java.io.File

/**
 * The debug log files a problem report zips: every line is on disk as soon as it is logged, the
 * files stay under their size cap, and logging carries on into the file after it is cut down.
 */
@RunWith(RobolectricTestRunner::class)
class DebugLogFileTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val cap = 25 * 1024 * 1024
    private val log = File(context.filesDir, "debugLog-TEST.txt")
    private val pumpx2Log = File(context.filesDir, "debugLog-TEST-pumpx2L.txt")

    @Before fun plant() {
        log.delete(); pumpx2Log.delete()
        Timber.plant(DebugTree("TEST", context, logToFile = true, shouldLog = ShouldLogToFile(context)))
    }

    @After fun uproot() = Timber.uprootAll()

    @Test fun eachLineIsOnDiskAsSoonAsItIsLogged() {
        Timber.tag("CommService").i("first")
        assertTrue(log.readText().contains(",TEST,CommService,${Log.INFO},first,null\n"))
        Timber.tag("CommService").w("second")
        assertTrue(log.readText().contains(",TEST,CommService,${Log.WARN},second,null\n"))
    }

    @Test fun pumpLibraryLinesGoToBothFiles() {
        Timber.tag("L:Messages").d("from the pump")
        assertTrue(log.readText().contains(",L:Messages,${Log.DEBUG},from the pump,"))
        assertTrue(pumpx2Log.readText().contains(",L:Messages,${Log.DEBUG},from the pump,"))
    }

    // Harmonic (#309): what PumpX2 logs as it pairs, with made-up values.
    @Test fun thePairingCodeIsLeftOut() {
        Timber.tag("TandemPump").i("PUMP-PAIR(LONG_16CHAR, aaaa-bbbb-cccc-dddd)")
        Timber.tag("L:TandemPump").i("PUMP-PAIR(SHORT_6CHAR, CONFIRM, pairingCode=000111, derivedSecret=00ff00ff)")
        Timber.tag("L:PumpStateSupplier").d("DETERMINE-PUMP-AUTH-KEY-LINE PUMP_AUTHENTICATION_KEY=000111 PUMP_JPAKE=NULL")
        Timber.tag("L:PumpStateSupplier").d("DETERMINE-PUMP-AUTH-KEY-LINE PUMP_AUTHENTICATION_KEY=00ff00ff PUMP_JPAKE_DERIVED_SECRET=00ff00ff PUMP_JPAKE_SERVER_NONCE=00ff00ff")
        Timber.tag("L:Packetize").d("using authenticationKey=00ff00ff pumpTimeSinceReset=12345")
        Timber.tag("L:JpakeAuthBuilder").w("derivedSecret=00ff00ff")
        Timber.tag("L:Message").d("validate(00ff00ff) messageData: 0102")
        assertTrue("the rest of the line stays", log.readText().contains("using authenticationKey=[removed] pumpTimeSinceReset=12345"))
        Timber.tag("L:TandemBluetoothHandler").e(IllegalStateException("CRC validation failed for: 0102 authKey=000111 a, b\n00ff00ff"), "Unable to parse pump response message")
        assertTrue("where it failed stays", log.readText().contains("DebugLogFileTest.thePairingCodeIsLeftOut"))
        for (text in listOf(log.readText(), pumpx2Log.readText())) {
            assertTrue(text.contains("pairingCode=[removed], derivedSecret=[removed])"))
            for (secret in listOf("aaaa", "000111", "00ff00ff")) assertFalse(text.contains(secret))
        }
    }

    @Test fun aFileCutToItsCapKeepsTakingLines() {
        Timber.tag("CommService").w("x".repeat(cap))
        assertEquals(cap.toLong(), log.length())
        Timber.tag("CommService").w("after the cut")
        assertTrue(log.length() <= cap)
        assertTrue(log.readText().endsWith(",after the cut,null\n"))
    }

    @Test fun aFileTrimmedForSpaceKeepsTakingLines() {
        Timber.tag("CommService").w("a".repeat(cap / 2))
        Timber.tag("CommService").w("b".repeat(cap / 2))
        Timber.tag("CommService").w("after the trim")
        val text = log.readText()
        assertTrue(log.length() <= cap)
        assertTrue(text.endsWith(",after the trim,null\n"))
    }

    @Test fun verboseLoggingTurnedOnIsSeenWithoutARestart() {
        val prefs = Prefs(context)
        prefs.setVerboseFileLoggingEnabled(false)
        Timber.tag("Elsewhere").d("quiet")
        prefs.setVerboseFileLoggingEnabled(true)
        Timber.tag("Elsewhere").d("verbose")
        prefs.setVerboseFileLoggingEnabled(false)
        val text = log.readText()
        assertFalse(text.contains(",quiet,"))
        assertTrue(text.contains(",Elsewhere,${Log.DEBUG},verbose,null\n"))
    }
}
