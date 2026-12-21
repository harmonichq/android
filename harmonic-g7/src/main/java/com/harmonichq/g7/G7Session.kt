/*
 * Harmonic: one G7 connection, from sign-on to hang-up. Derived from xDrip+ (NightscoutFoundation/xDrip)
 * at commit 0c90cd2: app/src/main/java/com/eveningoutpost/dexdrip/services/Ob1G5CollectionService.java
 * (onServicesDiscovered, the bond) and g5model/Ob1G5StateMachine.java (doCheckAuth2, doNext, doGetData's
 * G7 branches, disconnectNow, backFillIfNeeded, monitorBackFill).
 * Copyright JamOrHam and xDrip contributors; modified by Harmonic.
 *
 * This file is distributed under the GNU General Public License version 3, as xDrip+ is
 * (xDrip+'s LICENSE file; the repository's LICENSE).
 */
package com.harmonichq.g7

import com.harmonichq.g7.keks.Config
import com.harmonichq.g7.keks.Plugin
import com.harmonichq.g7.keks.message.AuthStatusRxMessage
import com.harmonichq.g7.keks.util.Log
import java.security.InvalidParameterException

/** What a [G7Session] asks of the Bluetooth link, and what it found, in the order it happens. */
sealed interface G7Output {
    /** Write [bytes] to [characteristic]. */
    class Write(val characteristic: G7Characteristic, val bytes: ByteArray, val withResponse: Boolean) : G7Output {
        override fun toString() = "Write($characteristic, ${bytes.size} bytes, withResponse=$withResponse)"
    }

    /** Create Android's bond with this sensor. */
    data object CreateBond : G7Output

    /** Remove Android's bond with this sensor, if there is one. */
    data object RemoveBond : G7Output

    /** Keep [key] for this sensor and pass it to the next session. */
    class SaveSharedKey(val key: ByteArray) : G7Output {
        override fun toString() = "SaveSharedKey(${key.size} bytes)"
    }

    /** The saved key must not be used again. */
    data object ForgetSharedKey : G7Output

    /** Close the connection. */
    data object Disconnect : G7Output

    /** The sensor accepted this phone. */
    data object SignedOn : G7Output

    /** The sensor's current reading. */
    data class Reading(val reading: G7Reading) : G7Output

    /** The readings a backfill returned. */
    data class Backfill(val readings: List<G7BackfillReading>) : G7Output

    /** The sign-on failed; the session is over. */
    data class Failed(val reason: G7Failure) : G7Output
}

/** Why a sign-on failed, as xDrip's own code tells failures apart. */
enum class G7Failure {
    /** The build carries no keys. */
    NoKeys,

    /** The sensor's answer does not match the key derived from the code: a wrong code or another sensor. */
    CodeRefused,

    /** The sensor refused a certificate or the request to sign. */
    KeysRefused,

    /** The sensor says it is bonded but this phone is not authenticated. */
    NotAuthenticated,

    /** The sensor says this phone is neither authenticated nor bonded. */
    BondRejected,
}

/**
 * One Bluetooth connection to a G7, with no I/O of its own: bytes go in, and the writes to make and what
 * was found come out. [code] is the sensor's 4-digit pairing code; [keys] the build's keys, null when it
 * has none; [savedSharedKey] the key an earlier session's [G7Output.SaveSharedKey] carried, or null.
 */
class G7Session(code: String, keys: G7Keys?, savedSharedKey: ByteArray?) {
    init {
        require(code.length == 4 && code.all { it in '0'..'9' }) { "The pairing code must be four digits" }
    }

    // As xDrip's collector sets the plugin up when the CGM service is found: the saved key on
    // channel 2 and the three key values on channels 8, 9 and 10.
    private val plugin: Plugin? = keys?.let {
        Plugin(code).apply {
            setPersistence(2, savedSharedKey)
            setPersistence(8, it.certificate1)
            setPersistence(9, it.certificate2)
            setPersistence(10, it.signingKey)
        }
    }

    // How far a first sign-on has got on this connection; SignedOn by bond needs all of it.
    private enum class FirstSignOn { None, Authenticated, Certificate1, Certificate2, ChallengeSigned, TimeExtended, BondRequested }

