package com.harmonichq.server

import com.harmonichq.sync.Pairing
import com.harmonichq.sync.RecordsServer
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.system.exitProcess

/**
 * With no argument it runs the server. `pair` shows the code that the phone scans, `pair --text` the same as text, and `claude` the command that gives Claude
 * the records: each makes a new key and ends the old one, while the server runs on. `health` asks the server that runs whether it is well.
 */
fun main(args: Array<String>) {
    if (args.toList() == listOf("health")) exitProcess(if (isWell()) 0 else 1)
    val address = System.getenv("RECORDS_ADDRESS")?.let(RecordsServer::address) ?: stop("RECORDS_ADDRESS is to be the address the phone and Claude reach the server at, as https://records.example.com")
    val store = Store(File(System.getenv("RECORDS_DATA") ?: "/data", "records.sqlite"))
    when (args.toList()) {
        emptyList<String>() -> {
            val server = RecordsHttp(store, PORT)
            Runtime.getRuntime().addShutdownHook(Thread {
                server.close()
                store.close()
            })
            println("Ready")
        }
        listOf("pair") -> store.use {
            println(drawn(Pairing(address, it.newKey(Who.PHONE)).code))
            println("In Harmonic: Settings, Records server, Scan code. A phone that was paired before no longer is.")
        }
        listOf("pair", "--text") -> store.use { println(Pairing(address, it.newKey(Who.PHONE)).code) }
        listOf("claude") -> store.use {
            println("""claude mcp add --scope user --transport http harmonic-records $address${RecordsHttp.MCP} --header "Authorization: Bearer ${it.newKey(Who.CLAUDE)}"""")
        }
        else -> stop("pair, pair --text, claude or health")
    }
}

private fun stop(words: String): Nothing {
    System.err.println(words)
    exitProcess(2)
}

private fun isWell() = runCatching {
    (URL("http://127.0.0.1:$PORT${RecordsHttp.HEALTH}").openConnection() as HttpURLConnection).apply {
        connectTimeout = 3_000
        readTimeout = 3_000
    }.responseCode
}.getOrNull() == 200

private const val PORT = 8080
