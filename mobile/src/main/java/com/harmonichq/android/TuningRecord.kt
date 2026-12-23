package com.harmonichq.android

import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.util.UUID

// The words of docs/adr/adr-228-measured-correction-factor.md. The names of these are written to the
// record's file: add to them, and never rename one.

enum class RoundKind { CARB_RISE_TEST, OVERNIGHT_BASAL, OVERNIGHT_CORRECTION, CARB_RATIO }

/**
 * What ended a round: something the wearer did, or [FINISHED], when it ran its full course. An automatic bolus also says that
 * Control-IQ was on. Rescue carbs are those logged in answer to Day's low prompt.
 */
enum class EndedBy { BOLUS, AUTOMATIC_BOLUS, CARBS, RESCUE_CARBS, CONTROL_IQ_ON, WEARER, FINISHED }

/**
 * Why a round does not count. For [ENDED_TOO_SOON], [Ending.by] says what ended it; for [HISTORY_MISSING], the pump did not give all of its records, or never said that a bolus was over. [OTHER_CARBS] is the wearer's own word at the end. [NO_CARB_RATIO] is a rise with no carb ratio to make a correction factor of. [NOT_LEVEL] and [NO_READING] are a round that finished with glucose still moving, or with too few readings to tell.
 *
 * The rest are of an overnight round or a carb ratio's. [TEMPORARY_BASAL] and [BASAL_STOPPED] are the pump giving another basal than the one measured,
 * at any time since Start. [NOT_STEADY] is glucose that went up and down with no one direction or, for a carb ratio, that was moving as he bolused.
 * [NO_CORRECTION_FACTOR] is a drift, or a change, with nothing to make a rate or units of. [BOLUS_CANCELED] and [BOLUS_EXTENDED] are of a round's own bolus: not all of it was given, or not all at once. [PRE_BOLUS] is one he sent since Start.
 * [BASAL_CHANGED] and [SMALL_DROP] are an overnight correction's: the basal programmed was another than the Test nights measured, or glucose fell too little for the insulin to be the one thing at work.
 */
enum class SpoiledBy {
    ENDED_TOO_SOON, CONTROL_IQ_UNCONFIRMED, HISTORY_MISSING, CARBS_NOT_LOGGED, OTHER_CARBS, NOT_LEVEL, NO_READING, NO_CARB_RATIO,
    TEMPORARY_BASAL, BASAL_STOPPED, NOT_STEADY, NO_CORRECTION_FACTOR, BOLUS_CANCELED, BOLUS_EXTENDED, PRE_BOLUS, BASAL_CHANGED, SMALL_DROP,
}

/** The names [OvernightCorrectionRound] has for its reasons (#225), until it uses [SpoiledBy]'s: each is kept, and read, as that. */
enum class NightSpoiledBy { TEMPORARY_BASAL, BASAL_STOPPED, NOT_STEADY, NO_CORRECTION_FACTOR, BOLUS_CANCELED, BOLUS_EXTENDED, PRE_BOLUS, BASAL_CHANGED, SMALL_DROP }

enum class TuningSetting { OVERNIGHT_BASAL, CARB_RATIO, CORRECTION_FACTOR }

enum class ReadingSource { CARB_RISE_TEST, RESCUE_CARBS, FOLLOW_UP_CORRECTION, OVERNIGHT_BASAL_ROUND, OVERNIGHT_CORRECTION_ROUND, CARB_RATIO_ROUND }

enum class ReadingUnit { MGDL_PER_UNIT, MGDL_PER_GRAM, GRAMS_PER_UNIT, MGDL_PER_HOUR }

sealed interface Verdict {
    data object Counted : Verdict
    data class Spoiled(val by: SpoiledBy) : Verdict

    companion object {
        /** As [NightSpoiledBy] says. */
        @Suppress("FunctionName") fun NightSpoiled(by: NightSpoiledBy) = Spoiled(SpoiledBy.valueOf(by.name))
    }
}

data class Ending(val by: EndedBy, val at: Instant)

/** Carbs the round itself asked for, as entry [entry] of the carb log. */
data class OwnCarbs(val entry: Long, val at: Instant, val grams: Double)

/** Part of a round. Where [from] equals [until], how long it was is not known: it is never none. */
data class Stretch(val from: Instant, val until: Instant)

data class Round(
    val id: String,
    val kind: RoundKind,
    val startedAt: Instant,
    val ownCarbs: List<OwnCarbs> = emptyList(),
    /** The first thing known to have ended it; null while it runs. An earlier one can still replace it until the round is [settled]. */
    val ending: Ending? = null,
    /** When nobody can say that Control-IQ was off: [ControlIqWatch]'s gaps in the round. Null until the round is [settled]. */
    val unconfirmed: List<Stretch>? = null,
    /** When the pump may have given a bolus that nobody knows of, because it failed to give the phone its records or never said that a bolus was over. Known once the round is [settled]. */
    val missing: List<Stretch> = emptyList(),
    val verdict: Verdict? = null,
    /** When the pump first said that Control-IQ is on, once the round had ended; null until then, also while that is not known. */
    val controlIqBackOn: Instant? = null,
    /** A bolus or carbs from here on end it too: before [startedAt] when he was told so while the round still waited for Control-IQ to go off. */
    val since: Instant = startedAt,
    /** The round's own bolus, by the pump's number for it: it began at [startedAt], or before it for an overnight correction. Null for a kind that has none. */
    val bolus: Int? = null,
    /** The carbs it asked him to eat with that. */
    val grams: Int? = null,
) {
    /** Whether it has ended and all of the pump's records up to then have been looked at, so that it can be judged. */
    val settled get() = unconfirmed != null

    /** Whether it has ended but waits for the pump's records before it can be judged: some minutes, or until the pump is back. */
    val settling get() = ending != null && !settled
}