    private enum class Data { None, AwaitingReading, Read, AwaitingBackfill }

    private var firstSignOn = FirstSignOn.None
    private var data = Data.None
    private var awaitingStatus = false
    private var connected = false
    private var signedOn = false
    private var over = false
    private var backfill = ByteArray(0)

    /** The CGM service is found and Authentication indications and ExtraData notifications are on. */
    fun connected(): List<G7Output> {
        val out = ArrayList<G7Output>()
        if (over || connected) return out
        connected = true
        val plugin = plugin ?: return fail(out, G7Failure.NoKeys)
        plugin.amConnected()
        guarded(out) { next(out, plugin, plugin.aNext(), null) }
        return out
    }

    /** The sensor sent [bytes] on [characteristic]. */
    fun received(characteristic: G7Characteristic, bytes: ByteArray): List<G7Output> {
        val out = ArrayList<G7Output>()
        val plugin = plugin
        if (over || plugin == null) return out
        when (characteristic) {
            G7Characteristic.Authentication -> {
                if (plugin.bondNow(bytes)) {
                    out += G7Output.CreateBond
                    if (firstSignOn == FirstSignOn.TimeExtended) firstSignOn = FirstSignOn.BondRequested
                }
                val status = if (awaitingStatus) AuthStatusRxMessage(bytes) else null
                awaitingStatus = false
                if (status != null && status.needsRefresh()) out += G7Output.ForgetSharedKey
                guarded(out) { if (plugin.receivedResponse(bytes)) next(out, plugin, plugin.aNext(), status) }
            }
            G7Characteristic.ExtraData -> guarded(out) { if (plugin.receivedData(bytes)) next(out, plugin, plugin.aNext(), null) }
            G7Characteristic.Control -> control(out, bytes)
            G7Characteristic.Backfill -> if (data == Data.AwaitingBackfill) collect(bytes)
        }
        return out
    }

    /** Android reports this phone is now bonded to this sensor. */
    fun bonded(): List<G7Output> {
        val out = ArrayList<G7Output>()
        if (!over && !signedOn && firstSignOn == FirstSignOn.BondRequested) signOn(out)
        return out
    }

    /** After the Reading: ask for the readings from [start] to [end], the sensor's seconds since start. */
    fun requestBackfill(start: Long, end: Long): List<G7Output> {
        if (over || data != Data.Read) return emptyList()
        data = Data.AwaitingBackfill
        return listOf(G7Output.Write(G7Characteristic.Control, G7Messages.backfillRequest(start, end), true))
    }

    /**
     * After the Reading: hang up. After [requestBackfill], the caller calls this once the Backfill stream
     * has been quiet (xDrip hangs up after about half a second of quiet: Ob1G5StateMachine 1041–1046,
     * 1980–1983); the session gives the readings collected so far, then hangs up.
     */
    fun finish(): List<G7Output> {
        val out = ArrayList<G7Output>()
        if (over) return out
        when (data) {
            Data.Read -> hangUp(out)
            Data.AwaitingBackfill -> {
                out += G7Output.Backfill(G7Messages.decodeBackfill(backfill))
                hangUp(out)
            }
            else -> Unit
        }
        return out
    }

    override fun toString() = "G7Session(firstSignOn=$firstSignOn, data=$data, signedOn=$signedOn, over=$over)"

    // doNext: two elements are writes, one is signed on, three is a bond failure, none is not authenticated.
    private fun next(out: MutableList<G7Output>, plugin: Plugin, p: Array<ByteArray?>?, status: AuthStatusRxMessage?) {
        when {
            p == null -> if (status != null) fail(out, G7Failure.NotAuthenticated)
            p.size == 1 -> if (status != null && status.isAuthenticated && status.isBonded) signOn(out)
            p.size == 3 -> {
                out += G7Output.ForgetSharedKey
                out += G7Output.RemoveBond
                fail(out, G7Failure.BondRejected)
            }
            p.size == 2 -> {
                val (command, payload) = p
                track(plugin, status, command, payload)
                if (payload != null) {
                    for (i in payload.indices step 20) {
                        out += G7Output.Write(G7Characteristic.ExtraData, payload.copyOfRange(i, minOf(i + 20, payload.size)), false)
                    }
                }
                if (command != null) {
                    out += G7Output.Write(G7Characteristic.Authentication, command, true)
                    // AuthChallengeTxMessage: the sensor's next Authentication packet is its status.
                    awaitingStatus = command[0] == AUTH_CHALLENGE
                }
            }
        }
    }

