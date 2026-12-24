"""The phone's own feeds into Harmonic's store: pump history, the pump's settings,
Dexcom readings, carbs.

Pump history arrives as plain records, one per pump event, named and shaped like
the Tandem Source events the website's fetch reads (``LidBasalDelivery`` with
``commandedRate``, ``seqNum`` and so on). The app builds them from ControlX2's
Bluetooth history (``PumpEvents.kt``). Each record becomes an object of that class
name and goes through the engine's own ``events_to_rows`` and ``Store.upsert_*``,
exactly as a website fetch does, so both feeds land on the same keys and rules.

Times: Python on Android has no time zone database, so ``zoneinfo`` cannot load
the pump's zone there. The app works out every time with Android's own zone data
and hands the engine only wall-clock times, which the engine stores as given. The
app moves the pump's times onto the phone's clock first (``PumpClock``, #86).
"""

from __future__ import annotations

import json
import os
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
from functools import cache
from itertools import islice

from ciq_autotune.events import CarbEntry
from ciq_autotune.settings import parse_pump_settings
from ciq_autotune.store import Store, format_t, parse_t, wall_clock_now
from ciq_autotune.tandemsource_map import events_to_rows

from harmonic_data import captures, filled, kept, lived, parts

# Seconds from 1970 to the pump's 2008-01-01 epoch.
_TANDEM_EPOCH = 1199145600

# The store tables each list from events_to_rows goes to, by its key there.
_UPSERTS = (
    ("basal", "upsert_basal"),
    ("bolus", "upsert_bolus"),
    ("cgm", "upsert_cgm"),
    ("iob", "upsert_iob"),
    ("pump", "upsert_pump"),
)


class _Feed(Store):
    """The store as a feed writes it: only rows that differ from the stored ones.

    A sync can hand over again what is already stored: the day of pump history before its new
    records, and phone readings whose last write failed or that come after one held back for
    its future time. The engine's upserts count every write as new data, changed or not, and so
    made every saved answer out of date every five minutes (#152). Here a row that is already stored is left out, and a write
    with nothing left writes nothing."""

    def _upsert(self, table, cols, conflict, rows) -> int:
        keys = [cols.index(c) for c in conflict]
        stored = f"SELECT {', '.join(cols)} FROM {table} WHERE {' AND '.join(f'{c} = ?' for c in conflict)}"
        latest, changed = {}, []
        for row in rows:
            key = tuple(row[i] for i in keys)
            if key not in latest:
                found = self.conn.execute(stored, key).fetchone()
                latest[key] = tuple(found) if found is not None else None
            if latest[key] != row:
                if "t" in cols:
                    self.touched.update(r[cols.index("t")][:10] for r in (latest[key], row) if r and r[cols.index("t")])
                latest[key] = row
                changed.append(row)
        return super()._upsert(table, cols, conflict, changed)


@contextmanager
def _feeding(store_path: str):
    """The store for one feed's write, which tells the kept answers (``kept.py``) the dates it
    changed."""
    with _Feed.open(store_path) as store:
        store.touched, before = set(), store.recorded_data_revision()
        yield store
        after = store.recorded_data_revision()
        if after != before:
            kept.changed(store_path, before, after, store.touched)


def use_zone(tz: str) -> None:
    """Name the pump's zone to the engine (``TIMEZONE_NAME``) for this process."""
    os.environ["TIMEZONE_NAME"] = tz


class _PumpTime:
    """An event's time as tconnectsync's ``arrow`` gives it to the engine.

    ``format()`` is the pump's wall clock, which the engine stores; on the website
    it carries the zone's offset and the engine converts it back to the same wall
    clock. ``int_timestamp`` is the instant, which the engine uses for the length
    of a basal delivery.
    """

    def __init__(self, pump_time_sec: int, epoch_sec: int):
        self._wall = datetime.fromtimestamp(_TANDEM_EPOCH + pump_time_sec, timezone.utc) \
            .strftime("%Y-%m-%d %H:%M:%S")
        self.int_timestamp = epoch_sec

    def format(self) -> str:
        return self._wall


@cache
def _event_class(name: str) -> type:
    # events_to_rows picks each event by its class name, as tconnectsync names them.
    return type(name, (), {})


# What a record says of when it was, which is not a field of the event.
_TIMES = ("name", "pumpTimeSec", "epochSec", "moment", "readingMoment", "readingPumpTime", "ownTimeSec")


def pump_events(records: list) -> list:
    """Records from the app as objects ``events_to_rows`` reads.

    ``pumpTimeSec`` is the pump's time moved onto the phone's clock: seconds since
    2008 on the local wall clock. ``epochSec`` is the same moment as an instant, and
    ``ownTimeSec`` is the time as the pump's own clock had it.
    """
    events = []
    for record in records:
        event = _event_class(record["name"])()
        for key, value in record.items():
            if key not in _TIMES:
                setattr(event, key, value)
        event.eventTimestamp = _PumpTime(record["pumpTimeSec"], record["epochSec"])
        events.append(event)
    return events


