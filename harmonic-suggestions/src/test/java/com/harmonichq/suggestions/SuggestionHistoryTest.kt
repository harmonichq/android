package com.harmonichq.suggestions

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Harmonic's store read into the rules' inputs, on a made-up store with the engine's
 * columns for the tables the rules read.
 */
class SuggestionHistoryTest {
    private val zone = ZoneId.of("America/Phoenix")
    private lateinit var file: File
    private lateinit var db: Connection

    private fun at(wallClock: String): Instant = LocalDateTime.parse(wallClock.replace(' ', 'T')).atZone(zone).toInstant()

    @Before
    fun store() {
        file = File.createTempFile("harmonic", ".sqlite")
        db = DriverManager.getConnection("jdbc:sqlite:${file.path}")
        db.createStatement().use { s ->
            s.executeUpdate("create table cgm_readings (t text primary key, bg real, type text)")
            s.executeUpdate(
                "create table bolus_events (seq_num integer primary key, t text not null, description text not null, " +
                    "completion text, insulin real, carbs real, requested_insulin real)",
            )
            s.executeUpdate(
                "create table basal_events (seq_num integer primary key, t text not null, delivery_type text not null, " +
                    "duration_mins real, basal_rate real, profile_basal_rate real)",
            )
            s.executeUpdate(
                "create table carb_entries (id integer primary key, t text not null, grams real, certainty text not null, " +
                    "source text not null, note text, created_at text not null)",
            )
            s.executeUpdate(
                "create table profile_settings (captured_at text not null, idp integer not null, active_idp integer not null, " +
                    "name text, dia_min integer, carb_entry integer, max_bolus real, segments_json text not null, " +
                    "control_iq_json text, primary key (captured_at, idp))",
            )
            // Profiles: idp 1 active, then idp 2 from 09:00; an inactive idp is captured too.
            s.executeUpdate("insert into profile_settings values ('2026-03-10 06:00:00', 1, 1, 'A', 300, 1, 15, '[[0, 0.8, 45, 9.0, 110]]', null)")
            s.executeUpdate("insert into profile_settings values ('2026-03-10 06:00:00', 2, 1, 'B', 240, 1, 15, '[[0, 9.9, 99, 9.9, 99]]', null)")
            s.executeUpdate("insert into profile_settings values ('2026-03-10 09:00:00', 2, 2, 'B', 240, 1, 15, '[[0, 1.0, 40, 8.0, 100], [720, 0.7, 50, 10.0, 120]]', null)")
            // Glucose, one reading with no value.
            s.executeUpdate("insert into cgm_readings values ('2026-03-10 09:50:00', 150, 'EGV'), ('2026-03-10 09:55:00', null, 'EGV'), ('2026-03-10 10:00:00', 160, 'EGV')")
            // A completed meal bolus, a Control-IQ correction, and a cancelled bolus whose carbs were re-entered.
            s.executeUpdate("insert into bolus_events values (1, '2026-03-10 09:30:00', 'Bolus', 'Completed', 4.0, 40, 5.0)")
            s.executeUpdate("insert into bolus_events values (2, '2026-03-10 09:45:00', 'Bolus', 'Completed', 0.3, null, 0.3)")
            s.executeUpdate("insert into bolus_events values (3, '2026-03-10 09:26:00', 'Bolus', 'User Aborted', 0.0, 40, 4.0)")
            // Control-IQ above profile, its suspension with no profile rate kept, and a row with no duration.
            s.executeUpdate("insert into basal_events values (10, '2026-03-10 09:50:00', 'algorithmDelivery', 5.0, 1.6, 1.0)")
            s.executeUpdate("insert into basal_events values (11, '2026-03-10 09:55:00', 'algorithmDelivery (control-iq suspension)', 5.0, 0.0, null)")
            s.executeUpdate("insert into basal_events values (12, '2026-03-10 10:00:00', 'profileDelivery', 0.0, 1.0, 1.0)")
            // Carbs logged on the watch, and an unknown amount.
            s.executeUpdate("insert into carb_entries values (1, '2026-03-10 09:40:00', 15, 'exact', 'low-prompt', null, '2026-03-10 09:40:00')")
            s.executeUpdate("insert into carb_entries values (2, '2026-03-10 09:41:00', null, 'unknown', 'manual', null, '2026-03-10 09:41:00')")
        }
    }

