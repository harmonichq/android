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

import before_kotlin
import made_up_history
from engine_alone import every_answer
from harmonic_data import answers, feed, kept, server, stopping
from test_harmonic_data import TZ, basal, settings_details

END = datetime(2025, 3, 20, 14, 0)
DAYS = 36


def day(back: int) -> str:
    """The date ``back`` days before the newest."""
    return (END - timedelta(days=back)).date().isoformat()


def load(text: str) -> dict:
    return json.loads(text)


def nothing_calculates():
    """The engine's function behind the basal analyses, refusing to run."""
    return mock.patch.object(answers, "analyze", side_effect=AssertionError("calculated"))


class MadeUp(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.folder = tempfile.mkdtemp()
        cls.addClassCleanup(shutil.rmtree, cls.folder)
        cls.whole = os.path.join(cls.folder, "whole.sqlite")
        made_up_history.write(cls.whole, DAYS, END)

    def setUp(self):
        self.dir = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.dir)
        self.path = os.path.join(self.dir, "harmonic.sqlite")
        shutil.copyfile(self.whole, self.path)

    def revision(self) -> int:
        with Store.open(self.path) as store:
            return store.input_data_revision()

    def calculate(self) -> None:
        answers.basal(self.path, 30)
        server.read(self.path)

    def are_current(self) -> tuple:
        """Whether the kept basal analysis and Insights are for the store as it is now."""
        return load(answers.basal(self.path, 30, saved=True))["current"], load(server.saved(self.path))["current"]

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
        self.assertTrue(any(before_kotlin.chart(self.path, day(n))["timeline"]["false_low_exclusion_spans"] for n in range(DAYS)))
        self.assert_same(self.engine, every_answer(self.path))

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
        before = every_answer(self.path)
        self.assertEqual((True, True), self.are_current())
        self.reading("2025-03-20 14:05:00")
        self.assertEqual((False, False), self.are_current())
        after, engine = every_answer(self.path), self.engine_alone(self.path)
        self.assert_same(engine, after)
        changed = {name for name in after if after[name] != before[name]}
        self.assertLessEqual({"basal 30", "insights"}, changed)

    def test_carbs_logged_today_count_once_a_reading_passes_them(self):
        with Store.open(self.path) as store:
            store.upsert_carb_entry(CarbEntry(t=END + timedelta(minutes=2), grams=40.0, certainty="exact", source="manual",
                                              created_at=END + timedelta(minutes=2)))
        self.calculate()
        self.assertEqual((True, True), self.are_current())
        self.reading("2025-03-20 14:05:00")
        self.assertEqual((False, False), self.are_current())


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

    def test_a_reading_today_calculates_neither_the_basal_analysis_nor_insights_again(self):
        self.calculate()
        self.reading("2025-03-20 14:05:00")
        self.assertEqual((True, True), self.are_current())
        with nothing_calculates():
            answers.basal(self.path, 30)

    def test_the_hourly_capture_of_unchanged_settings_calculates_nothing_again(self):
        feed.record_settings(self.path, TZ, settings_details(2, 45))
        self.calculate()
        feed.record_settings(self.path, TZ, settings_details(2, 45))
        self.assertEqual((True, True), self.are_current())
        feed.record_settings(self.path, TZ, settings_details(2, 40))
        self.assertEqual((False, False), self.are_current())

    def test_the_next_day_makes_the_basal_analysis_and_insights_older(self):
        self.calculate()
        self.reading("2025-03-21 00:05:00")
        self.assertEqual((False, False), self.are_current())

    def test_a_change_on_a_past_day_makes_them_older(self):
        def the_watchs():
            feed.log_watch_carbs(self.path, TZ, json.dumps([["w1", f"{day(10)} 15:00:00", 31, 0], ["w2", f"{day(4)} 09:00:00", 32, 0]]))

        def a_deleted_reading():
            with Store.open(self.path) as store:
                stored = store.conn.execute("SELECT t FROM cgm_readings WHERE t LIKE ?", (f"{day(10)} 12:%",)).fetchone()[0]
                # Only the phone's own readings are ever deleted.
                store.upsert_cgm([{"EventDateTime": stored, "Readings (CGM / BGM)": 120, "Description": feed.DEXCOM}])
            self.calculate()
            self.assertEqual(1, feed.forget_glucose(self.path, json.dumps([stored])))

        def one_the_phone_did_not_note():
            # As after a crash between the store's write and the kept file's.
            with Store.open(self.path) as store:
                store.upsert_cgm([{"EventDateTime": f"{day(10)} 12:01:00", "Readings (CGM / BGM)": 250.0, "Description": "EGV"}])

        for change in (lambda: feed.log_carbs(self.path, TZ, f"{day(10)} 15:00:00", 30.0), the_watchs, a_deleted_reading, one_the_phone_did_not_note):
            self.calculate()
            self.assertEqual((True, True), self.are_current())
            change()
            self.assertEqual((False, False), self.are_current())

    def test_a_follow_up_write_makes_insights_older_and_not_the_basal_analysis(self):
        self.calculate()
        with Store.open(self.path) as store:
            store.pin_focus("basal", "2025-03-20 08:00:00")
        self.assertEqual((True, False), self.are_current())

    def test_a_refused_snooze_makes_insights_older_so_it_draws_what_the_engine_suggests_now(self):
        server.read(self.path)
        self.assertRaises(server.Refused, server.snooze, self.path, "setting:basal_rate", "of another suggestion")
        self.assertFalse(load(server.saved(self.path))["current"])
        self.assertIsNotNone(load(server.saved(self.path))["answer"])

    def test_another_engine_calculates_everything_again_and_insights_shows_its_last_answer(self):
        answers.basal(self.path, 30)
        read = load(server.read(self.path))
        answers.new_engine(self.path)
        self.assertEqual({"answer": None, "current": False}, load(answers.basal(self.path, 30, saved=True)))
        self.assertEqual({"answer": read, "current": False}, load(server.saved(self.path)))


class Stopping(MadeUp):
    """Leaving the screen stops the calculation that is running, and it goes on afterwards."""

    def setUp(self):
        super().setUp()
        self.addCleanup(stopping.allow, True)

    def test_nothing_starts_off_screen_and_what_is_kept_is_still_read(self):
        basal = load(answers.basal(self.path, 30))
        stopping.allow(False)
        for calculate in (lambda: answers.basal(self.path, 14), lambda: server.read(self.path)):
            self.assertRaises(stopping.Stopped, calculate)
        self.assertEqual(basal, load(answers.basal(self.path, 30, saved=True)))
        stopping.allow(True)
        self.assertTrue(load(answers.basal(self.path, 14))["current"])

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
