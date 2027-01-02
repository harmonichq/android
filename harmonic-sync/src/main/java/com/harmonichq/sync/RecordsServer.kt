package com.harmonichq.sync

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpRetryException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.zip.GZIPOutputStream

enum class SyncFailure {
    /** No server answered at the address: it is off, or he is away from home with Tailscale off. */
    CantReach,

    KeyRefused,

    /** The server did not take it and says why, for him to read. */
    Refused,

    /** What answered is not his records server. */
    Failed,
}

class SyncException(val failure: SyncFailure, val words: String? = null) : Exception("$failure")

/** His server at [address], with the [key] that may only write. It logs nothing, and its exceptions have neither in them. */
class RecordsServer(private val address: String, private val key: String) {
    /** Asks the server whether it takes the key, and sends nothing else. */
    fun check() {
        lacks(emptyMap())
    }

    /** Which of the [offered] parts, each with its digest, the server does not have so. */
    internal fun lacks(offered: Map<String, String>): List<String> = post("/v1/offer", Gson().toJson(mapOf("format" to FORMAT, "parts" to offered)))
        .let { answer -> answer["lacking"]?.takeIf { it.isJsonArray } ?: throw SyncException(SyncFailure.Failed) }
        .asJsonArray.map { it.asString }
        // It is told only whether to send what was offered.
        .also { if (!offered.keys.containsAll(it)) throw SyncException(SyncFailure.Failed) }

    /** Gives the server [parts], each with its lines. */
    internal fun take(parts: Map<String, List<String>>) {
        post("/v1/parts", Gson().toJson(mapOf("format" to FORMAT, "parts" to parts)))
    }

    private fun post(path: String, body: String): JsonObject {
        val connection = try {
            URL(address + path).openConnection() as HttpURLConnection
        } catch (e: IOException) {
            throw SyncException(SyncFailure.CantReach)
        }
        try {
            connection.setRequestProperty("Authorization", "Bearer $key")
        } catch (e: IllegalArgumentException) {
            throw SyncException(SyncFailure.KeyRefused) // No header can hold it. The exception has the key in it and goes no further.
        }
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Content-Encoding", "gzip")
            val bytes = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(body.toByteArray()) } }.toByteArray()
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val status = connection.responseCode
            val text = (if (status < 400) connection.inputStream else connection.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            val answer = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull()
            when {
                status == 401 -> throw SyncException(SyncFailure.KeyRefused)
                status == 200 && answer != null -> return answer
                else -> throw answer?.get("error")?.takeIf { it.isJsonPrimitive }?.let { SyncException(SyncFailure.Refused, it.asString) } ?: SyncException(SyncFailure.Failed)
            }
        } catch (e: HttpRetryException) {
            // How a 401 comes back when the body is sent once.
            throw SyncException(if (e.responseCode() == 401) SyncFailure.KeyRefused else SyncFailure.Failed)
        } catch (e: IOException) {
            throw SyncException(SyncFailure.CantReach)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        /** The server's address from what he [typed], or null when it is none: https only, since the key and his records go to it. With no scheme it is https. */
        fun address(typed: String): String? {
            val t = typed.trim()
            val uri = runCatching { URI(if ("://" in t) t else "https://$t") }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrEmpty() || uri.port > 65_535 || uri.userInfo != null || uri.query != null || uri.fragment != null) return null
            return "https://${uri.authority}${uri.path.orEmpty().trimEnd('/')}"
        }
    }
}
