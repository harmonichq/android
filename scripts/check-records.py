#!/usr/bin/env python3
"""Whether what the phone recorded reached the places that use it. Run it before an install and after.

    scripts/check-records.py            copies the app's data off the phone, checks it, deletes the copy
    scripts/check-records.py <folder>   checks a copy that has the app's own folders in it

It compares the pump's own history, the bolus request log and the phone's glucose readings with
Harmonic's store, field by field where a reader needs the field, and prints one line for each kind:
how many there are, how many reached their readers, and what is new since the last run. It writes
nothing to the phone or to a record. With more than one phone connected, set ANDROID_SERIAL.

Exit status: 0, only gaps that have an issue (KNOWN); 1, a new gap; 2, the check could not be made;
3, the app on the phone is not a debug build, and Android lets nobody read such an app's files.
When an issue is fixed, take its line out of KNOWN in the same pull request: from then on that gap fails.
If the fix leaves the records as they are, or only mends new ones (328 and 330 can be), change or
take out the comparison too.

What it does not see: carbs entered on the phone that were never saved, since the carb log is their
only record; carbs entered on the pump for a bolus that was not given; the pump's insulin on board
records (type 16) and Libre readings (372); a phone reading whose time was kept and its glucose
changed; anything the engine or a screen leaves out of a record that was stored whole; and what a
running app holds in memory. "All reached" means the comparisons below and no more.

The last run is kept outside the repository: counts, and the numbers of the records in a gap. No
dose, carbs, glucose or time is in it.
"""

import argparse
import bisect
import json
import os
import sqlite3
import struct
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from collections import namedtuple
from datetime import datetime, timedelta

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
KNOWN = {}

_2008 = datetime(2008, 1, 1)
_1970 = datetime(1970, 1, 1)
# The sync runs every five minutes, and a reconnected pump's history is fetched in a few. What the app
# still has not done after this long is not late but stuck.
STUCK_MS = 30 * 60 * 1000


class CannotCheck(Exception):
    pass


class NotReadable(CannotCheck):
    """The app on the phone is not a debug build."""


