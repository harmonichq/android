package com.harmonichq.analysis.meals

import com.harmonichq.analysis.rows.BasalEvent
import com.harmonichq.analysis.rows.BolusEvent
import com.harmonichq.analysis.rows.CgmReading
import com.harmonichq.analysis.rows.Database
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.WallTime
import com.harmonichq.analysis.rules.Meal
import com.harmonichq.analysis.rules.Silence
import com.harmonichq.analysis.rules.Windows
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The edges of the rules, which a history seldom lands on. That they give Python's answers is the comparison's to show. */
class MealsTest {
    private val noon = WallTime.parse("2026-12-01 12:00:00")
    private fun at(minutes: Int) = noon + minutes.minutes

    /** Glucose every five minutes: at 100 until [from], then up by [step] at each reading. */
    private fun rising(step: Double, from: Int = -20, start: Double = 100.0) =
        (-120..180 step 5).map { CgmReading(at(it), start + maxOf(0, (it - from) / 5) * step) }

    private fun bolus(minutes: Int, carbs: Double? = 30.0, completion: String? = "Completed") = BolusEvent(at(minutes), completion = completion, units = 3.0, carbs = carbs)
    private fun suspend(minutes: Int, rate: Double? = 0.0, programmed: Double? = 0.8, type: String = "algorithmDelivery") = BasalEvent(at(minutes), type, 5.0, rate, programmed)

    private fun late(readings: List<CgmReading> = rising(10.0), basal: List<BasalEvent> = emptyList(), boluses: List<BolusEvent> = emptyList()) =
        lateBolus(Meal(listOf(bolus(0))), readings, basal, (boluses + bolus(0)).sortedBy { it.t }).silence

    private fun missed(basal: List<BasalEvent> = emptyList(), boluses: List<BolusEvent> = emptyList(), rebound: Boolean = false, readings: List<CgmReading> = rising(10.0)) =
        missedMeal(noon, readings, basal, boluses, rebound).silence

    @Test
    fun aBolusIntoARiseThatRunsHighIsLate() {
        assertEquals(null, late())
        assertEquals(Silence.DID_NOT_HAPPEN, late(rising(5.0)))
        assertEquals(null, late(rising(5.1)))
        assertEquals(Silence.TOO_FEW_READINGS, late(rising(10.0).filter { it.t <= at(-15) || it.t > noon }))
        assertEquals(LateBolus(null, 2.0, 140.0), lateBolus(Meal(listOf(bolus(0))), rising(10.0), emptyList(), listOf(bolus(0))))
    }

    @Test
    fun theGlucoseAtTheBolusIsTheNearest() {
        fun without(vararg minutes: Int) = rising(10.0).filter { reading -> minutes.none { reading.t == at(it) } }
        assertEquals(LateBolus(null, 2.0, 130.0), lateBolus(Meal(listOf(bolus(0))), without(0, 5), emptyList(), listOf(bolus(0))))
        assertEquals(LateBolus(null, 2.0, 120.0), lateBolus(Meal(listOf(bolus(0))), without(-5, 0, 5, 10), emptyList(), listOf(bolus(0))))
    }

    @Test
    fun aMealThatIsHighBeforeOrStaysInRangeIsNotLate() {
        assertEquals(null, late(rising(10.0, start = 210.0)))
        assertEquals(Silence.ALREADY_HIGH, late(rising(10.0, start = 210.1)))
        assertEquals(Silence.STAYED_IN_RANGE, late(rising(10.0).map { it.copy(bg = minOf(it.bg!!, 180.0)) }))
        assertEquals(null, late(rising(10.0).map { it.copy(bg = minOf(it.bg!!, 180.1)) }))
        // The peak is the highest up to the next meal, and more of the same food at 30 minutes is no next one.
        assertEquals(listOf(Silence.STAYED_IN_RANGE, null), listOf(31, 30).map { late(rising(5.1), boluses = listOf(bolus(it))) })
        assertEquals(Silence.TOO_FEW_READINGS, late(rising(10.0).filter { it.t <= noon }))
    }

    @Test
    fun aBolusWithCarbsInTheHourBeforeOwnsTheRise() {
        assertEquals(listOf(null, Silence.EARLIER_BOLUS, Silence.EARLIER_BOLUS), listOf(-61, -60, -1).map { late(boluses = listOf(bolus(it, 1.0))) })
        assertEquals(listOf(null, null, null), listOf(bolus(-40, 0.0), bolus(-40, null), bolus(-40, completion = "Stopped")).map { late(boluses = listOf(it)) })
    }

