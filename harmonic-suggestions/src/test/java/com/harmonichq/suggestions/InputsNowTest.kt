package com.harmonichq.suggestions

import com.harmonichq.clock.PumpClock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.DriverManager
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.random.Random

/**
 * The rules' inputs when the phone's zone, daylight saving or the pump's clock changes (issue #181).
 * A made-up pump, whose log and store fill as the phone's do: the store's times are the phone's
 * wall clock when each row was written, with nothing to say which zone that was.
 */
class InputsNowTest {
    private val pacific = ZoneId.of("America/Los_Angeles")
    private val newYork = ZoneId.of("America/New_York")
    private val honolulu = ZoneId.of("Pacific/Honolulu")
    private val winter = Instant.parse("2026-12-21T23:00:00Z")

    /** Pacific clocks go back from 02:00 to 01:00, and forward from 02:00 to 03:00. */
    private val autumn = Instant.parse("2026-11-01T09:00:00Z")
    private val spring = Instant.parse("2026-03-08T10:00:00Z")

    private fun Instant.min(m: Long) = plus(Duration.ofMinutes(m))

    private val db = DriverManager.getConnection("jdbc:sqlite::memory:").also { db ->
        db.createStatement().use { s ->
            s.executeUpdate("create table bolus_events (seq_num integer primary key, t text not null, insulin real, carbs real, requested_insulin real)")
            s.executeUpdate("create table basal_events (seq_num integer primary key, t text not null, duration_mins real, basal_rate real)")
            s.executeUpdate("create table carb_entries (id integer primary key, t text not null, grams real)")
            s.executeUpdate("create table profile_settings (captured_at text, idp integer, active_idp integer, dia_min integer, segments_json text)")
            s.executeUpdate("insert into profile_settings values ('2026-01-01 08:00:00', 1, 1, 300, '[[0, 1.0, 40, 8.0, 110], [360, 1.5, 30, 6.0, 100]]')")
        }
    }

    @After
    fun close() = db.close()

    private val store = SuggestionHistory.Store { sql, args ->
        db.prepareStatement(sql).use { st ->
            args.forEachIndexed { i, a -> st.setString(i + 1, a) }
            st.executeQuery().use { rs -> buildList { while (rs.next()) add((1..rs.metaData.columnCount).map { rs.getObject(it) }) } }
        }
    }

    /** The phone in [phone], and the pump with its clock [offset] from UTC; both can change. */
    private inner class Pump(var offset: ZoneOffset, var phone: ZoneId) {
        val log = mutableMapOf<Long, PumpRecord>()
        var clock = PumpClock.unmeasured(phone)
        private var seq = 1000L

        fun wall(at: Instant) = at.epochSecond + offset.totalSeconds - 1199145600L
        /** The phone asks at [at], and every five minutes since it last did unless the clock was set since then. */
        fun ask(at: Instant) = apply {
            val last = clock.measuredAt
            if (last != null && asked == offset) generateSequence(last.min(5)) { it.min(5) }.takeWhile { it < at }.forEach(::measure)
            measure(at)
        }
        /** The phone asks at [at], the first time since it last did. */
        fun measure(at: Instant) = apply { clock = clock.measured(wall(at), at); asked = offset }
        private var asked: ZoneOffset? = null
        fun move(to: ZoneId) = apply { phone = to; clock = PumpClock.decode(to, clock.encode()) }

        fun bolus(at: Instant, units: Double, carbs: Double? = null, requested: Double = units): Long {
            log[++seq] = PumpRecord(PumpRecord.Kind.BOLUS, wall(at), units)
            run("insert into bolus_events values ($seq, '${stored(at)}', $units, $carbs, $requested)")
            return seq
        }

        fun basal(at: Instant, rate: Double = 1.0, minutes: Double = 5.0, profileRate: Double? = null): Long {
            log[++seq] = PumpRecord(PumpRecord.Kind.BASAL, wall(at), rate, profileRate)
            run("insert into basal_events values ($seq, '${stored(at)}', $minutes, $rate)")
            return seq
        }

        fun carbsLogged(at: Instant, grams: Double) = run("insert into carb_entries (t, grams) values ('${stored(at)}', $grams)")

        fun inputs(now: Instant, log: PumpLog = PumpLog { this.log }) = SuggestionHistory.inputsNow(
            store, log, clock, now, (0..12).map { Glucose(now.min(-5L * it), 200.0 - it) }, SuggestionLimits(maxOnBoard = 10.0),
        )

        private fun stored(at: Instant) = LocalDateTime.ofInstant(at, phone).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
    }

    private fun run(sql: String) = db.createStatement().use { it.executeUpdate(sql) }

    /** A pump on the phone's time, its clock measured since [hours] before [now]. */
    private fun pump(now: Instant, hours: Long = 13, zone: ZoneId = pacific) =
        Pump(zone.rules.getOffset(now.min(-60 * hours)), zone).ask(now.min(-60 * hours))

    private fun Result<SuggestionInputs>.why() = exceptionOrNull()?.message

    private fun assertBolus(age: Long, units: Double, inputs: Result<SuggestionInputs>) =
        assertEquals(listOf(age to units), inputs.getOrThrow().let { i -> i.boluses.map { Duration.between(it.time, i.now).toMinutes() to it.units } })

    // The lookup: a store row, and the pump's record with its sequence number.

    @Test
    fun aRowIsDatedByThePumpsRecordWithItsSequenceNumber() {
        val pump = pump(winter)
        pump.basal(winter.min(-10), rate = 1.6)
        pump.bolus(winter.min(-4), 4.0, carbs = 30.0)
        run("update bolus_events set t = '2026-12-21 09:00:00'") // The store's own time dates nothing.
        val inputs = pump.inputs(winter).getOrThrow()
        assertEquals(listOf(Bolus(winter.min(-4), 4.0)), inputs.boluses)
        assertEquals(listOf(BasalDelivery(winter.min(-10), 5.0, 1.6, 1.5)), inputs.basal)
        assertEquals(listOf(Carbs(winter.min(-4), 30.0, CarbSource.WITH_BOLUS)), inputs.carbs)
    }

