package com.harmonichq.sync

/** What the phone needs to send his records: where the server is, and the key that may only write. The server shows it as a QR code, and the app scans it. */
data class Pairing(val address: String, val key: String) {
    /** The text in the QR code. */
    val code get() = "$START $address $key"

    /** Nothing that is logged by mistake has the key in it. */
    override fun toString() = "Pairing($address)"

    companion object {
        private const val START = "harmonic-records-1"

        /** What [scanned] says, or null when it is no such code: the camera reads any. */
        fun of(scanned: String): Pairing? {
            val (start, typed, key) = scanned.trim().split(' ').takeIf { it.size == 3 } ?: return null
            if (start != START || !Regex("[A-Za-z0-9_-]{43}").matches(key)) return null
            return Pairing(RecordsServer.address(typed) ?: return null, key)
        }
    }
}
