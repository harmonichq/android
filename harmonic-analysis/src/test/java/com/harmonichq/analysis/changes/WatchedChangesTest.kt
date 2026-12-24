package com.harmonichq.analysis.changes

import com.harmonichq.analysis.rows.DayPart
import com.harmonichq.analysis.rows.History
import com.harmonichq.analysis.rows.Parameter
import com.harmonichq.analysis.rows.Profile
import com.harmonichq.analysis.rows.ProfileSegment
import com.harmonichq.analysis.rows.Rows
import com.harmonichq.analysis.rows.Snapshot
import com.harmonichq.analysis.rows.WallTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** Which changes are and were watched. [changesAnswers] is for holding them to Python's answers on whole histories. */
class WatchedChangesTest {
    private val change = WallTime.parse("2026-12-01 09:00:00")

    private fun settings(at: WallTime, vararg basal: Pair<Int, Double>, active: Int = 0, ratio: Double = 10.0) = Snapshot(
        at, active, listOf(Profile(0, basal.map { (start, rate) -> ProfileSegment(start, rate, 50, ratio, 110) }), Profile(1, listOf(ProfileSegment(0, 0.5, 50, 10.0, 110)))),
    )

    private fun moved(vararg snapshots: Snapshot) = pumpChanges(snapshots.toList()).map { it.moved }

    @Test
    fun aChangeSaysWhichPartOfTheDayMoved() {
        val before = settings(change - 1.hours, 0 to 0.8, 360 to 1.0, 1320 to 0.8)
        assertEquals(listOf(mapOf(Parameter.BASAL_RATE to listOf(Moved(DayPart(360, 1320), 1.0, 0.9)))), moved(before, settings(change, 0 to 0.8, 360 to 0.9, 1320 to 0.8)))
        assertEquals("over midnight", listOf(mapOf(Parameter.BASAL_RATE to listOf(Moved(DayPart(1320, 360), 0.8, 0.7)))), moved(before, settings(change, 0 to 0.7, 360 to 1.0, 1320 to 0.7)))
        assertEquals("until midnight", listOf(mapOf(Parameter.BASAL_RATE to listOf(Moved(DayPart(1320, 0), 0.8, 0.7)))), moved(before, settings(change, 0 to 0.8, 360 to 1.0, 1320 to 0.7)))
        assertEquals("a segment more, with the same rate", emptyList<Any>(), moved(before, settings(change, 0 to 0.8, 360 to 1.0, 720 to 1.0, 1320 to 0.8)))
    }

    @Test
    fun anotherProfileIsAChangeEvenWithNothingToCompare() {
        val before = settings(change - 1.hours, 0 to 0.8)
        assertEquals(listOf(mapOf(Parameter.BASAL_RATE to listOf(Moved(DayPart(0, 1440), 0.8, 0.5)))), moved(before, settings(change, 0 to 0.8, active = 1)))
        val gone = settings(change, 0 to 0.8, active = 1).let { now -> now.copy(profiles = now.profiles.drop(1)) }
        assertEquals(listOf(emptyMap<Parameter, List<Moved>>()), moved(before, gone))
    }

    private fun halfHour(slot: Int, id: String = "$slot", at: WallTime = change, before: Double = 0.8, after: Double = 0.7, ending: Ending? = null) =
        Trial(id, Parameter.BASAL_RATE, slot, null, null, at, before, after, null, ending)

    private fun each(trials: List<Trial>, vararg snapshots: Snapshot) = oneEach(trials, snapshots.toList()).map { Triple(it.trial.id, it.trial.block, it.ids) }

    @Test
    fun halfHoursThatChangedTogetherAreOneChange() {
        val run = listOf(halfHour(1410), halfHour(0, at = change + 12.hours), halfHour(30, at = change + 30.hours))
        assertEquals(listOf(Triple("1410", DayPart(1410, 60), listOf("1410", "0", "30"))), each(run))
        assertEquals("more than a day apart, or to another rate", 3, each(listOf(halfHour(0), halfHour(30, at = change + 25.hours), halfHour(60, at = change + 25.hours, after = 0.6))).size)
        assertEquals("all day", listOf<DayPart?>(null), each(List(48) { halfHour(it * 30) }).map { it.second })
        val byHand = Ending(HowEnded.BY_HAND, change + 20.days, emptyMap())
        assertEquals("the one ended by hand is shown", listOf("30"), each(listOf(halfHour(0), halfHour(30, ending = byHand))).map { it.first })
    }

