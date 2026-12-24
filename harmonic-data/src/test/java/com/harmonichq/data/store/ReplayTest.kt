package com.harmonichq.data.store

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.harmonichq.data.OpenStore
import com.harmonichq.suggestions.CarbsRequired
import com.harmonichq.suggestions.ForecastSuggestion
import com.harmonichq.suggestions.SuggestionHistory
import com.harmonichq.suggestions.SuggestionLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.RandomAccessFile
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Random
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream

/**
 * A whole history lived again through the app's Python and Kotlin's writer, which take turns on one file and are killed on the way (`replay.py`,
 * docs/design/native-engine.md, piece 21). Python leads and compares; this does Kotlin's part of it.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class ReplayTest {
    @get:Rule val folder = TemporaryFolder()

    private val whole by lazy {
        File(folder.root, "whole.sqlite").also { to ->
            GZIPInputStream(File(System.getProperty("harmonic.savedAnswers")!!, "whole/store.sqlite.gz").inputStream()).use { from -> to.outputStream().use(from::copyTo) }
        }
    }

    @Test
    fun `days lived again are the same in both, through turns, kills and an hour that repeats`() {
        val done = replay(whole, "most=9", "fine=2", "answers=7")
        assertDone(done, "turns" to 15, "cuts" to 50, "readings" to 50, "carbs on board" to 50, "answers" to 2, "snooze" to 1, "restore" to 1)
    }

    @Test
    fun `a history that Python hands over loses nothing, and goes on the same`() {
        assertDone(replay(whole, "days=9", "most=4", "turns=25", "cuts=10", "answers=0"), "turns" to 4, "cuts" to 10)
    }

    @Test
    fun `a history from an older version is Kotlin's once Python has handed it over`() {
        assertDone(replay(whole, "old=1", "days=9", "most=4", "turns=25", "cuts=10", "answers=0"), "turns" to 4, "cuts" to 10)
    }

    @Test
    fun `decisions made in turns with the previous build show as if one had made them all`() {
        val done = replay("decisions", File(System.getProperty("harmonic.feedStories")!!, "decided-before.sqlite").path, folder.newFolder().path)
        assertDone(done, "look" to 5, "done" to 1, "snooze" to 1, "restore" to 1, "end_trial" to 1)
    }

    /** As in the app: each write and each read opens the file for itself, and reads do not wait for the writer. */
    @Test
    fun `reads that run beside the writes each see whole writes, and none fails`() {
        fun readings(store: OpenStore) = store.rows("SELECT count(*) FROM cgm_readings", emptyList()).single()[0] as Long
        val before = LiveStore.onAndroid(whole).use(::readings)
        val writing = AtomicBoolean(true)
        val readers = Executors.newFixedThreadPool(3)
        try {
            val seen = List(3) {
                readers.submit(Callable {
                    val counts = LinkedHashSet<Long>()
                    while (writing.get()) LiveStore.onAndroid(whole).use { store ->
                        val count = readings(store)
                        assertEquals("half a write", 0, (count - before) % 2)
                        assertTrue("$count after ${counts.lastOrNull()}", count >= (counts.lastOrNull() ?: before))
                        Thread.sleep(1)
                        assertEquals("one read sees two moments", count, readings(store))
                        counts += count
                    }
                    counts
                })
            }
            val start = LocalDateTime.parse("2030-01-01T00:00:00")
            try {
                repeat(WRITES) { n ->
                    val two = List(2) { start.plusMinutes(5L * (2 * n + it)) }
                    StoreWriter.open(whole).use { writer ->
                        writer.glucose(two.map { StoreWriter.PhoneReading(it.format(WALL), 120, it.toEpochSecond(ZoneOffset.UTC)) }, listOf(Instant.EPOCH to ZoneOffset.UTC))
                    }
                }
            } finally {
                writing.set(false)
            }
            for (counts in seen.map { it.get() }) assertTrue("only ${counts.size} moments seen", counts.size > 10)
        } finally {
            readers.shutdownNow()
        }
        assertEquals(before + 2 * WRITES, LiveStore.onAndroid(whole).use(::readings))
    }

    private fun assertDone(done: JsonObject, vararg least: Pair<String, Int>) {
        for ((what, times) in least) assertTrue("$what of $done", (done[what]?.asInt ?: 0) >= times)
    }

    /** On a history of one's own, and for as long as one likes: -Pharmonic.replay="<file> [key=value ...]", as `replay.py` takes them. It says nothing of what is in it. */
    @Test
    fun `a history of one's own`() {
        val given = System.getProperty("harmonic.replay")?.takeIf(String::isNotEmpty)?.split(" ").orEmpty()
        assumeTrue("no history was given", given.isNotEmpty())
        println("replay: " + replay(File(given[0]), *given.drop(1).toTypedArray()))
    }

    private fun replay(history: File, vararg options: String) = replay(history.path, folder.newFolder().path, *options)

    private fun replay(vararg given: String): JsonObject {
        val python = ProcessBuilder(System.getProperty("harmonic.testPython"), "-m", "replay", *given)
        python.environment() += "PYTHONPATH" to System.getProperty("harmonic.testPythonPath")
        val said = ArrayDeque<String>()
        val run = python.redirectErrorStream(true).start()
        val answers = run.outputStream.bufferedWriter()
        run.inputStream.bufferedReader().forEachLine { line ->
            if (line.startsWith(">")) {
                answers.write("${answer(JsonParser.parseString(line.drop(1)).asJsonObject)}\n")
                answers.flush()
            } else {
                said += line
                if (said.size > 40) said.removeFirst()
            }
        }
        assertEquals(said.joinToString("\n"), 0, run.waitFor())
        return JsonParser.parseString(said.last().removePrefix("done ")).asJsonObject
    }

    private fun answer(asked: JsonObject) = JsonObject().apply {
        when (asked["op"].asString) {
            "write" -> try {
                val file = File(asked["file"].asString)
                StoreWriter.open(file).use { writer ->
                    writer.call(asked)
                    // Before it is closed, which empties the write-ahead log.
                    asked["killed"]?.takeUnless { it.isJsonNull }?.let { left(file, File(it.asString)) }
                }
            } catch (e: Exception) {
                addProperty("failed", e.javaClass.simpleName)
            }
            "cuts" -> addProperty("cuts", cuts(asked))
            "suggest" -> {
                val (one, other) = asked.getAsJsonArray("files").map { suggestion(File(it.asString)) }
                addProperty("same", one == other)
                addProperty("known", if (one != null) 1 else 0)
                addProperty("carbs", if (one != null && "Carbs(" in one) 1 else 0)
            }
        }
    }

    private fun log(file: File) = File("${file.path}-wal")

    /** Copies [file] and its write-ahead log as they are, which is what a killed app leaves. */
    private fun left(file: File, to: File) {
        file.copyTo(to, overwrite = true)
        if (log(file).exists()) log(file).copyTo(log(to), overwrite = true)
    }

    /** Does the write, and leaves copies as if killed at points of it: at its start, at its end, and between. Returns how many. */
    private fun cuts(asked: JsonObject): Int {
        val file = File(asked["file"].asString)
        val into = File(asked["into"].asString)
        val was = file.readBytes()
        val whole = File(into, "whole.sqlite")
        StoreWriter.open(file).use { writer ->
            writer.call(asked)
            left(file, whole)
        }
        // A long write is moved into the file itself at its end. Then the log alone no longer says where it was.
        if (!log(whole).exists() || !whole.readBytes().contentEquals(was)) return 0
        val length = log(whole).length()
        val random = Random(asked["seed"].asLong)
        val frame = 24L + 4096
        if (length < 32 + frame) return 0
        val points = listOf(0L, 32L, length - frame, length - 1, length) + List(5) { 32 + (random.nextDouble() * (length - 32)).toLong() } + List(3) { 32 + frame * random.nextInt((length / frame).toInt()) }
        points.filter { it in 0..length }.forEachIndexed { n, point ->
            val cut = File(into, "$n.sqlite")
            left(whole, cut)
            RandomAccessFile(log(cut), "rw").use { it.setLength(point) }
        }
        return points.count { it in 0..length }
    }

    /** What the rules are given at the last reading, and what they say. */
    private fun suggestion(file: File): String? = StoreFile.open(file).use { store ->
        val rows = SuggestionHistory.Store { sql, args -> store.rows(sql, *args.toTypedArray()) }
        val last = store.rows("SELECT max(t) FROM cgm_readings").single()[0] as String? ?: return null
        val now = LocalDateTime.parse(last.replace(' ', 'T')).toInstant(ZoneOffset.UTC)
        SuggestionHistory.read(rows, ZoneOffset.UTC, now, now).inputsAt(now, SuggestionLimits(10.0, 120))
            ?.let { "$it ${CarbsRequired.at(it)} ${ForecastSuggestion.at(it, 0.0, false)}" }
    }

    private companion object {
        const val WRITES = 300
        val WALL: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}
