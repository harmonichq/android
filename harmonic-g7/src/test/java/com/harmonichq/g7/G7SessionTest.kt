package com.harmonichq.g7

import com.harmonichq.g7.keks.util.Log
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import kotlin.random.Random

/** One connection to a G7, against FakeG7 with the made-up keys. */
class G7SessionTest {
    private val keys = G7Keys.fromClassPath(FakeG7.MADE_UP_KEYS)!!
    private val logs = ArrayList<String>()

    @Before
    fun captureLog() {
        Log.sink = java.util.function.BiConsumer { tag, msg -> synchronized(logs) { logs += "$tag :: $msg" } }
    }

    @After
    fun releaseLog() {
        Log.sink = null
    }

    @Test
    fun firstSignOn_runsTheRoundsSendsBothCertificatesSignsTheChallengeAndWaitsForTheBond() {
        val fake = FakeG7(CODE)
        val session = G7Session(CODE, keys, null)

        val out = fake.exchange(session, session.connected())

        assertEquals(listOf(true, true, true), fake.roundsValid)
        assertEquals(true, fake.challengeAnswered)
        assertEquals(true, fake.certificate1Matches)
        assertEquals(true, fake.certificate2Matches)
        assertEquals(true, fake.signatureVerified)
        // xDrip's order: three rounds, the auth request and challenge, both certificates, the signed
        // challenge, then TIME_EXTENDED.
        assertEquals(
            listOf(
                "auth 0a00", "data 160", "auth 0a01", "data 160", "auth 0a02", "data 160", "auth 02+9", "auth 04+8",
                "auth 0b+5", "data 160", "auth 0b+5", "data 170", "auth 0c+16", "data 64", "auth 0d0002", "auth 0619",
            ),
            wire(fake),
        )
        assertTrue(out.contains(G7Output.CreateBond))
        assertTrue(out.indexOf(G7Output.CreateBond) > out.indexOfLast { it is G7Output.Write && it.bytes.contentEquals(byteArrayOf(0x06, 0x19)) })
        assertFalse(out.contains(G7Output.SignedOn))

        val after = fake.exchange(session, session.bonded())

        assertEquals(G7Output.SignedOn, after[0])
        assertArrayEquals(fake.sharedKey, (after[1] as G7Output.SaveSharedKey).key)
        assertEquals(G7Output.Reading(G7Reading(86_400, 4, 112, -12, G7SensorState.Ok)), after.single { it is G7Output.Reading })
        assertEquals("control 4e", wire(fake).last())
    }

    @Test
    fun bonded_beforeCreateBond_orBeforeTheSignedChallenge_givesNoSignedOn() {
        val fake = FakeG7(CODE)
        val session = G7Session(CODE, keys, null)

        val early = session.bonded()
        // Carry the exchange only as far as the request to sign: the certificates are sent, the challenge never signed.
        val out = drive(fake, session, session.connected()) { c, b -> c == G7Characteristic.Authentication && b[0] == 0x0c.toByte() }
        // The sensor's bond packet arriving now still asks for the bond, but the exchange is not complete.
        val bond = session.received(G7Characteristic.Authentication, byteArrayOf(0x06, 0x00))
        val late = session.bonded()

        assertTrue(early.isEmpty())
        assertEquals(true, fake.certificate2Matches)
        assertFalse(out.contains(G7Output.SignedOn))
        assertEquals(listOf<G7Output>(G7Output.CreateBond), bond)
        assertTrue(late.isEmpty())
    }

    @Test
    fun reconnect_withTheSavedKey_skipsTheRoundsAndSignsOnWithNoBond() {
        val key = Random.nextBytes(16)
        val fake = FakeG7(CODE, bonded = 1, sharedKey = key)
        val session = G7Session(CODE, keys, key)

        val out = fake.exchange(session, session.connected())

        assertEquals(listOf("auth 02+9", "auth 04+8", "control 4e"), wire(fake))
        assertTrue(fake.roundsValid.isEmpty())
        assertEquals(true, fake.challengeAnswered)
        assertTrue(out.contains(G7Output.SignedOn))
        assertArrayEquals(key, out.filterIsInstance<G7Output.SaveSharedKey>().single().key)
        assertFalse(out.contains(G7Output.CreateBond))
        assertEquals(1, out.filterIsInstance<G7Output.Reading>().size)
    }