/** The basal [rate] programmed, U/h, from [minute] of the day on, by the pump's clock. */
data class BasalFrom(val minute: Int, val rate: Double)

/** One result toward [setting], from [roundId] or from everyday life. [counted] is false once it was marked so. */
data class Reading(
    val source: ReadingSource,
    val setting: TuningSetting,
    val value: Double,
    val unit: ReadingUnit,
    val weight: Double,
    val at: Instant,
    val roundId: String? = null,
    val counted: Boolean = true,
    /** The carb ratio the pump had programmed when it was taken, in grams per unit; null when that is not known. */
    val carbRatio: Double? = null,
    /** How long it was measured for. */
    val hours: Double? = null,
    /** The basal programmed over the hours it was taken in, one for each change; empty when it is not of basal. */
    val basal: List<BasalFrom> = emptyList(),
    /** The mean of [basal] over those hours, U/h. */
    val basalRate: Double? = null,
    /** The correction factor known when it was taken, mg/dL per unit. */
    val correctionFactor: Double? = null,
    /** The carbs it was measured with, and the units given for them. */
    val grams: Double? = null,
    val units: Double? = null,
    /** Glucose as it began and as it ended, mg/dL. */
    val from: Double? = null,
    val to: Double? = null,
    /** How much of the difference the round counted, mg/dL: a rise there was before is not in it. */
    val change: Double? = null,
    val id: String = UUID.randomUUID().toString(),
)

/** Every round and every reading, oldest first. */
data class TuningRecord(val rounds: List<Round> = emptyList(), val readings: List<Reading> = emptyList()) {
    val running: Round? get() = rounds.lastOrNull { it.ending == null }

    fun readings(setting: TuningSetting? = null, source: ReadingSource? = null): List<Reading> =
        readings.filter { (setting == null || it.setting == setting) && (source == null || it.source == source) }
}

/**
 * [TuningRecord]'s file: one JSON line for each thing that happened, only ever added to. What it holds
 * is what the lines come to in order. A line that cannot be read counts for nothing.
 */
internal class TuningFile(private val file: File) {
    fun read(): TuningRecord = if (!file.exists()) TuningRecord() else file.readLines().foldIndexed(TuningRecord()) { i, record, line ->
        runCatching { record.with(JSONObject(line)) }.onFailure { Timber.w(it, "TuningFile: line %d skipped", i + 1) }.getOrDefault(record)
    }

    /** [record] with [line], once that is on the disk. */
    fun append(record: TuningRecord, line: JSONObject): TuningRecord {
        val next = record.with(line)
        file.parentFile?.mkdirs()
        // A last line cut off mid-write is closed, so this one stands alone.
        val cutOff = file.exists() && !file.readText().endsWith("\n")
        FileOutputStream(file, true).use { it.write(((if (cutOff) "\n" else "") + line + "\n").toByteArray()); it.fd.sync() }
        return next
    }

    private fun TuningRecord.with(o: JSONObject): TuningRecord {
        val id = o.getString("id")
        fun round(change: (Round) -> Round) = copy(rounds = rounds.map { if (it.id == id) change(it) else it })
        return when (o.getString("kind")) {
            STARTED -> copy(rounds = rounds + o.time("t").let { at ->
                Round(id, RoundKind.valueOf(o.getString("round")), at, since = if (o.has("since")) o.time("since") else at,
                    bolus = if (o.has("bolus")) o.getInt("bolus") else null, grams = if (o.has("grams")) o.getInt("grams") else null)
            })
            ATE -> OwnCarbs(o.getLong("entry"), o.time("t"), o.getDouble("grams")).let { ate -> round { it.copy(ownCarbs = it.ownCarbs + ate) } }
            NOT_EATEN -> o.getLong("entry").let { entry -> round { it.copy(ownCarbs = it.ownCarbs.filter { c -> c.entry != entry }) } }
            ENDED -> Ending(EndedBy.valueOf(o.getString("by")), o.time("t")).let { ending -> round { it.copy(ending = ending) } }
            SETTLED -> {
                // Its end could not be read: it ends and settles again.
                check(rounds.any { it.id == id && it.ending != null }) { "settled before it ended" }
                fun stretches(name: String) = o.getJSONArray(name).objects().map { Stretch(it.time("from"), it.time("until")) }
                round { it.copy(unconfirmed = stretches("unconfirmed"), missing = stretches("missing")) }
            }
            BACK_ON -> round { it.copy(controlIqBackOn = o.time("t")) }
            JUDGED -> {
                val verdict = spoiled(o) ?: Verdict.Counted
                val found = o.getJSONArray("readings").objects().map { reading(it) }
                round { it.copy(verdict = verdict) }.copy(readings = readings + found)
            }
            READING -> copy(readings = readings + reading(o))
            NOT_COUNTED -> copy(readings = readings.map { if (it.id == id) it.copy(counted = false) else it })
            else -> error("no such kind of line")
        }
    }

