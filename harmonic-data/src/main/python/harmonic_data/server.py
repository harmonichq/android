"""The harmonic server's own code on the phone: Insights, and every write that moves
follow-up state.

The server's routes hold the follow-up rules: a snooze quotes the guidance it was
drawn from and the card's state token, a Done records a Plan, ending a Trial
saves its assessment, and each write reconciles the follow-up frontier. The phone
builds the server's own app (``ciq_autotune.api.create_app``, over a stand-in for
FastAPI) on its store and calls those route functions directly.

``read`` composes what Insights draws from the server's reads as the website's
Queue and Changes do (``frontend/ui/app/live.js``: ``composeQueue``, ``landQueue``,
``changesRead``), keeping only the fields the screen prints.

Every write here, and the follow-up reconcile and server start that open a ``Read``,
write to the store, so the app calls them on the store's one writer. A ``Read``'s
parts only read, so they run off it.

A whole read is kept (``kept.py``) by the finished days and the follow-up state it was made
from, so it is made again once a day, when a past day changes, and after a follow-up write.
"""

from __future__ import annotations

import json
import logging
import os
import uuid
from contextlib import ExitStack, contextmanager
from typing import Optional

from fastapi import BackgroundTasks, HTTPException, Request

from ciq_autotune.analyzers.ic_regression import _solve_coefficients
from ciq_autotune.api import create_app
from ciq_autotune.store import Store
from ciq_autotune.watched_change import reconcile_ingested_follow_up

from harmonic_data import kept
from harmonic_data.shared_reads import one_read
from harmonic_data.stopping import stoppable


class Refused(Exception):
    """The engine refused a write: its status and its words."""

    def __init__(self, status, detail):
        super().__init__(f"{status}: {detail}")
        self.status = status
        self.detail = detail


class _NoWebsite(logging.Filter):
    """The server logs an error when it has no website to serve; the phone serves none."""

    def filter(self, record):
        return not record.getMessage().startswith("Frontend build is missing")


logging.getLogger("ciq_autotune.api").addFilter(_NoWebsite())


def _routes(store_path: str):
    """The server's routes over ``store_path``, built fresh so no answer is held
    in memory from before another writer's write; the server's saved answers
    beside the store carry over. Its secret key would sit beside the store."""
    key = os.path.join(os.path.dirname(os.path.abspath(store_path)), "secret.key")
    return create_app(store_path, token="phone", key_path=key, enable_fetch_loop=False).routes


def _call(route, *args, **kwargs):
    """One route, its background tasks run after it as the server runs them."""
    background = BackgroundTasks()
    if "background" in route.__code__.co_varnames[:route.__code__.co_argcount]:
        kwargs["background"] = background
    try:
        result = route(*args, **kwargs)
    except HTTPException as refused:
        raise Refused(refused.status_code, refused.detail) from None
    for task, task_args, task_kwargs in background.tasks:
        task(*task_args, **task_kwargs)
    return getattr(result, "content", result)


# --- Reads ------------------------------------------------------------------------------


def _candidate(c: dict) -> dict:
    """A guidance candidate as the Queue reads it: its preference and decision
    flattened, and the website's Queue order rule (``frontend/ui/queue-order.js``):
    queued when admitted, not snoozed and no Done on it waits for the pump."""
    set_aside = bool(c["preference"]["set_aside"])
    acknowledgment = c.get("acknowledgment")
    return {
        "subject": c["subject"], "kind": c["kind"], "title": c["title"], "units": c.get("units"),
        "priority": c.get("priority"), "admitted": bool(c["admitted"]),
        "queued": bool(c["admitted"]) and not set_aside and (acknowledgment or {}).get("state") != "waiting",
        "set_aside": set_aside, "decided_at": (c.get("decision") or {}).get("decided_at"),
        "acknowledgment": acknowledgment and {"state": acknowledgment.get("state")},
        "state_token": c.get("state_token"),
    }


