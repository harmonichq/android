"""The engine's answers for Harmonic's Day and Overview, computed on the phone.

Each answer is what the harmonic server's route returns for it, built by the same
engine function the route calls: ``GET /api/outcomes``, ``/api/explore/...``,
``/api/analyze``'s ``basal``, ``/api/timeline``, ``/api/carbs``, ``/api/model-view``'s
``findings``, ``/api/day-navigator``, ``/api/prompts`` and ``/api/status``'s data days.

Answers are kept in the engine's own derived-results file beside the store
(``derived_artifacts``, the server's ``<db>.derived.sqlite``), keyed by the store's
recorded-data revision as the server keys them. So a restart opens on the last
answers, and an answer is computed again only after a write to the store.

An answer about finished days is kept apart from those, by a digest of the finished rows
it reads (``kept.py``), so a new reading today leaves it current: a finished day and a
past month until their own rows change, and the basal analyses until a day finishes or a
past day changes. ``Fill`` works out every finished day and past month ahead of time.

Every function returns ``{"answer": ..., "current": ...}``. ``saved=True`` computes
nothing: it returns the answer saved for the store as it is now (current), else the
newest saved before the last write (not current), else ``None``. The app shows that
at once, then asks again without it, which computes and is always current.

Each call shares one read of the whole history among its pieces (``shared_reads``): on
the phone that read is most of what they cost. A computation can be stopped partway
(``stopping``); its answer is then not saved.
"""

from __future__ import annotations

import json
import os
import shutil
import sys
import threading
from contextlib import ExitStack, contextmanager
from datetime import date, datetime, timedelta

from ciq_autotune.analyze import analyze
from ciq_autotune.analyzers.scenario import build_model_view, model_view
from ciq_autotune.day_navigator import build_day_navigator
from ciq_autotune.derived_artifacts import load_latest_prior, load_or_compute
from ciq_autotune.events import format_t
from ciq_autotune.explore_time_of_day import _TARGET_RANGE, build_time_of_day_windows
from ciq_autotune.insulin_summary import build_insulin_windows
from ciq_autotune.meal_size import build_meal_size_windows
from ciq_autotune.outcomes import summarize_outcomes
from ciq_autotune.pending_prompts import build_pending_prompts
from ciq_autotune.store import Store
from ciq_autotune.timeline import timeline

from harmonic_data import app_boluses, kept, lived  # noqa: F401  (app_boluses changes the engine as it loads)
from harmonic_data.shared_reads import one_read
from harmonic_data.stopping import stoppable

# The Overview's windows, as the server's TIME_OF_DAY_DAYS.
WINDOWS = (14, 30, 90)


class _NotSaved(Exception):
    """Raised in place of computing, to read only what is saved."""


class _Pass:
    """One call's answers: whether every one of them is for the store as it is now."""

    def __init__(self, store_path: str, saved: bool):
        self.store_path, self.saved, self.current = store_path, saved, True

    def fixed(self, key: tuple, marker: str, compute):
        """One answer from the derived-results file, computed and saved when missing.

        The server's own keys and markers are used where the answer is the server's
        whole payload; an answer the phone shapes itself has a ``phone-`` marker."""
        if not self.saved:
            return load_or_compute(self.store_path, key, compute, shape_marker=marker)

        def not_saved(store):
            raise _NotSaved

        try:
            return load_or_compute(self.store_path, key, not_saved, shape_marker=marker)
        except _NotSaved:
            self.current = False
            prior = load_latest_prior(self.store_path, key, shape_marker=marker)
            return prior.value if prior is not None else None

    def kept(self, key: str, digests_of, compute):
        """One answer kept by a digest of what it reads. ``digests_of(finished)`` gives the
        digests a kept answer is current by, the last of them the one to keep it under; while
        it is current nothing is computed. The digests and the answer read one snapshot, so
        an answer is never kept as newer than the rows it was worked out from."""
        with kept.snapshot(self.store_path) as store:
            digests = digests_of(kept.Finished(self.store_path, store))
            row = kept.read(self.store_path, key)
            if row is not None and row[0] in digests:
                return row[1]
            if self.saved:
                self.current = False
                return row and row[1]
            value = compute(store)
        return kept.write(self.store_path, key, digests[-1], value)

    def answer(self, value) -> str:
        return json.dumps({"answer": value, "current": self.current})


def _answering(fn):
    """Runs ``fn(pass_, *args)`` with one shared history read, and returns its answer."""
    def call(store_path: str, *args, saved: bool = False):
        pass_ = _Pass(store_path, saved)
        with one_read():
            return pass_.answer(fn(pass_, *args) if saved else stoppable(fn, pass_, *args))
    call.__name__, call.__doc__ = fn.__name__, fn.__doc__
    return call


# The fields of each basal slot the Overview reads; the slot's evidence (its
# nights, their readings) is the most of the analysis and is left out.
_BASAL_FIELDS = ("slot", "current", "estimate", "asserts_move", "direction")


