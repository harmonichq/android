package com.harmonichq.suggestions

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.TreeMap

/**
 * [CarbsRequired]'s and [ForecastSuggestion]'s answers over a store's history, for scoring against the readings that followed.
 * They are asked just after each reading in the store, open loop, one JSON line per reading: the grams
 * needed (`cGrams`, 0 for none), the carbs on board, and the bolus and its figures, or why there is none. The pump's On board is its latest figure in the store, and is not known when that is over
 * [ON_BOARD_GOOD_FOR] old, which most are: such a reading has Carbs needed and no bolus. It runs only when given a store, so the normal build never reads real data:
 *
 *   ./gradlew :harmonic-suggestions:test --tests '*ForecastReplayTest' \
 *     -Pharmonic.replayStore=<copy of harmonic.sqlite> -Pharmonic.replayOut=<file.jsonl> \
 *     -Pharmonic.replayZone=<pump's zone> -Pharmonic.replayFrom=2026-11-01T00:00 [-Pharmonic.replayTo=...]
 *
 * The store is opened read-only. It dosed nothing and reads no pump.
 */
class ForecastReplayTest {
    @Test
    fun replay() {
        val storePath = System.getProperty("harmonic.replayStore")
        assumeTrue("No store given", storePath != null)
        val out = File(System.getProperty("harmonic.replayOut")!!)
        val zone = ZoneId.of(System.getProperty("harmonic.replayZone") ?: ZoneId.systemDefault().id)
        check(zone == ZoneId.systemDefault()) { "the profile is read on the process's zone; run with -Pharmonic.replayZone=$zone" }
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
        fun bound(name: String, default: String) =
            LocalDateTime.parse(System.getProperty(name) ?: default).atZone(zone).toInstant()
        val from = bound("harmonic.replayFrom", "2026-07-04T00:00")
        val to = bound("harmonic.replayTo", LocalDateTime.now(zone).withSecond(0).withNano(0).toString())
        val history = SuggestionHistory.read(store, zone, from, to)
        val storeTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        fun text(i: Instant) = LocalDateTime.ofInstant(i, zone).format(storeTime)
        val readings = store.rows(
            "select t from cgm_readings where t >= ? and t <= ? and bg is not null order by t", listOf(text(from), text(to)),
        ).map { LocalDateTime.parse(it[0] as String, storeTime).atZone(zone).toInstant() }
        val onBoard = TreeMap(
            store.rows("select t, iob from iob_events where event_id = '81' and iob is not null and t >= ? and t <= ?", listOf(text(from - ON_BOARD_GOOD_FOR), text(to)))
                .associate { LocalDateTime.parse(it[0] as String, storeTime).atZone(zone).toInstant() to (it[1] as Number).toDouble() },
        )
        db.close()

        val settings = SuggestionLimits(maxOnBoard = 10.0) // The app's Max on board and Largest until changed.
        val lines = readings.mapNotNull { reading ->
            val inputs = history.inputsAt(reading + AFTER_READING, settings) ?: return@mapNotNull null
            val pumps = onBoard.floorEntry(inputs.now)?.takeIf { it.key >= inputs.now - ON_BOARD_GOOD_FOR }?.value
            val carbs = CarbsRequired.at(inputs)
            line(reading, pumps, carbs, ForecastSuggestion.at(inputs, pumps, carbs is CarbsAnswer.Needed))
        }
        out.parentFile?.mkdirs()
        out.writeText(lines.joinToString("\n", postfix = "\n"))
        println("Replayed ${lines.size} readings")
    }

    private fun line(reading: Instant, onBoard: Double?, carbs: CarbsAnswer, rule: ForecastAnswer): String {
        val o = JsonObject()
        o.addProperty("t", reading.epochSecond)
        onBoard?.let { o.addProperty("onBoard", it) }
        when (carbs) {
            is CarbsAnswer.Needed -> {
                o.addProperty("cGrams", carbs.grams)
                o.addProperty("lowInMinutes", carbs.lowInMinutes)
                o.addProperty("carbsOnBoard", carbs.carbsOnBoard)
            }
            is CarbsAnswer.None -> {
                o.addProperty("cGrams", 0)
                o.addProperty("carbsOnBoard", carbs.carbsOnBoard)
            }
            is CarbsAnswer.NoAnswer -> {}
        }
        val figures = when (rule) {
            is ForecastAnswer.Amount -> rule.figures.also { o.addProperty("hundredths", rule.hundredths) }
            is ForecastAnswer.None -> rule.figures.also { o.addProperty("stop", rule.stop.name) }
            is ForecastAnswer.NoAnswer -> {
                o.addProperty("noAnswer", rule.cause.name)
                rule.error?.let { o.addProperty("error", it.toString()) }
                null
            }
        }
        figures?.let { f ->
            o.addProperty("lowest", f.lowest)
            o.addProperty("stillNeeded", f.stillNeeded)
            o.addProperty("bolusInsulinActing", f.bolusInsulinActing)
            o.addProperty("bloodSugar", f.bloodSugar)
            o.addProperty("target", f.target)
            o.addProperty("correctionFactor", f.correctionFactor)
            o.addProperty("atMaxOnBoard", f.atMaxOnBoard)
            o.addProperty("bolusWait", f.bolusWait)
            o.add("line", JsonArray().also { a -> f.line.forEach { a.add(JsonPrimitive(it)) } })
        }
        return o.toString()
    }

    private companion object {
        /** The rule is asked this long after each reading, as the phone asks on its arrival. */
        val AFTER_READING: Duration = Duration.ofSeconds(10)

        /** The pump writes its On board to its history every 5 to 10 minutes. */
        val ON_BOARD_GOOD_FOR: Duration = Duration.ofMinutes(10)
    }
}