    /** The store takes up to five minutes to have a bolus: until then its carbs come from the pump's record, as its insulin does. */
    @Test
    fun carbsOfABolusCountWithItsInsulinBeforeTheStoreHasIt() {
        val pump = pump(winter)
        val stored = pump.bolus(winter.min(-60), 2.0, carbs = 20.0)
        pump.log[stored] = pump.log.getValue(stored).copy(carbs = 20.0)
        pump.log[stored + 1] = PumpRecord(PumpRecord.Kind.BOLUS, pump.wall(winter.min(-2)), 1.5, requested = 4.5, carbs = 45.0, bolusId = 77)
        val inputs = pump.inputs(winter).getOrThrow()
        assertEquals(listOf(2.0 to null, 1.5 to 77), inputs.boluses.map { it.units to it.pumpId })
        val both = listOf(Carbs(winter.min(-60), 20.0, CarbSource.WITH_BOLUS), Carbs(winter.min(-2), 45.0, CarbSource.WITH_BOLUS, 1.5 / 4.5))
        assertEquals(both, inputs.carbs)
        run("insert into bolus_events values (${stored + 1}, '2026-12-21 14:58:00', 1.5, null, 4.5)")
        assertEquals("the store read the log before the carbs were in it", both, pump.inputs(winter).getOrThrow().carbs)
        run("update bolus_events set carbs = 45.0 where seq_num = ${stored + 1}")
        assertEquals("once, now that the store has it too", both, pump.inputs(winter).getOrThrow().carbs)
        // One canceled before it gave any insulin is no bolus: its carbs are entered again with the next.
        pump.log[stored + 2] = PumpRecord(PumpRecord.Kind.BOLUS, pump.wall(winter.min(-1)), 0.0, requested = 3.0, carbs = 30.0, bolusId = 78)
        assertEquals(both, pump.inputs(winter).getOrThrow().carbs)
    }

    /** Ten units asked for with 60 g, four at once and the rest over two hours, a twenty-fourth of it every five minutes, as the log has it [minutes] in (#324). */
    private fun Pump.extended(began: Instant, minutes: Long, runs: Boolean): Long {
        val given = 4.0 + minutes / 5 * 0.25
        val first = 2000L
        log[first] = PumpRecord(PumpRecord.Kind.BOLUS, wall(began), 4.0, requested = 10.0, carbs = 60.0, bolusId = 77, extended = PumpRecord.Extended(given, if (runs) 10.0 - given else 0.0))
        for (i in 1..minutes / 5) log[first + i] = PumpRecord(PumpRecord.Kind.LATER, wall(began.min(5 * i)), 0.25, bolusId = 77)
        return first
    }

    @Test
    fun anExtendedBolusCountsWhenItWasGivenAndTheRestAsStillToCome() {
        val pump = pump(winter)
        val began = winter.min(-60)
        val seq = pump.extended(began, 60, runs = true)
        val running = pump.inputs(winter).getOrThrow()
        assertEquals(listOf(Bolus(began, 4.0, 77)) + (1L..12L).map { Bolus(began.min(5 * it), 0.25, 77, later = true) }, running.boluses)
        assertEquals(3.0, running.toCome, 1e-9)
        assertEquals("all of its carbs, as all of its insulin counts", listOf(Carbs(began, 60.0, CarbSource.WITH_BOLUS)), running.carbs)
        // The store was written ten minutes ago, or now, or not since the part at once.
        for (units in listOf(6.5, 7.0, 4.0)) {
            run("insert or replace into bolus_events values ($seq, '2026-12-21 14:00:00', $units, 60.0, 10.0)")
            assertEquals(running, pump.inputs(winter).getOrThrow())
        }
        run("insert or replace into bolus_events values ($seq, '2026-12-21 14:00:00', 7.1, 60.0, 10.0)")
        assertEquals("more than the pump gave", "Could not read the pump's history", pump.inputs(winter).why())
        run("delete from bolus_events")

        // Stopped halfway.
        pump.extended(began, 60, runs = false)
        val stopped = pump.inputs(winter).getOrThrow()
        assertEquals(running.boluses to 0.0, stopped.boluses to stopped.toCome)
        assertEquals(listOf(Carbs(began, 60.0, CarbSource.WITH_BOLUS, 0.7)), stopped.carbs)

        // All of it later, and none of it yet.
        pump.log.clear()
        pump.log[seq] = PumpRecord(PumpRecord.Kind.BOLUS, pump.wall(winter.min(-3)), 0.0, requested = 2.0, carbs = 20.0, bolusId = 78, extended = PumpRecord.Extended(0.0, 2.0))
        val justBegun = pump.inputs(winter).getOrThrow()
        assertEquals(listOf(Bolus(winter.min(-3), 0.0, 78)) to 2.0, justBegun.boluses to justBegun.toCome)
        assertEquals("its carbs with its insulin", listOf(Carbs(winter.min(-3), 20.0, CarbSource.WITH_BOLUS)), justBegun.carbs)
    }

    /** The pump may tell of its start or its end, and of any part of its units: its number says which it is. */
    @Test
    fun thePumpsLastBolusIsTheExtendedOneWithItsNumber() {
        val pump = pump(winter)
        val began = winter.min(-60)
        pump.extended(began, 60, runs = true)
        for ((at, units) in listOf(began to 4.0, began to 10.0, winter to 7.0, winter to 3.0)) {
            assertEquals(LastBolus.Delivered(Bolus(began, units, 77)), SuggestionHistory.lastBolus(pump.wall(at), units, { pump.log }, pump.clock, winter, 77))
        }
        assertEquals(LastBolus.Delivered(Bolus(winter.min(-1), 1.0, 78)), SuggestionHistory.lastBolus(pump.wall(winter.min(-1)), 1.0, { pump.log }, pump.clock, winter, 78))
    }

    /** What Harmonic's forecast is defined on. */
    @Test
    fun aStoppedBolusAndTheProfilesRateComeWithTheirRecords() {
        val pump = pump(winter)
        pump.basal(winter.min(-10), rate = 1.6, profileRate = 1.1)
        pump.bolus(winter.min(-8), 1.0, carbs = 30.0, requested = 4.0)
        pump.carbsLogged(winter.min(-6), 15.0)
        val inputs = pump.inputs(winter).getOrThrow()
        assertEquals(listOf(BasalDelivery(winter.min(-10), 5.0, 1.6, 1.1)), inputs.basal)
        assertEquals(listOf(Carbs(winter.min(-8), 30.0, CarbSource.WITH_BOLUS, 0.25), Carbs(winter.min(-6), 15.0, CarbSource.LOGGED)), inputs.carbs)
    }