def pump_rows(records: list, tz: str) -> dict:
    """The store rows the engine makes of these pump records, by table."""
    use_zone(tz)
    return events_to_rows(pump_events(records))


def _asked(records: list) -> dict:
    """What these records say of each bolus's request (``filled.Asked``), by the sequence number it is stored under."""
    # Its end has what is on board with this bolus in it, so a zero there after a delivery was not written.
    on_board = {r["bolusId"]: max(0.0, r["iob"] - r["insulinDelivered"]) for r in records
                if r["name"] == "LidBolusCompleted" and (r["iob"] or not r["insulinDelivered"])}
    on_board.update({r["bolusId"]: r["iob"] for r in records if r["name"] == "LidBolusActivated"})
    requests = {r["bolusId"]: r["ownTimeSec"] for r in records if r["name"] == "LidBolusRequestedMsg1"}
    return {r["seqNum"]: filled.Asked(_PumpTime(requests[r["bolusId"]], 0).format(), r["ownTimeSec"] - requests[r["bolusId"]],
                                      on_board.get(r["bolusId"]))
            for r in records if r["name"] == "LidBolusCompleted" and r["bolusId"] in requests}


def _asked_at(records: list, asked: dict) -> dict:
    """When each of ``asked`` was asked for, in Unix seconds: by its ``moment``, which holds after the phone changes zone."""
    return {r["seqNum"]: r.get("moment", r["epochSec"]) - asked[r["seqNum"]].seconds for r in records if r["seqNum"] in asked}


# The phone's readings (Dexcom's, or the pump's own as they arrived) are stored as this kind;
# those of the pump's history are "EGV", as on the website.
DEXCOM = "Dexcom"

# Two of the phone's readings less than this apart are copies of one sensor reading. The phone's
# rule is 150 s (ReadingStore.SAME_READING_MS), in milliseconds. The store's times are whole
# seconds, so two copies can be 150 of them apart.
_SAME_READING = timedelta(seconds=151)


def _lived_readings(records: list, tz: str) -> list:
    """The readings of these pump records with their moments, each row as the engine makes it."""
    return [lived.Reading(r["readingMoment"], row["EventDateTime"], row["Readings (CGM / BGM)"], r["seqNum"], r["readingPumpTime"])
            for r in records if r.get("readingMoment") is not None for row in pump_rows([r], tz)["cgm"]]


def _pumps_own(t: str) -> str:
    """SQL: whether the pump has the phone's reading timed ``t``, with or without a number.

    The pump and Dexcom stamp one sensor reading on two clocks. Dexcom's time can be about three
    minutes after the pump's (#57), so 4 minutes back finds the pump's copy and not the reading
    before it. The engine shows no value for differing readings under 2 minutes apart, so the
    2 minutes forward keep a phone reading out of the pump's next one."""
    return (f"EXISTS (SELECT 1 FROM cgm_readings pump WHERE pump.type IS NOT '{DEXCOM}' "
            f"AND pump.t > datetime({t}, '-4 minutes') AND pump.t < datetime({t}, '+2 minutes'))")


def _delete_dexcom(store: Store, where: str, args: tuple = ()) -> int:
    """Delete the phone's readings ``where`` holds for, never a pump's; returns how many."""
    # The engine has no write that removes readings; this one goes through its own write
    # transaction and revision, as its upserts do, so the answers that read them are computed again.
    where = f"type = '{DEXCOM}' AND {where}"
    with store._write_transaction():
        store.touched.update(t[:10] for (t,) in store.conn.execute(f"SELECT t FROM cgm_readings WHERE {where}", args))
        n = store.conn.execute(f"DELETE FROM cgm_readings WHERE {where}", args).rowcount
        if n:
            store._advance_revision(recorded_data=True)
    return n


def _delete_dexcom_at(store: Store, times) -> int:
    return _delete_dexcom(store, f"t IN ({', '.join('?' * len(times))})", tuple(times))


