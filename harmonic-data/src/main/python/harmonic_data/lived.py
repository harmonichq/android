"""When each reading and pump record happened, and the phone's clock then, so Day can draw a day
on which the clock changed in the order it was lived (#181, docs/adr/adr-181-days-as-lived.md).

The engine's tables hold wall-clock times alone, and readings are keyed by them. When the clock
goes back the same times come round again, and the later readings write over the earlier. These
tables, in the store beside the engine's, keep each reading by its moment instead, the moment of
each pump record and logged carb, and when the phone's offset from UTC changed.

They are for drawing only, but that ``filled.py`` leaves a setting empty near a time that came round
twice. The engine reads none of them, no dose is worked out from them, and a
day with no clock change is served exactly as the engine gives it. What was stored before these
tables has no moment here, and keeps the time it was stored under.

Moments are seconds since 1970. Python on Android has no time zone data, so the app sends the
offsets it had (``PumpClock.phoneZones``).
"""

from __future__ import annotations

import sqlite3
from collections import defaultdict, namedtuple
from datetime import date, datetime, timedelta, timezone

from ciq_autotune.store import Store

_CREATE = (
    # The phone's offset from UTC, in seconds, from each moment it changed. alone: written when the app knew no other.
    "CREATE TABLE IF NOT EXISTS lived_zones (since INTEGER PRIMARY KEY, offset INTEGER NOT NULL, alone INTEGER NOT NULL)",
    # The pump's record of it is known by its sequence number and the pump's own stamp, both null for a phone's reading.
    "CREATE TABLE IF NOT EXISTS lived_readings (moment INTEGER PRIMARY KEY, bg REAL, seq_num INTEGER, pump_time INTEGER)",
    "CREATE INDEX IF NOT EXISTS lived_readings_seq_num ON lived_readings (seq_num)",
    # Every time the engine's table was given a reading of known moment under. Its readings at other times are from before.
    "CREATE TABLE IF NOT EXISTS lived_times (t TEXT PRIMARY KEY) WITHOUT ROWID",
    # id is the pump's sequence number, or the entry's id in the carb log.
    "CREATE TABLE IF NOT EXISTS lived_records (kind TEXT, id INTEGER, moment INTEGER NOT NULL, PRIMARY KEY (kind, id))",
    "CREATE INDEX IF NOT EXISTS lived_records_moment ON lived_records (moment)",
)

PUMP, CARB = "pump", "carb"

# One reading or record dated twice, by a clock measured again meanwhile, differs by less than this.
_SAME_MOMENT = 60

_FIRST, _LAST = -(10 ** 12), 10 ** 12

#: A reading as the app hands it over, ``t`` its time in the engine's table: ``seq_num`` and
#: ``pump_time`` are None for the phone's own.
Reading = namedtuple("Reading", "moment t bg seq_num pump_time")

#: A stretch of one day through which the phone's clock ran on. ``zone`` is its number in the
#: phone's zones, ``start`` and ``end`` its wall-clock times in seconds since 1970, and ``before`` and
#: ``after`` the minutes the clock moved at either end, None where it did not.
Stretch = namedtuple("Stretch", "zone offset start end before after")


# --- Writing ----------------------------------------------------------------------------