    /** A basal record with no programmed rate (#327) takes the one of the profile the pump had then, not of one it was given since. */
    @Test
    fun aBasalRecordWithNoProgrammedRateTakesTheProfilesOfItsTime() {
        val pump = pump(winter)
        pump.basal(winter.min(-120), rate = 0.0)
        pump.basal(winter.min(-10), rate = 0.0)
        run("insert into profile_settings values ('2026-12-21 14:00:00', 1, 1, 300, '[[0, 3.0, 40, 8.0, 110]]')")
        assertEquals(listOf(1.5, 3.0), pump.inputs(winter).getOrThrow().basal.map { it.profileUnitsPerHour })
        run("delete from profile_settings where captured_at < '2026-12-01'")
        assertEquals("no profile is known for the first", "Could not read the pump's history", pump.inputs(winter).why())
    }

    /** The pump three hours ahead of the phone, or behind: a change of the profile an hour after the record is still none of it. */
    @Test
    fun aProfileChangedAfterTheRecordIsNotItsWhereThePumpsClockIsAnothers() {
        run("update profile_settings set segments_json = '[[0, 1.0, 40, 8.0, 110]]'")
        for (hours in listOf(3, -3)) {
            run("delete from basal_events"); run("delete from profile_settings where captured_at > '2026-12-01'")
            val pump = Pump(ZoneOffset.ofHours(-8 + hours), pacific).ask(winter.min(-780)).ask(winter)
            pump.basal(winter.min(-120), rate = 0.0)
            pump.basal(winter.min(-30), rate = 0.0)
            run("insert into profile_settings values ('2026-12-21 14:00:00', 1, 1, 300, '[[0, 3.0, 40, 8.0, 110]]')")
            assertEquals("$hours h", listOf(1.0, 3.0), pump.inputs(winter).getOrThrow().basal.map { it.profileUnitsPerHour })
        }
    }

    @Test
    fun aRowWhoseRecordIsMissingGivesNoInputs() {
        val pump = pump(winter)
        val basal = pump.basal(winter.min(-10))
        val bolus = pump.bolus(winter.min(-4), 4.0)
        for (missing in listOf(basal, bolus)) {
            assertEquals("Could not read the pump's history", pump.inputs(winter) { pump.log - missing }.why())
        }
        assertTrue(pump.inputs(winter).isSuccess)
    }

    @Test
    fun anotherPumpsRecordWithTheSameSequenceNumberDatesNothing() {
        val pump = pump(winter)
        val bolus = pump.bolus(winter.min(-4), 4.0)
        for (theirs in listOf(
            PumpRecord(PumpRecord.Kind.BASAL, pump.wall(winter.min(-300)), 4.0),
            PumpRecord(PumpRecord.Kind.BOLUS, pump.wall(winter.min(-300)), 2.5),
        )) {
            assertEquals("Could not read the pump's history", pump.inputs(winter) { mapOf(bolus to theirs) }.why())
        }
    }

    // What cannot be placed gives nothing.

    // Rows from before the update that keeps the pump's offset: dated as they were before it.

    /** A pump as the update finds it at [now]: its clock measured, with no offset kept. */
    private fun updated(now: Instant, zone: ZoneId = pacific) = Pump(zone.rules.getOffset(now), zone).apply {
        clock = PumpClock.decode(zone, "${now.toEpochMilli()};${wall(now.min(-9000))}:0")
    }

    @Test
    fun suggestionsGoOnFromTheFirstMeasurementAfterTheUpdate() {
        val pump = updated(winter)
        pump.bolus(winter.min(-240), 2.0)
        pump.basal(winter.min(-30))
        pump.carbsLogged(winter.min(-20), 15.0)
        pump.bolus(winter.min(-4), 4.0)
        assertEquals("not measured yet", "Could not date the pump's history", pump.inputs(winter).why())
        val inputs = pump.ask(winter).inputs(winter).getOrThrow()
        assertEquals(listOf(Bolus(winter.min(-240), 2.0), Bolus(winter.min(-4), 4.0)), inputs.boluses)
        assertEquals(listOf(winter.min(-30)), inputs.basal.map { it.start })
        assertEquals(listOf(Carbs(winter.min(-20), 15.0)), inputs.carbs)
    }

    @Test
    fun aRowFromBeforeTheUpdateIsMovedByTheDriftFoundThen() {
        val pump = updated(winter)
        val slow = Duration.ofSeconds(150)
        pump.clock = PumpClock.decode(pacific, "${winter.toEpochMilli()};${pump.wall(winter.min(-9000))}:150")
        val seq = pump.bolus(winter.min(-4), 4.0)
        pump.log[seq] = pump.log.getValue(seq).copy(pumpTimeSec = pump.wall(winter.min(-4) - slow))
        pump.clock = pump.clock.measured(pump.wall(winter - slow), winter)
        assertBolus(4, 4.0, pump.inputs(winter))
    }

    /** The phone changes zone an hour after the update: rows from both sides of it keep their age, and suggestions go on. */
    @Test
    fun aChangeOfZoneSoonAfterTheUpdateMovesNoRowFromBeforeIt() {
        run("update profile_settings set segments_json = '[[0, 1.0, 40, 8.0, 110]]'")
        for (zone in listOf(newYork, honolulu)) {
            run("delete from bolus_events"); run("delete from carb_entries")
            val pump = updated(winter)
            pump.bolus(winter.min(-10), 4.0)
            pump.ask(winter)
            pump.bolus(winter.min(30), 1.0)
            val now = winter.min(62)
            val answered = answer(pump.ask(now).inputs(now))
            pump.move(zone)
            for (asked in listOf(false, true)) {
                if (asked) pump.ask(now)
                val moved = pump.inputs(now)
                assertEquals("$zone", listOf(Bolus(winter.min(-10), 4.0), Bolus(winter.min(30), 1.0)), moved.getOrThrow().boluses)
                assertEquals("$zone", answered, answer(moved))
            }
            pump.move(pacific).carbsLogged(winter.min(-5), 20.0)
            assertEquals(listOf(Carbs(winter.min(-5), 20.0)), pump.move(zone).inputs(now).getOrThrow().carbs)
        }
    }

