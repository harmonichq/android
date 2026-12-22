package com.harmonichq.android

import android.content.Context
import com.harmonichq.forecast.PumpForecast
import com.jwoglom.controlx2.db.historylog.HistoryLogItem
import com.jwoglom.controlx2.db.historylog.HistoryLogRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * The standing check on harmonic-forecast (docs/adr/adr-175-pump-forecast-model.md): for each cycle
 * of the pump's controller in its history, one JSON line in [file] with our forecasts beside the
 * pump's own. For viewing: nothing reads the file, and nothing may
 * calculate a dose from it. A suggested bolus comes from another run of the model, on the rules' inputs
 * (ForecastSuggestion, docs/adr/adr-177-forecast-suggestions.md). Now's chart draws the pump's own two
 * for its newest cycle, from the same records ([newest], #205).
 *
 * Each [update] runs the model again over the [LOOKBACK] records before the last cycle written, so
 * a restart is no different from any other time. The rules for a cycle's inputs are those of
 * docs/research/control-iq-forecast-model.
 */
class PumpForecastRecord(private val repo: HistoryLogRepo, private val pumpSid: Int, private val file: File) {
    private var lastWritten: Long? = null
    private var lastSkipped = -1L

    /** How many fetches have asked for each missing stretch in vain, by the record just above it. */
    private var inVain = mapOf<Long, Int>()

    /**
     * Writes a line for each cycle in the stored history newer than the last one written. Call it when
     * a fetch has asked the pump for every record missing from [askedFrom] up, and was not cut off.
     *
     * A record still missing may come with a later fetch, so no cycle above it is written until then.
     * It is taken as gone for good once it is older than the fetches ask for, or [ENOUGH_ASKS] of them
     * have asked in vain.
     */
    suspend fun update(askedFrom: Long) = withContext(Dispatchers.IO) {
        writing.withLock {
            val newest = repo.getLatestForType(pumpSid, CYCLE).first()?.seqId ?: return@withLock
            val written = lastWritten ?: readLastWritten().also { lastWritten = it }
            if (written != null && newest <= written) return@withLock
            val after = written ?: -1
            val from = (written ?: newest) - LOOKBACK
            val rows = settled(repo.getRange(pumpSid, from, Long.MAX_VALUE).first(), max(from, askedFrom), after, askedFrom)
            val runs = unbroken(rows)
            val lines = runs.flatMap { lines(it, ended = it !== runs.last(), after = after) }
            if (lines.isEmpty()) return@withLock
            file.parentFile?.mkdirs()
            lastWritten = null // should the write fail partway, the file says how far it got
            file.appendText(lines.joinToString("") { "$it\n" })
            lastWritten = lines.last().getLong("seq")
        }
    }

    /** [rows], which should start by [first], up to the first missing stretch above [after] that may still be filled. */
    private fun settled(rows: List<HistoryLogItem>, first: Long, after: Long, askedFrom: Long): List<HistoryLogItem> {
        var before = first - 1
        val above = rows.filter { row ->
            val missing = row.seqId > before + 1 && row.seqId > after && row.seqId > askedFrom
            before = row.seqId
            missing
        }.map { it.seqId }
        inVain = above.associateWith { (inVain[it] ?: 0) + 1 }
        val awaited = above.firstOrNull { inVain.getValue(it) < ENOUGH_ASKS } ?: return rows
        return rows.takeWhile { it.seqId < awaited }
    }

    /** This pump's last cycle in the file. A last line cut off mid-write is closed, and its cycle written again. */
    private fun readLastWritten(): Long? {
        if (!file.exists()) return null
        var last: Long? = null
        var cutOff = false
        RandomAccessFile(file, "r").use { f ->
            var size = TAIL_BYTES
            do { // from the end, further back only if another pump's lines fill it
                val start = max(0, f.length() - size)
                val tail = ByteArray((f.length() - start).toInt())
                f.seek(start)
                f.readFully(tail)
                val text = String(tail)
                cutOff = text.isNotEmpty() && !text.endsWith("\n")
                last = text.lines().asReversed().firstNotNullOfOrNull { line ->
                    runCatching { JSONObject(line) }.getOrNull()
                        ?.takeIf { it.optInt("pump", -1) == pumpSid && it.has("seq") }?.getLong("seq")
                }
                size *= 2
            } while (last == null && start > 0)
        }
        if (cutOff) file.appendText("\n")
        return last
    }

    /**
     * [rows] split where a record is missing or the pump's clock was set, back or ahead: the model
     * starts again at each. With a cycle every five minutes, no two records are [CLOCK_AHEAD_SEC] apart.
     */
    private fun unbroken(rows: List<HistoryLogItem>): List<List<HistoryLogItem>> {
        val runs = mutableListOf<MutableList<HistoryLogItem>>()
        rows.forEach { row ->
            val before = runs.lastOrNull()?.last()
            val passed = row.pumpTimeSec - (before?.pumpTimeSec ?: 0)
            if (before == null || row.seqId != before.seqId + 1 || passed <= -CYCLE_SEC || passed >= CLOCK_AHEAD_SEC) {
                runs += mutableListOf<HistoryLogItem>()
            }
            runs.last() += row
        }
        return runs
    }

    /**
     * The lines for the cycles in one unbroken run of records whose sequence number is above [after].
     * Unless the run has [ended], a cycle waits until every record written with it must be stored.
     */
    private fun lines(rows: List<HistoryLogItem>, ended: Boolean, after: Long): List<JSONObject> {
        val read = read(rows)
        read.skipped.filter { it > max(after, lastSkipped) }.forEach {
            lastSkipped = it
            Timber.w("PumpForecastRecord: cycle $it skipped: a record could not be read")
        }
        val (cycles, sensed, boluses, basals) = read

        val model = PumpForecast()
        val lines = mutableListOf<JSONObject>()
        val newSensed = ArrayDeque(sensed)
        val newBoluses = ArrayDeque(boluses)
        var lastSensorTime: Long? = null
        var lastAccepted: Double? = null
        var sinceRejected = Int.MAX_VALUE
        var from = (cycles.firstOrNull() ?: return lines).time - CYCLE_SEC

        for (cycle in cycles) {
            if (!ended && rows.last().pumpTimeSec < cycle.time + TOGETHER_SEC) break

            val byMinute = mutableMapOf<Long, Sensed>()
            while (newSensed.isNotEmpty() && newSensed.first().seq < cycle.seq) {
                val s = newSensed.removeFirst()
                if (lastSensorTime == null || s.sensorTime > lastSensorTime + 60) byMinute[s.sensorTime / 60] = s
            }
            val readings = byMinute.values.sortedBy { it.sensorTime }.mapNotNull { s ->
                val steps = lastSensorTime?.let { round((s.sensorTime - it) / 300.0).toInt() } ?: 1
                lastSensorTime = s.sensorTime
                if (s.accepted) lastAccepted = s.mgdl
                lastAccepted?.let { PumpForecast.Reading(it, s.accepted, steps.coerceIn(1, PumpForecast.MAX_STEPS)) }
            }
            if (readings.any { !it.accepted }) sinceRejected = 0 else if (sinceRejected < Int.MAX_VALUE) sinceRejected++

            var insulin = basals.indices.sumOf { i ->
                val until = basals.getOrNull(i + 1)?.time ?: cycle.time
                basals[i].aboveProfile * max(0, min(until, cycle.time) - max(basals[i].time, from)) / 3600.0
            }
            var carbs = 0.0
            while (newBoluses.isNotEmpty() && newBoluses.first().time <= cycle.time) {
                val bolus = newBoluses.removeFirst()
                insulin += bolus.units
                carbs += bolus.carbs
            }
            from = cycle.time

            val ours = model.cycle(readings, insulin, carbs)
            if (cycle.seq <= after) continue
            lines += JSONObject()
                .put("pump", pumpSid)
                .put("seq", cycle.seq)
                .put("pumpTimeSec", cycle.time)
                .put("in30", ours.in30)
                .put("in15", ours.in15)
                .put("pumpIn30", cycle.in30)
                .put("pumpIn15", cycle.in15 ?: JSONObject.NULL)
                .put("diff30", ours.in30 - cycle.in30)
                .put("diff15", cycle.in15?.let { ours.in15 - it } ?: JSONObject.NULL)
                .put("warmedUp", ours.warmedUp)
                .put("nearRejected", sinceRejected <= NEAR_REJECTED)
        }
        return lines
    }

    /** The pump's own two forecasts, mg/dL, from the reading the sensor took at [sensorTime], in seconds on the pump's clock. */
    internal class Pumps(val sensorTime: Long, val in15: Double, val in30: Double)

    companion object {
        fun file(context: Context) = File(context.filesDir, "harmonic-forecast/pump-forecast.jsonl")

        /** The records [newest] reads. */
        internal val PUMPS = arrayOf(CYCLE, FORECAST_15, ACCEPTED, REJECTED)

        /** Enough of [PUMPS] for the newest cycle's: each cycle has about three. */
        internal const val PUMPS_ITEMS = 12

        /**
         * The pump's forecasts for the newest cycle in [rows], for Now's chart (#205). Null unless both are
         * there and came from a reading of the cycle's own that the pump accepted.
         */
        internal fun newest(rows: List<HistoryLogItem>): Pumps? {
            val read = read(rows.sortedBy { it.seqId })
            val cycle = read.cycles.lastOrNull()?.takeIf { it.seq > (read.skipped.lastOrNull() ?: -1) } ?: return null
            val reading = read.sensed.filter { it.seq < cycle.seq }.maxByOrNull { it.sensorTime } ?: return null
            // One a whole cycle old was the last cycle's: this one had none.
            if (!reading.accepted || cycle.time - reading.sensorTime >= CYCLE_SEC) return null
            return Pumps(reading.sensorTime, cycle.in15 ?: return null, cycle.in30)
        }

        /** When the sensor took the reading in a [REJECTED] record, in seconds on the pump's clock; null when the record is cut short. */
        internal fun sensorTime(rejected: HistoryLogItem): Long? = rejected.takeIf { it.cargo.size >= RECORD_BYTES }?.int(SENSOR_TIME)

        private class Cycle(val seq: Long, val time: Long, val in30: Double, var in15: Double? = null)
        private class Sensed(val seq: Long, val sensorTime: Long, val mgdl: Double, val accepted: Boolean)
        private class Bolus(val time: Long, val units: Double, val carbs: Double)

        /** The basal rate from [time] until the next change, less the profile's, in units per hour. */
        private class Basal(val time: Long, val aboveProfile: Double)

        /** What [rows] hold, and the cycles [skipped] for a record that could not be read. */
        private data class Read(
            val cycles: List<Cycle>, val sensed: List<Sensed>, val boluses: List<Bolus>, val basals: List<Basal>, val skipped: List<Long>,
        )

        /** The one reader of the pump's records of its cycles: [rows] in the pump's order. */
        private fun read(rows: List<HistoryLogItem>): Read {
            val cycles = mutableListOf<Cycle>()
            val sensed = mutableListOf<Sensed>()
            val boluses = mutableListOf<Bolus>()
            val basals = mutableListOf<Basal>()
            val skipped = mutableListOf<Long>()
            val carbsAsked = mutableMapOf<Int, Int>() // by bolus ID
            var early15: Pair<Long, Double>? = null // a 15-minute forecast recorded before its cycle
            var malformed = false // a record since the last cycle could not be read

            for (row in rows) {
                if (row.typeId !in READ) continue
                if (!row.readable()) {
                    malformed = true
                    if (row.typeId != CYCLE) continue
                }
                val time = row.pumpTimeSec
                when (row.typeId) {
                    CYCLE -> {
                        // Left out, a cycle's readings and basal go to the next one.
                        if (!malformed) {
                            cycles += Cycle(row.seqId, time, row.short(4) / 100.0, early15?.takeIf { abs(it.first - time) < TOGETHER_SEC }?.second)
                            early15 = null
                        } else {
                            skipped += row.seqId
                        }
                        malformed = false
                    }
                    FORECAST_15 -> {
                        val in15 = row.short(4) / 100.0
                        val cycle = cycles.lastOrNull()?.takeIf { abs(it.time - time) < TOGETHER_SEC && it.in15 == null }
                        if (cycle != null) cycle.in15 = in15 else early15 = time to in15
                    }
                    ACCEPTED, REJECTED ->
                        sensed += Sensed(row.seqId, row.int(SENSOR_TIME), row.short(6).toDouble(), row.typeId == ACCEPTED)
                    BASAL -> basals += Basal(time, (row.short(4) - row.short(6)) / 1000.0)
                    BOLUS_REQUEST -> carbsAsked[row.short(0)] = row.short(4)
                    BOLUS_COMPLETED -> {
                        val delivered = row.float(8).toDouble()
                        val requested = row.float(12).toDouble()
                        val share = if (requested > 0) delivered / requested else 0.0
                        boluses += Bolus(time, delivered, (carbsAsked[row.short(2)] ?: 0) * share)
                    }
                }
            }
            return Read(cycles, sensed, boluses, basals, skipped)
        }

        /** Whether the record is whole, with numbers for a bolus's units: a NaN would stay in the model for good. */
        private fun HistoryLogItem.readable() = cargo.size >= RECORD_BYTES &&
            (typeId != BOLUS_COMPLETED || (float(8).isFinite() && float(12).isFinite()))

        // Little-endian fields, by their place after the record's header.
        private fun HistoryLogItem.short(at: Int) = body().getShort(HEADER_BYTES + at).toInt() and 0xFFFF
        private fun HistoryLogItem.float(at: Int) = body().getFloat(HEADER_BYTES + at)

        private fun HistoryLogItem.body() = ByteBuffer.wrap(cargo).order(ByteOrder.LITTLE_ENDIAN)
        private fun HistoryLogItem.int(at: Int) = body().getInt(HEADER_BYTES + at).toLong() and 0xFFFFFFFFL

        /** One writer at a time: a reconnect makes a new record while the last one may still be writing. */
        private val writing = Mutex()

        /** About a day and a half of the pump's records, some 400 cycles: well over the model's warm-up. */
        private const val LOOKBACK = 5000L

        private const val CYCLE = 227
        private const val FORECAST_15 = 327
        private const val ACCEPTED = 399

        /** A reading the pump rejected. */
        internal const val REJECTED = 428
        private const val BASAL = 279
        private const val BOLUS_COMPLETED = 20
        private const val BOLUS_REQUEST = 64
        private val READ = setOf(CYCLE, FORECAST_15, ACCEPTED, REJECTED, BASAL, BOLUS_COMPLETED, BOLUS_REQUEST)

        private const val HEADER_BYTES = 10
        private const val RECORD_BYTES = 26

        /** Where a reading's record holds the sensor's time. */
        private const val SENSOR_TIME = 8

        private const val CYCLE_SEC = 300L
        private const val CLOCK_AHEAD_SEC = 2 * CYCLE_SEC

        /** Fetches come every five minutes while the pump is connected, and seconds apart when Now or the watch asks too. Each has waited for its own answers. */
        private const val ENOUGH_ASKS = 3

        /** Some 250 lines. */
        private const val TAIL_BYTES = 64 * 1024L

        /** A cycle's two forecasts are recorded less than this many seconds apart. */
        private const val TOGETHER_SEC = 5

        /** The model is least close in the cycle with a rejected reading and this many after it. */
        private const val NEAR_REJECTED = 3
    }
}
