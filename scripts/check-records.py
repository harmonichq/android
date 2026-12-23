#!/usr/bin/env python3
"""Whether what the phone recorded reached the places that use it. Run it before an install and after.

    scripts/check-records.py            copies the app's data off the phone, checks it, deletes the copy
    scripts/check-records.py <folder>   checks a copy that has the app's own folders in it

It compares the pump's own history, the bolus request log and the phone's glucose readings with
Harmonic's store, field by field where a reader needs the field, and prints one line for each kind:
how many there are, how many reached their readers, and what is new since the last run. It only
reads, from the phone and from the copy. With more than one phone connected, set ANDROID_SERIAL.

Exit status: 0, only gaps that have an issue (KNOWN); 1, a new gap; 2, the check could not be made.
When an issue is fixed, take its line out of KNOWN in the same pull request: from then on that gap fails.
If the fix is in a reader and leaves the records as they are (327 and 328 can be), change or take out the
comparison too.

What it does not see: carbs entered on the phone that were never saved, since the carb log is their
only record; anything the engine or a screen leaves out of a record that was stored whole; and what a
running app holds in memory. "All reached" means the comparisons below and no more.

The last run is kept outside the repository: counts, and the numbers of the records in a gap. No
dose, carbs, glucose or time is in it.
"""

import argparse
import json
import os
import sqlite3
import struct
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from collections import namedtuple
from datetime import datetime, timedelta, timezone

APP = "com.harmonichq.android"
LAST_RUN = os.path.expanduser("~/Library/Application Support/Harmonic/check-records.json")

HISTORY = "databases/pumpdata_historylog"
GLUCOSE = "databases/harmonic-glucose.db"
STORE = "files/harmonic/harmonic.sqlite"
REQUESTS = "files/harmonic-bolus/requests.log"
SUGGESTIONS = "files/harmonic-suggestions/runs.jsonl"
PRE_BOLUSES = "files/harmonic-prebolus/runs.jsonl"
PREFS = "shared_prefs/harmonic-data.xml"
GLUCOSE_MARK = "shared_prefs/harmonic-glucose-mark.xml"

# The gaps that have an issue, by the kind's name below.
KNOWN = {
    "carbs from the watch": 318,
    "app boluses with their settings": 323,
    "extended boluses, whole": 324,
    "boluses with their on board": 325,
    "basal with a programmed rate": 327,
    "boluses Overview can file": 328,
    "settings that name a real profile": 329,
}

_2008 = datetime(2008, 1, 1)
_1970 = datetime(1970, 1, 1)
# The sync runs every five minutes. A record it has not handed over after this long is stuck.
STUCK_MS = 30 * 60 * 1000


class CannotCheck(Exception):
    pass


# One comparison: `total` records, and by key those that did not reach their reader. `waiting` came
# after the app's last sync, so they are not late yet.
Kind = namedtuple("Kind", "name total missing waiting")


def u16(cargo, at):
    return struct.unpack_from("<H", cargo, at)[0]


def u32(cargo, at):
    return struct.unpack_from("<I", cargo, at)[0]


def f32(cargo, at):
    return struct.unpack_from("<f", cargo, at)[0]


def close(a, b, by=0.0011):
    return a is not None and b is not None and abs(a - b) <= by


