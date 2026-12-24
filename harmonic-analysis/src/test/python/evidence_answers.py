"""What the Python engine draws as the evidence behind each pattern of a store, for `EvidenceAnswers.kt` to be held against (#230)."""

from __future__ import annotations

import os
import tempfile

from ciq_autotune import finding_case_file
from ciq_autotune.analyze import analyze
from ciq_autotune.analyzers.scenario import build_scenarios
from ciq_autotune.explore_exposures import build_exposures
from ciq_autotune.store import Store
from ciq_autotune.window_membership import WindowQuery

from harmonic_data import server
from insights_answers import WAYS, _changed

_MISSED = "finding:missed_meal"


def _cases(path: str) -> dict:
    with Store.open_queryonly(path) as store:
        analysis = analyze(store, window_days=30, pool_agreeing_basal_regimes=True, carb_entries=store.carb_entries(), prompt_responses=store.prompt_responses()).to_dict()
        prepared = finding_case_file.prepare(store, query=WindowQuery.whole_day(), version=1, analysis=analysis, exposures=build_exposures(store, window_days=30),
                                             scenarios=build_scenarios(store, window_days=30).to_dict())
    # The engine counts missed meals in two ways, and has no case for them where the two differ. Kotlin draws them all the same.
    prepared.recurrence = {}
    subjects = [p["subject"] for p in prepared.findings["outcome_patterns"]] + [_MISSED]
    cases = {subject: prepared.case(subject, "event", None) for subject in subjects}
    names = {subject: subject.replace("finding:", "habit:") for subject in subjects}
    return {names[subject]: server._case(names[subject], case) for subject, case in cases.items() if case is not None}


def answers(path: str) -> dict:
    out = {}
    for way in WAYS:
        with tempfile.TemporaryDirectory() as at:
            changed = os.path.join(at, "store.sqlite")
            _changed(path, changed, *way)
            out[" ".join(map(str, way))] = _cases(changed)
    return out
