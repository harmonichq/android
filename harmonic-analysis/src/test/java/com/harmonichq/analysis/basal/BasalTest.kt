package com.harmonichq.analysis.basal

import com.harmonichq.analysis.estimates.Verdict
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.WallTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/** What the nights say of the basal rate. [basalAnswers] is for holding it to Python's answers on a whole history. */
class BasalTest {
    private val midnight = WallTime.parse("2026-12-01 00:00:00")

    private fun at(night: Int, minute: Int) = midnight + night.days + minute.minutes

    /** Nights from 00:00 to 02:00 with level glucose, by number, at the rate [given] with [set] in the profile. */
    private fun history(
        nights: IntRange, given: (night: Int) -> Double, set: (night: Int) -> Double = { 0.8 }, glucose: (night: Int, minute: Int) -> Double = { _, _ -> 110.0 },
        settings: Double? = 0.8, boluses: List<List<Any?>> = emptyList(), carbs: List<List<Any?>> = emptyList(), answers: List<List<Any?>> = emptyList(), events: List<List<Any?>> = emptyList(),
        last: WallTime = at(nights.last, 120),
    ) = History { sql, _ ->
        fun <T> each(row: (Int, Int) -> T) = nights.flatMap { night -> (0..120 step 5).filter { at(night, it) <= last }.map { row(night, it) } }
        when (sql.substringAfter(" FROM ").substringBefore(' ')) {
            "basal_events" -> each { night, minute -> listOf("${at(night, minute)}", "algorithmDelivery", 5.0, given(night), set(night)) }
            "cgm_readings" -> each { night, minute -> listOf("${at(night, minute)}", glucose(night, minute)) }
            "profile_settings" -> if (settings == null) emptyList() else listOf(listOf("${at(-90, 0)}", 0L, "", 0L, "[[0, $settings, 50, 10.0, 110]]", null, null, null, null))
            "bolus_events" -> boluses
            "carb_entries" -> carbs
            "prompt_responses" -> answers
            "pump_events" -> events
            else -> emptyList()
        }
    }

    /** The half hour from 01:00, in the middle of what each night has. */
    private fun atOne(history: History, days: Int = 30, joinAgreeing: Boolean = false) = basalAnalysis(history, days, joinAgreeing)[2]

    @Test
    fun nightsThatTookMoreThanTheSetRateRaiseIt() {
        val slot = atOne(history(1..12, given = { 0.9 }))
        assertEquals(listOf(0.8, 0.9, 0.9), listOf(slot.set, slot.measured.value, slot.step.rate))
        assertEquals(Verdict.RAISE, slot.step.verdict)
        assertEquals((1..12).map { SteadyNight(at(it, 0).day, 0.9, 110.0, 110.0) }, slot.nights)
        assertEquals("nothing in the afternoon", Verdict.NO_DATA, basalAnalysis(history(1..12, given = { 0.9 }), 30, false)[30].step.verdict)
    }

    @Test
    fun aRateMovesOnlyWhereTheNightsAgree() {
        assertEquals("seven are too few", Verdict.INSUFFICIENT, atOne(history(1..7, given = { 0.9 })).step.verdict)
        assertEquals(Verdict.INSUFFICIENT, atOne(history(1..12, given = { if (it % 3 == 0) 0.7 else 0.9 })).step.verdict)
        // Each night is held to the rate that its own profile had.
        assertEquals(Verdict.INSUFFICIENT, atOne(history(1..12, given = { 0.9 }, set = { if (it % 3 == 0) 1.0 else 0.8 }), days = 30).step.verdict)
    }

    @Test
    fun onlyTheDaysAskedForCount() {
        assertEquals(12, atOne(history(1..12, given = { 0.9 })).nights.size)
        assertEquals("from 02:00 on the second to 02:00 on the twelfth", (3..12).map { at(it, 0).day }, atOne(history(1..12, given = { 0.9 }), days = 10).nights.map { it.day })
    }

