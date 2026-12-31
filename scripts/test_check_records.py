#!/usr/bin/env python3
"""Tests check-records.py on a made-up copy of the app's data. Run: python3 scripts/test_check_records.py

`Phone` writes a copy in which everything reached its readers. Each test spoils one thing in it, as a
gap that was found on the phone did, and runs the script the way a person does.
"""

import contextlib
import importlib.util
import io
import json
import os
import sqlite3
import struct
import tempfile
import unittest
from datetime import datetime, timedelta
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("check_records", os.path.join(HERE, "check-records.py"))
check_records = importlib.util.module_from_spec(spec)
spec.loader.exec_module(check_records)

EPOCH_2008 = 1199145600  # 2008-01-01 UTC, in Unix seconds
START = 700_000_000  # the first record, in the pump's seconds
BEHIND = 42  # how far the made-up pump's clock is behind the phone's
OFFSET = -3600  # the made-up phone's offset from UTC


def cargo(**at):
    """A pump record's 26 bytes; b10 is a byte at 10, h a short, i an int, f a float."""
    out = bytearray(26)
    for name, value in at.items():
        struct.pack_into({"b": "<B", "h": "<H", "i": "<I", "f": "<f"}[name[0]], out, int(name[1:]), value)
    return bytes(out)


def wall(pump_sec):
    return str(datetime(2008, 1, 1) + timedelta(seconds=pump_sec + BEHIND))


def epoch(pump_sec):
    return EPOCH_2008 + pump_sec + BEHIND - OFFSET