    @Test
    fun aLowOrASuspendJustBeforeExplainsARise() {
        fun low(minutes: Int, bg: Double) = rising(10.0).map { if (it.t == at(minutes)) it.copy(bg = bg) else it }
        assertEquals(listOf(null, Silence.EXPLAINED, null), listOf(low(-95, 70.0), low(-90, 70.0), low(-90, 70.1)).map(::late))
        assertEquals(listOf(null, Silence.EXPLAINED, Silence.EXPLAINED), listOf(-91, -90, 0).map { late(basal = listOf(suspend(it))) })
        // It has to have ended: a record up to 15 minutes on is the same suspend.
        assertEquals(listOf(null, Silence.EXPLAINED), listOf(5, 6).map { late(basal = listOf(suspend(-10), suspend(it))) })
        assertEquals(null, late(basal = listOf(suspend(-10, rate = 0.1), suspend(-10, programmed = 0.0), suspend(-10, programmed = null), suspend(-10, rate = null))))
        assertEquals(Silence.EXPLAINED, late(basal = listOf(suspend(-10, null, null, "algorithmDelivery (control-iq suspension)"))))
    }

    @Test
    fun aRiseWithNoBolusBeforeItIsAMissedMeal() {
        assertEquals(null, missed())
        assertEquals(Silence.DID_NOT_HAPPEN, missed(readings = rising(5.0)))
        assertEquals(Silence.TOO_FEW_READINGS, missed(readings = emptyList()))
        assertEquals(Silence.EXPLAINED, missed(basal = listOf(suspend(-10))))
        assertEquals(listOf(null, Silence.DID_NOT_HAPPEN, null, null, Silence.DID_NOT_HAPPEN), listOf(bolus(-151), bolus(-150), bolus(0), bolus(-10, 9.9), bolus(-10, 10.0)).map { missed(boluses = listOf(it)) })
        assertEquals(listOf(Silence.EXPLAINED, Silence.DID_NOT_HAPPEN), listOf(bolus(-151), bolus(-150)).map { missed(boluses = listOf(it), rebound = true) })
    }

    // A meal at noon of the last day, unless it says how many days before.
    private class Eaten(val carbs: Double, val climb: Double, val daysBefore: Int = 0, val start: Double = 100.0)

