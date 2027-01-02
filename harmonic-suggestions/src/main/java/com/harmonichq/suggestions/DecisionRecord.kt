package com.harmonichq.suggestions

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.abs

/**
 * What was decided at one reading, offered or not, with all it was decided from
 * (docs/adr/adr-386-decision-record.md). Its parts are kept as they were, so that [DecisionRecord.replay] can work it out again.
 *
 * When something threw before there was an answer, only [error] says so: there is no [moment], and nothing from it.
 */
data class Decision(
    /** When it was decided ([Moment.now]), or something threw. */
    val at: Instant,
    /** When the reading that set it off was taken. The newest by then, which the answer is from, is in [worked]. */
    val reading: Instant,
    val trigger: Trigger,
    /** The commit the app was built from: under another, the rules can differ. */
    val commit: String,
    /** The phone's zone: the profile's times of day are read in it. */
    val zone: String,
    /** As [Suggestions.read] was given it. Its count of boluses started means nothing outside that run of the app: [worked] has what came of it. */
    val moment: Moment? = null,
    /** When the pump was asked, for this reading; null when it was not connected. */
    val pumpAsked: Instant? = null,
    /** The pump's last On board. One from before [pumpAsked], or with none, was not used: the [moment] then has none. Null when it has given none since the app started. */
    val lastOnBoard: OnBoard? = null,
    /** The Boluses switch, and whether a tuning round had suggested boluses paused: [Moment.boluses] is both in one. */
    val bolusesOn: Boolean = false,
    val tuningRound: Boolean = false,
    val worked: WorkedOut? = null,
    /** The suggestion that came of it, null with none. */
    val suggestion: Offer? = null,
    /** Carbs needed, the same. */
    val carbsNeeded: Offer? = null,
    val error: String? = null,
    /**
     * Of this format. A new one is needed when a line of before no longer reads as it was meant: a field it lacks reads as null, zero or false, whatever its default is.
     * Version 2 has what was muted (#377), where version 1 had Control-IQ's Sleep.
     */
    val version: Int = 2,
) {
    enum class Trigger {
        NEW_READING,
        /** The pump turned out to have rejected the reading, so it was worked out again. */
        READING_REJECTED,
    }

    /** What the pump gave, in units, and when it answered. */
    data class OnBoard(val units: Double, val at: Instant)

    /** What was offered, under the ids that the record of offers has it under (`runs.jsonl`), as it stood then. */
    data class Offer(val run: String, val id: String, val dismissed: Boolean, val quiet: Boolean = false)

    /**
     * Why no bolus was suggested, or why one was on Now alone; null when one was suggested aloud. One of the names below, of [ForecastAnswer.Stop] or of
     * [ForecastAnswer.Cause], with what could not be read after [UNREAD].
     */
    val silence: String? get() {
        val m = moment ?: return THREW
        val worked = worked ?: return THREW
        return when (val said = worked.said) {
            Standing.None -> if (!m.pumpConnected) PUMP_NOT_CONNECTED else PRE_BOLUS
            Standing.BolusRunning -> BOLUS_RUNNING
            is Standing.Failed -> if (m.unread == null && m.inputs != null) NO_READING else "$UNREAD: ${said.why}"
            is Standing.Answered -> when (val forecast = said.forecast) {
                is ForecastAnswer.None -> forecast.stop.name
                is ForecastAnswer.NoAnswer -> forecast.cause.name
                is ForecastAnswer.Amount -> when {
                    worked.startedDuring -> BOLUS_STARTED
                    !m.boluses -> if (bolusesOn) TUNING_ROUND else BOLUSES_OFF
                    m.quiet -> if (version == 1) SLEEP else MUTED
                    else -> null
                }
            }
        }
    }

    companion object {
        /** Something threw before there was an answer: [error]. */
        const val THREW = "THREW"
        const val PUMP_NOT_CONNECTED = "PUMP_NOT_CONNECTED"
        /** Only of one saved before #399: a pre-bolus stopped everything then. */
        const val PRE_BOLUS = "PRE_BOLUS_PENDING"
        const val BOLUS_RUNNING = "BOLUS_RUNNING"
        /** There was an amount, and a bolus started while it was worked out. */
        const val BOLUS_STARTED = "BOLUS_STARTED"
        const val UNREAD = "UNREAD"
        const val NO_READING = "NO_READING"
        /** These two: there was an amount. */
        const val BOLUSES_OFF = "BOLUSES_OFF"
        const val TUNING_ROUND = "TUNING_ROUND"
        /** These two: a bolus was suggested, on Now alone. Version 1 was quiet while Control-IQ's Sleep was on, or not known to be off. */
        const val MUTED = "MUTED"
        const val SLEEP = "SLEEP"
    }
}

/**
 * Every [Decision], in [folder]: a file of JSON lines for each UTC day, compressed once the day is over. Nothing here
 * deletes a decision. The files hold health data: they never leave the phone but for a new one, by his own copying or to his own records server (#438),
 * and an error from here is to be logged without its text.
 */
