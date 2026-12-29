package com.harmonichq.meals

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.net.HttpRetryException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

private const val CONNECT_MS = 10_000

/**
 * One request with his key in [headers], sent once and to [url] alone: redirects are not followed. It blocks, waits [readMs] for the
 * answer and logs nothing. An answer that is not a success is what [failure] makes of its status and text. Throws [MealException] alone.
 */
internal fun request(method: String, url: String, headers: Map<String, String>, body: JsonObject?, readMs: Int, failure: (Int, String) -> MealException): JsonElement {
    val connection = try {
        URL(url).openConnection() as HttpURLConnection
    } catch (e: IOException) {
        throw MealException(MealFailure.CantReach)
    }
    try {
        headers.forEach(connection::setRequestProperty)
    } catch (e: IllegalArgumentException) {
        // No header can hold it, so it is no key. The exception has the key in it and goes no further.
        throw MealException(MealFailure.KeyRefused)
    }
    try {
        connection.requestMethod = method
        connection.instanceFollowRedirects = false
        connection.connectTimeout = CONNECT_MS
        connection.readTimeout = readMs
        connection.setRequestProperty("Accept", "application/json")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            val bytes = body.toString().toByteArray()
            // Sent once: without this a lost connection has the body sent again unasked, a second estimate paid for or a second meal kept.
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
        }
        val status = connection.responseCode
        val stream = if (status < 400) connection.inputStream else connection.errorStream
        val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
        if (status !in 200..299) throw failure(status, text)
        return parsed { JsonParser.parseString(text) }
    } catch (e: SocketTimeoutException) {
        throw MealException(if (e.message?.contains("connect", ignoreCase = true) == true) MealFailure.CantReach else MealFailure.TooSlow)
    } catch (e: HttpRetryException) {
        // How a 401 comes back when the body is sent once.
        throw failure(e.responseCode(), "")
    } catch (e: IOException) {
        throw MealException(MealFailure.CantReach)
    } finally {
        connection.disconnect()
    }
}

/** What [read] makes of an answer; one of another shape than it should have is a failure. */
internal fun <T> parsed(read: () -> T): T = try {
    read()
} catch (e: MealException) {
    throw e
} catch (e: RuntimeException) {
    throw MealException(MealFailure.Failed)
}

internal fun JsonObject.child(name: String) = get(name)?.takeIf { it.isJsonObject }?.asJsonObject
internal fun JsonObject.text(name: String) = get(name)?.takeIf { it.isJsonPrimitive }?.asString
