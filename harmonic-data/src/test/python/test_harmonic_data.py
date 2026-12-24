"""Harmonic's data on the phone, through its public functions, on the real engine.

Run by Gradle (`:harmonic-data:testPython`), which puts the pinned engine and this
module's Python on the path and names the synthetic database in
HARMONIC_SYNTHETIC_DB, and the test store (the same database plus shapes real stores
hold, written by real_shapes.py) in HARMONIC_TEST_STORE. Every row here is synthetic.
"""

import collections
import contextlib
import copy
import io
import json
import os
import shutil
import sqlite3
import tempfile
import unittest
from datetime import datetime, timezone
from unittest import mock

from ciq_autotune import settings, watched_change
from ciq_autotune.events import CarbEntry
from ciq_autotune.store import Store
from ciq_autotune.uncertainty import Estimate

from harmonic_data import answers, feed, move, server

TZ = "America/Phoenix"  # UTC-7 all year: no daylight saving to reason about
EPOCH_2008 = 1199145600


def pump_time(wall: str) -> int:
    """The pump's clock for a wall-clock time: seconds since 2008 on that wall clock."""
    return int(datetime.fromisoformat(wall).replace(tzinfo=timezone.utc).timestamp()) - EPOCH_2008


def event(name, seq, wall, **fields):
    """A pump record as the app sends it; the instant is Phoenix's, UTC-7."""
    return {"name": name, "seqNum": seq, "pumpTimeSec": pump_time(wall),
            "epochSec": pump_time(wall) + EPOCH_2008 + 7 * 3600, "ownTimeSec": pump_time(wall), **fields}


def basal(seq, wall, rate_mu, profile_mu=600, source=3):
    return event("LidBasalDelivery", seq, wall, commandedRateSourceRaw=source,
                 commandedRate=rate_mu, profileBasalRate=profile_mu)


def engines_own(timeline):
    """A served day's timeline without what the phone adds to it: which boluses Control-IQ gave."""
    return {**timeline, "boluses": [{k: v for k, v in b.items() if k != "control_iq"} for b in timeline["boluses"]]}


def rows(path, sql):
    with Store.open_readonly(path) as store:
        return [tuple(r) for r in store.conn.execute(sql)]


class Folder(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.dir)

    def path(self, name):
        return os.path.join(self.dir, name)

    def synthetic_export(self):
        """A copy of the synthetic database, as the website would export it, with
        carbs, an answered prompt, a Focus and a saved password added."""
        path = self.path("export.sqlite")
        shutil.copyfile(os.environ["HARMONIC_SYNTHETIC_DB"], path)
        feed.use_zone(TZ)
        with Store.open(path) as web:
            web.upsert_carb_entry(CarbEntry(t=datetime(2024, 6, 3, 15, 0), grams=20.0,
                                            certainty="exact", source="manual"))
            web.record_carb_entry_with_response(
                CarbEntry(t=datetime(2024, 6, 4, 22, 10), grams=15.0, certainty="estimate",
                          source="low-prompt"),
                detector="low", anchor_t=datetime(2024, 6, 4, 22, 0))
            web.pin_focus("basal", "2024-06-05 08:00:00")
            web.set_credentials(email="synthetic@example.invalid", password_encrypted=b"x",
                                region="US", updated_at="2024-06-01 00:00:00")
        return path


HOUR = 3600