    companion object {
        private const val STARTED = "started"
        private const val ATE = "ate"
        private const val NOT_EATEN = "notEaten"
        private const val ENDED = "ended"
        private const val SETTLED = "settled"
        private const val BACK_ON = "backOn"
        private const val JUDGED = "judged"
        private const val READING = "reading"
        private const val NOT_COUNTED = "notCounted"

        fun started(id: String, kind: RoundKind, at: Instant, since: Instant = at, bolus: Int? = null, grams: Int? = null) = line(STARTED, id).put("round", kind.name).put("t", at.toEpochMilli())
            .putOpt("since", since.toEpochMilli().takeIf { since != at }).putOpt("bolus", bolus).putOpt("grams", grams)
        fun ate(id: String, c: OwnCarbs) = line(ATE, id).put("entry", c.entry).put("t", c.at.toEpochMilli()).put("grams", c.grams)
        /** Entry [entry] was taken out of the carb log again. */
        fun notEaten(id: String, entry: Long) = line(NOT_EATEN, id).put("entry", entry)
        fun ended(id: String, e: Ending) = line(ENDED, id).put("by", e.by.name).put("t", e.at.toEpochMilli())
        fun settled(id: String, unconfirmed: List<Stretch>, missing: List<Stretch>): JSONObject {
            fun lines(all: List<Stretch>) = JSONArray(all.map { JSONObject().put("from", it.from.toEpochMilli()).put("until", it.until.toEpochMilli()) })
            return line(SETTLED, id).put("unconfirmed", lines(unconfirmed)).put("missing", lines(missing))
        }
        fun backOn(id: String, at: Instant) = line(BACK_ON, id).put("t", at.toEpochMilli())

        /** The verdict and its readings are one line, so neither is ever there without the other. */
        fun judged(id: String, at: Instant, verdict: Verdict, readings: List<Reading>) = line(JUDGED, id).put("t", at.toEpochMilli())
            .putOpt("spoiledBy", (verdict as? Verdict.Spoiled)?.by?.name).put("readings", JSONArray(readings.map(::reading)))

        /** The verdict in [o] when it is a spoiled one. Some reasons were once written under a name of their own. */
        fun spoiled(o: JSONObject): Verdict.Spoiled? =
            listOf("spoiledBy", "nightSpoiledBy").firstOrNull(o::has)?.let { Verdict.Spoiled(SpoiledBy.valueOf(o.getString(it))) }

        fun reading(r: Reading) = line(READING, r.id).put("source", r.source.name).put("setting", r.setting.name).put("value", r.value)
            .put("unit", r.unit.name).put("weight", r.weight).put("t", r.at.toEpochMilli()).putOpt("roundId", r.roundId).put("counted", r.counted)
            .putOpt("carbRatio", r.carbRatio).putOpt("hours", r.hours).putOpt("basalRate", r.basalRate).putOpt("correctionFactor", r.correctionFactor)
            .putOpt("grams", r.grams).putOpt("units", r.units).putOpt("from", r.from).putOpt("to", r.to).putOpt("change", r.change)
            .putOpt("basal", r.basal.takeIf { it.isNotEmpty() }?.let { all -> JSONArray(all.map { JSONObject().put("minute", it.minute).put("rate", it.rate) }) })

        /** What [reading] made of a reading. */
        fun reading(o: JSONObject): Reading {
            fun number(name: String) = if (o.has(name)) o.getDouble(name) else null
            return Reading(
                ReadingSource.valueOf(o.getString("source")), TuningSetting.valueOf(o.getString("setting")), o.getDouble("value"),
                ReadingUnit.valueOf(o.getString("unit")), o.getDouble("weight"), o.time("t"),
                roundId = if (o.has("roundId")) o.getString("roundId") else null, counted = o.getBoolean("counted"), carbRatio = number("carbRatio"), hours = number("hours"),
                basal = o.optJSONArray("basal")?.objects().orEmpty().map { BasalFrom(it.getInt("minute"), it.getDouble("rate")) },
                basalRate = number("basalRate"), correctionFactor = number("correctionFactor"),
                grams = number("grams"), units = number("units"), from = number("from"), to = number("to"), change = number("change"), id = o.getString("id"),
            )
        }

        fun notCounted(id: String, at: Instant) = line(NOT_COUNTED, id).put("t", at.toEpochMilli())

        private fun line(kind: String, id: String) = JSONObject().put("kind", kind).put("id", id)
        private fun JSONObject.time(name: String) = Instant.ofEpochMilli(getLong(name))
        private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)
    }
}
