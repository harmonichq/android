"""What the Python engine makes of a store's rows and settings, for `RowsAnswers.kt` to be held against (#230)."""

from __future__ import annotations

from datetime import datetime, timedelta
from types import SimpleNamespace

from ciq_autotune import epochs, ic_history, settings
from ciq_autotune.store import Store

from harmonic_data import shared_reads

_DAY = timedelta(days=1)


def _t(at) -> str | None:
    return None if at is None else str(at)


def _schedule(schedule) -> list:
    return [[start, value] for start, value in schedule]


def _readings(rows) -> list:
    return [[_t(r.t), r.bg] for r in rows]


def _basal(rows) -> list:
    return [[_t(e.t), e.delivery_type, e.duration_mins, e.basal_rate, e.profile_basal_rate] for e in rows]


def _boluses(rows) -> list:
    return [[_t(b.t), b.completion, b.insulin, b.requested_insulin, b.carbs, b.bg, b.user_override, b.extended, b.bolus_options,
             b.correction_insulin, b.food_insulin, b.pump_iob, b.standard_percent, b.extended_duration, b.isf, b.carb_ratio, b.target_bg, b.seq_num,
             b.override_gap, b.is_automatic_bolus] for b in rows]


def _pump_events(rows) -> list:
    return [[_t(e.t), e.event_type, e.duration_mins] for e in rows]


def _carbs(rows) -> list:
    return [[r["id"], r["t"], r["grams"], r["certainty"], r["source"], r["note"], r["created_at"]] for r in rows]


def _epoch(epoch) -> list:
    return [_t(epoch.start), _t(epoch.unverified_before)]


def _blocks(schedule) -> list:
    return [[b.start_min, b.end_min, b.value, list(b.member_start_mins)] for b in ic_history.schedule_blocks(schedule)]


def _runs(boluses) -> list:
    """Every bolus as the first of a run with those of the next three hours, which is not how the engine makes them, but has all kinds."""
    runs = []
    for i, first in enumerate(boluses):
        members = [b for b in boluses[i:i + 40] if b.t < first.t + timedelta(hours=3)]
        runs.append(ic_history.RunEvidence(first.t, members[-1].t + timedelta(hours=4), tuple(b.t for b in members), tuple(b.carb_ratio for b in members)))
    return runs


def answers(path: str) -> dict:
    with Store.open_queryonly(path) as store, shared_reads.one_read():
        readings, basal, boluses, snapshots = store.cgm_readings(), store.basal_events(), store.bolus_events(), store.settings_snapshots()
        out = {
            "readings": _readings(readings), "basal": _basal(basal), "boluses": _boluses(boluses),
            "pump_events": _pump_events(store.pump_events()), "carb_entries": _carbs(store.list_carb_entries()),
            "prompt_responses": [[r["id"], r["detector"], r["anchor_t"], r["answer"], r["carb_entry_id"], r["answered_at"]] for r in store.prompt_responses()],
            "snapshots": [[_t(s.captured_at), s.settings.active_idp,
                           [[p.idp, p.name, p.dia_min, p.carb_entry, p.max_bolus, [[g.start_min, g.basal_rate, g.isf, g.carb_ratio, g.target_bg] for g in p.segments]] for p in s.settings.profiles],
                           [[w.start_min, w.end_min, list(w.active_days)] for w in s.settings.sleep_schedules]] for s in snapshots],
            "latest_reading_or_basal": _t(store.latest_cgm_or_basal_timestamp()), "latest_record": _t(store.latest_data_instant()),
            "reading_days": list(store.cgm_day_bounds()), "revision": store.recorded_data_revision(),
            "days": [],
            "changes": [[_t(c.at), c.idp, c.parameter] + ([c.old_schedule, c.new_schedule] if c.parameter == "active_idp" else
                                                         [_schedule(c.old_schedule), _schedule(c.new_schedule)]) for c in settings.changelog(snapshots)],
            "correction_factors": [], "cut_offs": [], "blocks": [],
        }
        latest = store.latest_data_instant()
        # Days cut at an odd time as well as at midnight.
        midnight = datetime(latest.year, latest.month, latest.day)
        for back in range(60):
            for start in (midnight - back * _DAY, midnight - back * _DAY + timedelta(hours=9, minutes=1, seconds=7)):
                of = _t(start), _t(start + _DAY)
                out["days"].append([of[0], _readings(store.cgm_readings(*of)), _basal(store.basal_events(*of)), _boluses(store.bolus_events(*of)),
                                    _pump_events(store.pump_events(*of)), _carbs(store.list_carb_entries(*of)), store.latest_profile_basal_rate_before(of[0])])
        factors = settings.IsfSource.from_snapshots(snapshots)
        # As it is, and as if the pump had put none on it.
        out["correction_factors"] = [[factors.at(b), factors.at(SimpleNamespace(t=b.t, isf=None))] for b in boluses]

        for back in (0, 1, 2, 3, 5, 8, 13, 21, 34, 55, 89, 144, 233):
            until = latest - back * _DAY
            cut = lambda rows, t=lambda row: row.t: [row for row in rows if t(row) <= until]
            known, given, programmed = cut(snapshots, lambda s: s.captured_at), cut(boluses), cut(basal)
            by_settings, by_boluses = epochs.setting_epoch(known, "carb_ratio"), epochs.dose_setting_epoch(given, "carb_ratio")
            now = settings.active_schedule(known, "carb_ratio")
            proven = ic_history.prove_runs(_runs(given), known)
            out["cut_offs"].append({
                "slots": sorted([slot, _t(start)] for slot, start in epochs.basal_slot_epochs(programmed).items()),
                "basal": _epoch(epochs.basal_epoch(programmed)), "settings": _epoch(by_settings), "boluses": _epoch(by_boluses),
                "together": [_epoch(epochs.reconcile_epoch(by_settings, by_boluses, until - days * _DAY)) for days in (14, 30, 90)],
                "proven": [[ic_history.encode_run_id(p.run_id), ic_history.encode_history_id(p.history_id), p.history_id.block_start_min, p.history_id.block_end_min,
                            p.history_id.ratio, _t(p.regime_end), list(ic_history.programmed_values_over_span(p.history_id, now))] for p in proven.values()],
            })
        seen = []
        for profile in (p for s in snapshots for p in s.settings.profiles):
            if profile.segments and profile not in seen:
                seen.append(profile)
        out["blocks"] = [_blocks(p.schedule("carb_ratio")) for p in seen]
        out["half_hours"] = [[settings.resample_schedule(p.schedule(name)) for name in settings.SEGMENT_PARAMETERS] for p in seen]
        out["differences"] = [[d.parameter for d in settings.diff_profiles(a, b)] for a, b in zip(seen, seen[1:])]
        out["steps"] = [[settings.basal_at_pump_step(x / 1.7), settings.carb_ratio_at_pump_step(x * 9.7)]
                        for x in [e.basal_rate for e in basal[-3000:] if e.basal_rate is not None] + [n / 2000 for n in range(4000)]]
        return out