    @Test
    fun aHalfHourThatTheSettingsShowHasThePartOfTheDayThatTheyShow() {
        val settings = arrayOf(settings(change - 1.hours, 0 to 0.8, 360 to 1.0), settings(change, 0 to 0.7, 360 to 1.0))
        assertEquals(listOf(Triple("0", DayPart(0, 360), listOf("0"))), each(listOf(halfHour(0)), *settings))
        assertEquals("another rate", listOf<DayPart?>(null), each(listOf(halfHour(0, after = 0.6)), *settings).map { it.second })
        assertEquals("two settings at once", listOf<DayPart?>(null), each(listOf(halfHour(0)), settings[0], settings(change, 0 to 0.7, 360 to 1.0, ratio = 9.0)).map { it.second })
    }

    /** Readings on the first [days] days since the change, but for those in [none]. Now is the last basal record, [now] days since it. */
    private fun watched(
        days: Int, now: Int = days, none: IntRange = IntRange.EMPTY, revision: Long = 7, ending: String = "{}", watched: String? = "one", every: Int = 1440,
        saved: List<String> = listOf(""""id": "one", "parameter": "target_bg", "slot": null"""),
    ): WatchedChanges {
        val rows = Rows { sql, _ ->
            when {
                "FROM follow_up_records" in sql -> saved.map { listOf("""{$it, "changed_at": "$change", "before": 110.0, "after": 100.0, "ending": $ending}""") }
                "FROM follow_up_frontier" in sql -> listOf(listOf(watched, 7L))
                "FROM input_data_revision" in sql -> listOf(listOf(revision))
                sql.startsWith("SELECT max(t) FROM (") -> listOf(listOf("${change + now.days}"))
                "FROM cgm_readings" in sql -> (every..days * 1440 step every).filter { it / 1440 !in none }.map { listOf("${change + it.minutes}", 120.0, null) }
                else -> emptyList()
            }
        }
        return watchedChanges(rows, History(rows))
    }

    @Test
    fun aChangeIsCompleteWithFourteenDaysOfReadings() {
        fun of(watched: WatchedChanges) = watched.all.single().run { days to complete }
        assertEquals(13 to false, of(watched(13)))
        assertEquals(14 to true, of(watched(14)))
        assertEquals("days without a reading do not count", 13 to false, of(watched(18, none = 3..7)))
        assertEquals("nor do those after the fourteenth", 14 to true, of(watched(24, none = 3..7)))
        assertEquals("two whole weeks, from nine o'clock to nine", 15 to true, of(watched(20, every = 60)))
        assertEquals("nor any after four weeks", 13 to false, of(watched(40, none = 3..17)))
    }

    @Test
    fun theChangeWatchedNowCanBeEndedOnceItIsComplete() {
        assertEquals("one", watched(13).active?.trial?.id)
        assertFalse(watched(13).canEnd)
        assertTrue(watched(14).canEnd)
        assertFalse("something was written since", watched(14, revision = 8).canEnd)
        assertNull("four weeks have passed", watched(14, now = 28).active)
        assertNull(watched(14, ending = """{"kind": "user_finished", "effective_at": "${change + 14.days}"}""").active)
        assertNull(watched(14, watched = null).active)
        val halfHours = listOf(0, 30).map { """"id": "$it", "parameter": "basal_rate", "slot": "00:${"$it".padStart(2, '0')}"""" }
        assertEquals("by the name of another half hour of it", "0", watched(14, watched = "30", saved = halfHours).active?.trial?.id)
    }

    @Test
    fun theVerdictsOfAnEndedChangeAreRead() {
        val ending = """{"kind": "superseded", "effective_at": "${change + 9.days}", "assessment": {"outcomes": [{"key": "tir", "assessment": {"state": "favorable"}}, {"key": "mean", "assessment": {"state": "context"}}]}}"""
        assertEquals(Ending(HowEnded.SUPERSEDED, change + 9.days, mapOf(Figure.IN_RANGE to Verdict.BETTER, Figure.MEAN to Verdict.NONE)), watched(20, ending = ending).all.single().trial.ending)
    }
}