    @Test
    fun aDifferentCode_isCodeRefused_andForgetsTheSavedKey() {
        val out = signOnAgainst(FakeG7("7315"))

        assertEquals(listOf(G7Output.ForgetSharedKey, G7Output.Failed(G7Failure.CodeRefused), G7Output.Disconnect), out.notWrites())
    }

    @Test
    fun aRefusedCertificate_orSignRequest_isKeysRefused() {
        for (fake in listOf(FakeG7(CODE, refuseCertificate = 1), FakeG7(CODE, refuseCertificate = 2), FakeG7(CODE, refuseSigning = true))) {
            val out = signOnAgainst(fake)

            assertEquals(listOf(G7Output.Failed(G7Failure.KeysRefused), G7Output.Disconnect), out.notWrites())
        }
    }

    @Test
    fun bondedButNotAuthenticated_isNotAuthenticated() {
        val out = signOnAgainst(FakeG7(CODE, authenticated = 0, bonded = 1))

        assertEquals(listOf(G7Output.Failed(G7Failure.NotAuthenticated), G7Output.Disconnect), out.notWrites())
    }

    @Test
    fun neitherAuthenticatedNorBonded_isBondRejected_removesTheBondAndForgetsTheKey() {
        val out = signOnAgainst(FakeG7(CODE, authenticated = 0, bonded = 0))

        assertEquals(
            listOf(G7Output.ForgetSharedKey, G7Output.RemoveBond, G7Output.Failed(G7Failure.BondRejected), G7Output.Disconnect),
            out.notWrites(),
        )
    }

    @Test
    fun aRefreshRequest_forgetsTheSavedKey() {
        val out = signOnAgainst(FakeG7(CODE, authenticated = 1, bonded = 3))

        assertTrue(out.contains(G7Output.ForgetSharedKey))
        assertFalse(out.contains(G7Output.SignedOn))
    }

    @Test
    fun aCodeThatIsNotFourDigits_isRefusedBeforeAnyWrite() {
        for (code in listOf("", "123", "12345", "12a4", "１２３４")) {
            try {
                G7Session(code, keys, null)
                fail("accepted a code of ${code.length} characters")
            } catch (e: IllegalArgumentException) {
                assertFalse(e.message!!.any { it.isDigit() })
            }
        }
    }

    @Test
    fun noKeys_failsOnConnectedWithNoWrite() {
        val out = G7Session(CODE, null, null).connected()

        assertEquals(listOf(G7Output.Failed(G7Failure.NoKeys), G7Output.Disconnect), out)
    }

    @Test
    fun aReadingThenFinish_hangsUp() {
        val fake = FakeG7(CODE, bonded = 1, sharedKey = Random.nextBytes(16))
        val session = G7Session(CODE, keys, fake.sharedKey)
        fake.exchange(session, session.connected())

        val out = fake.exchange(session, session.finish())

        assertEquals(listOf<G7Output>(G7Output.Disconnect), out.notWrites())
        assertEquals("control 09", wire(fake).last())
        assertTrue(session.requestBackfill(1, 2).isEmpty())
    }

    @Test
    fun aReadingThenRequestBackfill_asksForTheRange_collectsTheStream_andFinishGivesTheBackfillThenHangsUp() {
        val served = listOf(
            FakeG7.Served(85_800, mgdl = 120, rate = 5, state = G7SensorState.Ok),
            FakeG7.Served(86_100, mgdl = 118, rate = -3, state = G7SensorState.Ok),
        )
        // The sensor's 59 answer before, between or after the readings changes nothing.
        for (answerAt in 0..served.size) {
            val fake = FakeG7(CODE, bonded = 1, sharedKey = Random.nextBytes(16), backfill = served, backfillAnswerAt = answerAt)
            val session = G7Session(CODE, keys, fake.sharedKey)
            fake.exchange(session, session.connected())

            val streamed = fake.exchange(session, session.requestBackfill(85_500, 86_400))
            val out = fake.exchange(session, session.finish())

            assertEquals(85_500L to 86_400L, fake.backfillRequested)
            assertTrue(streamed.notWrites().isEmpty())
            assertEquals(
                listOf(
                    G7Output.Backfill(listOf(G7BackfillReading(85_800, 120, 5, G7SensorState.Ok), G7BackfillReading(86_100, 118, -3, G7SensorState.Ok))),
                    G7Output.Disconnect,
                ),
                out.notWrites(),
            )
            assertEquals("control 09", wire(fake).last())
        }
    }

