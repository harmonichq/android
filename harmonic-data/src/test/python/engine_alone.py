"""Every answer the app reads for a store, worked out by the engine on its own: without the
phone's shared reads and faster scans, and with nothing kept. That a low holds nothing back
(``lows``) is no shortcut but the app's rule, so it stays.

    python3 -m engine_alone <store> <out.json>

It takes those shortcuts out before the phone's Python loads, so it runs in a process of its own.
"""

import contextlib
import json
import sys
import types
from datetime import date, timedelta

WINDOWS = (14, 30, 90)


def every_answer(store_path: str) -> dict:
    from harmonic_data import answers, server

    def of(text):
        return json.loads(text)["answer"]

    out = {"status": of(answers.status(store_path))}
    first, last = (date.fromisoformat(out["status"][k]) for k in ("earliest_data_day", "latest_data_day"))
    days = [(first + timedelta(days=i)).isoformat() for i in range((last - first).days + 1)]
    out.update({f"day {d}": of(answers.day(store_path, d)) for d in days})
    out.update({f"month {m}": of(answers.navigator(store_path, m)) for m in sorted({d[:7] for d in days})})
    out["overview"] = of(answers.overview(store_path))
    out.update({f"basal {w}": of(answers.basal(store_path, w)) for w in WINDOWS})
    out["insights"] = json.loads(server.read(store_path))
    del out["insights"]["analysis_generation"]  # drawn at random by each server start
    return out


if __name__ == "__main__":
    plain = types.ModuleType("harmonic_data.shared_reads")
    plain.one_read, plain.let_go = contextlib.nullcontext, lambda: None
    sys.modules["harmonic_data.shared_reads"] = plain
    from harmonic_data import lows  # noqa: F401  (it changes the engine as it loads)
    result = every_answer(sys.argv[1])
    assert "harmonic_data.fast_scans" not in sys.modules
    with open(sys.argv[2], "w") as f:
        json.dump(result, f)
