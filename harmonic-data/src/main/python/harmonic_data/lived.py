"""When each reading and pump record happened, and the phone's clock then, so Day can draw a day
on which the clock changed in the order it was lived (#181, docs/adr/adr-181-days-as-lived.md).

The engine's tables hold wall-clock times alone, and readings are keyed by them. When the clock
goes back the same times come round again, and the later readings write over the earlier. These
tables, in the store beside the engine's, keep each reading by its moment instead, the moment of
each pump record and logged carb, and when the phone's offset from UTC changed.

They are for drawing only, but that ``filled.py`` leaves a setting empty near a time that came round
twice. The engine reads none of them, no dose is worked out from them, and a
day with no clock change is served exactly as the engine gives it. Kotlin reads them for Day
(``analysis/day/Lived.kt``). What was stored before these
tables has no moment here, and keeps the time it was stored under.

Moments are seconds since 1970. Python on Android has no time zone data, so the app sends the
offsets it had (``PumpClock.phoneZones``).
"""

from __future__ import annotations

from collections import namedtuple
from datetime import datetime, timedelta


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

#: A reading as the app hands it over, ``t`` its time in the engine's table: ``seq_num`` and
#: ``pump_time`` are None for the phone's own.
Reading = namedtuple("Reading", "moment t bg seq_num pump_time")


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
