"""Python's saved answers, which Kotlin's are held to, are still what Python gives; and what ``engine_answers`` cuts."""

import json
import math
import os
import sqlite3
import tempfile
import unittest
from contextlib import closing

import engine_answers
import saved_answers

SAVED = os.environ["HARMONIC_SAVED_ANSWERS"]


def differences(a, b, at=""):
    """Where the two differ, but for the last digits, in which this machine's Python can be an older one than the app's."""
    if isinstance(a, dict) and isinstance(b, dict):
        yield from (f"{at}.{k}" for k in a.keys() ^ b.keys())
        for k in a.keys() & b.keys():
            yield from differences(a[k], b[k], f"{at}.{k}")
    elif isinstance(a, list) and isinstance(b, list) and len(a) == len(b):
        for x, y in zip(a, b):
            yield from differences(x, y, f"{at}[]")
    elif isinstance(a, float) and isinstance(b, float):
        if not math.isclose(a, b, rel_tol=1e-9):
            yield at
    elif type(a) is not type(b) or a != b:
        yield at


class SavedAnswers(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        folder = tempfile.TemporaryDirectory()
        cls.addClassCleanup(folder.cleanup)
        cls.again = folder.name
        saved_answers.save(folder.name)

    def test_they_are_what_python_gives_now(self):
        for moment in saved_answers.MOMENTS:
            for file in saved_answers.FILES[moment]:
                with self.subTest(moment, file=file):
                    self.assertEqual([], sorted(set(differences(saved_answers.read(SAVED, moment, file), saved_answers.read(self.again, moment, file)))),
                                     "run ./gradlew :harmonic-data:saveAnswers")

    def test_a_cut_store_is_the_store_of_that_day(self):
        with tempfile.TemporaryDirectory() as at:
            whole, cut = os.path.join(at, "whole.sqlite"), os.path.join(at, "cut.sqlite")
            saved_answers.unzip(SAVED, "whole", whole)
            engine_answers.copy(whole, cut)
            engine_answers.cut(cut, "2026-12-05")
            with closing(sqlite3.connect(whole)) as was, closing(sqlite3.connect(cut)) as now:
                def rows(conn, table, where="1"):
                    return conn.execute(f"SELECT * FROM {table} WHERE {where} ORDER BY rowid").fetchall()
                for table, time in (("cgm_readings", "t"), ("bolus_events", "t"), ("basal_events", "t"), ("pump_events", "t"), ("profile_settings", "captured_at")):
                    self.assertEqual(rows(was, table, f"{time} < '2026-12-06 00:00:00'"), rows(now, table), table)
                    self.assertLess(len(rows(now, table)), len(rows(was, table)), table)
                self.assertEqual([], rows(now, "follow_up_records"))
                self.assertTrue(rows(now, "app_parts"))
                self.assertEqual([], rows(now, "app_parts", "seq_num NOT IN (SELECT seq_num FROM bolus_events)"))
                # The day ended at 00:00 at UTC-8.
                self.assertEqual([], rows(now, "lived_records", "moment >= strftime('%s', '2026-12-06 08:00:00') + 0"))

    def test_the_database_asked_about_is_left_as_it_is(self):
        with tempfile.TemporaryDirectory() as at:
            asked = os.path.join(at, "asked.sqlite")
            saved_answers.unzip(SAVED, "2026-11-04", asked)
            with closing(sqlite3.connect(asked)) as conn:
                conn.execute("PRAGMA journal_mode = WAL")  # as the app's own is
            with open(asked, "rb") as f:
                before = f.read()
            engine_answers.main(asked, os.path.join(at, "out"), "2026-11-03", "1")
            with open(asked, "rb") as f:
                self.assertEqual(before, f.read())
            self.assertEqual(["asked.sqlite", "out"], sorted(os.listdir(at)))
            with open(os.path.join(at, "out", "answers.json")) as f:
                self.assertIn("day 2026-11-03", json.load(f)["answers"])

    def test_a_day_the_store_does_not_have_is_refused(self):
        with tempfile.TemporaryDirectory() as at:
            asked = os.path.join(at, "asked.sqlite")
            saved_answers.unzip(SAVED, "2026-11-04", asked)
            with self.assertRaises(SystemExit):
                engine_answers.main(asked, os.path.join(at, "out"), "2026-11-03", "2026-11-03,2026-11-04")


if __name__ == "__main__":
    unittest.main()
