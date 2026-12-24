"""The engine's basal analysis for Harmonic's Overview, computed on the phone. The other answers of Overview, and all of
Day's, are Kotlin's (``Analysis.kt``).

It is what the harmonic server's route returns for it, built by the same engine function the route calls:
``GET /api/analyze``'s ``basal``. It is kept beside the store by a digest of the finished days that it reads
(``kept.py``), so a restart opens on it, and a new reading today leaves it current: until a day finishes or a past day changes.

It returns ``{"answer": ..., "current": ...}``. ``saved=True`` computes
nothing: it returns the answer saved for the store as it is now (current), else the
newest saved before the last write (not current), else ``None``. The app shows that
at once, then asks again without it, which computes and is always current.

A call shares one read of the whole history among its parts (``shared_reads``): on
the phone that read is most of what they cost. A computation can be stopped partway
(``stopping``); its answer is then not saved.
"""

from __future__ import annotations

import json

from ciq_autotune.analyze import analyze

from harmonic_data import kept
from harmonic_data.shared_reads import one_read
from harmonic_data.stopping import stoppable

# The Overview's windows, as the server's TIME_OF_DAY_DAYS.
WINDOWS = (14, 30, 90)


class _Pass:
    """One call's answers: whether every one of them is for the store as it is now."""

    def __init__(self, store_path: str, saved: bool):
        self.store_path, self.saved, self.current = store_path, saved, True

    def kept(self, key: str, digest_of, compute):
        """One answer kept by a digest of what it reads, ``digest_of(finished)``: while that is
        unchanged the kept answer is current and nothing is computed. The digest and the answer read one snapshot, so
        an answer is never kept as newer than the rows it was worked out from."""
        with kept.snapshot(self.store_path) as store:
            digest = digest_of(kept.Finished(self.store_path, store))
            row = kept.read(self.store_path, key)
            if row is not None and row[0] == digest:
                return row[1]
            if self.saved:
                self.current = False
                return row and row[1]
            value = compute(store)
        return kept.write(self.store_path, key, digest, value)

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
def basal(p: _Pass, window: int):
    """One window's basal estimate: the analysis, the costliest piece of the Overview.
    It moves little from one reading to the next, so it is worked out once a day, and when a
    past day changes."""
    return p.kept(f"basal {window}", lambda finished: "phone-analyze-basal-v2 " + finished.all(), _basal(window))


def new_engine(store_path: str) -> None:
    """The app carries another engine version: every record is worked out again."""
    kept.forget(store_path)
