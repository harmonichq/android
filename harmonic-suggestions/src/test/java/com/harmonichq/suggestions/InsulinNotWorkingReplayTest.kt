package com.harmonichq.suggestions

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
 * [InsulinNotWorking] over a store's history, for a range of limits: one line of tab-separated values for each warning, with its limits,
 * start, end and what ended it. One warning lasts until a reading of 180 or under ("came down") or a refill ("new site"), whichever is first. It
 * runs only when given a store, as [ForecastReplayTest] does and with the same properties:
 *
 *   ./gradlew :harmonic-suggestions:test --tests '*InsulinNotWorkingReplayTest' \
 *     -Pharmonic.replayStore=<copy of harmonic.sqlite> -Pharmonic.replayOut=<file.tsv> -Pharmonic.replayZone=<pump's zone>
 *
 * What it writes is Connor's and stays on his Mac. The store does not say which readings the pump rejected, so none counts as rejected.
 */
class InsulinNotWorkingReplayTest {
    @Test
    fun replay() {
        val storePath = System.getProperty("harmonic.replayStore")
        assumeTrue("No store given", storePath != null)
        val zone = ZoneId.systemDefault()
        val db = DriverManager.getConnection("jdbc:sqlite:file:$storePath?mode=ro&immutable=1")
        val store = SuggestionHistory.Store { sql, args ->
            db.prepareStatement(sql).use { st ->
                args.forEachIndexed { i, a -> st.setString(i + 1, a) }
                st.executeQuery().use { rs ->
                    val n = rs.metaData.columnCount
                    buildList { while (rs.next()) add((1..n).map { rs.getObject(it) }) }
                }
            }
        }
        val storeTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        fun instant(v: Any?) = LocalDateTime.parse(v as String, storeTime).atZone(zone).toInstant()
        val from = LocalDateTime.parse(System.getProperty("harmonic.replayFrom") ?: "2026-07-04T12:00").atZone(zone).toInstant()
        val to = System.getProperty("harmonic.replayTo")?.let { LocalDateTime.parse(it).atZone(zone).toInstant() } ?: Instant.now()
        val history = SuggestionHistory.read(store, zone, from, to)
        val readings = store.rows("select t from cgm_readings where bg is not null order by t", emptyList()).map { instant(it[0]) }.filter { it in from..to }
        val refills = store.rows("select t from pump_events where event_type = 'Site/Cartridge Change' order by t", emptyList()).map { instant(it[0]) }
        // The store gives a stop no length. Its basal rows do: the pump writes one every five minutes of it.
        val stops = store.rows("select t, duration_mins from basal_events where delivery_type in ('manual suspension', 'algorithmDelivery (control-iq suspension)')", emptyList())
            .map { Interruption(instant(it[0]), instant(it[0]) + Duration.ofSeconds(((it[1] as Number?)?.toDouble() ?: 0.0).times(60).toLong())) }
        val interrupted = stops + refills.map { Interruption(it) }
        db.close()

        val lines = ArrayList<String>()
        val open = HashMap<NotWorkingLimits, Warning>()
        for (reading in readings) {
            val inputs = history.inputsAt(reading, SuggestionLimits(10.0)) ?: continue
            val near = interrupted.filter { it.until > reading - Duration.ofHours(4) && it.from <= reading }
            val mgdl = inputs.glucose.last().mgdl
            for (limits in LIMITS) {
                open[limits]?.let { warning ->
                    val newSite = refills.any { it > warning.start && it <= reading }
                    if (newSite || mgdl <= NotWorkingLimits.HIGH) {
                        lines += line(limits, warning, reading, if (newSite) "new site" else "came down", zone)
                        open.remove(limits)
                    }
                }
                if (limits !in open) InsulinNotWorking.at(inputs, limits, near)?.let { open[limits] = Warning(reading, it) }
            }
        }
        open.forEach { (limits, warning) -> lines += line(limits, warning, readings.last(), "still high", zone) }
        File(System.getProperty("harmonic.replayOut")!!).writeText(lines.joinToString("\n", postfix = "\n"))
        println("Replayed ${readings.size} readings")
    }

    private class Warning(val start: Instant, val falls: Falls)

    private fun line(limits: NotWorkingLimits, warning: Warning, end: Instant, ended: String, zone: ZoneId) = listOf(
        limits.highFor.toHours(), limits.fallExpected, limits.shareSeen, limits.noCarbsFor.toHours(),
        LocalDateTime.ofInstant(warning.start, zone), LocalDateTime.ofInstant(end, zone), ended, warning.falls.expected, warning.falls.seen,
    ).joinToString("\t")

    private companion object {
        val LIMITS = listOf(2L, 3L).flatMap { high -> listOf(40.0, 60.0, 80.0).flatMap { fall -> listOf(0.1, 0.25, 0.5).flatMap { share -> listOf(3L, 4L, 5L).map { carbs ->
            NotWorkingLimits(Duration.ofHours(high), fall, share, Duration.ofHours(carbs))
        } } } }
    }
}
