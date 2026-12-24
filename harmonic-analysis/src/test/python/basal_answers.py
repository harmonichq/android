"""What the Python engine makes of a store's basal rates, for `BasalAnswers.kt` to be held against (#230)."""

from __future__ import annotations

from ciq_autotune import analyze as facade
from ciq_autotune.store import Store

from harmonic_data import server

# The basal rows alone: the carb ratio's part of the analysis is not compared here.
_NOTHING = lambda *args, **kwargs: ([], 0)


def _slots(rows) -> list:
    out = []
    for row in (row.to_dict() for row in rows):
        served = server._slot(row)
        out.append([
            row["slot"], row["current"], row["estimate"]["value"], row["estimate"]["lo"], row["estimate"]["hi"], row["estimate"]["n"], row["days"],
            row["recommended"], row["safety_status"], row["asserts_move"], row["direction"],
            [list(night.values()) for night in served["night_roster"]], [[low["t"].replace("T", " "), low["bg"]] for low in served["lows"]],
            row["guidance"]["seriousness"] is not None,
        ])
    return out


def answers(path: str) -> dict:
    out = {}
    with Store.open_queryonly(path) as store:
        entries, responses = store.carb_entries(), store.prompt_responses()
        for days in (14, 30, 90, 365):
            for pool in (False, True):
                result = facade.analyze(store, window_days=days, pool_agreeing_basal_regimes=pool, carb_entries=entries, prompt_responses=responses, ic_estimator=_NOTHING)
                out[f"{days} {pool}"] = _slots(result.basal)
    return out
