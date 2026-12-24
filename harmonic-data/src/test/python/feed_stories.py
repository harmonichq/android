"""What the app's Python writes for the pump's events, its settings, the phone's glucose, carbs, answers to Day's questions, decisions and watched changes, for
Kotlin's writer to be held to (``StoreWriterTest.kt``, docs/design/native-engine.md, pieces 19 and 20).

    python3 -m feed_stories <out dir>
    python3 -m feed_stories <Kotlin's store> <Python's store>

A story is a store as it was, then calls of ``harmonic_data.feed`` on it, each with the rows it took away and added. A
record of the pump is written once, in the story's ``records``, and each call has the numbers of those it was given.
They come from the feed's own tests, and from made-up days with a clock change in them, handed over with repeats, gaps, late
events and events out of order. ``stories.jsonl.gz`` has one a line. Three stories have their stores beside it too: ``new``, which begins with none, ``long``, which
begins with weeks of history, and ``decided``, which begins with the same weeks and has every decision.

Kotlin does not save what the app never reads of a decision or a watched change. ``Records`` takes that out of what Python saved after each
call, so Python itself goes on from records as Kotlin saves them, as the previous build of the app would.

The second form is for a store that Kotlin's writer left at the end of such a story: Python opens it, gives the same answers
as from its own and goes on writing to both, and every table stays the same.

Nothing in them is anyone's.
"""

import contextlib
import gzip
import inspect
import json
import math
import os
import random
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from unittest import mock

import before_kotlin
import test_harmonic_data as tests
from ciq_autotune import store as engine_store, watched_change
from harmonic_data import feed, server

WRITES = ("record_pump_history", "repair_boluses", "fill_boluses", "record_glucose", "record_settings", "forget_glucose",
          "log_carbs", "log_watch_carbs", "change_carbs", "take_out_carbs", "answer_prompt", "look", "done", "snooze", "restore", "end_trial")
DECISIONS = ("look", "done", "snooze", "restore", "end_trial")
SERVED = ("answer_prompt", "done", "snooze", "restore", "end_trial")
TESTS = (tests.DaysAsLived, tests.PumpHistory, tests.PumpSettings, tests.FilledSettings, tests.FoodAndCorrection, tests.WrongProfileNumbers)


def read(path) -> dict:
    """Every table: how it was made, its columns' names, and its rows in the order of their keys."""
    if not os.path.exists(path):
        return {}
    with contextlib.closing(sqlite3.connect(path)) as conn:
        found = {}
        for name, sql in conn.execute("SELECT name, sql FROM sqlite_master WHERE sql IS NOT NULL ORDER BY name").fetchall():
            rows = [] if sql.startswith("CREATE INDEX") or sql.startswith("CREATE UNIQUE") else [
                [v.hex() if isinstance(v, bytes) else v for v in row] for row in conn.execute(f"SELECT * FROM {name} ORDER BY 1, 2" if name != "lived_times" and name != "watch_carbs" else f"SELECT * FROM {name} ORDER BY 1")]
            found[name] = {"sql": sql, "rows": rows}
        return found


class Clock(datetime):
    """The time the engine takes as now."""

    at = datetime(2026, 12, 24, 19, 34, 56, 789000, tzinfo=timezone.utc)

    @classmethod
    def now(cls, tz=None):
        return cls.at.astimezone(tz)


def look(path, tz=None):
    """The engine's look at the watched changes, which the app runs where something was written since the last one."""
    with engine_store.Store.open(path) as store:
        if not watched_change.frontier_current(store):
            watched_change.reconcile_ingested_follow_up(store)


def without(reason):
    return {"version": "386:1", "state": "unavailable", "reason": reason}


