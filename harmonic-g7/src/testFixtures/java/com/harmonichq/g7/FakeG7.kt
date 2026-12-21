/*
 * Harmonic: a fake G7 that plays the sensor's side of xDrip+'s G7 exchange, for tests. The sensor's
 * half of the shared-secret rounds uses the ported Calc, as xDrip+'s KeksCryptoTest does
 * (xDrip+ commit 0c90cd2, libkeks/src/test/java/jamorham/keks/KeksCryptoTest.java).
 *
 * This file is distributed under the GNU General Public License version 3 (the repository's LICENSE).
 */
package com.harmonichq.g7

import com.harmonichq.g7.keks.Calc
import com.harmonichq.g7.keks.Config
import com.harmonichq.g7.keks.Context
import com.harmonichq.g7.keks.Curve
import com.harmonichq.g7.keks.KeyPair
import com.harmonichq.g7.keks.Packet
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERSequence
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.zip.GZIPInputStream
import kotlin.random.Random

/**
 * A G7 for tests, holding the made-up keys in [MADE_UP_KEYS]. Write the session's writes to it with [write]
 * (or let [exchange] carry them), and it answers as the sensor would, recording every byte written to it.
 *
 * [authenticated] and [bonded] are the bytes of the auth status it sends: (1, 0) a sensor not yet bonded to
 * this phone, (1, 1) one already bonded, (0, 1) bonded but not authenticated, (0, 0) neither, (1, 3) asking
 * for a refresh. [code] is the sensor's own code. [refuseCertificate] 1 or 2 refuses that certificate;
 * [refuseSigning] refuses the request to sign. [sharedKey] is the key an already-bonded sensor shares with
 * the phone. [reading] and [backfill] are what it serves after sign-on; its `59` answer to a backfill
 * request comes after the first [backfillAnswerAt] backfill readings.
 */