class Copy:
    """One copy of the app's data."""

    def __init__(self, folder):
        self.folder = folder
        self.history = self._open(HISTORY)
        self.store = self._open(STORE)
        self.glucose = self._open(GLUCOSE)
        self.prefs = self._prefs(PREFS)
        self.synced_ms = int(self.prefs.get("pumpAddedThroughMs", 0))
        self.glucose_mark = int(self._prefs(GLUCOSE_MARK).get("glucoseMark", 0))
        self.drifts, self.offsets = self._clock(self.prefs.get("pumpClock", ""))
        # The last line for a request is what became of it.
        self.requests = {}
        for line in self._lines(REQUESTS):
            fields = line.split("\t")
            if len(fields) != 14:
                raise CannotCheck(f"{REQUESTS} has a line this script cannot read")
            self.requests[fields[1]] = fields
        if self.history.execute("SELECT count(DISTINCT pumpSid) FROM pumpdata_historylog").fetchone()[0] != 1:
            raise CannotCheck("the history is not of one pump, and this script tells records apart by their number alone")

    def _path(self, name):
        path = os.path.join(self.folder, name)
        if not os.path.exists(path):
            raise CannotCheck(f"{name} is not in the copy")
        return path

    def _open(self, name):
        db = sqlite3.connect(self._path(name))
        db.execute("PRAGMA query_only = ON")
        if db.execute("PRAGMA integrity_check").fetchone()[0] != "ok":
            raise CannotCheck(f"{name} was not copied whole")
        return db

    def _prefs(self, name):
        return {e.get("name"): e.get("value", e.text) for e in ET.parse(self._path(name)).getroot()}

    def _lines(self, name):
        # The app makes a log with its first line, so one that is missing is empty. A last line with no end
        # was cut short, by a stop or by this copy, and the app drops it too.
        path = os.path.join(self.folder, name)
        if not os.path.exists(path):
            return []
        with open(path, encoding="utf-8") as f:
            return [line.rstrip("\n") for line in f if line.endswith("\n") and line.strip()]

    def json_lines(self, name):
        """The lines of a record the app keeps; it passes over one it cannot read, and so does this."""
        out = []
        for line in self._lines(name):
            try:
                out.append(json.loads(line))
            except ValueError:
                pass
        return out

    @staticmethod
    def _clock(text):
        """`PumpClock.encode()`: how far the pump's clock was behind from each pump time on, and the phone's
        offset from UTC from each moment on."""
        parts = text.split("|") + ["", "", ""]
        rows = lambda part: [tuple(int(n) for n in row.split(":")) for row in part.split(";") if ":" in row]
        return rows(parts[0]), [(since, offset) for since, _, offset in rows(parts[2])]

    def on_phone_clock(self, pump_sec):
        """A pump time as the store keeps it: on the phone's wall clock."""
        behind = [seconds for since, seconds in self.drifts if since <= pump_sec]
        return _2008 + timedelta(seconds=pump_sec + (behind[-1] if behind else 0))

    def phone_wall(self, epoch_sec):
        if not self.offsets:
            raise CannotCheck("the phone's time zone is not in the copy")
        offset = ([o for since, o in self.offsets if since <= epoch_sec] or [self.offsets[0][1]])[-1]
        return _1970 + timedelta(seconds=epoch_sec + offset)

    def records(self, *types):
        """(sequence number, type, cargo, pump time, stored at), in the pump's order."""
        marks = ",".join("?" * len(types))
        return self.history.execute(
            f"SELECT seqId, typeId, cargo, pumpTimeSec, addedTime FROM pumpdata_historylog WHERE typeId IN ({marks}) ORDER BY seqId", types).fetchall()

    def rows(self, sql):
        cursor = self.store.execute(sql)
        names = [c[0] for c in cursor.description]
        return [dict(zip(names, row)) for row in cursor]


def boluses(copy):
    """The pump's completed boluses, each with what its request records say, by sequence number."""
    asked, done = {}, {}
    for seq, kind, cargo, at, added in copy.records(20, 55, 64, 65, 66):
        if kind == 20:
            done[seq] = dict(id=u16(cargo, 12), delivered=f32(cargo, 18), at=at, added=added)
            continue
        of = asked.setdefault(u16(cargo, 10), {})
        if kind == 55:
            of["on_board"] = f32(cargo, 14)
        elif kind == 64:
            of["carbs"] = u16(cargo, 14)
        elif kind == 65:
            of["options"] = cargo[12]
        else:
            of["split"] = True
    return {seq: {**asked.get(b["id"], {}), **b} for seq, b in done.items()}


def kind(name, records, reached, synced_ms=None):
    """`records` is {key: stored at, or None}; `reached(key)` whether its reader has it."""
    missing, waiting = [], 0
    for key, added in records.items():
        if reached(key):
            continue
        if synced_ms is not None and added is not None and added > synced_ms:
            waiting += 1
        else:
            missing.append(str(key))
    return Kind(name, len(records), missing, waiting)


