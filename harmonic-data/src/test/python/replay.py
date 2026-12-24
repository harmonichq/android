"""A whole history lived again, through the app's Python and through Kotlin's writer at once (``ReplayTest.kt``,
docs/design/native-engine.md, piece 21).

    python3 -m replay <a history> <a folder to work in> [key=value ...]

It takes the pump's records, the settings, the phone's readings, carbs and answers back out of the history, and hands them over as
the app does: a sync every five minutes with the day before it, readings the phone had first, hours without the pump whose newest records come
first. Each write goes to Python's file and to Kotlin's, and then every table of the two must be the same. On the way:

* Python and Kotlin take turns on Kotlin's file, as after the switch, after going back, and after the switch again.
* Each turn begins with the file as an app that was killed left it: its last write only in the write-ahead log.
* Some of Kotlin's writes are cut off: the log ends anywhere within the write. What is left must be the history before the
  write or after it, for Python and for Kotlin, and the same write again must finish it.

    python3 -m replay decisions <a history> <a folder to work in>

This takes the made-up decisions of ``feed_stories.py`` instead, and Python and Kotlin make them in turns on one file. Here Python writes all
that the previous build does, also what Kotlin does not save. Insights must show the same as where Python alone made them.

It says nothing of what is in the history, only the table and the time of the replay where two differ, so it can run on a real one.

Kotlin's part comes over the pipe: a request on each line that starts with ``>``, and its answer on a line of standard input.
"""

import bisect
import contextlib
import inspect
import json
import os
import random
import shutil
import sqlite3
import subprocess
import sys
from datetime import datetime, timedelta, timezone
from unittest import mock
from zoneinfo import ZoneInfo

from ciq_autotune import store as engine_store, watched_change
from harmonic_data import feed, handover, server

import feed_stories

FIVE, HOUR, DAY = 300, 3600, 86400
EPOCH_2008 = 1199145600
DAYS = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
SOURCES = {"algorithmDelivery (control-iq suspension)": 0, "profileDelivery": 1, "tempDelivery": 2, "algorithmDelivery": 3}
ENDS = {"User Aborted": 0, "Terminated by Alarm": 1, "Terminated by Malfunction": 2, "Completed": 3, "Bolus rejected": 5, "Aborted by PLGS": 6}


def seconds(text):
    return int(datetime.fromisoformat(text).replace(tzinfo=timezone.utc).timestamp())


def text(wall):
    return datetime.fromtimestamp(wall, timezone.utc).strftime("%Y-%m-%d %H:%M:%S")


