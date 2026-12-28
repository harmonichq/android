package com.harmonichq.data

import com.harmonichq.data.PreBolusRecord.Line
import com.harmonichq.data.SentBoluses.Sent
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the phone's own records say of each bolus it sent. Made-up times and doses. */
class SentBolusesTest {
    private val t = 1_780_000_000_000L
    private fun panel(t: Long, carbs: Int, forCarbs: Int, offered: Int, typed: Int?) =
        """{"t":$t,"what":"panel","kind":"bolus","bolusId":"b","firstOutcome":"sent","offered":$offered,"typed":$typed,"correction":true,"quote":{"carbs":$carbs,"bloodSugar":190,"hundredths":$offered,"forCarbs":$forCarbs}}"""

    @Test fun thePanelsBolusHasItsQuote() {
        assertEquals(listOf(Sent(t, 400, 30, 400, 300), Sent(t, 450, 30, 400, 300)),
            SentBoluses.of(listOf(panel(t, 30, 300, 400, null), panel(t, 30, 300, 400, 450)), emptyList()))
    }

    @Test fun aDeliveredSuggestionIsNoneForCarbs() {
        val lines = listOf(
            """{"t":$t,"kind":"offered","hundredths":30}""",
            """{"t":$t,"kind":"delivered","hundredths":30,"outcome":"sent","bolusId":"b"}""",
            """{"t":$t,"kind":"delivered","hundredths":30,"outcome":"sent","bolusId":"c","asked":50}""",
            """{"t":$t,"what":"carbs","kind":"offered","grams":15}""",
            """{"t":$t,"kind":"deliv""",
        )
        assertEquals(listOf(Sent(t, 30, 0, 30, 0), Sent(t, 50, 0, 30, 0)), SentBoluses.of(lines, emptyList()))
    }

    @Test fun aPreBolusAndItsFinishHaveWhatWasTakenOff() {
        val later = t + 18 * 60_000L
        val lines = listOf(panel(t + 50, 0, 0, 308, null), panel(later + 50, 45, 450, 412, 420))
        val book = listOf(Line("start", "p1", t, 308, 80, 88), Line("ended", "p1", t + 9), Line("finish", "p1", later, 420, carbs = 45, preBolusLine = 88, minutes = 18))
        assertEquals(listOf(Sent(t + 50, 308, 0, 308, 0, -88), Sent(later + 50, 420, 45, 412, 450, 88)), SentBoluses.of(lines, book))
        // A suggestion's part below target was for the meal, too.
        val suggestion = """{"t":${t + 60_000},"kind":"delivered","hundredths":30,"outcome":"sent","bolusId":"b2","asked":50,"belowTarget":18}"""
        assertEquals("of the size worked out, as the parts are", listOf(Sent(t + 60_000, 50, 0, 30, 0, -18)), SentBoluses.of(listOf(suggestion), listOf(Line("suggested", "p1", t + 60_000, 50, belowTarget = 38, bolusId = "b2"))))
        // The watch's, of which only this record has a line.
        assertEquals(listOf(Sent(t, 308, 0, taken = -88), Sent(later, 420, 45, taken = 88)), SentBoluses.of(emptyList(), book))
    }
}
