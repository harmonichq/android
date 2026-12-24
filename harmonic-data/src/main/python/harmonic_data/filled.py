"""What the pump leaves out of its record of a bolus sent from the app: the settings it was given under,
filled in from the pump's profile, and the insulin on board, from the pump's other records of it (#323, #325, docs/adr/adr-323-filled-settings.md).

The pump records the carb ratio, correction factor and target it worked with on each bolus it works
out itself. A bolus sent to it over Bluetooth has none of the three, and the engine leaves a meal
whose bolus has no carb ratio out of the carb ratio's evidence. The pump's profile is captured every
hour and on a change, so what it said at that moment is mostly known.

``filled_settings``, in the store beside the engine's tables, has a row for each such bolus: when it
was asked for by the pump's own clock, how many seconds before its end that was, and the values filled in. A value there was filled in, one
only in the engine's table was recorded.

Such a bolus's request also says no insulin was on board, whatever there was. The pump's records of its
start and end do say, and that is the figure stored for it, or none. An engine rule reads it: with much on
board at a meal, the corrections after it do not count toward its carb ratio.
"""

from __future__ import annotations

from collections import namedtuple
from datetime import datetime, timedelta

from ciq_autotune.store import Store, format_t, parse_t

from harmonic_data import lived

_CREATE = ("CREATE TABLE IF NOT EXISTS filled_settings "
           "(seq_num INTEGER PRIMARY KEY, asked_t TEXT, seconds INTEGER, isf REAL, target_bg REAL, carb_ratio REAL)")

_SETTINGS = ("isf", "target_bg", "carb_ratio")

# A bolus with its request that carries none of the three. One without its request (#170) is not known to be such.
_NONE_RECORDED = "bolus_options IS NOT NULL AND isf IS NULL AND target_bg IS NULL AND carb_ratio IS NULL"

#: The pump's ``bolus_options`` for a bolus sent to it over Bluetooth.
SENT = 4

# A bolus is stored at its end. The longest took a little over 4 minutes from its request.
_LONGEST = timedelta(minutes=10)


#: What the pump's records of one bolus say of its request: ``t`` by the pump's own clock, how many ``seconds``
#: before the bolus's end that was, and the insulin on board then (``iob``), None where neither its start nor its end says.
Asked = namedtuple("Asked", "t seconds iob")


def restore(store, boluses: list, asked: dict) -> None:
    """Puts the insulin on board, and the settings filled in before, into these rows, as the engine makes
    them of the pump's records, so that writing them again changes nothing. ``asked``: an ``Asked`` by
    sequence number."""
    store.conn.execute(_CREATE)
    for row in boluses:
        if row["bolus_options"] is not None and all(row[s] is None for s in _SETTINGS):
            held = store.conn.execute(
                f"SELECT {', '.join(_SETTINGS)} FROM filled_settings WHERE seq_num = ?", (row["seq_num"],)).fetchone()
            row.update(zip(_SETTINGS, held or ()))
            if row["seq_num"] in asked and not row["pump_iob"]:
                row["pump_iob"] = asked[row["seq_num"]].iob