class FakeG7(
    code: String,
    private val authenticated: Int = 1,
    private val bonded: Int = 0,
    private val refuseCertificate: Int? = null,
    private val refuseSigning: Boolean = false,
    sharedKey: ByteArray? = null,
    private val reading: Served = Served(secondsSinceStart = 86_400, ageSeconds = 4, mgdl = 112, rate = -12, state = G7SensorState.Ok),
    private val backfill: List<Served> = emptyList(),
    private val backfillAnswerAt: Int = backfill.size,
) {
    /** A reading the fake serves, in the sensor's own units. */
    data class Served(val secondsSinceStart: Long, val ageSeconds: Int = 0, val mgdl: Int, val rate: Int, val state: G7SensorState)

    private val sensor = Context().apply {
        keyA = KeyPair()
        KeyB = KeyPair()
        alice = Config.Get.BOB.bytes
        bob = Config.Get.ALICE.bytes
        password = code
        savedKey = sharedKey
    }
    private val madeUp = madeUpValues()
    private val publicHalf = publicHalf(madeUp[2])

    private var incoming = ByteArray(0)
    private var certificate: Int = -1
    private var certificateLength = 0
    private var ownChallenge = ByteArray(0)
    private var signRequest = ByteArray(0)

    /** Every write the fake received, in order. */
    val written = ArrayList<Pair<G7Characteristic, ByteArray>>()

    /** The phone's round 1, 2 and 3 proofs, each as the fake validated it. */
    val roundsValid = ArrayList<Boolean>()

    /** Whether each certificate arrived byte for byte as the made-up value; null until it arrives. */
    var certificate1Matches: Boolean? = null
        private set
    var certificate2Matches: Boolean? = null
        private set

    /** Whether the phone's signature over the fake's challenge verified, with the JDK, against the made-up key's public half. */
    var signatureVerified: Boolean? = null
        private set

    /** Whether the phone's answer to the fake's auth challenge matched the shared key. */
    var challengeAnswered: Boolean? = null
        private set

    /** The range the phone asked a backfill for, in the sensor's seconds since start. */
    var backfillRequested: Pair<Long, Long>? = null
        private set

    /** The 16-byte key the fake derived, or was given. */
    val sharedKey: ByteArray? get() = sensor.savedKey ?: Calc.getShortSharedKey(sensor)

    /** Takes [bytes] written to [characteristic] and returns what the sensor sends back, in order. */
    fun write(characteristic: G7Characteristic, bytes: ByteArray): List<Pair<G7Characteristic, ByteArray>> {
        written += characteristic to bytes
        return when (characteristic) {
            G7Characteristic.ExtraData -> extraData(bytes)
            G7Characteristic.Authentication -> authentication(bytes)
            G7Characteristic.Control -> control(bytes)
            G7Characteristic.Backfill -> emptyList()
        }
    }

    /**
     * Carries [outputs] from [session] to the fake and its answers back, until nothing is left to write.
     * Returns every output the session produced, writes included, in order.
     */
    fun exchange(session: G7Session, outputs: List<G7Output>): List<G7Output> {
        val all = ArrayList<G7Output>()
        val queue = ArrayDeque(outputs)
        while (queue.isNotEmpty()) {
            val output = queue.removeFirst()
            all += output
            if (output is G7Output.Write) {
                for ((characteristic, bytes) in write(output.characteristic, output.bytes)) {
                    queue.addAll(session.received(characteristic, bytes))
                }
            }
        }
        return all
    }

    private fun extraData(bytes: ByteArray): List<Pair<G7Characteristic, ByteArray>> {
        incoming += bytes
        if (certificate < 0 || incoming.size < certificateLength) return emptyList()
        // The phone's certificate is in; the fake sends its own, of the size its CertInfoRx announced.
        val which = certificate
        val matches = incoming.contentEquals(madeUp[which])
        if (which == 0) certificate1Matches = matches else certificate2Matches = matches
        incoming = ByteArray(0)
        certificate = -1
        return chunks(ownCertificate(which))
    }

    private fun authentication(bytes: ByteArray): List<Pair<G7Characteristic, ByteArray>> = when (bytes[0].toInt()) {
        0x0a -> round(bytes[1].toInt())
        0x02 -> authRequest(bytes)
        0x04 -> {
            sensor.challenge = ownChallenge
            challengeAnswered = Calc.calculateHash(sensor)?.contentEquals(bytes.copyOfRange(1, 9))
            listOf(G7Characteristic.Authentication to byteArrayOf(0x05, authenticated.toByte(), bonded.toByte()))
        }
        0x0b -> {
            val which = bytes[1].toInt()
            certificate = which
            certificateLength = ByteBuffer.wrap(bytes, 2, 4).order(ByteOrder.LITTLE_ENDIAN).int
            incoming = ByteArray(0)
            val state = if (refuseCertificate == which + 1) 1 else 0
            val size = ownCertificate(which).size
            listOf(G7Characteristic.Authentication to byteArrayOf(0x0b, state.toByte(), which.toByte(), size.toByte(), (size shr 8).toByte(), 0, 0))
        }
        0x0c -> {
            signRequest = Random.nextBytes(16)
            incoming = ByteArray(0)
            listOf(G7Characteristic.Authentication to byteArrayOf(0x0c, (if (refuseSigning) 1 else 0).toByte()) + signRequest)
        }
        0x0d -> {
            signatureVerified = incoming.size == 64 && verify(incoming)
            incoming = ByteArray(0)
            listOf(G7Characteristic.Authentication to byteArrayOf(0x0d, 0x00))
        }
        0x06 -> if (signatureVerified == true) listOf(G7Characteristic.Authentication to Config.Get.TIME_EXTENDED3.bytes) else emptyList()
        else -> emptyList()
    }

    // KEYCMD n: the phone asks for the fake's packet for round n + 1, having sent its own for round n.
    private fun round(n: Int): List<Pair<G7Characteristic, ByteArray>> {
        if (n > 0) takePhonePacket(n)
        val packet = when (n) {
            0 -> Calc.getRound1Packet(sensor)
            1 -> Calc.getRound2Packet(sensor)
            else -> Calc.getRound3Packet(sensor)
        }
        return chunks(packet.output())
    }

    private fun takePhonePacket(round: Int) {
        sensor.packet[round] = Packet.parse(incoming)
        incoming = ByteArray(0)
        roundsValid += when (round) {
            1 -> Calc.validateRound1Packet(sensor)
            2 -> Calc.validateRound2Packet(sensor)
            else -> Calc.validateRound3Packet(sensor)
        }
    }

    // AuthRequestTxMessage2: opcode, an 8-byte token, the slot. The fake answers with the token's hash
    // under the shared key, then its own 8-byte challenge.
    private fun authRequest(bytes: ByteArray): List<Pair<G7Characteristic, ByteArray>> {
        if (incoming.size >= Curve.PACKET_SIZE) takePhonePacket(3)
        sensor.challenge = bytes.copyOfRange(1, 9)
        val hash = Calc.calculateHash(sensor) ?: ByteArray(8)
        ownChallenge = Random.nextBytes(8)
        return listOf(G7Characteristic.Authentication to byteArrayOf(0x03) + hash + ownChallenge)
    }

    private fun control(bytes: ByteArray): List<Pair<G7Characteristic, ByteArray>> = when (bytes[0].toInt()) {
        0x4e -> listOf(G7Characteristic.Control to readingPacket(reading))
        0x59 -> {
            val range = ByteBuffer.wrap(bytes, 1, 8).order(ByteOrder.LITTLE_ENDIAN)
            backfillRequested = (range.int.toLong() and 0xffffffffL) to (range.int.toLong() and 0xffffffffL)
            val records = backfill.map { G7Characteristic.Backfill to backfillRecord(it) }
            records.take(backfillAnswerAt) + (G7Characteristic.Control to byteArrayOf(0x59, 0x00)) + records.drop(backfillAnswerAt)
        }
        else -> emptyList()
    }

    private fun verify(signature: ByteArray): Boolean {
        val der = DERSequence(arrayOf<ASN1Encodable>(
            ASN1Integer(BigInteger(1, signature.copyOfRange(0, 32))),
            ASN1Integer(BigInteger(1, signature.copyOfRange(32, 64))),
        )).encoded
        return Signature.getInstance("SHA256withECDSA").run {
            initVerify(publicHalf)
            update(signRequest)
            verify(der)
        }
    }

    companion object {
        /** The class-path name of the made-up keys: `G7Keys.fromClassPath(FakeG7.MADE_UP_KEYS)`. */
        const val MADE_UP_KEYS = "/com/harmonichq/g7/made-up-g7-keys.txt"

        /** The sensor's own made-up certificate [which]: over 160 bytes, as Packet.parse needs. */
        private fun ownCertificate(which: Int) = ByteArray(200 + which * 10) { ((it * 7 + which) and 0x7f).toByte() }

        private fun chunks(bytes: ByteArray) =
            (bytes.indices step 20).map { G7Characteristic.ExtraData to bytes.copyOfRange(it, minOf(it + 20, bytes.size)) }

        /** EGlucoseRxMessage2's layout. */
        fun readingPacket(served: Served): ByteArray = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
            .put(0x4e).put(0).putInt(served.secondsSinceStart.toInt()).putShort(1).putShort(0)
            .putShort(served.ageSeconds.toShort()).putShort(served.mgdl.toShort())
            .put(served.state.code.toByte()).put(served.rate.toByte()).putShort(0x3ff).put(0).array()

        /** One record of BackFillStream's G7 type. */
        fun backfillRecord(served: Served): ByteArray = ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(served.secondsSinceStart.toInt()).putShort(served.mgdl.toShort())
            .put(served.state.code.toByte()).put(0).put(served.rate.toByte()).array()

        // The fake's own reader of the made-up file, independent of G7Keys: xdp2:, Base64 of gzip,
        // a 16-bit count, then length-prefixed keys and values.
        private fun madeUpValues(): List<ByteArray> {
            val text = FakeG7::class.java.getResourceAsStream(MADE_UP_KEYS)!!.use { it.readBytes() }.toString(Charsets.UTF_8).trim()
            val raw = GZIPInputStream(ByteArrayInputStream(Base64.getDecoder().decode(text.removePrefix("xdp2:")))).use { it.readBytes() }
            val buffer = ByteBuffer.wrap(raw)
            val values = (0 until buffer.short).associate {
                String(ByteArray(buffer.short.toInt()).also { k -> buffer.get(k) }) to ByteArray(buffer.short.toInt()).also { v -> buffer.get(v) }
            }
            return listOf("b__keks_p1", "b__keks_p2", "b__keks_p3").map { values.getValue(it) }
        }

        private fun publicHalf(pkcs8: ByteArray): PublicKey {
            val factory = KeyFactory.getInstance("EC")
            val private = factory.generatePrivate(PKCS8EncodedKeySpec(pkcs8)) as ECPrivateKey
            val point = Curve.G.multiply(private.s).normalize()
            val spec = ECPublicKeySpec(ECPoint(point.affineXCoord.toBigInteger(), point.affineYCoord.toBigInteger()), private.params)
            return factory.generatePublic(spec)
        }
    }
}
