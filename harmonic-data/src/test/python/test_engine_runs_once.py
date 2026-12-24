"""When the engine calculates, and that what is kept is what it would say (#152).

Run with test_harmonic_data.py, by Gradle (`:harmonic-data:testPython`). Every row is made up.
"""

import json
import os
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from datetime import datetime, timedelta
from unittest import mock

from ciq_autotune.events import CarbEntry
from ciq_autotune.store import Store

import made_up_history
from engine_alone import every_answer
from harmonic_data import answers, feed, kept, server, stopping
from test_harmonic_data import TZ, basal, settings_details

END = datetime(2025, 3, 20, 14, 0)
DAYS = 36
TABLES = ("cgm_readings", "basal_events", "bolus_events", "carb_entries", "profile_settings", "prompt_responses")


def day(back: int) -> str:
    """The date ``back`` days before the newest."""
    return (END - timedelta(days=back)).date().isoformat()


def load(text: str) -> dict:
    return json.loads(text)


def nothing_calculates():
    """The engine's functions behind a day, a month, the basal analyses and Insights, refusing to run."""
    refuse = AssertionError("calculated")
    return mock.patch.multiple(answers, timeline=mock.Mock(side_effect=refuse), analyze=mock.Mock(side_effect=refuse),
                               build_day_navigator=mock.Mock(side_effect=refuse), build_model_view=mock.Mock(side_effect=refuse))


def fill(path: str) -> None:
    filling = answers.Fill(path)
    try:
        while filling.step():
            pass
    finally:
        filling.close()


class MadeUp(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.folder = tempfile.mkdtemp()
        cls.addClassCleanup(shutil.rmtree, cls.folder)
        cls.whole = os.path.join(cls.folder, "whole.sqlite")
        made_up_history.write(cls.whole, DAYS, END)
        cls.filled = os.path.join(cls.folder, "filled.sqlite")
        shutil.copyfile(cls.whole, cls.filled)
        fill(cls.filled)

    def setUp(self):
        self.dir = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.dir)
        self.path = os.path.join(self.dir, "harmonic.sqlite")
        shutil.copyfile(self.whole, self.path)

    def fill(self) -> None:
        """The store with every finished day worked out, as ``fill`` leaves it."""
        for suffix in ("", kept.SUFFIX):
            shutil.copyfile(self.filled + suffix, self.path + suffix)

    def revision(self) -> int:
        with Store.open(self.path) as store:
            return store.input_data_revision()

    def is_current(self, *names) -> list:
        """Which of the kept answers named are for the store as it is now."""
        read = {"basal": lambda: answers.basal(self.path, 30, saved=True), "insights": lambda: server.saved(self.path)}
        return [n for n in names if load(read[n]() if n in read else answers.day(self.path, n, saved=True))["current"]]

    def reading(self, wall: str, mgdl=120) -> int:
        return feed.record_glucose(self.path, TZ, json.dumps([{"t": wall, "mgdl": mgdl}]))