# One comparison: `total` records, and by key those that did not reach their reader. `waiting` are
# so new that the app can still be about to hand them over.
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
        self.newest_ms = self.history.execute("SELECT max(addedTime) FROM pumpdata_historylog").fetchone()[0] or 0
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
        # A last line with no end was cut short, by a stop or by this copy, and the app drops it too.
        with open(self._path(name), encoding="utf-8") as f:
            return [line.rstrip("\n") for line in f if line.endswith("\n") and line.strip()]

    def json_lines(self, name):
        """The lines of a record the app makes with its first line, so one that is missing is empty. The app
        passes over a line it cannot read, and so does this."""
        out = []
        if not os.path.exists(os.path.join(self.folder, name)):
            return out
        for line in self._lines(name):
            try:
                out.append(json.loads(line))
            except ValueError:
                pass
        return out

    @staticmethod
    def _clock(text):
        """`PumpClock.encode()`: how far the pump's clock was behind from each pump time on, and the phone's
        offset from UTC: (first measured, last measured, offset)."""
        parts = text.split("|") + ["", "", ""]
        rows = lambda part: [tuple(int(n) for n in row.split(":")) for row in part.split(";") if ":" in row]
        return rows(parts[0]), rows(parts[2])

    def on_phone_clock(self, pump_sec):
        """A pump time as the store keeps it: on the phone's wall clock."""
        behind = [seconds for since, seconds in self.drifts if since <= pump_sec]
        return _2008 + timedelta(seconds=pump_sec + (behind[-1] if behind else 0))

    def phone_wall(self, epoch_sec):
        if not self.offsets:
            raise CannotCheck("the phone's time zone is not in the copy")
        offset = ([o for since, _, o in self.offsets if since <= epoch_sec] or [self.offsets[0][2]])[-1]
        return _1970 + timedelta(seconds=epoch_sec + offset)

    def possible(self, wall):
        """The times a record can have in the store. Where the phone's clock was put forward or back, an hour
        is skipped or comes twice, and a record in it can be stored on either side."""
        out = [wall]
        for (_, until, before), (since, _, after) in zip(self.offsets, self.offsets[1:]):
            sec = (wall - _1970).total_seconds()
            if until + min(before, after) <= sec <= since + max(before, after):
                out += [wall + timedelta(seconds=after - before), wall - timedelta(seconds=after - before)]
        return out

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
    """The pump's completed boluses, each with what its request records say, by sequence number. An extended one has all
    that it gave so far, and one with nothing at once goes by the start of its later part (#324)."""
    asked, done, later, progress, ended = {}, {}, {}, {}, {}
    for seq, kind, cargo, at, added in copy.records(20, 21, 55, 59, 64, 65, 66, 280):
        if kind in (20, 21):
            of = dict(id=u16(cargo, 12), delivered=f32(cargo, 18), at=at, added=added)
            if kind == 20:
                done[seq] = of
            else:
                ended[of["id"]] = of
            continue
        if kind == 59:
            later[seq] = dict(id=u16(cargo, 10), delivered=0, at=at, added=added)
            continue
        if kind == 280:
            if u16(cargo, 18):
                progress[u16(cargo, 10)] = dict(at_once=u16(cargo, 16), given=u16(cargo, 24) / 1000, added=added)
            continue
        of = asked.setdefault(u16(cargo, 10), {})
        if kind == 55:
            of["on_board"] = f32(cargo, 14)
        elif kind == 64:
            of["carbs"], of["asked"] = u16(cargo, 14), at
        elif kind == 65:
            of["options"] = cargo[12]
        else:
            of["split"] = True
    all_later = {id for id, p in progress.items() if not p["at_once"]}
    done = {seq: b for seq, b in done.items() if b["id"] not in all_later} | {seq: b for seq, b in later.items() if b["id"] in all_later}
    for b in done.values():
        end, so_far = ended.get(b["id"]), progress.get(b["id"])
        if end or so_far:
            b.update(delivered=b["delivered"] + end["delivered"] if end else max(b["delivered"], so_far["given"]),
                     added=max(r["added"] for r in (b, end, so_far) if r), extended=True)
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
        return row is not None and any(abs(datetime.fromisoformat(row["t"]) - t) <= timedelta(seconds=5) for t in copy.possible(copy.on_phone_clock(at)))

    out.append(kind("boluses", added(pump), lambda s: at_its_time(stored.get(s), pump[s]["at"]) and close(stored[s]["insulin"], pump[s]["delivered"]), synced))

    # What the request records say is lost when a bolus is made anew without them (#170).
    whole = [s for s, b in pump.items() if s in stored and "carbs" in b and "options" in b and "split" in b]
    out.append(kind("boluses with their carbs", added(whole), lambda s: (stored[s]["carbs"] or 0) == pump[s]["carbs"]
                    and stored[s]["bolus_options"] == pump[s]["options"] and stored[s]["food_insulin"] is not None, synced))

    carbs = [s for s in whole if pump[s]["carbs"] > 0 and pump[s]["delivered"] > 0]
    settings = lambda s: None not in (stored[s]["carb_ratio"], stored[s]["isf"], stored[s]["target_bg"])
    # 4 is a bolus sent over Bluetooth, the app's; the pump's own get a line apart, which has no known gap.
    # The app fills those in from the captures of the pump's settings, where they are certain.
    certain = settled(copy)
    out.append(kind("app boluses with their settings", added(s for s in carbs if pump[s]["options"] == 4 and certain(stored[s]["t"], pump[s]["at"] - pump[s]["asked"])), settings))
    out.append(kind("pump boluses with their settings", added(s for s in carbs if pump[s]["options"] != 4), settings))

    known = [s for s in whole if pump[s].get("on_board") is not None]
    out.append(kind("boluses with their on board", added(known), lambda s: close(stored[s]["pump_iob"], pump[s]["on_board"], 0.1)))

    # Whether their later part is in them. How much they gave is compared with the rest's.
    extended = [s for s in pump if s in stored and pump[s].get("extended")]
    out.append(kind("extended boluses, whole", added(extended), lambda s: stored[s]["extended"] == 1, synced))

    given = [s for s in pump if s in stored and pump[s]["delivered"] > 0]
    out.append(kind("boluses Overview can file", added(given), lambda s: stored[s]["bolus_options"] in (0, 1, 2, 3, 4, 5, 6)))

    # A pre-bolus has no carbs either, and is for food; so is a suggestion that all went below the usual target after one (#399). One he typed where the panel worked out none corrects nothing.
    starts = {r["id"] for r in copy.json_lines(PRE_BOLUSES) if r.get("kind") == "start"}
    of_his_own = {r["bolusId"] for r in copy.json_lines(SUGGESTIONS) if r.get("what") == "panel" and r["offered"] == 0}
    below = {r["bolusId"] for r in copy.json_lines(SUGGESTIONS) if r.get("belowTarget") and r["belowTarget"] >= r["hundredths"]}
    others = {int(f[8]) for id, f in copy.requests.items() if id in starts | of_his_own | below and f[8]}
    corrections = [s for s in whole if pump[s]["options"] == 4 and not pump[s]["carbs"] and pump[s]["delivered"] > 0 and pump[s]["id"] not in others]
    out.append(kind("app corrections marked as one", added(corrections), lambda s: (stored[s]["correction_insulin"] or 0) > 0))

    gaps = holes(copy)
    out += requests(copy, pump, bool(gaps.waiting))

    entries = {r["t"] for r in copy.rows("SELECT t FROM carb_entries")}
    watch = {id: f for id, f in copy.requests.items() if f[2] == "CARBS" and f[4] == "LOGGED"}
    in_log = lambda id: any((copy.phone_wall(int(watch[id][3])) + timedelta(seconds=s)).strftime("%Y-%m-%d %H:%M:%S") in entries for s in (-1, 0, 1))
    # The store keeps which it has put in the carb log, whatever Day has done with them since (#318). An app from before that has no such table.
    copied = {r["request"] for r in copy.rows("SELECT request FROM watch_carbs")} if copy.rows("SELECT 1 FROM sqlite_master WHERE name = 'watch_carbs'") else set()
    reached = {id for id in watch if in_log(id) or id in copied or id in reached_before}
    out.append(kind("carbs from the watch", dict.fromkeys(watch), lambda id: id in reached))

    out += the_rest(copy, at_its_time, synced)
    out += [gaps, stuck(copy)]
    return out, sorted(reached)