    @Test
    fun daylightSavingSoonAfterTheUpdateMovesNoRowFromBeforeIt() {
        for (change in listOf(autumn, spring)) {
            run("delete from bolus_events")
            val pump = updated(change.min(-20))
            pump.bolus(change.min(-30), 4.0)
            pump.ask(change.min(-20))
            pump.bolus(change.min(-10), 1.0)
            for (m in listOf(-5L, 5L, 65L)) {
                assertEquals(
                    listOf(Bolus(change.min(-30), 4.0), Bolus(change.min(-10), 1.0)),
                    pump.ask(change.min(m)).inputs(change.min(m)).getOrThrow().boluses,
                )
            }
        }
    }

    /** He moved, and the app before the update measured the drift anew: a bolus from before the move reads hours older after one east, hours newer after one west. */
    @Test
    fun aMoveBeforeTheUpdateNeverMakesABolusOlder() {
        for ((zone, hours) in listOf(newYork to 3L, honolulu to -2L)) {
            run("delete from bolus_events")
            val pump = Pump(pacific.rules.getOffset(winter), zone)
            pump.clock = PumpClock.decode(zone, "${winter.min(-60).toEpochMilli()};${pump.wall(winter.min(-9000))}:0;${pump.wall(winter.min(-60))}:${hours * 3600}")
            pump.bolus(winter.min(-150), 4.0)
            val inputs = pump.ask(winter).inputs(winter)
            if (hours > 0) assertEquals("Could not date the pump's history", inputs.why()) else assertBolus(30, 4.0, inputs)
        }
    }

    /** The same moves an hour before the update, with the pump's records every five minutes: suggestions pause either way. */
    @Test
    fun aMoveBeforeTheUpdateStopsSuggestionsForAboutHalfADay() {
        run("update profile_settings set segments_json = '[[0, 1.0, 40, 8.0, 110]]'")
        val resumed = listOf(newYork to 3L, honolulu to -2L).map { (zone, hours) ->
            run("delete from bolus_events"); run("delete from basal_events")
            val pump = Pump(pacific.rules.getOffset(winter), zone)
            pump.clock = PumpClock.decode(zone, "${winter.min(-60).toEpochMilli()};${pump.wall(winter.min(-9000))}:0;${pump.wall(winter.min(-60))}:${hours * 3600}")
            for (m in -60L * 90..0L step 5) pump.basal(winter.min(m - 2))
            pump.ask(winter)
            (5L..60L * 40 step 5).first { m ->
                pump.basal(winter.min(m - 2))
                pump.ask(winter.min(m)).inputs(winter.min(m)).isSuccess
            }
        }
        assertEquals("east until what it did before the move is 12 h old, west 12 h after the update", listOf(660L, 725L), resumed)
    }

    /** Daylight saving changed, then the update came: carbs logged on the phone may be from either side. */
    @Test
    fun carbsLoggedNearAChangeBeforeTheUpdateGiveNoInputs() {
        val pump = updated(autumn.min(120))
        pump.carbsLogged(autumn.min(-30), 20.0)
        assertEquals("Could not date the logged carbs", pump.ask(autumn.min(120)).inputs(autumn.min(120)).why())
    }

    @Test
    fun aTimeStillToComeGivesNoInputs() {
        val pump = pump(winter)
        pump.bolus(winter.min(1), 4.0)
        assertBolus(0, 4.0, pump.inputs(winter)) // A minute is the clocks' wobble: it is delivered, and counts.
        pump.bolus(winter.min(2), 0.5)
        assertEquals("Could not date the pump's history", pump.inputs(winter).why())
    }

    /** He sets the pump's clock, as on a trip: once it has written its next record, every row keeps its age and suggestions go on. */
    @Test
    fun aSetPumpClockMovesNoRowOnceThePumpHasWrittenItsNextRecord() {
        for (hours in listOf(-12, -3, -1, 1, 3, 12)) for (askedAfter in listOf(0L, 7L)) {
            run("delete from bolus_events"); run("delete from basal_events")
            run("update profile_settings set segments_json = '[[0, 1.0, 40, 8.0, 110]]'")
            val pump = pump(winter, hours = 40, zone = ZoneId.of("UTC"))
            for (m in 720L downTo 5L step 5) {
                pump.basal(winter.min(-m))
                if (m == 35L) pump.bolus(winter.min(-31), 4.0)
            }
            pump.ask(winter.min(-1)).offset = ZoneOffset.ofHours(hours)
            if (askedAfter == 0L) pump.ask(winter)
            pump.basal(winter.min(2))
            if (askedAfter > 2) pump.ask(winter.min(askedAfter))
            pump.basal(winter.min(8))
            pump.bolus(winter.min(9), 1.0)
            val now = winter.min(10)
            val inputs = pump.ask(now).inputs(now).getOrThrow()
            assertEquals("$hours h", listOf(41L, 1L), inputs.boluses.map { Duration.between(it.time, now).toMinutes() })
            assertEquals("$hours h", winter.min(8), inputs.basal.last().start)
            assertEquals("$hours h", inputs.basal.map { it.start }.sorted(), inputs.basal.map { it.start })
            assertEquals("$hours h", LastBolus.Delivered(Bolus(winter.min(9), 1.0)), SuggestionHistory.lastBolus(pump.wall(winter.min(9)), 1.0, { pump.log }, pump.clock, now))
            // Its last bolus is from before the change.
            val before = pump.log.filterValues { it.amount != 1.0 || it.kind == PumpRecord.Kind.BASAL }
            val wall = before.values.last { it.kind == PumpRecord.Kind.BOLUS }.pumpTimeSec
            assertEquals("$hours h", LastBolus.Delivered(Bolus(winter.min(-31), 4.0)), SuggestionHistory.lastBolus(wall, 4.0, { before }, pump.clock, now))
        }
    }

    /** Set back, with no record after it yet: the bolus before it reads as still to come. */
    @Test
    fun aPumpClockSetBackGivesNoInputsUntilThePumpsNextRecord() {
        val pump = pump(winter, hours = 40)
        pump.bolus(winter.min(-10), 4.0)
        pump.offset = ZoneOffset.ofHours(-9)
        pump.ask(winter)
        assertEquals("Could not date the pump's history", pump.inputs(winter.min(1)).why())
        pump.basal(winter.min(2))
        assertBolus(13, 4.0, pump.inputs(winter.min(3)))
    }