class SameAnswers(MadeUp):
    """The phone's answers are the engine's own."""

    @classmethod
    def setUpClass(cls):
        super().setUpClass()
        cls.engine = cls.engine_alone(cls.whole)

    @classmethod
    def engine_alone(cls, store: str) -> dict:
        copy, out = os.path.join(cls.folder, "alone.sqlite"), os.path.join(cls.folder, "alone.json")
        shutil.copyfile(store, copy)
        subprocess.run([sys.executable, "-m", "engine_alone", copy, out], check=True)
        with open(out) as f:
            return json.load(f)

    def assert_same(self, engine: dict, phone: dict):
        self.assertEqual(engine.keys(), phone.keys())
        self.assertEqual([], [name for name in engine if engine[name] != phone[name]])

    def test_every_answer_is_what_the_engine_says_on_its_own(self):
        self.fill()
        phone = every_answer(self.path)
        self.assertTrue(any(phone[f"day {day(n)}"]["findings"] for n in range(DAYS)))
        self.assertTrue(any(phone[f"day {day(n)}"]["timeline"]["false_low_exclusion_spans"] for n in range(DAYS)))
        self.assert_same(self.engine, phone)

    def test_an_answer_and_past_carbs_count_once_the_readings_pass_them(self):
        # Given at 14:03, after the newest reading (14:00): the engine leaves them out until the next.
        given = END + timedelta(minutes=3)
        with Store.open(self.path) as store:
            answered = {r["anchor_t"] for r in store.prompt_responses()}
            for back in range(1, 15):
                night = f"{day(back)} 02:00"
                low = store.conn.execute("SELECT t FROM cgm_readings WHERE t LIKE ? AND bg < 60", (night + "%",)).fetchone()
                if low and not any(a.startswith(night) for a in answered):
                    store.record_prompt_response(detector="low", anchor_t=datetime.fromisoformat(low[0]), answer="no", answered_at=given)
                store.upsert_carb_entry(CarbEntry(t=datetime.fromisoformat(f"{day(back)} 03:00:00"), grams=40.0,
                                               certainty="estimate", source="manual", created_at=given))
        fill(self.path)
        before = every_answer(self.path)
        self.assertEqual(["basal", "insights"], self.is_current("basal", "insights"))
        self.reading("2025-03-20 14:05:00")
        self.assertEqual([], self.is_current("basal", "insights"))
        fill(self.path)
        after, engine = every_answer(self.path), self.engine_alone(self.path)
        self.assert_same(engine, after)
        changed = {name for name in after if after[name] != before[name]}
        self.assertTrue(changed & {f"day {day(n)}" for n in range(1, 15)}, "no answer changed a finished day")
        self.assertLessEqual({"basal 30", "insights"}, changed)

    def test_carbs_logged_today_count_once_a_reading_passes_them(self):
        self.fill()
        with Store.open(self.path) as store:
            store.upsert_carb_entry(CarbEntry(t=END + timedelta(minutes=2), grams=40.0, certainty="exact", source="manual",
                                              created_at=END + timedelta(minutes=2)))
        fill(self.path)
        every_answer(self.path)
        self.assertEqual(["basal", "insights"], self.is_current("basal", "insights"))
        self.reading("2025-03-20 14:05:00")
        self.assertEqual([], self.is_current("basal", "insights"))

    def test_a_day_kept_as_the_history_grew_is_what_the_engine_says_at_the_end(self):
        # The store as it was three days ago is filled, then the rest arrives half a day at a time.
        with Store.open(self.whole) as store:
            rest = {table: ([c[1] for c in store.conn.execute(f"PRAGMA table_info({table})")],
                            [tuple(r) for r in store.conn.execute(f"SELECT * FROM {table}")]) for table in TABLES}
        times = {"profile_settings": "captured_at", "prompt_responses": "anchor_t"}

        def rows(table, start, end):
            columns, found = rest[table]
            at = columns.index(times.get(table, "t"))
            return columns, [r for r in found if start <= r[at] < end]

        def text(t):
            return t.strftime("%Y-%m-%d %H:%M:%S")

        now = END - timedelta(days=3)
        with Store.open(self.path) as store:
            for table in TABLES:
                store.conn.execute(f"DELETE FROM {table} WHERE {times.get(table, 't')} >= ?", (text(now),))
            store.conn.commit()
        fill(self.path)
        # The engine's findings reach back 30 days from the newest reading. On the one date they start
        # inside, it finds part of the day's; the phone keeps what it found in the whole day before.
        edge = f"day {day(30)}"
        whole_edge = load(answers.day(self.path, day(30), saved=True))
        while now <= END:
            later = now + timedelta(hours=12)
            with feed._feeding(self.path) as store:
                for table in TABLES:
                    columns, new = rows(table, text(now), text(later))
                    store._upsert(table, columns, columns[:1] if table != "profile_settings" else ["captured_at", "idp"], new)
            fill(self.path)
            now = later
        with nothing_calculates():
            grown = {f"day {day(n)}": load(answers.day(self.path, day(n)))["answer"] for n in range(1, DAYS)}
        self.assertEqual({"answer": grown.pop(edge), "current": True}, whole_edge)
        self.assert_same({name: self.engine[name] for name in grown}, grown)


