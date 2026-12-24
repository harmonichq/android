"""The copy that Python leaves before Kotlin writes the store (``harmonic_data/handover.py``). Everything here is made up."""

import contextlib
import os
import shutil
import sqlite3
from unittest import mock

from ciq_autotune.store import Store

from harmonic_data import handover
from test_harmonic_data import Folder, rows


def everything(path):
    tables = [name for (name,) in rows(path, "SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name")]
    return {name: rows(path, f"SELECT * FROM {name} ORDER BY 1, 2") if name not in ("lived_times", "watch_carbs") else rows(path, f"SELECT * FROM {name}")
            for name in tables}


def as_an_older_version_left_it(path):
    """The store without what later versions of the engine added, and with a pattern snoozed by its old name."""
    with contextlib.closing(sqlite3.connect(path)) as conn, conn:
        conn.execute("INSERT INTO guidance_preferences VALUES ('pattern:overnight_lows_without_iob', '2024-06-20 08:00:00', NULL, '383:1', '{}')")
        for column in ("isf", "target_bg", "carb_ratio"):
            conn.execute(f"ALTER TABLE bolus_events DROP COLUMN {column}")
        conn.execute("DROP TABLE recorded_data_revision")
        conn.execute("PRAGMA user_version = 392")


class HandOver(Folder):
    def setUp(self):
        super().setUp()
        self.store, self.copy = self.path("store.sqlite"), self.path("before-kotlin.sqlite")
        shutil.copyfile(os.environ["HARMONIC_TEST_STORE"], self.store)

    def test_the_copy_holds_every_row_also_one_only_in_the_journal(self):
        with Store.open(self.store) as open_still:
            with open_still.conn:
                open_still.conn.execute("INSERT INTO carb_entries VALUES (900, '2024-06-30 15:00:00', 20.0, 'exact', 'manual', NULL, '2024-06-30 15:00:00')")
            handover.hand_over(self.store, self.copy)
            self.assertGreater(os.path.getsize(self.store + "-wal"), 0)
        self.assertEqual([f for f in os.listdir(self.dir) if f.startswith("before")], ["before-kotlin.sqlite"])
        self.assertEqual(everything(self.copy), everything(self.store))
        self.assertEqual(rows(self.copy, "SELECT grams FROM carb_entries WHERE id = 900"), [(20.0,)])

    def test_an_older_store_is_brought_up_to_date_first(self):
        as_an_older_version_left_it(self.store)
        handover.hand_over(self.store, self.copy)
        for path in (self.store, self.copy):
            self.assertEqual(rows(path, "PRAGMA user_version"), [(393,)])
            self.assertEqual(rows(path, "PRAGMA application_id"), [(0,)])
            self.assertEqual(rows(path, "SELECT subject FROM guidance_preferences"), [("pattern:overnight_lows_no_iob",)])
            self.assertEqual(rows(path, "SELECT count(*) FROM recorded_data_revision"), [(1,)])
            self.assertIn("carb_ratio", [column[1] for column in rows(path, "PRAGMA table_info(bolus_events)")])

    def test_a_store_that_cannot_be_brought_up_to_date_is_not_handed_over(self):
        as_an_older_version_left_it(self.store)
        with mock.patch.object(Store, "migrate_pattern_subjects", side_effect=ValueError), self.assertLogs("ciq_autotune.api", "ERROR"), self.assertRaises(RuntimeError):
            handover.hand_over(self.store, self.copy)
        self.assertEqual([f for f in os.listdir(self.dir) if f.startswith("before")], [])

    def test_stopped_halfway_there_is_no_copy_and_the_next_time_makes_one(self):
        with mock.patch.object(handover.os, "replace", side_effect=OSError), self.assertRaises(OSError):
            handover.hand_over(self.store, self.copy)
        self.assertEqual([f for f in os.listdir(self.dir) if f.startswith("before")], [])
        handover.hand_over(self.store, self.copy)
        self.assertEqual(everything(self.copy), everything(self.store))

    def test_after_a_failure_nothing_has_the_store_open(self):
        def held():
            there = os.stat(self.store)
            found = 0
            for fd in map(int, os.listdir("/dev/fd")):
                with contextlib.suppress(OSError):
                    found += os.path.samestat(os.fstat(fd), there)
            return found

        with open(self.store, "wb") as file:
            file.write(b"X" * 100_000)
        kept = None  # as Java keeps it
        try:
            handover.hand_over(self.store, self.copy)
        except sqlite3.DatabaseError as failure:
            kept = failure
        self.assertIsNotNone(kept)
        self.assertEqual(held(), 0)

    def test_the_first_copy_stays(self):
        handover.hand_over(self.store, self.copy)
        before = everything(self.copy)
        with contextlib.closing(sqlite3.connect(self.store)) as conn, conn:
            conn.execute("DELETE FROM cgm_readings")
        handover.hand_over(self.store, self.copy)
        self.assertEqual(everything(self.copy), before)

    def test_a_damaged_store_leaves_no_copy(self):
        (page, size), = rows(self.store, "SELECT rootpage, page_size FROM sqlite_master, pragma_page_size WHERE name = 'bolus_events'")
        with open(self.store, "r+b") as file:
            file.seek((page - 1) * size)
            file.write(b"\xff" * size)
        with self.assertRaises((RuntimeError, sqlite3.DatabaseError)):
            handover.hand_over(self.store, self.copy)
        self.assertEqual([f for f in os.listdir(self.dir) if f.startswith("before")], [])
