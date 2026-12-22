package com.harmonichq.oref

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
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
import java.time.format.DateTimeFormatter

/**
 * oref0's answer and [ForecastSuggestion]'s over a store's history, side by side, for scoring against
 * the readings that followed. Both are asked just after each reading in the store, open loop, one JSON
 * line per reading: oref0's four forecast lines whole and its amount, and the rule's amount, or why
 * there is none. It runs only when given a store, with [Oref0ReplayTest]'s settings and properties:
 *
 *   ./gradlew :harmonic-oref:test --tests '*ForecastReplayTest' \
 *     -Pharmonic.orefReplayStore=<copy of harmonic.sqlite> -Pharmonic.orefReplayOut=<file.jsonl> \
 *     -Pharmonic.orefReplayZone=<pump's zone> -Pharmonic.orefReplayFrom=2026-11-01T00:00 [-Pharmonic.orefReplayTo=...]
 *
 * The store is opened read-only. It dosed nothing and reads no pump.
 */
class ForecastReplayTest {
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
        val storeTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        fun text(i: Instant) = LocalDateTime.ofInstant(i, zone).format(storeTime)
        val readings = store.rows(
            "select t from cgm_readings where t >= ? and t <= ? and bg is not null order by t", listOf(text(from), text(to)),
        ).map { LocalDateTime.parse(it[0] as String, storeTime).atZone(zone).toInstant() }
        db.close()

        val settings = Oref0Settings(maxIob = 10.0, maxBasal = 5.3)
        val workers = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        val lines = runBlocking {
            readings.chunked((readings.size + workers - 1) / workers).map { chunk ->
                async {
                    Oref0.start().use { oref0 ->
                        chunk.mapNotNull { reading ->
                            val now = reading + AFTER_READING
                            val inputs = history.inputsAt(now, settings) ?: return@mapNotNull null
                            val theirs = oref0.suggest(inputs)
                            line(reading, theirs, ForecastSuggestion.at(inputs, theirs))
                        }
                    }
                }
            }.awaitAll().flatten()
        }
        out.parentFile?.mkdirs()
        out.writeText(lines.joinToString("\n", postfix = "\n"))
        println("Replayed ${lines.size} readings")
    }

    private fun line(reading: Instant, s: Oref0Suggestion, rule: ForecastAnswer): String {
        val o = JsonObject()
        o.addProperty("t", reading.epochSecond)
        s.bg?.let { o.addProperty("bg", it) }
        s.eventualBg?.let { o.addProperty("eventualBg", it) }
        s.iob?.let { o.addProperty("iobUnits", it) }
        s.cob?.let { o.addProperty("cobGrams", it) }
        s.predictions.iob?.let { o.add("iob", Json.array(it.map(::JsonPrimitive))) }
        s.predictions.zeroTemp?.let { o.add("zt", Json.array(it.map(::JsonPrimitive))) }
        s.predictions.cob?.let { o.add("cob", Json.array(it.map(::JsonPrimitive))) }
        s.predictions.uam?.let { o.add("uam", Json.array(it.map(::JsonPrimitive))) }
        o.addProperty("smbUnits", s.smbUnits)
        s.insulinReq?.let { o.addProperty("insulinReq", it) }
        s.carbsReq?.let { o.addProperty("carbsReq", it.grams) }
        o.addProperty("reason", s.reason)
        s.error?.let { o.addProperty("error", it) }
        when (rule) {
            is ForecastAnswer.Amount -> {
                o.addProperty("ruleHundredths", rule.hundredths)
                o.addProperty("ruleLowest", rule.figures.lowest)
                o.addProperty("ruleStillNeeded", rule.figures.stillNeeded)
                o.addProperty("ruleBolusInsulinActing", rule.figures.bolusInsulinActing)
            }
            is ForecastAnswer.None -> o.addProperty("ruleStop", rule.stop.name)
            is ForecastAnswer.NoAnswer -> {
                o.addProperty("ruleNoAnswer", rule.cause.name)
                rule.error?.let { o.addProperty("ruleError", it.toString()) }
            }
        }
        return Json.write(o)
    }

    private companion object {
        /** oref0 is asked this long after each reading, as the phone asks on its arrival. */
        val AFTER_READING: Duration = Duration.ofSeconds(10)
    }
}