def settled(copy):
    """Whether the pump's settings are certain for a bolus that ended at a time, so many seconds after it was asked
    for: the capture before it was and the one after it ended say the same. A meal
    from before the first capture never gets any, nor one with a change between the two or the phone's clock
    put back there, and one since the last capture gets them at the next. A capture that names no real
    profile (#65) says nothing."""
    captures = {}
    for r in copy.rows("SELECT captured_at, idp, active_idp, segments_json FROM profile_settings ORDER BY captured_at, idp"):
        captures.setdefault(r["captured_at"], []).append((r["idp"], r["active_idp"], r["segments_json"]))
    captures = [(at, said) for at, said in captures.items() if any(idp == active for idp, active, _ in said)]
    times = [at for at, _ in captures]
    back = [tuple(str(_1970 + timedelta(seconds=since + offset)) for offset in (after, before))
            for (_, _, before), (since, _, after) in zip(copy.offsets, copy.offsets[1:]) if after < before]

    def certain(ended, seconds):
        before = bisect.bisect_right(times, str(datetime.fromisoformat(ended) - timedelta(seconds=seconds))) - 1
        after = bisect.bisect_right(times, ended)
        return (0 <= before and after < len(times) and captures[before][1] == captures[after][1]
                and not any(start <= times[after] and end >= times[before] for start, end in back))
    return certain


