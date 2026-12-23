"""A low never holds a suggestion back on the phone (docs/adr/adr-283-tuning-by-time.md).

The engine withholds a suggestion of more insulin where there were lows. The phone suggests it and
shows the lows beside it, so here the engine keeps the verdict it had before it looked at them.
What lows ask for themselves, a lower basal where they recur, is untouched, and so is every count of them.
"""

from __future__ import annotations

from ciq_autotune.analyzers import basal, ic
from ciq_autotune.harm import HarmAction, HarmAdjustment
from ciq_autotune.safety import Status

_apply_harm = basal.apply_harm
_gate_nudge = ic.apply_harm_gate_nudge


def _basal(current, recommended, status, cfg, **evidence):
    rate, verdict = _apply_harm(current, recommended, status, cfg, **evidence)
    return (recommended, status) if verdict is Status.HARM_GATED else (rate, verdict)


def _carb_ratio(current, recommended, **rules):
    adjusted = _gate_nudge(current, recommended, **rules)
    return HarmAdjustment(recommended, HarmAction.UNCHANGED) if adjusted.action is HarmAction.GATED else adjusted


basal.apply_harm = _basal
ic.apply_harm_gate_nudge = _carb_ratio