def _row(r: dict) -> dict:
    return {
        "id": r["id"], "kind": r["kind"], "title": r["title"], "chips": r.get("chips") or [],
        "count_sentences": r.get("count_sentences"), "parameter": r.get("parameter"),
        "span": r.get("span") and {"start_min": r["span"]["start_min"], "end_min": r["span"]["end_min"]},
        "members": r.get("members") and [{"start_min": m["start_min"]} for m in r["members"]],
        "served_as": r.get("served_as") and {"count_sentences": r["served_as"].get("count_sentences")},
    }


# The nights or meal runs an estimate needs: the engine prints no carb ratio from fewer
# (``IcConfig.min_runs``), and the range of one or two is no measure of how well it is known.
# From here up the engine's ``wide`` says only that a range is broad, as its own width does.
_MIN_SAMPLES = 3


def _estimate(b: dict, samples: int) -> Optional[dict]:
    """The engine's estimate for this slot or block, from its ``samples``; none from too few."""
    e = {k: b["estimate"][k] for k in ("value", "lo", "hi")}
    return e if samples >= _MIN_SAMPLES and None not in e.values() else None


def _slot(b: dict) -> dict:
    """A basal slot, with its estimate if it has one, its nights, and whether it stages a move, then
    with the lows in its half hour. Recurring lows stage one with no estimate: one step down where
    there are no clean nights."""
    estimate = _estimate(b, b["days"])
    lows = (b["evidence"].get("harm") or {}).get("lows") if b["asserts_move"] else None
    return {
        "slot": b["slot"], "current": b["current"], "recommended": b["recommended"], "days": b["days"],
        "asserts_move": b["asserts_move"], "estimate": estimate,
        "night_roster": [{k: n[k] for k in ("date", "delivered_rate", "glucose_entry", "glucose_exit")}
                         for n in b["evidence"]["night_roster"]],
        "lows": [{"t": low["t"], "bg": low["bg"]} for low in lows or []],
    }


# A step small enough that the fit stays possible; the fit is linear in it, so its size changes nothing else.
_STEP = 1e-3


def _by_factor(blocks: list) -> dict:
    """How much of each block's 1 / carb ratio, in units per gram, comes from the change of glucose over
    its meals, by block. The engine divides that change by the correction factor, so with a factor ``k`` times as high the
    estimate is ``1 / (1 / value + by_factor * (1 / k - 1))``. It is the engine's own fit, with that part grown by a step."""
    ids = [b["block_id"] for b in blocks]
    counted, shares = {}, {}
    for b in blocks:
        own = {run["t"]: run for run in b["evidence"]["runs"]}
        for t in (run["t"] for run in b["evidence"]["counted_runs"]):
            counted[t] = own[t]
            shares[t, b["block_id"]] = own[t]["ownership"]
    seen = [i for i in ids if any(shares.get((t, i)) for t in counted)]
    if not seen:
        return {}

    def fit(step):
        return _solve_coefficients([
            (run["carbs"], (run["effective_insulin"] + step * (run["bg_outcome_u"] or 0)) / run["carbs"],
             [shares.get((t, i)) or 0.0 for i in seen]) for t, run in counted.items()])
    try:
        return {i: (grown - now) / _STEP for i, now, grown in zip(seen, fit(0), fit(_STEP))}
    except ZeroDivisionError:  # the engine has no estimate then either
        return {}


def _block(b: dict, by_factor: dict) -> dict:
    """A carb-ratio block, with its estimate if it has one, its runs with the ``share`` of each that is
    its own, whether it stages a move, and the days with a low after its meals. Which runs count is
    ``counted_runs``' to say; ``runs`` has what each was made of."""
    runs = {run["t"]: run for run in b["evidence"]["runs"]}
    channels = b["evidence"]["recurrence_channels"]
    return {
        "block_id": b["block_id"], "start_min": b["start_min"], "end_min": b["end_min"],
        "current_values": b["current_values"], "recommended": b["recommended"],
        "asserts_move": b["asserts_move"], "estimate": _estimate(b, b["n_runs"]),
        "by_factor": by_factor.get(b["block_id"]), "low_days": channels["low_days"], "window_days": channels["window_days"],
        "counted_runs": [{"t": run["t"], "true_ic": run["true_ic"], "share": runs[run["t"]]["ownership"], **{k: runs[run["t"]][k] for k in ("carbs", "start_bg", "outcome_bg")}}
                         for run in b["evidence"]["counted_runs"]],
    }