    @Test
    fun onlyTheNightsSinceTheRateWasSetCountUnlessThoseBeforeAgree() {
        fun of(before: Double, since: Double, change: Int, join: Boolean) =
            atOne(history(1..20, given = { if (it < change) before else since }, set = { if (it < change) 0.7 else 0.8 }), joinAgreeing = join).nights.size
        assertEquals(10, of(0.9, 0.9, change = 11, join = false))
        assertEquals(20, of(0.9, 0.9, change = 11, join = true))
        assertEquals("they do not agree", 10, of(0.6, 0.9, change = 11, join = true))
        assertEquals("two nights are too few to tell", 2, of(0.9, 0.9, change = 19, join = true))
        assertEquals(20, of(0.9, 0.9, change = 18, join = true))
    }

    private val lowNights = { night: Int, minute: Int -> if (night >= 11 && minute == 70) 60.0 else 110.0 }

    @Test
    fun lowsOnTwoNightsLowerTheRate() {
        val slot = atOne(history(1..12, given = { 0.7 }, glucose = lowNights))
        assertEquals(listOf(at(11, 70), at(12, 70)), slot.lows.map { it.t })
        assertTrue(slot.lowsRecur)
        assertEquals(Verdict.LOWS_LOWER, slot.step.verdict)
        assertFalse(atOne(history(1..11, given = { 0.7 }, glucose = lowNights)).lowsRecur)
        assertEquals("one before the days asked for", listOf(at(12, 70)), atOne(history(1..12, given = { 0.7 }, glucose = lowNights), days = 1).lows.map { it.t })
    }

    @Test
    fun aFalseLowIsNoLow() {
        val said = listOf(listOf(1L, "low", "${at(12, 70)}", "false-low", null, "${at(12, 90)}"))
        val slot = atOne(history(1..12, given = { 0.7 }, glucose = lowNights, answers = said))
        assertEquals(listOf(at(11, 70)), slot.lows.map { it.t })
        assertFalse(slot.lowsRecur)
    }

    @Test
    fun aNightWithABolusStillActingIsLeftOut() {
        fun nights(boluses: List<List<Any?>>) = atOne(history(1..4, given = { 0.9 }, boluses = boluses), days = 3).nights.map { it.day - midnight.day }
        // Three days back from 02:00 on the fourth night is 02:00 on the first.
        assertEquals(listOf(2L, 3L, 4L), nights(emptyList()))
        val columns = arrayOfNulls<Any?>(18).toMutableList<Any?>()
        fun bolus(night: Int, minute: Int) = listOf(columns.also { it[0] = "${at(night, minute)}"; it[2] = 6.0 }.toList())
        assertEquals(listOf(3L, 4L), nights(bolus(2, -30)))
    }

    @Test
    fun aSiteChangeBegunBeforeTheDaysAskedForIsNoneInThem() {
        fun first(fills: List<WallTime>) =
            atOne(history(1..4, given = { 0.9 }, last = at(4, 30), events = fills.map { listOf("$it", "Site/Cartridge Change", null) }), days = 2).nights.first().day - midnight.day
        // Two days back from 00:30 on the fourth night is 00:30 on the second.
        assertEquals("the second fill is of the change before", 2L, first(listOf(at(2, 25), at(2, 45))))
        assertEquals(3L, first(listOf(at(2, 45))))
    }

    @Test
    fun carbsEnteredAfterTheLastReadingAreNotKnownYet() {
        fun nights(entered: WallTime) = atOne(history(1..12, given = { 0.9 }, carbs = listOf(listOf(1L, "${at(12, 60)}", 30.0, "exact", "manual", null, "$entered")))).nights.size
        assertEquals(11, nights(at(12, 100)))
        assertEquals(12, nights(at(12, 121)))
    }

    @Test
    fun withoutThePumpsSettingsTheSetRateIsTheLastThatItGaveBy() {
        val slots = basalAnalysis(history(1..12, given = { 0.9 }, set = { if (it < 12) 0.7 else 0.8 }, settings = null), 30, false)
        assertEquals(0.8, slots[2].set!!, 0.0)
        assertNull(slots[30].set)
        assertEquals(Verdict.NO_DATA, slots[30].step.verdict)
    }

    @Test
    fun anEmptyHistoryHasHalfHoursWithNothing() {
        assertTrue(basalAnalysis(History { _, _ -> emptyList() }, 30, true).all { it.nights.isEmpty() && it.set == null })
    }
}
