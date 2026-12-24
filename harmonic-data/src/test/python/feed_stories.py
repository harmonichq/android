"""What the app's Python writes for the pump's events, its settings and the phone's glucose, for Kotlin's writer
to be held to (``StoreWriterTest.kt``, docs/design/native-engine.md, piece 19).

    python3 -m feed_stories <out dir>
    python3 -m feed_stories <Kotlin's store> <Python's store>

A story is a store as it was, then calls of ``harmonic_data.feed`` on it, each with the rows it took away and added. A
record of the pump is written once, in the story's ``records``, and each call has the numbers of those it was given.
They come from the feed's own tests, and from made-up days with a clock change in them, handed over with repeats, gaps, late
events and events out of order. ``stories.jsonl.gz`` has one a line. Two stories have their stores beside it too: ``new``, which begins with none, and ``long``, which begins with weeks of history.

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

import test_harmonic_data as tests
from ciq_autotune import store as engine_store
from harmonic_data import feed

WRITES = ("record_pump_history", "repair_boluses", "fill_boluses", "record_glucose", "record_settings", "forget_glucose")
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


class Recorder:
    """Stands in for ``feed``'s writes, and writes down each call and what it left."""

    def __init__(self, out):
        self.out, self.open = out, {}
        self.real = {name: getattr(feed, name) for name in WRITES}
        self.whole = self.parts()

    @staticmethod
    def parts():
        # A test that leaves out a part of the feed shows something else than what it writes.
        return feed.filled.fill, feed.filled.restore, feed.parts.fill, feed.parts.restore, feed.captures.repair, feed.lived.write, engine_store.Store._advance_revision

    def install(self):
        for name in WRITES:
            setattr(feed, name, lambda path, *args, _name=name, **named: self.call(_name, path, args, named))

    def call(self, name, path, args, named):
        real = self.real[name]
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
            given["now"] = Clock.at.astimezone(engine_store.ZoneInfo(given["tz"])).replace(tzinfo=None).isoformat() if "tz" in given else None
        dates = []
        with mock.patch.object(engine_store, "datetime", Clock), \
                mock.patch.object(feed.kept, "changed", side_effect=lambda path, before, after, touched, _real=feed.kept.changed: (
                    dates.extend(touched), _real(path, before, after, touched))):
            result = real(path, *args, **named)
        left = read(path)
        story = self.open.get(path)
        if story is None or story["left"] != was:
            self.end(path)
            story = self.open[path] = {"before": self.changes({}, was), "steps": [], "records": {}}
        story["left"] = left
        if "records_json" in given:
            given["records_json"] = [story["records"].setdefault(json.dumps(r), len(story["records"])) for r in given["records_json"]]
        rows = sum(json.loads(result).values()) if name == "record_pump_history" else result
        story["steps"].append({"call": name, "given": given, "rows": rows, "dates": sorted(set(dates)),
                               "left": self.changes(was, left)})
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

    def live(self, path):
        """The app's syncs into ``path``, in the order of time but not always whole, once, in order or soon."""
        rng, dumps = self.rng, json.dumps
        now = self.start
        numbered = {}
        while now < self.start + self.length:
            now += rng.randrange(1, 40) * FIVE
            Clock.at = datetime.fromtimestamp(now, timezone.utc) + timedelta(milliseconds=rng.randrange(1000))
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
            new, long = (os.path.join(folder, f"{name}.sqlite") for name in ("new", "long"))
            Days(random.Random(1001)).live(new)
            shutil.copyfile(os.environ["HARMONIC_TEST_STORE"], long)
            shutil.copyfile(long, os.path.join(out, "long-before.sqlite"))
            Days(random.Random(1002), LAST_DAY, 1_000_000).live(long)
            after_plan_and_focus(os.path.join(folder, "stamps.sqlite"))
            recorder.finish()
            for path in (new, long):
                shutil.copyfile(path, os.path.join(out, os.path.basename(path)))


def after_plan_and_focus(path):
    """A capture is dated after the last plan and the last Focus too, where the clock is behind one."""
    details = tests.settings_details(2, 45)
    feed.record_settings(path, Days.tz, details)
    for sql, hours in (("INSERT INTO plan_history VALUES (?, '[]')", 2), ("INSERT INTO focus (lever, pinned_at) VALUES ('made up', ?)", 5)):
        with contextlib.closing(sqlite3.connect(path)) as conn, conn:
            conn.execute(sql, ((Clock.at + timedelta(hours=hours)).strftime("%Y-%m-%d %H:%M:%S"),))
        feed.record_settings(path, Days.tz, details)


#: The last of the made-up weeks (``made_up_history.py``).
LAST_DAY = datetime(2024, 6, 30, 6, tzinfo=timezone.utc)


def go_on(kotlins, pythons):
    """Both stores answer alike, and are alike after the same days more."""
    with contextlib.closing(sqlite3.connect(kotlins)) as conn:
        assert [tuple(r) for r in conn.execute("PRAGMA integrity_check")] == [("ok",)] and not conn.execute("PRAGMA foreign_key_check").fetchall()
        assert conn.execute("PRAGMA journal_mode").fetchone()[0] == "wal"
    folders = [f"{path}-answers" for path in (kotlins, pythons)]
    for work in [subprocess.Popen([sys.executable, "-m", "harmonic_data.answers", path, folder]) for path, folder in zip((kotlins, pythons), folders)]:
        assert work.wait() == 0
    for name in os.listdir(folders[1]):
        if name.endswith(".json") and ".sqlite" not in name:
            kotlin, python = (json.load(open(os.path.join(folder, name))) for folder in folders)
            if name == "insights.json":
                del kotlin["analysis_generation"], python["analysis_generation"]  # made up anew by each process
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
    """A row without the order of the fields of a watched change, which the engine writes in none fixed."""
    return [json.loads(value) if isinstance(value, str) and value.startswith("{") else value for value in row]


if __name__ == "__main__":
    main(*sys.argv[1:]) if len(sys.argv) == 2 else go_on(*sys.argv[1:])
