"""What the Python engine makes of a store's patterns and the order of suggestions, for `InsightsAnswers.kt` to be held against (#230).

A history has few of the patterns and changes there can be, so it is also read with glucose lower or higher and other settings on the pump."""

from __future__ import annotations

import json
import os
import shutil
import sqlite3
import tempfile
from contextlib import closing

from ciq_autotune.analyze import analyze
from ciq_autotune.analyzers.scenario import build_scenarios
from ciq_autotune.explore_exposures import build_exposures
from ciq_autotune.findings_projection import prepare_findings_projection
from ciq_autotune.guidance import COMPARISON_VERSION, baseline_for
from ciq_autotune.store import Store
from ciq_autotune.watched_change import setting_acknowledgments
from ciq_autotune.window_membership import WindowQuery

import before_kotlin

# What is added to glucose, and what the carb ratios and the basal rates on the pump are multiplied by.
WAYS = ((0, 1.0, 1.0), (-45, 0.75, 1.5), (60, 1.5, 0.75), (-20, 1.5, 1.0))


def _changed(path: str, out: str, glucose: int, ratio: float, basal: float) -> None:
    shutil.copy(path, out)
    with closing(sqlite3.connect(out)) as conn:
        conn.execute("UPDATE cgm_readings SET bg = bg + ?", (glucose,))
        conn.execute("UPDATE bolus_events SET carb_ratio = carb_ratio * ?", (ratio,))
        conn.execute("UPDATE basal_events SET profile_basal_rate = profile_basal_rate * ?", (basal,))
        for row, segments in conn.execute("SELECT rowid, segments_json FROM profile_settings").fetchall():
            scaled = [[start, rate * basal, isf, value * ratio, *rest] for start, rate, isf, value, *rest in json.loads(segments)]
            conn.execute("UPDATE profile_settings SET segments_json = ? WHERE rowid = ?", (json.dumps(scaled), row))
        conn.commit()


def _projection(path: str):
    with Store.open_queryonly(path) as store:
        analysis = analyze(store, window_days=30, pool_agreeing_basal_regimes=True, carb_entries=store.carb_entries(), prompt_responses=store.prompt_responses())
        return prepare_findings_projection(analysis=analysis.to_dict(), exposures=build_exposures(store, window_days=30), scenarios=build_scenarios(store, window_days=30).to_dict())


def _rows(found: dict, candidates: list) -> list:
    """Those the app is given, as before_kotlin.py's `_insights` chooses them."""
    shown = ({f"finding:{p['action'].split(':')[1]}" for p in found["outcome_patterns"] if p["collapse"] == "collapse_to_member" and p["action"]}
             | {f"finding:{c['lever']}" for c in candidates if c["kind"] == "habit" and c["admitted"]})
    rows = [before_kotlin._row(r) for r in found["rows"] if r["kind"] == "pattern" or r["claimed_by"] or r["id"] in shown or r["kind"] == "setting"]
    # The app makes its own sentence of each count.
    for counts in [r["count_sentences"] for r in rows] + [(r["served_as"] or {}).get("count_sentences") for r in rows]:
        for count in counts or []:
            del count["sentence"], count["outcome"]
    return rows


def _answered(candidate: dict) -> list:
    c = before_kotlin._candidate(candidate)
    return [c["subject"], c["queued"], c["set_aside"], c["decided_at"], (c["acknowledgment"] or {}).get("state") == "waiting"]


def answers(path: str) -> dict:
    out, before = {}, []
    with Store.open_queryonly(path) as store:
        own, done = store.guidance_preferences(), setting_acknowledgments(store)
    for way in WAYS:
        with tempfile.TemporaryDirectory() as at:
            changed = os.path.join(at, "store.sqlite")
            _changed(path, changed, *way)
            projection = _projection(changed)
        candidates = projection.guidance()["candidates"]
        # The app has no case for a part that Python could not work out, as there is none.
        assert not any(c["unavailable"] for c in candidates)
        found = projection.project(WindowQuery.whole_day())
        states = [{"subject": c["subject"], "decided_at": "2026-01-01 00:00:00", "reason": None, **baseline_for(c)} for c in candidates]
        out[" ".join(map(str, way))] = {
            "suggestions": [[c["subject"], c["kind"], c["title"], c["units"], c["priority"], c["admitted"], c["state_token"], s["state"]] for c, s in zip(candidates, states)],
            "snoozed": [[_answered(c) for c in projection.guidance(preferences=saved, acknowledgments=done)["candidates"] if not c.get("absent")]
                        for saved in (own, states, before, [{**s, "comparison_version": "1"} for s in before])],
            "patterns": [[p["key"], p["title"], p["collapse"], p["action"], p["wide"], p["k"], p["n"]] for p in found["outcome_patterns"]],
            "findings": _rows(found, candidates),
        }
        before = states
    assert COMPARISON_VERSION != "1"
    return out