class Records:
    """What Kotlin saves of the records that a call saved."""

    def __init__(self, was):
        self.records = {(kind, id): json.loads(text) for kind, id, text in was.get("follow_up_records", {"rows": []})["rows"]}

    def keep(self, path):
        with contextlib.closing(sqlite3.connect(path)) as conn, conn:
            (revision,) = conn.execute("SELECT revision FROM input_data_revision").fetchone()
            for kind, id, text in conn.execute("SELECT kind, id, record_json FROM follow_up_records").fetchall():
                was, now = self.records.get((kind, id)), json.loads(text)
                if was == now:
                    continue
                kept = (self.trial if kind == "trial" else self.plan)(was, now, revision)
                if kept is None:
                    conn.execute("DELETE FROM follow_up_records WHERE kind = ? AND id = ?", (kind, id))
                else:
                    conn.execute("UPDATE follow_up_records SET record_json = ? WHERE kind = ? AND id = ?", (json.dumps(kept), kind, id))
            conn.execute("DELETE FROM follow_up_requests")

    @staticmethod
    def trial(was, now, revision):
        kept = dict(was) if was else {
            **{k: now[k] for k in ("kind", "id", "version", "parameter", "slot", "block", "members", "changed_at", "before", "after", "first_observed_at")},
            "observed_context": without("not_recorded"), "comparison_context": Records.basis(now["comparison_context"], now["first_observed_at"], revision)}
        ending = now["ending"]
        if "kind" in ending and ending != (was or {}).get("ending"):
            made = ending["assessment"]
            kept["ending"] = {**{k: ending[k] for k in ("version", "state", "kind", "effective_at", "recorded_at")}, "assessment": {
                "version": "386:1", "state": "available", "periods": {"before": without("not_recorded"), "after": without("not_recorded")},
                "outcomes": [{"key": o["key"], "assessment": {"state": o["assessment"]["state"]}, "availability": without("not_recorded")} for o in made["outcomes"]],
                "comparison_context": without("not_recorded"), "assessment": "not_recorded", "limitations": [], "data_cutoff": made["data_cutoff"], "input_revision": revision}}
        return kept

    @staticmethod
    def basis(context, at, revision):
        if context["state"] != "available":
            return without(context["reason"])
        return {**{k: context[k] for k in ("version", "state", "policy", "isf_source")}, "captured_at": at, "input_revision": revision, "configuration": "not_recorded",
                "source_snapshot": {"captured_at": context["source_snapshot"]["captured_at"]}}

    @staticmethod
    def plan(was, now, _):
        receipt = now["reconciliation"]
        if receipt["state"] != "available":
            return was
        return {**(was or {k: now[k] for k in ("kind", "id", "version")}), "reconciliation": {
            **{k: receipt[k] for k in ("version", "state", "applied_at", "established_at", "on_pump")}, "observed_snapshot": {"captured_at": receipt["observed_snapshot"]["captured_at"]}}}


