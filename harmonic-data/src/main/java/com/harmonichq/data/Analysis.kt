package com.harmonichq.data

import com.harmonichq.analysis.day.dayFrame
import com.harmonichq.analysis.day.dayPicker
import com.harmonichq.analysis.day.dayShown
import com.harmonichq.analysis.insights.insightsShown
import com.harmonichq.analysis.overview.overviewCards
import com.harmonichq.analysis.python.json
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.WallTime
import timber.log.Timber
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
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
    class Reply(val text: String?, val current: Boolean) {
        /** As `harmonic_data` replies. */
        override fun toString() = """{"answer": $text, "current": $current}"""
    }

    /** Overview's cards, by the days of each window. */
    fun overview(saved: Boolean): Reply = untilAWrite("overview", OVERVIEW, saved) { json(overviewCards(it), compact = true) }

    /** The first and last days that Day has, the target range, and its questions at [now] by the phone's clock. */
    fun dayFrame(now: LocalDateTime): String = asItIsNow { dayFrame(it, WallTime.of(now)) }

    /** What Day shows of [date]. */
    fun day(date: LocalDate): String = asItIsNow { dayShown(it, date.toEpochDay()) }

    /** The date picker's days for [month]. */
    fun dayPicker(month: YearMonth): String = asItIsNow { dayPicker(it, month) }

    /** An answer about a month at most, which takes a fraction of a second: it is not kept. */
    private fun asItIsNow(compute: (StoredRows) -> Map<String, Any?>): String = open().use { json(compute(StoredRows(it::rows)), compact = true) }

    /**
     * Everything Insights shows. [state] is the finished days and what was decided about its cards, and the answer
     * holds while that stays the same. With [saved] it is the last one, if any, and nothing is worked out.
     */
    fun insights(state: String, saved: Boolean): Reply = open().use { store -> whileTheSame("insights", "$INSIGHTS $state", saved) { json(insightsShown(StoredRows(store::rows)), compact = true) } }

    /** The last answer for Insights stays to be shown, as older, until it is worked out again. */
    fun outdateInsights() {
        kept.read("insights")?.let { keep("insights", "", it.text) }
    }

    /**
     * An answer that every write makes older. With [saved] it is the last one, if any, and nothing is worked out: that
     * waits its turn, or it would run beside another calculation and hold up both.
     */
    private fun untilAWrite(name: String, form: String, saved: Boolean, compute: (StoredRows) -> String): Reply = open().use { store ->
        val rows = StoredRows(store::rows)
        whileTheSame(name, "$form ${History(rows).revision()}", saved) { compute(rows) }
    }

    private fun whileTheSame(name: String, now: String, saved: Boolean, compute: () -> String): Reply {
        val last = kept.read(name)
        if (saved || last?.of == now) return Reply(last?.text, last?.of == now)
        return Reply(compute().also { keep(name, now, it) }, true)
    }

    private fun keep(name: String, of: String, text: String) {
        try {
            kept.write(name, of, text)
        } catch (e: IOException) {
            Timber.w(e, "Harmonic engine: an answer could not be kept") // a full disk: it is worked out again
        }
    }

    companion object {
        /** Changes when the answer to the same history does, so that one kept from an earlier version of the app is worked out again. */
        private const val OVERVIEW = "3"
        private const val INSIGHTS = "1"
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