def checks(copy, reached_before):
    """Every comparison, in the order printed. `reached_before`: the keys of watch carbs an earlier run
    found in the carb log, which may have been removed on Day since."""
    out = []
    synced = copy.synced_ms
    pump = boluses(copy)
    stored = {r["seq_num"]: r for r in copy.rows("SELECT * FROM bolus_events")}
    added = lambda seqs: {seq: pump[seq]["added"] for seq in seqs}

    def at_its_time(row, at):
        return row is not None and abs(datetime.fromisoformat(row["t"]) - copy.on_phone_clock(at)) <= timedelta(seconds=5)

    out.append(kind("boluses", added(pump), lambda s: at_its_time(stored.get(s), pump[s]["at"]) and close(stored[s]["insulin"], pump[s]["delivered"]), synced))

    # What the request records say is lost when a bolus is made anew without them (#170).
    whole = [s for s, b in pump.items() if s in stored and "carbs" in b and "options" in b and "split" in b]
    out.append(kind("boluses with their carbs", added(whole), lambda s: (stored[s]["carbs"] or 0) == pump[s]["carbs"]
                    and stored[s]["bolus_options"] == pump[s]["options"] and stored[s]["food_insulin"] is not None, synced))

    carbs = [s for s in whole if pump[s]["carbs"] > 0 and pump[s]["delivered"] > 0]
    settings = lambda s: None not in (stored[s]["carb_ratio"], stored[s]["isf"], stored[s]["target_bg"])
    # 4 is a bolus sent over Bluetooth, the app's; the pump's own get a line apart, which has no known gap.
    out.append(kind("app boluses with their settings", added(s for s in carbs if pump[s]["options"] == 4), settings))
    out.append(kind("pump boluses with their settings", added(s for s in carbs if pump[s]["options"] != 4), settings))

    known = [s for s in whole if pump[s].get("on_board") is not None]
    out.append(kind("boluses with their on board", added(known), lambda s: close(stored[s]["pump_iob"], pump[s]["on_board"], 0.1)))

    extended = {r["seq_num"]: r for r in stored.values() if (r["standard_percent"] or 100) < 100 and r["completion"] == "Completed"}
    out.append(kind("extended boluses, whole", dict.fromkeys(extended), lambda s: (extended[s]["insulin"] or 0) >= (extended[s]["food_insulin"] or 0) + (extended[s]["correction_insulin"] or 0) - 0.05))

    given = [s for s in pump if s in stored and pump[s]["delivered"] > 0]
    out.append(kind("boluses Overview can file", added(given), lambda s: stored[s]["bolus_options"] in (0, 1, 2, 3, 6)))

    out += requests(copy, pump)

    entries = {r["t"] for r in copy.rows("SELECT t FROM carb_entries")}
    watch = {id: f for id, f in copy.requests.items() if f[2] == "CARBS" and f[4] == "LOGGED"}
    in_log = lambda id: any((copy.phone_wall(int(watch[id][3])) + timedelta(seconds=s)).strftime("%Y-%m-%d %H:%M:%S") in entries for s in (-1, 0, 1))
    out.append(kind("carbs from the watch", dict.fromkeys(watch), lambda id: in_log(id) or id in reached_before))

    # The pump writes the carbs of a bolus twice, and once more each time they are changed before it.
    asked_at = [at for _, _, _, at, _ in copy.records(64)]
    entered = {seq: at for seq, _, _, at, _ in copy.records(48)}
    out.append(kind("carbs entered on the pump", dict.fromkeys(entered), lambda s: any(abs(entered[s] - at) <= 60 for at in asked_at)))

    out += the_rest(copy, at_its_time, synced)
    return out, [id for id in watch if in_log(id) or id in reached_before]


def requests(copy, pump):
    """The app's own files against the pump's history and each other."""
    ids = {b["id"] for b in pump.values()}
    newest = max((at for _, _, _, at, _ in copy.records(279)), default=0)
    sent = {id: f for id, f in copy.requests.items() if f[2] == "BOLUS" and f[8]}
    # One asked for after the newest basal record can still be on its way. Both on the phone's clock.
    late = {id: copy.phone_wall(int(f[3])) > copy.on_phone_clock(newest) for id, f in sent.items()}
    in_history = lambda id: int(sent[id][8]) in ids
    out = [Kind("boluses the app sent", len(sent), [id for id in sent if not in_history(id) and not late[id]],
                sum(late[id] and not in_history(id) for id in sent))]
    delivered = [r["bolusId"] for r in copy.json_lines(SUGGESTIONS) if r.get("kind") == "delivered" and r.get("outcome") == "sent"]
    out.append(kind("suggestions delivered", dict.fromkeys(delivered), lambda id: id in copy.requests))
    marks = [r["id"] for r in copy.json_lines(PRE_BOLUSES) if r.get("kind") in ("start", "finish")]
    out.append(kind("pre-boluses", dict.fromkeys(marks), lambda id: id in copy.requests))
    return out