def requests(copy, pump, fetching):
    """The app's own files against the pump's history and each other. `fetching`: the history is still coming in."""
    ids = {b["id"] for b in pump.values()}
    # The pump may never have had any other, and it keeps the number it was to have. A canceled one was there
    # if the pump said how much of it was given.
    sent = {id: f for id, f in copy.requests.items() if f[2] == "BOLUS" and f[8] and (f[4] == "SENT" or f[4] == "CANCELED" and f[10] or int(f[8]) in ids)}
    lost = [id for id, f in sent.items() if int(f[8]) not in ids]
    late = [id for id in lost if fetching or copy.newest_ms - int(sent[id][3]) * 1000 <= STUCK_MS]
    out = [Kind("boluses the app sent", len(sent), [id for id in lost if id not in late], len(late))]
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
    # 65535 is the pump's "no value", which the store keeps as none; the forecast then takes the scheduled rate.
    programmed = lambda s: None if u16(basal[s][0], 16) == 0xFFFF else u16(basal[s][0], 16) / 1000
    out.append(kind("programmed basal rates", times({s: r for s, r in basal.items() if s in rows}),
                    lambda s: rows[s]["profile_basal_rate"] is None if programmed(s) is None else close(rows[s]["profile_basal_rate"], programmed(s))))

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
    # An hour that comes twice has two readings for a time, and the store one: which, is not told.
    has = lambda t, value: (any(t + second * s in readings and readings[t + second * s] == value for s in range(-5, 6))
                            if copy.possible(t) == [t] else any(near(p, 150, 150) for p in copy.possible(t)))
    out.append(kind("glucose from the pump", times(pumps), lambda s: has(*pumps[s][:2]), synced))

    # The store keeps one reading of a moment, the pump's if it has one, whose time can be 4 minutes before the phone's.
    # A reading the pump's history replaces gets a new number and keeps its old arrival: it came when its neighbors did.
    phone = {n: (t, arrived) for n, t, arrived in copy.glucose.execute("SELECT number, time_ms, max(arrived_ms) OVER (ORDER BY number) FROM readings")}
    newest = max((arrived for _, arrived in phone.values()), default=0)
    lost, late = [], 0
    for n, (t, arrived) in phone.items():
        if n > copy.glucose_mark and newest - arrived <= STUCK_MS:
            late += 1
        elif n > copy.glucose_mark or not any(near(p, 240, 150) for p in copy.possible(copy.phone_wall(t // 1000))):
            lost.append(str(n))
    out.append(Kind("glucose from the phone", len(phone), lost, late))

    since = min((t for t, _, _ in pumps.values()), default=datetime.max)
    in_time = sorted(t for t in readings if t >= since)
    twice = [str(n) for n, (a, b) in enumerate(zip(in_time, in_time[1:])) if b - a < timedelta(minutes=2) and copy.possible(a) == [a]]
    out.append(Kind("glucose kept once", len(in_time), twice, 0))

    captures = {}
    for r in copy.rows("SELECT captured_at, idp, active_idp FROM profile_settings ORDER BY captured_at"):
        captures.setdefault(r["captured_at"], (r["active_idp"], set()))[1].add(r["idp"])
    # By their place in the list: the time of a capture is not for the last run's file.
    captures = dict(enumerate(captures.values()))
    out.append(kind("settings that name a real profile", dict.fromkeys(captures), lambda n: captures[n][0] in captures[n][1]))
    # The mark says which change the last capture covers. Reading the settings takes the pump, so a change waits
    # until the history goes on for a while after it.
    covered = int(copy.prefs.get("settingsChangeSeq", -1))
    changes = {seq: added for seq, _, _, _, added in copy.records(57, 68, 69, 70, 235)}
    out.append(kind("settings changes", changes, lambda s: s <= covered, copy.newest_ms - STUCK_MS))
    return out


def holes(copy):
    """Records the pump numbered and the phone never got, since the history became whole: the fetcher
    first reads single records far back, which are left out. It fetches the newest first, so there is a
    hole below them for a few minutes after the pump comes back."""
    runs = []
    for seq, added in copy.history.execute("SELECT seqId, addedTime FROM pumpdata_historylog ORDER BY seqId"):
        if runs and seq == runs[-1][1] + 1:
            runs[-1][1] = seq
        else:
            runs.append([seq, seq, added])
    while len(runs) > 1 and runs[0][0] == runs[0][1]:
        runs.pop(0)
    lost, late = [], 0
    for (_, below, _), (above, _, added) in zip(runs, runs[1:]):
        if copy.newest_ms - added <= STUCK_MS:
            late += above - below - 1
        else:
            lost += [str(n) for n in range(below + 1, above)]
    return Kind("pump records with no hole", sum(b - a + 1 for a, b, _ in runs) + len(lost) + late, lost, late)


def stuck(copy):
    """The history has to keep coming from a pump that is there, and to be handed over every five minutes."""
    oldest = copy.history.execute("SELECT min(addedTime) FROM pumpdata_historylog WHERE typeId IN (20, 279, 399, 256) AND addedTime > ?", (copy.synced_ms,)).fetchone()[0]
    what = []
    first, last = copy.glucose.execute("SELECT min(arrived_ms), max(arrived_ms) FROM readings WHERE source = 'PUMP' AND arrived_ms > ?", (copy.newest_ms,)).fetchone()
    if first and last - first > STUCK_MS:
        what.append("the pump is there and its history has stopped")
    if oldest and copy.newest_ms - oldest > STUCK_MS:
        what.append("the sync has stopped")
    return Kind("history arriving and handed over", 1, what[:1], 0)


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
    def read(*command):
        out = adb("exec-out", "run-as", APP, *command)
        # `adb exec-out` passes a refusal on as output, with exit status 0.
        if out.startswith(b"run-as: "):
            refusal = out.decode(errors="replace").strip()
            raise (NotReadable if "package not debuggable" in refusal else CannotCheck)(refusal)
        return out

    def names(directory):
        return set(read("ls", directory).decode().split())

    def size_and_time(name):
        return read("stat", "-c", "%s %y", name)

    def get(name):
        path = os.path.join(folder, name)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "wb") as f:
            f.write(read("cat", name))

    # In this order, a sync or a bolus during the copy leaves records that look late, and none that look lost.
    folders = names("files")
    for name in (PREFS, GLUCOSE_MARK, SUGGESTIONS, PRE_BOLUSES, REQUESTS):
        if name.startswith("shared_prefs") or name.split("/")[1] in folders:
            get(name)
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


def run(folder, last_run):
    last = {}
    if os.path.exists(last_run):
        with open(last_run) as f:
            last = json.load(f)
    kinds, reached = checks(Copy(folder), set(last.get("watch carbs reached", [])))
    new_gaps = report(kinds, last)
    if new_gaps:
        # Not kept, so the next run compares with the last good one and says the same again.
        print(f"\nNEW GAP in: {', '.join(new_gaps)}. Do not install until it is explained or has an issue in KNOWN."
              "\nIf the pump was away and is just back, run this again in ten minutes first.")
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
    except NotReadable as e:
        print("NOT CHECKED: the app on the phone is not a debug build, and Android lets nobody read such an app's files."
              f" This says nothing about the records themselves. ({e})", file=sys.stderr)
        return 3
    except (CannotCheck, OSError, sqlite3.Error, ValueError, LookupError, ET.ParseError, struct.error) as e:
        print(f"NOT CHECKED: {type(e).__name__}: {e}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