    /** Set back out of the phone's reach, by 1 h or from PM to AM: measured once it is back, the records say where. */
    @Test
    fun aPumpClockSetBackOutOfReachIsPlacedOnceMeasured() {
        run("update profile_settings set segments_json = '[[0, 1.0, 40, 8.0, 110]]'")
        for (back in listOf(1, 12)) {
            run("delete from bolus_events"); run("delete from basal_events")
            val pump = Pump(ZoneOffset.ofHours(8), pacific).ask(winter.min(-60 * 40)).ask(winter.min(-60 * 14))
            for (m in -60L * 15..-5L step 5) {
                if (m == -60L * 13) pump.offset = ZoneOffset.ofHours(8 - back)
                pump.basal(winter.min(m))
                if (m == -20L) pump.bolus(winter.min(m), 4.0)
            }
            assertBolus(20, 4.0, pump.measure(winter).inputs(winter))
        }
    }

    /** Records missing from before a clock is set forward, by as long as it is set, are not taken for it: at daylight saving too. */
    @Test
    fun aGapBeforeAClockSetForwardIsNotTakenForIt() {
        run("update profile_settings set segments_json = '[[0, 1.0, 40, 8.0, 110]]'")
        for (hours in listOf(1, 3)) for (ended in listOf(-70L, -60L * 40)) {
            run("delete from bolus_events"); run("delete from basal_events")
            val pump = pump(winter, hours = 80, zone = ZoneId.of("UTC"))
            for (m in -60L * 70..-15L step 5) if (m <= ended - 60 * hours - 5 || m >= ended) pump.basal(winter.min(m))
            pump.bolus(winter.min(-14), 4.0)
            pump.ask(winter.min(-6)).offset = ZoneOffset.ofHours(hours)
            pump.ask(winter.min(-5))
            pump.basal(winter.min(-3))
            assertBolus(14, 4.0, pump.ask(winter).inputs(winter))
        }
    }

    /** The phone away for 12 h, the clock set back 3 h just after it left and forward again before it was back: nothing measured shows it. */
    @Test
    fun aClockSetAndSetBackWhileThePhoneWasAwayGivesNoInputs() {
        run("update profile_settings set segments_json = '[[0, 1.0, 40, 8.0, 110]]'")
        for (missing in listOf(false, true)) {
            run("delete from bolus_events"); run("delete from basal_events")
            val pump = pump(winter, hours = 40).ask(winter.min(-730))
            for (m in -60L * 20..-5L step 5) {
                if (m == -725L) pump.offset = ZoneOffset.ofHours(-11)
                if (m == -15L) pump.offset = ZoneOffset.ofHours(-8)
                if (!missing || m !in -920L..-725L) pump.basal(winter.min(m))
                if (m == -30L) pump.bolus(winter.min(m), 4.0)
            }
            assertEquals("Could not date the pump's history", pump.measure(winter).inputs(winter).why())
        }
    }

    /** Set west and back again within the records read: the way back is no reason to stop. */
    @Test
    fun aRoundTripStopsNothing() {
        val pump = pump(winter, hours = 80)
        for ((at, offset) in listOf(-60L * 60 to -11, -60L * 20 to -8)) {
            pump.basal(winter.min(at - 5))
            pump.ask(winter.min(at - 3)).offset = ZoneOffset.ofHours(offset)
            pump.basal(winter.min(at))
            pump.ask(winter.min(at + 2))
        }
        pump.bolus(winter.min(-20), 4.0)
        assertBolus(20, 4.0, pump.ask(winter).inputs(winter))
    }

    /** What the records do not explain is not guessed: here the clock went back while the pump wrote nothing for two hours. */
    @Test
    fun aSetClockTheRecordsDoNotPlaceGivesNoInputs() {
        val pump = pump(winter, hours = 40)
        pump.bolus(winter.min(-150), 4.0)
        pump.offset = ZoneOffset.ofHours(-11)
        pump.basal(winter.min(-30))
        assertEquals("Could not date the pump's history", pump.ask(winter).inputs(winter).why())
    }

    /**
     * Three and a half days with the clock set up to three times by a few minutes to half a day. The phone
     * asks at each reading, but is away up to twice, and stretches of the pump's records are missing. A clock
     * set twice while the phone was away can hide between two records, so there a bolus can read minutes older.
     */
    @Test
    fun howeverTheClockWasSetNoBolusReadsOlderThanItIsOrGoesMissing() {
        val now = winter
        val minutes = 90 * 60
        val start = now.min(-minutes.toLong())
        run("update profile_settings set segments_json = '[[0, 1.0, 40, 8.0, 110]]'")
        var answered = 0
        var refused = 0
        for (seed in (1..5000) + 24783) {
            val r = Random(seed)
            val pump = Pump(ZoneOffset.ofHours(r.nextInt(-3, 4)), ZoneId.of("UTC")).ask(start)
            val sizes = listOf(-720, -180, -60, -20, -3, 7, 25, 60, 180, 720)
            val set = List(r.nextInt(0, 4)) { r.nextInt(5, minutes) to sizes.random(r) }.toMutableList()
            fun stretches(longest: Int) = List(r.nextInt(0, 3)) { r.nextInt(5, minutes).let { it..it + r.nextInt(10, longest) } }
            val away = stretches(1500)
            // Half the clocks set while the phone was away are set back again before it returns.
            for (a in away) if (r.nextBoolean()) sizes.random(r).let { set += a.random(r) to it; set += a.random(r) to -it }
            // Gaps as long as a clock is set are the ones that look like it.
            val missing = stretches(800) + if (r.nextBoolean() && set.isNotEmpty()) set.random(r).let { (_, by) -> r.nextInt(5, minutes).let { listOf(it..it + abs(by)) } } else emptyList()
            val given = ArrayList<Instant>()
            var seq = 0L
            var ahead = 0
            val (record, ask) = r.nextInt(5) to r.nextInt(5)
            for (m in 1..minutes) {
                val at = start.min(m.toLong())
                ahead += set.filter { it.first == m }.sumOf { it.second }
                val wall = pump.wall(at) + ahead * 60
                val bolus = r.nextInt(120) == 0
                if (missing.none { m in it }) {
                    if (m % 5 == record) pump.log[++seq] = PumpRecord(PumpRecord.Kind.BASAL, wall, 1.0)
                    if (bolus) { pump.log[++seq] = PumpRecord(PumpRecord.Kind.BOLUS, wall, 2.0); given += at }
                }
                if (m % 5 == ask && away.none { m in it } || m == minutes) pump.clock = pump.clock.measured(wall, at)
            }
            val counted = pump.inputs(now).getOrNull()?.boluses?.map { it.time }
            if (away.isEmpty() && missing.isEmpty()) { if (counted == null) refused++ else answered++ }
            if (counted == null) continue
            val off = if (away.any { a -> set.count { it.first in a.first - 5..a.last + 5 } > 1 }) 15L else 1L
            val recent = given.filter { it > now.min(-60 * 12 + off) }
            val case = "seed $seed, set ${set.sortedBy { it.first }}, away $away, missing $missing"
            assertTrue(case, counted.size >= recent.size)
            recent.zip(counted.takeLast(recent.size)).forEach { (was, read) -> assertTrue("$case: $was read as $read", read >= was.min(-off)) }
        }
        assertTrue("with the phone there and every record, $answered answered and $refused refused", answered > 20 * refused)
    }

