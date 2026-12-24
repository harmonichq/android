package com.harmonichq.data

import com.harmonichq.analysis.day.dayChart
import com.harmonichq.analysis.day.dayPicker
import com.harmonichq.analysis.overview.overviewCards
import com.harmonichq.analysis.python.json
import com.harmonichq.analysis.rows.History
import org.json.JSONObject
import timber.log.Timber
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import com.harmonichq.analysis.rows.Rows as StoredRows

/**
 * The answers that Kotlin works out (`harmonic-analysis`) of the store that [open] opens ([StoreReads]), which take over
 * from the Python engine's one by one (`docs/design/native-engine.md`). The last of each is in [kept].
 */
internal class Analysis(private val open: () -> OpenStore, private val kept: KeptAnswers) {
    /** An answer as JSON, null where there is none, and whether it is for the store as it is now. */
    class Reply(val text: String?, val current: Boolean)

    /** Overview's cards but Outcomes, by the days of each window. */
    fun overview(saved: Boolean): Reply = untilAWrite("overview", OVERVIEW, saved) { json(overviewCards(it), compact = true) }

    /** What Day draws of [date], but its findings. */
    fun dayChart(date: LocalDate): String = asItIsNow { dayChart(it, date.toEpochDay()) }

    /** The date picker's days for [month]. */
    fun dayPicker(month: YearMonth): String = asItIsNow { dayPicker(it, month) }

    /** An answer about a few days, which is read in milliseconds: it is not kept. */
    private fun asItIsNow(compute: (StoredRows) -> Map<String, Any?>): String = open().use { json(compute(StoredRows(it::rows)), compact = true) }

    /**
     * An answer that every write makes older. With [saved] it is the last one, if any, and nothing is worked out: that
     * waits its turn, or it would run beside another calculation and hold up both.
     */
    private fun untilAWrite(name: String, form: String, saved: Boolean, compute: (StoredRows) -> String): Reply = open().use { store ->
        val rows = StoredRows(store::rows)
        val now = "$form ${History(rows).revision()}"
        val last = kept.read(name)
        if (saved || last?.of == now) return Reply(last?.text, last?.of == now)
        val text = compute(rows)
        try {
            kept.write(name, now, text)
        } catch (e: IOException) {
            Timber.w(e, "Harmonic engine: an answer could not be kept") // a full disk: it is worked out again
        }
        Reply(text, true)
    }

    companion object {
        /** Changes when the answer to the same history does, so that one kept from an earlier version of the app is worked out again. */
        private const val OVERVIEW = "1"

        /** Python's reply for Overview with [cards] in each window it has. A window has no answer until it has both. */
        fun withCards(overview: String, cards: Reply): String {
            val reply = JSONObject(overview)
            val windows = reply.getJSONObject("answer")
            val ours = cards.text?.let(::JSONObject) ?: return reply.put("answer", JSONObject()).put("current", false).toString()
            for (days in windows.keys()) windows.optJSONObject(days)?.let { window -> ours.getJSONObject(days).run { keys().forEach { window.put(it, get(it)) } } }
            return reply.put("current", reply.getBoolean("current") && cards.current).toString()
        }

        /** Python's reply for a day's findings with [chart] beside them: a day has no answer until it has findings. */
        fun withChart(findings: String, chart: () -> String): String {
            val reply = JSONObject(findings)
            val answer = reply.optJSONObject("answer") ?: return findings
            return reply.put("answer", JSONObject(chart()).put("findings", answer.getJSONArray("findings"))).toString()
        }
    }
}

/**
 * Kotlin's last answers, a file for each in [folder], so that a screen opens on them. Any can go at any time: it is worked out again.
 */
internal class KeptAnswers(private val folder: File) {
    /** An answer, and what it is [of]: it holds while that stays the same. */
    class Kept(val of: String, val text: String)

    fun read(name: String): Kept? = try {
        DataInputStream(GZIPInputStream(File(folder, name).inputStream())).use { Kept(it.readUTF(), it.readBytes().decodeToString()) }
    } catch (e: IOException) {
        null
    }

    fun write(name: String, of: String, text: String) {
        folder.mkdirs()
        // Written beside and then put in its place, so that a stop halfway leaves the one before.
        val new = File(folder, "$name.new")
        DataOutputStream(GZIPOutputStream(new.outputStream())).use {
            it.writeUTF(of)
            it.write(text.encodeToByteArray())
        }
        if (!new.renameTo(File(folder, name))) throw IOException("an answer could not be kept")
    }
}