    @Test
    fun finishAfterABackfillThatSentNothing_givesAnEmptyBackfill() {
        val fake = FakeG7(CODE, bonded = 1, sharedKey = Random.nextBytes(16))
        val session = G7Session(CODE, keys, fake.sharedKey)
        fake.exchange(session, session.connected())
        fake.exchange(session, session.requestBackfill(85_500, 86_400))

        val out = session.finish()

        assertEquals(listOf(G7Output.Backfill(emptyList()), G7Output.Disconnect), out.notWrites())
    }

    @Test
    fun theCollectedBackfill_stopsAt2800Bytes() {
        val fake = FakeG7(CODE, bonded = 1, sharedKey = Random.nextBytes(16))
        val session = G7Session(CODE, keys, fake.sharedKey)
        fake.exchange(session, session.connected())
        session.requestBackfill(1, 400 * 300)
        for (i in 1..400) {
            session.received(G7Characteristic.Backfill, FakeG7.backfillRecord(FakeG7.Served(i * 300L, mgdl = 100, rate = 0, state = G7SensorState.Ok)))
        }

        val backfill = session.finish().filterIsInstance<G7Output.Backfill>().single()

        // 2800 bytes hold 311 whole 9-byte readings; the 312th is cut short and dropped.
        assertEquals(311, backfill.readings.size)
        assertEquals(311 * 300L, backfill.readings.last().secondsSinceStart)
    }

    @Test
    fun aSecondConnected_isIgnored() {
        val fake = FakeG7(CODE)
        val session = G7Session(CODE, keys, null)
        val first = session.connected()

        val second = session.connected()
        val noKeys = G7Session(CODE, null, null).run { connected(); connected() }

        assertEquals(1, first.size)
        assertTrue(second.isEmpty())
        assertTrue(noKeys.isEmpty())
        fake.exchange(session, first)
        assertEquals(true, fake.certificate2Matches)
    }

    @Test
    fun requestBackfill_beforeTheReading_orASecondTime_writesNothing_andFinishBeforeTheReadingIsIgnored() {
        val fake = FakeG7(CODE, bonded = 1, sharedKey = Random.nextBytes(16))
        val session = G7Session(CODE, keys, fake.sharedKey)

        val beforeConnect = session.requestBackfill(1, 2) + session.finish()
        // Signed on, the glucose request written, but its answer not yet back.
        val signedOn = drive(fake, session, session.connected()) { c, _ -> c == G7Characteristic.Control }
        val beforeReading = session.requestBackfill(1, 2) + session.finish()
        val reading = session.received(G7Characteristic.Control, FakeG7.readingPacket(FakeG7.Served(86_400, 4, 112, -12, G7SensorState.Ok)))
        val first = session.requestBackfill(1, 2)
        val second = session.requestBackfill(3, 4)

        assertTrue(beforeConnect.isEmpty())
        assertTrue(signedOn.contains(G7Output.SignedOn))
        assertTrue(beforeReading.isEmpty())
        assertEquals(1, reading.filterIsInstance<G7Output.Reading>().size)
        assertEquals(1, first.size)
        assertTrue(second.isEmpty())
    }

    @Test
    fun aControlPacketThatIsNotAReading_isLoggedByLengthAndItsFirstTwoBytesOnly_andTheReadingIsStillAwaited() {
        val fake = FakeG7(CODE, bonded = 1, sharedKey = Random.nextBytes(16))
        val session = G7Session(CODE, keys, fake.sharedKey)
        drive(fake, session, session.connected()) { c, _ -> c == G7Characteristic.Control }
        val packet = FakeG7.readingPacket(FakeG7.Served(86_400, 4, 187, -12, G7SensorState.Ok))
        val short = packet.copyOf(18)
        val otherOpcode = packet.copyOf().also { it[0] = 0x31 }

        val dropped = session.received(G7Characteristic.Control, short) + session.received(G7Characteristic.Control, otherOpcode)
        val reading = session.received(G7Characteristic.Control, packet)

        assertTrue(dropped.isEmpty())
        assertEquals(187, reading.filterIsInstance<G7Output.Reading>().single().reading.mgdl)
        val lines = synchronized(logs) { logs.filter { "Control packet not a reading" in it } }
        assertEquals(
            listOf("G7Session :: Control packet not a reading: 18 bytes, starts 4e00", "G7Session :: Control packet not a reading: 19 bytes, starts 3100"),
            lines,
        )
        for (line in lines) {
            assertFalse(line, line.contains(packet.copyOfRange(2, 18).joinToString("") { "%02x".format(it) }))
            assertFalse(line, line.contains("187") || line.contains("bb00"))
        }
    }