def _basal(window: int):
    """``/api/analyze?window=``'s ``basal``, as the server computes it for the Overview."""
    def compute(store):
        result = analyze(store, window_days=window, carb_entries=store.carb_entries(),
                         prompt_responses=store.prompt_responses())
        return [{k: slot[k] for k in _BASAL_FIELDS} for slot in result.to_dict()["basal"]]
    return compute


@_answering
def overview(p: _Pass):
    """The Overview's light pieces for every window, keyed "14", "30" and "90":
    outcomes, glucose profile, Meal size and insulin. A window is ``null`` when one
    of them has no answer (only with ``saved``). Its basal estimate is ``basal``."""
    time_of_day = p.fixed(("explore-time-of-day",), "time-of-day-v2", build_time_of_day_windows)
    meal_size = p.fixed(("meal-size",), "meal-size-v4", build_meal_size_windows)
    insulin = p.fixed(("insulin",), "phone-insulin-v1", build_insulin_windows)
    out = {}
    for w in WINDOWS:
        outcomes = p.fixed(("outcomes", w), "outcomes-v1",
                           lambda store, w=w: summarize_outcomes(store, window_days=w).to_dict())
        parts = (time_of_day, meal_size, insulin, outcomes)
        out[str(w)] = None if any(part is None for part in parts) else {
            "outcomes": outcomes,
            "time_of_day": time_of_day[str(w)],
            "meal_size": meal_size[str(w)],
            "insulin": insulin[str(w)],
        }
    return out


@_answering
def basal(p: _Pass, window: int):
    """One window's basal estimate: the analysis, the costliest piece of the Overview.
    It moves little from one reading to the next, so it is worked out once a day, and when a
    past day changes."""
    return p.kept(f"basal {window}", lambda finished: ("phone-analyze-basal-v2 " + finished.all(),), _basal(window))


@_answering
def status(p: _Pass):
    """Day's frame: the first and latest days with readings, the target range, and
    the prompts (``null`` with ``saved`` when none are saved)."""
    with Store.open(p.store_path) as store:
        earliest, latest = store.cgm_day_bounds()
    prompts = p.fixed(("prompts",), "phone-prompts-v1",
                      lambda store: [x.to_dict() for x in build_pending_prompts(store)])
    return {"earliest_data_day": earliest, "latest_data_day": latest,
            "target_range": _TARGET_RANGE, "prompts": prompts}


def _day(iso: str):
    def compute(store):
        d = date.fromisoformat(iso)
        start = datetime(d.year, d.month, d.day)
        end = start + timedelta(days=1)
        drawn = timeline(store, start, end)
        # The engine's timeline has these same boluses without whose they are, which its totals count them by.
        given = [b for b in store.bolus_events(format_t(start), format_t(end)) if b.insulin]
        for item, bolus in zip(drawn["boluses"], given):
            item["control_iq"] = bolus.is_automatic_bolus is True
        return lived.as_lived(store.conn, d, {
            "timeline": drawn,
            "carb_entries": store.list_carb_entries(format_t(start), format_t(end)),
            "findings": build_model_view(store, d)["findings"],
            # The profile's rate as the day began, for a suspend with no rate of its own that runs over
            # midnight: the engine's totals start from it. A day kept from before this has none.
            "profile_rate_before": store.latest_profile_basal_rate_before(format_t(start)),
        })
    return compute


def _today(finished) -> tuple:
    """What an answer that reads today is kept by: every write."""
    return (f"revision {finished.revision}",)


#: The form of a day's record. A new one makes every record from an earlier app version out of date.
_DAY_FORM = "phone-day-v3 "


def _day_digests(iso: str):
    def digests_of(finished) -> tuple:
        d = date.fromisoformat(iso)
        if finished.today is None or d >= finished.today:
            return tuple(_DAY_FORM + digest for digest in _today(finished))
        digest = _DAY_FORM + finished.day(d)
        # Worked out while the engine's window starts inside the day, a record holds only
        # until the window has moved on. One from before that holds for good.
        return (digest, digest + " cut short") if finished.cut_short(d) else (digest,)
    return digests_of


def _month_digests(month: str):
    def digests_of(finished) -> tuple:
        first = date.fromisoformat(month + "-01")
        last = (first.replace(day=28) + timedelta(days=4)).replace(day=1) - timedelta(days=1)
        digest = finished.month(first, last) if finished.today is not None else None
        return _today(finished) if digest is None else ("phone-day-navigator-v2 " + digest,)
    return digests_of


def _month(month: str):
    return lambda store: build_day_navigator(store, month)


@_answering
def day(p: _Pass, iso: str):
    """One day (``YYYY-MM-DD``) from midnight to midnight: its timeline, carb log
    entries and findings. When the phone's clock changed that day, in the order it was lived
    (``lived.py``)."""
    return p.kept(f"day {iso}", _day_digests(iso), _day(iso))


