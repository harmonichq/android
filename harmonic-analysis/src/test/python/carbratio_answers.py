"""What the Python engine makes of a store's meals for the carb ratio, for `CarbratioAnswers.kt` to be held against (#230)."""

from __future__ import annotations

from datetime import timedelta

from ciq_autotune import analyze as facade
from ciq_autotune import harm, settings
from ciq_autotune.analyzers import ic, ic_regression, tuning_priority
from ciq_autotune.events import CarbEntry
from ciq_autotune.ic_history import RunIdentity
from ciq_autotune.store import Store

import before_kotlin

_MINUTE = timedelta(minutes=1)
_DAY = timedelta(days=1)
_CFG = ic.IcConfig()


def _t(at) -> str:
    return at.isoformat(sep=" ", timespec="microseconds")


def _run(r) -> list:
    return [_t(r.t), _t(r.end_t), [_t(m.t) for m in r.meals], [m.rescue_carbs for m in r.meals], [_t(t) for t in r.rescue_carb_times],
            r.carbs_covered, r.effective_insulin, r.true_ic, r.bg0, r.outcome_bg, r.bg_outcome_u, r.directional_only, r.prior_action_status == "supported"]


def _counted(runs, boluses, schedule, snapshots, cfg=_CFG) -> list:
    """The runs that the fit is made from, with each one's part in every block, taken from the fit itself, and what it gives."""
    groups = ic.ic_blocks_from_segments(schedule)
    members = ic._run_members(runs, boluses, cfg)
    touched = [{i for i in (ic._block_of(ic._tod(m.t), groups) for m in r.meals) if i is not None} for r in runs]
    _, identities = ic._history_catalog(runs, members, snapshots, schedule, window_start=runs[0].t, window_end=runs[-1].t, cfg=cfg) if runs else ([], {})
    fits = ic_regression._regression_block_fits(groups, runs, touched, members, identities, snapshots, cfg)
    out = {}
    for block, fit in fits.items():
        for r in fit.pool_runs:
            out.setdefault(_t(r.t), []).append([block, fit.ownership_by_run[RunIdentity(r.t)], fit.pool_reason_by_run[RunIdentity(r.t)] == "counted-whole"])
    given = [[block, fit.estimate.value, fit.estimate.lo, fit.estimate.hi, fit.estimate.n] for block, fit in fits.items() if fit.estimate.value is not None]
    return [sorted([t, sorted(parts)] for t, parts in out.items()), sorted(given)]


def _fits() -> list:
    """Fits to made-up meals, as few histories have two ratios: the first two tell the blocks apart, the third in too few draws, and the last not at all."""
    out = []
    for n, share in ((14, lambda i: (1.0, 0.0, (i % 5 + 1) / 6)[i % 3]), (3, lambda i: (1.0, 0.0, 0.4)[i]), (2, lambda i: (1.0, 0.0)[i]), (5, lambda i: 0.5)):
        rows = []
        for i in range(n):
            carbs, a = 20.0 + i * 37 % 61, share(i)
            rows.append((carbs, carbs * (0.1 * a + 0.15 * (1 - a) + (i * 13 % 7 - 3) * 0.008) / carbs, [a, 1 - a]))
        out.append([[e.value, e.lo, e.hi] for e in ic_regression._regression_estimates(rows) if e.value is not None])
    return out


def _blocks(rows) -> dict:
    """What the app is served of each block, and what the patterns and the order of suggestions take from it."""
    blocks = [row.to_dict() for row in rows]
    by_factor = before_kotlin._by_factor(blocks)
    out, from_glucose = [], []
    for row, block in zip(rows, blocks):
        served, evidence = before_kotlin._block(block, by_factor), block["evidence"]
        estimate, gate, value = served["estimate"], evidence["preempted_low_gate"], (block["current_values"] or [None])[0]
        from_glucose.append(served["by_factor"] if estimate else None)
        out.append([
            block["start_min"], block["end_min"], block["member_start_mins"], value,
            [estimate["value"], estimate["lo"], estimate["hi"]] if estimate else None,
            served["recommended"], served["asserts_move"], block["state"] == "numeric", evidence["eligibility"]["band_excludes_programmed"] and estimate is not None,
            [list(run.values()) for run in served["counted_runs"]], served["low_days"], served["window_days"], block["guidance"]["seriousness"] is not None,
            evidence["impact_inputs"]["carbs"], [[rescue["t"], rescue["bolus_t"], rescue["grams"]] for rescue in gate["rescues"]],
            tuning_priority._ic_block_rescue_grams(row),
        ])
    return {"blocks": out, "from_glucose": from_glucose}


def answers(path: str) -> dict:
    with Store.open_queryonly(path) as store:
        cgm, basal, boluses, entries, snapshots = store.cgm_readings(), store.basal_events(), store.bolus_events(), store.carb_entries(), store.settings_snapshots()
        blocks = facade.analyze(store, carb_entries=entries, prompt_responses=store.prompt_responses()).ic_blocks
    lows = harm.find_printed_lows(cgm, boluses, harm.HarmConfig())
    isf = settings.IsfSource.from_snapshots(snapshots)
    schedule = settings.active_schedule(snapshots, "carb_ratio")
    given = [b for b in boluses if b.carbs]
    made_up = sorted([CarbEntry(b.t + (i * 37 % 330) * _MINUTE, None if i % 23 == 0 else i % 30 * 0.7, "unknown", ("manual", "manual", "rise-prompt", "low-prompt")[i % 4])
                      for i, b in enumerate(given) if i % 3 == 0]
                     + [CarbEntry(low.t + (i % 5 * 9 - 10) * _MINUTE, 8.0 + i % 9, "exact", "manual") for i, low in enumerate(lows)], key=lambda e: e.t)
    known = [(entries, lows), (made_up, lows), (made_up, [])]
    runs = [ic.run_burdens(boluses, _CFG, cgm_readings=cgm, isf=isf, carb_entries=of, basal_events=basal, harm_lows=having, prior_action_observed_from=boluses[0].t)
            for of, having in known]
    # As if there had never been a reading, a correction factor, or a basal record.
    bare = ic.run_burdens(boluses, _CFG, cgm_readings=[], isf=settings.IsfSource.fixed(40.0), carb_entries=entries, basal_events=[], harm_lows=lows,
                          prior_action_observed_from=boluses[len(boluses) // 2].t)
    last = cgm[-1].t
    return {
        "runs": [[_run(r) for r in of] for of in runs],
        "bare": [_run(r) for r in bare],
        "pools": [[_t(r.t) for r in ic._run_pool(of[at:at + 9])] for of in (*runs, bare) for at in range(0, len(of), 9)],
        "counted": [_counted([r for r in of if last - (back + 90) * _DAY <= r.t <= last - back * _DAY], boluses, settings.active_schedule(known, "carb_ratio") or schedule, known or snapshots)
                    for of in (*runs, bare) for back in (0, 30, 90, 200) for known in ([s for s in snapshots if s.captured_at <= last - back * _DAY],)],
        "all_counted": [_counted(of, boluses, [(0, 7.0), (420, 9.0), (900, 7.0)], snapshots) for of in runs],
        **_blocks(blocks),
        "fits": _fits(),
    }
