"""Since the app's Kotlin writes the store, only ``_routes`` runs in the app, for ``handover``.

The harmonic server's own code on the phone: every write that moves follow-up state.

The server's routes hold the follow-up rules: a snooze quotes the guidance it was
drawn from and the card's state token, a Done records a Plan, ending a Trial
saves its assessment, and each write reconciles the follow-up frontier. The phone
builds the server's own app (``ciq_autotune.api.create_app``, over a stand-in for
FastAPI) on its store and calls those route functions directly.

What Insights draws is Kotlin's (``Analysis.kt``), kept by ``state``: it is worked out once a day, when a past
day changes, and after a follow-up write. ``follow`` first brings the watched changes up to date.

Everything here but ``state`` writes to the store, so the app calls it on the store's one writer.
"""

from __future__ import annotations

import json
import logging
import os
import uuid

from fastapi import BackgroundTasks, HTTPException, Request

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


# --- What Insights is read of ------------------------------------------------------------


def state(store_path: str) -> str:
    """What Insights' answer is kept by (``Analysis.kt``): the finished days, and the follow-up
    state. A follow-up write (a snooze, a Done, an ended Trial) moves the store's revision
    and not its recorded data's, so the difference counts them."""
    with kept.snapshot(store_path) as store:
        follow_up = store.input_data_revision() - store.recorded_data_revision()
        return f"{kept.Finished(store_path, store).all()} {follow_up}"


def follow(store_path: str) -> None:
    """Looks for new changes of the pump's settings and for those that have ended, before Insights is
    read, so the pump history and carbs the phone wrote since are counted.

    It is the follow-up reconcile the server runs after each sync and carb write. The
    server's start runs it over a recorded frontier (engine ADR 667), so this runs it
    only when none is recorded yet. Both write, so the app calls this on the store's writer."""
    with one_read():
        stoppable(_reconcile, store_path)


def _reconcile(store_path: str) -> None:
    with Store.open(store_path) as store:
        if store.follow_up_frontier() is None:
            reconcile_ingested_follow_up(store)
    _routes(store_path)


# --- Writes -----------------------------------------------------------------------------


def snooze(store_path: str, subject: str, state_token: str) -> None:
    """``PUT /api/guidance/preferences/{subject}``: set the card aside. The engine
    refuses it when the card drawn as ``state_token`` is no longer served."""
    routes = _routes(store_path)
    guided = _call(routes[("GET", "/api/guidance")])
    _call(routes[("PUT", "/api/guidance/preferences/{subject:path}")], subject,
          {"generation": guided["analysis_generation"], "state_token": state_token, "reason": None})


def restore(store_path: str, subject: str) -> None:
    """``DELETE /api/guidance/preferences/{subject}``: bring a snoozed card back."""
    _call(_routes(store_path)[("DELETE", "/api/guidance/preferences/{subject:path}")], subject)


def done(store_path: str, subject: str, state_token: str, request_id: str | None = None) -> None:
    """``POST /api/plan/apply``: the card's suggestion was programmed into the pump."""
    routes = _routes(store_path)
    guided = _call(routes[("GET", "/api/guidance")])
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