    /** Set wrong and put right four minutes later, between two of the phone's measurements, with one record between: a pause of about 12 hours, not days. */
    @Test
    fun aClockSetWrongForMinutesStopsSuggestionsForHalfADay() {
        run("update profile_settings set segments_json = '[[0, 1.0, 40, 8.0, 110]]'")
        for (hours in listOf(-12, -3, -1, 1, 3)) {
            run("delete from bolus_events"); run("delete from basal_events")
            val pump = pump(winter, hours = 40, zone = ZoneId.of("UTC")).ask(winter.min(-1))
            val right = pump.offset
            for (m in -60L * 20..60L * 16 step 5) {
                val at = winter.min(m)
                if (m == 0L) pump.offset = ZoneOffset.ofTotalSeconds(right.totalSeconds + hours * 3600)
                pump.basal(at.plusSeconds(60))
                pump.offset = right
                if (m == 60L * 12 - 30) pump.bolus(at.min(2), 4.0)
                if (m >= 0) pump.ask(at.min(4))
                // A clock set forward has its wrong time still to come: that much longer.
                if (m == 60L * (12 + maxOf(hours, 0)) + 40) assertEquals("$hours h", listOf(winter.min(60L * 12 - 28)), pump.inputs(at.min(4)).getOrThrow().boluses.map { it.time })
                if (m in 0L..60L * 11 step 60) assertEquals("$hours h, $m min", "Could not date the pump's history", pump.inputs(at.min(4)).why())
            }
        }
    }

    /** Set back 40 minutes while the phone was away, and forward ten at a time, too little to show as a gap. */
    @Test
    fun aClockSetForwardInSmallStepsAfterItWasSetBackGivesNoInputs() {
        run("update profile_settings set segments_json = '[[0, 1.0, 40, 8.0, 110]]'")
        val pump = pump(winter, hours = 40).ask(winter.min(-730))
        for (m in -60L * 20..-5L step 5) {
            if (m == -725L) pump.offset = ZoneOffset.ofHoursMinutes(-8, -40)
            if (m in listOf(-25L, -20L, -15L, -10L)) pump.offset = ZoneOffset.ofTotalSeconds(pump.offset.totalSeconds + 600)
            pump.basal(winter.min(m))
            if (m == -30L) pump.bolus(winter.min(m), 4.0)
        }
        assertEquals("Could not date the pump's history", pump.measure(winter).inputs(winter).why())
    }

    /** Set back an hour while the pump wrote nothing for half an hour. */
    @Test
    fun recordsThatRunBackwardsGiveNoInputs() {
        val pump = pump(winter, hours = 40)
        pump.bolus(winter.min(-80), 4.0)
        pump.offset = ZoneOffset.ofHours(-9)
        pump.ask(winter.min(-53))
        pump.basal(winter.min(-52))
        assertEquals("Could not date the pump's history", pump.ask(winter).inputs(winter).why())
    }

    /** An hour back, then another 20 minutes later: each jump has its own measurement. */
    @Test
    fun twoSettingsOfOneSizeAreEachPlaced() {
        val pump = pump(winter, hours = 40)
        for (m in listOf(-65L, -60L)) pump.bolus(winter.min(m), 1.0)
        for ((hour, from) in listOf(-9 to -55L, -10 to -35L)) {
            pump.offset = ZoneOffset.ofHours(hour)
            for (m in 0L..15L step 5) { pump.bolus(winter.min(from + m), 1.0); pump.ask(winter.min(from + m + 1)) }
        }
        pump.bolus(winter.min(-10), 1.0)
        assertEquals((-65L..-20L step 5).map { winter.min(it) } + winter.min(-10), pump.ask(winter).inputs(winter).getOrThrow().boluses.map { it.time })
    }

    /** Another pump on this phone, its clock an hour behind the first's: until it is measured its bolus reads an hour older than it is. */
    @Test
    fun aSecondPumpsRecordsFromBeforeItWasMeasuredGiveNoInputs() {
        val pump = pump(winter, hours = 40)
        pump.offset = ZoneOffset.ofHours(-9)
        pump.bolus(winter.min(-20), 4.0)
        pump.ask(winter)
        assertEquals("Could not date the pump's history", pump.inputs(winter).why())
        assertEquals(LastBolus.Unknown, SuggestionHistory.lastBolus(pump.wall(winter.min(-20)), 4.0, { pump.log }, pump.clock, winter))
    }

    /** A phone that never measured a pump before cannot tell when this one's clock was last set. */
    @Test
    fun aNewPhoneGivesNoInputsUntilWhatThePumpDidBeforeItIsOutOfTheWindow() {
        val pump = Pump(ZoneOffset.ofHours(-8), pacific)
        pump.bolus(winter.min(-20), 4.0)
        pump.ask(winter)
        assertEquals("Could not date the pump's history", pump.inputs(winter).why())
        pump.bolus(winter.min(700), 1.0)
        assertEquals("Could not date the pump's history", pump.inputs(winter.min(719)).why())
        assertBolus(20, 1.0, pump.inputs(winter.min(720)))
    }

