"""The answers that Kotlin works out, as the app's Python gave them before: what Kotlin is held to (#230).

Nothing in the app calls these. They go when the engine does (docs/design/native-engine.md, piece 22).
"""

from __future__ import annotations

import json
import sqlite3
from collections import defaultdict, namedtuple
from datetime import date, datetime, timedelta, timezone
from typing import Optional
from unittest import mock

from fastapi import Request

from ciq_autotune.analyze import analyze
from ciq_autotune.analyzers.ic_regression import _solve_coefficients
from ciq_autotune.analyzers.scenario import build_model_view, model_view
from ciq_autotune.day_navigator import build_day_navigator
from ciq_autotune.events import format_t
from ciq_autotune.explore_time_of_day import _TARGET_RANGE, build_time_of_day_windows
from ciq_autotune.insulin_summary import build_insulin_windows
from ciq_autotune.meal_size import build_meal_size_windows
from ciq_autotune.outcomes import summarize_outcomes
from ciq_autotune.pending_prompts import build_pending_prompts
from ciq_autotune.store import Store
from ciq_autotune.timeline import timeline

import app_boluses  # noqa: F401  (changes the engine as it loads)
from harmonic_data import lived, lows, server  # noqa: F401  (lows changes the engine as it loads)
from harmonic_data.server import _call
from harmonic_data.shared_reads import one_read

# Overview's windows, in days.
WINDOWS = (14, 30, 90)


def _json(value):
    return json.loads(json.dumps(value))


def overview(store_path: str) -> dict:
    """Overview's cards, by the days of each window."""
    with Store.open(store_path) as store:
        cards = {"outcomes": {str(days): summarize_outcomes(store, window_days=days).to_dict() for days in WINDOWS},
                 "time_of_day": build_time_of_day_windows(store), "meal_size": build_meal_size_windows(store), "insulin": build_insulin_windows(store),
                 "basal": {str(days): _basal(store, days) for days in WINDOWS}}
    return {str(days): {name: _json(card[str(days)]) for name, card in cards.items()} for days in WINDOWS}


def _basal(store, window: int) -> list:
    """``/api/analyze?window=``'s ``basal``, without the evidence of each half hour."""
    result = analyze(store, window_days=window, carb_entries=store.carb_entries(), prompt_responses=store.prompt_responses())
    return [{name: slot[name] for name in ("slot", "current", "estimate", "asserts_move", "direction")} for slot in result.to_dict()["basal"]]


def navigator(store_path: str, month: str) -> dict:
    """The date picker's days for ``month`` (``YYYY-MM``)."""
    with Store.open(store_path) as store:
        return _json(build_day_navigator(store, month))


def status(store_path: str) -> dict:
    """Day's frame: the first and latest days with readings, the target range, and the questions."""
    with Store.open(store_path) as store:
        earliest, latest = store.cgm_day_bounds()
        return _json({"earliest_data_day": earliest, "latest_data_day": latest, "target_range": _TARGET_RANGE,
                      "prompts": [x.to_dict() for x in build_pending_prompts(store)]})


def day(store_path: str, iso: str) -> dict:
    """One day with its findings."""
    return {**chart(store_path, iso), "findings": findings(store_path, iso)}