@_answering
def navigator(p: _Pass, month: str):
    """The date picker's days for ``month`` (``YYYY-MM``)."""
    return p.kept(f"month {month}", _month_digests(month), _month(month))


class Fill:
    """Works out every finished day and past month that has no current record, the newest
    first, a few at a time: the app hands the engine to a piece that goes first between them.

    Its steps share one read of the history and one evaluation of the engine's last 30 days,
    so filling a year costs a small part of opening each of its days."""

    _STEP = 10

    def __init__(self, store_path: str):
        self._store_path = store_path
        self._revision = None
        self._open = ExitStack()
        self._open.enter_context(one_read())

    def step(self) -> int:
        """Works out the next few and returns how many are left; 0 when every one is current."""
        return stoppable(self._step)

    def _step(self) -> int:
        with kept.snapshot(self._store_path) as store:
            revision = store.recorded_data_revision()
            if revision != self._revision:  # the first step, or a write since the last one
                self._missing, self._filled = self._look(store)
                self._revision, self._evaluated = revision, {}
            with _one_evaluation(self._evaluated):
                for key, digest, compute in self._missing[:self._STEP]:
                    kept.write(self._store_path, key, digest, compute(store))
                    del self._missing[0]  # one at a time: a stopped step keeps what it finished
            if not self._missing and self._filled is not None:
                kept.write(self._store_path, "filled", self._filled, None)
        return len(self._missing)

    def _look(self, store) -> tuple:
        """The records to work out, and the digest to note once there are none: None when it
        is noted already, since looking through every day costs more than one digest of them all."""
        finished = kept.Finished(self._store_path, store)
        first, _ = store.cgm_day_bounds()
        if first is None or date.fromisoformat(first) >= finished.today:
            return [], None
        yesterday = finished.today - timedelta(days=1)
        have = kept.digests(self._store_path)
        filled = f"{finished.all()} {finished.day(yesterday)}"
        if have.get("filled") == filled:
            return [], None
        days = [(yesterday - timedelta(days=i)).isoformat()
                for i in range((finished.today - date.fromisoformat(first)).days)]
        wanted = [(f"day {iso}", _day_digests(iso)(finished), _day(iso)) for iso in days]
        wanted += [(f"month {m}", _month_digests(m)(finished), _month(m))
                   for m in sorted({iso[:7] for iso in days}, reverse=True)]
        return [(key, digests[-1], compute) for key, digests, compute in wanted
                if have.get(key) not in digests and digests != _today(finished)], filled

    def close(self) -> None:
        self._open.close()


@contextmanager
def _one_evaluation(made: dict):
    """Days worked out at one revision of the store share the engine's evaluation of its last 30
    days (``made``), which ``build_model_view`` otherwise makes again for each of them."""
    evaluate, thread = model_view.evaluate, threading.current_thread()

    def shared(*rows, **how):
        window = (how.get("window_start"), how.get("window_end"))
        if None in window or threading.current_thread() is not thread:
            return evaluate(*rows, **how)
        if window not in made:
            made[window] = evaluate(*rows, **how)
        return made[window]

    model_view.evaluate = shared
    try:
        yield
    finally:
        model_view.evaluate = evaluate


def new_engine(store_path: str) -> None:
    """The app carries another engine version: every record is worked out again."""
    kept.forget(store_path)


def main(argv=None) -> int:
    """Writes every answer for a database's latest day, and Insights, to a folder, for the app's tests:
    ``python -m harmonic_data.answers <database> <folder>``. It computes on a copy
    in the folder and leaves the database as it was."""
    source, folder = (argv if argv is not None else sys.argv[1:])
    os.makedirs(folder, exist_ok=True)
    store_path = os.path.join(folder, "store.sqlite")
    for leftover in [store_path + suffix for suffix in ("", "-wal", "-shm", ".derived.sqlite", ".derived.sqlite-wal", ".derived.sqlite-shm", kept.SUFFIX)]:
        if os.path.exists(leftover):
            os.remove(leftover)
    shutil.copyfile(source, store_path)
    frame = json.loads(status(store_path))["answer"]
    latest = frame["latest_data_day"]
    answers = {
        "overview.json": overview(store_path),
        "day.json": day(store_path, latest),
        "navigator.json": navigator(store_path, latest[:7]),
        **{f"basal-{w}.json": basal(store_path, w) for w in WINDOWS},
    }
    files = {name: json.dumps(json.loads(text)["answer"]) for name, text in answers.items()}
    files["status.json"] = json.dumps(frame)
    # Insights last: its read records the follow-up reconcile in the copy.
    from harmonic_data import server
    files["insights.json"] = server.read(store_path)
    for name, text in files.items():
        with open(os.path.join(folder, name), "w") as f:
            f.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
