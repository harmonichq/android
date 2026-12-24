package com.harmonichq.data

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.analysis.day.dayChart
import com.harmonichq.analysis.day.dayPicker
import com.harmonichq.analysis.overview.overviewCards
import com.harmonichq.analysis.python.json
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.data.store.StoreFile
import org.json.JSONObject
import org.junit.Assert.assertEquals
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

/** What Kotlin works out, as Day and Overview receive it, beside what Python works out of the same store (`engineAnswers`). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class KotlinAnswersTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun dayIsAsPythonsWas() = ofEachStore { store, python ->
        val day = LocalDate.parse(python("status").getString("latest_data_day"))
        val read = python("day")
        assertSame(EngineJson.day(day, read), EngineJson.day(day, kotlin(dayChart(store, day.toEpochDay())).put("findings", read.getJSONArray("findings"))))
        val month = YearMonth.from(day)
        assertSame(EngineJson.navigator(python("navigator")), EngineJson.navigator(kotlin(dayPicker(store, month))))
    }

    @Test
    fun overviewIsAsPythonsWas() = ofEachStore { store, python ->
        val read = python("overview")
        val cards = kotlin(overviewCards(store))
        for (days in cards.keys()) cards.getJSONObject(days).put("outcomes", read.getJSONObject(days).getJSONObject("outcomes"))
        assertSame(EngineJson.overview(read), EngineJson.overview(cards))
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
