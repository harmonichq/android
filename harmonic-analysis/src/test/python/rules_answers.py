"""What the Python engine's shared rules make of a store, for `RulesAnswers.kt` to be held against (#230).

A history has few false lows and few carb entries, so both sides also make up the same ones all through it."""

from __future__ import annotations

import bisect
from dataclasses import replace
from datetime import timedelta

from ciq_autotune import carbs, false_low, insulin, rest_window
from ciq_autotune.analyzers import meals
from ciq_autotune.analyzers.scenario.anchors import AnchorKind, collect_anchors
from ciq_autotune.analyzers.scenario.preempted import preempted_low_entries
from ciq_autotune.analyzers.scenario.segment import guarded_rebound
from ciq_autotune.events import CarbEntry
from ciq_autotune.model import CgmSeries
from ciq_autotune.store import Store

_MINUTE = timedelta(minutes=1)
_CURVES = ((75.0, 300.0), (75.0, 180.0))


def _t(at) -> str | None:
    return None if at is None else at.isoformat(sep=" ", timespec="microseconds")


def _spans(spans) -> list:
    return [[_t(start), _t(end)] for start, end in spans]


def _false_lows(cgm, responses) -> dict:
    records = false_low.false_low_span_records(cgm, responses)
    kept = false_low.drop_readings(cgm, false_low.spans_from_records(records))
    return {"found": [[_t(r["anchor_t"]), _t(r["start"]), _t(r["end"])] for r in records], "kept": [_t(r.t) for r in kept], "lows": _lows(kept)}


def _lows(cgm) -> list:
    return [[_t(a.t), a.bg, _t(a.span_start), _t(a.span_end)] for a in collect_anchors((), cgm) if a.kind is AnchorKind.LOW]


def _rebound(cgm, t, stop_at=None) -> list:
    # Only the readings that can matter, or a year of history takes an hour.
    times = [r.t for r in cgm]
    near = cgm[bisect.bisect_left(times, t):bisect.bisect_right(times, t + timedelta(hours=4))]
    found = guarded_rebound(near, t, stop_at=stop_at)
    return [_t(found.peak_t), found.peak, _t(found.terminal)]


def _rests(cgm, boluses) -> list:
    return _spans((w.start, w.end) for w in rest_window.detect_rest_windows(cgm, boluses))


def _treated(entries, boluses, cgm) -> list:
    out = []
    times, given = [r.t for r in cgm], [b.t for b in boluses]
    for e in entries:
        near = cgm[bisect.bisect_left(times, e.t - timedelta(hours=1)):bisect.bisect_right(times, e.t + timedelta(hours=1))]
        before = boluses[bisect.bisect_left(given, e.t - timedelta(hours=6)):bisect.bisect_right(given, e.t + timedelta(hours=1))]
        out += [[_t(p.entry.t), p.bucket, _t(p.bolus_t), p.residual_u] for p in preempted_low_entries([e], before, near)]
    return out


def answers(path: str) -> dict:
    with Store.open_queryonly(path) as store:
        cgm, basal, boluses, entries, responses = (store.cgm_readings(), store.basal_events(), store.bolus_events(), store.carb_entries(),
                                                   store.prompt_responses())
    given, read = [b.t for b in boluses], [r.t for r in cgm]
    lows = _lows(cgm)
    nadirs = [a.t for a in collect_anchors((), cgm) if a.kind is AnchorKind.LOW]
    found = meals.group_meals(boluses)
    starts = [meal.t for meal in found]
    moments = [b.t for b in boluses] + nadirs + [r.t + 7 * _MINUTE for r in cgm[::37]]
    asked = [t + n * _MINUTE for i, t in enumerate(nadirs) for n in ((0,), (-14,), (15,), (-40, 16))[i % 4]]
    made_up = [CarbEntry(b.t + (i % 7) * 45 * _MINUTE, None if i % 11 == 0 else i % 40 * 0.7, "unknown", ("manual", "manual", "rise-prompt", "low-prompt")[i % 4])
               for i, b in enumerate(boluses)]
    after = [starts[at] if at < len(starts) else None for at in (bisect.bisect_right(starts, t) for t in nadirs)]
    on_board = [insulin.BolusIob(boluses, *curve) for curve in _CURVES]
    doses = [(b.t, b.insulin) for b in boluses if b.insulin] + insulin.basal_microdoses(basal)
    acted = [insulin.InsulinActivity(doses, *curve) for curve in _CURVES]
    series = CgmSeries(cgm, 10 * _MINUTE)
    on_board_of = [carbs.CarbsOnBoard(carbs.carb_doses([e]), carbs.CARB_ONSET_DELAY_MIN) for e in made_up]
    return {
        "curves": [[insulin.iob_fraction(m / 4 - 10, *curve) for m in range(1300)] for curve in _CURVES],
        "on_board": [[iob.at(t) for t in moments] for iob in on_board],
        "by_bolus": [[[[b.seq_num, units] for b, units in iob.contributions_at(t)] for t in moments] for iob in on_board],
        "basal_doses": [[_t(t), units] for t, units in insulin.basal_microdoses(basal)],
        "acted": [[a.acted(t, t + minutes * _MINUTE) for t in moments] for a in acted for minutes in (5, 300, 480)],
        "meals": [[_t(m.t), [b.seq_num for b in m.members], m.completed, m.carbs, m.insulin] for m in found],
        "next": [_t(meals.next_meal_t(t, boluses[bisect.bisect_left(given, t - timedelta(days=1)):][:400])) for t in moments[::23]],
        "peaks": [[p and _t(p[0]), p and p[1]] for m, following in zip(found, starts[1:] + [None])
                  for p in [meals.meal_peak(m.t, following, cgm[bisect.bisect_left(read, m.t):][:200])]],
        "lows": lows,
        "false_lows": _false_lows(cgm, responses),
        "all_false": _false_lows(cgm, [{"detector": "low", "answer": "false-low", "anchor_t": t} for t in asked]),
        "rebounds": [_rebound(cgm, t) for t in nadirs + [r.t for r in cgm[::41]]],
        "stopped": [_rebound(cgm, t, stop) for t, stop in zip(nadirs, after)],
        "nearest": [series.nearest(t) for t in moments],
        "slopes": [[series.slope(t, minutes * _MINUTE) for t in moments] for minutes in (20, 30)],
        "carb_spans": _spans(carbs.carb_log_exclusion_spans(entries)),
        "made_up_carb_spans": [_spans(carbs.carb_log_exclusion_spans([e])) for e in made_up],
        "joined_carb_spans": _spans(carbs.carb_log_exclusion_spans(made_up)),
        "carbs_gone": [[of.cleared_since(e.t + minutes * _MINUTE, 45.0) for minutes in range(0, 151, 15)] for e, of in zip(made_up, on_board_of)],
        "rests": _rests(cgm, boluses),
        # With a gap of two hours in each night, and readings with no value.
        "rests_with_gaps": _rests([replace(r, bg=None) if r.t.minute == 30 else r for r in cgm if not (r.t.day % 7) <= r.t.hour < r.t.day % 7 + 2 + r.t.day % 5], boluses),
        "treated": _treated(entries, boluses, cgm),
        "made_up_treated": _treated(made_up, boluses, cgm),
    }
