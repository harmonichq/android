"""What the Python engine's estimates, limits, lows and clean windows make of a store, for `EstimatesAnswers.kt` to be held against (#230)."""

from __future__ import annotations

from datetime import timedelta

from ciq_autotune import harm, safety, uncertainty
from ciq_autotune.events import CarbEntry
from ciq_autotune.model import CleanWindow
from ciq_autotune.settings import basal_at_pump_step, carb_ratio_at_pump_step
from ciq_autotune.store import Store

from harmonic_data import lows as app_lows  # The app's rule: lows never hold a suggestion back.

_MINUTE = timedelta(minutes=1)
_DAY = timedelta(days=1)
_HARM = harm.HarmConfig()
_SAFETY = safety.SafetyConfig()
_CAUSES = {harm.HarmArm.BASAL: "BASAL", harm.HarmArm.ISF: "CORRECTION_FACTOR", harm.HarmArm.IC: "CARB_RATIO", harm.HarmArm.UNATTRIBUTED: "UNKNOWN"}


def _t(at) -> str:
    return at.isoformat(sep=" ", timespec="microseconds")


def _estimate(e) -> list:
    return [e.value, e.lo, e.hi, e.n, e.wide]


def _step(set_rate, estimate, direction, lows) -> list:
    """As `analyze_basal` does it: [lows] is None with none at that hour, and else whether they recur."""
    rate, status = safety.cap(set_rate, estimate.value, _SAFETY, estimate, supported_direction=direction)
    if lows is not None:
        rate, status = app_lows._basal(set_rate, rate, status, _SAFETY, nudge=lows, median=estimate.value, estimate=estimate)
    return [rate, str(status), status.actionable]


def _window(basal, cgm, boluses, events, entries, start, end) -> dict:
    near = lambda rows: [r for r in rows if start - _DAY <= r.t <= end]
    window = CleanWindow(near(basal), near(cgm), near(boluses), near(events), carb_entries=near(entries))
    samples = lambda *of: [[_t(s.t), s.rate, s.programmed_rate] for s in window.samples(*of)]
    return {
        "all": samples(), "some": samples(start + timedelta(minutes=7, seconds=18), end - _DAY), "from": samples(end - _DAY), "until": samples(None, start + _DAY),
        "why": [window.night_failure((start + n * _DAY).date(), slot) if near(basal + cgm) else "other" for n in range(-2, (end - start).days + 2) for slot in range(48)],
    }


def answers(path: str) -> dict:
    with Store.open_queryonly(path) as store:
        cgm, basal, boluses, events, entries = store.cgm_readings(), store.basal_events(), store.bolus_events(), store.pump_events(), store.carb_entries()
    rates = [e.basal_rate for e in basal if e.basal_rate is not None]
    samples = [rates[at:at + n] for n in range(13) for at in range(n, len(rates), len(rates) // 25)] + [rates[-40:], rates[-200::7]]
    medians = [uncertainty.estimate_median(s) for s in samples]
    pairs = [(b.carbs or 0.0, b.insulin or 0.0) for b in boluses]
    groups = [[pairs[at + g * 3:at + g * 3 + g % 4] for g in range(n)] for n in (0, 1, 2, 3, 5, 9, 20) for at in range(0, len(pairs), len(pairs) // 9)]
    groups += [[[(5.0, 0.0)], [(3.0, 0.0), (2.0, 0.0)]], [[(5.0, 0.0)], [(3.0, 1.0)], [(4.0, 0.0)]]]
    signs = [[[1 if (n * n + slot * 7 + k) % 11 > k % 12 else -1 for n in range((slot * k) % 90)] for slot in range(48)] for k in range(40)]
    lows = harm.find_printed_lows(cgm, boluses, _HARM)
    last = cgm[-1].t
    changes = [{}, {slot: last - slot * 3 * _DAY for slot in range(0, 48, 2)}, {slot: last - _DAY for slot in range(48)}]
    nights = [harm.basal_harm(cgm, boluses, 30, _HARM, lows=[low for low in lows if low.t >= last - days * _DAY], slot_epochs=since)
              for days in (10, 30, 90, 400) for since in changes]
    made_up = [CarbEntry(b.t + (i % 7) * 45 * _MINUTE, None if i % 11 == 0 else i % 40 * 0.7, "unknown", ("manual", "manual", "rise-prompt", "low-prompt")[i % 4])
               for i, b in enumerate(boluses) if i % 5 == 0]
    return {
        "medians": [_estimate(e) for e in medians],
        "ratios": [_estimate(uncertainty.estimate_pooled_ratio_clustered(g)) for g in groups],
        "excludes": [[e.excludes(x, step) for x in (None, e.lo, e.hi, e.value, (e.lo or 0) - 0.0006, (e.hi or 0) + 0.0006, 0.5, 9.0)]
                     for e in medians[::3] for step in (basal_at_pump_step, carb_ratio_at_pump_step)],
        "frequencies": [[*uncertainty.wilson(k, n), uncertainty.wilson_wide(k, n)] for n in range(45) for k in range(n + 1)],
        "steps": [_step(rate, e, direction, recur) for e in medians[::2] for rate in (None, 0.0, 0.1, 0.15, 0.55, e.value, (e.value or 0.4) * 1.04, 1.3, 3.0, 4.0)
                  for direction in (-1, 0, 1) for recur in (None, False, True)],
        "directions": [sorted(safety.basal_sign_directions(s).items()) for s in signs],
        "lows": [[_t(low.t), low.bg, low.iob_u, _CAUSES[low.arm], low.dominant_bolus_t and _t(low.dominant_bolus_t), low.dominant_bolus_iob_u] for low in lows],
        "night_lows": [[[slot in of.nudged_slots, [low["t"].replace("T", " ") for low in harm.basal_harm_evidence(of, slot, 30)["lows"]]] for slot in range(48)] for of in nights],
        "steady": [_window(basal, cgm, boluses, events, of, last - timedelta(days=back), last - timedelta(days=back - 20))
                   for of in (entries, made_up) for back in (20, 40, 60, 200)],
        "nothing_known": [len(CleanWindow([], [], [], []).samples())],
    }