class Writer:
    """One feed's writes, inside the store's own transaction. ``rows`` counts what changed."""

    def __init__(self, conn, zones):
        self._conn, self.rows, self.dates = conn, 0, set()
        for statement in _CREATE:
            conn.execute(statement)
        self._zones = _zones(conn)
        if zones:
            self._set_zones(zones)

    def _set_zones(self, zones) -> None:
        """Takes the app's changes from its first on, so one seen while the phone's clock was wrong goes
        once the clock is right. One from when the app knew only its offset then can be from such a
        clock too, so it goes once the app knows more. A change held within an hour of the app's stays as it was: the app
        dates daylight saving by its own moment only while the phone is in that zone."""
        alone = len(zones) == 1
        unsure = set() if alone else {since for (since,) in self._conn.execute("SELECT since FROM lived_zones WHERE alone")}
        after = [zone for zone in self._zones if zone[0] < zones[0][0] and zone[0] not in unsure]
        for since, offset in zones:
            if after and after[-1][1] == offset:
                continue
            held = (at for at, own in self._zones if own == offset and abs(at - since) < 3600 and (not after or at > after[-1][0]))
            after.append((next(held, since), offset))
        for zone in self._zones:
            if zone not in after:
                self._change("DELETE FROM lived_zones WHERE since = ?", zone[:1])
        for zone in after:
            if zone not in self._zones:
                self._change("INSERT INTO lived_zones (since, offset, alone) VALUES (?, ?, ?)", (*zone, alone))
        self._zones = after

    def _change(self, sql, args) -> None:
        self.rows += self._conn.execute(sql, args).rowcount

    def _knows(self, moment) -> bool:
        """Whether the phone's offset at ``moment`` is known. Where it is not, none is guessed."""
        return moment is not None and bool(self._zones) and moment >= self._zones[0][0]

    def _drop(self, where, args) -> None:
        for (moment,) in self._conn.execute(f"SELECT moment FROM lived_readings WHERE {where}", args).fetchall():
            self._touch(moment)
            self._change("DELETE FROM lived_readings WHERE moment = ?", (moment,))

    def _touch(self, moment) -> None:
        self.dates.add(_wall(moment + self._zones[_zone_at(self._zones, moment)][1])[:10])

    def reading(self, r: Reading, same_reading: int) -> None:
        """Keeps one reading by the rules the engine's table is filled by (``feed.py``), in moments:
        the pump's copy stands over the phone's, and of the phone's own copies, less than
        ``same_reading`` seconds apart, the last handed over stands."""
        if not self._knows(r.moment):
            return
        self._change("INSERT OR IGNORE INTO lived_times (t) VALUES (?)", (r.t,))
        if r.pump_time is None:
            if self._conn.execute("SELECT 1 FROM lived_readings WHERE pump_time IS NOT NULL AND moment > ? AND moment < ?",
                                  (r.moment - 240, r.moment + 120)).fetchone():
                self._drop("pump_time IS NULL AND moment > ? AND moment < ?", (r.moment - same_reading, r.moment + same_reading))
                return
            self._drop("pump_time IS NULL AND moment != ? AND moment > ? AND moment < ?",
                       (r.moment, r.moment - same_reading, r.moment + same_reading))
        else:
            self._drop("pump_time IS NULL AND moment > ? AND moment < ?", (r.moment - 120, r.moment + 240))
            held = self._conn.execute("SELECT moment, bg FROM lived_readings WHERE seq_num = ? AND pump_time = ?",
                                      (r.seq_num, r.pump_time)).fetchone()
            if held is not None and held[1] == r.bg and abs(held[0] - r.moment) < _SAME_MOMENT:
                return
            # Dated before the phone had measured a pump clock set since.
            self._drop("seq_num = ? AND pump_time = ?", (r.seq_num, r.pump_time))
        row = self._conn.execute("SELECT bg, seq_num, pump_time FROM lived_readings WHERE moment = ?", (r.moment,)).fetchone()
        if row is not None and r.seq_num is not None and row[1] is not None and row[1] > r.seq_num:
            return  # Of two records of one moment the pump's later one stands, whichever comes again.
        if row is None or tuple(row) != (r.bg, r.seq_num, r.pump_time):
            self._change("INSERT OR REPLACE INTO lived_readings (moment, bg, seq_num, pump_time) VALUES (?, ?, ?, ?)",
                         (r.moment, r.bg, r.seq_num, r.pump_time))
            self._touch(r.moment)

    def record(self, kind: str, id_: int, moment) -> None:
        held = self._conn.execute("SELECT moment FROM lived_records WHERE kind = ? AND id = ?", (kind, id_)).fetchone()
        if not self._knows(moment):
            if held is not None:
                self._change("DELETE FROM lived_records WHERE kind = ? AND id = ?", (kind, id_))
        elif held is None or abs(held[0] - moment) >= _SAME_MOMENT:
            self._change("INSERT OR REPLACE INTO lived_records (kind, id, moment) VALUES (?, ?, ?)", (kind, id_, moment))
            self._touch(moment)


