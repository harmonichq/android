"""How the Python engine compares glucose before and since each change of settings in a store, for `ChangesAnswers.kt` to be held against (#230)."""

from __future__ import annotations

import json
import sqlite3
import tempfile
from contextlib import closing
from datetime import datetime, timedelta
from functools import cached_property
from unittest import mock

from ciq_autotune import follow_up_comparison, watched_change
from ciq_autotune.analyzers.ic import ic_blocks_from_segments
from ciq_autotune.events import BasalEvent, BolusEvent, CgmReading
from ciq_autotune.settings import ProfileSegment, ProfileSettings, PumpSettings, Snapshot, changelog
from ciq_autotune.store import Store

from harmonic_data import fast_scans  # noqa: F401 The app's own, which gives the same answers sooner.

_DAY = timedelta(days=1)
_MINUTE = timedelta(minutes=1)


def _compared(store, record, until) -> list | None:
    comparison = follow_up_comparison.compare_follow_up(store, record=record, data_cutoff=until, input_revision=1)["comparison"]
    if comparison["availability"]["reason"] not in (None, "no_readable_period_evidence"):
        return None
    sides = []
    for side in ("before", "after"):
        period, trace, ready = comparison["periods"][side], comparison["views"][side]["trace"], comparison["readiness"][side]
        sides.append([period["start"], period["end"], comparison["denominators"][side]["readings"], ready["criterion_met"], trace["episodes"],
                      [[b["t"], b["p25"], b["median"], b["p75"]] for b in trace["bins"]]])
    outcomes = []
    for row in comparison["outcomes"]:
        spread = row["assessment"]["interval"]
        outcomes.append([row["key"], row["unit"], row["before"], row["after"], row["assessment"]["state"], spread and {"from": spread["low"], "to": spread["high"]}])
    return [comparison["availability"]["state"] == "available", *sides, outcomes]


def _basis(at, factor) -> dict:
    return {"version": "386:1", "state": "available", "policy": "340:1/386:1/387:1", "source_snapshot": {"captured_at": str(at)},
            **({"isf_source": "dose_stamped"} if factor is None else {"programmed_isf": {"value": factor, "unit": "mg/dL/U"}})}


def _tried(snapshots) -> list:
    """Changes made up for the last few times that the settings did change, whatever it was that did: of everything, of
    each setting over the whole day, and of a part of it."""
    out = []
    for at in sorted({change.at for change in changelog(snapshots)})[-4:]:
        settings = next(s for s in snapshots if s.captured_at == at).settings
        of = [("profile", None, None, None)] + [(p, None, None, None) for p in ("basal_rate", "isf", "carb_ratio", "target_bg")]
        of += [("basal_rate", "23:30", None, None), ("basal_rate", "22:00", [1320, 360], None), ("isf", "06:00", None, None)]
        for block in ic_blocks_from_segments(settings.active_schedule("carb_ratio")):
            of.append(("carb_ratio", None, [block["start_min"], block["end_min"]], block["member_start_mins"]))
        for i, (parameter, slot, block, members) in enumerate(of):
            record = {"kind": "trial", "id": f"{at} {i}", "parameter": parameter, "slot": slot, "block": block, "members": members, "changed_at": str(at),
                      "before": None, "after": None, "ending": {}, "comparison_context": _basis(at, 45.0 if i % 2 else None)}
            out += [(record, at + days * _DAY) for days in ((6, 40) if i % 3 else (17, 95))]
    return out


