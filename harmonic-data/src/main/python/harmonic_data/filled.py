"""The settings a bolus sent from the app was given under, filled in from the pump's profile
(#323, docs/adr/adr-323-filled-settings.md).

The pump records the carb ratio, correction factor and target it worked with on each bolus it works
out itself. A bolus sent to it over Bluetooth has none of the three, and the engine leaves a meal
whose bolus has no carb ratio out of the carb ratio's evidence. The pump's profile is captured every
hour and on a change, so what it said at that moment is mostly known.

``filled_settings``, in the store beside the engine's tables, has a row for each such bolus: when it
was asked for by the pump's own clock, and the values filled in. A value there was filled in, one
only in the engine's table was recorded.
"""

from __future__ import annotations

from datetime import datetime, timedelta

from ciq_autotune.store import Store, format_t, parse_t

_CREATE = ("CREATE TABLE IF NOT EXISTS filled_settings "
           "(seq_num INTEGER PRIMARY KEY, asked_t TEXT, isf REAL, target_bg REAL, carb_ratio REAL)")

_SETTINGS = ("isf", "target_bg", "carb_ratio")

# A bolus with its request that carries none of the three. One without its request (#170) is not known to be such.
_NONE_RECORDED = "bolus_options IS NOT NULL AND isf IS NULL AND target_bg IS NULL AND carb_ratio IS NULL"

# A bolus is stored at its end. The longest took a little over 4 minutes from its request.
_LONGEST = timedelta(minutes=10)


def restore(store, boluses: list) -> None:
    """Puts what was filled in before into these rows, as the engine makes them of the pump's records,
    so that writing them again changes nothing."""
    store.conn.execute(_CREATE)
    for row in boluses:
        if row["bolus_options"] is not None and all(row[s] is None for s in _SETTINGS):
            held = store.conn.execute(
                f"SELECT {', '.join(_SETTINGS)} FROM filled_settings WHERE seq_num = ?", (row["seq_num"],)).fetchone()
            row.update(zip(_SETTINGS, held or ()))


def fill(store, asked: dict, others: bool = False) -> int:
    """Fills in the stored boluses that have no settings and whose profile is known; returns how many.

    ``asked`` is when boluses were asked for by the pump's own clock, by sequence number, and is kept.
    A stored bolus it has never been told of is left alone, or with ``others`` is taken to be stored on
    the pump's own clock, as the website's are, which has the time each ended and not when it was asked for.

    All in one transaction, so a stop leaves nothing half done, and doing it again changes nothing."""
    store.conn.execute(_CREATE)
    changed = 0
    with store._write_transaction():
        store.conn.executemany(
            f"INSERT OR IGNORE INTO filled_settings (seq_num, asked_t) SELECT seq_num, ? FROM bolus_events WHERE seq_num = ? AND {_NONE_RECORDED}",
            [(t, seq) for seq, t in asked.items()])
        if others:
            store.conn.execute(f"INSERT OR IGNORE INTO filled_settings (seq_num) SELECT seq_num FROM bolus_events WHERE {_NONE_RECORDED}")
        for seq, asked_t, t, carbs in store.conn.execute(
                f"SELECT seq_num, asked_t, t, carbs FROM filled_settings JOIN (SELECT seq_num, t, carbs FROM bolus_events WHERE {_NONE_RECORDED}) "
                "USING (seq_num)").fetchall():
            values = _in_force(store, parse_t(t), parse_t(asked_t) if asked_t else None)
            if not carbs:
                values["carb_ratio"] = None  # as the engine has it for the pump's own
            if any(values.values()):
                for table in ("filled_settings", "bolus_events"):
                    store.conn.execute(f"UPDATE {table} SET isf = :isf, target_bg = :target_bg, carb_ratio = :carb_ratio WHERE seq_num = :seq",
                                       {**values, "seq": seq})
                store.touched.add(t[:10])
                changed += 1
        if changed:
            store._advance_revision(recorded_data=True)
    return changed


def _in_force(store, ended: datetime, asked: datetime | None) -> dict:
    """The settings a bolus was given under, each None where that is not certain: the captures of the
    pump's profile before and after it must agree on it, at every minute it can have been asked for."""
    captures = [_capture(store, "MAX", "<=", ended - _LONGEST), _capture(store, "MIN", ">", ended)]
    first, last = (asked, asked) if asked else (ended - _LONGEST, ended)
    minutes = {m.hour * 60 + m.minute for m in (first + timedelta(minutes=n) for n in range(int((last - first).total_seconds()) // 60 + 1))}
    found = {}
    for setting in _SETTINGS:
        said = {_at(settings.active_schedule(setting), minute) for settings in captures if settings for minute in minutes}
        found[setting] = said.pop() if all(captures) and len(said) == 1 else None
    return found


def _capture(store, nearest: str, side: str, t: datetime):
    """The nearest capture on one side of ``t`` that says which profile was active. Those of the app's first
    day name one the pump does not have (#65), and so say nothing."""
    rows = store.conn.execute(
        f"SELECT * FROM profile_settings WHERE captured_at = (SELECT {nearest}(captured_at) FROM profile_settings WHERE idp = active_idp AND captured_at {side} ?)",
        (format_t(t),)).fetchall()
    return Store._snapshots_from(rows)[0].settings if rows else None


def _at(schedule: list, minute: int) -> float | None:
    """What ``schedule`` says at ``minute`` of the day; None for no value, as 0 is on the pump."""
    return max(((start, value) for start, value in schedule if start <= minute), default=(0, None))[1] or None