class Once(MadeUp):
    """What a write makes the engine work out again."""

    def test_a_sync_that_brings_nothing_new_writes_nothing(self):
        history = json.dumps([basal(9_000_001, "2025-03-20 14:05:00", 700), basal(9_000_002, "2025-03-20 14:10:00", 800)])
        self.assertEqual(2, load(feed.record_pump_history(self.path, TZ, history))["basal"])
        self.assertEqual(1, self.reading("2025-03-20 14:12:00"))
        before = self.revision()
        self.assertEqual(0, sum(load(feed.record_pump_history(self.path, TZ, history)).values()))
        self.assertEqual(0, self.reading("2025-03-20 14:12:00"))
        self.assertEqual(before, self.revision())
        # A row that reads differently now is a write.
        changed = json.dumps([basal(9_000_002, "2025-03-20 14:10:00", 900)])
        self.assertEqual(1, load(feed.record_pump_history(self.path, TZ, changed))["basal"])
        self.assertNotEqual(before, self.revision())

    def test_a_reading_today_calculates_no_finished_day_basal_analysis_or_insights_again(self):
        self.fill()
        answers.basal(self.path, 30)
        server.read(self.path)
        self.reading("2025-03-20 14:05:00")
        everything = ("basal", "insights", *(day(n) for n in range(1, DAYS)))
        self.assertEqual(list(everything), self.is_current(*everything))
        with nothing_calculates():
            fill(self.path)
            for n in range(1, DAYS):
                answers.day(self.path, day(n))
            answers.navigator(self.path, day(DAYS - 1)[:7])
            answers.basal(self.path, 30)

    def test_the_hourly_capture_of_unchanged_settings_calculates_nothing_again(self):
        feed.record_settings(self.path, TZ, settings_details(2, 45))
        answers.basal(self.path, 30)
        server.read(self.path)
        answers.day(self.path, day(5))
        feed.record_settings(self.path, TZ, settings_details(2, 45))
        self.assertEqual(["basal", "insights", day(5)], self.is_current("basal", "insights", day(5)))
        # A setting changed today is news for the analyses, not for a day before it.
        feed.record_settings(self.path, TZ, settings_details(2, 40))
        self.assertEqual([day(5)], self.is_current("basal", "insights", day(5)))

    def test_the_next_day_makes_the_basal_analysis_and_insights_older(self):
        answers.basal(self.path, 30)
        server.read(self.path)
        self.reading("2025-03-21 00:05:00")
        self.assertEqual([], self.is_current("basal", "insights"))

    def test_a_day_worked_out_while_the_engines_30_days_start_inside_it_is_worked_out_again(self):
        self.fill()
        self.assertEqual([day(30), day(29)], self.is_current(day(30), day(29)))
        self.reading("2025-03-21 14:00:00")
        self.assertEqual([day(29)], self.is_current(day(30), day(29)))

    def test_a_change_on_a_past_day_calculates_the_days_near_it_again(self):
        self.fill()
        answers.basal(self.path, 30)
        server.read(self.path)
        feed.log_carbs(self.path, TZ, f"{day(10)} 15:00:00", 30.0)
        self.assertEqual([day(3), day(17)], self.is_current("basal", "insights", day(3), day(10), day(17)))
        fill(self.path)
        with nothing_calculates():
            entries = load(answers.day(self.path, day(10)))["answer"]["carb_entries"]
        self.assertIn(30.0, [e["grams"] for e in entries])

    def test_the_watchs_carbs_from_before_count_on_the_finished_days_they_were_eaten(self):
        self.fill()
        answers.basal(self.path, 30)
        server.read(self.path)
        feed.log_watch_carbs(self.path, TZ, json.dumps([["w1", f"{day(10)} 15:00:00", 31, 0], ["w2", f"{day(4)} 09:00:00", 32, 0]]))
        self.assertEqual([day(17)], self.is_current("basal", "insights", day(4), day(10), day(17)))
        fill(self.path)
        for back, grams in ((10, 31.0), (4, 32.0)):
            with nothing_calculates():
                entries = load(answers.day(self.path, day(back)))["answer"]["carb_entries"]
            self.assertIn(grams, [e["grams"] for e in entries])

    def test_yesterday_reads_this_morning_three_hours_at_a_time_until_noon(self):
        self.reading("2025-03-21 02:00:00")
        yesterday = END.date().isoformat()
        answers.day(self.path, yesterday)
        for wall, current in (("02:59:00", True), ("03:05:00", False), ("05:55:00", True), ("06:00:00", False),
                              ("11:55:00", False), ("12:00:00", False), ("15:00:00", True), ("23:00:00", True)):
            self.reading(f"2025-03-21 {wall}")
            self.assertEqual([yesterday] if current else [], self.is_current(yesterday), wall)
            answers.day(self.path, yesterday)

    def test_a_deleted_reading_makes_the_days_near_it_older(self):
        with Store.open(self.path) as store:
            stored = store.conn.execute("SELECT t FROM cgm_readings WHERE t LIKE ?", (f"{day(10)} 12:%",)).fetchone()[0]
            # Only the phone's own readings are ever deleted.
            store.upsert_cgm([{"EventDateTime": stored, "Readings (CGM / BGM)": 120, "Description": feed.DEXCOM}])
        fill(self.path)
        self.assertEqual(1, feed.forget_glucose(self.path, json.dumps([stored])))
        self.assertEqual([day(3), day(17)], self.is_current(day(3), day(10), day(17)))

    def test_a_follow_up_write_makes_insights_older_and_no_day(self):
        self.fill()
        server.read(self.path)
        with Store.open(self.path) as store:
            store.pin_focus("basal", "2025-03-20 08:00:00")
        self.assertEqual([day(1), day(9)], self.is_current("insights", day(1), day(9)))

    def test_a_refused_snooze_makes_insights_older_so_it_draws_what_the_engine_suggests_now(self):
        server.read(self.path)
        self.assertRaises(server.Refused, server.snooze, self.path, "setting:basal_rate", "of another suggestion")
        self.assertEqual([], self.is_current("insights"))
        self.assertIsNotNone(load(server.saved(self.path))["answer"])

    def test_a_write_the_phone_did_not_note_is_still_found(self):
        # As after a crash between the store's write and the kept file's.
        self.fill()
        with Store.open(self.path) as store:
            store.upsert_cgm([{"EventDateTime": f"{day(10)} 12:01:00", "Readings (CGM / BGM)": 250.0, "Description": "EGV"}])
        self.assertEqual([day(20)], self.is_current(day(10), day(20)))

    def test_another_engine_calculates_everything_again_and_insights_shows_its_last_answer(self):
        self.fill()
        read = load(server.read(self.path))
        answers.new_engine(self.path)
        self.assertEqual({"answer": None, "current": False}, load(answers.day(self.path, day(5), saved=True)))
        self.assertEqual({"answer": read, "current": False}, load(server.saved(self.path)))


