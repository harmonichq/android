package com.harmonichq.server

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.harmonichq.sync.FORMAT
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.InputStream
import java.net.InetSocketAddress
import java.time.Instant
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream

/**
 * The server's address on [port], any free one for 0. The phone writes with its key and Claude reads with its own ([Who]), and neither
 * can do the other's. The log has each request's path, answer and size, and never what was in it.
 */
class RecordsHttp(private val store: Store, port: Int, private val now: () -> Instant = Instant::now, private val log: (String) -> Unit = ::println) : AutoCloseable {
    private val mcp = Mcp(tools(store, now))
    private val threads: ExecutorService = Executors.newFixedThreadPool(8)
    private val http: HttpServer = HttpServer.create(InetSocketAddress(port), 0)

    init {
        http.executor = threads
        http.createContext("/") { exchange -> exchange.use(::handle) }
        http.start()
    }

    val port: Int get() = http.address.port

    /** An answer that is not a success, with [words] for who asked. */
    private class Refusal(val status: Int, val words: String) : Exception(words)

    private fun handle(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        val (status, body) = try {
            answer(exchange, path)
        } catch (e: Refusal) {
            e.status to said(e.words)
        } catch (e: NotRecords) {
            400 to said(e.message!!)
        } catch (e: Exception) {
            // Its kind and place alone: its message can have a record in it.
            log("failed: ${e.javaClass.name} at ${e.stackTrace.firstOrNull { "harmonichq" in it.className }}")
            500 to said("The server could not do that")
        }
        val bytes = body?.toByteArray()
        exchange.responseHeaders["Content-Type"] = "application/json"
        exchange.responseHeaders["Cache-Control"] = "no-store"
        if (status == 401) exchange.responseHeaders["WWW-Authenticate"] = "Bearer"
        exchange.sendResponseHeaders(status, bytes?.size?.toLong() ?: -1)
        bytes?.let(exchange.responseBody::write)
        // A path that is none of the server's can have anything in it.
        if (path != HEALTH) log("${now()} ${exchange.requestMethod.takeIf { it in METHODS } ?: "other"} ${path.takeIf { it in PATHS } ?: "other"} $status ${bytes?.size ?: 0}")
    }

    private fun answer(exchange: HttpExchange, path: String): Pair<Int, String?> {
        val post = exchange.requestMethod == "POST"
        when (path) {
            HEALTH -> if (exchange.requestMethod == "GET") return 200 to """{"ok":true}"""
            OFFER -> if (post) {
                allow(exchange, Who.PHONE)
                val lacking = store.lacks(parts(exchange).entrySet().associate { it.key to (it.value.takeIf { digest -> digest.isJsonPrimitive } ?: throw Refusal(400, NOT_A_SYNC)).asString }, now())
                return 200 to JsonObject().apply { add("lacking", com.google.gson.JsonArray().apply { lacking.forEach(::add) }) }.toString()
            }
            PARTS -> if (post) {
                allow(exchange, Who.PHONE)
                val parts = parts(exchange).entrySet().associate { (part, lines) ->
                    if (!lines.isJsonArray || !lines.asJsonArray.all { it.isJsonPrimitive }) throw Refusal(400, NOT_A_SYNC)
                    part to lines.asJsonArray.map { it.asString }
                }
                store.take(parts, now())
                return 200 to "{}"
            }
            MCP -> {
                // A page in a browser sends one, and Claude does not.
                if (exchange.requestHeaders.containsKey("Origin")) throw Refusal(403, "Not from a web page")
                allow(exchange, Who.CLAUDE)
                if (post) return mcp.answer(body(exchange, 1_000_000))
            }
            else -> throw Refusal(404, "There is nothing here")
        }
        throw Refusal(405, "That is not done here")
    }

    private fun allow(exchange: HttpExchange, who: Who) {
        val given = exchange.requestHeaders["Authorization"]?.singleOrNull()?.takeIf { it.startsWith("Bearer ") }?.removePrefix("Bearer ")
        if (given == null || !store.isKey(given, who)) throw Refusal(401, "The key is not the right one")
    }

    private fun parts(exchange: HttpExchange): JsonObject {
        val body = body(exchange, MOST)
        if (body["format"]?.takeIf { it.isJsonPrimitive }?.asString != "$FORMAT") throw Refusal(409, "The app and the server are of different versions. Update the older one.")
        return body["parts"]?.takeIf { it.isJsonObject }?.asJsonObject ?: throw Refusal(400, NOT_A_SYNC)
    }

    /** What was sent, of at most [most] bytes, packed and unpacked. */
    private fun body(exchange: HttpExchange, most: Int): JsonObject {
        val packed = exchange.requestBody.upTo(most).inputStream()
        val text = try {
            (if (exchange.requestHeaders.getFirst("Content-Encoding") == "gzip") GZIPInputStream(packed).upTo(most) else packed.readBytes()).toString(Charsets.UTF_8)
        } catch (e: java.io.IOException) {
            throw Refusal(400, NOT_A_SYNC)
        }
        return runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull() ?: throw Refusal(400, "That is not JSON the server can read")
    }

    private fun InputStream.upTo(most: Int): ByteArray = readNBytes(most + 1).also { if (it.size > most) throw Refusal(413, "That is too much at once") }

    private fun said(words: String) = JsonObject().apply { addProperty("error", words) }.toString()

    override fun close() {
        http.stop(0)
        threads.shutdown()
    }

    companion object {
        const val HEALTH = "/healthz"
        const val OFFER = "/v1/offer"
        const val PARTS = "/v1/parts"
        const val MCP = "/mcp"
        private val PATHS = setOf(HEALTH, OFFER, PARTS, MCP)
        private val METHODS = setOf("GET", "POST", "DELETE", "HEAD", "PUT", "OPTIONS")
        private const val MOST = 64_000_000
        private const val NOT_A_SYNC = "That is not what the app sends"
    }
}