def findings(store_path: str, iso: str) -> list:
    """What happened on one day that the engine found a cause for. When the phone's clock changed that day, each where it was lived."""
    d = date.fromisoformat(iso)
    evaluate = model_view.evaluate

    def whole_days(*rows, window_start=None, **how):
        """The engine's last 30 days start inside one day, and would hold part of its findings. The app had kept that
        day's from the day before, with all of them, so there the engine looks at the days around it, as it does for one before."""
        if window_start is not None and window_start.date() == d:
            return None
        return evaluate(*rows, window_start=window_start, **how)

    with Store.open(store_path) as store, mock.patch.object(model_view, "evaluate", whole_days):
        given = [format_t(b.t) for b in store.bolus_events(f"{d} 00:00:00", f"{d + timedelta(days=1)} 00:00:00") if b.insulin]
        return _json(_placed(store.conn, d, given, build_model_view(store, d)["findings"]))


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
    of_day = stretches(conn, d)
    if not of_day:
        return answer
    places, timeline = Lived(conn, d, of_day), answer["timeline"]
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
        rows.update(conn.execute("SELECT moment, bg FROM lived_readings WHERE moment >= ? AND moment < ?", _span(s)))
    for t, bg in conn.execute("SELECT t, bg FROM cgm_readings WHERE t >= ? AND t < ? AND t NOT IN (SELECT t FROM lived_times)", _day(d)):
        _, i = places.by_time(t)
        rows.setdefault(_seconds(t) - of_day[i].offset, bg)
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
        return [(_seconds(r.t.strftime("%Y-%m-%d %H:%M:%S")), r.bg)
                for r in store.cgm_readings("1970-01-01 00:00:00", "9999-12-31 00:00:00")]


# --- A day the phone's clock changed on ---------------------------------------------------


#: A stretch of one day through which the phone's clock ran on. ``zone`` is its number in the
#: phone's zones, ``start`` and ``end`` its wall-clock times in seconds since 1970, and ``before`` and
#: ``after`` the minutes the clock moved at either end, None where it did not.
Stretch = namedtuple("Stretch", "zone offset start end before after")

_FIRST, _LAST = -(10 ** 12), 10 ** 12


def _seconds(wall: str) -> int:
    return int(datetime.fromisoformat(wall).replace(tzinfo=timezone.utc).timestamp())


def stretches(conn, d: date) -> list:
    """The stretches of day ``d``, in the order lived; empty for a day the clock did not change on."""
    zones = lived._zones(conn)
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


def _day(d: date) -> tuple:
    return f"{d} 00:00:00", f"{d + timedelta(days=1)} 00:00:00"


def _span(s: Stretch) -> tuple:
    return s.start - s.offset, s.end - s.offset


class Lived:
    """Places one day's rows in its stretches."""

    def __init__(self, conn, d: date, of_day: list):
        self._conn, self._stretches = conn, of_day
        self._day = _day(d)

    def at(self, moment: int) -> tuple | None:
        """The wall-clock time and stretch of ``moment``, or None where it is not of this day."""
        for i, s in enumerate(self._stretches):
            lo, hi = _span(s)
            if lo <= moment < hi:
                return lived._wall(moment + s.offset), i
        return None

    def by_time(self, t: str, last: bool = False) -> tuple:
        """Where a time with no moment goes: the first stretch that has it, or the last."""
        wall = _seconds(t)
        order = range(len(self._stretches))
        away = lambda i: max(self._stretches[i].start - wall, wall - self._stretches[i].end, 0)
        return t, min(reversed(order) if last else order, key=away)

    def place(self, t: str, moment) -> tuple:
        """The time a row stored under ``t`` was lived at, and its stretch."""
        return (self.at(moment) if moment is not None else None) or self.by_time(t)

    def moments(self, table: str) -> dict:
        """The moments of a table's rows of the day, by the time each is stored under."""
        found = defaultdict(list)
        for t, moment in self._conn.execute(
                f"SELECT r.t, l.moment FROM {table} r LEFT JOIN lived_records l ON l.kind = '{lived.PUMP}' AND l.id = r.seq_num "
                "WHERE r.t >= ? AND r.t < ? ORDER BY r.t, r.rowid", self._day):
            found[t].append(moment)
        return found


def _placed(conn, d: date, boluses, found: list) -> list:
    """``found``, the engine's findings of day ``d``, each with its stretch and the time it was lived at, when the
    clock changed that day; as they are when it did not. ``boluses``: when each bolus given that day is stored."""
    of_day = stretches(conn, d)
    if not of_day:
        return found
    places = Lived(conn, d, of_day)
    placed, moments = {}, places.moments("bolus_events")  # where the bolus the engine has at each minute went, for the finding it was counted for
    for stored in boluses:
        held = moments.get(stored)
        placed[stored[:16]] = places.place(stored, held.pop(0) if held else None)
    out = []
    for item in found:
        # The engine's table keeps the later of two readings at one time.
        t, i = placed.get(item["t"][:16]) or places.by_time(item["t"], last=True)
        out.append({**item, "t": t, "stretch": i})  # a copy: days worked out together share the engine's
    return out