    private fun history(vararg meals: Eaten, readings: List<CgmReading> = emptyList()): Database {
        val glucose = readings.ifEmpty {
            meals.flatMap { meal -> (-30..180 step 5).map { CgmReading(at(it) - meal.daysBefore.days, meal.start + when { it <= 0 -> 0.0; it == 60 -> meal.climb; else -> meal.climb / 2 }) } }.sortedBy { it.t }
        }
        val boluses = meals.map { bolus(0, it.carbs).copy(t = noon - it.daysBefore.days) }.sortedBy { it.t }
        return Database().apply {
            glucose.distinctBy { it.t }.forEach { add("cgm_readings", "t" to "${it.t}", "bg" to it.bg) }
            boluses.forEach { add("bolus_events", "t" to "${it.t}", "completion" to it.completion, "insulin" to it.units, "carbs" to it.carbs) }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun sizes(history: Rows, days: Int = 14) = mealSize(Windows(history)).getValue(days)["sizes"] as List<Map<String, Any?>>
    private fun counts(history: Rows, days: Int = 14) = sizes(history, days).map { it["count"] }
    private fun line(count: Int?, median: Double?, p25: Double?, p75: Double?) =
        mapOf("median" to median, "p25" to p25, "p75" to p75) + if (count == null) emptyMap() else mapOf("count" to count)

    @Test
    fun aMealIsOfItsSizeByItsCarbs() {
        assertEquals(listOf(1, 0, 0, 0), counts(history(Eaten(24.9, 50.0))))
        assertEquals(listOf(0, 1, 0, 0), counts(history(Eaten(25.0, 50.0))))
        assertEquals(listOf(0, 0, 1, 0), counts(history(Eaten(40.0, 50.0))))
        assertEquals(listOf(0, 0, 0, 1), counts(history(Eaten(60.0, 50.0))))
    }

    @Test
    fun aSizeHasTheMiddleAndTheMiddleHalfOfItsClimbs() {
        val sizes = sizes(history(Eaten(30.0, 40.0), Eaten(30.0, 60.0, 1), Eaten(30.0, 100.0, 2), Eaten(70.0, 80.0, 3)))
        assertEquals(mapOf("carbs_from" to 25, "carbs_to" to 40, "count" to 3, "climb" to line(null, 60.0, 50.0, 80.0), "at_3h" to line(3, 30.0, 25.0, 40.0)), sizes[1])
        assertEquals(mapOf("carbs_from" to 60, "carbs_to" to null, "count" to 1, "climb" to line(null, 80.0, 80.0, 80.0), "at_3h" to line(1, 40.0, 40.0, 40.0)), sizes[3])
        assertEquals(mapOf("carbs_from" to null, "carbs_to" to 25, "count" to 0, "climb" to line(null, null, null, null), "at_3h" to line(0, null, null, null)), sizes[0])
    }

    @Test
    fun onlyAMealFromInRangeWithGlucoseFlatBeforeItCounts() {
        assertEquals(1, counts(history(Eaten(30.0, 50.0, start = 180.0)))[1])
        assertEquals(0, counts(history(Eaten(30.0, 50.0, start = 180.1)))[1])
        assertEquals(1, counts(history(Eaten(30.0, 0.0), readings = rising(5.0)))[1])
        assertEquals(0, counts(history(Eaten(30.0, 0.0), readings = rising(5.1)))[1])
        // The three hours need a reading near their end.
        val gone = sizes(history(Eaten(30.0, 0.0), readings = rising(5.0).filter { it.t < at(165) }))[1]
        assertEquals(1 to line(0, null, null, null), gone["count"] to gone["at_3h"])
    }

    @Test
    fun aWindowIsItsWholeDaysUpToTheLastReadings() {
        val history = history(Eaten(30.0, 50.0), Eaten(30.0, 50.0, 13), Eaten(30.0, 50.0, 14), Eaten(30.0, 50.0, 89), Eaten(30.0, 50.0, 90))
        assertEquals(listOf(2, 3, 4), Windows.DAYS.map { counts(history, it)[1] })
        assertEquals(listOf(0, 0, 0, 0), counts(Database()))
    }

    /** At 100 until noon, 150 at an hour, 120 at two and 110 at three. */
    private fun oneMeal(vararg readings: Pair<Int, Double?>) =
        ((-30..0 step 5).map { it to 100.0 } + listOf(60 to 150.0, 120 to 120.0, 180 to 110.0)).toMap().plus(readings).toSortedMap().map { (minutes, bg) -> CgmReading(at(minutes), bg) }

    @Test
    fun aMealEndsAtTheNextOne() {
        fun of(next: Int) = history(Eaten(30.0, 0.0), readings = oneMeal(90 to 170.0))
            .add("bolus_events", "t" to "${at(next)}", "completion" to "Completed", "insulin" to 5.0, "carbs" to 70.0).let { sizes(it)[1] }
        assertEquals(line(null, 50.0, 50.0, 50.0) to line(0, null, null, null), of(80).let { it["climb"] to it["at_3h"] })
        assertEquals(line(null, 70.0, 70.0, 70.0) to line(0, null, null, null), of(180).let { it["climb"] to it["at_3h"] })
        assertEquals(line(null, 70.0, 70.0, 70.0) to line(1, 10.0, 10.0, 10.0), of(181).let { it["climb"] to it["at_3h"] })
    }

    @Test
    fun aReadingStandsForFifteenMinutes() {
        fun later(last: Int) = sizes(history(Eaten(30.0, 0.0), readings = oneMeal().filter { it.t < at(130) } + CgmReading(at(last), 90.0)))[1]["at_3h"]
        assertEquals(listOf(line(0, null, null, null), line(1, -10.0, -10.0, -10.0)), listOf(164, 165).map(::later))
    }

    @Test
    fun aLowThatWasNotRealIsLeftOut() {
        val fallsAtTheEnd = oneMeal(170 to 60.0, 175 to 60.0, 180 to 60.0)
        fun threeHours(answer: String) = sizes(history(Eaten(30.0, 0.0), readings = fallsAtTheEnd)
            .add("prompt_responses", "detector" to "low", "anchor_t" to "${at(170)}", "answer" to answer, "answered_at" to "${at(190)}"))[1]["at_3h"]
        assertEquals(listOf(line(1, -40.0, -40.0, -40.0), line(0, null, null, null)), listOf("no", "false-low").map(::threeHours))
    }

    @Test
    fun theLastDayIsTheLastReadingsWithAValueOrWithout() {
        val history = history(Eaten(30.0, 50.0, 13))
        assertEquals(listOf(1, 1, 0), listOf(-13, 0, 1).map { day ->
            counts(history.apply { if (day > -13) add("cgm_readings", "t" to "${at(400) + day.days}", "bg" to null) })[1]
        })
    }

    @Test
    fun theLastDayIsNotOfAReadingThatIsJoinedToTheOneBeforeMidnight() {
        // A meal on the first day of the window that ends on the day of noon.
        fun counted(vararg after: Int) = counts(history(Eaten(30.0, 50.0, 13)).apply {
            add("cgm_readings", "t" to "${at(12 * 60) - 30.seconds}", "bg" to 100.0)
            after.forEach { add("cgm_readings", "t" to "${at(12 * 60) + it.seconds}", "bg" to 100.0) }
        })[1]
        assertEquals(listOf(1, 1, 0), listOf(counted(), counted(20), counted(20, 200)))
    }

    @Test
    fun aMealBegunBeforeAWindowIsNotInIt() {
        fun counted(first: Int): List<Any?> {
            val midnight = -89 * 24 * 60 - 12 * 60
            val store = history(Eaten(30.0, 50.0), readings = oneMeal() + (-60..240 step 5).map { CgmReading(at(midnight + it), 100.0) })
            for (minutes in listOf(first, first + 20)) {
                store.add("bolus_events", "t" to "${at(midnight + minutes)}", "completion" to "Completed", "insulin" to 5.0, "carbs" to 35.0)
            }
            return counts(store, 90)
        }
        assertEquals(listOf(listOf<Any?>(0, 1, 0, 0), listOf<Any?>(0, 1, 0, 1)), listOf(-10, 0).map(::counted))
    }
}