def _bins(points: list) -> list:
    return [{"minute": p["minute"], "median": p["median"], "p25": p["p25"], "p75": p["p75"]} for p in points]


def _case(subject: str, case: dict) -> dict:
    """``caseFile``: the trace chart, and a standalone habit's own count."""
    traces = case["traces"]
    out = {"traces": {"anchor": traces["anchor"], "window_min": traces["window_min"],
                      "pattern": _bins(traces["pattern"]["points"]),
                      "typical": _bins(traces["typical"]["points"])}}
    if subject.startswith("habit:"):
        summary = case["summary"]
        out["summary"] = {k: summary[k] for k in ("claimed", "denominator", "noun")}
    return out


def _cases(routes, subjects: list, files: dict):
    """Each subject's case file by its key; a subject with no inspectable member has
    none. A part of :func:`_parts` per file: ``None`` after each, then the files. ``files``
    holds those a stopped read has made already, by subject."""
    left = [subject for subject in subjects if subject not in files]
    if left:
        preparation = _call(routes[("GET", "/api/diagnose/finding-case-file-preparation")], Request())
    for subject in left:
        yield None
        kind, key = subject.split(":", 1)
        finding = f"finding:{key}" if kind == "habit" else subject
        answer = routes[("GET", "/api/diagnose/finding-case-file")](Request({
            "projection_id": preparation["projection_id"], "finding_id": finding, "alignment": "event"}))
        missing = getattr(answer, "status_code", 200) == 404
        files[subject] = None if missing else _case(subject, getattr(answer, "content", answer))
    return {subject.split(":", 1)[1]: files[subject] for subject in subjects if files[subject] is not None}


def _trial(t: dict, comparison=None) -> dict:
    ending = t.get("ending") or {}
    assessed = (ending.get("assessment") or {}).get("outcomes")
    return {
        "id": t["id"], "parameter": t["parameter"], "before": t.get("before"), "after": t.get("after"),
        "block": t.get("block"), "changed_at": t["changed_at"], "state": t["state"],
        "maturing": {"days_elapsed": t["maturing"]["days_elapsed"], "days_required": t["maturing"]["days_required"]},
        "target_metrics": t.get("target_metrics") or [],
        "ending": assessed is not None and {"outcomes": [
            {"key": o["key"], "state": (o.get("assessment") or {}).get("state")} for o in assessed]} or None,
        "reassessment": comparison,
    }


def _comparison(c: dict) -> dict:
    """``trimmed``: the active Trial's metrics before and after, and each arm's trace."""
    def arm(name):
        trace = c["views"][name]["trace"]
        return {"episodes": trace["episodes"],
                "bins": [{"t": b["t"], "median": b["median"], "p25": b["p25"], "p75": b["p75"]}
                         for b in trace["bins"]]}
    return {"outcomes": [{"key": o["key"], "unit": o["unit"], "before": o.get("before"), "after": o.get("after")}
                         for o in c["outcomes"]],
            "before": arm("before"), "after": arm("after")}


def _digest(store_path: str) -> str:
    """What a read is kept by. A follow-up write (a snooze, a Done, an ended Trial) moves the
    store's revision and not its recorded data's, so the difference counts them."""
    with kept.snapshot(store_path) as store:
        follow_up = store.input_data_revision() - store.recorded_data_revision()
        return f"insights-v4 {kept.Finished(store_path, store).all()} {follow_up}"


def saved(store_path: str) -> str:
    """The last whole read, and whether it is for the finished days and follow-up state as they
    are now; nothing is computed."""
    row = kept.read(store_path, "insights")
    if row is None:
        return json.dumps({"answer": None, "current": False})
    return json.dumps({"answer": row[1], "current": row[0] == _digest(store_path)})