    @After
    fun close() {
        db.close()
        file.delete()
    }

    private val store = SuggestionHistory.Store { sql, args ->
        db.prepareStatement(sql).use { st ->
            args.forEachIndexed { i, a -> st.setString(i + 1, a) }
            st.executeQuery().use { rs ->
                val n = rs.metaData.columnCount
                buildList { while (rs.next()) add((1..n).map { rs.getObject(it) }) }
            }
        }
    }

    private val settings = SuggestionSettings(maxOnBoard = 5.0)

    private fun read() = SuggestionHistory.read(store, zone, at("2026-03-10 10:00:00"), at("2026-03-10 10:00:00"))

    @Test
    fun readsEveryKindOfRow() {
        val inputs = read().inputsAt(at("2026-03-10 10:00:00"), settings)!!
        assertEquals(listOf(Glucose(at("2026-03-10 09:50:00"), 150.0), Glucose(at("2026-03-10 10:00:00"), 160.0)), inputs.glucose)
        assertEquals(listOf(Bolus(at("2026-03-10 09:30:00"), 4.0), Bolus(at("2026-03-10 09:45:00"), 0.3)), inputs.boluses)
        assertEquals(
            listOf(BasalDelivery(at("2026-03-10 09:50:00"), 5.0, 1.6, 1.0), BasalDelivery(at("2026-03-10 09:55:00"), 5.0, 0.0)),
            inputs.basal,
        )
        assertEquals(listOf(Carbs(at("2026-03-10 09:30:00"), 40.0, CarbSource.WITH_BOLUS, 0.8), Carbs(at("2026-03-10 09:40:00"), 15.0)), inputs.carbs)
        assertEquals(
            PumpProfile(listOf(ProfileSegment(0, 1.0, 40.0, 8.0, 100.0), ProfileSegment(720, 0.7, 50.0, 10.0, 120.0)), 4.0),
            inputs.profile,
        )
    }

    @Test
    fun usesTheProfileActiveAtTheTime() {
        val history = SuggestionHistory.read(store, zone, at("2026-03-10 07:00:00"), at("2026-03-10 10:00:00"))
        assertEquals(PumpProfile(listOf(ProfileSegment(0, 0.8, 45.0, 9.0, 110.0)), 5.0), history.inputsAt(at("2026-03-10 08:00:00"), settings)!!.profile)
        assertNull(history.inputsAt(at("2026-03-10 05:00:00"), settings))
    }

    @Test
    fun keepsOnlyTheLastTwelveHoursAndNothingLater() {
        val inputs = read().inputsAt(at("2026-03-10 09:52:00"), settings)!!
        assertEquals(listOf(Glucose(at("2026-03-10 09:50:00"), 150.0)), inputs.glucose)
        assertEquals(1, inputs.basal.size)
        val late = read().inputsAt(at("2026-03-10 21:46:00"), settings)!!
        assertEquals(emptyList<Bolus>(), late.boluses)
    }

    @Test
    fun mergesDexcomShareReadingsSeenOnce() {
        val dexcom = listOf(
            Glucose(at("2026-03-10 09:55:20"), 156.0), // fills the store's gap
            Glucose(at("2026-03-10 10:00:40"), 161.0), // the store's 10:00 reading, seen again
        )
        val inputs = read().inputsAt(at("2026-03-10 10:01:00"), settings, dexcom)!!
        assertEquals(listOf(150.0, 156.0, 160.0), inputs.glucose.map { it.mgdl })
    }
}