# --- Insights -----------------------------------------------------------------------------


def insights(store_path: str) -> dict:
    """Everything Insights draws. It records the changes of settings that it finds in the store."""
    with one_read():
        server.follow(store_path)
        return _json(_insights(server._routes(store_path)))


def _insights(routes) -> dict:
    """The server's reads composed as the website's Queue and Changes do (``frontend/ui/app/live.js``:
    ``composeQueue``, ``landQueue``, ``changesRead``), with only the fields the screen prints."""
    def part(route, **query):
        return _call(routes[("GET", route)], **query)

    guided = part("/api/guidance")
    found = part("/api/diagnose/findings")
    analysis = part("/api/analyze", window=30, ignore_changes=False, pool=True)
    roster = part("/api/verify/trials", selected=None, kind="trial", assessment="original")

    habits = [c["subject"] for c in guided["candidates"] if c["kind"] == "habit" and c["admitted"]]
    ranked = [c["subject"] for c in guided["candidates"]
              if c["kind"] == "pattern" and c["admitted"] and not c["preference"]["set_aside"]]
    habit_rows = ({f"finding:{p['action'].split(':')[1]}" for p in found["outcome_patterns"]
                   if p.get("collapse") == "collapse_to_member" and p.get("action")}
                  | {f"finding:{s.split(':')[1]}" for s in habits})
    rows = [r for r in found["rows"] if r["kind"] == "pattern" or r.get("claimed_by") or r["id"] in habit_rows
            or (r["kind"] == "setting" and r.get("members"))]

    admission = roster["admission"]
    comparison = None
    if admission.get("active_kind") == "trial":
        selected = part("/api/verify/trials", selected=admission["active_id"],
                        kind="trial", assessment="retained")["selected"]
        reassessment = (selected.get("reassessment") or {}).get("comparison") or {}
        # As the website does: a comparison is drawn only when the engine has one. An
        # unavailable one (no comparison context, data not yet arrived, ...) serves no
        # before or after view.
        if (reassessment.get("availability") or {}).get("state") == "available":
            comparison = _comparison(reassessment)

    cases = _cases(routes, ranked + habits)
    by_factor = _by_factor(analysis["ic_blocks"])
    return {
        "guidance": {"candidates": [_candidate(c) for c in guided["candidates"] if not c.get("absent")]},
        "findings": {"rows": [_row(r) for r in rows],
                     "outcome_patterns": [{"key": p["key"], "title": p["title"], "collapse": p.get("collapse"),
                                           "action": p.get("action"), "wide": bool(p.get("wide"))}
                                          for p in found["outcome_patterns"]]},
        # A part with neither an estimate nor a move says nothing; one with no programmed value has nothing to hold it to.
        "analyze": {"basal": [s for s in map(_slot, analysis["basal"])
                              if s["current"] is not None and (s["asserts_move"] or s["estimate"])],
                    # A carb ratio's move always has its estimate (``ic_asserts_move``).
                    "ic_blocks": [b for b in (_block(b, by_factor) for b in analysis["ic_blocks"]) if b["current_values"] and b["estimate"]]},
        "cases": cases,
        "changes": {
            "active_id": admission.get("active_id"), "active_kind": admission.get("active_kind"),
            "can_finish_trial": bool(admission.get("can_finish_trial")),
            "trials": [_trial(t, comparison if t["id"] == admission.get("active_id") else None)
                       for t in roster["trials"]],
        },
    }


