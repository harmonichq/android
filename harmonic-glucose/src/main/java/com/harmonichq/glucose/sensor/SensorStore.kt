package com.harmonichq.glucose.sensor

import com.harmonichq.secrets.SealedFile
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Base64
import javax.crypto.SecretKey

/** The paired G7: where it is, its applicator code, the key its sign-on shared, and when its last reading was taken. */
internal data class PairedSensor(
    val address: String,
    val code: String,
    /** The 16-byte key the sensor shared at sign-on; null once a later sign-on says it must not be used again. */
    val sharedKey: ByteArray?,
    /** The phone's time the last reading was taken, or null when none has been read. */
    val lastReadingAtMs: Long?,
) {
    /** Keeps the address, the code and the key out of logs and crash reports that print this object. */
    override fun toString() = "PairedSensor"
}

/**
 * Keeps the paired sensor in a [SealedFile] in the app's no-backup folder: encrypted with a key that
 * never leaves the phone, and not copied into backups.
 */
internal class SensorStore(file: File, key: () -> SecretKey) {
    private val sealed = SealedFile(file, key)

    /** The paired sensor, or null when none is stored or the file cannot be read. */
    @Synchronized
    fun load(): PairedSensor? {
        val plain = sealed.read() ?: return null
        return try {
            val json = JSONObject(String(plain, Charsets.UTF_8))
            PairedSensor(
                address = json.getString("address"),
                code = json.getString("code"),
                sharedKey = if (json.has("sharedKey")) Base64.getDecoder().decode(json.getString("sharedKey")) else null,
                lastReadingAtMs = if (json.has("lastReadingAtMs")) json.getLong("lastReadingAtMs") else null,
            )
        } catch (e: Exception) {
            // Unreadable: pair again.
            null
        }
    }

    /** Replaces the stored sensor. Throws [IOException] when it could not be written; the earlier one then stays. */
    @Synchronized
    fun save(sensor: PairedSensor) {
        val json = JSONObject()
            .put("address", sensor.address)
            .put("code", sensor.code)
        sensor.sharedKey?.let { json.put("sharedKey", Base64.getEncoder().encodeToString(it)) }
        sensor.lastReadingAtMs?.let { json.put("lastReadingAtMs", it) }
        sealed.write(json.toString().toByteArray(Charsets.UTF_8))
    }

    @Synchronized
    fun clear() = sealed.delete()

    companion object {
        const val FILE_NAME = "g7-sensor.bin"
        private const val KEY_ALIAS = "harmonic-g7-sensor"

        /** The AES key in the Android Keystore, made on first use. */
        fun keystoreKey(): SecretKey = SealedFile.keystoreKey(KEY_ALIAS)
    }
}