def write(store, zones, fill) -> int:
    """Runs ``fill(writer)`` in one transaction of the store's, and advances its revision when that
    changed anything. Returns how many rows changed. ``store.touched`` gains the dates."""
    with store._write_transaction():
        writer = Writer(store.conn, zones)
        fill(writer)
        if writer.rows:
            store._advance_revision(recorded_data=True)
    if hasattr(store, "touched"):
        store.touched |= writer.dates
    return writer.rows


# --- Reading ----------------------------------------------------------------------------


def _zones(conn) -> list:
    if conn.execute("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'lived_zones'").fetchone() is None:
        return []
    return [tuple(row) for row in conn.execute("SELECT since, offset FROM lived_zones ORDER BY since")]


def repeated(conn) -> list:
    """The wall-clock times that came round twice, as (from, until), one pair for each time the phone's clock went back."""
    zones = _zones(conn)
    return [(_wall(since + offset), _wall(since + before))
            for (_, before), (since, offset) in zip(zones, zones[1:]) if offset < before]


def _zone_at(zones, moment) -> int:
    return max((i for i, (since, _) in enumerate(zones) if since <= moment), default=0)


def _wall(seconds: int) -> str:
    return (datetime(1970, 1, 1) + timedelta(seconds=seconds)).strftime("%Y-%m-%d %H:%M:%S")


def _seconds(wall: str) -> int:
    return int(datetime.fromisoformat(wall).replace(tzinfo=timezone.utc).timestamp())