def the_rest(copy, at_its_time, synced):
    out = []
    basal = {seq: (cargo, at, added) for seq, _, cargo, at, added in copy.records(279)}
    rows = {r["seq_num"]: r for r in copy.rows("SELECT * FROM basal_events")}
    times = lambda records: {seq: r[-1] for seq, r in records.items()}
    out.append(kind("basal", times(basal), lambda s: at_its_time(rows.get(s), basal[s][1]) and close(rows[s]["basal_rate"], u16(basal[s][0], 14) / 1000), synced))
    # The engine stores the pump's "no value" as none. The forecast, which reads the history itself, takes it as a rate.
    out.append(kind("basal with a programmed rate", dict.fromkeys(rows), lambda s: rows[s]["profile_basal_rate"] is not None))

    # Site changes, suspends, and sleep and exercise as they start. Their ends (12, 229 to normal) have no reader.
    events = {seq: (at, added) for seq, type_, cargo, at, added in copy.records(11, 33, 61, 63, 229) if type_ != 229 or cargo[10] in (1, 2)}
    rows_e = {r["seq_num"]: r for r in copy.rows("SELECT * FROM pump_events")}
    out.append(kind("site changes, suspends, modes", times(events), lambda s: at_its_time(rows_e.get(s), events[s][0]), synced))

    readings = {datetime.fromisoformat(r["t"]): r["bg"] for r in copy.rows("SELECT t, bg FROM cgm_readings")}
    pumps = {}
    for seq, _, cargo, at, added in copy.records(256, 399):
        value = u16(cargo, 16) if u16(cargo, 10) == 0 else None
        pumps[seq] = (copy.on_phone_clock(u32(cargo, 18) or at), value, added)
    second = timedelta(seconds=1)
    near = lambda t, ago, ahead: any(t + second * s in readings for s in range(-ago, ahead + 1))
    has = lambda t, value: any(t + second * s in readings and readings[t + second * s] == value for s in range(-5, 6))
    out.append(kind("glucose from the pump", times(pumps), lambda s: has(*pumps[s][:2]), synced))

    # The store keeps one reading of a moment, the pump's if it has one, whose time can be 4 minutes before the phone's.
    phone = dict(copy.glucose.execute("SELECT number, time_ms FROM readings WHERE number <= ?", (copy.glucose_mark,)))
    newer = copy.glucose.execute("SELECT count(*) FROM readings WHERE number > ?", (copy.glucose_mark,)).fetchone()[0]
    found = kind("glucose from the phone", dict.fromkeys(phone), lambda n: near(copy.phone_wall(phone[n] // 1000), 240, 150))
    out.append(found._replace(total=found.total + newer, waiting=newer))

    since = min((t for t, _, _ in pumps.values()), default=datetime.max)
    in_time = sorted(t for t in readings if t >= since)
    twice = [str(n) for n, (a, b) in enumerate(zip(in_time, in_time[1:])) if b - a < timedelta(minutes=2)]
    out.append(Kind("glucose kept once", len(in_time), twice, 0))

    captures = {}
    for r in copy.rows("SELECT captured_at, idp, active_idp FROM profile_settings"):
        captures.setdefault(r["captured_at"], (r["active_idp"], set()))[1].add(r["idp"])
    out.append(kind("settings that name a real profile", dict.fromkeys(captures), lambda t: captures[t][0] in captures[t][1]))
    # The mark says which change the last capture covers. Without one, the change is still to be read.
    covered = int(copy.prefs.get("settingsChangeSeq", -1))
    changes = {seq: added for seq, _, _, _, added in copy.records(57, 68, 69, 70, 235)}
    out.append(kind("settings changes", changes, lambda s: s <= covered, synced))

    out.append(holes(copy))
    out.append(stuck(copy, synced))
    return out


def holes(copy):
    """Records the pump numbered and the phone never got, since the history became whole: the fetcher
    first reads single records far back, which are left out."""
    seqs = [s for (s,) in copy.history.execute("SELECT seqId FROM pumpdata_historylog ORDER BY seqId")]
    runs, start = [], 0
    for i in range(1, len(seqs) + 1):
        if i == len(seqs) or seqs[i] != seqs[i - 1] + 1:
            runs.append((seqs[start], seqs[i - 1]))
            start = i
    while len(runs) > 1 and runs[0][0] == runs[0][1]:
        runs.pop(0)
    lost = [n for a, b in zip(runs, runs[1:]) for n in range(a[1] + 1, b[0])]
    return Kind("pump records with no hole", sum(b - a + 1 for a, b in runs) + len(lost), [str(n) for n in lost], 0)


def stuck(copy, synced):
    """The app hands the pump's history over every five minutes, and marks how far it got."""
    late = copy.history.execute("SELECT count(*) FROM pumpdata_historylog WHERE typeId IN (20, 279, 399, 256) AND addedTime > ?", (synced,)).fetchone()[0]
    newest = copy.history.execute("SELECT max(addedTime) FROM pumpdata_historylog").fetchone()[0] or 0
    return Kind("history handed over in time", 1, ["the sync has stopped"] if late and newest - synced > STUCK_MS else [], 0)


def report(kinds, last):
    """Prints a line for each kind; returns the names of those with a new gap."""
    seen = last.get("kinds", {})
    print(f"{'':36}{'there':>7}{'reached':>9}  since the last run")
    new_gaps = []
    for k in kinds:
        before = seen.get(k.name)
        missing = len(k.missing)
        said = []
        if before is not None:
            fresh = len(set(k.missing) - set(before["missing"]))
            said.append(f"{k.total - before['total']:+d}" + (f", {fresh} not reached" if fresh else ""))
        if k.waiting:
            said.append(f"{k.waiting} waiting for the next sync")
        if missing and k.name in KNOWN:
            said.append(f"known, #{KNOWN[k.name]}")
        elif missing:
            new_gaps.append(k.name)
            said.append("NEW GAP: " + ", ".join(k.missing[-3:]))
        elif k.name in KNOWN:
            said.append(f"none left of #{KNOWN[k.name]}")
        print(f"{k.name:36}{k.total:7}{k.total - missing - k.waiting:9}  {'; '.join(said)}")
    # Fewer than last time is a loss of its own: the app trims none of these. Only a glucose reading can be
    # replaced by a better one of the same moment.
    shrunk = [k.name for k in kinds if k.name in seen and k.total < seen[k.name]["total"] and not k.name.startswith("glucose")]
    for name in shrunk:
        print(f"\nNEW GAP: fewer {name} than at the last run. Something was lost, or another phone or an older copy was checked.")
    return new_gaps + shrunk


def adb(*args):
    done = subprocess.run(["adb", *args], capture_output=True, stdin=subprocess.DEVNULL)
    if done.returncode:
        raise CannotCheck("adb: " + (done.stderr.decode().strip() or "failed"))
    return done.stdout


def fetch(folder):
    """Copies what the check reads off the phone, without writing there."""
    def names(directory):
        return set(adb("exec-out", "run-as", APP, "ls", directory).decode().split())

    def size_and_time(name):
        return adb("exec-out", "run-as", APP, "stat", "-c", "%s %y", name)

    def get(name):
        path = os.path.join(folder, name)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "wb") as f:
            f.write(adb("exec-out", "run-as", APP, "cat", name))

    for db in (HISTORY, GLUCOSE, STORE):
        # The app may write between the two files, so they are copied again until neither changed.
        for _ in range(8):
            files = [db] + ([db + "-wal"] if os.path.basename(db) + "-wal" in names(os.path.dirname(db)) else [])
            before = [size_and_time(f) for f in files]
            for f in files:
                get(f)
            if before == [size_and_time(f) for f in files]:
                break
        else:
            raise CannotCheck(f"{db} kept changing while it was copied; try again")
    folders = names("files")
    for name in (REQUESTS, SUGGESTIONS, PRE_BOLUSES, PREFS, GLUCOSE_MARK):
        if name.startswith("shared_prefs") or name.split("/")[1] in folders:
            get(name)


def run(folder, last_run):
    last = {}
    if os.path.exists(last_run):
        with open(last_run) as f:
            last = json.load(f)
    kinds, reached = checks(Copy(folder), set(last.get("watch carbs reached", [])))
    new_gaps = report(kinds, last)
    if new_gaps:
        # Not kept, so the next run compares with the last good one and says the same again.
        print(f"\nNEW GAP in: {', '.join(new_gaps)}. Do not install until it is explained or has an issue in KNOWN.")
        return 1
    os.makedirs(os.path.dirname(os.path.abspath(last_run)), exist_ok=True)
    with open(last_run, "w") as f:
        json.dump({"kinds": {k.name: {"total": k.total, "missing": k.missing} for k in kinds}, "watch carbs reached": reached}, f)
    print("\nNo new gap.")
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("folder", nargs="?", help="a copy of the app's data; without it, one is made from the phone and deleted after")
    parser.add_argument("--last-run", default=LAST_RUN, help="where the last run is kept")
    args = parser.parse_args(argv)
    try:
        if args.folder:
            return run(args.folder, args.last_run)
        with tempfile.TemporaryDirectory(prefix="harmonic-check-") as folder:
            fetch(folder)
            return run(folder, args.last_run)
    except (CannotCheck, OSError, sqlite3.Error, ValueError, LookupError) as e:
        print(f"NOT CHECKED: {type(e).__name__}: {e}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