class Phone:
    """An hour and a half of a phone where nothing is lost."""

    def __init__(self, folder):
        self.folder = folder
        for name in ("databases", "files/harmonic", "files/harmonic-bolus", "files/harmonic-suggestions", "files/harmonic-prebolus", "shared_prefs"):
            os.makedirs(os.path.join(folder, name))
        self.history = sqlite3.connect(self.path(check_records.HISTORY))
        self.history.execute("CREATE TABLE pumpdata_historylog (seqId, pumpSid, typeId, cargo, pumpTimeSec, addedTime)")
        self.store = sqlite3.connect(self.path(check_records.STORE))
        self.store.executescript("""
            CREATE TABLE bolus_events (seq_num, t, completion, insulin, carbs, bolus_options, food_insulin, correction_insulin,
                                       pump_iob, standard_percent, isf, target_bg, carb_ratio, extended);
            CREATE TABLE basal_events (seq_num, t, basal_rate, profile_basal_rate);
            CREATE TABLE pump_events (seq_num, t);
            CREATE TABLE cgm_readings (t, bg);
            CREATE TABLE carb_entries (t, grams);
            CREATE TABLE profile_settings (captured_at, idp, active_idp, segments_json);
        """)
        self.glucose = sqlite3.connect(self.path(check_records.GLUCOSE))
        self.glucose.execute("CREATE TABLE readings (number INTEGER PRIMARY KEY, time_ms, arrived_ms, source)")
        self.seq, self.requests = 1000, []

        for i in range(18):
            at = START + 300 * i
            self.store.execute("INSERT INTO basal_events VALUES (?,?,?,?)", (self.record(279, at, h14=800, h16=900), wall(at), 0.8, 0.9))
            self.record(399, at, h16=100 + i, i18=at)
            self.store.execute("INSERT INTO cgm_readings VALUES (?,?)", (wall(at), 100 + i))
            self.glucose.execute("INSERT INTO readings (time_ms, arrived_ms, source) VALUES (?,?,'SHARE')", ((epoch(at) + 60) * 1000,) * 2)
        self.bolus(1, START + 400, 30, options=0)
        self.bolus(2, START + 1000, 40, options=1)
        self.store.execute("INSERT INTO pump_events VALUES (?,?)", (self.record(61, START + 1100), wall(START + 1100)))
        self.record(12, START + 1200)
        change = self.record(68, START + 1300)
        for at in (START - 600, START + 5000):
            self.store.execute("INSERT INTO profile_settings VALUES (?, 1, 1, 'as before')", (wall(at),))
        self.request("sent-1", "BOLUS", START + 390, "SENT", "1")
        self.watch_carbs = START + 2000
        self.request("watch-1", "CARBS", self.watch_carbs, "LOGGED")
        self.store.execute("INSERT INTO carb_entries VALUES (?, 12)", (wall(self.watch_carbs),))
        self.lines(check_records.SUGGESTIONS, [json.dumps({"kind": "delivered", "outcome": "sent", "bolusId": "sent-1"}), '{"cut sho'])
        self.lines(check_records.PRE_BOLUSES, [json.dumps({"kind": "start", "id": "sent-1", "t": 1})])
        self.prefs(check_records.PREFS, pumpAddedThroughMs=epoch(START + 6000) * 1000, settingsChangeSeq=change,
                   pumpClock=f"1;{START - 100}:{BEHIND}||0:{epoch(START + 9000)}:{OFFSET}|Etc/GMT+1")
        self.prefs(check_records.GLUCOSE_MARK, glucoseMark=18)

    def path(self, name):
        return os.path.join(self.folder, name)

    def record(self, type_, at, **fields):
        self.seq += 1
        self.history.execute("INSERT INTO pumpdata_historylog VALUES (?,7,?,?,?,?)", (self.seq, type_, cargo(**fields), at, epoch(at) * 1000))
        return self.seq

    def bolus(self, id_, at, carbs, options):
        """A whole bolus in the pump's history and in the store."""
        self.record(48, at - 20, f10=carbs)
        self.record(64, at - 20, h10=id_, h14=carbs)
        self.record(65, at - 20, h10=id_, b12=options, b13=100)
        self.record(66, at - 20, h10=id_, f14=3)
        self.record(55, at - 10, h10=id_, f14=1.5, f18=3)
        seq = self.record(20, at, h12=id_, f14=4.5, f18=3, f22=3)
        self.store.execute("INSERT INTO bolus_events VALUES (?,?,'Completed',3,?,?,3,0,1.5,100,40,110,10,0)", (seq, wall(at), carbs, options))
        return seq

    def extended(self, id_, at, now, later, minutes, runs=False):
        """An extended bolus with a later part of an hour, [minutes] of it given, as the store should have it."""
        given = later * minutes / 60
        seq = self.record(20, at, h12=id_, f18=now, f22=now) if now else None
        start = self.record(59, at, h10=id_, f18=later)
        for minute in range(0, minutes + 1, 5):
            done = minute == minutes and not runs
            if done:
                self.record(21, at + 60 * minute, h12=id_, f18=given, f22=later)
            self.record(280, at + 60 * minute, h10=id_, b12=0 if done else 1, h16=int(now * 1000), h18=int(later * 1000), h24=round((now + later * minute / 60) * 1000))
        self.store.execute("INSERT INTO bolus_events VALUES (?,?,?,?,NULL,1,3,0,1.5,40,40,110,10,1)", (seq or start, wall(at), None if runs else "Completed", now + given))
        return seq or start

    def request(self, id_, kind, at, outcome, pump_bolus="", delivered=""):
        self.requests.append("\t".join(["3", id_, kind, str(epoch(at)), outcome, "300", "12", "", pump_bolus, "true", delivered, "false", "", "false"]))

    def lines(self, name, lines):
        with open(self.path(name), "w") as f:
            f.writelines(line + "\n" for line in lines)

    def prefs(self, name, **values):
        with open(self.path(name), "w") as f:
            f.write("<map>" + "".join(f'<string name="{k}">{v}</string>' for k, v in values.items()) + "</map>")

    def check(self, known=None):
        """Runs the script on this copy: its exit status and what it printed, by kind. `known`: instead of KNOWN."""
        self.lines(check_records.REQUESTS, self.requests)
        for db in (self.history, self.store, self.glucose):
            db.commit()
        out, err = io.StringIO(), io.StringIO()
        swap = mock.patch.object(check_records, "KNOWN", check_records.KNOWN if known is None else known)
        with swap, contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            status = check_records.main([self.folder, "--last-run", self.path("last.json")])
        self.said = out.getvalue() + err.getvalue()
        return status

    def line(self, kind):
        return next(l for l in self.said.splitlines() if l.startswith(kind + "  "))


