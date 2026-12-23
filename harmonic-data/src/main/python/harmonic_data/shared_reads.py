"""One read of the whole glucose, basal, bolus and settings history per computation pass.

The Overview's pieces, a day and an analysis each read the store's whole history
(``Store.cgm_readings()``, ``basal_events()``, ``bolus_events()`` and
``settings_snapshots()``) again, and each read turns every stored time back into a
date, the costliest step on the phone. While a pass is open, a whole-history read
returns the list the first one read, as long as the store's recorded-data revision is
the same; a range of deliveries or boluses is then taken from that list.

The revision is what makes this safe. Every write to the rows these read advances
it, and each derived answer reads inside a snapshot pinned to it
(``derived_artifacts``, ``kept.snapshot``), so a read at the same revision returns the
same rows. The events are frozen; each caller gets its own copy of the list. Nothing is
kept once the pass closes.
"""

from __future__ import annotations

import bisect
import threading
from contextlib import contextmanager

from ciq_autotune.events import parse_t
from ciq_autotune.store import Store

from harmonic_data import fast_scans, lows  # noqa: F401  (lows changes the engine as it loads)

_original = {name: getattr(Store, name)
             for name in ("cgm_readings", "basal_events", "bolus_events", "settings_snapshots")}
_lock = threading.Lock()
_open = 0
_kept: dict = {}


def _key(store, name) -> tuple:
    return store.conn.execute("PRAGMA database_list").fetchone()[2], store.recorded_data_revision(), name


def _whole(store, name) -> list:
    key = _key(store, name)
    held = _kept.get(key)
    if held is None:
        rows = _original[name](store)
        held = _kept[key] = rows, fast_scans.times(rows) if name != "settings_snapshots" else None
    rows, times = held
    copy = list(rows)
    if times is not None:
        fast_scans.hold(copy, times)
    return copy


def _within(store, name):
    """The whole read of ``name`` this pass has made and its times, when a range can be taken
    from it: rows of one stored time each, in order."""
    return _kept.get(_key(store, name), (None, None)) if _open else (None, None)


def _is_stored_time(at) -> bool:
    return at is None or (isinstance(at, str) and len(at) == 19)


def _shared(name):
    read = _original[name]

    def whole(store):
        return _whole(store, name) if _open else read(store)

    def whole_or_ranged(store, start=None, end=None):
        if start is None and end is None:
            return whole(store)
        # The deliveries and boluses of a range are the whole read's, and their tables have no
        # index by time, so asking the store reads the whole table. A range of readings is not:
        # the engine also looks across its edges.
        if name != "cgm_readings" and _is_stored_time(start) and _is_stored_time(end):
            rows, times = _within(store, name)
            if times is not None:
                lo = bisect.bisect_left(times, parse_t(start)) if start else 0
                hi = bisect.bisect_left(times, parse_t(end)) if end else len(times)
                return rows[lo:hi]
        return read(store, start, end)

    shared = whole if name == "settings_snapshots" else whole_or_ranged
    shared.__doc__ = read.__doc__
    return shared


_programmed_before = Store.latest_profile_basal_rate_before


def _latest_profile_basal_rate_before(store, t):
    """The last programmed rate before ``t``, from the deliveries this pass has read."""
    rows, times = _within(store, "basal_events") if _is_stored_time(t) and t else (None, None)
    if times is None:
        return _programmed_before(store, t)
    for i in range(bisect.bisect_left(times, parse_t(t)) - 1, -1, -1):
        if rows[i].profile_basal_rate is not None:
            if i and times[i - 1] == times[i]:
                break  # two deliveries at one time: which is last is the store's to say
            return rows[i].profile_basal_rate
    return _programmed_before(store, t)


for _name in _original:
    setattr(Store, _name, _shared(_name))
Store.latest_profile_basal_rate_before = _latest_profile_basal_rate_before


def let_go() -> None:
    """Forgets the rows held by an open pass, which reads them again when it next needs them."""
    with _lock:
        _kept.clear()
        fast_scans.forget()


@contextmanager
def one_read():
    """Whole-history reads made until this closes share one read per revision."""
    global _open
    with _lock:
        _open += 1
    try:
        yield
    finally:
        with _lock:
            _open -= 1
            if not _open:
                _kept.clear()
                fast_scans.forget()
