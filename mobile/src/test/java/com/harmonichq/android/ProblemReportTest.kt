package com.harmonichq.android

import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.sync.Pairing
import com.jwoglom.pumpx2.pump.PumpState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipFile
import javax.crypto.KeyGenerator

/** Send a problem report: the logs, zipped, with every secret taken out. Every value is made up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ProblemReportTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @get:Rule
    val dir = TemporaryFolder()

    /** No Tandem Source sign-in, unless a test keeps one. */
    private lateinit var tandemSource: TandemSourceLogin
    /** No SparkyFitness server, unless a test keeps one. */
    private lateinit var sparkyFitness: SparkyFitnessLogin
    /** No Claude key, unless a test keeps one. */
    private lateinit var claude: ClaudeKey
    /** No records server, unless a test keeps one. */
    private lateinit var records: RecordsPairing

    @Before
    fun noTandemSource() {
        tandemSource = TandemSourceLogin(dir.root) { error("no key needed") }
        sparkyFitness = SparkyFitnessLogin(dir.root) { error("no key needed") }
        claude = ClaudeKey(dir.root) { error("no key needed") }
        records = RecordsPairing(dir.root) { error("no key needed") }
    }

    private fun log(name: String, vararg lines: String) = File(context.filesDir, name).writeText(lines.joinToString("\n"))

    private fun report(): String {
        val zip = ZipFile(problemReport(context, tandemSource, sparkyFitness, claude, records))
        return zip.entries().toList().joinToString("\n") { zip.getInputStream(it).bufferedReader().readText() }
    }

    @Test
    fun theLogsGoWithoutTheCodeOrAnyStoredSecret() {
        PumpState.setPairingCode(context, "a1b2c3d4e5f6g7h8")
        PumpState.setJpakeDerivedSecret(context, "0f0e0d0c0b0a")
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        tandemSource = TandemSourceLogin(dir.root) { key }.apply { save("someone@example.invalid", "made-up-password") }
        sparkyFitness = SparkyFitnessLogin(dir.root) { key }.apply { save(SparkyFitnessLogin.Login("https://food.example.invalid:8443/sparky", "madeupSparkyKey")) }
        claude = ClaudeKey(dir.root) { key }.apply { save("madeupClaudeKey") }
        records = RecordsPairing(dir.root) { key }.apply { save(Pairing("https://records.example.invalid", "madeupRecordsKey".padEnd(43, 'k'))) }
        log(
            "debugLog-MUA.txt",
            "12:00:01 I no answer from food.example.invalid with madeupSparkyKey",
            "12:00:01 I Claude said no to madeupClaudeKey",
            "12:00:01 I no answer from records.example.invalid with ${"madeupRecordsKey".padEnd(43, 'k')}",
            "12:00:01 I mobile sendMessage: /to-server/set-pairing-code 417256",
            "12:00:02 W invalid-pairing-code with code: 417256",
            "12:00:03 I enterPairingCode: 417256 SHORT_6CHAR",
            "12:00:04 D derived 0f0e0d0c0b0a and a1b2c3d4e5f6g7h8 in passing",
            "12:00:05 I tandem source login someone@example.invalid made-up-password",
            "12:00:06 I pump connected",
        )
        log("debugLog-CS.txt", "12:00:07 D Authorization: Bearer madeuptoken123", "12:00:08 I cgm reading")

        val text = report()

        listOf("417256", "a1b2c3d4e5f6g7h8", "0f0e0d0c0b0a", "someone@example.invalid", "made-up-password", "madeuptoken123", "food.example.invalid", "madeupSparkyKey", "madeupClaudeKey", "records.example.invalid", "madeupRecordsKey")
            .forEach { assertFalse("$it is in the report", it in text) }
        assertTrue("12:00:06 I pump connected" in text)
        assertTrue("12:00:08 I cgm reading" in text)
        assertTrue("/to-server/set-pairing-code" in text)
    }

    // Codes ControlX2 and the pump library log in their own words, after the code is no longer stored.
    @Test
    fun aSavedCodeControlX2PairsWithIsRemoved() = assertRemoved(
        "12:00:01 I Pairing with saved code: 417256 centralChallenge: CentralChallengeResponse[appInstanceId=1]",
        "417256",
    )

    @Test
    fun aShortCodeThePumpLibraryPairsWithIsRemoved() = assertRemoved(
        "12:00:01 I PUMP-PAIR(SHORT_6CHAR, BOOTSTRAP, pairingCode=417256)",
        "417256",
    )

    @Test
    fun aLongCodeThePumpLibraryPairsWithIsRemoved() = assertRemoved(
        "12:00:01 I PUMP-PAIR(LONG_16CHAR, a1b2c3d4e5f6g7h8)",
        "a1b2c3d4e5f6g7h8",
    )

    @Test
    fun aNonceThePumpLibraryLogsIsRemoved() = assertRemoved(
        "12:00:01 I JpakeServerNonce=00112233445566778899aabbccddeeff",
        "00112233445566778899aabbccddeeff",
    )

    private fun assertRemoved(line: String, value: String) {
        log("debugLog-MUA.txt", line, "12:00:06 I pump connected")
        val text = report()
        assertFalse("$value is in the report: $text", value in text)
        assertTrue("12:00:06 I pump connected" in text)
    }

    @Test
    fun itOpensTheShareSheetAddressedToNoOneOnceTheReportIsReady() {
        log("debugLog-MUA.txt", "12:00:06 I pump connected")
        val app = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())

        shareProblemReport(context)

        // The logs are scrubbed and zipped off the main thread; the share sheet opens when they are done.
        assertNull(app.peekNextStartedActivity())
        var chooser: Intent? = null
        val until = System.currentTimeMillis() + 5_000
        while (chooser == null && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            chooser = app.nextStartedActivity
            if (chooser == null) Thread.sleep(10)
        }
        chooser!!
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("application/zip", send.type)
        assertNull(send.getStringArrayExtra(Intent.EXTRA_EMAIL))
        assertTrue(send.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java) != null)
    }
}