    @Test
    fun theSignOnLogsTheSensorsThreeByteAuthStatus() {
        val fake = FakeG7(CODE, bonded = 1, sharedKey = Random.nextBytes(16))
        val session = G7Session(CODE, keys, fake.sharedKey)

        fake.exchange(session, session.connected())

        assertTrue(logs.toString(), synchronized(logs) { logs.contains("KEKS-Plugin :: Auth status: 050101") })
    }

    @Test
    fun noLogLineExceptionMessageOrToString_carriesAKeyValueTheSharedKeyOrTheCode() {
        val fake = FakeG7(CODE, backfill = listOf(FakeG7.Served(86_100, mgdl = 118, rate = -3, state = G7SensorState.Ok)))
        val session = G7Session(CODE, keys, null)
        val texts = ArrayList<String>()
        texts += fake.exchange(session, session.connected()).map { it.toString() }
        texts += fake.exchange(session, session.bonded()).map { it.toString() }
        texts += fake.exchange(session, session.requestBackfill(85_500, 86_400)).map { it.toString() }
        texts += session.toString()
        texts += keys.toString()
        texts += signOnAgainst(FakeG7("7315")).map { it.toString() }
        texts += try {
            G7Session("12x4", keys, null); ""
        } catch (e: IllegalArgumentException) {
            e.message!!
        }
        texts += synchronized(logs) { logs.toList() }
        val sharedKey = assertNotNullOf(fake.sharedKey)

        assertTrue(logs.isNotEmpty())
        val all = texts.joinToString("\n")
        for (secret in listOf(keys.certificate1, keys.certificate2, keys.signingKey, sharedKey)) {
            val prefix = secret.copyOfRange(0, 8).joinToString("") { "%02x".format(it) }
            assertFalse(all.contains(prefix, ignoreCase = true))
        }
        assertFalse(all.contains(CODE))
    }

    private fun assertNotNullOf(value: ByteArray?): ByteArray {
        assertNotNull(value)
        return value!!
    }

    /** A first sign-on with a fresh session against [fake], carried to the end. */
    private fun signOnAgainst(fake: FakeG7): List<G7Output> {
        val session = G7Session(CODE, keys, null)
        val out = fake.exchange(session, session.connected())
        assertFalse(out.contains(G7Output.SignedOn))
        return out
    }

    /** Like FakeG7.exchange, but the sensor's answers that [drop] picks never reach the session. */
    private fun drive(fake: FakeG7, session: G7Session, outputs: List<G7Output>, drop: (G7Characteristic, ByteArray) -> Boolean): List<G7Output> {
        val all = ArrayList<G7Output>()
        val queue = ArrayDeque(outputs)
        while (queue.isNotEmpty()) {
            val output = queue.removeFirst()
            all += output
            if (output is G7Output.Write) {
                if (drop(output.characteristic, output.bytes)) continue
                for ((c, b) in fake.write(output.characteristic, output.bytes)) queue.addAll(session.received(c, b))
            }
        }
        return all
    }

    private fun List<G7Output>.notWrites() = filter { it !is G7Output.Write }

    /** What the fake received: commands by their bytes (short) or opcode and length, ExtraData as byte counts per burst. */
    private fun wire(fake: FakeG7): List<String> {
        val lines = ArrayList<String>()
        var burst = 0
        for ((c, b) in fake.written) {
            if (c == G7Characteristic.ExtraData) {
                burst += b.size
                continue
            }
            if (burst > 0) lines += "data $burst".also { burst = 0 }
            val hex = b.joinToString("") { "%02x".format(it) }
            val label = if (b.size <= 3) hex else hex.substring(0, 2) + "+" + (b.size - 1)
            lines += (if (c == G7Characteristic.Authentication) "auth " else "control ") + label
        }
        if (burst > 0) lines += "data $burst"
        return lines
    }

    private companion object {
        const val CODE = "2648"
    }
}