def _candidate(c: dict) -> dict:
    """A guidance candidate as the Queue reads it: its preference and decision
    flattened, and the website's Queue order rule (``frontend/ui/queue-order.js``):
    queued when admitted, not snoozed and no Done on it waits for the pump. The engine also
    tells of a Done that the pump never got, which the app does not show."""
    set_aside = bool(c["preference"]["set_aside"])
    waiting = (c.get("acknowledgment") or {}).get("state") == "waiting"
    return {
        "subject": c["subject"], "kind": c["kind"], "title": c["title"], "units": c.get("units"),
        "priority": c.get("priority"), "admitted": bool(c["admitted"]),
        "queued": bool(c["admitted"]) and not set_aside and not waiting,
        "set_aside": set_aside, "decided_at": (c.get("decision") or {}).get("decided_at"),
        "acknowledgment": {"state": "waiting"} if waiting else None,
        "state_token": c.get("state_token"),
    }


def _row(r: dict) -> dict:
    return {
        "id": r["id"], "kind": r["kind"], "title": r["title"], "chips": r.get("chips") or [],
        "count_sentences": r.get("count_sentences"), "parameter": r.get("parameter"),
        "span": r.get("span") and {"start_min": r["span"]["start_min"], "end_min": r["span"]["end_min"]},
        "members": r.get("members") and [{"start_min": m["start_min"]} for m in r["members"]],
        "served_as": r.get("served_as") and {"count_sentences": r["served_as"].get("count_sentences")},
    }


# The nights or meal runs an estimate needs: the engine prints no carb ratio from fewer
# (``IcConfig.min_runs``), and the range of one or two is no measure of how well it is known.
# From here up the engine's ``wide`` says only that a range is broad, as its own width does.
_MIN_SAMPLES = 3


def _estimate(b: dict, samples: int) -> Optional[dict]:
    """The engine's estimate for this slot or block, from its ``samples``; none from too few."""
    e = {k: b["estimate"][k] for k in ("value", "lo", "hi")}
    return e if samples >= _MIN_SAMPLES and None not in e.values() else None


def _slot(b: dict) -> dict:
    """A basal slot, with its estimate if it has one, its nights, and whether it stages a move, then
    with the lows in its half hour. Recurring lows stage one with no estimate: one step down where
    there are no clean nights."""
    estimate = _estimate(b, b["days"])
    lows = (b["evidence"].get("harm") or {}).get("lows") if b["asserts_move"] else None
    return {
        "slot": b["slot"], "current": b["current"], "recommended": b["recommended"], "days": b["days"],
        "asserts_move": b["asserts_move"], "estimate": estimate,
        "night_roster": [{k: n[k] for k in ("date", "delivered_rate", "glucose_entry", "glucose_exit")}
                         for n in b["evidence"]["night_roster"]],
        "lows": [{"t": low["t"], "bg": low["bg"]} for low in lows or []],
    }


# A step small enough that the fit stays possible; the fit is linear in it, so its size changes nothing else.
_STEP = 1e-3


def _by_factor(blocks: list) -> dict:
    """How much of each block's 1 / carb ratio, in units per gram, comes from the change of glucose over
    its meals, by block. The engine divides that change by the correction factor, so with a factor ``k`` times as high the
    estimate is ``1 / (1 / value + by_factor * (1 / k - 1))``. It is the engine's own fit, with that part grown by a step."""
    ids = [b["block_id"] for b in blocks]
    counted, shares = {}, {}
    for b in blocks:
        own = {run["t"]: run for run in b["evidence"]["runs"]}
        for t in (run["t"] for run in b["evidence"]["counted_runs"]):
            counted[t] = own[t]
            shares[t, b["block_id"]] = own[t]["ownership"]
    seen = [i for i in ids if any(shares.get((t, i)) for t in counted)]
    if not seen:
        return {}

    def fit(step):
        return _solve_coefficients([
            (run["carbs"], (run["effective_insulin"] + step * (run["bg_outcome_u"] or 0)) / run["carbs"],
             [shares.get((t, i)) or 0.0 for i in seen]) for t, run in counted.items()])
    try:
        return {i: (grown - now) / _STEP for i, now, grown in zip(seen, fit(0), fit(_STEP))}
    except ZeroDivisionError:  # the engine has no estimate then either
        return {}


