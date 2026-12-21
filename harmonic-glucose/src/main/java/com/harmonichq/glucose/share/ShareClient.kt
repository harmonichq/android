package com.harmonichq.glucose.share

import com.harmonichq.glucose.Bound
import com.harmonichq.glucose.GlucoseReading
import com.harmonichq.glucose.Trend
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.URL
import java.net.UnknownHostException

/** Dexcom's Share servers. See docs/dexcom-source.md for where these come from. */
enum class ShareServer(val baseUrl: String, val applicationId: String) {
    US("https://share2.dexcom.com/ShareWebServices/Services", "d89443d2-327c-4a6f-89e5-496bbb0317db"),
    OUTSIDE_US("https://shareous1.dexcom.com/ShareWebServices/Services", "d89443d2-327c-4a6f-89e5-496bbb0317db"),
    JAPAN("https://share.dexcom.jp/ShareWebServices/Services", "d8665ade-9673-4e27-9ff6-92db4ce13d13"),
}

/** Why a Share request failed. */
internal sealed class ShareError(message: String) : Exception(message) {
    /** Dexcom refused the username or password. Never retried. */
    class WrongPassword : ShareError("wrong password")
    /** Dexcom refused the sign-in after too many attempts. Never retried. */
    class AccountLocked : ShareError("account locked")
    /** Dexcom answered a sign-in with anything else that is not a success. Never retried. */
    class SignInRefused(why: String) : ShareError("sign-in refused: $why")
    /** The session is no longer valid; a new sign-in renews it. */
    class SessionExpired : ShareError("session expired")
    /** The phone could not reach the server. */
    class NoInternet(cause: IOException) : ShareError("no internet: ${cause.javaClass.simpleName}")
    /** The server answered with an error, an odd answer, or not in time. */
    class NotAnswering(why: String) : ShareError("not answering: $why")
}

/** What one read brought back. */
internal class Read(
    val readings: List<GlucoseReading>,
    /** Entries that were not a reading this app can use, and were left out. */
    val skipped: Int,
    /** Dexcom's clock when it answered, from the answer's Date header, or null. */
    val serverTimeMs: Long?,
)

/**
 * The three Share requests a follower app makes: find the account, open a
 * session, read the latest readings. [baseUrlOverride] replaces the server's address
 * in tests, which talk to a fake server, and may shorten the timeouts.
 */