class DaysAsLived(Folder):
    """Day on a day the phone's clock changed (#181). A made-up phone lives through ``zones``, its offset
    from UTC in hours from each moment, and hands over what the app does, as it happens."""

    def instant(self, utc: str) -> int:
        return int(datetime.fromisoformat(utc).replace(tzinfo=timezone.utc).timestamp())

    def wall(self, moment: int, offset: float) -> str:
        return datetime.fromtimestamp(moment + int(offset * HOUR), timezone.utc).strftime("%Y-%m-%d %H:%M:%S")

    def offset(self, zones, moment):
        return [hours for since, hours in zones if since <= moment][-1]

    def told(self, zones, now):
        """What ``PumpClock.phoneZones`` gives at ``now``."""
        seen = [[since, int(hours * HOUR)] for since, hours in zones if since <= now]
        return json.dumps(seen + [[now, seen[-1][1]]])

    def bg(self, moment):
        return 90 + moment // 300 % 97  # each reading its own for eight hours

    def pump_batch(self, zones, moments, pump_offset):
        """A reading, and a basal record two minutes after it, at each moment. The pump's clock keeps ``pump_offset``."""
        batch = []
        for m in moments:
            for name, at, seq, fields in (
                    ("LidCgmDataG7", m, m // 300 * 2, dict(glucoseValueStatusRaw=0, currentGlucoseDisplayValue=self.bg(m),
                     egvTimeStamp=pump_time(self.wall(m, self.offset(zones, m))), readingMoment=m,
                     readingPumpTime=pump_time(self.wall(m, pump_offset)))),
                    ("LidBasalDelivery", m + 120, m // 300 * 2 + 1, dict(commandedRateSourceRaw=3, commandedRate=800, profileBasalRate=600))):
                batch.append({"name": name, "seqNum": seq, "moment": at, "epochSec": at,
                              "pumpTimeSec": pump_time(self.wall(at, self.offset(zones, at))), **fields})
        return batch

    def live(self, store, zones, start, end, source="pump"):
        """From ``start`` to ``end``, a reading every five minutes, handed over an hour at a time with the
        hour before it, as the app hands over a day again."""
        moments = range(start, end, 300)
        for i in range(0, len(moments), 12):
            batch, now = moments[max(0, i - 12):i + 12], moments[min(i + 11, len(moments) - 1)] + 200
            if source == "pump":
                feed.record_pump_history(store, TZ, json.dumps(self.pump_batch(zones, batch, zones[0][1])), self.told(zones, now))
            else:
                feed.record_glucose(store, TZ, json.dumps(
                    [{"t": self.wall(m, self.offset(zones, m)), "mgdl": self.bg(m), "moment": m} for m in moments[i:i + 12]]),
                    self.told(zones, now))

    def day(self, store, iso):
        return json.loads(answers.day(store, iso))["answer"]

    def drawn(self, day):
        return [(r["stretch"], r["t"], r["bg"]) for r in day["timeline"]["cgm"]]

    def lived(self, zones, start, end, iso, stretches):
        """Every reading of ``iso``, by its stretch, in the order lived. ``stretches``: each one's zone, by number."""
        found = []
        for m in range(start, end, 300):
            wall, zone = self.wall(m, self.offset(zones, m)), [i for i, (since, _) in enumerate(zones) if since <= m][-1]
            if wall[:10] == iso:
                found.append((stretches.index(zone), wall, float(self.bg(m))))
        return found

    def check(self, zones, iso, stretches, source="pump"):
        """The day has every reading lived on it and no other, its stretches as given."""
        store = self.path(f"{source} {iso} {len(os.listdir(self.dir))}.sqlite")
        start, end = zones[0][0], zones[-1][0] + 40 * HOUR
        self.live(store, zones, start, end, source)
        day = self.day(store, iso)
        self.assertEqual([(s["start"][5:16], s["end"][5:16], s["before"], s["after"]) for s in day["timeline"]["stretches"]],
                         [s[1:] for s in stretches])
        self.assertEqual(self.drawn(day), self.lived(zones, start, end, iso, [s[0] for s in stretches]))
        return store, day

    def test_after_a_move_west_no_reading_is_lost_and_the_day_is_three_hours_longer(self):
        zones = [(self.instant("2026-12-02T08:00"), -5), (self.instant("2026-12-03T19:00"), -8)]
        for source in ("pump", "phone"):
            store, day = self.check(zones, "2026-12-03", [(0, "12-03 00:00", "12-03 14:00", None, -180),
                                                          (1, "12-03 11:00", "12-04 00:00", -180, None)], source)
            self.assertEqual(len(day["timeline"]["cgm"]), 27 * 12)
            if source == "pump":
                # The profile's basal is counted over the same 27 hours as the delivered (#297).
                totals = day["timeline"]["insulin_totals"]
                self.assertAlmostEqual(totals["basal"], 0.8 * 27)
                self.assertAlmostEqual(totals["basal_programmed"], 0.6 * 27)
            # The engine's own table lost some: this is what Day had to draw from before.
            stored = rows(store, "SELECT count(*) FROM cgm_readings WHERE t LIKE '2026-12-03%'")[0][0]
            self.assertLess(stored, 27 * 12)

    def test_after_a_move_east_the_day_is_shorter_and_has_no_hole(self):
        zones = [(self.instant("2026-12-02T09:00"), -8), (self.instant("2026-12-03T22:00"), -5)]
        for source in ("pump", "phone"):
            _, day = self.check(zones, "2026-12-03", [(0, "12-03 00:00", "12-03 14:00", None, 180),
                                                      (1, "12-03 17:00", "12-04 00:00", 180, None)], source)
            self.assertEqual(len(day["timeline"]["cgm"]), 21 * 12)
            if source == "pump":
                totals = day["timeline"]["insulin_totals"]
                self.assertAlmostEqual(totals["basal"], 0.8 * 21)
                self.assertAlmostEqual(totals["basal_programmed"], 0.6 * 21)

    def test_a_move_across_midnight_gives_each_day_the_hours_lived_on_it(self):
        west = [(self.instant("2026-12-02T08:00"), -5), (self.instant("2026-12-04T06:00"), -8)]  # 1 AM on the 4th
        self.check(west, "2026-12-03", [(0, "12-03 00:00", "12-04 00:00", None, None), (1, "12-03 22:00", "12-04 00:00", -180, None)])
        self.check(west, "2026-12-04", [(0, "12-04 00:00", "12-04 01:00", None, -180), (1, "12-04 00:00", "12-05 00:00", None, None)])
        east = [(self.instant("2026-12-02T09:00"), -8), (self.instant("2026-12-04T06:00"), -5)]  # 10 PM on the 3rd
        self.check(east, "2026-12-03", [(0, "12-03 00:00", "12-03 22:00", None, 180)])
        self.check(east, "2026-12-04", [(1, "12-04 01:00", "12-05 00:00", 180, None)])

    def test_the_days_daylight_saving_begins_and_ends(self):
        self.check([(self.instant("2026-10-31T08:00"), -7), (self.instant("2026-11-01T09:00"), -8)], "2026-11-01",
                   [(0, "11-01 00:00", "11-01 02:00", None, -60), (1, "11-01 01:00", "11-02 00:00", -60, None)])
        self.check([(self.instant("2026-03-07T09:00"), -8), (self.instant("2026-03-08T10:00"), -7)], "2026-03-08",
                   [(0, "03-08 00:00", "03-08 02:00", None, 60), (1, "03-08 03:00", "03-09 00:00", 60, None)])

    def test_two_moves_in_a_day_and_an_offset_of_half_an_hour(self):
        zones = [(self.instant("2026-12-02T20:00"), 4), (self.instant("2026-12-03T06:00"), 5.5), (self.instant("2026-12-03T12:00"), 4)]
        self.check(zones, "2026-12-03", [(0, "12-03 00:00", "12-03 10:00", None, 90), (1, "12-03 11:30", "12-03 17:30", 90, -90),
                                         (2, "12-03 16:00", "12-04 00:00", -90, None)])

    def test_a_day_with_no_clock_change_is_the_engines_own(self):
        zones = [(self.instant("2026-12-01T08:00"), -5), (self.instant("2026-12-03T19:00"), -8)]
        store = self.path("phone.sqlite")
        self.live(store, zones, zones[0][0], zones[-1][0] + 40 * HOUR)
        for iso in ("2026-12-02", "2026-12-04"):
            day = self.day(store, iso)
            self.assertNotIn("stretches", day["timeline"])
            start = datetime.fromisoformat(iso)
            with Store.open(store) as s:
                self.assertEqual(engines_own(day["timeline"]), json.loads(json.dumps(
                    answers.timeline(s, start, start + answers.timedelta(days=1)))))

    def test_boluses_and_basal_of_a_repeated_hour_stay_in_their_own_pass(self):
        zones = [(self.instant("2026-12-02T08:00"), -5), (self.instant("2026-12-03T19:00"), -8)]
        store = self.path("phone.sqlite")
        self.live(store, zones, zones[0][0], zones[-1][0] + 20 * HOUR)
        # One at 1 PM before the move and one at 12:30 PM after it: by the clock alone they would swap.
        doses = [(900001, self.instant("2026-12-03T18:00"), 1.0), (900002, self.instant("2026-12-03T20:30"), 2.0)]
        feed.record_pump_history(store, TZ, json.dumps(
            [{**event("LidBolusCompleted", seq, self.wall(m, self.offset(zones, m)), bolusId=seq, completionStatusRaw=3, iob=0.0,
                      insulinDelivered=units, insulinRequested=units), "epochSec": m, "moment": m} for seq, m, units in doses]),
            self.told(zones, zones[-1][0] + 20 * HOUR))
        eaten = self.instant("2026-12-03T21:15")
        feed.log_carbs(store, TZ, "2026-12-03 13:15:00", 20.0, None, eaten, self.told(zones, eaten))
        day = self.day(store, "2026-12-03")
        self.assertEqual([(b["stretch"], b["t"][11:16], b["insulin"]) for b in day["timeline"]["boluses"]],
                         [(0, "13:00", 1.0), (1, "12:30", 2.0)])
        self.assertEqual([(c["stretch"], c["t"][11:16]) for c in day["carb_entries"]], [(1, "13:15")])
        basals = [(b["stretch"], b["t"]) for b in day["timeline"]["basal"]]
        self.assertEqual(basals, sorted(basals))
        self.assertEqual(len([1 for stretch, t in basals if stretch == 0 and "11:00" <= t[11:16] < "14:00"]), 36)
        self.assertEqual(len([1 for stretch, t in basals if stretch == 1 and "11:00" <= t[11:16] < "14:00"]), 36)

    def test_the_pumps_copy_replaces_the_phones_and_only_its_own(self):
        zones = [(self.instant("2026-12-02T08:00"), -5), (self.instant("2026-12-03T19:00"), -8)]
        store = self.path("phone.sqlite")
        start, end = zones[0][0], zones[-1][0] + 20 * HOUR
        self.live(store, zones, start, end, "phone")
        self.live(store, zones, start, zones[-1][0] + 2 * HOUR)
        self.assertEqual(self.drawn(self.day(store, "2026-12-03")), self.lived(zones, start, end, "2026-12-03", [0, 1]))
        before = rows(store, "SELECT revision FROM recorded_data_revision")
        batch = json.dumps(self.pump_batch(zones, range(zones[-1][0], zones[-1][0] + 2 * HOUR, 300), -5))
        self.assertNotIn("lived", json.loads(feed.record_pump_history(store, TZ, batch, self.told(zones, end))))
        self.assertEqual(before, rows(store, "SELECT revision FROM recorded_data_revision"))

    def test_a_reading_dated_before_the_pumps_set_clock_was_measured_moves_when_it_is(self):
        zones = [(self.instant("2026-12-02T08:00"), -5), (self.instant("2026-12-03T19:00"), -8)]
        store = self.path("phone.sqlite")
        end = zones[-1][0] + 20 * HOUR
        self.live(store, zones, zones[0][0], end)
        m = end + 300
        [reading, _] = self.pump_batch(zones, [m], -8)
        for wrong in (-3 * HOUR, 0):
            batch = [{**reading, "moment": m + wrong, "readingMoment": m + wrong + 7}]
            feed.record_pump_history(store, TZ, json.dumps(batch), self.told(zones, m + 60))
        # The reading three hours before has the same stamp, from before the pump was set back, and stays.
        self.assertEqual(rows(store, "SELECT moment, bg FROM lived_readings WHERE pump_time = "
                                     f"{reading['readingPumpTime']} ORDER BY moment"),
                         [(m - 3 * HOUR, float(self.bg(m - 3 * HOUR))), (m + 7, float(self.bg(m)))])

    def test_two_readings_with_one_pump_stamp_and_value_are_both_kept(self):
        """The pump is set back as he lands, so its stamps come round again, and his glucose is flat."""
        zones = [(self.instant("2026-12-02T08:00"), -5), (self.instant("2026-12-03T19:00"), -8)]
        store, end = self.path("phone.sqlite"), zones[-1][0] + 12 * HOUR
        self.bg = lambda moment: 120

        def batch(moments):
            return [{**r, "readingPumpTime": r["egvTimeStamp"]} if "egvTimeStamp" in r else r for r in self.pump_batch(zones, moments, -5)]
        for now in range(zones[0][0] + HOUR, end + 1, HOUR):
            last = json.dumps(batch(range(max(zones[0][0], now - 24 * HOUR), now, 300)))
            feed.record_pump_history(store, TZ, last, self.told(zones, now))
        self.assertEqual(self.drawn(self.day(store, "2026-12-03")), self.lived(zones, zones[0][0], end, "2026-12-03", [0, 1]))
        self.assertNotIn("lived", json.loads(feed.record_pump_history(store, TZ, last, self.told(zones, end))))

    def test_a_time_the_engine_no_longer_gives_a_reading_is_not_drawn_as_another(self):
        """Once the pump is set to the new zone, the engine's table gets the readings before it again, under other times."""
        zones = [(self.instant("2026-12-02T08:00"), -5), (self.instant("2026-12-03T19:00"), -8)]
        store, end = self.path("phone.sqlite"), zones[-1][0] + 20 * HOUR
        self.live(store, zones, zones[0][0], end)
        again = [{**r, "egvTimeStamp": r["egvTimeStamp"] + 90} for r in self.pump_batch(zones, range(zones[-1][0] - 6 * HOUR, zones[-1][0], 300), -5)
                 if "egvTimeStamp" in r]
        feed.record_pump_history(store, TZ, json.dumps(again), self.told(zones, end))
        self.assertEqual(self.drawn(self.day(store, "2026-12-03")), self.lived(zones, zones[0][0], end, "2026-12-03", [0, 1]))

    def test_a_change_seen_while_the_phones_clock_was_ahead_is_forgotten(self):
        zones = [(self.instant("2026-12-02T08:00"), -5), (self.instant("2026-12-03T19:00"), -8)]
        store, summer = self.path("phone.sqlite"), self.instant("2027-06-01T12:00")
        feed.record_glucose(store, TZ, "[]", self.told(zones[:1] + [(self.instant("2027-03-14T07:00"), -4)], summer))
        self.live(store, zones, zones[0][0], zones[-1][0] + 20 * HOUR)
        self.assertEqual(rows(store, "SELECT since, offset FROM lived_zones"), [(since, hours * HOUR) for since, hours in zones])
        self.assertEqual(len(self.day(store, "2026-12-03")["timeline"]["cgm"]), 27 * 12)

    def test_a_move_outlives_a_phone_clock_that_was_behind_for_a_while(self):
        zones = [(self.instant("2026-12-02T08:00"), -5), (self.instant("2026-12-03T19:00"), -8)]
        store, _ = self.check(zones, "2026-12-03", [(0, "12-03 00:00", "12-03 14:00", None, -180), (1, "12-03 11:00", "12-04 00:00", -180, None)])
        # Behind the move, and behind all the app knows of.
        for wrong in ([[zones[0][0], -5 * HOUR], [self.instant("2026-12-02T22:01"), -8 * HOUR]], [[self.instant("2026-01-01T08:00"), -8 * HOUR]]):
            feed.record_glucose(store, TZ, "[]", json.dumps(wrong))
            feed.record_glucose(store, TZ, "[]", self.told(zones, zones[-1][0] + 41 * HOUR))
            self.assertEqual(rows(store, "SELECT since, offset FROM lived_zones"), [(since, hours * HOUR) for since, hours in zones])
        self.assertEqual(len(self.drawn(self.day(store, "2026-12-03"))), 27 * 12)

    def test_the_moment_daylight_saving_ended_stays_once_he_has_left_that_zone(self):
        """The app then has it from when the phone was first asked after it."""
        ended = self.instant("2026-11-01T09:00")
        store = self.path("phone.sqlite")
        zones = [(self.instant("2026-10-31T08:00"), -7), (ended, -8)]
        feed.record_glucose(store, TZ, "[]", self.told(zones, ended + HOUR))
        feed.record_glucose(store, TZ, "[]", self.told([zones[0], (ended + 280, -8), (ended + 9 * HOUR, -5)], ended + 10 * HOUR))
        self.assertEqual([since for (since,) in rows(store, "SELECT since FROM lived_zones")], [zones[0][0], ended, ended + 9 * HOUR])

    def test_a_first_look_with_the_phones_clock_ahead_is_put_right(self):
        store, now = self.path("phone.sqlite"), self.instant("2026-12-02T08:00")
        for at in (self.instant("2027-01-20T08:00"), now):
            feed.record_glucose(store, TZ, "[]", json.dumps([[at, -5 * HOUR]]))
        self.assertEqual(rows(store, "SELECT since, offset FROM lived_zones"), [(now, -5 * HOUR)])

    def test_the_upgrade_keeps_every_stored_row_and_shows_it_where_it_was(self):
        # A store as the app before this one left it, on the morning of a move.
        zones = [(self.instant("2026-12-02T08:00"), -5), (self.instant("2026-12-03T19:00"), -8)]
        store, upgraded = self.path("phone.sqlite"), self.instant("2026-12-03T15:02")  # 10:02 AM
        with mock.patch.object(feed.lived, "write", return_value=0):
            self.live(store, zones, zones[0][0], upgraded)
        tables = "SELECT name FROM sqlite_master WHERE type = 'table'"
        self.assertFalse([t for (t,) in rows(store, tables) if t.startswith("lived")])
        everything = {t: rows(store, f"SELECT * FROM {t}") for (t,) in rows(store, tables) if t in
                      ("cgm_readings", "basal_events", "bolus_events", "pump_events", "carb_entries")}
        before = self.day(store, "2026-12-02")
        with Store.open(store) as s:
            version = s.conn.execute("PRAGMA user_version").fetchone()[0]

        # The new app starts: the phone had kept its offset since noon the day before.
        since = self.instant("2026-12-02T17:00")
        known = [(since, -5), zones[1]]
        self.live(store, known, upgraded // 300 * 300 + 300, zones[-1][0] + 20 * HOUR)
        for table, stored in everything.items():
            self.assertLessEqual(set(r for r in stored if "2026-12-03 11" > max(str(v) for v in r if isinstance(v, str))),
                                 set(rows(store, f"SELECT * FROM {table}")), table)
        self.assertEqual(self.day(store, "2026-12-02"), before)
        with Store.open(store) as s:
            self.assertEqual(s.conn.execute("PRAGMA user_version").fetchone()[0], version)
        day = self.day(store, "2026-12-03")
        self.assertEqual(self.drawn(day), self.lived(zones, zones[0][0], zones[-1][0] + 20 * HOUR, "2026-12-03", [0, 1]))

    def test_a_time_whose_zone_is_not_known_gets_none(self):
        zones = [(self.instant("2026-12-03T12:00"), -5)]
        store = self.path("phone.sqlite")
        m = self.instant("2026-12-01T12:00")
        feed.record_glucose(store, TZ, json.dumps([{"t": self.wall(m, -5), "mgdl": 120, "moment": m}]), self.told(zones, zones[0][0]))
        self.assertEqual(rows(store, "SELECT t FROM cgm_readings"), [("2026-12-01 07:00:00",)])
        self.assertEqual(rows(store, "SELECT count(*) FROM lived_readings"), [(0,)])

    def test_a_kept_travel_day_is_worked_out_again_when_only_its_moments_change(self):
        zones = [(self.instant("2026-12-02T08:00"), -5), (self.instant("2026-12-03T19:00"), -8)]
        store, _ = self.check(zones, "2026-12-03", [(0, "12-03 00:00", "12-03 14:00", None, -180), (1, "12-03 11:00", "12-04 00:00", -180, None)])
        first = self.drawn(self.day(store, "2026-12-03"))
        with Store.open(store) as s, s._write_transaction():
            s.conn.execute("DELETE FROM lived_readings WHERE moment = ?", (zones[-1][0] - HOUR,))
            s._advance_revision(recorded_data=True)
        self.assertEqual(len(self.drawn(self.day(store, "2026-12-03"))), len(first) - 1)


class ProfileBasal(Folder):
    """What the Insulin card takes Control-IQ's part from (#297): the basal delivered, and what the pump
    profile's rates would have delivered, counted over the same records for the same time."""

    def basal_of(self, iso, records):
        """(delivered, programmed) on ``iso``, of (wall, delivered mU/h, profile mU/h) five minutes apart."""
        store = self.path(f"{len(os.listdir(self.dir))}.sqlite")
        feed.record_pump_history(store, TZ, json.dumps([basal(i + 1, *r) for i, r in enumerate(records)]))
        self.answer = json.loads(answers.day(store, iso))["answer"]
        totals = self.answer["timeline"]["insulin_totals"]
        self.assertAlmostEqual(totals["total"], totals["basal"])
        return totals["basal"], totals["basal_programmed"]

    def records(self, start, end, rate=800, profile=600):
        first, last = datetime.fromisoformat(start), datetime.fromisoformat(end)
        times = range(0, int((last - first).total_seconds()), 300)
        return [((first + answers.timedelta(seconds=s)).isoformat(" "), rate, profile) for s in times]

    def check(self, found, delivered, programmed):
        self.assertAlmostEqual(found[0], delivered)
        self.assertAlmostEqual(found[1], programmed)

    def test_a_whole_day(self):
        self.check(self.basal_of("2026-12-02", self.records("2026-12-01 12:00", "2026-12-03 12:00")), 0.8 * 24, 0.6 * 24)

    def test_a_suspend_holds_back_the_whole_rate_with_the_pumps_no_rate_too(self):
        # 0xFFFF is what the pump writes for the profile's rate while suspended. This one runs over midnight.
        records = (self.records("2026-12-01 12:00", "2026-12-01 23:00")
                   + self.records("2026-12-01 23:00", "2026-12-02 01:00", rate=0, profile=0xFFFF)
                   + self.records("2026-12-02 01:00", "2026-12-02 02:00", rate=0)
                   + self.records("2026-12-02 02:00", "2026-12-03 12:00"))
        self.check(self.basal_of("2026-12-02", records), 0.8 * 22, 0.6 * 24)
        # The rate the chart draws the first hour of it by: none of the day's own records there has one.
        self.assertEqual(self.answer["profile_rate_before"], 0.6)
        self.assertIsNone(self.answer["timeline"]["basal"][0]["profile_basal_rate"])

    def test_time_with_no_pump_record_counts_for_neither(self):
        # The last record before the gap stands for ten minutes, the engine's most.
        records = self.records("2026-12-01 12:00", "2026-12-02 06:00") + self.records("2026-12-02 09:00", "2026-12-03 12:00")
        hours = 24 - 3 + 5 / 60
        self.check(self.basal_of("2026-12-02", records), 0.8 * hours, 0.6 * hours)

    def test_today_counts_only_as_far_as_the_pump_has_told(self):
        self.check(self.basal_of("2026-12-02", self.records("2026-12-01 12:00", "2026-12-02 14:00")), 0.8 * 14, 0.6 * 14)

    def test_no_rate_ever_reported_leaves_the_profiles_part_unknown(self):
        records = self.records("2026-12-02 00:00", "2026-12-02 01:00", rate=0, profile=0xFFFF) + self.records("2026-12-02 01:00", "2026-12-04 00:00")
        delivered, programmed = self.basal_of("2026-12-02", records)
        self.assertAlmostEqual(delivered, 0.8 * 23)
        self.assertIsNone(programmed)
        self.check(self.basal_of("2026-12-03", records), 0.8 * 24, 0.6 * 24)


class PumpHistory(Folder):
    def test_pump_records_land_on_the_pumps_wall_clock_keyed_by_seq_num(self):
        store = self.path("phone.sqlite")
        records = [
            basal(501, "2026-12-01 08:00:00", 850, profile_mu=700, source=3),
            basal(502, "2026-12-01 08:05:00", 700, profile_mu=700, source=1),
            event("LidCgmDataG7", 503, "2026-12-01 08:06:10", glucoseValueStatusRaw=0,
                  currentGlucoseDisplayValue=142, egvTimeStamp=pump_time("2026-12-01 08:04:58")),
            event("LidBolusRequestedMsg1", 504, "2026-12-01 08:07:00", bolusId=77, carbAmount=45,
                  bg=142, iob=0.5, carbRatioRaw=9000),
            event("LidBolusCompleted", 505, "2026-12-01 08:09:00", bolusId=77, completionStatusRaw=3, iob=0.0,
                  insulinDelivered=5.0, insulinRequested=5.0),
            event("LidAaUserModeChange", 506, "2026-12-01 09:00:00", currentUserModeRaw=2,
                  exerciseTime=60),
            event("LidAlarmActivated", 507, "2026-12-01 09:01:00"),
        ]
        written = json.loads(feed.record_pump_history(store, TZ, json.dumps(records)))
        self.assertEqual(written, {"basal": 2, "bolus": 1, "cgm": 1, "iob": 0, "pump": 1})
        self.assertEqual(rows(store, "SELECT seq_num, t, delivery_type, duration_mins, basal_rate, "
                                     "profile_basal_rate FROM basal_events ORDER BY seq_num"),
                         [(501, "2026-12-01 08:00:00", "algorithmDelivery", 5.0, 0.85, 0.7),
                          (502, "2026-12-01 08:05:00", "profileDelivery", 5.0, 0.7, 0.7)])
        # A reading is keyed by its own time, not when the pump stored it.
        self.assertEqual(rows(store, "SELECT t, bg FROM cgm_readings"), [("2026-12-01 08:04:58", 142.0)])
        self.assertEqual(rows(store, "SELECT seq_num, t, insulin, carbs, bg, carb_ratio FROM bolus_events"),
                         [(505, "2026-12-01 08:09:00", 5.0, 45.0, 142.0, 9.0)])
        self.assertEqual(rows(store, "SELECT seq_num, event_type, duration_mins FROM pump_events"),
                         [(506, "Exercise", 60.0)])

        # The same events again, as after a reconnect: merged, never doubled.
        feed.record_pump_history(store, TZ, json.dumps(records))
        self.assertEqual(rows(store, "SELECT count(*) FROM basal_events"), [(2,)])
        self.assertEqual(rows(store, "SELECT count(*) FROM bolus_events"), [(1,)])

    def test_bolus_requests_sent_without_their_completion_change_nothing(self):
        # The app sends a day of requests more than it sends of the rest (PumpHistorySync, #170).
        store = self.path("phone.sqlite")
        request = event("LidBolusRequestedMsg1", 504, "2026-12-01 08:07:00", bolusId=77, carbAmount=45,
                        bg=142, iob=0.5, carbRatioRaw=9000)
        completed = event("LidBolusCompleted", 505, "2026-12-01 08:14:00", bolusId=77, completionStatusRaw=3, iob=0.0,
                          insulinDelivered=5.0, insulinRequested=5.0)
        feed.record_pump_history(store, TZ, json.dumps([request, completed]))
        written = json.loads(feed.record_pump_history(store, TZ, json.dumps([request])))
        self.assertEqual(set(written.values()), {0})
        self.assertEqual(rows(store, "SELECT seq_num, carbs, carb_ratio FROM bolus_events"), [(505, 45.0, 9.0)])

    def bolus(self, seq, bolus_id, wall, carbs):
        """A bolus's four records: its requests at ``seq`` to ``seq + 2``, its completion after them."""
        return [
            event("LidBolusRequestedMsg1", seq, wall, bolusId=bolus_id, carbAmount=carbs, bg=142, iob=0.5,
                  carbRatioRaw=9000),
            event("LidBolusRequestedMsg2", seq + 1, wall, bolusId=bolus_id, optionsRaw=1, standardPercent=100,
                  duration=0, isf=40, targetBg=110, userOverrideRaw=0, declinedCorrectionRaw=0, selectedIobRaw=1),
            event("LidBolusRequestedMsg3", seq + 2, wall, bolusId=bolus_id, foodBolusSize=5.0,
                  correctionBolusSize=0.0, totalBolusSize=5.0),
            event("LidBolusCompleted", seq + 3, wall, bolusId=bolus_id, completionStatusRaw=3, iob=0.0,
                  insulinDelivered=5.0, insulinRequested=5.0),
        ]

    def test_a_bolus_that_lost_its_requests_gets_them_back_and_no_other_changes(self):
        store = self.path("phone.sqlite")
        lost = self.bolus(601, 81, "2026-12-01 08:07:00", 45)
        part = self.bolus(611, 82, "2026-12-01 12:00:00", 30)
        whole = self.bolus(621, 83, "2026-12-01 18:00:00", 60)
        gone = self.bolus(631, 84, "2026-12-01 20:00:00", 20)
        unknown = self.bolus(641, 85, "2026-12-01 22:00:00", 10)
        columns = ("seq_num, t, insulin, carbs, bg, bolus_options, correction_insulin, food_insulin, pump_iob, "
                   "isf, target_bg, carb_ratio")
        everything = f"SELECT {columns} FROM bolus_events ORDER BY seq_num"
        feed.record_pump_history(store, TZ, json.dumps(lost + part + whole + gone))
        before = rows(store, everything)
        # Rebuilt without their requests, as the sync did (#170): two of them wholly, one without its first.
        feed.record_pump_history(store, TZ, json.dumps(lost[3:] + part[1:] + gone[3:]))
        damaged = rows(store, everything)
        self.assertEqual([r[3] for r in damaged], [None, None, 60.0, None])

        # The phone no longer has the requests of one, and never stored another.
        moved = [dict(r, pumpTimeSec=r["pumpTimeSec"] + 60) for r in whole]
        given = json.dumps(lost + part + moved + gone[1:] + unknown)
        self.assertEqual(feed.repair_boluses(store, TZ, given), 2)
        self.assertEqual(rows(store, everything), before[:3] + damaged[3:])
        self.assertEqual(feed.repair_boluses(store, TZ, given), 0)

    def test_a_deliverys_length_comes_from_the_instants_not_the_wall_clock(self):
        # Clocks go back at 02:00: the pump's 01:55 and its second 01:00 are five minutes apart.
        store = self.path("phone.sqlite")
        first, second = basal(601, "2026-11-01 01:55:00", 800), basal(602, "2026-11-01 01:00:00", 800)
        second["epochSec"] = first["epochSec"] + 300
        feed.record_pump_history(store, "America/Denver", json.dumps([first, second]))
        self.assertEqual(rows(store, "SELECT seq_num, t, duration_mins FROM basal_events ORDER BY seq_num"),
                         [(601, "2026-11-01 01:55:00", 5.0), (602, "2026-11-01 01:00:00", 5.0)])

    def test_dexcom_readings_are_stored_at_their_wall_clock_time(self):
        store = self.path("phone.sqlite")
        readings = [{"t": "2026-12-01 08:02:30", "mgdl": 118},
                    {"t": "2026-12-01 08:07:30", "mgdl": None}]
        self.assertEqual(feed.record_glucose(store, TZ, json.dumps(readings)), 2)
        # Sent again, as Share returns the last hours each time: merged, not doubled.
        feed.record_glucose(store, TZ, json.dumps(readings))
        self.assertEqual(rows(store, "SELECT t, bg FROM cgm_readings ORDER BY t"),
                         [("2026-12-01 08:02:30", 118.0), ("2026-12-01 08:07:30", None)])

    def cgm(self, store, start, end):
        with Store.open_readonly(store) as s:
            return [(r.t.strftime("%H:%M:%S"), r.bg) for r in
                    s.cgm_readings(datetime.fromisoformat(start), datetime.fromisoformat(end))]

    def test_the_pumps_readings_and_dexcoms_of_one_sensor_draw_one_line(self):
        # One sensor, two clocks: Dexcom stamps each reading about three minutes after the
        # pump's drifted clock does, so a Dexcom reading sits under two minutes from the pump's
        # next one, holding the value before it.
        store = self.path("phone.sqlite")
        values = [150, 152, 155, 157, 160, 162]
        pump = [event("LidCgmDataG7", 700 + i, f"2026-12-01 09:{5 * i + 2:02d}:30", glucoseValueStatusRaw=0,
                      currentGlucoseDisplayValue=v, egvTimeStamp=pump_time(f"2026-12-01 09:{5 * i + 2:02d}:17"))
                for i, v in enumerate(values)]
        dexcom = [{"t": f"2026-12-01 09:{5 * i + 5:02d}:27", "mgdl": v} for i, v in enumerate(values)]
        feed.record_glucose(store, TZ, json.dumps(dexcom))
        feed.record_pump_history(store, TZ, json.dumps(pump))
        feed.record_glucose(store, TZ, json.dumps(dexcom))
        self.assertEqual(self.cgm(store, "2026-12-01 09:00", "2026-12-01 10:00"),
                         [(f"09:{5 * i + 2:02d}:17", float(v)) for i, v in enumerate(values)])

    def test_dexcom_fills_past_the_pumps_newest_reading_until_the_pump_reaches_it(self):
        store = self.path("phone.sqlite")
        reading = lambda seq, wall, v: event("LidCgmDataG7", seq, wall, glucoseValueStatusRaw=0,
                                             currentGlucoseDisplayValue=v, egvTimeStamp=pump_time(wall))
        feed.record_pump_history(store, TZ, json.dumps([reading(800, "2026-12-01 10:02:17", 140)]))
        # The pump is out of reach: Share's readings carry the line on.
        feed.record_glucose(store, TZ, json.dumps(
            [{"t": "2026-12-01 10:05:27", "mgdl": 140}, {"t": "2026-12-01 10:10:27", "mgdl": 144},
             {"t": "2026-12-01 10:15:27", "mgdl": 149}]))
        self.assertEqual(self.cgm(store, "2026-12-01 10:00", "2026-12-01 11:00"),
                         [("10:02:17", 140.0), ("10:10:27", 144.0), ("10:15:27", 149.0)])
        # The pump is back and its history fills the stretch: its readings replace Dexcom's.
        feed.record_pump_history(store, TZ, json.dumps(
            [reading(801, "2026-12-01 10:07:17", 144), reading(802, "2026-12-01 10:12:17", 149)]))
        self.assertEqual(self.cgm(store, "2026-12-01 10:00", "2026-12-01 11:00"),
                         [("10:02:17", 140.0), ("10:07:17", 144.0), ("10:12:17", 149.0)])

    def pump_reading(self, seq, wall, value):
        return event("LidCgmDataG7", seq, wall, glucoseValueStatusRaw=0,
                     currentGlucoseDisplayValue=value, egvTimeStamp=pump_time(wall))

    def test_the_phones_readings_stay_where_the_pump_has_none(self):
        # The pump was away and never got the readings from 10:07 to 10:17 (#194).
        store = self.path("phone.sqlite")
        feed.record_pump_history(store, TZ, json.dumps([self.pump_reading(810, "2026-12-01 10:02:17", 140)]))
        feed.record_glucose(store, TZ, json.dumps(
            [{"t": "2026-12-01 10:07:20", "mgdl": 144}, {"t": "2026-12-01 10:12:20", "mgdl": 149},
             {"t": "2026-12-01 10:17:20", "mgdl": 153}, {"t": "2026-12-01 10:22:20", "mgdl": 158}]))
        feed.record_pump_history(store, TZ, json.dumps([self.pump_reading(811, "2026-12-01 10:22:17", 158)]))
        self.assertEqual(self.cgm(store, "2026-12-01 10:00", "2026-12-01 11:00"),
                         [("10:02:17", 140.0), ("10:07:20", 144.0), ("10:12:20", 149.0), ("10:17:20", 153.0),
                          ("10:22:17", 158.0)])

    def test_a_late_reading_fills_a_stretch_the_pump_has_none_for(self):
        store = self.path("phone.sqlite")
        feed.record_pump_history(store, TZ, json.dumps(
            [self.pump_reading(820, "2026-12-01 10:02:17", 140), self.pump_reading(821, "2026-12-01 10:17:17", 153)]))
        feed.record_glucose(store, TZ, json.dumps(
            [{"t": "2026-12-01 10:02:20", "mgdl": 140}, {"t": "2026-12-01 10:07:20", "mgdl": 144},
             {"t": "2026-12-01 10:12:20", "mgdl": 149}, {"t": "2026-12-01 10:17:20", "mgdl": 153}]))
        self.assertEqual(self.cgm(store, "2026-12-01 10:00", "2026-12-01 11:00"),
                         [("10:02:17", 140.0), ("10:07:20", 144.0), ("10:12:20", 149.0), ("10:17:17", 153.0)])

    def test_the_phones_better_copy_of_a_reading_replaces_its_first(self):
        # Share's copy went in, then the sensor's own copy of the same reading replaced it on the phone.
        store = self.path("phone.sqlite")
        feed.record_glucose(store, TZ, json.dumps([{"t": "2026-12-01 10:05:27", "mgdl": 140}]))
        feed.record_glucose(store, TZ, json.dumps([{"t": "2026-12-01 10:04:10", "mgdl": 141}]))
        self.assertEqual(self.cgm(store, "2026-12-01 10:00", "2026-12-01 11:00"), [("10:04:10", 141.0)])

    def phone(self, *readings):
        """The phone's readings as the app hands them over: (wall-clock time, mg/dL) on 1 December, in number order."""
        return json.dumps([{"t": f"2026-12-01 {wall}", "mgdl": mgdl} for wall, mgdl in readings])

    def test_a_phone_reading_is_the_pumps_own_from_2_minutes_before_it_to_4_after(self):
        pump = json.dumps([self.pump_reading(830, "2026-12-01 10:22:00", 140)])
        for wall, stays in (("10:20:00", True), ("10:20:01", False), ("10:25:59", False), ("10:26:00", True)):
            reading = self.phone((wall, 150))
            phone_first, pump_first = self.path(f"{wall} phone.sqlite"), self.path(f"{wall} pump.sqlite")
            feed.record_glucose(phone_first, TZ, reading)
            feed.record_pump_history(phone_first, TZ, pump)
            feed.record_pump_history(pump_first, TZ, pump)
            feed.record_glucose(pump_first, TZ, reading)
            for store in (phone_first, pump_first):
                self.assertEqual(rows(store, "SELECT t FROM cgm_readings WHERE type = 'Dexcom'"),
                                 [(f"2026-12-01 {wall}",)] if stays else [], store)
            self.assertEqual(rows(store, "SELECT bg FROM cgm_readings WHERE type = 'EGV'"), [(140.0,)])

    def test_the_pumps_high_and_low_count_as_its_readings(self):
        # HIGH and LOW reach the store with no number.
        store = self.path("phone.sqlite")
        high, low = (event("LidCgmDataG7", seq, wall, glucoseValueStatusRaw=status, currentGlucoseDisplayValue=0,
                           egvTimeStamp=pump_time(wall))
                     for seq, wall, status in ((840, "2026-12-01 10:02:17", 1), (841, "2026-12-01 10:07:17", 2)))
        feed.record_pump_history(store, TZ, json.dumps([high]))
        feed.record_glucose(store, TZ, self.phone(("10:02:20", 402), ("10:07:20", 39)))
        self.assertEqual(rows(store, "SELECT t, bg FROM cgm_readings ORDER BY t"),
                         [("2026-12-01 10:02:17", None), ("2026-12-01 10:07:20", 39.0)])
        feed.record_pump_history(store, TZ, json.dumps([low]))
        self.assertEqual(rows(store, "SELECT t, bg FROM cgm_readings ORDER BY t"),
                         [("2026-12-01 10:02:17", None), ("2026-12-01 10:07:17", None)])

    def test_the_websites_pump_readings_replace_the_phones_at_the_next_pump_history(self):
        # The move puts them in itself; the pump history after it need bring no reading.
        store, export = self.path("phone.sqlite"), self.synthetic_export()
        feed.record_glucose(store, TZ, json.dumps([{"t": "2024-06-02 00:03:00", "mgdl": 111},
                                                   {"t": "2026-12-01 10:00:00", "mgdl": 112}]))
        self.assertTrue(move.move_history(store, export).ok)
        written = json.loads(feed.record_pump_history(store, TZ, json.dumps([basal(990000, "2026-12-01 08:00:00", 650)])))
        self.assertEqual(written["cgm"], 1)
        self.assertEqual(rows(store, "SELECT t FROM cgm_readings WHERE type = 'Dexcom'"), [("2026-12-01 10:00:00",)])
        self.assertEqual(rows(store, "SELECT count(*) FROM cgm_readings"), [(10081,)])

    def test_a_stop_between_a_better_copys_write_and_the_firsts_removal_is_put_right(self):
        # What the stop left: both copies in the store.
        store = self.path("phone.sqlite")
        with Store.open(store) as s:
            s.upsert_cgm([{"EventDateTime": t, "Readings (CGM / BGM)": bg, "Description": feed.DEXCOM}
                          for t, bg in (("2026-12-01 10:05:27", 140), ("2026-12-01 10:04:10", 141))])
        # The same readings again: the better copy is stored unchanged, and still removes the first.
        self.assertEqual(feed.record_glucose(store, TZ, self.phone(("10:04:10", 141))), 1)
        self.assertEqual(self.cgm(store, "2026-12-01 10:00", "2026-12-01 11:00"), [("10:04:10", 141.0)])

    def test_of_two_readings_that_close_in_one_batch_the_later_numbered_one_stays(self):
        for first, second in ((("10:04:10", 141), ("10:06:39", 142)), (("10:06:39", 142), ("10:04:10", 141))):
            store = self.path(f"{second[1]}.sqlite")
            for again in range(2):
                feed.record_glucose(store, TZ, self.phone(first, second))
                self.assertEqual(self.cgm(store, "2026-12-01 10:00", "2026-12-01 11:00"), [(second[0], float(second[1]))])
        # The phone compares milliseconds: 10:04:10.900 and 10:06:40.100 are copies there, and 150 whole seconds apart here.
        store = self.path("copies.sqlite")
        feed.record_glucose(store, TZ, self.phone(("10:04:10", 141)))
        feed.record_glucose(store, TZ, self.phone(("10:06:40", 142)))
        self.assertEqual(self.cgm(store, "2026-12-01 10:00", "2026-12-01 11:00"), [("10:06:40", 142.0)])
        # 151 s apart are two readings on both.
        store = self.path("two.sqlite")
        feed.record_glucose(store, TZ, self.phone(("10:04:10", 141), ("10:06:41", 142)))
        self.assertEqual(self.cgm(store, "2026-12-01 10:00", "2026-12-01 11:00"), [("10:04:10", 141.0), ("10:06:41", 142.0)])

    def test_a_better_copy_left_out_for_the_pump_still_removes_the_copy_it_replaced(self):
        store = self.path("phone.sqlite")
        feed.record_pump_history(store, TZ, json.dumps([self.pump_reading(850, "2026-12-01 10:02:17", 140)]))
        feed.record_glucose(store, TZ, self.phone(("10:06:20", 141)))
        self.assertEqual(len(self.cgm(store, "2026-12-01 10:00", "2026-12-01 11:00")), 2)
        # It took a row away, so the app is told the store changed.
        self.assertEqual(feed.record_glucose(store, TZ, self.phone(("10:05:27", 140))), 1)
        self.assertEqual(self.cgm(store, "2026-12-01 10:00", "2026-12-01 11:00"), [("10:02:17", 140.0)])

    def test_the_same_readings_again_leave_the_revision_alone(self):
        store = self.path("phone.sqlite")
        feed.record_pump_history(store, TZ, json.dumps([self.pump_reading(860, "2026-12-01 10:02:17", 140)]))
        # One the pump has, one that loses to the next, and two that go in.
        readings = self.phone(("10:02:20", 140), ("10:12:00", 148), ("10:12:20", 149), ("10:17:20", 153))
        self.assertEqual(feed.record_glucose(store, TZ, readings), 2)
        with Store.open(store) as s:
            before = s.input_data_revision()
        self.assertEqual(feed.record_glucose(store, TZ, readings), 0)
        with Store.open(store) as s:
            self.assertEqual(s.input_data_revision(), before)

    def test_dexcom_readings_stored_before_are_forgotten(self):
        store = self.path("phone.sqlite")
        with Store.open(store) as s:
            s.upsert_cgm([{"EventDateTime": "2026-12-01 11:02:17", "Readings (CGM / BGM)": 120, "Description": "EGV"},
                          {"EventDateTime": "2026-12-01 11:07:17", "Readings (CGM / BGM)": 124, "Description": "EGV"}])
        feed.record_glucose(store, TZ, self.phone(("11:15:27", 129)))
        # A pump row stays, also where its time is one of the phone's.
        self.assertEqual(feed.forget_glucose(store, json.dumps(
            ["2026-12-01 11:07:17", "2026-12-01 11:15:27", "2026-12-01 11:30:00"])), 1)
        self.assertEqual(rows(store, "SELECT t, bg FROM cgm_readings ORDER BY t"),
                         [("2026-12-01 11:02:17", 120.0), ("2026-12-01 11:07:17", 124.0)])

    def test_logged_carbs_go_in_the_engines_carb_log(self):
        store = self.path("phone.sqlite")
        first = feed.log_carbs(store, TZ, "2026-12-01 12:30:00", 30.0)
        second = feed.log_carbs(store, TZ, "2026-12-01 12:31:00", 12.5, "apple")
        self.assertNotEqual(first, second)
        with Store.open(store) as s:
            entries = s.carb_entries()
        self.assertEqual([(e.t, e.grams, e.source, e.note) for e in entries],
                         [(datetime(2026, 12, 1, 12, 30), 30.0, "manual", None),
                          (datetime(2026, 12, 1, 12, 31), 12.5, "manual", "apple")])

    WATCH = [["w1", "2026-11-20 12:30:00", 20, 1795116600], ["w2", "2026-11-20 12:30:00", 20, 1795116600],
             ["w3", "2026-12-01 08:15:00", 5, 1796051700]]

    def watch_carbs(self, store, entries):
        return feed.log_watch_carbs(store, TZ, json.dumps(entries), json.dumps([[1700000000, -7 * 3600]]))

    def test_the_watchs_carbs_are_logged_once_each_at_the_time_they_were_eaten(self):
        store = self.path("phone.sqlite")
        phone = feed.log_carbs(store, TZ, "2026-11-20 12:30:00", 20.0)
        self.assertEqual(3, self.watch_carbs(store, self.WATCH))
        logged = "SELECT id, t, grams, certainty, source, note FROM carb_entries ORDER BY id"
        before = rows(store, logged)
        self.assertEqual([(phone + n, t, float(grams), "exact", "manual", None) for n, (_, t, grams, _) in enumerate(self.WATCH, 1)], before[1:])
        self.assertEqual([1795116600, 1795116600, 1796051700],
                         [m for (m,) in rows(store, "SELECT moment FROM lived_records WHERE kind = 'carb' ORDER BY id")])
        revision = rows(store, "SELECT revision FROM input_data_revision")
        self.assertEqual(0, self.watch_carbs(store, self.WATCH))
        self.assertEqual((before, revision), (rows(store, logged), rows(store, "SELECT revision FROM input_data_revision")))
        self.assertEqual(1, self.watch_carbs(store, self.WATCH + [["w4", "2026-12-02 09:00:00", 8, 1796140800]]))
        self.assertEqual(before, rows(store, logged)[:-1])

    def test_the_watchs_carbs_corrected_or_taken_out_on_day_stay_so(self):
        store = self.path("phone.sqlite")
        self.watch_carbs(store, self.WATCH)
        feed.take_out_carbs(store, 1)
        feed.change_carbs(store, 3, 9.0)
        self.assertEqual(0, self.watch_carbs(store, self.WATCH))
        self.assertEqual([(2, 20.0), (3, 9.0)], rows(store, "SELECT id, grams FROM carb_entries ORDER BY id"))

    def test_the_watchs_carbs_stopped_halfway_are_all_logged_the_next_time(self):
        store = self.path("phone.sqlite")
        feed.log_carbs(store, TZ, "2026-12-01 12:30:00", 15.0)
        with mock.patch.object(feed.lived, "write", side_effect=RuntimeError("stopped")), self.assertRaises(RuntimeError):
            self.watch_carbs(store, self.WATCH)
        self.assertEqual([(15.0,)], rows(store, "SELECT grams FROM carb_entries"))
        self.assertEqual(3, self.watch_carbs(store, self.WATCH))
        self.assertEqual([(15.0,), (20.0,), (20.0,), (5.0,)], rows(store, "SELECT grams FROM carb_entries ORDER BY id"))

    def test_an_entry_is_taken_out_of_the_carb_log_again(self):
        store = self.path("phone.sqlite")
        kept = feed.log_carbs(store, TZ, "2026-12-01 12:30:00", 30.0)
        out = feed.log_carbs(store, TZ, "2026-12-01 12:31:00", 15.0, "round:r")
        self.assertEqual(1, feed.take_out_carbs(store, out))
        self.assertEqual(0, feed.take_out_carbs(store, out))
        self.assertEqual([(kept, 30.0)], rows(store, "SELECT id, grams FROM carb_entries"))

    def test_an_entrys_grams_are_corrected_and_nothing_else_of_it(self):
        store = self.path("phone.sqlite")
        other = feed.log_carbs(store, TZ, "2026-12-01 12:30:00", 30.0)
        wrong = feed.log_carbs(store, TZ, "2026-12-01 12:31:00", 50.0, "apple")
        columns = "SELECT id, t, source, note, created_at FROM carb_entries ORDER BY id"
        before = rows(store, columns)
        self.assertEqual(1, feed.change_carbs(store, wrong, 5.0))
        self.assertEqual(before, rows(store, columns))
        self.assertEqual([(other, 30.0), (wrong, 5.0)], rows(store, "SELECT id, grams FROM carb_entries ORDER BY id"))
        # One taken out meanwhile stays out.
        feed.take_out_carbs(store, wrong)
        self.assertEqual(0, feed.change_carbs(store, wrong, 6.0))
        self.assertEqual([(other, 30.0)], rows(store, "SELECT id, grams FROM carb_entries"))


def settings_details(active_idp, isf_at_0830):
    """The pump's settings as the phone reads them, in Tandem Source's shape: two made-up
    profiles, one sleep schedule."""
    def segment(start, basal_mu, isf, ratio_milli, target=110):
        return {"startTime": start, "basalRate": basal_mu, "isf": isf, "carbRatio": ratio_milli,
                "targetBg": target}
    every_day = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
    return json.dumps({
        "profiles": {"activeIdp": active_idp, "profile": [
            {"idp": 2, "name": "Weekday", "insulinDuration": 300, "carbEntry": 1, "maxBolus": 15000,
             "timeDependentSegments": [segment(0, 600, 50, 9000), segment(510, 1300, isf_at_0830, 6000),
                                       segment(600, 900, 50, 9000)]},
            {"idp": 4, "name": "Sick", "insulinDuration": 240, "carbEntry": 1, "maxBolus": 10000,
             "timeDependentSegments": [segment(0, 800, 40, 7000)]}]},
        "controlIqSettings": {
            "sleepSchedule0": {"enabled": True, "activeDays": every_day, "startTime": 1380, "endTime": 420},
            "sleepSchedule1": {"enabled": False, "activeDays": [], "startTime": 0, "endTime": 0}}})


class PumpSettings(Folder):
    def test_a_capture_of_the_pumps_settings_is_stored_as_the_website_stored_it(self):
        store = self.path("phone.sqlite")
        self.assertEqual(feed.record_settings(store, TZ, settings_details(2, 45)), 2)
        with Store.open_readonly(store) as s:
            snapshot = s.latest_settings_snapshot()
        active = snapshot.settings.active()
        self.assertEqual((active.idp, active.name, active.dia_min, active.max_bolus), (2, "Weekday", 300, 15.0))
        self.assertEqual(active.schedule("isf"), [(0, 50.0), (510, 45.0), (600, 50.0)])
        self.assertEqual(active.schedule("carb_ratio"), [(0, 9.0), (510, 6.0), (600, 9.0)])
        self.assertEqual(active.schedule("basal_rate"), [(0, 0.6), (510, 1.3), (600, 0.9)])
        self.assertEqual([(w.start_min, w.end_min) for w in snapshot.settings.sleep_schedules],
                         [(1380, 420)])

    def test_each_capture_is_stamped_after_the_last(self):
        store = self.path("phone.sqlite")
        feed.record_settings(store, TZ, settings_details(2, 45))
        feed.record_settings(store, TZ, settings_details(2, 45))
        stamps = [r[0] for r in rows(store, "SELECT DISTINCT captured_at FROM profile_settings ORDER BY captured_at")]
        self.assertEqual(len(stamps), 2)
        self.assertLess(stamps[0], stamps[1])

    def test_a_correction_factor_changed_on_the_pump_is_watched_on_insights(self):
        store = self.path("phone.sqlite")
        feed.record_settings(store, TZ, settings_details(2, 45))
        feed.record_settings(store, TZ, settings_details(2, 40))
        trials = json.loads(server.read(store))["changes"]["trials"]
        self.assertEqual([(t["parameter"], t["before"], t["after"]) for t in trials][:1], [("isf", 45.0, 40.0)])


class FilledSettings(Folder):
    """The settings of a bolus sent from the app, which the pump records none on (#323). The made-up profile
    has a carb ratio of 9, and from 08:30 to 10:00 of 6."""

    SETTINGS = "SELECT seq_num, isf, target_bg, carb_ratio FROM bolus_events ORDER BY seq_num"
    FILLED = "SELECT seq_num, isf, target_bg, carb_ratio FROM filled_settings WHERE isf IS NOT NULL OR carb_ratio IS NOT NULL ORDER BY seq_num"

    def bolus(self, seq, asked, ended, carbs=30, ratio=0, isf=0, target=0, options=4, own_hours=0):
        """A bolus's records, as the app sends one from the app itself. ``own_hours``: how far the pump's clock is ahead."""
        parts = [
            event("LidBolusRequestedMsg1", seq, asked, bolusId=seq, carbAmount=carbs, bg=0, iob=0.0, carbRatioRaw=ratio),
            event("LidBolusRequestedMsg2", seq + 1, asked, bolusId=seq, optionsRaw=options, standardPercent=100, duration=0,
                  isf=isf, targetBg=target, userOverrideRaw=1, declinedCorrectionRaw=0, selectedIobRaw=0),
            event("LidBolusRequestedMsg3", seq + 2, asked, bolusId=seq, foodBolusSize=4.0, correctionBolusSize=0.0, totalBolusSize=4.0),
            event("LidBolusCompleted", seq + 3, ended, bolusId=seq, completionStatusRaw=3, iob=4.0, insulinDelivered=4.0, insulinRequested=4.0)]
        return [dict(r, ownTimeSec=r["ownTimeSec"] + own_hours * HOUR) for r in parts]

    def capture(self, store, at, isf_at_0830=45, active=2):
        with mock.patch.object(feed, "wall_clock_now", return_value=datetime.fromisoformat(at)):
            feed.record_settings(store, TZ, settings_details(active, isf_at_0830))

    def sync(self, store, *boluses):
        return json.loads(feed.record_pump_history(store, TZ, json.dumps(sum(boluses, []))))

    def revision(self, store):
        return rows(store, "SELECT revision FROM recorded_data_revision")

    def test_it_gets_the_profiles_once_a_later_capture_says_the_same(self):
        store = self.path("phone.sqlite")
        self.capture(store, "2026-12-01 08:00:00")
        meal, correction = self.bolus(601, "2026-12-01 09:00:00", "2026-12-01 09:03:00"), self.bolus(611, "2026-12-01 09:10:00", "2026-12-01 09:11:00", carbs=0)
        self.sync(store, meal, correction)
        self.assertEqual(rows(store, self.SETTINGS), [(604, None, None, None), (614, None, None, None)])
        self.capture(store, "2026-12-01 09:30:00")
        # A bolus with no carbs has no carb ratio, as the engine has it for the pump's own.
        settled = [(604, 45.0, 110.0, 6.0), (614, 45.0, 110.0, None)]
        self.assertEqual(rows(store, self.SETTINGS), settled)
        self.assertEqual(rows(store, self.FILLED), settled)
        # Every sync hands the last day over again.
        before = self.revision(store)
        self.assertEqual(set(self.sync(store, meal, correction).values()), {0})
        self.capture(store, "2026-12-01 10:30:00")
        self.assertEqual(self.sync(store, meal, correction).get("filled"), None)
        self.assertEqual(rows(store, self.SETTINGS), settled)
        self.assertEqual(self.revision(store)[0][0], before[0][0] + 1)  # the capture's own

    def test_one_that_reaches_the_phone_after_both_captures_gets_them_at_once(self):
        store = self.path("phone.sqlite")
        self.capture(store, "2026-12-01 08:00:00")
        self.capture(store, "2026-12-01 09:30:00")
        self.assertEqual(self.sync(store, self.bolus(601, "2026-12-01 09:00:00", "2026-12-01 09:03:00"))["filled"], 1)
        self.assertEqual(rows(store, self.SETTINGS), [(604, 45.0, 110.0, 6.0)])

    def test_one_missing_gets_filled_in_once_a_capture_put_right_makes_it_certain(self):
        store = self.path("phone.sqlite")
        meal = self.bolus(601, "2026-12-01 09:00:00", "2026-12-01 09:03:00")
        self.capture(store, "2026-12-01 08:00:00")
        with mock.patch.object(feed.captures, "repair"):
            self.capture(store, "2026-12-01 09:15:00")
            with contextlib.closing(sqlite3.connect(store)) as conn, conn:  # as the app's first day has it (#329)
                conn.execute("UPDATE profile_settings SET active_idp = 2562 WHERE captured_at = '2026-12-01 09:15:00'")
            self.capture(store, "2026-12-01 09:30:00", isf_at_0830=40)
            self.sync(store, meal)
        self.assertEqual(rows(store, self.SETTINGS), [(604, None, 110.0, 6.0)])
        self.capture(store, "2026-12-01 09:45:00", isf_at_0830=40)
        self.assertEqual(rows(store, self.SETTINGS), [(604, 45.0, 110.0, 6.0)])
        self.assertEqual(set(self.sync(store, meal).values()), {0})
        self.assertEqual(rows(store, self.FILLED), [(604, 45.0, 110.0, 6.0)])

    IOB = "SELECT seq_num, round(pump_iob, 2) FROM bolus_events ORDER BY seq_num"

    def with_iob(self, bolus, end, start=None):
        """The bolus with what its end, and its start if it has one, say was on board (#325)."""
        request, completed = bolus[0], dict(bolus[-1], iob=end)
        begun = [] if start is None else [dict(request, name="LidBolusActivated", seqNum=request["seqNum"] + 5, iob=start)]
        return bolus[:-1] + begun + [completed]

    def test_the_insulin_on_board_is_the_pumps_from_its_start_or_else_its_end(self):
        store = self.path("phone.sqlite")
        boluses = [self.with_iob(self.bolus(601, "2026-12-01 09:00:00", "2026-12-01 09:03:00"), end=7.4, start=3.6),
                   self.with_iob(self.bolus(611, "2026-12-01 09:10:00", "2026-12-01 09:13:00"), end=6.5),
                   self.with_iob(self.bolus(621, "2026-12-01 09:20:00", "2026-12-01 09:23:00"), end=4.0, start=0.0),
                   self.with_iob(self.bolus(631, "2026-12-01 09:30:00", "2026-12-01 09:33:00"), end=3.97),
                   # The pump's own keeps what its request says.
                   self.with_iob(self.bolus(641, "2026-12-01 09:40:00", "2026-12-01 09:43:00", ratio=6000, isf=45, target=110, options=0), end=9.0, start=5.0)]
        boluses.append(self.with_iob(self.bolus(651, "2026-12-01 09:50:00", "2026-12-01 09:53:00"), end=0.0))  # not written
        self.sync(store, *boluses)
        settled = [(604, 3.6), (614, 2.5), (624, 0.0), (634, 0.0), (644, 0.0), (654, None)]
        self.assertEqual(rows(store, self.IOB), settled)
        self.capture(store, "2026-12-01 08:00:00")
        self.capture(store, "2026-12-01 10:00:00")
        before = self.revision(store)
        self.assertEqual(set(self.sync(store, *boluses).values()), {0})
        self.assertEqual((rows(store, self.IOB), self.revision(store)), (settled, before))

    def test_past_boluses_get_their_insulin_on_board_and_the_websites_none(self):
        store = self.path("phone.sqlite")
        known = self.with_iob(self.bolus(601, "2026-12-01 09:00:00", "2026-12-01 09:03:00"), end=7.4, start=3.6)
        others = self.bolus(501, "2026-11-30 09:00:00", "2026-11-30 09:03:00") + self.bolus(511, "2026-11-30 10:00:00", "2026-11-30 10:03:00", options=0)
        others[4]["iob"] = 0.0
        websites = [dict(r, iob=1.5) if r["seqNum"] == 521 else r for r in self.bolus(521, "2026-11-30 11:00:00", "2026-11-30 11:03:00")]
        with mock.patch.object(feed.filled, "fill", return_value=0), mock.patch.object(feed.filled, "restore"):
            self.sync(store, others, websites, known)
        self.assertEqual(rows(store, self.IOB), [(504, 0.0), (514, 0.0), (524, 1.5), (604, 0.0)])
        self.assertEqual(feed.fill_boluses(store, json.dumps(known)), 1)
        self.assertEqual(feed.fill_boluses(store, "[]", True), 1)
        settled = [(504, None), (514, 0.0), (524, 1.5), (604, 3.6)]
        self.assertEqual(rows(store, self.IOB), settled)
        self.assertEqual(feed.fill_boluses(store, json.dumps(known)) + feed.fill_boluses(store, "[]", True), 0)
        self.assertEqual(rows(store, self.IOB), settled)

    def test_records_that_come_after_a_bolus_was_taken_for_the_websites_settle_it(self):
        store = self.path("phone.sqlite")
        late = self.with_iob(self.bolus(601, "2026-12-01 09:00:00", "2026-12-01 09:03:00"), end=4.0, start=0.0)
        with mock.patch.object(feed.filled, "fill", return_value=0):
            self.sync(store, late)
        feed.fill_boluses(store, "[]", True)
        self.assertEqual(rows(store, self.IOB), [(604, None)])
        self.sync(store, late)
        feed.fill_boluses(store, "[]", True)
        self.assertEqual(rows(store, self.IOB), [(604, 0.0)])

    def test_what_the_pump_recorded_stays_and_is_not_marked(self):
        store = self.path("phone.sqlite")
        self.capture(store, "2026-12-01 08:00:00")
        self.sync(store, self.bolus(601, "2026-12-01 09:00:00", "2026-12-01 09:03:00", ratio=7000, isf=48, target=110, options=0),
                  self.bolus(611, "2026-12-01 09:10:00", "2026-12-01 09:11:00", carbs=0, isf=48, target=110, options=3))
        self.capture(store, "2026-12-01 09:30:00")
        self.assertEqual(rows(store, self.SETTINGS), [(604, 48.0, 110.0, 7.0), (614, 48.0, 110.0, None)])
        self.assertEqual(rows(store, self.FILLED), [])

    def test_the_ratio_is_the_one_of_when_it_was_asked_for_by_the_pumps_own_clock(self):
        store = self.path("phone.sqlite")
        self.capture(store, "2026-12-01 08:00:00")
        self.sync(store, self.bolus(601, "2026-12-01 09:58:00", "2026-12-01 10:02:00"),
                  self.bolus(611, "2026-12-01 10:20:00", "2026-12-01 10:22:00", own_hours=-1),
                  self.bolus(621, "2026-12-01 10:30:00", "2026-12-01 10:32:00"))
        self.capture(store, "2026-12-01 11:00:00")
        self.assertEqual(rows(store, "SELECT seq_num, carb_ratio FROM bolus_events ORDER BY seq_num"), [(604, 6.0), (614, 6.0), (624, 9.0)])

    def test_a_setting_that_changed_between_the_captures_around_it_stays_empty(self):
        store = self.path("phone.sqlite")
        self.capture(store, "2026-12-01 08:00:00", 45)
        self.sync(store, self.bolus(601, "2026-12-01 09:00:00", "2026-12-01 09:03:00"))
        self.capture(store, "2026-12-01 09:30:00", 40)
        self.sync(store, self.bolus(611, "2026-12-01 09:40:00", "2026-12-01 09:41:00"))
        self.capture(store, "2026-12-01 09:50:00", active=4)
        self.assertEqual(rows(store, self.SETTINGS), [(604, None, 110.0, 6.0), (614, 40.0, 110.0, None)])

    def test_one_right_after_a_changed_ratio_was_captured_gets_the_new_one(self):
        store = self.path("phone.sqlite")
        self.capture(store, "2026-12-01 08:05:00", active=4)
        self.capture(store, "2026-12-01 09:03:00")
        self.sync(store, self.bolus(601, "2026-12-01 09:06:00", "2026-12-01 09:08:00"))
        self.capture(store, "2026-12-01 10:03:00")
        self.assertEqual(rows(store, self.SETTINGS), [(604, 45.0, 110.0, 6.0)])

    def test_near_a_clock_that_went_back_it_stays_empty(self):
        # Landed at 11:10 in the east, 08:10 here: captures from before are stamped later than now.
        store = self.path("phone.sqlite")
        for hour in ("08", "09", "10", "11"):
            self.capture(store, f"2026-12-01 {hour}:00:00")
        moved = pump_time("2026-12-01 08:10:00") + EPOCH_2008 + 7 * HOUR
        zones = json.dumps([[moved - 9 * HOUR, -4 * HOUR], [moved, -7 * HOUR], [moved + HOUR, -7 * HOUR]])
        self.capture(store, "2026-12-01 11:00:01", active=4)  # changed at 08:20 here
        sent = self.bolus(601, "2026-12-01 08:30:00", "2026-12-01 08:32:00") + self.bolus(611, "2026-12-01 12:30:00", "2026-12-01 12:32:00")
        feed.record_pump_history(store, TZ, json.dumps(sent), zones)
        self.capture(store, "2026-12-01 12:00:00", active=4)
        self.capture(store, "2026-12-01 13:00:00", active=4)
        self.assertEqual(rows(store, self.SETTINGS), [(604, None, None, None), (614, 40.0, 110.0, 7.0)])

    def test_a_capture_that_names_no_profile_the_pump_has_is_passed_over(self):
        store = self.path("phone.sqlite")
        self.capture(store, "2026-12-01 08:00:00")
        self.capture(store, "2026-12-01 08:55:00", active=7)
        self.sync(store, self.bolus(601, "2026-12-01 09:10:00", "2026-12-01 09:11:00"))
        self.capture(store, "2026-12-01 09:20:00", active=7)
        self.assertEqual(rows(store, self.SETTINGS), [(604, None, None, None)])
        self.capture(store, "2026-12-01 09:30:00")
        self.assertEqual(rows(store, self.SETTINGS), [(604, 45.0, 110.0, 6.0)])

    def test_one_from_before_the_first_capture_stays_empty(self):
        store = self.path("phone.sqlite")
        self.sync(store, self.bolus(601, "2026-12-01 07:00:00", "2026-12-01 07:03:00"))
        self.capture(store, "2026-12-01 08:00:00")
        self.capture(store, "2026-12-01 09:00:00")
        self.assertEqual(feed.fill_boluses(store, "[]", True), 0)
        self.assertEqual(rows(store, self.SETTINGS), [(604, None, None, None)])

    def past(self):
        """A store from before the app filled any in: two boluses the phone has records of, two of the website's."""
        store = self.path("phone.sqlite")
        known = [self.bolus(601, "2026-12-01 09:00:00", "2026-12-01 09:03:00"),
                 self.bolus(611, "2026-12-01 10:20:00", "2026-12-01 10:22:00", own_hours=-1)]
        others = [self.bolus(501, "2026-11-30 09:00:00", "2026-11-30 09:03:00"), self.bolus(511, "2026-11-30 10:00:00", "2026-11-30 10:03:00")]
        with mock.patch.object(feed.filled, "fill", return_value=0):
            for at in ("2026-11-30 08:00:00", "2026-11-30 12:00:00", "2026-12-01 08:00:00", "2026-12-01 12:00:00"):
                self.capture(store, at)
            self.sync(store, *others, *known)
        return store, json.dumps(sum(known, []))

    def test_past_boluses_get_theirs_and_the_websites_only_where_the_time_leaves_no_doubt(self):
        store, known = self.past()
        self.capture(store, "2026-12-01 13:00:00")
        self.assertEqual(rows(store, self.FILLED), [])  # not before their records say when, by the pump's clock
        self.assertEqual(feed.fill_boluses(store, known), 2)
        self.assertEqual(feed.fill_boluses(store, "[]", True), 2)
        # The website has when a bolus ended: at 10:03, it was asked for before or after the ratio changed at 10:00.
        settled = [(504, 45.0, 110.0, 6.0), (514, None, 110.0, None), (604, 45.0, 110.0, 6.0), (614, 45.0, 110.0, 6.0)]
        self.assertEqual(rows(store, self.SETTINGS), settled)
        self.assertEqual(rows(store, self.FILLED), [r for r in settled if r[0] != 514])
        before = self.revision(store)
        self.assertEqual(feed.fill_boluses(store, known) + feed.fill_boluses(store, "[]", True), 0)
        self.assertEqual((rows(store, self.SETTINGS), self.revision(store)), (settled, before))

    def test_stopped_halfway_nothing_is_half_filled_and_the_next_run_finishes(self):
        store, known = self.past()
        before = rows(store, self.SETTINGS), self.revision(store)
        with mock.patch.object(Store, "_advance_revision", side_effect=KeyboardInterrupt), self.assertRaises(KeyboardInterrupt):
            feed.fill_boluses(store, known)
        self.assertEqual((rows(store, self.SETTINGS), self.revision(store)), before)
        self.assertEqual(rows(store, "SELECT count(*) FROM filled_settings"), [(0,)])
        self.assertEqual(feed.fill_boluses(store, known), 2)

    def test_finished_days_and_tuning_are_worked_out_again(self):
        store, known = self.past()
        day = "2026-12-01"
        self.sync(store, [basal(701, "2026-12-03 08:00:00", 800)])
        answers.day(store, day)
        revision = self.revision(store)
        self.assertTrue(json.loads(answers.day(store, day, saved=True))["current"])
        feed.fill_boluses(store, known)
        self.assertFalse(json.loads(answers.day(store, day, saved=True))["current"])
        self.assertNotEqual(self.revision(store), revision)  # what Insights and Tuning are kept by


class EveryTableTheWebsiteFilled(Folder):
    """Every table the website's fetch from Tandem Source wrote, the phone writes from the pump."""

    def test_the_phone_writes_every_table_the_websites_fetch_wrote(self):
        from ciq_autotune.sync import _EVENT_TABLES
        website_fetch = set(_EVENT_TABLES) | {"profile_settings"}
        store = self.path("phone.sqlite")
        feed.record_pump_history(store, TZ, json.dumps([
            basal(701, "2026-12-01 08:00:00", 850),
            event("LidCgmDataG7", 702, "2026-12-01 08:06:10", glucoseValueStatusRaw=0,
                  currentGlucoseDisplayValue=142, egvTimeStamp=pump_time("2026-12-01 08:04:58")),
            event("LidBgReadingTaken", 703, "2026-12-01 08:07:00", bg=142, iob=1.25, isf=50, targetBg=110),
            event("LidBolusRequestedMsg1", 704, "2026-12-01 08:07:30", bolusId=78, carbAmount=30,
                  bg=142, iob=1.25, carbRatioRaw=9000),
            event("LidBolusCompleted", 705, "2026-12-01 08:09:00", bolusId=78, completionStatusRaw=3, iob=0.0,
                  insulinDelivered=3.0, insulinRequested=3.0),
            event("LidAaUserModeChange", 706, "2026-12-01 09:00:00", currentUserModeRaw=2, exerciseTime=60),
        ]))
        feed.record_settings(store, TZ, settings_details(2, 45))
        empty = sorted(t for t in website_fetch if rows(store, f"SELECT count(*) FROM {t}") == [(0,)])
        self.assertEqual(empty, [])


class MoveHistory(Folder):
    def test_move_copies_every_table_and_checks_it(self):
        export = self.synthetic_export()
        store = self.path("phone.sqlite")
        # The phone already holds two basal deliveries: one the website also has
        # (seq 10000, read differently) and one it does not.
        feed.record_pump_history(store, TZ, json.dumps([
            basal(10000, "2024-06-01 00:00:00", 650, profile_mu=600),
            basal(990000, "2026-12-01 08:00:00", 650)]))

        report = move.move_history(store, export)
        text = report.text()
        self.assertTrue(report.ok, text)
        self.assertIn("Nothing was lost or doubled.", text)
        line = next(l for l in report.lines if l.startswith("basal_events"))
        self.assertEqual(line.split()[1:], ["8640", "2", "8641", "0", "0", "1"])
        self.assertEqual(rows(store, "SELECT basal_rate FROM basal_events WHERE seq_num = 10000"), [(0.65,)])
        for table, n in (("cgm_readings", 10080), ("bolus_events", 94), ("profile_settings", 3),
                         ("carb_entries", 2), ("prompt_responses", 1), ("focus", 1)):
            self.assertEqual(rows(store, f"SELECT count(*) FROM {table}"), [(n,)], table)
        self.assertEqual(rows(store, "SELECT count(*) FROM credentials"), [(0,)])
        self.assertIn("credentials (1 rows)", text)
        self.assertIn("synthetic_fixture_provenance (1 rows)", text)
        # The prompt answer still points at its carb entry.
        self.assertEqual(rows(store, "SELECT count(*) FROM prompt_responses p JOIN carb_entries c "
                                     "ON c.id = p.carb_entry_id"), [(1,)])

        # The engine reads the moved history: its revision moved on and its readers work.
        with Store.open(store) as s:
            self.assertGreater(s.recorded_data_revision(), 0)
            self.assertEqual(len(s.cgm_readings("2024-06-01 00:00:00", "2024-06-02 00:00:00")), 288)

        again = move.move_history(store, export)
        self.assertTrue(again.ok, again.text())
        line = next(l for l in again.lines if l.startswith("carb_entries"))
        self.assertEqual(line.split()[1:], ["2", "2", "2", "0", "0", "0"])

    def test_a_pump_reading_from_the_website_replaces_the_phones_at_the_same_time(self):
        reading = lambda seq, wall, v: event("LidCgmDataG7", seq, wall, glucoseValueStatusRaw=0,
                                             currentGlucoseDisplayValue=v, egvTimeStamp=pump_time(wall))
        export, store = self.path("export.sqlite"), self.path("phone.sqlite")
        feed.record_pump_history(export, TZ, json.dumps([
            reading(900, "2026-12-01 10:00:00", 140), reading(901, "2026-12-01 11:00:00", 160)]))
        # The phone holds a reading of its own at the website's first time, a pump reading that
        # differs at its second, and a reading of its own where the website has none.
        feed.record_glucose(store, TZ, json.dumps([{"t": "2026-12-01 10:00:00", "mgdl": 150},
                                                   {"t": "2026-12-01 12:00:00", "mgdl": 170}]))
        feed.record_pump_history(store, TZ, json.dumps([reading(901, "2026-12-01 11:00:00", 165)]))

        moved = [("2026-12-01 10:00:00", 140.0, "EGV"), ("2026-12-01 11:00:00", 165.0, "EGV"),
                 ("2026-12-01 12:00:00", 170.0, "Dexcom")]
        for _ in range(2):  # the same move again changes no row
            report = move.move_history(store, export)
            self.assertTrue(report.ok, report.text())
            self.assertEqual(rows(store, "SELECT t, bg, type FROM cgm_readings ORDER BY t"), moved)
            line = next(l for l in report.lines if l.startswith("cgm_readings"))
            self.assertEqual(line.split()[1:], ["2", "3", "3", "0", "0", "1"])

    def test_the_exports_newest_pump_record_is_read_without_changing_it(self):
        export = self.synthetic_export()
        feed.record_pump_history(export, TZ, json.dumps([basal(99_000_001, "2026-12-01 08:00:00", 800)]))
        before = open(export, "rb").read()
        self.assertEqual(move.newest_seq(export), 99_000_001)
        self.assertEqual(open(export, "rb").read(), before)

    def test_move_refuses_when_the_phone_has_carbs_of_its_own(self):
        export = self.synthetic_export()
        store = self.path("phone.sqlite")
        feed.log_carbs(store, TZ, "2026-12-01 12:30:00", 30.0)
        report = move.move_history(store, export)
        self.assertFalse(report.ok)
        self.assertIn("REFUSED: the phone's carb_entries", report.text())
        self.assertEqual(rows(store, "SELECT count(*) FROM basal_events"), [(0,)])

    def test_move_refuses_a_website_newer_than_the_app(self):
        export = self.synthetic_export()
        conn = sqlite3.connect(export)
        conn.execute("ALTER TABLE bolus_events ADD COLUMN future_field REAL")
        conn.commit()
        conn.close()
        store = self.path("phone.sqlite")
        report = move.move_history(store, export)
        self.assertFalse(report.ok)
        self.assertIn("future_field", report.text())
        self.assertEqual(rows(store, "SELECT count(*) FROM bolus_events"), [(0,)])

    def test_command_line_prints_the_check(self):
        export = self.synthetic_export()
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = move.main(["--store", self.path("phone.sqlite"), "--export", export])
        self.assertEqual(code, 0)
        self.assertIn("Nothing was lost or doubled.", out.getvalue())


class CompareWithWebsite(Folder):
    def test_the_same_pump_events_from_both_feeds_match_and_a_difference_shows(self):
        events = [basal(seq, f"2026-12-01 08:{5 * i:02d}:00", 800 + 10 * i)
                  for i, seq in enumerate(range(100, 106))]
        # The website fetched these events through the engine too.
        website = self.path("website.sqlite")
        feed.record_pump_history(website, TZ, json.dumps(events + [
            basal(106, "2026-12-01 08:30:00", 900)]))

        same = move.compare_with_website(website, TZ, json.dumps(events), self.dir)
        self.assertTrue(same.ok, same.text())
        self.assertIn("The phone's pump history matches the website's.", same.text())

        phone = [dict(e) for e in events]
        phone[2]["commandedRate"] = 999
        report = move.compare_with_website(website, TZ, json.dumps(phone), self.dir)
        self.assertFalse(report.ok)
        line = next(l for l in report.lines if l.startswith("basal_events"))
        self.assertEqual(line.split()[-4:], ["6", "0", "0", "1"])
        self.assertIn("basal_rate differs in 1 rows, first at seq_num 102: phone 0.999, website 0.82",
                      report.text())

        # An event the phone missed, inside the days it covers, shows as website-only.
        gap = [e for e in events if e["seqNum"] != 103]
        missed = move.compare_with_website(website, TZ, json.dumps(gap), self.dir)
        line = next(l for l in missed.lines if l.startswith("basal_events"))
        # The delivery before the gap then runs to the next one, so its length differs too.
        self.assertEqual(line.split()[-4:], ["6", "0", "1", "1"])
        self.assertIn("duration_mins differs in 1 rows, first at seq_num 102", missed.text())


class Answers(Folder):
    """Day's and Overview's answers, against the engine's own functions on the same store."""

    def store(self):
        path = self.path("harmonic.sqlite")
        shutil.copyfile(os.environ["HARMONIC_SYNTHETIC_DB"], path)
        return path

    def test_nothing_is_saved_before_the_first_computation(self):
        path = self.store()
        self.assertEqual({"answer": {"14": None, "30": None, "90": None}, "current": False},
                         json.loads(answers.overview(path, saved=True)))
        self.assertEqual({"answer": None, "current": False}, json.loads(answers.basal(path, 30, saved=True)))
        self.assertEqual({"answer": None, "current": False}, json.loads(answers.day(path, "2024-06-30", saved=True)))
        self.assertIsNone(json.loads(answers.status(path, saved=True))["answer"]["prompts"])

    def test_answers_are_the_engines_and_a_restart_opens_on_them(self):
        from ciq_autotune.analyze import analyze
        from ciq_autotune.day_navigator import build_day_navigator
        from ciq_autotune.outcomes import summarize_outcomes
        from ciq_autotune.timeline import timeline
        path = self.store()
        computed = {
            "overview": answers.overview(path), "frame": answers.status(path),
            "day": answers.day(path, "2024-06-30"), "navigator": answers.navigator(path, "2024-06"),
            **{f"basal {w}": answers.basal(path, w) for w in (14, 30, 90)},
        }
        self.assertTrue(all(json.loads(a)["current"] for a in computed.values()))
        got = {k: json.loads(a)["answer"] for k, a in computed.items()}
        with Store.open(path) as store:
            outcomes = {w: summarize_outcomes(store, window_days=w).to_dict() for w in (14, 30, 90)}
            slots = analyze(store, window_days=90, carb_entries=store.carb_entries(),
                            prompt_responses=store.prompt_responses()).to_dict()["basal"]
            today = timeline(store, datetime(2024, 6, 30), datetime(2024, 7, 1))
            june = build_day_navigator(store, "2024-06")
        for w in (14, 30, 90):
            self.assertEqual(outcomes[w], got["overview"][str(w)]["outcomes"])
            self.assertEqual(48, len(got[f"basal {w}"]))
        self.assertEqual([s["estimate"] for s in slots], [s["estimate"] for s in got["basal 90"]])
        self.assertEqual(json.loads(json.dumps(today)), engines_own(got["day"]["timeline"]))
        self.assertEqual(json.loads(json.dumps(june)), got["navigator"])
        self.assertEqual(("2024-05-20", "2024-06-30"),
                         (got["frame"]["earliest_data_day"], got["frame"]["latest_data_day"]))
        self.assertEqual({"low": 70, "high": 180}, got["frame"]["target_range"])
        # A restart reads them back without computing, as current.
        self.assertEqual(json.loads(computed["overview"]), json.loads(answers.overview(path, saved=True)))
        self.assertEqual(json.loads(computed["basal 90"]), json.loads(answers.basal(path, 90, saved=True)))
        self.assertEqual(json.loads(computed["day"]), json.loads(answers.day(path, "2024-06-30", saved=True)))
        self.assertEqual(json.loads(computed["navigator"]), json.loads(answers.navigator(path, "2024-06", saved=True)))

    def test_after_a_write_the_last_answers_stay_marked_older_until_computed_again(self):
        path = self.store()
        before = json.loads(answers.day(path, "2024-06-30"))["answer"]
        overview = json.loads(answers.overview(path))["answer"]
        feed.log_carbs(path, TZ, "2024-06-30 15:00:00", 30.0)
        # Saved answers are now from before the write: still served, as the server does, and not current.
        self.assertEqual({"answer": before, "current": False}, json.loads(answers.day(path, "2024-06-30", saved=True)))
        self.assertEqual({"answer": overview, "current": False}, json.loads(answers.overview(path, saved=True)))
        after = json.loads(answers.day(path, "2024-06-30"))
        self.assertTrue(after["current"])
        self.assertEqual([(e["t"], e["grams"]) for e in after["answer"]["carb_entries"]],
                         [("2024-06-30 15:00:00", 30.0)])
        self.assertEqual(after, json.loads(answers.day(path, "2024-06-30", saved=True)))

    def everything(self, path, on):
        """All that is worked out from the carb log here, but for its entries' ids: Day, Overview, the date picker and Insights with Tuning."""
        day = json.loads(answers.day(path, on))["answer"]
        for entry in day["carb_entries"]:
            del entry["id"], entry["created_at"]
        insights = json.loads(server.read(path))
        del insights["analysis_generation"], insights["input_revision"]  # which server start, and which write, not what was found
        return {"day": day, "month": answers.navigator(path, "2024-06"), "overview": answers.overview(path),
                "basal": answers.basal(path, 90), "insights": insights}

    def test_an_entry_changed_or_taken_out_leaves_every_answer_as_if_it_never_was(self):
        source = self.store()
        for day in ("2024-06-20", "2024-06-30"):  # a finished day, and the latest, still being written
            with self.subTest(day):
                path, right = self.path(f"{day}.sqlite"), self.path(f"{day}-right.sqlite")
                shutil.copyfile(source, path)
                shutil.copyfile(source, right)
                at = f"{day} 02:00:00"  # overnight, where it takes the night out of the basal's

                def logged(store, grams):
                    entry = feed.log_carbs(store, TZ, at, grams)
                    with sqlite3.connect(store) as raw:  # logged at the time: the engine skips entries made after the last reading
                        raw.execute("UPDATE carb_entries SET created_at = t WHERE id = ?", (entry,))
                    raw.close()
                    return entry

                without = self.everything(path, day)
                entry = logged(path, 90.0)
                wrong = self.everything(path, day)
                self.assertNotEqual(without["day"], wrong["day"])
                self.assertNotEqual(without["basal"], wrong["basal"])
                feed.change_carbs(path, entry, 9.0)
                logged(right, 9.0)
                self.assertEqual(self.everything(right, day), self.everything(path, day))
                feed.take_out_carbs(path, entry)
                self.assertEqual(without, self.everything(path, day))

    def test_day_says_which_boluses_control_iq_gave(self):
        path = self.store()
        with Store.open(path) as store:
            automatic = {b.t.strftime("%Y-%m-%d %H:%M:%S") for b in store.bolus_events() if b.insulin and b.is_automatic_bolus}
        day = max(t[:10] for t in automatic)
        drawn = json.loads(answers.day(path, day))["answer"]["timeline"]
        self.assertEqual({t for t in automatic if t[:10] == day}, {b["t"] for b in drawn["boluses"] if b["control_iq"]})
        self.assertAlmostEqual(drawn["insulin_totals"]["control_iq_bolus"], sum(b["insulin"] for b in drawn["boluses"] if b["control_iq"]))

    def new_reading(self, path, wall="2024-07-01 00:05:00"):
        """One Dexcom reading past the pump's newest, as the app writes every five minutes."""
        self.assertEqual(1, feed.record_glucose(path, TZ, json.dumps([{"t": wall, "mgdl": 120}])))

    def test_a_new_reading_leaves_an_older_day_current_without_computing_it(self):
        path = self.store()
        before = json.loads(answers.day(path, "2024-05-25"))
        self.new_reading(path)
        # The day's own readings, doses and carbs, and everything else it reads, are unchanged.
        self.assertEqual(before, json.loads(answers.day(path, "2024-05-25", saved=True)))
        with mock.patch.object(answers, "timeline", side_effect=AssertionError("computed")):
            self.assertEqual(before, json.loads(answers.day(path, "2024-05-25")))

    def test_a_write_inside_a_day_makes_it_older_until_computed_again(self):
        path = self.store()
        before = json.loads(answers.day(path, "2024-05-25"))["answer"]
        feed.log_carbs(path, TZ, "2024-05-25 15:00:00", 30.0)
        self.assertEqual({"answer": before, "current": False}, json.loads(answers.day(path, "2024-05-25", saved=True)))
        after = json.loads(answers.day(path, "2024-05-25"))
        self.assertTrue(after["current"])
        self.assertEqual([("2024-05-25 15:00:00", 30.0)], [(e["t"], e["grams"]) for e in after["answer"]["carb_entries"]])

    def test_a_finished_day_in_the_engines_last_30_days_stays_current_after_a_new_reading(self):
        path = self.store()
        before = json.loads(answers.day(path, "2024-06-20"))
        self.new_reading(path)
        self.assertEqual(before, json.loads(answers.day(path, "2024-06-20", saved=True)))

    def test_a_new_reading_leaves_an_earlier_month_current(self):
        path = self.store()
        may = json.loads(answers.navigator(path, "2024-05"))
        june = json.loads(answers.navigator(path, "2024-06"))["answer"]
        self.new_reading(path)
        self.assertEqual(may, json.loads(answers.navigator(path, "2024-05", saved=True)))
        self.assertEqual({"answer": june, "current": False}, json.loads(answers.navigator(path, "2024-06", saved=True)))

    def test_a_kept_day_equals_the_engines_after_writes_elsewhere(self):
        from ciq_autotune.timeline import timeline
        path = self.store()
        answers.day(path, "2024-05-25")
        self.new_reading(path)
        feed.log_carbs(path, TZ, "2024-06-10 12:00:00", 40.0)
        kept = json.loads(answers.day(path, "2024-05-25"))["answer"]
        with Store.open(path) as store:
            fresh = timeline(store, datetime(2024, 5, 25), datetime(2024, 5, 26))
        self.assertEqual(json.loads(json.dumps(fresh)), engines_own(kept["timeline"]))

    def test_one_read_is_shared_only_while_the_store_is_unchanged(self):
        from harmonic_data.shared_reads import one_read
        path = self.store()
        with one_read():
            with Store.open(path) as store:
                first = store.basal_events()
                self.assertEqual(first, store.basal_events())
                self.assertIsNot(first, store.basal_events())
            feed.record_pump_history(path, TZ, json.dumps([basal(900, "2024-06-30 23:50:00", 700)]))
            with Store.open(path) as store:
                self.assertEqual(len(first) + 1, len(store.basal_events()))


class RealShapes(Folder):
    """The test store's shapes, as the engine serves them to the app."""

    def test_a_disputed_reading_is_served_with_no_value(self):
        path = self.path("harmonic.sqlite")
        shutil.copyfile(os.environ["HARMONIC_TEST_STORE"], path)
        cgm = json.loads(answers.day(path, "2024-06-30", saved=False))["answer"]["timeline"]["cgm"]
        self.assertEqual([{"t": "2024-06-30 08:00:00", "bg": None}], [c for c in cgm if c["bg"] is None])


class AppBolusesOnOverview(Folder):
    """How Overview counts a bolus sent from the app, whose size the pump says was changed, always (#328)."""

    def store(self, *boluses):
        """Three days of basal and readings, and each bolus as (options, override, food, correction, carbs)."""
        path = os.path.join(tempfile.mkdtemp(dir=self.dir), "phone.sqlite")
        records = [basal(n, f"2026-12-0{n} 00:00:00", 600) for n in (1, 2, 3)]
        for n, (options, override, food, correction, carbs) in enumerate(boluses):
            seq, wall, total = 100 + 10 * n, f"2026-12-02 {8 + n:02d}:00:00", food + correction
            records += [
                event("LidBolusRequestedMsg1", seq, wall, bolusId=seq, carbAmount=carbs, bg=0, iob=0.0, carbRatioRaw=0),
                event("LidBolusRequestedMsg2", seq + 1, wall, bolusId=seq, optionsRaw=options, standardPercent=100, duration=0,
                      isf=0, targetBg=0, userOverrideRaw=override, declinedCorrectionRaw=0, selectedIobRaw=0),
                event("LidBolusRequestedMsg3", seq + 2, wall, bolusId=seq, foodBolusSize=food, correctionBolusSize=correction, totalBolusSize=total),
                event("LidBolusCompleted", seq + 3, wall, bolusId=seq, completionStatusRaw=3, iob=0.0, insulinDelivered=total, insulinRequested=total)]
        feed.record_pump_history(path, TZ, json.dumps(records))
        feed.record_glucose(path, TZ, json.dumps([{"t": "2026-12-03 12:00:00", "mgdl": 120}]))
        return path

    def insulin(self, path):
        """Overview's units over its 14 days, as (food, correction, override), and Standard's."""
        served = json.loads(answers.overview(path))["answer"]["14"]["insulin"]
        days = served["delivery_days"]
        kinds = tuple(round(served["by_type"][k]["units"] * days, 6) for k in ("food", "correction", "override"))
        return kinds, round(served["by_method"]["standard"]["units"] * days, 6)

    def test_it_is_food_or_correction_as_on_day_and_standard(self):
        path = self.store((4, 1, 4.0, 0.0, 30), (4, 1, 0.0, 1.5, 0), (4, 1, 3.0, 1.0, 25), (4, 0, 2.0, 0.0, 20))
        self.assertEqual(((9.0, 2.5, 0.0), 11.5), self.insulin(path))
        totals = json.loads(answers.day(path, "2026-12-02"))["answer"]["timeline"]["insulin_totals"]
        self.assertEqual((9.0, 2.5), (totals["meal"], totals["correction"]))

    def test_override_keeps_a_size_changed_on_the_pump(self):
        path = self.store((0, 1, 4.0, 0.0, 30), (0, 0, 2.0, 0.0, 20), (4, 1, 1.0, 0.0, 10))
        self.assertEqual(((3.0, 0.0, 4.0), 7.0), self.insulin(path))


class FoodAndCorrection(Folder):
    """The food and correction parts of a bolus sent from the app, which the pump records as all food or neither (#330)."""

    PARTS = "SELECT seq_num, round(food_insulin, 4), correction_insulin FROM bolus_events ORDER BY seq_num"
    capture, revision = FilledSettings.capture, FilledSettings.revision

    def bolus(self, seq, asked, units, carbs=0, options=4, correction=0.0):
        """A bolus's records. The pump's food part is the dose to its 32-bit rounding, not to the last digit."""
        fields = dict(bolusId=seq)
        return [
            event("LidBolusRequestedMsg1", seq, asked, carbAmount=carbs, bg=0, iob=0.0, carbRatioRaw=0, **fields),
            event("LidBolusRequestedMsg2", seq + 1, asked, optionsRaw=options, standardPercent=100, duration=0,
                  isf=0, targetBg=0, userOverrideRaw=1, declinedCorrectionRaw=0, selectedIobRaw=0, **fields),
            event("LidBolusRequestedMsg3", seq + 2, asked, foodBolusSize=units + 2e-7 - correction if carbs else 0.0, correctionBolusSize=correction, totalBolusSize=units, **fields),
            event("LidBolusCompleted", seq + 3, asked[:-2] + "40", completionStatusRaw=3, iob=units, insulinDelivered=units, insulinRequested=units, **fields)]

    def wrote(self, at, hundredths, carbs=0, worked=None, for_carbs=None, taken=None):
        """What the app wrote down of a bolus, two seconds after it was asked for."""
        return {"t": (pump_time(at) + EPOCH_2008 + 7 * HOUR + 2) * 1000, "hundredths": hundredths, "carbs": carbs,
                "worked": worked, "forCarbs": for_carbs, "taken": taken}

    def sync(self, store, boluses, sent=()):
        return json.loads(feed.record_pump_history(store, TZ, json.dumps(sum(boluses, [])), "[]", json.dumps(sent)))

    def test_it_has_the_parts_the_app_worked_out(self):
        store = self.path("phone.sqlite")
        boluses, sent = [], []
        for n, (hundredths, carbs, worked, for_carbs, taken) in enumerate((
                (400, 30, 400, 300, None),   # partly a correction
                (250, 30, 250, 300, None),   # insulin on board took off from the food
                (450, 30, 400, 300, None),   # changed to more: the parts are still those worked out
                (120, 0, 120, 0, None),
                (150, 0, 150, 0, -50),       # a pre-bolus, 0.50 U of it below the pump's target
                (300, 30, 300, 300, 50),     # its Finish, that taken off and 0.50 U of correction
        )):
            at = f"2026-12-01 {9 + n:02d}:00:00"
            boluses.append(self.bolus(601 + 10 * n, at, hundredths / 100, carbs))
            sent.append(self.wrote(at, hundredths, carbs, worked, for_carbs, taken))
        self.assertEqual(self.sync(store, boluses, sent)["filled"], 6)
        settled = [(604, 3.0, 1.0), (614, 2.5, 0.0), (624, 3.0, 1.0), (634, 0.0, 1.2), (644, 0.5, 1.0), (654, 2.5, 0.5)]
        self.assertEqual(rows(store, self.PARTS), settled)
        with Store.open_readonly(store) as opened:
            gaps = {b.seq_num: round(b.override_gap, 2) for b in opened.bolus_events() if b.override_gap}
        self.assertEqual({k: v for k, v in gaps.items() if v}, {624: 0.5})
        # Every sync hands the last day over again, and what the app wrote down stays known without it.
        before = self.revision(store)
        self.assertEqual(set(self.sync(store, boluses).values()), {0})
        self.assertEqual((rows(store, self.PARTS), self.revision(store)), (settled, before))

    def test_one_the_app_wrote_nothing_down_of_is_split_by_its_carb_ratio(self):
        store = self.path("phone.sqlite")
        self.capture(store, "2026-12-01 08:00:00")
        meal, correction = self.bolus(601, "2026-12-01 09:00:00", 6.0, 30), self.bolus(611, "2026-12-01 09:10:00", 1.0)
        another = self.wrote("2026-12-01 09:00:00", 500, 30, 500, 400)
        self.sync(store, [meal, correction], [another])
        # Without a carb ratio, what the meal needed is not known.
        self.assertEqual(rows(store, self.PARTS), [(604, 6.0, 0.0), (614, 0.0, 1.0)])
        self.capture(store, "2026-12-01 09:30:00")
        settled = [(604, 5.0, 1.0), (614, 0.0, 1.0)]
        self.assertEqual(rows(store, self.PARTS), settled)
        self.assertEqual(set(self.sync(store, [meal, correction]).values()), {0})
        self.assertEqual(rows(store, self.PARTS), settled)

    def test_one_the_pump_recorded_the_parts_of_keeps_them(self):
        store = self.path("phone.sqlite")
        self.sync(store, [self.bolus(601, "2026-12-01 09:00:00", 4.0, 30, correction=1.5), self.bolus(611, "2026-12-01 10:00:00", 4.0, 30, options=0)],
                  [self.wrote("2026-12-01 09:00:00", 400, 30, 400, 300), self.wrote("2026-12-01 10:00:00", 400, 30, 400, 300)])
        self.assertEqual(rows(store, self.PARTS), [(604, 2.5, 1.5), (614, 4.0, 0.0)])

    def test_one_whose_food_part_is_not_the_whole_dose_is_not_the_apps(self):
        store = self.path("phone.sqlite")
        raised = self.bolus(601, "2026-12-01 09:00:00", 3.0, 30)
        raised[2]["totalBolusSize"] = raised[3]["insulinRequested"] = raised[3]["insulinDelivered"] = 4.0
        self.sync(store, [raised], [self.wrote("2026-12-01 09:00:00", 400, 30, 400, 300)])
        self.assertEqual(rows(store, self.PARTS), [(604, 3.0, 0.0)])

    def test_what_is_written_down_after_it_is_stored_is_added(self):
        store = self.path("phone.sqlite")
        start = self.bolus(601, "2026-12-01 09:00:00", 1.5)
        self.sync(store, [start], [self.wrote("2026-12-01 09:00:00", 150, 0, 150, 0)])
        self.assertEqual(rows(store, self.PARTS), [(604, 0.0, 1.5)])
        self.sync(store, [start], [self.wrote("2026-12-01 09:00:00", 150, 0, 150, 0, -50)])
        self.assertEqual(rows(store, self.PARTS), [(604, 0.5, 1.0)])

    def test_one_from_before_the_phone_changed_zone_is_found_by_its_moment(self):
        store = self.path("phone.sqlite")
        meal = [dict(r, moment=r["epochSec"], epochSec=r["epochSec"] + 3 * HOUR) for r in self.bolus(601, "2026-12-01 09:00:00", 4.0, 30)]
        self.sync(store, [meal], [self.wrote("2026-12-01 09:00:00", 400, 30, 400, 300)])
        self.assertEqual(rows(store, self.PARTS), [(604, 3.0, 1.0)])

    def test_past_boluses_get_theirs_and_the_websites_too_until_their_records_come(self):
        store = self.path("phone.sqlite")
        known, websites = self.bolus(601, "2026-12-01 09:00:00", 4.0, 30), self.bolus(501, "2026-11-30 09:00:00", 1.5)
        sent = [self.wrote("2026-12-01 09:00:00", 400, 30, 400, 300), self.wrote("2026-11-30 09:00:00", 150, 0, 150, 0, -50)]
        with mock.patch.object(feed.parts, "fill", return_value=0):
            self.sync(store, [known, websites])
        self.assertEqual(rows(store, self.PARTS), [(504, 0.0, 0.0), (604, 4.0, 0.0)])

        def fill(records, others):
            return feed.fill_boluses(store, json.dumps(records), others, json.dumps(sent))
        self.assertEqual((fill(known, False), fill([], True)), (1, 1))
        self.assertEqual(rows(store, self.PARTS), [(504, 0.0, 1.5), (604, 3.0, 1.0)])
        self.assertEqual((fill(known, False), fill([], True)), (0, 0))
        self.sync(store, [websites], sent)
        self.assertEqual(rows(store, self.PARTS), [(504, 0.5, 1.0), (604, 3.0, 1.0)])


class WrongProfileNumbers(Folder):
    """Captures whose active profile's number has the active segment's index in its high byte, as those of the
    app's first day do (#65), put right, with the changes they made up (#329)."""

    def captured(self, wrong=(), factors=((24, 45), (25, 45), (26, 45), (27, 40), (28, 40))):
        """The synthetic history with a capture a day, a changed correction factor in the last two, those ``wrong``
        numbered as the app's first day's were."""
        path = os.path.join(tempfile.mkdtemp(dir=self.dir), "harmonic.sqlite")
        shutil.copyfile(os.environ["HARMONIC_SYNTHETIC_DB"], path)
        with contextlib.closing(sqlite3.connect(path)) as conn, conn:
            conn.execute("DELETE FROM profile_settings")
        for day, isf in factors:
            self.capture(path, day, isf)
        with contextlib.closing(sqlite3.connect(path)) as conn, conn:
            for day in wrong:
                self.assertEqual(2, conn.execute("UPDATE profile_settings SET active_idp = 2562 WHERE date(captured_at) = ?", (f"2024-06-{day}",)).rowcount)
        return path

    def capture(self, path, day, isf=40):
        with mock.patch.object(feed, "wall_clock_now", return_value=datetime(2024, 6, day, 8)):
            feed.record_settings(path, TZ, settings_details(2, isf))

    def changes(self, path):
        """Each change Insights watches, by when: which setting, from what to what, and how it ended."""
        json.loads(server.read(path))
        with Store.open_readonly(path) as store:
            return {(r["changed_at"], r["parameter"], r["before"], r["after"], r["ending"].get("kind"), r["ending"].get("effective_at"))
                    for r in store.follow_up_records("trial")}, store.follow_up_frontier()["trial_id"]

    def test_the_next_capture_puts_them_right_and_the_changes_with_them(self):
        path, right = self.captured(wrong=(25, 26)), self.captured()
        false, _ = self.changes(path)
        self.assertEqual({"2024-06-25 08:00:00", "2024-06-27 08:00:00"}, {at for at, parameter, *_ in false if parameter == "profile"})
        for store in (path, right):
            self.capture(store, 29)
        self.assertEqual(rows(right, "SELECT * FROM profile_settings ORDER BY 1, 2"), rows(path, "SELECT * FROM profile_settings ORDER BY 1, 2"))
        changes, newest = self.changes(path)
        self.assertIn(("2024-06-27 08:00:00", "isf", 45.0, 40.0, None, None), changes)
        self.assertEqual((changes, newest), self.changes(right))

    def test_a_change_undone_in_a_wrong_capture_is_known_as_undone(self):
        factors = ((22, 45), (24, 40), (27, 45), (28, 45))
        path = self.captured((27,), factors)
        self.assertIn(("2024-06-24 08:00:00", "isf", 45.0, 40.0, "superseded", "2024-06-27 08:00:00"), self.changes(path)[0])
        self.capture(path, 29, 45)
        self.assertIn(("2024-06-24 08:00:00", "isf", 45.0, 40.0, "reverted", "2024-06-27 08:00:00"), self.changes(path)[0])

    def test_a_number_that_names_no_profile_either_way_is_left(self):
        path = self.captured()
        with contextlib.closing(sqlite3.connect(path)) as conn, conn:
            conn.execute("UPDATE profile_settings SET active_idp = CASE date(captured_at) WHEN '2024-06-25' THEN 7 ELSE 2567 END "
                         "WHERE date(captured_at) IN ('2024-06-25', '2024-06-26')")
        self.capture(path, 29)
        self.assertEqual([(2,), (7,), (2567,), (2,), (2,), (2,)],
                         rows(path, "SELECT max(active_idp) FROM profile_settings GROUP BY captured_at ORDER BY captured_at"))


class Server(Folder):
    """Insights and the writes that move follow-up state, through the server's own routes."""

    def store(self):
        # Each in a folder of its own: the engine's saved answers stand beside a store.
        path = os.path.join(tempfile.mkdtemp(dir=self.dir), "harmonic.sqlite")
        shutil.copyfile(os.environ["HARMONIC_SYNTHETIC_DB"], path)
        return path

    def candidate(self, insights, subject):
        return next(c for c in insights["guidance"]["candidates"] if c["subject"] == subject)

    def test_insights_reads_the_engines_queue_and_watched_change(self):
        insights = json.loads(server.read(self.store()))
        basal = self.candidate(insights, "setting:basal_rate")
        self.assertEqual((True, True, False, 54), (basal["admitted"], basal["queued"], basal["set_aside"],
                                                   basal["priority"]))
        self.assertFalse(self.candidate(insights, "setting:carb_ratio")["queued"])
        self.assertEqual([(6, 0.6, 0.48, 30), (7, 0.6, 0.48, 30)],
                         [(s["slot"], s["current"], s["recommended"], s["days"])
                          for s in insights["analyze"]["basal"] if s["asserts_move"]])
        self.assertEqual(["highs_after_treating_lows"], list(insights["cases"]))
        sentence = self.candidate_row(insights, "finding:over_treated_low")["count_sentences"][0]
        self.assertEqual((1, 5, "lows"), (sentence["count"], sentence["denominator"], sentence["noun"]))
        changes = insights["changes"]
        self.assertEqual(("carb_ratio-all-20240616080000", "trial", True),
                         (changes["active_id"], changes["active_kind"], changes["can_finish_trial"]))
        trial = changes["trials"][0]
        self.assertEqual((12.0, 10.0, 14, 14), (trial["before"], trial["after"], trial["maturing"]["days_elapsed"],
                                                trial["maturing"]["days_required"]))
        self.assertEqual(("tir", 100.0, 96.1), tuple(trial["reassessment"]["outcomes"][0][k]
                                                     for k in ("key", "before", "after")))

    def test_insights_serves_the_estimates_that_ask_for_no_move_too(self):
        analyze = json.loads(server.read(self.store()))["analyze"]
        slots = {s["slot"]: s for s in analyze["basal"]}
        self.assertEqual((False, 0.6, 30), (slots[0]["asserts_move"], slots[0]["estimate"]["value"], len(slots[0]["night_roster"])))
        self.assertNotIn(9, slots)  # the engine has no nights for it, and so no estimate
        # Held for want of meals, though its range excludes the programmed 10.0: no move is not agreement.
        (block,) = analyze["ic_blocks"]
        self.assertEqual((False, [10.0], 16), (block["asserts_move"], block["current_values"], len(block["counted_runs"])))
        self.assertLess(block["estimate"]["hi"], 10.0)

    def test_insights_serves_what_each_night_and_meal_was_made_of(self):
        analyze = json.loads(server.read(self.store()))["analyze"]
        night = analyze["basal"][0]["night_roster"][0]
        self.assertEqual({"date", "delivered_rate", "glucose_entry", "glucose_exit"}, set(night))
        meal = analyze["ic_blocks"][0]["counted_runs"][0]
        self.assertEqual({"t", "true_ic", "share", "carbs", "start_bg", "outcome_bg"}, set(meal))
        self.assertGreater(meal["carbs"], 0)

    def test_a_low_holds_no_suggestion_back(self):
        # At 3 AM every night needed more basal, and lows came then on ``nights`` of them; and 2 days had lows after meals.
        def analyzed(nights):
            path = self.store()
            with contextlib.closing(sqlite3.connect(path)) as conn, conn:
                conn.execute("UPDATE basal_events SET basal_rate = 0.72 WHERE basal_rate = 0.48 AND time(t) BETWEEN '03:00' AND '03:59'")
                for night in ("2024-06-20", "2024-06-22")[:nights]:
                    conn.execute("UPDATE cgm_readings SET bg = 58 WHERE t BETWEEN ? AND ?", (night + " 03:00:00", night + " 03:25:00"))
            analyze = json.loads(server.read(path))["analyze"]
            slot = next(s for s in analyze["basal"] if s["slot"] == 6)
            block = analyze["ic_blocks"][0]
            return slot["asserts_move"], slot["recommended"], len(slot["lows"]), block["recommended"], block["low_days"]
        self.assertEqual((True, 0.72, 0, 9.6, 2), analyzed(0))
        self.assertEqual((True, 0.72, 1, 9.6, 2), analyzed(1))
        self.assertEqual((True, 0.72, 2, 9.6, 2), analyzed(2))

    def test_insights_serves_how_far_the_correction_factor_moves_a_carb_ratio(self):
        def block():
            return json.loads(server.read(self.store()))["analyze"]["ic_blocks"][0]
        served, factor = block(), settings.IsfSource.at
        for times in (0.66, 1.34):
            with mock.patch.object(settings.IsfSource, "at", lambda source, *t, **k: factor(source, *t, **k) * times):
                fitted = block()["estimate"]["value"]
            self.assertNotAlmostEqual(served["estimate"]["value"], fitted, 2)
            self.assertAlmostEqual(1 / (1 / served["estimate"]["value"] + served["by_factor"] * (1 / times - 1)), fitted, 2)

    def analyzed(self, change):
        """What Insights is served of the engine's analysis once ``change`` has edited it."""
        call = server._call

        def edited(route, *args, **kwargs):
            answer = call(route, *args, **kwargs)
            if isinstance(answer, dict) and "ic_blocks" in answer:
                answer = copy.deepcopy(answer)
                change(answer)
            return answer

        with mock.patch.object(server, "_call", edited):
            return json.loads(server.read(self.store()))["analyze"]

    def test_a_slot_that_asks_for_a_move_is_served_with_no_estimate_when_it_has_too_few_nights(self):
        # Lows recur at 4 AM: the engine takes one full step down with no clean nights there, and
        # goes by the median when there is one night, whose range is that night alone.
        def lows(analysis):
            for slot, nights in ((8, 0), (9, 1)):
                b = analysis["basal"][slot]
                value = 0.4 if nights else None
                b["evidence"]["harm"] = {"lows": [{"t": "2024-06-20T04:10:00", "bg": 58, "iob_u": 0.1}]}
                b.update(recommended=0.48, asserts_move=True, direction="lower", days=nights,
                         estimate={**b["estimate"], "value": value, "lo": value, "hi": value, "n": nights, "wide": True})
        slots = {s["slot"]: s for s in self.analyzed(lows)["basal"]}
        self.assertEqual([(True, 0.48, 0, None), (True, 0.48, 1, None)],
                         [(s["asserts_move"], s["recommended"], s["days"], s["estimate"]) for s in (slots[8], slots[9])])
        self.assertEqual([{"t": "2024-06-20T04:10:00", "bg": 58}], slots[8]["lows"])
        self.assertNotIn(10, slots)  # no nights, and no move

    def test_a_part_with_fewer_than_three_nights_or_meal_runs_has_no_estimate(self):
        def thin(count):
            def change(analysis):
                slot, block = analysis["basal"][0], analysis["ic_blocks"][0]
                slot["days"] = count
                block["n_runs"] = count
                for part in (slot, block):
                    part["estimate"].update(lo=part["estimate"]["value"], hi=part["estimate"]["value"], n=count, wide=count < 3)
                # Beside it, a block with meals enough.
                analysis["ic_blocks"].append({**copy.deepcopy(block), "block_id": 720, "n_runs": 16})
            analyze = self.analyzed(change)
            return 0 in [s["slot"] for s in analyze["basal"]], [b["block_id"] for b in analyze["ic_blocks"]]
        self.assertEqual((False, [720]), thin(1))
        self.assertEqual((False, [720]), thin(2))
        self.assertEqual((True, [0, 720]), thin(3))

    def test_past_three_samples_the_engine_calls_only_a_broad_range_wide(self):
        # So a range's own width says all that ``wide`` does, and the phone is not served it.
        for n in (3, 30):
            self.assertEqual((False, True), tuple(Estimate(10.0, 10.0 - half, 10.0 + half, n, n_clusters=n).wide for half in (2.5, 2.6)))
        self.assertTrue(Estimate(10.0, 10.0, 10.0, 2).wide)

    def test_a_trial_with_no_comparison_is_served_without_one(self):
        # The test store's Trial has no comparison context, so the engine's comparison is
        # unavailable and serves no before or after view. The website draws no comparison
        # unless it is available; Insights is served none.
        path = self.path("harmonic.sqlite")
        shutil.copyfile(os.environ["HARMONIC_TEST_STORE"], path)
        trial = json.loads(server.read(path))["changes"]["trials"][0]
        self.assertEqual(("carb_ratio-all-20240616080000", 12.0, 10.0, None),
                         (trial["id"], trial["before"], trial["after"], trial["reassessment"]))

    def test_a_read_reconciles_once_and_reads_the_history_once(self):
        # The server's start reconciles a recorded frontier (engine ADR 667), so the read does
        # not run it again; the reconcile, the guidance, the Trials and the case files share
        # one read of the whole glucose and basal history (shared_reads).
        path = self.path("harmonic.sqlite")
        shutil.copyfile(os.environ["HARMONIC_TEST_STORE"], path)
        reconciles, whole = [], collections.Counter()
        reconcile, select = watched_change.reconcile_ingested_follow_up, Store._select

        def counted_reconcile(store):
            reconciles.append(store)
            return reconcile(store)

        def counted_select(store, table, start, end):
            if start is None and end is None:
                whole[table] += 1
            return select(store, table, start, end)

        with mock.patch.object(watched_change, "reconcile_ingested_follow_up", counted_reconcile), \
                mock.patch.object(server, "reconcile_ingested_follow_up", counted_reconcile), \
                mock.patch.object(Store, "_select", counted_select):
            server.read(path)
        self.assertEqual((1, 1, 1), (len(reconciles), whole["cgm_readings"], whole["basal_events"]))

    def test_a_write_lands_between_the_parts_of_a_read(self):
        # The app runs a read's parts off the store's writer: between them a write
        # goes through, and the next read counts it.
        path = self.store()
        insights = server.Read(path)
        insights.open()
        try:
            self.assertIsNone(insights.step())
            feed.log_carbs(path, TZ, "2024-06-30 15:00:00", 30.0)
            while insights.step() is None:
                pass
        finally:
            insights.close()
        with Store.open(path) as store:
            self.assertIn(30.0, [c.grams for c in store.carb_entries()])

    def candidate_row(self, insights, row_id):
        return next(r for r in insights["findings"]["rows"] if r["id"] == row_id)

    def test_snooze_and_restore_are_the_engines_preference_writes(self):
        path = self.store()
        basal = self.candidate(json.loads(server.read(path)), "setting:basal_rate")
        server.snooze(path, basal["subject"], basal["state_token"])
        snoozed = self.candidate(json.loads(server.read(path)), "setting:basal_rate")
        self.assertEqual((False, True), (snoozed["queued"], snoozed["set_aside"]))
        self.assertIsNotNone(snoozed["decided_at"])
        self.assertEqual([("setting:basal_rate",)], rows(path, "SELECT subject FROM guidance_preferences"))
        server.restore(path, "setting:basal_rate")
        restored = self.candidate(json.loads(server.read(path)), "setting:basal_rate")
        self.assertEqual((True, False, None), (restored["queued"], restored["set_aside"], restored["decided_at"]))

    def test_a_card_the_engine_no_longer_serves_is_refused(self):
        path = self.store()
        with self.assertRaises(server.Refused) as refused:
            server.snooze(path, "setting:basal_rate", "a token from before")
        self.assertEqual(412, refused.exception.status)
        self.assertEqual("superseded_suggestion", refused.exception.detail["code"])
        self.assertTrue(self.candidate(json.loads(server.read(path)), "setting:basal_rate")["queued"])

    def test_done_waits_for_the_pump_and_ending_the_trial_saves_its_verdicts(self):
        path = self.store()
        basal = self.candidate(json.loads(server.read(path)), "setting:basal_rate")
        server.done(path, basal["subject"], basal["state_token"])
        after = json.loads(server.read(path))
        self.assertEqual((False, {"state": "waiting"}),
                         (self.candidate(after, "setting:basal_rate")["queued"],
                          self.candidate(after, "setting:basal_rate")["acknowledgment"]))
        server.end_trial(path, after["changes"]["active_id"])
        ended = json.loads(server.read(path))["changes"]
        self.assertEqual((None, False), (ended["active_id"], ended["can_finish_trial"]))
        self.assertEqual(("tir", "unclear"), tuple(ended["trials"][0]["ending"]["outcomes"][0].values()))

    def test_answering_a_prompt_records_it_as_the_website_does(self):
        path = self.store()
        server.answer_prompt(path, "low", "2024-06-30 03:00:00", "carbs", 15)
        self.assertEqual([("2024-06-30 03:00:00", 15.0, "estimate", "low-prompt")],
                         rows(path, "SELECT t, grams, certainty, source FROM carb_entries"))
        self.assertEqual([("low", "2024-06-30 03:00:00", "carbs")],
                         rows(path, "SELECT detector, anchor_t, answer FROM prompt_responses"))
        # Answering again replaces the answer, and its carbs go with it.
        server.answer_prompt(path, "low", "2024-06-30 03:00:00", "false-low")
        self.assertEqual([], rows(path, "SELECT t FROM carb_entries"))
        self.assertEqual([("low", "2024-06-30 03:00:00", "false-low")],
                         rows(path, "SELECT detector, anchor_t, answer FROM prompt_responses"))


if __name__ == "__main__":
    unittest.main()
