package com.harmonichq.analysis.carbratio

import com.harmonichq.analysis.estimates.Estimate
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.WallTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/** What the meals of ninety days say of the carb ratio. [carbratioAnswers] is for holding it to Python's answers on a whole history. */
class CarbRatioAnalysisTest {
    private val noon = WallTime.parse("2026-12-01 12:00:00")

    private fun at(day: Int, minute: Int = 0) = noon + day.days + minute.minutes

    /** A meal at noon, or [minute]s after it, at the [set] ratio. */
    private class Meal(val day: Int, val carbs: Double = 48.0, val units: Double = 4.0, val minute: Int = 0, val set: Double = 10.0)

    /** Glucose is 120 for half a day from each noon, or as [glucose] says, and the pump's history starts on day [since]. */
    private fun analysis(
        meals: List<Meal>, ratios: String = "[[0, 0.8, 50, 10.0, 110]]", since: Int = -100, glucose: (day: Int, minute: Int) -> Double = { _, _ -> 120.0 },
        entries: List<List<Any?>> = emptyList(), answers: List<List<Any?>> = emptyList(),
    ): List<BlockRatio> = carbRatioAnalysis(History { sql, _ ->
        when (sql.substringAfter(" FROM ").substringBefore(' ')) {
            "basal_events" -> listOf(listOf("${at(since)}", "profileDelivery", 5.0, 0.8, 0.8))
            "cgm_readings" -> meals.map { it.day }.distinct().flatMap { day -> (0..720 step 5).map { listOf("${at(day, it)}", glucose(day, it)) } }
            "profile_settings" -> listOf(listOf("${at(-200)}", 0L, "", 0L, ratios, null, null, null, null))
            "bolus_events" -> meals.map { meal ->
                arrayOfNulls<Any?>(18).also { it[0] = "${at(meal.day, meal.minute)}"; it[1] = "Completed"; it[2] = meal.units; it[4] = meal.carbs; it[5] = 120.0; it[15] = meal.set }.toList()
            }
            "carb_entries" -> entries
            "prompt_responses" -> answers
            else -> emptyList()
        }
    })

    private fun entry(day: Int, minute: Int, grams: Double?, source: String = "manual") =
        listOf(minute.toLong(), "${at(day, minute)}", grams, if (grams == null) "unknown" else "exact", source, null, "${at(day, minute)}")

    @Test
    fun mealsThatTookLessInsulinThanTheRatioGivesRaiseItHalfWay() {
        val block = analysis((1..8).map { Meal(it) }).single()
        assertEquals(Estimate(12.0, 12.0, 12.0, 8), block.measured)
        assertEquals(11.0, block.suggested!!, 0.0)
        assertTrue(block.enough && block.disagrees && block.moves)
        assertEquals((1..8).map { at(it) }, block.runs.map { it.run.t })
        assertEquals(384.0, block.carbs, 0.0)
    }

    @Test
    fun aRatioMovesNoMoreThanAFifthAtOnce() {
        assertEquals(12.0, analysis((1..8).map { Meal(it, carbs = 80.0) }).single().suggested!!, 0.0)
        assertEquals(8.0, analysis((1..8).map { Meal(it, carbs = 20.0) }).single().suggested!!, 0.0)
    }

    @Test
    fun fewMealsAreMeasuredButMoveNothing() {
        val seven = analysis((1..7).map { Meal(it) }).single()
        assertEquals(12.0, seven.measured.value!!, 0.0)
        assertFalse(seven.enough || seven.moves)
        val two = analysis((1..2).map { Meal(it) }).single()
        assertEquals(listOf(null, null, null, 2), listOf(two.measured.value, two.suggested, two.fromGlucose, two.runs.size))
        assertFalse(two.disagrees)
    }

    @Test
    fun aRatioMovesOnlyOnceTheHistoryIsNinetyDaysLong() {
        // The last reading is at midnight after the eighth meal.
        assertTrue(analysis((1..8).map { Meal(it) }, since = -82).single().moves)
        assertFalse(analysis((1..8).map { Meal(it) }, since = -81).single().moves)
    }