class Recorder:
    """Stands in for ``feed``'s writes, and writes down each call and what it left."""

    def __init__(self, out):
        self.out, self.open = out, {}
        self.untouched = set()  # stores that keep all that Python saves
        self.homes = {name: server if name in SERVED else sys.modules[__name__] if name == "look" else feed for name in WRITES}
        self.real = {name: getattr(home, name) for name, home in self.homes.items()}
        self.whole = self.parts()

    @staticmethod
    def parts():
        # A test that leaves out a part of the feed shows something else than what it writes.
        return feed.filled.fill, feed.filled.restore, feed.parts.fill, feed.parts.restore, feed.captures.repair, feed.lived.write, engine_store.Store._advance_revision

    def install(self):
        for name, home in self.homes.items():
            setattr(home, name, lambda path, *args, _name=name, **named: self.call(_name, path, args, named))

    def call(self, name, path, args, named):
        real = self.real[name]
        if path in self.untouched:
            with mock.patch.object(engine_store, "datetime", Clock):
                return real(path, *args, **named)
        stamped = feed.wall_clock_now
        if self.parts() != self.whole:
            self.end(path)
            return real(path, *args, **named)
        if os.path.exists(path):
            with engine_store.Store.open(path):  # which brings an older one up to date, as the app has done with every one it has
                pass
        was = read(path)
        given = inspect.signature(real).bind(path, *args, **named)
        given.apply_defaults()
        given = {k: v for k, v in given.arguments.items() if k != "store_path"}
        given = {k: json.loads(v) if k.endswith("_json") else v for k, v in given.items()}
        if isinstance(stamped, mock.Mock):
            given["now"] = stamped().isoformat()
            if any(row[0] >= given["now"].replace("T", " ") for row in was.get("profile_settings", {"rows": []})["rows"]):
                self.end(path)
                return real(path, *args, **named)
        else:
            given["now"] = Clock.at.astimezone(engine_store.ZoneInfo(Days.tz)).replace(tzinfo=None).isoformat()
        dates = []
        # The looks at the watched changes before and after a call are writes of their own. Kotlin does not link a change to the suggestion it came from.
        looks = contextlib.nullcontext() if name == "look" else mock.patch.object(watched_change, "reconcile_ingested_follow_up")
        with mock.patch.object(engine_store, "datetime", Clock), looks, mock.patch.object(watched_change, "_reconcile_plan"), mock.patch.object(watched_change, "_link_from_read"), \
                mock.patch.object(feed.kept, "changed", side_effect=lambda path, before, after, touched, _real=feed.kept.changed: (
                    dates.extend(touched), _real(path, before, after, touched))):
            result = real(path, *args, **named)
        if name in DECISIONS:
            Records(was).keep(path)
        left = read(path)
        story = self.open.get(path)
        if story is None or story["left"] != was:
            self.end(path)
            story = self.open[path] = {"before": self.changes({}, was), "steps": [], "records": {}}
        story["left"] = left
        if "records_json" in given:
            given["records_json"] = [story["records"].setdefault(json.dumps(r), len(story["records"])) for r in given["records_json"]]
        rows = sum(json.loads(result).values()) if name == "record_pump_history" else None if name in SERVED or name in DECISIONS else result
        story["steps"].append({"call": name, "given": given, "rows": rows, "dates": sorted(set(dates)),
                               "left": self.changes(was, left), "state": server.state(path)})
        return result

    @staticmethod
    def changes(was, left):
        """What is different in each table that changed: rows are compared as they are written, where 1 is not 1.0."""
        found = {}
        for name, table in left.items():
            before, after = ({json.dumps(row) for row in t["rows"]} for t in (was.get(name, {"rows": []}), table))
            if name not in was or before != after or was[name]["sql"] != table["sql"]:
                found[name] = {"sql": table["sql"], "gone": [json.loads(r) for r in sorted(before - after)], "new": [json.loads(r) for r in sorted(after - before)]}
        assert not was.keys() - left.keys()
        return found

    def end(self, path):
        story = self.open.pop(path, None)
        if story:
            del story["left"]
            story["records"] = [json.loads(r) for r in story["records"]]
            story["name"] = os.path.basename(path).split(".")[0]
            self.out.write(json.dumps(story) + "\n")

    def finish(self):
        for path in list(self.open):
            self.end(path)


# --- Made-up days -----------------------------------------------------------------------

HOUR = 3600
FIVE = 300


