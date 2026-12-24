"""What the Python engine's other detectors make of a store, for `DetectorsAnswers.kt` to be held against (#230).

A history has few of what they look for, so each also judges it with every reading lower, and higher."""

from __future__ import annotations

import bisect
from dataclasses import replace
from datetime import timedelta

from ciq_autotune import settings
from ciq_autotune.analyzers.classifiers import classify_carb_undercount, classify_correction_on_iob, classify_correction_stacking
from ciq_autotune.analyzers.classifiers.context_gate import upstream_cause
from ciq_autotune.analyzers.meals import group_meals
from ciq_autotune.analyzers.scenario.anchors import AnchorKind, collect_anchors
from ciq_autotune.analyzers.scenario.attribute import over_treated_rebound_judgment
from ciq_autotune.analyzers.scenario.meal_suspend import classify_meal_owned_suspend
from ciq_autotune.store import Store

_AROUND = timedelta(hours=5)


def _t(at) -> str | None:
    return None if at is None else at.isoformat(sep=" ", timespec="microseconds")


def _why(verdict) -> str | None:
    assert verdict.matched == (verdict.silence_reason is None)
    return verdict.silence_reason and verdict.silence_reason.value


def _judged(cgm, basal, boluses, isf) -> dict:
    times = [[row.t for row in rows] for rows in (cgm, basal, boluses)]

    def around(start, end):
        return [rows[bisect.bisect_left(at, start - _AROUND):bisect.bisect_right(at, end + _AROUND)] for rows, at in zip((cgm, basal, boluses), times)]

    def undercount(meal):
        return _why(classify_carb_undercount(meal, *around(meal.t, meal.t), isf=isf))

    def suspend(meal):
        near, given, before = around(meal.t, meal.t)
        return _why(classify_meal_owned_suspend(meal, before, near, given))

    def on_board(low):
        near, given, before = around(low.t, low.t)
        found = classify_correction_on_iob(low.t, low.bg, near, before, given)
        return [_why(found), _t(found.correction_t)]

    def over_treated(low):
        near, _, before = around(low.t, low.t)
        found = over_treated_rebound_judgment(near, low.t, low.bg, before)
        none = found.rebound.peak is None
        return [_why(found.verdict), found.rebound.peak, _t(found.rebound.peak_t), None if none else _t(found.rebound.terminal)]

    def stacked(some, every):
        near, given, before = around(some[0].t, some[-1].t)
        found = classify_correction_stacking(some, near, given, iob_boluses=before if every else None)
        return [_why(found), found.previous_seq_num, found.second_seq_num, _t(found.nadir_t) if found.matched else None]

    def explained(t):
        near, given, _ = around(t, t)
        return upstream_cause(t, near, given).explained

    meals = group_meals(boluses)
    lows = [a for a in collect_anchors((), cgm) if a.kind is AnchorKind.LOW]
    corrections = [a.bolus for a in collect_anchors(boluses, ()) if a.kind is AnchorKind.CORRECTION]
    some = [corrections[i:i + 2 + i % 4] for i in range(len(corrections))]
    return {
        "undercount": [undercount(meal) for meal in meals],
        "meal_suspend": [suspend(meal) for meal in meals],
        "on_board": [on_board(low) for low in lows],
        "over_treated": [over_treated(low) for low in lows],
        "corrections": [b.seq_num for b in corrections],
        "stacked": [stacked(one, False) for one in some],
        "stacked_on_every_bolus": [stacked(one, True) for one in some],
        "explained": [explained(r.t) for r in cgm[::11]],
    }


def answers(path: str) -> dict:
    with Store.open_queryonly(path) as store:
        cgm, basal, boluses, snaps = store.cgm_readings(), store.basal_events(), store.bolus_events(), store.settings_snapshots()
    isf = settings.IsfSource.from_snapshots(snaps)
    suspends = [a for a in collect_anchors((), (), basal) if a.kind is AnchorKind.SUSPEND]
    return {
        "suspends": [[_t(a.span_start), _t(a.span_end)] for a in suspends],
        **{str(by): _judged([replace(r, bg=r.bg and r.bg + by) for r in cgm], basal, boluses, isf) for by in (0, -45, 60)},
    }