def _block(b: dict, by_factor: dict) -> dict:
    """A carb-ratio block, with its estimate if it has one, its runs with the ``share`` of each that is
    its own, whether it stages a move, and the days with a low after its meals. Which runs count is
    ``counted_runs``' to say; ``runs`` has what each was made of."""
    runs = {run["t"]: run for run in b["evidence"]["runs"]}
    channels = b["evidence"]["recurrence_channels"]
    return {
        "block_id": b["block_id"], "start_min": b["start_min"], "end_min": b["end_min"],
        "current_values": b["current_values"], "recommended": b["recommended"],
        "asserts_move": b["asserts_move"], "estimate": _estimate(b, b["n_runs"]),
        "by_factor": by_factor.get(b["block_id"]), "low_days": channels["low_days"], "window_days": channels["window_days"],
        "counted_runs": [{"t": run["t"], "true_ic": run["true_ic"], "share": runs[run["t"]]["ownership"], **{k: runs[run["t"]][k] for k in ("carbs", "start_bg", "outcome_bg")}}
                         for run in b["evidence"]["counted_runs"]],
    }


def _bins(points: list) -> list:
    return [{"minute": p["minute"], "median": p["median"], "p25": p["p25"], "p75": p["p75"]} for p in points]


def _case(subject: str, case: dict) -> dict:
    """``caseFile``: the trace chart, and a standalone habit's own count."""
    traces = case["traces"]
    out = {"traces": {"anchor": traces["anchor"], "window_min": traces["window_min"],
                      "pattern": _bins(traces["pattern"]["points"]),
                      "typical": _bins(traces["typical"]["points"])}}
    if subject.startswith("habit:"):
        summary = case["summary"]
        out["summary"] = {k: summary[k] for k in ("claimed", "denominator", "noun")}
    return out


def _cases(routes, subjects: list) -> dict:
    """Each subject's case file by its key; a subject with no inspectable member has none."""
    files = {}
    if subjects:
        preparation = _call(routes[("GET", "/api/diagnose/finding-case-file-preparation")], Request())
    for subject in subjects:
        kind, key = subject.split(":", 1)
        finding = f"finding:{key}" if kind == "habit" else subject
        answer = routes[("GET", "/api/diagnose/finding-case-file")](Request({
            "projection_id": preparation["projection_id"], "finding_id": finding, "alignment": "event"}))
        if getattr(answer, "status_code", 200) != 404:
            files[key] = _case(subject, getattr(answer, "content", answer))
    return files


def _trial(t: dict, comparison=None) -> dict:
    ending = t.get("ending") or {}
    assessed = (ending.get("assessment") or {}).get("outcomes")
    return {
        "id": t["id"], "parameter": t["parameter"], "before": t.get("before"), "after": t.get("after"),
        "block": t.get("block"), "changed_at": t["changed_at"], "state": t["state"],
        "maturing": {"days_elapsed": t["maturing"]["days_elapsed"], "days_required": t["maturing"]["days_required"]},
        "target_metrics": t.get("target_metrics") or [],
        "ending": assessed and {"outcomes": [
            {"key": o["key"], "state": (o.get("assessment") or {}).get("state")} for o in assessed]} or None,
        "reassessment": comparison,
    }


def _comparison(c: dict) -> dict:
    """``trimmed``: the active Trial's metrics before and after, and each arm's trace."""
    def arm(name):
        trace = c["views"][name]["trace"]
        return {"episodes": trace["episodes"],
                "bins": [{"t": b["t"], "median": b["median"], "p25": b["p25"], "p75": b["p75"]}
                         for b in trace["bins"]]}
    return {"outcomes": [{"key": o["key"], "unit": o["unit"], "before": o.get("before"), "after": o.get("after")}
                         for o in c["outcomes"]],
            "before": arm("before"), "after": arm("after")}