class Read:
    """One read of everything Insights draws, a part at a time.

    Opening it runs the follow-up reconcile the server runs after each sync and carb
    write, so the pump history and carbs the phone wrote since are counted. The
    server's start runs it over a recorded frontier (engine ADR 667), so this runs it
    only when none is recorded yet. Both write, so the app calls ``open`` on the
    store's writer. Its parts only read: the app runs them off the writer, and hands
    the engine to a piece that goes first between them.

    Its parts share one read of the whole glucose and basal history
    (``shared_reads``) until ``close``: the reconcile, the guidance, the Trials and the
    case files each read it again, and on the phone that read is most of what
    Insights costs."""

    def __init__(self, store_path: str):
        self._store_path = store_path
        self._digest, self._made = None, {}
        self._open = ExitStack()

    def open(self) -> None:
        """Opens the read, and opens it again after a ``step`` was stopped partway: the parts it
        had finished are kept while the store still says what they were made from."""
        self.close()
        self._open.enter_context(one_read())
        stoppable(self._reconcile)

    def _reconcile(self) -> None:
        with Store.open(self._store_path) as store:
            if store.follow_up_frontier() is None:
                reconcile_ingested_follow_up(store)
        routes, digest = _routes(self._store_path), _digest(self._store_path)
        if digest != self._digest:
            self._digest, self._made = digest, {}
        self._parts = _parts(routes, self._made)

    def step(self):
        """Reads the next part: None while parts remain, then everything Insights
        draws, as JSON, which is kept."""
        return stoppable(self._step)

    def _step(self):
        answers = next(self._parts)
        if answers is not None:
            kept.write(self._store_path, "insights", self._digest, json.loads(answers))
        return answers

    def close(self) -> None:
        self._open.close()


def read(store_path: str) -> str:
    """Everything Insights draws, as JSON, in one call (the JVM tests' answers)."""
    insights = Read(store_path)
    try:
        insights.open()
        while (answers := insights.step()) is None:
            pass
        return answers
    finally:
        insights.close()


def _parts(routes, made: dict):
    """Insights' reads, one part per route; ``None`` between parts, then the JSON. ``made`` holds
    the answers of the parts a stopped read had finished, which are not read again."""
    def part(name, route, **query):
        if name not in made:
            made[name] = _call(routes[("GET", route)], **query)
        return made[name]

    guided = part("guidance", "/api/guidance")
    yield None
    found = part("findings", "/api/diagnose/findings")
    yield None
    analysis = part("analysis", "/api/analyze", window=30, ignore_changes=False, pool=True)
    yield None
    roster = part("trials", "/api/verify/trials", selected=None, kind="trial", assessment="original")
    yield None

    habits = [c["subject"] for c in guided["candidates"] if c["kind"] == "habit" and c["admitted"]]
    ranked = [c["subject"] for c in guided["candidates"]
              if c["kind"] == "pattern" and c["admitted"] and not c["preference"]["set_aside"]]
    habit_rows = ({f"finding:{p['action'].split(':')[1]}" for p in found["outcome_patterns"]
                   if p.get("collapse") == "collapse_to_member" and p.get("action")}
                  | {f"finding:{s.split(':')[1]}" for s in habits})
    rows = [r for r in found["rows"] if r["kind"] == "pattern" or r.get("claimed_by") or r["id"] in habit_rows
            or (r["kind"] == "setting" and r.get("members"))]

    admission = roster["admission"]
    comparison = None
    if admission.get("active_kind") == "trial":
        selected = part("active trial", "/api/verify/trials", selected=admission["active_id"],
                        kind="trial", assessment="retained")["selected"]
        yield None
        reassessment = (selected.get("reassessment") or {}).get("comparison") or {}
        # As the website does: a comparison is drawn only when the engine has one. An
        # unavailable one (no comparison context, data not yet arrived, ...) serves no
        # before or after view.
        if (reassessment.get("availability") or {}).get("state") == "available":
            comparison = _comparison(reassessment)

    cases = yield from _cases(routes, ranked + habits, made.setdefault("cases", {}))
    by_factor = _by_factor(analysis["ic_blocks"])
    yield json.dumps({
        "analysis_generation": guided["analysis_generation"],
        "input_revision": roster["input_revision"],
        "guidance": {"candidates": [_candidate(c) for c in guided["candidates"] if not c.get("absent")]},
        "findings": {"rows": [_row(r) for r in rows],
                     "outcome_patterns": [{"key": p["key"], "title": p["title"], "collapse": p.get("collapse"),
                                           "action": p.get("action"), "wide": bool(p.get("wide"))}
                                          for p in found["outcome_patterns"]]},
        # A part with neither an estimate nor a move says nothing; one with no programmed value has nothing to hold it to.
        "analyze": {"basal": [s for s in map(_slot, analysis["basal"])
                              if s["current"] is not None and (s["asserts_move"] or s["estimate"])],
                    # A carb ratio's move always has its estimate (``ic_asserts_move``).
                    "ic_blocks": [b for b in (_block(b, by_factor) for b in analysis["ic_blocks"]) if b["current_values"] and b["estimate"]]},
        "cases": cases,
        "changes": {
            "active_id": admission.get("active_id"), "active_kind": admission.get("active_kind"),
            "can_finish_trial": bool(admission.get("can_finish_trial")),
            "trials": [_trial(t, comparison if t["id"] == admission.get("active_id") else None)
                       for t in roster["trials"]],
        },
    })


