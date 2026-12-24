"""Every answer the app reads for one store at one moment, worked out by the Python in the app, for Kotlin's to
be compared with (docs/design/native-engine.md, section 6).

    python3.14 -m engine_answers <database> <folder> [<cut-off day> or -] [<days>]

It leaves the database as it is, and writes these files to the folder:

    store.sqlite  the copy the answers are of: with a cut-off, the store as it was when that day ended. It has the
                  changes Python found in it and recorded, as the app's own store has once Insights has read it
    answers.json  {"moment": ..., "answers": {"overview": ..., "basal 14": ..., "day 2026-12-20": ..., ...}}
    rows.json     and one for each other piece: what `<piece>_answers.py`, beside Kotlin's tests, makes of the store

``days``: how many days it answers, back from the newest (7), or the dates themselves, with commas between.
The clock stands at the store's newest data throughout, so the same store has the same answers whenever it is asked.

It must be the version of Python in the app, 3.14, since an older one adds up differently in the last digits.
Whatever goes wrong, it names the place and never prints a value, as the database can be a real one.
"""

from __future__ import annotations

import importlib
import json
import logging
import os
import shutil
import sqlite3
import sys
import traceback
import warnings
from contextlib import closing
from datetime import date, datetime, timedelta

from ciq_autotune import store as engine_store
from ciq_autotune.meal_size import build_meal_size_windows
from ciq_autotune.store import Store

from harmonic_data import answers, server

# What each table of the store holds the time of its rows in, by the clock on the wall.
_TIMES = (("cgm_readings", "t"), ("bolus_events", "t"), ("basal_events", "t"), ("pump_events", "t"), ("iob_events", "t"),
          ("carb_entries", "t"), ("carb_entries", "created_at"), ("prompt_responses", "answered_at"), ("profile_settings", "captured_at"),
          ("guidance_preferences", "decided_at"), ("focus", "pinned_at"), ("plan_history", "applied_at"), ("plan_draft", "updated_at"), ("lived_times", "t"))
# The engine's record of the changes it watches. It is made again from the captures, as of the cut-off, but not what
# was decided about them: a trial ended by hand is open again, and a Done is forgotten.
_FOLLOW_UP = ("follow_up_records", "follow_up_frontier", "follow_up_requests")
# The app's own, whose rows go by a bolus's or a carb entry's number.
_BY_NUMBER = (("filled_settings", "seq_num", "bolus_events", "seq_num"), ("app_parts", "seq_num", "bolus_events", "seq_num"))

# The parts of the analysis that no answer the app reads shows by itself. The same as `PIECES` in Pieces.kt.
PIECES = ("rows", "rules", "estimates", "carbratio", "basal", "changes", "detectors", "meals")


def copy(database: str, out: str) -> None:
    """A copy of the store and of the writes still beside it. It is not opened where it is: SQLite would leave files there."""
    for beside in ("", "-wal"):
        if os.path.exists(database + beside):
            shutil.copyfile(database + beside, out + beside)


def cut(store_path: str, day: str) -> None:
    """Takes out of the store all that came after ``day`` ended. A row changed since then stays as it is now."""
    end = f"{date.fromisoformat(day) + timedelta(days=1)} 00:00:00"
    with closing(sqlite3.connect(store_path)) as conn, conn:
        have = {name for (name,) in conn.execute("SELECT name FROM sqlite_master WHERE type = 'table'")}
        for table, time in _TIMES:
            if table in have:
                conn.execute(f"DELETE FROM {table} WHERE {time} >= ?", (end,))
        for table in _FOLLOW_UP:
            if table in have:
                conn.execute(f"DELETE FROM {table}")
        for table, number, of, its in _BY_NUMBER:
            if table in have:
                conn.execute(f"DELETE FROM {table} WHERE {number} NOT IN (SELECT {its} FROM {of})")
        if "lived_zones" in have:
            # The moment the day ended at, by the offset the phone had then.
            offsets = conn.execute("SELECT since, offset FROM lived_zones ORDER BY since DESC").fetchall()
            wall = int((datetime.fromisoformat(end) - datetime(1970, 1, 1)).total_seconds())
            ended = next((wall - offset for since, offset in offsets if since + offset < wall), wall)
            conn.execute("DELETE FROM lived_zones WHERE since >= ?", (ended,))
            for table in ("lived_readings", "lived_records"):
                conn.execute(f"DELETE FROM {table} WHERE moment >= ?", (ended,))


def every(store_path: str, days) -> dict:
    """The moment, and every answer for it by its name."""
    with Store.open(store_path) as store:
        moment = store.latest_data_instant()
        first, last = store.cgm_day_bounds()
    if first is None:
        raise SystemExit("the store has no reading before the cut-off")
    # Each module of the engine that asks what time it is has the function under its own name.
    for module in list(sys.modules.values()):
        if getattr(module, "wall_clock_now", None) is not None:
            module.wall_clock_now = lambda after=None: moment
    if isinstance(days, int):
        newest = date.fromisoformat(last)
        days = [d.isoformat() for d in (newest - timedelta(days=n) for n in range(days)) if d.isoformat() >= first]
    elif any(not first <= date.fromisoformat(day).isoformat() <= last for day in days):
        raise SystemExit("a day asked for is not in the store at this cut-off")

    def of(text):
        return json.loads(text)["answer"]

    with Store.open(store_path) as store:
        meals = build_meal_size_windows(store)  # Kotlin's in the app
    overview = {days: {**window, "meal_size": meals[days]} for days, window in of(answers.overview(store_path)).items()}
    found = {"overview": overview, "status": of(answers.status(store_path))}
    found.update({f"basal {window}": of(answers.basal(store_path, window)) for window in answers.WINDOWS})
    found.update({f"day {day}": of(answers.day(store_path, day)) for day in days})
    found.update({f"navigator {month}": of(answers.navigator(store_path, month)) for month in sorted({day[:7] for day in days})})
    # Last: its read records the changes it finds in the store.
    found["insights"] = json.loads(server.read(store_path))
    del found["insights"]["analysis_generation"]  # drawn at random by each start of the server
    return {"moment": str(moment), "answers": found}


def main(database: str, folder: str, cut_off: str = "-", days: str = "7") -> None:
    os.makedirs(folder, exist_ok=True)
    store_path = os.path.join(folder, "store.sqlite")
    copy(database, store_path)
    if cut_off != "-":
        cut(store_path, cut_off)
    found = every(store_path, int(days) if days.isdigit() else days.split(","))
    with closing(sqlite3.connect(store_path)) as conn:
        conn.execute("PRAGMA journal_mode = DELETE")  # so that the one file is all of it
    with open(os.path.join(folder, "answers.json"), "w") as f:
        json.dump(found, f)
    for piece in PIECES:
        with open(os.path.join(folder, f"{piece}.json"), "w") as f:
            json.dump(importlib.import_module(f"{piece}_answers").answers(store_path), f)


assert engine_store.wall_clock_now  # the one clock ``every`` stops; without it the answers would hang on the hour

if __name__ == "__main__":
    if sys.version_info[:2] != (3, 14):
        sys.exit("it needs Python 3.14, the version in the app")
    # Nor may anything the engine logs or warns of say one.
    logging.disable(logging.CRITICAL)
    warnings.simplefilter("ignore")
    try:
        main(*sys.argv[1:])
    except Exception as e:
        # The message can hold a value, so only the kind of error and where it came from are said.
        places = [f"  {os.path.basename(f.filename)}:{f.lineno} in {f.name}" for f in traceback.extract_tb(e.__traceback__)]
        sys.exit("\n".join([f"{type(e).__name__} in Python's engine, at", *places]))