    /** Logged two hours before a move west: refused while the clock can have read that time twice and the later is recent, never eaten again. */
    @Test
    fun carbsLoggedBeforeAMoveWestAreNeverReadAsEatenAfterIt() {
        val tokyo = ZoneId.of("Asia/Tokyo")
        val phoenix = ZoneId.of("America/Phoenix")
        val pump = pump(winter, hours = 40, zone = tokyo)
        pump.carbsLogged(winter.min(-120), 30.0)
        pump.ask(winter.min(-1)).move(phoenix)
        val refused = (0L..45L).filter { h ->
            val now = winter.min(60 * h)
            val inputs = pump.ask(now).inputs(now)
            if (inputs.isSuccess) assertEquals("$h h", if (h < 10) listOf(Carbs(winter.min(-120), 30.0)) else emptyList<Carbs>(), inputs.getOrThrow().carbs)
            else assertEquals("Could not date the logged carbs", inputs.why())
            inputs.isFailure
        }
        assertEquals("16 h west, 2 h before", (14L..25L).toList(), refused)
    }

    @Test
    fun carbsLoggedOnEitherSideOfAMoveEastAreEatenWhenTheyWere() {
        val pump = pump(winter, hours = 40)
        pump.carbsLogged(winter.min(-60), 20.0)
        pump.ask(winter.min(-1)).move(newYork).ask(winter)
        pump.carbsLogged(winter.min(30), 15.0)
        for (m in listOf(40L, 300L)) {
            assertEquals(listOf(Carbs(winter.min(-60), 20.0), Carbs(winter.min(30), 15.0)), pump.ask(winter.min(m)).inputs(winter.min(m)).getOrThrow().carbs)
        }
    }

    @Test
    fun aChangeOfZoneWithNoCarbsLoggedNearItIsNoMatter() {
        val pump = pump(winter, hours = 60)
        pump.carbsLogged(winter.min(-60 * 20), 20.0)
        pump.bolus(winter.min(-4), 4.0)
        assertBolus(4, 4.0, pump.move(newYork).inputs(winter))
    }

    /** In the repeated hour the store's sync can wait an hour for new records (its mark is a wall-clock time). */
    @Test
    fun insulinTheStoreDoesNotHaveYetIsCounted() {
        val pump = pump(winter)
        pump.bolus(winter.min(-25), 4.0)
        pump.bolus(winter.min(-10), 1.0)
        run("delete from bolus_events")
        assertEquals(listOf(4.0, 1.0), pump.inputs(winter).getOrThrow().boluses.map { it.units })
        pump.basal(winter.min(-9))
        run("delete from basal_events")
        assertEquals(listOf(winter.min(-9)), pump.inputs(winter).getOrThrow().basal.map { it.start })
    }

    /** The scheduled rate is read by the phone's time of day, which jumped an hour from the pump's in the night. */
    @Test
    fun basalThatWouldCountAgainstAnotherHoursRateGivesNoInputs() {
        run("update profile_settings set segments_json = '[[0, 0.6, 40, 8.0, 110], [120, 1.2, 40, 8.0, 110]]'")
        val pump = pump(autumn)
        pump.basal(autumn.min(-30), rate = 0.6)
        assertTrue(pump.inputs(autumn.min(-20)).isSuccess)
        assertEquals("Could not date the pump's history", pump.ask(autumn.min(5)).inputs(autumn.min(5)).why())
        run("update profile_settings set segments_json = '[[0, 0.6, 40, 8.0, 110], [360, 1.2, 40, 8.0, 110]]'")
        assertTrue("no row near a change of rate", pump.inputs(autumn.min(5)).isSuccess)
    }

    // The pump's last bolus, as it answers.

    @Test
    fun thePumpsLastBolusIsDatedByItsOffset() {
        val pump = pump(winter).move(newYork)
        fun last(at: Instant, clock: PumpClock = pump.clock) = SuggestionHistory.lastBolus(pump.wall(at), 4.0, { emptyMap() }, clock, winter)
        assertEquals(LastBolus.Delivered(Bolus(winter.min(-4), 4.0)), last(winter.min(-4)))
        assertEquals("the clocks' wobble", LastBolus.Delivered(Bolus(winter, 4.0)), last(winter.min(1)))
        assertEquals(LastBolus.Unknown, last(winter.min(2)))
        assertEquals("from before the update", LastBolus.Delivered(Bolus(winter.min(-4), 4.0)), last(winter.min(-4), updated(winter).ask(winter).move(newYork).clock))
        assertEquals("a new phone", LastBolus.Unknown, last(winter.min(-4), Pump(pump.offset, pacific).ask(winter.min(-2)).clock))
        assertEquals("before the 12 hours a new phone has kept", LastBolus.None, last(winter.min(-60 * 14)))
        assertEquals("never measured", LastBolus.Unknown, last(winter.min(-4), PumpClock.unmeasured(pacific)))
    }

    /** Two boluses of one amount, 100 seconds apart, the second with no record yet: it is not dated as the first (#326). */
    @Test
    fun theSecondOfTwoEqualBolusesIsDatedAsItself() {
        val pump = pump(winter).ask(winter)
        val (first, second) = winter.minusSeconds(220) to winter.minusSeconds(120)
        val log = mapOf(1L to PumpRecord(PumpRecord.Kind.BOLUS, pump.wall(first), 1.0, bolusId = 76))
        fun last(id: Int?) = SuggestionHistory.lastBolus(pump.wall(second), 1.0, { log }, pump.clock, winter, id)
        assertEquals(LastBolus.Delivered(Bolus(second, 1.0, 77)), last(77))
        assertEquals("the number was not read", LastBolus.Delivered(Bolus(first, 1.0)), last(null))
    }

    @Test
    fun aBasalRateCountsUntilThePumpsNextRecordWhateverLengthTheStoreGaveIt() {
        val pump = pump(winter)
        for ((ago, minutes) in listOf(40L to 5.0, 20L to 10.0, 13L to 1.0, 8L to 0.0, 3L to 1.0)) pump.basal(winter.min(-ago), minutes = minutes)
        assertEquals(listOf(10.0, 7.0, 5.0, 5.0, 5.0), pump.inputs(winter).getOrThrow().basal.map { it.minutes })
    }

