package com.harmonichq.data.store

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.JsonObject
import com.harmonichq.analysis.insights.insights
import com.harmonichq.data.FinishedDays
import com.harmonichq.data.KeptAnswers
import com.harmonichq.suggestions.CarbsRequired
import com.harmonichq.suggestions.ForecastSuggestion
import com.harmonichq.suggestions.SuggestionHistory
import com.harmonichq.suggestions.SuggestionLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.zip.GZIPInputStream

/**
 * Kotlin's writer beside the app's Python, by what Python wrote (`feed_stories.py`): after each call every table must be the same,
 * as must the number of rows and the dates it says it changed. Everything here is made up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class StoreWriterTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `every table is as Python leaves it, after every write`() {
        val calls = HashMap<String, Int>()
        forEachStory { n, story ->
            val file = store(n, story)
            val expected = Tables().apply { take(story["before"]) }
            story.steps.forEachIndexed { i, step ->
                val changed = expected.take(step["left"])
                val written = StoreWriter.open(file).use { it.call(step) }
                assertSame("story $n, step $i, ${step.name}", expected, read(file))
                // Python does not count what a capture of the settings let it fill in.
                if (step.name == "record_settings") assertTrue("rows of story $n, step $i", written.rows!! >= step["rows"].asInt)
                else assertEquals("rows of story $n, step $i, ${step.name}", value(step["rows"]), written.rows?.toLong())
                assertEquals("dates of story $n, step $i, ${step.name}", step["dates"].asJsonArray.map { it.asString }.toSet(), written.dates)
                if (changed.isNotEmpty()) calls.merge(step.name, 1, Int::plus)
            }
        }
        for (name in listOf("record_pump_history", "record_glucose", "record_settings", "fill_boluses", "repair_boluses", "forget_glucose",
            "log_carbs", "log_watch_carbs", "change_carbs", "take_out_carbs", "answer_prompt", "look")) assertTrue("$name wrote $calls", (calls[name] ?: 0) >= 5)
    }

    @Test
    fun `Insights is worked out again after the writes that Python worked it out again after`() {
        var (same, moved) = 0 to 0
        val more = ArrayList<String>()
        forEachStory { n, story ->
            val file = store(n, story)
            val finished = FinishedDays(KeptAnswers(File(folder.root, "kept-$n")))
            fun state() = StoreFile.open(file).use { finished.state(it.rows) }
            var last: Pair<String, String>? = null
            story.steps.forEachIndexed { i, step ->
                StoreWriter.open(file, finished::wrote).use { it.call(step) }
                val now = step["state"].asString to state()
                last?.let {
                    if (now.first != it.first) assertNotEquals("story $n, step $i, ${step.name}: ${now.second}", it.second, now.second)
                    else if (now.second != it.second) more += "story $n, step $i, ${step.name}: ${it.second} to ${now.second}"
                    if (now.first == it.first) same++ else moved++
                }
                last = now
            }
        }
        // It may be worked out once too often, where a write of an earlier day changes nothing that counts, but not often.
        assertTrue("$same the same, $moved moved, ${more.size} too often:\n${more.joinToString("\n")}", same > 1000 && moved > 1000 && more.size < 50)
    }

    @Test
    fun `a write cut off anywhere leaves the history as it was, and the next one finishes it`() {
        var cut = 0
        val calls = HashSet<String>()
        val decisions = setOf("look", "done", "snooze", "restore", "end_trial")
        forEachStory { n, story ->
            val decided = story["name"].asString == "decided"
            if (n % 5 != 0 && !decided) return@forEachStory
            val file = store(n, story)
            val expected = Tables().apply { take(story["before"]) }
            for ((i, step) in story.steps.withIndex()) {
                StoreWriter.open(file).use { } // so that a new store has its tables
                val was = read(file)
                // The first change of each table it writes to fails, one table after another.
                val changed = expected.take(step["left"])
                for (table in changed.filter { it in was && expected.getValue(it).rows != was.getValue(it).rows && (!decided || step.name in decisions) }) {
                    onAndroid(file) { db ->
                        for (what in listOf("INSERT", "UPDATE", "DELETE")) db.execSQL("CREATE TRIGGER cut_$what AFTER $what ON $table BEGIN SELECT RAISE(ABORT, 'cut'); END")
                    }
                    StoreWriter.open(file).use { writer -> assertThrows("story $n, step $i, $table", Exception::class.java) { writer.call(step) } }
                    onAndroid(file) { db -> for (what in listOf("INSERT", "UPDATE", "DELETE")) db.execSQL("DROP TRIGGER cut_$what") }
                    assertSame("story $n, step $i, cut at $table", was, read(file))
                    cut++
                    calls += step.name
                }
                StoreWriter.open(file).use { it.call(step) }
            }
            assertSame("story $n", expected, read(file))
        }
        assertTrue("$cut writes cut off", cut > 200)
        assertEquals("decisions cut off", decisions, calls intersect decisions)
    }

    @Test
    fun `suggestions and Python's answers are as from Python's own store, and Python goes on writing`() {
        val done = HashSet<String>()
        forEachStory { _, story ->
            val name = story["name"].asString
            val python = File(stories, "$name.sqlite").takeIf(File::exists)?.copyTo(folder.newFile("python-$name.sqlite"), overwrite = true) ?: return@forEachStory
            val kotlin = File(folder.root, "kotlin-$name.sqlite")
            File(stories, "$name-before.sqlite").takeIf(File::exists)?.copyTo(kotlin)
            for (step in story.steps) StoreWriter.open(kotlin).use { it.call(step) }
            val (own, same) = listOf(kotlin, python).map(::suggestions)
            assertEquals(same, own)
            if (name != "decided") assertTrue("$name: $own", own.any { "Amount(" in it } && own.any { "Needed(" in it } && own.size > 300)
            val goOn = ProcessBuilder(System.getProperty("harmonic.testPython"), "-m", "feed_stories", kotlin.path, python.path).redirectErrorStream(true)
            goOn.environment() += "PYTHONPATH" to System.getProperty("harmonic.testPythonPath")
            val run = goOn.start()
            val said = run.inputStream.bufferedReader().readText()
            assertEquals("$name: $said", 0, run.waitFor())
            done += name
        }
        assertEquals(setOf("new", "long", "decided"), done)
    }

    /** What the rules say after each reading of the last days. */
    private fun suggestions(file: File): List<String> = StoreFile.open(file).use { store ->
        val rows = SuggestionHistory.Store { sql, args -> store.rows(sql, *args.toTypedArray()) }
        fun moment(t: Any?) = LocalDateTime.parse((t as String).replace(' ', 'T')).toInstant(ZoneOffset.UTC)
        val to = moment(store.rows("SELECT max(t) FROM cgm_readings").single()[0])
        val history = SuggestionHistory.read(rows, ZoneOffset.UTC, to - Duration.ofDays(2), to)
        generateSequence(to) { it - Duration.ofMinutes(5) }.takeWhile { it > to - Duration.ofDays(2) }.mapNotNull { now ->
            history.inputsAt(now, SuggestionLimits(10.0, 120))?.let { inputs -> "$now $inputs ${CarbsRequired.at(inputs)} ${ForecastSuggestion.at(inputs, 0.0, false)}" }
        }.toList()
    }

    @Test
    fun `a decision that is refused changes nothing`() = forEachStory { _, story ->
        if (story["name"].asString != "decided") return@forEachStory
        val file = File(stories, "decided-before.sqlite").copyTo(File(folder.root, "refused.sqlite"))
        val steps = story.steps
        val done = steps.indexOfFirst { it.name == "done" }
        for (step in steps.take(done)) StoreWriter.open(file).use { it.call(step) }
        val now = LocalDateTime.parse("2027-01-01T08:00:00") // after every other time in it
        val basal = "setting:basal_rate"
        fun card(subject: String = basal) = StoreFile.open(file).use { store -> insights(store.rows).suggestions.first { it.subject == subject } }
        fun refused(what: String, decision: StoreWriter.() -> Unit) {
            val was = read(file)
            StoreWriter.open(file).use { writer -> assertThrows(what, IllegalStateException::class.java) { writer.decision() } }
            assertSame(what, was, read(file))
        }
        val token = card().token
        refused("another card was on screen") { snooze(basal, "another", now) }
        refused("another card was on screen") { done(basal, "another", now) }
        refused("one of another subject") { done("setting:carb_ratio", token, now) }
        refused("not the watched one") { endWatched("another", now) }
        StoreFile.open(file).use { insights(it.rows).suggestions }.firstOrNull { it.kind != "setting" && it.asks }.let { habit ->
            refused("nothing to put in the pump") { done(habit!!.subject, habit.token, now) }
        }

        StoreWriter.open(file).use { it.snooze(basal, token, now) }
        refused("set aside") { done(basal, token, now) }
        StoreWriter.open(file).use { writer ->
            assertTrue("brought back", writer.restore(basal))
            assertEquals("nothing to bring back", false, writer.restore(basal))
            assertTrue("something was written", writer.lookAtChanges(now) > 0)
            assertEquals("nothing new since", 0, writer.lookAtChanges(now.plusHours(1)))
        }

        val profile = StoreFile.open(file).use { it.rows("SELECT max(active_idp) FROM profile_settings").single().single() }
        onAndroid(file) { it.execSQL("UPDATE profile_settings SET active_idp = 7") }
        val unknown = card()
        assertTrue("there is a card without them too", unknown.queued)
        refused("the pump's settings are not known") { done(basal, unknown.token, now) }
        onAndroid(file) { it.execSQL("UPDATE profile_settings SET active_idp = $profile") }

        StoreWriter.open(file).use { it.done(basal, token, now) }
        refused("one waits") { done(basal, card().token, now.plusHours(1)) }
    }

    @Test
    fun `a file it cannot write is refused and stays as it is`() {
        val damaged = folder.newFile().apply { writeText("not a database, but longer than its header is: ".repeat(200)) }
        val other = folder.newFile().also { file -> file.delete(); onAndroid(file) { it.execSQL("CREATE TABLE notes (t TEXT)"); it.version = 2 } }
        val bytes = damaged.readBytes()
        for (file in listOf(damaged, other)) assertThrows(Exception::class.java) { StoreWriter.open(file) }
        assertTrue(damaged.readBytes().contentEquals(bytes))
        onAndroid(other) { assertEquals(2, it.version) }
    }

    private val stories = File(System.getProperty("harmonic.feedStories")!!)

    private fun forEachStory(run: (Int, JsonObject) -> Unit) = forEachStory(GZIPInputStream(File(stories, "stories.jsonl.gz").inputStream()), run)

    private fun store(n: Int, story: JsonObject) = File(folder.root, "$n.sqlite").also { makeStore(it, story) }
}