def stretches(conn, d: date) -> list:
    """The stretches of day ``d``, in the order lived; empty for a day the clock did not change on."""
    zones = _zones(conn)
    midnight = _seconds(f"{d} 00:00:00")
    next_midnight = midnight + 86400
    found = []
    for i, (since, offset) in enumerate(zones):
        start = since + offset if i else _FIRST
        end = zones[i + 1][0] + offset if i + 1 < len(zones) else _LAST
        if max(start, midnight) < min(end, next_midnight):
            found.append(Stretch(
                i, offset, max(start, midnight), min(end, next_midnight),
                (offset - zones[i - 1][1]) // 60 if start > midnight else None,
                (zones[i + 1][1] - offset) // 60 if end < next_midnight else None))
    return found if any(s.before is not None or s.after is not None for s in found) else []


def digest(conn, d: date) -> tuple:
    """What Day reads from here for ``d``: nothing for a day the clock did not change on."""
    of_day = stretches(conn, d)
    times = conn.execute("SELECT t FROM lived_times WHERE t >= ? AND t < ? ORDER BY t", _day(d)).fetchall() if of_day else ()
    return tuple(tuple(row) for row in times) + tuple(
        (tuple(s), *([tuple(row) for row in conn.execute(f"SELECT * FROM {table} WHERE moment >= ? AND moment < ? ORDER BY moment", _span(s))]
                     for table in ("lived_readings", "lived_records")))
        for s in of_day)


def _day(d: date) -> tuple:
    return f"{d} 00:00:00", f"{d + timedelta(days=1)} 00:00:00"


def _span(s: Stretch) -> tuple:
    return s.start - s.offset, s.end - s.offset


class _Lived:
    """Places one day's rows in its stretches."""

    def __init__(self, conn, d: date, of_day: list):
        self._conn, self._stretches = conn, of_day
        self._day = _day(d)

    def at(self, moment: int) -> tuple | None:
        """The wall-clock time and stretch of ``moment``, or None where it is not of this day."""
        for i, s in enumerate(self._stretches):
            lo, hi = _span(s)
            if lo <= moment < hi:
                return _wall(moment + s.offset), i
        return None

    def by_time(self, t: str, last: bool = False) -> tuple:
        """Where a time with no moment goes: the first stretch that has it, or the last."""
        wall = _seconds(t)
        order = range(len(self._stretches))
        away = lambda i: max(self._stretches[i].start - wall, wall - self._stretches[i].end, 0)
        return t, min(reversed(order) if last else order, key=away)

    def put(self, item: dict, moment) -> tuple:
        """Gives ``item`` its stretch, and the time it was lived at. Returns both."""
        placed = (self.at(moment) if moment is not None else None) or self.by_time(item["t"])
        item["t"], item["stretch"] = placed
        return placed

    def moments(self, table: str) -> dict:
        """The moments of a table's rows of the day, by the time each is stored under."""
        found = defaultdict(list)
        for t, moment in self._conn.execute(
                f"SELECT r.t, l.moment FROM {table} r LEFT JOIN lived_records l ON l.kind = '{PUMP}' AND l.id = r.seq_num "
                "WHERE r.t >= ? AND r.t < ? ORDER BY r.t, r.rowid", self._day):
            found[t].append(moment)
        return found

    def readings(self) -> list:
        """The day's readings in the order lived, each with its stretch: those kept by their moment,
        and those the engine's table has from before that."""
        rows = {}
        for s in self._stretches:
            rows.update(self._conn.execute(
                "SELECT moment, bg FROM lived_readings WHERE moment >= ? AND moment < ?", _span(s)))
        for t, bg in self._conn.execute(
                "SELECT t, bg FROM cgm_readings WHERE t >= ? AND t < ? AND t NOT IN (SELECT t FROM lived_times)", self._day):
            _, i = self.by_time(t)
            rows.setdefault(_seconds(t) - self._stretches[i].offset, bg)
        found = []
        for t, bg in _one_per_slot(rows):
            wall, i = self.at(t) or (None, None)
            if wall is not None:
                found.append({"t": wall, "bg": bg, "stretch": i})
        return found


def _one_per_slot(rows: dict) -> list:
    """``rows`` (bg by moment) as the engine reads readings, one per five-minute slot: by its own
    rule, on a store of these alone in which a moment stands as its time."""
    conn = sqlite3.connect(":memory:")
    with Store(conn) as store:
        store.upsert_cgm({"EventDateTime": _wall(moment), "Readings (CGM / BGM)": bg, "Description": None}
                         for moment, bg in rows.items())
        # A range, though it holds them all: a whole read can be answered from another store's (shared_reads.py).
        return [(_seconds(r.t.strftime("%Y-%m-%d %H:%M:%S")), r.bg)
                for r in store.cgm_readings("1970-01-01 00:00:00", "9999-12-31 00:00:00")]


def as_lived(conn, d: date, answer: dict) -> dict:
    """The engine's answer for day ``d`` with every reading of it, and each item's stretch, when the
    clock changed that day; the answer as it is when it did not. The engine's totals and findings
    stay the engine's."""
    of_day = stretches(conn, d)
    if not of_day:
        return answer
    lived, timeline = _Lived(conn, d, of_day), answer["timeline"]
    timeline["stretches"] = [{"start": _wall(s.start), "end": _wall(s.end), "before": s.before, "after": s.after} for s in of_day]
    timeline["cgm"] = lived.readings()
    placed = {}  # where the bolus the engine has at each minute went, for the finding it was counted for
    for key, table in (("boluses", "bolus_events"), ("basal", "basal_events"), ("pump_events", "pump_events")):
        moments = lived.moments(table)
        for item in timeline[key]:
            stored, held = item["t"], moments.get(item["t"])
            at = lived.put(item, held.pop(0) if held else None)
            if key == "boluses":
                placed[stored[:16]] = at
        timeline[key].sort(key=lambda item: (item["stretch"], item["t"]))
    logged = dict(conn.execute("SELECT id, moment FROM lived_records WHERE kind = ?", (CARB,)))
    for item in answer["carb_entries"]:
        lived.put(item, logged.get(item["id"]))
    findings = []
    for item in answer["findings"]:
        # The engine's table keeps the later of two readings at one time.
        t, i = placed.get(item["t"][:16]) or lived.by_time(item["t"], last=True)
        findings.append({**item, "t": t, "stretch": i})  # a copy: days worked out together share the engine's
    return {**answer, "findings": findings}