class CheckRecords(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.phone = Phone(folder.name)
        self.addCleanup(lambda: [db.close() for db in (self.phone.history, self.phone.store, self.phone.glucose)])

    def assertGap(self, kind, issue=None):
        """The gap fails the check; one with an issue does not while it is in KNOWN, and its number is printed."""
        self.assertEqual(self.phone.check(known={}), 1, self.phone.said)
        self.assertIn("NEW GAP", self.phone.line(kind))
        self.assertIn(f"NEW GAP in: {kind}.", self.phone.said)
        if issue:
            self.assertEqual(self.phone.check(known={kind: issue}), 0, self.phone.said)
            self.assertIn(f"known, #{issue}", self.phone.line(kind))

    def test_nothing_is_missing_where_all_reached(self):
        self.assertEqual(self.phone.check(known={}), 0, self.phone.said)
        for line in self.phone.said.splitlines()[1:-2]:
            there, reached = line[36:].split()[:2]
            self.assertEqual(there, reached, line)
            if not line.startswith(("extended", "app boluses", "app corrections")):  # the made-up phone has none
                self.assertNotEqual(there, "0", line)

    # The three gaps that came to light by accident.

    def test_170_a_bolus_that_lost_its_carbs(self):
        self.phone.store.execute("UPDATE bolus_events SET carbs = NULL, bolus_options = NULL, food_insulin = NULL WHERE carbs = 40")
        self.assertEqual(self.phone.check(), 1, self.phone.said)
        self.assertIn("NEW GAP", self.phone.line("boluses with their carbs"))

    def test_318_carbs_from_the_watch_that_are_not_in_the_carb_log(self):
        self.phone.store.execute("DELETE FROM carb_entries")
        self.assertGap("carbs from the watch")

    def app_meal_without_its_carb_ratio(self, at):
        seq = self.phone.bolus(3, at, 25, options=4)
        self.phone.store.execute("UPDATE bolus_events SET carb_ratio = NULL WHERE seq_num = ?", (seq,))

    def test_323_an_app_meal_without_its_carb_ratio(self):
        self.app_meal_without_its_carb_ratio(START + 3000)
        self.assertEqual(self.phone.check(), 1, self.phone.said)
        self.assertIn("NEW GAP", self.phone.line("app boluses with their settings"))
        self.assertNotIn("NEW GAP", self.phone.line("pump boluses with their settings"))

    def test_an_app_meal_whose_settings_are_not_certain_is_no_gap(self):
        a_change = "UPDATE profile_settings SET segments_json = 'changed' WHERE captured_at = (SELECT max(captured_at) FROM profile_settings)"
        no_capture_before = "DELETE FROM profile_settings WHERE captured_at = (SELECT min(captured_at) FROM profile_settings)"
        captured_while_it_ran = f"INSERT INTO profile_settings VALUES ('{wall(START + 2990)}', 1, 1, 'changed')"
        for at, *spoils in ((START + 5100,), (START + 3000, no_capture_before), (START + 3000, a_change), (START + 3000, a_change, captured_while_it_ran)):
            with self.subTest(at=at, spoils=spoils), tempfile.TemporaryDirectory() as folder:
                self.phone = Phone(folder)
                self.app_meal_without_its_carb_ratio(at)
                for spoil in spoils:
                    self.phone.store.execute(spoil)
                self.phone.check()
                self.assertNotIn("NEW GAP", self.phone.line("app boluses with their settings"))

    # The pump records its own, so none of that holds for them.
    def test_a_pump_meal_without_its_carb_ratio_is_a_new_gap(self):
        self.phone.store.execute("UPDATE bolus_events SET carb_ratio = NULL WHERE carbs = 40")
        self.assertEqual(self.phone.check(), 1, self.phone.said)

    def test_324_an_extended_bolus_without_its_later_part(self):
        seqs = [self.phone.extended(11, START + 600, 2, 3, 60), self.phone.extended(12, START + 1500, 0, 2, 30), self.phone.extended(13, START + 3000, 1, 1, 20, runs=True)]
        self.assertEqual(self.phone.check(), 0, self.phone.said)
        self.assertEqual(["3", "3"], self.phone.line("extended boluses, whole").split()[3:5])
        self.phone.store.execute("UPDATE bolus_events SET extended = 0, insulin = 2 WHERE seq_num = ?", seqs[:1])
        self.assertEqual(self.phone.check(), 1, self.phone.said)
        for kind in ("boluses", "extended boluses, whole"):
            self.assertIn("NEW GAP", self.phone.line(kind))

    def test_every_other_gap(self):
        for kind, issue, spoil in (
            ("boluses", None, "DELETE FROM bolus_events WHERE carbs = 40"),
            ("boluses", None, "UPDATE bolus_events SET insulin = 2 WHERE carbs = 40"),
            ("boluses", None, "UPDATE bolus_events SET t = datetime(t, '+1 hour') WHERE carbs = 40"),
            ("boluses with their on board", None, "UPDATE bolus_events SET pump_iob = 0 WHERE carbs = 40"),
            ("programmed basal rates", None, "UPDATE basal_events SET profile_basal_rate = NULL WHERE seq_num = 1001"),
            ("settings that name a real profile", None, "UPDATE profile_settings SET active_idp = 2562"),
            ("basal", None, "DELETE FROM basal_events WHERE seq_num = 1001"),
            ("site changes, suspends, modes", None, "DELETE FROM pump_events"),
            ("glucose from the pump", None, "UPDATE cgm_readings SET bg = 99 WHERE bg = 105"),
            ("glucose kept once", None, "INSERT INTO cgm_readings SELECT datetime(t, '+70 seconds'), bg FROM cgm_readings WHERE bg = 105"),
        ):
            with self.subTest(kind=kind, spoil=spoil), tempfile.TemporaryDirectory() as folder:
                self.phone = Phone(folder)
                self.phone.store.execute(spoil)
                self.assertGap(kind, issue)

    def test_a_basal_record_with_no_programmed_rate_is_stored_with_none(self):
        at = START + 3010
        seq = self.phone.record(279, at, h14=0, h16=0xFFFF)
        self.phone.store.execute("INSERT INTO basal_events VALUES (?,?,0,NULL)", (seq, wall(at)))
        self.assertEqual(self.phone.check(known={}), 0, self.phone.said)
        self.phone.store.execute("UPDATE basal_events SET profile_basal_rate = 65.535 WHERE seq_num = ?", (seq,))
        self.assertGap("programmed basal rates")

    def test_app_boluses_overview_cannot_file(self):
        self.phone.bolus(3, START + 3000, 25, options=4)
        self.phone.check()
        self.assertNotIn("NEW GAP", self.phone.line("boluses Overview can file"))
        self.phone.bolus(4, START + 3500, 25, options=7)
        self.assertGap("boluses Overview can file")

    def test_a_bolus_the_app_sent_that_is_not_in_the_pumps_history(self):
        self.phone.request("sent-2", "BOLUS", START + 2500, "SENT", "77")
        self.assertGap("boluses the app sent")

    def test_a_bolus_just_sent_is_waiting(self):
        self.phone.request("sent-2", "BOLUS", START + 5400, "SENT", "77")
        self.assertEqual(self.phone.check(), 0, self.phone.said)
        self.assertIn("1 waiting", self.phone.line("boluses the app sent"))
        self.phone.record(12, START + 5400 + 1900)
        self.assertEqual(self.phone.check(), 1, self.phone.said)
        self.assertIn("NEW GAP", self.phone.line("boluses the app sent"))

    def test_history_that_stops_while_the_pump_is_there(self):
        # The first reading after an absence can come before the first record; half an hour of them cannot.
        for arrived, status in ((START + 9000, 0), (START + 9000 + 1900, 1)):
            self.phone.glucose.execute("INSERT INTO readings (time_ms, arrived_ms, source) VALUES (?,?,'PUMP')", (epoch(START + 300) * 1000, epoch(arrived) * 1000))
            self.phone.prefs(check_records.GLUCOSE_MARK, glucoseMark=20)
            self.assertEqual(self.phone.check(), status, self.phone.said)
        self.assertIn("NEW GAP: the pump is there", self.phone.line("history arriving and handed over"))

    def test_phone_glucose_the_sync_has_not_taken(self):
        for arrived, status in ((START + 5200, 0), (START + 5200 + 1900, 1)):
            self.phone.glucose.execute("INSERT INTO readings (time_ms, arrived_ms, source) VALUES (?,?,'SHARE')", (epoch(arrived) * 1000 + 1,) * 2)
            self.assertEqual(self.phone.check(), status, self.phone.said)

    def test_a_suggestion_with_no_request(self):
        self.phone.requests[0] = self.phone.requests[0].replace("sent-1", "sent-9")
        self.assertEqual(self.phone.check(), 1, self.phone.said)
        self.assertIn("NEW GAP in: suggestions delivered, pre-boluses.", self.phone.said)

    def test_a_reading_the_pumps_history_replaced_is_waiting(self):
        self.phone.glucose.execute("INSERT INTO readings (time_ms, arrived_ms, source) VALUES (?,?,'PUMP')", (epoch(START) * 1000, epoch(START) * 1000))
        self.assertEqual(self.phone.check(), 0, self.phone.said)
        self.assertIn("1 waiting", self.phone.line("glucose from the phone"))

    def test_a_canceled_bolus_counts_when_the_pump_had_it(self):
        self.phone.request("sent-2", "BOLUS", START + 1500, "CANCELED", "77")
        self.assertEqual(self.phone.check(known={}), 0, self.phone.said)
        self.phone.request("sent-3", "BOLUS", START + 1500, "CANCELED", "78", delivered="500")
        self.assertGap("boluses the app sent")

    def test_a_bolus_the_pump_refused_is_no_gap(self):
        self.phone.request("sent-2", "BOLUS", START + 1500, "NOT_SENT", "77")
        self.assertEqual(self.phone.check(known={}), 0, self.phone.said)

    def test_330_an_app_correction_that_is_not_marked_as_one(self):
        self.phone.bolus(3, START + 3000, 0, options=4)
        self.phone.check(known={})
        self.assertIn("NEW GAP", self.phone.line("app corrections marked as one"))
        self.phone.request("pre-1", "BOLUS", START + 2990, "SENT", "3")
        self.phone.lines(check_records.PRE_BOLUSES, [json.dumps({"kind": "start", "id": "pre-1", "t": 1})])
        self.phone.check(known={})
        self.assertNotIn("NEW GAP", self.phone.line("app corrections marked as one"))
        self.phone.lines(check_records.PRE_BOLUSES, [])
        self.phone.lines(check_records.SUGGESTIONS, [json.dumps({"what": "panel", "bolusId": "pre-1", "offered": 0, "typed": 300})])
        self.phone.check(known={})
        self.assertNotIn("NEW GAP", self.phone.line("app corrections marked as one"))
        for below, gap in ((300, False), (299, True)):  # what of a suggestion went below target after a pre-bolus
            self.phone.lines(check_records.SUGGESTIONS, [json.dumps({"kind": "delivered", "bolusId": "pre-1", "hundredths": 300, "belowTarget": below})])
            self.phone.check(known={})
            self.assertEqual("NEW GAP" in self.phone.line("app corrections marked as one"), gap)

    def test_a_hole_in_the_pumps_history(self):
        self.phone.history.execute("DELETE FROM pumpdata_historylog WHERE typeId = 12")
        self.assertEqual(self.phone.check(known={}), 1, self.phone.said)
        self.assertIn("NEW GAP", self.phone.line("pump records with no hole"))

    def test_a_hole_that_is_being_filled_is_waiting(self):
        self.phone.seq += 3
        self.phone.record(12, START + 5300)
        self.phone.request("sent-2", "BOLUS", START + 1500, "SENT", "77")
        self.assertEqual(self.phone.check(), 0, self.phone.said)
        self.assertIn("3 waiting", self.phone.line("pump records with no hole"))
        self.assertIn("1 waiting", self.phone.line("boluses the app sent"))

    def test_records_read_far_back_are_no_hole(self):
        self.phone.history.execute("INSERT INTO pumpdata_historylog VALUES (5, 7, 12, ?, 1, 1)", (cargo(),))
        self.assertEqual(self.phone.check(), 0, self.phone.said)

    def test_a_record_after_the_last_sync_is_waiting_until_the_sync_is_stuck(self):
        self.phone.record(279, START + 6100, h14=800, h16=900)
        self.assertEqual(self.phone.check(), 0, self.phone.said)
        self.assertIn("1 waiting", self.phone.line("basal"))
        self.phone.record(279, START + 6100 + 1900, h14=800, h16=900)
        self.assertEqual(self.phone.check(), 1, self.phone.said)
        self.assertIn("NEW GAP: the sync has stopped", self.phone.line("history arriving and handed over"))

    def test_a_pump_that_was_away_is_no_gap(self):
        self.phone.record(279, START + 20000, h14=800, h16=900)
        self.assertEqual(self.phone.check(known={}), 0, self.phone.said)

    def test_a_settings_change_waits_until_the_pump_has_been_there(self):
        self.phone.record(68, START + 5500)
        self.assertEqual(self.phone.check(), 0, self.phone.said)
        self.assertIn("1 waiting", self.phone.line("settings changes"))
        self.phone.record(12, START + 5500 + 1900)
        self.assertEqual(self.phone.check(), 1, self.phone.said)
        self.assertIn("NEW GAP", self.phone.line("settings changes"))

    def test_the_hours_a_clock_change_skips_and_repeats(self):
        # The phone's offset goes from -1 h to 0 or -2 h between two measurements; the app may store a time either way.
        moment = epoch(START + 700)
        for after, stored in ((0, 3600), (-7200, 0)):
            with self.subTest(after=after), tempfile.TemporaryDirectory() as folder:
                self.phone = Phone(folder)
                self.phone.prefs(check_records.PREFS, pumpAddedThroughMs=epoch(START + 6000) * 1000, settingsChangeSeq=10**9,
                                 pumpClock=f"1;{START - 100}:{BEHIND}||0:{moment}:{OFFSET};{moment + 300}:9999999999:{after}|Etc/GMT+1")
                lo = str(datetime(1970, 1, 1) + timedelta(seconds=moment + min(OFFSET, after)))
                hi = str(datetime(1970, 1, 1) + timedelta(seconds=moment + max(OFFSET, after)))
                for table in ("bolus_events", "basal_events", "pump_events", "cgm_readings"):
                    self.phone.store.execute(f"UPDATE {table} SET t = datetime(t, '+{stored} seconds') WHERE t BETWEEN ? AND ?", (lo, hi))
                if after < OFFSET:  # the hour that comes twice has readings of both
                    self.phone.store.execute("INSERT INTO cgm_readings SELECT datetime(t, '+20 seconds'), bg + 50 FROM cgm_readings WHERE t BETWEEN ? AND ?", (lo, hi))
                    self.phone.store.execute("UPDATE cgm_readings SET bg = 77 WHERE bg = 101")
                # What the phone itself measured is told by its own offset.
                self.phone.requests = [r for r in self.phone.requests if "CARBS" not in r]
                self.phone.check(known={})
                for kind in ("boluses", "basal", "glucose from the pump", "glucose kept once"):
                    self.assertNotIn("NEW GAP", self.phone.line(kind), self.phone.said)

    def test_what_is_new_since_the_last_run(self):
        self.phone.check()
        self.phone.bolus(3, START + 5200, 25, options=0)
        self.phone.request("watch-2", "CARBS", START + 5300, "LOGGED")
        self.phone.check()
        self.assertIn("+1", self.phone.line("boluses"))
        self.assertIn("+1, 1 not reached; NEW GAP: watch-2", self.phone.line("carbs from the watch"))

    def test_watch_carbs_removed_on_day_are_no_gap(self):
        self.phone.check(known={})
        self.phone.store.execute("DELETE FROM carb_entries")
        self.assertEqual(self.phone.check(known={}), 0, self.phone.said)

    def test_watch_carbs_removed_on_day_before_any_run_are_no_gap(self):
        self.phone.store.execute("DELETE FROM carb_entries")
        self.phone.store.execute("CREATE TABLE watch_carbs (request)")
        self.assertGap("carbs from the watch")
        self.phone.store.execute("INSERT INTO watch_carbs VALUES ('watch-1')")
        self.assertEqual(self.phone.check(known={}), 0, self.phone.said)

    def test_fewer_than_at_the_last_run_is_a_gap(self):
        self.phone.check()
        self.phone.store.execute("DELETE FROM bolus_events WHERE carbs = 40")
        self.phone.history.execute("UPDATE pumpdata_historylog SET typeId = 0 WHERE typeId = 20 AND seqId = (SELECT max(seqId) FROM pumpdata_historylog WHERE typeId = 20)")
        for _ in range(2):  # and it says so until it is explained
            self.assertEqual(self.phone.check(), 1, self.phone.said)
            self.assertIn("fewer boluses than", self.phone.said)

    def test_a_copy_that_is_not_whole_is_not_checked(self):
        self.phone.check()
        os.remove(self.phone.path(check_records.GLUCOSE_MARK))
        self.assertEqual(self.phone.check(), 2)
        self.assertIn("NOT CHECKED", self.phone.said)

    def test_the_last_run_holds_no_dose_carbs_or_time(self):
        self.phone.store.execute("DELETE FROM carb_entries")
        self.phone.store.execute("UPDATE profile_settings SET active_idp = 2562, captured_at = '2015-05-05 10:00:00'")
        self.phone.check(known={"carbs from the watch": 1, "settings that name a real profile": 2})
        with open(self.phone.path("last.json")) as f:
            text = f.read()
        last = json.loads(text)
        self.assertEqual(last["kinds"]["carbs from the watch"], {"total": 1, "missing": ["watch-1"]})
        self.assertEqual(last["kinds"]["settings that name a real profile"], {"total": 1, "missing": ["0"]})
        self.assertNotIn(":0", text)
        self.assertNotIn("2015", text)

    def test_a_copy_off_the_phone(self):
        """The no-folder mode, with an adb that serves the made-up copy and takes only commands that read."""
        self.phone.check()
        asked = []

        def adb(*args):
            asked.append(args[3])
            path = self.phone.path(args[-1])
            if args[3] == "ls":
                return "\n".join(os.listdir(path)).encode()
            if args[3] == "stat":
                return b"1 1"
            with open(path, "rb") as f:
                return f.read()

        with mock.patch.object(check_records, "adb", adb), contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(check_records.main(["--last-run", self.phone.path("last.json")]), 0)
        self.assertEqual(set(asked), {"ls", "stat", "cat"})

    def refused_by_the_phone(self, answer):
        """The no-folder mode with an `adb` that answers every read the way `adb exec-out` passes on what
        `run-as` refuses: as ordinary output, with exit status 0."""
        folder = self.phone.path("bin")
        os.makedirs(folder, exist_ok=True)
        with open(os.path.join(folder, "adb"), "w") as f:
            f.write(f"#!/bin/sh\necho '{answer}'\n")
        os.chmod(f.name, 0o755)
        err = io.StringIO()
        with mock.patch.dict(os.environ, PATH=folder + ":/usr/bin:/bin"), contextlib.redirect_stderr(err):
            status = check_records.main(["--last-run", self.phone.path("last.json")])
        self.assertFalse(os.path.exists(self.phone.path("last.json")))
        return status, err.getvalue()

    def test_a_build_android_lets_nobody_read_is_told_apart(self):
        status, said = self.refused_by_the_phone("run-as: package not debuggable: com.harmonichq.android")
        self.assertEqual(status, 3, said)
        self.assertIn("NOT CHECKED: the app on the phone is not a debug build", said)

    def test_any_other_refusal_is_a_check_that_could_not_be_made(self):
        status, said = self.refused_by_the_phone("run-as: unknown package: com.harmonichq.android")
        self.assertEqual(status, 2, said)
        self.assertIn("unknown package", said)


if __name__ == "__main__":
    unittest.main()