class Lived:
    """What a history was made of, each thing with the moment it reaches the phone."""

    def __init__(self, path, rng):
        self.rng = rng
        with contextlib.closing(sqlite3.connect(path)) as conn:
            def rows(sql):
                try:
                    return conn.execute(sql).fetchall()
                except sqlite3.OperationalError:  # a table that this history does not have
                    return []
            self.zones = rows("SELECT since, offset FROM lived_zones ORDER BY since") or [(0, -7 * HOUR)]
            self.dated = {(kind, id): moment for kind, id, moment in rows("SELECT kind, id, moment FROM lived_records")}
            self.records, self.sent = [], []
            self.pump(rows)
            readings = {self.moment(t): (bg, None) for t, bg in rows("SELECT t, bg FROM cgm_readings WHERE type IS NOT 'Dexcom'")}
            readings.update({m: (bg, seq) for m, bg, seq in rows("SELECT moment, bg, seq_num FROM lived_readings WHERE pump_time IS NOT NULL")})
            for n, (m, (bg, seq)) in enumerate(sorted(readings.items())):
                value = {"glucoseValueStatusRaw": 0, "currentGlucoseDisplayValue": int(bg)} if bg else {"glucoseValueStatusRaw": rng.choice((1, 2)), "currentGlucoseDisplayValue": 0}
                self.record("LidCgmDataG7", seq or 9 * 10 ** 11 + n, m + 20, egvTimeStamp=self.wall(m) - EPOCH_2008, readingMoment=m, readingPumpTime=self.own(m), **value)
            # The phone has nearly every reading before the pump's history does, on its own clock, and some twice.
            self.phone = [(self.moment(t), bg) for t, bg in rows("SELECT t, bg FROM cgm_readings WHERE type = 'Dexcom'")]
            for m, (bg, _) in readings.items():
                for _ in range(rng.choice((0, 1, 1, 1, 1, 1, 1, 1, 2))):
                    self.phone.append((m + rng.randrange(-50, 170), bg))
            self.phone.sort(key=lambda r: r[0])
            self.settings = {}
            for at, *row in rows("SELECT captured_at, idp, active_idp, name, dia_min, carb_entry, max_bolus, segments_json, control_iq_json FROM profile_settings ORDER BY 1, 2"):
                self.settings.setdefault(at, []).append(row)
            entries = {id: row for id, *row in rows("SELECT id, t, grams, source, note, created_at FROM carb_entries")}
            self.entered = [(self.moment(at), "log_carbs", (t, grams, note)) for t, grams, source, note, at in entries.values() if source == "manual" and grams]
            self.entered += [(self.moment(at), "answer_prompt", (kind, t, word, (entry in entries and entries[entry][1] or 15) if word == "carbs" else None))
                             for kind, t, word, entry, at in rows("SELECT detector, anchor_t, answer, carb_entry_id, answered_at FROM prompt_responses")]
            self.entered += [(self.moment(at), "record_settings", (self.details(rows),)) for at, rows in self.settings.items()]
            self.entered.sort(key=lambda e: e[0])
        self.records.sort(key=lambda r: (r["moment"], r["seqNum"]))
        self.first, self.last = self.records[0]["moment"], self.records[-1]["moment"]
        self.arrive()

    # --- The clocks ---

    def offset(self, moment):
        return self.zones[max(0, bisect.bisect_right(self.zones, (moment, 10 ** 6)) - 1)][1]

    def moment(self, t):
        """The first moment that the phone's clock said this."""
        wall = seconds(t)
        return next((wall - offset for _, offset in self.zones if self.offset(wall - offset) == offset), wall - self.zones[-1][1])

    def wall(self, moment):
        return moment + self.offset(moment)

    def own(self, moment):
        """The pump's own clock, which nobody sets, and which is slow."""
        return moment + self.zones[0][1] - 100 - EPOCH_2008

    def told(self, now):
        return [[since, offset] for since, offset in self.zones if since < now] + [[now, self.offset(now)]]

    # --- The pump's records, from the rows that were made of them ---

    def record(self, name, seq, moment, **fields):
        self.records.append({"name": name, "seqNum": seq, "pumpTimeSec": self.wall(moment) - EPOCH_2008, "epochSec": moment, "ownTimeSec": self.own(moment), "moment": moment, **fields})

    def pump(self, rows):
        at = lambda seq, t: self.dated.get(("pump", seq)) or self.moment(t)
        for seq, t, kind, rate, programmed in rows("SELECT seq_num, t, delivery_type, basal_rate, profile_basal_rate FROM basal_events"):
            self.record("LidBasalDelivery", seq, at(seq, t), commandedRateSourceRaw=SOURCES.get(kind, 3), commandedRate=round((rate or 0) * 1000),
                        profileBasalRate=65535 if programmed is None else round(programmed * 1000))
        for seq, t, iob in rows("SELECT seq_num, t, iob FROM iob_events"):
            self.record("LidBgReadingTaken", seq, at(seq, t), bg=120, iob=iob, isf=40, targetBg=110)
        for seq, t, kind, minutes in rows("SELECT seq_num, t, event_type, duration_mins FROM pump_events"):
            mode = {"Sleep": 1, "Exercise": 2}.get(kind)
            if mode:
                self.record("LidAaUserModeChange", seq, at(seq, t), currentUserModeRaw=mode, previousUserModeRaw=0, exerciseTime=int(minutes or 0))
            else:
                self.record("LidPumpingSuspended" if kind == "User Suspended" else "LidCannulaFilled", seq, at(seq, t))
        filled = {seq: length for seq, length in rows("SELECT seq_num, seconds FROM filled_settings")}
        parts = {seq: row for seq, *row in rows("SELECT seq_num, worked, for_carbs, taken FROM app_parts")}
        names = ("seq_num", "t", "completion", "insulin", "requested_insulin", "carbs", "bg", "user_override", "bolus_options", "correction_insulin", "food_insulin", "pump_iob",
                 "selected_iob", "standard_percent", "extended_duration", "declined_correction", "isf", "target_bg", "carb_ratio")
        for row in rows(f"SELECT {', '.join(names)} FROM bolus_events"):
            b = dict(zip(names, row))
            seq, ended, id = b["seq_num"], at(b["seq_num"], b["t"]), b["seq_num"] % 65536
            asked, sent = ended - (filled.get(seq) or 60), seq in filled
            units, iob = b["requested_insulin"] or b["insulin"], b["pump_iob"] or 0.0
            self.record("LidBolusCompleted", seq, ended, bolusId=id, completionStatusRaw=ENDS.get(b["completion"], 3), insulinDelivered=b["insulin"], insulinRequested=units,
                        iob=iob + b["insulin"])
            if b["bolus_options"] is None:
                continue
            app = seq in parts
            self.record("LidBolusRequestedMsg1", 10 ** 12 + seq * 4, asked, bolusId=id, carbAmount=int(b["carbs"] or 0), bg=int(b["bg"] or 0), iob=0.0 if sent else iob,
                        carbRatioRaw=0 if sent else round((b["carb_ratio"] or 0) * 1000))
            self.record("LidBolusRequestedMsg2", 10 ** 12 + seq * 4 + 1, asked, bolusId=id, optionsRaw=b["bolus_options"], standardPercent=b["standard_percent"] or 0,
                        duration=b["extended_duration"] or 0, isf=0 if sent else int(b["isf"] or 0), targetBg=0 if sent else int(b["target_bg"] or 0),
                        userOverrideRaw=b["user_override"] or 0, declinedCorrectionRaw=b["declined_correction"] or 0, selectedIobRaw=b["selected_iob"] or 0)
            self.record("LidBolusRequestedMsg3", 10 ** 12 + seq * 4 + 2, asked, bolusId=id, foodBolusSize=(units if b["carbs"] else 0.0) if app else b["food_insulin"] or 0.0,
                        correctionBolusSize=0.0 if app else b["correction_insulin"] or 0.0, totalBolusSize=units)
            self.record("LidBolusActivated", 10 ** 12 + seq * 4 + 3, asked + 1, bolusId=id, iob=iob)
            if app or sent:
                worked, carbs, taken = (None if v is None else round(v * 100) for v in parts.get(seq, (None, None, None)))
                self.sent.append({"t": asked * 1000 + 400, "hundredths": round(units * 100), "carbs": int(b["carbs"] or 0), "worked": worked, "forCarbs": carbs, "taken": taken})

    @staticmethod
    def details(rows):
        """The settings as the phone reads them (``PumpSettingsDetails``)."""
        sleeps = json.loads(rows[0][-1] or "[]")
        return json.dumps({
            "profiles": {"activeIdp": rows[0][1], "profile": [
                {"idp": idp, "name": name, "insulinDuration": dia or 300, "carbEntry": entry or 0, "maxBolus": round((most or 0) * 1000), "timeDependentSegments": [
                    {"startTime": start, "basalRate": round(basal * 1000), "isf": int(isf), "carbRatio": round(ratio * 1000), "targetBg": int(target)}
                    for start, basal, isf, ratio, target in json.loads(segments)]}
                for idp, _, name, dia, entry, most, segments, _ in rows]},
            "controlIqSettings": {f"sleepSchedule{n}": {"enabled": True, "activeDays": [DAYS[d] for d in days], "startTime": start, "endTime": end}
                                  for n, (start, end, days) in enumerate(sleeps)}})

    # --- How they arrive ---

    def arrive(self):
        """When the phone gets each record: soon, or after hours without the pump, the newest half of those first."""
        rng, away = self.rng, []
        at = self.first
        while at < self.last:
            at += rng.randrange(8 * HOUR, 60 * HOUR)
            away.append((at, at + rng.randrange(HOUR // 2, 20 * HOUR)))
            at = away[-1][1]
        starts = [start for start, _ in away]
        for record in self.records:
            m = record["moment"]
            i = bisect.bisect_right(starts, m) - 1
            if i >= 0 and m < away[i][1]:
                start, end = away[i]
                record["_at"] = end + 60 if m > (start + end) / 2 else end + 700
            else:
                record["_at"] = m + 45
        self.arrivals = sorted(range(len(self.records)), key=lambda i: self.records[i]["_at"])


class Replay:
    def __init__(self, source, folder, turns=40, cuts=25, fine="", step=6 * HOUR, days=0, most=0, answers=3, look=5, decide=20, seed=1, old=0, small=""):
        """
        ``days``: only that many at the end, on the history as it was before them. 0: all of it, from an empty one.
        ``most``: stops after that many days.
        ``fine``: the days that are lived five minutes at a time, by number. Others go in steps of ``step`` seconds.
        ``turns``, ``cuts``: after how many writes the other of the two takes over, and a write is cut off.
        ``answers``: after how many turns the app's Python answers from both files. 0: never.
        ``look``, ``decide``: after how many steps the watched changes are looked at, and a card is decided about.
        ``old``: with ``days``, the history before them is of an older version.
        ``small``: a folder on a small disk of its own, for Kotlin's file. It is filled up for some of the writes.
        """
        self.rng = random.Random(seed)
        self.lived = Lived(source, self.rng)
        self.folder, self.small = folder, small
        self.turns, self.cuts, self.answers, self.look, self.decide, self.step = turns, cuts, answers, look, decide, step
        self.python, self.kotlin = os.path.join(folder, "python.sqlite"), os.path.join(small or folder, "kotlin-0.sqlite")
        self.done = {"writes": 0, "turns": 0, "cuts": 0, "too long to cut": 0, "readings": 0, "carbs on board": 0, "full": 0, "answers": 0, "snooze": 0, "done": 0, "restore": 0, "end_trial": 0, "refused": 0}
        self.kotlins, self.steps = True, 0
        self.start = self.lived.first
        if days:
            self.start = self.lived.last - days * DAY
            self.before(source)
            if old:
                self.older()
            self.hand_over()
        self.end = self.start + most * DAY if most else self.lived.last + DAY
        self.fine = {int(d) for d in fine.split(",") if d}
        self.through = self.start - DAY  # when the newest record came that a sync took
        self.watch = []

    # --- Beginnings ---

    def before(self, source):
        """The history as it was at the start."""
        wall = text(self.lived.wall(self.start))
        with contextlib.closing(sqlite3.connect(source)) as conn, contextlib.closing(sqlite3.connect(self.python)) as to:
            conn.backup(to)
        with contextlib.closing(sqlite3.connect(self.python)) as conn, conn:
            tables = {name for (name,) in conn.execute("SELECT name FROM sqlite_master WHERE type = 'table'")}
            for table, column in (("basal_events", "t"), ("bolus_events", "t"), ("cgm_readings", "t"), ("iob_events", "t"), ("pump_events", "t"), ("prompt_responses", "answered_at"),
                                  ("carb_entries", "created_at"), ("profile_settings", "captured_at"), ("plan_history", "applied_at")):
                conn.execute(f"DELETE FROM {table} WHERE {column} >= ?", (wall,))
            for kind, id, record in conn.execute("SELECT * FROM follow_up_records").fetchall():
                found = json.loads(record)
                if max(str(found.get(at) or "") for at in ("changed_at", "first_observed_at", "applied_at")) >= wall or (found.get("ending") or {}).get("recorded_at", "") >= wall:
                    conn.execute("DELETE FROM follow_up_records WHERE kind = ? AND id = ?", (kind, id))
                    conn.execute("DELETE FROM follow_up_frontier WHERE trial_id = ?", (id,))
            for table, column, since in (("lived_readings", "moment", self.start), ("lived_records", "moment", self.start), ("lived_zones", "since", self.start), ("lived_times", "t", wall)):
                if table in tables:
                    conn.execute(f"DELETE FROM {table} WHERE {column} >= ?", (since,))
            for table in {"filled_settings", "app_parts"} & tables:
                conn.execute(f"DELETE FROM {table} WHERE seq_num NOT IN (SELECT seq_num FROM bolus_events)")
            conn.commit()
            conn.execute("PRAGMA journal_mode = DELETE")
        shutil.copyfile(self.python, self.kotlin)

    def older(self):
        """Makes it a history of an older version of the engine, which Kotlin refuses and leaves alone."""
        with contextlib.closing(sqlite3.connect(self.python)) as conn, conn:
            for table, column in (("bolus_events", "isf"), ("bolus_events", "target_bg"), ("bolus_events", "carb_ratio"), ("profile_settings", "control_iq_json")):
                conn.execute(f"ALTER TABLE {table} DROP COLUMN {column}")
            for table in ("recorded_data_revision", "follow_up_records", "follow_up_frontier", "follow_up_requests", "filled_settings", "app_parts", "lived_zones", "lived_readings",
                          "lived_times", "lived_records", "watch_carbs"):
                conn.execute(f"DROP TABLE IF EXISTS {table}")
            conn.execute("PRAGMA user_version = 0")
            conn.execute("PRAGMA journal_mode = DELETE")
        shutil.copyfile(self.python, self.kotlin)
        assert "failed" in self.ask(op="write", file=self.kotlin, call="forget_glucose", given={"times_json": []}), "Kotlin wrote to an older history"
        with contextlib.closing(sqlite3.connect(self.kotlin)) as conn, contextlib.closing(sqlite3.connect(self.python)) as same:
            assert list(conn.iterdump()) == list(same.iterdump()) and conn.execute("PRAGMA user_version").fetchone() == (0,), "an older history was changed"

    def hand_over(self):
        """Python's last write before the switch: every row that was there stays, in the history and in the copy of it."""
        def rows(path, columns):
            with contextlib.closing(sqlite3.connect(path)) as conn:
                return {table: sorted(map(repr, conn.execute(f"SELECT {', '.join(names)} FROM {table}"))) for table, names in columns.items()}

        with contextlib.closing(sqlite3.connect(self.kotlin)) as conn:
            columns = {table: [name for _, name, *_ in conn.execute(f"PRAGMA table_info({table})")] for (table,) in conn.execute(
                # These two change: a count of the writes, and how far the watched changes were looked at.
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT IN ('input_data_revision', 'recorded_data_revision', 'follow_up_frontier')")}
        was = rows(self.kotlin, columns)
        for path in (self.python, self.kotlin):
            with mock.patch.object(watched_change, "reconcile_ingested_follow_up"):
                handover.hand_over(path, path + "-copy")
            for left in (path, path + "-copy"):
                found = rows(left, columns)
                assert found == was, f"the hand-over changed {[table for table in was if was[table] != found[table]]}"
        assert not self.differs(self.kotlin, self.kotlin + "-copy"), "the copy is not the history"

    # --- Each write ---

    @staticmethod
    def ask(**request):
        print(">" + json.dumps(request), flush=True)
        answer = sys.stdin.readline()
        if not answer:
            sys.exit("Kotlin's part has ended")
        return json.loads(answer)

    def by_python(self, path, call, given):
        """The write as the app's Python does it, less what Kotlin does not save. Returns whether it was refused. As in ``feed_stories.py``, its looks at the
        watched changes are writes of their own."""
        home = server if call in feed_stories.SERVED else feed_stories if call == "look" else feed
        args = {k: json.dumps(v) if k.endswith("_json") else v for k, v in given.items() if k != "now"}
        if call in ("record_pump_history", "record_glucose", "record_settings", "log_carbs", "log_watch_carbs", "repair_boluses"):
            args["tz"] = os.environ["TIMEZONE_NAME"]
        looks = contextlib.nullcontext() if call == "look" else mock.patch.object(watched_change, "reconcile_ingested_follow_up")
        if call in feed_stories.DECISIONS:
            saved = feed_stories.Records(self.table(path, "follow_up_records"))
            requests = self.table(path, "follow_up_requests")["follow_up_requests"]["rows"]
        with mock.patch.object(engine_store, "datetime", feed_stories.Clock), looks, mock.patch.object(watched_change, "_reconcile_plan"), mock.patch.object(watched_change, "_link_from_read"):
            try:
                getattr(home, call)(path, **args)
            except server.Refused:
                if call not in feed_stories.DECISIONS:
                    raise
                return True
        if call in feed_stories.DECISIONS:
            saved.keep(path)  # which takes every request out, also those that the history had
            with contextlib.closing(sqlite3.connect(path)) as conn, conn:
                conn.executemany("INSERT INTO follow_up_requests VALUES (?, ?, ?, ?, ?)", requests)
        return False

    @staticmethod
    def table(path, name):
        with contextlib.closing(sqlite3.connect(path)) as conn:
            return {name: {"rows": conn.execute(f"SELECT * FROM {name}").fetchall()}}

    def write(self, now, call, **given):
        offset = self.lived.offset(now)
        os.environ["TIMEZONE_NAME"] = f"Etc/GMT{-offset // HOUR:+d}"
        feed_stories.Clock.at = datetime.fromtimestamp(now, timezone.utc)
        given["now"] = text(now + offset).replace(" ", "T")
        self.done["writes"] += 1
        again = call in ("record_pump_history", "record_glucose", "log_watch_carbs")
        cut = self.kotlins and again and self.done["writes"] % self.cuts == 0
        full = self.kotlins and self.small and again and self.done["writes"] % 20 == 7
        turn = self.done["writes"] % self.turns == 0
        if cut or full:
            was = self.copy(self.kotlin, "was")
        if full:
            self.full(was, call, given)
        refused = self.by_python(self.python, call, given)
        self.done["refused"] += refused
        if cut:
            self.cut(was, call, given)
        killed = os.path.join(self.small or self.folder, f"kotlin-{self.done['turns'] + 1}.sqlite") if turn else None
        if self.kotlins:
            said = self.ask(op="write", file=self.kotlin, call=call, given=given, killed=killed)
            assert said.get("failed") == ("IllegalStateException" if refused else None), f"{call} at write {self.done['writes']}: {said}, and Python {'refused' if refused else 'did'} it"
            if refused and turn:
                self.ask(op="write", file=self.kotlin, call="forget_glucose", given={"times_json": []}, killed=killed)
        else:
            with contextlib.closing(sqlite3.connect(self.kotlin)) as conn:
                conn.execute("SELECT count(*) FROM sqlite_master").fetchone()  # so that the log stays
                assert self.by_python(self.kotlin, call, given) == refused, f"{call} at write {self.done['writes']}"
                if turn:
                    for end in ("", "-wal"):
                        if os.path.exists(self.kotlin + end):
                            shutil.copyfile(self.kotlin + end, killed + end)
        if turn:
            self.remove(self.kotlin)
            self.kotlin, self.kotlins = killed, not self.kotlins
            self.done["turns"] += 1
        self.same(self.python, self.kotlin, f"after {call}, write {self.done['writes']}, {'Kotlin' if self.kotlins != turn else 'Python'}'s")
        if turn and self.answers and self.done["turns"] % self.answers == 0:
            self.answer()

    def cut(self, was, call, given):
        """The same write on a copy, killed at some points of it."""
        folder = os.path.join(self.folder, "cuts")
        shutil.rmtree(folder, ignore_errors=True)
        os.makedirs(folder)
        begun = os.path.join(folder, "begun.sqlite")
        shutil.copyfile(was, begun)
        count = self.ask(op="cuts", file=begun, call=call, given=given, into=folder, seed=self.done["writes"])["cuts"]
        self.done["too long to cut"] += not count
        # The same records again can change something: of two readings of one time in them, each is written over the other.
        again = self.copy(self.python, "again")
        if count:
            self.by_python(again, call, given)
        for n in range(count):
            left = os.path.join(folder, f"{n}.sqlite")
            where = f"cut {n} of {count} of {call}, write {self.done['writes']}"
            first, then = self.rng.random() < 0.5, self.rng.random() < 0.5  # whether it is Kotlin that opens it first, and that writes it again
            if first:
                assert "failed" not in self.ask(op="write", file=left, call="forget_glucose", given={"times_json": []}), where
            with contextlib.closing(sqlite3.connect(left)) as conn:
                assert conn.execute("PRAGMA integrity_check").fetchall() == [("ok",)], where
            whole = bool(self.differs(was, left))
            if whole:
                self.same(self.python, left, where)
            if then:
                assert "failed" not in self.ask(op="write", file=left, call=call, given=given), where
            else:
                self.by_python(left, call, given)
            self.same(again if whole else self.python, left, f"{where}, done again")
            self.done["cuts"] += 1

    def full(self, was, call, given):
        """The same write with no room on the disk."""
        filler = os.path.join(self.small, "filler")
        with open(filler, "wb") as file:
            with contextlib.suppress(OSError):
                while True:
                    file.write(b"\0" * 4096)
                    file.flush()
            with contextlib.suppress(OSError):
                file.close()
        os.truncate(filler, max(0, os.path.getsize(filler) - self.rng.choice((0, 8, 40, 100, 200)) * 1024))
        said = self.ask(op="write", file=self.kotlin, call=call, given=given)
        os.remove(filler)
        self.done["full"] += "failed" in said
        # Where there was room after all, the same write comes a second time.
        self.same(was if "failed" in said else self.kotlin, self.kotlin, f"on a full disk, {call}, write {self.done['writes']}")

    # --- What must be the same ---

    def copy(self, path, name):
        to = os.path.join(self.folder, f"{name}.sqlite")
        self.remove(to)
        if os.path.exists(path):
            with contextlib.closing(sqlite3.connect(path)) as conn, contextlib.closing(sqlite3.connect(to)) as copy:
                conn.backup(copy)
        return to

    @staticmethod
    def remove(path):
        for end in [*("", "-wal", "-shm"), *(f"{kept}{end}" for kept in (".kept.sqlite", ".derived.sqlite") for end in ("", "-wal", "-shm"))]:
            with contextlib.suppress(FileNotFoundError):
                os.remove(path + end)

    @staticmethod
    def differs(one, other):
        """The tables that differ, with how many rows each has that the other does not. A log that a killed app left stays for the next to open the file."""
        if os.path.exists(other + "-wal"):
            seen = os.path.join(os.path.dirname(one), "seen.sqlite")
            Replay.remove(seen)
            for end in ("", "-wal"):
                shutil.copyfile(other + end, seen + end)
            other = seen
        with contextlib.closing(sqlite3.connect(one)) as conn:
            conn.execute("ATTACH ? AS other", (other,))
            tables, others = ({name for (name,) in conn.execute(f"SELECT name FROM {schema}.sqlite_master WHERE type = 'table'")} for schema in ("main", "other"))
            found = {name: "in one only" for name in tables ^ others}
            made = [(conn.execute(f"PRAGMA {schema}.user_version").fetchone(), sorted(conn.execute(f"SELECT name, tbl_name FROM {schema}.sqlite_master WHERE type = 'index'")),
                     {name: conn.execute(f"PRAGMA {schema}.table_info({name})").fetchall() for name in sorted(tables & others)}) for schema in ("main", "other")]
            if made[0] != made[1]:
                found["how they are made"] = "differs"
            for name in sorted(tables & others):
                only = [conn.execute(f"SELECT * FROM {a}.{name} EXCEPT SELECT * FROM {b}.{name}").fetchall() for a, b in (("main", "other"), ("other", "main"))]
                if name in ("follow_up_records", "plan_history"):  # JSON, whose spacing and order of fields say nothing
                    one, two = ([feed_stories.plain(row) for row in rows] for rows in only)
                    only = [[row for row in one if row not in two], [row for row in two if row not in one]]
                if any(only):
                    found[name] = [len(rows) for rows in only]
            return found

    def same(self, one, other, where):
        found = self.differs(one, other)
        assert not found, f"{where}: {found}"

    def answer(self):
        """The app's Python answers alike from both."""
        folders = []
        for path in (self.python, self.kotlin):
            folders.append(os.path.join(self.folder, "answers", os.path.basename(path)))
            subprocess.run([sys.executable, "-m", "answer_files", self.copy(path, "asked"), folders[-1]], check=True)
        for name in os.listdir(folders[0]):
            if name.endswith(".json") and ".sqlite" not in name:
                one, other = (json.load(open(os.path.join(folder, name))) for folder in folders)
                if name == "insights.json":
                    for answer in (one, other):
                        answer.pop("analysis_generation", None)  # made up anew by each process
                assert one == other, f"{name} differs after turn {self.done['turns']}"
        shutil.rmtree(os.path.join(self.folder, "answers"))
        self.done["answers"] += 1

    # --- The days ---

    def live(self):
        lived, now = self.lived, self.start
        given = bisect.bisect_left([lived.records[i]["_at"] for i in lived.arrivals], now)
        entered = bisect.bisect_left([e[0] for e in lived.entered], now)
        phone = bisect.bisect_left([r[0] for r in lived.phone], now)
        while now < self.end:
            now += FIVE if (now - self.start) // DAY in self.fine else self.step
            zones = lived.told(now)
            new = given
            while new < len(lived.arrivals) and lived.records[lived.arrivals[new]]["_at"] <= now:
                new += 1
            if new > given:
                self.sync(now, [lived.records[i] for i in lived.arrivals[given:new]], zones)
                given = new
            given_phone, upto = phone, bisect.bisect_right([r[0] for r in lived.phone], now - 60, phone)
            if upto > phone:
                self.write(now, "record_glucose", readings_json=[{"t": text(lived.wall(m)), "mgdl": bg and int(bg), "moment": m} for m, bg in lived.phone[phone:upto]], zones_json=zones)
                phone = upto
            while entered < len(lived.entered) and lived.entered[entered][0] <= now:
                self.enter(*lived.entered[entered])
                entered += 1
            if self.rng.random() < 0.02:
                self.by_hand(now, zones)
            self.steps += 1
            if self.steps % self.look == 0:
                self.write(now, "look")
            if self.steps % self.decide == 0:
                self.decision(now)
            if upto > given_phone:
                said = self.ask(op="suggest", files=[self.python, self.kotlin])
                assert said["same"], f"the suggestions differ after write {self.done['writes']}"
                self.done["readings"] += said["known"]
                self.done["carbs on board"] += said["carbs"]
        assert not self.small or self.done["full"], "the disk was never full"
        self.remove(self.kotlin)
        return self.done

    def sync(self, now, new, zones):
        """One pass of ``PumpHistorySync``: a week at a time, each with the day before it, and the requests of one more."""
        lived = self.lived
        moments = [r["moment"] for r in lived.records]
        # What came in the minute before the last sync's newest comes again.
        start = min(r["moment"] for r in new + [r for r in lived.records[bisect.bisect_left(moments, self.through - DAY):] if self.through - 60 < r["_at"] <= self.through])
        self.through = max(r["_at"] for r in new)
        items = [r for r in lived.records[bisect.bisect_left(moments, start - 2 * DAY):bisect.bisect_right(moments, now)] if r["_at"] <= now]
        sent = [s for s in lived.sent if s["t"] <= now * 1000]
        while items and start <= items[-1]["moment"]:
            batch = [{k: v for k, v in r.items() if k != "_at"} for r in items if r["moment"] < start + 7 * DAY and (
                r["moment"] >= start - DAY or r["moment"] >= start - 2 * DAY and r["name"].startswith("LidBolus") and r["name"] != "LidBolusCompleted")]
            self.write(now, "record_pump_history", records_json=batch, zones_json=zones, sent_json=sent)
            start += 7 * DAY

    def enter(self, at, call, args):
        zones = self.lived.told(at)
        if call == "log_carbs":
            t, grams, note = args
            self.write(at, call, wall_time=t, grams=grams, note=note, moment=self.lived.moment(t), zones_json=zones)
        elif call == "answer_prompt":
            kind, t, word, grams = args
            self.write(at, call, detector=kind, anchor_t=t, answer=word, grams=grams)
        else:
            self.write(at, call, settings_json=json.loads(args[0]))

    def by_hand(self, now, zones):
        """What the history does not say was done: carbs on the watch, handed over again until the phone has them, and entries corrected and taken out."""
        with contextlib.closing(sqlite3.connect(self.python)) as conn:
            entries = [id for (id,) in conn.execute("SELECT id FROM carb_entries")]
        what = self.rng.random()
        if what < 0.2:
            self.once(now)
        elif what < 0.6 or not entries:
            at = now - self.rng.randrange(HOUR)
            self.watch.append([f"replayed-{len(self.watch)}", text(self.lived.wall(at)), self.rng.randrange(1, 60), at])
            self.write(now, "log_watch_carbs", entries_json=self.watch[-3:], zones_json=zones)
        elif what < 0.8:
            self.write(now, "change_carbs", entry=self.rng.choice(entries), grams=self.rng.randrange(1, 99) / 2)
        else:
            self.write(now, "take_out_carbs", entry=self.rng.choice(entries))


    def once(self, now):
        """What the app does one time after an update: repairs and fills in stored boluses, and takes the phone's readings out to hand them over again."""
        boluses = [{k: v for k, v in r.items() if k != "_at"} for r in self.lived.records if now - 3 * DAY < r["moment"] and r["_at"] <= now and r["name"].startswith("LidBolus")]
        sent = [s for s in self.lived.sent if s["t"] <= now * 1000]
        self.write(now, "repair_boluses", records_json=boluses)
        self.write(now, "fill_boluses", records_json=boluses, others=False, sent_json=sent)
        self.write(now, "fill_boluses", records_json=[], others=True, sent_json=sent)
        self.write(now, "forget_glucose", times_json=[text(self.lived.wall(m)) for m, _ in self.lived.phone if now - 2 * HOUR < m <= now])

    def decision(self, now):
        """One about a card that is up, or the watched change, whichever is there. Some are refused, by both."""
        self.write(now, "look")
        cards = feed_stories.insights(self.python)["guidance"]["candidates"]
        aside = [subject for subject, *_ in self.table(self.python, "guidance_preferences")["guidance_preferences"]["rows"]]
        # Of a change that has ended, Python takes a second ending and changes nothing; Kotlin refuses it. The app offers neither.
        ended = {id for _, id, record in self.table(self.python, "follow_up_records")["follow_up_records"]["rows"] if "kind" in json.loads(record).get("ending", {})}
        ((_, watched, *_),) = self.table(self.python, "follow_up_frontier")["follow_up_frontier"]["rows"] or [(None, None)]
        watched = None if watched in ended else watched
        what = self.rng.choice(["snooze", "done"] * bool(cards) + ["restore"] * bool(aside) + ["end_trial"] * bool(watched) or [None])
        if what is None:
            return
        refused = self.done["refused"]
        if what in ("snooze", "done"):
            card = self.rng.choice([c for c in cards if what == "snooze" or c["subject"].startswith("setting")] or cards)
            self.write(now, what, subject=card["subject"], state_token=card["state_token"])
        elif what == "restore":
            self.write(now, what, subject=self.rng.choice(aside))
        else:
            self.write(now, what, trial_id=watched)
        self.done[what] += refused == self.done["refused"]


def decisions(source, folder):
    """The made-up decisions, by Python and Kotlin in turns, each of them first once."""
    def lived(name, first):
        path = os.path.join(folder, f"{name}.sqlite")
        shutil.copyfile(source, path)
        turns, by = [first], {}

        def turn(real, call):
            def write(path, *args):
                turns[0] += 1
                kotlins = turns[0] % 2
                if not kotlins or name == "python":
                    return real(path, *args)
                named = list(inspect.signature(real).bind(path, *args).arguments.items())[1:]
                given = {k: json.loads(v) if k.endswith("_json") else v for k, v in named if k != "tz"}
                given["now"] = feed_stories.Clock.at.astimezone(ZoneInfo(feed_stories.Days.tz)).replace(tzinfo=None).isoformat()
                by[call] = by.get(call, 0) + 1
                said = Replay.ask(op="write", file=path, call=call, given=given)
                if "failed" in said:
                    assert said["failed"] == "IllegalStateException", f"{call}: {said}"
                    raise server.Refused(409, call)
            return write

        with contextlib.ExitStack() as patches:
            patches.enter_context(mock.patch.object(engine_store, "datetime", feed_stories.Clock))
            for home, calls in ((server, ("done", "snooze", "restore", "end_trial")), (feed, ("record_settings", "record_glucose")), (feed_stories, ("look",))):
                for call in calls:
                    patches.enter_context(mock.patch.object(home, call, turn(getattr(home, call), call)))
            return feed_stories.decisions(path), by

    os.environ["TIMEZONE_NAME"] = feed_stories.Days.tz
    alone, _ = lived("python", 0)
    done = {}
    for first in (0, 1):
        shown, by = lived(f"turns-{first}", first)
        for n, (one, other) in enumerate(zip(alone, shown)):
            assert one == other, f"Insights shows something else at {n}, in {[k for k in one if one[k] != other.get(k)]}"
        for call, times in by.items():
            done[call] = done.get(call, 0) + times
    return done


if __name__ == "__main__":
    if sys.argv[1] == "decisions":
        done = decisions(*sys.argv[2:4])
    else:
        options = dict(option.split("=") for option in sys.argv[3:])
        done = Replay(*sys.argv[1:3], **{k: v if k in ("fine", "small") else int(v) for k, v in options.items()}).live()
    print("done " + json.dumps(done), flush=True)
