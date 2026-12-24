"""How the Python engine compares glucose before and since each change of settings in a store, for `ChangesAnswers.kt` to be held against (#230)."""

from __future__ import annotations

from datetime import datetime, timedelta
from unittest import mock

from ciq_autotune import follow_up_comparison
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


def answers(path: str) -> dict:
    # A record without its block is taken as it is saved. Which block it was of is not worked out here.
    with Store.open_queryonly(path) as store, mock.patch.object(follow_up_comparison, "_block", lambda _, record: record.get("block") and tuple(record["block"])):
        now = store.latest_data_instant()
        saved = store.follow_up_records("trial")
        ended = lambda r: datetime.fromisoformat(r["ending"]["effective_at"]) if "kind" in r["ending"] else now
        return {
            "saved": [[r["id"], _compared(store, r, min(now, ended(r)))] for r in saved],
            "better": _Steady(better=True).compared(),
            "worse": _Steady(better=False).compared(),
            "tried": [[r["id"], str(until), _compared(store, r, until)] for r, until in _tried(store.settings_snapshots())],
        }