class DecisionRecord(private val folder: File) {
    /** Adds [decision], then compresses the days before its own. It throws when either fails; what was saved before stays, and the next one tries again. */
    fun add(decision: Decision) = synchronized(LOCK) {
        val today = decision.at.atZone(ZoneOffset.UTC).toLocalDate()
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("no folder for decisions")
        append(plain(today), json.toJson(decision))
        // One that cannot be done keeps no other from it.
        days().filter { it < today && plain(it).exists() }.mapNotNull { runCatching { compress(it) }.exceptionOrNull() }.firstOrNull()?.let { throw it }
    }

    /**
     * Gives [each] decision, by day and in the order they were saved, and returns how many lines could not be read. One is
     * what a stop in the middle of a write leaves. It throws when a compressed day cannot be read.
     */
    fun read(each: (Decision) -> Unit): Int = synchronized(LOCK) {
        var unreadable = 0
        for (day in days()) for (line in lines(day)) {
            val decision = runCatching { decision(line) }.getOrNull()
            if (decision == null) unreadable++ else each(decision)
        }
        unreadable
    }

    private fun plain(day: LocalDate) = File(folder, "$day$PLAIN")
    private fun packed(day: LocalDate) = File(folder, "$day$PACKED")

    private fun days(): List<LocalDate> = folder.list().orEmpty()
        .mapNotNull { name -> listOf(PLAIN, PACKED).firstOrNull(name::endsWith)?.let { runCatching { LocalDate.parse(name.removeSuffix(it)) }.getOrNull() } }
        .distinct().sorted()

    /**
     * A day's lines. It can be there in both forms, after a stop between the two steps of [compress] or when the phone's clock
     * went back over midnight: a line in both is one decision, as no two were made at the same moment.
     */
    private fun lines(day: LocalDate): Set<String> {
        val lines = LinkedHashSet<String>()
        packed(day).takeIf { it.exists() }?.let { f ->
            try {
                f.inputStream().use { GZIPInputStream(it).bufferedReader().useLines { all -> all.filterTo(lines) { it.isNotEmpty() } } }
            } catch (e: IOException) {
                throw IOException("${f.name} is damaged", e)
            }
        }
        plain(day).takeIf { it.exists() }?.useLines { all -> all.filterTo(lines) { it.isNotEmpty() } }
        return lines
    }

    /** On a line of its own, whatever a stop left of the last one. */
    private fun append(file: File, line: String) {
        val cutOff = file.length() > 0 && RandomAccessFile(file, "r").use { it.seek(it.length() - 1); it.read() } != '\n'.code
        file.appendText((if (cutOff) "\n" else "") + line + "\n")
    }

    /** The plain file goes only once the compressed one is whole, on the disk and in place. */
    private fun compress(day: LocalDate) {
        val whole = File(folder, "$day$PACKED.tmp")
        val lines = lines(day)
        FileOutputStream(whole).use { out ->
            val zip = GZIPOutputStream(out)
            zip.bufferedWriter().let { w ->
                lines.forEach { w.write(it); w.write("\n") }
                w.flush()
            }
            zip.finish()
            out.fd.sync()
        }
        if (!whole.renameTo(packed(day))) throw IOException("a day of decisions could not be put in place")
        plain(day).delete()
    }