class Stopping(MadeUp):
    """Leaving the screen stops the calculation that is running, and it goes on afterwards."""

    def setUp(self):
        super().setUp()
        self.addCleanup(stopping.allow, True)

    def test_nothing_starts_off_screen_and_what_is_kept_is_still_read(self):
        kept_day = load(answers.day(self.path, day(5)))
        stopping.allow(False)
        for calculate in (lambda: answers.day(self.path, day(6)), lambda: answers.basal(self.path, 14),
                          lambda: answers.overview(self.path), lambda: answers.status(self.path),
                          answers.Fill(self.path).step, lambda: server.read(self.path)):
            self.assertRaises(stopping.Stopped, calculate)
        self.assertEqual(kept_day, load(answers.day(self.path, day(5), saved=True)))
        stopping.allow(True)
        self.assertTrue(load(answers.day(self.path, day(6)))["current"])

    def test_a_running_calculation_stops_within_a_second_and_saves_nothing(self):
        stopped = []

        def calculate():
            try:
                while True:
                    answers.basal(self.path, 90)
                    kept.forget(self.path)
            except stopping.Stopped:
                stopped.append(time.monotonic())

        running = threading.Thread(target=calculate)
        running.start()
        time.sleep(0.5)
        left = time.monotonic()
        stopping.allow(False)
        running.join(20)
        self.assertLess(stopped[0] - left, 1.0)
        self.assertEqual({"answer": None, "current": False}, load(answers.basal(self.path, 90, saved=True)))

    def test_leaving_just_as_a_calculation_starts_stops_it(self):
        starting, left, calculated = threading.Event(), threading.Event(), []
        run = stopping._Calculation.run

        def slow_to_start(calculation):
            starting.set()
            left.wait(10)
            run(calculation)

        def leave():
            starting.wait(10)
            stopping.allow(False)
            left.set()

        leaving = threading.Thread(target=leave)
        leaving.start()
        with mock.patch.object(stopping._Calculation, "run", slow_to_start):
            self.assertRaises(stopping.Stopped, stopping.stoppable, lambda: calculated.append(True))
        leaving.join()
        self.assertEqual([], calculated)

    def test_leaving_just_as_a_calculation_ends_never_holds_up_the_next(self):
        # Threads change places far more often than on the phone, to hit every moment of the end.
        self.addCleanup(sys.setswitchinterval, sys.getswitchinterval())
        sys.setswitchinterval(1e-6)
        rounds, ended = 20000, []

        def calculate():
            for i in range(rounds):
                try:
                    ended.append(stopping.stoppable(lambda: i) == i)
                except stopping.Stopped:
                    ended.append(None)

        running = threading.Thread(target=calculate, daemon=True)
        running.start()
        while running.is_alive() and len(ended) < rounds:
            stopping.allow(False)
            stopping.allow(True)
        running.join(20)
        self.assertEqual(rounds, len(ended))
        self.assertNotIn(False, ended)
        self.assertEqual("next", stopping.stoppable(lambda: "next"))

    def test_a_failure_in_a_calculation_reaches_who_asked(self):
        self.assertRaises(ZeroDivisionError, stopping.stoppable, lambda: 1 / 0)

    def test_the_processor_time_of_a_calculation_is_counted_though_it_has_a_thread_of_its_own(self):
        def work():
            until = time.thread_time() + 0.05
            while time.thread_time() < until:
                pass
        before = stopping.spent_ms()
        stopping.stoppable(work)
        stopping.stoppable(time.sleep, 0.05)
        self.assertTrue(50 <= stopping.spent_ms() - before < 90)

    def test_a_stopped_read_goes_on_from_the_part_it_was_in(self):
        parts = []
        call = server._call

        def noted(route, *args, **query):
            parts.append(route.__name__)
            return call(route, *args, **query)

        whole = load(server.read(self.path))
        os.remove(self.path + kept.SUFFIX)
        with mock.patch.object(server, "_call", noted):
            read = server.Read(self.path)
            try:
                read.open()
                self.assertIsNone(read.step())
                self.assertIsNone(read.step())
                first = list(parts)
                stopping.allow(False)
                self.assertRaises(stopping.Stopped, read.step)
                stopping.allow(True)
                read.open()
                while (answer := read.step()) is None:
                    pass
            finally:
                read.close()
        self.assertEqual(1, parts.count(first[0]))
        answer = load(answer)
        del whole["analysis_generation"], answer["analysis_generation"]
        self.assertEqual(whole, answer)
        self.assertTrue(load(server.saved(self.path))["current"])


if __name__ == "__main__":
    unittest.main()