def record_pump_history(store_path: str, tz: str, records_json: str, zones_json: str = "[]", sent_json: str = "[]") -> str:
    """Write pump history records into the store. Returns how many rows per table were new
    or different, as JSON, the phone readings removed counted under "cgm": none when nothing changed.

    The pump's readings replace the phone's copies of them, and no other: the store keeps one
    line per sensor, the pump's where it has one, as Tandem Source and the website have it (#57).
    Every phone reading is compared, whichever rows changed: the move from the website stores
    pump readings too, and a sync can stop before this delete (#194).

    A record's ``moment`` and its reading's are kept beside them (``lived.py``, #181), with the
    phone's offsets from UTC, ``[[since, seconds], ...]`` up to now. Rows changed there count as "lived".

    A bolus the pump recorded no settings on gets its profile's (``filled.py``, #323), counted as "filled",
    and the insulin on board from the pump's other records of it (#325). ``sent_json`` is what the app wrote
    down of the boluses it sent, for their food and correction parts (``parts.py``, #330), counted likewise."""
    records = json.loads(records_json)
    rows = pump_rows(records, tz)
    asked = _asked(records)
    stored = {row["seq_num"] for table in ("basal", "bolus", "pump") for row in rows[table]}

    def keep(moments):
        for reading in _lived_readings(records, tz):
            moments.reading(reading, _SAME_READING.seconds)
        for r in records:
            if r["seqNum"] in stored:
                moments.record(lived.PUMP, r["seqNum"], r.get("moment"))

    with _feeding(store_path) as store:
        filled.restore(store, rows["bolus"], asked)
        parts.restore(store, rows["bolus"])
        written = {table: getattr(store, upsert)(rows[table]) for table, upsert in _UPSERTS}
        written["cgm"] += _delete_dexcom(store, _pumps_own("cgm_readings.t"))
        changed = lived.write(store, json.loads(zones_json), keep)
        if changed:
            written["lived"] = changed
        settled = filled.fill(store, asked) + parts.fill(store, _asked_at(records, asked), json.loads(sent_json))
        if settled:
            written["filled"] = settled
    return json.dumps(written)


def repair_boluses(store_path: str, tz: str, records_json: str) -> int:
    """Give stored boluses that lost their requests (#170) their carbs and settings back, from these
    pump records; returns how many. Only a stored bolus that lacks part of a request changes, and only
    where the records have its completion and all three requests."""
    records = json.loads(records_json)
    asked = [{r["bolusId"] for r in records if r["name"] == f"LidBolusRequestedMsg{n}"} for n in (1, 2, 3)]
    whole = {r["seqNum"] for r in records
             if r["name"] == "LidBolusCompleted" and all(r["bolusId"] in ids for ids in asked)}
    boluses = pump_rows(records, tz)["bolus"]
    with _feeding(store_path) as store:
        # Each of these comes from one of the three requests, and is empty only without it.
        lost = {seq for (seq,) in store.conn.execute(
            "SELECT seq_num FROM bolus_events WHERE pump_iob IS NULL OR bolus_options IS NULL OR food_insulin IS NULL")}
        return store.upsert_bolus(r for r in boluses if r["seq_num"] in whole & lost)


def fill_boluses(store_path: str, records_json: str, others: bool = False, sent_json: str = "[]") -> int:
    """Fill in the settings, the insulin on board and the food and correction parts of boluses stored without,
    given their pump records and what the app wrote down of those it sent; returns how many of these were filled in.
    ``others``: also those the phone has no records of, which came from the website (``filled.py``, ``parts.py``)."""
    records = json.loads(records_json)
    asked = _asked(records)
    with _feeding(store_path) as store:
        return filled.fill(store, asked, others) + parts.fill(store, _asked_at(records, asked), json.loads(sent_json), others)


def record_glucose(store_path: str, tz: str, readings_json: str, zones_json: str = "[]") -> int:
    """Write the phone's readings ``[{"t": wall clock, "mgdl": ...}]``, in the order the phone
    numbered them, wherever the pump has none; returns how many rows were new, different or removed.

    They give way to the pump's reading of the same moment, whichever comes first
    (``record_pump_history``). A better copy of a reading comes under its own time, so each
    reading, stored or not, removes the store's other phone readings that are copies of it (#194).
    LOW and HIGH have no number (``mgdl`` null), which the engine reads as no usable value, as it
    does for the pump's own.

    A reading's ``moment`` is kept beside it, as in ``record_pump_history``.
    """
    use_zone(tz)
    readings = json.loads(readings_json)
    in_time = sorted((parse_t(r["t"]), number) for number, r in enumerate(readings))
    replaced = set()
    for i, (t, number) in enumerate(in_time):
        for later, other in islice(in_time, i + 1, None):
            if later - t >= _SAME_READING:
                break
            replaced.add(min(number, other))
    with _feeding(store_path) as store:
        staying = {r["t"]: r["mgdl"] for number, r in enumerate(readings) if number not in replaced
                   and not store.conn.execute(f"SELECT {_pumps_own('?1')}", (r["t"],)).fetchone()[0]}
        written = store.upsert_cgm({"EventDateTime": t, "Readings (CGM / BGM)": mgdl, "Description": DEXCOM}
                                   for t, mgdl in staying.items())
        # Written first: a stop here leaves both copies, and the same readings come again.
        copies = {found for t, _ in in_time for (found,) in store.conn.execute(
            f"SELECT t FROM cgm_readings WHERE type = '{DEXCOM}' AND t > ? AND t < ?",
            (format_t(t - _SAME_READING), format_t(t + _SAME_READING)))}
        written += _delete_dexcom_at(store, copies - staying.keys())

        def keep(moments):
            for r in readings:
                moments.reading(lived.Reading(r.get("moment"), r["t"], r["mgdl"], None, None), _SAME_READING.seconds)
        return written + lived.write(store, json.loads(zones_json), keep)