    companion object {
        /** One line of the record, of any version. It throws on what is no line of it. */
        fun decision(line: String): Decision? {
            val saved = JsonParser.parseString(line).asJsonObject
            if (saved["version"].asInt == 1) saved.muted()
            return json.fromJson(saved, Decision::class.java)
        }

        /** A line of version 1, with what was quiet then: a suggested bolus, unless the pump had said that its Sleep was off. */
        private fun JsonObject.muted() {
            val moment = getAsJsonObject("moment") ?: return
            val quiet = moment["sleep"]?.asBoolean != false
            val said = getAsJsonObject("worked")?.getAsJsonObject("said")?.takeIf { it["is"].asString == Standing.Answered::class.java.simpleName }
            listOfNotNull(moment, said?.getAsJsonObject("value")).forEach { it.addProperty("quiet", quiet) }
        }

        private const val PLAIN = ".jsonl"
        private const val PACKED = ".jsonl.gz"

        /** One at a time, whichever [DecisionRecord] asks. */
        private val LOCK = Any()

        /** The phone and a Mac may round the last digit of an exponential differently. */
        private const val ROUNDING = 1e-6

        /**
         * Works [decision] out again and says how it differs from what was saved, or nothing when it does not. Whole numbers,
         * reasons, causes and times must be the same, and other figures within [ROUNDING]; of an error, only its cause counts. One that
         * threw has nothing to work out. For use off the phone: the whole process is in the decision's zone while it runs.
         */
        fun replay(decision: Decision): List<String> {
            val moment = decision.moment ?: return emptyList()
            val saved = decision.worked ?: return listOf("no answer was saved")
            val zone = TimeZone.getDefault()
            return try {
                TimeZone.setDefault(TimeZone.getTimeZone(ZoneId.of(decision.zone)))
                val again = Suggestions().read(moment.copy(bolusesStarted = if (saved.startedBefore) 1 else 0))
                val suggestion = (again.bolus as? Change.Started)?.live.takeUnless { saved.startedDuring }
                val carbs = (again.carbs as? CarbsChange.Started)?.live.takeUnless { saved.startedDuring }
                buildList {
                    compare("said", tree(saved.said), tree(again.worked?.said))
                    compare("suggestion.quiet", tree(decision.suggestion?.quiet), tree(suggestion?.quiet))
                    compare("carbsNeeded", tree(decision.carbsNeeded != null), tree(carbs != null))
                    compare("carbsNeeded.quiet", tree(decision.carbsNeeded?.quiet), tree(carbs?.quiet))
                }
            } catch (e: Exception) {
                listOf("it threw: $e")
            } finally {
                TimeZone.setDefault(zone)
            }
        }

        private fun tree(value: Any?): JsonElement = JsonParser.parseString(json.toJson(value))

        private fun MutableList<String>.compare(where: String, was: JsonElement?, now: JsonElement?) {
            when {
                was is JsonObject && now is JsonObject ->
                    (was.keySet() + now.keySet()).filter { it != ERROR }.forEach { compare("$where.$it", was[it], now[it]) }
                was is JsonArray && now is JsonArray && was.size() == now.size() ->
                    was.forEachIndexed { i, it -> compare("$where[$i]", it, now[i]) }
                was != null && now != null && close(was, now) -> {}
                else -> add("$where was $was, is $now")
            }
        }

        private fun close(was: JsonElement, now: JsonElement): Boolean {
            if (was.toString() == now.toString()) return true
            fun figure(e: JsonElement) = e.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber && it.asString.any { c -> c in ".eE" } }?.asDouble
            return abs((figure(was) ?: return false) - (figure(now) ?: return false)) <= ROUNDING
        }

        /** [ForecastAnswer.NoAnswer.error] and [CarbsAnswer.NoAnswer.error]. */
        private const val ERROR = "error"

        private val json: Gson = GsonBuilder()
            .serializeSpecialFloatingPointValues() // A figure that is not a number is kept, too.
            .registerTypeAdapter(Instant::class.java, AsText(Instant::parse)) // to the nanosecond
            .registerTypeHierarchyAdapter(Exception::class.java, AsText(::SavedError))
            .registerTypeAdapterFactory(OneOf(LastBolus::class.java, listOf(LastBolus.Unknown, LastBolus.None), listOf(LastBolus.Delivered::class.java)))
            .registerTypeAdapterFactory(OneOf(Standing::class.java, listOf(Standing.None, Standing.BolusRunning), listOf(Standing.Failed::class.java, Standing.Answered::class.java)))
            .registerTypeAdapterFactory(OneOf(ForecastAnswer::class.java, emptyList(), listOf(ForecastAnswer.Amount::class.java, ForecastAnswer.None::class.java, ForecastAnswer.NoAnswer::class.java)))
            .registerTypeAdapterFactory(OneOf(CarbsAnswer::class.java, emptyList(), listOf(CarbsAnswer.Needed::class.java, CarbsAnswer.None::class.java, CarbsAnswer.NoAnswer::class.java)))
            .create()
    }

    /** An error as it was saved: its text alone. */
    private class SavedError(private val text: String) : Exception(text) {
        override fun toString() = text
    }

    private class AsText<T>(private val parse: (String) -> T) : TypeAdapter<T>() {
        override fun write(out: JsonWriter, value: T?) { out.value(value?.toString()) }
        override fun read(from: JsonReader): T? = if (from.peek() == JsonToken.NULL) { from.nextNull(); null } else parse(from.nextString())
    }

    /** Which of a sealed [type]'s kinds a value is, `is`, and with one that has parts, those as its `value`. */
    private class OneOf<S : Any>(private val type: Class<S>, private val objects: List<S>, private val classes: List<Class<out S>>) : TypeAdapterFactory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : Any> create(gson: Gson, asked: TypeToken<T>): TypeAdapter<T>? {
            if (!type.isAssignableFrom(asked.rawType)) return null
            val parts = classes.associateWith { gson.getDelegateAdapter(this, TypeToken.get(it)) as TypeAdapter<S> }
            return object : TypeAdapter<S>() {
                override fun write(out: JsonWriter, value: S) {
                    out.beginObject().name("is").value(value.javaClass.simpleName)
                    parts[value.javaClass]?.write(out.name("value"), value)
                    out.endObject()
                }

                override fun read(from: JsonReader): S {
                    from.beginObject()
                    from.nextName()
                    val kind = from.nextString()
                    val value = objects.firstOrNull { it.javaClass.simpleName == kind }
                        ?: parts.entries.first { it.key.simpleName == kind }.value.let { from.nextName(); it.read(from) }
                    from.endObject()
                    return value
                }
            }.nullSafe() as TypeAdapter<T>
        }
    }
}
