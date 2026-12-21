"""The engine's repeated scans of a whole history, answered by searching it instead.

The engine picks the readings, boluses or deliveries of one night, meal or episode by
testing every row of the list it was given, once per night, meal or episode. At a year
of history those tests were most of what Insights and the 90-day basal analysis cost
(#152). Every list it does this to is in time order, so ``between`` finds the two ends
and returns the same rows in the same order; a list that is not in order is tested row
by row, as the engine does.

Only how the rows are found changes. Each replacement calls the engine's own function
on the rows that function would have kept, so the engine still decides every answer.
"""

from __future__ import annotations

import bisect
import threading
from collections import OrderedDict
from datetime import timedelta
from itertools import islice
from operator import attrgetter, le

from ciq_autotune import (analyze, explore_exposures, explore_time_of_day, false_low, finding_case_file,
                          follow_up_comparison, harm, low_events, meal_size, outcomes, outcomes_trend,
                          rest_window, timeline, trial_evidence)
from ciq_autotune.analyzers import ic
from ciq_autotune.analyzers.scenario import engine, evaluation, model_view
from ciq_autotune.analyzers.scenario_config import ScenarioConfig

# A shorter list is quicker to test than to look up.
_WORTH_IT = 400
# Lists whose times are held at once: a pass searches the same few again and again.
_HELD = 12

_lock = threading.Lock()
_held: "OrderedDict[tuple, tuple]" = OrderedDict()
_spans: dict = {}  # the false lows found in a list of times, which is held with them
_time = attrgetter("t")


def forget() -> None:
    """Lets go of every list. Called when a computation pass closes."""
    with _lock:
        _held.clear()
        _spans.clear()


def _lookup(rows: list, make):
    """What ``make`` built from ``rows`` when it was first seen. Holding the list itself
    keeps its id from being another list's."""
    key = (id(rows), make)
    with _lock:
        found = _held.get(key)
        if found is not None and found[0] is rows and found[1] == len(rows):
            _held.move_to_end(key)
            return found[2]
    made = make(rows)
    with _lock:
        _held[key] = (rows, len(rows), made)
        while len(_held) > _HELD:
            _held.popitem(last=False)
    return made


def hold(rows: list, found: list) -> None:
    """``rows`` is a copy of a list whose times are ``found``."""
    with _lock:
        _held[(id(rows), times)] = (rows, len(rows), found)
        while len(_held) > _HELD:
            _held.popitem(last=False)


def times(rows: list):
    """The rows' times, or None when they are not in time order."""
    found = list(map(_time, rows))
    return found if all(map(le, found, islice(found, 1, None))) else None


def between(rows, start, end) -> list:
    """The rows with ``start <= t <= end``, in their order."""
    if type(rows) is list and len(rows) >= _WORTH_IT:
        found = _lookup(rows, times)
        if found is not None:
            return rows[bisect.bisect_left(found, start):bisect.bisect_right(found, end)]
    return [row for row in rows if start <= row.t <= end]


for _module in (explore_exposures, finding_case_file, engine, evaluation, model_view):
    _module._slice = between
rest_window._cgm_in = between

_coverage = rest_window._cgm_coverage
_prior_peak = harm._prior_peak
_delta_doses = ic._ciq_basal_delta_doses
_activity = trial_evidence._basal_activity
_excursion = false_low.excursion_span
_drop = false_low.drop_readings
_records = false_low.false_low_span_records
_DAY = timedelta(days=1)


def _cgm_coverage(readings, start, end, config):
    return _coverage(between(readings, start, end), start, end, config)


def _peak_between(cgm, start, end):
    return _prior_peak(between(cgm, start, end), start, end)


def _basal_index(rows: list):
    return ic._BasalWindowIndex(rows) if _lookup(rows, times) is not None else None


def _ciq_basal_delta_doses(basal_events, t0, t1):
    # The engine's own index, which it builds in only one of the two places it needs it.
    if type(basal_events) is list and len(basal_events) >= _WORTH_IT:
        basal_events = _lookup(basal_events, _basal_index) or basal_events
    return _delta_doses(basal_events, t0, t1)


def _basal_activity(basal, intervals):
    # The intervals are in order and apart, so their rows taken in turn are in order too.
    if type(basal) is not list or len(basal) < _WORTH_IT or not intervals or _lookup(basal, times) is None:
        return _activity(basal, intervals)
    rows = [row for lo, hi in intervals for row in between(basal, lo, hi) if row.t < hi]
    return _activity(rows, [(intervals[0][0], intervals[-1][1])])


def _excursion_span(cgm_sorted, anchor_t, *, scenario_config=ScenarioConfig()):
    # A low ends at any reading above the line, its fall is within two hours before it and its
    # rebound within three after. So with one such reading (or none at all) from 12 to 18
    # hours either side of the anchor, all of it is within a day.
    near = cgm_sorted
    if type(cgm_sorted) is list and len(cgm_sorted) >= _WORTH_IT and _lookup(cgm_sorted, times) is not None:
        sides = [between(cgm_sorted, anchor_t + lo, anchor_t + lo + timedelta(hours=6))
                 for lo in (timedelta(hours=-18), timedelta(hours=12))]
        if all(not side or any(row.bg > scenario_config.gate_low_mgdl for row in side) for side in sides):
            near = between(cgm_sorted, anchor_t - _DAY, anchor_t + _DAY)
    return _excursion(near, anchor_t, scenario_config=scenario_config)


def _span_records(cgm, prompt_responses, *, scenario_config=ScenarioConfig()):
    # Copies of one read share one list of times (``hold``), so they have one set of false lows.
    found = _lookup(cgm, times) if type(cgm) is list and len(cgm) >= _WORTH_IT else None
    if found is None:
        return _records(cgm, prompt_responses, scenario_config=scenario_config)
    key = (id(found), tuple(false_low.false_low_anchors(prompt_responses)), scenario_config)
    with _lock:
        have = _spans.get(key)
    if have is None:
        have = found, _records(cgm, prompt_responses, scenario_config=scenario_config)
        with _lock:
            _spans[key] = have
    return [dict(record) for record in have[1]]


def _drop_readings(cgm, spans):
    if not spans or type(cgm) is not list or len(cgm) < _WORTH_IT or _lookup(cgm, times) is None:
        return _drop(cgm, spans)
    found, kept, at = _lookup(cgm, times), [], 0
    for lo, hi in sorted(spans):
        kept += cgm[at:bisect.bisect_left(found, lo, at)]
        at = bisect.bisect_right(found, hi, at)
    return kept + cgm[at:]


false_low.excursion_span = _excursion_span
for _module in (false_low, analyze, engine, explore_exposures, explore_time_of_day, finding_case_file,
                follow_up_comparison, low_events, meal_size, outcomes, outcomes_trend):
    _module.drop_readings = _drop_readings
for _module in (false_low, engine, explore_exposures, finding_case_file, timeline):
    _module.false_low_span_records = _span_records
rest_window._cgm_coverage = _cgm_coverage
harm._prior_peak = _peak_between
ic._ciq_basal_delta_doses = _ciq_basal_delta_doses
trial_evidence._basal_activity = _basal_activity