# --- Writes -----------------------------------------------------------------------------


@contextmanager
def _of_the_card(store_path: str):
    """A write on a card Insights drew. Insights is read once a day, so today's readings may have
    changed the card's suggestion since; the engine then refuses the write, and Insights is read
    again to show what it suggests now."""
    try:
        yield
    except Refused:
        kept.outdate(store_path, "insights")
        raise


def snooze(store_path: str, subject: str, state_token: str) -> None:
    """``PUT /api/guidance/preferences/{subject}``: set the card aside. The engine
    refuses it when the card drawn as ``state_token`` is no longer served."""
    routes = _routes(store_path)
    guided = _call(routes[("GET", "/api/guidance")])
    with _of_the_card(store_path):
        _call(routes[("PUT", "/api/guidance/preferences/{subject:path}")], subject,
              {"generation": guided["analysis_generation"], "state_token": state_token, "reason": None})


def restore(store_path: str, subject: str) -> None:
    """``DELETE /api/guidance/preferences/{subject}``: bring a snoozed card back."""
    _call(_routes(store_path)[("DELETE", "/api/guidance/preferences/{subject:path}")], subject)


def done(store_path: str, subject: str, state_token: str, request_id: str | None = None) -> None:
    """``POST /api/plan/apply``: the card's suggestion was programmed into the pump."""
    routes = _routes(store_path)
    guided = _call(routes[("GET", "/api/guidance")])
    with _of_the_card(store_path):
        _call(routes[("POST", "/api/plan/apply")], {
            "subject": subject, "request_id": request_id or uuid.uuid4().hex, "input_revision": guided["input_revision"],
            "analysis_generation": guided["analysis_generation"], "state_token": state_token})


def end_trial(store_path: str, trial_id: str, request_id: str | None = None) -> None:
    """``POST /api/verify/trials/{id}/finish``: end the watched Trial."""
    routes = _routes(store_path)
    roster = _call(routes[("GET", "/api/verify/trials")], selected=None, kind="trial", assessment="original")
    _call(routes[("POST", "/api/verify/trials/{trial_id}/finish")], trial_id,
          {"request_id": request_id or uuid.uuid4().hex, "input_revision": roster["input_revision"]})


def answer_prompt(store_path: str, detector: str, anchor_t: str, answer: str, grams=None) -> str:
    """``POST /api/prompts/answer``: his answer to a Day prompt. Any earlier answer
    is cleared first, and a carbs answer logs its carbs at the prompt's time in the
    same write; carbs remembered later are an estimate."""
    payload = {"detector": detector, "anchor_t": anchor_t, "answer": answer}
    if answer == "carbs":
        payload["entry"] = {"grams": grams, "certainty": "estimate"}
    return json.dumps(_call(_routes(store_path)[("POST", "/api/prompts/answer")], payload=payload))