def record_settings(store_path: str, tz: str, settings_json: str) -> int:
    """Write one capture of the pump's settings, read from the pump; returns profile rows written.

    ``settings_json`` is the shape Tandem Source's ``settings.details`` has, which the
    website's fetch captured hourly: ``profiles`` (``activeIdp`` and each ``profile`` with
    its ``timeDependentSegments``) and ``controlIqSettings`` (the sleep schedules), in the
    pump's own units. It goes through the engine's own parser and capture write, exactly as
    a website fetch does, stamped now on the pump's wall clock after every earlier capture.
    It can settle what the boluses since the capture before it were given under (``filled.py``), and with
    that their parts (``parts.py``).
    Earlier captures that name the wrong active profile are put right with it (``captures.py``).
    """
    use_zone(tz)
    settings = parse_pump_settings(json.loads(settings_json))
    with _feeding(store_path) as store:
        captured_at = wall_clock_now(after=store.latest_server_stamp())
        rows = store.upsert_settings_snapshot(captured_at.strftime("%Y-%m-%d %H:%M:%S"), settings)
        captures.repair(store)
        filled.fill(store, {})
        parts.fill(store, {}, [])
        return rows


def forget_glucose(store_path: str, times_json: str) -> int:
    """Remove the phone's readings stored at these wall-clock times; returns how many."""
    with _feeding(store_path) as store:
        return _delete_dexcom_at(store, json.loads(times_json))


def log_carbs(store_path: str, tz: str, wall_time: str, grams: float, note: str | None = None,
              moment: int | None = None, zones_json: str = "[]") -> int:
    """Log carbs eaten without a bolus at ``wall_time`` on the pump's clock, which was ``moment``;
    returns the entry's id."""
    use_zone(tz)
    entry = CarbEntry(t=datetime.fromisoformat(wall_time), grams=grams,
                      certainty="exact", source="manual", note=note)
    with Store.open(store_path) as store:
        logged = store.upsert_carb_entry(entry)
        lived.write(store, json.loads(zones_json), lambda moments: moments.record(lived.CARB, logged, moment))
        return logged


def log_watch_carbs(store_path: str, tz: str, entries_json: str, zones_json: str = "[]") -> int:
    """Log those of the watch's carbs that never were, all of them or none; returns how many.
    Each is ``[request id, wall-clock time, grams, moment]``. The store keeps the ids it has taken,
    so one he has since corrected or taken out on Day is not logged again."""
    use_zone(tz)
    with Store.open(store_path) as store, store.follow_up_transaction():
        store.conn.execute("CREATE TABLE IF NOT EXISTS watch_carbs (request TEXT PRIMARY KEY) WITHOUT ROWID")
        taken = {request for (request,) in store.conn.execute("SELECT request FROM watch_carbs")}
        new = [entry for entry in json.loads(entries_json) if entry[0] not in taken]
        if not new:
            return 0
        moments = {}
        for request, wall_time, grams, moment in new:
            store.conn.execute("INSERT INTO watch_carbs (request) VALUES (?)", (request,))
            moments[store.upsert_carb_entry(CarbEntry(
                t=datetime.fromisoformat(wall_time), grams=grams, certainty="exact", source="manual", note=None))] = moment

        def record(writer):
            for logged, moment in moments.items():
                writer.record(lived.CARB, logged, moment)
        lived.write(store, json.loads(zones_json), record)
        return len(new)


def change_carbs(store_path: str, entry: int, grams: float) -> int:
    """Correct the grams of one entry of the carb log; returns how many there were to correct (0 or 1).
    Its time and all else it says stay. An entry that is gone is not made again."""
    with Store.open(store_path) as store:
        was = store.get_carb_entry(entry)
        if was is None:
            return 0
        store.upsert_carb_entry(CarbEntry(t=parse_t(was["t"]), grams=grams, certainty="exact", source=was["source"], note=was["note"]), id=entry)
        return 1


def take_out_carbs(store_path: str, entry: int) -> int:
    """Take one entry out of the carb log again; returns how many were there (0 or 1)."""
    with Store.open(store_path) as store:
        lived.write(store, [], lambda moments: moments.record(lived.CARB, entry, None))
        return store.delete_carb_entry(entry)
