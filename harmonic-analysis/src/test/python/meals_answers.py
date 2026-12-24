"""What the Python engine makes of a store's meals, for `MealsAnswers.kt` to be held against (#230)."""

from __future__ import annotations

import bisect
from datetime import timedelta

from ciq_autotune.analyzers.classifiers import classify_late_bolus, classify_missed_meal
from ciq_autotune.analyzers.classifiers.missed_meal import ReboundOwner
from ciq_autotune.analyzers.meals import group_meals
from ciq_autotune.meal_size import build_meal_size_windows
from ciq_autotune.store import Store

_AROUND = timedelta(hours=5)


def answers(path: str) -> dict:
    with Store.open_queryonly(path) as store:
        cgm, boluses, basal = store.cgm_readings(), store.bolus_events(), store.basal_events()
        sizes = build_meal_size_windows(store)
    times = [[row.t for row in rows] for rows in (cgm, basal, boluses)]

    def around(t):
        return [rows[bisect.bisect_left(at, t - _AROUND):bisect.bisect_right(at, t + _AROUND)] for rows, at in zip((cgm, basal, boluses), times)]

    def late(meal):
        found = classify_late_bolus(meal, *around(meal.t))
        return [found.silence_reason and found.silence_reason.value, found.pre_bolus_slope, found.pre_bolus_bg]

    def missed(t, owner):
        near = around(t)
        found = classify_missed_meal(t, near[0], near[2], near[1], rebound_owner=owner)
        return [found.silence_reason and found.silence_reason.value, found.rise_slope]

    for one in sizes.values():
        del one["window"]
    return {
        "meal_size": sizes,
        "late": [late(meal) for meal in group_meals(boluses)],
        "missed": [missed(r.t, owner) for i, r in enumerate(cgm[::7]) for owner in [ReboundOwner(r.t, 60.0, r.t) if i % 5 == 0 else None]],
    }