    /**
     * After a move west the store's rows from before it are sorted among those from after it, so each
     * is cut to a minute or so. Of four hours of basal, 2 U/h above the profile's rate, none goes uncounted.
     */
    @Test
    fun aMoveWestLosesNoBasal() {
        run("update profile_settings set segments_json = '[[0, 1.0, 40, 8.0, 110]]'")
        for ((cut, to) in listOf(5.0 to pacific, 1.0 to honolulu)) {
            run("delete from basal_events")
            val pump = pump(winter)
            for (m in 240L downTo 5L step 5) pump.basal(winter.min(-m), rate = 3.0, minutes = cut)
            val basal = pump.move(to).ask(winter).inputs(winter).getOrThrow().basal
            assertEquals("$to", 8.0, basal.sumOf { (it.unitsPerHour - 1.0) * it.minutes / 60 }, 1e-9)
        }
    }

    // The pump's profile runs by the pump's clock.

    @Test
    fun theProfileIsMovedToThePhonesTimeOfDay() {
        val pump = pump(winter)
        assertEquals(listOf(0 to 1.0, 360 to 1.5), pump.inputs(winter).starts())
        assertEquals("06:00 on the pump is 09:00 here", listOf(0 to 1.5, 180 to 1.0, 540 to 1.5), pump.move(newYork).inputs(winter).starts())
        assertEquals("and 04:00 here", listOf(0 to 1.0, 240 to 1.5, 1320 to 1.0), pump.move(honolulu).inputs(winter).starts())
    }

    private fun Result<SuggestionInputs>.starts() = getOrThrow().profile.segments.map { it.startMinute to it.basalRate }

    /** Nothing is worked out from the profile's insulin duration, so one missing or not a number stops nothing. */
    @Test
    fun aProfileWithNoUsableInsulinDurationIsStillAnswered() {
        val pump = pump(winter)
        val answered = answer(pump.inputs(winter))
        assertTrue("$answered", answered is ForecastAnswer.Amount)
        for (duration in listOf("null", "'unknown'")) {
            run("update profile_settings set dia_min = $duration")
            assertEquals(duration, answered, answer(pump.inputs(winter)))
        }
    }

    @Test
    fun theNewestProfileIsUsedThoughItsStampIsAheadAfterAMoveWest() {
        run("insert into profile_settings values ('2026-12-21 15:00:00', 2, 2, 240, '[[0, 2.0, 40, 8.0, 110]]')")
        assertEquals(listOf(2.0), pump(winter).move(honolulu).inputs(winter).starts().map { it.second }.distinct())
    }

    // Bolus insulin still acting, by the bolus rule.

    /** The bolus rule's answer from [inputs], on 100 readings, enough for its forecast: with 4 U acting it suggests nothing. */
    private fun answer(inputs: Result<SuggestionInputs>) = inputs.getOrThrow().let { i ->
        ForecastSuggestion.at(i.copy(glucose = (99L downTo 0L).map { Glucose(i.now.min(-5 * it), 200.0 + it % 7) }), onBoard = 0.0, carbsAsked = false)
    }

    private fun assertActing(name: String, units: Double, answer: ForecastAnswer) = assertEquals(name, units, (answer as ForecastAnswer.None).figures!!.bolusInsulinActing, 0.001)

    /** F22: on main, New York counted 1.56 U on board and suggested; Honolulu counted 0.0 U. */
    @Test
    fun aChangeOfZoneLeavesInsulinOnBoardAndTheSuggestionAsTheyWere() {
        // One rate and one factor all day, so only the bolus's age can move the answer.
        run("update profile_settings set segments_json = '[[0, 1.0, 40, 8.0, 110]]'")
        val pump = pump(winter)
        pump.bolus(winter.min(-4), 4.0)
        val answered = answer(pump.inputs(winter))
        assertActing("4 minutes", 3.885, answered)
        for (zone in listOf(newYork, honolulu)) {
            for (asked in listOf(false, true)) {
                pump.move(zone)
                if (asked) pump.ask(winter)
                assertBolus(4, 4.0, pump.inputs(winter))
                assertEquals("$zone", answered, answer(pump.inputs(winter)))
            }
            pump.move(pacific)
        }
    }

    @Test
    fun insulinOnBoardIsRightAcrossBothDaylightSavingChanges() {
        class Case(val name: String, val change: Instant, val bolus: Long, val now: Long, val acting: Double)
        for (c in listOf(
            Case("autumn, the first 1:30 at 1:34", autumn, -30, -26, 3.885),
            Case("autumn, the first 1:30 at the second 1:04", autumn, -30, 4, 2.949),
            Case("autumn, the second 1:30 at 1:34", autumn, 30, 34, 3.885),
            Case("autumn, the second 1:30 at 2:30", autumn, 30, 90, 1.92),
            Case("spring, 1:55 at 3:05", spring, -5, 5, 3.773),
            Case("spring, 3:05 at 3:09", spring, 5, 9, 3.885),
            Case("spring, 4:05 at 4:09", spring, 65, 69, 3.885),
        )) {
            run("delete from bolus_events")
            val pump = pump(c.change)
            pump.bolus(c.change.min(c.bolus), 4.0)
            val inputs = pump.ask(c.change.min(c.now)).inputs(c.change.min(c.now))
            assertBolus(c.now - c.bolus, 4.0, inputs)
            assertActing(c.name, c.acting, answer(inputs))
        }
    }

    @Test
    fun aPumpInAnotherZoneThanThePhoneIsCountedTheSame() {
        val pump = Pump(ZoneOffset.ofHours(-5), pacific).ask(winter.min(-60 * 13))
        pump.bolus(winter.min(-4), 4.0)
        assertBolus(4, 4.0, pump.inputs(winter))
        assertActing("4 minutes", 3.885, answer(pump.inputs(winter)))
        assertBolus(4, 4.0, pump.move(honolulu).ask(winter).inputs(winter))
        for (change in listOf(autumn, spring)) {
            run("delete from bolus_events")
            val abroad = Pump(ZoneOffset.ofHours(-5), pacific).ask(change.min(-60 * 13))
            abroad.bolus(change.min(-10), 4.0)
            assertBolus(14, 4.0, abroad.ask(change.min(4)).inputs(change.min(4)))
        }
    }
}