    private fun track(plugin: Plugin, status: AuthStatusRxMessage?, command: ByteArray?, payload: ByteArray?) {
        val context = plugin.context
        firstSignOn = when {
            status != null && status.isAuthenticated -> FirstSignOn.Authenticated
            firstSignOn == FirstSignOn.Authenticated && command == null && payload.contentEquals(context.partA) ->
                FirstSignOn.Certificate1
            firstSignOn == FirstSignOn.Certificate1 && command == null && payload.contentEquals(context.partB) ->
                FirstSignOn.Certificate2
            firstSignOn == FirstSignOn.Certificate2 && command.contentEquals(Config.Get.CHALLENGE_OUT.bytes) && payload != null ->
                FirstSignOn.ChallengeSigned
            firstSignOn == FirstSignOn.ChallengeSigned && command.contentEquals(Config.Get.TIME_EXTENDED.bytes) && payload == null ->
                FirstSignOn.TimeExtended
            else -> firstSignOn
        }
    }

    private fun signOn(out: MutableList<G7Output>) {
        signedOn = true
        out += G7Output.SignedOn
        val key = plugin?.getPersistence(1)
        if (key != null && key.size == 16) out += G7Output.SaveSharedKey(key)
        data = Data.AwaitingReading
        out += G7Output.Write(G7Characteristic.Control, G7Messages.glucoseRequest(), true)
    }

    private fun control(out: MutableList<G7Output>, bytes: ByteArray) {
        when (data) {
            Data.AwaitingReading -> {
                val reading = G7Messages.decodeReading(bytes)
                if (reading == null) {
                    // The opcode and status bytes only: the rest of a reading-sized packet holds the glucose value.
                    Log.d(TAG, "Control packet not a reading: ${bytes.size} bytes, starts ${bytes.take(2).joinToString("") { "%02x".format(it) }}")
                } else {
                    data = Data.Read
                    out += G7Output.Reading(reading)
                }
            }
            // xDrip reads 0x59 only as its request answered (Ob1G5StateMachine 928–935); whether it comes
            // before or after the readings is not known, so it ends nothing.
            Data.AwaitingBackfill -> if (G7Messages.isBackfillAnswer(bytes)) Log.d(TAG, "Backfill request answered")
            else -> Unit
        }
    }

    // BackFillStream holds at most 2800 bytes (g5model/BackFillStream.java 26); the G7's stream is put
    // into that buffer whole (61), which cannot take more. The session keeps the same cap.
    private fun collect(bytes: ByteArray) {
        val room = BACKFILL_CAP - backfill.size
        if (room > 0) backfill += bytes.copyOf(minOf(room, bytes.size))
    }

    private fun hangUp(out: MutableList<G7Output>) {
        over = true
        out += G7Output.Write(G7Characteristic.Control, G7Messages.disconnect(), true)
        out += G7Output.Disconnect
    }

    private fun fail(out: MutableList<G7Output>, reason: G7Failure): List<G7Output> {
        over = true
        Log.d(TAG, "Sign-on failed: $reason")
        out += G7Output.Failed(reason)
        out += G7Output.Disconnect
        return out
    }

    // How xDrip's collector splits the plugin's failures (doCheckAuth2): a SecurityException is the code,
    // an InvalidParameterException the keys; anything else it logs and carries on from.
    private inline fun guarded(out: MutableList<G7Output>, block: () -> Unit) {
        try {
            block()
        } catch (e: SecurityException) {
            out += G7Output.ForgetSharedKey
            fail(out, G7Failure.CodeRefused)
        } catch (e: InvalidParameterException) {
            fail(out, G7Failure.KeysRefused)
        } catch (e: Exception) {
            Log.d(TAG, "Sign-on step failed: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val TAG = "G7Session"
        const val AUTH_CHALLENGE: Byte = 0x04
        const val BACKFILL_CAP = 2800
    }
}