    @Test
    fun onlyTheLastNinetyDaysCount() {
        assertEquals(8, analysis(listOf(Meal(-82, carbs = 200.0)) + (1..8).map { Meal(it) }).single().runs.size)
        assertEquals(9, analysis(listOf(Meal(-81, carbs = 200.0)) + (1..8).map { Meal(it) }).single().runs.size)
    }

    @Test
    fun mealsThatAreAsOftenOverAsUnderMoveNothing() {
        val block = analysis((1..12).map { Meal(it, carbs = if (it % 2 == 0) 44.0 else 36.0) }).single()
        assertTrue(block.enough)
        assertFalse(block.disagrees || block.moves)
    }

    private val twoRatios = "[[0, 0.8, 50, 10.0, 110], [900, 0.8, 50, 8.0, 110]]"

    @Test
    fun aRunOverTwoRatiosSaysSomethingOfBothWhereOthersTellThemApart() {
        val together = (1..9).flatMap { listOf(Meal(it), Meal(it, carbs = 30.0, units = 5.0, minute = 240, set = 8.0)) }
        assertEquals("one share alone tells nothing", listOf(null, null), analysis(together, twoRatios).map { it.measured.value })
        val (early, late) = analysis(together + (10..14).map { Meal(it) }, twoRatios)
        assertEquals(12.0, early.measured.value!!, 1e-9)
        assertEquals(6.0, late.measured.value!!, 1e-9)
        assertEquals(14, early.runs.size)
        assertTrue("five and nine parts of 48 in 78", early.enough)
        assertFalse("nine parts of 30 in 78 are three and a half", late.enough)
        assertEquals(270.0, late.carbs, 0.0)
    }

    @Test
    fun whatComesFromTheChangeInGlucoseIsKnown() {
        val block = analysis((1..8).map { Meal(it, carbs = 40.0) }, glucose = { _, minute -> if (minute < 285) 120.0 else 170.0 }).single()
        assertEquals("a rise of one unit's worth", 8.0, block.measured.value!!, 0.0)
        assertEquals("of that unit, each gram's part", 1.0 / 40, block.fromGlucose!!, 1e-12)
    }

    private val lows = { day: Int, minute: Int -> if (day >= 7 && minute == 120) 60.0 else 120.0 }

    @Test
    fun lowsAreCountedAndHoldNoSuggestionBack() {
        val block = analysis((1..8).map { Meal(it, carbs = 32.0) }, glucose = lows).single()
        assertEquals(listOf(at(7, 120), at(8, 120)), block.lows.map { it.t })
        assertEquals(2, block.lowDays)
        assertTrue(block.lowsRecur)
        assertEquals("more insulin for each gram", 9.0, block.suggested!!, 0.0)
        assertTrue(block.moves)
        val said = listOf(listOf(1L, "low", "${at(8, 120)}", "false-low", null, "${at(8, 140)}"))
        assertFalse("one of them was the sensor's", analysis((1..8).map { Meal(it) }, glucose = lows, answers = said).single().lowsRecur)
    }

    @Test
    fun carbsThatTreatedALowCountOnceWhetherTheirRunIsReadOrNot() {
        val read = analysis((1..8).map { Meal(it) }, entries = listOf(entry(3, 100, 10.0))).single()
        assertEquals(listOf(10.0, 0), listOf(read.treatedWith, read.headedOff.size))
        val snack = analysis((1..8).map { Meal(it) }, entries = listOf(entry(3, 100, 10.0), entry(3, 200, 15.0, "rise-prompt"))).single()
        assertEquals(7, snack.runs.size)
        assertEquals(listOf(10.0, listOf(at(3, 100))), listOf(snack.treatedWith, snack.headedOff.map { it.entry.t }))
        assertEquals("no amount", 0.0, analysis((1..8).map { Meal(it) }, entries = listOf(entry(3, 100, null))).single().treatedWith, 0.0)
    }

    @Test
    fun anEmptyHistoryHasNoRatiosAndARatioOfZeroIsNone() {
        assertEquals(emptyList<BlockRatio>(), carbRatioAnalysis(History { _, _ -> emptyList() }))
        val zero = analysis((1..8).map { Meal(it) }, ratios = "[[0, 0.8, 50, 0.0, 110]]").single()
        assertNull(zero.block.ratio)
        assertEquals(listOf(null, null, 0), listOf(zero.measured.value, zero.suggested, zero.runs.size))
    }
}
