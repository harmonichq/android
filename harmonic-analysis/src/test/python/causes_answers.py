"""What the Python engine makes of what caused each high and low in a store, for `CausesAnswers.kt` to be held against (#230).

A history has few of some causes, so it is judged with every reading lower and higher too, and with lows answered in every way."""

from __future__ import annotations

from dataclasses import replace
from datetime import timedelta

from ciq_autotune.analyzers.scenario.anchors import AnchorKind, collect_anchors
from ciq_autotune.analyzers.scenario.attribute import LowPromptAnswer
from ciq_autotune.analyzers.scenario.engine import low_prompt_answers
from ciq_autotune.analyzers.scenario.evaluation import evaluate
from ciq_autotune.analyzers.scenario.levers import Exposure
from ciq_autotune.false_low import drop_readings, false_low_spans
from ciq_autotune.settings import IsfSource
from ciq_autotune.store import Store


def _t(at) -> str | None:
    return None if at is None else at.isoformat(sep=" ", timespec="microseconds")


def _kind(anchor) -> str:
    return "rebound" if anchor.rebound_nadir_t is not None else anchor.kind.value


def _verdict(verdict) -> list:
    return [verdict.classifier, verdict.silence_reason and verdict.silence_reason.value,
            _t(verdict.correction_t) if verdict.matched else None, _t(verdict.nadir_t)]


def _episodes(evaluated) -> list:
    claims = {row.episode_id: row for row in evaluated.attributed}
    out = []
    for one in evaluated.episodes:
        attr, claim = one.attribution, claims.get(one.id)
        # Every cause sits on one of what it is counted over, so the app has no case for one that does not.
        assert claim is None or claim.anchor_t is not None
        out.append({
            "span": [_t(one.start), _t(one.end)],
            "severity": one.severity,
            "happenings": [[_kind(a), _t(a.t), _t(a.reach_start), _t(a.reach_end), a.bg, a.over_treatment_split_off] for a in one.anchors.anchors],
            "judgements": [[_verdict(v) for v in verdicts] for verdicts in attr.anchor_verdicts],
            "driver": None if attr.lever is None else [
                attr.lever.value, _kind(attr.driver_anchor), _t(attr.driver_anchor.t), _t(attr.trigger_t),
                attr.correction_pair and list(attr.correction_pair)],
            "claims": None if claim is None else [claim.driver_family.value, _t(claim.anchor_t)],
            "explained": [_t(high.t) for high, _ in attr.owned_highs],
        })
    return out


def answers(path: str) -> dict:
    with Store.open_queryonly(path) as store:
        cgm, basal, boluses = store.cgm_readings(), store.basal_events(), store.bolus_events()
        isf = IsfSource.from_snapshots(store.settings_snapshots())
        cgm = drop_readings(cgm, false_low_spans(cgm, store.prompt_responses()))
        end = max(r.t for r in cgm)
        known = [[[_t(a.anchor_t), a.answer] for a in low_prompt_answers(store, end - timedelta(days=30 * i + 30), end - timedelta(days=30 * i))] for i in range(4)]
        given = low_prompt_answers(store, cgm[0].t, end)
    out = {"answers": known}
    for by in (0, -45, 60):
        shifted = [replace(r, bg=r.bg and r.bg + by) for r in cgm]
        lows = [a for a in collect_anchors((), shifted) if a.kind is AnchorKind.LOW]
        ways = [LowPromptAnswer(low.t + timedelta(minutes=late), answer)
                for i, low in enumerate(lows)
                for late, answer in ([(10, "no")], [(11, "no")], [(-4, "carbs"), (4, "no")], [(-5, "carbs"), (4, "no")])[i % 4]]
        for name, answered, bounded in (("given", given, True), ("given_wide", given, False), ("ways", sorted(ways, key=lambda a: a.anchor_t), True)):
            evaluated = evaluate(boluses, shifted, basal, isf=isf, low_answers=answered, bound_classifier_context=bounded)
            out[f"{by} {name}"] = _episodes(evaluated)
        out[f"{by} counts"] = [len(evaluated.families[family]) for family in Exposure]
    return out