class _Steady:
    """Eighty days with basal alone at night and one meal at noon. Every setting changes on the fortieth, and the target
    again on the sixtieth. Lows at night and highs after the meal come more often on one side of the change."""

    START = datetime(2026, 8, 1)

    def __init__(self, better: bool):
        self.better = better

    def bad(self, day: int) -> bool:
        return day * 5 % 7 < (4 if (day < 40) == self.better else 1)

    def _glucose(self, i: int) -> int:
        day, slot = divmod(i, 288)
        night = (i - 144) // 288
        if 12 <= slot < 18 and self.bad(day):
            return 62 + day % 5
        if 150 <= slot < 180 and self.bad(day):
            return 200 + day * 11 % 40
        return 110 + night * 3 % 20

    def cgm_readings(self) -> list:
        return [CgmReading(self.START + 5 * i * _MINUTE, float(self._glucose(i))) for i in range(80 * 288) if not (i // 288 % 9 == 0 and 60 <= i % 288 < 200)]

    def basal_events(self) -> list:
        # The new rate from ten past eight.
        rates = (0.8 if i < 40 * 288 + 98 else 0.7 for i in range(80 * 288))
        return [BasalEvent(self.START + 5 * i * _MINUTE, "algorithmDelivery", 5.0, rate, rate) for i, rate in enumerate(rates)]

    def bolus_events(self) -> list:
        return [BolusEvent(self.START + day * _DAY + 720 * _MINUTE, completion="Completed", insulin=4.0, carbs=40.0, bg=float(100 + day) if day % 2 else None,
                           isf=50 if day < 40 else 45, carb_ratio=10.0 if day < 40 else 9.0, seq_num=day) for day in range(80)]

    def settings_snapshots(self) -> list:
        def read(at, basal, isf, ratio, target):
            segments = tuple(ProfileSegment(start, basal, isf, of, target) for start, of in ((0, 8.0), (660, ratio), (1080, 8.0)))
            return Snapshot(at, PumpSettings(0, (ProfileSettings(0, "", 300, True, 25.0, segments),)))
        return [read(self.START - _DAY, 0.8, 50, 10.0, 110), read(self.START + 40 * _DAY + 540 * _MINUTE, 0.7, 45, 9.0, 100), read(self.START + 60 * _DAY, 0.7, 45, 9.0, 110)]

    def nothing(self) -> list:
        return []

    pump_events = carb_entries = prompt_responses = nothing

    def compared(self) -> list:
        change = self.START + 40 * _DAY
        read = change + 540 * _MINUTE
        noon = [660, 1080]
        of = [("profile", None, None, None, read, None, None), ("isf", None, None, None, read, 50.0, 45.0), ("target_bg", None, None, None, read, None, None),
              ("basal_rate", "22:00", [1320, 360], None, read, 0.8, 0.7), ("basal_rate", "03:00", None, None, read, 0.8, 0.7), ("basal_rate", None, None, None, read, 0.8, 0.7),
              ("carb_ratio", "11:00", noon, [660], read, 10.0, 9.0), ("carb_ratio", "11:00", noon, [660, 700], read, 10.0, 9.0), ("carb_ratio", "11:00", noon, None, read, 10.0, 9.0),
              # Dated by what was given, not by a reading of the settings.
              ("carb_ratio", None, None, None, change + 720 * _MINUTE, 10.0, 9.0), ("isf", None, None, None, change + 720 * _MINUTE, None, None),
              ("isf", "12:00", None, None, change + 720 * _MINUTE, None, None), ("target_bg", None, None, None, change + 720 * _MINUTE, None, None),
              ("basal_rate", "08:00", None, None, change + 490 * _MINUTE, 0.8, 0.7), ("basal_rate", "22:00", [1320, 360], None, change + 1320 * _MINUTE, 0.8, 0.7),
              # As older versions of the app dated it, at the first record of that day.
              ("basal_rate", "08:00", None, None, change + 480 * _MINUTE, 0.8, 0.7), ("basal_rate", "08:00", None, None, change + 480 * _MINUTE, 0.9, 0.7),
              ("basal_rate", "08:00", None, None, change + 480 * _MINUTE, 0.8, 0.6), ("basal_rate", "08:00", None, None, change + 480 * _MINUTE, None, None)]
        out = []
        for i, (parameter, slot, block, members, at, before, after) in enumerate(of):
            record = {"kind": "trial", "id": str(i), "parameter": parameter, "slot": slot, "block": block, "members": members, "changed_at": str(at),
                      "before": before, "after": after, "ending": {}, "comparison_context": _basis(read, 48.0 if i % 2 else None)}
            out += [_compared(self, record, self.START + days * _DAY) for days in (41, 52, 80)]
        return out


class _Restless:
    """A hundred days with twenty changes: each of one setting, in one to three quarters of the day, to one of three values, so some
    are put back. The settings are read from the 55th day on, every three hours. What is given shows the changes before that."""

    START = datetime(2026, 8, 1)
    VALUES = {"basal_rate": (0.8, 0.7, 0.9), "isf": (50, 45, 55), "carb_ratio": (10.0, 9.0, 11.0), "target_bg": (110, 100, 120)}

    def __init__(self, seed: int):
        self.now = self.START + 100 * _DAY
        # Every fifth comes soon after the one before it.
        self.changes = sorted(((j * j * j * 977 + seed * 3571 + j * 7919) % 143000 + 400 * (k - j), k) for k in range(20) for j in [k - (k % 5 == 4)])
        self.seed = seed
        self.saved = {}

    def at(self, minute: int) -> list:
        """The four quarters of the day, as they were programmed at [minute]."""
        quarters = [{name: values[0] for name, values in self.VALUES.items()} for _ in range(4)]
        for changed, k in self.changes:
            if changed <= minute:
                name = list(self.VALUES)[(k * 5 // 3 + self.seed) % 4]
                for quarter in range(k % 3 + 1):
                    quarters[(k + quarter) % 4][name] = self.VALUES[name][(k // 2 + self.seed) % 3]
        return quarters

    @cached_property
    def basal(self) -> list:
        return [BasalEvent(self.START + m * _MINUTE, "algorithmDelivery", 30.0, 0.8, self.at(m)[m % 1440 // 360]["basal_rate"]) for m in range(10, 144000, 30)]

    @cached_property
    def boluses(self) -> list:
        out = []
        for m in (day * 1440 + minute for day in range(100) for minute in (420, 750, 1110, 1300)):
            programmed = self.at(m)[m % 1440 // 360]
            out.append(BolusEvent(self.START + m * _MINUTE, completion="Completed", insulin=4.0, carbs=40.0, isf=programmed["isf"], carb_ratio=programmed["carb_ratio"],
                                  target_bg=programmed["target_bg"], seq_num=m))
        return out

    @cached_property
    def snapshots(self) -> list:
        return [Snapshot(self.START + m * _MINUTE, PumpSettings(0, (ProfileSettings(0, "", 300, True, 25.0, tuple(
            ProfileSegment(i * 360, q["basal_rate"], q["isf"], q["carb_ratio"], q["target_bg"]) for i, q in enumerate(self.at(m)))),))) for m in range(55 * 1440, 144000, 180)]

    def basal_events(self, **_) -> list:
        return self.basal

    def bolus_events(self, **_) -> list:
        return self.boluses

    def settings_snapshots(self) -> list:
        return self.snapshots

    def nothing(self, *_, **__) -> list:
        return []

    cgm_readings = plan_history = nothing

    def input_data_revision(self) -> int:
        return 1

    def follow_up_record(self, kind, id):
        return self.saved.get(id)

    def follow_up_records(self, kind) -> list:
        return sorted(sorted(self.saved.values(), key=lambda r: r["id"]), key=lambda r: r["changed_at"], reverse=True) if kind == "trial" else []

    def save_follow_up_record(self, record) -> dict:
        self.saved[record["id"]] = record
        return record

    def _save(self, id, parameter, slot, block, at, before, after) -> None:
        self.save_follow_up_record({"kind": "trial", "id": id, "parameter": parameter, "slot": slot, "block": block and list(block), "changed_at": str(at), "before": before,
                                    "after": after, "ending": {}, "comparison_context": {"state": "unavailable"}})

    def _look(self) -> list:
        trials = watched_change._reviewable_trials(self, self.now, horizon_start=datetime.min)
        known = set(self.saved)
        for trial in trials:
            view = trial.view
            id = watched_change._review_id(view, trial.block)
            if id not in self.saved:
                self._save(id, view.parameter, view.slot, trial.block, view.changed_at, view.before, view.after)
        with mock.patch.object(follow_up_comparison, "compare_follow_up", lambda *_, **__: {"comparison_context": None, "comparison": {"availability": {}, "views": {}}}):
            watched_change._end_open_records(self, trials, now=self.now, recorded_at=self.now)
        records = sorted(self.saved.values(), key=lambda r: r["id"])
        return [[[r["id"], r["slot"], r["block"], r["changed_at"], r["before"], r["after"]] for r in records if r["id"] not in known],
                [[r["id"], r["ending"]["kind"], r["ending"]["effective_at"]] for r in records if r["ending"]]]

    def looked(self) -> list:
        """What the engine finds with nothing saved, and then with what older versions of the app saved of the same changes."""
        first = self._look()
        self.saved = {}
        seen = watched_change._review_candidates(self.basal, self.boluses, self.snapshots, [], mature_window=14 * _DAY, horizon_start=datetime.min)
        for i, one in enumerate(sorted(seen, key=lambda c: (c.start, c.parameter, c.slot or "", c.after or 0))):
            if one.switch:
                if i % 2:
                    self._save(f"{i}", one.parameter, one.slot, None, one.start - 60 * _MINUTE, one.before, one.after)
                continue
            for part in one.parts or [one]:
                self._save(f"{i} {part.slot}", part.parameter, part.slot, None, part.legacy if i % 3 else part.start, part.before, part.after)
        for i, change in enumerate(watched_change._pump_changes(self.snapshots)):
            for parameter, blocks in change.blocks.items():
                for start, end, before, after in blocks:
                    self._save(f"pump {i} {parameter} {start}", parameter, watched_change._min_label(start), (start, end) if parameter == "carb_ratio" else None, change.at, before, after)
        given = [(name, None, watched_change.dose_regimes(self.boluses, name)) for name in ("isf", "carb_ratio", "target_bg")]
        given += [("basal_rate", watched_change._slot_label(slot), regimes) for slot, regimes in watched_change.basal_slot_regimes(self.basal).items() if slot % 13 == 0]
        for name, slot, regimes in given:
            for i, (before, after) in enumerate(zip(regimes, regimes[1:])):
                self._save(f"given {i} {name} {slot}", name, slot, None, after.legacy_start if i % 2 else after.start, before.value, after.value)
        return [first, self._look()]


def _half_hours() -> list:
    """Half hours that changed by themselves, in runs, over midnight, twice over, and all day."""
    out = []
    for i in range(400):
        rate = 0.8 if i % 50 * (i // 50) % 11 < 8 else 0.9
        out.append((i * 7 % 48, datetime(2026, 8, 1) + i // 50 * 5 * _DAY + i * i % 1700 * _MINUTE, rate, 0.7, i))
    return out + [((i + 20) % 48, datetime(2026, 12, 1) + i * 30 * _MINUTE, 0.8, 0.7, 400 + i) for i in range(48)]


def _watched(store, now) -> list:
    """The changes that are saved. One that is not yet is found when the app next writes."""
    out = []
    for row in watched_change.review_trials(store, now=now)["trials"]:
        record = store.follow_up_record("trial", row["id"])
        if record is None:
            continue
        ending = record["ending"]
        until = min(now, datetime.fromisoformat(ending["effective_at"])) if "kind" in ending else now
        out.append([row["id"], row["parameter"], row["block"], row["changed_at"], row["before"], row["after"], row["maturing"]["days_elapsed"],
                    {o["key"]: o["assessment"]["state"] for o in ending.get("assessment", {}).get("outcomes") or []}, _compared(store, record, until)])
    return out


def _reconciled(path: str, again: bool) -> dict:
    """What the engine saves when it looks through the history: with nothing saved, or [again], with every change saved and none ended."""
    with tempfile.TemporaryDirectory() as folder:
        copy = f"{folder}/store.sqlite"
        with closing(sqlite3.connect(f"file:{path}?mode=ro", uri=True)) as source, closing(sqlite3.connect(copy)) as target:
            source.backup(target)
            target.execute("DELETE FROM follow_up_frontier")
            if again:
                target.execute("""UPDATE follow_up_records SET record_json = json_set(record_json, '$.ending', json('{"version": "386:1", "state": "unavailable", "reason": "not_recorded"}')) WHERE kind = 'trial'""")
            else:
                target.execute("DELETE FROM follow_up_records")
                target.execute("DELETE FROM plan_history")
            target.commit()
        with Store.open(copy) as store:
            before = {record["id"] for record in store.follow_up_records("trial")}
            now = store.latest_data_instant()
            # A suggestion marked as done two hours before each change of the pump's settings, and one after the last.
            pump = [c.at for c in watched_change._pump_changes(store.settings_snapshots())]
            for i, at in enumerate([t - timedelta(hours=2) for t in pump] + [t + timedelta(hours=2) for t in pump[-1:]]):
                items = [{"type": ("basal", "isf", "ic", "target")[i % 4], "start_min": i * 200 % 1440, "value": 1.0}]
                store.conn.execute("INSERT INTO plan_history (applied_at, items_json) VALUES (?, ?)", (str(at), json.dumps(items)))
            store.conn.commit()
            waiting = sorted(s for s, a in watched_change.setting_acknowledgments(store).items() if a["state"] == "waiting")
            opened = {plan["id"] for plan in store.follow_up_records("plan") if watched_change._is_open(plan)}
            with store.follow_up_transaction():
                watched_change.reconcile_follow_up(store, now=now, recorded_at=now)
            records, frontier = store.follow_up_records("trial"), store.follow_up_frontier()
            settled = [[p["id"], p["reconciliation"]["on_pump"], p["reconciliation"]["observed_snapshot"]["captured_at"]]
                       for p in store.follow_up_records("plan") if p["id"] in opened and not watched_change._is_open(p)]
    new = [[r["id"], r["parameter"], r["slot"], r["block"], r["members"], r["changed_at"], r["before"], r["after"],
            (r["comparison_context"].get("source_snapshot") or {}).get("captured_at")] for r in records if r["id"] not in before]
    ended = [[r["id"], r["ending"]["kind"], r["ending"]["effective_at"], {o["key"]: o["assessment"]["state"] for o in r["ending"]["assessment"].get("outcomes") or []}]
             for r in records if "kind" in r["ending"]]
    return {"new": sorted(new), "ended": sorted(ended, key=lambda e: e[0]), "watched": [frontier["trial_id"], frontier["detected_at"]],
            "waiting": waiting, "settled": settled}


def answers(path: str) -> dict:
    with Store.open_queryonly(path) as store:
        now = store.latest_data_instant()
        admission = watched_change.follow_up_admission(store, now=now)
        out = {
            "pump": [[str(c.at), str(c.observed_after), {p: [list(b) for b in blocks] for p, blocks in c.blocks.items()}] for c in watched_change._pump_changes(store.settings_snapshots())],
            "watched": _watched(store, now),
            "active": [admission["active_id"], admission["can_finish_trial"]],
            "reconciled": [_reconciled(path, again=False), _reconciled(path, again=True)],
            "restless": [_Restless(seed).looked() for seed in range(6)],
            "half_hours": [[of, block and list(block)] for of, block in watched_change._contiguous_blocks(_half_hours())],
        }
        # The part of the day of one made up here is only what it says.
        with mock.patch.object(follow_up_comparison, "_block", lambda _, record: record.get("block") and tuple(record["block"])):
            return {
                **out,
                "better": _Steady(better=True).compared(),
                "worse": _Steady(better=False).compared(),
                "tried": [[r["id"], str(until), _compared(store, r, until)] for r, until in _tried(store.settings_snapshots())],
            }
