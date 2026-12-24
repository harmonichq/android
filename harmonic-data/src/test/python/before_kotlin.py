"""The answers that Kotlin works out, as the app's Python gave them before: what Kotlin is held to (#230).

Nothing in the app calls these. They go when the engine does (docs/design/native-engine.md, piece 22).
"""

from __future__ import annotations

import json
import sqlite3
from datetime import date, datetime, timedelta

from ciq_autotune.day_navigator import build_day_navigator
from ciq_autotune.events import format_t
from ciq_autotune.explore_time_of_day import build_time_of_day_windows
from ciq_autotune.insulin_summary import build_insulin_windows
from ciq_autotune.meal_size import build_meal_size_windows
from ciq_autotune.outcomes import summarize_outcomes
from ciq_autotune.store import Store
from ciq_autotune.timeline import timeline

import app_boluses  # noqa: F401  (changes the engine as it loads)
from harmonic_data import answers, lived


def _json(value):
    return json.loads(json.dumps(value))


def overview(store_path: str) -> dict:
    """Overview's cards, by the days of each window."""
    with Store.open(store_path) as store:
        cards = {"outcomes": {str(days): summarize_outcomes(store, window_days=days).to_dict() for days in answers.WINDOWS},
                 "time_of_day": build_time_of_day_windows(store), "meal_size": build_meal_size_windows(store), "insulin": build_insulin_windows(store)}
    return {str(days): {name: _json(card[str(days)]) for name, card in cards.items()} for days in answers.WINDOWS}


def navigator(store_path: str, month: str) -> dict:
    """The date picker's days for ``month`` (``YYYY-MM``)."""
    with Store.open(store_path) as store:
        return _json(build_day_navigator(store, month))


def day(store_path: str, iso: str) -> dict:
    """One day with its findings."""
    return {**chart(store_path, iso), **json.loads(answers.findings(store_path, iso))["answer"]}


def chart(store_path: str, iso: str) -> dict:
    """One day (``YYYY-MM-DD``) from midnight to midnight but its findings: its timeline and carb log entries. When the
    phone's clock changed that day, in the order it was lived."""
    d = date.fromisoformat(iso)
    start = datetime(d.year, d.month, d.day)
    end = start + timedelta(days=1)
    with Store.open(store_path) as store:
        drawn = timeline(store, start, end)
        # The engine's timeline has these same boluses without whose they are, which its totals count them by.
        given = [b for b in store.bolus_events(format_t(start), format_t(end)) if b.insulin]
        for item, bolus in zip(drawn["boluses"], given):
            item["control_iq"] = bolus.is_automatic_bolus is True
        return _json(_as_lived(store.conn, d, {
            "timeline": drawn,
            "carb_entries": store.list_carb_entries(format_t(start), format_t(end)),
            "profile_rate_before": store.latest_profile_basal_rate_before(format_t(start)),
        }))


def _as_lived(conn, d: date, answer: dict) -> dict:
    of_day = lived.stretches(conn, d)
    if not of_day:
        return answer
    places, timeline = lived.Lived(conn, d, of_day), answer["timeline"]
    timeline["stretches"] = [{"start": lived._wall(s.start), "end": lived._wall(s.end), "before": s.before, "after": s.after} for s in of_day]
    timeline["cgm"] = _readings(conn, d, of_day, places)
    for key, table in (("boluses", "bolus_events"), ("basal", "basal_events"), ("pump_events", "pump_events")):
        moments = places.moments(table)
        for item in timeline[key]:
            held = moments.get(item["t"])
            item["t"], item["stretch"] = places.place(item["t"], held.pop(0) if held else None)
        timeline[key].sort(key=lambda item: (item["stretch"], item["t"]))
    logged = dict(conn.execute("SELECT id, moment FROM lived_records WHERE kind = ?", (lived.CARB,)))
    for item in answer["carb_entries"]:
        item["t"], item["stretch"] = places.place(item["t"], logged.get(item["id"]))
    return answer


def _readings(conn, d: date, of_day: list, places) -> list:
    """The day's readings in the order lived, each with its stretch: those kept by their moment, and those the
    engine's table has from before that."""
    rows = {}
    for s in of_day:
        rows.update(conn.execute("SELECT moment, bg FROM lived_readings WHERE moment >= ? AND moment < ?", lived._span(s)))
    for t, bg in conn.execute("SELECT t, bg FROM cgm_readings WHERE t >= ? AND t < ? AND t NOT IN (SELECT t FROM lived_times)", lived._day(d)):
        _, i = places.by_time(t)
        rows.setdefault(lived._seconds(t) - of_day[i].offset, bg)
    found = []
    for t, bg in _one_per_slot(rows):
        wall, i = places.at(t) or (None, None)
        if wall is not None:
            found.append({"t": wall, "bg": bg, "stretch": i})
    return found


def _one_per_slot(rows: dict) -> list:
    """``rows`` (bg by moment) as the engine reads readings, one per five-minute slot: by its own
    rule, on a store of these alone in which a moment stands as its time."""
    conn = sqlite3.connect(":memory:")
    with Store(conn) as store:
        store.upsert_cgm({"EventDateTime": lived._wall(moment), "Readings (CGM / BGM)": bg, "Description": None}
                         for moment, bg in rows.items())
        # A range, though it holds them all: a whole read can be answered from another store's (shared_reads.py).
        return [(lived._seconds(r.t.strftime("%Y-%m-%d %H:%M:%S")), r.bg)
                for r in store.cgm_readings("1970-01-01 00:00:00", "9999-12-31 00:00:00")]
