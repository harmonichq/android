"""Insights for a store, the engine's answer that the app still reads, worked out by the engine on its own: without the
phone's shared reads and faster scans, and with nothing kept. That a low holds nothing back
(``lows``) is no shortcut but the app's rule, so it stays.

    python3 -m engine_alone <store> <out.json>

It takes those shortcuts out before the phone's Python loads, so it runs in a process of its own.
"""

import contextlib
import json
import sys
import types


def insights(store_path: str) -> dict:
    from harmonic_data import server

    insights = json.loads(server.read(store_path))
    del insights["analysis_generation"]  # drawn at random by each server start
    return insights


if __name__ == "__main__":
    plain = types.ModuleType("harmonic_data.shared_reads")
    plain.one_read, plain.let_go = contextlib.nullcontext, lambda: None
    sys.modules["harmonic_data.shared_reads"] = plain
    from harmonic_data import lows  # noqa: F401  (it changes the engine as it loads)
    result = insights(sys.argv[1])
    assert "harmonic_data.fast_scans" not in sys.modules
    with open(sys.argv[2], "w") as f:
        json.dump(result, f)
