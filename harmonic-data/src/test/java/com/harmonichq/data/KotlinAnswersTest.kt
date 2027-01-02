package com.harmonichq.data

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.analysis.day.dayFrame
import com.harmonichq.analysis.day.dayPicker
import com.harmonichq.analysis.day.dayShown
import com.harmonichq.analysis.insights.insightsShown
import com.harmonichq.analysis.overview.overviewCards
import com.harmonichq.analysis.python.json
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.data.store.StoreFile
import org.json.JSONObject
import com.harmonichq.ui.insights.InsightsModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.YearMonth
import java.util.zip.GZIPInputStream

/** What Kotlin works out, as each screen receives it, beside what Python works out of the same store (`engineAnswers`). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class KotlinAnswersTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun dayIsAsPythonsWas() = ofEachStore { store, python ->
        val day = LocalDate.parse(python("status").getString("latest_data_day"))
        // The time in range and what corrected are Kotlin's alone.
        val now = EngineJson.day(day, kotlin(dayShown(store, day.toEpochDay()))).let { it.copy(glucose = null, timeline = it.timeline.copy(boluses = it.timeline.boluses.map { b -> b.copy(corrected = 0.0) })) }
        assertSame(EngineJson.day(day, python("day")), now)
        assertSame(EngineJson.frame(python("status")).prompts, EngineJson.frame(kotlin(dayFrame(store, WallTime.of(day.plusDays(1).atStartOfDay())))).prompts)
        val month = YearMonth.from(day)
        assertSame(EngineJson.navigator(python("navigator")), EngineJson.navigator(kotlin(dayPicker(store, month))))
    }

    @Test
    fun overviewIsAsPythonsWas() = ofEachStore { store, python ->
        assertSame(EngineJson.overview(python("overview")), EngineJson.overview(kotlin(overviewCards(store))))
    }

    @Test
    fun insightsIsAsPythonsWas() = ofEachStore { store, python ->
        val (was, now) = listOf(python("insights"), kotlin(insightsShown(store))).map(InsightsJson::read)
        // What is behind a pattern is Kotlin's alone.
        assertSame(was.answers, now.answers.copy(behind = emptyMap()))
        assertEquals(was.tokens, now.tokens)
    }

    @Test
    fun aPatternsEventsAreAsManyAsItsCountAndDayTellsOfTheSameCauses() {
        var seen = 0
        for (moment in File(System.getProperty("harmonic.savedAnswers") ?: error("run through Gradle")).listFiles { f -> f.isDirectory }!!) {
            val copy = File(folder.root, "${moment.name}.sqlite").also { it.writeBytes(GZIPInputStream(File(moment, "store.sqlite.gz").inputStream()).use { packed -> packed.readBytes() }) }
            StoreFile.open(copy).use { opened -> seen += eventsOf({ sql, args -> opened.rows(sql, *args.toTypedArray()) }) }
        }
        assertTrue("$seen events", seen > 20)
    }

    /** How many events are behind the patterns in [store], each checked. */
    private fun eventsOf(store: Rows): Int {
        var seen = 0
        val answers = InsightsJson.read(kotlin(insightsShown(store))).answers
        for (pattern in InsightsModel.of(answers).patterns) {
            val behind = pattern.behind ?: error("nothing behind ${pattern.subject}")
            assertEquals(pattern.subject, pattern.count!!.count, behind.events.size)
            for (cause in behind.causes) assertEquals(cause.key, cause.count, behind.events.count { cause.key in it.causes })
            for (event in behind.events) {
                val day = EngineJson.day(event.told.toLocalDate(), kotlin(dayShown(store, event.told.toLocalDate().toEpochDay())))
                val told = day.findings.filter { it.t.withNano(0) == event.told.withNano(0) }.flatMap { it.levers }.map { it.lever }
                assertTrue("${pattern.subject}: ${event.causes} in $told", event.causes.isNotEmpty() && told.containsAll(event.causes))
                seen++
            }
        }
        return seen
    }

    private fun kotlin(answer: Map<String, Any?>) = JSONObject(json(answer, compact = true))

    private fun ofEachStore(check: (Rows, python: (String) -> JSONObject) -> Unit) {
        val answers = File(System.getProperty("harmonic.engineAnswers") ?: error("run through Gradle"))
        for (dir in listOf(answers, File(answers, "real-shapes"))) {
            val copy = File(dir, "store.sqlite").copyTo(File(folder.root, "${dir.name}.sqlite"))
            StoreFile.open(copy).use { store ->
                check({ sql, args -> store.rows(sql, *args.toTypedArray()) }, { JSONObject(File(dir, "$it.json").readText()) })
            }
        }
    }

    /** But for the last digits, which older Pythons add up differently. */
    private fun assertSame(python: Any, kotlin: Any) {
        fun rounded(answer: Any) = Regex("-?\\d+\\.\\d+(E-?\\d+)?").replace("$answer") { BigDecimal(it.value).round(MathContext(9)).stripTrailingZeros().toPlainString() }
        assertEquals(rounded(python), rounded(kotlin))
    }
}