internal class ShareClient(
    private val baseUrlOverride: String? = null,
    private val connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = READ_TIMEOUT_MS,
) {

    /** Dexcom's id for the account behind [username] (email, phone number or Dexcom username). */
    fun accountId(server: ShareServer, username: String, password: String): String =
        signInId(post(server, "General/AuthenticatePublisherAccount", signIn = true, json = JSONObject()
            .put("accountName", username)
            .put("password", password)
            .put("applicationId", server.applicationId)))

    /** A new session for the account. */
    fun sessionId(server: ShareServer, accountId: String, password: String): String =
        signInId(post(server, "General/LoginPublisherAccountById", signIn = true, json = JSONObject()
            .put("accountId", accountId)
            .put("password", password)
            .put("applicationId", server.applicationId)))

    /**
     * Readings from the last [minutes], at most [maxCount], newest first as Dexcom
     * sends them. An entry that is not a usable reading is skipped and counted.
     */
    fun readings(server: ShareServer, sessionId: String, minutes: Int, maxCount: Int, nowMs: Long): Read {
        var serverTime: Long? = null
        val body = post(
            server,
            "Publisher/ReadPublisherLatestGlucoseValues?sessionId=$sessionId&minutes=$minutes&maxCount=$maxCount",
            signIn = false,
            json = JSONObject(),
        ) { serverTime = it }
        val array = try {
            JSONArray(body)
        } catch (e: Exception) {
            throw ShareError.NotAnswering("readings were not a list")
        }
        val readings = (0 until array.length()).mapNotNull { i -> (array.opt(i) as? JSONObject)?.let { entry(it, nowMs) } }
        return Read(readings, array.length() - readings.size, serverTime)
    }

    /** The reading in [o], or null when it has no time or no usable value. */
    private fun entry(o: JSONObject, nowMs: Long): GlucoseReading? {
        val time = DATE.find(o.optString("WT"))?.groupValues?.get(1)?.toLongOrNull() ?: return null
        val value = (o.opt("Value") as? Number)?.toInt() ?: return null
        if (value <= 0) return null
        val bound = Bound.of(value)
        return GlucoseReading(
            timeMs = time,
            mgdl = if (bound == Bound.NONE) value else null,
            trend = trend(o.opt("Trend")),
            bound = bound,
            arrivedMs = nowMs,
        )
    }

    /**
     * Sends one request. Any answer to a sign-in request that is not a success
     * is a refusal, never retried; failing to reach Dexcom, or no answer in time,
     * is not. [onDate] gets Dexcom's clock from the answer's Date header.
     */
    private fun post(
        server: ShareServer,
        path: String,
        signIn: Boolean,
        json: JSONObject,
        onDate: (Long) -> Unit = {},
    ): String {
        val url = URL("${baseUrlOverride ?: server.baseUrl}/$path")
        val conn = try {
            url.openConnection() as HttpURLConnection
        } catch (e: IOException) {
            throw ShareError.NoInternet(e)
        }
        try {
            conn.requestMethod = "POST"
            // A redirect is never followed: on a sign-in it would send the password on.
            conn.instanceFollowRedirects = false
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "application/json")
            conn.doOutput = true
            conn.outputStream.use { it.write(json.toString().toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            conn.getHeaderFieldDate("Date", 0L).takeIf { it > 0 }?.let(onDate)
            val text = (if (status in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status in 200..299) return text
            throw errorFor(status, text, signIn)
        } catch (e: UnknownHostException) {
            throw ShareError.NoInternet(e)
        } catch (e: ConnectException) {
            throw ShareError.NoInternet(e)
        } catch (e: NoRouteToHostException) {
            throw ShareError.NoInternet(e)
        } catch (e: ShareError) {
            throw e
        } catch (e: IOException) {
            throw ShareError.NotAnswering(e.javaClass.simpleName)
        } finally {
            conn.disconnect()
        }
    }

    private fun errorFor(status: Int, body: String, signIn: Boolean): ShareError {
        val json = try {
            JSONObject(body)
        } catch (e: Exception) {
            null
        }
        val code = json?.optString("Code").orEmpty()
        val message = json?.optString("Message").orEmpty()
        return when {
            code in SESSION_CODES && !signIn -> ShareError.SessionExpired()
            code in PASSWORD_CODES -> ShareError.WrongPassword()
            code == "SSO_InternalError" && REFUSED_MESSAGES.any { message.contains(it) } -> ShareError.WrongPassword()
            code in LOCKED_CODES -> ShareError.AccountLocked()
            signIn -> ShareError.SignInRefused("HTTP $status ${code.ifEmpty { "no code" }}")
            else -> ShareError.NotAnswering("HTTP $status ${code.ifEmpty { "no code" }}")
        }
    }

    private fun signInId(body: String): String {
        val id = body.trim().removeSurrounding("\"")
        if (!UUID.matches(id)) throw ShareError.SignInRefused("no id in the answer")
        // Dexcom answers a refused sign-in with the all-zero id.
        if (id == NULL_ID) throw ShareError.WrongPassword()
        return id
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 15_000

        const val NULL_ID = "00000000-0000-0000-0000-000000000000"
        private val UUID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
        private val DATE = Regex("Date\\((\\d+)")

        val SESSION_CODES = setOf("SessionIdNotFound", "SessionNotValid")
        val PASSWORD_CODES = setOf("AccountPasswordInvalid")
        /** Dexcom's other way of refusing a username or account id. */
        val REFUSED_MESSAGES = listOf("Cannot Authenticate by AccountName", "Cannot Authenticate by AccountId")
        val LOCKED_CODES = setOf("SSO_AuthenticateMaxAttemptsExceeded")

        private val TREND_NAMES = mapOf(
            "DoubleUp" to Trend.DOUBLE_UP, "SingleUp" to Trend.SINGLE_UP, "FortyFiveUp" to Trend.FORTY_FIVE_UP,
            "Flat" to Trend.FLAT, "FortyFiveDown" to Trend.FORTY_FIVE_DOWN, "SingleDown" to Trend.SINGLE_DOWN,
            "DoubleDown" to Trend.DOUBLE_DOWN,
        )

        /** Older Share answers number the trend: 1 DoubleUp to 7 DoubleDown; 0, 8 and 9 have no arrow. */
        private val TREND_NUMBERS = listOf(
            Trend.DOUBLE_UP, Trend.SINGLE_UP, Trend.FORTY_FIVE_UP, Trend.FLAT,
            Trend.FORTY_FIVE_DOWN, Trend.SINGLE_DOWN, Trend.DOUBLE_DOWN,
        )

        fun trend(raw: Any?): Trend? = when (raw) {
            is Number -> TREND_NUMBERS.getOrNull(raw.toInt() - 1)
            is String -> TREND_NAMES[raw] ?: raw.toIntOrNull()?.let { n -> TREND_NUMBERS.getOrNull(n - 1) }
            else -> null
        }
    }
}