class Days:
    """Two days and a half of one phone and pump, whose clock goes back an hour ``back``: at first at the end of daylight saving in Denver.
    The pump's clock is ``slow`` seconds behind the phone's."""

    length = 60 * HOUR
    tz = "America/Denver"

    def __init__(self, rng, start=datetime(2026, 10, 31, 6, tzinfo=timezone.utc), seq=5000):
        self.rng, self.seq, self.sent = rng, seq, []
        self.start = int(start.timestamp())
        self.back = self.start + 26 * HOUR
        self.watch, self.asked = [], None
        self.slow = rng.choice((0, 0, 170, -40))
        self.events = []
        waiting = []
        bolus_id = rng.randrange(65000)
        for moment in range(self.start, self.start + self.length, FIVE):
            late = rng.random() < 0.05
            waiting.append(moment + rng.randrange(60))
            if not late:
                for at in waiting:  # those the sensor sent late come all at once
                    self.add(rng.choice(("LidCgmDataG7", "LidCgmDataGxb", "LidCgmDataFsl2")), moment + 70, glucoseValueStatusRaw=rng.choice((0,) * 12 + (1, 2)),
                             currentGlucoseDisplayValue=self.glucose(at) + rng.randrange(-3, 4), egvTimeStamp=0 if rng.random() < 0.03 else self.phone(at),
                             readingMoment=at, readingPumpTime=self.own(at))
                waiting = []
            if rng.random() < 0.95:
                self.add("LidBasalDelivery", moment + 120, commandedRateSourceRaw=rng.randrange(6), commandedRate=rng.choice((0, 700, 850, 1234, 65)),
                         profileBasalRate=rng.choice((700, 700, 850, 65535)))
            if rng.random() < 0.12:
                bolus_id += 1
                self.bolus(bolus_id, moment + 130)
            if rng.random() < 0.02:
                self.add(rng.choice(("LidCartridgeFilled", "LidCannulaFilled", "LidTubingFilled", "LidPumpingSuspended", "LidAlarmActivated")), moment + 200)
            if rng.random() < 0.02:
                self.add("LidAaUserModeChange", moment + 210, currentUserModeRaw=rng.randrange(4), previousUserModeRaw=0, exerciseTime=rng.choice((0, 45)))
            if rng.random() < 0.02:
                self.add("LidBgReadingTaken", moment + 220, bg=120, iob=round(rng.random() * 5, 3), isf=40, targetBg=110)

    @staticmethod
    def glucose(moment):
        return round(170 + 80 * math.sin(moment / 9000) + 40 * math.sin(moment / 5000))

    def offset(self, moment):
        return -6 * HOUR if moment < self.back else -7 * HOUR

    def phone(self, moment):
        return moment + self.offset(moment) - tests.EPOCH_2008

    def own(self, moment):
        return moment - 6 * HOUR - self.slow - tests.EPOCH_2008

    def wall(self, moment):
        return datetime.fromtimestamp(moment + self.offset(moment), timezone.utc).strftime("%Y-%m-%d %H:%M:%S")

    def add(self, name, moment, **fields):
        self.seq += 1
        self.events.append({"name": name, "seqNum": self.seq, "pumpTimeSec": self.phone(moment), "epochSec": moment, "ownTimeSec": self.own(moment), "moment": moment, **fields})

    def bolus(self, bolus_id, asked):
        rng = self.rng
        app = rng.random() < 0.6
        carbs = rng.choice((0, 0, 12, 30, 45))
        hundredths = rng.randrange(5, 900)
        single = lambda units: float(sqlite3_float(units))  # the pump's 32-bit figure
        units = single(hundredths / 100)
        options = 4 if app else rng.choice((0, 1, 3, 6))
        own = {} if app else dict(carbRatioRaw=rng.choice((9000, 6000, 0)), isf=rng.choice((45, 0)), targetBg=110)
        iob = single(rng.random() * 6)
        ended = rng.choice((3, 3, 3, 3, 0, 6))
        delivered = units if ended == 3 else single(units / 3)
        food = (units if carbs else 0.0) if app and rng.random() < 0.9 else single(units / 2)
        requests = [
            ("LidBolusRequestedMsg1", dict(carbAmount=carbs, bg=rng.choice((0, 140)), iob=0.0 if app else iob, carbRatioRaw=own.get("carbRatioRaw", 0))),
            ("LidBolusRequestedMsg2", dict(optionsRaw=options, standardPercent=50 if options == 1 else 100, duration=60 if options == 1 else 0, isf=own.get("isf", 0),
                                           targetBg=own.get("targetBg", 0), userOverrideRaw=int(app), declinedCorrectionRaw=0, selectedIobRaw=1)),
            ("LidBolusRequestedMsg3", dict(foodBolusSize=food, correctionBolusSize=0.0 if app else single(units - food), totalBolusSize=units))]
        for name, fields in requests:
            if rng.random() < 0.97:
                self.add(name, asked, bolusId=bolus_id, **fields)
        if rng.random() < 0.7:
            self.add("LidBolusActivated", asked + 1, bolusId=bolus_id, iob=rng.choice((iob, iob, 0.0)))
        self.add("LidBolusCompleted", asked + rng.choice((20, 90, 240, 700)), bolusId=bolus_id, completionStatusRaw=ended,
                 insulinDelivered=delivered, insulinRequested=units, iob=rng.choice((single(iob + delivered), single(iob + delivered), 0.0)))
        if app and rng.random() < 0.8:
            worked = rng.choice((hundredths, hundredths, hundredths + 50, None))
            self.sent.append({"t": (asked + rng.randrange(-5, 6)) * 1000 + rng.randrange(1000), "hundredths": hundredths, "carbs": carbs, "worked": worked,
                              "forCarbs": rng.choice((None, 0 if not carbs else carbs * 10)), "taken": rng.choice((None, None, 50, -50))})

    def told(self, now):
        """What ``PumpClock.phoneZones`` gives, but now and then as on a phone that knew only its offset then."""
        if self.rng.random() < 0.05:
            return [[now, self.offset(now)]]
        first = [[self.start, self.offset(self.start)]]
        return first + ([[self.back, self.offset(self.back)]] if now > self.back else []) + [[now, self.offset(now)]]

    def eat(self, path, now):
        """Carbs and answers, as from Now, the watch and Day, some of them a second time or of an entry that is gone."""
        rng, zones = self.rng, json.dumps(self.told(now))
        at = now - rng.randrange(8 * HOUR)
        logged = [row[0] for row in read(path).get("carb_entries", {"rows": []})["rows"]]
        what = rng.random()
        if what < 0.35:
            feed.log_carbs(path, self.tz, self.wall(at), float(rng.randrange(1, 90)), rng.choice((None, "apple", "round:é")), rng.choice((at, at, None)), zones)
        elif what < 0.55:
            self.watch += [[f"w{len(self.watch) + n}", self.wall(at + n), rng.randrange(1, 90), at + n] for n in range(rng.randrange(3))]
            feed.log_watch_carbs(path, self.tz, json.dumps(self.watch[-5:]), zones)
        elif what < 0.65:
            feed.change_carbs(path, rng.choice(logged + [999]), rng.randrange(1, 90) / 2)
        elif what < 0.75:
            feed.take_out_carbs(path, rng.choice(logged + [999]))
        else:
            if self.asked is None or rng.random() < 0.5:
                self.asked = at, rng.choice(("low", "missed-meal"))
            answer = rng.choice(("carbs", "carbs", "no", "not-sure", "false-low"))
            server.answer_prompt(path, self.asked[1], self.wall(self.asked[0] + rng.choice((0, 0, 300, -600, 601))), answer, rng.randrange(1, 60) if answer == "carbs" else None)

    def live(self, path):
        """The app's syncs into ``path``, in the order of time but not always whole, once, in order or soon."""
        rng, dumps = self.rng, json.dumps
        now = self.start
        numbered = {}
        feed.use_zone(self.tz)
        while now < self.start + self.length:
            now += rng.randrange(1, 40) * FIVE
            Clock.at = datetime.fromtimestamp(now, timezone.utc) + timedelta(milliseconds=rng.randrange(1000))
            if now > self.start + 4 * HOUR and rng.random() < 0.5:
                self.eat(path, now)
            if now % (7 * FIVE) == 0 and os.path.exists(path):
                look(path)
            zones, sent = dumps(self.told(now)), [s for s in self.sent if s["t"] <= now * 1000]
            what = rng.random()
            if what < 0.5:
                since = now - rng.randrange(1, 8) * HOUR
                if rng.random() < 0.15:
                    since -= 24 * HOUR
                batch = [e for e in self.events if since <= e["moment"] <= now]
                how = rng.random()
                if how < 0.2:
                    batch = [e for e in batch if rng.random() < 0.8]
                elif how < 0.4:
                    rng.shuffle(batch)
                elif how < 0.5:
                    batch = batch + rng.sample(batch, len(batch) // 4)
                feed.record_pump_history(path, self.tz, dumps(batch), zones if rng.random() < 0.95 else "[]", dumps(sent if rng.random() < 0.8 else sent[:len(sent) // 2]))
                if rng.random() < 0.3:
                    feed.record_pump_history(path, self.tz, dumps(batch), zones, dumps(sent))
            elif what < 0.75:
                readings = []
                for m in range(now - rng.randrange(1, 60) * FIVE, now, FIVE):
                    if m >= self.start:
                        at = m + numbered.setdefault(m // FIVE, rng.randrange(120)) if rng.random() < 0.9 else m + rng.randrange(290)
                        readings.append({"t": self.wall(at), "mgdl": rng.choice((None, *[self.glucose(m)] * 12)), "moment": at})
                        if rng.random() < 0.05:
                            readings.append({"t": self.wall(at), "mgdl": 99, "moment": at if rng.random() < 0.5 else None})
                if rng.random() < 0.3:
                    rng.shuffle(readings)
                feed.record_glucose(path, self.tz, dumps(readings), zones)
            elif what < 0.93:
                feed.record_settings(path, self.tz, tests.settings_details(rng.choice((2, 2, 2, 4, 2562, 770, 7)), rng.choice((45, 45, 40))))
            elif what < 0.96:
                feed.fill_boluses(path, dumps([e for e in self.events if now - 12 * HOUR <= e["moment"] <= now]), rng.random() < 0.5, dumps(sent))
            elif what < 0.98:
                feed.repair_boluses(path, self.tz, dumps([e for e in self.events if now - 30 * HOUR <= e["moment"] <= now]))
            elif os.path.exists(path):
                with contextlib.closing(sqlite3.connect(path)) as conn, contextlib.suppress(sqlite3.OperationalError):
                    times = [t for (t,) in conn.execute("SELECT t FROM cgm_readings ORDER BY t")]
                feed.forget_glucose(path, dumps(rng.sample(times, len(times) // 6)))


def sqlite3_float(units):
    import struct
    return struct.unpack("f", struct.pack("f", units))[0]


def main(out):
    os.makedirs(out, exist_ok=True)
    with gzip.open(os.path.join(out, "stories.jsonl.gz"), "wt", compresslevel=3) as file:
        recorder = Recorder(file)
        recorder.install()
        suite = unittest.TestSuite(unittest.defaultTestLoader.loadTestsFromTestCase(case) for case in TESTS)
        if not unittest.TextTestRunner(verbosity=0).run(suite).wasSuccessful():
            sys.exit("the feed's own tests fail, so what they write is not what the app does")
        with tempfile.TemporaryDirectory() as folder:
            for seed in range(24):
                Days(random.Random(seed)).live(os.path.join(folder, f"{seed}.sqlite"))
            new, long, decided = (os.path.join(folder, f"{name}.sqlite") for name in ("new", "long", "decided"))
            Days(random.Random(1001)).live(new)
            for path in (long, decided):
                shutil.copyfile(os.environ["HARMONIC_TEST_STORE"], path)
                shutil.copyfile(path, os.path.join(out, os.path.basename(path).replace(".", "-before.")))
            Days(random.Random(1002), LAST_DAY, 1_000_000).live(long)
            shown = decisions(decided)
            # What Kotlin does not save changes nothing that the app shows.
            whole = os.path.join(folder, "whole", "store.sqlite")
            os.makedirs(os.path.dirname(whole))
            shutil.copyfile(os.environ["HARMONIC_TEST_STORE"], whole)
            recorder.untouched.add(whole)
            assert shown == decisions(whole)
            carbs_and_answers(os.path.join(folder, "carbs.sqlite"))
            after_plan_and_focus(os.path.join(folder, "stamps.sqlite"))
            for saved in (True, False):
                every_change(os.path.join(folder, f"changes-{saved}.sqlite"), saved)
            recorder.finish()
            for path in (new, long, decided):
                shutil.copyfile(path, os.path.join(out, os.path.basename(path)))


EATEN = int(datetime(2026, 10, 31, 18, 30, tzinfo=timezone.utc).timestamp())


def carbs_and_answers(path):
    """What could lose or double an entry: the made-up days need not have each of these."""
    def answer(minute, word, grams=None):
        server.answer_prompt(path, "low", f"2026-10-31 03:{minute:02}:00", word, grams)

    def the(sql):
        with contextlib.closing(sqlite3.connect(path)) as conn:
            return conn.execute(sql).fetchall()

    answer(0, "carbs", 15)
    answer(5, "carbs", 20)  # in place of the first, whose carbs go with it
    assert the("SELECT grams, certainty, source FROM carb_entries") == [(20.0, "estimate", "low-prompt")]
    ((entry,),) = the("SELECT id FROM carb_entries")
    feed.change_carbs(path, entry, 12.0)
    assert the("SELECT grams, certainty, source FROM carb_entries") == [(12.0, "exact", "low-prompt")]
    feed.take_out_carbs(path, entry)
    assert the("SELECT count(*) FROM prompt_responses") == [(0,)]
    answer(0, "carbs", 15)
    answer(15, "no")
    answer(8, "not-sure")  # near enough to both
    assert the("SELECT answer FROM prompt_responses") == [("not-sure",)] and not the("SELECT * FROM carb_entries")
    watch = json.dumps([["w1", "2026-10-31 12:30:00", 20, EATEN], ["w2", "2026-10-31 12:30:00", 20, EATEN]])
    zones = json.dumps([[EATEN - HOUR, -6 * HOUR]])
    feed.log_watch_carbs(path, Days.tz, watch, zones)
    feed.take_out_carbs(path, 1)
    feed.log_watch_carbs(path, Days.tz, watch, zones)  # again, though one was taken out
    assert the("SELECT id FROM carb_entries") == [(2,)]


def after_plan_and_focus(path):
    """A capture is dated after the last plan and the last Focus too, where the clock is behind one."""
    details = tests.settings_details(2, 45)
    feed.record_settings(path, Days.tz, details)
    for sql, hours in (("INSERT INTO plan_history VALUES (?, '[]')", 2), ("INSERT INTO focus (lever, pinned_at) VALUES ('made up', ?)", 5)):
        with contextlib.closing(sqlite3.connect(path)) as conn, conn:
            conn.execute(sql, ((Clock.at + timedelta(hours=hours)).strftime("%Y-%m-%d %H:%M:%S"),))
        feed.record_settings(path, Days.tz, details)


def insights(path):
    """All that Insights shows, read from a copy: a read looks at the watched changes, which is a write."""
    with tempfile.TemporaryDirectory() as folder:
        copy = os.path.join(folder, "store.sqlite")
        with contextlib.closing(sqlite3.connect(path)) as source, contextlib.closing(sqlite3.connect(copy)) as target:
            source.backup(target)
        return before_kotlin.insights(copy)


def card(path, subject):
    return next(c for c in insights(path)["guidance"]["candidates"] if c["subject"] == subject)["state_token"]


def decisions(path):
    """Everything he can decide about a suggestion and a watched change, on a store with both, and what then becomes of them. Returns what Insights
    showed while one waited for the pump, while a change was watched, and in the end."""
    shown = []

    def later(hours):
        Clock.at += timedelta(hours=hours)

    def settings(*which):
        feed.record_settings(path, Days.tz, tests.settings_details(*which))

    def reading():
        t = Clock.at.astimezone(engine_store.ZoneInfo(Days.tz)).strftime("%Y-%m-%d %H:%M:%S")
        feed.record_glucose(path, Days.tz, json.dumps([{"t": t, "mgdl": 120, "moment": int(Clock.at.timestamp())}]), json.dumps([[int(Clock.at.timestamp()), -6 * HOUR]]))

    def the(sql):
        with contextlib.closing(sqlite3.connect(path)) as conn:
            return conn.execute(sql).fetchall()

    basal = "setting:basal_rate"
    Clock.at = LAST_DAY + timedelta(hours=25)
    reading()
    server.snooze(path, basal, card(path, basal))  # nothing has looked since the last sync
    look(path)
    later(1)
    server.snooze(path, basal, card(path, basal))  # and now it has
    server.restore(path, basal)
    server.restore(path, basal)
    reading()
    server.done(path, basal, card(path, basal))
    try:
        server.done(path, basal, card(path, basal))
        raise AssertionError("two of one setting wait")
    except server.Refused:
        pass
    shown.append(insights(path))
    settings(2, 45)
    later(2)
    look(path)
    settings(4, 45)
    look(path)
    later(24 * 3)
    settings(2, 45)  # as it was
    reading()
    look(path)
    for days in range(20):
        later(24)
        reading()
        if days == 2:
            settings(2, 40)
        if days % 6 == 5:
            look(path)
    ((watched,),) = the("SELECT trial_id FROM follow_up_frontier")
    shown.append(insights(path))
    server.end_trial(path, watched)
    settings(4, 40)
    look(path)
    later(24 * 29)
    reading()
    look(path)
    ended = {json.loads(text)["ending"].get("kind") for (text,) in the("SELECT record_json FROM follow_up_records WHERE kind = 'trial'") if "ending" in json.loads(text)}
    assert ended >= {"user_finished", "reverted", "expired_unreviewed"}, ended
    return [*shown, insights(path)]


def every_change(path, saved):
    """The whole made-up history: every change found in one look, or ended anew where it is ``saved``. A suggestion was marked as done before each reading of the
    settings that shows a change, with what an older version of the app wrote beside it, or with nothing."""
    with gzip.open(WHOLE) as source, open(path, "wb") as target:
        shutil.copyfileobj(source, target)
    with contextlib.closing(sqlite3.connect(path)) as conn, conn:
        conn.execute("DELETE FROM follow_up_frontier")
        conn.execute("DELETE FROM plan_history")
        conn.execute("DELETE FROM follow_up_records WHERE kind = 'plan' OR ?", (not saved,))
        for id, text in conn.execute("SELECT id, record_json FROM follow_up_records").fetchall():
            conn.execute("UPDATE follow_up_records SET record_json = ? WHERE id = ?", (json.dumps({**json.loads(text), "ending": without("not_recorded")}), id))
        read_at = [t for (t,) in conn.execute("SELECT DISTINCT captured_at FROM profile_settings ORDER BY 1")]
        for i, at in enumerate(read_at[1::max(1, len(read_at) // 12)]):
            done = str(datetime.fromisoformat(at) - timedelta(minutes=1))
            items = [{"type": ("basal", "isf", "ic", "target")[i % 4], "start_min": i * 200 % 1440, "value": 1.0}]
            conn.execute("INSERT INTO plan_history VALUES (?, ?)", (done, json.dumps(items)))
            if i % 3:
                conn.execute("INSERT INTO follow_up_records VALUES ('plan', ?, ?)", (done, json.dumps({
                    "kind": "plan", "id": done, "version": "386:1", "applied_at": done, "items": items, "deliverable": without("not_recorded"),
                    **({"withdrawal": {"version": "386:1", "state": "available", "withdrawn_at": done, "reason": None}} if i % 3 == 2 else {})})))
        (newest,) = conn.execute("SELECT max(t) FROM cgm_readings").fetchone()
    Clock.at = datetime.fromisoformat(newest).replace(tzinfo=timezone.utc) + timedelta(hours=8)
    look(path)


#: The made-up history that the engines are compared on (``made_up_cases.py``).
WHOLE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../../../harmonic-analysis/src/test/resources/saved/whole/store.sqlite.gz")

#: The last of the made-up weeks (``made_up_history.py``).
LAST_DAY = datetime(2024, 6, 30, 6, tzinfo=timezone.utc)


def go_on(kotlins, pythons):
    """Both stores answer alike, and are alike after the same days more."""
    with contextlib.closing(sqlite3.connect(kotlins)) as conn:
        assert [tuple(r) for r in conn.execute("PRAGMA integrity_check")] == [("ok",)] and not conn.execute("PRAGMA foreign_key_check").fetchall()
        assert conn.execute("PRAGMA journal_mode").fetchone()[0] == "wal"
    folders = [f"{path}-answers" for path in (kotlins, pythons)]
    for work in [subprocess.Popen([sys.executable, "-m", "answer_files", path, folder]) for path, folder in zip((kotlins, pythons), folders)]:
        assert work.wait() == 0
    for name in os.listdir(folders[1]):
        if name.endswith(".json") and ".sqlite" not in name:
            kotlin, python = (json.load(open(os.path.join(folder, name))) for folder in folders)
            assert kotlin == python, f"{name} differs"
    with contextlib.closing(sqlite3.connect(pythons)) as conn:
        (newest,), (seq,) = conn.execute("SELECT max(t) FROM cgm_readings").fetchone(), conn.execute("SELECT max(seq_num) FROM basal_events").fetchone()
    for path in (kotlins, pythons):
        with mock.patch.object(engine_store, "datetime", Clock):
            Days(random.Random(1003), datetime.fromisoformat(newest).replace(tzinfo=timezone.utc) - timedelta(hours=12), seq - 200).live(path)
    kotlin, python = read(kotlins), read(pythons)
    assert kotlin.keys() == python.keys()
    for name, table in python.items():
        assert [plain(row) for row in kotlin[name]["rows"]] == [plain(row) for row in table["rows"]], f"{name} differs"


def plain(row):
    """A row without the spacing and the order of the fields of its JSON."""
    return [json.loads(value) if isinstance(value, str) and value[:1] in ("{", "[") else value for value in row]


if __name__ == "__main__":
    main(*sys.argv[1:]) if len(sys.argv) == 2 else go_on(*sys.argv[1:])
