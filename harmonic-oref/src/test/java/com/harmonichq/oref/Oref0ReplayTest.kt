package com.harmonichq.oref

import com.google.gson.JsonObject
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The sanity check: oref0 asked every 5 minutes across a store's history, open loop
 * (nothing it suggests is delivered), one JSON line per moment. It runs only when given a
 * store, so the normal build never reads real data:
 *
 *   ./gradlew :harmonic-oref:test --tests '*Oref0ReplayTest' \
 *     -Pharmonic.orefReplayStore=<copy of harmonic.sqlite> -Pharmonic.orefReplayOut=<file.jsonl> \
 *     -Pharmonic.orefReplayZone=<pump's zone> [-Pharmonic.orefReplayFrom=2026-07-04T00:00 -Pharmonic.orefReplayTo=...]
 *
 * The store is opened read-only. docs/oref0.md has the settings it uses.
 */
class Oref0ReplayTest {
    @Test
    fun replay() {
        val storePath = System.getProperty("harmonic.orefReplayStore")
        assumeTrue("No store given", storePath != null)
        val out = File(System.getProperty("harmonic.orefReplayOut")!!)
        val zone = ZoneId.of(System.getProperty("harmonic.orefReplayZone") ?: ZoneId.systemDefault().id)
        check(zone == ZoneId.systemDefault()) { "oref0 reads times of day on the process's zone; run with TZ=$zone" }
        val db = DriverManager.getConnection("jdbc:sqlite:file:$storePath?mode=ro&immutable=1")
        val store = Oref0History.Store { sql, args ->
            db.prepareStatement(sql).use { st ->
                args.forEachIndexed { i, a -> st.setString(i + 1, a) }
                st.executeQuery().use { rs ->
                    val n = rs.metaData.columnCount
                    buildList { while (rs.next()) add((1..n).map { rs.getObject(it) }) }
                }
            }
        }
        fun bound(name: String, default: String) =
            LocalDateTime.parse(System.getProperty(name) ?: default).atZone(zone).toInstant()
        val from = bound("harmonic.orefReplayFrom", "2026-07-04T00:00")
        val to = bound("harmonic.orefReplayTo", LocalDateTime.now(zone).withSecond(0).withNano(0).toString())
        val history = Oref0History.read(store, zone, from, to)
        db.close()

        val settings = Oref0Settings(maxIob = MAX_IOB, maxBasal = MAX_BASAL)
        val moments = generateSequence(from) { it + Duration.ofMinutes(5) }.takeWhile { it <= to }.toList()
        val workers = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        val started = System.nanoTime()
        val lines = runBlocking {
            moments.chunked((moments.size + workers - 1) / workers).map { chunk ->
                async {
                    Oref0.start().use { oref0 ->
                        chunk.mapNotNull { now ->
                            val inputs = history.inputsAt(now, settings) ?: return@mapNotNull null
                            line(now, inputs, oref0.suggest(inputs))
                        }
                    }
                }
            }.awaitAll().flatten()
        }
        out.parentFile?.mkdirs()
        out.writeText(lines.joinToString("\n", postfix = "\n"))
        val seconds = (System.nanoTime() - started) / 1e9
        println("Replayed ${lines.size} moments with $workers runtimes in %.0f s".format(seconds))
    }

    private fun line(now: Instant, inputs: Oref0Inputs, s: Oref0Suggestion): String {
        val o = JsonObject()
        o.addProperty("t", now.toEpochMilli())
        o.addProperty("smb", s.smbUnits)
        s.bg?.let { o.addProperty("bg", it) }
        s.eventualBg?.let { o.addProperty("eventualBg", it) }
        s.insulinReq?.let { o.addProperty("insulinReq", it) }
        s.iob?.let { o.addProperty("iob", it) }
        s.cob?.let { o.addProperty("cob", it) }
        s.informationalTempBasal?.let { o.addProperty("tempRate", it.unitsPerHour); o.addProperty("tempMinutes", it.minutes) }
        s.predictions.iob?.minOrNull()?.let { o.addProperty("minIobPred", it) }
        s.predictions.cob?.lastOrNull()?.let { o.addProperty("cobEnd", it) }
        s.predictions.uam?.lastOrNull()?.let { o.addProperty("uamEnd", it) }
        s.error?.let { o.addProperty("error", it) }
        o.addProperty("reason", s.reason)
        o.addProperty("readings", inputs.glucose.size)
        return Json.write(o)
    }

    private companion object {
        /** The app's Max on board until changed. */
        const val MAX_IOB = 10.0
        /** For oref0's informational temp basal only, and made up. */
        const val MAX_BASAL = 4.0
    }
}