def fill(store, asked: dict, others: bool = False) -> int:
    """Fills in the stored boluses that have no settings and whose profile is known, and the insulin on board
    of those stored without it; returns how many changed.

    ``asked`` is an ``Asked`` by sequence number. Its times are kept.
    A stored bolus it has never been told of is left alone, or with ``others`` is taken to be stored on
    the pump's own clock, as the website's are, which has the time each ended and not when it was asked for.

    All in one transaction, so a stop leaves nothing half done, and doing it again changes nothing."""
    store.conn.execute(_CREATE)
    changed = set()

    def put(seq, t, values):
        store.conn.execute(f"UPDATE bolus_events SET {', '.join(f'{v} = :{v}' for v in values)} WHERE seq_num = :seq", {**values, "seq": seq})
        changed.add(seq)
        store.touched.add(t[:10])

    with store._write_transaction():
        store.conn.executemany(
            f"INSERT OR IGNORE INTO filled_settings (seq_num, asked_t, seconds) SELECT seq_num, ?, ? FROM bolus_events WHERE seq_num = ? AND {_NONE_RECORDED}",
            [(a.t, a.seconds, seq) for seq, a in asked.items()])
        # One taken for the website's until its records came.
        store.conn.executemany("UPDATE filled_settings SET asked_t = ?, seconds = ? WHERE seq_num = ? AND asked_t IS NULL",
                               [(a.t, a.seconds, seq) for seq, a in asked.items()])
        if others:
            store.conn.execute(f"INSERT OR IGNORE INTO filled_settings (seq_num) SELECT seq_num FROM bolus_events WHERE {_NONE_RECORDED}")
        for seq, asked_t, t, options, iob in store.conn.execute(
                "SELECT seq_num, asked_t, t, bolus_options, pump_iob FROM filled_settings JOIN bolus_events USING (seq_num) WHERE ifnull(pump_iob, 0) = 0").fetchall():
            if seq in asked:
                if asked[seq].iob != iob:
                    put(seq, t, {"pump_iob": asked[seq].iob})
            elif iob == 0 and asked_t is None and options == SENT:
                # With no other record to ask, a zero may only mean that it was not written.
                put(seq, t, {"pump_iob": None})
        # One with some of them too: a capture put right since (``captures.py``) can make the others certain.
        for seq, asked_t, seconds, t, carbs, *held in store.conn.execute(
                f"SELECT seq_num, asked_t, seconds, t, carbs, {', '.join(f'b.{s}' for s in _SETTINGS)} FROM filled_settings JOIN bolus_events b USING (seq_num) "
                "WHERE b.isf IS NULL OR b.target_bg IS NULL OR b.carb_ratio IS NULL AND b.carbs > 0").fetchall():
            values = _in_force(store, parse_t(t), parse_t(asked_t) if asked_t else None, seconds)
            if not carbs:
                values["carb_ratio"] = None  # as the engine has it for the pump's own
            values = {s: values[s] if had is None else had for s, had in zip(_SETTINGS, held)}
            if list(values.values()) != held:
                store.conn.execute("UPDATE filled_settings SET isf = :isf, target_bg = :target_bg, carb_ratio = :carb_ratio WHERE seq_num = :seq",
                                   {**values, "seq": seq})
                put(seq, t, values)
        if changed:
            store._advance_revision(recorded_data=True)
    return len(changed)


def _in_force(store, ended: datetime, asked: datetime | None, seconds: int | None) -> dict:
    """The settings a bolus was given under, each None where that is not certain: the captures of the
    pump's profile before and after it must agree on it, at every minute it can have been asked for."""
    # Any other length has the pump's clock set in the middle of it.
    length = timedelta(seconds=seconds) if seconds is not None and 0 <= seconds <= _LONGEST.total_seconds() else _LONGEST
    captures = _around(store, ended - length, ended)
    first, last = (asked, asked) if asked else (ended - _LONGEST, ended)
    minutes = {m.hour * 60 + m.minute for m in (first + timedelta(minutes=n) for n in range(int((last - first).total_seconds()) // 60 + 1))}
    found = {}
    for setting in _SETTINGS:
        said = {_at(settings.active_schedule(setting), minute) for settings in captures for minute in minutes}
        found[setting] = said.pop() if len(said) == 1 else None
    return found


def _around(store, asked: datetime, ended: datetime) -> list:
    """The settings captured last before a bolus and first after it, or none where that is not known: one is
    missing, or the phone's clock went back near it, when a later capture can have an earlier time."""
    before, after = _capture(store, "MAX", "<=", asked), _capture(store, "MIN", ">", ended)
    if before is None or after is None:
        return []
    if any(parse_t(start) <= after.captured_at and parse_t(end) >= before.captured_at for start, end in lived.repeated(store.conn)):
        return []
    return [before.settings, after.settings]


def _capture(store, nearest: str, side: str, t: datetime):
    """The nearest capture on one side of ``t`` that says which profile was active. Those of the app's first
    day name one the pump does not have (#65) until ``captures.py`` has put them right, and so say nothing."""
    rows = store.conn.execute(
        f"SELECT * FROM profile_settings WHERE captured_at = (SELECT {nearest}(captured_at) FROM profile_settings WHERE idp = active_idp AND captured_at {side} ?)",
        (format_t(t),)).fetchall()
    return Store._snapshots_from(rows)[0] if rows else None


def _at(schedule: list, minute: int) -> float | None:
    """What ``schedule`` says at ``minute`` of the day; None for no value, as 0 is on the pump."""
    return max(((start, value) for start, value in schedule if start <= minute), default=(0, None))[1] or None
